package com.aethermesh.app.util

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.net.wifi.aware.WifiAwareManager
import android.os.Build
import androidx.compose.runtime.Immutable
import com.aethermesh.app.crypto.KeystoreVault
import com.aethermesh.app.radio.BleMeshTransceiver
import com.aethermesh.app.radio.WifiAwareTransport
import com.example.BuildConfig

@Immutable
data class DeviceCapabilities(
    val deviceModel: String = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
    val androidVersionLabel: String = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
    val romLabel: String = PowerAndRomHelper.detectedRomLabel(),
    val appVersionLabel: String = "v${BuildConfig.VERSION_NAME}",
    val abiLabel: String = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
    val bleSupported: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val blePermissionsGranted: Boolean = false,
    val bleExtendedAdvertising: Boolean = false,
    val bleMaxAdvertisingDataBytes: Int = 31,
    val bleCodedPhySupported: Boolean = false,
    val ble2MPhySupported: Boolean = false,
    val bleMultiAdvSupported: Boolean = false,
    val bleOffloadedFiltering: Boolean = false,
    val bleOffloadedBatching: Boolean = false,
    val wifiDirectSupported: Boolean = false,
    val wifiAwareSupported: Boolean = false,
    val wifiAwareAvailableNow: Boolean = false,
    val wifi5GhzSupported: Boolean = false,
    val wifi6GhzSupported: Boolean = false,
    val wifiRttSupported: Boolean = false,
    val keystoreVaultAvailable: Boolean = false,
    val gpsHardwareSupported: Boolean = false,
    val micHardwareSupported: Boolean = false,
    val cameraHardwareSupported: Boolean = false
)

object DeviceCapabilitiesInspector {

    fun inspect(
        context: Context,
        bleTransceiver: BleMeshTransceiver? = null,
        wifiAwareTransport: WifiAwareTransport? = null
    ): DeviceCapabilities {
        val pm = context.packageManager
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val btAdapter: BluetoothAdapter? = btManager?.adapter
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val awareManager = if (pm.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)) {
            context.getSystemService(Context.WIFI_AWARE_SERVICE) as? WifiAwareManager
        } else {
            null
        }

        val bleSupported = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val btEnabled = runCatching { btAdapter?.isEnabled == true }.getOrDefault(false)
        val blePerms = bleTransceiver?.hasBlePermissions() ?: false
        val extAdv = runCatching { btAdapter?.isLeExtendedAdvertisingSupported == true }.getOrDefault(false)
        val maxAdvBytes = runCatching {
            if (btAdapter != null && extAdv) btAdapter.leMaximumAdvertisingDataLength else 31
        }.getOrDefault(31)
        val codedPhy = runCatching { btAdapter?.isLeCodedPhySupported == true }.getOrDefault(false)
        val phy2M = runCatching { btAdapter?.isLe2MPhySupported == true }.getOrDefault(false)
        val multiAdv = runCatching { btAdapter?.isMultipleAdvertisementSupported == true }.getOrDefault(false)
        val offloadFilter = runCatching { btAdapter?.isOffloadedFilteringSupported == true }.getOrDefault(false)
        val offloadBatch = runCatching { btAdapter?.isOffloadedScanBatchingSupported == true }.getOrDefault(false)

        val wifiDirect = pm.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)
        val wifiAwareHw = pm.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE) && awareManager != null
        val wifiAwareNow = (wifiAwareTransport?.isActive?.value == true) || runCatching { awareManager?.isAvailable == true }.getOrDefault(false)
        val wifi5Ghz = runCatching { wifiManager?.is5GHzBandSupported == true }.getOrDefault(false)
        val wifi6Ghz = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { wifiManager?.is6GHzBandSupported == true }.getOrDefault(false)
        } else {
            false
        }
        val wifiRtt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.hasSystemFeature(PackageManager.FEATURE_WIFI_RTT)
        } else {
            false
        }

        val modelRaw = Build.MODEL.orEmpty().trim()
        val mfgRaw = Build.MANUFACTURER.orEmpty().trim()
        val displayModel = if (modelRaw.lowercase().startsWith(mfgRaw.lowercase())) {
            modelRaw
        } else {
            "${mfgRaw.replaceFirstChar { it.uppercase() }} $modelRaw".trim()
        }

        return DeviceCapabilities(
            deviceModel = displayModel.ifEmpty { "Android" },
            androidVersionLabel = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            romLabel = PowerAndRomHelper.detectedRomLabel(),
            appVersionLabel = "v${BuildConfig.VERSION_NAME}",
            abiLabel = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            bleSupported = bleSupported,
            bluetoothEnabled = btEnabled,
            blePermissionsGranted = blePerms,
            bleExtendedAdvertising = extAdv,
            bleMaxAdvertisingDataBytes = maxAdvBytes,
            bleCodedPhySupported = codedPhy,
            ble2MPhySupported = phy2M,
            bleMultiAdvSupported = multiAdv,
            bleOffloadedFiltering = offloadFilter,
            bleOffloadedBatching = offloadBatch,
            wifiDirectSupported = wifiDirect,
            wifiAwareSupported = wifiAwareHw,
            wifiAwareAvailableNow = wifiAwareNow,
            wifi5GhzSupported = wifi5Ghz,
            wifi6GhzSupported = wifi6Ghz,
            wifiRttSupported = wifiRtt,
            keystoreVaultAvailable = KeystoreVault.isAvailable(),
            gpsHardwareSupported = pm.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS),
            micHardwareSupported = pm.hasSystemFeature(PackageManager.FEATURE_MICROPHONE),
            cameraHardwareSupported = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        )
    }
}
