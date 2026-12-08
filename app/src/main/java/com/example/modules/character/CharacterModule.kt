package com.example.modules.character

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineDispatcher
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
import kotlinx.coroutines.withContext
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
    val rendererBackend: String = "glTF 2.0 / GLB Viewport",
    val assetUri: String? = null,
    val modelLabel: String = "NEXIO Companion",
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
    val loadedMesh: GlbModelMesh? = null,
    val isLoadingAsset: Boolean = false,
    val thermalSaverEnabled: Boolean = true,
    val moduleError: String? = null,
)

/**
 * Modular 3D Character controller hosting bundled or local glTF 2.0 (.glb) models
 * with expression, gesture, lip-sync, thermal saver, and Stage / Floating / Side Docked modes.
 */
class CharacterModule(
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _state.update {
            it.copy(
                isLoadingAsset = false,
                moduleError = throwable.message ?: "CharacterModule recovered safely.",
            )
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + dispatcher + exceptionHandler)
    private var lipSyncJob: Job? = null

    private val _state = MutableStateFlow(CharacterState())
    val state: StateFlow<CharacterState> = _state.asStateFlow()

    fun setExpression(expression: CharacterExpression) {
        if (expression != CharacterExpression.SPEAKING) {
            lipSyncJob?.cancel()
            lipSyncJob = null
        }
        _state.update {
            it.copy(
                expression = expression,
                lipSyncLevel = if (expression == CharacterExpression.SPEAKING) it.lipSyncLevel else 0f,
            )
        }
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

    fun setThermalSaverEnabled(enabled: Boolean) {
        _state.update { it.copy(thermalSaverEnabled = enabled) }
    }

    fun onAppBackgrounded() {
        lipSyncJob?.cancel()
        lipSyncJob = null
        _state.update {
            it.copy(
                lipSyncLevel = 0f,
                gesture = CharacterGesture.IDLE_BREATHING,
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
                delay(120L)
            }
        }
    }

    fun stopLipSyncAnimation(returnExpression: CharacterExpression = CharacterExpression.FRIENDLY) {
        lipSyncJob?.cancel()
        lipSyncJob = null
        _state.update {
            it.copy(
                lipSyncLevel = 0f,
                expression = returnExpression,
                gesture = CharacterGesture.IDLE_BREATHING,
            )
        }
    }

    fun pulseSampleLipSync(returnExpression: CharacterExpression = CharacterExpression.FRIENDLY) {
        lipSyncJob?.cancel()
        _state.update {
            it.copy(
                expression = CharacterExpression.SPEAKING,
                gesture = CharacterGesture.EXPLAINING,
            )
        }
        lipSyncJob = scope.launch {
            repeat(10) {
                _state.update { st -> st.copy(lipSyncLevel = 0.2f + Random.nextFloat() * 0.75f) }
                delay(110L)
            }
            stopLipSyncAnimation(returnExpression = returnExpression)
        }
    }

    fun loadBundledGlb(context: Context) {
        if (_state.value.isLoadingAsset) return
        _state.update { it.copy(isLoadingAsset = true, moduleError = null) }
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    GlbModelLoader.loadFromAssets(context.applicationContext)
                }
            } catch (t: Throwable) {
                GlbLoadResult.Failure(t.message ?: "Unable to read bundled .glb asset.")
            }
            applyGlbLoadResult(
                result = result,
                assetUri = "asset:///${GlbModelLoader.BUNDLED_ASSET_PATH}",
            )
        }
    }

    fun loadLocalGlb(context: Context, uri: Uri) {
        if (_state.value.isLoadingAsset) return
        _state.update { it.copy(isLoadingAsset = true, moduleError = null) }
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    GlbModelLoader.loadFromUri(context.applicationContext, uri)
                }
            } catch (t: Throwable) {
                GlbLoadResult.Failure(t.message ?: "Unable to open local .glb asset.")
            }
            applyGlbLoadResult(
                result = result,
                assetUri = uri.toString(),
            )
        }
    }

    fun loadGlbBytes(
        bytes: ByteArray,
        label: String = "NEXIO 3D Model",
        assetUri: String = "memory://custom.glb",
    ) {
        val result = runCatching { GlbModelLoader.parseBytes(bytes, defaultName = label) }
            .getOrElse { err -> GlbLoadResult.Failure(err.message ?: "Corrupt .glb bytes.") }
        applyGlbLoadResult(result = result, assetUri = assetUri)
    }

    private fun applyGlbLoadResult(result: GlbLoadResult, assetUri: String) {
        when (result) {
            is GlbLoadResult.Success -> {
                val mesh = result.mesh
                _state.update {
                    it.copy(
                        isLoadingAsset = false,
                        loadedMesh = mesh,
                        assetSlot = CharacterAssetSlot(
                            rendererBackend = "glTF 2.0 · ${mesh.renderedTriangleCount} tris",
                            assetUri = assetUri,
                            modelLabel = mesh.modelName,
                            isAssetLoaded = true,
                            fallbackActive = false,
                        ),
                        moduleError = null,
                    )
                }
            }
            is GlbLoadResult.Failure -> {
                _state.update {
                    it.copy(
                        isLoadingAsset = false,
                        loadedMesh = null,
                        assetSlot = CharacterAssetSlot(),
                        moduleError = "${result.reason} Using clean companion fallback.",
                    )
                }
            }
        }
    }

    fun mountGlbAsset(
        assetUri: String,
        modelLabel: String = "NEXIO 3D Character",
    ) {
        val cleanUri = assetUri.trim()
        if (cleanUri.isEmpty()) return
        _state.update {
            it.copy(
                assetSlot = it.assetSlot.copy(
                    assetUri = cleanUri,
                    modelLabel = modelLabel,
                    isAssetLoaded = true,
                    fallbackActive = false,
                ),
            )
        }
    }

    fun clearGlbAsset() {
        _state.update {
            it.copy(
                loadedMesh = null,
                isLoadingAsset = false,
                assetSlot = CharacterAssetSlot(),
            )
        }
    }

    fun clearModuleError() {
        _state.update { it.copy(moduleError = null) }
    }
}
