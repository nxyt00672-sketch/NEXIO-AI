package com.example

import com.example.core.ai.AiError
import com.example.core.ai.AiHealthResult
import com.example.core.ai.GeminiApiClient
import com.example.core.entitlement.EntitlementManager
import com.example.core.entitlement.EntitlementTier
import com.example.core.entitlement.FeatureGate
import com.example.core.security.AndroidKeystoreApiKeyStore
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class NexioFoundationTest {

    @Test
    fun `entitlement manager defaults to free with zero ads`() {
        val manager = EntitlementManager()
        val state = manager.state.value

        assertEquals(EntitlementTier.FREE, state.tier)
        assertFalse(state.adsEnabled)
        assertTrue(manager.hasAccess(FeatureGate.CORE_ASSISTANT))
        assertFalse(manager.hasAccess(FeatureGate.VOICE_3D_AVATAR))
        assertFalse(manager.hasAccess(FeatureGate.MULTI_STEP_AUTOMATIONS))

        manager.setProPreviewEnabled(true)
        assertEquals(EntitlementTier.PRO, manager.state.value.tier)
        assertFalse(manager.state.value.adsEnabled)
        assertTrue(manager.hasAccess(FeatureGate.VOICE_3D_AVATAR))
    }

    @Test
    fun `api key masking hides middle characters`() {
        val masked = AndroidKeystoreApiKeyStore.maskApiKey("AIzaSyTestKey1234567890ABCD")
        assertTrue(masked.startsWith("AIzaSy"))
        assertTrue(masked.endsWith("ABCD"))
        assertFalse(masked.contains("TestKey1234567890"))
    }

    @Test
    fun `gemini client retries transient 503 and succeeds with header key`() = runTest {
        val attempts = AtomicInteger(0)
        var capturedHeaderKey: String? = null

        val mockInterceptor = Interceptor { chain ->
            val req = chain.request()
            capturedHeaderKey = req.header("x-goog-api-key")
            val attempt = attempts.incrementAndGet()
            if (attempt == 1) {
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Service Unavailable")
                    .body("""{"error":{"status":"UNAVAILABLE","message":"Busy"}}""".toResponseBody("application/json".toMediaType()))
                    .build()
            } else {
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"models":[{"name":"models/gemini-4-hydrogen"}]}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
        }

        val okHttp = OkHttpClient.Builder().addInterceptor(mockInterceptor).build()
        val client = GeminiApiClient(
            baseUrl = "https://mock.local",
            maxRetryAttempts = 3,
            baseRetryDelayMs = 10L,
            maxRetryDelayMs = 20L,
            httpClient = okHttp,
        )

        val result = client.checkHealth("AIzaSyValidMockKey12345", "gemini-4-hydrogen")
        assertTrue(result is AiHealthResult.Healthy)
        val healthy = result as AiHealthResult.Healthy
        assertEquals("gemini-4-hydrogen", healthy.activeModel)
        assertEquals(2, attempts.get())
        assertEquals("AIzaSyValidMockKey12345", capturedHeaderKey)
    }

    @Test
    fun `gemini client does not retry invalid 401 key error`() = runTest {
        val attempts = AtomicInteger(0)
        val mockInterceptor = Interceptor { chain ->
            attempts.incrementAndGet()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(401)
                .message("Unauthorized")
                .body("""{"error":{"status":"UNAUTHENTICATED","message":"API key invalid"}}""".toResponseBody("application/json".toMediaType()))
                .build()
        }

        val okHttp = OkHttpClient.Builder().addInterceptor(mockInterceptor).build()
        val client = GeminiApiClient(
            baseUrl = "https://mock.local",
            maxRetryAttempts = 3,
            baseRetryDelayMs = 10L,
            httpClient = okHttp,
        )

        val result = client.checkHealth("bad-key-value-123456", "gemini-4-hydrogen")
        assertTrue(result is AiHealthResult.Failure)
        val failure = result as AiHealthResult.Failure
        assertTrue(failure.error is AiError.InvalidApiKey)
        assertEquals(1, attempts.get())
    }

    @Test
    fun `character module updates expression gesture and docked viewport modes`() {
        val character = com.example.modules.character.CharacterModule()
        assertEquals(
            com.example.modules.character.CharacterViewportMode.EXPANDED_STAGE,
            character.state.value.viewportMode,
        )
        assertFalse(character.state.value.isMiniOverlayVisible)

        character.setViewportMode(com.example.modules.character.CharacterViewportMode.SIDE_DOCKED)
        assertTrue(character.state.value.isMiniOverlayVisible)
        assertEquals(
            com.example.modules.character.CharacterViewportMode.SIDE_DOCKED,
            character.state.value.viewportMode,
        )

        character.dismissMiniOverlay()
        assertFalse(character.state.value.isMiniOverlayVisible)

        assertTrue(character.state.value.assetSlot.fallbackActive)
        assertFalse(character.state.value.assetSlot.isAssetLoaded)
        character.mountGlbAsset("asset:///models/nexio_character.glb", "NEXIO Companion")
        assertTrue(character.state.value.assetSlot.isAssetLoaded)
        assertFalse(character.state.value.assetSlot.fallbackActive)
        character.clearGlbAsset()
        assertFalse(character.state.value.assetSlot.isAssetLoaded)
        assertTrue(character.state.value.assetSlot.fallbackActive)
    }

    @Test
    fun `gemini client generateContent parses reply with conversation history`() = runTest {
        val mockInterceptor = Interceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(
                    """{"candidates":[{"content":{"parts":[{"text":"Namaste! Main NEXIO hoon."}]}}]}"""
                        .toResponseBody("application/json".toMediaType()),
                )
                .build()
        }
        val okHttp = OkHttpClient.Builder().addInterceptor(mockInterceptor).build()
        val client = GeminiApiClient(
            baseUrl = "https://mock.local",
            httpClient = okHttp,
        )

        val result = client.generateContent(
            apiKey = "AIzaSyValidMockKey12345",
            request = com.example.core.ai.AiGenerationRequest(
                prompt = "Kaise ho?",
                modelId = "gemini-4-hydrogen",
                history = listOf(
                    com.example.core.ai.AiConversationTurn(
                        role = com.example.core.ai.AiTurnRole.USER,
                        text = "Hi NEXIO",
                    ),
                ),
            ),
        )
        assertTrue(result is com.example.core.ai.AiGenerationResult.Success)
        assertEquals(
            "Namaste! Main NEXIO hoon.",
            (result as com.example.core.ai.AiGenerationResult.Success).text,
        )
    }

    @Test
    fun `chat language modes cover auto english hindi and hinglish`() {
        val modes = com.example.modules.chat.ChatLanguageMode.entries
        assertEquals(4, modes.size)
        assertTrue(modes.any { it.label == "Auto" })
        assertTrue(modes.any { it.label == "English" })
        assertTrue(modes.any { it.label == "हिंदी" })
        assertTrue(modes.any { it.label == "Hinglish" })
    }

    @Test
    fun `rollout plan enforces budget and phase 1 before phase 2 live conversation`() {
        val budget = com.example.core.architecture.NexioRolloutPlan.defaultBudget
        assertEquals(200, budget.minAssetBudgetMb)
        assertEquals(300, budget.maxAssetBudgetMb)
        assertTrue(budget.preferOnDeviceCoreInteractions)
        assertFalse(budget.idleBackgroundPollingEnabled)

        val unreadyState = com.example.core.ai.ConnectionUiState()
        val beforePhase1 = com.example.core.architecture.NexioRolloutPlan.evaluate(unreadyState)
        assertFalse(beforePhase1.phase1ApiAndChatReady)
        assertFalse(beforePhase1.phase2LiveConversationReady)

        val connectedState = unreadyState.copy(
            status = com.example.core.ai.ConnectionStatus.Connected(
                activeModel = "gemini-4-hydrogen",
                latencyMs = 120L,
                verifiedAtMillis = 1000L,
            ),
        )
        val afterPhase1 = com.example.core.architecture.NexioRolloutPlan.evaluate(connectedState)
        assertTrue(afterPhase1.phase1ApiAndChatReady)
        assertTrue(afterPhase1.phase2LiveConversationReady)
    }

    @Test
    fun `owner voice module defaults to Om on-device slot within budget`() {
        val ownerVoice = com.example.modules.ownervoice.OwnerVoiceModule()
        val state = ownerVoice.state.value
        assertEquals("Om", state.ownerName)
        assertTrue(state.isOnDeviceOnly)
        assertTrue(state.estimatedModelFootprintMb <= 300)
    }

    @Test
    fun `gemini client classifies quota exceeded and safety finishReason cleanly`() = runTest {
        val quotaInterceptor = Interceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(429)
                .message("Too Many Requests")
                .body("""{"error":{"status":"RESOURCE_EXHAUSTED","message":"Quota exceeded"}}""".toResponseBody("application/json".toMediaType()))
                .build()
        }
        val quotaClient = GeminiApiClient(
            baseUrl = "https://mock.local",
            httpClient = OkHttpClient.Builder().addInterceptor(quotaInterceptor).build(),
        )
        val quotaResult = quotaClient.checkHealth("AIzaSyValidMockKey12345", "gemini-4-hydrogen")
        assertTrue(quotaResult is AiHealthResult.Failure)
        assertTrue((quotaResult as AiHealthResult.Failure).error is AiError.QuotaExceeded)

        val safetyInterceptor = Interceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("""{"candidates":[{"finishReason":"SAFETY"}]}""".toResponseBody("application/json".toMediaType()))
                .build()
        }
        val safetyClient = GeminiApiClient(
            baseUrl = "https://mock.local",
            httpClient = OkHttpClient.Builder().addInterceptor(safetyInterceptor).build(),
        )
        val safetyResult = safetyClient.generateContent(
            apiKey = "AIzaSyValidMockKey12345",
            request = com.example.core.ai.AiGenerationRequest("test", "gemini-4-hydrogen"),
        )
        assertTrue(safetyResult is com.example.core.ai.AiGenerationResult.Failure)
        val safetyErr = (safetyResult as com.example.core.ai.AiGenerationResult.Failure).error
        assertTrue(safetyErr is AiError.ParseError)
        assertTrue(safetyErr.message.contains("SAFETY"))
    }

    @Test
    fun `live session enters error cleanly when no api key is configured`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val keyStore = InMemoryApiKeyStore()
        val provider = FakeAiProvider()
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = TestPrefsContext(),
            keyStore = keyStore,
            provider = provider,
        )
        val characterModule = com.example.modules.character.CharacterModule(dispatcher = dispatcher)
        val voiceModule = com.example.modules.voice.VoiceModule(
            context = TestPrefsContext(),
            connectionManager = connectionManager,
            characterModule = characterModule,
            dispatcher = dispatcher,
            enablePlatformSpeechApis = false,
            reconnectBaseDelayMs = 1L,
        )

        voiceModule.startLiveSession()
        testScheduler.advanceUntilIdle()

        val state = voiceModule.state.value
        assertFalse(state.liveSessionActive)
        assertEquals(com.example.modules.voice.LiveSessionPhase.ERROR, state.sessionPhase)
        assertTrue(state.statusNote.contains("API Key Required", ignoreCase = true))
    }

    @Test
    fun `live session reconnects on transient failure and supports interrupt and stop`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyValidMockKey12345")
        }
        val provider = FakeAiProvider(
            failFirstGenerateCalls = 1,
            retryableError = AiError.NetworkUnavailable("Temporary socket drop"),
        )
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = TestPrefsContext(),
            keyStore = keyStore,
            provider = provider,
        )
        val characterModule = com.example.modules.character.CharacterModule(dispatcher = dispatcher)
        val voiceModule = com.example.modules.voice.VoiceModule(
            context = TestPrefsContext(),
            connectionManager = connectionManager,
            characterModule = characterModule,
            dispatcher = dispatcher,
            enablePlatformSpeechApis = false,
            reconnectBaseDelayMs = 1L,
        )

        voiceModule.startLiveSession()
        testScheduler.advanceUntilIdle()
        assertTrue(voiceModule.state.value.liveSessionActive)
        assertEquals(com.example.modules.voice.LiveSessionPhase.LISTENING, voiceModule.state.value.sessionPhase)

        // First generate attempt fails transiently, ConnectionManager recovers, and VoiceModule retries cleanly
        voiceModule.submitVoicePrompt("Namaste NEXIO")
        testScheduler.advanceUntilIdle()

        val afterReply = voiceModule.state.value
        assertTrue(afterReply.liveSessionActive)
        assertEquals(com.example.modules.voice.LiveSessionPhase.LISTENING, afterReply.sessionPhase)
        assertEquals("Namaste! Live session active.", afterReply.lastReply)
        assertEquals(2, afterReply.liveTurns.size)
        assertEquals(2, provider.generateAttempts)

        // Interrupt keeps live session active in LISTENING
        voiceModule.interruptAssistant()
        assertTrue(voiceModule.state.value.liveSessionActive)
        assertEquals(com.example.modules.voice.LiveSessionPhase.LISTENING, voiceModule.state.value.sessionPhase)

        // Stop closes live session cleanly to IDLE while preserving saved key
        voiceModule.stopLiveSession()
        assertFalse(voiceModule.state.value.liveSessionActive)
        assertEquals(com.example.modules.voice.LiveSessionPhase.IDLE, voiceModule.state.value.sessionPhase)
        assertTrue(keyStore.hasApiKey("gemini"))
    }

    @Test
    fun `chat module and automation tools isolate failures without dropping saved api key`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyValidMockKey12345")
        }
        val provider = FakeAiProvider(
            failFirstGenerateCalls = 1,
            retryableError = AiError.RateLimited("Rate limit reached"),
        )
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = TestPrefsContext(),
            keyStore = keyStore,
            provider = provider,
        )
        connectionManager.selectModel("gemini-4-neon")
        assertEquals("gemini-4-neon", connectionManager.state.value.selectedModelId)

        val chatModule = com.example.modules.chat.ChatModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
        )
        chatModule.setLanguageMode(com.example.modules.chat.ChatLanguageMode.HINGLISH)
        chatModule.sendMessage("Aaj ka plan batao")
        testScheduler.advanceUntilIdle()

        val firstMessages = chatModule.state.value.messages
        assertEquals(2, firstMessages.size)
        val errorBubble = firstMessages.last()
        assertEquals(com.example.modules.chat.ChatRole.ERROR, errorBubble.role)
        assertTrue(keyStore.hasApiKey("gemini"))

        chatModule.retryLastPrompt(errorBubble)
        testScheduler.advanceUntilIdle()

        val recoveredMessages = chatModule.state.value.messages
        assertEquals(2, recoveredMessages.size)
        assertEquals(com.example.modules.chat.ChatRole.USER, recoveredMessages[0].role)
        assertEquals(com.example.modules.chat.ChatRole.ASSISTANT, recoveredMessages[1].role)

        val automationModule = com.example.modules.automation.AutomationModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
        )
        automationModule.updateTranslationInput("Namaste duniya")
        automationModule.setTranslationDirection(com.example.modules.automation.TranslationDirection.TO_ENGLISH)
        automationModule.runTranslation()
        automationModule.updateCodingPrompt("Explain Compose rememberSaveable")
        automationModule.runCodingAssistant()
        testScheduler.advanceUntilIdle()

        assertFalse(automationModule.state.value.isTranslating)
        assertFalse(automationModule.state.value.isCodingBusy)
        assertTrue(automationModule.state.value.translationOutput.isNotBlank())
        assertTrue(automationModule.state.value.codingOutput.isNotBlank())
    }

    @Test
    fun `live session enters error after reconnect exhaustion while keeping api key and theme controller works`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyValidMockKey12345")
        }
        val offlineProvider = FakeAiProvider(
            failHealthChecks = true,
            retryableError = AiError.Timeout("Connection timed out"),
        )
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = TestPrefsContext(),
            keyStore = keyStore,
            provider = offlineProvider,
        )
        val characterModule = com.example.modules.character.CharacterModule(dispatcher = dispatcher)
        val voiceModule = com.example.modules.voice.VoiceModule(
            context = TestPrefsContext(),
            connectionManager = connectionManager,
            characterModule = characterModule,
            dispatcher = dispatcher,
            enablePlatformSpeechApis = false,
            reconnectBaseDelayMs = 1L,
        )

        voiceModule.startLiveSession()
        testScheduler.advanceUntilIdle()

        val state = voiceModule.state.value
        assertFalse(state.liveSessionActive)
        assertEquals(com.example.modules.voice.LiveSessionPhase.ERROR, state.sessionPhase)
        assertEquals(state.maxReconnectAttempts, state.reconnectAttempt)
        assertTrue(keyStore.hasApiKey("gemini"))

        val themeController = com.example.ui.theme.ThemeController(TestPrefsContext())
        assertEquals(com.example.ui.theme.ThemeMode.SYSTEM, themeController.state.value.mode)
        themeController.cycleThemeMode()
        assertEquals(com.example.ui.theme.ThemeMode.DARK, themeController.state.value.mode)
        themeController.cycleThemeMode()
        assertEquals(com.example.ui.theme.ThemeMode.LIGHT, themeController.state.value.mode)
    }

    @Test
    fun `om guardian enrolls owner voice and passes owner speech while dropping background or non-owner audio`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val prefsContext = TestPrefsContext()
        val ownerVoice = com.example.modules.ownervoice.OwnerVoiceModule(
            context = prefsContext,
            dispatcher = dispatcher,
            enablePlatformMic = false,
        )

        val ownerSamples = synthToneWaveform(
            sampleCount = 16_000,
            frequenciesHz = floatArrayOf(140f, 560f, 1400f),
            weights = floatArrayOf(0.55f, 0.30f, 0.15f),
            amplitude = 0.35f,
            modulateEnvelope = true,
        )
        val ownerChunk = ownerSamples.copyOfRange(0, 1_280)
        val nonOwnerChunk = synthToneWaveform(
            sampleCount = 1_280,
            frequenciesHz = floatArrayOf(295f, 2700f, 3900f),
            weights = floatArrayOf(0.25f, 0.45f, 0.30f),
            amplitude = 0.35f,
            modulateEnvelope = false,
        )
        val silentHumChunk = synthToneWaveform(
            sampleCount = 1_280,
            frequenciesHz = floatArrayOf(60f),
            weights = floatArrayOf(1.0f),
            amplitude = 0.002f,
            modulateEnvelope = false,
        )

        assertTrue(ownerVoice.enrollFromSamples(ownerSamples))
        assertTrue(ownerVoice.state.value.guardianEnabled)
        assertTrue(ownerVoice.state.value.isProfileEnrolled)

        val ownerEval = ownerVoice.evaluateFrame(ownerChunk)
        assertTrue(ownerEval.passed)
        assertEquals(com.example.modules.ownervoice.OwnerGateDecision.PASS, ownerEval.decision)
        assertTrue(ownerEval.matchScore >= ownerVoice.state.value.matchThreshold)

        val silentEval = ownerVoice.evaluateFrame(silentHumChunk)
        assertFalse(silentEval.passed)
        assertEquals(com.example.modules.ownervoice.OwnerGateDecision.DROP_FLUSH, silentEval.decision)

        ownerVoice.setThreshold(0.86f)
        val nonOwnerEval = ownerVoice.evaluateFrame(nonOwnerChunk)
        assertFalse(nonOwnerEval.passed)
        assertEquals(com.example.modules.ownervoice.OwnerGateDecision.DROP_FLUSH, nonOwnerEval.decision)

        // Verify VoiceModule respects DROP_FLUSH for spoken input without hitting Gemini or breaking ConnectionManager
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyValidMockKey12345")
        }
        val provider = FakeAiProvider()
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = TestPrefsContext(),
            keyStore = keyStore,
            provider = provider,
        )
        connectionManager.ensureConnectedOrRecover()
        testScheduler.advanceUntilIdle()

        val characterModule = com.example.modules.character.CharacterModule(dispatcher = dispatcher)
        val voiceModule = com.example.modules.voice.VoiceModule(
            context = TestPrefsContext(),
            connectionManager = connectionManager,
            characterModule = characterModule,
            dispatcher = dispatcher,
            enablePlatformSpeechApis = false,
            ownerVoiceModule = ownerVoice,
        )

        // Last Om decision is DROP_FLUSH -> voice prompt must be flushed safely
        voiceModule.submitVoicePrompt("Random TV dialog", fromVoiceInput = true)
        testScheduler.advanceUntilIdle()
        assertEquals(0, provider.generateAttempts)
        assertTrue(voiceModule.state.value.statusNote.contains("Om Guardian"))
        assertTrue(connectionManager.state.value.status is com.example.core.ai.ConnectionStatus.Connected)

        // Evaluate owner frame -> PASS -> spoken prompt proceeds cleanly
        assertTrue(voiceModule.evaluateVoiceFrame(ownerChunk))
        voiceModule.submitVoicePrompt("Hello NEXIO", fromVoiceInput = true)
        testScheduler.advanceUntilIdle()
        assertEquals(1, provider.generateAttempts)

        // Profile persistence & reset check
        val reloaded = com.example.modules.ownervoice.OwnerVoiceModule(
            context = prefsContext,
            dispatcher = dispatcher,
            enablePlatformMic = false,
        )
        assertTrue(reloaded.state.value.isProfileEnrolled)
        assertTrue(reloaded.state.value.guardianEnabled)

        reloaded.resetVerification()
        assertFalse(reloaded.state.value.isProfileEnrolled)
        assertFalse(reloaded.state.value.guardianEnabled)
        assertTrue(reloaded.shouldAllowSpokenPrompt())
    }

    private fun synthToneWaveform(
        sampleCount: Int,
        frequenciesHz: FloatArray,
        weights: FloatArray,
        amplitude: Float,
        modulateEnvelope: Boolean,
    ): ShortArray {
        val sampleRate = 16_000.0
        return ShortArray(sampleCount) { idx ->
            val t = idx / sampleRate
            var sample = 0.0
            for (i in frequenciesHz.indices) {
                sample += kotlin.math.sin(2.0 * kotlin.math.PI * frequenciesHz[i] * t) * weights[i]
            }
            val env = if (modulateEnvelope) {
                0.55 + 0.45 * kotlin.math.sin(2.0 * kotlin.math.PI * 3.5 * t)
            } else {
                1.0
            }
            val scaled = (sample * amplitude * env * 32767.0).toInt().coerceIn(-32767, 32767)
            scaled.toShort()
        }
    }

    @Test
    fun `phone control and screen understanding enforce explicit consent and isolate denials`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyValidMockKey12345")
        }
        val provider = FakeAiProvider()
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = TestPrefsContext(),
            keyStore = keyStore,
            provider = provider,
        )
        connectionManager.ensureConnectedOrRecover()
        testScheduler.advanceUntilIdle()

        val automation = com.example.modules.automation.AutomationModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
        )

        // Screen Understanding refuses analysis cleanly before consent without hitting Gemini or breaking key
        automation.updateScreenContextPrompt("Summarize current order status")
        automation.analyzeScreenContext()
        testScheduler.advanceUntilIdle()
        assertEquals(0, provider.generateAttempts)
        assertTrue(automation.state.value.screenState.isolatedError?.contains("consent", ignoreCase = true) == true)

        // Denied consent updates cleanly without crash
        automation.onMediaProjectionConsentResult(granted = false, systemAvailable = true)
        assertEquals(
            com.example.modules.automation.ScreenConsentStatus.DENIED,
            automation.state.value.screenState.consentStatus,
        )

        // Granted consent allows on-demand screen context analysis
        automation.onMediaProjectionConsentResult(granted = true, systemAvailable = true)
        automation.analyzeScreenContext()
        testScheduler.advanceUntilIdle()
        assertEquals(1, provider.generateAttempts)
        assertTrue(automation.state.value.screenState.lastSummary.isNotBlank())

        // Phone control prepares confirmation before execution
        automation.preparePhoneAction(
            com.example.modules.automation.PhoneActionRequest(
                type = com.example.modules.automation.PhoneActionType.SET_ALARM,
                title = "Set 07:00 AM Alarm",
                summary = "Alarm at 7 AM",
                permissionNote = "SET_ALARM confirmation",
            ),
        )
        assertTrue(automation.state.value.pendingPhoneAction != null)
        automation.dismissPendingPhoneAction()
        assertTrue(automation.state.value.pendingPhoneAction == null)
        assertEquals(
            "https://www.google.com/search?q=nexio",
            com.example.modules.automation.PhoneActionIntentHelper.validateHttpsUrl("nexio"),
        )
    }

    @Test
    fun `multi-step agent runs understand plan ask-permission execute verify report and ecosystem confirmation`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyValidMockKey12345")
        }
        val provider = FakeAiProvider()
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = TestPrefsContext(),
            keyStore = keyStore,
            provider = provider,
        )
        val agent = com.example.modules.taskagent.TaskAgentModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
        )

        agent.enqueueTask("Prepare morning schedule")
        testScheduler.advanceUntilIdle()

        val awaiting = agent.state.value.tasks.first()
        assertEquals(com.example.modules.taskagent.AgentStage.ASK_PERMISSION, awaiting.currentStage)
        assertEquals(com.example.modules.taskagent.AgentTaskStatus.AWAITING_PERMISSION, awaiting.status)
        assertFalse(awaiting.permissionGranted)

        // Pause and resume while awaiting permission preserves task safely
        agent.pauseTask(awaiting.id)
        assertEquals(com.example.modules.taskagent.AgentTaskStatus.PAUSED, agent.state.value.tasks.first().status)
        agent.resumeTask(awaiting.id)
        assertEquals(
            com.example.modules.taskagent.AgentTaskStatus.AWAITING_PERMISSION,
            agent.state.value.tasks.first().status,
        )

        // Approve -> advances through EXECUTE -> VERIFY -> REPORT cleanly
        agent.approvePermission(awaiting.id)
        testScheduler.advanceUntilIdle()

        val completed = agent.state.value.tasks.first()
        assertEquals(com.example.modules.taskagent.AgentStage.REPORT, completed.currentStage)
        assertEquals(com.example.modules.taskagent.AgentTaskStatus.COMPLETED, completed.status)
        assertTrue(completed.executedStepsCount >= 1)
        assertTrue(!completed.finalReport.isNullOrBlank())

        // Ecosystem drafting & confirmation check
        val automation = com.example.modules.automation.AutomationModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
        )
        automation.updateEcosystemTopic(
            com.example.modules.automation.EcosystemPlatform.WHATSAPP_TELEGRAM,
            "Meeting moved to 5 PM",
        )
        automation.generateEcosystemDraft(com.example.modules.automation.EcosystemPlatform.WHATSAPP_TELEGRAM)
        testScheduler.advanceUntilIdle()
        automation.requestEcosystemConfirmation(com.example.modules.automation.EcosystemPlatform.WHATSAPP_TELEGRAM)
        assertTrue(automation.state.value.pendingEcosystemLaunch != null)
        automation.confirmEcosystemPreview(
            com.example.modules.automation.EcosystemPlatform.WHATSAPP_TELEGRAM,
            confirmed = true,
            launchResultNote = "Confirmed share intent",
        )
        assertTrue(automation.state.value.pendingEcosystemLaunch == null)
    }

    @Test
    fun `glb model loader parses valid binary gltf 2_0 geometry and rejects corrupted bytes cleanly`() {
        val invalid = com.example.modules.character.GlbModelLoader.parseBytes(byteArrayOf(1, 2, 3, 4))
        assertTrue(invalid is com.example.modules.character.GlbLoadResult.Failure)

        // Minimal valid glTF 2.0 binary triangle
        val verts = floatArrayOf(0f, 1f, 0f, -1f, -1f, 0f, 1f, -1f, 0f)
        val indices = shortArrayOf(0, 1, 2)
        val binBuf = java.nio.ByteBuffer.allocate(verts.size * 4 + indices.size * 2 + 2)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        verts.forEach { binBuf.putFloat(it) }
        indices.forEach { binBuf.putShort(it) }
        binBuf.putShort(0) // 4-byte alignment padding
        val binBytes = binBuf.array()

        val rawJson = """{"asset":{"version":"2.0"},"meshes":[{"name":"TestTri","primitives":[{"attributes":{"POSITION":0},"indices":1}]}],"buffers":[{"byteLength":${binBytes.size}}],"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":6}],"accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},{"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}]}"""
        val jsonPad = (4 - (rawJson.toByteArray().size % 4)) % 4
        val jsonBytes = (rawJson + " ".repeat(jsonPad)).toByteArray(Charsets.UTF_8)

        val totalLen = 12 + 8 + jsonBytes.size + 8 + binBytes.size
        val glbBuf = java.nio.ByteBuffer.allocate(totalLen).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        glbBuf.putInt(0x46546C67)
        glbBuf.putInt(2)
        glbBuf.putInt(totalLen)
        glbBuf.putInt(jsonBytes.size)
        glbBuf.putInt(0x4E4F534A)
        glbBuf.put(jsonBytes)
        glbBuf.putInt(binBytes.size)
        glbBuf.putInt(0x004E4942)
        glbBuf.put(binBytes)

        val parsed = com.example.modules.character.GlbModelLoader.parseBytes(glbBuf.array())
        assertTrue(parsed is com.example.modules.character.GlbLoadResult.Success)
        val mesh = (parsed as com.example.modules.character.GlbLoadResult.Success).mesh
        assertEquals("TestTri", mesh.modelName)
        assertEquals(1, mesh.renderedTriangleCount)
        assertEquals(3, mesh.sourceVertexCount)
    }

    @Test
    fun `offline mode fails fast preserving api key and entitlement persists across restarts`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val prefsCtx = TestPrefsContext()

        val entitlementFirst = EntitlementManager(prefsCtx)
        assertEquals(EntitlementTier.FREE, entitlementFirst.state.value.tier)
        assertFalse(entitlementFirst.state.value.adsEnabled)
        entitlementFirst.setProPreviewEnabled(true)

        val entitlementRestored = EntitlementManager(prefsCtx)
        assertEquals(EntitlementTier.PRO, entitlementRestored.state.value.tier)
        assertFalse(entitlementRestored.state.value.adsEnabled)

        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyOfflineSafeKey1234567890")
        }
        val provider = FakeAiProvider()
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = prefsCtx,
            keyStore = keyStore,
            provider = provider,
        )
        assertTrue(connectionManager.ensureConnectedOrRecover())
        assertTrue(connectionManager.state.value.isReady)

        val chatModule = com.example.modules.chat.ChatModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
        )

        // Transition offline -> fail fast without burning retries or losing the stored API key
        connectionManager.setNetworkAvailability(false)
        assertFalse(connectionManager.state.value.isNetworkAvailable)
        assertFalse(connectionManager.state.value.isReady)
        assertTrue(connectionManager.state.value.status is com.example.core.ai.ConnectionStatus.DegradedOrError)
        assertTrue(keyStore.hasApiKey("gemini"))

        chatModule.sendMessage("Test offline")
        testScheduler.advanceUntilIdle()
        assertEquals(0, provider.generateAttempts)
        assertTrue(keyStore.hasApiKey("gemini"))
        val errorBubble = chatModule.state.value.messages.last()
        assertEquals(com.example.modules.chat.ChatRole.ERROR, errorBubble.role)
        assertEquals("Test offline", errorBubble.retryPrompt)

        // Network returns -> retry succeeds cleanly and restores Connected state
        connectionManager.setNetworkAvailability(true)
        chatModule.retryLastPrompt(errorBubble)
        testScheduler.advanceUntilIdle()
        assertEquals(1, provider.generateAttempts)
        assertEquals(com.example.modules.chat.ChatRole.ASSISTANT, chatModule.state.value.messages.last().role)
        assertTrue(connectionManager.state.value.isReady)
    }

    @Test
    fun `backgrounding and mic revocation clean active states without losing history or api key`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val prefsCtx = TestPrefsContext()
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyLifecycleSafeKey12345678")
        }
        val provider = FakeAiProvider()
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = prefsCtx,
            keyStore = keyStore,
            provider = provider,
        )
        val characterModule = com.example.modules.character.CharacterModule(dispatcher = dispatcher)
        val ownerVoice = com.example.modules.ownervoice.OwnerVoiceModule(
            context = prefsCtx,
            dispatcher = dispatcher,
            enablePlatformMic = false,
        )
        val ownerSamples = synthToneWaveform(
            sampleCount = 16_000,
            frequenciesHz = floatArrayOf(140f, 560f, 1400f),
            weights = floatArrayOf(0.55f, 0.30f, 0.15f),
            amplitude = 0.35f,
            modulateEnvelope = true,
        )
        assertTrue(ownerVoice.enrollFromSamples(ownerSamples))

        val voiceModule = com.example.modules.voice.VoiceModule(
            context = prefsCtx,
            connectionManager = connectionManager,
            characterModule = characterModule,
            dispatcher = dispatcher,
            enablePlatformSpeechApis = false,
            ownerVoiceModule = ownerVoice,
        )

        voiceModule.updateMicPermission(true)
        voiceModule.startLiveSession()
        testScheduler.advanceUntilIdle()
        voiceModule.submitVoicePrompt("Hello NEXIO", fromVoiceInput = false)
        testScheduler.advanceUntilIdle()

        assertTrue(voiceModule.state.value.liveSessionActive)
        assertEquals(2, voiceModule.state.value.liveTurns.size)

        // Revoking mic permission cleanly resets permission flag without dropping turns or API key
        voiceModule.updateMicPermission(false)
        assertFalse(voiceModule.state.value.hasMicPermission)
        assertFalse(voiceModule.state.value.isListening)
        assertTrue(keyStore.hasApiKey("gemini"))

        // True backgrounding pauses active live session / owner sampling safely while retaining history & profile
        voiceModule.onAppBackgrounded()
        ownerVoice.onAppBackgrounded()
        assertFalse(voiceModule.state.value.liveSessionActive)
        assertEquals(com.example.modules.voice.LiveSessionPhase.IDLE, voiceModule.state.value.sessionPhase)
        assertEquals(2, voiceModule.state.value.liveTurns.size)
        assertEquals(com.example.modules.ownervoice.OwnerEnrollmentStatus.ENROLLED, ownerVoice.state.value.enrollmentStatus)
        assertTrue(keyStore.hasApiKey("gemini"))
    }

    @Test
    fun `rapid duplicate taps and empty invalid api keys remain idempotent and isolated`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val prefsCtx = TestPrefsContext()
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyPrimaryValidKey1234567890")
        }
        val provider = FakeAiProvider()
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = prefsCtx,
            keyStore = keyStore,
            provider = provider,
        )

        // Blank / too-short invalid key never erases previously stored valid key
        val invalidSave = connectionManager.saveApiKey("   ", testImmediately = false)
        assertTrue(invalidSave.isFailure)
        assertEquals("AIzaSyPrimaryValidKey1234567890", keyStore.getApiKey("gemini"))

        val taskAgent = com.example.modules.taskagent.TaskAgentModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
        )
        taskAgent.enqueueTask("Check morning schedule")
        testScheduler.advanceUntilIdle()

        val taskId = taskAgent.state.value.tasks.first().id
        val checkpointsBeforeApprove = taskAgent.state.value.tasks.first().checkpoints.size

        // Rapid double-tap on Approve & Execute must record only one ASK_PERMISSION checkpoint
        taskAgent.approvePermission(taskId)
        taskAgent.approvePermission(taskId)
        val afterDoubleApprove = taskAgent.state.value.tasks.first()
        assertEquals(
            1,
            afterDoubleApprove.checkpoints.count { it.stage == com.example.modules.taskagent.AgentStage.ASK_PERMISSION },
        )
        assertTrue(afterDoubleApprove.checkpoints.size >= checkpointsBeforeApprove + 1)

        // Rapid double-tap on Stop must record only one "Stopped safely by user." checkpoint
        taskAgent.stopTask(taskId)
        taskAgent.stopTask(taskId)
        val stoppedTask = taskAgent.state.value.tasks.first()
        assertEquals(com.example.modules.taskagent.AgentTaskStatus.STOPPED, stoppedTask.status)
        assertEquals(1, stoppedTask.checkpoints.count { it.summary == "Stopped safely by user." })
    }

    @Test
    fun `legacy gemini 2_x model preferences migrate cleanly and unavailable 404 models auto fallback`() = runTest {
        val prefsCtx = TestPrefsContext()
        // Simulate legacy saved model from an older version
        prefsCtx.getSharedPreferences("nexio_connection_prefs", android.content.Context.MODE_PRIVATE)
            .edit()
            .putString("selected_model_id", "gemini-2.5-flash")
            .apply()

        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyValidMockKey12345")
        }

        val realClient = GeminiApiClient()
        val optionIds = realClient.supportedModels.map { it.id }
        assertTrue("gemini-4-hydrogen" in optionIds)
        assertTrue("gemini-3.8-flash" in optionIds)
        assertTrue("gemini-3.5-flash-lite" in optionIds)
        assertTrue("gemini-4-neon" in optionIds)
        assertFalse("gemini-2.5-flash" in optionIds)
        assertFalse("gemini-2.0-flash" in optionIds)

        val connectionManager = com.example.core.ai.ConnectionManager(
            context = prefsCtx,
            keyStore = keyStore,
            provider = realClient,
        )
        // Outdated saved preference automatically migrates to current default model
        assertEquals("gemini-4-hydrogen", connectionManager.state.value.selectedModelId)

        // Verify HTTP 404 on an unavailable model falls back cleanly to a current default
        val requestedUrls = mutableListOf<String>()
        val fallbackInterceptor = Interceptor { chain ->
            val req = chain.request()
            requestedUrls.add(req.url.encodedPath)
            if (req.url.encodedPath.contains("gemini-4-neon")) {
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found")
                    .body("""{"error":{"status":"NOT_FOUND","message":"Model unavailable"}}""".toResponseBody("application/json".toMediaType()))
                    .build()
            } else {
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"candidates":[{"content":{"parts":[{"text":"Fallback reply ok."}]}}]}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
        }
        val mockProvider = GeminiApiClient(
            baseUrl = "https://mock.local",
            httpClient = OkHttpClient.Builder().addInterceptor(fallbackInterceptor).build(),
        )
        val fallbackManager = com.example.core.ai.ConnectionManager(
            context = prefsCtx,
            keyStore = keyStore,
            provider = mockProvider,
        )
        fallbackManager.selectModel("gemini-4-neon")
        val genResult = fallbackManager.generateContent("Hello NEXIO")
        assertTrue(genResult is com.example.core.ai.AiGenerationResult.Success)
        assertEquals("gemini-4-hydrogen", (genResult as com.example.core.ai.AiGenerationResult.Success).modelId)
        assertEquals("gemini-4-hydrogen", fallbackManager.state.value.selectedModelId)
        assertEquals(2, requestedUrls.size)
        assertTrue(keyStore.hasApiKey("gemini"))
    }

    @Test
    fun `transient chat errors keep active connection ready while reporting clear key test diagnostics`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val prefsCtx = TestPrefsContext()
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyValidPrimaryKey123456789")
        }
        val provider = FakeAiProvider(
            failFirstGenerateCalls = 1,
            retryableError = AiError.Timeout("Request timed out briefly"),
        )
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = prefsCtx,
            keyStore = keyStore,
            provider = provider,
        )

        // Blank input -> MissingApiKey feedback without erasing stored valid key
        val blankSave = connectionManager.saveApiKey("   ", testImmediately = false)
        assertTrue(blankSave.isFailure)
        val blankStatus = connectionManager.state.value.status as com.example.core.ai.ConnectionStatus.DegradedOrError
        assertTrue(blankStatus.error is AiError.MissingApiKey)
        assertEquals("AIzaSyValidPrimaryKey123456789", keyStore.getApiKey("gemini"))

        // Short input -> InvalidApiKey feedback without erasing stored valid key
        val shortSave = connectionManager.saveApiKey("short", testImmediately = false)
        assertTrue(shortSave.isFailure)
        val shortStatus = connectionManager.state.value.status as com.example.core.ai.ConnectionStatus.DegradedOrError
        assertTrue(shortStatus.error is AiError.InvalidApiKey)
        assertEquals("AIzaSyValidPrimaryKey123456789", keyStore.getApiKey("gemini"))

        // Establish healthy connection
        assertTrue(connectionManager.ensureConnectedOrRecover())
        assertTrue(connectionManager.state.value.isReady)

        // Single transient Timeout in ChatModule produces Retry bubble WITHOUT dropping Connected status
        val chatModule = com.example.modules.chat.ChatModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
        )
        chatModule.sendMessage("Namaste NEXIO")
        testScheduler.advanceUntilIdle()

        val errBubble = chatModule.state.value.messages.last()
        assertEquals(com.example.modules.chat.ChatRole.ERROR, errBubble.role)
        assertEquals("Namaste NEXIO", errBubble.retryPrompt)
        assertTrue(connectionManager.state.value.status is com.example.core.ai.ConnectionStatus.Connected)
        assertTrue(connectionManager.state.value.isReady)

        // Retry succeeds cleanly
        chatModule.retryLastPrompt(errBubble)
        testScheduler.advanceUntilIdle()
        assertEquals(com.example.modules.chat.ChatRole.ASSISTANT, chatModule.state.value.messages.last().role)
        assertTrue(connectionManager.state.value.isReady)
    }

    @Test
    fun `accessibility parser redacts sensitive fields and computes scroll gestures safely`() {
        assertTrue(com.example.modules.automation.AccessibilityNodeParser.isSensitiveField(true, "input"))
        assertTrue(com.example.modules.automation.AccessibilityNodeParser.isSensitiveField(false, "Enter OTP code"))
        assertFalse(com.example.modules.automation.AccessibilityNodeParser.isSensitiveField(false, "Send Message"))

        val nodes = listOf(
            com.example.modules.automation.CapturedUiNode(
                index = 0,
                text = "",
                contentDescription = "",
                className = "EditText",
                clickable = true,
                scrollable = false,
                boundsCenterX = 200,
                boundsCenterY = 300,
                isSensitivePassword = true,
            ),
            com.example.modules.automation.CapturedUiNode(
                index = 1,
                text = "Continue",
                contentDescription = "Continue button",
                className = "Button",
                clickable = true,
                scrollable = false,
                boundsCenterX = 500,
                boundsCenterY = 900,
                isSensitivePassword = false,
            ),
        )
        val summary = com.example.modules.automation.AccessibilityNodeParser.formatStructuredContext(
            packageName = "com.demo.app",
            nodes = nodes,
            redactionCount = 1,
        )
        assertTrue(summary.contains("[REDACTED SECURE FIELD]"))
        assertTrue(summary.contains("Continue [tap]"))

        val matched = com.example.modules.automation.AccessibilityNodeParser.findBestMatchingNode(nodes, "continue")
        assertEquals(1, matched?.index)

        val downSwipe = com.example.modules.automation.AccessibilityNodeParser.buildScrollCoordinates(
            direction = com.example.modules.automation.ScrollDirection.DOWN,
            widthPx = 1080,
            heightPx = 2400,
        )
        val upSwipe = com.example.modules.automation.AccessibilityNodeParser.buildScrollCoordinates(
            direction = com.example.modules.automation.ScrollDirection.UP,
            widthPx = 1080,
            heightPx = 2400,
        )
        assertTrue(downSwipe[1] > downSwipe[3]) // finger moves bottom -> top
        assertTrue(upSwipe[1] < upSwipe[3])     // finger moves top -> bottom
    }

    @Test
    fun `automation accessibility actions require confirmation and emergency stop isolates safely`() = runTest {
        com.example.modules.automation.AccessibilityBridge.resumeActions()
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val prefsCtx = TestPrefsContext()
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyValidPrimaryKey123456789")
        }
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = prefsCtx,
            keyStore = keyStore,
            provider = FakeAiProvider(),
        )
        assertTrue(connectionManager.ensureConnectedOrRecover())

        val automation = com.example.modules.automation.AutomationModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
        )

        // 1. Permission required blocks preparing UI actions
        automation.refreshAccessibilityAvailability(false)
        assertEquals(
            com.example.modules.automation.AccessibilityStatus.PERMISSION_REQUIRED,
            automation.state.value.screenState.accessibilityStatus,
        )
        automation.prepareUiAction(com.example.modules.automation.UiActionRequest.Scroll(com.example.modules.automation.ScrollDirection.DOWN))
        assertEquals(null, automation.state.value.screenState.pendingUiAction)
        assertTrue(automation.state.value.screenState.isolatedError?.contains("Permission Required") == true)

        // 2. Enabled accessibility allows on-demand screen read and confirmation-gated execution
        automation.refreshAccessibilityAvailability(true)
        assertEquals(
            com.example.modules.automation.AccessibilityStatus.ENABLED,
            automation.state.value.screenState.accessibilityStatus,
        )
        automation.readScreenOnDemand(
            snapshotOverride = com.example.modules.automation.ScreenSnapshot(
                packageName = "com.example.demo",
                nodes = emptyList(),
                redactionCount = 2,
                summaryText = "App: com.example.demo | Elements: 1 | Redacted: 2\n- Submit [tap]",
            ),
        )
        assertEquals(2, automation.state.value.screenState.redactedFieldCount)
        assertTrue(automation.state.value.screenState.capturedScreenContext.contains("Submit [tap]"))

        var executedCount = 0
        automation.prepareUiAction(com.example.modules.automation.UiActionRequest.ClickNode("Submit"))
        assertTrue(automation.state.value.screenState.pendingUiAction != null)

        // Cancel / Stop in confirmation dialog prevents execution
        automation.confirmAndExecuteUiAction(confirmed = false) { _, cb ->
            executedCount++
            cb(true, "Should not run")
        }
        assertEquals(0, executedCount)
        assertEquals(null, automation.state.value.screenState.pendingUiAction)

        // Confirmed execution runs once
        automation.prepareUiAction(
            com.example.modules.automation.UiActionRequest.Navigate(com.example.modules.automation.NavigationAction.BACK),
        )
        automation.confirmAndExecuteUiAction(confirmed = true) { _, cb ->
            executedCount++
            cb(true, "Executed Back.")
        }
        assertEquals(1, executedCount)
        assertEquals("Executed Back.", automation.state.value.screenState.lastUiActionOutcome)

        // 3. Emergency Stop pauses actions, clears pending dialog, and never drops Gemini connection
        automation.prepareUiAction(com.example.modules.automation.UiActionRequest.Scroll(com.example.modules.automation.ScrollDirection.UP))
        assertTrue(automation.state.value.screenState.pendingUiAction != null)
        automation.emergencyStopAccessibility()
        assertEquals(null, automation.state.value.screenState.pendingUiAction)
        assertEquals(
            com.example.modules.automation.AccessibilityStatus.PAUSED,
            automation.state.value.screenState.accessibilityStatus,
        )
        automation.prepareUiAction(com.example.modules.automation.UiActionRequest.Scroll(com.example.modules.automation.ScrollDirection.UP))
        assertEquals(null, automation.state.value.screenState.pendingUiAction)
        assertTrue(connectionManager.state.value.isReady)

        // Resume restores Enabled state cleanly
        automation.resumeAccessibilityActions(systemAccessibilityEnabled = true)
        assertEquals(
            com.example.modules.automation.AccessibilityStatus.ENABLED,
            automation.state.value.screenState.accessibilityStatus,
        )
    }

    @Test
    fun `task agent parses screen goals verifies updated screen state and isolates failed or rejected steps`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyValidPrimaryKey123456789")
        }
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = TestPrefsContext(),
            keyStore = keyStore,
            provider = FakeAiProvider(),
        )
        assertTrue(connectionManager.ensureConnectedOrRecover())

        // Fake environment that updates screen snapshot after each successful UI action
        var screenVersion = 0
        var a11yEnabled = true
        var failClick = false
        var freezeScreen = false
        val fakeEnv = object : com.example.modules.taskagent.AgentActionEnvironment {
            override fun isAccessibilityEnabled(): Boolean = a11yEnabled
            override fun isAccessibilityPaused(): Boolean = false
            override fun captureScreen(): Result<com.example.modules.automation.ScreenSnapshot> {
                val pkg = if (screenVersion >= 2) "com.android.settings" else "com.example.launcher"
                val text = when (screenVersion) {
                    0 -> "Home\n- Wi-Fi\n- Scroll for more"
                    1 -> "Home Scrolled\n- Settings [tap]"
                    else -> "Settings\n- Network & internet"
                }
                return Result.success(
                    com.example.modules.automation.ScreenSnapshot(
                        packageName = pkg,
                        nodes = listOf(
                            com.example.modules.automation.CapturedUiNode(
                                index = 0,
                                text = text,
                                contentDescription = "",
                                className = "TextView",
                                clickable = true,
                                scrollable = false,
                                boundsCenterX = 200,
                                boundsCenterY = 400,
                            ),
                        ),
                        redactionCount = 0,
                        summaryText = text,
                    ),
                )
            }

            override fun executeUiAction(
                request: com.example.modules.automation.UiActionRequest,
                onResult: (Boolean, String) -> Unit,
            ) {
                if (failClick && request is com.example.modules.automation.UiActionRequest.ClickNode) {
                    onResult(false, "No matching non-sensitive element found for \"${request.queryText}\".")
                    return
                }
                if (!freezeScreen) {
                    screenVersion++
                }
                onResult(true, "Executed $request")
            }
        }

        val agent = com.example.modules.taskagent.TaskAgentModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
            actionEnvironment = fakeEnv,
            stepPaceMs = 10L,
            postActionSettleMs = 10L,
        )

        // 1. Happy path: "Scroll down and tap Settings" -> 2 verified steps -> COMPLETED
        agent.enqueueTask("Scroll down and tap Settings")
        testScheduler.advanceUntilIdle()
        val planned = agent.state.value.tasks.first()
        assertTrue(planned.requiresAccessibility)
        assertEquals(2, planned.structuredSteps.size)
        assertEquals(com.example.modules.taskagent.AgentTaskStatus.AWAITING_PERMISSION, planned.status)

        agent.approvePermission(planned.id)
        testScheduler.advanceUntilIdle()
        val doneTask = agent.state.value.tasks.first { it.id == planned.id }
        assertEquals(com.example.modules.taskagent.AgentTaskStatus.COMPLETED, doneTask.status)
        assertEquals(2, doneTask.stepResults.count { it.verified })
        assertTrue(connectionManager.state.value.isReady)

        // 2. Permission rejected by user -> STOPPED safely with zero actions run
        val versionBeforeReject = screenVersion
        agent.enqueueTask("Tap Continue")
        testScheduler.advanceUntilIdle()
        val pendingReject = agent.state.value.tasks.first()
        agent.rejectPermission(pendingReject.id)
        assertEquals(com.example.modules.taskagent.AgentTaskStatus.STOPPED, agent.state.value.tasks.first().status)
        assertEquals(versionBeforeReject, screenVersion)
        assertTrue(connectionManager.state.value.isReady)

        // 3. Unchanged screen after action -> verification catches no change and stops safely
        freezeScreen = true
        agent.enqueueTask("Scroll down")
        testScheduler.advanceUntilIdle()
        val frozenTask = agent.state.value.tasks.first()
        agent.approvePermission(frozenTask.id)
        testScheduler.advanceUntilIdle()
        val frozenResult = agent.state.value.tasks.first { it.id == frozenTask.id }
        assertEquals(com.example.modules.taskagent.AgentTaskStatus.FAILED, frozenResult.status)
        assertFalse(frozenResult.stepResults.last().verified)
        assertTrue(frozenResult.finalReport?.contains("No UI or state change") == true)
        assertTrue(connectionManager.state.value.isReady)

        // 4. Missing Accessibility permission isolates failure without dropping Gemini connection
        freezeScreen = false
        a11yEnabled = false
        agent.enqueueTask("Read screen and tap Submit")
        testScheduler.advanceUntilIdle()
        val noPermTask = agent.state.value.tasks.first()
        agent.approvePermission(noPermTask.id)
        testScheduler.advanceUntilIdle()
        val noPermResult = agent.state.value.tasks.first { it.id == noPermTask.id }
        assertEquals(com.example.modules.taskagent.AgentTaskStatus.FAILED, noPermResult.status)
        assertTrue(noPermResult.finalReport?.contains("Accessibility permission required") == true)
        assertTrue(connectionManager.state.value.isReady)
    }

    @Test
    fun `character glb loader viewports and live voice expression hooks stay isolated and synced`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyValidPrimaryKey123456789")
        }
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = TestPrefsContext(),
            keyStore = keyStore,
            provider = FakeAiProvider(),
        )
        assertTrue(connectionManager.ensureConnectedOrRecover())

        val character = com.example.modules.character.CharacterModule(dispatcher = dispatcher)
        val voice = com.example.modules.voice.VoiceModule(
            context = TestPrefsContext(),
            connectionManager = connectionManager,
            characterModule = character,
            dispatcher = dispatcher,
            enablePlatformSpeechApis = false,
        )

        // Start Live Conversation -> Character settles in LISTENING
        voice.startLiveSession()
        testScheduler.advanceUntilIdle()
        assertTrue(voice.state.value.liveSessionActive)
        assertEquals(com.example.modules.character.CharacterExpression.LISTENING, character.state.value.expression)

        // Corrupt GLB load isolates cleanly into companion fallback without dropping Live session or Gemini API
        character.loadGlbBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03), label = "Broken.glb")
        assertTrue(character.state.value.assetSlot.fallbackActive)
        assertFalse(character.state.value.assetSlot.isAssetLoaded)
        assertTrue(character.state.value.moduleError?.contains("companion fallback", ignoreCase = true) == true)
        assertTrue(voice.state.value.liveSessionActive)
        assertTrue(connectionManager.state.value.isReady)

        // Valid GLB bytes load cleanly and preserve across Stage -> Floating Mini -> Side Docked switches
        val verts = floatArrayOf(0f, 1f, 0f, -1f, -1f, 0f, 1f, -1f, 0f)
        val indices = shortArrayOf(0, 1, 2)
        val binBuf = java.nio.ByteBuffer.allocate(verts.size * 4 + indices.size * 2 + 2)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        verts.forEach { binBuf.putFloat(it) }
        indices.forEach { binBuf.putShort(it) }
        binBuf.putShort(0)
        val binBytes = binBuf.array()
        val rawJson = """{"asset":{"version":"2.0"},"meshes":[{"name":"NexioMesh","primitives":[{"attributes":{"POSITION":0},"indices":1}]}],"buffers":[{"byteLength":${binBytes.size}}],"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":6}],"accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},{"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}]}"""
        val jsonPad = (4 - (rawJson.toByteArray().size % 4)) % 4
        val jsonBytes = (rawJson + " ".repeat(jsonPad)).toByteArray(Charsets.UTF_8)
        val totalLen = 12 + 8 + jsonBytes.size + 8 + binBytes.size
        val glbBuf = java.nio.ByteBuffer.allocate(totalLen).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        glbBuf.putInt(0x46546C67)
        glbBuf.putInt(2)
        glbBuf.putInt(totalLen)
        glbBuf.putInt(jsonBytes.size)
        glbBuf.putInt(0x4E4F534A)
        glbBuf.put(jsonBytes)
        glbBuf.putInt(binBytes.size)
        glbBuf.putInt(0x004E4942)
        glbBuf.put(binBytes)

        character.loadGlbBytes(glbBuf.array(), label = "NexioMesh.glb")
        assertTrue(character.state.value.assetSlot.isAssetLoaded)
        assertFalse(character.state.value.assetSlot.fallbackActive)
        assertEquals("NexioMesh", character.state.value.loadedMesh?.modelName)

        character.setViewportMode(com.example.modules.character.CharacterViewportMode.FLOATING_MINI)
        assertTrue(character.state.value.isMiniOverlayVisible)
        assertTrue(character.state.value.assetSlot.isAssetLoaded)
        character.setViewportMode(com.example.modules.character.CharacterViewportMode.SIDE_DOCKED)
        assertEquals(com.example.modules.character.CharacterViewportMode.SIDE_DOCKED, character.state.value.viewportMode)
        assertTrue(character.state.value.assetSlot.isAssetLoaded)
        assertTrue(voice.state.value.liveSessionActive)

        // Voice turn drives SPEAKING/lip-sync pulse then returns cleanly to LISTENING while Live session stays active
        voice.submitVoicePrompt("Say hello")
        testScheduler.advanceUntilIdle()
        assertEquals(com.example.modules.character.CharacterExpression.LISTENING, character.state.value.expression)
        assertEquals(0f, character.state.value.lipSyncLevel)

        // Stopping Live session returns character to FRIENDLY while preserving loaded GLB and background cleanup works
        voice.stopLiveSession()
        assertEquals(com.example.modules.character.CharacterExpression.FRIENDLY, character.state.value.expression)
        character.onAppBackgrounded()
        assertEquals(0f, character.state.value.lipSyncLevel)
        assertTrue(character.state.value.assetSlot.isAssetLoaded)
    }

    @Test
    fun `ecosystem modules gate via entitlement support presets and isolate launch or draft errors`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val prefsCtx = TestPrefsContext()
        val entitlements = EntitlementManager(prefsCtx)
        assertFalse(entitlements.hasAccess(FeatureGate.ECOSYSTEM_CONNECTORS))
        assertFalse(entitlements.state.value.adsEnabled)
        entitlements.setProPreviewEnabled(true)
        assertTrue(entitlements.hasAccess(FeatureGate.ECOSYSTEM_CONNECTORS))
        assertFalse(entitlements.state.value.adsEnabled)

        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyValidPrimaryKey123456789")
        }
        val failingProvider = FakeAiProvider(
            failFirstGenerateCalls = 1,
            retryableError = AiError.Timeout("Brief timeout"),
        )
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = prefsCtx,
            keyStore = keyStore,
            provider = failingProvider,
        )
        assertTrue(connectionManager.ensureConnectedOrRecover())

        val automation = com.example.modules.automation.AutomationModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
        )

        // YouTube URL, @channel, and search query routing
        assertEquals(
            "https://www.youtube.com/@NexioAi",
            com.example.modules.automation.PhoneActionIntentHelper.resolveYouTubeUrlString("@NexioAi", ""),
        )
        assertEquals(
            "https://youtu.be/dQw4w9WgXcQ",
            com.example.modules.automation.PhoneActionIntentHelper.resolveYouTubeUrlString("https://youtu.be/dQw4w9WgXcQ", ""),
        )
        assertEquals(
            "https://www.youtube.com/results?search_query=Kotlin+Compose",
            com.example.modules.automation.PhoneActionIntentHelper.resolveYouTubeUrlString("Kotlin Compose", ""),
        )

        // Failed draft isolates cleanly in errorNote without overwriting manual draft or dropping Gemini connection
        automation.selectEcosystemPreset(
            com.example.modules.automation.EcosystemPlatform.YOUTUBE,
            com.example.modules.automation.EcosystemActionPreset.YT_TITLE_CHAPTERS,
        )
        automation.updateEcosystemTopic(
            com.example.modules.automation.EcosystemPlatform.YOUTUBE,
            "Android 16 AI overview",
        )
        automation.generateEcosystemDraft(com.example.modules.automation.EcosystemPlatform.YOUTUBE)
        testScheduler.advanceUntilIdle()
        val ytSlotAfterFail = automation.state.value.ecosystemSlots.first {
            it.platform == com.example.modules.automation.EcosystemPlatform.YOUTUBE
        }
        assertTrue(ytSlotAfterFail.errorNote?.contains("Brief timeout") == true)
        assertTrue(connectionManager.state.value.isReady)

        // Next draft succeeds for Instagram Reel Script & WhatsApp Hinglish Reply
        automation.selectEcosystemPreset(
            com.example.modules.automation.EcosystemPlatform.INSTAGRAM,
            com.example.modules.automation.EcosystemActionPreset.IG_REEL_SCRIPT,
        )
        automation.updateEcosystemTopic(
            com.example.modules.automation.EcosystemPlatform.INSTAGRAM,
            "NEXIO voice demo",
        )
        automation.generateEcosystemDraft(com.example.modules.automation.EcosystemPlatform.INSTAGRAM)
        testScheduler.advanceUntilIdle()
        val igSlot = automation.state.value.ecosystemSlots.first {
            it.platform == com.example.modules.automation.EcosystemPlatform.INSTAGRAM
        }
        assertTrue(igSlot.preparedDraft.isNotBlank())
        assertEquals(null, igSlot.errorNote)

        // Confirmation required before WhatsApp/Telegram Share & ActivityNotFound failure stays isolated
        automation.selectEcosystemPreset(
            com.example.modules.automation.EcosystemPlatform.WHATSAPP_TELEGRAM,
            com.example.modules.automation.EcosystemActionPreset.CHAT_HINGLISH,
        )
        automation.updateEcosystemDraft(
            com.example.modules.automation.EcosystemPlatform.WHATSAPP_TELEGRAM,
            "Namaste! 5 PM call confirm hai.",
        )
        automation.requestEcosystemConfirmation(com.example.modules.automation.EcosystemPlatform.WHATSAPP_TELEGRAM)
        assertTrue(automation.state.value.pendingEcosystemLaunch != null)
        automation.confirmEcosystemPreview(
            platform = com.example.modules.automation.EcosystemPlatform.WHATSAPP_TELEGRAM,
            confirmed = true,
            launchResultNote = "No compatible app found on this device.",
            succeeded = false,
        )
        val chatSlot = automation.state.value.ecosystemSlots.first {
            it.platform == com.example.modules.automation.EcosystemPlatform.WHATSAPP_TELEGRAM
        }
        assertFalse(chatSlot.lastLaunchSucceeded)
        assertTrue(chatSlot.errorNote?.contains("No compatible app") == true)
        assertTrue(connectionManager.state.value.isReady)
    }

    @Test
    fun `voice and connection release cleans active sessions safely without breaking subsequent reuse`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val prefsCtx = TestPrefsContext()
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyReleaseTestKey1234567890")
        }
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = prefsCtx,
            keyStore = keyStore,
            provider = FakeAiProvider(),
        )
        assertTrue(connectionManager.ensureConnectedOrRecover())

        val character = com.example.modules.character.CharacterModule(dispatcher = dispatcher)
        val voice = com.example.modules.voice.VoiceModule(
            context = prefsCtx,
            connectionManager = connectionManager,
            characterModule = character,
            dispatcher = dispatcher,
            enablePlatformSpeechApis = false,
        )

        voice.startLiveSession()
        testScheduler.advanceUntilIdle()
        assertTrue(voice.state.value.liveSessionActive)

        // Release resets transient voice state & character lip-sync cleanly and remains reusable
        voice.release()
        assertFalse(voice.state.value.liveSessionActive)
        assertFalse(voice.state.value.ttsReady)
        assertEquals(com.example.modules.voice.LiveSessionPhase.IDLE, voice.state.value.sessionPhase)
        assertEquals(0f, character.state.value.lipSyncLevel)

        voice.startLiveSession()
        testScheduler.advanceUntilIdle()
        assertTrue(voice.state.value.liveSessionActive)
        voice.submitVoicePrompt("Re-verify after release")
        testScheduler.advanceUntilIdle()
        assertTrue(voice.state.value.lastReply.isNotBlank())

        connectionManager.release()
        assertTrue(keyStore.hasApiKey("gemini"))
    }
}

