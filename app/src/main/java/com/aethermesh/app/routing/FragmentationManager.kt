package com.aethermesh.app.routing

import com.aethermesh.app.model.AetherPacket
import com.aethermesh.app.model.PacketType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class FragmentationManager(
    private val scope: CoroutineScope,
    private val onSendSelectiveAck: (dstId: Int, targetMsgId: Int, channelHash: Short, missingMask: Int) -> Unit,
    private val onRetransmitFragments: (packets: List<AetherPacket>) -> Unit
) {
    companion object {
        const val MAX_FRAGMENT_PAYLOAD_BYTES = 150
        const val MAX_TOTAL_FRAGMENTS = 32
        const val REASSEMBLY_TIMEOUT_MS = 1_200L
        const val OUTGOING_CACHE_TTL_MS = 18_000L
    }

    private data class IncomingAssembly(
        val key: String,
        val srcId: Int,
        val msgId: Int,
        val channelHash: Short,
        val type: PacketType,
        val totalFrags: Int,
        val flags: Byte,
        val dstId: Int,
        var receivedMask: Int = 0,
        val chunks: Array<ByteArray?> = arrayOfNulls(totalFrags),
        var createdAtMs: Long = System.currentTimeMillis(),
        var lastNackSentMs: Long = 0L,
        var timeoutJob: Job? = null
    )

    private data class OutgoingCacheEntry(
        val createdAtMs: Long,
        val fragments: List<AetherPacket>
    )

    private val incomingMap = ConcurrentHashMap<String, IncomingAssembly>()
    private val outgoingCache = ConcurrentHashMap<Int, OutgoingCacheEntry>()

    val selectiveAcksSent = AtomicInteger(0)
    val retransmittedFragments = AtomicInteger(0)

    fun fragmentMessage(
        type: PacketType,
        ttl: Byte,
        channelHash: Short,
        msgId: Int,
        srcId: Int,
        dstId: Int,
        nextHopId: Int,
        batteryPct: Int,
        flags: Byte,
        payload: ByteArray
    ): List<AetherPacket> {
        if (payload.size <= MAX_FRAGMENT_PAYLOAD_BYTES) {
            val single = AetherPacket(
                type = type,
                ttl = ttl,
                channelHash = channelHash,
                msgId = msgId,
                srcId = srcId,
                dstId = dstId,
                nextHopId = nextHopId,
                fragIndex = 0,
                totalFrags = 1,
                batteryPct = batteryPct,
                hopCount = 0,
                flags = flags,
                payload = payload
            )
            outgoingCache[msgId] = OutgoingCacheEntry(System.currentTimeMillis(), listOf(single))
            return listOf(single)
        }

        val totalFrags = ((payload.size + MAX_FRAGMENT_PAYLOAD_BYTES - 1) / MAX_FRAGMENT_PAYLOAD_BYTES)
            .coerceIn(1, MAX_TOTAL_FRAGMENTS)
        val fragments = ArrayList<AetherPacket>(totalFrags)

        for (i in 0 until totalFrags) {
            val start = i * MAX_FRAGMENT_PAYLOAD_BYTES
            val end = (start + MAX_FRAGMENT_PAYLOAD_BYTES).coerceAtMost(payload.size)
            val slice = if (start < end) payload.copyOfRange(start, end) else ByteArray(0)
            fragments.add(
                AetherPacket(
                    type = type,
                    ttl = ttl,
                    channelHash = channelHash,
                    msgId = msgId,
                    srcId = srcId,
                    dstId = dstId,
                    nextHopId = nextHopId,
                    fragIndex = i,
                    totalFrags = totalFrags,
                    batteryPct = batteryPct,
                    hopCount = 0,
                    flags = flags,
                    payload = slice
                )
            )
        }
        outgoingCache[msgId] = OutgoingCacheEntry(System.currentTimeMillis(), fragments)
        return fragments
    }

    fun onFragmentReceived(packet: AetherPacket): ByteArray? {
        if (!packet.isFragmented) return packet.payload
        if (packet.totalFrags > MAX_TOTAL_FRAGMENTS || packet.fragIndex >= packet.totalFrags) return null

        val key = "${packet.srcId}:${packet.msgId}"
        val assembly = incomingMap.getOrPut(key) {
            IncomingAssembly(
                key = key,
                srcId = packet.srcId,
                msgId = packet.msgId,
                channelHash = packet.channelHash,
                type = packet.type,
                totalFrags = packet.totalFrags,
                flags = packet.flags,
                dstId = packet.dstId
            )
        }

        synchronized(assembly) {
            assembly.chunks[packet.fragIndex] = packet.payload
            assembly.receivedMask = assembly.receivedMask or (1 shl packet.fragIndex)

            val fullMask = fullBitmaskFor(assembly.totalFrags)
            if ((assembly.receivedMask and fullMask) == fullMask) {
                assembly.timeoutJob?.cancel()
                incomingMap.remove(key)
                selectiveAcksSent.incrementAndGet()
                onSendSelectiveAck(assembly.srcId, assembly.msgId, assembly.channelHash, 0)

                val totalLen = assembly.chunks.sumOf { it?.size ?: 0 }
                val out = ByteArray(totalLen)
                var offset = 0
                for (chunk in assembly.chunks) {
                    if (chunk != null) {
                        System.arraycopy(chunk, 0, out, offset, chunk.size)
                        offset += chunk.size
                    }
                }
                return out
            }

            if (packet.fragIndex == assembly.totalFrags - 1) {
                emitSelectiveNackLocked(assembly)
            } else {
                scheduleNackTimeoutLocked(assembly)
            }
            return null
        }
    }

    fun onSelectiveAckReceived(payload: ByteArray): Boolean {
        if (payload.size < 8) return false
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        val targetMsgId = buf.int
        val missingMask = buf.int

        val cached = outgoingCache[targetMsgId] ?: return (missingMask == 0)
        if (missingMask == 0) {
            outgoingCache.remove(targetMsgId)
            return true
        }

        val toResend = mutableListOf<AetherPacket>()
        cached.fragments.forEachIndexed { idx, pkt ->
            if ((missingMask and (1 shl idx)) != 0) toResend.add(pkt)
        }
        if (toResend.isNotEmpty()) {
            retransmittedFragments.addAndGet(toResend.size)
            onRetransmitFragments(toResend)
        }
        return false
    }

    private fun scheduleNackTimeoutLocked(assembly: IncomingAssembly) {
        assembly.timeoutJob?.cancel()
        assembly.timeoutJob = scope.launch {
            delay(REASSEMBLY_TIMEOUT_MS)
            val current = incomingMap[assembly.key] ?: return@launch
            synchronized(current) { emitSelectiveNackLocked(current) }
        }
    }

    private fun emitSelectiveNackLocked(assembly: IncomingAssembly) {
        val now = System.currentTimeMillis()
        if (now - assembly.lastNackSentMs < 500L) return
        val fullMask = fullBitmaskFor(assembly.totalFrags)
        val missingMask = fullMask and assembly.receivedMask.inv()
        if (missingMask != 0) {
            assembly.lastNackSentMs = now
            selectiveAcksSent.incrementAndGet()
            onSendSelectiveAck(assembly.srcId, assembly.msgId, assembly.channelHash, missingMask)
        }
    }

    private fun fullBitmaskFor(totalFrags: Int): Int = if (totalFrags >= 32) -1 else ((1 shl totalFrags) - 1)

    fun buildSelectiveAckPayload(targetMsgId: Int, missingMask: Int): ByteArray {
        return ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            .putInt(targetMsgId)
            .putInt(missingMask)
            .array()
    }

    fun pruneExpired(nowMs: Long = System.currentTimeMillis()) {
        outgoingCache.entries.removeIf { nowMs - it.value.createdAtMs > OUTGOING_CACHE_TTL_MS }
        incomingMap.entries.removeIf { (_, entry) ->
            val expired = nowMs - entry.createdAtMs > OUTGOING_CACHE_TTL_MS
            if (expired) entry.timeoutJob?.cancel()
            expired
        }
    }

    fun clear() {
        incomingMap.values.forEach { it.timeoutJob?.cancel() }
        incomingMap.clear()
        outgoingCache.clear()
    }
}
