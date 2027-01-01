package com.aethermesh.app.model

import androidx.compose.runtime.Immutable
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Discovered peer node in AetherMesh.
 * Composite Score:
 *  - 40% RSSI normalized (-105 to -45 dBm)
 *  - 30% PDR (0..1)
 *  - 20% Inverse Hop Count (1 / hops)
 *  - 10% Remaining Battery (0..100%)
 */
@Immutable
data class NeighborNode(
    val nodeId: Int,
    val alias: String,
    val rssi: Int,
    val pdr: Float = 0.90f,
    val hopCount: Int = 1,
    val batteryPercent: Int = 100,
    val lastSeenMs: Long = System.currentTimeMillis(),
    val transportType: TransportType = TransportType.BLE_S8_LR,
    val hasEcdhKey: Boolean = false,
    val wifiDirectCapable: Boolean = false,
    val lastLatitude: Double? = null,
    val lastLongitude: Double? = null,
    val packetsReceived: Int = 1,
    val expectedPackets: Int = 1,
    val bluetoothAddress: String? = null,
    val trustStatus: IdentityTrustStatus = IdentityTrustStatus.UNVERIFIED,
    val identityFingerprint: String? = null,
    val identityPublicKeyB64: String? = null
) {
    val shortId: String get() = String.format("%08X", nodeId)

    fun compositeScore(): Float {
        val rssiNorm = ((rssi.coerceIn(-105, -45) + 105f) / 60f)
        val pdrNorm = pdr.coerceIn(0f, 1f)
        val hopsNorm = 1f / hopCount.coerceAtLeast(1).toFloat()
        val batNorm = batteryPercent.coerceIn(0, 100) / 100f
        return (0.40f * rssiNorm) + (0.30f * pdrNorm) + (0.20f * hopsNorm) + (0.10f * batNorm)
    }

    fun compositeScorePercent(): Int = (compositeScore() * 100f).roundToInt().coerceIn(0, 100)

    fun canUseFastTransport(): Boolean = rssi > -78 && pdr > 0.85f

    fun estimatedDistanceMeters(): Double {
        val raw = 10.0.pow((-59.0 - rssi.coerceIn(-105, -35)) / (10.0 * 2.2))
        return raw.coerceIn(1.0, 500.0)
    }

    fun formattedDistance(): String {
        val m = estimatedDistanceMeters()
        return if (m < 10.0) String.format("%.1f m", m) else "${m.roundToInt()} m"
    }
}
