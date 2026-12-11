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

data class AiFunctionCallPart(
    val id: String,
    val name: String,
    val args: Map<String, Any?> = emptyMap(),
)

sealed interface AiToolTurnResult {
    data class TextResponse(
        val text: String,
        val modelId: String,
        val latencyMs: Long,
    ) : AiToolTurnResult

    data class FunctionCalls(
        val calls: List<AiFunctionCallPart>,
        val modelContentMap: Map<String, Any?>,
        val modelId: String,
        val latencyMs: Long,
    ) : AiToolTurnResult

    data class Failure(
        val error: AiError,
    ) : AiToolTurnResult
}

sealed interface AiTtsResult {
    data class Success(
        val pcmBytes: ByteArray,
        val sampleRateHz: Int,
        val modelId: String,
    ) : AiTtsResult

    data class Failure(
        val error: AiError,
    ) : AiTtsResult
}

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

    suspend fun generateWithRawContents(
        apiKey: String,
        modelId: String,
        systemInstruction: String?,
        contents: List<Map<String, Any?>>,
        tools: List<Map<String, Any>>,
        maxOutputTokens: Int = 768,
    ): AiToolTurnResult {
        val lastUserText = contents.lastOrNull()
            ?.let { it["parts"] as? List<*> }
            ?.mapNotNull { (it as? Map<*, *>)?.get("text") as? String }
            ?.joinToString("\n")
            .orEmpty()
        return when (
            val fallback = generateContent(
                apiKey = apiKey,
                request = AiGenerationRequest(
                    prompt = lastUserText,
                    modelId = modelId,
                    systemInstruction = systemInstruction,
                    maxOutputTokens = maxOutputTokens,
                ),
            )
        ) {
            is AiGenerationResult.Success -> AiToolTurnResult.TextResponse(
                text = fallback.text,
                modelId = fallback.modelId,
                latencyMs = fallback.latencyMs,
            )
            is AiGenerationResult.Failure -> AiToolTurnResult.Failure(fallback.error)
        }
    }

    suspend fun synthesizeSpeech(
        apiKey: String,
        text: String,
        voiceName: String = DEFAULT_FEMALE_TTS_VOICE,
        modelId: String = DEFAULT_TTS_MODEL_ID,
    ): AiTtsResult = AiTtsResult.Failure(
        AiError.ClientError(404, "Cloud TTS not implemented for this provider."),
    )

    companion object {
        const val DEFAULT_TTS_MODEL_ID = "gemini-2.5-flash-preview-tts"
        const val DEFAULT_FEMALE_TTS_VOICE = "Aoede"
    }
}
