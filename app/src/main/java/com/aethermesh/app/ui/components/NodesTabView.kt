package com.aethermesh.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiCalling3
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aethermesh.app.model.IdentityTrustStatus
import com.aethermesh.app.model.NeighborNode
import com.example.R
import com.example.ui.theme.MeshAmber
import com.example.ui.theme.MeshBorder
import com.example.ui.theme.MeshCyan
import com.example.ui.theme.MeshCyanBubble
import com.example.ui.theme.MeshGreen
import com.example.ui.theme.MeshGreenContainer
import com.example.ui.theme.MeshRed
import com.example.ui.theme.MeshRedContainer
import com.example.ui.theme.MeshSurface
import com.example.ui.theme.MeshSurfaceHigh
import com.example.ui.theme.MeshTextMuted
import com.example.ui.theme.MeshTextPrimary
import com.example.ui.theme.MeshTextSecondary
import com.example.ui.theme.MeshVoid
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun NodesTabView(
    peers: List<NeighborNode>,
    onOpenDirectChat: (Int) -> Unit,
    onWifiDirectCall: (NeighborNode) -> Unit,
    onVerifyPeer: (NeighborNode) -> Unit = {},
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "radar_card") {
            TacticalRadarCard(peers = peers)
        }

        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.nodes_list_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MeshTextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.nodes_composite_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = MeshCyan
                )
            }
        }

        if (peers.isEmpty()) {
            item(key = "empty_peers") {
                Surface(
                    color = MeshSurface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MeshBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Radar,
                            contentDescription = null,
                            tint = MeshCyan,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.nodes_scanning_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MeshTextPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.nodes_scanning_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MeshTextSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(peers, key = { it.nodeId }) { peer ->
                DetailedPeerCard(
                    peer = peer,
                    onChatClick = { onOpenDirectChat(peer.nodeId) },
                    onWifiDirectClick = { onWifiDirectCall(peer) },
                    onVerifyClick = { onVerifyPeer(peer) }
                )
            }
        }
    }
}

private data class RadarDot(val nx: Float, val ny: Float, val color: Color)

