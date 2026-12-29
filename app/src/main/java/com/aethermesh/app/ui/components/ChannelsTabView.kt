package com.aethermesh.app.ui.components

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aethermesh.app.model.MeshChannel
import com.example.R
import com.example.ui.theme.MeshAmber
import com.example.ui.theme.MeshBorder
import com.example.ui.theme.MeshCyan
import com.example.ui.theme.MeshCyanBubble
import com.example.ui.theme.MeshGreen
import com.example.ui.theme.MeshSurface
import com.example.ui.theme.MeshSurfaceHigh
import com.example.ui.theme.MeshTextMuted
import com.example.ui.theme.MeshTextPrimary
import com.example.ui.theme.MeshTextSecondary
import com.example.ui.theme.MeshVoid

@Composable
fun ChannelsTabView(
    channels: List<MeshChannel>,
    activeChannelHash: Short,
    onOpenChannel: (Short) -> Unit,
    onAddChannelClick: () -> Unit,
    onScanQrClick: () -> Unit,
    onShowQrClick: (MeshChannel) -> Unit,
    onDeleteChannel: (Short) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "actions_card") {
            Surface(
                color = MeshSurface,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, MeshBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.channels_section_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MeshTextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Todos los canales usan AES-128-GCM con ChannelHash de 2 bytes en cabecera para retransmisión ciega sin exponer claves.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MeshTextSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onAddChannelClick,
                            colors = ButtonDefaults.buttonColors(containerColor = MeshCyan, contentColor = MeshVoid),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("channels_tab_add_btn")
                        ) {
                            Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Nuevo Canal", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onScanQrClick,
                            border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("channels_tab_scan_qr_btn")
                        ) {
                            Icon(Icons.Rounded.QrCodeScanner, null, tint = MeshCyan, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Escanear QR", color = MeshCyan)
                        }
                    }
                }
            }
        }

        items(channels, key = { it.channelHash }) { ch ->
            val selected = ch.channelHash == activeChannelHash
            Surface(
                onClick = { onOpenChannel(ch.channelHash) },
                color = if (selected) MeshCyanBubble else MeshSurfaceHigh,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, if (selected) MeshCyan else MeshBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("channels_tab_item_${ch.channelHashHex}")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (ch.isPublic) Icons.Rounded.Public else Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = if (ch.isPublic) MeshCyan else MeshGreen,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ch.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = MeshTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Hash 0x${ch.channelHashHex} · AES ${ch.fingerprintHex}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MeshTextMuted
                        )
                        if (selected) {
                            Text(
                                text = "Activo en Chat",
                                style = MaterialTheme.typography.labelSmall,
                                color = MeshCyan
                            )
                        }
                    }
                    IconButton(onClick = { onShowQrClick(ch) }) {
                        Icon(
                            imageVector = Icons.Rounded.QrCode2,
                            contentDescription = stringResource(R.string.share_qr_cd),
                            tint = MeshCyan
                        )
                    }
                    if (!ch.isPublic) {
                        IconButton(onClick = { onDeleteChannel(ch.channelHash) }) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.delete),
                                tint = MeshAmber
                            )
                        }
                    }
                }
            }
        }
    }
}
