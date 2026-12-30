package com.example

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.aethermesh.app.crypto.KeystoreVault
import com.aethermesh.app.media.QrCodeHelper
import com.aethermesh.app.service.AetherMeshService
import com.aethermesh.app.ui.AetherMeshScreen
import com.aethermesh.app.ui.AetherMeshViewModel
import com.aethermesh.app.util.ErrorLogStore
import com.aethermesh.app.util.PowerAndRomHelper
import com.example.ui.theme.AetherMeshTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(PowerAndRomHelper.wrapLocaleContext(newBase))
    }

    private val meshViewModel: AetherMeshViewModel by viewModels()
    private var serviceBound = false
    private var bluetoothPromptShown = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? AetherMeshService.LocalBinder ?: return
            serviceBound = true
            meshViewModel.attachService(binder.getService())
            meshViewModel.onPermissionsUpdated(countMissingPermissions())
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceBound = false
            meshViewModel.detachService()
        }
    }

    private val enableBluetoothLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        meshViewModel.refreshPowerStatus()
        if (!isBluetoothAdapterOff()) {
            startAndBindMeshService()
        } else if (result.resultCode != RESULT_OK) {
            meshViewModel.showToast(getString(R.string.bluetooth_still_off_toast))
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val missing = countMissingPermissions()
        meshViewModel.onPermissionsUpdated(missing)
        startAndBindMeshService()
        promptEnableBluetooth(force = false)
    }

    // Optional separate step for Android 10+ Background Location (required for reliable GPS in background/SOS)
    private val backgroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        meshViewModel.refreshPowerStatus()
    }

    // Zero-permission Photo Picker for micro-images
    private val imagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { decodeBitmapFromUri(uri) }
            if (bmp != null) meshViewModel.sendMicroImageBitmap(bmp)
        }
    }

    // Camera preview capture for micro-images
    private val cameraPreviewLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        if (bitmap != null) {
            meshViewModel.sendMicroImageBitmap(bitmap)
        }
    }

    // Zero-permission Photo Picker to decode private channel QR codes offline
    private val qrImagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val decoded = withContext(Dispatchers.IO) {
                val bmp = decodeBitmapFromUri(uri) ?: return@withContext null
                val res = QrCodeHelper.decodeQrFromBitmap(bmp)
                bmp.recycle()
                res
            }
            if (decoded != null) {
                meshViewModel.joinChannelFromQr(decoded)
            } else {
                meshViewModel.showToast("No se detectó un código QR válido en la imagen")
            }
        }
    }

    // Camera capture to decode private channel QR codes offline
    private val qrCameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        if (bitmap == null) return@registerForActivityResult
        lifecycleScope.launch {
            val decoded = withContext(Dispatchers.Default) {
                val res = QrCodeHelper.decodeQrFromBitmap(bitmap)
                bitmap.recycle()
                res
            }
            if (decoded != null) {
                meshViewModel.joinChannelFromQr(decoded)
            } else {
                meshViewModel.showToast("No se detectó un código QR válido en la foto")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        ErrorLogStore.init(applicationContext)
        KeystoreVault.init(applicationContext)

        setContent {
            AetherMeshTheme {
                AetherMeshScreen(
                    viewModel = meshViewModel,
                    onRequestPermissions = { requestAllMeshPermissions() },
                    onLaunchCamera = { launchCameraIfPermitted() },
                    onPickGalleryImage = {
                        imagePickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onScanQrFromGallery = {
                        qrImagePickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onScanQrFromCamera = { launchQrCameraIfPermitted() },
                    onRequestBackgroundLocation = { requestBackgroundLocationIfNeeded() },
                    onRequestEnableBluetooth = { promptEnableBluetooth(force = true) },
                    onStopMeshService = { stopMeshAndExit() }
                )
            }
        }

        val missing = countMissingPermissions()
        meshViewModel.onPermissionsUpdated(missing)
        if (missing > 0) {
            requestAllMeshPermissions()
        } else {
            startAndBindMeshService()
            promptEnableBluetooth(force = false)
        }
    }

    override fun onStart() {
        super.onStart()
        if (!serviceBound) {
            val intent = Intent(this, AetherMeshService::class.java)
            bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    override fun onResume() {
        super.onResume()
        if (serviceBound) {
            meshViewModel.onPermissionsUpdated(countMissingPermissions())
            meshViewModel.refreshPowerStatus()
        }
        if (!bluetoothPromptShown && hasBluetoothConnectPermission()) {
            promptEnableBluetooth(force = false)
        }
    }

    override fun onStop() {
        super.onStop()
        if (serviceBound) {
            runCatching { unbindService(serviceConnection) }
            serviceBound = false
            meshViewModel.detachService()
        }
    }

    private fun requestBackgroundLocationIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            meshViewModel.refreshPowerStatus()
            return
        }
        val fineGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted) {
            permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            return
        }
        val bgGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!bgGranted) {
            backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            meshViewModel.refreshPowerStatus()
        }
    }

    private fun launchCameraIfPermitted() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            cameraPreviewLauncher.launch(null)
        } else {
            meshViewModel.showToast("Concede permiso de cámara para tomar fotos comprimidas")
            permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
        }
    }

    private fun launchQrCameraIfPermitted() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            qrCameraLauncher.launch(null)
        } else {
            meshViewModel.showToast("Concede permiso de cámara para escanear códigos QR")
            permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
        }
    }

    private fun decodeBitmapFromUri(uri: android.net.Uri): Bitmap? {
        return runCatching {
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            }
        }.onFailure { err ->
            ErrorLogStore.recordWarn("MainActivity", "Bitmap decode from URI failed", err)
        }.getOrNull()
    }

    private fun requiredRuntimePermissions(): List<String> {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
            perms.add(Manifest.permission.BLUETOOTH_ADVERTISE)
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.NEARBY_WIFI_DEVICES)
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return perms
    }

    private fun countMissingPermissions(): Int {
        return requiredRuntimePermissions().count { perm ->
            ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestAllMeshPermissions() {
        val missing = requiredRuntimePermissions().filter { perm ->
            ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            startAndBindMeshService()
            promptEnableBluetooth(force = false)
        }
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }

    private fun isBluetoothAdapterOff(): Boolean {
        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return false
        val adapter = bm.adapter ?: return false
        return !adapter.isEnabled
    }

    private fun promptEnableBluetooth(force: Boolean) {
        if (!isBluetoothAdapterOff()) return
        if (!hasBluetoothConnectPermission()) {
            if (force) requestAllMeshPermissions()
            return
        }
        if (!force && bluetoothPromptShown) return
        bluetoothPromptShown = true
        runCatching {
            enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }.onFailure { err ->
            ErrorLogStore.recordWarn("MainActivity", "ACTION_REQUEST_ENABLE launch failed", err)
            meshViewModel.showToast(getString(R.string.bluetooth_still_off_toast))
        }
    }

    private fun startAndBindMeshService() {
        val intent = Intent(this, AetherMeshService::class.java).apply {
            action = AetherMeshService.ACTION_START
        }
        runCatching { ContextCompat.startForegroundService(this, intent) }
        if (!serviceBound) {
            bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    private fun stopMeshAndExit() {
        if (serviceBound) {
            runCatching { unbindService(serviceConnection) }
            serviceBound = false
            meshViewModel.detachService()
        }
        val stopIntent = Intent(this, AetherMeshService::class.java).apply {
            action = AetherMeshService.ACTION_STOP
        }
        runCatching { startService(stopIntent) }
            .onFailure { runCatching { stopService(Intent(this, AetherMeshService::class.java)) } }
        finish()
    }
}
