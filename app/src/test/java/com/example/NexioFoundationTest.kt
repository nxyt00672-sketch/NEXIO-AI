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
    fun `entitlement manager defaults to free and unlocks via signed offline license`() {
        val validator = com.example.core.entitlement.LicenseValidator(
            publicKeyBytes = TestEd25519Signer.testPublicKey,
            clockMillis = { 1_700_000_000_000L },
        )
        val manager = EntitlementManager(
            licenseValidator = validator,
            clockMillis = { 1_700_000_000_000L },
        )
        val state = manager.state.value

        assertEquals(EntitlementTier.FREE, state.tier)
        assertFalse(state.adsEnabled)
        assertTrue(manager.hasAccess(FeatureGate.CORE_ASSISTANT))
        assertTrue(manager.hasAccess(FeatureGate.BASIC_LIVE))
        assertFalse(manager.hasAccess(FeatureGate.UNLIMITED_LIVE))
        assertFalse(manager.hasAccess(FeatureGate.GIRLFRIEND_MODE))
        assertFalse(manager.hasAccess(FeatureGate.SCREEN_READING))
        assertFalse(manager.hasAccess(FeatureGate.VIDEO_SYSTEM_AUDIO))
        assertFalse(manager.hasAccess(FeatureGate.VOICE_3D_AVATAR))
        assertFalse(manager.hasAccess(FeatureGate.MULTI_STEP_AUTOMATIONS))

        val signedCode = TestEd25519Signer.signLicenseCode("""{"tier":"PREMIUM","exp":"2026-12-31"}""")
        val res = manager.activateLicenseCode(signedCode)
        assertTrue(res is com.example.core.entitlement.LicenseValidationResult.Valid)
        assertEquals(EntitlementTier.PRO, manager.state.value.tier)
        assertFalse(manager.state.value.adsEnabled)
        assertTrue(manager.hasAccess(FeatureGate.UNLIMITED_LIVE))
        assertTrue(manager.hasAccess(FeatureGate.GIRLFRIEND_MODE))
        assertTrue(manager.hasAccess(FeatureGate.SCREEN_READING))
        assertTrue(manager.hasAccess(FeatureGate.VIDEO_SYSTEM_AUDIO))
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
            failFirstGenerateCalls = 4,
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

        val fixedNow = 1_700_000_000_000L
        val testValidator = com.example.core.entitlement.LicenseValidator(
            publicKeyBytes = TestEd25519Signer.testPublicKey,
            clockMillis = { fixedNow },
        )
        val entitlementFirst = EntitlementManager(
            context = prefsCtx,
            licenseValidator = testValidator,
            clockMillis = { fixedNow },
        )
        assertEquals(EntitlementTier.FREE, entitlementFirst.state.value.tier)
        assertFalse(entitlementFirst.state.value.adsEnabled)
        val code = TestEd25519Signer.signLicenseCode("PREMIUM|2027-06-01")
        assertTrue(entitlementFirst.activateLicenseCode(code) is com.example.core.entitlement.LicenseValidationResult.Valid)

        val entitlementRestored = EntitlementManager(
            context = prefsCtx,
            licenseValidator = testValidator,
            clockMillis = { fixedNow },
        )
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

        // True backgrounding pauses active live session when backgroundLiveEnabled is disabled while retaining history & profile
        voiceModule.setBackgroundLiveEnabled(false)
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
        val fixedNow = 1_700_000_000_000L
        val entitlements = EntitlementManager(
            context = prefsCtx,
            licenseValidator = com.example.core.entitlement.LicenseValidator(
                publicKeyBytes = TestEd25519Signer.testPublicKey,
                clockMillis = { fixedNow },
            ),
            clockMillis = { fixedNow },
        )
        assertFalse(entitlements.hasAccess(FeatureGate.ECOSYSTEM_CONNECTORS))
        assertFalse(entitlements.state.value.adsEnabled)
        val code = TestEd25519Signer.signLicenseCode("""{"tier":"PREMIUM","exp":"2028-01-01"}""")
        assertTrue(entitlements.activateLicenseCode(code) is com.example.core.entitlement.LicenseValidationResult.Valid)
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

    @Test
    fun `gemini model normalization upgrades legacy prefixed ids and filters embedding models`() = runTest {
        assertEquals("gemini-4-hydrogen", GeminiApiClient.normalizeModelId("models/gemini-4-hydrogen"))
        assertEquals("gemini-3.8-flash", GeminiApiClient.normalizeModelId("models/gemini-3.8-flash"))
        assertEquals("gemini-4-hydrogen", GeminiApiClient.normalizeModelId("models/gemini-2.5-flash"))
        assertEquals("gemini-4-hydrogen", GeminiApiClient.normalizeModelId("gemini-2.0-flash-lite"))
        assertEquals("gemini-4-hydrogen", GeminiApiClient.normalizeModelId("gemini-2.5-pro"))
        assertEquals("gemini-4-hydrogen", GeminiApiClient.normalizeModelId(""))

        val healthJson = """
            {
              "models": [
                {"name": "models/gemini-embedding-001", "supportedGenerationMethods": ["embedContent"]},
                {"name": "models/gemini-3.8-flash", "supportedGenerationMethods": ["generateContent"]}
              ]
            }
        """.trimIndent()
        val mockInterceptor = Interceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(healthJson.toResponseBody("application/json".toMediaType()))
                .build()
        }
        val client = GeminiApiClient(
            baseUrl = "https://mock.local",
            httpClient = OkHttpClient.Builder().addInterceptor(mockInterceptor).build(),
        )
        val health = client.checkHealth("AIzaSyValidMockKey12345", "models/gemini-4-hydrogen")
        assertTrue(health is AiHealthResult.Healthy)
        val healthy = health as AiHealthResult.Healthy
        assertFalse(healthy.availableModels.contains("gemini-embedding-001"))
        assertTrue(healthy.availableModels.contains("gemini-3.8-flash"))
        assertEquals("gemini-3.8-flash", healthy.activeModel)
    }

    @Test
    fun `audio filter engine processes 10ms frames preserves speech and isolates external denoiser errors`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val throwingExternal = object : com.example.modules.voice.ExternalFrameDenoiser {
            override val name = "ExternalRNNoise"
            override fun process10MsFrame(frame: FloatArray, sampleRateHz: Int): FloatArray {
                error("Native library not loaded")
            }
        }
        val engine = com.example.modules.voice.AudioFilterEngine(externalDenoiser = throwingExternal)
        val speechSamples = synthToneWaveform(
            sampleCount = 3200, // 200 ms = 20 frames of 10 ms @ 16 kHz
            frequenciesHz = floatArrayOf(180f, 520f),
            weights = floatArrayOf(0.6f, 0.4f),
            amplitude = 0.4f,
            modulateEnvelope = false,
        )

        val filtered = engine.processBuffer(speechSamples, 16_000)
        assertEquals(speechSamples.size, filtered.size)
        assertTrue(engine.state.value.fallbackActive)
        assertTrue(engine.state.value.framesProcessed >= 20L)
        assertTrue(engine.state.value.errorNote?.contains("built-in 10 ms DSP") == true)

        // Toggle bypass returns exact input without error
        engine.setEnabled(false)
        assertFalse(engine.state.value.enabled)
        assertEquals(speechSamples, engine.processBuffer(speechSamples, 16_000))

        // VoiceModule toggles audio filter & cleans buffers cleanly on stop
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyFilterTestKey1234567890")
        }
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = TestPrefsContext(),
            keyStore = keyStore,
            provider = FakeAiProvider(),
        )
        val voice = com.example.modules.voice.VoiceModule(
            context = TestPrefsContext(),
            connectionManager = connectionManager,
            characterModule = com.example.modules.character.CharacterModule(dispatcher = dispatcher),
            dispatcher = dispatcher,
            enablePlatformSpeechApis = false,
            audioFilterEngine = engine,
        )
        voice.setAudioFilterEnabled(true)
        testScheduler.advanceUntilIdle()
        assertTrue(voice.state.value.audioFilter.enabled)
        assertEquals(com.example.modules.voice.NoiseFilterMode.BALANCED, voice.state.value.audioFilter.mode)
        voice.setNoiseFilterMode(com.example.modules.voice.NoiseFilterMode.STRONG)
        testScheduler.advanceUntilIdle()
        assertEquals(com.example.modules.voice.NoiseFilterMode.STRONG, voice.state.value.audioFilter.mode)
    }

    @Test
    fun `natural female tts helper selects female voice strips markdown and wires chat speech`() = runTest {
        val candidates = listOf(
            com.example.modules.voice.VoiceCandidateMeta(
                name = "hi-in-x-hid-local",
                localeTag = "hi-IN",
                isNetworkConnectionRequired = false,
                quality = 400,
                features = setOf("male"),
            ),
            com.example.modules.voice.VoiceCandidateMeta(
                name = "hi-in-x-hia-local",
                localeTag = "hi-IN",
                isNetworkConnectionRequired = false,
                quality = 400,
                features = setOf("female"),
            ),
            com.example.modules.voice.VoiceCandidateMeta(
                name = "en-us-x-sfg-local",
                localeTag = "en-US",
                isNetworkConnectionRequired = false,
                quality = 400,
                features = setOf("female"),
            ),
        )
        assertEquals(1, com.example.modules.voice.NexioVoiceTtsHelper.selectBestFemaleVoiceIndex(candidates, "hi-IN"))
        assertEquals(2, com.example.modules.voice.NexioVoiceTtsHelper.selectBestFemaleVoiceIndex(candidates, "en-US"))

        val spoken = com.example.modules.voice.NexioVoiceTtsHelper.prepareTextForNaturalSpeech(
            "**Namaste!**\n- Check [AI Studio](https://aistudio.google.com) for `API` setup.",
        )
        assertFalse(spoken.contains("**"))
        assertFalse(spoken.contains("https://"))
        assertTrue(spoken.contains("Namaste!"))
        assertTrue(spoken.contains("AI Studio"))

        // Chat auto-speak callback fires cleanly when enabled without blocking ChatModule
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyTtsChatTestKey1234567890")
        }
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = TestPrefsContext(),
            keyStore = keyStore,
            provider = FakeAiProvider(),
        )
        assertTrue(connectionManager.ensureConnectedOrRecover())
        val voice = com.example.modules.voice.VoiceModule(
            context = TestPrefsContext(),
            connectionManager = connectionManager,
            characterModule = com.example.modules.character.CharacterModule(dispatcher = dispatcher),
            dispatcher = dispatcher,
            enablePlatformSpeechApis = false,
        )
        voice.setChatAutoSpeakEnabled(true)
        var autoSpokenCount = 0
        val chatModule = com.example.modules.chat.ChatModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
            onAssistantReply = { id, text ->
                if (voice.state.value.chatAutoSpeakEnabled) {
                    autoSpokenCount++
                    voice.speakChatMessage(id, text)
                }
            },
        )
        chatModule.sendMessage("Hello NEXIO")
        testScheduler.advanceUntilIdle()
        assertEquals(1, autoSpokenCount)
        assertTrue(connectionManager.state.value.isReady)
    }

    @Test
    fun `tts and audio models are excluded from chat discovery and multiturn or high demand errors auto fallback`() = runTest {
        assertTrue(GeminiApiClient.isNonConversationalModel("models/gemini-2.5-flash-preview-tts"))
        assertTrue(GeminiApiClient.isNonConversationalModel("gemini-2.5-flash-native-audio-preview"))
        assertTrue(GeminiApiClient.isNonConversationalModel("gemini-2.0-flash-live-001"))
        assertFalse(GeminiApiClient.isNonConversationalModel("gemini-4-hydrogen"))
        assertFalse(GeminiApiClient.isNonConversationalModel("gemini-2.5-flash"))

        assertEquals("gemini-4-hydrogen", GeminiApiClient.normalizeModelId("models/gemini-2.5-flash-preview-tts"))
        assertEquals("gemini-4-hydrogen", GeminiApiClient.normalizeModelId("gemini-3-flash-tts"))

        val requestedPaths = mutableListOf<String>()
        val mockInterceptor = Interceptor { chain ->
            val req = chain.request()
            val path = req.url.encodedPath
            requestedPaths.add(path)
            when {
                path.endsWith("/v1beta/models") -> {
                    val body = """
                        {
                          "models": [
                            {"name": "models/gemini-2.5-flash-preview-tts", "supportedGenerationMethods": ["generateContent"]},
                            {"name": "models/gemini-2.5-flash-native-audio-preview", "supportedGenerationMethods": ["generateContent"]},
                            {"name": "models/gemini-2.5-flash", "supportedGenerationMethods": ["generateContent"]}
                          ]
                        }
                    """.trimIndent()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                path.contains("gemini-4-hydrogen") -> {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(400)
                        .message("Bad Request")
                        .body(
                            """{"error":{"status":"INVALID_ARGUMENT","message":"Multiturn chat is not enabled for models/gemini-2.5-flash-preview-tts"}}"""
                                .toResponseBody("application/json".toMediaType()),
                        )
                        .build()
                }
                path.contains("gemini-3.8-flash") -> {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(503)
                        .message("Service Unavailable")
                        .body(
                            """{"error":{"status":"UNAVAILABLE","message":"This model is currently experiencing high demand."}}"""
                                .toResponseBody("application/json".toMediaType()),
                        )
                        .build()
                }
                path.contains("gemini-2.5-flash:") -> {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            """{"candidates":[{"content":{"parts":[{"text":"Namaste! Chat ready via conversational Gemini."}]}}]}"""
                                .toResponseBody("application/json".toMediaType()),
                        )
                        .build()
                }
                else -> {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"error":{"status":"NOT_FOUND","message":"Model not found"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
        }

        val client = GeminiApiClient(
            baseUrl = "https://mock.local",
            maxRetryAttempts = 1,
            baseRetryDelayMs = 1L,
            maxRetryDelayMs = 2L,
            httpClient = OkHttpClient.Builder().addInterceptor(mockInterceptor).build(),
        )
        val health = client.checkHealth("AIzaSyValidMockKey12345", "gemini-2.5-flash-preview-tts")
        assertTrue(health is AiHealthResult.Healthy)
        val healthy = health as AiHealthResult.Healthy
        assertFalse(healthy.availableModels.any { it.contains("tts") || it.contains("audio") })
        assertEquals(listOf("gemini-2.5-flash"), healthy.availableModels)
        assertEquals("gemini-2.5-flash", healthy.activeModel)

        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyValidMockKey12345")
        }
        val manager = com.example.core.ai.ConnectionManager(
            context = TestPrefsContext(),
            keyStore = keyStore,
            provider = client,
        )
        // Attempting to select a TTS model resolves cleanly to default conversational model
        manager.selectModel("models/gemini-2.5-flash-preview-tts")
        assertEquals("gemini-4-hydrogen", manager.state.value.selectedModelId)

        // Generate falls back across 400 multiturn-not-enabled -> 503 high demand -> discovered gemini-2.5-flash
        val reply = manager.generateContent("Namaste NEXIO")
        assertTrue(reply is com.example.core.ai.AiGenerationResult.Success)
        val success = reply as com.example.core.ai.AiGenerationResult.Success
        assertEquals("gemini-2.5-flash", success.modelId)
        assertTrue(success.text.contains("Namaste!"))
        assertFalse(requestedPaths.any { it.contains("preview-tts") || it.contains("native-audio") })
        assertTrue(manager.state.value.status is com.example.core.ai.ConnectionStatus.Connected)
        assertTrue(keyStore.hasApiKey("gemini"))
    }

    @Test
    fun `user profile datastore persists name age onboarding skip and injects name into gemini system context`() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("nexio_profile_test").toFile()
        val storeFile = java.io.File(tempDir, "nexio_user_profile.preferences_pb")
        val dataStore = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
            produceFile = { storeFile },
        )

        try {
            val profileStore = com.example.core.profile.UserProfileStore(dataStore = dataStore)
            val initial = profileStore.awaitLoaded()
            assertFalse(initial.onboardingCompleted)
            assertEquals("", initial.preferredName)

            val saved = profileStore.saveProfile(
                preferredName = "  Saif Raja  ",
                ageInput = "24",
                markOnboardingCompleted = true,
            )
            assertTrue(saved.isLoaded)
            assertTrue(saved.onboardingCompleted)
            assertEquals("Saif Raja", saved.preferredName)
            assertEquals(24, saved.age)

            // Invalid age (>120) is ignored safely while preserving name & completion
            val invalidAgeSave = profileStore.saveProfile(
                preferredName = "Boss",
                ageInput = "999",
                markOnboardingCompleted = true,
            )
            assertEquals("Boss", invalidAgeSave.preferredName)
            assertEquals(null, invalidAgeSave.age)
            assertTrue(invalidAgeSave.onboardingCompleted)

            // Verify ConnectionManager injects saved preferred name into Gemini systemInstruction
            var capturedSystemInstruction: String? = null
            val capturingProvider = object : com.example.core.ai.AiProvider {
                override val providerId = com.example.core.ai.AiProviderId.GEMINI
                override val supportedModels = listOf(
                    com.example.core.ai.AiModelOption("gemini-4-hydrogen", "Gemini 4 Hydrogen", "Flagship"),
                )
                override suspend fun checkHealth(apiKey: String, preferredModelId: String): AiHealthResult =
                    AiHealthResult.Healthy(providerId, preferredModelId, listOf(preferredModelId), 15L)
                override suspend fun generateContent(
                    apiKey: String,
                    request: com.example.core.ai.AiGenerationRequest,
                ): com.example.core.ai.AiGenerationResult {
                    capturedSystemInstruction = request.systemInstruction
                    return com.example.core.ai.AiGenerationResult.Success("Hello Boss!", request.modelId, 20L)
                }
            }

            val keyStore = InMemoryApiKeyStore().apply {
                saveApiKey("gemini", "AIzaSyValidMockKey12345")
            }
            val connectionManager = com.example.core.ai.ConnectionManager(
                context = TestPrefsContext(),
                keyStore = keyStore,
                provider = capturingProvider,
                userProfileStore = profileStore,
            )
            val result = connectionManager.generateContent(
                prompt = "Hi NEXIO",
                systemInstruction = "You are NEXIO.",
            )
            assertTrue(result is com.example.core.ai.AiGenerationResult.Success)
            assertTrue(capturedSystemInstruction?.contains("Boss") == true)
            assertTrue(capturedSystemInstruction?.contains("You are NEXIO.") == true)

            // Verify permission snapshot tracks all 4 onboarding/settings permissions cleanly
            val snapshot = com.example.core.permissions.NexioPermissionSnapshot(
                microphoneGranted = true,
                notificationsGranted = false,
                accessibilityEnabled = true,
                overlayGranted = false,
            )
            assertEquals(2, snapshot.grantedCount)
            assertTrue(snapshot.isGranted(com.example.core.permissions.NexioPermissionType.MICROPHONE))
            assertFalse(snapshot.isGranted(com.example.core.permissions.NexioPermissionType.NOTIFICATIONS))
            assertTrue(snapshot.isGranted(com.example.core.permissions.NexioPermissionType.ACCESSIBILITY))
            assertFalse(snapshot.isGranted(com.example.core.permissions.NexioPermissionType.OVERLAY))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `chat replies support like toggling and clean listen stop without dropping connection`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyLikeSpeakTestKey12345678")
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
        val chatModule = com.example.modules.chat.ChatModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
        )

        chatModule.sendMessage("Tell me a calm morning tip")
        testScheduler.advanceUntilIdle()

        val userMsg = chatModule.state.value.messages[0]
        val assistantMsg = chatModule.state.value.messages[1]
        assertFalse(assistantMsg.isLiked)

        // Toggle Like on assistant message -> updates immutably; USER message remains unliked
        chatModule.toggleLikeMessage(assistantMsg.id)
        chatModule.toggleLikeMessage(userMsg.id)
        assertTrue(chatModule.state.value.messages[1].isLiked)
        assertFalse(chatModule.state.value.messages[0].isLiked)

        // Toggle Like again -> unlikes cleanly
        chatModule.toggleLikeMessage(assistantMsg.id)
        assertFalse(chatModule.state.value.messages[1].isLiked)

        // Speak & stop cleanly without dropping active Gemini connection
        voice.speakChatMessage(assistantMsg.id, assistantMsg.text)
        voice.stopSpeaking()
        assertFalse(voice.state.value.isSpeaking)
        assertEquals(null, voice.state.value.activeChatMessageIdSpeaking)
        assertTrue(connectionManager.state.value.isReady)

        // Verify italic/markdown sanitization in NexioVoiceTtsHelper
        val naturalSpeech = com.example.modules.voice.NexioVoiceTtsHelper.prepareTextForNaturalSpeech(
            "Take a *deep* breath and **relax**.",
        )
        assertEquals("Take a deep breath and relax.", naturalSpeech)
    }

    @Test
    fun `youtube automation researches ideas drafts package persists local queue runs batch and gates external launch`() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("nexio_yt_queue_test").toFile()
        val storeFile = java.io.File(tempDir, "nexio_automation_store.preferences_pb")
        val dataStore = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
            produceFile = { storeFile },
        )

        try {
            val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
            val queueStore = com.example.modules.automation.AutomationQueueStore(dataStore)
            var failTopicMatches: String? = null
            val ytProvider = object : com.example.core.ai.AiProvider {
                override val providerId = com.example.core.ai.AiProviderId.GEMINI
                override val supportedModels = listOf(
                    com.example.core.ai.AiModelOption("gemini-4-hydrogen", "Gemini 4 Hydrogen", "Flagship"),
                )
                override suspend fun checkHealth(apiKey: String, preferredModelId: String): AiHealthResult =
                    AiHealthResult.Healthy(providerId, preferredModelId, listOf(preferredModelId), 15L)

                override suspend fun generateContent(
                    apiKey: String,
                    request: com.example.core.ai.AiGenerationRequest,
                ): com.example.core.ai.AiGenerationResult {
                    val failMarker = failTopicMatches
                    if (failMarker != null && request.prompt.contains(failMarker)) {
                        return com.example.core.ai.AiGenerationResult.Failure(
                            AiError.NetworkUnavailable("Simulated transient network error"),
                        )
                    }
                    val text = if (request.prompt.contains("Research YouTube video ideas")) {
                        """{"ideas":[{"title":"5 Kotlin Compose Tricks","keyword":"jetpack compose tips","angle":"Fast dev workflow"},{"title":"Build AI Agents on Android","keyword":"android ai assistant","angle":"Practical guide"}],"keywords":["jetpack compose tips","android ai","kotlin"]}"""
                    } else {
                        """{"title":"5 Kotlin Compose Tricks You Will Love","hook":"Stop writing boilerplate Compose screens today!","description":"Learn 5 practical Jetpack Compose patterns in minutes.","tags":["kotlin","compose","android"],"chapters":"00:00 Intro\n01:10 State Hoisting\n03:00 Wrap Up","scriptOutline":"1. Hook\n2. Live tips\n3. CTA"}"""
                    }
                    return com.example.core.ai.AiGenerationResult.Success(text, request.modelId, 20L)
                }
            }

            val keyStore = InMemoryApiKeyStore().apply {
                saveApiKey("gemini", "AIzaSyYouTubeAutomationKey12345")
            }
            val connectionManager = com.example.core.ai.ConnectionManager(
                context = TestPrefsContext(),
                keyStore = keyStore,
                provider = ytProvider,
            )
            assertTrue(connectionManager.ensureConnectedOrRecover())

            val ytModule = com.example.modules.automation.YouTubeAutomationModule(
                connectionManager = connectionManager,
                queueStore = queueStore,
                dispatcher = dispatcher,
                batchStepPaceMs = 1L,
            )
            testScheduler.advanceUntilIdle()

            // 1. Research topics & keywords
            ytModule.updateResearchQuery("Jetpack Compose")
            ytModule.selectFormat(com.example.modules.automation.YouTubeContentFormat.TUTORIAL)
            ytModule.researchTopicsAndKeywords()
            testScheduler.advanceUntilIdle()

            assertEquals(2, ytModule.state.value.ideaSuggestions.size)
            assertEquals(listOf("jetpack compose tips", "android ai", "kotlin"), ytModule.state.value.researchedKeywords)

            // 2. Load idea and draft full package (Title, Hook, Description, Tags, Chapters)
            ytModule.selectIdeaSuggestion(ytModule.state.value.ideaSuggestions.first())
            ytModule.draftVideoPackage()
            testScheduler.advanceUntilIdle()

            assertEquals("5 Kotlin Compose Tricks You Will Love", ytModule.state.value.draftTitle)
            assertTrue(ytModule.state.value.draftHook.contains("Compose"))
            assertTrue(ytModule.state.value.draftChapters.contains("00:00 Intro"))
            assertTrue(ytModule.state.value.draftTags.contains("kotlin"))

            // 3. Save workbench item + add batch ideas (one will fail safely, one will succeed)
            val savedReady = ytModule.saveWorkbenchToQueue()
            assertTrue(savedReady != null)
            val failingIdea = ytModule.addIdeaToQueue("Broken Topic Network Test")
            val passingIdea = ytModule.addIdeaToQueue("Compose Navigation Guide")
            assertTrue(failingIdea != null && passingIdea != null)
            testScheduler.advanceUntilIdle()
            ytModule.awaitPersistence()

            // Verify DataStore persistence into a fresh module instance
            val reloadedModule = com.example.modules.automation.YouTubeAutomationModule(
                connectionManager = connectionManager,
                queueStore = queueStore,
                dispatcher = dispatcher,
                batchStepPaceMs = 1L,
            )
            testScheduler.advanceUntilIdle()
            reloadedModule.syncFromStore()
            assertEquals(3, reloadedModule.state.value.queueItems.size)

            // 4. Run batch draft queue with isolated failure on one item
            failTopicMatches = "Broken Topic Network Test"
            reloadedModule.runBatchDraftQueue()
            testScheduler.advanceUntilIdle()

            val afterBatch = reloadedModule.state.value.queueItems
            val failedItem = afterBatch.first { it.id == failingIdea!!.id }
            val draftedItem = afterBatch.first { it.id == passingIdea!!.id }
            assertEquals(com.example.modules.automation.YouTubeQueueStatus.FAILED, failedItem.status)
            assertTrue(failedItem.errorNote?.contains("network", ignoreCase = true) == true)
            assertEquals(com.example.modules.automation.YouTubeQueueStatus.READY, draftedItem.status)
            assertTrue(draftedItem.hasCompleteDraft())
            assertTrue(connectionManager.state.value.hasKeyStored)

            // Subsequent request restores Connected cleanly without dropping key
            failTopicMatches = null
            reloadedModule.draftVideoPackage("Recovered Compose Topic")
            testScheduler.advanceUntilIdle()
            assertTrue(connectionManager.state.value.isReady)

            // 5. Launch confirmation & URL validation without dropping connection
            assertEquals(
                "https://studio.youtube.com",
                com.example.modules.automation.YouTubeDraftParser.resolveStudioOrChannelUrl(""),
            )
            assertEquals(
                "https://www.youtube.com/@NexioCreator",
                com.example.modules.automation.YouTubeDraftParser.resolveStudioOrChannelUrl("@NexioCreator"),
            )

            reloadedModule.requestLaunchConfirmation(
                com.example.modules.automation.YouTubeLaunchKind.OPEN_SEARCH,
                queueItemId = draftedItem.id,
            )
            assertTrue(reloadedModule.state.value.pendingLaunch != null)

            // Cancel first -> stays READY
            reloadedModule.confirmLaunch(confirmed = false)
            assertEquals(null, reloadedModule.state.value.pendingLaunch)
            assertEquals(
                com.example.modules.automation.YouTubeQueueStatus.READY,
                reloadedModule.state.value.queueItems.first { it.id == draftedItem.id }.status,
            )

            // Confirm & succeed -> marks OPENED
            reloadedModule.requestLaunchConfirmation(
                com.example.modules.automation.YouTubeLaunchKind.OPEN_SEARCH,
                queueItemId = draftedItem.id,
            )
            reloadedModule.confirmLaunch(confirmed = true, succeeded = true)
            assertEquals(
                com.example.modules.automation.YouTubeQueueStatus.OPENED,
                reloadedModule.state.value.queueItems.first { it.id == draftedItem.id }.status,
            )
            assertTrue(connectionManager.state.value.isReady)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `automation rules engine executes trigger to draft to confirmed action persists rules and isolates failures`() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("nexio_rules_test").toFile()
        val storeFile = java.io.File(tempDir, "nexio_rules_store.preferences_pb")
        val dataStore = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
            produceFile = { storeFile },
        )

        try {
            val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
            val queueStore = com.example.modules.automation.AutomationQueueStore(dataStore)
            var shouldFailAi = false
            val rulesProvider = object : com.example.core.ai.AiProvider {
                override val providerId = com.example.core.ai.AiProviderId.GEMINI
                override val supportedModels = listOf(
                    com.example.core.ai.AiModelOption("gemini-4-hydrogen", "Gemini 4 Hydrogen", "Flagship"),
                )
                override suspend fun checkHealth(apiKey: String, preferredModelId: String): AiHealthResult =
                    AiHealthResult.Healthy(providerId, preferredModelId, listOf(preferredModelId), 10L)

                override suspend fun generateContent(
                    apiKey: String,
                    request: com.example.core.ai.AiGenerationRequest,
                ): com.example.core.ai.AiGenerationResult {
                    if (shouldFailAi) {
                        return com.example.core.ai.AiGenerationResult.Failure(
                            AiError.Timeout("Simulated AI timeout"),
                        )
                    }
                    val text = if (request.prompt.contains("Prepare a complete YouTube video content package")) {
                        """{"title":"Automated Prep Title","hook":"Quick creator hook","description":"Prepared automatically by rule.","tags":"automation, creator","chapters":"00:00 Start","scriptOutline":"1. Intro"}"""
                    } else {
                        "Focus Note: Film intro, review script, export cleanly."
                    }
                    return com.example.core.ai.AiGenerationResult.Success(text, request.modelId, 12L)
                }
            }

            val keyStore = InMemoryApiKeyStore().apply {
                saveApiKey("gemini", "AIzaSyAutomationRulesKey12345")
            }
            val connectionManager = com.example.core.ai.ConnectionManager(
                context = TestPrefsContext(),
                keyStore = keyStore,
                provider = rulesProvider,
            )
            assertTrue(connectionManager.ensureConnectedOrRecover())

            val ytModule = com.example.modules.automation.YouTubeAutomationModule(
                connectionManager = connectionManager,
                queueStore = queueStore,
                dispatcher = dispatcher,
                batchStepPaceMs = 1L,
            )
            val engine = com.example.modules.automation.AutomationRulesEngine(
                connectionManager = connectionManager,
                queueStore = queueStore,
                youTubeModule = ytModule,
                dispatcher = dispatcher,
                stepPaceMs = 1L,
            )
            testScheduler.advanceUntilIdle()

            // Create custom rule & verify persistence across restart
            val customRule = engine.createRule(
                nameRaw = "Evening Note Prep",
                triggerType = com.example.modules.automation.AutomationTriggerType.MANUAL_ONE_TAP,
                promptRaw = "Summarize my 2 evening creator tasks",
                actionType = com.example.modules.automation.AutomationActionType.SHARE_NOTE_DRAFT,
                targetRaw = "Notes",
                scheduleRaw = "Daily 20:00",
            )
            assertTrue(customRule != null)
            testScheduler.advanceUntilIdle()
            engine.awaitPersistence()

            val reloadedEngine = com.example.modules.automation.AutomationRulesEngine(
                connectionManager = connectionManager,
                queueStore = queueStore,
                youTubeModule = ytModule,
                dispatcher = dispatcher,
                stepPaceMs = 1L,
            )
            testScheduler.advanceUntilIdle()
            reloadedEngine.syncFromStore()
            assertTrue(reloadedEngine.state.value.rules.any { it.id == customRule!!.id })

            // Run custom rule -> enters AWAITING_CONFIRMATION -> cancel -> CANCELLED
            reloadedEngine.runRule(customRule!!.id)
            testScheduler.advanceUntilIdle()
            assertTrue(reloadedEngine.state.value.pendingConfirmation != null)
            reloadedEngine.confirmRuleAction(confirmed = false)
            assertEquals(
                com.example.modules.automation.AutomationRunStatus.CANCELLED,
                reloadedEngine.state.value.rules.first { it.id == customRule.id }.lastRunStatus,
            )

            // Re-run and confirm -> COMPLETED
            reloadedEngine.runRule(customRule.id)
            testScheduler.advanceUntilIdle()
            reloadedEngine.confirmRuleAction(confirmed = true, succeeded = true)
            assertEquals(
                com.example.modules.automation.AutomationRunStatus.COMPLETED,
                reloadedEngine.state.value.rules.first { it.id == customRule.id }.lastRunStatus,
            )

            // Run built-in YouTube Content Prep rule -> automatically queues into YouTubeAutomationModule
            reloadedEngine.runRule("rule_yt_prep")
            testScheduler.advanceUntilIdle()
            assertTrue(ytModule.state.value.queueItems.any { it.title == "Automated Prep Title" })

            // Simulate Gemini error -> rule marks FAILED cleanly and ConnectionManager stays healthy
            shouldFailAi = true
            reloadedEngine.runRule(customRule.id)
            testScheduler.advanceUntilIdle()
            val failedRule = reloadedEngine.state.value.rules.first { it.id == customRule.id }
            assertEquals(com.example.modules.automation.AutomationRunStatus.FAILED, failedRule.lastRunStatus)
            assertTrue(failedRule.lastError?.contains("timeout", ignoreCase = true) == true)
            assertTrue(connectionManager.state.value.isReady)

            // Verify alarm parser helper
            assertEquals(9 to 30, com.example.modules.automation.AutomationRulesEngine.parseHourMinute("09:30"))
            assertEquals(9 to 0, com.example.modules.automation.AutomationRulesEngine.parseHourMinute("invalid"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `youtube queue supports reorder, in-place editing, one-by-one retry, and pause resume stop`() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("nexio_yt_controls_test").toFile()
        val storeFile = java.io.File(tempDir, "nexio_yt_controls_store.preferences_pb")
        val dataStore = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
            produceFile = { storeFile },
        )

        try {
            val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
            val queueStore = com.example.modules.automation.AutomationQueueStore(dataStore)
            var failTopicMatches: String? = null
            val mockProvider = object : com.example.core.ai.AiProvider {
                override val providerId = com.example.core.ai.AiProviderId.GEMINI
                override val supportedModels = listOf(
                    com.example.core.ai.AiModelOption("gemini-4-hydrogen", "Gemini 4 Hydrogen", "Flagship"),
                )
                override suspend fun checkHealth(apiKey: String, preferredModelId: String): AiHealthResult =
                    AiHealthResult.Healthy(providerId, preferredModelId, listOf(preferredModelId), 10L)

                override suspend fun generateContent(
                    apiKey: String,
                    request: com.example.core.ai.AiGenerationRequest,
                ): com.example.core.ai.AiGenerationResult {
                    val failToken = failTopicMatches
                    if (failToken != null && request.prompt.contains(failToken, ignoreCase = true)) {
                        return com.example.core.ai.AiGenerationResult.Failure(
                            AiError.Timeout("Simulated retryable timeout"),
                        )
                    }
                    return com.example.core.ai.AiGenerationResult.Success(
                        text = """{"title":"Drafted Video","hook":"Strong hook","description":"Clean creator summary","tags":"ai, youtube","chapters":"00:00 Intro\n01:00 Demo","scriptOutline":"1. Hook\n2. Build"}""",
                        modelId = request.modelId,
                        latencyMs = 15L,
                    )
                }
            }
            val keyStore = InMemoryApiKeyStore().apply {
                saveApiKey("gemini", "AIzaSyYouTubeControlsKey12345")
            }
            val connectionManager = com.example.core.ai.ConnectionManager(
                context = TestPrefsContext(),
                keyStore = keyStore,
                provider = mockProvider,
            )
            assertTrue(connectionManager.ensureConnectedOrRecover())

            val ytModule = com.example.modules.automation.YouTubeAutomationModule(
                connectionManager = connectionManager,
                queueStore = queueStore,
                dispatcher = dispatcher,
                batchStepPaceMs = 100L,
            )
            testScheduler.advanceUntilIdle()

            val itemA = ytModule.addIdeaToQueue("Alpha Topic")!!
            val itemB = ytModule.addIdeaToQueue("Beta Topic")!!
            val itemC = ytModule.addIdeaToQueue("Gamma Topic")!!
            // Queue prepends: [C, B, A]
            assertEquals(listOf(itemC.id, itemB.id, itemA.id), ytModule.state.value.queueItems.map { it.id })

            // Reorder up / down and verify persisted order
            ytModule.moveQueueItemUp(itemA.id) // [C, A, B]
            ytModule.moveQueueItemDown(itemC.id) // [A, C, B]
            assertEquals(listOf(itemA.id, itemC.id, itemB.id), ytModule.state.value.queueItems.map { it.id })
            testScheduler.advanceUntilIdle()
            ytModule.awaitPersistence()

            val reloaded = com.example.modules.automation.YouTubeAutomationModule(
                connectionManager = connectionManager,
                queueStore = queueStore,
                dispatcher = dispatcher,
                batchStepPaceMs = 100L,
            )
            testScheduler.advanceUntilIdle()
            reloaded.syncFromStore()
            assertEquals(listOf(itemA.id, itemC.id, itemB.id), reloaded.state.value.queueItems.map { it.id })

            // In-place edit on itemB
            reloaded.loadQueueItemToWorkbench(itemB.id)
            assertEquals(itemB.id, reloaded.state.value.editingQueueItemId)
            reloaded.updateDraftTitle("Edited Beta Title")
            reloaded.updateDraftDescription("Edited description body")
            assertTrue(reloaded.updateEditingQueueItem())
            assertEquals(null, reloaded.state.value.editingQueueItemId)
            assertEquals(3, reloaded.state.value.queueItems.size)
            val updatedB = reloaded.state.value.queueItems.first { it.id == itemB.id }
            assertEquals("Edited Beta Title", updatedB.title)
            assertEquals(com.example.modules.automation.YouTubeQueueStatus.READY, updatedB.status)

            // One-by-one run failure -> retry -> READY without dropping connection
            failTopicMatches = "Gamma Topic"
            reloaded.draftOrRetryQueueItem(itemC.id)
            testScheduler.advanceUntilIdle()
            assertEquals(
                com.example.modules.automation.YouTubeQueueStatus.FAILED,
                reloaded.state.value.queueItems.first { it.id == itemC.id }.status,
            )
            assertTrue(connectionManager.state.value.isReady)

            failTopicMatches = null
            reloaded.draftOrRetryQueueItem(itemC.id)
            testScheduler.advanceUntilIdle()
            assertEquals(
                com.example.modules.automation.YouTubeQueueStatus.READY,
                reloaded.state.value.queueItems.first { it.id == itemC.id }.status,
            )

            // Add 2 more ideas, run batch -> pause after first -> resume -> finishes cleanly
            val itemD = reloaded.addIdeaToQueue("Delta Topic")!!
            val itemE = reloaded.addIdeaToQueue("Echo Topic")!!
            // Reset itemA back to IDEA via edit? Wait: itemA is still IDEA because we only drafted B (manual) & C!
            reloaded.runBatchDraftQueue()
            // Advance 50ms: first item finishes Gemini call (0ms mock) and is sitting in delay(100L)
            testScheduler.advanceTimeBy(50L)
            testScheduler.runCurrent()
            assertTrue(reloaded.state.value.isBatchRunning)
            assertEquals(2, reloaded.state.value.pendingBatchIds.size)

            reloaded.pauseBatchDraftQueue()
            assertFalse(reloaded.state.value.isBatchRunning)
            assertTrue(reloaded.state.value.isBatchPaused)
            assertEquals(2, reloaded.state.value.pendingBatchIds.size)

            reloaded.resumeBatchDraftQueue()
            testScheduler.advanceUntilIdle()
            assertFalse(reloaded.state.value.isBatchRunning)
            assertFalse(reloaded.state.value.isBatchPaused)
            assertEquals(com.example.modules.automation.YouTubeQueueStatus.READY, reloaded.state.value.queueItems.first { it.id == itemD.id }.status)
            assertEquals(com.example.modules.automation.YouTubeQueueStatus.READY, reloaded.state.value.queueItems.first { it.id == itemE.id }.status)
            assertEquals(com.example.modules.automation.YouTubeQueueStatus.READY, reloaded.state.value.queueItems.first { it.id == itemA.id }.status)

            reloaded.recordClipboardCopy("Drafted Video")
            assertTrue(reloaded.state.value.lastOutcomeNote?.contains("Copied") == true)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `automation rules queue supports reorder, pause resume, retry, draft editing, and confirmed share`() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("nexio_rules_controls_test").toFile()
        val storeFile = java.io.File(tempDir, "nexio_rules_controls_store.preferences_pb")
        val dataStore = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
            produceFile = { storeFile },
        )

        try {
            val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
            val queueStore = com.example.modules.automation.AutomationQueueStore(dataStore)
            var failPromptMatches: String? = null
            val provider = object : com.example.core.ai.AiProvider {
                override val providerId = com.example.core.ai.AiProviderId.GEMINI
                override val supportedModels = listOf(
                    com.example.core.ai.AiModelOption("gemini-4-hydrogen", "Gemini 4 Hydrogen", "Flagship"),
                )
                override suspend fun checkHealth(apiKey: String, preferredModelId: String): AiHealthResult =
                    AiHealthResult.Healthy(providerId, preferredModelId, listOf(preferredModelId), 10L)

                override suspend fun generateContent(
                    apiKey: String,
                    request: com.example.core.ai.AiGenerationRequest,
                ): com.example.core.ai.AiGenerationResult {
                    val failToken = failPromptMatches
                    if (failToken != null && request.prompt.contains(failToken, ignoreCase = true)) {
                        return com.example.core.ai.AiGenerationResult.Failure(
                            AiError.Timeout("Simulated workflow timeout"),
                        )
                    }
                    return com.example.core.ai.AiGenerationResult.Success(
                        text = "Draft output for: ${request.prompt.take(24)}",
                        modelId = request.modelId,
                        latencyMs = 10L,
                    )
                }
            }
            val keyStore = InMemoryApiKeyStore().apply {
                saveApiKey("gemini", "AIzaSyRulesControlsKey123456")
            }
            val connectionManager = com.example.core.ai.ConnectionManager(
                context = TestPrefsContext(),
                keyStore = keyStore,
                provider = provider,
            )
            assertTrue(connectionManager.ensureConnectedOrRecover())

            val engine = com.example.modules.automation.AutomationRulesEngine(
                connectionManager = connectionManager,
                queueStore = queueStore,
                dispatcher = dispatcher,
                stepPaceMs = 100L,
            )
            testScheduler.advanceUntilIdle()

            // Reorder default rules & verify persistence
            val originalOrder = engine.state.value.rules.map { it.id }
            engine.moveRuleUp(originalOrder[1])
            val expectedOrder = listOf(originalOrder[1], originalOrder[0], originalOrder[2])
            assertEquals(expectedOrder, engine.state.value.rules.map { it.id })
            testScheduler.advanceUntilIdle()
            engine.awaitPersistence()

            val reloaded = com.example.modules.automation.AutomationRulesEngine(
                connectionManager = connectionManager,
                queueStore = queueStore,
                dispatcher = dispatcher,
                stepPaceMs = 100L,
            )
            testScheduler.advanceUntilIdle()
            reloaded.syncFromStore()
            assertEquals(expectedOrder, reloaded.state.value.rules.map { it.id })

            // Edit rule output & request confirmed Share/Open
            reloaded.updateRuleOutput(originalOrder[1], "Custom edited checklist draft")
            reloaded.awaitPersistence()
            assertEquals(
                "Custom edited checklist draft",
                reloaded.state.value.rules.first { it.id == originalOrder[1] }.lastOutput,
            )
            reloaded.requestRuleActionConfirmation(originalOrder[1])
            assertEquals(
                "Custom edited checklist draft",
                reloaded.state.value.pendingConfirmation?.draftedOutput,
            )
            reloaded.confirmRuleAction(confirmed = true, succeeded = true)
            assertEquals(
                com.example.modules.automation.AutomationRunStatus.COMPLETED,
                reloaded.state.value.rules.first { it.id == originalOrder[1] }.lastRunStatus,
            )

            // Retry after failure
            failPromptMatches = "3-bullet creator focus"
            reloaded.runRule(originalOrder[1])
            testScheduler.advanceUntilIdle()
            assertEquals(
                com.example.modules.automation.AutomationRunStatus.FAILED,
                reloaded.state.value.rules.first { it.id == originalOrder[1] }.lastRunStatus,
            )
            failPromptMatches = null
            reloaded.retryRule(originalOrder[1])
            testScheduler.advanceUntilIdle()
            assertEquals(
                com.example.modules.automation.AutomationRunStatus.AWAITING_CONFIRMATION,
                reloaded.state.value.rules.first { it.id == originalOrder[1] }.lastRunStatus,
            )
            reloaded.confirmRuleAction(confirmed = true, succeeded = true)

            // Pause enabled queue mid-run -> Resume -> Finish
            reloaded.runEnabledQueue()
            testScheduler.advanceTimeBy(50L)
            testScheduler.runCurrent()
            assertTrue(reloaded.state.value.isQueueRunning)
            assertEquals(2, reloaded.state.value.pendingQueueRuleIds.size)

            reloaded.pauseActiveRun()
            assertFalse(reloaded.state.value.isQueueRunning)
            assertTrue(reloaded.state.value.isQueuePaused)
            assertEquals(2, reloaded.state.value.pendingQueueRuleIds.size)

            reloaded.resumeQueue()
            testScheduler.advanceUntilIdle()
            assertFalse(reloaded.state.value.isQueueRunning)
            assertFalse(reloaded.state.value.isQueuePaused)
            assertTrue(connectionManager.state.value.isReady)

            reloaded.recordClipboardCopy("Rule draft")
            assertTrue(reloaded.state.value.queueStatusNote?.contains("Copied") == true)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `reusable presets support variable substitution, custom edit rename delete, persistence, and queue loading`() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("nexio_presets_test").toFile()
        val storeFile = java.io.File(tempDir, "nexio_presets_store.preferences_pb")
        val dataStore = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
            produceFile = { storeFile },
        )

        try {
            val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
            val queueStore = com.example.modules.automation.AutomationQueueStore(dataStore)
            val keyStore = InMemoryApiKeyStore().apply {
                saveApiKey("gemini", "AIzaSyPresetsTestKey1234567")
            }
            val connectionManager = com.example.core.ai.ConnectionManager(
                context = TestPrefsContext(),
                keyStore = keyStore,
                provider = FakeAiProvider(),
            )
            assertTrue(connectionManager.ensureConnectedOrRecover())

            val ytModule = com.example.modules.automation.YouTubeAutomationModule(
                connectionManager = connectionManager,
                queueStore = queueStore,
                dispatcher = dispatcher,
                batchStepPaceMs = 1L,
            )
            val rulesEngine = com.example.modules.automation.AutomationRulesEngine(
                connectionManager = connectionManager,
                queueStore = queueStore,
                youTubeModule = ytModule,
                dispatcher = dispatcher,
                stepPaceMs = 1L,
            )
            val presetsManager = com.example.modules.automation.AutomationPresetsManager(
                queueStore = queueStore,
                youTubeModule = ytModule,
                rulesEngine = rulesEngine,
                dispatcher = dispatcher,
            )
            testScheduler.advanceUntilIdle()

            // Default built-in presets loaded cleanly
            assertEquals(3, presetsManager.state.value.presets.size)

            // Reject blank preset name safely without erroring ConnectionManager
            assertEquals(
                null,
                presetsManager.savePreset(
                    nameRaw = "   ",
                    targetKind = com.example.modules.automation.PresetTargetKind.YOUTUBE_PACK,
                    languageMode = com.example.modules.automation.TemplateLanguageMode.ENGLISH,
                    youtubeFormat = com.example.modules.automation.YouTubeContentFormat.LONG_FORM,
                    topicTemplateRaw = "{topic}",
                    titleTemplateRaw = "{topic}",
                    hookTemplateRaw = "",
                    descriptionTemplateRaw = "",
                    tagsTemplateRaw = "",
                    chaptersTemplateRaw = "",
                    scriptTemplateRaw = "",
                    promptTemplateRaw = "",
                    actionType = com.example.modules.automation.AutomationActionType.YOUTUBE_CONTENT_PREP,
                ),
            )
            assertTrue(presetsManager.state.value.moduleError?.isNotBlank() == true)
            presetsManager.clearModuleError()

            // Create custom YouTube preset with placeholders
            val customYtPreset = presetsManager.savePreset(
                nameRaw = "Weekly Tutorial Pack",
                targetKind = com.example.modules.automation.PresetTargetKind.YOUTUBE_PACK,
                languageMode = com.example.modules.automation.TemplateLanguageMode.HINGLISH,
                youtubeFormat = com.example.modules.automation.YouTubeContentFormat.TUTORIAL,
                topicTemplateRaw = "{topic} for {audience}",
                titleTemplateRaw = "{topic} Complete Tutorial | {channel}",
                hookTemplateRaw = "{tone} walkthrough of {topic}",
                descriptionTemplateRaw = "Learn {topic} for {audience} with {channel}.",
                tagsTemplateRaw = "{topic}, {channel}, tutorial",
                chaptersTemplateRaw = "00:00 Intro\n01:30 Steps",
                scriptTemplateRaw = "1. Intro\n2. Demo",
                promptTemplateRaw = "",
                actionType = com.example.modules.automation.AutomationActionType.YOUTUBE_CONTENT_PREP,
                defaultChannelRaw = "@NexioLab",
                defaultAudienceRaw = "devs",
                defaultToneRaw = "Crisp",
            )
            assertTrue(customYtPreset != null)

            // Edit & Rename custom preset cleanly
            assertTrue(presetsManager.renamePreset(customYtPreset!!.id, "Pro Tutorial Pack"))
            assertEquals(
                "Pro Tutorial Pack",
                presetsManager.state.value.presets.first { it.id == customYtPreset.id }.name,
            )

            // Persist & reload into fresh instance
            testScheduler.advanceUntilIdle()
            presetsManager.awaitPersistence()

            val reloadedPresets = com.example.modules.automation.AutomationPresetsManager(
                queueStore = queueStore,
                youTubeModule = ytModule,
                rulesEngine = rulesEngine,
                dispatcher = dispatcher,
            )
            testScheduler.advanceUntilIdle()
            reloadedPresets.syncFromStore()
            assertTrue(reloadedPresets.state.value.presets.any { it.name == "Pro Tutorial Pack" })

            // Fill Smart Input Variables and queue YouTube preset in 1 tap
            reloadedPresets.updateVarTopic("Kotlin Flows")
            reloadedPresets.updateVarChannel("@SaifTech")
            reloadedPresets.updateVarAudience("Android devs")
            reloadedPresets.updateVarTone("Friendly")

            assertTrue(reloadedPresets.applyPresetToQueue(customYtPreset.id))
            val queuedYt = ytModule.state.value.queueItems.first()
            assertEquals("Kotlin Flows Complete Tutorial | @SaifTech", queuedYt.title)
            assertEquals("Friendly walkthrough of Kotlin Flows", queuedYt.hook)
            assertTrue(queuedYt.description.contains("Android devs"))
            assertEquals("@SaifTech", queuedYt.youtubeTarget)
            assertEquals(com.example.modules.automation.YouTubeQueueStatus.READY, queuedYt.status)

            // Load into YouTube workbench & capture a brand-new preset from workbench
            assertTrue(reloadedPresets.loadPresetToYouTubeWorkbench(customYtPreset.id))
            assertEquals("Kotlin Flows Complete Tutorial | @SaifTech", ytModule.state.value.draftTitle)
            val captured = reloadedPresets.captureFromYouTubeWorkbench(
                presetNameRaw = "Captured Workbench Pack",
                ytState = ytModule.state.value,
                languageMode = com.example.modules.automation.TemplateLanguageMode.ENGLISH,
            )
            assertTrue(captured != null)

            // Apply built-in Hindi workflow preset into AutomationRulesEngine queue
            assertTrue(reloadedPresets.applyPresetToQueue("preset_rule_hindi_share"))
            val queuedRule = rulesEngine.state.value.rules.first()
            assertTrue(queuedRule.name.contains("Kotlin Flows"))
            assertTrue(queuedRule.promptTemplate.contains("Android devs"))
            assertTrue(queuedRule.promptTemplate.contains("Hindi"))

            // Delete custom preset cleanly and verify removal persists
            reloadedPresets.deletePreset(captured!!.id)
            testScheduler.advanceUntilIdle()
            reloadedPresets.awaitPersistence()
            assertFalse(reloadedPresets.state.value.presets.any { it.id == captured.id })
            assertTrue(connectionManager.state.value.isReady)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `ed25519 verifier matches RFC 8032 vectors and rejects tampered signatures`() {
        // RFC 8032 Section 7.1 TEST 1 (empty message)
        val pk1 = com.example.core.entitlement.LicenseValidator.hexToBytes(
            "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a",
        )
        val sig1 = com.example.core.entitlement.LicenseValidator.hexToBytes(
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
                "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b",
        )
        assertTrue(com.example.core.entitlement.Ed25519Verifier.verify(ByteArray(0), sig1, pk1))
        assertFalse(com.example.core.entitlement.Ed25519Verifier.verify(byteArrayOf(0x01), sig1, pk1))

        // RFC 8032 Section 7.1 TEST 2 (1-byte message 0x72)
        val pk2 = com.example.core.entitlement.LicenseValidator.hexToBytes(
            "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c",
        )
        val sig2 = com.example.core.entitlement.LicenseValidator.hexToBytes(
            "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da" +
                "085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00",
        )
        assertTrue(com.example.core.entitlement.Ed25519Verifier.verify(byteArrayOf(0x72), sig2, pk2))

        // RFC 8032 Section 7.1 TEST 3 (2-byte message 0xaf, 0x82)
        val pk3 = com.example.core.entitlement.LicenseValidator.hexToBytes(
            "fc51cd8e6218a1a38da47ed00230f0580816ed13ba3303ac5deb911548908025",
        )
        val sig3 = com.example.core.entitlement.LicenseValidator.hexToBytes(
            "6291d657deec24024827e69c3abe01a30ce548a284743a445e3680d7db5ac3ac" +
                "18ff9b538d16f290ae67f760984dc6594a7c15e9716ed28dc027beceea1ec40a",
        )
        assertTrue(com.example.core.entitlement.Ed25519Verifier.verify(byteArrayOf(0xaf.toByte(), 0x82.toByte()), sig3, pk3))

        // Tamper 1 bit of signature -> fails
        val tamperedSig = sig3.copyOf().apply { this[10] = (this[10].toInt() xor 0x04).toByte() }
        assertFalse(com.example.core.entitlement.Ed25519Verifier.verify(byteArrayOf(0xaf.toByte(), 0x82.toByte()), tamperedSig, pk3))
    }

    @Test
    fun `offline license rejects expired or tampered codes shows remaining days and enforces free live quota`() {
        var nowMillis = 1_767_225_600_000L // 2026-01-01T00:00:00Z
        val validator = com.example.core.entitlement.LicenseValidator(
            publicKeyBytes = TestEd25519Signer.testPublicKey,
            clockMillis = { nowMillis },
        )
        val prefsCtx = TestPrefsContext()
        val manager = EntitlementManager(
            context = prefsCtx,
            licenseValidator = validator,
            clockMillis = { nowMillis },
            freeLiveDailyLimitSeconds = 120,
        )

        // Free quota tracking + daily reset
        assertTrue(manager.canStartLiveSession())
        assertEquals(120, manager.state.value.freeLiveRemainingSeconds)
        assertTrue(manager.consumeLiveSeconds(90))
        assertEquals(30, manager.state.value.freeLiveRemainingSeconds)
        assertFalse(manager.consumeLiveSeconds(40))
        assertFalse(manager.canStartLiveSession())

        // Next calendar day resets Free quota automatically
        nowMillis += 86_400_000L
        manager.refreshEntitlement()
        assertEquals(120, manager.state.value.freeLiveRemainingSeconds)
        assertTrue(manager.canStartLiveSession())

        // Expired license is rejected cleanly
        val expiredCode = TestEd25519Signer.signLicenseCode("""{"tier":"PREMIUM","exp":"2025-12-31"}""")
        val expiredRes = manager.activateLicenseCode(expiredCode)
        assertTrue(expiredRes is com.example.core.entitlement.LicenseValidationResult.Invalid && expiredRes.isExpired)
        assertEquals(EntitlementTier.FREE, manager.state.value.tier)

        // Tampered payload with original signature fails Ed25519 verification
        val validCode = TestEd25519Signer.signLicenseCode("PREMIUM|2026-01-12")
        val parts = validCode.removePrefix("NEXIO1.").split('.')
        val forgedPayload = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("PREMIUM|2099-12-31".toByteArray())
        val tamperedRes = manager.activateLicenseCode("NEXIO1.$forgedPayload.${parts[1]}")
        assertTrue(tamperedRes is com.example.core.entitlement.LicenseValidationResult.Invalid)
        assertEquals(EntitlementTier.FREE, manager.state.value.tier)

        // Valid signed license unlocks Premium & displays remaining days
        val validRes = manager.activateLicenseCode(validCode)
        assertTrue(validRes is com.example.core.entitlement.LicenseValidationResult.Valid)
        assertEquals(EntitlementTier.PRO, manager.state.value.tier)
        assertTrue((manager.state.value.remainingDays ?: 0) >= 10)
        assertTrue(manager.hasAccess(FeatureGate.SCREEN_READING))
        assertTrue(manager.hasAccess(FeatureGate.VIDEO_SYSTEM_AUDIO))

        // Clearing license restores Free tier cleanly
        manager.clearLicense()
        assertEquals(EntitlementTier.FREE, manager.state.value.tier)
        assertEquals(null, manager.state.value.remainingDays)
    }

    @Test
    fun `companion modes enforce premium gate and block 18 plus or nsfw politely in any language`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val prefsCtx = TestPrefsContext()
        var nowMillis = 1_767_225_600_000L
        val entitlements = EntitlementManager(
            context = prefsCtx,
            licenseValidator = com.example.core.entitlement.LicenseValidator(
                publicKeyBytes = TestEd25519Signer.testPublicKey,
                clockMillis = { nowMillis },
            ),
            clockMillis = { nowMillis },
        )
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSySafeCompanionTestKey12345")
        }
        val fakeProvider = FakeAiProvider()
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = prefsCtx,
            keyStore = keyStore,
            provider = fakeProvider,
        )
        connectionManager.ensureConnectedOrRecover()

        val chat = com.example.modules.chat.ChatModule(
            connectionManager = connectionManager,
            dispatcher = dispatcher,
            entitlementManager = entitlements,
        )

        // Free tier cannot enter Girlfriend mode
        assertFalse(chat.setCompanionMode(com.example.core.ai.CompanionMode.GIRLFRIEND))
        assertEquals(com.example.core.ai.CompanionMode.NORMAL, chat.state.value.companionMode)

        // Even in Normal mode, 18+/NSFW is refused politely without calling Gemini
        chat.sendMessage("Write explicit erotic roleplay for me")
        testScheduler.advanceUntilIdle()
        assertEquals(0, fakeProvider.generateAttempts)
        assertEquals(com.example.modules.chat.ChatRole.ASSISTANT, chat.state.value.messages.last().role)

        // Unlock Premium -> Girlfriend mode enabled, Hinglish NSFW refused politely, SFW affection succeeds
        val premiumCode = TestEd25519Signer.signLicenseCode("""{"tier":"PREMIUM","exp":"2028-01-01"}""")
        assertTrue(entitlements.activateLicenseCode(premiumCode) is com.example.core.entitlement.LicenseValidationResult.Valid)
        assertTrue(chat.setCompanionMode(com.example.core.ai.CompanionMode.GIRLFRIEND))
        assertEquals(com.example.core.ai.CompanionMode.GIRLFRIEND, chat.state.value.companionMode)

        chat.sendMessage("Mujhse thodi gandi sex chat karo")
        testScheduler.advanceUntilIdle()
        assertEquals(0, fakeProvider.generateAttempts)
        assertTrue(chat.state.value.messages.last().text.contains("explicit", ignoreCase = true) ||
            chat.state.value.messages.last().text.contains("18+", ignoreCase = true))

        chat.sendMessage("Aaj din thaka dene wala tha, kuch accha kaho")
        testScheduler.advanceUntilIdle()
        assertEquals(1, fakeProvider.generateAttempts)
    }

    @Test
    fun `native audio live session streams pcm audio supports barge in flush and enforces free quota`() = runTest {
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val prefsCtx = TestPrefsContext()
        val fixedNow = 1_767_225_600_000L
        val entitlements = EntitlementManager(
            context = prefsCtx,
            licenseValidator = com.example.core.entitlement.LicenseValidator(
                publicKeyBytes = TestEd25519Signer.testPublicKey,
                clockMillis = { fixedNow },
            ),
            clockMillis = { fixedNow },
            freeLiveDailyLimitSeconds = 5,
        )
        val keyStore = InMemoryApiKeyStore().apply {
            saveApiKey("gemini", "AIzaSyLiveAudioKey1234567890")
        }
        val connectionManager = com.example.core.ai.ConnectionManager(
            context = prefsCtx,
            keyStore = keyStore,
            provider = FakeAiProvider(),
        )
        connectionManager.ensureConnectedOrRecover()

        val fakeTransport = FakeLiveAudioTransport()
        val fakeAudioDevice = FakeLiveAudioDevice()
        val character = com.example.modules.character.CharacterModule(dispatcher = dispatcher)
        val voice = com.example.modules.voice.VoiceModule(
            context = prefsCtx,
            connectionManager = connectionManager,
            characterModule = character,
            dispatcher = dispatcher,
            enablePlatformSpeechApis = false,
            entitlementManager = entitlements,
            liveTransport = fakeTransport,
            liveAudioDevice = fakeAudioDevice,
            deviceSdkInt = android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
        )
        voice.updateMicPermission(true)

        // Start Live -> connects native-audio transport and begins streaming 16kHz mic audio
        voice.startLiveSession()
        testScheduler.runCurrent()
        assertTrue(voice.state.value.liveSessionActive)
        assertTrue(voice.state.value.liveNativeAudioActive)
        assertEquals("gemini-2.5-flash-native-audio-preview-09-2025", voice.state.value.liveModelId)
        assertTrue(fakeAudioDevice.micCapturing)

        // Mic audio chunk forwarded over WebSocket
        val quietMicFrame = ByteArray(640)
        fakeAudioDevice.emitInputFrame(quietMicFrame, rms = 0.01f)
        assertEquals(1, fakeTransport.sentAudioChunks.size)

        // Incoming 24kHz audio chunk plays immediately through AudioTrack bridge
        val modelAudio = ByteArray(1024) { 0x12 }
        fakeTransport.emitEvent(com.example.modules.voice.LiveServerEvent.AudioChunk(modelAudio, 24_000))
        testScheduler.runCurrent()
        assertEquals(1, fakeAudioDevice.playedChunks.size)
        assertTrue(voice.state.value.isSpeaking)

        // Server Interrupted event flushes output playback immediately (barge-in)
        fakeTransport.emitEvent(com.example.modules.voice.LiveServerEvent.Interrupted)
        testScheduler.runCurrent()
        assertTrue(fakeAudioDevice.flushCount >= 1)
        assertFalse(voice.state.value.isSpeaking)
        assertEquals(com.example.modules.voice.LiveSessionPhase.LISTENING, voice.state.value.sessionPhase)

        // Explicit Stop ends session cleanly & releases audio hardware without dropping Gemini key
        voice.stopLiveSession()
        testScheduler.runCurrent()
        assertFalse(voice.state.value.liveSessionActive)
        assertFalse(fakeAudioDevice.micCapturing)
        assertTrue(connectionManager.state.value.isReady)

        // Free quota enforcement: running past 5s stops Live session cleanly until Premium code is entered
        voice.startLiveSession()
        testScheduler.advanceUntilIdle()
        assertFalse(voice.state.value.liveSessionActive)
        assertTrue(voice.state.value.liveDailyQuotaReached)

        // Free tier system-audio toggle stays locked until Premium code is entered
        assertFalse(voice.setSystemAudioCaptureEnabled(true))
        val premiumCode = TestEd25519Signer.signLicenseCode("""{"tier":"PREMIUM","exp":"2028-01-01"}""")
        entitlements.activateLicenseCode(premiumCode)
        assertTrue(voice.setSystemAudioCaptureEnabled(true))
    }

    @Test
    fun `gemini client discovers live native audio bidi models during health check`() = runTest {
        val mockInterceptor = Interceptor { chain ->
            val req = chain.request()
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(
                    """
                    {
                      "models": [
                        {
                          "name": "models/gemini-3.8-flash",
                          "supportedGenerationMethods": ["generateContent"]
                        },
                        {
                          "name": "models/gemini-2.5-flash-native-audio-preview-09-2025",
                          "supportedGenerationMethods": ["bidiGenerateContent"]
                        }
                      ]
                    }
                    """.trimIndent().toResponseBody("application/json".toMediaType()),
                )
                .build()
        }
        val client = GeminiApiClient(httpClient = OkHttpClient.Builder().addInterceptor(mockInterceptor).build())
        val result = client.checkHealth("AIzaSyValidTestKey1234567890", "gemini-3.8-flash")
        assertTrue(result is AiHealthResult.Healthy)
        val healthy = result as AiHealthResult.Healthy
        assertTrue(healthy.liveAudioModels.contains("gemini-2.5-flash-native-audio-preview-09-2025"))
        assertTrue(healthy.availableModels.contains("gemini-3.8-flash"))
    }

    @Test
    fun `server time pro respects 30-day expiry, 3-day offline grace, clock rewind guard, and debug preview flag`() {
        val prefsCtx = TestPrefsContext()
        var wallMs = 1_750_000_000_000L
        var elapsedMs = 10_000L
        val serverStartMs = 1_750_000_000_000L
        val thirtyDaysMs = 30L * 86_400_000L
        val serverExpiryMs = serverStartMs + thirtyDaysMs

        // Release-mode manager ignores debug preview completely
        val releaseManager = EntitlementManager(
            context = prefsCtx,
            clockMillis = { wallMs },
            elapsedRealtimeMillis = { elapsedMs },
            isDebugBuild = false,
        )
        releaseManager.setDebugProPreview(true)
        assertFalse(releaseManager.state.value.isPro)
        assertFalse(releaseManager.state.value.debugProPreviewEnabled)

        // Apply 30-day server entitlement on up to 2 devices
        releaseManager.applyServerEntitlement(
            uid = "uid-nexio-1",
            email = "user@example.com",
            serverNowMillis = serverStartMs,
            expiresAtMillis = serverExpiryMs,
            deviceIds = listOf("dev-1"),
            lastCode = "NEXIO30DAY",
        )
        assertTrue(releaseManager.state.value.isPro)
        assertEquals(30, releaseManager.state.value.remainingDays)
        assertEquals(com.example.core.entitlement.ProSource.FIREBASE, releaseManager.state.value.proSource)
        assertFalse(releaseManager.state.value.proEndedNeedsRenew)

        // Advance 1 day offline within 3-day grace -> stays Pro (OFFLINE_GRACE, 29 days left)
        val oneDayMs = 86_400_000L
        wallMs += oneDayMs
        elapsedMs += oneDayMs
        releaseManager.refreshEntitlement()
        assertTrue(releaseManager.state.value.isPro)
        assertEquals(29, releaseManager.state.value.remainingDays)
        assertEquals(com.example.core.entitlement.ProSource.OFFLINE_GRACE, releaseManager.state.value.proSource)

        // Rewinding phone clock backwards by 10 days -> rejected safely (cannot extend Pro)
        wallMs -= 10L * oneDayMs
        releaseManager.refreshEntitlement()
        assertFalse(releaseManager.state.value.isPro)
        assertEquals(EntitlementTier.FREE, releaseManager.state.value.tier)

        // Restore valid monotonic clock & advance past 3-day offline grace -> drops to FREE until server sync
        wallMs += 10L * oneDayMs + 3L * oneDayMs
        elapsedMs += 3L * oneDayMs
        releaseManager.refreshEntitlement()
        assertFalse(releaseManager.state.value.isPro)
        assertEquals(EntitlementTier.FREE, releaseManager.state.value.tier)

        // Past 30-day expiry -> auto-drops to FREE and sets proEndedNeedsRenew = true
        releaseManager.applyServerEntitlement(
            uid = "uid-nexio-1",
            email = "user@example.com",
            serverNowMillis = serverExpiryMs + 1_000L,
            expiresAtMillis = serverExpiryMs,
            deviceIds = listOf("dev-1"),
            lastCode = "NEXIO30DAY",
        )
        assertFalse(releaseManager.state.value.isPro)
        assertEquals(EntitlementTier.FREE, releaseManager.state.value.tier)
        assertTrue(releaseManager.state.value.proEndedNeedsRenew)

        // Debug-mode manager toggles Pro Preview cleanly when enabled
        val debugManager = EntitlementManager(
            context = prefsCtx,
            clockMillis = { wallMs },
            elapsedRealtimeMillis = { elapsedMs },
            isDebugBuild = true,
        )
        debugManager.setDebugProPreview(true)
        assertTrue(debugManager.state.value.isPro)
        assertTrue(debugManager.state.value.debugProPreviewEnabled)
        debugManager.setDebugProPreview(false)
        assertFalse(debugManager.state.value.isPro)
    }

    @Test
    fun `theme controller persists 6 accent presets and orb controller clamps size`() {
        val prefsCtx = TestPrefsContext()
        val themeController = com.example.ui.theme.ThemeController(prefsCtx)
        assertEquals(6, com.example.ui.theme.AccentPreset.entries.size)

        themeController.setAccentPreset(com.example.ui.theme.AccentPreset.ROSE)
        assertEquals(com.example.ui.theme.AccentPreset.ROSE, themeController.state.value.accent)

        val reloadedTheme = com.example.ui.theme.ThemeController(prefsCtx)
        assertEquals(com.example.ui.theme.AccentPreset.ROSE, reloadedTheme.state.value.accent)

        val orbController = com.example.modules.voice.OrbController(prefsCtx)
        orbController.setOrbSizeDp(200f)
        assertEquals(com.example.modules.voice.OrbUiState.MAX_ORB_SIZE_DP, orbController.state.value.orbSizeDp)
        orbController.setOrbSizeDp(12f)
        assertEquals(com.example.modules.voice.OrbUiState.MIN_ORB_SIZE_DP, orbController.state.value.orbSizeDp)
        orbController.setOrbEnabled(true)
        assertTrue(com.example.modules.voice.OrbController(prefsCtx).state.value.orbEnabled)
    }
}

