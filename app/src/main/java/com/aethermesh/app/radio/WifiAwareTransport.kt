package com.aethermesh.app.radio

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.aware.AttachCallback
import android.net.wifi.aware.DiscoverySessionCallback
import android.net.wifi.aware.PeerHandle
import android.net.wifi.aware.PublishConfig
import android.net.wifi.aware.PublishDiscoverySession
import android.net.wifi.aware.SubscribeConfig
import android.net.wifi.aware.SubscribeDiscoverySession
import android.net.wifi.aware.WifiAwareManager
import android.net.wifi.aware.WifiAwareSession
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.aethermesh.app.util.ErrorLogStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Wi-Fi Aware (NAN - Neighbor Awareness Networking) auxiliary transport for AetherMesh.
 * Provides fast, infrastructure-less discovery and direct L2 packet exchange on Android 8+.
 * Automatically degrades cleanly on devices lacking hardware NAN support.
 */
class WifiAwareTransport(
    private val context: Context,
    private val onPacketReceived: (bytes: ByteArray, peerLabel: String) -> Unit
) {
    companion object {
        private const val TAG = "WifiAwareTransport"
        private const val SERVICE_NAME = "aethermesh-nan"
        private const val FRAG_MAGIC: Byte = 0xA8.toByte()
        private const val FRAG_HEADER_SIZE = 5
        private const val MAX_NAN_CHUNK_BYTES = 220
        private const val REASSEMBLY_TIMEOUT_MS = 10_000L
        private const val MAX_CHUNKS = 48
        private const val MAX_ACTIVE_REASSEMBLIES = 64
    }

    private data class ReassemblyBuffer(
        val totalParts: Int,
        val createdAtMs: Long,
        val parts: ConcurrentHashMap<Int, ByteArray> = ConcurrentHashMap()
    )

    private val hasHardwareFeature: Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)
    private val awareManager: WifiAwareManager? =
        if (hasHardwareFeature) context.getSystemService(Context.WIFI_AWARE_SERVICE) as? WifiAwareManager else null

    private val _isSupported = MutableStateFlow(hasHardwareFeature && awareManager != null)
    val isSupported: StateFlow<Boolean> = _isSupported.asStateFlow()

    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    private val _peerCount = MutableStateFlow(0)
    val peerCount: StateFlow<Int> = _peerCount.asStateFlow()

    private val _statusText = MutableStateFlow(if (_isSupported.value) "Wi-Fi Aware listo" else "Sin hardware Wi-Fi Aware")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private var receiverRegistered = false
    private var awareSession: WifiAwareSession? = null
    private var publishSession: PublishDiscoverySession? = null
    private var subscribeSession: SubscribeDiscoverySession? = null

    private val knownPeers = ConcurrentHashMap<Int, PeerHandle>()
    private val fragTagCounter = AtomicInteger(1)
    private val msgIdCounter = AtomicInteger(1)
    private val reassemblyMap = ConcurrentHashMap<String, ReassemblyBuffer>()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == WifiAwareManager.ACTION_WIFI_AWARE_STATE_CHANGED) {
                val mgr = awareManager ?: return
                if (mgr.isAvailable) {
                    attachIfReady()
                } else {
                    tearDownSessions()
                    _statusText.value = "Wi-Fi Aware en espera"
                }
            }
        }
    }

    fun hasPermissions(): Boolean {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(android.Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            listOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return perms.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    }

    fun start() {
        val mgr = awareManager ?: return
        if (!hasPermissions()) {
            _statusText.value = "Permiso Wi-Fi Aware pendiente"
            return
        }
        runCatching {
            if (!receiverRegistered) {
                val filter = IntentFilter(WifiAwareManager.ACTION_WIFI_AWARE_STATE_CHANGED)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    context.registerReceiver(stateReceiver, filter)
                }
                receiverRegistered = true
            }
            if (mgr.isAvailable) {
                attachIfReady()
            } else {
                _statusText.value = "Wi-Fi Aware no disponible"
            }
        }.onFailure { err ->
            Log.w(TAG, "Wi-Fi Aware start failed: ${err.message}")
            ErrorLogStore.recordWarn(TAG, "Wi-Fi Aware start failed", err)
            _statusText.value = "Wi-Fi Aware inactivo"
        }
    }

    @SuppressLint("MissingPermission")
    private fun attachIfReady() {
        if (awareSession != null || !hasPermissions()) return
        val mgr = awareManager ?: return
        runCatching {
            mgr.attach(object : AttachCallback() {
                override fun onAttached(session: WifiAwareSession) {
                    awareSession = session
                    _isActive.value = true
                    _statusText.value = "Wi-Fi Aware activo"
                    startPublishAndSubscribe(session)
                }

                override fun onAttachFailed() {
                    _isActive.value = false
                    _statusText.value = "Fallo attach Wi-Fi Aware"
                    ErrorLogStore.recordWarn(TAG, "Wi-Fi Aware attach failed")
                }
            }, mainHandler)
        }.onFailure { err ->
            Log.w(TAG, "attach err: ${err.message}")
            ErrorLogStore.recordWarn(TAG, "Wi-Fi Aware attach exception", err)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startPublishAndSubscribe(session: WifiAwareSession) {
        val pubConfig = PublishConfig.Builder()
            .setServiceName(SERVICE_NAME)
            .build()
        session.publish(pubConfig, object : DiscoverySessionCallback() {
            override fun onPublishStarted(session: PublishDiscoverySession) {
                publishSession = session
            }

            override fun onMessageReceived(peerHandle: PeerHandle, message: ByteArray) {
                registerPeer(peerHandle)
                handleIncomingChunk(peerHandle, message)
            }
        }, mainHandler)

        val subConfig = SubscribeConfig.Builder()
            .setServiceName(SERVICE_NAME)
            .build()
        session.subscribe(subConfig, object : DiscoverySessionCallback() {
            override fun onSubscribeStarted(session: SubscribeDiscoverySession) {
                subscribeSession = session
            }

            override fun onServiceDiscovered(peerHandle: PeerHandle, serviceSpecificInfo: ByteArray?, matchFilter: MutableList<ByteArray>?) {
                registerPeer(peerHandle)
            }

            override fun onMessageReceived(peerHandle: PeerHandle, message: ByteArray) {
                registerPeer(peerHandle)
                handleIncomingChunk(peerHandle, message)
            }
        }, mainHandler)
    }

    private fun registerPeer(peerHandle: PeerHandle) {
        knownPeers[peerHandle.hashCode()] = peerHandle
        _peerCount.value = knownPeers.size
    }

    fun sendPacket(rawPacket: ByteArray) {
        if (!_isActive.value || knownPeers.isEmpty()) return
        val sender = subscribeSession ?: publishSession ?: return
        val chunks = fragmentPacket(rawPacket)
        knownPeers.values.forEach { peer ->
            chunks.forEach { chunk ->
                runCatching {
                    sender.sendMessage(peer, msgIdCounter.getAndIncrement(), chunk)
                }
            }
        }
    }

    private fun fragmentPacket(packet: ByteArray): List<ByteArray> {
        val tag = fragTagCounter.getAndIncrement() and 0xFFFF
        val totalParts = ((packet.size + MAX_NAN_CHUNK_BYTES - 1) / MAX_NAN_CHUNK_BYTES).coerceIn(1, 255)
        return List(totalParts) { i ->
            val start = i * MAX_NAN_CHUNK_BYTES
            val end = (start + MAX_NAN_CHUNK_BYTES).coerceAtMost(packet.size)
            val sliceLen = end - start
            ByteBuffer.allocate(FRAG_HEADER_SIZE + sliceLen)
                .put(FRAG_MAGIC)
                .putShort(tag.toShort())
                .put(i.toByte())
                .put(totalParts.toByte())
                .put(packet, start, sliceLen)
                .array()
        }
    }

    private fun handleIncomingChunk(peerHandle: PeerHandle, data: ByteArray) {
        if (data.size <= FRAG_HEADER_SIZE || data[0] != FRAG_MAGIC) return
        val buf = ByteBuffer.wrap(data)
        buf.get()
        val tag = buf.short.toInt() and 0xFFFF
        val idx = buf.get().toInt() and 0xFF
        val total = buf.get().toInt() and 0xFF
        if (total <= 0 || total > MAX_CHUNKS || idx >= total) return

        val payload = ByteArray(data.size - FRAG_HEADER_SIZE)
        System.arraycopy(data, FRAG_HEADER_SIZE, payload, 0, payload.size)
        val peerLabel = "nan-${peerHandle.hashCode().toUInt().toString(16).take(6)}"

        if (total == 1) {
            onPacketReceived(payload, peerLabel)
            return
        }

        val key = "$peerLabel:$tag"
        val now = System.currentTimeMillis()
        reassemblyMap.entries.removeIf { now - it.value.createdAtMs > REASSEMBLY_TIMEOUT_MS }
        val reassembly = reassemblyMap[key] ?: run {
            if (reassemblyMap.size >= MAX_ACTIVE_REASSEMBLIES) {
                reassemblyMap.entries.minByOrNull { it.value.createdAtMs }?.key?.let { reassemblyMap.remove(it) }
            }
            val created = ReassemblyBuffer(total, now)
            reassemblyMap.putIfAbsent(key, created) ?: created
        }
        reassembly.parts[idx] = payload
        if (reassembly.parts.size == reassembly.totalParts) {
            reassemblyMap.remove(key)
            val totalLen = (0 until reassembly.totalParts).sumOf { reassembly.parts[it]?.size ?: 0 }
            val assembled = ByteArray(totalLen)
            var offset = 0
            for (i in 0 until reassembly.totalParts) {
                val part = reassembly.parts[i] ?: return
                System.arraycopy(part, 0, assembled, offset, part.size)
                offset += part.size
            }
            onPacketReceived(assembled, peerLabel)
        }
    }

    private fun tearDownSessions() {
        runCatching { publishSession?.close() }
        runCatching { subscribeSession?.close() }
        runCatching { awareSession?.close() }
        publishSession = null
        subscribeSession = null
        awareSession = null
        knownPeers.clear()
        _peerCount.value = 0
        _isActive.value = false
    }

    fun stop() {
        tearDownSessions()
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(stateReceiver) }
            receiverRegistered = false
        }
        if (_isSupported.value) {
            _statusText.value = "Wi-Fi Aware detenido"
        }
    }
}
