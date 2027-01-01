package com.aethermesh.app.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aethermesh.app.crypto.AetherCrypto
import com.aethermesh.app.media.ImageCompressionConfig
import com.aethermesh.app.media.RadioBitrateMode
import com.aethermesh.app.model.AetherPacket
import com.aethermesh.app.model.MeshChannel
import com.aethermesh.app.model.MeshMessage
import com.aethermesh.app.model.MeshMessageType
import com.aethermesh.app.model.MeshRadioState
import com.aethermesh.app.model.MeshTelemetry
import com.aethermesh.app.model.NeighborNode
import com.aethermesh.app.model.RelayMode
import com.aethermesh.app.model.TrustedContact
import com.aethermesh.app.service.AetherMeshService
import com.aethermesh.app.ui.components.CompassTarget
import com.aethermesh.app.util.DeviceCapabilities
import com.aethermesh.app.util.ErrorLogEntry
import com.aethermesh.app.util.ErrorLogStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AetherTab(val label: String) {
    CHAT("Chat"),
    NODES("Nodos"),
    CHANNELS("Canales"),
    NETWORK("Red")
}

@Immutable
data class VoiceRecorderUiState(
    val isRecording: Boolean = false,
    val elapsedMs: Long = 0L,
    val liveAmplitude: Float = 0f
)

@Immutable
data class VoicePlaybackUiState(
    val playingMessageId: String? = null,
    val progress: Float = 0f
)

@Immutable
data class AetherUiState(
    val selectedTab: AetherTab = AetherTab.CHAT,
    val messages: List<MeshMessage> = emptyList(),
    val visibleMessages: List<MeshMessage> = emptyList(),
    val channels: List<MeshChannel> = listOf(MeshChannel.publicDefault()),
    val peers: List<NeighborNode> = emptyList(),
    val radioState: MeshRadioState = MeshRadioState(),
    val nodeAlias: String = "Aether-Node",
    val nodeIdHex: String = "00000000",
    val activeChannelHash: Short = AetherCrypto.PUBLIC_CHANNEL_HASH,
    val selectedPeerId: Int? = null,
    val isToolsSheetOpen: Boolean = false,
    val isSosDialogOpen: Boolean = false,
    val isAddChannelDialogOpen: Boolean = false,
    val qrDialogChannel: MeshChannel? = null,
    val isMediaPickerOpen: Boolean = false,
    val imageConfig: ImageCompressionConfig = ImageCompressionConfig(),
    val previewImageBytes: ByteArray? = null,
    val compassTarget: CompassTarget? = null,
    val compassUserLocation: Pair<Double, Double>? = null,
    val missingPermissionsCount: Int = 0,
    val deviceCapabilities: DeviceCapabilities = DeviceCapabilities(),
    val trustedContacts: List<TrustedContact> = emptyList(),
    val identityFingerprint: String = "0000:0000:0000:0000",
    val identityQrPayload: String = "",
    val isIdentityQrDialogOpen: Boolean = false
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

    companion object {
        fun computeVisibleMessages(
            messages: List<MeshMessage>,
            activeChannelHash: Short,
            selectedPeerId: Int?
        ): List<MeshMessage> {
            return if (selectedPeerId != null) {
                messages.filter { msg ->
                    (msg.isOutgoing && msg.destinationId == selectedPeerId) ||
                        (!msg.isOutgoing && msg.senderId == selectedPeerId && msg.channelHash == null)
                }
            } else {
                messages.filter { msg ->
                    msg.type == MeshMessageType.SOS ||
                        msg.channelHash == activeChannelHash ||
                        (msg.channelHash == null && msg.destinationId == AetherPacket.BROADCAST_ID)
                }
            }
        }
    }
}

class AetherMeshViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(AetherUiState())
    val uiState: StateFlow<AetherUiState> = _uiState.asStateFlow()

    private val _telemetryState = MutableStateFlow(MeshTelemetry())
    val telemetryState: StateFlow<MeshTelemetry> = _telemetryState.asStateFlow()

    private val _voiceRecorderState = MutableStateFlow(VoiceRecorderUiState())
    val voiceRecorderState: StateFlow<VoiceRecorderUiState> = _voiceRecorderState.asStateFlow()

    private val _voicePlaybackState = MutableStateFlow(VoicePlaybackUiState())
    val voicePlaybackState: StateFlow<VoicePlaybackUiState> = _voicePlaybackState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    val errorLogs: StateFlow<List<ErrorLogEntry>> = ErrorLogStore.entries

    private var boundService: AetherMeshService? = null
    private val observerJobs = mutableListOf<Job>()

    fun attachService(service: AetherMeshService) {
        if (boundService === service) return
        detachService()
        boundService = service
        service.refreshSystemPowerStatus()
        service.router.refreshTelemetryNow()
        val initialTel = service.router.telemetry.value
        _telemetryState.value = initialTel
        _uiState.update { current ->
            val initialMsgs = service.router.messages.value
            current.copy(
                messages = initialMsgs,
                visibleMessages = AetherUiState.computeVisibleMessages(
                    messages = initialMsgs,
                    activeChannelHash = current.activeChannelHash,
                    selectedPeerId = current.selectedPeerId
                ),
                channels = service.router.channels.value,
                peers = service.router.neighbors.value,
                radioState = service.radioState.value,
                nodeAlias = initialTel.alias,
                nodeIdHex = initialTel.nodeIdHex,
                imageConfig = service.imageConfig.value,
                trustedContacts = service.router.trustedContacts.value,
                identityFingerprint = service.crypto.identityFingerprint(),
                identityQrPayload = service.crypto.toContactQrPayload(initialTel.alias)
            )
        }
        observerJobs += viewModelScope.launch(Dispatchers.Default) {
            val caps = service.inspectDeviceCapabilities()
            _uiState.update { it.copy(deviceCapabilities = caps) }
        }
        observerJobs += viewModelScope.launch {
            service.router.trustedContacts.collect { list ->
                _uiState.update { it.copy(trustedContacts = list) }
            }
        }

        observerJobs += viewModelScope.launch {
            service.router.messages.collect { list ->
                _uiState.update { current ->
                    current.copy(
                        messages = list,
                        visibleMessages = AetherUiState.computeVisibleMessages(
                            messages = list,
                            activeChannelHash = current.activeChannelHash,
                            selectedPeerId = current.selectedPeerId
                        )
                    )
                }
            }
        }
        observerJobs += viewModelScope.launch {
            service.router.channels.collect { list ->
                _uiState.update { current ->
                    val validHash = if (list.any { it.channelHash == current.activeChannelHash }) {
                        current.activeChannelHash
                    } else {
                        AetherCrypto.PUBLIC_CHANNEL_HASH
                    }
                    val visible = if (validHash == current.activeChannelHash) {
                        current.visibleMessages
                    } else {
                        AetherUiState.computeVisibleMessages(
                            messages = current.messages,
                            activeChannelHash = validHash,
                            selectedPeerId = current.selectedPeerId
                        )
                    }
                    current.copy(
                        channels = list,
                        activeChannelHash = validHash,
                        visibleMessages = visible
                    )
                }
            }
        }
        observerJobs += viewModelScope.launch {
            service.router.neighbors.collect { peers ->
                _uiState.update { current ->
                    val validPeer = current.selectedPeerId?.takeIf { id -> peers.any { it.nodeId == id } }
                    val visible = if (validPeer == current.selectedPeerId) {
                        current.visibleMessages
                    } else {
                        AetherUiState.computeVisibleMessages(
                            messages = current.messages,
                            activeChannelHash = current.activeChannelHash,
                            selectedPeerId = validPeer
                        )
                    }
                    current.copy(
                        peers = peers,
                        selectedPeerId = validPeer,
                        visibleMessages = visible
                    )
                }
            }
        }
        observerJobs += viewModelScope.launch {
            service.radioState.collect { radio ->
                val btChanged = _uiState.value.radioState.bluetoothRadioEnabled != radio.bluetoothRadioEnabled
                _uiState.update { it.copy(radioState = radio) }
                if (btChanged) {
                    launch(Dispatchers.Default) {
                        val caps = service.inspectDeviceCapabilities()
                        _uiState.update { it.copy(deviceCapabilities = caps) }
                    }
                }
            }
        }
        observerJobs += viewModelScope.launch {
            service.router.telemetry.collect { tel ->
                _telemetryState.value = tel
                val current = _uiState.value
                if (current.nodeAlias != tel.alias || current.nodeIdHex != tel.nodeIdHex) {
                    _uiState.update { state ->
                        state.copy(
                            nodeAlias = tel.alias,
                            nodeIdHex = tel.nodeIdHex,
                            identityFingerprint = tel.identityFingerprint,
                            identityQrPayload = service.crypto.toContactQrPayload(tel.alias)
                        )
                    }
                }
            }
        }
        observerJobs += viewModelScope.launch {
            combine(
                service.voiceCodec.isRecording,
                service.voiceCodec.recordingElapsedMs,
                service.voiceCodec.liveAmplitude
            ) { rec, ms, amp ->
                VoiceRecorderUiState(isRecording = rec, elapsedMs = ms, liveAmplitude = amp)
            }.collect { recorderState ->
                _voiceRecorderState.value = recorderState
            }
        }
        observerJobs += viewModelScope.launch {
            combine(
                service.voiceCodec.playingMessageId,
                service.voiceCodec.playbackProgress
            ) { id, prog ->
                VoicePlaybackUiState(playingMessageId = id, progress = prog)
            }.collect { playbackState ->
                _voicePlaybackState.value = playbackState
            }
        }
        observerJobs += viewModelScope.launch {
            service.imageConfig.collect { cfg ->
                _uiState.update { it.copy(imageConfig = cfg) }
            }
        }
    }

    fun detachService() {
        observerJobs.forEach { it.cancel() }
        observerJobs.clear()
        boundService = null
    }

    fun onPermissionsUpdated(missingCount: Int) {
        val svc = boundService
        svc?.refreshSystemPowerStatus()
        _uiState.update { it.copy(missingPermissionsCount = missingCount) }
        if (svc != null) {
            viewModelScope.launch(Dispatchers.Default) {
                val caps = svc.inspectDeviceCapabilities()
                _uiState.update { it.copy(deviceCapabilities = caps) }
            }
        }
        if (missingCount == 0) {
            svc?.startAllTransports()
        }
    }

    fun refreshPowerStatus() {
        val svc = boundService ?: return
        svc.refreshSystemPowerStatus()
        svc.router.refreshTelemetryNow()
        viewModelScope.launch(Dispatchers.Default) {
            val caps = svc.inspectDeviceCapabilities()
            _uiState.update { it.copy(deviceCapabilities = caps) }
        }
        if (_uiState.value.missingPermissionsCount == 0) {
            svc.startAllTransports()
        }
    }

    fun clearErrorLogs() {
        ErrorLogStore.clear()
    }

    fun selectTab(tab: AetherTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun selectChannel(channelHash: Short) {
        _uiState.update { current ->
            current.copy(
                activeChannelHash = channelHash,
                selectedPeerId = null,
                selectedTab = AetherTab.CHAT,
                visibleMessages = AetherUiState.computeVisibleMessages(
                    messages = current.messages,
                    activeChannelHash = channelHash,
                    selectedPeerId = null
                )
            )
        }
    }

    fun selectPeer(peerId: Int?) {
        _uiState.update { current ->
            current.copy(
                selectedPeerId = peerId,
                visibleMessages = AetherUiState.computeVisibleMessages(
                    messages = current.messages,
                    activeChannelHash = current.activeChannelHash,
                    selectedPeerId = peerId
                )
            )
        }
    }

    fun openDirectChat(peerId: Int) {
        _uiState.update { current ->
            current.copy(
                selectedPeerId = peerId,
                selectedTab = AetherTab.CHAT,
                visibleMessages = AetherUiState.computeVisibleMessages(
                    messages = current.messages,
                    activeChannelHash = current.activeChannelHash,
                    selectedPeerId = peerId
                )
            )
        }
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
        _uiState.update { it.copy(isMediaPickerOpen = true) }
    }

    fun dismissMediaPicker() {
        _uiState.update { it.copy(isMediaPickerOpen = false) }
    }

    fun updateImageConfig(config: ImageCompressionConfig) {
        _uiState.update { it.copy(imageConfig = config) }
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
            val (ok, bytes) = withContext(Dispatchers.Default) {
                val res = svc.sendCompressedImage(bitmap, peerId)
                bitmap.recycle()
                res
            }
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
        val peerId = _uiState.value.selectedPeerId
        viewModelScope.launch {
            if (peerId == null) {
                withContext(Dispatchers.Default) { svc.voiceCodec.stopRecording() }
                return@launch
            }
            val mode = svc.resolveBitrateModeForPeer(peerId)
            val clip = withContext(Dispatchers.Default) { svc.voiceCodec.stopRecording() } ?: return@launch
            svc.router.sendVoiceClip(clip.encodedBytes, clip.durationMs, clip.waveform, peerId)
            showToast("Nota ${mode.shortLabel} enviada (${clip.encodedBytes.size} B)")
        }
    }

    fun toggleVoicePlayback(message: MeshMessage) {
        boundService?.voiceCodec?.togglePlayback(message.id, message.audioBytes)
    }

    fun openImagePreview(bytes: ByteArray) {
        _uiState.update { it.copy(previewImageBytes = bytes) }
    }

    fun dismissImagePreview() {
        _uiState.update { it.copy(previewImageBytes = null) }
    }

    fun openCompass(label: String, latitude: Double, longitude: Double, isSos: Boolean = false) {
        val loc = boundService?.readOfflineGpsLocation()
        boundService?.requestFreshGpsFixIfStale(loc)
        val userPair = loc?.let { it.latitude to it.longitude }
        _uiState.update {
            it.copy(
                compassTarget = CompassTarget(label = label, latitude = latitude, longitude = longitude, isSos = isSos),
                compassUserLocation = userPair
            )
        }
    }

    fun dismissCompass() {
        _uiState.update { it.copy(compassTarget = null) }
    }

    fun createOrJoinChannel(name: String, passphrase: String): Boolean {
        val svc = boundService ?: return false
        if (passphrase.trim().length < 4) {
            showToast("La contraseña debe tener al menos 4 caracteres")
            return false
        }
        val channel = MeshChannel.createPrivate(name, passphrase)
        svc.addOrJoinChannel(channel)
        _uiState.update { current ->
            current.copy(
                activeChannelHash = channel.channelHash,
                selectedPeerId = null,
                isAddChannelDialogOpen = false,
                visibleMessages = AetherUiState.computeVisibleMessages(
                    messages = current.messages,
                    activeChannelHash = channel.channelHash,
                    selectedPeerId = null
                )
            )
        }
        showToast("Canal privado activo: ${channel.name} (0x${channel.channelHashHex})")
        return true
    }

    fun handleScannedQr(rawPayload: String): Boolean {
        val svc = boundService ?: return false
        val contactQr = AetherCrypto.parseContactQrPayload(rawPayload)
        if (contactQr != null) {
            val saved = svc.verifyOrTrustContact(contactQr.alias, contactQr.publicKeyB64, isQrVerified = true)
            if (saved != null) {
                showToast("Contacto verificado por QR: ${saved.alias} (${saved.fingerprint})")
                return true
            } else {
                showToast("Este código QR pertenece a tu propio dispositivo")
                return false
            }
        }
        return joinChannelFromQr(rawPayload)
    }

    fun joinChannelFromQr(rawPayload: String): Boolean {
        val svc = boundService ?: return false
        val channel = MeshChannel.fromQrPayload(rawPayload)
        if (channel == null) {
            showToast("QR inválido o no compatible con AetherMesh")
            return false
        }
        svc.addOrJoinChannel(channel)
        _uiState.update { current ->
            current.copy(
                activeChannelHash = channel.channelHash,
                selectedPeerId = null,
                isAddChannelDialogOpen = false,
                visibleMessages = AetherUiState.computeVisibleMessages(
                    messages = current.messages,
                    activeChannelHash = channel.channelHash,
                    selectedPeerId = null
                )
            )
        }
        showToast("Unido por QR a ${channel.name} (0x${channel.channelHashHex})")
        return true
    }

    fun verifyNeighborFromSessionKey(peer: NeighborNode): Boolean {
        val svc = boundService ?: return false
        val pub = peer.identityPublicKeyB64 ?: return false
        val saved = svc.verifyOrTrustContact(peer.alias, pub, isQrVerified = true) ?: return false
        showToast("Contacto fijado: ${saved.alias} (${saved.fingerprint})")
        return true
    }

    fun removeTrustedContact(publicKeyB64: String) {
        boundService?.removeTrustedContact(publicKeyB64)
        showToast("Contacto eliminado de verificados")
    }

    fun removeChannel(channelHash: Short) {
        val svc = boundService ?: return
        svc.removeChannel(channelHash)
        _uiState.update { current ->
            if (current.activeChannelHash == channelHash) {
                val fallback = AetherCrypto.PUBLIC_CHANNEL_HASH
                current.copy(
                    activeChannelHash = fallback,
                    visibleMessages = AetherUiState.computeVisibleMessages(
                        messages = current.messages,
                        activeChannelHash = fallback,
                        selectedPeerId = current.selectedPeerId
                    )
                )
            } else {
                current
            }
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
        _uiState.update { it.copy(isSosDialogOpen = false) }
        showToast("Alerta SOS transmitida (Prioridad 0)")
    }

    fun setToolsSheetOpen(open: Boolean) {
        _uiState.update { it.copy(isToolsSheetOpen = open) }
    }

    fun setSosDialogOpen(open: Boolean) {
        _uiState.update { it.copy(isSosDialogOpen = open) }
    }

    fun setAddChannelDialogOpen(open: Boolean) {
        _uiState.update { it.copy(isAddChannelDialogOpen = open) }
    }

    fun showChannelQr(channel: MeshChannel?) {
        _uiState.update { it.copy(qrDialogChannel = channel) }
    }

    fun setIdentityQrDialogOpen(open: Boolean) {
        _uiState.update { it.copy(isIdentityQrDialogOpen = open) }
    }

    fun showToast(message: String) {
        _toastEvents.tryEmit(message)
    }

    override fun onCleared() {
        detachService()
        super.onCleared()
    }
}
