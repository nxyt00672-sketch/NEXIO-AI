package com.example.modules.voice

import com.example.modules.automation.NexioPhoneToolCatalog
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class LiveFunctionCall(
    val id: String,
    val name: String,
    val args: Map<String, Any?> = emptyMap(),
)

data class LiveToolResponse(
    val id: String,
    val name: String,
    val response: Map<String, Any?>,
)

sealed interface LiveServerEvent {
    data class SetupComplete(val modelId: String) : LiveServerEvent
    data class AudioChunk(val pcmBytes: ByteArray, val sampleRateHz: Int = 24_000) : LiveServerEvent
    data class InputTranscript(val text: String) : LiveServerEvent
    data class OutputTranscript(val text: String) : LiveServerEvent
    data class SessionResumptionUpdate(val handle: String, val resumable: Boolean) : LiveServerEvent
    data class ToolCall(val calls: List<LiveFunctionCall>) : LiveServerEvent
    data class ToolCallCancellation(val ids: List<String>) : LiveServerEvent
    data object Interrupted : LiveServerEvent
    data object TurnComplete : LiveServerEvent
    data class Error(
        val message: String,
        val modelUnavailable: Boolean = false,
        val retryable: Boolean = true,
        val isQuotaOrRateLimit: Boolean = false,
    ) : LiveServerEvent
    data class Closed(val reason: String, val wasClean: Boolean) : LiveServerEvent
}

interface LiveAudioTransport {
    val events: SharedFlow<LiveServerEvent>
    val isConnected: Boolean
    val activeModelId: String?

    suspend fun connect(
        apiKey: String,
        candidateModels: List<String>,
        systemInstruction: String,
        voiceName: String = DEFAULT_WARM_FEMALE_VOICE,
    ): Result<String>

    suspend fun connect(
        apiKey: String,
        candidateModels: List<String>,
        systemInstruction: String,
        voiceName: String = DEFAULT_WARM_FEMALE_VOICE,
        resumptionHandle: String? = null,
        tools: List<Map<String, Any>> = NexioPhoneToolCatalog.GEMINI_TOOLS_WRAPPER,
    ): Result<String> = connect(
        apiKey = apiKey,
        candidateModels = candidateModels,
        systemInstruction = systemInstruction,
        voiceName = voiceName,
    )

    fun sendAudioChunk(pcm16kMonoBytes: ByteArray): Boolean
    fun sendTextTurn(text: String): Boolean
    fun sendVideoFrame(jpegBytes: ByteArray): Boolean = false
    fun sendToolResponse(responses: List<LiveToolResponse>): Boolean = false
    fun disconnect()

    companion object {
        const val DEFAULT_WARM_FEMALE_VOICE = "Aoede"
        val FEMALE_PREBUILT_VOICES = listOf("Aoede", "Kore", "Leda", "Zephyr")
        val DEFAULT_NATIVE_AUDIO_MODELS = listOf(
            "gemini-2.5-flash-native-audio-preview-09-2025",
            "gemini-2.5-flash-native-audio-latest",
            "gemini-3.1-flash-live-preview",
            "gemini-2.5-flash-preview-native-audio-dialog",
            "gemini-live-2.5-flash-preview",
        )
    }
}

/**
 * Gemini Multimodal Live API (`BidiGenerateContent`) real-time native-audio & multimodal WebSocket client.
 *
 * - Streams 16 kHz mono PCM mic/system-audio and optional Screen Look JPEG frames via `realtimeInput`.
 * - Enables automatic VAD, context window compression, session resumption handles,
 *   input/output audio transcription, and phone-action `functionDeclarations`.
 * - Emits streamed 24 kHz native-audio PCM chunks immediately on arrival (<1s response start).
 * - Forwards server `interrupted` barge-in events so playback flushes instantly.
 * - Handles HTTP 429 / quota and model-unavailable fallbacks gracefully without logging the API key.
 */
