package com.aethermesh.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aethermesh.app.util.DeviceCapabilities
import com.aethermesh.app.util.ErrorLogEntry
import com.aethermesh.app.util.PowerAndRomHelper
import com.aethermesh.app.util.PowerAndRomHelper.GitHubReleaseCheckResult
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun NetworkSectionHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
        color = MeshCyan,
        fontWeight = FontWeight.Bold,
        modifier = modifier.padding(top = 6.dp, bottom = 2.dp, start = 2.dp)
    )
}

@Composable
fun DeviceCapabilitiesCard(capabilities: DeviceCapabilities) {
    val supported = stringResource(R.string.caps_supported)
    val notSupported = stringResource(R.string.caps_not_supported)
    val enabled = stringResource(R.string.caps_enabled)
    val disabled = stringResource(R.string.caps_disabled)
    val available = stringResource(R.string.caps_available)
    val standby = stringResource(R.string.caps_standby)

    Surface(
        color = MeshSurfaceHigh,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("device_capabilities_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.DeveloperBoard, null, tint = MeshCyan, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.device_caps_section_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MeshTextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.device_caps_section_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MeshTextSecondary
                    )
                }
            }

            CapsGroupHeader(stringResource(R.string.caps_group_system))
            CapabilityRow(stringResource(R.string.caps_model), "${capabilities.deviceModel} · ${capabilities.appVersionLabel}", MeshTextPrimary)
            CapabilityRow(stringResource(R.string.caps_android), capabilities.androidVersionLabel, MeshCyan)
            CapabilityRow(stringResource(R.string.caps_rom_abi), "${capabilities.romLabel} · ${capabilities.abiLabel}", MeshTextSecondary)

            CapsGroupHeader(stringResource(R.string.caps_group_bluetooth))
            CapabilityRow(
                label = stringResource(R.string.caps_ble_le),
                value = if (capabilities.bleSupported) supported else notSupported,
                accent = if (capabilities.bleSupported) MeshGreen else MeshRed
            )
            CapabilityRow(
                label = stringResource(R.string.caps_ble_state),
                value = if (capabilities.bluetoothEnabled) enabled else disabled,
                accent = if (capabilities.bluetoothEnabled) MeshGreen else MeshAmber
            )
            CapabilityRow(
                label = stringResource(R.string.caps_ble_coded),
                value = if (capabilities.bleCodedPhySupported) "$supported (S8/S2)" else notSupported,
                accent = if (capabilities.bleCodedPhySupported) MeshGreen else MeshAmber
            )
            CapabilityRow(
                label = stringResource(R.string.caps_ble_ext_adv),
                value = if (capabilities.bleExtendedAdvertising) "$supported · ${capabilities.bleMaxAdvertisingDataBytes} B" else "$notSupported (31 B)",
                accent = if (capabilities.bleExtendedAdvertising) MeshGreen else MeshAmber
            )
            CapabilityRow(
                label = stringResource(R.string.caps_ble_2m),
                value = if (capabilities.ble2MPhySupported) supported else notSupported,
                accent = if (capabilities.ble2MPhySupported) MeshCyan else MeshTextMuted
            )
            CapabilityRow(
                label = stringResource(R.string.caps_ble_multi_adv),
                value = if (capabilities.bleMultiAdvSupported) supported else notSupported,
                accent = if (capabilities.bleMultiAdvSupported) MeshCyan else MeshTextMuted
            )
            CapabilityRow(
                label = stringResource(R.string.caps_ble_offload),
                value = listOfNotNull(
                    "Filter".takeIf { capabilities.bleOffloadedFiltering },
                    "Batch".takeIf { capabilities.bleOffloadedBatching }
                ).joinToString(" + ").ifEmpty { notSupported },
                accent = if (capabilities.bleOffloadedFiltering || capabilities.bleOffloadedBatching) MeshCyan else MeshTextMuted
            )

            CapsGroupHeader(stringResource(R.string.caps_group_wifi))
            CapabilityRow(
                label = stringResource(R.string.caps_wifi_direct),
                value = if (capabilities.wifiDirectSupported) supported else notSupported,
                accent = if (capabilities.wifiDirectSupported) MeshGreen else MeshRed
            )
            CapabilityRow(
                label = stringResource(R.string.caps_wifi_aware),
                value = when {
                    !capabilities.wifiAwareSupported -> notSupported
                    capabilities.wifiAwareAvailableNow -> "$supported · $available"
                    else -> "$supported · $standby"
                },
                accent = when {
                    !capabilities.wifiAwareSupported -> MeshTextMuted
                    capabilities.wifiAwareAvailableNow -> MeshGreen
                    else -> MeshAmber
                }
            )
            CapabilityRow(
                label = stringResource(R.string.caps_wifi_bands),
                value = buildString {
                    append("2.4")
                    if (capabilities.wifi5GhzSupported) append(" / 5")
                    if (capabilities.wifi6GhzSupported) append(" / 6")
                    append(" GHz")
                },
                accent = if (capabilities.wifi5GhzSupported) MeshCyan else MeshTextSecondary
            )
            CapabilityRow(
                label = stringResource(R.string.caps_wifi_rtt),
                value = if (capabilities.wifiRttSupported) supported else notSupported,
                accent = if (capabilities.wifiRttSupported) MeshCyan else MeshTextMuted
            )

            CapsGroupHeader(stringResource(R.string.caps_group_security))
            CapabilityRow(
                label = stringResource(R.string.caps_hw_keystore),
                value = if (capabilities.keystoreVaultAvailable) stringResource(R.string.pro_vault_active) else stringResource(R.string.pro_vault_fallback),
                accent = if (capabilities.keystoreVaultAvailable) MeshGreen else MeshAmber
            )
            CapabilityRow(
                label = stringResource(R.string.caps_sensors),
                value = listOfNotNull(
                    "GPS".takeIf { capabilities.gpsHardwareSupported },
                    "Mic".takeIf { capabilities.micHardwareSupported },
                    "Cam".takeIf { capabilities.cameraHardwareSupported }
                ).joinToString(" · ").ifEmpty { notSupported },
                accent = MeshCyan
            )
        }
    }
}

