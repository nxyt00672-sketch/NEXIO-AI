package com.example

import com.example.core.ai.AiError
import com.example.core.ai.AiFunctionCallPart
import com.example.core.ai.AiGenerationRequest
import com.example.core.ai.AiGenerationResult
import com.example.core.ai.AiHealthResult
import com.example.core.ai.AiModelOption
import com.example.core.ai.AiProvider
import com.example.core.ai.AiProviderId
import com.example.core.ai.AiToolTurnResult
import com.example.core.ai.AiTtsResult
import com.example.core.ai.ConnectionManager
import com.example.core.ai.GeminiApiClient
import com.example.core.entitlement.EntitlementManager
import com.example.core.security.AndroidKeystoreApiKeyStore
import com.example.core.security.ApiKeyStore
import com.example.core.security.StoredKeyMetadata
import com.example.modules.automation.NexioPhoneToolCatalog
import com.example.modules.automation.NexioPhoneToolExecutor
import com.example.modules.automation.PhoneToolPlatformAdapter
import com.example.modules.automation.UiActionRequest
import com.example.modules.character.CharacterModule
import com.example.modules.chat.ChatModule
import com.example.modules.chat.ChatRole
import com.example.modules.voice.GeminiLiveAudioClient
import com.example.modules.voice.LiveAudioDevice
import com.example.modules.voice.LiveAudioTransport
import com.example.modules.voice.LiveFunctionCall
import com.example.modules.voice.LiveServerEvent
import com.example.modules.voice.LiveSessionPhase
import com.example.modules.voice.LiveToolResponse
import com.example.modules.voice.VoiceModule
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NexioUpdate2Test {

    @Test
    fun `gemini live setup includes audio modality, female voice, vad, compression, resumption, and tools`() = runTest {
        val client = GeminiLiveAudioClient()
        val setupJson = client.buildSetupJson(
            modelId = "gemini-2.5-flash-native-audio-preview-09-2025",
            systemInstruction = "Be warm and concise.",
            voiceName = "Kore",
            resumptionHandle = "resume_handle_abc",
            tools = NexioPhoneToolCatalog.GEMINI_TOOLS_WRAPPER,
        )

        assertTrue(setupJson.contains("models/gemini-2.5-flash-native-audio-preview-09-2025"))
        assertTrue(setupJson.contains("\"AUDIO\""))
        assertTrue(setupJson.contains("Kore"))
        assertTrue(setupJson.contains("inputAudioTranscription"))
        assertTrue(setupJson.contains("outputAudioTranscription"))
        assertTrue(setupJson.contains("automaticActivityDetection"))
        assertTrue(setupJson.contains("contextWindowCompression"))
        assertTrue(setupJson.contains("resume_handle_abc"))
        assertTrue(setupJson.contains("open_app"))
        assertTrue(setupJson.contains("look_at_screen"))

        val toolRespJson = client.buildToolResponseJson(
            listOf(LiveToolResponse(id = "c1", name = "open_app", response = mapOf("ok" to true))),
        )
        assertTrue(toolRespJson.contains("toolResponse"))
        assertTrue(toolRespJson.contains("functionResponses"))
        assertTrue(toolRespJson.contains("open_app"))
    }

    @Test
    fun `gemini live client parses resumption update, tool call, cancellation, and quota error`() = runTest {
        val client = GeminiLiveAudioClient()
        val captured = mutableListOf<LiveServerEvent>()
        val collectJob = backgroundScope.launch {
            client.events.collect { captured.add(it) }
        }
        testScheduler.runCurrent()

        client.handleIncomingJson("""{"sessionResumptionUpdate":{"newHandle":"h_99","resumable":true}}""")
        client.handleIncomingJson("""{"toolCall":{"functionCalls":[{"id":"call_1","name":"open_app","args":{"app_name":"YouTube"}}]}}""")
        client.handleIncomingJson("""{"toolCallCancellation":{"ids":["call_1"]}}""")
        client.handleIncomingJson("""{"error":{"status":"RESOURCE_EXHAUSTED","message":"Quota exceeded (429)"}}""")
        testScheduler.runCurrent()

        assertTrue(captured.any { it is LiveServerEvent.SessionResumptionUpdate && it.handle == "h_99" && it.resumable })
        val tc = captured.filterIsInstance<LiveServerEvent.ToolCall>().firstOrNull()
        assertNotNull(tc)
        assertEquals("open_app", tc!!.calls.first().name)
        assertEquals("YouTube", tc.calls.first().args["app_name"])
        assertTrue(captured.any { it is LiveServerEvent.ToolCallCancellation && it.ids == listOf("call_1") })
        val err = captured.filterIsInstance<LiveServerEvent.Error>().firstOrNull()
        assertNotNull(err)
        assertTrue(err!!.isQuotaOrRateLimit)
        assertFalse(err.retryable)

        collectJob.cancel()
    }

    @Test
    fun `phone tool executor runs safe tools immediately and gates sensitive taps for confirmation`() = runTest {
        val adapter = Update2PhoneToolPlatformAdapter()
        val executor = NexioPhoneToolExecutor(adapter)

        val openRes = executor.execute("1", "open_app", mapOf("name" to "YouTube"), fromLiveSession = false)
        assertTrue(openRes.success)
        assertEquals(listOf("YouTube"), adapter.openedApps)

        val timerRes = executor.execute("2", "set_timer", mapOf("seconds" to 180, "label" to "Chai"), fromLiveSession = false)
        assertTrue(timerRes.success)
        assertEquals(180 to "Chai", adapter.timersSet.single())

        val alarmRes = executor.execute("3", "set_alarm", mapOf("hour" to 7, "minute" to 30, "label" to "Wake up"), fromLiveSession = false)
        assertTrue(alarmRes.success)
        assertEquals(Triple(7, 30, "Wake up"), adapter.alarmsSet.single())

        val lookRes = executor.execute("4", "look_at_screen", mapOf("enabled" to true), fromLiveSession = true)
        assertTrue(lookRes.success)
        assertEquals(true, lookRes.screenLookToggleRequest)

        // Safe tap runs immediately
        val safeTap = executor.execute("5", "tap_text", mapOf("text" to "Subscriptions"), fromLiveSession = false)
        assertTrue(safeTap.success)
        assertNull(safeTap.requiresConfirmation)
        assertTrue(adapter.accessibilityActions.any { it is UiActionRequest.ClickNode && it.queryText == "Subscriptions" })

        // Sensitive tap pauses and requires confirmation
        val sensitiveTap = executor.execute("6", "tap_text", mapOf("text" to "Send payment"), fromLiveSession = false)
        assertFalse(sensitiveTap.success)
        assertNotNull(sensitiveTap.requiresConfirmation)
        assertFalse(adapter.accessibilityActions.any { it is UiActionRequest.ClickNode && it.queryText == "Send payment" })

        // Confirming with bypassConfirmation=true executes the action
        val approvedTap = executor.execute("6", "tap_text", mapOf("text" to "Send payment"), fromLiveSession = false, bypassConfirmation = true)
        assertTrue(approvedTap.success)
        assertTrue(adapter.accessibilityActions.any { it is UiActionRequest.ClickNode && it.queryText == "Send payment" })

        // Emergency stop blocks accessibility actions cleanly
        adapter.emergencyStopped = true
        val blockedScroll = executor.execute("7", "scroll", mapOf("direction" to "down"), fromLiveSession = false)
        assertFalse(blockedScroll.success)
        assertTrue(blockedScroll.message.contains("Emergency Stop", ignoreCase = true))
    }

    @Test
    fun `gemini api client parses TTS inline audio PCM bytes and connection manager loops function calls`() = runTest {
        val rawPcm = byteArrayOf(10, 20, 30, 40, 50, 60)
        val b64 = java.util.Base64.getEncoder().encodeToString(rawPcm)
        val ttsJson = """
            {
              "candidates": [{
                "content": {
                  "parts": [{
                    "inlineData": {
                      "mimeType": "audio/pcm;rate=24000",
                      "data": "$b64"
                    }
                  }]
                }
              }]
            }
        """.trimIndent()
        val parsedTts = GeminiApiClient().parseTtsResponse(ttsJson, "gemini-2.5-flash-preview-tts")
        assertTrue(parsedTts is AiTtsResult.Success)
        parsedTts as AiTtsResult.Success
        assertArrayEquals(rawPcm, parsedTts.pcmBytes)
        assertEquals(24_000, parsedTts.sampleRateHz)

        val prefsCtx = Update2PrefsContext()
        val keyStore = Update2InMemoryKeyStore().apply {
            saveApiKey("gemini", "AIzaSyToolLoopTestKey1234567890")
        }
        val provider = Update2FakeAiProvider(
            toolTurns = ArrayDeque(
                listOf(
                    AiToolTurnResult.FunctionCalls(
                        calls = listOf(AiFunctionCallPart("call_yt", "open_app", mapOf("app_name" to "YouTube"))),
                        modelContentMap = mapOf("role" to "model", "parts" to listOf(mapOf("text" to ""))),
                        modelId = "gemini-4-hydrogen",
                        latencyMs = 20L,
                    ),
                    AiToolTurnResult.TextResponse(
                        text = "Opened YouTube for you.",
                        modelId = "gemini-4-hydrogen",
                        latencyMs = 15L,
                    ),
                ),
            ),
        )
        val manager = ConnectionManager(context = prefsCtx, keyStore = keyStore, provider = provider)
        val called = mutableListOf<String>()
        val result = manager.generateContentWithTools(
            prompt = "Open YouTube",
            tools = NexioPhoneToolCatalog.GEMINI_TOOLS_WRAPPER,
        ) { call ->
            called.add(call.name)
            mapOf("ok" to true, "message" to "Opened YouTube.")
        }
        assertTrue(result is AiGenerationResult.Success)
        assertEquals("Opened YouTube for you.", (result as AiGenerationResult.Success).text)
        assertEquals(listOf("open_app"), called)
    }

    @Test
    fun `chat module executes phone tools and handles sensitive action confirmation card`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val prefsCtx = Update2PrefsContext()
        val keyStore = Update2InMemoryKeyStore().apply {
            saveApiKey("gemini", "AIzaSyChatToolTestKey1234567890")
        }
        val provider = Update2FakeAiProvider(
            toolTurns = ArrayDeque(
                listOf(
                    AiToolTurnResult.FunctionCalls(
                        calls = listOf(AiFunctionCallPart("c_del", "tap_text", mapOf("text" to "Delete message"))),
                        modelContentMap = mapOf("role" to "model", "parts" to listOf(mapOf("text" to ""))),
                        modelId = "gemini-4-hydrogen",
                        latencyMs = 18L,
                    ),
                    AiToolTurnResult.TextResponse(
                        text = "Please tap Confirm to delete.",
                        modelId = "gemini-4-hydrogen",
                        latencyMs = 12L,
                    ),
                ),
            ),
        )
        val manager = ConnectionManager(context = prefsCtx, keyStore = keyStore, provider = provider)
        val adapter = Update2PhoneToolPlatformAdapter()
        val executor = NexioPhoneToolExecutor(adapter)
        val chat = ChatModule(
            connectionManager = manager,
            dispatcher = dispatcher,
            phoneToolExecutor = executor,
        )

        chat.sendMessage("Tap Delete message")
        testScheduler.advanceUntilIdle()

        assertNotNull(chat.state.value.pendingToolConfirmation)
        assertEquals("tap_text", chat.state.value.pendingToolConfirmation?.toolName)
        assertFalse(adapter.accessibilityActions.any { it is UiActionRequest.ClickNode && it.queryText == "Delete message" })

        chat.confirmPendingToolAction(true)
        testScheduler.advanceUntilIdle()

        assertNull(chat.state.value.pendingToolConfirmation)
        assertTrue(adapter.accessibilityActions.any { it is UiActionRequest.ClickNode && it.queryText == "Delete message" })
        assertEquals(ChatRole.ASSISTANT, chat.state.value.messages.last().role)
    }

    @Test
    fun `voice module keeps background live when enabled, mutes mic without disconnecting, handles live tools, screen look thermal guard, and gemini tts playback`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val prefsCtx = Update2PrefsContext()
        val keyStore = Update2InMemoryKeyStore().apply {
            saveApiKey("gemini", "AIzaSyLiveVoiceUpdate2TestKey1234")
        }
        val ttsPcm = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val provider = Update2FakeAiProvider(
            ttsResult = AiTtsResult.Success(ttsPcm, 24_000, "gemini-2.5-flash-preview-tts"),
        )
        val manager = ConnectionManager(context = prefsCtx, keyStore = keyStore, provider = provider)
        val entitlement = EntitlementManager(context = null, isDebugBuild = true).apply {
            setDebugProPreview(true)
        }
        val character = CharacterModule(dispatcher = dispatcher)
        val fakeTransport = Update2LiveAudioTransport()
        val fakeAudio = Update2LiveAudioDevice()
        val adapter = Update2PhoneToolPlatformAdapter()
        val executor = NexioPhoneToolExecutor(adapter)
        var thermalHot = false

        val voiceModule = VoiceModule(
            context = prefsCtx,
            connectionManager = manager,
            characterModule = character,
            dispatcher = dispatcher,
            enablePlatformSpeechApis = false,
            entitlementManager = entitlement,
            liveTransport = fakeTransport,
            liveAudioDevice = fakeAudio,
            phoneToolExecutor = executor,
            screenJpegCapturer = { Result.success(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02)) },
            isThermalThrottled = { thermalHot },
            screenLookIntervalMs = 50L,
        )

        voiceModule.selectLiveVoice("Kore")
        voiceModule.selectLiveModel("gemini-2.5-flash-native-audio-preview-09-2025")
        voiceModule.setBackgroundLiveEnabled(true)
        voiceModule.setIdleTimeoutMinutes(15)
        voiceModule.updateMicPermission(true)

        voiceModule.startLiveSession()
        testScheduler.runCurrent()
        assertTrue(voiceModule.state.value.liveSessionActive)
        assertEquals("Kore", fakeTransport.lastVoiceName)

        // Mute suppresses mic frames upstream while keeping WebSocket connected
        voiceModule.setMuted(true)
        assertTrue(voiceModule.state.value.isMuted)
        fakeAudio.emitMicFrame(ByteArray(320) { 42 }, rms = 600f)
        testScheduler.runCurrent()
        assertEquals(0, fakeTransport.sentAudioChunks.size)

        voiceModule.setMuted(false)
        fakeAudio.emitMicFrame(ByteArray(320) { 42 }, rms = 600f)
        testScheduler.runCurrent()
        assertEquals(1, fakeTransport.sentAudioChunks.size)

        // Backgrounding keeps Live active when backgroundLiveEnabled == true
        voiceModule.onAppBackgrounded()
        assertTrue(voiceModule.state.value.liveSessionActive)

        // Live toolCall executes phone action and sends toolResponse
        fakeTransport.emitEvent(
            LiveServerEvent.ToolCall(
                listOf(LiveFunctionCall("tool_1", "open_app", mapOf("name" to "Settings"))),
            ),
        )
        testScheduler.runCurrent()
        assertEquals(listOf("Settings"), adapter.openedApps)
        assertEquals(1, fakeTransport.sentToolResponses.size)
        assertEquals("tool_1", fakeTransport.sentToolResponses.first().first().id)

        // Pro Screen Look streams frames and stops automatically on thermal throttling
        assertTrue(voiceModule.startScreenLook())
        testScheduler.runCurrent()
        assertTrue(voiceModule.state.value.screenLookActive)
        assertTrue(fakeTransport.sentVideoFrames.isNotEmpty())

        thermalHot = true
        testScheduler.advanceTimeBy(100L)
        testScheduler.runCurrent()
        assertFalse(voiceModule.state.value.screenLookActive)
        assertNotNull(voiceModule.state.value.screenLookThermalNote)

        // Stop Live, then test Chat "Listen" Gemini Cloud TTS playback
        voiceModule.stopLiveSession()
        testScheduler.runCurrent()
        assertFalse(voiceModule.state.value.liveSessionActive)
        assertEquals(LiveSessionPhase.IDLE, voiceModule.state.value.sessionPhase)

        voiceModule.speakChatMessage("msg_1", "Hello friend!")
        testScheduler.runCurrent()
        assertEquals(1, fakeAudio.oneShotPlayedCount)
        assertArrayEquals(ttsPcm, fakeAudio.lastOneShotPcm)
        assertFalse(voiceModule.state.value.isSpeaking)

        voiceModule.release()
    }

    @Test
    fun `voice module auto-stops live session after configured idle minutes`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val prefsCtx = Update2PrefsContext()
        val keyStore = Update2InMemoryKeyStore().apply {
            saveApiKey("gemini", "AIzaSyIdleMonitorTestKey1234567")
        }
        val manager = ConnectionManager(context = prefsCtx, keyStore = keyStore, provider = Update2FakeAiProvider())
        val entitlement = EntitlementManager(context = null, isDebugBuild = true).apply {
            setDebugProPreview(true)
        }
        val character = CharacterModule(dispatcher = dispatcher)
        val fakeTransport = Update2LiveAudioTransport()
        val fakeAudio = Update2LiveAudioDevice()

        val voiceModule = VoiceModule(
            context = prefsCtx,
            connectionManager = manager,
            characterModule = character,
            dispatcher = dispatcher,
            enablePlatformSpeechApis = false,
            entitlementManager = entitlement,
            liveTransport = fakeTransport,
            liveAudioDevice = fakeAudio,
            idleCheckIntervalMs = 30_000L,
            enableIdleMonitor = true,
        )
        voiceModule.setIdleTimeoutMinutes(1)
        voiceModule.startLiveSession()
        testScheduler.runCurrent()
        assertTrue(voiceModule.state.value.liveSessionActive)

        testScheduler.advanceTimeBy(65_000L)
        testScheduler.runCurrent()
        assertFalse(voiceModule.state.value.liveSessionActive)
        assertTrue(voiceModule.state.value.statusNote.contains("1m idle", ignoreCase = true))

        voiceModule.release()
    }
}

