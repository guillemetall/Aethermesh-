package com.aethermesh.app.ui

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aethermesh.app.crypto.AetherCrypto
import com.aethermesh.app.media.ImageCompressionConfig
import com.aethermesh.app.media.RadioBitrateMode
import com.aethermesh.app.model.AetherPacket
import com.aethermesh.app.model.MeshChannel
import com.aethermesh.app.model.MeshMessage
import com.aethermesh.app.model.MeshRadioState
import com.aethermesh.app.model.MeshTelemetry
import com.aethermesh.app.model.NeighborNode
import com.aethermesh.app.model.RelayMode
import com.aethermesh.app.service.AetherMeshService
import com.aethermesh.app.ui.components.CompassTarget
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class AetherTab(val label: String) {
    CHAT("Chat"),
    NODES("Nodos"),
    CHANNELS("Canales"),
    NETWORK("Red")
}

data class AetherUiState(
    val selectedTab: AetherTab = AetherTab.CHAT,
    val messages: List<MeshMessage> = emptyList(),
    val channels: List<MeshChannel> = listOf(MeshChannel.publicDefault()),
    val peers: List<NeighborNode> = emptyList(),
    val radioState: MeshRadioState = MeshRadioState(),
    val telemetry: MeshTelemetry = MeshTelemetry(),
    val activeChannelHash: Short = AetherCrypto.PUBLIC_CHANNEL_HASH,
    val selectedPeerId: Int? = null,
    val isRecordingVoice: Boolean = false,
    val recordingElapsedMs: Long = 0L,
    val liveAmplitude: Float = 0f,
    val playingMessageId: String? = null,
    val playbackProgress: Float = 0f,
    val isToolsSheetOpen: Boolean = false,
    val isSosDialogOpen: Boolean = false,
    val isAddChannelDialogOpen: Boolean = false,
    val qrDialogChannel: MeshChannel? = null,
    val isMediaPickerOpen: Boolean = false,
    val imageConfig: ImageCompressionConfig = ImageCompressionConfig(),
    val previewImageBytes: ByteArray? = null,
    val compassTarget: CompassTarget? = null,
    val compassUserLocation: Pair<Double, Double>? = null,
    val missingPermissionsCount: Int = 0
) {
    val activeChannel: MeshChannel
        get() = channels.firstOrNull { it.channelHash == activeChannelHash } ?: MeshChannel.publicDefault()

    val selectedPeer: NeighborNode?
        get() = selectedPeerId?.let { id -> peers.firstOrNull { it.nodeId == id } }

    val activeBitrateMode: RadioBitrateMode
        get() = RadioBitrateMode.resolve(
            phyMode = radioState.blePhyMode,
            peerRssi = selectedPeer?.rssi,
            wifiDirectConnected = radioState.wifiDirectConnectedPeer != null,
            wifiAwareConnected = radioState.wifiAwarePeersCount > 0
        )

    val filteredMessages: List<MeshMessage>
        get() {
            val peerId = selectedPeerId
            return if (peerId != null) {
                messages.filter { msg ->
                    (msg.isOutgoing && msg.destinationId == peerId) ||
                        (!msg.isOutgoing && msg.senderId == peerId && msg.channelHash == null)
                }
            } else {
                messages.filter { msg ->
                    msg.type == com.aethermesh.app.model.MeshMessageType.SOS ||
                        msg.channelHash == activeChannelHash ||
                        (msg.channelHash == null && msg.destinationId == AetherPacket.BROADCAST_ID)
                }
            }
        }
}

class AetherMeshViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(AetherUiState())
    val uiState: StateFlow<AetherUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private var boundService: AetherMeshService? = null
    private val observerJobs = mutableListOf<Job>()

    fun attachService(service: AetherMeshService) {
        if (boundService === service) return
        detachService()
        boundService = service
        service.refreshSystemPowerStatus()
        service.router.refreshTelemetryNow()
        _uiState.value = _uiState.value.copy(
            messages = service.router.messages.value,
            channels = service.router.channels.value,
            peers = service.router.neighbors.value,
            radioState = service.radioState.value,
            telemetry = service.router.telemetry.value,
            imageConfig = service.imageConfig.value
        )

        observerJobs += viewModelScope.launch {
            service.router.messages.collect { list ->
                _uiState.value = _uiState.value.copy(messages = list)
            }
        }
        observerJobs += viewModelScope.launch {
            service.router.channels.collect { list ->
                val currentHash = _uiState.value.activeChannelHash
                val validHash = if (list.any { it.channelHash == currentHash }) {
                    currentHash
                } else {
                    AetherCrypto.PUBLIC_CHANNEL_HASH
                }
                _uiState.value = _uiState.value.copy(channels = list, activeChannelHash = validHash)
            }
        }
        observerJobs += viewModelScope.launch {
            service.router.neighbors.collect { peers ->
                val currentPeer = _uiState.value.selectedPeerId
                val validPeer = currentPeer?.takeIf { id -> peers.any { it.nodeId == id } }
                _uiState.value = _uiState.value.copy(peers = peers, selectedPeerId = validPeer)
            }
        }
        observerJobs += viewModelScope.launch {
            service.radioState.collect { radio ->
                _uiState.value = _uiState.value.copy(radioState = radio)
            }
        }
        observerJobs += viewModelScope.launch {
            service.router.telemetry.collect { tel ->
                _uiState.value = _uiState.value.copy(telemetry = tel)
            }
        }
        observerJobs += viewModelScope.launch {
            service.voiceCodec.isRecording.collect { rec ->
                _uiState.value = _uiState.value.copy(isRecordingVoice = rec)
            }
        }
        observerJobs += viewModelScope.launch {
            service.voiceCodec.recordingElapsedMs.collect { ms ->
                _uiState.value = _uiState.value.copy(recordingElapsedMs = ms)
            }
        }
        observerJobs += viewModelScope.launch {
            service.voiceCodec.liveAmplitude.collect { amp ->
                _uiState.value = _uiState.value.copy(liveAmplitude = amp)
            }
        }
        observerJobs += viewModelScope.launch {
            service.voiceCodec.playingMessageId.collect { id ->
                _uiState.value = _uiState.value.copy(playingMessageId = id)
            }
        }
        observerJobs += viewModelScope.launch {
            service.voiceCodec.playbackProgress.collect { prog ->
                _uiState.value = _uiState.value.copy(playbackProgress = prog)
            }
        }
        observerJobs += viewModelScope.launch {
            service.imageConfig.collect { cfg ->
                _uiState.value = _uiState.value.copy(imageConfig = cfg)
            }
        }
    }

    fun detachService() {
        observerJobs.forEach { it.cancel() }
        observerJobs.clear()
        boundService = null
    }

    fun onPermissionsUpdated(missingCount: Int) {
        _uiState.value = _uiState.value.copy(missingPermissionsCount = missingCount)
        boundService?.refreshSystemPowerStatus()
        if (missingCount == 0) {
            boundService?.startAllTransports()
        }
    }

    fun refreshPowerStatus() {
        val svc = boundService ?: return
        svc.refreshSystemPowerStatus()
        svc.router.refreshTelemetryNow()
        if (_uiState.value.missingPermissionsCount == 0) {
            svc.startAllTransports()
        }
    }

    fun selectTab(tab: AetherTab) {
        _uiState.value = _uiState.value.copy(selectedTab = tab)
    }

    fun selectChannel(channelHash: Short) {
        _uiState.value = _uiState.value.copy(activeChannelHash = channelHash, selectedPeerId = null, selectedTab = AetherTab.CHAT)
    }

    fun selectPeer(peerId: Int?) {
        _uiState.value = _uiState.value.copy(selectedPeerId = peerId)
    }

    fun openDirectChat(peerId: Int) {
        _uiState.value = _uiState.value.copy(selectedPeerId = peerId, selectedTab = AetherTab.CHAT)
    }

    fun sendMessage(text: String) {
        val svc = boundService ?: return
        val state = _uiState.value
        val dst = state.selectedPeerId ?: AetherPacket.BROADCAST_ID
        val chHash = if (dst == AetherPacket.BROADCAST_ID) state.activeChannelHash else null
        svc.router.sendTextMessage(text, destinationId = dst, channelHash = chHash)
    }

    fun sendGpsPin() {
        val svc = boundService ?: return
        val state = _uiState.value
        val dst = state.selectedPeerId ?: AetherPacket.BROADCAST_ID
        val chHash = if (dst == AetherPacket.BROADCAST_ID) state.activeChannelHash else null
        val ok = svc.sendCurrentGpsPin(dst, chHash)
        if (!ok) showToast("Esperando señal GPS offline…")
    }

    fun openMediaPicker() {
        if (_uiState.value.selectedPeerId == null) {
            showToast("Selecciona un Peer para enviar micro-imágenes sin saturar el espectro")
            return
        }
        _uiState.value = _uiState.value.copy(isMediaPickerOpen = true)
    }

    fun dismissMediaPicker() {
        _uiState.value = _uiState.value.copy(isMediaPickerOpen = false)
    }

    fun updateImageConfig(config: ImageCompressionConfig) {
        _uiState.value = _uiState.value.copy(imageConfig = config)
        boundService?.updateImageConfig(config)
    }

    fun sendMicroImageBitmap(bitmap: Bitmap) {
        val svc = boundService ?: return
        val peerId = _uiState.value.selectedPeerId
        if (peerId == null) {
            showToast("Elige un Peer 1 a 1 para enviar la micro-imagen")
            return
        }
        val modeLabel = if (_uiState.value.imageConfig.useColor) "Color" else "B/N"
        viewModelScope.launch {
            val (ok, bytes) = svc.sendCompressedImage(bitmap, peerId)
            if (ok) {
                val label = if (bytes > 5_000) "Imagen HD Wi-Fi ($modeLabel)" else "Imagen WEBP ($modeLabel)"
                showToast("$label enviada ($bytes B)")
            } else {
                showToast("No se pudo comprimir/enviar la imagen")
            }
        }
    }

    fun startVoiceRecording() {
        val svc = boundService ?: return
        val peerId = _uiState.value.selectedPeerId
        if (peerId == null) {
            showToast("Selecciona un Peer para notas de voz ADPCM 1 a 1")
            return
        }
        val mode = svc.resolveBitrateModeForPeer(peerId)
        val started = svc.voiceCodec.startRecording(bitrateMode = mode) { clip ->
            svc.router.sendVoiceClip(clip.encodedBytes, clip.durationMs, clip.waveform, peerId)
            showToast("Nota ${mode.shortLabel} enviada (${clip.encodedBytes.size} B)")
        }
        if (!started) {
            showToast("Permiso de micrófono requerido para grabar voz ADPCM")
        }
    }

    fun stopVoiceRecordingAndSend() {
        val svc = boundService ?: return
        val peerId = _uiState.value.selectedPeerId ?: run {
            svc.voiceCodec.stopRecording()
            return
        }
        val mode = svc.resolveBitrateModeForPeer(peerId)
        val clip = svc.voiceCodec.stopRecording() ?: return
        svc.router.sendVoiceClip(clip.encodedBytes, clip.durationMs, clip.waveform, peerId)
        showToast("Nota ${mode.shortLabel} enviada (${clip.encodedBytes.size} B)")
    }

    fun toggleVoicePlayback(message: MeshMessage) {
        boundService?.voiceCodec?.togglePlayback(message.id, message.audioBytes)
    }

    fun openImagePreview(bytes: ByteArray) {
        _uiState.value = _uiState.value.copy(previewImageBytes = bytes)
    }

    fun dismissImagePreview() {
        _uiState.value = _uiState.value.copy(previewImageBytes = null)
    }

    fun openCompass(label: String, latitude: Double, longitude: Double, isSos: Boolean = false) {
        val loc = boundService?.readOfflineGpsLocation()
        boundService?.requestFreshGpsFixIfStale(loc)
        val userPair = loc?.let { it.latitude to it.longitude }
        _uiState.value = _uiState.value.copy(
            compassTarget = CompassTarget(label = label, latitude = latitude, longitude = longitude, isSos = isSos),
            compassUserLocation = userPair
        )
    }

    fun dismissCompass() {
        _uiState.value = _uiState.value.copy(compassTarget = null)
    }

    fun createOrJoinChannel(name: String, passphrase: String): Boolean {
        val svc = boundService ?: return false
        if (passphrase.trim().length < 4) {
            showToast("La contraseña debe tener al menos 4 caracteres")
            return false
        }
        val channel = MeshChannel.createPrivate(name, passphrase)
        svc.addOrJoinChannel(channel)
        _uiState.value = _uiState.value.copy(
            activeChannelHash = channel.channelHash,
            selectedPeerId = null,
            isAddChannelDialogOpen = false
        )
        showToast("Canal privado activo: ${channel.name} (0x${channel.channelHashHex})")
        return true
    }

    fun joinChannelFromQr(rawPayload: String): Boolean {
        val svc = boundService ?: return false
        val channel = MeshChannel.fromQrPayload(rawPayload)
        if (channel == null) {
            showToast("QR inválido o no compatible con AetherMesh")
            return false
        }
        svc.addOrJoinChannel(channel)
        _uiState.value = _uiState.value.copy(
            activeChannelHash = channel.channelHash,
            selectedPeerId = null,
            isAddChannelDialogOpen = false
        )
        showToast("Unido por QR a ${channel.name} (0x${channel.channelHashHex})")
        return true
    }

    fun removeChannel(channelHash: Short) {
        val svc = boundService ?: return
        svc.removeChannel(channelHash)
        if (_uiState.value.activeChannelHash == channelHash) {
            _uiState.value = _uiState.value.copy(activeChannelHash = AetherCrypto.PUBLIC_CHANNEL_HASH)
        }
        showToast("Canal eliminado")
    }

    fun setRelayMode(mode: RelayMode) {
        boundService?.setRelayMode(mode)
        showToast("Repetidor: ${mode.label}")
    }

    fun setBridgeRelay(enabled: Boolean) {
        setRelayMode(if (enabled) RelayMode.AUTO else RelayMode.SOS_ONLY)
    }

    fun toggleWebPortal(enable: Boolean) {
        val svc = boundService ?: return
        val ok = svc.toggleWebPortal(enable)
        if (!ok && enable) {
            showToast("No se pudo iniciar el Portal Web en el puerto 8080")
        }
    }

    fun updateAlias(alias: String) {
        boundService?.updateNodeAlias(alias)
        showToast("Alias actualizado")
    }

    fun updateActiveChannelPassphrase(passphrase: String) {
        val svc = boundService ?: return
        val clean = passphrase.trim()
        if (clean.length < 6) {
            showToast("La clave AES-128 requiere mínimo 6 caracteres")
            return
        }
        svc.updateChannelPassphrase(_uiState.value.activeChannelHash, clean)
        showToast("Clave AES-128 derivada con SHA-256")
    }

    fun rotateIdentityNow() {
        boundService?.router?.rotateIdentityNow()
        showToast("ID efímero rotado")
    }

    fun connectWifiDirect(peerAlias: String? = null) {
        boundService?.connectWifiDirectToPeer(peerAlias)
        showToast("Solicitando enlace Wi-Fi Direct…")
    }

    fun emitSos() {
        boundService?.sendSosWithLocation()
        _uiState.value = _uiState.value.copy(isSosDialogOpen = false)
        showToast("Alerta SOS transmitida (Prioridad 0)")
    }

    fun setToolsSheetOpen(open: Boolean) {
        _uiState.value = _uiState.value.copy(isToolsSheetOpen = open)
    }

    fun setSosDialogOpen(open: Boolean) {
        _uiState.value = _uiState.value.copy(isSosDialogOpen = open)
    }

    fun setAddChannelDialogOpen(open: Boolean) {
        _uiState.value = _uiState.value.copy(isAddChannelDialogOpen = open)
    }

    fun showChannelQr(channel: MeshChannel?) {
        _uiState.value = _uiState.value.copy(qrDialogChannel = channel)
    }

    fun showToast(message: String) {
        _toastEvents.tryEmit(message)
    }

    override fun onCleared() {
        detachService()
        super.onCleared()
    }
}