@Composable
private fun CapsGroupHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        color = MeshCyan,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun CapabilityRow(
    label: String,
    value: String,
    accent: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MeshTextSecondary,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = accent,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun ErrorLogCard(
    entries: List<ErrorLogEntry>,
    onCopy: () -> Unit,
    onClear: () -> Unit
) {
    Surface(
        color = MeshSurfaceHigh,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, if (entries.isNotEmpty()) MeshAmber.copy(alpha = 0.55f) else MeshBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("error_log_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = Icons.Rounded.BugReport,
                        contentDescription = null,
                        tint = if (entries.isNotEmpty()) MeshAmber else MeshGreen,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.error_log_section_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MeshTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.error_log_count, entries.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (entries.isNotEmpty()) MeshAmber else MeshGreen
                        )
                    }
                }
            }

            Text(
                text = stringResource(R.string.error_log_section_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MeshTextSecondary
            )

            if (entries.isEmpty()) {
                Surface(
                    color = MeshSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MeshBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.error_log_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MeshTextMuted,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            } else {
                val recentLines = remember(entries) {
                    entries.takeLast(6).asReversed().map { entry ->
                        (entry.level == "CRASH" || entry.level == "ERROR") to entry.formattedLine()
                    }
                }
                Surface(
                    color = MeshSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MeshBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        recentLines.forEach { (isCritical, line) ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = if (isCritical) MeshRed else MeshAmber
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onCopy,
                        border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("copy_error_log_button")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, null, tint = MeshCyan, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.error_log_copy), color = MeshCyan)
                    }
                    OutlinedButton(
                        onClick = onClear,
                        border = BorderStroke(1.dp, MeshBorder),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("clear_error_log_button")
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, null, tint = MeshTextSecondary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.error_log_clear), color = MeshTextSecondary)
                    }
                }
            }
        }
    }
}

private enum class LinkEditorTarget { UPDATES, KOFI }

