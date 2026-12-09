package com.example.modules.voice

import android.util.Base64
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

sealed interface LiveServerEvent {
    data class SetupComplete(val modelId: String) : LiveServerEvent
    data class AudioChunk(val pcmBytes: ByteArray, val sampleRateHz: Int = 24_000) : LiveServerEvent
    data class InputTranscript(val text: String) : LiveServerEvent
    data class OutputTranscript(val text: String) : LiveServerEvent
    data object Interrupted : LiveServerEvent
    data object TurnComplete : LiveServerEvent
    data class Error(
        val message: String,
        val modelUnavailable: Boolean = false,
        val retryable: Boolean = true,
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

    fun sendAudioChunk(pcm16kMonoBytes: ByteArray): Boolean
    fun sendTextTurn(text: String): Boolean
    fun disconnect()

    companion object {
        const val DEFAULT_WARM_FEMALE_VOICE = "Aoede"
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
 * Gemini Multimodal Live API (`BidiGenerateContent`) real-time native-audio WebSocket client.
 *
 * - Streams 16 kHz mono PCM mic/system-audio input continuously via `realtimeInput`.
 * - Emits streamed 24 kHz native-audio PCM chunks immediately on arrival (<1s response start).
 * - Forwards server `interrupted` barge-in events so playback flushes instantly.
 * - Automatically falls back across native-audio models if an older/preview ID is unavailable.
 */
class GeminiLiveAudioClient(
    private val wsEndpointUrl: String = DEFAULT_WS_ENDPOINT,
    httpClient: OkHttpClient? = null,
) : LiveAudioTransport {

    private val client: OkHttpClient = httpClient ?: OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // WebSocket stays open for continuous bidirectional stream
        .writeTimeout(12, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val moshi: Moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java),
    )

    private val _events = MutableSharedFlow<LiveServerEvent>(extraBufferCapacity = 128)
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
    ): Result<String> {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return Result.failure(IllegalArgumentException("No Gemini API key configured."))
        }

        val orderedModels = (candidateModels + LiveAudioTransport.DEFAULT_NATIVE_AUDIO_MODELS)
            .map { it.trim().removePrefix("models/") }
            .filter { it.isNotBlank() }
            .distinct()

        var lastErrorMessage = "Unable to connect to Gemini Live Audio."
        for (modelId in orderedModels) {
            val attemptResult = connectSingleModel(
                apiKey = trimmedKey,
                modelId = modelId,
                systemInstruction = systemInstruction,
                voiceName = voiceName,
            )
            if (attemptResult.isSuccess) {
                return attemptResult
            }
            val err = attemptResult.exceptionOrNull()
            lastErrorMessage = err?.message ?: lastErrorMessage
            val shouldTryNext = err is ModelUnavailableException
            if (!shouldTryNext) {
                return Result.failure(IllegalStateException(lastErrorMessage))
            }
        }
        return Result.failure(IllegalStateException(lastErrorMessage))
    }

