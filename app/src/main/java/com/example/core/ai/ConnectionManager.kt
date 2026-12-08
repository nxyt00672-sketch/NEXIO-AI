package com.example.core.ai

import android.content.Context
import android.content.SharedPreferences
import com.example.core.security.ApiKeyStore
import com.example.core.security.StoredKeyMetadata
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ConnectionStatus {
    data object NotConfigured : ConnectionStatus
    data object ConfiguredUnverified : ConnectionStatus
    data object Checking : ConnectionStatus
    data class Connected(
        val activeModel: String,
        val latencyMs: Long,
        val verifiedAtMillis: Long,
    ) : ConnectionStatus

    data class DegradedOrError(
        val error: AiError,
    ) : ConnectionStatus
}

data class ConnectionUiState(
    val providerId: AiProviderId = AiProviderId.GEMINI,
    val providerName: String = AiProviderId.GEMINI.displayName,
    val status: ConnectionStatus = ConnectionStatus.NotConfigured,
    val selectedModelId: String = DEFAULT_MODEL_ID,
    val supportedModels: List<AiModelOption> = emptyList(),
    val discoveredRemoteModels: List<String> = emptyList(),
    val keyMetadata: StoredKeyMetadata? = null,
    val lastLatencyMs: Long? = null,
    val lastCheckedAtMillis: Long? = null,
    val totalHealthChecks: Int = 0,
    val successfulChecks: Int = 0,
) {
    val isReady: Boolean get() = status is ConnectionStatus.Connected
    val hasKeyStored: Boolean get() = keyMetadata != null

    companion object {
        const val DEFAULT_MODEL_ID = "gemini-2.5-flash"
    }
}

/**
 * Single centralized connection orchestrator for NEXIO AI.
 * Runs inside an isolated [SupervisorJob] scope so UI lifecycle cancellations or
 * feature errors never crash the core app or drop stored credentials.
 */
