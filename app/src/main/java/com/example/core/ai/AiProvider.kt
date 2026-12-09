package com.example.core.ai

enum class AiProviderId(val id: String, val displayName: String) {
    GEMINI(id = "gemini", displayName = "Google Gemini"),
}

data class AiModelOption(
    val id: String,
    val displayName: String,
    val summary: String,
)

enum class AiTurnRole {
    USER,
    MODEL,
}

data class AiConversationTurn(
    val role: AiTurnRole,
    val text: String,
)

data class AiGenerationRequest(
    val prompt: String,
    val modelId: String,
    val systemInstruction: String? = null,
    val history: List<AiConversationTurn> = emptyList(),
    val maxOutputTokens: Int = 768,
)

sealed class AiError(
    open val message: String,
    open val retryable: Boolean,
) {
    data class MissingApiKey(
        override val message: String = "No API key configured. Paste your personal Gemini API key to connect.",
    ) : AiError(message, retryable = false)

    data class InvalidApiKey(
        override val message: String,
    ) : AiError(message, retryable = false)

    data class QuotaExceeded(
        override val message: String,
    ) : AiError(message, retryable = false)

    data class RateLimited(
        override val message: String,
        val retryAfterSeconds: Int? = null,
    ) : AiError(message, retryable = true)

    data class Timeout(
        override val message: String,
    ) : AiError(message, retryable = true)

    data class NetworkUnavailable(
        override val message: String,
    ) : AiError(message, retryable = true)

    data class ServerError(
        val statusCode: Int,
        override val message: String,
    ) : AiError(message, retryable = true)

    data class ClientError(
        val statusCode: Int,
        override val message: String,
    ) : AiError(message, retryable = false)

    data class ParseError(
        override val message: String,
    ) : AiError(message, retryable = false)
}

sealed interface AiHealthResult {
    data class Healthy(
        val providerId: AiProviderId,
        val activeModel: String,
        val availableModels: List<String>,
        val latencyMs: Long,
        val liveAudioModels: List<String> = emptyList(),
    ) : AiHealthResult

    data class Failure(
        val error: AiError,
    ) : AiHealthResult
}

sealed interface AiGenerationResult {
    data class Success(
        val text: String,
        val modelId: String,
        val latencyMs: Long,
    ) : AiGenerationResult

    data class Failure(
        val error: AiError,
    ) : AiGenerationResult
}

/**
 * Clean provider abstraction so future AI providers (e.g., OpenAI, Anthropic, Local)
 * can be plugged into [ConnectionManager] without modifying UI or connection orchestration.
 */
interface AiProvider {
    val providerId: AiProviderId
    val supportedModels: List<AiModelOption>

    suspend fun checkHealth(apiKey: String, preferredModelId: String): AiHealthResult
    suspend fun generateContent(apiKey: String, request: AiGenerationRequest): AiGenerationResult
}
