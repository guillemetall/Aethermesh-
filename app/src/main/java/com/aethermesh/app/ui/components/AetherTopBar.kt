package com.aethermesh.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aethermesh.app.model.BlePhyMode
import com.aethermesh.app.model.MeshRadioState
import com.aethermesh.app.model.MeshTelemetry
import com.example.R
import com.example.ui.theme.MeshBorder
import com.example.ui.theme.MeshCyan
import com.example.ui.theme.MeshGreen
import com.example.ui.theme.MeshGreenContainer
import com.example.ui.theme.MeshRed
import com.example.ui.theme.MeshRedContainer
import com.example.ui.theme.MeshSurface
import com.example.ui.theme.MeshSurfaceHigh
import com.example.ui.theme.MeshTextMuted
import com.example.ui.theme.MeshTextPrimary
import com.example.ui.theme.MeshTextSecondary

@Composable
fun AetherTopBar(
    radioState: MeshRadioState,
    telemetry: MeshTelemetry,
    onSosClick: () -> Unit,
    onToolsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pulseTransition = rememberInfiniteTransition(label = "sos_pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "sos_scale"
    )

    Surface(
        color = MeshSurface,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 8.dp, bottom = 10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_aethermesh_fg_1798552039130),
                    contentDescription = stringResource(R.string.app_name),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                )

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleMedium,
                        color = MeshTextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${telemetry.alias} · ${telemetry.nodeIdHex.take(6)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MeshCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Emergency SOS button (min 48.dp touch target)
                Surface(
                    onClick = onSosClick,
                    color = MeshRedContainer,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.2.dp, MeshRed),
                    modifier = Modifier
                        .scale(pulseScale)
                        .testTag("sos_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = stringResource(R.string.sos_button),
                            tint = MeshRed,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.sos_button),
                            style = MaterialTheme.typography.labelMedium,
                            color = MeshRed,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(modifier = Modifier.width(4.dp))

                IconButton(
                    onClick = onToolsClick,
                    modifier = Modifier.testTag("tools_button")
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .background(MeshSurfaceHigh, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = stringResource(R.string.open_tools_cd),
                            tint = MeshCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.padding(top = 6.dp))

            // Live Transport & Bridge Status Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val bleLabel = when (radioState.blePhyMode) {
                    BlePhyMode.CODED_S8_LR -> stringResource(R.string.pill_ble_s8)
                    BlePhyMode.LEGACY_1M -> stringResource(R.string.pill_ble_1m)
                    BlePhyMode.INACTIVE -> stringResource(R.string.pill_ble_off)
                }
                val bleColor = when (radioState.blePhyMode) {
                    BlePhyMode.CODED_S8_LR -> MeshGreen
                    BlePhyMode.LEGACY_1M -> MeshCyan
                    BlePhyMode.INACTIVE -> MeshTextMuted
                }
                StatusPill(
                    icon = Icons.Rounded.Bluetooth,
                    label = bleLabel,
                    accent = bleColor,
                    active = radioState.bleActive
                )

                StatusPill(
                    icon = Icons.Rounded.Wifi,
                    label = stringResource(R.string.pill_wifi_direct),
                    accent = if (radioState.wifiDirectConnectedPeer != null) MeshGreen else MeshCyan,
                    active = radioState.wifiDirectActive
                )

                if (radioState.wifiAwareSupported) {
                    StatusPill(
                        icon = Icons.Rounded.WifiTethering,
                        label = stringResource(R.string.pill_wifi_aware),
                        accent = if (radioState.wifiAwarePeersCount > 0) MeshGreen else MeshCyan,
                        active = radioState.wifiAwareActive
                    )
                }

                StatusPill(
                    icon = Icons.Rounded.Language,
                    label = stringResource(R.string.pill_web_portal),
                    accent = MeshGreen,
                    active = radioState.webPortalActive
                )

                StatusPill(
                    icon = Icons.Rounded.People,
                    label = stringResource(R.string.peers_count_format, radioState.peerCount),
                    accent = MeshCyan,
                    active = radioState.peerCount > 0
                )
            }
        }
    }
}

@Composable
private fun StatusPill(
    icon: ImageVector,
    label: String,
    accent: Color,
    active: Boolean
) {
    val bg = if (active) accent.copy(alpha = 0.14f) else MeshSurfaceHigh
    val border = if (active) accent.copy(alpha = 0.5f) else MeshBorder
    val content = if (active) accent else MeshTextSecondary

    Surface(
        color = bg,
        shape = RoundedCornerShape(50.dp),
        border = BorderStroke(1.dp, border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(if (active) accent else MeshTextMuted, CircleShape)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = content,
                maxLines = 1
            )
        }
    }
}
