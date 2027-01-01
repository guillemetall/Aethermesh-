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

enum class IdentityTrustStatus {
    VERIFIED,
    KNOWN_TOFU,
    UNVERIFIED,
    SPOOF_WARNING
}

@Immutable
data class TrustedContact(
    val alias: String,
    val publicKeyB64: String,
    val fingerprint: String,
    val verifiedAtMs: Long = System.currentTimeMillis(),
    val isQrVerified: Boolean = true
) {
    companion object {
        fun encodeList(contacts: List<TrustedContact>): String {
            val arr = org.json.JSONArray()
            contacts.forEach { c ->
                arr.put(
                    org.json.JSONObject().apply {
                        put("alias", c.alias)
                        put("pub", c.publicKeyB64)
                        put("fp", c.fingerprint)
                        put("ts", c.verifiedAtMs)
                        put("qr", c.isQrVerified)
                    }
                )
            }
            return arr.toString()
        }

        fun decodeList(jsonStr: String?): List<TrustedContact> {
            if (jsonStr.isNullOrBlank()) return emptyList()
            val list = mutableListOf<TrustedContact>()
            runCatching {
                val arr = org.json.JSONArray(jsonStr)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val pub = o.optString("pub", "").trim()
                    val fp = o.optString("fp", "").trim()
                    val alias = o.optString("alias", "").trim()
                    if (pub.isNotEmpty() && fp.isNotEmpty() && alias.isNotEmpty()) {
                        list.add(
                            TrustedContact(
                                alias = alias,
                                publicKeyB64 = pub,
                                fingerprint = fp,
                                verifiedAtMs = o.optLong("ts", System.currentTimeMillis()),
                                isQrVerified = o.optBoolean("qr", true)
                            )
                        )
                    }
                }
            }
            return list
        }
    }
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
    val trustStatus: IdentityTrustStatus = IdentityTrustStatus.UNVERIFIED,
    val senderFingerprint: String? = null,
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
    val identityFingerprint: String = "0000:0000:0000:0000",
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
