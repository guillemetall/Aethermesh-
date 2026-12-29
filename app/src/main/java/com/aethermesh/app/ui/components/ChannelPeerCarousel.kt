package com.aethermesh.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.WifiCalling3
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aethermesh.app.model.MeshChannel
import com.aethermesh.app.model.NeighborNode
import com.example.R
import com.example.ui.theme.MeshAmber
import com.example.ui.theme.MeshBorder
import com.example.ui.theme.MeshCyan
import com.example.ui.theme.MeshCyanBubble
import com.example.ui.theme.MeshGreen
import com.example.ui.theme.MeshGreenContainer
import com.example.ui.theme.MeshSurface
import com.example.ui.theme.MeshSurfaceHigh
import com.example.ui.theme.MeshTextMuted
import com.example.ui.theme.MeshTextPrimary
import com.example.ui.theme.MeshTextSecondary

@Composable
fun ChannelPeerCarousel(
    channels: List<MeshChannel>,
    activeChannelHash: Short,
    peers: List<NeighborNode>,
    selectedPeerId: Int?,
    onSelectChannel: (Short) -> Unit,
    onAddChannelClick: () -> Unit,
    onShowChannelQr: (MeshChannel) -> Unit,
    onSelectPeer: (Int) -> Unit,
    onWifiDirectCall: (NeighborNode) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MeshSurface,
        modifier = modifier.fillMaxWidth()
    ) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(channels, key = { "ch_${it.channelHash}" }) { channel ->
                val isSelected = selectedPeerId == null && activeChannelHash == channel.channelHash
                ChannelPill(
                    channel = channel,
                    selected = isSelected,
                    onClick = { onSelectChannel(channel.channelHash) },
                    onQrClick = { onShowChannelQr(channel) }
                )
            }

            item(key = "add_channel") {
                Surface(
                    onClick = onAddChannelClick,
                    color = MeshSurfaceHigh,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("add_private_channel_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.add_private_channel),
                            tint = MeshCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.add_private_channel),
                            style = MaterialTheme.typography.labelMedium,
                            color = MeshCyan,
                            maxLines = 1
                        )
                    }
                }
            }

            if (peers.isNotEmpty()) {
                item(key = "divider") {
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(34.dp)
                            .background(MeshBorder)
                    )
                }

                items(peers, key = { "peer_${it.nodeId}" }) { peer ->
                    PeerCard(
                        peer = peer,
                        selected = selectedPeerId == peer.nodeId,
                        onClick = { onSelectPeer(peer.nodeId) },
                        onWifiDirectClick = { onWifiDirectCall(peer) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChannelPill(
    channel: MeshChannel,
    selected: Boolean,
    onClick: () -> Unit,
    onQrClick: () -> Unit
) {
    val bg = if (selected) MeshCyanBubble else MeshSurfaceHigh
    val border = if (selected) MeshCyan else MeshBorder
    val fg = if (selected) MeshCyan else MeshTextPrimary

    Surface(
        onClick = onClick,
        color = bg,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, border),
        modifier = Modifier.testTag("channel_pill_${channel.channelHashHex}")
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = if (selected) 2.dp else 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                Text(
                    text = channel.displayTitle(),
                    style = MaterialTheme.typography.labelMedium,
                    color = fg,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!channel.isPublic) {
                    Text(
                        text = "0x${channel.channelHashHex}",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MeshTextMuted,
                        maxLines = 1
                    )
                }
            }

            if (selected) {
                IconButton(
                    onClick = onQrClick,
                    modifier = Modifier.testTag("channel_qr_btn_${channel.channelHashHex}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCode2,
                        contentDescription = stringResource(R.string.share_qr_cd),
                        tint = MeshCyan,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PeerCard(
    peer: NeighborNode,
    selected: Boolean,
    onClick: () -> Unit,
    onWifiDirectClick: () -> Unit
) {
    val score = peer.compositeScorePercent()
    val scoreColor = when {
        score >= 70 -> MeshGreen
        score >= 45 -> MeshCyan
        else -> MeshAmber
    }
    val fast = peer.canUseFastTransport()

    Surface(
        onClick = onClick,
        color = if (selected) MeshGreenContainer else MeshSurfaceHigh,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (selected) MeshGreen else MeshBorder),
        modifier = Modifier.testTag("peer_card_${peer.shortId}")
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(scoreColor.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$score%",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = scoreColor,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = peer.alias,
                        style = MaterialTheme.typography.labelMedium,
                        color = MeshTextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (peer.hasEcdhKey) {
                        Spacer(modifier = Modifier.width(3.dp))
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = "ECDH P-256",
                            tint = MeshGreen,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                    if (fast) {
                        Spacer(modifier = Modifier.width(2.dp))
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = "Fast Wi-Fi Direct",
                            tint = MeshAmber,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${peer.rssi} dBm · ${peer.formattedDistance()}",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MeshTextSecondary,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Rounded.BatteryChargingFull,
                        contentDescription = null,
                        tint = MeshTextMuted,
                        modifier = Modifier.size(11.dp)
                    )
                    Text(
                        text = "${peer.batteryPercent}%",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MeshTextMuted
                    )
                }
            }

            IconButton(
                onClick = onWifiDirectClick,
                modifier = Modifier.testTag("wifi_call_${peer.shortId}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.WifiCalling3,
                    contentDescription = stringResource(R.string.voice_call_cd),
                    tint = if (fast) MeshGreen else MeshTextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