@Composable
fun UpdatesAndSupportCard(
    appVersionLabel: String,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val defaultUpdates = stringResource(R.string.default_updates_url)
    val defaultKofi = stringResource(R.string.default_kofi_url)
    var updatesUrl by remember { mutableStateOf(PowerAndRomHelper.getUpdatesUrl(context, defaultUpdates)) }
    var kofiUrl by remember { mutableStateOf(PowerAndRomHelper.getKofiUrl(context, defaultKofi)) }
    var editingTarget by remember { mutableStateOf<LinkEditorTarget?>(null) }
    var isCheckingUpdates by remember { mutableStateOf(false) }
    var updateStatusText by remember { mutableStateOf<String?>(null) }
    var updateStatusIsPositive by remember { mutableStateOf(false) }
    var availableRelease by remember { mutableStateOf<GitHubReleaseCheckResult.UpdateAvailable?>(null) }

    val browserErrorMsg = stringResource(R.string.link_open_error)
    val checkingMsg = stringResource(R.string.updates_checking)
    val upToDateTemplate = stringResource(R.string.updates_up_to_date, "%s")
    val noReleasesMsg = stringResource(R.string.updates_no_releases)
    val offlineMsg = stringResource(R.string.updates_offline_hint)

    Surface(
        color = MeshSurfaceHigh,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MeshBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("updates_support_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.SystemUpdate, null, tint = MeshCyan, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.updates_section_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MeshTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.updates_version_label, appVersionLabel),
                            style = MaterialTheme.typography.labelSmall,
                            color = MeshCyan
                        )
                    }
                }
            }

            Text(
                text = stringResource(R.string.updates_section_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MeshTextSecondary
            )

            if (updatesUrl.isNotEmpty()) {
                Text(
                    text = updatesUrl.removePrefix("https://"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MeshTextMuted,
                    maxLines = 1
                )
            }

            // Check for updates (GitHub Releases)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    enabled = !isCheckingUpdates,
                    onClick = {
                        if (updatesUrl.isEmpty()) {
                            editingTarget = LinkEditorTarget.UPDATES
                            return@OutlinedButton
                        }
                        if (PowerAndRomHelper.githubLatestReleaseApiUrl(updatesUrl) == null) {
                            if (!PowerAndRomHelper.openExternalHttpsUrl(context, updatesUrl)) {
                                onShowMessage(browserErrorMsg)
                            }
                            return@OutlinedButton
                        }
                        isCheckingUpdates = true
                        updateStatusText = checkingMsg
                        updateStatusIsPositive = false
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                PowerAndRomHelper.checkLatestGitHubRelease(updatesUrl, appVersionLabel)
                            }
                            isCheckingUpdates = false
                            when (result) {
                                is GitHubReleaseCheckResult.UpdateAvailable -> {
                                    updateStatusText = null
                                    availableRelease = result
                                }
                                is GitHubReleaseCheckResult.UpToDate -> {
                                    updateStatusIsPositive = true
                                    updateStatusText = String.format(upToDateTemplate, result.latestTag)
                                }
                                is GitHubReleaseCheckResult.NoReleasesYet -> {
                                    updateStatusIsPositive = false
                                    updateStatusText = noReleasesMsg
                                    onShowMessage(noReleasesMsg)
                                    PowerAndRomHelper.openExternalHttpsUrl(context, result.releasesUrl)
                                }
                                is GitHubReleaseCheckResult.NetworkUnavailable -> {
                                    updateStatusIsPositive = false
                                    updateStatusText = offlineMsg
                                    onShowMessage(offlineMsg)
                                }
                            }
                        }
                    },
                    border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("update_check_button")
                ) {
                    if (isCheckingUpdates) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MeshCyan
                        )
                    } else {
                        Icon(Icons.Rounded.SystemUpdate, null, tint = MeshCyan, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isCheckingUpdates) checkingMsg else stringResource(R.string.updates_check_button),
                        color = MeshCyan,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (updatesUrl.isNotEmpty()) {
                    IconButton(
                        onClick = { editingTarget = LinkEditorTarget.UPDATES },
                        modifier = Modifier.testTag("edit_updates_url_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.link_edit_cd),
                            tint = MeshTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            updateStatusText?.let { status ->
                Surface(
                    color = if (updateStatusIsPositive) MeshGreenContainer else MeshSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (updateStatusIsPositive) MeshGreen.copy(alpha = 0.5f) else MeshBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = status,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (updateStatusIsPositive) MeshGreen else MeshTextSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        if (updatesUrl.isNotEmpty() && !isCheckingUpdates) {
                            TextButton(
                                onClick = {
                                    if (!PowerAndRomHelper.openExternalHttpsUrl(context, updatesUrl)) {
                                        onShowMessage(browserErrorMsg)
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(stringResource(R.string.updates_open_repo), color = MeshCyan)
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = null,
                                    tint = MeshCyan,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Support on Ko-fi button placed directly beneath the updates button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = {
                        if (kofiUrl.isNotEmpty()) {
                            if (!PowerAndRomHelper.openExternalHttpsUrl(context, kofiUrl)) {
                                onShowMessage(browserErrorMsg)
                            }
                        } else {
                            editingTarget = LinkEditorTarget.KOFI
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MeshAmberContainer,
                        contentColor = MeshAmber
                    ),
                    border = BorderStroke(1.dp, MeshAmber.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("kofi_support_button")
                ) {
                    Icon(Icons.Rounded.LocalCafe, null, tint = MeshAmber, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.kofi_button_label), color = MeshAmber, fontWeight = FontWeight.Bold)
                }
                if (kofiUrl.isNotEmpty()) {
                    IconButton(
                        onClick = { editingTarget = LinkEditorTarget.KOFI },
                        modifier = Modifier.testTag("edit_kofi_url_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.link_edit_cd),
                            tint = MeshTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }

    availableRelease?.let { release ->
        AlertDialog(
            onDismissRequest = { availableRelease = null },
            containerColor = MeshSurface,
            title = {
                Text(
                    text = stringResource(R.string.updates_available_title, release.tagName),
                    style = MaterialTheme.typography.titleMedium,
                    color = MeshGreen
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.updates_version_label, appVersionLabel),
                        style = MaterialTheme.typography.labelSmall,
                        color = MeshCyan
                    )
                    if (release.notes.isNotEmpty()) {
                        Text(
                            text = release.notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MeshTextSecondary
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        availableRelease = null
                        if (!PowerAndRomHelper.openExternalHttpsUrl(context, release.releaseUrl)) {
                            onShowMessage(browserErrorMsg)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MeshCyan, contentColor = MeshVoid),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.updates_download_action), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { availableRelease = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.cancel), color = MeshTextSecondary)
                }
            }
        )
    }

    editingTarget?.let { target ->
        val isUpdates = target == LinkEditorTarget.UPDATES
        var draft by remember(target) {
            mutableStateOf(if (isUpdates) updatesUrl else kofiUrl)
        }
        val invalidUrlMsg = stringResource(R.string.link_invalid_https)

        AlertDialog(
            onDismissRequest = { editingTarget = null },
            containerColor = MeshSurface,
            title = {
                Text(
                    text = stringResource(if (isUpdates) R.string.link_dialog_updates_title else R.string.link_dialog_kofi_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MeshTextPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(if (isUpdates) R.string.link_dialog_updates_desc else R.string.link_dialog_kofi_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MeshTextSecondary
                    )
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        placeholder = {
                            Text(
                                text = if (isUpdates) "https://github.com/guillemetall/Aethermesh-/releases" else "https://ko-fi.com/usuario",
                                style = MaterialTheme.typography.bodySmall,
                                color = MeshTextMuted
                            )
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MeshCyan,
                            unfocusedBorderColor = MeshBorder,
                            focusedTextColor = MeshTextPrimary,
                            unfocusedTextColor = MeshTextPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("external_link_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val clean = draft.trim()
                        if (!PowerAndRomHelper.isValidHttpsUrl(clean)) {
                            onShowMessage(invalidUrlMsg)
                        } else {
                            if (isUpdates) {
                                PowerAndRomHelper.saveUpdatesUrl(context, clean)
                                updatesUrl = clean
                                updateStatusText = null
                            } else {
                                PowerAndRomHelper.saveKofiUrl(context, clean)
                                kofiUrl = clean
                            }
                            editingTarget = null
                            if (!PowerAndRomHelper.openExternalHttpsUrl(context, clean)) {
                                onShowMessage(browserErrorMsg)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MeshCyan, contentColor = MeshVoid),
                    modifier = Modifier.testTag("save_external_link_button")
                ) {
                    Text(stringResource(R.string.link_save_and_open), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingTarget = null }) {
                    Text(stringResource(R.string.cancel), color = MeshTextSecondary)
                }
            }
        )
    }
}

@Composable
fun NetTelemetryTile(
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

@Composable
fun GuideEntryCard(
    onOpenTechnicalGuide: () -> Unit,
    onOpenMiniGuide: () -> Unit
) {
    Surface(
        color = MeshSurfaceHigh,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("guide_entry_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.MenuBook, null, tint = MeshCyan, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.guide_card_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MeshTextPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = stringResource(R.string.guide_card_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MeshTextSecondary
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onOpenTechnicalGuide,
                    colors = ButtonDefaults.buttonColors(containerColor = MeshCyan, contentColor = MeshVoid),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("open_technical_guide_button")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.MenuBook, null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.guide_open_btn),
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedButton(
                    onClick = onOpenMiniGuide,
                    border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("open_miniguide_button")
                ) {
                    Icon(Icons.Rounded.PlayCircleOutline, null, tint = MeshCyan, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.guide_miniguide_btn),
                        color = MeshCyan,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