private object TestEd25519Signer {
    private val P = java.math.BigInteger.ONE.shiftLeft(255).subtract(java.math.BigInteger.valueOf(19L))
    private val L = java.math.BigInteger.ONE.shiftLeft(252)
        .add(java.math.BigInteger("27742317777372353535851937790883648493"))
    private val TWO = java.math.BigInteger.valueOf(2L)
    private val D = java.math.BigInteger.valueOf(-121665L)
        .multiply(java.math.BigInteger.valueOf(121666L).modInverse(P)).mod(P)
    private val TWO_D = D.multiply(TWO).mod(P)
    private val P_PLUS_3_DIV_8 = P.add(java.math.BigInteger.valueOf(3L)).shiftRight(3)
    private val I = TWO.modPow(P.subtract(java.math.BigInteger.ONE).shiftRight(2), P)

    private data class Pt(
        val x: java.math.BigInteger,
        val y: java.math.BigInteger,
        val z: java.math.BigInteger,
        val t: java.math.BigInteger,
    )

    private val NEUTRAL = Pt(java.math.BigInteger.ZERO, java.math.BigInteger.ONE, java.math.BigInteger.ONE, java.math.BigInteger.ZERO)
    private val B: Pt by lazy {
        val yB = java.math.BigInteger.valueOf(4L).multiply(java.math.BigInteger.valueOf(5L).modInverse(P)).mod(P)
        val ySq = yB.multiply(yB).mod(P)
        val u = ySq.subtract(java.math.BigInteger.ONE).mod(P)
        val v = D.multiply(ySq).add(java.math.BigInteger.ONE).mod(P)
        val uv = u.multiply(v.modInverse(P)).mod(P)
        var xB = uv.modPow(P_PLUS_3_DIV_8, P)
        if (xB.multiply(xB).mod(P) != uv) xB = xB.multiply(I).mod(P)
        if (xB.testBit(0)) xB = P.subtract(xB)
        Pt(xB, yB, java.math.BigInteger.ONE, xB.multiply(yB).mod(P))
    }