private class Update2InMemoryKeyStore : ApiKeyStore {
    private val keys = mutableMapOf<String, String>()
    private val metas = mutableMapOf<String, StoredKeyMetadata>()

    override fun saveApiKey(providerId: String, rawKey: String): StoredKeyMetadata {
        keys[providerId] = rawKey
        val meta = StoredKeyMetadata(
            maskedPreview = AndroidKeystoreApiKeyStore.maskApiKey(rawKey),
            updatedAtMillis = 1000L,
            encryptionStandard = "TestVault",
        )
        metas[providerId] = meta
        return meta
    }

    override fun getApiKey(providerId: String): String? = keys[providerId]
    override fun getKeyMetadata(providerId: String): StoredKeyMetadata? = metas[providerId]
    override fun clearApiKey(providerId: String) {
        keys.remove(providerId)
        metas.remove(providerId)
    }
}

private class Update2FakeAiProvider(
    private val toolTurns: ArrayDeque<AiToolTurnResult> = ArrayDeque(),
    private val ttsResult: AiTtsResult = AiTtsResult.Failure(AiError.ParseError("No TTS")),
) : AiProvider {
    override val providerId = AiProviderId.GEMINI
    override val supportedModels = listOf(
        AiModelOption("gemini-4-hydrogen", "Gemini 4 Hydrogen", "Flagship"),
    )

    override suspend fun checkHealth(apiKey: String, preferredModelId: String): AiHealthResult =
        AiHealthResult.Healthy(
            providerId = providerId,
            activeModel = preferredModelId,
            availableModels = listOf(preferredModelId),
            latencyMs = 15L,
        )

    override suspend fun generateContent(apiKey: String, request: AiGenerationRequest): AiGenerationResult =
        AiGenerationResult.Success("OK", request.modelId, 15L)

    override suspend fun generateWithRawContents(
        apiKey: String,
        modelId: String,
        systemInstruction: String?,
        contents: List<Map<String, Any?>>,
        tools: List<Map<String, Any>>,
        maxOutputTokens: Int,
    ): AiToolTurnResult = if (toolTurns.isNotEmpty()) {
        toolTurns.removeFirst()
    } else {
        AiToolTurnResult.TextResponse("Done", modelId, 10L)
    }

    override suspend fun synthesizeSpeech(
        apiKey: String,
        text: String,
        voiceName: String,
        modelId: String,
    ): AiTtsResult = ttsResult
}

