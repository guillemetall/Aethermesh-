package com.aethermesh.app.model

import androidx.compose.runtime.Immutable

enum class TransportType(val badgeLabel: String) {
    BLE_S8_LR("vía BLE Coded"),
    BLE_1M("vía BLE 1M"),
    WIFI_DIRECT("vía Wi-Fi"),
    WIFI_AWARE("vía Wi-Fi Aware"),
    WEB_PORTAL("vía Portal Web"),
    LOCAL_LOOP("local")
}

enum class DeliveryStatus {
    PENDING,
    SENT,
    RELAYED,
    DELIVERED,
    FAILED
}

enum class MeshMessageType {
    TEXT,
    GPS_PIN,
    VOICE_CLIP,
    IMAGE_MICRO,
    SOS,
    SYSTEM
}

enum class BlePhyMode(val label: String) {
    CODED_S8_LR("BLE Coded LR"),
    LEGACY_1M("BLE 1M"),
    INACTIVE("BLE OFF")
}

enum class RelayMode(val label: String) {
    AUTO("Automático"),
    ALWAYS_ON("Siempre activo"),
    SOS_ONLY("Solo SOS")
}

@Immutable
data class MeshMessage(
    val id: String,
    val msgId: Int,
    val senderId: Int,
    val senderAlias: String,
    val destinationId: Int = AetherPacket.BROADCAST_ID,
    val channelHash: Short? = 0x0000,
    val isOutgoing: Boolean,
    val type: MeshMessageType,
    val text: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
    val transport: TransportType = TransportType.BLE_S8_LR,
    val hopCount: Int = 0, // 0 hops = P2P directo, >0 = malla
    val status: DeliveryStatus = DeliveryStatus.SENT,
    val isEncrypted: Boolean = true,
    val isEcdhPrivate: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val accuracyMeters: Float? = null,
    val audioBytes: ByteArray? = null,
    val audioDurationMs: Long = 0L,
    val waveform: List<Float> = emptyList(),
    val imageBytes: ByteArray? = null,
    val fragmentCount: Int = 1,
    val byteSize: Int = 0
)

@Immutable
data class MeshTelemetry(
    val nodeIdHex: String = "00000000",
    val alias: String = "Aether-Node",
    val batteryPercent: Int = 100,
    val blePhyMode: BlePhyMode = BlePhyMode.INACTIVE,
    val relayMode: RelayMode = RelayMode.AUTO,
    val isBridgeRelayEnabled: Boolean = true,
    val isBridgePausedLowBattery: Boolean = false,
    val bridgeRelayedCount: Int = 0,
    val deduplicatedPackets: Int = 0,
    val suppressedRelays: Int = 0,
    val forwardedPackets: Int = 0,
    val txPackets: Int = 0,
    val rxPackets: Int = 0,
    val cachedRoutesCount: Int = 0,
    val selectiveAcksSent: Int = 0,
    val retransmittedFragments: Int = 0,
    val priority1QueueSize: Int = 0,
    val priority2QueueSize: Int = 0,
    val tokensAvailable: Float = 10f,
    val maxTokens: Float = 10f,
    val nextRotationSeconds: Long = 600L,
    val keyFingerprint: String = "00:00:00:00",
    val activeChannelsCount: Int = 1
)

@Immutable
data class MeshRadioState(
    val bluetoothRadioEnabled: Boolean = true,
    val bleActive: Boolean = false,
    val blePhyMode: BlePhyMode = BlePhyMode.INACTIVE,
    val bleExtendedSupported: Boolean = false,
    val bleCodedSupported: Boolean = false,
    val wifiDirectActive: Boolean = false,
    val wifiDirectConnectedPeer: String? = null,
    val wifiAwareSupported: Boolean = false,
    val wifiAwareActive: Boolean = false,
    val wifiAwarePeersCount: Int = 0,
    val batteryOptimizationIgnored: Boolean = false,
    val backgroundLocationGranted: Boolean = false,
    val bleLowPowerActive: Boolean = false,
    val keystoreVaultActive: Boolean = false,
    val gcmAadEnabled: Boolean = true,
    val webPortalActive: Boolean = false,
    val webPortalUrl: String = "http://192.168.43.1:8080",
    val webPortalToken: String = "",
    val peerCount: Int = 0,
    val statusMessage: String = "Iniciando radios…"
)
