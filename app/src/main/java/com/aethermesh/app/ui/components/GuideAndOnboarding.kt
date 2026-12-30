package com.aethermesh.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.ui.theme.MeshAmber
import com.example.ui.theme.MeshBorder
import com.example.ui.theme.MeshCyan
import com.example.ui.theme.MeshCyanBubble
import com.example.ui.theme.MeshGreen
import com.example.ui.theme.MeshRed
import com.example.ui.theme.MeshSurface
import com.example.ui.theme.MeshSurfaceHigh
import com.example.ui.theme.MeshTextMuted
import com.example.ui.theme.MeshTextPrimary
import com.example.ui.theme.MeshTextSecondary
import com.example.ui.theme.MeshVoid

@Composable
fun StartupSplashOverlay(
    visible: Boolean,
    onDismiss: () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        exit = fadeOut(animationSpec = tween(durationMillis = 350))
    ) {
        val transition = rememberInfiniteTransition(label = "aether_splash_pulse")
        val pulse by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "pulse_ring"
        )
        val sweepAngle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "radar_sweep"
        )

        Surface(
            color = MeshVoid,
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .testTag("startup_splash_overlay")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier.size(210.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val minDim = size.minDimension
                        val center = Offset(size.width / 2f, size.height / 2f)

                        // Expanding radar rings
                        val ring1 = 0.36f + (pulse * 0.56f)
                        val ring2 = 0.36f + (((pulse + 0.5f) % 1f) * 0.56f)
                        drawCircle(
                            color = MeshCyan.copy(alpha = (1f - pulse) * 0.45f),
                            radius = (minDim / 2f) * ring1,
                            center = center,
                            style = Stroke(width = 2.5.dp.toPx())
                        )
                        drawCircle(
                            color = MeshGreen.copy(alpha = (1f - ((pulse + 0.5f) % 1f)) * 0.35f),
                            radius = (minDim / 2f) * ring2,
                            center = center,
                            style = Stroke(width = 2.dp.toPx())
                        )

                        // Rotating tactical arc
                        val arcDiameter = minDim * 0.68f
                        val topLeft = Offset(
                            center.x - arcDiameter / 2f,
                            center.y - arcDiameter / 2f
                        )
                        drawArc(
                            color = MeshCyan.copy(alpha = 0.7f),
                            startAngle = sweepAngle,
                            sweepAngle = 78f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = Size(arcDiameter, arcDiameter),
                            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }

                    Surface(
                        shape = CircleShape,
                        color = MeshSurface,
                        border = BorderStroke(2.dp, MeshCyan.copy(alpha = 0.75f)),
                        modifier = Modifier.size(96.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_aethermesh_fg_1798552039130),
                            contentDescription = "AetherMesh",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MeshTextPrimary,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.splash_tagline),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MeshCyan,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(14.dp))
                Surface(
                    color = MeshSurfaceHigh,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, MeshBorder)
                ) {
                    Text(
                        text = stringResource(R.string.splash_radio_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = MeshTextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

private data class MiniGuideStep(
    val icon: ImageVector,
    val accent: Color,
    val titleRes: Int,
    val bodyRes: Int
)

@Composable
fun MiniGuideDialog(
    onDismiss: () -> Unit
) {
    val steps = remember {
        listOf(
            MiniGuideStep(
                icon = Icons.AutoMirrored.Rounded.BluetoothSearching,
                accent = MeshCyan,
                titleRes = R.string.miniguide_step1_title,
                bodyRes = R.string.miniguide_step1_body
            ),
            MiniGuideStep(
                icon = Icons.Rounded.QrCode2,
                accent = MeshGreen,
                titleRes = R.string.miniguide_step2_title,
                bodyRes = R.string.miniguide_step2_body
            ),
            MiniGuideStep(
                icon = Icons.Rounded.Hub,
                accent = MeshAmber,
                titleRes = R.string.miniguide_step3_title,
                bodyRes = R.string.miniguide_step3_body
            ),
            MiniGuideStep(
                icon = Icons.Rounded.Warning,
                accent = MeshRed,
                titleRes = R.string.miniguide_step4_title,
                bodyRes = R.string.miniguide_step4_body
            )
        )
    }
    var currentIndex by remember { mutableIntStateOf(0) }
    val step = steps[currentIndex]
    val isLast = currentIndex == steps.lastIndex

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = MeshSurface,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .widthIn(max = 460.dp)
                .testTag("miniguide_dialog")
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        color = MeshCyanBubble,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, MeshCyan.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = stringResource(R.string.miniguide_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = MeshCyan,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("miniguide_skip_button")
                    ) {
                        Text(stringResource(R.string.miniguide_skip), color = MeshTextSecondary)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        color = step.accent.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, step.accent.copy(alpha = 0.5f)),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = step.icon,
                                contentDescription = null,
                                tint = step.accent,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${currentIndex + 1} / ${steps.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = step.accent,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(step.titleRes),
                            style = MaterialTheme.typography.titleMedium,
                            color = MeshTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = stringResource(step.bodyRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MeshTextSecondary,
                    lineHeight = 21.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    steps.forEachIndexed { idx, _ ->
                        val active = idx == currentIndex
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .height(6.dp)
                                .width(if (active) 22.dp else 8.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (active) step.accent else MeshBorder)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (currentIndex > 0) {
                        OutlinedButton(
                            onClick = { currentIndex = (currentIndex - 1).coerceAtLeast(0) },
                            border = BorderStroke(1.dp, MeshBorder),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("miniguide_prev_button")
                        ) {
                            Text(stringResource(R.string.miniguide_prev), color = MeshTextPrimary)
                        }
                    }
                    Button(
                        onClick = {
                            if (isLast) onDismiss() else currentIndex++
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MeshCyan,
                            contentColor = MeshVoid
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("miniguide_next_button")
                    ) {
                        Text(
                            text = stringResource(if (isLast) R.string.miniguide_done else R.string.miniguide_next),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

private enum class GuideCategory(val labelRes: Int) {
    ALL(R.string.guide_filter_all),
    TECH(R.string.guide_filter_tech),
    TIPS(R.string.guide_filter_tips),
    CREDITS(R.string.guide_filter_credits)
}

private data class GuideSectionItem(
    val id: String,
    val category: GuideCategory,
    val icon: ImageVector,
    val accent: Color,
    val titleRes: Int,
    val bodyRes: Int
)

@Composable
fun TechnicalGuideScreen(
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)

    var selectedCategory by remember { mutableStateOf(GuideCategory.ALL) }

    val allSections = remember {
        listOf(
            GuideSectionItem(
                id = "tech_radio",
                category = GuideCategory.TECH,
                icon = Icons.Rounded.Sensors,
                accent = MeshCyan,
                titleRes = R.string.guide_tech_radio_title,
                bodyRes = R.string.guide_tech_radio_body
            ),
            GuideSectionItem(
                id = "tech_routing",
                category = GuideCategory.TECH,
                icon = Icons.Rounded.Route,
                accent = MeshGreen,
                titleRes = R.string.guide_tech_routing_title,
                bodyRes = R.string.guide_tech_routing_body
            ),
            GuideSectionItem(
                id = "tech_security",
                category = GuideCategory.TECH,
                icon = Icons.Rounded.Lock,
                accent = MeshCyan,
                titleRes = R.string.guide_tech_security_title,
                bodyRes = R.string.guide_tech_security_body
            ),
            GuideSectionItem(
                id = "tips_battery",
                category = GuideCategory.TIPS,
                icon = Icons.Rounded.BatterySaver,
                accent = MeshAmber,
                titleRes = R.string.guide_tips_battery_title,
                bodyRes = R.string.guide_tips_battery_body
            ),
            GuideSectionItem(
                id = "tips_field",
                category = GuideCategory.TIPS,
                icon = Icons.Rounded.Explore,
                accent = MeshGreen,
                titleRes = R.string.guide_tips_field_title,
                bodyRes = R.string.guide_tips_field_body
            ),
            GuideSectionItem(
                id = "credits",
                category = GuideCategory.CREDITS,
                icon = Icons.Rounded.Code,
                accent = MeshCyan,
                titleRes = R.string.guide_credits_title,
                bodyRes = R.string.guide_credits_body
            ),
            GuideSectionItem(
                id = "license",
                category = GuideCategory.CREDITS,
                icon = Icons.Rounded.Gavel,
                accent = MeshAmber,
                titleRes = R.string.guide_license_title,
                bodyRes = R.string.guide_license_body
            )
        )
    }

    val filteredSections = remember(selectedCategory, allSections) {
        if (selectedCategory == GuideCategory.ALL) allSections
        else allSections.filter { it.category == selectedCategory }
    }

    Surface(
        color = MeshVoid,
        modifier = Modifier
            .fillMaxSize()
            .testTag("technical_guide_screen")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Surface(
                color = MeshSurface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.testTag("close_guide_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.close),
                                tint = MeshTextPrimary
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.guide_screen_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MeshTextPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(GuideCategory.entries, key = { it.name }) { cat ->
                            val selected = selectedCategory == cat
                            Surface(
                                onClick = { selectedCategory = cat },
                                color = if (selected) MeshCyanBubble else MeshSurfaceHigh,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, if (selected) MeshCyan else MeshBorder),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("guide_filter_${cat.name.lowercase()}")
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                                ) {
                                    Text(
                                        text = stringResource(cat.labelRes),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) MeshCyan else MeshTextSecondary,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = MeshBorder, thickness = 1.dp)
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 600.dp)
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(filteredSections, key = { it.id }) { section ->
                        Surface(
                            color = MeshSurfaceHigh,
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, section.accent.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("guide_card_${section.id}")
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = section.icon,
                                        contentDescription = null,
                                        tint = section.accent,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        text = stringResource(section.titleRes),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MeshTextPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                HorizontalDivider(color = MeshBorder, thickness = 1.dp)
                                Text(
                                    text = stringResource(section.bodyRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MeshTextSecondary,
                                    lineHeight = 20.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