private class Update2PhoneToolPlatformAdapter : PhoneToolPlatformAdapter {
    var emergencyStopped = false
    var accessibilityConnected = true
    val openedApps = mutableListOf<String>()
    val timersSet = mutableListOf<Pair<Int, String>>()
    val alarmsSet = mutableListOf<Triple<Int, Int, String>>()
    val accessibilityActions = mutableListOf<UiActionRequest>()

    override fun isEmergencyStopped(): Boolean = emergencyStopped
    override fun isAccessibilityConnected(): Boolean = accessibilityConnected
    override fun readScreenSummary(): Result<String> = Result.success("Home screen ready")

    override suspend fun executeAccessibilityAction(request: UiActionRequest): Pair<Boolean, String> {
        accessibilityActions.add(request)
        return true to "Executed $request"
    }

    override fun openAppByName(name: String): Result<String> {
        openedApps.add(name)
        return Result.success("Opened $name.")
    }

    override fun searchInApp(app: String, query: String): Result<String> =
        Result.success("Searching $query in $app.")

    override fun setTimer(seconds: Int, label: String): Result<String> {
        timersSet.add(seconds to label)
        return Result.success("Timer set for $seconds seconds.")
    }

    override fun setAlarm(hour: Int, minute: Int, label: String): Result<String> {
        alarmsSet.add(Triple(hour, minute, label))
        return Result.success("Alarm set for $hour:$minute.")
    }
}

