package com.aethermesh.app.radio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.aethermesh.app.model.BlePhyMode
import com.aethermesh.app.util.ErrorLogStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure-Kotlin BLE chunk fragmenter & MAC-independent reassembler.
 * Keying by (tag, totalParts) instead of BLE MAC avoids packet drops when Android
 * rotates Resolvable Private Addresses (RPA) mid-burst on Legacy 20-byte links.
 */
class BleChunkAssembler(
    private val reassemblyTimeoutMs: Long = 10_000L
) {
    companion object {
        const val FRAG_MAGIC: Byte = 0xA7.toByte()
        const val FRAG_HEADER_SIZE = 5
        const val MAX_CHUNKS = 64
        const val MAX_ACTIVE_REASSEMBLIES = 64
    }

    private data class ReassemblyBuffer(
        val totalParts: Int,
        val createdAtMs: Long,
        val parts: ConcurrentHashMap<Int, ByteArray> = ConcurrentHashMap()
    )

    private val tagCounter = AtomicInteger((SecureRandom().nextInt(0xFFFE) + 1))
    private val reassemblyMap = ConcurrentHashMap<Long, ReassemblyBuffer>()

    fun fragmentPacket(packet: ByteArray, maxChunkPayload: Int): List<ByteArray> {
        val tag = ((tagCounter.getAndIncrement() - 1) % 0xFFFF) + 1
        val totalParts = ((packet.size + maxChunkPayload - 1) / maxChunkPayload).coerceIn(1, 255)
        return List(totalParts) { i ->
            val start = i * maxChunkPayload
            val end = (start + maxChunkPayload).coerceAtMost(packet.size)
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

    fun onChunkReceived(data: ByteArray, nowMs: Long = System.currentTimeMillis()): ByteArray? {
        if (data.size <= FRAG_HEADER_SIZE || data[0] != FRAG_MAGIC) return null
        val buf = ByteBuffer.wrap(data)
        buf.get()
        val tag = buf.short.toInt() and 0xFFFF
        val idx = buf.get().toInt() and 0xFF
        val total = buf.get().toInt() and 0xFF
        if (total <= 0 || total > MAX_CHUNKS || idx >= total) return null

        val payload = ByteArray(data.size - FRAG_HEADER_SIZE)
        System.arraycopy(data, FRAG_HEADER_SIZE, payload, 0, payload.size)

        if (total == 1) return payload

        val key = (tag.toLong() shl 8) or total.toLong()
        reassemblyMap.entries.removeIf { nowMs - it.value.createdAtMs > reassemblyTimeoutMs }
        val reassembly = reassemblyMap[key] ?: run {
            if (reassemblyMap.size >= MAX_ACTIVE_REASSEMBLIES) {
                reassemblyMap.entries.minByOrNull { it.value.createdAtMs }?.key?.let { reassemblyMap.remove(it) }
            }
            val created = ReassemblyBuffer(total, nowMs)
            reassemblyMap.putIfAbsent(key, created) ?: created
        }
        reassembly.parts[idx] = payload
        if (reassembly.parts.size == reassembly.totalParts) {
            reassemblyMap.remove(key)
            val totalLen = (0 until reassembly.totalParts).sumOf { reassembly.parts[it]?.size ?: 0 }
            val assembled = ByteArray(totalLen)
            var offset = 0
            for (i in 0 until reassembly.totalParts) {
                val part = reassembly.parts[i] ?: return null
                System.arraycopy(part, 0, assembled, offset, part.size)
                offset += part.size
            }
            return assembled
        }
        return null
    }

    fun clear() {
        reassemblyMap.clear()
    }
}

class BleMeshTransceiver(
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val onPacketBytesReceived: (bytes: ByteArray, rssi: Int, address: String?) -> Unit
) {
    companion object {
        private const val TAG = "BleMeshTransceiver"
        const val MANUFACTURER_ID = 0xFFFF
        private const val FRAG_MAGIC: Byte = BleChunkAssembler.FRAG_MAGIC
        private const val MAX_EXT_CHUNK_BYTES = 180
        private const val MAX_LEGACY_CHUNK_BYTES = 20
        private const val EXT_PACING_MS = 140L
        private const val EXT_PACING_LOW_POWER_MS = 220L
        private const val LEGACY_PACING_MS = 110L
        private const val LEGACY_PACING_LOW_POWER_MS = 190L
        private const val REASSEMBLY_TIMEOUT_MS = 10_000L
    }

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager?.adapter
    private val advertiser: BluetoothLeAdvertiser? get() = bluetoothAdapter?.bluetoothLeAdvertiser
    private val scanner: BluetoothLeScanner? get() = bluetoothAdapter?.bluetoothLeScanner

    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    private val _phyMode = MutableStateFlow(BlePhyMode.INACTIVE)
    val phyMode: StateFlow<BlePhyMode> = _phyMode.asStateFlow()

    private val _statusText = MutableStateFlow("BLE inactivo")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _extendedSupported = MutableStateFlow(false)
    val extendedSupported: StateFlow<Boolean> = _extendedSupported.asStateFlow()

    private val _codedSupported = MutableStateFlow(false)
    val codedSupported: StateFlow<Boolean> = _codedSupported.asStateFlow()

    private val _lowPowerMode = MutableStateFlow(false)
    val lowPowerMode: StateFlow<Boolean> = _lowPowerMode.asStateFlow()

    private val _bluetoothEnabled = MutableStateFlow(bluetoothAdapter?.isEnabled == true)
    val bluetoothEnabled: StateFlow<Boolean> = _bluetoothEnabled.asStateFlow()

    @Volatile
    private var neighborCount: Int = 0

    @Volatile
    private var activeTxBoost: Boolean = false
    private var txBoostResetJob: Job? = null

    private var activeAdvertisingSet: AdvertisingSet? = null
    private var isLegacyAdvertising = false
    private var isScanning = false
    private var receiverRegistered = false
    private var lastInitialPayload: ByteArray = ByteArray(0)
    private val chunkAssembler = BleChunkAssembler(REASSEMBLY_TIMEOUT_MS)
    private val txQueue = Channel<ByteArray>(capacity = 128)
    private var txPumpJob: Job? = null

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            when (state) {
                BluetoothAdapter.STATE_ON -> {
                    _bluetoothEnabled.value = true
                    start(lastInitialPayload)
                }
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    _bluetoothEnabled.value = false
                    activeAdvertisingSet = null
                    isLegacyAdvertising = false
                    isScanning = false
                    _isActive.value = false
                    _phyMode.value = BlePhyMode.INACTIVE
                    _statusText.value = "Bluetooth apagado"
                }
            }
        }
    }

    private val advertisingSetCallback = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(advertisingSet: AdvertisingSet?, txPower: Int, status: Int) {
            if (status == ADVERTISE_SUCCESS && advertisingSet != null) {
                activeAdvertisingSet = advertisingSet
                _isActive.value = true
            } else {
                if (_phyMode.value == BlePhyMode.CODED_S8_LR) {
                    startAdvertisingInternal(useCodedS8 = false, allowLegacyFallback = true)
                } else {
                    startLegacyAdvertising()
                }
            }
        }

        override fun onAdvertisingSetStopped(advertisingSet: AdvertisingSet?) {
            activeAdvertisingSet = null
        }
    }

    private val legacyAdvertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            isLegacyAdvertising = true
            _isActive.value = true
            _phyMode.value = BlePhyMode.LEGACY_1M
            _statusText.value = "BLE 1M Legacy activo"
        }

        override fun onStartFailure(errorCode: Int) {
            isLegacyAdvertising = false
            _statusText.value = "BLE ADV err $errorCode"
            ErrorLogStore.recordWarn(TAG, "Legacy BLE advertise failed: code=$errorCode")
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handleScanResult(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { handleScanResult(it) }
        override fun onScanFailed(errorCode: Int) {
            isScanning = false
            _statusText.value = "BLE Scan err $errorCode"
            ErrorLogStore.recordWarn(TAG, "BLE scan failed: code=$errorCode")
        }
    }

    fun hasBlePermissions(): Boolean {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                android.Manifest.permission.BLUETOOTH_SCAN,
                android.Manifest.permission.BLUETOOTH_ADVERTISE,
                android.Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            listOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return perms.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    }

    private fun ensureBluetoothReceiverRegistered() {
        if (receiverRegistered) return
        runCatching {
            val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
            ContextCompat.registerReceiver(
                context,
                bluetoothStateReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            receiverRegistered = true
        }
    }

    fun refreshBluetoothState() {
        val enabled = (bluetoothAdapter?.isEnabled == true)
        _bluetoothEnabled.value = enabled
        if (enabled && !_isActive.value && hasBlePermissions()) {
            start(lastInitialPayload)
        }
    }

    fun start(initialPayload: ByteArray = ByteArray(0)) {
        if (initialPayload.isNotEmpty()) {
            lastInitialPayload = initialPayload
        }
        ensureBluetoothReceiverRegistered()

        val adapter = bluetoothAdapter ?: run {
            _bluetoothEnabled.value = false
            _isActive.value = false
            _phyMode.value = BlePhyMode.INACTIVE
            _statusText.value = "Sin adaptador BLE"
            return
        }
        _bluetoothEnabled.value = adapter.isEnabled
        if (!hasBlePermissions()) {
            _isActive.value = false
            _phyMode.value = BlePhyMode.INACTIVE
            _statusText.value = "Permisos BLE pendientes"
            return
        }
        if (!adapter.isEnabled) {
            _isActive.value = false
            _phyMode.value = BlePhyMode.INACTIVE
            _statusText.value = "Bluetooth apagado"
            return
        }
        if (_isActive.value && isScanning && (activeAdvertisingSet != null || isLegacyAdvertising)) {
            return
        }

        val extOk = adapter.isLeExtendedAdvertisingSupported
        val codedOk = adapter.isLeCodedPhySupported
        _extendedSupported.value = extOk
        _codedSupported.value = codedOk

        startScanning()
        startTxPump()
        if (extOk) {
            startAdvertisingInternal(useCodedS8 = codedOk, allowLegacyFallback = true, initialData = lastInitialPayload)
        } else {
            startLegacyAdvertising(lastInitialPayload)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertisingInternal(useCodedS8: Boolean, allowLegacyFallback: Boolean, initialData: ByteArray = ByteArray(0)) {
        val adv = advertiser ?: return
        runCatching {
            activeAdvertisingSet?.let { adv.stopAdvertisingSet(advertisingSetCallback) }
            val phy = if (useCodedS8) BluetoothDevice.PHY_LE_CODED else BluetoothDevice.PHY_LE_1M
            _phyMode.value = if (useCodedS8) BlePhyMode.CODED_S8_LR else BlePhyMode.LEGACY_1M
            _statusText.value = if (useCodedS8) "BLE Coded LR (S8/S2 auto)" else "BLE 1M Extended activo"

            val advInterval = when {
                activeTxBoost -> AdvertisingSetParameters.INTERVAL_LOW
                _lowPowerMode.value -> AdvertisingSetParameters.INTERVAL_HIGH
                else -> AdvertisingSetParameters.INTERVAL_MEDIUM
            }
            val txPower = when {
                activeTxBoost -> AdvertisingSetParameters.TX_POWER_HIGH
                _lowPowerMode.value -> AdvertisingSetParameters.TX_POWER_MEDIUM
                else -> AdvertisingSetParameters.TX_POWER_HIGH
            }
            val params = AdvertisingSetParameters.Builder()
                .setLegacyMode(false)
                .setConnectable(false)
                .setScannable(false)
                .setInterval(advInterval)
                .setTxPowerLevel(txPower)
                .setPrimaryPhy(phy)
                .setSecondaryPhy(phy)
                .build()

            val advData = if (initialData.isNotEmpty()) {
                buildAdvertiseData(initialData.copyOf(initialData.size.coerceAtMost(MAX_EXT_CHUNK_BYTES)))
            } else {
                AdvertiseData.Builder()
                    .setIncludeDeviceName(false)
                    .setIncludeTxPowerLevel(false)
                    .addManufacturerData(MANUFACTURER_ID, byteArrayOf(FRAG_MAGIC, 0, 0, 0, 1))
                    .build()
            }
            adv.startAdvertisingSet(params, advData, null, null, null, advertisingSetCallback)
        }.onFailure { err ->
            Log.w(TAG, "startAdvertisingSet fallback: ${err.message}")
            ErrorLogStore.recordWarn(TAG, "BLE Extended adv fallback", err)
            if (useCodedS8 && allowLegacyFallback) startAdvertisingInternal(false, true, initialData)
            else startLegacyAdvertising(initialData)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLegacyAdvertising(initialData: ByteArray = ByteArray(0)) {
        val adv = advertiser ?: return
        runCatching {
            val advMode = when {
                activeTxBoost -> AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
                _lowPowerMode.value -> AdvertiseSettings.ADVERTISE_MODE_LOW_POWER
                else -> AdvertiseSettings.ADVERTISE_MODE_BALANCED
            }
            val txPower = when {
                activeTxBoost -> AdvertiseSettings.ADVERTISE_TX_POWER_HIGH
                _lowPowerMode.value -> AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM
                else -> AdvertiseSettings.ADVERTISE_TX_POWER_HIGH
            }
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(advMode)
                .setTxPowerLevel(txPower)
                .setConnectable(false)
                .build()
            val payload = if (initialData.isNotEmpty()) initialData.copyOf(initialData.size.coerceAtMost(MAX_LEGACY_CHUNK_BYTES))
            else byteArrayOf(FRAG_MAGIC, 0, 0, 0, 1)
            val data = AdvertiseData.Builder().setIncludeDeviceName(false).addManufacturerData(MANUFACTURER_ID, payload).build()
            adv.startAdvertising(settings, data, legacyAdvertiseCallback)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startScanning() {
        val bleScanner = scanner ?: return
        if (isScanning) return
        runCatching {
            val scanMode = if (_lowPowerMode.value) {
                ScanSettings.SCAN_MODE_BALANCED
            } else {
                ScanSettings.SCAN_MODE_LOW_LATENCY
            }
            val filter = ScanFilter.Builder().setManufacturerData(MANUFACTURER_ID, byteArrayOf()).build()
            val settings = ScanSettings.Builder()
                .setScanMode(scanMode)
                .setLegacy(false)
                .setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
                .build()
            bleScanner.startScan(listOf(filter), settings, scanCallback)
            isScanning = true
        }.onFailure {
            runCatching {
                val scanMode = if (_lowPowerMode.value) ScanSettings.SCAN_MODE_BALANCED else ScanSettings.SCAN_MODE_LOW_LATENCY
                val filter = ScanFilter.Builder().setManufacturerData(MANUFACTURER_ID, byteArrayOf()).build()
                val legacy = ScanSettings.Builder().setScanMode(scanMode).build()
                bleScanner.startScan(listOf(filter), legacy, scanCallback)
                isScanning = true
            }
        }
    }

    private fun refreshActiveAdvertisingProfile(seedChunk: ByteArray = lastInitialPayload) {
        if (!hasBlePermissions() || !_isActive.value) return
        if (seedChunk.isNotEmpty()) lastInitialPayload = seedChunk
        if (_extendedSupported.value) {
            startAdvertisingInternal(
                useCodedS8 = _codedSupported.value,
                allowLegacyFallback = true,
                initialData = lastInitialPayload
            )
        } else if (isLegacyAdvertising) {
            updateLegacyAdvertisingData(lastInitialPayload)
        }
    }

    @SuppressLint("MissingPermission")
    fun setPowerSaveMode(lowPower: Boolean) {
        if (_lowPowerMode.value == lowPower) return
        _lowPowerMode.value = lowPower
        if (!hasBlePermissions() || !_isActive.value) return
        runCatching {
            if (isScanning) {
                scanner?.stopScan(scanCallback)
                isScanning = false
            }
            startScanning()
        }
        refreshActiveAdvertisingProfile()
        val statusSuffix = if (lowPower) " · Eco" else ""
        _statusText.value = when (_phyMode.value) {
            BlePhyMode.CODED_S8_LR -> "BLE Coded LR$statusSuffix"
            BlePhyMode.LEGACY_1M -> "BLE 1M$statusSuffix"
            BlePhyMode.INACTIVE -> "BLE inactivo"
        }
    }

    fun setNeighborCount(count: Int) {
        neighborCount = count.coerceAtLeast(0)
    }

    private fun startTxPump() {
        if (txPumpJob?.isActive == true) return
        txPumpJob = scope.launch(Dispatchers.Default) {
            for (chunk in txQueue) {
                if (!hasBlePermissions() || !_isActive.value) continue
                txBoostResetJob?.cancel()
                val transitionedToBoost = if (!activeTxBoost) {
                    activeTxBoost = true
                    refreshActiveAdvertisingProfile(chunk)
                    delay(40L)
                    true
                } else {
                    false
                }
                val extSet = activeAdvertisingSet
                val lowPwr = _lowPowerMode.value
                val densityExtraMs = when {
                    neighborCount >= 8 -> 120L
                    neighborCount >= 4 -> 60L
                    else -> 0L
                }
                if (extSet != null) {
                    if (!transitionedToBoost) {
                        runCatching { extSet.setAdvertisingData(buildAdvertiseData(chunk)) }
                    }
                    delay((if (lowPwr) EXT_PACING_LOW_POWER_MS else EXT_PACING_MS) + densityExtraMs)
                } else if (isLegacyAdvertising) {
                    if (!transitionedToBoost) {
                        updateLegacyAdvertisingData(chunk)
                    }
                    delay((if (lowPwr) LEGACY_PACING_LOW_POWER_MS else LEGACY_PACING_MS) + densityExtraMs)
                }
                txBoostResetJob = scope.launch {
                    delay(1_500L)
                    if (activeTxBoost) {
                        activeTxBoost = false
                        refreshActiveAdvertisingProfile()
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateLegacyAdvertisingData(chunk: ByteArray) {
        val adv = advertiser ?: return
        runCatching {
            adv.stopAdvertising(legacyAdvertiseCallback)
            val advMode = when {
                activeTxBoost -> AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
                _lowPowerMode.value -> AdvertiseSettings.ADVERTISE_MODE_LOW_POWER
                else -> AdvertiseSettings.ADVERTISE_MODE_BALANCED
            }
            val txPower = when {
                activeTxBoost -> AdvertiseSettings.ADVERTISE_TX_POWER_HIGH
                _lowPowerMode.value -> AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM
                else -> AdvertiseSettings.ADVERTISE_TX_POWER_HIGH
            }
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(advMode)
                .setTxPowerLevel(txPower)
                .setConnectable(false)
                .build()
            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addManufacturerData(MANUFACTURER_ID, chunk)
                .build()
            adv.startAdvertising(settings, data, legacyAdvertiseCallback)
        }
    }

    fun broadcastPacket(rawPacket: ByteArray) {
        if (!hasBlePermissions() || !_isActive.value) return
        val maxChunk = if (activeAdvertisingSet != null) MAX_EXT_CHUNK_BYTES else if (isLegacyAdvertising) MAX_LEGACY_CHUNK_BYTES else return
        chunkAssembler.fragmentPacket(rawPacket, maxChunk).forEach { chunk ->
            txQueue.trySend(chunk)
        }
    }

    private fun buildAdvertiseData(chunk: ByteArray): AdvertiseData {
        return AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addManufacturerData(MANUFACTURER_ID, chunk)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun handleScanResult(result: ScanResult) {
        val data = result.scanRecord?.getManufacturerSpecificData(MANUFACTURER_ID) ?: return
        val assembled = chunkAssembler.onChunkReceived(data) ?: return
        val address = runCatching { result.device?.address }.getOrNull()
        onPacketBytesReceived(assembled, result.rssi, address)
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        txBoostResetJob?.cancel()
        txBoostResetJob = null
        activeTxBoost = false
        txPumpJob?.cancel()
        txPumpJob = null
        while (txQueue.tryReceive().isSuccess) { /* drain stale frames */ }
        chunkAssembler.clear()
        runCatching {
            if (hasBlePermissions()) {
                activeAdvertisingSet?.let { advertiser?.stopAdvertisingSet(advertisingSetCallback) }
                if (isLegacyAdvertising) advertiser?.stopAdvertising(legacyAdvertiseCallback)
                if (isScanning) scanner?.stopScan(scanCallback)
            }
        }
        activeAdvertisingSet = null
        isLegacyAdvertising = false
        isScanning = false
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(bluetoothStateReceiver) }
            receiverRegistered = false
        }
        _isActive.value = false
        _phyMode.value = BlePhyMode.INACTIVE
        _statusText.value = "BLE detenido"
    }
}
