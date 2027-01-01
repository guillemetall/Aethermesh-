package com.aethermesh.app.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.aethermesh.app.crypto.AetherCrypto
import com.aethermesh.app.crypto.KeystoreVault
import com.aethermesh.app.media.AudioVoiceCodec
import com.aethermesh.app.media.ImageCompressionConfig
import com.aethermesh.app.media.MediaCompressor
import com.aethermesh.app.media.RadioBitrateMode
import com.aethermesh.app.model.AetherPacket
import com.aethermesh.app.model.BlePhyMode
import com.aethermesh.app.model.DeliveryStatus
import com.aethermesh.app.model.MeshChannel
import com.aethermesh.app.model.MeshMessage
import com.aethermesh.app.model.MeshMessageType
import com.aethermesh.app.model.MeshRadioState
import com.aethermesh.app.model.PacketType
import com.aethermesh.app.model.RelayMode
import com.aethermesh.app.model.TransportType
import com.aethermesh.app.model.TrustedContact
import com.aethermesh.app.portal.LocalWebPortal
import com.aethermesh.app.radio.BleMeshTransceiver
import com.aethermesh.app.radio.WifiAwareTransport
import com.aethermesh.app.radio.WifiDirectTransport
import com.aethermesh.app.routing.AetherMeshRouter
import com.aethermesh.app.util.DeviceCapabilities
import com.aethermesh.app.util.DeviceCapabilitiesInspector
import com.aethermesh.app.util.ErrorLogStore
import com.aethermesh.app.util.PowerAndRomHelper
import android.location.LocationListener
import android.os.Looper
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AetherMeshService : Service() {

    companion object {
        private const val TAG = "AetherMeshService"
        private const val CHANNEL_ID = "aethermesh_radio"
        private const val NOTIFICATION_ID = 5201
        private const val SOS_NOTIFICATION_ID = 5202
        private const val BEACON_INTERVAL_ACTIVE_MS = 12_000L
        private const val BEACON_INTERVAL_ECO_MS = 25_000L
        private const val PREFS_NAME = "aethermesh_prefs"
        private const val KEY_ALIAS = "node_alias"
        private const val KEY_PASSPHRASE = "public_passphrase"
        private const val KEY_CHANNELS_JSON = "saved_channels_json"
        private const val KEY_TRUSTED_CONTACTS_JSON = "trusted_contacts_json"
        private const val KEY_IDENTITY_PRIV = "identity_ecdsa_priv"
        private const val KEY_IDENTITY_PUB = "identity_ecdsa_pub"
        private const val KEY_BRIDGE_RELAY = "bridge_relay_enabled"
        private const val KEY_RELAY_MODE = "relay_mode"
        private const val KEY_MESSAGES_JSON = "saved_messages_json"
        private const val KEY_IMG_COLOR = "img_use_color"
        private const val KEY_IMG_MAX_W = "img_max_width"
        private const val KEY_IMG_MAX_H = "img_max_height"
        private const val KEY_IMG_MAX_BYTES = "img_max_bytes"
        private const val MAX_PERSISTED_MESSAGES = 120
        private const val STALE_GPS_MS = 30_000L

        const val ACTION_START = "com.aethermesh.app.START"
        const val ACTION_STOP = "com.aethermesh.app.STOP"
    }

    inner class LocalBinder : Binder() {
        fun getService(): AetherMeshService = this@AetherMeshService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var crypto: AetherCrypto
        private set
    lateinit var router: AetherMeshRouter
        private set
    lateinit var bleTransceiver: BleMeshTransceiver
        private set
    lateinit var wifiDirectTransport: WifiDirectTransport
        private set
    lateinit var wifiAwareTransport: WifiAwareTransport
        private set
    lateinit var voiceCodec: AudioVoiceCodec
        private set

    private var wakeLock: PowerManager.WakeLock? = null
    private var webPortal: LocalWebPortal? = null
    private val _webPortalActive = MutableStateFlow(false)
    private val _webPortalUrl = MutableStateFlow(LocalWebPortal.DEFAULT_HOTSPOT_URL)
    private val _webPortalToken = MutableStateFlow("")

    private val _radioState = MutableStateFlow(MeshRadioState())
    val radioState: StateFlow<MeshRadioState> = _radioState.asStateFlow()

    private val _imageConfig = MutableStateFlow(ImageCompressionConfig())
    val imageConfig: StateFlow<ImageCompressionConfig> = _imageConfig.asStateFlow()

    private var beaconJob: Job? = null
    private var radiosStarted = false
    @Volatile
    private var isScreenInteractive = true
    @Volatile
    private var lastPersistedSignature: Int = 0

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) {
                router.batteryPercent = ((level * 100f) / scale.toFloat()).toInt().coerceIn(0, 100)
                updateAdaptiveBlePowerMode()
                router.refreshTelemetryNow()
            }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    updateAdaptiveBlePowerMode()
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    updateAdaptiveBlePowerMode()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ErrorLogStore.init(applicationContext)
        KeystoreVault.init(applicationContext)
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedPass = KeystoreVault.decrypt(prefs.getString(KEY_PASSPHRASE, null))
            ?.takeIf { it.isNotBlank() }
            ?: AetherCrypto.DEFAULT_PUBLIC_PASSPHRASE
        val savedBridge = prefs.getBoolean(KEY_BRIDGE_RELAY, true)
        val savedRelayMode = runCatching {
            RelayMode.valueOf(prefs.getString(KEY_RELAY_MODE, if (savedBridge) RelayMode.AUTO.name else RelayMode.SOS_ONLY.name) ?: RelayMode.AUTO.name)
        }.getOrDefault(RelayMode.AUTO)
        _imageConfig.value = ImageCompressionConfig(
            useColor = prefs.getBoolean(KEY_IMG_COLOR, false),
            maxWidth = prefs.getInt(KEY_IMG_MAX_W, MediaCompressor.MAX_IMAGE_WIDTH),
            maxHeight = prefs.getInt(KEY_IMG_MAX_H, MediaCompressor.MAX_IMAGE_HEIGHT),
            maxBytes = prefs.getInt(KEY_IMG_MAX_BYTES, MediaCompressor.MAX_IMAGE_BYTES)
        )

        val savedPriv = KeystoreVault.decrypt(prefs.getString(KEY_IDENTITY_PRIV, null))
        val savedPub = KeystoreVault.decrypt(prefs.getString(KEY_IDENTITY_PUB, null))
        val persistedIdentity = if (!savedPriv.isNullOrBlank() && !savedPub.isNullOrBlank()) {
            savedPriv to savedPub
        } else null

        crypto = AetherCrypto(savedPass, persistedIdentity)
        if (persistedIdentity == null) {
            val (encPriv, encPub) = crypto.exportIdentityKeyPairEncoded()
            prefs.edit()
                .putString(KEY_IDENTITY_PRIV, KeystoreVault.encrypt(encPriv))
                .putString(KEY_IDENTITY_PUB, KeystoreVault.encrypt(encPub))
                .apply()
        }
        val defaultAlias = "Aether-${AetherCrypto.formatShortId(crypto.ephemeralNodeId).take(4)}"
        val savedAlias = prefs.getString(KEY_ALIAS, defaultAlias) ?: defaultAlias
        val savedChannelsJson = KeystoreVault.decrypt(prefs.getString(KEY_CHANNELS_JSON, null))
        val savedChannels = MeshChannel.decodeList(savedChannelsJson).map { ch ->
            if (ch.isPublic) ch.copy(passphrase = savedPass) else ch
        }
        val savedContactsJson = KeystoreVault.decrypt(prefs.getString(KEY_TRUSTED_CONTACTS_JSON, null))
        val savedContacts = TrustedContact.decodeList(savedContactsJson)

        router = AetherMeshRouter(
            crypto = crypto,
            scope = serviceScope,
            initialAlias = savedAlias,
            initialChannels = savedChannels,
            initialBridgeEnabled = savedBridge,
            initialRelayMode = savedRelayMode
        )
        router.restoreTrustedContacts(savedContacts)
        val savedMessagesJson = KeystoreVault.decrypt(prefs.getString(KEY_MESSAGES_JSON, null))
        router.restoreMessages(decodeMessages(savedMessagesJson))
        router.batteryPercent = readRealBatteryPercent()
        voiceCodec = AudioVoiceCodec(applicationContext, serviceScope)

        bleTransceiver = BleMeshTransceiver(applicationContext, serviceScope) { bytes, rssi, address ->
            val transport = if (bleTransceiver.phyMode.value == BlePhyMode.CODED_S8_LR) {
                TransportType.BLE_S8_LR
            } else {
                TransportType.BLE_1M
            }
            router.onPacketReceived(bytes, rssi, transport, address)
        }

        wifiDirectTransport = WifiDirectTransport(
            context = applicationContext,
            scope = serviceScope,
            onPacketReceived = { bytes, peerLabel ->
                router.onPacketReceived(bytes, -58, TransportType.WIFI_DIRECT, peerLabel)
            },
            onHdImageReceived = { msgId, srcId, dstId, encryptedPayload ->
                router.onWifiDirectHdImageReceived(msgId, srcId, dstId, encryptedPayload)
            }
        )

        wifiAwareTransport = WifiAwareTransport(applicationContext) { bytes, peerLabel ->
            router.onPacketReceived(bytes, -54, TransportType.WIFI_AWARE, peerLabel)
        }

        webPortal = LocalWebPortal(router)

        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        })
        createNotificationChannel()
        observeEngineFlows()
        refreshSystemPowerStatus()
        router.start()
        router.emitSystemMessage("AetherMesh listo · ID ${AetherCrypto.formatShortId(crypto.ephemeralNodeId)}")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopActiveTransports()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundSafely()
        startAllTransports()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun startForegroundSafely() {
        val notification = buildServiceNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var type = 0
            val hasBt = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(this, android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            val hasLoc = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val hasMic = ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (hasBt || hasLoc) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (hasMic) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (hasLoc) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            if (type == 0) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else type
        } else {
            0
        }
        runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType) }
            .onFailure { err ->
                ErrorLogStore.recordWarn(TAG, "ServiceCompat.startForeground fallback", err)
                runCatching { startForeground(NOTIFICATION_ID, notification) }
                    .onFailure { inner -> ErrorLogStore.recordError(TAG, "startForeground failed", inner) }
            }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireShortDispatchWakeLock(durationMs: Long = 4_000L) {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AetherMesh:MeshDispatch").apply {
                    setReferenceCounted(false)
                }
            }
            // Brief bounded wake lock only while dispatching packets/beacons; allows deep sleep otherwise
            wakeLock?.acquire(durationMs)
        }
    }

    private fun updateAdaptiveBlePowerMode() {
        val lowPower = !isScreenInteractive || router.batteryPercent < 30
        bleTransceiver.setPowerSaveMode(lowPower)
        _radioState.update { it.copy(bleLowPowerActive = bleTransceiver.lowPowerMode.value) }
    }

    fun refreshSystemPowerStatus() {
        bleTransceiver.refreshBluetoothState()
        _radioState.update {
            it.copy(
                bluetoothRadioEnabled = bleTransceiver.bluetoothEnabled.value,
                wifiAwareSupported = wifiAwareTransport.isSupported.value,
                wifiAwareActive = wifiAwareTransport.isActive.value,
                wifiAwarePeersCount = wifiAwareTransport.peerCount.value,
                batteryOptimizationIgnored = PowerAndRomHelper.isIgnoringBatteryOptimizations(this),
                backgroundLocationGranted = PowerAndRomHelper.hasBackgroundLocation(this),
                bleLowPowerActive = bleTransceiver.lowPowerMode.value,
                keystoreVaultActive = KeystoreVault.isAvailable(),
                gcmAadEnabled = true
            )
        }
    }

    fun inspectDeviceCapabilities(): DeviceCapabilities {
        return DeviceCapabilitiesInspector.inspect(
            context = applicationContext,
            bleTransceiver = bleTransceiver,
            wifiAwareTransport = wifiAwareTransport
        )
    }

    fun startAllTransports() {
        acquireShortDispatchWakeLock()
        bleTransceiver.start(router.buildBeaconPacket().toByteArray())
        wifiDirectTransport.start()
        wifiAwareTransport.start()
        refreshSystemPowerStatus()
        if (!radiosStarted) {
            radiosStarted = true
            startBeaconLoop()
        }
    }

    private fun startBeaconLoop() {
        beaconJob?.cancel()
        beaconJob = serviceScope.launch {
            while (isActive) {
                acquireShortDispatchWakeLock()
                router.batteryPercent = readRealBatteryPercent()
                router.broadcastBeacon()
                refreshSystemPowerStatus()
                router.refreshTelemetryNow()
                updateServiceNotification()
                val nextIntervalMs = if (bleTransceiver.lowPowerMode.value) {
                    BEACON_INTERVAL_ECO_MS
                } else {
                    BEACON_INTERVAL_ACTIVE_MS
                }
                delay(nextIntervalMs)
            }
        }
    }

    private fun observeEngineFlows() {
        serviceScope.launch {
            router.outgoingFrames.collect { frame ->
                acquireShortDispatchWakeLock(4_500L)
                when (frame) {
                    is AetherMeshRouter.OutgoingFrame.Broadcast -> {
                        val bytes = frame.packet.toByteArray()
                        bleTransceiver.broadcastPacket(bytes)
                        wifiAwareTransport.sendPacket(bytes)
                        if (frame.preferFastTransport || frame.packet.isSosPriority) wifiDirectTransport.sendPacket(bytes)
                    }
                    is AetherMeshRouter.OutgoingFrame.Unicast -> {
                        val bytes = frame.packet.toByteArray()
                        if (frame.preferFastTransport && wifiDirectTransport.connectedPeerName.value != null) {
                            wifiDirectTransport.sendPacket(bytes)
                        } else if (frame.preferFastTransport && wifiAwareTransport.peerCount.value > 0) {
                            wifiAwareTransport.sendPacket(bytes)
                            bleTransceiver.broadcastPacket(bytes)
                        } else {
                            bleTransceiver.broadcastPacket(bytes)
                            wifiAwareTransport.sendPacket(bytes)
                            if (frame.preferFastTransport) wifiDirectTransport.sendPacket(bytes)
                        }
                    }
                }
            }
        }

        serviceScope.launch {
            combine(
                bleTransceiver.isActive,
                bleTransceiver.phyMode,
                bleTransceiver.statusText,
                wifiDirectTransport.isActive,
                wifiDirectTransport.connectedPeerName
            ) { bleOn, phy, bleStatus, wifiOn, wifiPeer ->
                arrayOf<Any?>(bleOn, phy, bleStatus, wifiOn, wifiPeer)
            }.collect { arr ->
                val bleOn = arr[0] as Boolean
                val phy = arr[1] as BlePhyMode
                val bleStatus = arr[2] as String
                val wifiOn = arr[3] as Boolean
                val wifiPeer = arr[4] as String?
                router.currentPhyMode = phy
                router.refreshTelemetryNow()
                _radioState.update { current ->
                    current.copy(
                        bleActive = bleOn,
                        blePhyMode = phy,
                        bleExtendedSupported = bleTransceiver.extendedSupported.value,
                        bleCodedSupported = bleTransceiver.codedSupported.value,
                        bleLowPowerActive = bleTransceiver.lowPowerMode.value,
                        wifiDirectActive = wifiOn,
                        wifiDirectConnectedPeer = wifiPeer,
                        statusMessage = bleStatus
                    )
                }
            }
        }

        serviceScope.launch {
            bleTransceiver.lowPowerMode.collect { lowPower ->
                _radioState.update { it.copy(bleLowPowerActive = lowPower) }
            }
        }

        serviceScope.launch {
            bleTransceiver.bluetoothEnabled.collect { enabled ->
                _radioState.update { it.copy(bluetoothRadioEnabled = enabled) }
                if (enabled) {
                    bleTransceiver.start(router.buildBeaconPacket().toByteArray())
                }
            }
        }

        serviceScope.launch {
            combine(
                wifiAwareTransport.isSupported,
                wifiAwareTransport.isActive,
                wifiAwareTransport.peerCount
            ) { sup, on, count -> Triple(sup, on, count) }.collect { (sup, on, count) ->
                _radioState.update {
                    it.copy(
                        wifiAwareSupported = sup,
                        wifiAwareActive = on,
                        wifiAwarePeersCount = count
                    )
                }
            }
        }

        serviceScope.launch {
            combine(_webPortalActive, _webPortalUrl, _webPortalToken, router.neighbors) { on, url, token, peers ->
                arrayOf<Any>(on, url, token, peers.size)
            }.collect { arr ->
                val on = arr[0] as Boolean
                val url = arr[1] as String
                val token = arr[2] as String
                val count = arr[3] as Int
                bleTransceiver.setNeighborCount(count)
                _radioState.update {
                    it.copy(
                        webPortalActive = on,
                        webPortalUrl = url,
                        webPortalToken = token,
                        peerCount = count
                    )
                }
            }
        }

        serviceScope.launch { router.sosAlerts.collect { alert -> triggerSosFeedback(alert) } }

        serviceScope.launch(Dispatchers.IO) {
            router.messages.collect { msgs ->
                persistMessages(msgs)
            }
        }
    }

    fun setRelayMode(mode: RelayMode) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_RELAY_MODE, mode.name)
            .putBoolean(KEY_BRIDGE_RELAY, mode != RelayMode.SOS_ONLY)
            .apply()
        router.setRelayMode(mode)
        updateServiceNotification()
    }

    fun setBridgeRelayEnabled(enabled: Boolean) {
        setRelayMode(if (enabled) RelayMode.AUTO else RelayMode.SOS_ONLY)
    }

    private fun persistMessages(messages: List<MeshMessage>) {
        val saveable = messages
            .filter { it.type != MeshMessageType.SYSTEM && it.type != MeshMessageType.VOICE_CLIP && it.type != MeshMessageType.IMAGE_MICRO }
            .takeLast(MAX_PERSISTED_MESSAGES)
        var sig = saveable.size
        for (m in saveable) {
            sig = 31 * sig + m.id.hashCode()
            sig = 31 * sig + m.status.ordinal
            sig = 31 * sig + m.hopCount
        }
        if (sig == lastPersistedSignature) return
        lastPersistedSignature = sig

        val arr = JSONArray()
        saveable.forEach { m ->
            arr.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("msgId", m.msgId)
                    put("src", m.senderId)
                    put("alias", m.senderAlias)
                    put("dst", m.destinationId)
                    if (m.channelHash != null) put("ch", m.channelHash.toInt() and 0xFFFF)
                    put("out", m.isOutgoing)
                    put("type", m.type.name)
                    put("txt", m.text)
                    put("ts", m.timestampMs)
                    put("via", m.transport.name)
                    put("hops", m.hopCount)
                    put("st", m.status.name)
                    put("enc", m.isEncrypted)
                    put("ecdh", m.isEcdhPrivate)
                    if (m.latitude != null && m.longitude != null) {
                        put("lat", m.latitude)
                        put("lon", m.longitude)
                    }
                    if (m.accuracyMeters != null) put("acc", m.accuracyMeters.toDouble())
                }
            )
        }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_MESSAGES_JSON, KeystoreVault.encrypt(arr.toString()))
            .apply()
    }

    private fun decodeMessages(jsonStr: String?): List<MeshMessage> {
        if (jsonStr.isNullOrBlank()) return emptyList()
        val list = mutableListOf<MeshMessage>()
        runCatching {
            val arr = JSONArray(jsonStr)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val type = runCatching { MeshMessageType.valueOf(o.getString("type")) }.getOrNull() ?: continue
                val via = runCatching { TransportType.valueOf(o.optString("via", TransportType.BLE_S8_LR.name)) }.getOrDefault(TransportType.BLE_S8_LR)
                val status = runCatching { DeliveryStatus.valueOf(o.optString("st", DeliveryStatus.SENT.name)) }.getOrDefault(DeliveryStatus.SENT)
                val chHash = if (o.has("ch")) o.getInt("ch").toShort() else null
                list.add(
                    MeshMessage(
                        id = o.getString("id"),
                        msgId = o.optInt("msgId", 0),
                        senderId = o.optInt("src", 0),
                        senderAlias = o.optString("alias", "Peer"),
                        destinationId = o.optInt("dst", AetherPacket.BROADCAST_ID),
                        channelHash = chHash,
                        isOutgoing = o.optBoolean("out", false),
                        type = type,
                        text = o.optString("txt", ""),
                        timestampMs = o.optLong("ts", System.currentTimeMillis()),
                        transport = via,
                        hopCount = o.optInt("hops", 0),
                        status = status,
                        isEncrypted = o.optBoolean("enc", true),
                        isEcdhPrivate = o.optBoolean("ecdh", false),
                        latitude = if (o.has("lat")) o.getDouble("lat") else null,
                        longitude = if (o.has("lon")) o.getDouble("lon") else null,
                        accuracyMeters = if (o.has("acc")) o.getDouble("acc").toFloat() else null
                    )
                )
            }
        }
        return list
    }

    fun addOrJoinChannel(channel: MeshChannel) {
        router.addOrUpdateChannel(channel)
        persistChannels()
    }

    fun removeChannel(channelHash: Short) {
        router.removeChannel(channelHash)
        persistChannels()
    }

    fun updateChannelPassphrase(channelHash: Short, passphrase: String) {
        val updated = router.updateChannelPassphrase(channelHash, passphrase)
        if (updated != null && updated.isPublic) {
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_PASSPHRASE, KeystoreVault.encrypt(updated.passphrase))
                .apply()
        }
        persistChannels()
    }

    private fun persistChannels() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CHANNELS_JSON, KeystoreVault.encrypt(MeshChannel.encodeList(router.channels.value)))
            .apply()
    }

    fun verifyOrTrustContact(alias: String, publicKeyB64: String, isQrVerified: Boolean = true): TrustedContact? {
        val contact = router.verifyOrTrustContact(alias, publicKeyB64, isQrVerified) ?: return null
        persistTrustedContacts()
        return contact
    }

    fun removeTrustedContact(publicKeyB64: String) {
        router.removeTrustedContact(publicKeyB64)
        persistTrustedContacts()
    }

    private fun persistTrustedContacts() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TRUSTED_CONTACTS_JSON, KeystoreVault.encrypt(TrustedContact.encodeList(router.trustedContacts.value)))
            .apply()
    }

    fun updateImageConfig(config: ImageCompressionConfig) {
        val safe = config.copy(
            maxWidth = config.maxWidth.coerceIn(96, 240),
            maxHeight = config.maxHeight.coerceIn(72, 180),
            maxBytes = config.safeMaxBytes
        )
        _imageConfig.value = safe
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_IMG_COLOR, safe.useColor)
            .putInt(KEY_IMG_MAX_W, safe.maxWidth)
            .putInt(KEY_IMG_MAX_H, safe.maxHeight)
            .putInt(KEY_IMG_MAX_BYTES, safe.maxBytes)
            .apply()
    }

    fun resolveBitrateModeForPeer(destinationId: Int?): RadioBitrateMode {
        val peerRssi = destinationId?.let { id ->
            router.neighbors.value.firstOrNull { it.nodeId == id }?.rssi
        }
        return RadioBitrateMode.resolve(
            phyMode = bleTransceiver.phyMode.value,
            peerRssi = peerRssi,
            wifiDirectConnected = wifiDirectTransport.hasActiveConnection(),
            wifiAwareConnected = wifiAwareTransport.peerCount.value > 0
        )
    }

    fun sendCompressedImage(bitmap: Bitmap, destinationId: Int): Pair<Boolean, Int> {
        if (destinationId == AetherPacket.BROADCAST_ID) return false to 0
        val cfg = _imageConfig.value
        val mode = resolveBitrateModeForPeer(destinationId)
        if (mode == RadioBitrateMode.WIFI_FAST && wifiDirectTransport.hasActiveConnection()) {
            val hdBytes = MediaCompressor.compressImageForWifiDirect(bitmap, useColor = cfg.useColor)
            if (hdBytes.isNotEmpty()) {
                val msgId = kotlin.random.Random.nextInt()
                val aad = AetherPacket.buildImmutableAad(
                    PacketType.IMAGE_MICRO,
                    AetherCrypto.PUBLIC_CHANNEL_HASH,
                    msgId,
                    crypto.ephemeralNodeId,
                    destinationId
                )
                val (encrypted, usedEcdh) = crypto.encryptPrivate(destinationId, hdBytes, aad)
                if (wifiDirectTransport.sendHdImageFrame(msgId, crypto.ephemeralNodeId, destinationId, encrypted)) {
                    router.recordOutgoingWifiDirectImage(hdBytes, destinationId, msgId, usedEcdh)
                    return true to hdBytes.size
                }
            }
        }
        val cappedCfg = mode.effectiveImageConfig(cfg)
        val webpBytes = MediaCompressor.compressImageForMesh(bitmap, cappedCfg)
        if (webpBytes.isEmpty()) return false to 0
        return router.sendMicroImage(webpBytes, destinationId) to webpBytes.size
    }

    fun toggleWebPortal(enable: Boolean): Boolean {
        val portal = webPortal ?: return false
        return if (enable) {
            runCatching {
                val token = portal.rotateSessionToken()
                if (!portal.isAlive) portal.start(fi.iki.elonen.NanoHTTPD.SOCKET_READ_TIMEOUT, false)
                _webPortalToken.value = token
                _webPortalUrl.value = portal.getAccessibleUrl()
                _webPortalActive.value = true
                router.emitSystemMessage("Portal Web activo (PIN $token) en ${_webPortalUrl.value}")
                true
            }.getOrElse { err ->
                Log.e(TAG, "NanoHTTPD err: ${err.message}")
                ErrorLogStore.recordError(TAG, "NanoHTTPD portal failed to start", err)
                _webPortalActive.value = false
                _webPortalToken.value = ""
                false
            }
        } else {
            runCatching { portal.stop() }
            _webPortalActive.value = false
            _webPortalToken.value = ""
            router.emitSystemMessage("Portal Web local desactivado")
            true
        }
    }

    fun updateNodeAlias(newAlias: String) {
        val clean = newAlias.trim().take(24)
        if (clean.isEmpty()) return
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_ALIAS, clean).apply()
        router.updateAlias(clean)
    }

    @SuppressLint("MissingPermission")
    fun readOfflineGpsLocation(): Location? {
        val hasFine = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        var best: Location? = null
        listOfNotNull(LocationManager.GPS_PROVIDER.takeIf { hasFine }, LocationManager.PASSIVE_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .forEach { p ->
                val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: return@forEach
                if (best == null || loc.accuracy < best.accuracy) best = loc
            }
        return best
    }

    @SuppressLint("MissingPermission")
    fun requestFreshGpsFixIfStale(lastKnown: Location?) {
        val now = System.currentTimeMillis()
        if (lastKnown != null && (now - lastKnown.time) < STALE_GPS_MS) return
        val hasFine = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine) return
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        runCatching {
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    runCatching { lm.removeUpdates(this) }
                }
            }
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, listener, Looper.getMainLooper())
            } else if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1000L, 1f, listener, Looper.getMainLooper())
            }
            serviceScope.launch {
                delay(8_000L)
                runCatching { lm.removeUpdates(listener) }
            }
        }.onFailure { err ->
            ErrorLogStore.recordWarn(TAG, "GPS location request failed", err)
        }
    }

    fun sendCurrentGpsPin(destinationId: Int, channelHash: Short?): Boolean {
        val loc = readOfflineGpsLocation()
        requestFreshGpsFixIfStale(loc)
        if (loc == null) {
            router.emitSystemMessage("GPS offline fijando satélites… Intenta al aire libre en unos segundos.", channelHash)
            return false
        }
        return router.sendGpsPin(loc.latitude, loc.longitude, loc.accuracy, destinationId, channelHash, "Pin GPS offline (±${loc.accuracy.toInt()} m)")
    }

    fun sendSosWithLocation() {
        // Boost BLE back to LOW_LATENCY immediately for emergency dispatch
        bleTransceiver.setPowerSaveMode(false)
        val loc = readOfflineGpsLocation()
        requestFreshGpsFixIfStale(loc)
        router.sendSosAlert(loc?.latitude, loc?.longitude)
        vibrateShort()
    }

    fun connectWifiDirectToPeer(alias: String? = null) = wifiDirectTransport.connectToBestPeer(alias)

    fun readRealBatteryPercent(): Int {
        val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val prop = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        return if (prop in 0..100) prop else 100
    }

    private fun triggerSosFeedback(alert: MeshMessage) {
        vibrateShort()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val pending = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.notif_sos_title))
            .setContentText("${alert.senderAlias}: ${alert.text}")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(SOS_NOTIFICATION_ID, notif) }
    }

    private fun vibrateShort() {
        val pattern = longArrayOf(0, 220, 120, 220, 120, 380)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                    ?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                (getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)
                    ?.vibrate(VibrationEffect.createWaveform(pattern, -1))
            }
        }
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel_mesh), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.notif_channel_mesh_desc)
                setShowBadge(false)
            }
        )
    }

    private fun buildServiceNotification(): Notification {
        val pending = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val content = getString(
            R.string.notif_subtitle,
            router.neighbors.value.size,
            router.channels.value.size,
            _radioState.value.blePhyMode.label,
            if (router.isBridgeRelayEnabled) "ON" else "OFF",
            router.batteryPercent
        )
        val stopIntent = Intent(this, AetherMeshService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pending)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.stop_mesh_action),
                stopPending
            )
            .build()
    }

    private fun updateServiceNotification() {
        runCatching { (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.notify(NOTIFICATION_ID, buildServiceNotification()) }
    }

    private fun stopActiveTransports() {
        beaconJob?.cancel()
        beaconJob = null
        radiosStarted = false
        bleTransceiver.stop()
        wifiDirectTransport.stop()
        wifiAwareTransport.stop()
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        runCatching { webPortal?.stop() }
        _webPortalToken.value = ""
        _radioState.update {
            it.copy(
                bleActive = false,
                wifiDirectActive = false,
                wifiAwareActive = false,
                webPortalActive = false,
                webPortalToken = ""
            )
        }
    }

    override fun onDestroy() {
        stopActiveTransports()
        runCatching { unregisterReceiver(batteryReceiver) }
        runCatching { unregisterReceiver(screenReceiver) }
        voiceCodec.release()
        router.stop()
        serviceScope.cancel()
        super.onDestroy()
    }
}