private class Update2LiveAudioTransport : LiveAudioTransport {
    private val _events = MutableSharedFlow<LiveServerEvent>(extraBufferCapacity = 32)
    override val events: SharedFlow<LiveServerEvent> = _events.asSharedFlow()

    override var isConnected: Boolean = false
    override var activeModelId: String? = null
    var lastVoiceName: String? = null
    val sentAudioChunks = mutableListOf<ByteArray>()
    val sentVideoFrames = mutableListOf<ByteArray>()
    val sentToolResponses = mutableListOf<List<LiveToolResponse>>()

    suspend fun emitEvent(event: LiveServerEvent) {
        _events.emit(event)
    }

    override suspend fun connect(
        apiKey: String,
        candidateModels: List<String>,
        systemInstruction: String,
        voiceName: String,
    ): Result<String> = connect(apiKey, candidateModels, systemInstruction, voiceName, null, emptyList())

    override suspend fun connect(
        apiKey: String,
        candidateModels: List<String>,
        systemInstruction: String,
        voiceName: String,
        resumptionHandle: String?,
        tools: List<Map<String, Any>>,
    ): Result<String> {
        val chosen = candidateModels.firstOrNull().orEmpty().ifBlank { "gemini-2.5-flash-native-audio-latest" }
        activeModelId = chosen
        lastVoiceName = voiceName
        isConnected = true
        return Result.success(chosen)
    }

