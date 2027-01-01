package com.aethermesh.app.routing

import com.aethermesh.app.crypto.AetherCrypto
import com.aethermesh.app.model.AetherPacket
import com.aethermesh.app.model.BlePhyMode
import com.aethermesh.app.model.DeliveryStatus
import com.aethermesh.app.model.IdentityTrustStatus
import com.aethermesh.app.model.MeshChannel
import com.aethermesh.app.model.MeshMessage
import com.aethermesh.app.model.MeshMessageType
import com.aethermesh.app.model.MeshTelemetry
import com.aethermesh.app.model.NeighborNode
import com.aethermesh.app.model.PacketType
import com.aethermesh.app.model.RelayMode
import com.aethermesh.app.model.TransportType
import com.aethermesh.app.model.TrustedContact
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Hybrid non-flooding router for AetherMesh:
 * - LRU deduplication cache (500 FNV-1a hashes) + relay suppression
 * - Direct route cache (5 min expiry) selecting highest Composite Score neighbor
 * - Inverse-RSSI smart relay delay + jitter (5..45 ms)
 * - Blind Bridge/Repeater mode (isBridgeRelayEnabled): forwards foreign encrypted ChannelHash
 *   packets without being able to read them, or pauses forwarding to save battery
 * - TokenBucket (10 frag/s, burst 10) with Priority 0/1/2 queues
 * - FragmentationManager with 32-bit bitmask Selective ACK/NACK
 * - Wi-Fi Direct offloading for VOICE_CLIP / IMAGE_MICRO when canUseFastTransport()
 */
