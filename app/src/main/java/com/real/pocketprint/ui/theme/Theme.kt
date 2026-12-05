package com.real.pocketprint.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val PocketPrintLightColors = lightColorScheme(
    primary = Color(0xFF0037B0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1D4ED8),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFF4D5B94),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE1FF),
    onSecondaryContainer = Color(0xFF1D2C63),
    tertiary = Color(0xFF7F2500),
    onTertiary = Color.White,
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    background = Color(0xFFFAF8FF),
    onBackground = Color(0xFF1A1B23),
    surface = Color(0xFFFAF8FF),
    onSurface = Color(0xFF1A1B23),
    surfaceVariant = Color(0xFFE0E1F4),
    onSurfaceVariant = Color(0xFF434655),
    outline = Color(0xFF747686),
    outlineVariant = Color(0xFFC4C5D7),
)

private val PocketPrintDarkColors = darkColorScheme(
    primary = Color(0xFFB7C4FF),
    onPrimary = Color(0xFF002682),
    primaryContainer = Color(0xFF1D4ED8),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFFB7C4FF),
    onSecondary = Color(0xFF1D2C63),
    secondaryContainer = Color(0xFF35437B),
    onSecondaryContainer = Color(0xFFDCE1FF),
    tertiary = Color(0xFFFFB59C),
    onTertiary = Color(0xFF5C1900),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    background = Color(0xFF11131B),
    onBackground = Color(0xFFE2E1ED),
    surface = Color(0xFF11131B),
    onSurface = Color(0xFFE2E1ED),
    surfaceVariant = Color(0xFF434655),
    onSurfaceVariant = Color(0xFFC4C5D7),
    outline = Color(0xFF8E90A0),
    outlineVariant = Color(0xFF434655),
)

private val PocketPrintShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun PocketPrintTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) {
            PocketPrintDarkColors
        } else {
            PocketPrintLightColors
        },
        typography = Typography(),
        shapes = PocketPrintShapes,
        content = content,
    )
}