    override fun sendAudioChunk(pcm16kMonoBytes: ByteArray): Boolean {
        if (!isConnected) return false
        sentAudioChunks.add(pcm16kMonoBytes)
        return true
    }

    override fun sendTextTurn(text: String): Boolean = isConnected

    override fun sendVideoFrame(jpegBytes: ByteArray): Boolean {
        if (!isConnected) return false
        sentVideoFrames.add(jpegBytes)
        return true
    }

    override fun sendToolResponse(responses: List<LiveToolResponse>): Boolean {
        if (!isConnected) return false
        sentToolResponses.add(responses)
        return true
    }

    override fun disconnect() {
        isConnected = false
    }
}

private class Update2LiveAudioDevice : LiveAudioDevice {
    private var chunkCallback: ((ByteArray, Float) -> Unit)? = null
    var oneShotPlayedCount = 0
    var lastOneShotPcm: ByteArray? = null

    fun emitMicFrame(bytes: ByteArray, rms: Float = 600f) {
        chunkCallback?.invoke(bytes, rms)
    }

    override fun startCapture(
        useSystemAudioCapture: Boolean,
        onPcmChunk: (ByteArray, Float) -> Unit,
        onError: (String) -> Unit,
    ) {
        chunkCallback = onPcmChunk
    }

