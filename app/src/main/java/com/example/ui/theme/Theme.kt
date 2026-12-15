package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val MidnightGlowColorScheme = darkColorScheme(
    primary = ElectricIndigo,
    onPrimary = OnElectricIndigo,
    primaryContainer = ElectricIndigoContainer,
    onPrimaryContainer = InkPrimary,
    secondary = PrometheusEmber,
    onSecondary = OnPrometheusEmber,
    secondaryContainer = PrometheusEmberContainer,
    onSecondaryContainer = InkPrimary,
    tertiary = CyanAura,
    onTertiary = OnCyanAura,
    tertiaryContainer = CyanAuraContainer,
    onTertiaryContainer = InkPrimary,
    background = MidnightVoid,
    onBackground = InkPrimary,
    surface = MidnightSurface,
    onSurface = InkPrimary,
    surfaceVariant = MidnightSurfaceElevated,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = MidnightVoid,
    surfaceContainerLow = MidnightSurface,
    surfaceContainer = MidnightSurfaceElevated,
    surfaceContainerHigh = MidnightSurfaceHigh,
    surfaceContainerHighest = MidnightSurfaceHigh,
    outline = MidnightOutline,
    outlineVariant = MidnightOutlineVariant,
    error = CoralError,
    onError = MidnightVoid,
    errorContainer = CoralErrorContainer,
    onErrorContainer = InkPrimary
)

private val PrometheusShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun PrometheusTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = MidnightGlowColorScheme,
        typography = PrometheusTypography,
        shapes = PrometheusShapes,
        content = content
    )
}
