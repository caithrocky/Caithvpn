package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

private val CaithDarkColorScheme = darkColorScheme(
    primary = ElectricBlue,
    onPrimary = TextPrimary,
    primaryContainer = DeepBlueContainer,
    onPrimaryContainer = CyberCyan,
    secondary = CyberCyan,
    onSecondary = NavyVoid,
    secondaryContainer = NavySurfaceElevated,
    onSecondaryContainer = TextPrimary,
    tertiary = EmeraldConnected,
    onTertiary = NavyVoid,
    background = NavyDeep,
    onBackground = TextPrimary,
    surface = NavySurface,
    onSurface = TextPrimary,
    surfaceVariant = NavySurfaceElevated,
    onSurfaceVariant = TextSecondary,
    outline = NavyOutline,
    outlineVariant = ColorTokens.SubtleBorder,
    error = CoralError,
    onError = TextPrimary,
    errorContainer = CoralContainer,
    onErrorContainer = TextPrimary,
)

private object ColorTokens {
    val SubtleBorder = androidx.compose.ui.graphics.Color(0xFF1A2D54)
}

val CaithShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun CaithVpnTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = CaithDarkColorScheme,
        typography = CaithTypography,
        shapes = CaithShapes,
        content = content,
    )
}
