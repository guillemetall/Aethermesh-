package com.aethermesh.app.ui.components

import android.content.Intent
import android.net.Uri
import android.util.LruCache
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Done
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aethermesh.app.media.MediaCompressor
import com.aethermesh.app.model.DeliveryStatus
import com.aethermesh.app.model.IdentityTrustStatus
import com.aethermesh.app.model.MeshMessage
import com.aethermesh.app.model.MeshMessageType
import com.aethermesh.app.ui.VoicePlaybackUiState
import com.example.R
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MSG_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

private val microImageCache = LruCache<String, ImageBitmap>(24)

@Composable
fun MessageItem(
    message: MeshMessage,
    voicePlaybackState: StateFlow<VoicePlaybackUiState>,
    onToggleVoicePlay: (MeshMessage) -> Unit,
    onPreviewImage: (ByteArray) -> Unit,
    onOpenCompass: (label: String, lat: Double, lon: Double, isSos: Boolean) -> Unit = { _, _, _, _ -> }
) {
    val timeStr = remember(message.timestampMs) {
        MSG_TIME_FORMATTER.format(Instant.ofEpochMilli(message.timestampMs).atZone(ZoneId.systemDefault()))
    }

    if (message.type == MeshMessageType.SYSTEM) {
        SystemChip(text = message.text)
        return
    }

    if (message.type == MeshMessageType.SOS) {
        SosAlertCard(message = message, timeStr = timeStr, onOpenCompass = onOpenCompass)
        return
    }

    val isOutgoing = message.isOutgoing
    val bubbleBg = if (isOutgoing) MeshCyanBubble else MeshSurfaceHigh
    val bubbleBorder = if (isOutgoing) MeshCyan.copy(alpha = 0.45f) else MeshBorder
    val hopLabel = if (message.hopCount == 0) {
        "0 hops · P2P directo"
    } else {
        "${message.hopCount} ${if (message.hopCount == 1) "hop" else "hops"} · malla"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = bubbleBg,
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isOutgoing) 18.dp else 4.dp,
                bottomEnd = if (isOutgoing) 4.dp else 18.dp
            ),
            border = BorderStroke(1.dp, bubbleBorder),
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                if (!isOutgoing) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = message.senderAlias,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (message.trustStatus == IdentityTrustStatus.SPOOF_WARNING) MeshRed else MeshCyan,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (message.isEcdhPrivate) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "ECDH",
                                tint = MeshGreen,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                        when (message.trustStatus) {
                            IdentityTrustStatus.VERIFIED -> {
                                Icon(
                                    imageVector = Icons.Rounded.VerifiedUser,
                                    contentDescription = stringResource(R.string.trust_verified),
                                    tint = MeshGreen,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            IdentityTrustStatus.KNOWN_TOFU -> {
                                Icon(
                                    imageVector = Icons.Rounded.Shield,
                                    contentDescription = stringResource(R.string.trust_known_tofu),
                                    tint = MeshCyan,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                            IdentityTrustStatus.SPOOF_WARNING -> {
                                Surface(
                                    color = MeshRedContainer,
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, MeshRed.copy(alpha = 0.7f))
                                ) {
                                    Text(
                                        text = stringResource(R.string.trust_spoof_warning),
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                        color = MeshRed,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            IdentityTrustStatus.UNVERIFIED -> Unit
                        }
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                }

                when (message.type) {
                    MeshMessageType.TEXT -> {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MeshTextPrimary
                        )
                    }

                    MeshMessageType.GPS_PIN -> {
                        GpsPinContent(message = message, onOpenCompass = onOpenCompass)
                    }

                    MeshMessageType.VOICE_CLIP -> {
                        VoiceClipContent(
                            message = message,
                            voicePlaybackState = voicePlaybackState,
                            onTogglePlay = { onToggleVoicePlay(message) }
                        )
                    }

                    MeshMessageType.IMAGE_MICRO -> {
                        MicroImageContent(
                            message = message,
                            onPreview = onPreviewImage
                        )
                    }

                    MeshMessageType.SOS, MeshMessageType.SYSTEM -> Unit
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = message.transport.badgeLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = MeshCyan.copy(alpha = 0.85f)
                        )
                        Text(
                            text = " · $hopLabel",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = if (message.hopCount == 0) MeshGreen else MeshTextMuted
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = timeStr,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = MeshTextMuted
                        )
                        if (isOutgoing) {
                            Spacer(modifier = Modifier.width(3.dp))
                            val (tickIcon, tickColor) = when (message.status) {
                                DeliveryStatus.PENDING -> Icons.Rounded.Schedule to MeshTextMuted
                                DeliveryStatus.SENT -> Icons.Rounded.Done to MeshTextSecondary
                                DeliveryStatus.RELAYED -> Icons.Rounded.DoneAll to MeshTextSecondary
                                DeliveryStatus.DELIVERED -> Icons.Rounded.DoneAll to MeshCyan
                                DeliveryStatus.FAILED -> Icons.Rounded.Warning to MeshRed
                            }
                            Icon(
                                imageVector = tickIcon,
                                contentDescription = message.status.name,
                                tint = tickColor,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SystemChip(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp, horizontal = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = MeshSurface,
            shape = RoundedCornerShape(50.dp),
            border = BorderStroke(1.dp, MeshBorder)
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MeshTextSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
            )
        }
    }
}

@Composable
private fun SosAlertCard(
    message: MeshMessage,
    timeStr: String,
    onOpenCompass: (label: String, lat: Double, lon: Double, isSos: Boolean) -> Unit
) {
    Surface(
        color = MeshRedContainer,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.5.dp, MeshRed),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = "SOS",
                        tint = MeshRed,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "ALERTA SOS · ${message.senderAlias}",
                        style = MaterialTheme.typography.titleSmall,
                        color = MeshRed,
                        fontWeight = FontWeight.Bold
                    )
                    if (message.trustStatus == IdentityTrustStatus.VERIFIED) {
                        Spacer(modifier = Modifier.width(5.dp))
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = stringResource(R.string.trust_verified),
                            tint = MeshGreen,
                            modifier = Modifier.size(15.dp)
                        )
                    } else if (message.trustStatus == IdentityTrustStatus.SPOOF_WARNING) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.trust_spoof_warning),
                            style = MaterialTheme.typography.labelSmall,
                            color = MeshRed,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Text(
                    text = timeStr,
                    style = MaterialTheme.typography.labelSmall,
                    color = MeshTextSecondary
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MeshTextPrimary
            )
            if (message.latitude != null && message.longitude != null) {
                Spacer(modifier = Modifier.height(8.dp))
                val coords = String.format(Locale.US, "%.5f, %.5f", message.latitude, message.longitude)
                Surface(
                    onClick = {
                        onOpenCompass("SOS · ${message.senderAlias}", message.latitude, message.longitude, true)
                    },
                    color = MeshVoid.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MeshRed.copy(alpha = 0.5f)),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocationOn,
                            contentDescription = null,
                            tint = MeshRed,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = coords,
                            style = MaterialTheme.typography.labelMedium,
                            color = MeshTextPrimary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = stringResource(R.string.gps_open_map),
                            tint = MeshRed,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GpsPinContent(
    message: MeshMessage,
    onOpenCompass: (label: String, lat: Double, lon: Double, isSos: Boolean) -> Unit
) {
    val lat = message.latitude ?: 0.0
    val lon = message.longitude ?: 0.0
    val coords = String.format(Locale.US, "%.5f, %.5f", lat, lon)

    Surface(
        onClick = {
            onOpenCompass(message.senderAlias, lat, lon, false)
        },
        color = MeshGreenContainer,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MeshGreen.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("gps_pin_card_${message.msgId}")
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.LocationOn,
                        contentDescription = stringResource(R.string.gps_card_title),
                        tint = MeshGreen,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.gps_card_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = MeshGreen,
                        fontWeight = FontWeight.Bold
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = stringResource(R.string.gps_open_map),
                    tint = MeshGreen,
                    modifier = Modifier.size(15.dp)
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = coords,
                style = MaterialTheme.typography.bodyMedium,
                color = MeshTextPrimary,
                fontWeight = FontWeight.Medium
            )
            if (message.accuracyMeters != null) {
                Text(
                    text = "Precisión ±${message.accuracyMeters.toInt()} m",
                    style = MaterialTheme.typography.labelSmall,
                    color = MeshTextSecondary
                )
            }
        }
    }
}

