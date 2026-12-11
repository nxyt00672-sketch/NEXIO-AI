package com.example.core.ai

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.example.core.profile.UserProfileStore
import com.example.core.security.ApiKeyStore
import com.example.core.security.StoredKeyMetadata
import kotlinx.coroutines.CoroutineDispatcher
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
import kotlinx.coroutines.withContext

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
    val isNetworkAvailable: Boolean = true,
    val selectedModelId: String = DEFAULT_MODEL_ID,
    val resolvedRemoteModel: String? = null,
    val supportedModels: List<AiModelOption> = emptyList(),
    val discoveredRemoteModels: List<String> = emptyList(),
    val discoveredLiveModels: List<String> = emptyList(),
    val keyMetadata: StoredKeyMetadata? = null,
    val lastLatencyMs: Long? = null,
    val lastCheckedAtMillis: Long? = null,
    val totalHealthChecks: Int = 0,
    val successfulChecks: Int = 0,
    val reconnectAttempts: Int = 0,
) {
    val isReady: Boolean get() = status is ConnectionStatus.Connected && isNetworkAvailable
    val hasKeyStored: Boolean get() = keyMetadata != null
    val isStableForLiveSession: Boolean get() = status is ConnectionStatus.Connected && isNetworkAvailable

    companion object {
        const val DEFAULT_MODEL_ID = "gemini-4-hydrogen"
        const val FALLBACK_MODEL_ID = "gemini-3.8-flash"
    }
}

/**
 * Single centralized connection orchestrator for NEXIO AI.
 * Runs inside an isolated [SupervisorJob] scope so UI lifecycle cancellations,
 * offline transitions, or feature errors never crash the app or drop stored credentials.
 */