class GeminiLiveAudioClient(
    private val wsEndpointUrl: String = DEFAULT_WS_ENDPOINT,
    httpClient: OkHttpClient? = null,
) : LiveAudioTransport {

    private val client: OkHttpClient = httpClient ?: OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val moshi: Moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java),
    )

    private val _events = MutableSharedFlow<LiveServerEvent>(extraBufferCapacity = 160)
    override val events: SharedFlow<LiveServerEvent> = _events.asSharedFlow()

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var activeModel: String? = null

    private val connectedFlag = AtomicBoolean(false)

    override val isConnected: Boolean
        get() = connectedFlag.get() && webSocket != null

    override val activeModelId: String?
        get() = activeModel

    override suspend fun connect(
        apiKey: String,
        candidateModels: List<String>,
        systemInstruction: String,
        voiceName: String,
    ): Result<String> = connect(
        apiKey = apiKey,
        candidateModels = candidateModels,
        systemInstruction = systemInstruction,
        voiceName = voiceName,
        resumptionHandle = null,
        tools = NexioPhoneToolCatalog.GEMINI_TOOLS_WRAPPER,
    )

    override suspend fun connect(
        apiKey: String,
        candidateModels: List<String>,
        systemInstruction: String,
        voiceName: String,
        resumptionHandle: String?,
        tools: List<Map<String, Any>>,
    ): Result<String> {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return Result.failure(IllegalArgumentException("No Gemini API key configured."))
        }

        val orderedModels = (candidateModels + LiveAudioTransport.DEFAULT_NATIVE_AUDIO_MODELS)
            .map { it.trim().removePrefix("models/") }
            .filter { it.isNotBlank() }
            .distinct()

        var lastError: Throwable = IllegalStateException("Unable to connect to Gemini Live Audio.")
        for (modelId in orderedModels) {
            val attemptResult = connectSingleModel(
                apiKey = trimmedKey,
                modelId = modelId,
                systemInstruction = systemInstruction,
                voiceName = voiceName,
                resumptionHandle = resumptionHandle,
                tools = tools,
            )
            if (attemptResult.isSuccess) {
                return attemptResult
            }
            val err = attemptResult.exceptionOrNull()
            if (err != null) {
                lastError = err
            }
            val shouldTryNext = err is ModelUnavailableException
            if (!shouldTryNext) {
                return Result.failure(lastError)
            }
        }
        return Result.failure(lastError)
    }

    private suspend fun connectSingleModel(
        apiKey: String,
        modelId: String,
        systemInstruction: String,
        voiceName: String,
        resumptionHandle: String?,
        tools: List<Map<String, Any>>,
    ): Result<String> {
        disconnectInternal(emitClosed = false)
        val setupLatch = CompletableDeferred<Result<String>>()

        val request = Request.Builder()
            .url(wsEndpointUrl)
            .header(HEADER_API_KEY, apiKey)
            .build()

        val ws = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val setupPayload = buildSetupJson(
                        modelId = modelId,
                        systemInstruction = systemInstruction,
                        voiceName = voiceName,
                        resumptionHandle = resumptionHandle,
                        tools = tools,
                    )
                    if (!webSocket.send(setupPayload)) {
                        setupLatch.complete(Result.failure(IllegalStateException("Failed to send Live setup frame.")))
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleIncomingJson(text, modelId, setupLatch)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    handleIncomingJson(bytes.utf8(), modelId, setupLatch)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    connectedFlag.set(false)
                    if (!setupLatch.isCompleted) {
                        val ex = mapCloseToException(code, reason, modelId)
                        setupLatch.complete(Result.failure(ex))
                    } else {
                        val msg = classifyCloseReason(code, reason, modelId)
                        val isQuota = isQuotaOrRateLimitMessage(reason)
                        if (code != 1000) {
                            _events.tryEmit(
                                LiveServerEvent.Error(
                                    message = msg,
                                    modelUnavailable = isModelUnavailableClose(code, reason),
                                    retryable = !isUnauthorizedReason(code, reason) && !isQuota,
                                    isQuotaOrRateLimit = isQuota,
                                ),
                            )
                        }
                        _events.tryEmit(LiveServerEvent.Closed(msg, wasClean = code == 1000))
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    connectedFlag.set(false)
                    if (!setupLatch.isCompleted) {
                        val ex = mapCloseToException(code, reason, modelId)
                        setupLatch.complete(Result.failure(ex))
                    } else if (code != 1000) {
                        _events.tryEmit(LiveServerEvent.Closed(reason.ifBlank { "Live closed ($code)" }, wasClean = false))
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    connectedFlag.set(false)
                    val httpCode = response?.code
                    val rawMsg = t.message.orEmpty()
                    val isQuotaOrRate = httpCode == 429 || isQuotaOrRateLimitMessage(rawMsg)
                    val isAuth = httpCode == 401 || httpCode == 403
                    val msg = when {
                        isAuth -> "Invalid or unauthorized Gemini API key."
                        httpCode == 429 || isQuotaOrRate ->
                            "Gemini rate limit or quota reached (HTTP 429). Pausing Live safely — try again shortly."
                        httpCode == 404 -> "Live audio model '$modelId' unavailable."
                        else -> rawMsg.ifBlank { "Live WebSocket connection error." }
                    }
                    if (!setupLatch.isCompleted) {
                        val ex = when {
                            isQuotaOrRate -> QuotaOrRateLimitException(msg)
                            isAuth -> UnauthorizedKeyException(msg)
                            httpCode == 404 || msg.contains("model", ignoreCase = true) -> ModelUnavailableException(msg)
                            else -> IllegalStateException(msg)
                        }
                        setupLatch.complete(Result.failure(ex))
                    } else {
                        _events.tryEmit(
                            LiveServerEvent.Error(
                                message = msg,
                                retryable = !isAuth,
                                isQuotaOrRateLimit = isQuotaOrRate,
                            ),
                        )
                    }
                }
            },
        )
        webSocket = ws

        val outcome = withTimeoutOrNull(SETUP_TIMEOUT_MS) {
            setupLatch.await()
        } ?: run {
            disconnectInternal(emitClosed = false)
            Result.failure(IllegalStateException("Live setup timed out. Check internet connection and retry."))
        }

        if (outcome.isSuccess) {
            activeModel = modelId
            connectedFlag.set(true)
        } else {
            disconnectInternal(emitClosed = false)
        }
        return outcome
    }

    @Suppress("UNCHECKED_CAST")
    internal fun handleIncomingJson(
        rawJson: String,
        modelId: String = activeModel.orEmpty(),
        setupLatch: CompletableDeferred<Result<String>>? = null,
    ) {
        val root = runCatching { mapAdapter.fromJson(rawJson) }.getOrNull() ?: return

        if (root.containsKey("setupComplete")) {
            connectedFlag.set(true)
            activeModel = modelId
            if (setupLatch != null && !setupLatch.isCompleted) {
                setupLatch.complete(Result.success(modelId))
            }
            _events.tryEmit(LiveServerEvent.SetupComplete(modelId))
            return
        }

        val errObj = root["error"] as? Map<String, Any?>
        if (errObj != null) {
            val statusStr = (errObj["status"] as? String).orEmpty()
            val rawMsg = (errObj["message"] as? String).orEmpty().ifBlank { "Gemini Live error." }
            val isQuota = statusStr == "RESOURCE_EXHAUSTED" || isQuotaOrRateLimitMessage(rawMsg)
            val isAuth = statusStr == "UNAUTHENTICATED" || statusStr == "PERMISSION_DENIED"
            val modelMissing = isModelUnavailableClose(0, rawMsg)
            val displayMsg = if (isQuota) {
                "Gemini Live quota or rate limit reached. Try again in a moment."
            } else {
                rawMsg
            }
            if (setupLatch != null && !setupLatch.isCompleted) {
                val ex = when {
                    modelMissing -> ModelUnavailableException(displayMsg)
                    isQuota -> QuotaOrRateLimitException(displayMsg)
                    isAuth -> UnauthorizedKeyException(displayMsg)
                    else -> IllegalStateException(displayMsg)
                }
                setupLatch.complete(Result.failure(ex))
            } else {
                _events.tryEmit(
                    LiveServerEvent.Error(
                        message = displayMsg,
                        modelUnavailable = modelMissing,
                        retryable = !isAuth && !isQuota,
                        isQuotaOrRateLimit = isQuota,
                    ),
                )
            }
            return
        }

        val resumptionObj = root["sessionResumptionUpdate"] as? Map<String, Any?>
        if (resumptionObj != null) {
            val newHandle = (resumptionObj["newHandle"] as? String).orEmpty().trim()
            val resumable = (resumptionObj["resumable"] as? Boolean) ?: newHandle.isNotEmpty()
            if (newHandle.isNotEmpty()) {
                _events.tryEmit(LiveServerEvent.SessionResumptionUpdate(newHandle, resumable))
            }
        }

        val toolCallObj = root["toolCall"] as? Map<String, Any?>
        if (toolCallObj != null) {
            val rawCalls = (toolCallObj["functionCalls"] as? List<*>)
                ?.mapNotNull { it as? Map<*, *> }
                ?: emptyList()
            val parsedCalls = rawCalls.mapNotNull { callMap ->
                val name = (callMap["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                val id = (callMap["id"] as? String)?.trim().orEmpty().ifBlank { name }
                val rawArgs = callMap["args"] as? Map<*, *>
                val args = rawArgs?.entries
                    ?.mapNotNull { (k, v) -> (k as? String)?.let { it to v } }
                    ?.toMap()
                    .orEmpty()
                LiveFunctionCall(id = id, name = name, args = args)
            }
            if (parsedCalls.isNotEmpty()) {
                _events.tryEmit(LiveServerEvent.ToolCall(parsedCalls))
            }
        }

        val toolCancelObj = root["toolCallCancellation"] as? Map<String, Any?>
        if (toolCancelObj != null) {
            val rawIds = toolCancelObj["ids"] as? List<*> ?: emptyList<Any?>()
            val ids = rawIds.mapNotNull { it as? String }
            if (ids.isNotEmpty()) {
                _events.tryEmit(LiveServerEvent.ToolCallCancellation(ids))
            }
        }

        val serverContent = root["serverContent"] as? Map<String, Any?> ?: return

        if (serverContent["interrupted"] == true) {
            _events.tryEmit(LiveServerEvent.Interrupted)
        }

        val inputTranscription = serverContent["inputTranscription"] as? Map<String, Any?>
        val inputText = (inputTranscription?.get("text") as? String)?.trim()
        if (!inputText.isNullOrBlank()) {
            _events.tryEmit(LiveServerEvent.InputTranscript(inputText))
        }

        val outputTranscription = serverContent["outputTranscription"] as? Map<String, Any?>
        val outputText = (outputTranscription?.get("text") as? String)?.trim()
        if (!outputText.isNullOrBlank()) {
            _events.tryEmit(LiveServerEvent.OutputTranscript(outputText))
        }

        val modelTurn = serverContent["modelTurn"] as? Map<String, Any?>
        val parts = (modelTurn?.get("parts") as? List<*>)?.mapNotNull { it as? Map<*, *> }
        parts?.forEach { part ->
            val inlineData = part["inlineData"] as? Map<String, Any?>
            val mimeType = (inlineData?.get("mimeType") as? String).orEmpty()
            val b64Data = inlineData?.get("data") as? String
            if (!b64Data.isNullOrBlank() && mimeType.startsWith("audio/", ignoreCase = true)) {
                val pcmBytes = decodeBase64(b64Data)
                if (pcmBytes != null && pcmBytes.isNotEmpty()) {
                    val sampleRate = parseSampleRate(mimeType)
                    _events.tryEmit(LiveServerEvent.AudioChunk(pcmBytes, sampleRate))
                }
            } else {
                val textPart = (part["text"] as? String)?.trim()
                if (!textPart.isNullOrBlank() && outputText.isNullOrBlank()) {
                    _events.tryEmit(LiveServerEvent.OutputTranscript(textPart))
                }
            }
        }

        if (serverContent["turnComplete"] == true || serverContent["generationComplete"] == true) {
            _events.tryEmit(LiveServerEvent.TurnComplete)
        }
    }

    override fun sendAudioChunk(pcm16kMonoBytes: ByteArray): Boolean {
        val ws = webSocket ?: return false
        if (!connectedFlag.get() || pcm16kMonoBytes.isEmpty()) return false
        val b64 = encodeBase64(pcm16kMonoBytes)
        val payload = mapAdapter.toJson(
            mapOf(
                "realtimeInput" to mapOf(
                    "mediaChunks" to listOf(
                        mapOf(
                            "mimeType" to "audio/pcm;rate=16000",
                            "data" to b64,
                        ),
                    ),
                ),
            ),
        )
        return runCatching { ws.send(payload) }.getOrDefault(false)
    }

    override fun sendVideoFrame(jpegBytes: ByteArray): Boolean {
        val ws = webSocket ?: return false
        if (!connectedFlag.get() || jpegBytes.isEmpty()) return false
        val b64 = encodeBase64(jpegBytes)
        val payload = mapAdapter.toJson(
            mapOf(
                "realtimeInput" to mapOf(
                    "mediaChunks" to listOf(
                        mapOf(
                            "mimeType" to "image/jpeg",
                            "data" to b64,
                        ),
                    ),
                ),
            ),
        )
        return runCatching { ws.send(payload) }.getOrDefault(false)
    }

    override fun sendToolResponse(responses: List<LiveToolResponse>): Boolean {
        val ws = webSocket ?: return false
        if (!connectedFlag.get() || responses.isEmpty()) return false
        val payload = buildToolResponseJson(responses)
        return runCatching { ws.send(payload) }.getOrDefault(false)
    }

    override fun sendTextTurn(text: String): Boolean {
        val ws = webSocket ?: return false
        val cleaned = text.trim()
        if (!connectedFlag.get() || cleaned.isEmpty()) return false
        val payload = mapAdapter.toJson(
            mapOf(
                "clientContent" to mapOf(
                    "turns" to listOf(
                        mapOf(
                            "role" to "user",
                            "parts" to listOf(mapOf("text" to cleaned)),
                        ),
                    ),
                    "turnComplete" to true,
                ),
            ),
        )
        return runCatching { ws.send(payload) }.getOrDefault(false)
    }

    override fun disconnect() {
        disconnectInternal(emitClosed = false)
    }

    private fun disconnectInternal(emitClosed: Boolean) {
        connectedFlag.set(false)
        activeModel = null
        val ws = webSocket
        webSocket = null
        runCatching { ws?.close(1000, "Client stopped Live session") }
        if (emitClosed) {
            _events.tryEmit(LiveServerEvent.Closed("Live session stopped", wasClean = true))
        }
    }

    internal fun buildToolResponseJson(responses: List<LiveToolResponse>): String =
        mapAdapter.toJson(
            mapOf(
                "toolResponse" to mapOf(
                    "functionResponses" to responses.map { resp ->
                        mapOf(
                            "id" to resp.id,
                            "name" to resp.name,
                            "response" to resp.response,
                        )
                    },
                ),
            ),
        )

    internal fun buildSetupJson(
        modelId: String,
        systemInstruction: String,
        voiceName: String,
        resumptionHandle: String? = null,
        tools: List<Map<String, Any>> = NexioPhoneToolCatalog.GEMINI_TOOLS_WRAPPER,
    ): String {
        val fullModel = if (modelId.startsWith("models/")) modelId else "models/$modelId"
        val cleanVoice = voiceName.trim().ifBlank { LiveAudioTransport.DEFAULT_WARM_FEMALE_VOICE }
        val setup = buildMap<String, Any> {
            put("model", fullModel)
            put(
                "generationConfig",
                mapOf(
                    "responseModalities" to listOf("AUDIO"),
                    "speechConfig" to mapOf(
                        "voiceConfig" to mapOf(
                            "prebuiltVoiceConfig" to mapOf("voiceName" to cleanVoice),
                        ),
                    ),
                ),
            )
            put("inputAudioTranscription", emptyMap<String, Any>())
            put("outputAudioTranscription", emptyMap<String, Any>())
            put(
                "realtimeInputConfig",
                mapOf(
                    "automaticActivityDetection" to mapOf("disabled" to false),
                ),
            )
            put(
                "contextWindowCompression",
                mapOf("slidingWindow" to emptyMap<String, Any>()),
            )
            val cleanHandle = resumptionHandle?.trim().orEmpty()
            put(
                "sessionResumption",
                if (cleanHandle.isNotEmpty()) {
                    mapOf("handle" to cleanHandle)
                } else {
                    emptyMap<String, Any>()
                },
            )
            if (tools.isNotEmpty()) {
                put("tools", tools)
            }
            if (systemInstruction.isNotBlank()) {
                put(
                    "systemInstruction",
                    mapOf("parts" to listOf(mapOf("text" to systemInstruction))),
                )
            }
        }
        return mapAdapter.toJson(mapOf("setup" to setup))
    }

    private fun mapCloseToException(code: Int, reason: String, modelId: String): Throwable {
        val msg = classifyCloseReason(code, reason, modelId)
        return when {
            isModelUnavailableClose(code, reason) -> ModelUnavailableException(msg)
            isQuotaOrRateLimitMessage(reason) -> QuotaOrRateLimitException(msg)
            isUnauthorizedReason(code, reason) -> UnauthorizedKeyException(msg)
            else -> IllegalStateException(msg)
        }
    }

    private fun isModelUnavailableClose(code: Int, reason: String): Boolean {
        if (code == 1008 && (reason.contains("model", ignoreCase = true) || reason.contains("not found", ignoreCase = true) || reason.contains("supported", ignoreCase = true))) {
            return true
        }
        return reason.contains("not found", ignoreCase = true) ||
            reason.contains("not supported for bidi", ignoreCase = true) ||
            reason.contains("is not supported", ignoreCase = true)
    }

    private fun isUnauthorizedReason(code: Int, reason: String): Boolean =
        reason.contains("API key", ignoreCase = true) ||
            (code == 1008 && reason.contains("key", ignoreCase = true))

    private fun isQuotaOrRateLimitMessage(reason: String): Boolean =
        reason.contains("429", ignoreCase = true) ||
            reason.contains("quota", ignoreCase = true) ||
            reason.contains("rate limit", ignoreCase = true) ||
            reason.contains("resource_exhausted", ignoreCase = true) ||
            reason.contains("too many requests", ignoreCase = true)

    private fun classifyCloseReason(code: Int, reason: String, modelId: String): String = when {
        isUnauthorizedReason(code, reason) ->
            "Invalid or unauthorized Gemini API key."
        isQuotaOrRateLimitMessage(reason) ->
            "Gemini Live rate limit or quota reached. Please wait a moment and retry."
        isModelUnavailableClose(code, reason) ->
            "Native-audio model '$modelId' unavailable (${reason.ifBlank { "code $code" }})."
        reason.isNotBlank() -> reason
        else -> "Live WebSocket closed (code $code)."
    }

    private fun parseSampleRate(mimeType: String): Int {
        val match = RATE_REGEX.find(mimeType)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(8_000, 48_000) ?: 24_000
    }

    private fun encodeBase64(bytes: ByteArray): String =
        com.example.core.security.NexioBase64.encode(bytes)

    private fun decodeBase64(b64: String): ByteArray? =
        com.example.core.security.NexioBase64.decode(b64)

    class ModelUnavailableException(message: String) : IllegalStateException(message)
    class QuotaOrRateLimitException(message: String) : IllegalStateException(message)
    class UnauthorizedKeyException(message: String) : IllegalStateException(message)

    companion object {
        const val DEFAULT_WS_ENDPOINT =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val HEADER_API_KEY = "x-goog-api-key"
        private const val SETUP_TIMEOUT_MS = 8_000L
        private val RATE_REGEX = Regex("""rate=(\d+)""", RegexOption.IGNORE_CASE)
    }
}