@Composable
private fun VoiceClipContent(
    message: MeshMessage,
    voicePlaybackState: StateFlow<VoicePlaybackUiState>,
    onTogglePlay: () -> Unit
) {
    val bars = remember(message.waveform) {
        if (message.waveform.isNotEmpty()) message.waveform else List(18) { 0.28f }
    }
    val metaText = remember(message.id, message.audioDurationMs, message.byteSize, message.fragmentCount) {
        val secs = String.format(Locale.US, "%.1fs", message.audioDurationMs / 1000f)
        "$secs · ${message.byteSize} B · ${message.fragmentCount} frags"
    }
    val playback by remember(message.id) {
        voicePlaybackState
            .map { if (it.playingMessageId == message.id) it.progress else -1f }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = -1f)
    val isPlaying = playback >= 0f
    val progress = if (isPlaying) playback else 0f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = onTogglePlay,
            color = if (isPlaying) MeshRed else MeshCyan,
            shape = CircleShape,
            modifier = Modifier
                .size(48.dp)
                .testTag("voice_play_btn_${message.id}")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(
                        if (isPlaying) R.string.voice_stop else R.string.voice_play
                    ),
                    tint = if (isPlaying) Color.White else MeshVoid,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (isPlaying) stringResource(R.string.voice_playing)
                else stringResource(R.string.voice_clip_title),
                style = MaterialTheme.typography.labelSmall,
                color = MeshCyan,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(5.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
            ) {
                val count = bars.size.coerceAtLeast(1)
                val gap = 2.dp.toPx()
                val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
                val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                val inactiveColor = MeshCyan.copy(alpha = 0.55f)
                for (idx in 0 until count) {
                    val amp = bars[idx]
                    val h = (5.dp.toPx() + (amp * 16.dp.toPx())).coerceAtMost(size.height)
                    val frac = idx.toFloat() / count
                    val active = isPlaying && frac <= progress
                    val x = idx * (barW + gap)
                    val y = (size.height - h) / 2f
                    drawRoundRect(
                        color = if (active) MeshGreen else inactiveColor,
                        topLeft = Offset(x, y),
                        size = Size(barW, h),
                        cornerRadius = radius
                    )
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = metaText,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = MeshTextSecondary
            )
        }
    }
}