class ConnectionManager(
    context: Context,
    private val keyStore: ApiKeyStore,
    private val provider: AiProvider = GeminiApiClient(),
    private val userProfileStore: UserProfileStore? = null,
    private val ioDispatcher: CoroutineDispatcher? = null,
) {
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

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
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val _state = MutableStateFlow(buildInitialState())
    val state: StateFlow<ConnectionUiState> = _state.asStateFlow()

    init {
        registerLightweightNetworkMonitor()
    }

    private fun buildInitialState(): ConnectionUiState {
        val providerKey = provider.providerId.id
        val rawSavedModel = prefs.getString(KEY_SELECTED_MODEL, null)
        val resolvedModel = resolveSelectedModel(rawSavedModel)
        if (rawSavedModel != resolvedModel) {
            prefs.edit().putString(KEY_SELECTED_MODEL, resolvedModel).apply()
        }
        val cachedRemoteModel = prefs.getString(KEY_RESOLVED_REMOTE_MODEL, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !GeminiApiClient.isNonConversationalModel(it) }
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
            isNetworkAvailable = querySystemNetworkAvailable(),
            selectedModelId = resolvedModel,
            resolvedRemoteModel = cachedRemoteModel,
            supportedModels = provider.supportedModels,
            keyMetadata = metadata,
        )
    }

    private fun resolveSelectedModel(candidate: String?): String {
        val supportedIds = provider.supportedModels.map { it.id }
        val normalized = if (provider.providerId == AiProviderId.GEMINI) {
            GeminiApiClient.normalizeModelId(candidate)
        } else {
            candidate?.trim()?.removePrefix("models/").orEmpty()
        }
        if (normalized.isNotEmpty() &&
            !GeminiApiClient.isNonConversationalModel(normalized) &&
            (supportedIds.isEmpty() || normalized in supportedIds)
        ) {
            return normalized
        }
        return supportedIds.firstOrNull { !GeminiApiClient.isNonConversationalModel(it) }
            ?: ConnectionUiState.DEFAULT_MODEL_ID
    }

    private fun fallbackModelFor(unavailableModelId: String): String? {
        val supportedIds = provider.supportedModels
            .map { it.id }
            .filterNot { GeminiApiClient.isNonConversationalModel(it) }
        return supportedIds.firstOrNull { it != unavailableModelId }
            ?: when (unavailableModelId) {
                ConnectionUiState.DEFAULT_MODEL_ID -> ConnectionUiState.FALLBACK_MODEL_ID
                else -> ConnectionUiState.DEFAULT_MODEL_ID
            }
    }

    private fun isModelUnavailableError(error: AiError): Boolean {
        if (error !is AiError.ClientError) return false
        if (error.statusCode == 404) return true
        if (error.statusCode == 400) {
            val msg = error.message
            return msg.contains("model", ignoreCase = true) ||
                msg.contains("multiturn", ignoreCase = true) ||
                msg.contains("chat", ignoreCase = true) ||
                msg.contains("not enabled", ignoreCase = true) ||
                msg.contains("not found", ignoreCase = true) ||
                msg.contains("not supported", ignoreCase = true) ||
                msg.contains("modality", ignoreCase = true) ||
                msg.contains("tts", ignoreCase = true) ||
                msg.contains("audio", ignoreCase = true)
        }
        return false
    }

    private fun isHighDemandOrRateError(error: AiError): Boolean =
        error is AiError.ServerError ||
            error is AiError.RateLimited ||
            (
                error is AiError.QuotaExceeded &&
                    error.message.contains("limit: 0", ignoreCase = true) &&
                    error.message.contains("model", ignoreCase = true)
                )

    private fun shouldFallbackToAnotherModel(error: AiError): Boolean =
        isModelUnavailableError(error) || isHighDemandOrRateError(error)

    private fun querySystemNetworkAvailable(): Boolean {
        val cm = runCatching {
            appContext.getSystemService(ConnectivityManager::class.java)
        }.getOrNull() ?: return true
        return runCatching {
            val active = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    private fun registerLightweightNetworkMonitor() {
        val cm = runCatching {
            appContext.getSystemService(ConnectivityManager::class.java)
        }.getOrNull() ?: return

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                setNetworkAvailability(true)
            }

            override fun onLost(network: Network) {
                setNetworkAvailability(querySystemNetworkAvailable())
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val hasNet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                setNetworkAvailability(hasNet)
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        }
    }

    fun release() {
        activeHealthJob?.cancel()
        activeHealthJob = null
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = runCatching {
            appContext.getSystemService(ConnectivityManager::class.java)
        }.getOrNull() ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    fun setNetworkAvailability(available: Boolean) {
        _state.update { current ->
            if (!available && current.status is ConnectionStatus.Connected) {
                current.copy(
                    isNetworkAvailable = false,
                    status = ConnectionStatus.DegradedOrError(
                        AiError.NetworkUnavailable("Device offline. Saved API key intact — tap Retry when connected."),
                    ),
                )
            } else {
                current.copy(isNetworkAvailable = available)
            }
        }
    }

    fun selectModel(modelId: String) {
        val resolved = resolveSelectedModel(modelId)
        prefs.edit()
            .putString(KEY_SELECTED_MODEL, resolved)
            .remove(KEY_RESOLVED_REMOTE_MODEL)
            .apply()
        _state.update { it.copy(selectedModelId = resolved, resolvedRemoteModel = null) }
    }

    fun saveApiKey(rawKey: String, testImmediately: Boolean = true): Result<StoredKeyMetadata> {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            val error = AiError.MissingApiKey("No API key entered. Paste your personal Gemini API key above.")
            _state.update { it.copy(status = ConnectionStatus.DegradedOrError(error)) }
            return Result.failure(IllegalArgumentException(error.message))
        }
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
        prefs.edit().remove(KEY_RESOLVED_REMOTE_MODEL).apply()
        _state.update {
            it.copy(
                keyMetadata = null,
                status = ConnectionStatus.NotConfigured,
                resolvedRemoteModel = null,
                discoveredRemoteModels = emptyList(),
                discoveredLiveModels = emptyList(),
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
                        status = ConnectionStatus.DegradedOrError(
                            AiError.MissingApiKey("No API key saved yet. Paste your personal Gemini API key above."),
                        ),
                        lastCheckedAtMillis = System.currentTimeMillis(),
                    )
                }
                return@launch
            }
            if (!_state.value.isNetworkAvailable && !querySystemNetworkAvailable()) {
                _state.update {
                    it.copy(
                        isNetworkAvailable = false,
                        status = ConnectionStatus.DegradedOrError(
                            AiError.NetworkUnavailable("Device offline. Saved API key intact — reconnect and tap Test."),
                        ),
                        lastCheckedAtMillis = System.currentTimeMillis(),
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
                    val supportedIds = provider.supportedModels.map { it.id }
                    val syncedUiModel = if (result.activeModel in supportedIds) {
                        result.activeModel
                    } else {
                        preferredModel
                    }
                    if (syncedUiModel != _state.value.selectedModelId) {
                        prefs.edit().putString(KEY_SELECTED_MODEL, syncedUiModel).apply()
                    }
                    val filteredRemoteModels = result.availableModels
                        .filterNot { GeminiApiClient.isNonConversationalModel(it) }
                    val resolvedActiveModel = result.activeModel
                        .takeIf { it.isNotBlank() && !GeminiApiClient.isNonConversationalModel(it) }
                        ?: syncedUiModel
                    val cachedRemote = resolveCachedRemoteCandidate(resolvedActiveModel, supportedIds)
                    prefs.edit().apply {
                        if (cachedRemote != null) putString(KEY_RESOLVED_REMOTE_MODEL, cachedRemote)
                        else remove(KEY_RESOLVED_REMOTE_MODEL)
                    }.apply()
                    _state.update {
                        it.copy(
                            status = ConnectionStatus.Connected(
                                activeModel = resolvedActiveModel,
                                latencyMs = result.latencyMs,
                                verifiedAtMillis = now,
                            ),
                            isNetworkAvailable = true,
                            selectedModelId = syncedUiModel,
                            resolvedRemoteModel = cachedRemote,
                            discoveredRemoteModels = filteredRemoteModels,
                            discoveredLiveModels = result.liveAudioModels,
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

    /**
     * Phase 2 Live Conversation recovery helper: verifies or re-establishes Gemini health
     * without dropping the user's encrypted API key or crashing the session.
     */
    suspend fun ensureConnectedOrRecover(): Boolean {
        val current = _state.value
        if (current.status is ConnectionStatus.Connected && current.isNetworkAvailable) return true
        val apiKey = runOffMainThread { keyStore.getApiKey(provider.providerId.id) }
        if (apiKey.isNullOrBlank()) {
            _state.update { it.copy(status = ConnectionStatus.NotConfigured) }
            return false
        }
        val netAvailable = current.isNetworkAvailable || runOffMainThread { querySystemNetworkAvailable() }
        if (!netAvailable) {
            _state.update {
                it.copy(
                    isNetworkAvailable = false,
                    status = ConnectionStatus.DegradedOrError(
                        AiError.NetworkUnavailable("Device offline. Saved API key intact — tap Retry when back online."),
                    ),
                )
            }
            return false
        }

        _state.update {
            it.copy(
                status = ConnectionStatus.Checking,
                reconnectAttempts = it.reconnectAttempts + 1,
                totalHealthChecks = it.totalHealthChecks + 1,
            )
        }

        return when (val result = provider.checkHealth(apiKey, _state.value.selectedModelId)) {
            is AiHealthResult.Healthy -> {
                val now = System.currentTimeMillis()
                val supportedIds = provider.supportedModels.map { it.id }
                val syncedUiModel = if (result.activeModel in supportedIds) {
                    result.activeModel
                } else {
                    _state.value.selectedModelId
                }
                if (syncedUiModel != _state.value.selectedModelId) {
                    runOffMainThread {
                        prefs.edit().putString(KEY_SELECTED_MODEL, syncedUiModel).apply()
                    }
                }
                val filteredRemoteModels = result.availableModels
                    .filterNot { GeminiApiClient.isNonConversationalModel(it) }
                val resolvedActiveModel = result.activeModel
                    .takeIf { it.isNotBlank() && !GeminiApiClient.isNonConversationalModel(it) }
                    ?: syncedUiModel
                val cachedRemote = resolveCachedRemoteCandidate(resolvedActiveModel, supportedIds)
                runOffMainThread {
                    prefs.edit().apply {
                        if (cachedRemote != null) putString(KEY_RESOLVED_REMOTE_MODEL, cachedRemote)
                        else remove(KEY_RESOLVED_REMOTE_MODEL)
                    }.apply()
                }
                _state.update {
                    it.copy(
                        status = ConnectionStatus.Connected(
                            activeModel = resolvedActiveModel,
                            latencyMs = result.latencyMs,
                            verifiedAtMillis = now,
                        ),
                        isNetworkAvailable = true,
                        selectedModelId = syncedUiModel,
                        resolvedRemoteModel = cachedRemote,
                        discoveredRemoteModels = filteredRemoteModels,
                        discoveredLiveModels = result.liveAudioModels,
                        lastLatencyMs = result.latencyMs,
                        lastCheckedAtMillis = now,
                        successfulChecks = it.successfulChecks + 1,
                    )
                }
                true
            }
            is AiHealthResult.Failure -> {
                _state.update {
                    it.copy(
                        status = ConnectionStatus.DegradedOrError(result.error),
                        lastCheckedAtMillis = System.currentTimeMillis(),
                    )
                }
                false
            }
        }
    }

    suspend fun generateContent(
        prompt: String,
        systemInstruction: String? = null,
        history: List<AiConversationTurn> = emptyList(),
        maxOutputTokens: Int = 768,
    ): AiGenerationResult {
        val apiKey = runOffMainThread { keyStore.getApiKey(provider.providerId.id) }
        if (apiKey.isNullOrBlank()) {
            _state.update { it.copy(status = ConnectionStatus.NotConfigured) }
            return AiGenerationResult.Failure(AiError.MissingApiKey())
        }
        if (!_state.value.isNetworkAvailable) {
            val offlineError = AiError.NetworkUnavailable(
                "You are offline. Your saved API key is safe — reconnect and tap Retry.",
            )
            _state.update { it.copy(status = ConnectionStatus.DegradedOrError(offlineError)) }
            return AiGenerationResult.Failure(offlineError)
        }
        val stateSnapshot = _state.value
        val storedModel = stateSnapshot.selectedModelId
        var activeRequestModel = pickInitialRequestModel(stateSnapshot, storedModel)

        val effectiveSystemInstruction = enrichSystemInstruction(systemInstruction)

        suspend fun attemptModel(targetModel: String): AiGenerationResult = try {
            provider.generateContent(
                apiKey = apiKey,
                request = AiGenerationRequest(
                    prompt = prompt,
                    modelId = targetModel,
                    systemInstruction = effectiveSystemInstruction,
                    history = history,
                    maxOutputTokens = maxOutputTokens,
                ),
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            AiGenerationResult.Failure(
                AiError.NetworkUnavailable(e.message ?: "Unexpected error during Gemini request."),
            )
        }

        var result = attemptModel(activeRequestModel)

        // Automatic safe fallback on non-chat/TTS model errors (400/404) or high-demand/rate spikes (503/429)
        if (result is AiGenerationResult.Failure && shouldFallbackToAnotherModel(result.error)) {
            val triedModels = mutableSetOf(activeRequestModel)
            val supportedIds = provider.supportedModels
                .map { it.id }
                .filterNot { GeminiApiClient.isNonConversationalModel(it) }

            val primaryFallback = fallbackModelFor(activeRequestModel)
            if (primaryFallback != null && triedModels.add(primaryFallback)) {
                activeRequestModel = primaryFallback
                val fallbackResult = attemptModel(primaryFallback)
                if (fallbackResult is AiGenerationResult.Success) {
                    if (primaryFallback in supportedIds) {
                        runOffMainThread {
                            prefs.edit().putString(KEY_SELECTED_MODEL, primaryFallback).apply()
                        }
                        _state.update { it.copy(selectedModelId = primaryFallback) }
                    }
                }
                result = fallbackResult
            }

            // If still unavailable or overloaded, fall back through discovered conversational remote models
            if (result is AiGenerationResult.Failure && shouldFallbackToAnotherModel(result.error)) {
                var remoteCandidates = _state.value.discoveredRemoteModels
                    .filter { it !in triedModels && !GeminiApiClient.isNonConversationalModel(it) }
                if (remoteCandidates.isEmpty()) {
                    val discoveredHealth = runCatching {
                        provider.checkHealth(apiKey, activeRequestModel)
                    }.getOrNull()
                    if (discoveredHealth is AiHealthResult.Healthy) {
                        val safeRemoteModels = discoveredHealth.availableModels
                            .filterNot { GeminiApiClient.isNonConversationalModel(it) }
                        _state.update {
                            it.copy(
                                discoveredRemoteModels = safeRemoteModels,
                                discoveredLiveModels = discoveredHealth.liveAudioModels,
                            )
                        }
                        remoteCandidates = safeRemoteModels.filter { it !in triedModels }
                    }
                }

                for (remoteCandidate in remoteCandidates.take(3)) {
                    if (!triedModels.add(remoteCandidate)) continue
                    val remoteResult = attemptModel(remoteCandidate)
                    result = remoteResult
                    if (remoteResult is AiGenerationResult.Success) {
                        if (remoteCandidate in supportedIds) {
                            runOffMainThread {
                                prefs.edit()
                                    .putString(KEY_SELECTED_MODEL, remoteCandidate)
                                    .remove(KEY_RESOLVED_REMOTE_MODEL)
                                    .apply()
                            }
                            _state.update {
                                it.copy(selectedModelId = remoteCandidate, resolvedRemoteModel = null)
                            }
                        } else {
                            runOffMainThread {
                                prefs.edit().putString(KEY_RESOLVED_REMOTE_MODEL, remoteCandidate).apply()
                            }
                            _state.update { it.copy(resolvedRemoteModel = remoteCandidate) }
                        }
                        break
                    }
                    if (remoteResult is AiGenerationResult.Failure && !shouldFallbackToAnotherModel(remoteResult.error)) {
                        break
                    }
                }
            }

            // Last-resort pass through any remaining supported conversational models
            if (result is AiGenerationResult.Failure && shouldFallbackToAnotherModel(result.error)) {
                val remainingSupported = supportedIds.filter { it !in triedModels }.take(2)
                for (candidate in remainingSupported) {
                    if (!triedModels.add(candidate)) continue
                    val candidateResult = attemptModel(candidate)
                    result = candidateResult
                    if (candidateResult is AiGenerationResult.Success) {
                        runOffMainThread {
                            prefs.edit()
                                .putString(KEY_SELECTED_MODEL, candidate)
                                .remove(KEY_RESOLVED_REMOTE_MODEL)
                                .apply()
                        }
                        _state.update { it.copy(selectedModelId = candidate, resolvedRemoteModel = null) }
                        break
                    }
                    if (candidateResult is AiGenerationResult.Failure && !shouldFallbackToAnotherModel(candidateResult.error)) {
                        break
                    }
                }
            }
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
                        isNetworkAvailable = true,
                        lastLatencyMs = result.latencyMs,
                        lastCheckedAtMillis = now,
                    )
                }
            }
            is AiGenerationResult.Failure -> {
                val shouldUpdateConnectionStatus = when (result.error) {
                    is AiError.MissingApiKey,
                    is AiError.InvalidApiKey,
                    is AiError.QuotaExceeded -> true
                    is AiError.NetworkUnavailable -> true
                    is AiError.ParseError,
                    is AiError.ClientError -> false
                    is AiError.Timeout,
                    is AiError.RateLimited,
                    is AiError.ServerError -> _state.value.status !is ConnectionStatus.Connected
                }
                if (shouldUpdateConnectionStatus) {
                    _state.update { it.copy(status = ConnectionStatus.DegradedOrError(result.error)) }
                }
            }
        }
        return result
    }

    /**
     * Generates a chat reply with optional Gemini `functionDeclarations` tools and runs up to
     * [maxToolHops] tool execution -> `functionResponse` turns on the active model.
     */
    suspend fun generateContentWithTools(
        prompt: String,
        systemInstruction: String? = null,
        history: List<AiConversationTurn> = emptyList(),
        tools: List<Map<String, Any>>,
        maxOutputTokens: Int = 768,
        maxToolHops: Int = 4,
        onToolCall: suspend (AiFunctionCallPart) -> Map<String, Any?>,
    ): AiGenerationResult {
        if (tools.isEmpty()) {
            return generateContent(
                prompt = prompt,
                systemInstruction = systemInstruction,
                history = history,
                maxOutputTokens = maxOutputTokens,
            )
        }

        val apiKey = runOffMainThread { keyStore.getApiKey(provider.providerId.id) }
        if (apiKey.isNullOrBlank()) {
            _state.update { it.copy(status = ConnectionStatus.NotConfigured) }
            return AiGenerationResult.Failure(AiError.MissingApiKey())
        }
        if (!_state.value.isNetworkAvailable) {
            val offlineError = AiError.NetworkUnavailable(
                "You are offline. Your saved API key is safe — reconnect and tap Retry.",
            )
            _state.update { it.copy(status = ConnectionStatus.DegradedOrError(offlineError)) }
            return AiGenerationResult.Failure(offlineError)
        }

        val stateSnapshot = _state.value
        val storedModel = stateSnapshot.selectedModelId
        var activeRequestModel = pickInitialRequestModel(stateSnapshot, storedModel)

        val effectiveSystemInstruction = enrichSystemInstruction(systemInstruction)
        val conversationContents = mutableListOf<Map<String, Any?>>().apply {
            history.forEach { turn ->
                val roleName = if (turn.role == AiTurnRole.USER) "user" else "model"
                add(
                    mapOf(
                        "role" to roleName,
                        "parts" to listOf(mapOf("text" to turn.text)),
                    ),
                )
            }
            add(
                mapOf(
                    "role" to "user",
                    "parts" to listOf(mapOf("text" to prompt)),
                ),
            )
        }

        suspend fun attemptTurn(targetModel: String, contentsSnapshot: List<Map<String, Any?>>): AiToolTurnResult = try {
            provider.generateWithRawContents(
                apiKey = apiKey,
                modelId = targetModel,
                systemInstruction = effectiveSystemInstruction,
                contents = contentsSnapshot,
                tools = tools,
                maxOutputTokens = maxOutputTokens,
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            AiToolTurnResult.Failure(
                AiError.NetworkUnavailable(e.message ?: "Unexpected error during Gemini request."),
            )
        }

        var firstTurn = attemptTurn(activeRequestModel, conversationContents)
        if (firstTurn is AiToolTurnResult.Failure && shouldFallbackToAnotherModel(firstTurn.error)) {
            val tried = mutableSetOf(activeRequestModel)
            val supportedIds = provider.supportedModels
                .map { it.id }
                .filterNot { GeminiApiClient.isNonConversationalModel(it) }
            val fallbackCandidates = buildList {
                fallbackModelFor(activeRequestModel)?.let { add(it) }
                addAll(_state.value.discoveredRemoteModels.filterNot { GeminiApiClient.isNonConversationalModel(it) }.take(3))
                addAll(supportedIds)
            }.distinct().filter { it !in tried }

            for (candidate in fallbackCandidates) {
                tried.add(candidate)
                val attempt = attemptTurn(candidate, conversationContents)
                firstTurn = attempt
                if (attempt !is AiToolTurnResult.Failure || !shouldFallbackToAnotherModel(attempt.error)) {
                    activeRequestModel = candidate
                    break
                }
            }

            if (firstTurn is AiToolTurnResult.Failure && shouldFallbackToAnotherModel(firstTurn.error)) {
                val discoveredHealth = runCatching {
                    provider.checkHealth(apiKey, activeRequestModel)
                }.getOrNull()
                if (discoveredHealth is AiHealthResult.Healthy) {
                    val safeRemoteModels = discoveredHealth.availableModels
                        .filterNot { GeminiApiClient.isNonConversationalModel(it) }
                    _state.update {
                        it.copy(
                            discoveredRemoteModels = safeRemoteModels,
                            discoveredLiveModels = discoveredHealth.liveAudioModels,
                        )
                    }
                    for (remoteCandidate in safeRemoteModels.filter { it !in tried }.take(3)) {
                        tried.add(remoteCandidate)
                        val attempt = attemptTurn(remoteCandidate, conversationContents)
                        firstTurn = attempt
                        if (attempt !is AiToolTurnResult.Failure || !shouldFallbackToAnotherModel(attempt.error)) {
                            activeRequestModel = remoteCandidate
                            break
                        }
                    }
                }
            }

            if (firstTurn !is AiToolTurnResult.Failure && activeRequestModel !in supportedIds) {
                runOffMainThread {
                    prefs.edit().putString(KEY_RESOLVED_REMOTE_MODEL, activeRequestModel).apply()
                }
                _state.update { it.copy(resolvedRemoteModel = activeRequestModel) }
            }
        }

        var totalLatencyMs = 0L
        var currentTurn = firstTurn
        var hops = 0
        while (currentTurn is AiToolTurnResult.FunctionCalls && hops < maxToolHops) {
            hops++
            totalLatencyMs += currentTurn.latencyMs
            conversationContents.add(currentTurn.modelContentMap)

            val responseParts = currentTurn.calls.map { call ->
                val resultPayload = onToolCall(call)
                mapOf(
                    "functionResponse" to mapOf(
                        "name" to call.name,
                        "response" to resultPayload,
                    ),
                )
            }
            conversationContents.add(
                mapOf(
                    "role" to "user",
                    "parts" to responseParts,
                ),
            )
            currentTurn = attemptTurn(currentTurn.modelId, conversationContents)
        }

        val finalResult = when (currentTurn) {
            is AiToolTurnResult.TextResponse -> {
                val combinedLatency = (totalLatencyMs + currentTurn.latencyMs).coerceAtLeast(1L)
                AiGenerationResult.Success(
                    text = currentTurn.text,
                    modelId = currentTurn.modelId,
                    latencyMs = combinedLatency,
                )
            }
            is AiToolTurnResult.FunctionCalls -> {
                AiGenerationResult.Success(
                    text = "Done.",
                    modelId = currentTurn.modelId,
                    latencyMs = (totalLatencyMs + currentTurn.latencyMs).coerceAtLeast(1L),
                )
            }
            is AiToolTurnResult.Failure -> AiGenerationResult.Failure(currentTurn.error)
        }

        when (finalResult) {
            is AiGenerationResult.Success -> {
                val now = System.currentTimeMillis()
                _state.update {
                    it.copy(
                        status = ConnectionStatus.Connected(
                            activeModel = finalResult.modelId,
                            latencyMs = finalResult.latencyMs,
                            verifiedAtMillis = now,
                        ),
                        isNetworkAvailable = true,
                        lastLatencyMs = finalResult.latencyMs,
                        lastCheckedAtMillis = now,
                    )
                }
            }
            is AiGenerationResult.Failure -> {
                val shouldUpdateConnectionStatus = when (finalResult.error) {
                    is AiError.MissingApiKey,
                    is AiError.InvalidApiKey,
                    is AiError.QuotaExceeded,
                    is AiError.NetworkUnavailable -> true
                    is AiError.ParseError,
                    is AiError.ClientError -> false
                    is AiError.Timeout,
                    is AiError.RateLimited,
                    is AiError.ServerError -> _state.value.status !is ConnectionStatus.Connected
                }
                if (shouldUpdateConnectionStatus) {
                    _state.update { it.copy(status = ConnectionStatus.DegradedOrError(finalResult.error)) }
                }
            }
        }
        return finalResult
    }

    suspend fun synthesizeSpeech(
        text: String,
        voiceName: String = AiProvider.DEFAULT_FEMALE_TTS_VOICE,
    ): AiTtsResult {
        val apiKey = runOffMainThread { keyStore.getApiKey(provider.providerId.id) }
        if (apiKey.isNullOrBlank()) {
            return AiTtsResult.Failure(AiError.MissingApiKey())
        }
        if (!_state.value.isNetworkAvailable) {
            return AiTtsResult.Failure(AiError.NetworkUnavailable("Offline"))
        }
        return runCatching {
            provider.synthesizeSpeech(
                apiKey = apiKey,
                text = text,
                voiceName = voiceName,
                modelId = AiProvider.DEFAULT_TTS_MODEL_ID,
            )
        }.getOrElse { err ->
            AiTtsResult.Failure(AiError.NetworkUnavailable(err.message ?: "TTS synthesis failed."))
        }
    }

    fun currentApiKeyOrNull(): String? = keyStore.getApiKey(provider.providerId.id)

    fun userProfileContextNote(): String? = userProfileStore?.buildSystemContextNote()

    fun enrichSystemInstruction(systemInstruction: String?): String? {
        val profileContext = userProfileStore?.buildSystemContextNote()
        return when {
            profileContext.isNullOrBlank() -> systemInstruction
            systemInstruction.isNullOrBlank() -> profileContext
            else -> "$systemInstruction $profileContext"
        }
    }

    private fun pickInitialRequestModel(stateSnapshot: ConnectionUiState, storedModel: String): String {
        val normalizedStored = if (GeminiApiClient.isNonConversationalModel(storedModel)) {
            resolveSelectedModel(storedModel)
        } else {
            storedModel
        }
        if (stateSnapshot.discoveredRemoteModels.contains(normalizedStored)) {
            return normalizedStored
        }
        val cachedRemote = stateSnapshot.resolvedRemoteModel
            ?.takeIf { it.isNotBlank() && !GeminiApiClient.isNonConversationalModel(it) }
        return cachedRemote ?: normalizedStored
    }

    private fun resolveCachedRemoteCandidate(activeModel: String, supportedIds: List<String>): String? =
        activeModel
            .takeIf { it.isNotBlank() && it !in supportedIds && !GeminiApiClient.isNonConversationalModel(it) }

    private suspend fun <T> runOffMainThread(block: suspend () -> T): T {
        val explicit = ioDispatcher
        if (explicit != null) {
            return withContext(explicit) { block() }
        }
        val onMainThread = runCatching {
            val looper = android.os.Looper.myLooper()
            looper != null && looper == android.os.Looper.getMainLooper()
        }.getOrDefault(false)
        return if (onMainThread) {
            withContext(Dispatchers.IO) { block() }
        } else {
            block()
        }
    }

    private companion object {
        const val PREFS_NAME = "nexio_connection_prefs"
        const val KEY_SELECTED_MODEL = "selected_model_id"
        const val KEY_RESOLVED_REMOTE_MODEL = "resolved_remote_model_id"
    }
}
