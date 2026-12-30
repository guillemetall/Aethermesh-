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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExposedDropdownMenuAnchorType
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aethermesh.app.model.MeshChannel
import com.aethermesh.app.model.MeshRadioState
import com.aethermesh.app.model.MeshTelemetry
import com.aethermesh.app.model.RelayMode
import com.aethermesh.app.util.PowerAndRomHelper
import com.example.R
import kotlinx.coroutines.flow.StateFlow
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkTabView(
    radioState: MeshRadioState,
    telemetryState: StateFlow<MeshTelemetry>,
    activeChannel: MeshChannel,
    onSelectRelayMode: (RelayMode) -> Unit,
    onToggleWebPortal: (Boolean) -> Unit,
    onUpdateAlias: (String) -> Unit,
    onUpdateActiveKey: (String) -> Unit,
    onRotateIdentity: () -> Unit,
    onUrlCopied: () -> Unit,
    onRequestBackgroundLocation: () -> Unit = {},
    onStopMeshService: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val telemetry by telemetryState.collectAsStateWithLifecycle()
    var aliasDraft by remember(telemetry.alias) { mutableStateOf(telemetry.alias) }
    var passDraft by remember(activeChannel.channelHash) { mutableStateOf("") }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 3-Mode Intelligent Repeater (Angel Protocol)
        item(key = "relay_mode_card") {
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
                                    .testTag("relay_mode_${mode.name.lowercase()}")
                            ) {
                                Text(
                                    text = modeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) MeshGreen else MeshTextSecondary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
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

        // Power, Unrestricted Battery, Background Location & Restrictive OEM ROMs
        item(key = "power_rom_card") {
            val romName = remember { PowerAndRomHelper.detectedRomLabel() }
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

                    // Battery optimization row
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
                                modifier = Modifier.testTag("battery_unrestricted_button")
                            ) {
                                Text(stringResource(R.string.battery_grant_action), color = MeshAmber, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    // Background location row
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
                                modifier = Modifier.testTag("bg_location_button")
                            ) {
                                Text(stringResource(R.string.bg_location_grant), color = MeshCyan, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    // OEM ROM Autostart row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.rom_autostart_label, romName),
                            style = MaterialTheme.typography.bodySmall,
                            color = MeshTextSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = { PowerAndRomHelper.openRomAutostartSettings(context) },
                            border = BorderStroke(1.dp, MeshBorder),
                            modifier = Modifier.testTag("rom_autostart_button")
                        ) {
                            Text(stringResource(R.string.rom_open_settings), color = MeshTextPrimary, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        // Language / Idioma Dropdown Card (System Default + 6 languages, API 26-37+)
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

        // Angel Protocol Live Telemetry
        item(key = "telemetry_card") {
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
                        NetTelemetryTile(stringResource(R.string.telemetry_forwarded), "${telemetry.forwardedPackets} (${telemetry.bridgeRelayedCount} ciegos)", MeshCyan, Modifier.weight(1f))
                        NetTelemetryTile(stringResource(R.string.telemetry_routes), telemetry.cachedRoutesCount.toString(), MeshAmber, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        NetTelemetryTile(stringResource(R.string.telemetry_nacks), telemetry.selectiveAcksSent.toString(), MeshGreen, Modifier.weight(1f))
                        NetTelemetryTile(stringResource(R.string.telemetry_retx), telemetry.retransmittedFragments.toString(), MeshAmber, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        NetTelemetryTile(stringResource(R.string.telemetry_queues), "P1:${telemetry.priority1QueueSize} / P2:${telemetry.priority2QueueSize}", MeshCyan, Modifier.weight(1f))
                        NetTelemetryTile(stringResource(R.string.telemetry_phy), telemetry.blePhyMode.label, MeshGreen, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        NetTelemetryTile(
                            stringResource(R.string.pro_security_title),
                            if (radioState.keystoreVaultActive) stringResource(R.string.pro_vault_active) else stringResource(R.string.pro_vault_fallback),
                            if (radioState.keystoreVaultActive) MeshGreen else MeshAmber,
                            Modifier.weight(1f)
                        )
                        NetTelemetryTile(
                            stringResource(R.string.pro_aad_active),
                            stringResource(R.string.pro_backup_off),
                            MeshGreen,
                            Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        NetTelemetryTile(
                            stringResource(R.string.telemetry_ble_power),
                            if (radioState.bleLowPowerActive) stringResource(R.string.pro_ble_eco) else stringResource(R.string.pro_ble_perf),
                            if (radioState.bleLowPowerActive) MeshAmber else MeshCyan,
                            Modifier.weight(1f)
                        )
                        NetTelemetryTile(
                            "Wi-Fi Direct HD",
                            if (radioState.wifiDirectConnectedPeer != null) "640×480 (64 KB)" else stringResource(R.string.status_standby),
                            if (radioState.wifiDirectConnectedPeer != null) MeshGreen else MeshTextMuted,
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
                            modifier = Modifier.testTag("rotate_id_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, null, tint = MeshCyan, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.telemetry_rotate_now), color = MeshCyan)
                        }
                    }
                }
            }
        }

        // Identity & AES-128 Key Card
        item(key = "security_card") {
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
                            modifier = Modifier.testTag("save_alias_button")
                        ) {
                            Text(stringResource(R.string.apply))
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = passDraft,
                            onValueChange = { passDraft = it },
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
                            onClick = {
                                onUpdateActiveKey(passDraft)
                                passDraft = ""
                            },
                            enabled = passDraft.trim().length >= 6,
                            colors = ButtonDefaults.buttonColors(containerColor = MeshCyan, contentColor = MeshVoid),
                            modifier = Modifier.testTag("save_aes_button")
                        ) {
                            Text(stringResource(R.string.apply))
                        }
                    }
                }
            }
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
private fun NetTelemetryTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MeshSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MeshBorder),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = MeshTextMuted, maxLines = 1)
            Spacer(modifier = Modifier.height(2.dp))
            Text(value, style = MaterialTheme.typography.titleSmall, color = accent, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}