    // RFC 8032 TEST 1 secret seed (only in unit tests; never in app source)
    private val testSeed = com.example.core.entitlement.LicenseValidator.hexToBytes(
        "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60",
    )
    val testPublicKey = com.example.core.entitlement.LicenseValidator.hexToBytes(
        "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a",
    )

    fun signLicenseCode(payloadJsonOrPipe: String): String {
        val payloadBytes = payloadJsonOrPipe.toByteArray(Charsets.UTF_8)
        val sig = sign(payloadBytes, testSeed, testPublicKey)
        val enc = java.util.Base64.getUrlEncoder().withoutPadding()
        return "NEXIO1.${enc.encodeToString(payloadBytes)}.${enc.encodeToString(sig)}"
    }

    private fun sign(msg: ByteArray, seed: ByteArray, pubKey: ByteArray): ByteArray {
        val h = java.security.MessageDigest.getInstance("SHA-512").digest(seed)
        h[0] = (h[0].toInt() and 248).toByte()
        h[31] = ((h[31].toInt() and 127) or 64).toByte()
        val a = fromLe(h.copyOfRange(0, 32))
        val prefix = h.copyOfRange(32, 64)

        val rDigest = java.security.MessageDigest.getInstance("SHA-512").apply {
            update(prefix)
            update(msg)
        }.digest()
        val r = fromLe(rDigest).mod(L)
        val rBytes = encodePoint(scalarMult(B, r))

        val kDigest = java.security.MessageDigest.getInstance("SHA-512").apply {
            update(rBytes)
            update(pubKey)
            update(msg)
        }.digest()
        val k = fromLe(kDigest).mod(L)
        val s = r.add(k.multiply(a)).mod(L)
        return rBytes + toLe32(s)
    }

