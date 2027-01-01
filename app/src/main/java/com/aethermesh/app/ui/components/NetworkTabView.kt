package com.aethermesh.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aethermesh.app.model.MeshChannel
import com.aethermesh.app.model.MeshRadioState
import com.aethermesh.app.model.MeshTelemetry
import com.aethermesh.app.model.RelayMode
import com.aethermesh.app.model.TrustedContact
import com.aethermesh.app.util.DeviceCapabilities
import com.aethermesh.app.util.ErrorLogEntry
import com.aethermesh.app.util.ErrorLogStore
import com.aethermesh.app.util.PowerAndRomHelper
import com.example.R
import com.example.ui.theme.MeshAmber
import com.example.ui.theme.MeshAmberContainer
import com.example.ui.theme.MeshBorder
import com.example.ui.theme.MeshCyan
import com.example.ui.theme.MeshGreen
import com.example.ui.theme.MeshGreenContainer
import com.example.ui.theme.MeshRed
import com.example.ui.theme.MeshSurface
import com.example.ui.theme.MeshSurfaceHigh
import com.example.ui.theme.MeshTextMuted
import com.example.ui.theme.MeshTextPrimary
import com.example.ui.theme.MeshTextSecondary
import com.example.ui.theme.MeshVoid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkTabView(
    radioState: MeshRadioState,
    telemetryState: StateFlow<MeshTelemetry>,
    activeChannel: MeshChannel,
    deviceCapabilities: DeviceCapabilities = DeviceCapabilities(),
    errorLogsState: StateFlow<List<ErrorLogEntry>> = MutableStateFlow(emptyList()),
    trustedContacts: List<TrustedContact> = emptyList(),
    identityFingerprint: String = "0000:0000:0000:0000",
    onSelectRelayMode: (RelayMode) -> Unit,
    onToggleWebPortal: (Boolean) -> Unit,
    onUpdateAlias: (String) -> Unit,
    onUpdateActiveKey: (String) -> Unit,
    onRotateIdentity: () -> Unit,
    onShowIdentityQr: () -> Unit = {},
    onScanContactQrCamera: () -> Unit = {},
    onScanContactQrGallery: () -> Unit = {},
    onRemoveTrustedContact: (String) -> Unit = {},
    onUrlCopied: () -> Unit,
    onErrorLogsCopied: () -> Unit = {},
    onClearErrorLogs: () -> Unit = {},
    onShowMessage: (String) -> Unit = {},
    onRequestBackgroundLocation: () -> Unit = {},
    onStopMeshService: () -> Unit = {},
    onOpenTechnicalGuide: () -> Unit = {},
    onOpenMiniGuide: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val errorLogs by errorLogsState.collectAsStateWithLifecycle()
    var passDraft by remember(activeChannel.channelHash) { mutableStateOf("") }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. MESH OPERATION
        item(key = "section_mesh_ops") {
            NetworkSectionHeader(stringResource(R.string.network_group_mesh))
        }

        // 3-Mode Intelligent Repeater (Angel Protocol)
        item(key = "relay_mode_card") {
            RelayModeCard(
                telemetryState = telemetryState,
                onSelectRelayMode = onSelectRelayMode
            )
        }

        // Hotspot Local Web Portal Card
        item(key = "web_portal_card") {
            Surface(
                color = MeshSurfaceHigh,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, if (radioState.webPortalActive) MeshCyan.copy(alpha = 0.6f) else MeshBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(
                                imageVector = Icons.Rounded.Language,
                                contentDescription = null,
                                tint = if (radioState.webPortalActive) MeshCyan else MeshTextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.portal_section_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MeshTextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Switch(
                            checked = radioState.webPortalActive,
                            onCheckedChange = onToggleWebPortal,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MeshVoid,
                                checkedTrackColor = MeshCyan,
                                uncheckedThumbColor = MeshTextSecondary,
                                uncheckedTrackColor = MeshBorder
                            ),
                            modifier = Modifier.testTag("web_portal_switch")
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.portal_section_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MeshTextSecondary
                    )
                    if (radioState.webPortalActive) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.portal_url_label), style = MaterialTheme.typography.labelSmall, color = MeshTextMuted)
                                Text(radioState.webPortalUrl, style = MaterialTheme.typography.bodyMedium, color = MeshCyan, fontWeight = FontWeight.Bold)
                                if (radioState.webPortalToken.isNotEmpty()) {
                                    Text(
                                        text = stringResource(R.string.portal_pin_label, radioState.webPortalToken),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MeshGreen,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("AetherMesh URL", radioState.webPortalUrl))
                                    onUrlCopied()
                                },
                                modifier = Modifier.testTag("copy_portal_url_button")
                            ) {
                                Icon(Icons.Rounded.ContentCopy, stringResource(R.string.copy_url), tint = MeshCyan)
                            }
                        }
                    }
                }
            }
        }

        // Angel Protocol Live Telemetry (isolated recomposition scope)
        item(key = "telemetry_card") {
            LiveTelemetryCard(
                telemetryState = telemetryState,
                bleLowPowerActive = radioState.bleLowPowerActive,
                onRotateIdentity = onRotateIdentity
            )
        }

        // 2. IDENTITY & SECURITY
        item(key = "section_identity") {
            NetworkSectionHeader(stringResource(R.string.network_group_identity))
        }

        item(key = "security_card") {
            SecurityIdentityCard(
                telemetryState = telemetryState,
                identityFingerprint = identityFingerprint,
                trustedContacts = trustedContacts,
                passDraft = passDraft,
                onPassDraftChange = { passDraft = it },
                onUpdateAlias = onUpdateAlias,
                onUpdateActiveKey = {
                    onUpdateActiveKey(passDraft)
                    passDraft = ""
                },
                onShowIdentityQr = onShowIdentityQr,
                onScanContactQrCamera = onScanContactQrCamera,
                onScanContactQrGallery = onScanContactQrGallery,
                onRemoveTrustedContact = onRemoveTrustedContact
            )
        }

        // 3. DEVICE, POWER & HARDWARE
        item(key = "section_device") {
            NetworkSectionHeader(stringResource(R.string.network_group_device))
        }

        // Power, Unrestricted Battery, Background Location & OEM Autostart
        item(key = "power_rom_card") {
            Surface(
                color = MeshSurfaceHigh,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(
                    1.dp,
                    if (radioState.batteryOptimizationIgnored && radioState.backgroundLocationGranted)
                        MeshGreen.copy(alpha = 0.55f)
                    else
                        MeshAmber.copy(alpha = 0.5f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.BatterySaver, null, tint = MeshAmber, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.power_section_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MeshTextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(R.string.power_section_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MeshTextSecondary
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(
                                imageVector = if (radioState.batteryOptimizationIgnored) Icons.Rounded.CheckCircle else Icons.Rounded.BatteryAlert,
                                contentDescription = null,
                                tint = if (radioState.batteryOptimizationIgnored) MeshGreen else MeshAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.battery_unrestricted_label),
                                style = MaterialTheme.typography.bodySmall,
                                color = MeshTextPrimary
                            )
                        }
                        if (radioState.batteryOptimizationIgnored) {
                            Text(stringResource(R.string.battery_ok), style = MaterialTheme.typography.labelSmall, color = MeshGreen, fontWeight = FontWeight.Bold)
                        } else {
                            OutlinedButton(
                                onClick = { PowerAndRomHelper.requestIgnoreBatteryOptimizations(context) },
                                border = BorderStroke(1.dp, MeshAmber.copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("battery_unrestricted_button")
                            ) {
                                Text(stringResource(R.string.battery_grant_action), color = MeshAmber, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(
                                imageVector = if (radioState.backgroundLocationGranted) Icons.Rounded.CheckCircle else Icons.Rounded.MyLocation,
                                contentDescription = null,
                                tint = if (radioState.backgroundLocationGranted) MeshGreen else MeshCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.bg_location_label),
                                style = MaterialTheme.typography.bodySmall,
                                color = MeshTextPrimary
                            )
                        }
                        if (radioState.backgroundLocationGranted) {
                            Text(stringResource(R.string.bg_location_ok), style = MaterialTheme.typography.labelSmall, color = MeshGreen, fontWeight = FontWeight.Bold)
                        } else {
                            OutlinedButton(
                                onClick = onRequestBackgroundLocation,
                                border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("bg_location_button")
                            ) {
                                Text(stringResource(R.string.bg_location_grant), color = MeshCyan, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.rom_autostart_generic),
                            style = MaterialTheme.typography.bodySmall,
                            color = MeshTextSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = { PowerAndRomHelper.openRomAutostartSettings(context) },
                            border = BorderStroke(1.dp, MeshBorder),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("rom_autostart_button")
                        ) {
                            Text(stringResource(R.string.rom_open_settings), color = MeshTextPrimary, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        item(key = "device_capabilities_card") {
            DeviceCapabilitiesCard(capabilities = deviceCapabilities)
        }

        // Language / Idioma Dropdown Card
        item(key = "language_card") {
            var langExpanded by remember { mutableStateOf(false) }
            var selectedLangTag by remember { mutableStateOf(PowerAndRomHelper.getSelectedLanguageTag(context)) }
            val systemDefaultLabel = stringResource(R.string.language_system_default)
            val currentOptionLabel = PowerAndRomHelper.supportedLanguages
                .firstOrNull { it.tag == selectedLangTag }
                ?.let { if (it.tag.isEmpty()) systemDefaultLabel else it.nativeLabel }
                ?: systemDefaultLabel

            Surface(
                color = MeshSurfaceHigh,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, MeshBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Translate, null, tint = MeshCyan, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.language_section_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MeshTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = stringResource(R.string.language_system_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MeshTextSecondary
                    )
                    ExposedDropdownMenuBox(
                        expanded = langExpanded,
                        onExpandedChange = { langExpanded = !langExpanded },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = currentOptionLabel,
                            onValueChange = {},
                            readOnly = true,
                            singleLine = true,
                            label = { Text(stringResource(R.string.language_open_settings)) },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = langExpanded)
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MeshCyan,
                                unfocusedBorderColor = MeshBorder,
                                focusedTextColor = MeshTextPrimary,
                                unfocusedTextColor = MeshTextPrimary,
                                focusedLabelColor = MeshCyan,
                                unfocusedLabelColor = MeshTextMuted
                            ),
                            modifier = Modifier
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = true)
                                .fillMaxWidth()
                                .testTag("language_dropdown")
                        )
                        ExposedDropdownMenu(
                            expanded = langExpanded,
                            onDismissRequest = { langExpanded = false },
                            containerColor = MeshSurface
                        ) {
                            PowerAndRomHelper.supportedLanguages.forEach { option ->
                                val itemLabel = if (option.tag.isEmpty()) systemDefaultLabel else option.nativeLabel
                                val isSelected = option.tag == selectedLangTag
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = itemLabel,
                                            color = if (isSelected) MeshCyan else MeshTextPrimary,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    trailingIcon = if (isSelected) {
                                        {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = MeshCyan,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        selectedLangTag = option.tag
                                        langExpanded = false
                                        PowerAndRomHelper.setAppLanguage(context, option.tag)
                                    },
                                    modifier = Modifier.testTag("lang_option_${option.tag.ifEmpty { "system" }}")
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. DIAGNOSTICS, UPDATES & SUPPORT
        item(key = "section_support") {
            NetworkSectionHeader(stringResource(R.string.network_group_support))
        }

        item(key = "guide_entry_card") {
            GuideEntryCard(
                onOpenTechnicalGuide = onOpenTechnicalGuide,
                onOpenMiniGuide = onOpenMiniGuide
            )
        }

        item(key = "error_log_card") {
            ErrorLogCard(
                entries = errorLogs,
                onCopy = {
                    val exported = ErrorLogStore.exportText()
                    if (exported.isNotEmpty()) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("AetherMesh Error Log", exported))
                        onErrorLogsCopied()
                    }
                },
                onClear = onClearErrorLogs
            )
        }

        item(key = "updates_support_card") {
            UpdatesAndSupportCard(
                appVersionLabel = deviceCapabilities.appVersionLabel,
                onShowMessage = onShowMessage
            )
        }

        // Stop AetherMesh foreground service cleanly
        item(key = "stop_mesh_card") {
            Surface(
                color = MeshSurface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MeshRed.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.PowerSettingsNew,
                            contentDescription = stringResource(R.string.stop_mesh_section_title),
                            tint = MeshRed,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.stop_mesh_section_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MeshTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.stop_mesh_section_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MeshTextSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onStopMeshService,
                        border = BorderStroke(1.dp, MeshRed.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MeshRed),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("stop_mesh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PowerSettingsNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.stop_mesh_section_title),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RelayModeCard(
    telemetryState: StateFlow<MeshTelemetry>,
    onSelectRelayMode: (RelayMode) -> Unit
) {
    val telemetry by telemetryState.collectAsStateWithLifecycle()
    Surface(
        color = MeshSurfaceHigh,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            1.dp,
            if (telemetry.isBridgePausedLowBattery) MeshAmber.copy(alpha = 0.7f)
            else if (telemetry.isBridgeRelayEnabled) MeshGreen.copy(alpha = 0.55f)
            else MeshBorder
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Hub,
                    contentDescription = null,
                    tint = if (telemetry.isBridgeRelayEnabled) MeshGreen else MeshTextSecondary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.relay_section_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MeshTextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.relay_section_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MeshTextSecondary
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RelayMode.entries.forEach { mode ->
                    val selected = telemetry.relayMode == mode
                    val modeLabel = when (mode) {
                        RelayMode.AUTO -> stringResource(R.string.relay_mode_auto)
                        RelayMode.ALWAYS_ON -> stringResource(R.string.relay_mode_always)
                        RelayMode.SOS_ONLY -> stringResource(R.string.relay_mode_sos)
                    }
                    Surface(
                        onClick = { onSelectRelayMode(mode) },
                        color = if (selected) MeshGreenContainer else MeshSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (selected) MeshGreen else MeshBorder),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("relay_mode_${mode.name.lowercase()}")
                    ) {
                        Text(
                            text = modeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) MeshGreen else MeshTextSecondary,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 14.dp)
                        )
                    }
                }
            }

            if (telemetry.isBridgePausedLowBattery) {
                Surface(
                    color = MeshAmberContainer,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MeshAmber.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.BatteryAlert, null, tint = MeshAmber, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.relay_low_battery_notice),
                            style = MaterialTheme.typography.labelSmall,
                            color = MeshAmber
                        )
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.bridge_relayed_label, telemetry.bridgeRelayedCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (telemetry.isBridgeRelayEnabled) MeshGreen else MeshTextMuted,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun LiveTelemetryCard(
    telemetryState: StateFlow<MeshTelemetry>,
    bleLowPowerActive: Boolean,
    onRotateIdentity: () -> Unit
) {
    val telemetry by telemetryState.collectAsStateWithLifecycle()
    Surface(
        color = MeshSurfaceHigh,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MeshBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = stringResource(R.string.telemetry_section_title),
                style = MaterialTheme.typography.titleSmall,
                color = MeshTextPrimary,
                fontWeight = FontWeight.Bold
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                NetTelemetryTile(stringResource(R.string.telemetry_dedup), telemetry.deduplicatedPackets.toString(), MeshCyan, Modifier.weight(1f))
                NetTelemetryTile(stringResource(R.string.telemetry_suppressed), telemetry.suppressedRelays.toString(), MeshGreen, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                NetTelemetryTile(stringResource(R.string.telemetry_forwarded), telemetry.forwardedPackets.toString(), MeshCyan, Modifier.weight(1f))
                NetTelemetryTile(stringResource(R.string.telemetry_routes), telemetry.cachedRoutesCount.toString(), MeshAmber, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                NetTelemetryTile(stringResource(R.string.telemetry_nacks), telemetry.selectiveAcksSent.toString(), MeshGreen, Modifier.weight(1f))
                NetTelemetryTile(stringResource(R.string.telemetry_retx), telemetry.retransmittedFragments.toString(), MeshAmber, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                NetTelemetryTile(stringResource(R.string.telemetry_queues), "P1:${telemetry.priority1QueueSize} / P2:${telemetry.priority2QueueSize}", MeshCyan, Modifier.weight(1f))
                NetTelemetryTile(
                    stringResource(R.string.telemetry_ble_power),
                    if (bleLowPowerActive) stringResource(R.string.pro_ble_eco) else stringResource(R.string.pro_ble_perf),
                    if (bleLowPowerActive) MeshAmber else MeshCyan,
                    Modifier.weight(1f)
                )
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.telemetry_tokens), style = MaterialTheme.typography.labelSmall, color = MeshTextSecondary)
                    Text(String.format("%.1f / %.0f", telemetry.tokensAvailable, telemetry.maxTokens), style = MaterialTheme.typography.labelSmall, color = MeshCyan, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { (telemetry.tokensAvailable / telemetry.maxTokens.coerceAtLeast(1f)).coerceIn(0f, 1f) },
                    color = MeshCyan,
                    trackColor = MeshBorder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val mins = telemetry.nextRotationSeconds / 60L
                val secs = telemetry.nextRotationSeconds % 60L
                Column {
                    Text(stringResource(R.string.telemetry_rotation), style = MaterialTheme.typography.labelSmall, color = MeshTextMuted)
                    Text(String.format("%02d:%02d · Bat %d%%", mins, secs, telemetry.batteryPercent), style = MaterialTheme.typography.bodyMedium, color = MeshTextPrimary)
                }
                OutlinedButton(
                    onClick = onRotateIdentity,
                    border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("rotate_id_button")
                ) {
                    Icon(Icons.Rounded.Refresh, null, tint = MeshCyan, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.telemetry_rotate_now), color = MeshCyan)
                }
            }
        }
    }
}

@Composable
private fun SecurityIdentityCard(
    telemetryState: StateFlow<MeshTelemetry>,
    identityFingerprint: String,
    trustedContacts: List<TrustedContact>,
    passDraft: String,
    onPassDraftChange: (String) -> Unit,
    onUpdateAlias: (String) -> Unit,
    onUpdateActiveKey: () -> Unit,
    onShowIdentityQr: () -> Unit,
    onScanContactQrCamera: () -> Unit,
    onScanContactQrGallery: () -> Unit,
    onRemoveTrustedContact: (String) -> Unit
) {
    val telemetry by telemetryState.collectAsStateWithLifecycle()
    var aliasDraft by remember(telemetry.alias) { mutableStateOf(telemetry.alias) }
    val resolvedFingerprint = if (telemetry.identityFingerprint != "0000:0000:0000:0000") {
        telemetry.identityFingerprint
    } else {
        identityFingerprint
    }
    Surface(
        color = MeshSurfaceHigh,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MeshBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Security, null, tint = MeshCyan, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.security_section_title), style = MaterialTheme.typography.titleSmall, color = MeshTextPrimary, fontWeight = FontWeight.Bold)
            }

            // Verifiable ECDSA P-256 identity fingerprint + offline QR pairing
            Surface(
                color = MeshGreenContainer.copy(alpha = 0.45f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MeshGreen.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.VerifiedUser, null, tint = MeshGreen, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.identity_fingerprint_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MeshGreen,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = resolvedFingerprint,
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MeshTextPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("identity_fingerprint_text")
                    )
                    Button(
                        onClick = onShowIdentityQr,
                        colors = ButtonDefaults.buttonColors(containerColor = MeshGreen, contentColor = MeshVoid),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("show_identity_qr_button")
                    ) {
                        Icon(Icons.Rounded.QrCode2, null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.identity_show_qr), fontWeight = FontWeight.Bold)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onScanContactQrCamera,
                            border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("scan_contact_cam_button")
                        ) {
                            Icon(Icons.Rounded.CameraAlt, null, tint = MeshCyan, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.identity_scan_qr_cam),
                                color = MeshCyan,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = onScanContactQrGallery,
                            border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("scan_contact_gallery_button")
                        ) {
                            Icon(Icons.Rounded.QrCodeScanner, null, tint = MeshCyan, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.identity_scan_qr_gallery),
                                color = MeshCyan,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Trusted / Verified Contacts management
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.trusted_contacts_title, trustedContacts.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MeshTextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                if (trustedContacts.isEmpty()) {
                    Text(
                        text = stringResource(R.string.trusted_contacts_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MeshTextMuted
                    )
                } else {
                    trustedContacts.forEach { contact ->
                        Surface(
                            color = MeshSurface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MeshGreen.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("trusted_contact_item_${contact.fingerprint}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.VerifiedUser, null, tint = MeshGreen, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = contact.alias,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MeshTextPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = contact.fingerprint,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MeshGreen
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveTrustedContact(contact.publicKeyB64) },
                                    modifier = Modifier.testTag("remove_trusted_contact_${contact.fingerprint}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = stringResource(R.string.trusted_contact_remove_cd),
                                        tint = MeshRed,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = aliasDraft,
                    onValueChange = { aliasDraft = it },
                    label = { Text(stringResource(R.string.security_alias_label)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MeshCyan,
                        unfocusedBorderColor = MeshBorder,
                        focusedTextColor = MeshTextPrimary,
                        unfocusedTextColor = MeshTextPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("alias_input")
                )
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = { onUpdateAlias(aliasDraft) },
                    colors = ButtonDefaults.buttonColors(containerColor = MeshCyan, contentColor = MeshVoid),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("save_alias_button")
                ) {
                    Text(stringResource(R.string.apply))
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = passDraft,
                    onValueChange = onPassDraftChange,
                    label = { Text(stringResource(R.string.security_aes_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    leadingIcon = { Icon(Icons.Rounded.Key, null, tint = MeshCyan, modifier = Modifier.size(18.dp)) },
                    supportingText = { Text(stringResource(R.string.security_aes_helper), style = MaterialTheme.typography.labelSmall, color = MeshTextMuted) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MeshCyan,
                        unfocusedBorderColor = MeshBorder,
                        focusedTextColor = MeshTextPrimary,
                        unfocusedTextColor = MeshTextPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("aes_passphrase_input")
                )
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = onUpdateActiveKey,
                    enabled = passDraft.trim().length >= 6,
                    colors = ButtonDefaults.buttonColors(containerColor = MeshCyan, contentColor = MeshVoid),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("save_aes_button")
                ) {
                    Text(stringResource(R.string.apply))
                }
            }
        }
    }
}
