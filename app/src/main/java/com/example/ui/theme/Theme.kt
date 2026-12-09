package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

@Immutable
data class NexioExtendedColors(
    val cyanGlow: Color,
    val cobaltGlow: Color,
    val violetGlow: Color,
    val success: Color,
    val warning: Color,
    val glassSurface: Color,
    val glassBorder: Color,
    val gradientStart: Color,
    val gradientEnd: Color,
    val splashBackground: Color,
    val isDark: Boolean,
)

val LocalNexioColors = staticCompositionLocalOf {
    NexioExtendedColors(
        cyanGlow = NexioCyanBright,
        cobaltGlow = NexioCobaltBright,
        violetGlow = NexioVioletBright,
        success = StatusSuccessDark,
        warning = StatusWarningDark,
        glassSurface = DarkSurfaceVariant,
        glassBorder = DarkOutline,
        gradientStart = DarkBackground,
        gradientEnd = DarkSurfaceVariant,
        splashBackground = Color(0xFF020A2B),
        isDark = true,
    )
}

private fun buildDarkColorScheme(accent: AccentPreset): ColorScheme = darkColorScheme(
    primary = accent.darkPrimary,
    onPrimary = Color(0xFF041624),
    primaryContainer = accent.darkPrimary.copy(alpha = 0.22f),
    onPrimaryContainer = Color(0xFFF0F7FF),
    secondary = accent.darkSecondary,
    onSecondary = Color(0xFF061B3A),
    secondaryContainer = accent.darkSecondary.copy(alpha = 0.20f),
    onSecondaryContainer = Color(0xFFE4EEFF),
    tertiary = accent.darkTertiary,
    onTertiary = Color(0xFF1F0C47),
    tertiaryContainer = accent.darkTertiary.copy(alpha = 0.20f),
    onTertiaryContainer = Color(0xFFF3ECFF),
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainerHigh = DarkSurfaceContainerHigh,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    error = StatusErrorDark,
    onError = Color(0xFF3E0713),
)

private fun buildLightColorScheme(accent: AccentPreset): ColorScheme = lightColorScheme(
    primary = accent.lightPrimary,
    onPrimary = Color.White,
    primaryContainer = accent.lightPrimary.copy(alpha = 0.14f),
    onPrimaryContainer = Color(0xFF0B1936),
    secondary = accent.lightSecondary,
    onSecondary = Color.White,
    secondaryContainer = accent.lightSecondary.copy(alpha = 0.14f),
    onSecondaryContainer = Color(0xFF08223C),
    tertiary = accent.lightTertiary,
    onTertiary = Color.White,
    tertiaryContainer = accent.lightTertiary.copy(alpha = 0.14f),
    onTertiaryContainer = Color(0xFF28104E),
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    error = StatusErrorLight,
    onError = Color.White,
)

private fun buildExtendedColors(
    useDark: Boolean,
    accent: AccentPreset,
): NexioExtendedColors = if (useDark) {
    NexioExtendedColors(
        cyanGlow = accent.darkPrimary,
        cobaltGlow = accent.darkSecondary,
        violetGlow = accent.darkTertiary,
        success = StatusSuccessDark,
        warning = StatusWarningDark,
        glassSurface = Color(0xB80E1935),
        glassBorder = accent.darkPrimary.copy(alpha = 0.30f),
        gradientStart = Color(0xFF040916),
        gradientEnd = Color(0xFF0D1B3E),
        splashBackground = Color(0xFF020A2B),
        isDark = true,
    )
} else {
    NexioExtendedColors(
        cyanGlow = accent.lightPrimary,
        cobaltGlow = accent.lightSecondary,
        violetGlow = accent.lightTertiary,
        success = StatusSuccessLight,
        warning = StatusWarningLight,
        glassSurface = Color(0xD9FFFFFF),
        glassBorder = accent.lightPrimary.copy(alpha = 0.24f),
        gradientStart = Color(0xFFF2F6FD),
        gradientEnd = Color(0xFFE3ECFB),
        splashBackground = Color(0xFF020A2B),
        isDark = false,
    )
}

val NexioShapes = Shapes(
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun NexioTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accentPreset: AccentPreset = AccentPreset.CYAN,
    forceDarkSystemBars: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = if (useDark) buildDarkColorScheme(accentPreset) else buildLightColorScheme(accentPreset)
    val extendedColors = buildExtendedColors(useDark = useDark, accent = accentPreset)

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                val darkBars = forceDarkSystemBars || useDark
                controller.isAppearanceLightStatusBars = !darkBars
                controller.isAppearanceLightNavigationBars = !darkBars
            }
        }
    }

    CompositionLocalProvider(LocalNexioColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = NexioShapes,
            content = content,
        )
    }
}
