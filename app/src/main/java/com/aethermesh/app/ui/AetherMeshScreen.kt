package com.aethermesh.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiCalling3
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aethermesh.app.ui.components.AddPrivateChannelDialog
import com.aethermesh.app.ui.components.AetherTopBar
import com.aethermesh.app.ui.components.ChannelPeerCarousel
import com.aethermesh.app.ui.components.ChannelQrDialog
import com.aethermesh.app.ui.components.ChannelsTabView
import com.aethermesh.app.ui.components.ComposerBar
import com.aethermesh.app.ui.components.EmptyRadarState
import com.aethermesh.app.ui.components.IdentityQrDialog
import com.aethermesh.app.ui.components.MediaPickerDialog
import com.aethermesh.app.ui.components.MessageItem
import com.aethermesh.app.ui.components.MicroImagePreviewDialog
import com.aethermesh.app.ui.components.MiniGuideDialog
import com.aethermesh.app.ui.components.NetworkTabView
import com.aethermesh.app.ui.components.NodesTabView
import com.aethermesh.app.ui.components.OfflineCompassDialog
import com.aethermesh.app.ui.components.StartupSplashOverlay
import com.aethermesh.app.ui.components.TechnicalGuideScreen
import com.aethermesh.app.util.PowerAndRomHelper
import com.example.R
import kotlinx.coroutines.delay
import com.example.ui.theme.MeshAmber
import com.example.ui.theme.MeshAmberContainer
import com.example.ui.theme.MeshBorder
import com.example.ui.theme.MeshCyan
import com.example.ui.theme.MeshCyanBubble
import com.example.ui.theme.MeshGreen
import com.example.ui.theme.MeshRed
import com.example.ui.theme.MeshSurface
import com.example.ui.theme.MeshSurfaceHigh
import com.example.ui.theme.MeshTextMuted
import com.example.ui.theme.MeshTextPrimary
import com.example.ui.theme.MeshTextSecondary
import com.example.ui.theme.MeshVoid

