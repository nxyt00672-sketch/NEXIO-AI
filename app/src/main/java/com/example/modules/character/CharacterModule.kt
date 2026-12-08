package com.example.modules.character

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

enum class CharacterExpression(val label: String) {
    NEUTRAL("Neutral"),
    FRIENDLY("Friendly"),
    LISTENING("Listening"),
    THINKING("Thinking"),
    SPEAKING("Speaking"),
    ALERT("Alert"),
}

enum class CharacterGesture(val label: String) {
    IDLE_BREATHING("Idle Breathing"),
    ATTENTIVE_NOD("Attentive Nod"),
    WAVE("Greeting Wave"),
    EXPLAINING("Explaining"),
}

enum class CharacterViewportMode(val label: String) {
    EXPANDED_STAGE("Stage"),
    FLOATING_MINI("Floating Mini"),
    SIDE_DOCKED("Side Docked"),
}

data class CharacterAssetSlot(
    val rendererBackend: String = "GLB / GLTF Avatar Slot",
    val assetUri: String? = null,
    val isAssetLoaded: Boolean = false,
    val fallbackActive: Boolean = true,
)

data class CharacterState(
    val expression: CharacterExpression = CharacterExpression.FRIENDLY,
    val gesture: CharacterGesture = CharacterGesture.IDLE_BREATHING,
    val lipSyncLevel: Float = 0f,
    val viewportMode: CharacterViewportMode = CharacterViewportMode.EXPANDED_STAGE,
    val isMiniOverlayVisible: Boolean = false,
    val assetSlot: CharacterAssetSlot = CharacterAssetSlot(),
    val moduleError: String? = null,
)

/**
 * Modular 3D Character controller designed to host a future GLB/GLTF human-like renderer
 * (e.g., Filament / SceneView) with clean expression, gesture, lip-sync, and docked/floating hooks.
 */
class CharacterModule(
    dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _state.update {
            it.copy(moduleError = throwable.message ?: "CharacterModule recovered safely.")
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + dispatcher + exceptionHandler)
    private var lipSyncJob: Job? = null

    private val _state = MutableStateFlow(CharacterState())
    val state: StateFlow<CharacterState> = _state.asStateFlow()

    fun setExpression(expression: CharacterExpression) {
        _state.update { it.copy(expression = expression) }
    }

    fun triggerGesture(gesture: CharacterGesture) {
        _state.update { it.copy(gesture = gesture) }
    }

    fun setViewportMode(mode: CharacterViewportMode) {
        _state.update {
            it.copy(
                viewportMode = mode,
                isMiniOverlayVisible = mode != CharacterViewportMode.EXPANDED_STAGE,
            )
        }
    }

    fun dismissMiniOverlay() {
        _state.update {
            it.copy(
                viewportMode = CharacterViewportMode.EXPANDED_STAGE,
                isMiniOverlayVisible = false,
            )
        }
    }

    fun startLipSyncAnimation() {
        lipSyncJob?.cancel()
        _state.update {
            it.copy(
                expression = CharacterExpression.SPEAKING,
                gesture = CharacterGesture.EXPLAINING,
            )
        }
        lipSyncJob = scope.launch {
            while (isActive) {
                val level = 0.25f + Random.nextFloat() * 0.72f
                _state.update { it.copy(lipSyncLevel = level) }
                delay(110L)
            }
        }
    }

    fun stopLipSyncAnimation() {
        lipSyncJob?.cancel()
        lipSyncJob = null
        _state.update {
            it.copy(
                lipSyncLevel = 0f,
                expression = CharacterExpression.FRIENDLY,
                gesture = CharacterGesture.IDLE_BREATHING,
            )
        }
    }

    fun pulseSampleLipSync() {
        lipSyncJob?.cancel()
        _state.update {
            it.copy(
                expression = CharacterExpression.SPEAKING,
                gesture = CharacterGesture.EXPLAINING,
            )
        }
        lipSyncJob = scope.launch {
            repeat(14) {
                _state.update { st -> st.copy(lipSyncLevel = 0.2f + Random.nextFloat() * 0.75f) }
                delay(100L)
            }
            stopLipSyncAnimation()
        }
    }

    fun clearModuleError() {
        _state.update { it.copy(moduleError = null) }
    }
}
