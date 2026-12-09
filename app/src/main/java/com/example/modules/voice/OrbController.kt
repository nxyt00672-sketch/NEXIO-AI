package com.example.modules.voice

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class OrbUiState(
    val orbEnabled: Boolean = false,
    val orbSizeDp: Float = DEFAULT_ORB_SIZE_DP,
    val isServiceRunning: Boolean = false,
    val statusNote: String? = null,
) {
    companion object {
        const val MIN_ORB_SIZE_DP = 52f
        const val DEFAULT_ORB_SIZE_DP = 72f
        const val MAX_ORB_SIZE_DP = 104f
    }
}

class OrbController(
    context: Context,
) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        OrbUiState(
            orbEnabled = prefs.getBoolean(KEY_ORB_ENABLED, false),
            orbSizeDp = prefs.getFloat(KEY_ORB_SIZE_DP, OrbUiState.DEFAULT_ORB_SIZE_DP)
                .coerceIn(OrbUiState.MIN_ORB_SIZE_DP, OrbUiState.MAX_ORB_SIZE_DP),
            isServiceRunning = OrbOverlayService.isRunning,
        ),
    )
    val state: StateFlow<OrbUiState> = _state.asStateFlow()

    fun setOrbEnabled(enabled: Boolean, note: String? = null) {
        prefs.edit().putBoolean(KEY_ORB_ENABLED, enabled).apply()
        _state.update {
            it.copy(
                orbEnabled = enabled,
                statusNote = note,
            )
        }
    }

    fun setOrbSizeDp(sizeDp: Float) {
        val clamped = sizeDp.coerceIn(OrbUiState.MIN_ORB_SIZE_DP, OrbUiState.MAX_ORB_SIZE_DP)
        prefs.edit().putFloat(KEY_ORB_SIZE_DP, clamped).apply()
        _state.update { it.copy(orbSizeDp = clamped) }
    }

    fun markServiceRunning(running: Boolean) {
        _state.update { it.copy(isServiceRunning = running) }
    }

    fun setStatusNote(note: String?) {
        _state.update { it.copy(statusNote = note) }
    }

    private companion object {
        const val PREFS_NAME = "nexio_orb_prefs"
        const val KEY_ORB_ENABLED = "orb_enabled"
        const val KEY_ORB_SIZE_DP = "orb_size_dp"
    }
}