class AetherMeshRouter(
    val crypto: AetherCrypto,
    private val scope: CoroutineScope,
    initialAlias: String = "Aether-${AetherCrypto.formatShortId(crypto.ephemeralNodeId).take(4)}",
    initialChannels: List<MeshChannel> = listOf(MeshChannel.publicDefault()),
    initialBridgeEnabled: Boolean = true,
    initialRelayMode: RelayMode = if (initialBridgeEnabled) RelayMode.AUTO else RelayMode.SOS_ONLY
) {
    companion object {
        const val LRU_CACHE_CAPACITY = 2048
        const val NEIGHBOR_EXPIRY_MS = 60_000L
        const val ROUTE_EXPIRY_MS = 5L * 60L * 1000L
        const val RELAY_INVERSE_RSSI_MAX_MS = 240L
        const val JITTER_MIN_MS = 20L
        const val JITTER_MAX_MS = 140L
        const val DIRECTED_RELAY_MIN_MS = 10L
        const val DIRECTED_RELAY_MAX_MS = 40L
        const val SOS_JITTER_MIN_MS = 5L
        const val SOS_JITTER_MAX_MS = 25L
        const val DENSE_MESH_THRESHOLD = 6
        const val DENSE_MESH_BACKOFF_MS = 80L
        const val RREQ_COOLDOWN_MS = 15_000L
        const val LOW_BATTERY_RELAY_THRESHOLD = 20

        fun sanitizeRemoteAlias(raw: String?, fallbackId: Int): String {
            val cleaned = raw.orEmpty()
                .replace(Regex("[\\p{Cntrl}]+"), " ")
                .trim()
                .take(24)
            return cleaned.ifEmpty { "Peer-${AetherCrypto.formatShortId(fallbackId).take(4)}" }
        }
    }

    data class CachedRoute(
        val destinationId: Int,
        val nextHopId: Int,
        val hopCount: Int,
        val compositeScore: Float,
        val expiresAtMs: Long
    )

    sealed class OutgoingFrame {
        data class Broadcast(val packet: AetherPacket, val preferFastTransport: Boolean) : OutgoingFrame()
        data class Unicast(val packet: AetherPacket, val nextHopId: Int, val preferFastTransport: Boolean) : OutgoingFrame()
    }

    private val random = SecureRandom()
    val tokenBucket = TokenBucket(refillRatePerSecond = 10.0, capacity = 10.0)

    val fragmentationManager = FragmentationManager(
        scope = scope,
        onSendSelectiveAck = { dstId, targetMsgId, channelHash, missingMask ->
            sendSelectiveAck(dstId, targetMsgId, channelHash, missingMask)
        },
        onRetransmitFragments = { packets ->
            packets.forEach { pkt -> enqueueOutgoing(pkt, forceWifiDirect = false) }
        }
    )

    @Volatile
    var nodeAlias: String = initialAlias
        private set

    @Volatile
    var batteryPercent: Int = 100

    @Volatile
    var currentPhyMode: BlePhyMode = BlePhyMode.INACTIVE

    @Volatile
    var relayMode: RelayMode = initialRelayMode
        private set

    val isBridgeRelayEnabled: Boolean
        get() = when (relayMode) {
            RelayMode.ALWAYS_ON -> true
            RelayMode.SOS_ONLY -> false
            RelayMode.AUTO -> batteryPercent > LOW_BATTERY_RELAY_THRESHOLD
        }

    val isBridgePausedLowBattery: Boolean
        get() = relayMode == RelayMode.AUTO && batteryPercent <= LOW_BATTERY_RELAY_THRESHOLD

    private val lruLock = Any()
    private val seenPacketHashes = object : LinkedHashMap<Int, Long>(LRU_CACHE_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Long>?): Boolean = size > LRU_CACHE_CAPACITY
    }

    private val pendingRelays = ConcurrentHashMap<Int, Job>()
    private val neighborsMap = ConcurrentHashMap<Int, NeighborNode>()
    private val routeTable = ConcurrentHashMap<Int, CachedRoute>()
    private val lastRreqSentMs = ConcurrentHashMap<Int, Long>()
    private val channelsMap = ConcurrentHashMap<Short, MeshChannel>()
    private val trustedContactsMap = ConcurrentHashMap<String, TrustedContact>()
    private val pairwiseBeaconKeys = ConcurrentHashMap<String, ByteArray>()
    private val tofuKeysByAlias = ConcurrentHashMap<String, String>()

    private val deduplicatedCount = AtomicInteger(0)
    private val suppressedRelaysCount = AtomicInteger(0)
    private val forwardedCount = AtomicInteger(0)
    private val bridgeRelayedCount = AtomicInteger(0)
    private val txCount = AtomicInteger(0)
    private val rxCount = AtomicInteger(0)

    private val _channels = MutableStateFlow(initialChannels)
    val channels: StateFlow<List<MeshChannel>> = _channels.asStateFlow()

    private val _trustedContacts = MutableStateFlow<List<TrustedContact>>(emptyList())
    val trustedContacts: StateFlow<List<TrustedContact>> = _trustedContacts.asStateFlow()

    private val _neighbors = MutableStateFlow<List<NeighborNode>>(emptyList())
    val neighbors: StateFlow<List<NeighborNode>> = _neighbors.asStateFlow()

    private val _messages = MutableStateFlow<List<MeshMessage>>(emptyList())
    val messages: StateFlow<List<MeshMessage>> = _messages.asStateFlow()

    private val _telemetry = MutableStateFlow(buildTelemetry())
    val telemetry: StateFlow<MeshTelemetry> = _telemetry.asStateFlow()

    private val _outgoingFrames = MutableSharedFlow<OutgoingFrame>(extraBufferCapacity = 128)
    val outgoingFrames: SharedFlow<OutgoingFrame> = _outgoingFrames.asSharedFlow()

    private val _sosAlerts = MutableSharedFlow<MeshMessage>(extraBufferCapacity = 8)
    val sosAlerts: SharedFlow<MeshMessage> = _sosAlerts.asSharedFlow()

    private var maintenanceJob: Job? = null
    private var queuePumpJob: Job? = null

    init {
        initialChannels.forEach { channelsMap[it.channelHash] = it }
        if (!channelsMap.containsKey(AetherCrypto.PUBLIC_CHANNEL_HASH)) {
            val pub = MeshChannel.publicDefault()
            channelsMap[pub.channelHash] = pub
        }
        emitChannels()
    }

    fun start() {
        if (maintenanceJob?.isActive != true) {
            maintenanceJob = scope.launch {
                while (isActive) {
                    delay(1_000L)
                    try {
                        pruneExpiredState()
                        fragmentationManager.pruneExpired()
                        if (crypto.checkAndRotateIfExpired()) {
                            emitSystemMessage("ID efímero rotado a ${AetherCrypto.formatShortId(crypto.ephemeralNodeId)}")
                            broadcastBeacon()
                        }
                        val nextTel = buildTelemetry()
                        if (nextTel != _telemetry.value) _telemetry.value = nextTel
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        val nextTel = buildTelemetry()
                        if (nextTel != _telemetry.value) _telemetry.value = nextTel
                    }
                }
            }
        }
        if (queuePumpJob?.isActive != true) {
            queuePumpJob = scope.launch {
                while (isActive) {
                    val frame = tokenBucket.pollNextIfTokenAvailable<OutgoingFrame>()
                    if (frame != null) {
                        txCount.incrementAndGet()
                        _outgoingFrames.tryEmit(frame)
                    } else {
                        delay(45L)
                    }
                }
            }
        }
    }

    fun stop() {
        maintenanceJob?.cancel()
        queuePumpJob?.cancel()
        maintenanceJob = null
        queuePumpJob = null
        pendingRelays.values.forEach { it.cancel() }
        pendingRelays.clear()
        fragmentationManager.clear()
    }

    fun refreshTelemetryNow() {
        _telemetry.value = buildTelemetry()
    }

    private fun maybeEmitTelemetryOnRx() {
        if (maintenanceJob?.isActive != true) {
            val next = buildTelemetry()
            if (next != _telemetry.value) _telemetry.value = next
        }
    }

    fun setRelayMode(mode: RelayMode) {
        relayMode = mode
        val text = when (mode) {
            RelayMode.AUTO -> "Repetidor en modo Automático (ahorro < ${LOW_BATTERY_RELAY_THRESHOLD}% batería)."
            RelayMode.ALWAYS_ON -> "Repetidor siempre activo (nodo puente dedicado)."
            RelayMode.SOS_ONLY -> "Repetidor en modo Solo SOS (máximo ahorro)."
        }
        emitSystemMessage(text)
        _telemetry.value = buildTelemetry()
    }

    fun setBridgeRelay(enabled: Boolean) {
        setRelayMode(if (enabled) RelayMode.AUTO else RelayMode.SOS_ONLY)
    }

    fun restoreMessages(history: List<MeshMessage>) {
        if (history.isEmpty()) return
        _messages.update { current ->
            val existingIds = current.mapTo(mutableSetOf()) { it.id }
            (history.filter { it.id !in existingIds } + current).takeLast(300)
        }
    }

    fun restoreTrustedContacts(contacts: List<TrustedContact>) {
        contacts.forEach { c ->
            if (AetherCrypto.isValidEcPublicKeyB64(c.publicKeyB64)) {
                trustedContactsMap[c.publicKeyB64] = c
                crypto.computePairwiseBeaconKey(c.publicKeyB64)?.let { key ->
                    pairwiseBeaconKeys[c.publicKeyB64] = key
                }
            }
        }
        emitTrustedContacts()
        reEvaluateNeighborTrust()
    }

    fun verifyOrTrustContact(
        alias: String,
        publicKeyB64: String,
        isQrVerified: Boolean = true
    ): TrustedContact? {
        val cleanPub = publicKeyB64.trim()
        if (cleanPub == crypto.identityPublicKeyB64()) return null
        if (!AetherCrypto.isValidEcPublicKeyB64(cleanPub)) return null
        val fp = AetherCrypto.identityFingerprintForB64(cleanPub) ?: return null
        val cleanAlias = sanitizeRemoteAlias(alias, fp.hashCode())
        val contact = TrustedContact(
            alias = cleanAlias,
            publicKeyB64 = cleanPub,
            fingerprint = fp,
            verifiedAtMs = System.currentTimeMillis(),
            isQrVerified = isQrVerified
        )
        trustedContactsMap[cleanPub] = contact
        crypto.computePairwiseBeaconKey(cleanPub)?.let { key ->
            pairwiseBeaconKeys[cleanPub] = key
        }
        emitTrustedContacts()
        reEvaluateNeighborTrust()
        if (isQrVerified) {
            emitSystemMessage("Contacto verificado: $cleanAlias ($fp)")
        }
        return contact
    }

    fun removeTrustedContact(publicKeyB64: String) {
        trustedContactsMap.remove(publicKeyB64)
        pairwiseBeaconKeys.remove(publicKeyB64)
        emitTrustedContacts()
        reEvaluateNeighborTrust()
    }

    private fun emitTrustedContacts() {
        _trustedContacts.value = trustedContactsMap.values.sortedBy { it.alias.lowercase(Locale.US) }
    }

    private fun hasAliasCollisionWithVerified(alias: String, provenPubKeyB64: String?): Boolean {
        val norm = alias.trim().lowercase(Locale.US)
        if (norm.isEmpty()) return false
        val matchesVerified = trustedContactsMap.values.any {
            it.isQrVerified &&
                it.alias.trim().lowercase(Locale.US) == norm &&
                it.publicKeyB64 != provenPubKeyB64
        }
        if (matchesVerified) return true
        val pinnedTofu = tofuKeysByAlias[norm]
        return pinnedTofu != null && provenPubKeyB64 != null && pinnedTofu != provenPubKeyB64
    }

    private fun reEvaluateNeighborTrust() {
        var changed = false
        for ((nodeId, node) in neighborsMap) {
            val pk = node.identityPublicKeyB64
            val nextStatus = when {
                pk != null && trustedContactsMap[pk]?.isQrVerified == true -> IdentityTrustStatus.VERIFIED
                hasAliasCollisionWithVerified(node.alias, pk) -> IdentityTrustStatus.SPOOF_WARNING
                pk != null -> IdentityTrustStatus.KNOWN_TOFU
                else -> IdentityTrustStatus.UNVERIFIED
            }
            if (nextStatus != node.trustStatus) {
                neighborsMap[nodeId] = node.copy(trustStatus = nextStatus)
                changed = true
            }
        }
        if (changed) emitNeighbors()
    }

    fun addOrUpdateChannel(channel: MeshChannel) {
        channelsMap[channel.channelHash] = channel
        emitChannels()
        emitSystemMessage("Canal activo: ${channel.displayTitle()} (0x${channel.channelHashHex})", channel.channelHash)
        _telemetry.value = buildTelemetry()
    }

    fun removeChannel(channelHash: Short) {
        if (channelHash == AetherCrypto.PUBLIC_CHANNEL_HASH) return
        channelsMap.remove(channelHash)
        emitChannels()
        _telemetry.value = buildTelemetry()
    }

    fun updateAlias(alias: String) {
        val clean = alias.trim().take(24)
        if (clean.isNotEmpty()) {
            nodeAlias = clean
            _telemetry.value = buildTelemetry()
            broadcastBeacon()
        }
    }

    fun updateChannelPassphrase(channelHash: Short, newPassphrase: String): MeshChannel? {
        val clean = newPassphrase.trim()
        if (clean.length < 6) return null
        val existing = channelsMap[channelHash] ?: return null
        return if (existing.isPublic) {
            val updated = existing.copy(passphrase = clean)
            crypto.updateDefaultPassphrase(clean)
            channelsMap[existing.channelHash] = updated
            emitChannels()
            emitSystemMessage("Clave AES-128 del canal Público actualizada (${updated.fingerprintHex})", updated.channelHash)
            _telemetry.value = buildTelemetry()
            updated
        } else {
            channelsMap.remove(channelHash)
            val updated = MeshChannel.createPrivate(existing.name, clean)
            channelsMap[updated.channelHash] = updated
            emitChannels()
            emitSystemMessage("Canal actualizado: ${updated.displayTitle()} (${updated.fingerprintHex})", updated.channelHash)
            _telemetry.value = buildTelemetry()
            updated
        }
    }

    fun rotateIdentityNow() {
        val newId = crypto.rotateIdentity()
        emitSystemMessage("ID efímero rotado: ${AetherCrypto.formatShortId(newId)}")
        _telemetry.value = buildTelemetry()
        broadcastBeacon()
    }

    fun buildBeaconPacket(): AetherPacket {
        val ecdhPub = crypto.getPublicKeyEncoded()
        val json = JSONObject().apply {
            put("alias", nodeAlias)
            put("bat", batteryPercent)
            put("wifi", true)
            put("bridge", isBridgeRelayEnabled)
            put("pk", Base64.getEncoder().encodeToString(ecdhPub))
            if (pairwiseBeaconKeys.isNotEmpty()) {
                val tags = JSONArray()
                pairwiseBeaconKeys.values.take(6).forEach { pairKey ->
                    tags.put(crypto.computeRotatingBeaconTag(pairKey, crypto.ephemeralNodeId, ecdhPub))
                }
                put("ctags", tags)
            }
        }
        return AetherPacket(
            type = PacketType.BEACON,
            ttl = 1,
            channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
            msgId = random.nextInt(),
            srcId = crypto.ephemeralNodeId,
            dstId = AetherPacket.BROADCAST_ID,
            nextHopId = AetherPacket.BROADCAST_ID,
            batteryPct = batteryPercent,
            hopCount = 0,
            flags = 0,
            payload = json.toString().toByteArray(Charsets.UTF_8)
        )
    }

    fun broadcastBeacon() {
        val packet = buildBeaconPacket()
        recordSeen(packet.dedupHash())
        enqueueOutgoing(packet, forceWifiDirect = false)
    }

    fun sendTextMessage(
        text: String,
        destinationId: Int = AetherPacket.BROADCAST_ID,
        channelHash: Short? = AetherCrypto.PUBLIC_CHANNEL_HASH,
        sourceTransport: TransportType? = null
    ): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false

        val isChannelMsg = destinationId == AetherPacket.BROADCAST_ID && channelHash != null
        val targetChannel = if (isChannelMsg) channelsMap[channelHash] ?: MeshChannel.publicDefault() else null
        val headerChannelHash = targetChannel?.channelHash ?: AetherCrypto.PUBLIC_CHANNEL_HASH
        val msgId = random.nextInt()
        val aad = AetherPacket.buildImmutableAad(PacketType.DATA, headerChannelHash, msgId, crypto.ephemeralNodeId, destinationId)
        val shouldAttachProof = !isChannelMsg || (targetChannel != null && !targetChannel.isPublic)

        val json = JSONObject().apply {
            put("alias", nodeAlias)
            put("txt", trimmed)
            put("ts", System.currentTimeMillis())
            if (shouldAttachProof) {
                val authBytes = AetherCrypto.buildCanonicalAuthBytes(
                    PacketType.DATA.code,
                    headerChannelHash,
                    msgId,
                    crypto.ephemeralNodeId,
                    destinationId,
                    trimmed
                )
                put("idpk", crypto.identityPublicKeyB64())
                put("idsig", crypto.signIdentityPayload(authBytes))
            }
        }.toString().toByteArray(Charsets.UTF_8)

        val (encPayload, flags, usedEcdh) = if (isChannelMsg && targetChannel != null) {
            val enc = crypto.encryptWithKey(json, targetChannel.keyBytes, aad)
            Triple(enc, (AetherPacket.FLAG_ENCRYPTED or AetherPacket.FLAG_CHANNEL_SCOPED).toByte(), false)
        } else {
            val (enc, ecdh) = crypto.encryptPrivate(destinationId, json, aad)
            var f = AetherPacket.FLAG_ENCRYPTED
            if (ecdh) f = f or AetherPacket.FLAG_ECDH_PRIVATE
            Triple(enc, f.toByte(), ecdh)
        }

        val bestHop = selectBestNextHop(destinationId)
        val fastWifi = bestHop?.canUseFastTransport() == true && !isChannelMsg
        val finalFlags = if (fastWifi) (flags.toInt() or AetherPacket.FLAG_FAST_TRANSPORT).toByte() else flags

        val frags = fragmentationManager.fragmentMessage(
            type = PacketType.DATA,
            ttl = AetherPacket.DEFAULT_TTL,
            channelHash = headerChannelHash,
            msgId = msgId,
            srcId = crypto.ephemeralNodeId,
            dstId = destinationId,
            nextHopId = bestHop?.nodeId ?: AetherPacket.BROADCAST_ID,
            batteryPct = batteryPercent,
            flags = finalFlags,
            payload = encPayload
        )
        frags.forEach {
            recordSeen(it.dedupHash())
            enqueueOutgoing(it, forceWifiDirect = fastWifi)
        }

        appendMessage(
            MeshMessage(
                id = UUID.randomUUID().toString(),
                msgId = msgId,
                senderId = crypto.ephemeralNodeId,
                senderAlias = nodeAlias,
                destinationId = destinationId,
                channelHash = if (isChannelMsg) headerChannelHash else null,
                isOutgoing = true,
                type = MeshMessageType.TEXT,
                text = trimmed,
                transport = sourceTransport ?: if (fastWifi) TransportType.WIFI_DIRECT else currentBleTransport(),
                hopCount = 0, // P2P directo / origin
                status = DeliveryStatus.SENT,
                isEncrypted = true,
                isEcdhPrivate = usedEcdh,
                trustStatus = IdentityTrustStatus.VERIFIED,
                senderFingerprint = crypto.identityFingerprint(),
                fragmentCount = frags.size,
                byteSize = encPayload.size
            )
        )
        _telemetry.value = buildTelemetry()
        return true
    }

    fun sendGpsPin(
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
        destinationId: Int = AetherPacket.BROADCAST_ID,
        channelHash: Short? = AetherCrypto.PUBLIC_CHANNEL_HASH,
        note: String = ""
    ): Boolean {
        val isChannelMsg = destinationId == AetherPacket.BROADCAST_ID && channelHash != null
        val targetChannel = if (isChannelMsg) channelsMap[channelHash] ?: MeshChannel.publicDefault() else null
        val headerChannelHash = targetChannel?.channelHash ?: AetherCrypto.PUBLIC_CHANNEL_HASH
        val msgId = random.nextInt()
        val aad = AetherPacket.buildImmutableAad(PacketType.GPS_PIN, headerChannelHash, msgId, crypto.ephemeralNodeId, destinationId)
        val shouldAttachProof = !isChannelMsg || (targetChannel != null && !targetChannel.isPublic)

        val json = JSONObject().apply {
            put("alias", nodeAlias)
            put("lat", latitude)
            put("lon", longitude)
            put("acc", accuracyMeters.toDouble())
            put("note", note)
            if (shouldAttachProof) {
                val contentStr = String.format(Locale.US, "%.6f,%.6f|%s", latitude, longitude, note)
                val authBytes = AetherCrypto.buildCanonicalAuthBytes(
                    PacketType.GPS_PIN.code,
                    headerChannelHash,
                    msgId,
                    crypto.ephemeralNodeId,
                    destinationId,
                    contentStr
                )
                put("idpk", crypto.identityPublicKeyB64())
                put("idsig", crypto.signIdentityPayload(authBytes))
            }
        }.toString().toByteArray(Charsets.UTF_8)

        val (encPayload, flags, usedEcdh) = if (isChannelMsg && targetChannel != null) {
            Triple(
                crypto.encryptWithKey(json, targetChannel.keyBytes, aad),
                (AetherPacket.FLAG_ENCRYPTED or AetherPacket.FLAG_CHANNEL_SCOPED).toByte(),
                false
            )
        } else {
            val (enc, ecdh) = crypto.encryptPrivate(destinationId, json, aad)
            var f = AetherPacket.FLAG_ENCRYPTED
            if (ecdh) f = f or AetherPacket.FLAG_ECDH_PRIVATE
            Triple(enc, f.toByte(), ecdh)
        }
        val frags = fragmentationManager.fragmentMessage(
            type = PacketType.GPS_PIN,
            ttl = AetherPacket.DEFAULT_TTL,
            channelHash = headerChannelHash,
            msgId = msgId,
            srcId = crypto.ephemeralNodeId,
            dstId = destinationId,
            nextHopId = selectBestNextHop(destinationId)?.nodeId ?: AetherPacket.BROADCAST_ID,
            batteryPct = batteryPercent,
            flags = flags,
            payload = encPayload
        )
        frags.forEach {
            recordSeen(it.dedupHash())
            enqueueOutgoing(it, forceWifiDirect = false)
        }

        appendMessage(
            MeshMessage(
                id = UUID.randomUUID().toString(),
                msgId = msgId,
                senderId = crypto.ephemeralNodeId,
                senderAlias = nodeAlias,
                destinationId = destinationId,
                channelHash = if (isChannelMsg) headerChannelHash else null,
                isOutgoing = true,
                type = MeshMessageType.GPS_PIN,
                text = note.ifEmpty { String.format("%.5f, %.5f", latitude, longitude) },
                transport = currentBleTransport(),
                hopCount = 0,
                status = DeliveryStatus.SENT,
                isEncrypted = true,
                isEcdhPrivate = usedEcdh,
                trustStatus = IdentityTrustStatus.VERIFIED,
                senderFingerprint = crypto.identityFingerprint(),
                latitude = latitude,
                longitude = longitude,
                accuracyMeters = accuracyMeters,
                fragmentCount = frags.size,
                byteSize = encPayload.size
            )
        )
        _telemetry.value = buildTelemetry()
        return true
    }

    fun sendVoiceClip(
        encodedAdpcmBytes: ByteArray,
        durationMs: Long,
        waveform: List<Float>,
        destinationId: Int
    ): Boolean {
        if (destinationId == AetherPacket.BROADCAST_ID || encodedAdpcmBytes.isEmpty()) return false
        val peer = neighborsMap[destinationId]
        val useWifiDirect = peer?.canUseFastTransport() == true

        val envelope = ByteBuffer.allocate(8 + encodedAdpcmBytes.size).order(ByteOrder.BIG_ENDIAN)
            .putInt(durationMs.toInt())
            .putInt(encodedAdpcmBytes.size)
            .put(encodedAdpcmBytes)
            .array()

        val msgId = random.nextInt()
        val aad = AetherPacket.buildImmutableAad(PacketType.VOICE_CLIP, AetherCrypto.PUBLIC_CHANNEL_HASH, msgId, crypto.ephemeralNodeId, destinationId)
        val (encrypted, usedEcdh) = crypto.encryptPrivate(destinationId, envelope, aad)
        var flags = AetherPacket.FLAG_ENCRYPTED
        if (usedEcdh) flags = flags or AetherPacket.FLAG_ECDH_PRIVATE
        if (useWifiDirect) flags = flags or AetherPacket.FLAG_FAST_TRANSPORT
        val nextHop = selectBestNextHop(destinationId)
        val frags = fragmentationManager.fragmentMessage(
            type = PacketType.VOICE_CLIP,
            ttl = AetherPacket.DEFAULT_TTL,
            channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
            msgId = msgId,
            srcId = crypto.ephemeralNodeId,
            dstId = destinationId,
            nextHopId = nextHop?.nodeId ?: AetherPacket.BROADCAST_ID,
            batteryPct = batteryPercent,
            flags = flags.toByte(),
            payload = encrypted
        )
        frags.forEach {
            recordSeen(it.dedupHash())
            enqueueOutgoing(it, forceWifiDirect = useWifiDirect)
        }

        appendMessage(
            MeshMessage(
                id = UUID.randomUUID().toString(),
                msgId = msgId,
                senderId = crypto.ephemeralNodeId,
                senderAlias = nodeAlias,
                destinationId = destinationId,
                channelHash = null,
                isOutgoing = true,
                type = MeshMessageType.VOICE_CLIP,
                text = "Nota ADPCM (${String.format("%.1fs", durationMs / 1000f)})",
                transport = if (useWifiDirect) TransportType.WIFI_DIRECT else currentBleTransport(),
                hopCount = 0,
                status = DeliveryStatus.SENT,
                isEncrypted = true,
                isEcdhPrivate = usedEcdh,
                audioBytes = encodedAdpcmBytes,
                audioDurationMs = durationMs,
                waveform = waveform,
                fragmentCount = frags.size,
                byteSize = encodedAdpcmBytes.size
            )
        )
        _telemetry.value = buildTelemetry()
        return true
    }

    fun sendMicroImage(compressedWebpBytes: ByteArray, destinationId: Int): Boolean {
        if (destinationId == AetherPacket.BROADCAST_ID || compressedWebpBytes.isEmpty()) return false
        val peer = neighborsMap[destinationId]
        val useWifiDirect = peer?.canUseFastTransport() == true

        val msgId = random.nextInt()
        val aad = AetherPacket.buildImmutableAad(PacketType.IMAGE_MICRO, AetherCrypto.PUBLIC_CHANNEL_HASH, msgId, crypto.ephemeralNodeId, destinationId)
        val (encrypted, usedEcdh) = crypto.encryptPrivate(destinationId, compressedWebpBytes, aad)
        var flags = AetherPacket.FLAG_ENCRYPTED
        if (usedEcdh) flags = flags or AetherPacket.FLAG_ECDH_PRIVATE
        if (useWifiDirect) flags = flags or AetherPacket.FLAG_FAST_TRANSPORT

        val nextHop = selectBestNextHop(destinationId)
        val frags = fragmentationManager.fragmentMessage(
            type = PacketType.IMAGE_MICRO,
            ttl = AetherPacket.DEFAULT_TTL,
            channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
            msgId = msgId,
            srcId = crypto.ephemeralNodeId,
            dstId = destinationId,
            nextHopId = nextHop?.nodeId ?: AetherPacket.BROADCAST_ID,
            batteryPct = batteryPercent,
            flags = flags.toByte(),
            payload = encrypted
        )
        frags.forEach {
            recordSeen(it.dedupHash())
            enqueueOutgoing(it, forceWifiDirect = useWifiDirect)
        }

        appendMessage(
            MeshMessage(
                id = UUID.randomUUID().toString(),
                msgId = msgId,
                senderId = crypto.ephemeralNodeId,
                senderAlias = nodeAlias,
                destinationId = destinationId,
                channelHash = null,
                isOutgoing = true,
                type = MeshMessageType.IMAGE_MICRO,
                text = "Micro-Imagen (${compressedWebpBytes.size} B)",
                transport = if (useWifiDirect) TransportType.WIFI_DIRECT else currentBleTransport(),
                hopCount = 0,
                status = DeliveryStatus.SENT,
                isEncrypted = true,
                isEcdhPrivate = usedEcdh,
                imageBytes = compressedWebpBytes,
                fragmentCount = frags.size,
                byteSize = compressedWebpBytes.size
            )
        )
        _telemetry.value = buildTelemetry()
        return true
    }

    /**
     * Records an outgoing HD WEBP image sent directly over Wi-Fi Direct TCP (bypassing 32-frag BLE cap).
     */
    fun recordOutgoingWifiDirectImage(
        imageBytes: ByteArray,
        destinationId: Int,
        msgId: Int,
        usedEcdh: Boolean
    ) {
        appendMessage(
            MeshMessage(
                id = UUID.randomUUID().toString(),
                msgId = msgId,
                senderId = crypto.ephemeralNodeId,
                senderAlias = nodeAlias,
                destinationId = destinationId,
                channelHash = null,
                isOutgoing = true,
                type = MeshMessageType.IMAGE_MICRO,
                text = "Imagen HD Wi-Fi (${imageBytes.size / 1024} KB)",
                transport = TransportType.WIFI_DIRECT,
                hopCount = 0,
                status = DeliveryStatus.SENT,
                isEncrypted = true,
                isEcdhPrivate = usedEcdh,
                imageBytes = imageBytes,
                fragmentCount = 1,
                byteSize = imageBytes.size
            )
        )
        _telemetry.value = buildTelemetry()
    }

    /**
     * Receives an ECDH-encrypted HD WEBP image frame directly over Wi-Fi Direct TCP.
     */
    fun onWifiDirectHdImageReceived(msgId: Int, srcId: Int, dstId: Int, encryptedPayload: ByteArray) {
        if (!crypto.matchesLocalId(dstId) && dstId != AetherPacket.BROADCAST_ID) return
        val aad = AetherPacket.buildImmutableAad(PacketType.IMAGE_MICRO, AetherCrypto.PUBLIC_CHANNEL_HASH, msgId, srcId, dstId)
        val decrypted = crypto.decryptPrivate(srcId, encryptedPayload, aad) ?: return
        if (decrypted.isEmpty()) return
        appendMessage(
            MeshMessage(
                id = UUID.randomUUID().toString(),
                msgId = msgId,
                senderId = srcId,
                senderAlias = aliasOf(srcId),
                destinationId = dstId,
                channelHash = null,
                isOutgoing = false,
                type = MeshMessageType.IMAGE_MICRO,
                text = "Imagen HD Wi-Fi (${decrypted.size / 1024} KB)",
                transport = TransportType.WIFI_DIRECT,
                hopCount = 0,
                status = DeliveryStatus.DELIVERED,
                isEncrypted = true,
                isEcdhPrivate = crypto.hasSharedKeyForPeer(srcId),
                imageBytes = decrypted,
                fragmentCount = 1,
                byteSize = decrypted.size
            )
        )
        _telemetry.value = buildTelemetry()
    }

    fun sendSosAlert(latitude: Double? = null, longitude: Double? = null) {
        tokenBucket.tryConsume(1.0, isSosBypass = true)
        val json = JSONObject().apply {
            put("alias", nodeAlias)
            put("msg", "ALERTA SOS DE EMERGENCIA")
            if (latitude != null && longitude != null) {
                put("lat", latitude)
                put("lon", longitude)
            }
            put("bat", batteryPercent)
        }.toString().toByteArray(Charsets.UTF_8)

        val pubKey = channelsMap[AetherCrypto.PUBLIC_CHANNEL_HASH]?.keyBytes
            ?: AetherCrypto.deriveChannelKey(AetherCrypto.DEFAULT_PUBLIC_PASSPHRASE)
        val msgId = random.nextInt()
        val aad = AetherPacket.buildImmutableAad(PacketType.SOS, AetherCrypto.PUBLIC_CHANNEL_HASH, msgId, crypto.ephemeralNodeId, AetherPacket.BROADCAST_ID)
        val encrypted = crypto.encryptWithKey(json, pubKey, aad)

        val packet = AetherPacket(
            type = PacketType.SOS,
            ttl = 7,
            channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
            msgId = msgId,
            srcId = crypto.ephemeralNodeId,
            dstId = AetherPacket.BROADCAST_ID,
            nextHopId = AetherPacket.BROADCAST_ID,
            batteryPct = batteryPercent,
            hopCount = 0,
            flags = (AetherPacket.FLAG_ENCRYPTED or AetherPacket.FLAG_SOS_PRIORITY).toByte(),
            payload = encrypted
        )

        recordSeen(packet.dedupHash())
        txCount.incrementAndGet()

        appendMessage(
            MeshMessage(
                id = UUID.randomUUID().toString(),
                msgId = msgId,
                senderId = crypto.ephemeralNodeId,
                senderAlias = nodeAlias,
                destinationId = AetherPacket.BROADCAST_ID,
                channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
                isOutgoing = true,
                type = MeshMessageType.SOS,
                text = "SOS · Asistencia inmediata requerida",
                transport = currentBleTransport(),
                hopCount = 0,
                status = DeliveryStatus.SENT,
                isEncrypted = true,
                latitude = latitude,
                longitude = longitude
            )
        )
        _outgoingFrames.tryEmit(OutgoingFrame.Broadcast(packet, preferFastTransport = true))
        _telemetry.value = buildTelemetry()
    }

    fun sendRouteRequest(destinationId: Int) {
        if (destinationId == AetherPacket.BROADCAST_ID || crypto.matchesLocalId(destinationId)) return
        lastRreqSentMs[destinationId] = System.currentTimeMillis()
        val pkt = AetherPacket(
            type = PacketType.RREQ,
            ttl = AetherPacket.DEFAULT_TTL,
            channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
            msgId = random.nextInt(),
            srcId = crypto.ephemeralNodeId,
            dstId = destinationId,
            nextHopId = AetherPacket.BROADCAST_ID,
            batteryPct = batteryPercent,
            payload = encodeForwarderPayload(crypto.ephemeralNodeId)
        )
        recordSeen(pkt.dedupHash())
        enqueueOutgoing(pkt, forceWifiDirect = false)
    }

    private fun triggerDiscoveryIfNeeded(destinationId: Int) {
        if (destinationId == AetherPacket.BROADCAST_ID || crypto.matchesLocalId(destinationId)) return
        val now = System.currentTimeMillis()
        val last = lastRreqSentMs[destinationId] ?: 0L
        if (now - last >= RREQ_COOLDOWN_MS) {
            sendRouteRequest(destinationId)
        }
    }

    private fun sendSelectiveAck(dstId: Int, targetMsgId: Int, channelHash: Short, missingMask: Int) {
        val ack = AetherPacket(
            type = PacketType.ACK_SELECTIVE,
            ttl = 5,
            channelHash = channelHash,
            msgId = random.nextInt(),
            srcId = crypto.ephemeralNodeId,
            dstId = dstId,
            nextHopId = selectBestNextHop(dstId)?.nodeId ?: AetherPacket.BROADCAST_ID,
            batteryPct = batteryPercent,
            payload = fragmentationManager.buildSelectiveAckPayload(targetMsgId, missingMask)
        )
        recordSeen(ack.dedupHash())
        enqueueOutgoing(ack, forceWifiDirect = false)
    }

    private fun enqueueOutgoing(packet: AetherPacket, forceWifiDirect: Boolean) {
        val frame = if (packet.isBroadcast) {
            OutgoingFrame.Broadcast(packet, preferFastTransport = forceWifiDirect)
        } else {
            val nextHop = selectBestNextHop(packet.dstId)?.nodeId ?: packet.nextHopId
            OutgoingFrame.Unicast(packet, nextHop, preferFastTransport = forceWifiDirect)
        }

        when (packet.priorityLevel()) {
            0 -> {
                txCount.incrementAndGet()
                _outgoingFrames.tryEmit(frame)
            }
            1 -> {
                if (tokenBucket.tryConsume(1.0, isSosBypass = false)) {
                    txCount.incrementAndGet()
                    _outgoingFrames.tryEmit(frame)
                } else {
                    tokenBucket.enqueuePriority1(frame)
                }
            }
            else -> {
                if (forceWifiDirect) {
                    txCount.incrementAndGet()
                    _outgoingFrames.tryEmit(frame)
                } else {
                    tokenBucket.enqueuePriority2(frame)
                }
            }
        }
    }

    fun onPacketReceived(rawBytes: ByteArray, rssi: Int, transport: TransportType, bluetoothAddress: String? = null) {
        val packet = AetherPacket.fromByteArray(rawBytes) ?: return
        onPacketReceived(packet, rssi, transport, bluetoothAddress)
    }

    fun onPacketReceived(packet: AetherPacket, rssi: Int, transport: TransportType, bluetoothAddress: String? = null) {
        if (crypto.matchesLocalId(packet.srcId)) return
        val hash = packet.dedupHash()

        pendingRelays.remove(hash)?.let {
            it.cancel()
            suppressedRelaysCount.incrementAndGet()
        }

        if (!recordSeen(hash)) {
            deduplicatedCount.incrementAndGet()
            return
        }

        rxCount.incrementAndGet()
        if (packet.hopCount == 0) {
            updateNeighborFromPacket(packet, rssi, transport, bluetoothAddress)
            updateRouteCache(packet.srcId, packet.srcId, 0)
        } else {
            decodeForwarderPayload(packet)?.let { forwarderId ->
                if (forwarderId != AetherPacket.BROADCAST_ID && !crypto.matchesLocalId(forwarderId)) {
                    neighborsMap.putIfAbsent(
                        forwarderId,
                        NeighborNode(
                            nodeId = forwarderId,
                            alias = "Peer-${AetherCrypto.formatShortId(forwarderId).take(4)}",
                            rssi = rssi,
                            batteryPercent = packet.batteryPct,
                            lastSeenMs = System.currentTimeMillis(),
                            transportType = transport,
                            bluetoothAddress = bluetoothAddress
                        )
                    )
                    emitNeighbors()
                }
                updateRouteCache(packet.srcId, forwarderId, packet.hopCount)
            }
        }

        // Check if this packet belongs to a foreign encrypted channel we have NOT joined
        val isForeignChannel = packet.isChannelScoped && !channelsMap.containsKey(packet.channelHash)
        if (isForeignChannel) {
            val isDirectedToOther = !packet.isBroadcast && packet.nextHopId != AetherPacket.BROADCAST_ID && !crypto.matchesLocalId(packet.nextHopId)
            if (isDirectedToOther && !packet.isSosPriority) {
                suppressedRelaysCount.incrementAndGet()
            } else if ((isBridgeRelayEnabled || packet.isSosPriority) && packet.ttl > 1) {
                scheduleSmartRelay(packet, rssi, isBlindBridge = true)
            }
            maybeEmitTelemetryOnRx()
            return
        }

        val isDirectToUs = !packet.isBroadcast && crypto.matchesLocalId(packet.dstId)
        val isForUs = packet.isBroadcast || isDirectToUs

        when (packet.type) {
            PacketType.BEACON -> handleBeacon(packet, rssi, transport, bluetoothAddress)
            PacketType.RREQ -> handleRouteRequest(packet)
            PacketType.RREP -> handleRouteReply(packet)
            PacketType.ACK_SELECTIVE -> if (isForUs) handleSelectiveAck(packet)
            PacketType.SOS -> handleSos(packet, transport)
            PacketType.DATA -> if (isForUs) {
                fragmentationManager.onFragmentReceived(packet)?.let {
                    if (handleDataMessage(packet, it, transport) && isDirectToUs && !packet.isFragmented) {
                        sendSingleFragmentAck(packet)
                    }
                }
            }
            PacketType.GPS_PIN -> if (isForUs) {
                fragmentationManager.onFragmentReceived(packet)?.let {
                    if (handleGpsPin(packet, it, transport) && isDirectToUs && !packet.isFragmented) {
                        sendSingleFragmentAck(packet)
                    }
                }
            }
            PacketType.VOICE_CLIP -> if (isForUs) {
                fragmentationManager.onFragmentReceived(packet)?.let {
                    if (handleVoiceClip(packet, it, transport) && isDirectToUs && !packet.isFragmented) {
                        sendSingleFragmentAck(packet)
                    }
                }
            }
            PacketType.IMAGE_MICRO -> if (isForUs) {
                fragmentationManager.onFragmentReceived(packet)?.let {
                    if (handleMicroImage(packet, it, transport) && isDirectToUs && !packet.isFragmented) {
                        sendSingleFragmentAck(packet)
                    }
                }
            }
        }

        val shouldRelay = (!isDirectToUs) && packet.ttl > 1 && packet.type != PacketType.BEACON &&
            !(packet.type == PacketType.RREQ && isDirectToUs)
        if (shouldRelay && (isBridgeRelayEnabled || packet.isSosPriority)) {
            val isDirectedToOther = !packet.isBroadcast &&
                packet.nextHopId != AetherPacket.BROADCAST_ID &&
                !crypto.matchesLocalId(packet.nextHopId) &&
                !packet.isSosPriority
            if (isDirectedToOther) {
                suppressedRelaysCount.incrementAndGet()
            } else {
                scheduleSmartRelay(packet, rssi, isBlindBridge = !isForUs)
            }
        }
        maybeEmitTelemetryOnRx()
    }

    private fun sendSingleFragmentAck(packet: AetherPacket) {
        fragmentationManager.selectiveAcksSent.incrementAndGet()
        sendSelectiveAck(packet.srcId, packet.msgId, packet.channelHash, 0)
    }

    fun submitFromWebPortal(senderName: String, messageText: String) {
        val cleanName = senderName.trim().ifEmpty { "Invitado-Web" }.take(20)
        val cleanText = messageText.trim().take(400)
        if (cleanText.isEmpty()) return
        sendTextMessage(
            text = "[$cleanName] $cleanText",
            destinationId = AetherPacket.BROADCAST_ID,
            channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
            sourceTransport = TransportType.WEB_PORTAL
        )
    }

    private fun handleBeacon(packet: AetherPacket, rssi: Int, transport: TransportType, bluetoothAddress: String?) {
        runCatching {
            val json = JSONObject(packet.payload.toString(Charsets.UTF_8))
            val alias = sanitizeRemoteAlias(json.optString("alias", ""), packet.srcId)
            val bat = json.optInt("bat", packet.batteryPct)
            val wifiCap = json.optBoolean("wifi", false)
            val pkB64 = json.optString("pk", "")
            val pkBytes = if (pkB64.isNotEmpty()) Base64.getDecoder().decode(pkB64) else ByteArray(0)
            var hasKey = crypto.hasSharedKeyForPeer(packet.srcId)
            if (pkBytes.isNotEmpty()) {
                hasKey = crypto.registerPeerPublicKey(packet.srcId, pkBytes) || hasKey
            }

            // Verify rotating pairwise HMAC beacon tags (privacy-preserving anti-spoofing)
            val ctags = json.optJSONArray("ctags")
            var matchedContact: TrustedContact? = null
            if (ctags != null && pkBytes.isNotEmpty()) {
                val candidateList = (0 until ctags.length()).mapNotNull { idx ->
                    ctags.optString(idx, "").takeIf { it.isNotEmpty() }
                }
                if (candidateList.isNotEmpty()) {
                    outer@ for ((contactPub, pairKey) in pairwiseBeaconKeys) {
                        for (tag in candidateList) {
                            if (crypto.verifyRotatingBeaconTag(pairKey, packet.srcId, pkBytes, tag)) {
                                matchedContact = trustedContactsMap[contactPub]
                                break@outer
                            }
                        }
                    }
                }
            }

            val existing = neighborsMap[packet.srcId]
            val resolvedPub = matchedContact?.publicKeyB64 ?: existing?.identityPublicKeyB64
            val resolvedFp = matchedContact?.fingerprint ?: existing?.identityFingerprint
            val resolvedTrust = when {
                matchedContact?.isQrVerified == true -> IdentityTrustStatus.VERIFIED
                resolvedPub != null && trustedContactsMap[resolvedPub]?.isQrVerified == true -> IdentityTrustStatus.VERIFIED
                hasAliasCollisionWithVerified(alias, resolvedPub) -> IdentityTrustStatus.SPOOF_WARNING
                resolvedPub != null -> IdentityTrustStatus.KNOWN_TOFU
                else -> IdentityTrustStatus.UNVERIFIED
            }

            neighborsMap[packet.srcId] = (existing ?: NeighborNode(packet.srcId, alias, rssi)).copy(
                alias = matchedContact?.alias ?: alias,
                rssi = rssi,
                batteryPercent = bat,
                lastSeenMs = System.currentTimeMillis(),
                transportType = transport,
                hasEcdhKey = hasKey,
                wifiDirectCapable = wifiCap,
                bluetoothAddress = bluetoothAddress ?: existing?.bluetoothAddress,
                trustStatus = resolvedTrust,
                identityFingerprint = resolvedFp,
                identityPublicKeyB64 = resolvedPub
            )
            emitNeighbors()
        }
    }

    private fun handleRouteRequest(packet: AetherPacket) {
        val reverseNextHop = decodeForwarderPayload(packet) ?: if (packet.hopCount == 0) packet.srcId else AetherPacket.BROADCAST_ID
        if (reverseNextHop != AetherPacket.BROADCAST_ID) {
            updateRouteCache(packet.srcId, reverseNextHop, packet.hopCount)
        }
        if (crypto.matchesLocalId(packet.dstId)) {
            val reply = AetherPacket(
                type = PacketType.RREP,
                ttl = AetherPacket.DEFAULT_TTL,
                channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
                msgId = random.nextInt(),
                srcId = crypto.ephemeralNodeId,
                dstId = packet.srcId,
                nextHopId = selectBestNextHop(packet.srcId, allowDiscovery = false)?.nodeId ?: reverseNextHop,
                batteryPct = batteryPercent,
                payload = encodeForwarderPayload(crypto.ephemeralNodeId)
            )
            recordSeen(reply.dedupHash())
            enqueueOutgoing(reply, forceWifiDirect = false)
        }
    }

    private fun handleRouteReply(packet: AetherPacket) {
        val forwarderId = decodeForwarderPayload(packet) ?: if (packet.hopCount == 0) packet.srcId else return
        updateRouteCache(packet.srcId, forwarderId, packet.hopCount)
    }

    private fun handleSelectiveAck(packet: AetherPacket) {
        if (packet.payload.size < 4) return
        val targetMsgId = ByteBuffer.wrap(packet.payload).order(ByteOrder.BIG_ENDIAN).int
        val complete = fragmentationManager.onSelectiveAckReceived(packet.payload)
        if (complete) {
            _messages.update { current ->
                current.map { msg ->
                    if (msg.msgId == targetMsgId) msg.copy(status = DeliveryStatus.DELIVERED) else msg
                }
            }
        }
    }

    private fun resolveIncomingSenderTrust(
        packet: AetherPacket,
        alias: String,
        idpk: String,
        idsig: String,
        canonicalContent: String
    ): Pair<IdentityTrustStatus, String?>? {
        if (idpk.isNotEmpty() || idsig.isNotEmpty()) {
            val authBytes = AetherCrypto.buildCanonicalAuthBytes(
                packet.type.code,
                packet.channelHash,
                packet.msgId,
                packet.srcId,
                packet.dstId,
                canonicalContent
            )
            if (!AetherCrypto.verifyIdentitySignature(idpk, authBytes, idsig)) {
                return null // Forged or corrupted ECDSA signature -> drop packet
            }
            val fp = AetherCrypto.identityFingerprintForB64(idpk) ?: return null
            val trusted = trustedContactsMap[idpk]
            val normAlias = alias.trim().lowercase(Locale.US)
            val trustStatus = when {
                trusted?.isQrVerified == true -> IdentityTrustStatus.VERIFIED
                hasAliasCollisionWithVerified(alias, idpk) -> IdentityTrustStatus.SPOOF_WARNING
                else -> {
                    tofuKeysByAlias.putIfAbsent(normAlias, idpk)
                    IdentityTrustStatus.KNOWN_TOFU
                }
            }
            neighborsMap[packet.srcId]?.let { existing ->
                val upgradedStatus = if (trustStatus == IdentityTrustStatus.SPOOF_WARNING) {
                    IdentityTrustStatus.SPOOF_WARNING
                } else if (existing.trustStatus == IdentityTrustStatus.VERIFIED || trustStatus == IdentityTrustStatus.VERIFIED) {
                    IdentityTrustStatus.VERIFIED
                } else {
                    trustStatus
                }
                neighborsMap[packet.srcId] = existing.copy(
                    trustStatus = upgradedStatus,
                    identityFingerprint = fp,
                    identityPublicKeyB64 = idpk
                )
                emitNeighbors()
            }
            return trustStatus to fp
        }

        val status = if (hasAliasCollisionWithVerified(alias, null)) {
            IdentityTrustStatus.SPOOF_WARNING
        } else {
            IdentityTrustStatus.UNVERIFIED
        }
        return status to null
    }

    private fun handleDataMessage(packet: AetherPacket, fullPayload: ByteArray, transport: TransportType): Boolean {
        val decrypted = decryptIncoming(packet, fullPayload) ?: return false
        return runCatching {
            val json = JSONObject(decrypted.toString(Charsets.UTF_8))
            val text = json.optString("txt", "")
            if (text.isBlank()) return false
            val senderAlias = sanitizeRemoteAlias(json.optString("alias", aliasOf(packet.srcId)), packet.srcId)
            val idpk = json.optString("idpk", "")
            val idsig = json.optString("idsig", "")
            val (trustStatus, senderFp) = resolveIncomingSenderTrust(
                packet = packet,
                alias = senderAlias,
                idpk = idpk,
                idsig = idsig,
                canonicalContent = text
            ) ?: return false

            appendMessage(
                MeshMessage(
                    id = UUID.randomUUID().toString(),
                    msgId = packet.msgId,
                    senderId = packet.srcId,
                    senderAlias = senderAlias,
                    destinationId = packet.dstId,
                    channelHash = if (packet.isChannelScoped) packet.channelHash else null,
                    isOutgoing = false,
                    type = MeshMessageType.TEXT,
                    text = text,
                    transport = transport,
                    hopCount = packet.hopCount, // 0 = P2P directo, >0 = malla
                    status = DeliveryStatus.DELIVERED,
                    isEncrypted = packet.isEncrypted,
                    isEcdhPrivate = packet.isEcdhPrivate,
                    trustStatus = trustStatus,
                    senderFingerprint = senderFp,
                    fragmentCount = packet.totalFrags,
                    byteSize = fullPayload.size
                )
            )
            true
        }.getOrDefault(false)
    }

    private fun handleGpsPin(packet: AetherPacket, fullPayload: ByteArray, transport: TransportType): Boolean {
        val decrypted = decryptIncoming(packet, fullPayload) ?: return false
        return runCatching {
            val json = JSONObject(decrypted.toString(Charsets.UTF_8))
            val lat = json.getDouble("lat")
            val lon = json.getDouble("lon")
            val acc = json.optDouble("acc", 10.0).toFloat()
            val note = json.optString("note", "")
            val senderAlias = sanitizeRemoteAlias(json.optString("alias", aliasOf(packet.srcId)), packet.srcId)
            val idpk = json.optString("idpk", "")
            val idsig = json.optString("idsig", "")
            val canonicalGps = String.format(Locale.US, "%.6f,%.6f|%s", lat, lon, note)
            val (trustStatus, senderFp) = resolveIncomingSenderTrust(
                packet = packet,
                alias = senderAlias,
                idpk = idpk,
                idsig = idsig,
                canonicalContent = canonicalGps
            ) ?: return false

            neighborsMap[packet.srcId]?.let {
                neighborsMap[packet.srcId] = it.copy(lastLatitude = lat, lastLongitude = lon)
                emitNeighbors()
            }
            appendMessage(
                MeshMessage(
                    id = UUID.randomUUID().toString(),
                    msgId = packet.msgId,
                    senderId = packet.srcId,
                    senderAlias = senderAlias,
                    destinationId = packet.dstId,
                    channelHash = if (packet.isChannelScoped) packet.channelHash else null,
                    isOutgoing = false,
                    type = MeshMessageType.GPS_PIN,
                    text = note.ifEmpty { String.format("%.5f, %.5f", lat, lon) },
                    transport = transport,
                    hopCount = packet.hopCount,
                    status = DeliveryStatus.DELIVERED,
                    isEncrypted = packet.isEncrypted,
                    isEcdhPrivate = packet.isEcdhPrivate,
                    trustStatus = trustStatus,
                    senderFingerprint = senderFp,
                    latitude = lat,
                    longitude = lon,
                    accuracyMeters = acc,
                    fragmentCount = packet.totalFrags,
                    byteSize = fullPayload.size
                )
            )
            true
        }.getOrDefault(false)
    }

    private fun handleVoiceClip(packet: AetherPacket, fullPayload: ByteArray, transport: TransportType): Boolean {
        val decrypted = crypto.decryptPrivate(packet.srcId, fullPayload, packet.immutableAad()) ?: return false
        if (decrypted.size < 8) return false
        return runCatching {
            val buf = ByteBuffer.wrap(decrypted).order(ByteOrder.BIG_ENDIAN)
            val durationMs = buf.int.toLong().coerceIn(250L, 6_000L)
            val audioLen = buf.int.coerceIn(0, decrypted.size - 8)
            val audioBytes = ByteArray(audioLen)
            buf.get(audioBytes)
            val wf = List(18) { i ->
                val b = audioBytes.getOrNull((i * audioBytes.size) / 18)?.toInt()?.and(0x0F) ?: 5
                0.18f + (b / 15f) * 0.78f
            }
            appendMessage(
                MeshMessage(
                    id = UUID.randomUUID().toString(),
                    msgId = packet.msgId,
                    senderId = packet.srcId,
                    senderAlias = aliasOf(packet.srcId),
                    destinationId = packet.dstId,
                    channelHash = null,
                    isOutgoing = false,
                    type = MeshMessageType.VOICE_CLIP,
                    text = "Nota ADPCM (${String.format("%.1fs", durationMs / 1000f)})",
                    transport = transport,
                    hopCount = packet.hopCount,
                    status = DeliveryStatus.DELIVERED,
                    isEncrypted = true,
                    isEcdhPrivate = packet.isEcdhPrivate,
                    audioBytes = audioBytes,
                    audioDurationMs = durationMs,
                    waveform = wf,
                    fragmentCount = packet.totalFrags,
                    byteSize = audioBytes.size
                )
            )
            true
        }.getOrDefault(false)
    }

    private fun handleMicroImage(packet: AetherPacket, fullPayload: ByteArray, transport: TransportType): Boolean {
        val decrypted = crypto.decryptPrivate(packet.srcId, fullPayload, packet.immutableAad()) ?: return false
        if (decrypted.isEmpty()) return false
        appendMessage(
            MeshMessage(
                id = UUID.randomUUID().toString(),
                msgId = packet.msgId,
                senderId = packet.srcId,
                senderAlias = aliasOf(packet.srcId),
                destinationId = packet.dstId,
                channelHash = null,
                isOutgoing = false,
                type = MeshMessageType.IMAGE_MICRO,
                text = "Micro-Imagen (${decrypted.size} B)",
                transport = transport,
                hopCount = packet.hopCount,
                status = DeliveryStatus.DELIVERED,
                isEncrypted = true,
                isEcdhPrivate = packet.isEcdhPrivate,
                imageBytes = decrypted,
                fragmentCount = packet.totalFrags,
                byteSize = decrypted.size
            )
        )
        return true
    }

    private fun handleSos(packet: AetherPacket, transport: TransportType) {
        val pubKey = channelsMap[AetherCrypto.PUBLIC_CHANNEL_HASH]?.keyBytes ?: return
        val decrypted = crypto.decryptWithKey(packet.payload, pubKey, packet.immutableAad()) ?: return
        runCatching {
            val json = JSONObject(decrypted.toString(Charsets.UTF_8))
            val senderAlias = sanitizeRemoteAlias(json.optString("alias", aliasOf(packet.srcId)), packet.srcId)
            val neighbor = neighborsMap[packet.srcId]
            val sosTrust = when {
                neighbor?.trustStatus == IdentityTrustStatus.VERIFIED -> IdentityTrustStatus.VERIFIED
                hasAliasCollisionWithVerified(senderAlias, neighbor?.identityPublicKeyB64) -> IdentityTrustStatus.SPOOF_WARNING
                else -> neighbor?.trustStatus ?: IdentityTrustStatus.UNVERIFIED
            }
            val msg = MeshMessage(
                id = UUID.randomUUID().toString(),
                msgId = packet.msgId,
                senderId = packet.srcId,
                senderAlias = senderAlias,
                destinationId = AetherPacket.BROADCAST_ID,
                channelHash = AetherCrypto.PUBLIC_CHANNEL_HASH,
                isOutgoing = false,
                type = MeshMessageType.SOS,
                text = json.optString("msg", "ALERTA SOS"),
                transport = transport,
                hopCount = packet.hopCount,
                status = DeliveryStatus.DELIVERED,
                isEncrypted = true,
                trustStatus = sosTrust,
                senderFingerprint = neighbor?.identityFingerprint,
                latitude = if (json.has("lat")) json.getDouble("lat") else null,
                longitude = if (json.has("lon")) json.getDouble("lon") else null
            )
            appendMessage(msg)
            _sosAlerts.tryEmit(msg)
        }
    }

    private fun decryptIncoming(packet: AetherPacket, payload: ByteArray): ByteArray? {
        if (!packet.isEncrypted) return payload
        val aad = packet.immutableAad()
        return if (packet.isChannelScoped) {
            val ch = channelsMap[packet.channelHash] ?: return null
            crypto.decryptWithKey(payload, ch.keyBytes, aad)
        } else if (!packet.isBroadcast) {
            crypto.decryptPrivate(packet.srcId, payload, aad)
        } else {
            val pubKey = channelsMap[AetherCrypto.PUBLIC_CHANNEL_HASH]?.keyBytes ?: return null
            crypto.decryptWithKey(payload, pubKey, aad)
        }
    }

    private fun encodeForwarderPayload(forwarderId: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(forwarderId).array()

    private fun decodeForwarderPayload(packet: AetherPacket): Int? {
        if ((packet.type != PacketType.RREQ && packet.type != PacketType.RREP) || packet.payload.size < 4) return null
        return ByteBuffer.wrap(packet.payload).order(ByteOrder.BIG_ENDIAN).int
    }

    private fun scheduleSmartRelay(packet: AetherPacket, rssi: Int, isBlindBridge: Boolean) {
        val resolvedNextHop = if (packet.isBroadcast) {
            AetherPacket.BROADCAST_ID
        } else {
            selectBestNextHop(packet.dstId, allowDiscovery = false)?.nodeId ?: AetherPacket.BROADCAST_ID
        }
        val baseRelay = packet.copyForRelay(newNextHopId = resolvedNextHop)
        val relayPacket = if (packet.type == PacketType.RREQ || packet.type == PacketType.RREP) {
            baseRelay.copy(payload = encodeForwarderPayload(crypto.ephemeralNodeId))
        } else {
            baseRelay
        }
        val hash = packet.dedupHash()

        val isDirectedForUs = !packet.isBroadcast && crypto.matchesLocalId(packet.nextHopId)
        val totalDelay = when {
            packet.isSosPriority -> Random.nextLong(SOS_JITTER_MIN_MS, SOS_JITTER_MAX_MS + 1)
            isDirectedForUs -> Random.nextLong(DIRECTED_RELAY_MIN_MS, DIRECTED_RELAY_MAX_MS + 1)
            else -> {
                val clampedRssi = rssi.coerceIn(-105, -45)
                val inverseRssiDelay = (((clampedRssi + 105) / 60f) * RELAY_INVERSE_RSSI_MAX_MS).roundToInt().toLong()
                val jitter = Random.nextLong(JITTER_MIN_MS, JITTER_MAX_MS + 1)
                val densityBackoff = if (neighborsMap.size >= DENSE_MESH_THRESHOLD) DENSE_MESH_BACKOFF_MS else 0L
                inverseRssiDelay + jitter + densityBackoff
            }
        }

        pendingRelays[hash] = scope.launch {
            delay(totalDelay)
            pendingRelays.remove(hash) ?: return@launch
            val frame = if (relayPacket.isBroadcast || relayPacket.nextHopId == AetherPacket.BROADCAST_ID) {
                OutgoingFrame.Broadcast(relayPacket, preferFastTransport = false)
            } else {
                OutgoingFrame.Unicast(relayPacket, relayPacket.nextHopId, preferFastTransport = false)
            }
            if (tokenBucket.tryConsume(1.0, isSosBypass = packet.isSosPriority)) {
                forwardedCount.incrementAndGet()
                if (isBlindBridge) bridgeRelayedCount.incrementAndGet()
                txCount.incrementAndGet()
                _outgoingFrames.tryEmit(frame)
            } else if (relayPacket.priorityLevel() <= 1) {
                forwardedCount.incrementAndGet()
                if (isBlindBridge) bridgeRelayedCount.incrementAndGet()
                tokenBucket.enqueuePriority1(frame)
            } else {
                forwardedCount.incrementAndGet()
                if (isBlindBridge) bridgeRelayedCount.incrementAndGet()
                tokenBucket.enqueuePriority2(frame)
            }
        }
    }

    private fun updateNeighborFromPacket(packet: AetherPacket, rssi: Int, transport: TransportType, bluetoothAddress: String?) {
        val now = System.currentTimeMillis()
        val existing = neighborsMap[packet.srcId]
        val newRx = (existing?.packetsReceived ?: 0) + 1
        val expected = ((existing?.expectedPackets ?: 0) + 1).coerceAtLeast(newRx)
        val updatedPdr = (0.7f * (existing?.pdr ?: 0.92f) + 0.3f * (newRx.toFloat() / expected)).coerceIn(0.1f, 1.0f)
        neighborsMap[packet.srcId] = (existing ?: NeighborNode(packet.srcId, "Peer-${AetherCrypto.formatShortId(packet.srcId).take(4)}", rssi)).copy(
            rssi = rssi,
            pdr = updatedPdr,
            hopCount = 1,
            batteryPercent = packet.batteryPct,
            lastSeenMs = now,
            transportType = transport,
            packetsReceived = newRx,
            expectedPackets = expected,
            bluetoothAddress = bluetoothAddress ?: existing?.bluetoothAddress
        )
        emitNeighbors()
    }

    private fun updateRouteCache(destinationId: Int, nextHopId: Int, hopCount: Int) {
        if (destinationId == AetherPacket.BROADCAST_ID || crypto.matchesLocalId(destinationId)) return
        val neighbor = neighborsMap[nextHopId] ?: return
        val score = neighbor.compositeScore()
        val now = System.currentTimeMillis()
        val normalizedHops = hopCount.coerceAtLeast(0)
        val existing = routeTable[destinationId]
        val shouldReplace = existing == null ||
            existing.expiresAtMs < now ||
            normalizedHops < existing.hopCount ||
            (normalizedHops == existing.hopCount && score >= existing.compositeScore)
        if (shouldReplace) {
            routeTable[destinationId] = CachedRoute(destinationId, nextHopId, normalizedHops, score, now + ROUTE_EXPIRY_MS)
        }
    }

    private fun selectBestNextHop(destinationId: Int, allowDiscovery: Boolean = true): NeighborNode? {
        if (destinationId == AetherPacket.BROADCAST_ID) return null
        neighborsMap[destinationId]?.let { return it }
        routeTable[destinationId]?.let { cached ->
            if (cached.expiresAtMs > System.currentTimeMillis()) {
                neighborsMap[cached.nextHopId]?.let { return it }
            }
        }
        if (allowDiscovery) {
            triggerDiscoveryIfNeeded(destinationId)
        }
        return null
    }

    private fun recordSeen(hash: Int): Boolean {
        synchronized(lruLock) {
            if (seenPacketHashes.containsKey(hash)) return false
            seenPacketHashes[hash] = System.currentTimeMillis()
            return true
        }
    }

    private fun pruneExpiredState() {
        val now = System.currentTimeMillis()
        var changed = false
        val iter = neighborsMap.entries.iterator()
        while (iter.hasNext()) {
            if (now - iter.next().value.lastSeenMs > NEIGHBOR_EXPIRY_MS) {
                iter.remove()
                changed = true
            }
        }
        routeTable.entries.removeIf { it.value.expiresAtMs <= now }
        if (changed) emitNeighbors()
    }

    private fun emitChannels() {
        _channels.value = channelsMap.values.sortedWith(
            compareByDescending<MeshChannel> { it.isPublic }.thenBy { it.name.lowercase() }
        )
    }

    private fun emitNeighbors() {
        _neighbors.value = neighborsMap.values.sortedByDescending { it.compositeScore() }
    }

    fun appendMessage(message: MeshMessage) {
        _messages.update { current -> (current + message).takeLast(300) }
    }

    fun emitSystemMessage(text: String, channelHash: Short? = AetherCrypto.PUBLIC_CHANNEL_HASH) {
        appendMessage(
            MeshMessage(
                id = UUID.randomUUID().toString(),
                msgId = 0,
                senderId = 0,
                senderAlias = "Aether Engine",
                destinationId = AetherPacket.BROADCAST_ID,
                channelHash = channelHash,
                isOutgoing = false,
                type = MeshMessageType.SYSTEM,
                text = text,
                transport = TransportType.LOCAL_LOOP,
                hopCount = 0,
                status = DeliveryStatus.DELIVERED,
                isEncrypted = false
            )
        )
    }

    private fun aliasOf(nodeId: Int): String = neighborsMap[nodeId]?.alias ?: "Peer-${AetherCrypto.formatShortId(nodeId).take(4)}"

    private fun currentBleTransport(): TransportType =
        if (currentPhyMode == BlePhyMode.CODED_S8_LR) TransportType.BLE_S8_LR else TransportType.BLE_1M

    private fun buildTelemetry(): MeshTelemetry {
        return MeshTelemetry(
            nodeIdHex = AetherCrypto.formatShortId(crypto.ephemeralNodeId),
            alias = nodeAlias,
            batteryPercent = batteryPercent,
            blePhyMode = currentPhyMode,
            relayMode = relayMode,
            isBridgeRelayEnabled = isBridgeRelayEnabled,
            isBridgePausedLowBattery = isBridgePausedLowBattery,
            bridgeRelayedCount = bridgeRelayedCount.get(),
            deduplicatedPackets = deduplicatedCount.get(),
            suppressedRelays = suppressedRelaysCount.get(),
            forwardedPackets = forwardedCount.get(),
            txPackets = txCount.get(),
            rxPackets = rxCount.get(),
            cachedRoutesCount = routeTable.size,
            selectiveAcksSent = fragmentationManager.selectiveAcksSent.get(),
            retransmittedFragments = fragmentationManager.retransmittedFragments.get(),
            priority1QueueSize = tokenBucket.priority1Size(),
            priority2QueueSize = tokenBucket.priority2Size(),
            tokensAvailable = tokenBucket.availableTokens().toFloat(),
            maxTokens = tokenBucket.capacity.toFloat(),
            nextRotationSeconds = (crypto.msUntilNextRotation() / 1000L),
            keyFingerprint = crypto.keyFingerprintHex(),
            identityFingerprint = crypto.identityFingerprint(),
            activeChannelsCount = channelsMap.size
        )
    }
}