@Composable
fun AetherMeshScreen(
    viewModel: AetherMeshViewModel,
    onRequestPermissions: () -> Unit,
    onLaunchCamera: () -> Unit,
    onPickGalleryImage: () -> Unit,
    onScanQrFromGallery: () -> Unit,
    onScanQrFromCamera: () -> Unit = {},
    onRequestBackgroundLocation: () -> Unit = {},
    onRequestEnableBluetooth: () -> Unit = {},
    onStopMeshService: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val visibleMessages = state.visibleMessages

    var showStartupSplash by rememberSaveable { mutableStateOf(true) }
    var showMiniGuide by rememberSaveable { mutableStateOf(false) }
    var showTechnicalGuide by rememberSaveable { mutableStateOf(false) }

    // Navigate back from secondary tabs to Chat tab (TechnicalGuideScreen handles its own BackHandler)
    BackHandler(enabled = !showTechnicalGuide && state.selectedTab != AetherTab.CHAT) {
        viewModel.selectTab(AetherTab.CHAT)
    }

    LaunchedEffect(showStartupSplash) {
        if (showStartupSplash) {
            delay(1250L)
            showStartupSplash = false
            if (!PowerAndRomHelper.hasSeenMiniGuide(context)) {
                showMiniGuide = true
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(visibleMessages.size, state.selectedTab) {
        if (state.selectedTab == AetherTab.CHAT && visibleMessages.isNotEmpty()) {
            listState.animateScrollToItem(visibleMessages.lastIndex)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = MeshVoid,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = MeshSurfaceHigh,
                    contentColor = MeshCyan,
                    shape = RoundedCornerShape(12.dp)
                )
            }
        },
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                AetherTopBar(
                    radioState = state.radioState,
                    nodeAlias = state.nodeAlias,
                    nodeIdHex = state.nodeIdHex,
                    onSosClick = { viewModel.setSosDialogOpen(true) }
                )
                HorizontalDivider(color = MeshBorder, thickness = 1.dp)
                if (state.selectedTab == AetherTab.CHAT) {
                    ChannelPeerCarousel(
                        channels = state.channels,
                        activeChannelHash = state.activeChannelHash,
                        peers = state.peers,
                        selectedPeerId = state.selectedPeerId,
                        onSelectChannel = { viewModel.selectChannel(it) },
                        onAddChannelClick = { viewModel.setAddChannelDialogOpen(true) },
                        onShowChannelQr = { viewModel.showChannelQr(it) },
                        onSelectPeer = { viewModel.selectPeer(it) }
                    )
                    HorizontalDivider(color = MeshBorder, thickness = 1.dp)
                }
            }
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (state.selectedTab == AetherTab.CHAT) {
                    HorizontalDivider(color = MeshBorder, thickness = 1.dp)
                    ComposerBar(
                        isDirectChat = state.selectedPeer != null,
                        voiceRecorderState = viewModel.voiceRecorderState,
                        onSendMessage = { viewModel.sendMessage(it) },
                        onSendGpsPin = { viewModel.sendGpsPin() },
                        onOpenMediaPicker = { viewModel.openMediaPicker() },
                        onStartVoiceRecord = { viewModel.startVoiceRecording() },
                        onStopVoiceRecord = { viewModel.stopVoiceRecordingAndSend() }
                    )
                }
                HorizontalDivider(color = MeshBorder, thickness = 1.dp)
                AetherBottomNavBar(
                    selectedTab = state.selectedTab,
                    peersCount = state.peers.size,
                    onSelectTab = { viewModel.selectTab(it) }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (state.missingPermissionsCount > 0) {
                PermissionBanner(
                    missingCount = state.missingPermissionsCount,
                    onGrantClick = onRequestPermissions
                )
            } else if (!state.radioState.bluetoothRadioEnabled && state.deviceCapabilities.bleSupported) {
                BluetoothOffBanner(onEnableClick = onRequestEnableBluetooth)
            }

            when (state.selectedTab) {
                AetherTab.CHAT -> {
                    state.selectedPeer?.let { peer ->
                        Surface(
                            color = MeshSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = "ECDH",
                                        tint = MeshGreen,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "DM 1 a 1 · ${peer.alias} (${peer.compositeScorePercent()}%)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MeshGreen
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { viewModel.connectWifiDirect(peer.alias) },
                                        modifier = Modifier.testTag("dm_wifi_call_${peer.shortId}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.WifiCalling3,
                                            contentDescription = stringResource(R.string.voice_call_cd),
                                            tint = if (peer.canUseFastTransport()) MeshGreen else MeshCyan,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    TextButton(onClick = { viewModel.selectPeer(null) }) {
                                        Text(stringResource(R.string.back_to_channel), color = MeshCyan)
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = MeshBorder, thickness = 1.dp)
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        if (visibleMessages.isEmpty()) {
                            EmptyRadarState(
                                peerAlias = state.selectedPeer?.alias,
                                channelTitle = state.activeChannel.displayTitle()
                            )
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(vertical = 10.dp)
                            ) {
                                items(visibleMessages, key = { it.id }) { msg ->
                                    MessageItem(
                                        message = msg,
                                        voicePlaybackState = viewModel.voicePlaybackState,
                                        onToggleVoicePlay = { viewModel.toggleVoicePlayback(it) },
                                        onPreviewImage = { viewModel.openImagePreview(it) },
                                        onOpenCompass = { label, lat, lon, isSos ->
                                            viewModel.openCompass(label, lat, lon, isSos)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                AetherTab.NODES -> {
                    NodesTabView(
                        peers = state.peers,
                        onOpenDirectChat = { viewModel.openDirectChat(it) },
                        onWifiDirectCall = { viewModel.connectWifiDirect(it.alias) },
                        onVerifyPeer = { viewModel.verifyNeighborFromSessionKey(it) },
                        modifier = Modifier.weight(1f)
                    )
                }

                AetherTab.CHANNELS -> {
                    ChannelsTabView(
                        channels = state.channels,
                        activeChannelHash = state.activeChannelHash,
                        onOpenChannel = { viewModel.selectChannel(it) },
                        onAddChannelClick = { viewModel.setAddChannelDialogOpen(true) },
                        onScanQrClick = onScanQrFromGallery,
                        onShowQrClick = { viewModel.showChannelQr(it) },
                        onDeleteChannel = { viewModel.removeChannel(it) },
                        modifier = Modifier.weight(1f)
                    )
                }

                AetherTab.NETWORK -> {
                    val urlCopiedMsg = stringResource(R.string.url_copied)
                    val logCopiedMsg = stringResource(R.string.error_log_copied)
                    val logClearedMsg = stringResource(R.string.error_log_cleared)
                    NetworkTabView(
                        radioState = state.radioState,
                        telemetryState = viewModel.telemetryState,
                        activeChannel = state.activeChannel,
                        deviceCapabilities = state.deviceCapabilities,
                        errorLogsState = viewModel.errorLogs,
                        trustedContacts = state.trustedContacts,
                        identityFingerprint = state.identityFingerprint,
                        onSelectRelayMode = { viewModel.setRelayMode(it) },
                        onToggleWebPortal = { viewModel.toggleWebPortal(it) },
                        onUpdateAlias = { viewModel.updateAlias(it) },
                        onUpdateActiveKey = { viewModel.updateActiveChannelPassphrase(it) },
                        onRotateIdentity = { viewModel.rotateIdentityNow() },
                        onShowIdentityQr = { viewModel.setIdentityQrDialogOpen(true) },
                        onScanContactQrCamera = onScanQrFromCamera,
                        onScanContactQrGallery = onScanQrFromGallery,
                        onRemoveTrustedContact = { viewModel.removeTrustedContact(it) },
                        onUrlCopied = { viewModel.showToast(urlCopiedMsg) },
                        onErrorLogsCopied = { viewModel.showToast(logCopiedMsg) },
                        onClearErrorLogs = {
                            viewModel.clearErrorLogs()
                            viewModel.showToast(logClearedMsg)
                        },
                        onShowMessage = { viewModel.showToast(it) },
                        onRequestBackgroundLocation = onRequestBackgroundLocation,
                        onStopMeshService = onStopMeshService,
                        onOpenTechnicalGuide = { showTechnicalGuide = true },
                        onOpenMiniGuide = { showMiniGuide = true },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    // SOS Confirmation Dialog
    if (state.isSosDialogOpen) {
        AlertDialog(
            onDismissRequest = { viewModel.setSosDialogOpen(false) },
            containerColor = MeshSurface,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = "SOS",
                    tint = MeshRed,
                    modifier = Modifier.size(28.dp)
                )
            },
            title = {
                Text(
                    text = stringResource(R.string.sos_confirm_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MeshRed
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.sos_confirm_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MeshTextPrimary
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.emitSos() },
                    colors = ButtonDefaults.buttonColors(containerColor = MeshRed, contentColor = MeshTextPrimary),
                    modifier = Modifier.testTag("confirm_sos_button")
                ) {
                    Text(stringResource(R.string.sos_send_action), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.setSosDialogOpen(false) }) {
                    Text(stringResource(R.string.cancel), color = MeshTextSecondary)
                }
            }
        )
    }

    if (state.isAddChannelDialogOpen) {
        AddPrivateChannelDialog(
            onDismiss = { viewModel.setAddChannelDialogOpen(false) },
            onCreateOrJoin = { name, pass -> viewModel.createOrJoinChannel(name, pass) },
            onScanQrFromGallery = onScanQrFromGallery,
            onScanQrFromCamera = onScanQrFromCamera
        )
    }

    state.qrDialogChannel?.let { ch ->
        ChannelQrDialog(
            channel = ch,
            onDismiss = { viewModel.showChannelQr(null) }
        )
    }

    if (state.isIdentityQrDialogOpen && state.identityQrPayload.isNotEmpty()) {
        val linkCopiedMsg = stringResource(R.string.identity_link_copied)
        IdentityQrDialog(
            alias = state.nodeAlias,
            fingerprint = state.identityFingerprint,
            qrPayload = state.identityQrPayload,
            onCopySuccess = { viewModel.showToast(linkCopiedMsg) },
            onDismiss = { viewModel.setIdentityQrDialogOpen(false) }
        )
    }

    if (state.isMediaPickerOpen) {
        MediaPickerDialog(
            imageConfig = state.imageConfig,
            activeBitrateMode = state.activeBitrateMode,
            onConfigChange = viewModel::updateImageConfig,
            onDismiss = { viewModel.dismissMediaPicker() },
            onTakePhoto = onLaunchCamera,
            onPickGallery = onPickGalleryImage
        )
    }

    state.previewImageBytes?.let { bytes ->
        MicroImagePreviewDialog(
            imageBytes = bytes,
            onDismiss = { viewModel.dismissImagePreview() }
        )
    }

    state.compassTarget?.let { target ->
        OfflineCompassDialog(
            target = target,
            userLocation = state.compassUserLocation,
            onDismiss = { viewModel.dismissCompass() }
        )
    }

    if (showTechnicalGuide) {
        TechnicalGuideScreen(onClose = { showTechnicalGuide = false })
    }

    if (showMiniGuide) {
        MiniGuideDialog(
            onDismiss = {
                PowerAndRomHelper.markMiniGuideSeen(context)
                showMiniGuide = false
            }
        )
    }

    StartupSplashOverlay(
        visible = showStartupSplash,
        onDismiss = {
            showStartupSplash = false
            if (!PowerAndRomHelper.hasSeenMiniGuide(context)) {
                showMiniGuide = true
            }
        }
    )
    }
}

@Composable
private fun AetherBottomNavBar(
    selectedTab: AetherTab,
    peersCount: Int,
    onSelectTab: (AetherTab) -> Unit
) {
    NavigationBar(
        containerColor = MeshSurface,
        contentColor = MeshCyan,
        tonalElevation = 0.dp
    ) {
        AetherTab.entries.forEach { tab ->
            val selected = selectedTab == tab
            val icon = when (tab) {
                AetherTab.CHAT -> Icons.AutoMirrored.Rounded.Chat
                AetherTab.NODES -> Icons.Rounded.Radar
                AetherTab.CHANNELS -> Icons.Rounded.Forum
                AetherTab.NETWORK -> Icons.Rounded.Tune
            }
            val tabLabel = when (tab) {
                AetherTab.CHAT -> stringResource(R.string.tab_chat)
                AetherTab.NODES -> stringResource(R.string.tab_nodes)
                AetherTab.CHANNELS -> stringResource(R.string.tab_channels)
                AetherTab.NETWORK -> stringResource(R.string.tab_network)
            }
            val label = if (tab == AetherTab.NODES && peersCount > 0) "$tabLabel ($peersCount)" else tabLabel
            NavigationBarItem(
                selected = selected,
                onClick = { onSelectTab(tab) },
                icon = { Icon(icon, contentDescription = tabLabel) },
                label = { Text(label, maxLines = 1) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MeshCyan,
                    selectedTextColor = MeshCyan,
                    indicatorColor = MeshCyanBubble,
                    unselectedIconColor = MeshTextMuted,
                    unselectedTextColor = MeshTextMuted
                ),
                modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
            )
        }
    }
}

@Composable
private fun PermissionBanner(
    missingCount: Int,
    onGrantClick: () -> Unit
) {
    Surface(
        color = MeshAmberContainer,
        border = BorderStroke(1.dp, MeshAmber.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = null,
                    tint = MeshAmber,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "${stringResource(R.string.permissions_title)} ($missingCount)",
                    style = MaterialTheme.typography.titleSmall,
                    color = MeshAmber,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.permissions_body),
                style = MaterialTheme.typography.bodySmall,
                color = MeshTextPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = onGrantClick,
                colors = ButtonDefaults.buttonColors(containerColor = MeshAmber, contentColor = MeshVoid),
                modifier = Modifier.testTag("grant_permissions_button")
            ) {
                Text(stringResource(R.string.permissions_grant), fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun BluetoothOffBanner(
    onEnableClick: () -> Unit
) {
    Surface(
        color = MeshAmberContainer,
        border = BorderStroke(1.dp, MeshAmber.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("bluetooth_off_banner")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.BluetoothDisabled,
                    contentDescription = null,
                    tint = MeshAmber,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.bluetooth_off_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MeshAmber,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.bluetooth_off_body),
                style = MaterialTheme.typography.bodySmall,
                color = MeshTextPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = onEnableClick,
                colors = ButtonDefaults.buttonColors(containerColor = MeshAmber, contentColor = MeshVoid),
                modifier = Modifier.testTag("enable_bluetooth_button")
            ) {
                Text(stringResource(R.string.bluetooth_off_action), fontWeight = FontWeight.Bold)
            }
        }
    }
}