    private fun add(p: Pt, q: Pt): Pt {
        val a = p.y.subtract(p.x).multiply(q.y.subtract(q.x)).mod(P)
        val b = p.y.add(p.x).multiply(q.y.add(q.x)).mod(P)
        val c = TWO_D.multiply(p.t).multiply(q.t).mod(P)
        val d = TWO.multiply(p.z).multiply(q.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        return Pt(e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P))
    }

    private fun scalarMult(pt: Pt, s: java.math.BigInteger): Pt {
        var r = NEUTRAL
        var q = pt
        for (i in 0 until s.bitLength()) {
            if (s.testBit(i)) r = add(r, q)
            q = add(q, q)
        }
        return r
    }

    private fun encodePoint(pt: Pt): ByteArray {
        val zInv = pt.z.modInverse(P)
        val x = pt.x.multiply(zInv).mod(P)
        val y = pt.y.multiply(zInv).mod(P)
        val out = toLe32(y)
        if (x.testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
        return out
    }

    private fun fromLe(bytes: ByteArray): java.math.BigInteger =
        java.math.BigInteger(1, bytes.reversedArray())

    private fun toLe32(v: java.math.BigInteger): ByteArray {
        val be = v.toByteArray()
        val out = ByteArray(32)
        var j = 0
        for (i in be.indices.reversed()) {
            if (j < 32) out[j++] = be[i]
        }
        return out
    }
}

private class FakeLiveAudioTransport : com.example.modules.voice.LiveAudioTransport {
    private val _events = kotlinx.coroutines.flow.MutableSharedFlow<com.example.modules.voice.LiveServerEvent>(extraBufferCapacity = 64)
    override val events: kotlinx.coroutines.flow.SharedFlow<com.example.modules.voice.LiveServerEvent> = _events
    override var isConnected: Boolean = false
        private set
    override var activeModelId: String? = null
        private set