    private suspend fun connectSingleModel(
        apiKey: String,
        modelId: String,
        systemInstruction: String,
        voiceName: String,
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
                        val isModelErr = isModelUnavailableClose(code, reason)
                        val msg = classifyCloseReason(code, reason, modelId)
                        setupLatch.complete(
                            Result.failure(
                                if (isModelErr) ModelUnavailableException(msg) else IllegalStateException(msg),
                            ),
                        )
                    } else {
                        val msg = reason.ifBlank { "Live session closed ($code)." }
                        if (code != 1000) {
                            _events.tryEmit(LiveServerEvent.Error(msg, modelUnavailable = isModelUnavailableClose(code, reason), retryable = true))
                        }
                        _events.tryEmit(LiveServerEvent.Closed(msg, wasClean = code == 1000))
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    connectedFlag.set(false)
                    if (!setupLatch.isCompleted) {
                        val isModelErr = isModelUnavailableClose(code, reason)
                        val msg = classifyCloseReason(code, reason, modelId)
                        setupLatch.complete(
                            Result.failure(
                                if (isModelErr) ModelUnavailableException(msg) else IllegalStateException(msg),
                            ),
                        )
                    } else if (code != 1000) {
                        _events.tryEmit(LiveServerEvent.Closed(reason.ifBlank { "Live closed ($code)" }, wasClean = false))
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    connectedFlag.set(false)
                    val httpCode = response?.code
                    val msg = when {
                        httpCode == 401 || httpCode == 403 -> "Invalid or unauthorized Gemini API key."
                        httpCode == 404 -> "Live audio model '$modelId' unavailable."
                        else -> t.message ?: "Live WebSocket connection error."
                    }
                    if (!setupLatch.isCompleted) {
                        val isModelErr = httpCode == 404 || msg.contains("model", ignoreCase = true)
                        setupLatch.complete(
                            Result.failure(
                                if (isModelErr) ModelUnavailableException(msg) else IllegalStateException(msg),
                            ),
                        )
                    } else {
                        _events.tryEmit(LiveServerEvent.Error(msg, retryable = httpCode != 401 && httpCode != 403))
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
    private fun handleIncomingJson(
        rawJson: String,
        modelId: String,
        setupLatch: CompletableDeferred<Result<String>>,
    ) {
        val root = runCatching { mapAdapter.fromJson(rawJson) }.getOrNull() ?: return

        if (root.containsKey("setupComplete")) {
            connectedFlag.set(true)
            activeModel = modelId
            if (!setupLatch.isCompleted) {
                setupLatch.complete(Result.success(modelId))
            }
            _events.tryEmit(LiveServerEvent.SetupComplete(modelId))
            return
        }

        val errObj = root["error"] as? Map<String, Any?>
        if (errObj != null) {
            val msg = (errObj["message"] as? String).orEmpty().ifBlank { "Gemini Live error." }
            val modelMissing = isModelUnavailableClose(0, msg)
            if (!setupLatch.isCompleted) {
                setupLatch.complete(
                    Result.failure(
                        if (modelMissing) ModelUnavailableException(msg) else IllegalStateException(msg),
                    ),
                )
            } else {
                _events.tryEmit(LiveServerEvent.Error(msg, modelUnavailable = modelMissing, retryable = true))
            }
            return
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
        val parts = modelTurn?.get("parts") as? List<Map<String, Any?>>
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

    private fun buildSetupJson(
        modelId: String,
        systemInstruction: String,
        voiceName: String,
    ): String {
        val fullModel = if (modelId.startsWith("models/")) modelId else "models/$modelId"
        val setup = buildMap<String, Any> {
            put("model", fullModel)
            put(
                "generationConfig",
                mapOf(
                    "responseModalities" to listOf("AUDIO"),
                    "speechConfig" to mapOf(
                        "voiceConfig" to mapOf(
                            "prebuiltVoiceConfig" to mapOf("voiceName" to voiceName),
                        ),
                    ),
                ),
            )
            put("inputAudioTranscription", emptyMap<String, Any>())
            put("outputAudioTranscription", emptyMap<String, Any>())
            if (systemInstruction.isNotBlank()) {
                put(
                    "systemInstruction",
                    mapOf("parts" to listOf(mapOf("text" to systemInstruction))),
                )
            }
        }
        return mapAdapter.toJson(mapOf("setup" to setup))
    }

    private fun isModelUnavailableClose(code: Int, reason: String): Boolean {
        if (code == 1008 && (reason.contains("model", ignoreCase = true) || reason.contains("not found", ignoreCase = true) || reason.contains("supported", ignoreCase = true))) {
            return true
        }
        return reason.contains("not found", ignoreCase = true) ||
            reason.contains("not supported for bidi", ignoreCase = true) ||
            reason.contains("is not supported", ignoreCase = true)
    }

    private fun classifyCloseReason(code: Int, reason: String, modelId: String): String = when {
        reason.contains("API key", ignoreCase = true) || code == 1008 && reason.contains("key", ignoreCase = true) ->
            "Invalid or unauthorized Gemini API key."
        isModelUnavailableClose(code, reason) ->
            "Native-audio model '$modelId' unavailable (${reason.ifBlank { "code $code" }})."
        reason.isNotBlank() -> reason
        else -> "Live WebSocket closed (code $code)."
    }

    private fun parseSampleRate(mimeType: String): Int {
        val match = RATE_REGEX.find(mimeType)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(8_000, 48_000) ?: 24_000
    }

    private fun encodeBase64(bytes: ByteArray): String = try {
        Base64.encodeToString(bytes, Base64.NO_WRAP)
    } catch (_: Throwable) {
        java.util.Base64.getEncoder().encodeToString(bytes)
    }

    private fun decodeBase64(b64: String): ByteArray? = runCatching {
        try {
            Base64.decode(b64, Base64.DEFAULT)
        } catch (_: Throwable) {
            java.util.Base64.getDecoder().decode(b64)
        }
    }.getOrNull()

    private class ModelUnavailableException(message: String) : IllegalStateException(message)

    companion object {
        const val DEFAULT_WS_ENDPOINT =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val HEADER_API_KEY = "x-goog-api-key"
        private const val SETUP_TIMEOUT_MS = 8_000L
        private val RATE_REGEX = Regex("""rate=(\d+)""", RegexOption.IGNORE_CASE)
    }
}
