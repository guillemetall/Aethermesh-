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
import java.util.concurrent.atomic.AtomicLong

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
        private const val PRUNE_INTERVAL_MS = 2_000L
    }

    private data class ReassemblyBuffer(
        val totalParts: Int,
        val createdAtMs: Long,
        val parts: ConcurrentHashMap<Int, ByteArray> = ConcurrentHashMap()
    )

    private val tagCounter = AtomicInteger((SecureRandom().nextInt(0xFFFE) + 1))
    private val reassemblyMap = ConcurrentHashMap<Long, ReassemblyBuffer>()
    private val lastPruneMs = AtomicLong(0L)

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
        val prevPrune = lastPruneMs.get()
        if (nowMs - prevPrune >= PRUNE_INTERVAL_MS && lastPruneMs.compareAndSet(prevPrune, nowMs)) {
            reassemblyMap.entries.removeIf { nowMs - it.value.createdAtMs > reassemblyTimeoutMs }
        }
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
        private const val ADV_STOP_SETTLE_MS = 35L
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

    private val advLock = Any()

    @Volatile
    private var activeAdvertisingSet: AdvertisingSet? = null

    @Volatile
    private var activeAdvSetCallback: AdvertisingSetCallback? = null

    @Volatile
    private var activeLegacyCallback: AdvertiseCallback? = null

    @Volatile
    private var isLegacyAdvertising = false

    @Volatile
    private var advStartInFlight = false

    @Volatile
    private var isScanning = false

    @Volatile
    private var receiverRegistered = false

    @Volatile
    private var lastInitialPayload: ByteArray = ByteArray(0)

    private var restartAdvJob: Job? = null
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
                    clearRadioState("Bluetooth apagado")
                }
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handleScanResult(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { handleScanResult(it) }
        override fun onScanFailed(errorCode: Int) {
            isScanning = false
            // SCAN_FAILED_ALREADY_STARTED = 1 is benign if scan was already active
            if (errorCode != SCAN_FAILED_ALREADY_STARTED) {
                _statusText.value = "BLE Scan err $errorCode"
                ErrorLogStore.recordWarn(TAG, "BLE scan failed: code=$errorCode")
            } else {
                isScanning = true
            }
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

    private fun clearRadioState(reasonText: String) {
        synchronized(advLock) {
            activeAdvertisingSet = null
            activeAdvSetCallback = null
            activeLegacyCallback = null
            isLegacyAdvertising = false
            advStartInFlight = false
            isScanning = false
        }
        _isActive.value = false
        _phyMode.value = BlePhyMode.INACTIVE
        _statusText.value = reasonText
    }

    fun refreshBluetoothState() {
        val enabled = (bluetoothAdapter?.isEnabled == true)
        _bluetoothEnabled.value = enabled
        if (enabled && !_isActive.value && !advStartInFlight && hasBlePermissions()) {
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
            clearRadioState("Sin adaptador BLE")
            return
        }
        _bluetoothEnabled.value = adapter.isEnabled
        if (!hasBlePermissions()) {
            clearRadioState("Permisos BLE pendientes")
            return
        }
        if (!adapter.isEnabled) {
            clearRadioState("Bluetooth apagado")
            return
        }
        synchronized(advLock) {
            if (advStartInFlight || (_isActive.value && isScanning && (activeAdvertisingSet != null || isLegacyAdvertising))) {
                return
            }
            advStartInFlight = true
        }

        val extOk = adapter.isLeExtendedAdvertisingSupported
        val codedOk = adapter.isLeCodedPhySupported
        _extendedSupported.value = extOk
        _codedSupported.value = codedOk

        startScanning()
        startTxPump()
        scheduleAdvertisingRestart(
            useExtended = extOk,
            useCodedS8 = codedOk,
            initialData = lastInitialPayload
        )
    }

    private fun scheduleAdvertisingRestart(
        useExtended: Boolean,
        useCodedS8: Boolean,
        initialData: ByteArray
    ) {
        restartAdvJob?.cancel()
        restartAdvJob = scope.launch(Dispatchers.Default) {
            stopCurrentAdvertisingLocked()
            delay(ADV_STOP_SETTLE_MS)
            if (!hasBlePermissions() || bluetoothAdapter?.isEnabled != true) {
                synchronized(advLock) { advStartInFlight = false }
                return@launch
            }
            if (useExtended) {
                startAdvertisingInternal(useCodedS8 = useCodedS8, allow1MFallback = true, initialData = initialData)
            } else {
                startLegacyAdvertising(initialData)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopCurrentAdvertisingLocked() {
        val adv = advertiser
        synchronized(advLock) {
            activeAdvSetCallback?.let { cb ->
                runCatching { adv?.stopAdvertisingSet(cb) }
            }
            activeAdvSetCallback = null
            activeAdvertisingSet = null

            activeLegacyCallback?.let { cb ->
                runCatching { adv?.stopAdvertising(cb) }
            }
            activeLegacyCallback = null
            isLegacyAdvertising = false
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertisingInternal(
        useCodedS8: Boolean,
        allow1MFallback: Boolean,
        initialData: ByteArray = ByteArray(0)
    ) {
        val adv = advertiser ?: run {
            synchronized(advLock) { advStartInFlight = false }
            return
        }
        // Always allocate a fresh AdvertisingSetCallback so Android never throws
        // IllegalArgumentException("callback instance already associated with advertising")
        val callback = object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(advertisingSet: AdvertisingSet?, txPower: Int, status: Int) {
                synchronized(advLock) {
                    if (activeAdvSetCallback !== this) {
                        // Stale callback from an older superseded start; stop silently
                        advertisingSet?.let { runCatching { adv.stopAdvertisingSet(this) } }
                        return
                    }
                    if (status == ADVERTISE_SUCCESS && advertisingSet != null) {
                        activeAdvertisingSet = advertisingSet
                        advStartInFlight = false
                        _isActive.value = true
                        val ecoSuffix = if (_lowPowerMode.value) " · Eco" else ""
                        _phyMode.value = if (useCodedS8) BlePhyMode.CODED_S8_LR else BlePhyMode.LEGACY_1M
                        _statusText.value = if (useCodedS8) "BLE Coded LR$ecoSuffix" else "BLE 1M Extended$ecoSuffix"
                        return
                    }
                    activeAdvSetCallback = null
                    activeAdvertisingSet = null
                }
                if (useCodedS8 && allow1MFallback) {
                    startAdvertisingInternal(useCodedS8 = false, allow1MFallback = false, initialData = initialData)
                } else {
                    startLegacyAdvertising(initialData)
                }
            }

            override fun onAdvertisingSetStopped(advertisingSet: AdvertisingSet?) {
                synchronized(advLock) {
                    if (activeAdvSetCallback === this) {
                        activeAdvSetCallback = null
                        activeAdvertisingSet = null
                    }
                }
            }
        }

        val started = runCatching {
            val phy = if (useCodedS8) BluetoothDevice.PHY_LE_CODED else BluetoothDevice.PHY_LE_1M
            val advInterval = if (_lowPowerMode.value) {
                AdvertisingSetParameters.INTERVAL_HIGH
            } else {
                AdvertisingSetParameters.INTERVAL_MEDIUM
            }
            val txPower = if (_lowPowerMode.value) {
                AdvertisingSetParameters.TX_POWER_MEDIUM
            } else {
                AdvertisingSetParameters.TX_POWER_HIGH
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
                buildDefaultBeaconData()
            }

            synchronized(advLock) {
                activeAdvSetCallback = callback
                advStartInFlight = true
            }
            adv.startAdvertisingSet(params, advData, null, null, null, callback)
            true
        }.onFailure { err ->
            synchronized(advLock) {
                if (activeAdvSetCallback === callback) activeAdvSetCallback = null
            }
            Log.w(TAG, "startAdvertisingSet fallback: ${err.message}")
            ErrorLogStore.recordWarn(TAG, "BLE Extended adv fallback", err)
        }.getOrDefault(false)

        if (!started) {
            if (useCodedS8 && allow1MFallback) {
                startAdvertisingInternal(useCodedS8 = false, allow1MFallback = false, initialData = initialData)
            } else {
                startLegacyAdvertising(initialData)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLegacyAdvertising(initialData: ByteArray = ByteArray(0)) {
        val adv = advertiser ?: run {
            synchronized(advLock) { advStartInFlight = false }
            return
        }
        val callback = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                synchronized(advLock) {
                    if (activeLegacyCallback !== this) {
                        runCatching { adv.stopAdvertising(this) }
                        return
                    }
                    isLegacyAdvertising = true
                    advStartInFlight = false
                }
                val ecoSuffix = if (_lowPowerMode.value) " · Eco" else ""
                _isActive.value = true
                _phyMode.value = BlePhyMode.LEGACY_1M
                _statusText.value = "BLE 1M$ecoSuffix"
            }

            override fun onStartFailure(errorCode: Int) {
                synchronized(advLock) {
                    if (activeLegacyCallback !== this) return
                    activeLegacyCallback = null
                    isLegacyAdvertising = false
                    advStartInFlight = false
                }
                if (errorCode != ADVERTISE_FAILED_ALREADY_STARTED) {
                    _statusText.value = "BLE ADV err $errorCode"
                    ErrorLogStore.recordWarn(TAG, "Legacy BLE advertise failed: code=$errorCode")
                }
            }
        }

        runCatching {
            synchronized(advLock) {
                activeLegacyCallback?.let { old -> runCatching { adv.stopAdvertising(old) } }
                activeLegacyCallback = callback
                isLegacyAdvertising = false
                advStartInFlight = true
            }
            val advMode = if (_lowPowerMode.value) {
                AdvertiseSettings.ADVERTISE_MODE_LOW_POWER
            } else {
                AdvertiseSettings.ADVERTISE_MODE_BALANCED
            }
            val txPower = if (_lowPowerMode.value) {
                AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM
            } else {
                AdvertiseSettings.ADVERTISE_TX_POWER_HIGH
            }
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(advMode)
                .setTxPowerLevel(txPower)
                .setConnectable(false)
                .build()
            val payload = if (initialData.isNotEmpty()) {
                initialData.copyOf(initialData.size.coerceAtMost(MAX_LEGACY_CHUNK_BYTES))
            } else {
                byteArrayOf(FRAG_MAGIC, 0, 0, 0, 1)
            }
            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addManufacturerData(MANUFACTURER_ID, payload)
                .build()
            adv.startAdvertising(settings, data, callback)
        }.onFailure { err ->
            synchronized(advLock) {
                if (activeLegacyCallback === callback) activeLegacyCallback = null
                advStartInFlight = false
            }
            ErrorLogStore.recordWarn(TAG, "Legacy BLE start failed", err)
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
        scheduleAdvertisingRestart(
            useExtended = _extendedSupported.value,
            useCodedS8 = _codedSupported.value,
            initialData = lastInitialPayload
        )
    }

    fun setNeighborCount(count: Int) {
        neighborCount = count.coerceAtLeast(0)
    }

    @SuppressLint("MissingPermission")
    private fun startTxPump() {
        if (txPumpJob?.isActive == true) return
        txPumpJob = scope.launch(Dispatchers.Default) {
            for (chunk in txQueue) {
                if (!hasBlePermissions() || bluetoothAdapter?.isEnabled != true) continue
                val lowPwr = _lowPowerMode.value
                val densityExtraMs = when {
                    neighborCount >= 8 -> 120L
                    neighborCount >= 4 -> 60L
                    else -> 0L
                }
                val extSet = activeAdvertisingSet
                if (extSet != null) {
                    // Swap extended payload in-place without tearing down the AdvertisingSet
                    runCatching { extSet.setAdvertisingData(buildAdvertiseData(chunk)) }
                    delay((if (lowPwr) EXT_PACING_LOW_POWER_MS else EXT_PACING_MS) + densityExtraMs)
                } else if (isLegacyAdvertising) {
                    updateLegacyAdvertisingDataSuspend(chunk)
                    delay((if (lowPwr) LEGACY_PACING_LOW_POWER_MS else LEGACY_PACING_MS) + densityExtraMs)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun updateLegacyAdvertisingDataSuspend(chunk: ByteArray) {
        val adv = advertiser ?: return
        val prev = synchronized(advLock) {
            val p = activeLegacyCallback
            activeLegacyCallback = null
            isLegacyAdvertising = false
            p
        }
        if (prev != null) {
            runCatching { adv.stopAdvertising(prev) }
            delay(20L)
        }
        startLegacyAdvertising(chunk)
    }

    fun broadcastPacket(rawPacket: ByteArray) {
        if (!hasBlePermissions() || !_isActive.value) return
        val maxChunk = if (activeAdvertisingSet != null) MAX_EXT_CHUNK_BYTES else if (isLegacyAdvertising) MAX_LEGACY_CHUNK_BYTES else return
        chunkAssembler.fragmentPacket(rawPacket, maxChunk).forEach { chunk ->
            txQueue.trySend(chunk)
        }
    }

    private fun buildDefaultBeaconData(): AdvertiseData {
        return AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addManufacturerData(MANUFACTURER_ID, byteArrayOf(FRAG_MAGIC, 0, 0, 0, 1))
            .build()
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
        restartAdvJob?.cancel()
        restartAdvJob = null
        txPumpJob?.cancel()
        txPumpJob = null
        while (txQueue.tryReceive().isSuccess) { /* drain stale frames */ }
        chunkAssembler.clear()
        if (hasBlePermissions()) {
            stopCurrentAdvertisingLocked()
            runCatching {
                if (isScanning) scanner?.stopScan(scanCallback)
            }
        } else {
            synchronized(advLock) {
                activeAdvSetCallback = null
                activeAdvertisingSet = null
                activeLegacyCallback = null
                isLegacyAdvertising = false
                advStartInFlight = false
            }
        }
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
