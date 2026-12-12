package com.real.pocketprint.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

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
    background = Color(0xFFFAFAFE),
    onBackground = Color(0xFF1A1B23),
    surface = Color(0xFFFFFFFF),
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
    background = Color(0xFF0F1117),
    onBackground = Color(0xFFE4E7F2),
    surface = Color(0xFF181B24),
    onSurface = Color(0xFFE4E7F2),
    surfaceVariant = Color(0xFF1E222D),
    onSurfaceVariant = Color(0xFFAAB2C8),
    outline = Color(0xFF8E90A0),
    outlineVariant = Color(0xFF2B3040),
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
    val darkTheme = isSystemInDarkTheme()
    val colorScheme = if (darkTheme) PocketPrintDarkColors else PocketPrintLightColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val barColor = if (darkTheme) Color(0xFF0F1117).toArgb() else Color(0xFFFAFAFE).toArgb()
            @Suppress("DEPRECATION")
            window.statusBarColor = barColor
            @Suppress("DEPRECATION")
            window.navigationBarColor = barColor
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography(),
        shapes = PocketPrintShapes,
        content = content,
    )
}
