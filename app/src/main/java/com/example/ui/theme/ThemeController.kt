package com.example.ui.theme

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

enum class AccentPreset(
    val label: String,
    val swatchColor: Color,
    val darkPrimary: Color,
    val darkSecondary: Color,
    val darkTertiary: Color,
    val lightPrimary: Color,
    val lightSecondary: Color,
    val lightTertiary: Color,
) {
    CYAN(
        label = "Cyan",
        swatchColor = NexioCyanBright,
        darkPrimary = NexioCyanBright,
        darkSecondary = NexioCobaltBright,
        darkTertiary = NexioVioletBright,
        lightPrimary = NexioCyanOcean,
        lightSecondary = NexioCobaltDeep,
        lightTertiary = NexioVioletRoyal,
    ),
    COBALT(
        label = "Cobalt",
        swatchColor = NexioCobaltBright,
        darkPrimary = NexioCobaltBright,
        darkSecondary = NexioCyanBright,
        darkTertiary = NexioVioletBright,
        lightPrimary = NexioCobaltDeep,
        lightSecondary = NexioCyanOcean,
        lightTertiary = NexioVioletRoyal,
    ),
    VIOLET(
        label = "Violet",
        swatchColor = NexioVioletBright,
        darkPrimary = NexioVioletBright,
        darkSecondary = NexioCobaltBright,
        darkTertiary = NexioCyanBright,
        lightPrimary = NexioVioletRoyal,
        lightSecondary = NexioCobaltDeep,
        lightTertiary = NexioCyanOcean,
    ),
    EMERALD(
        label = "Emerald",
        swatchColor = NexioEmeraldBright,
        darkPrimary = NexioEmeraldBright,
        darkSecondary = NexioCyanBright,
        darkTertiary = NexioCobaltBright,
        lightPrimary = NexioEmeraldDeep,
        lightSecondary = NexioCyanOcean,
        lightTertiary = NexioCobaltDeep,
    ),
    ROSE(
        label = "Rose",
        swatchColor = NexioRoseBright,
        darkPrimary = NexioRoseBright,
        darkSecondary = NexioVioletBright,
        darkTertiary = NexioAmberBright,
        lightPrimary = NexioRoseDeep,
        lightSecondary = NexioVioletRoyal,
        lightTertiary = NexioCobaltDeep,
    ),
    AMBER(
        label = "Amber",
        swatchColor = NexioAmberBright,
        darkPrimary = NexioAmberBright,
        darkSecondary = NexioRoseBright,
        darkTertiary = NexioCyanBright,
        lightPrimary = NexioAmberDeep,
        lightSecondary = NexioRoseDeep,
        lightTertiary = NexioCobaltDeep,
    ),
}

data class ThemeState(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val accent: AccentPreset = AccentPreset.CYAN,
)

class ThemeController(
    context: Context,
) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        ThemeState(
            mode = loadSavedMode(),
            accent = loadSavedAccent(),
        ),
    )
    val state: StateFlow<ThemeState> = _state.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
        _state.update { it.copy(mode = mode) }
    }

    fun setAccentPreset(accent: AccentPreset) {
        prefs.edit().putString(KEY_ACCENT_PRESET, accent.name).apply()
        _state.update { it.copy(accent = accent) }
    }

    fun cycleThemeMode() {
        val next = when (_state.value.mode) {
            ThemeMode.SYSTEM -> ThemeMode.DARK
            ThemeMode.DARK -> ThemeMode.LIGHT
            ThemeMode.LIGHT -> ThemeMode.SYSTEM
        }
        setThemeMode(next)
    }

    private fun loadSavedMode(): ThemeMode {
        val raw = prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name)
        return runCatching { ThemeMode.valueOf(raw ?: ThemeMode.SYSTEM.name) }
            .getOrDefault(ThemeMode.SYSTEM)
    }

    private fun loadSavedAccent(): AccentPreset {
        val raw = prefs.getString(KEY_ACCENT_PRESET, AccentPreset.CYAN.name)
        return runCatching { AccentPreset.valueOf(raw ?: AccentPreset.CYAN.name) }
            .getOrDefault(AccentPreset.CYAN)
    }

    private companion object {
        const val PREFS_NAME = "nexio_theme_preferences"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_ACCENT_PRESET = "accent_preset"
    }
}