private class InMemoryApiKeyStore : com.example.core.security.ApiKeyStore {
    private val keys = mutableMapOf<String, String>()
    private val metas = mutableMapOf<String, com.example.core.security.StoredKeyMetadata>()

    override fun saveApiKey(providerId: String, rawKey: String): com.example.core.security.StoredKeyMetadata {
        keys[providerId] = rawKey
        val meta = com.example.core.security.StoredKeyMetadata(
            maskedPreview = AndroidKeystoreApiKeyStore.maskApiKey(rawKey),
            updatedAtMillis = 1000L,
            encryptionStandard = "TestVault",
        )
        metas[providerId] = meta
        return meta
    }

    override fun getApiKey(providerId: String): String? = keys[providerId]
    override fun getKeyMetadata(providerId: String): com.example.core.security.StoredKeyMetadata? = metas[providerId]
    override fun clearApiKey(providerId: String) {
        keys.remove(providerId)
        metas.remove(providerId)
    }
}

private class FakeAiProvider(
    private val failFirstGenerateCalls: Int = 0,
    private val failHealthChecks: Boolean = false,
    private val retryableError: AiError = AiError.NetworkUnavailable("Offline"),
) : com.example.core.ai.AiProvider {
    override val providerId = com.example.core.ai.AiProviderId.GEMINI
    override val supportedModels = listOf(
        com.example.core.ai.AiModelOption("gemini-4-hydrogen", "Gemini 4 Hydrogen", "Flagship"),
        com.example.core.ai.AiModelOption("gemini-3.8-flash", "Gemini 3.8 Flash", "Fast"),
        com.example.core.ai.AiModelOption("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite", "Lite"),
        com.example.core.ai.AiModelOption("gemini-4-neon", "Gemini 4 Neon", "Deep reasoning"),
    )
    var generateAttempts: Int = 0
        private set

    override suspend fun checkHealth(apiKey: String, preferredModelId: String): AiHealthResult =
        if (failHealthChecks) {
            AiHealthResult.Failure(retryableError)
        } else {
            AiHealthResult.Healthy(
                providerId = providerId,
                activeModel = preferredModelId,
                availableModels = listOf(preferredModelId),
                latencyMs = 25L,
            )
        }

    override suspend fun generateContent(
        apiKey: String,
        request: com.example.core.ai.AiGenerationRequest,
    ): com.example.core.ai.AiGenerationResult {
        generateAttempts++
        if (generateAttempts <= failFirstGenerateCalls) {
            return com.example.core.ai.AiGenerationResult.Failure(retryableError)
        }
        return com.example.core.ai.AiGenerationResult.Success(
            text = "Namaste! Live session active.",
            modelId = request.modelId,
            latencyMs = 42L,
        )
    }
}

private class TestPrefsContext : android.content.ContextWrapper(null) {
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