@Composable
private fun MicroImageContent(
    message: MeshMessage,
    onPreview: (ByteArray) -> Unit
) {
    val bytes = message.imageBytes
    val bitmap by produceState<ImageBitmap?>(
        initialValue = microImageCache.get(message.id),
        key1 = message.id,
        key2 = bytes
    ) {
        val cached = microImageCache.get(message.id)
        if (cached != null) {
            value = cached
            return@produceState
        }
        if (bytes == null || bytes.isEmpty()) {
            value = null
            return@produceState
        }
        val decoded = withContext(Dispatchers.Default) {
            MediaCompressor.decodeCompressedImage(bytes)?.asImageBitmap()
        }
        if (decoded != null) {
            microImageCache.put(message.id, decoded)
        }
        value = decoded
    }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.Image,
                contentDescription = null,
                tint = MeshCyan,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = "${stringResource(R.string.micro_image_title)} · ${message.byteSize} B (${message.fragmentCount} frags)",
                style = MaterialTheme.typography.labelSmall,
                color = MeshCyan
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        val resolvedBitmap = bitmap
        if (resolvedBitmap != null && bytes != null) {
            Image(
                bitmap = resolvedBitmap,
                contentDescription = stringResource(R.string.micro_image_title),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onPreview(bytes) }
                    .testTag("micro_image_${message.id}")
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp)
                    .background(MeshSurface, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Imagen comprimida (${message.byteSize} B)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MeshTextMuted
                )
            }
        }
    }
}

@Composable
fun EmptyRadarState(
    peerAlias: String?,
    channelTitle: String,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "radar")
    val radiusFracState = infinite.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart),
        label = "radar_radius"
    )
    val ringAlphaState = infinite.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart),
        label = "radar_alpha"
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        val radarDesc = stringResource(R.string.radar_cd_empty, peerAlias ?: channelTitle)
        Box(
            modifier = Modifier.size(140.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = radarDesc }
            ) {
                val maxR = size.minDimension / 2f
                drawCircle(
                    color = MeshCyan.copy(alpha = 0.14f),
                    radius = maxR * 0.9f,
                    style = Stroke(width = 1.5f)
                )
                drawCircle(
                    color = MeshCyan.copy(alpha = 0.22f),
                    radius = maxR * 0.55f,
                    style = Stroke(width = 1.5f)
                )
                drawCircle(
                    color = MeshCyan.copy(alpha = ringAlphaState.value),
                    radius = maxR * radiusFracState.value,
                    style = Stroke(width = 3f)
                )
            }
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(MeshCyanBubble, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Radar,
                    contentDescription = "Radar AetherMesh",
                    tint = MeshCyan,
                    modifier = Modifier.size(28.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = if (peerAlias != null) {
                stringResource(R.string.empty_dm_title)
            } else {
                "Escuchando $channelTitle"
            },
            style = MaterialTheme.typography.titleMedium,
            color = MeshTextPrimary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = if (peerAlias != null) {
                stringResource(R.string.empty_dm_body, peerAlias)
            } else {
                stringResource(R.string.empty_mesh_body)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MeshTextSecondary,
            textAlign = TextAlign.Center
        )
    }
}