@Composable
private fun TacticalRadarCard(peers: List<NeighborNode>) {
    val infinite = rememberInfiniteTransition(label = "nodes_radar")
    val pulseState = infinite.animateFloat(
        initialValue = 0.2f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse_r"
    )
    val pulseAlphaState = infinite.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse_a"
    )
    val radarDots = remember(peers) {
        peers.mapIndexed { idx, peer ->
            val normDist = ((peer.rssi.coerceIn(-105, -45) + 45) / -60f).coerceIn(0.18f, 0.92f)
            val angle = ((peer.nodeId and 0xFF) / 255.0 * 2.0 * Math.PI) + (idx * 0.7)
            val score = peer.compositeScorePercent()
            val dotColor = if (score >= 70) MeshGreen else if (score >= 45) MeshCyan else MeshAmber
            RadarDot(
                nx = (cos(angle) * normDist).toFloat(),
                ny = (sin(angle) * normDist).toFloat(),
                color = dotColor
            )
        }
    }

    Surface(
        color = MeshSurface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MeshBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val radarDesc = stringResource(R.string.radar_cd_nodes, peers.size)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(
                    modifier = Modifier
                        .size(180.dp)
                        .semantics { contentDescription = radarDesc }
                ) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val maxR = size.minDimension / 2f

                    drawCircle(MeshCyan.copy(alpha = 0.14f), maxR, c, style = Stroke(1.5f))
                    drawCircle(MeshCyan.copy(alpha = 0.20f), maxR * 0.66f, c, style = Stroke(1.5f))
                    drawCircle(MeshCyan.copy(alpha = 0.28f), maxR * 0.33f, c, style = Stroke(1.5f))
                    drawCircle(MeshCyan.copy(alpha = pulseAlphaState.value), maxR * pulseState.value, c, style = Stroke(2.5f))

                    // Crosshair lines
                    drawLine(MeshBorder, Offset(c.x - maxR, c.y), Offset(c.x + maxR, c.y), 1f)
                    drawLine(MeshBorder, Offset(c.x, c.y - maxR), Offset(c.x, c.y + maxR), 1f)

                    // Center self node
                    drawCircle(MeshCyan, 7f, c)

                    // Plot peers proportionally by RSSI distance
                    for (dot in radarDots) {
                        val pos = Offset(c.x + dot.nx * maxR, c.y + dot.ny * maxR)
                        drawCircle(dot.color.copy(alpha = 0.30f), 14f, pos)
                        drawCircle(dot.color, 7f, pos)
                    }
                }
            }
            Text(
                text = stringResource(R.string.nodes_radar_legend),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = MeshTextMuted,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun DetailedPeerCard(
    peer: NeighborNode,
    onChatClick: () -> Unit,
    onWifiDirectClick: () -> Unit,
    onVerifyClick: () -> Unit
) {
    val score = peer.compositeScorePercent()
    val scoreColor = when {
        score >= 70 -> MeshGreen
        score >= 45 -> MeshCyan
        else -> MeshAmber
    }
    val fast = peer.canUseFastTransport()
    val cardBorder = when {
        peer.trustStatus == IdentityTrustStatus.SPOOF_WARNING -> MeshRed.copy(alpha = 0.8f)
        peer.trustStatus == IdentityTrustStatus.VERIFIED -> MeshGreen.copy(alpha = 0.65f)
        fast -> MeshGreen.copy(alpha = 0.5f)
        else -> MeshBorder
    }

    Surface(
        color = MeshSurfaceHigh,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, cardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("nodes_peer_card_${peer.shortId}")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(scoreColor.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "$score%",
                        style = MaterialTheme.typography.labelMedium,
                        color = scoreColor,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = peer.alias,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (peer.trustStatus == IdentityTrustStatus.SPOOF_WARNING) MeshRed else MeshTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        if (peer.hasEcdhKey) {
                            Spacer(modifier = Modifier.width(5.dp))
                            Icon(Icons.Rounded.Lock, "ECDH P-256", tint = MeshGreen, modifier = Modifier.size(14.dp))
                        }
                        if (fast) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.Rounded.Bolt, "Wi-Fi Direct", tint = MeshAmber, modifier = Modifier.size(15.dp))
                        }
                    }
                    Text(
                        text = "ID ${peer.shortId} · ${peer.transportType.badgeLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MeshCyan
                    )
                    PeerTrustBadgeRow(peer = peer)
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.BatteryChargingFull, null, tint = MeshTextMuted, modifier = Modifier.size(14.dp))
                    Text("${peer.batteryPercent}%", style = MaterialTheme.typography.labelSmall, color = MeshTextSecondary)
                }
            }

            LinearProgressIndicator(
                progress = { (score / 100f).coerceIn(0f, 1f) },
                color = scoreColor,
                trackColor = MeshBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricChip("RSSI", "${peer.rssi} dBm")
                MetricChip(stringResource(R.string.metric_distance), peer.formattedDistance())
                MetricChip("PDR", "${(peer.pdr * 100).toInt()}%")
                MetricChip(stringResource(R.string.metric_hops), "${peer.hopCount}")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onChatClick,
                    colors = ButtonDefaults.buttonColors(containerColor = MeshCyan, contentColor = MeshVoid),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("dm_peer_btn_${peer.shortId}")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Chat, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.chat_direct_action), fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onWifiDirectClick,
                    border = BorderStroke(1.dp, if (fast) MeshGreen else MeshBorder),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("fast_wifi_btn_${peer.shortId}")
                ) {
                    Icon(Icons.Rounded.WifiCalling3, null, tint = if (fast) MeshGreen else MeshTextSecondary, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Wi-Fi Direct", color = if (fast) MeshGreen else MeshTextSecondary)
                }
            }

            if (peer.trustStatus == IdentityTrustStatus.KNOWN_TOFU && peer.identityPublicKeyB64 != null) {
                OutlinedButton(
                    onClick = onVerifyClick,
                    border = BorderStroke(1.dp, MeshGreen.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("pin_peer_btn_${peer.shortId}")
                ) {
                    Icon(Icons.Rounded.VerifiedUser, null, tint = MeshGreen, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.peer_pin_verify_action), color = MeshGreen, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun PeerTrustBadgeRow(peer: NeighborNode) {
    val (bg, fg, icon, label) = when (peer.trustStatus) {
        IdentityTrustStatus.VERIFIED -> listOf(
            MeshGreenContainer,
            MeshGreen,
            Icons.Rounded.VerifiedUser,
            stringResource(R.string.trust_verified)
        )
        IdentityTrustStatus.KNOWN_TOFU -> listOf(
            MeshCyanBubble,
            MeshCyan,
            Icons.Rounded.Shield,
            stringResource(R.string.trust_known_tofu)
        )
        IdentityTrustStatus.SPOOF_WARNING -> listOf(
            MeshRedContainer,
            MeshRed,
            Icons.Rounded.Warning,
            stringResource(R.string.trust_spoof_warning)
        )
        IdentityTrustStatus.UNVERIFIED -> listOf(
            MeshSurface,
            MeshTextMuted,
            Icons.Rounded.Shield,
            stringResource(R.string.trust_unverified)
        )
    }
    @Suppress("UNCHECKED_CAST")
    val badgeBg = bg as Color
    val badgeFg = fg as Color
    val badgeIcon = icon as androidx.compose.ui.graphics.vector.ImageVector
    val badgeLabel = label as String

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(top = 3.dp)
    ) {
        Surface(
            color = badgeBg,
            shape = RoundedCornerShape(6.dp),
            border = BorderStroke(1.dp, badgeFg.copy(alpha = 0.5f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(badgeIcon, contentDescription = badgeLabel, tint = badgeFg, modifier = Modifier.size(11.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = badgeLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = badgeFg,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        peer.identityFingerprint?.let { fp ->
            Text(
                text = fp,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                fontFamily = FontFamily.Monospace,
                color = MeshTextMuted,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun MetricChip(label: String, value: String) {
    Surface(
        color = MeshCyanBubble.copy(alpha = 0.45f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, MeshBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp), color = MeshTextMuted)
            Text(value, style = MaterialTheme.typography.labelSmall, color = MeshTextPrimary, fontWeight = FontWeight.SemiBold)
        }
    }
}
