package com.aethermesh.app.radio

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.aethermesh.app.util.ErrorLogStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

class WifiDirectTransport(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onPacketReceived: (bytes: ByteArray, peerLabel: String) -> Unit,
    private val onHdImageReceived: ((msgId: Int, srcId: Int, dstId: Int, encryptedPayload: ByteArray) -> Unit)? = null
) {
    companion object {
        private const val TAG = "WifiDirectTransport"
        private const val P2P_TCP_PORT = 8988
        private const val SOCKET_TIMEOUT_MS = 8_000
        private const val CLIENT_SO_TIMEOUT_MS = 30_000
        private const val MAX_CLIENTS = 16
        const val HD_IMAGE_MAGIC: Byte = 0xA9.toByte()
        private const val HD_HEADER_SIZE = 13 // magic(1) + msgId(4) + srcId(4) + dstId(4)
    }

    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private var receiverRegistered = false

    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    private val _connectedPeerName = MutableStateFlow<String?>(null)
    val connectedPeerName: StateFlow<String?> = _connectedPeerName.asStateFlow()

    private val _discoveredPeers = MutableStateFlow<List<WifiP2pDevice>>(emptyList())

    @Volatile
    private var groupOwnerAddress: String? = null

    @Volatile
    private var isGroupOwner = false

    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private val clientSockets = mutableListOf<Socket>()

    private val p2pReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    val enabled = (state == WifiP2pManager.WIFI_P2P_STATE_ENABLED)
                    _isActive.value = enabled
                    if (enabled && hasPermissions()) {
                        manager?.let { mgr ->
                            channel?.let { ch ->
                                runCatching { mgr.discoverPeers(ch, null) }
                                runCatching { mgr.requestConnectionInfo(ch) { info -> handleConnectionInfo(info) } }
                            }
                        }
                        startTcpServer()
                    } else if (!enabled) {
                        groupOwnerAddress = null
                        isGroupOwner = false
                        _connectedPeerName.value = null
                    }
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    if (hasPermissions()) {
                        manager?.requestPeers(channel) { list -> _discoveredPeers.value = list.deviceList.toList() }
                    }
                }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    if (hasPermissions()) {
                        manager?.requestConnectionInfo(channel) { info -> handleConnectionInfo(info) }
                    }
                }
            }
        }
    }

    fun hasPermissions(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            android.Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            android.Manifest.permission.ACCESS_FINE_LOCATION
        }
        return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun start() {
        val mgr = manager ?: return
        if (!hasPermissions()) return
        runCatching {
            if (channel == null) channel = mgr.initialize(context, Looper.getMainLooper(), null)
            if (!receiverRegistered) {
                val filter = IntentFilter().apply {
                    addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                    addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                    addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
                    addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(p2pReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    context.registerReceiver(p2pReceiver, filter)
                }
                receiverRegistered = true
            }
            mgr.discoverPeers(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() { _isActive.value = true }
                override fun onFailure(reason: Int) { Log.w(TAG, "discoverPeers err=$reason") }
            })
            mgr.requestConnectionInfo(channel) { info -> handleConnectionInfo(info) }
            startTcpServer()
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToBestPeer(targetAliasHint: String? = null) {
        if (!hasPermissions()) return
        val mgr = manager ?: return
        val ch = channel ?: return
        val peer = if (!targetAliasHint.isNullOrBlank()) {
            _discoveredPeers.value.firstOrNull { it.deviceName.contains(targetAliasHint, ignoreCase = true) }
                ?: _discoveredPeers.value.firstOrNull()
        } else {
            _discoveredPeers.value.firstOrNull()
        } ?: run {
            runCatching { mgr.discoverPeers(ch, null) }
            return
        }

        val config = WifiP2pConfig().apply { deviceAddress = peer.deviceAddress }
        runCatching {
            mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    _connectedPeerName.value = peer.deviceName.ifEmpty { peer.deviceAddress }
                    _isActive.value = true
                }
                override fun onFailure(reason: Int) { Log.w(TAG, "P2P connect err=$reason") }
            })
        }
    }

    private fun handleConnectionInfo(info: WifiP2pInfo?) {
        if (info == null || !info.groupFormed) {
            groupOwnerAddress = null
            isGroupOwner = false
            _connectedPeerName.value = null
            return
        }
        isGroupOwner = info.isGroupOwner
        groupOwnerAddress = info.groupOwnerAddress?.hostAddress
        _isActive.value = true
        if (_connectedPeerName.value == null) {
            _connectedPeerName.value = if (info.isGroupOwner) "Grupo P2P (GO)" else (groupOwnerAddress ?: "Enlace P2P")
        }
        if (info.isGroupOwner) startTcpServer()
    }

    private fun startTcpServer() {
        if (serverJob?.isActive == true) return
        serverJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(P2P_TCP_PORT))
                serverSocket = ss
                while (isActive && !ss.isClosed) {
                    val client = ss.accept()
                    val accepted = synchronized(clientSockets) {
                        if (clientSockets.size >= MAX_CLIENTS) {
                            false
                        } else {
                            clientSockets.add(client)
                            true
                        }
                    }
                    if (!accepted) {
                        runCatching { client.close() }
                        ErrorLogStore.recordWarn(TAG, "Wi-Fi Direct TCP client cap reached ($MAX_CLIENTS)")
                        continue
                    }
                    launch(Dispatchers.IO) { listenSocket(client) }
                }
            }.onFailure { err ->
                if (!err.message.orEmpty().contains("Socket closed", ignoreCase = true)) {
                    ErrorLogStore.recordWarn(TAG, "Wi-Fi Direct TCP server error", err)
                }
            }
        }
    }

    private fun listenSocket(socket: Socket) {
        runCatching {
            socket.soTimeout = CLIENT_SO_TIMEOUT_MS
            val input = DataInputStream(socket.getInputStream())
            val remote = socket.inetAddress?.hostAddress ?: "wifi-p2p"
            while (!socket.isClosed) {
                val len = try {
                    input.readInt()
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: EOFException) {
                    break
                }
                if (len <= 0 || len > 128_000) break
                val buf = ByteArray(len)
                input.readFully(buf)
                if (buf.size > HD_HEADER_SIZE && buf[0] == HD_IMAGE_MAGIC) {
                    val bb = java.nio.ByteBuffer.wrap(buf).order(java.nio.ByteOrder.BIG_ENDIAN)
                    bb.get() // magic
                    val msgId = bb.int
                    val srcId = bb.int
                    val dstId = bb.int
                    val encPayload = ByteArray(buf.size - HD_HEADER_SIZE)
                    bb.get(encPayload)
                    onHdImageReceived?.invoke(msgId, srcId, dstId, encPayload)
                } else {
                    onPacketReceived(buf, remote)
                }
            }
        }.onFailure { err ->
            if (!socket.isClosed && err !is EOFException) {
                ErrorLogStore.recordWarn(TAG, "Wi-Fi Direct client socket read error", err)
            }
        }.also {
            synchronized(clientSockets) { clientSockets.remove(socket) }
            runCatching { socket.close() }
        }
    }

    fun hasActiveConnection(): Boolean {
        return groupOwnerAddress != null || synchronized(clientSockets) { clientSockets.isNotEmpty() }
    }

    fun sendHdImageFrame(msgId: Int, srcId: Int, dstId: Int, encryptedPayload: ByteArray): Boolean {
        if (!hasActiveConnection() || encryptedPayload.isEmpty() || encryptedPayload.size > 96_000) return false
        val frame = java.nio.ByteBuffer.allocate(HD_HEADER_SIZE + encryptedPayload.size)
            .order(java.nio.ByteOrder.BIG_ENDIAN)
            .put(HD_IMAGE_MAGIC)
            .putInt(msgId)
            .putInt(srcId)
            .putInt(dstId)
            .put(encryptedPayload)
            .array()
        sendPacket(frame)
        return true
    }

    fun sendPacket(rawPacket: ByteArray) {
        val ownerAddr = groupOwnerAddress
        val hasClients = synchronized(clientSockets) { clientSockets.isNotEmpty() }
        if (ownerAddr == null && !hasClients) return

        scope.launch(Dispatchers.IO) {
            if (isGroupOwner || hasClients) {
                val snapshot = synchronized(clientSockets) { clientSockets.toList() }
                snapshot.forEach { sock ->
                    runCatching {
                        val out = DataOutputStream(sock.getOutputStream())
                        out.writeInt(rawPacket.size)
                        out.write(rawPacket)
                        out.flush()
                    }.onFailure { synchronized(clientSockets) { clientSockets.remove(sock) } }
                }
            } else if (ownerAddr != null) {
                runCatching {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(ownerAddr, P2P_TCP_PORT), SOCKET_TIMEOUT_MS)
                        val out = DataOutputStream(socket.getOutputStream())
                        out.writeInt(rawPacket.size)
                        out.write(rawPacket)
                        out.flush()
                    }
                }
            }
        }
    }

    fun stop() {
        serverJob?.cancel()
        serverJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        synchronized(clientSockets) {
            clientSockets.forEach { runCatching { it.close() } }
            clientSockets.clear()
        }
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(p2pReceiver) }
            receiverRegistered = false
        }
        _isActive.value = false
        _connectedPeerName.value = null
    }
}
