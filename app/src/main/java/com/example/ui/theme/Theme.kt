package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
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

private val DarkExtendedColors = NexioExtendedColors(
    cyanGlow = NexioCyanBright,
    cobaltGlow = NexioCobaltBright,
    violetGlow = NexioVioletBright,
    success = StatusSuccessDark,
    warning = StatusWarningDark,
    glassSurface = Color(0xCC0D1833),
    glassBorder = Color(0xFF283F73),
    gradientStart = Color(0xFF040916),
    gradientEnd = Color(0xFF0D1B3E),
    splashBackground = Color(0xFF020A2B),
    isDark = true,
)

private val LightExtendedColors = NexioExtendedColors(
    cyanGlow = NexioCyanOcean,
    cobaltGlow = NexioCobaltDeep,
    violetGlow = NexioVioletRoyal,
    success = StatusSuccessLight,
    warning = StatusWarningLight,
    glassSurface = Color(0xE6FFFFFF),
    glassBorder = Color(0xFFCBD8F0),
    gradientStart = Color(0xFFF2F6FD),
    gradientEnd = Color(0xFFE3ECFB),
    splashBackground = Color(0xFF020A2B),
    isDark = false,
)

private val DarkColorScheme = darkColorScheme(
    primary = NexioCyanBright,
    onPrimary = Color(0xFF03192B),
    primaryContainer = Color(0xFF0E345A),
    onPrimaryContainer = Color(0xFFC2EEFF),
    secondary = NexioCobaltBright,
    onSecondary = Color(0xFF061B3A),
    secondaryContainer = Color(0xFF172C57),
    onSecondaryContainer = Color(0xFFD6E6FF),
    tertiary = NexioVioletBright,
    onTertiary = Color(0xFF1F0C47),
    tertiaryContainer = Color(0xFF2E1E5C),
    onTertiaryContainer = Color(0xFFE9DDFF),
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

private val LightColorScheme = lightColorScheme(
    primary = NexioCobaltDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE8FF),
    onPrimaryContainer = Color(0xFF082058),
    secondary = NexioCyanOcean,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD0F2FA),
    onSecondaryContainer = Color(0xFF063240),
    tertiary = NexioVioletRoyal,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEDE9FE),
    onTertiaryContainer = Color(0xFF2E1065),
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

val NexioShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

@Composable
fun NexioTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    forceDarkSystemBars: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = if (useDark) DarkColorScheme else LightColorScheme
    val extendedColors = if (useDark) DarkExtendedColors else LightExtendedColors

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