    override fun enqueueOutputAudio(pcmBytes: ByteArray, sampleRateHz: Int) = Unit
    override fun flushOutputAudio() = Unit
    override fun stopAll() {
        chunkCallback = null
    }

    override fun setOutputRmsListener(listener: ((Float) -> Unit)?) = Unit

    override fun playOneShotPcm(pcmBytes: ByteArray, sampleRateHz: Int, onComplete: (Boolean) -> Unit) {
        oneShotPlayedCount++
        lastOneShotPcm = pcmBytes
        onComplete(true)
    }

    override fun stopOneShotPcm() = Unit
}

private class Update2PrefsContext : android.content.ContextWrapper(null) {
    private val values = mutableMapOf<String, Any?>()
    private val prefs = object : android.content.SharedPreferences {
        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)
        override fun edit(): android.content.SharedPreferences.Editor = object : android.content.SharedPreferences.Editor {
            override fun putString(key: String?, value: String?): android.content.SharedPreferences.Editor = apply {
                if (key != null) values[key] = value
            }
            override fun putStringSet(key: String?, valuesSet: MutableSet<String>?): android.content.SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): android.content.SharedPreferences.Editor = apply {
                if (key != null) values[key] = value
            }
            override fun putLong(key: String?, value: Long): android.content.SharedPreferences.Editor = apply {
                if (key != null) values[key] = value
            }
            override fun putFloat(key: String?, value: Float): android.content.SharedPreferences.Editor = apply {
                if (key != null) values[key] = value
            }
            override fun putBoolean(key: String?, value: Boolean): android.content.SharedPreferences.Editor = apply {
                if (key != null) values[key] = value
            }
            override fun remove(key: String?): android.content.SharedPreferences.Editor = apply { values.remove(key) }
            override fun clear(): android.content.SharedPreferences.Editor = apply { values.clear() }
            override fun commit(): Boolean = true
            override fun apply() = Unit
        }
        override fun registerOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }

    override fun getApplicationContext(): android.content.Context = this
    override fun getSharedPreferences(name: String?, mode: Int): android.content.SharedPreferences = prefs
    override fun getSystemService(name: String): Any? = null
}
