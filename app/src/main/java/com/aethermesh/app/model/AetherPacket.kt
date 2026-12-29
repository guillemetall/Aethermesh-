package com.aethermesh.app.model

import com.aethermesh.app.crypto.AetherCrypto
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class PacketType(val code: Byte) {
    BEACON(1),
    RREQ(2),
    RREP(3),
    DATA(4),
    GPS_PIN(5),
    VOICE_CLIP(6),
    IMAGE_MICRO(7),
    ACK_SELECTIVE(8),
    SOS(9);

    companion object {
        fun fromCode(code: Byte): PacketType? = entries.firstOrNull { it.code == code }
    }
}

/**
 * AetherMesh exact 26-byte Big-Endian binary header:
 *  [0]     Type (1B)
 *  [1]     TTL (1B, default 7)
 *  [2..3]  ChannelHash (2B — allows blind bridge relay of foreign encrypted channels)
 *  [4..7]  MsgID (4B)
 *  [8..11] SrcID (4B)
 *  [12..15] DstID (4B; 0 = broadcast)
 *  [16..19] NextHopID (4B; 0 = any/broadcast)
 *  [20]    FragIndex (1B)
 *  [21]    TotalFrags (1B)
 *  [22]    BatteryPct (1B)
 *  [23]    HopCount (1B)
 *  [24]    Flags (1B)
 *  [25]    Checksum (1B integrity XOR/rotate over bytes 0..24)
 *  [26..]  Payload
 */
