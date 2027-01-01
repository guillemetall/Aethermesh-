package com.aethermesh.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.aethermesh.app.media.ImageCompressionConfig
import com.aethermesh.app.media.ImagePreset
import com.aethermesh.app.media.MediaCompressor
import com.aethermesh.app.media.QrCodeHelper
import com.aethermesh.app.media.RadioBitrateMode
import com.aethermesh.app.model.MeshChannel
import com.example.R
import com.example.ui.theme.MeshBorder
import com.example.ui.theme.MeshCyan
import com.example.ui.theme.MeshGreen
import com.example.ui.theme.MeshSurface
import com.example.ui.theme.MeshSurfaceHigh
import com.example.ui.theme.MeshTextMuted
import com.example.ui.theme.MeshTextPrimary
import com.example.ui.theme.MeshTextSecondary
import com.example.ui.theme.MeshVoid

@Composable
fun AddPrivateChannelDialog(
    onDismiss: () -> Unit,
    onCreateOrJoin: (name: String, passphrase: String) -> Unit,
    onScanQrFromGallery: () -> Unit,
    onScanQrFromCamera: () -> Unit = {}
) {
    var name by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MeshSurface,
        title = {
            Text(
                text = stringResource(R.string.channel_dialog_title),
                style = MaterialTheme.typography.titleMedium,
                color = MeshTextPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.channel_name_label)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MeshCyan,
                        unfocusedBorderColor = MeshBorder,
                        focusedLabelColor = MeshCyan,
                        unfocusedLabelColor = MeshTextSecondary,
                        focusedTextColor = MeshTextPrimary,
                        unfocusedTextColor = MeshTextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("channel_name_input")
                )

                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text(stringResource(R.string.channel_pass_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    supportingText = {
                        Text(
                            text = stringResource(R.string.channel_pass_helper),
                            style = MaterialTheme.typography.labelSmall,
                            color = MeshTextMuted
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MeshCyan,
                        unfocusedBorderColor = MeshBorder,
                        focusedLabelColor = MeshCyan,
                        unfocusedLabelColor = MeshTextSecondary,
                        focusedTextColor = MeshTextPrimary,
                        unfocusedTextColor = MeshTextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("channel_pass_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onScanQrFromCamera,
                        border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("scan_qr_camera_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CameraAlt,
                            contentDescription = null,
                            tint = MeshCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.channel_scan_qr_cam),
                            color = MeshCyan,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                    OutlinedButton(
                        onClick = onScanQrFromGallery,
                        border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("scan_qr_gallery_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCodeScanner,
                            contentDescription = null,
                            tint = MeshCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.channel_scan_qr),
                            color = MeshCyan,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreateOrJoin(name, passphrase) },
                enabled = passphrase.trim().length >= 4,
                colors = ButtonDefaults.buttonColors(containerColor = MeshCyan, contentColor = MeshVoid),
                modifier = Modifier.testTag("confirm_add_channel_button")
            ) {
                Text(stringResource(R.string.channel_create_join), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel), color = MeshTextSecondary)
            }
        }
    )
}

@Composable
fun ChannelQrDialog(
    channel: MeshChannel,
    onDismiss: () -> Unit
) {
    val qrBitmap = remember(channel) {
        QrCodeHelper.generateQrBitmap(channel.toQrPayload(), sizePx = 512)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MeshSurface,
        title = {
            Column {
                Text(
                    text = stringResource(R.string.channel_qr_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MeshTextPrimary
                )
                Text(
                    text = "${channel.displayTitle()} · Hash 0x${channel.channelHashHex}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MeshCyan
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (qrBitmap != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.5f)),
                        color = MeshVoid
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "QR ${channel.name}",
                            modifier = Modifier
                                .size(220.dp)
                                .padding(10.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.channel_qr_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MeshTextSecondary,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Huella AES-128: ${channel.fingerprintHex}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MeshTextMuted
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = MeshCyan, contentColor = MeshVoid)
            ) {
                Text(stringResource(R.string.close))
            }
        }
    )
}

@Composable
fun IdentityQrDialog(
    alias: String,
    fingerprint: String,
    qrPayload: String,
    onCopySuccess: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val qrBitmap = remember(qrPayload) {
        QrCodeHelper.generateQrBitmap(qrPayload, sizePx = 512)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MeshSurface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.VerifiedUser,
                    contentDescription = null,
                    tint = MeshGreen,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = stringResource(R.string.identity_qr_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MeshTextPrimary
                    )
                    Text(
                        text = "$alias · $fingerprint",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MeshGreen
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (qrBitmap != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MeshGreen.copy(alpha = 0.55f)),
                        color = MeshVoid
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "QR $alias",
                            modifier = Modifier
                                .size(220.dp)
                                .padding(10.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.identity_qr_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MeshTextSecondary,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("AetherMesh Contact", qrPayload))
                        onCopySuccess()
                    },
                    border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("copy_identity_link_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        tint = MeshCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.identity_copy_link), color = MeshCyan)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = MeshCyan, contentColor = MeshVoid),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.close))
            }
        }
    )
}

@Composable
fun MediaPickerDialog(
    imageConfig: ImageCompressionConfig,
    activeBitrateMode: RadioBitrateMode = RadioBitrateMode.BLE_S8_LR,
    onConfigChange: (ImageCompressionConfig) -> Unit,
    onDismiss: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickGallery: () -> Unit
) {
    val effectiveCfg = activeBitrateMode.effectiveImageConfig(imageConfig)
    val sliderMax = if (activeBitrateMode == RadioBitrateMode.WIFI_FAST) {
        MediaCompressor.MAX_SAFE_MESH_IMAGE_BYTES.toFloat()
    } else {
        activeBitrateMode.maxImageBytes.toFloat().coerceAtLeast(MediaCompressor.MIN_IMAGE_BYTES.toFloat())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MeshSurface,
        title = {
            Text(
                text = stringResource(R.string.media_picker_title),
                style = MaterialTheme.typography.titleMedium,
                color = MeshTextPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.media_picker_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MeshTextSecondary
                )

                Surface(
                    color = MeshCyan.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(
                            R.string.media_bitrate_cap_label,
                            activeBitrateMode.shortLabel,
                            activeBitrateMode.maxImageBytes / 1000f,
                            activeBitrateMode.voiceBytesPerSec
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MeshCyan,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }

                // Color vs Grayscale toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(false to stringResource(R.string.media_mode_bw), true to stringResource(R.string.media_mode_color))
                        .forEach { (isColor, label) ->
                            val selected = imageConfig.useColor == isColor
                            Surface(
                                onClick = { onConfigChange(imageConfig.copy(useColor = isColor)) },
                                color = if (selected) MeshCyan.copy(alpha = 0.18f) else MeshSurfaceHigh,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, if (selected) MeshCyan else MeshBorder),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag(if (isColor) "img_mode_color" else "img_mode_bw")
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) MeshCyan else MeshTextSecondary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 13.dp)
                                )
                            }
                        }
                }

                // Resolution & byte-budget presets
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ImagePreset.entries.forEach { preset ->
                        val selected = imageConfig.maxWidth == preset.maxWidth && imageConfig.maxHeight == preset.maxHeight
                        Surface(
                            onClick = { onConfigChange(ImageCompressionConfig.fromPreset(preset, imageConfig.useColor)) },
                            color = if (selected) MeshCyan.copy(alpha = 0.18f) else MeshSurfaceHigh,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (selected) MeshCyan else MeshBorder),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("img_preset_${preset.name.lowercase()}")
                        ) {
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) MeshCyan else MeshTextSecondary,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp, horizontal = 4.dp)
                            )
                        }
                    }
                }

                // Max byte budget / bitrate slider
                Column {
                    Text(
                        text = stringResource(
                            R.string.media_budget_label,
                            effectiveCfg.safeMaxBytes / 1000f,
                            effectiveCfg.estimatedFragments(),
                            effectiveCfg.estimatedBleSeconds()
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MeshCyan,
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = effectiveCfg.safeMaxBytes.toFloat().coerceIn(MediaCompressor.MIN_IMAGE_BYTES.toFloat(), sliderMax),
                        onValueChange = { raw ->
                            val rounded = ((raw / 100f).toInt() * 100)
                            onConfigChange(imageConfig.copy(maxBytes = rounded))
                        },
                        valueRange = MediaCompressor.MIN_IMAGE_BYTES.toFloat()..sliderMax,
                        colors = SliderDefaults.colors(
                            thumbColor = MeshCyan,
                            activeTrackColor = MeshCyan,
                            inactiveTrackColor = MeshBorder
                        ),
                        modifier = Modifier.testTag("img_budget_slider")
                    )
                }

                Button(
                    onClick = {
                        onDismiss()
                        onTakePhoto()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MeshCyan, contentColor = MeshVoid),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("take_photo_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CameraAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.media_take_photo), fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onPickGallery()
                    },
                    border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pick_gallery_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhotoLibrary,
                        contentDescription = null,
                        tint = MeshCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.media_pick_gallery), color = MeshCyan)
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel), color = MeshTextSecondary)
            }
        }
    )
}

@Composable
fun MicroImagePreviewDialog(
    imageBytes: ByteArray,
    onDismiss: () -> Unit
) {
    val bmp = remember(imageBytes) { MediaCompressor.decodeCompressedImage(imageBytes) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = MeshSurfaceHigh,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.4f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${stringResource(R.string.micro_image_title)} (${imageBytes.size} B)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MeshCyan
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = MeshTextSecondary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = stringResource(R.string.micro_image_title),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MeshVoid)
                    )
                }
            }
        }
    }
}
