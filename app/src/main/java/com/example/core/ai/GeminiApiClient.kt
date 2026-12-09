package com.example.core.ai

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.min
import kotlin.random.Random

/**
 * Resilient Google Gemini REST client built on OkHttp with strict timeouts,
 * safe exponential backoff + jitter retries, header-based API key authentication,
 * and structured quota/rate-limit/error classification.
 */
class GeminiApiClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val maxRetryAttempts: Int = 3,
    private val baseRetryDelayMs: Long = 600L,
    private val maxRetryDelayMs: Long = 4_000L,
    httpClient: OkHttpClient? = null,
) : AiProvider {

    override val providerId: AiProviderId = AiProviderId.GEMINI

    override val supportedModels: List<AiModelOption> = listOf(
        AiModelOption(
            id = "gemini-4-hydrogen",
            displayName = "Gemini 4 Hydrogen",
            summary = "Balanced flagship intelligence & multimodal speed",
        ),
        AiModelOption(
            id = "gemini-3.8-flash",
            displayName = "Gemini 3.8 Flash",
            summary = "Fast everyday chat, live voice & low latency",
        ),
        AiModelOption(
            id = "gemini-3.5-flash-lite",
            displayName = "Gemini 3.5 Flash-Lite",
            summary = "Ultra-lightweight battery & thermal saver",
        ),
        AiModelOption(
            id = "gemini-4-neon",
            displayName = "Gemini 4 Neon",
            summary = "Deep reasoning, coding & multi-step agents",
        ),
    )

    private val moshi: Moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java),
    )

    private val client: OkHttpClient = httpClient ?: OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    override suspend fun checkHealth(apiKey: String, preferredModelId: String): AiHealthResult {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return AiHealthResult.Failure(AiError.MissingApiKey())
        }

        val normalizedPreferred = normalizeModelId(preferredModelId)
        val url = "${baseUrl.trimEnd('/')}/v1beta/models?pageSize=50"
        val request = Request.Builder()
            .url(url)
            .get()
            .header(HEADER_API_KEY, trimmedKey)
            .header("Accept", "application/json")
            .build()

        val startTime = System.currentTimeMillis()
        return when (val result = executeWithRetry(request)) {
            is HttpOutcome.Success -> {
                val latency = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)
                parseModelsHealthResponse(
                    body = result.body,
                    preferredModelId = normalizedPreferred,
                    latencyMs = latency,
                )
            }
            is HttpOutcome.Failure -> AiHealthResult.Failure(result.error)
        }
    }

    override suspend fun generateContent(
        apiKey: String,
        request: AiGenerationRequest,
    ): AiGenerationResult {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return AiGenerationResult.Failure(AiError.MissingApiKey())
        }

        val contentsList = buildList {
            request.history.forEach { turn ->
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
                    "parts" to listOf(mapOf("text" to request.prompt)),
                ),
            )
        }

        val payloadMap = buildMap<String, Any> {
            if (!request.systemInstruction.isNullOrBlank()) {
                put(
                    "systemInstruction",
                    mapOf("parts" to listOf(mapOf("text" to request.systemInstruction))),
                )
            }
            put("contents", contentsList)
            put(
                "generationConfig",
                mapOf("maxOutputTokens" to request.maxOutputTokens),
            )
        }

        val rawModel = request.modelId.trim().removePrefix("models/")
        val normalizedModelId = if (rawModel.isBlank() || isNonConversationalModel(rawModel)) {
            DEFAULT_MODEL_ID
        } else {
            rawModel
        }
        val payloadJson = mapAdapter.toJson(payloadMap)
        val url = "${baseUrl.trimEnd('/')}/v1beta/models/$normalizedModelId:generateContent"
        val httpRequest = Request.Builder()
            .url(url)
            .post(payloadJson.toRequestBody(JSON_MEDIA_TYPE))
            .header(HEADER_API_KEY, trimmedKey)
            .header("Accept", "application/json")
            .build()

        val startTime = System.currentTimeMillis()
        return when (val result = executeWithRetry(httpRequest)) {
            is HttpOutcome.Success -> {
                val latency = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)
                parseGenerateResponse(result.body, normalizedModelId, latency)
            }
            is HttpOutcome.Failure -> AiGenerationResult.Failure(result.error)
        }
    }

    private suspend fun executeWithRetry(request: Request): HttpOutcome {
        var lastError: AiError? = null

        for (attempt in 1..maxRetryAttempts) {
            val outcome = executeSingle(request)
            if (outcome is HttpOutcome.Success) {
                return outcome
            }

            val error = (outcome as HttpOutcome.Failure).error
            lastError = error
            if (!error.retryable || attempt == maxRetryAttempts) {
                return HttpOutcome.Failure(error)
            }

            val retryAfterMs = (error as? AiError.RateLimited)?.retryAfterSeconds?.let { it * 1_000L }
            val backoffMs = computeBackoffDelay(attempt, retryAfterMs)
            delay(backoffMs)
        }

        return HttpOutcome.Failure(
            lastError ?: AiError.NetworkUnavailable("Request failed after $maxRetryAttempts attempts."),
        )
    }

    private suspend fun executeSingle(request: Request): HttpOutcome =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }

            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    val error = when (e) {
                        is SocketTimeoutException -> AiError.Timeout(
                            "Gemini request timed out. Check connection stability and try again.",
                        )
                        is UnknownHostException -> AiError.NetworkUnavailable(
                            "Unable to reach Gemini servers. Check internet connectivity.",
                        )
                        else -> AiError.NetworkUnavailable(
                            e.message ?: "Network error while contacting Gemini.",
                        )
                    }
                    continuation.resume(HttpOutcome.Failure(error))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        if (!continuation.isActive) return
                        val bodyText = res.body?.string().orEmpty()
                        if (res.isSuccessful) {
                            continuation.resume(HttpOutcome.Success(bodyText))
                        } else {
                            val retryAfter = res.header("Retry-After")?.toIntOrNull()
                            val error = classifyHttpError(res.code, bodyText, retryAfter)
                            continuation.resume(HttpOutcome.Failure(error))
                        }
                    }
                }
            })
        }

    @Suppress("UNCHECKED_CAST")
    private fun parseModelsHealthResponse(
        body: String,
        preferredModelId: String,
        latencyMs: Long,
    ): AiHealthResult {
        return try {
            val root = mapAdapter.fromJson(body) ?: emptyMap()
            val modelsList = root["models"] as? List<Map<String, Any?>> ?: emptyList()
            val bidiDiscovered = mutableListOf<String>()
            val discovered = modelsList.mapNotNull { item ->
                val rawName = item["name"] as? String ?: return@mapNotNull null
                if (!rawName.startsWith("models/")) return@mapNotNull null
                val shortName = rawName.removePrefix("models/").trim()
                if (!shortName.contains("gemini", ignoreCase = true)) return@mapNotNull null

                val methods = item["supportedGenerationMethods"] as? List<*>
                if (methods?.any { it == "bidiGenerateContent" } == true &&
                    !shortName.contains("tts", ignoreCase = true) &&
                    !shortName.contains("embedding", ignoreCase = true)
                ) {
                    bidiDiscovered.add(shortName)
                }
                val supportsGenerate = methods == null || methods.any { it == "generateContent" }
                if (supportsGenerate && !isNonConversationalModel(shortName)) shortName else null
            }
            val prioritizedLiveModels = bidiDiscovered.sortedWith(
                compareByDescending<String> { it.contains("native-audio", ignoreCase = true) }
                    .thenByDescending { it.contains("latest", ignoreCase = true) || it.contains("3.", ignoreCase = true) || it.contains("2.5", ignoreCase = true) }
                    .thenByDescending { it.contains("live", ignoreCase = true) }
                    .thenBy { it.contains("exp", ignoreCase = true) },
            )
            val preferredSupportedIds = supportedModels.map { it.id }
            val prioritizedDiscovered = discovered.sortedWith(
                compareByDescending<String> { preferredSupportedIds.contains(it) }
                    .thenByDescending { it.contains("flash", ignoreCase = true) && !it.contains("lite", ignoreCase = true) }
                    .thenByDescending { it.contains("flash", ignoreCase = true) }
                    .thenBy { it.contains("preview", ignoreCase = true) || it.contains("exp", ignoreCase = true) },
            )
            val resolvedModel = when {
                prioritizedDiscovered.contains(preferredModelId) -> preferredModelId
                prioritizedDiscovered.isNotEmpty() ->
                    preferredSupportedIds.firstOrNull { prioritizedDiscovered.contains(it) }
                        ?: prioritizedDiscovered.first()
                preferredSupportedIds.contains(preferredModelId) -> preferredModelId
                else -> DEFAULT_MODEL_ID
            }
            AiHealthResult.Healthy(
                providerId = providerId,
                activeModel = resolvedModel,
                availableModels = prioritizedDiscovered,
                latencyMs = latencyMs,
                liveAudioModels = prioritizedLiveModels,
            )
        } catch (e: Exception) {
            AiHealthResult.Failure(
                AiError.ParseError("Unexpected health check response format: ${e.message ?: "invalid JSON"}"),
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseGenerateResponse(
        body: String,
        modelId: String,
        latencyMs: Long,
    ): AiGenerationResult {
        return try {
            val root = mapAdapter.fromJson(body) ?: emptyMap()
            val candidates = root["candidates"] as? List<Map<String, Any?>> ?: emptyList()
            val firstCandidate = candidates.firstOrNull()
            val finishReason = firstCandidate?.get("finishReason") as? String
            val content = firstCandidate?.get("content") as? Map<String, Any?>
            val parts = content?.get("parts") as? List<Map<String, Any?>> ?: emptyList()
            val text = parts.mapNotNull { it["text"] as? String }.joinToString(separator = "").trim()

            if (text.isEmpty()) {
                val reasonMessage = when (finishReason) {
                    "SAFETY", "RECITATION", "PROHIBITED_CONTENT", "BLOCKLIST" ->
                        "Response filtered by Gemini ($finishReason). Try rephrasing your prompt."
                    else -> "Gemini returned an empty response payload."
                }
                AiGenerationResult.Failure(AiError.ParseError(reasonMessage))
            } else {
                AiGenerationResult.Success(text = text, modelId = modelId, latencyMs = latencyMs)
            }
        } catch (e: Exception) {
            AiGenerationResult.Failure(
                AiError.ParseError("Failed to parse Gemini response: ${e.message ?: "invalid JSON"}"),
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun classifyHttpError(
        statusCode: Int,
        body: String,
        retryAfterSeconds: Int?,
    ): AiError {
        val parsed = runCatching {
            val root = mapAdapter.fromJson(body)
            val errObj = root?.get("error") as? Map<String, Any?>
            Pair(errObj?.get("status") as? String ?: "", errObj?.get("message") as? String ?: "")
        }.getOrNull()

        val statusText = parsed?.first.orEmpty()
        val apiMessage = parsed?.second.orEmpty()

        return when {
            statusCode == 400 && apiMessage.contains("API key", ignoreCase = true) ->
                AiError.InvalidApiKey("Gemini rejected this API key. Verify the key from Google AI Studio.")
            statusCode == 401 || statusCode == 403 || statusText == "UNAUTHENTICATED" || statusText == "PERMISSION_DENIED" ->
                AiError.InvalidApiKey(
                    apiMessage.ifBlank { "Invalid or unauthorized Gemini API key (HTTP $statusCode)." },
                )
            statusCode == 429 && (apiMessage.contains("quota", ignoreCase = true) || statusText == "RESOURCE_EXHAUSTED") ->
                AiError.QuotaExceeded(
                    apiMessage.ifBlank { "Gemini API quota exceeded for this key. Check your billing/quota in Google AI Studio." },
                )
            statusCode == 429 ->
                AiError.RateLimited(
                    message = apiMessage.ifBlank { "Rate limit reached (HTTP 429). Retrying safely..." },
                    retryAfterSeconds = retryAfterSeconds,
                )
            statusCode in 500..599 ->
                AiError.ServerError(
                    statusCode = statusCode,
                    message = apiMessage.ifBlank { "Gemini service temporarily unavailable (HTTP $statusCode)." },
                )
            statusCode == 404 || statusText == "NOT_FOUND" ->
                AiError.ClientError(
                    statusCode = statusCode,
                    message = apiMessage.ifBlank { "Selected Gemini model is unavailable or retired (HTTP $statusCode)." },
                )
            else ->
                AiError.ClientError(
                    statusCode = statusCode,
                    message = apiMessage.ifBlank { "Gemini request failed (HTTP $statusCode)." },
                )
        }
    }

    private fun computeBackoffDelay(attempt: Int, retryAfterMs: Long?): Long {
        if (retryAfterMs != null && retryAfterMs > 0L) {
            return min(retryAfterMs, maxRetryDelayMs)
        }
        val exponential = baseRetryDelayMs * (1L shl (attempt - 1))
        val jitter = Random.nextLong(0L, 250L)
        return min(exponential + jitter, maxRetryDelayMs)
    }

    private sealed interface HttpOutcome {
        data class Success(val body: String) : HttpOutcome
        data class Failure(val error: AiError) : HttpOutcome
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com"
        const val DEFAULT_MODEL_ID = "gemini-4-hydrogen"
        private const val HEADER_API_KEY = "x-goog-api-key"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val CURRENT_SUPPORTED_IDS = listOf(
            "gemini-4-hydrogen",
            "gemini-3.8-flash",
            "gemini-3.5-flash-lite",
            "gemini-4-neon",
        )

        /**
         * Returns true for specialized non-chat / TTS / audio-only / media / utility models
         * (such as `gemini-2.5-flash-preview-tts`, `native-audio`, `embedding`, `imagen`, `veo`)
         * that must never be used for standard multiturn text or multimodal chat.
         */
        fun isNonConversationalModel(modelId: String?): Boolean {
            val lower = modelId?.trim()?.removePrefix("models/")?.lowercase().orEmpty()
            if (lower.isEmpty()) return true
            return lower.contains("tts") ||
                lower.contains("audio") ||
                lower.contains("speech") ||
                lower.contains("live") ||
                lower.contains("embedding") ||
                lower.contains("aqa") ||
                lower.contains("imagen") ||
                lower.contains("veo") ||
                lower.contains("robotics") ||
                lower.contains("computer-use") ||
                lower.contains("dialog")
        }

        /**
         * Normalizes model strings (stripping `models/` prefix, rejecting TTS/audio models,
         * and upgrading legacy 1.x / 2.x IDs) to a supported current conversational Gemini model ID.
         */
        fun normalizeModelId(rawModelId: String?): String {
            val cleaned = rawModelId?.trim()?.removePrefix("models/").orEmpty()
            if (cleaned.isEmpty()) return DEFAULT_MODEL_ID
            if (cleaned in CURRENT_SUPPORTED_IDS) return cleaned
            if (isNonConversationalModel(cleaned)) return DEFAULT_MODEL_ID

            val lower = cleaned.lowercase()
            return when {
                lower.startsWith("gemini-2.") || lower.startsWith("gemini-1.") || lower == "gemini-pro" ->
                    DEFAULT_MODEL_ID
                lower.contains("lite") -> "gemini-3.5-flash-lite"
                lower.contains("neon") || lower.contains("pro") -> "gemini-4-neon"
                lower.contains("flash") -> "gemini-3.8-flash"
                else -> DEFAULT_MODEL_ID
            }
        }
    }
}