class ConnectionManager(
    context: Context,
    private val keyStore: ApiKeyStore,
    private val provider: AiProvider = GeminiApiClient(),
) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _state.update {
            it.copy(
                status = ConnectionStatus.DegradedOrError(
                    AiError.NetworkUnavailable(
                        throwable.message ?: "Unexpected connection error recovered safely.",
                    ),
                ),
            )
        }
    }

    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private var activeHealthJob: Job? = null

    private val _state = MutableStateFlow(buildInitialState())
    val state: StateFlow<ConnectionUiState> = _state.asStateFlow()

    private fun buildInitialState(): ConnectionUiState {
        val providerKey = provider.providerId.id
        val savedModel = prefs.getString(KEY_SELECTED_MODEL, ConnectionUiState.DEFAULT_MODEL_ID)
            ?: ConnectionUiState.DEFAULT_MODEL_ID
        val metadata = keyStore.getKeyMetadata(providerKey)
        val initialStatus = if (metadata != null) {
            ConnectionStatus.ConfiguredUnverified
        } else {
            ConnectionStatus.NotConfigured
        }
        return ConnectionUiState(
            providerId = provider.providerId,
            providerName = provider.providerId.displayName,
            status = initialStatus,
            selectedModelId = savedModel,
            supportedModels = provider.supportedModels,
            keyMetadata = metadata,
        )
    }

    fun selectModel(modelId: String) {
        prefs.edit().putString(KEY_SELECTED_MODEL, modelId).apply()
        _state.update { it.copy(selectedModelId = modelId) }
    }

    fun saveApiKey(rawKey: String, testImmediately: Boolean = true): Result<StoredKeyMetadata> {
        val trimmed = rawKey.trim()
        if (trimmed.length < 16) {
            val error = AiError.InvalidApiKey("Key looks too short. Paste a valid Gemini API key from Google AI Studio.")
            _state.update { it.copy(status = ConnectionStatus.DegradedOrError(error)) }
            return Result.failure(IllegalArgumentException(error.message))
        }

        val metadata = keyStore.saveApiKey(provider.providerId.id, trimmed)
        _state.update {
            it.copy(
                keyMetadata = metadata,
                status = ConnectionStatus.ConfiguredUnverified,
            )
        }

        if (testImmediately) {
            testConnection()
        }
        return Result.success(metadata)
    }

    fun clearApiKey() {
        activeHealthJob?.cancel()
        keyStore.clearApiKey(provider.providerId.id)
        _state.update {
            it.copy(
                keyMetadata = null,
                status = ConnectionStatus.NotConfigured,
                discoveredRemoteModels = emptyList(),
                lastLatencyMs = null,
                lastCheckedAtMillis = null,
            )
        }
    }

    fun testConnection() {
        activeHealthJob?.cancel()
        activeHealthJob = managerScope.launch {
            val apiKey = keyStore.getApiKey(provider.providerId.id)
            if (apiKey.isNullOrBlank()) {
                _state.update {
                    it.copy(
                        keyMetadata = null,
                        status = ConnectionStatus.NotConfigured,
                    )
                }
                return@launch
            }

            _state.update {
                it.copy(
                    status = ConnectionStatus.Checking,
                    totalHealthChecks = it.totalHealthChecks + 1,
                )
            }

            val preferredModel = _state.value.selectedModelId
            when (val result = provider.checkHealth(apiKey, preferredModel)) {
                is AiHealthResult.Healthy -> {
                    val now = System.currentTimeMillis()
                    _state.update {
                        it.copy(
                            status = ConnectionStatus.Connected(
                                activeModel = result.activeModel,
                                latencyMs = result.latencyMs,
                                verifiedAtMillis = now,
                            ),
                            discoveredRemoteModels = result.availableModels,
                            lastLatencyMs = result.latencyMs,
                            lastCheckedAtMillis = now,
                            successfulChecks = it.successfulChecks + 1,
                        )
                    }
                }
                is AiHealthResult.Failure -> {
                    val now = System.currentTimeMillis()
                    _state.update {
                        it.copy(
                            status = ConnectionStatus.DegradedOrError(result.error),
                            lastCheckedAtMillis = now,
                        )
                    }
                }
            }
        }
    }

    suspend fun generateContent(
        prompt: String,
        systemInstruction: String? = null,
        history: List<AiConversationTurn> = emptyList(),
        maxOutputTokens: Int = 768,
    ): AiGenerationResult {
        val apiKey = keyStore.getApiKey(provider.providerId.id)
        if (apiKey.isNullOrBlank()) {
            _state.update { it.copy(status = ConnectionStatus.NotConfigured) }
            return AiGenerationResult.Failure(AiError.MissingApiKey())
        }
        val model = _state.value.selectedModelId
        val result = try {
            provider.generateContent(
                apiKey = apiKey,
                request = AiGenerationRequest(
                    prompt = prompt,
                    modelId = model,
                    systemInstruction = systemInstruction,
                    history = history,
                    maxOutputTokens = maxOutputTokens,
                ),
            )
        } catch (e: Exception) {
            AiGenerationResult.Failure(
                AiError.NetworkUnavailable(e.message ?: "Unexpected error during Gemini request."),
            )
        }

        when (result) {
            is AiGenerationResult.Success -> {
                val now = System.currentTimeMillis()
                _state.update {
                    it.copy(
                        status = ConnectionStatus.Connected(
                            activeModel = result.modelId,
                            latencyMs = result.latencyMs,
                            verifiedAtMillis = now,
                        ),
                        lastLatencyMs = result.latencyMs,
                        lastCheckedAtMillis = now,
                    )
                }
            }
            is AiGenerationResult.Failure -> {
                _state.update { it.copy(status = ConnectionStatus.DegradedOrError(result.error)) }
            }
        }
        return result
    }

    private companion object {
        const val PREFS_NAME = "nexio_connection_prefs"
        const val KEY_SELECTED_MODEL = "selected_model_id"
    }
}