data class AetherPacket(
    val type: PacketType,
    val ttl: Byte = DEFAULT_TTL,
    val channelHash: Short = AetherCrypto.PUBLIC_CHANNEL_HASH,
    val msgId: Int,
    val srcId: Int,
    val dstId: Int = BROADCAST_ID,
    val nextHopId: Int = BROADCAST_ID,
    val fragIndex: Int = 0,
    val totalFrags: Int = 1,
    val batteryPct: Int = 100,
    val hopCount: Int = 0,
    val flags: Byte = 0,
    val payload: ByteArray = ByteArray(0)
) {
    val isEncrypted: Boolean get() = (flags.toInt() and FLAG_ENCRYPTED) != 0
    val isEcdhPrivate: Boolean get() = (flags.toInt() and FLAG_ECDH_PRIVATE) != 0
    val isSosPriority: Boolean get() = type == PacketType.SOS || (flags.toInt() and FLAG_SOS_PRIORITY) != 0
    val isFastTransportHint: Boolean get() = (flags.toInt() and FLAG_FAST_TRANSPORT) != 0
    val isChannelScoped: Boolean get() = (flags.toInt() and FLAG_CHANNEL_SCOPED) != 0
    val isBroadcast: Boolean get() = dstId == BROADCAST_ID
    val isFragmented: Boolean get() = totalFrags > 1

    fun priorityLevel(): Int {
        return when (type) {
            PacketType.SOS -> 0
            PacketType.VOICE_CLIP, PacketType.IMAGE_MICRO -> 2
            else -> 1
        }
    }

    fun dedupHash(): Int {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
        buf.put(type.code)
        buf.putShort(channelHash)
        buf.putInt(msgId)
        buf.putInt(srcId)
        buf.put(fragIndex.toByte())
        buf.putInt(dstId)
        return AetherCrypto.fnv1aHash32(buf.array())
    }

    /**
     * Immutable 15-byte header subset authenticated via AES-GCM AAD so relays can mutate
     * ttl/hopCount/nextHopId/checksum without being able to spoof routing identity or channel.
     */
    fun immutableAad(): ByteArray = buildImmutableAad(type, channelHash, msgId, srcId, dstId)

    fun copyForRelay(newNextHopId: Int = BROADCAST_ID): AetherPacket {
        return copy(
            ttl = (ttl - 1).coerceAtLeast(0).toByte(),
            nextHopId = newNextHopId,
            hopCount = (hopCount + 1).coerceAtMost(127)
        )
    }

    fun toByteArray(): ByteArray {
        val raw = ByteArray(HEADER_SIZE + payload.size)
        val buffer = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
        buffer.put(type.code)
        buffer.put(ttl)
        buffer.putShort(channelHash)
        buffer.putInt(msgId)
        buffer.putInt(srcId)
        buffer.putInt(dstId)
        buffer.putInt(nextHopId)
        buffer.put(fragIndex.coerceIn(0, 255).toByte())
        buffer.put(totalFrags.coerceIn(1, 255).toByte())
        buffer.put(batteryPct.coerceIn(0, 100).toByte())
        buffer.put(hopCount.coerceIn(0, 127).toByte())
        buffer.put(flags)
        raw[HEADER_SIZE - 1] = computeChecksum(raw)
        if (payload.isNotEmpty()) {
            System.arraycopy(payload, 0, raw, HEADER_SIZE, payload.size)
        }
        return raw
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AetherPacket) return false
        return type == other.type &&
            ttl == other.ttl &&
            channelHash == other.channelHash &&
            msgId == other.msgId &&
            srcId == other.srcId &&
            dstId == other.dstId &&
            nextHopId == other.nextHopId &&
            fragIndex == other.fragIndex &&
            totalFrags == other.totalFrags &&
            batteryPct == other.batteryPct &&
            hopCount == other.hopCount &&
            flags == other.flags &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = msgId
        result = 31 * result + srcId
        result = 31 * result + channelHash.toInt()
        result = 31 * result + fragIndex
        return result
    }

    companion object {
        const val HEADER_SIZE = 26
        const val DEFAULT_TTL: Byte = 7
        const val BROADCAST_ID: Int = 0

        const val FLAG_ENCRYPTED: Int = 1 shl 0
        const val FLAG_ECDH_PRIVATE: Int = 1 shl 1
        const val FLAG_SOS_PRIORITY: Int = 1 shl 2
        const val FLAG_FAST_TRANSPORT: Int = 1 shl 3
        const val FLAG_CHANNEL_SCOPED: Int = 1 shl 4

        fun buildImmutableAad(
            type: PacketType,
            channelHash: Short,
            msgId: Int,
            srcId: Int,
            dstId: Int
        ): ByteArray {
            return ByteBuffer.allocate(15).order(ByteOrder.BIG_ENDIAN)
                .put(type.code)
                .putShort(channelHash)
                .putInt(msgId)
                .putInt(srcId)
                .putInt(dstId)
                .array()
        }

        private fun computeChecksum(headerBytes: ByteArray): Byte {
            var crc = 0x5A
            for (i in 0 until HEADER_SIZE - 1) {
                crc = crc xor (headerBytes[i].toInt() and 0xFF)
                crc = ((crc shl 1) or (crc ushr 7)) and 0xFF
            }
            return crc.toByte()
        }

        fun fromByteArray(bytes: ByteArray): AetherPacket? {
            if (bytes.size < HEADER_SIZE) return null
            if (bytes[HEADER_SIZE - 1] != computeChecksum(bytes)) return null

            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            val type = PacketType.fromCode(buffer.get()) ?: return null
            val ttl = buffer.get()
            val channelHash = buffer.short
            val msgId = buffer.int
            val srcId = buffer.int
            val dstId = buffer.int
            val nextHopId = buffer.int
            val fragIndex = buffer.get().toInt() and 0xFF
            val totalFrags = (buffer.get().toInt() and 0xFF).coerceAtLeast(1)
            val batteryPct = (buffer.get().toInt() and 0xFF).coerceIn(0, 100)
            val hopCount = buffer.get().toInt() and 0xFF
            val flags = buffer.get()
            buffer.get() // checksum validated

            val payload = if (bytes.size > HEADER_SIZE) {
                bytes.copyOfRange(HEADER_SIZE, bytes.size)
            } else {
                ByteArray(0)
            }

            return AetherPacket(
                type = type,
                ttl = ttl,
                channelHash = channelHash,
                msgId = msgId,
                srcId = srcId,
                dstId = dstId,
                nextHopId = nextHopId,
                fragIndex = fragIndex,
                totalFrags = totalFrags,
                batteryPct = batteryPct,
                hopCount = hopCount,
                flags = flags,
                payload = payload
            )
        }
    }
}
