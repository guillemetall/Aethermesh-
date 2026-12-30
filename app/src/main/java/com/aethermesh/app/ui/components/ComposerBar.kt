package com.aethermesh.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aethermesh.app.ui.VoiceRecorderUiState
import com.example.R
import com.example.ui.theme.MeshBorder
import com.example.ui.theme.MeshCyan
import com.example.ui.theme.MeshGreen
import com.example.ui.theme.MeshRed
import com.example.ui.theme.MeshRedContainer
import com.example.ui.theme.MeshSurface
import com.example.ui.theme.MeshSurfaceHigh
import com.example.ui.theme.MeshTextMuted
import com.example.ui.theme.MeshTextPrimary
import com.example.ui.theme.MeshTextSecondary
import com.example.ui.theme.MeshVoid
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

@Composable
fun ComposerBar(
    isDirectChat: Boolean,
    voiceRecorderState: StateFlow<VoiceRecorderUiState>,
    onSendMessage: (String) -> Unit,
    onSendGpsPin: () -> Unit,
    onOpenMediaPicker: () -> Unit,
    onStartVoiceRecord: () -> Unit,
    onStopVoiceRecord: () -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by remember { mutableStateOf("") }
    val recorder by voiceRecorderState.collectAsStateWithLifecycle()
    val isRecordingVoice = recorder.isRecording
    val recordingElapsedMs = recorder.elapsedMs
    val liveAmplitude = recorder.liveAmplitude

    val pttScaleState = animateFloatAsState(
        targetValue = if (isRecordingVoice) 1.08f + (liveAmplitude * 0.14f) else 1f,
        label = "ptt_scale"
    )
    val pttBg by animateColorAsState(
        targetValue = if (isRecordingVoice) MeshRed else MeshSurfaceHigh,
        label = "ptt_bg"
    )

    Surface(
        color = MeshSurface,
        tonalElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            if (isRecordingVoice) {
                Surface(
                    color = MeshRedContainer,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MeshRed.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .background(MeshRed, CircleShape)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    R.string.ptt_recording_label,
                                    String.format(Locale.US, "%.1f", recordingElapsedMs / 1000f)
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MeshRed,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Canvas(
                            modifier = Modifier
                                .width(56.dp)
                                .height(22.dp)
                        ) {
                            val barCount = 10
                            val gap = 3.dp.toPx()
                            val barW = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(2f)
                            val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                            for (idx in 0 until barCount) {
                                val h = (6.dp.toPx() + (liveAmplitude * 16.dp.toPx() * ((idx % 3) + 1) / 3f))
                                    .coerceAtMost(size.height)
                                val x = idx * (barW + gap)
                                val y = (size.height - h) / 2f
                                drawRoundRect(
                                    color = MeshRed,
                                    topLeft = Offset(x, y),
                                    size = Size(barW, h),
                                    cornerRadius = radius
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onSendGpsPin,
                    modifier = Modifier.testTag("gps_pin_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LocationOn,
                        contentDescription = stringResource(R.string.send_gps_cd),
                        tint = MeshGreen,
                        modifier = Modifier.size(22.dp)
                    )
                }

                IconButton(
                    onClick = onOpenMediaPicker,
                    modifier = Modifier.testTag("media_picker_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddAPhoto,
                        contentDescription = stringResource(R.string.send_image_cd),
                        tint = if (isDirectChat) MeshCyan else MeshTextMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }

                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = {
                        Text(
                            text = stringResource(
                                if (isDirectChat) R.string.composer_placeholder_dm
                                else R.string.composer_placeholder
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MeshTextMuted,
                            maxLines = 1
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(20.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (draft.isNotBlank()) {
                                onSendMessage(draft)
                                draft = ""
                            }
                        }
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MeshSurfaceHigh,
                        unfocusedContainerColor = MeshSurfaceHigh,
                        focusedBorderColor = MeshCyan,
                        unfocusedBorderColor = MeshBorder,
                        focusedTextColor = MeshTextPrimary,
                        unfocusedTextColor = MeshTextPrimary,
                        cursorColor = MeshCyan
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("message_input")
                )

                Spacer(modifier = Modifier.width(6.dp))

                if (draft.isNotBlank()) {
                    Surface(
                        onClick = {
                            onSendMessage(draft)
                            draft = ""
                        },
                        color = MeshCyan,
                        shape = CircleShape,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("send_message_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.send_message_cd),
                                tint = MeshVoid,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                } else {
                    Surface(
                        color = pttBg,
                        shape = CircleShape,
                        border = BorderStroke(
                            1.2.dp,
                            if (isRecordingVoice) MeshRed else if (isDirectChat) MeshCyan else MeshBorder
                        ),
                        modifier = Modifier
                            .size(48.dp)
                            .graphicsLayer {
                                val s = pttScaleState.value
                                scaleX = s
                                scaleY = s
                            }
                            .pointerInput(isDirectChat) {
                                detectTapGestures(
                                    onPress = {
                                        onStartVoiceRecord()
                                        tryAwaitRelease()
                                        onStopVoiceRecord()
                                    }
                                )
                            }
                            .testTag("ptt_voice_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = stringResource(R.string.ptt_hold_label),
                                tint = if (isRecordingVoice) Color.White else if (isDirectChat) MeshCyan else MeshTextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