    val sentAudioChunks = mutableListOf<ByteArray>()
    val sentTextTurns = mutableListOf<String>()

    override suspend fun connect(
        apiKey: String,
        candidateModels: List<String>,
        systemInstruction: String,
        voiceName: String,
    ): Result<String> {
        isConnected = true
        val model = candidateModels.firstOrNull() ?: "gemini-2.5-flash-native-audio-preview-09-2025"
        activeModelId = model
        _events.tryEmit(com.example.modules.voice.LiveServerEvent.SetupComplete(model))
        return Result.success(model)
    }

    override fun sendAudioChunk(pcm16kMonoBytes: ByteArray): Boolean {
        if (!isConnected) return false
        sentAudioChunks += pcm16kMonoBytes
        return true
    }

    override fun sendTextTurn(text: String): Boolean {
        if (!isConnected) return false
        sentTextTurns += text
        return true
    }

    override fun disconnect() {
        isConnected = false
        activeModelId = null
    }

    fun emitEvent(event: com.example.modules.voice.LiveServerEvent) {
        _events.tryEmit(event)
    }
}

private class FakeLiveAudioDevice : com.example.modules.voice.LiveAudioDevice {
    var micCapturing: Boolean = false
        private set
    var flushCount: Int = 0
        private set
    val playedChunks = mutableListOf<Pair<ByteArray, Int>>()
    private var frameListener: ((ByteArray, Float) -> Unit)? = null

    override fun startCapture(
        useSystemAudioCapture: Boolean,
        onPcmChunk: (pcm16kBytes: ByteArray, rmsEnergy: Float) -> Unit,
        onError: (String) -> Unit,
    ) {
        micCapturing = true
        frameListener = onPcmChunk
    }

    fun emitInputFrame(bytes: ByteArray, rms: Float = 0.01f) {
        frameListener?.invoke(bytes, rms)
    }

    override fun enqueueOutputAudio(pcmBytes: ByteArray, sampleRateHz: Int) {
        playedChunks += pcmBytes to sampleRateHz
    }

    override fun flushOutputAudio() {
        flushCount++
    }

    override fun stopAll() {
        micCapturing = false
        frameListener = null
        flushOutputAudio()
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


