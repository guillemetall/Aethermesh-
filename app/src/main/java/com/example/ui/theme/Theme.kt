package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val PulseDarkColorScheme = darkColorScheme(
    primary = MeshCyan,
    onPrimary = MeshVoid,
    primaryContainer = MeshCyanDark,
    onPrimaryContainer = MeshTextPrimary,
    secondary = MeshGreen,
    onSecondary = MeshVoid,
    secondaryContainer = MeshGreenContainer,
    onSecondaryContainer = MeshGreen,
    tertiary = MeshAmber,
    onTertiary = MeshVoid,
    tertiaryContainer = MeshAmberContainer,
    onTertiaryContainer = MeshAmber,
    error = MeshRed,
    onError = MeshTextPrimary,
    errorContainer = MeshRedContainer,
    onErrorContainer = MeshRed,
    background = MeshVoid,
    onBackground = MeshTextPrimary,
    surface = MeshSurface,
    onSurface = MeshTextPrimary,
    surfaceVariant = MeshSurfaceHigh,
    onSurfaceVariant = MeshTextSecondary,
    surfaceContainerLowest = MeshVoid,
    surfaceContainerLow = MeshSurface,
    surfaceContainer = MeshSurfaceHigh,
    surfaceContainerHigh = MeshSurfaceHighest,
    surfaceContainerHighest = MeshBorder,
    outline = MeshBorder,
    outlineVariant = MeshBorderBright
)

private val PulseShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun AetherMeshTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = PulseDarkColorScheme,
        typography = PulseTypography,
        shapes = PulseShapes,
        content = content
    )
}
