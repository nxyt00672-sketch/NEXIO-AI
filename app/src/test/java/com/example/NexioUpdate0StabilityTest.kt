package com.example

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.core.ai.AiConversationTurn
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
import com.example.core.ai.CompanionMode
import com.example.core.ai.ConnectionManager
import com.example.core.ai.ConnectionStatus
import com.example.core.ai.GeminiApiClient
import com.example.core.crash.NexioCrashRecoveryStore
import com.example.core.security.ApiKeyStore
import com.example.core.security.NexioBase64
import com.example.core.security.StoredKeyMetadata
import com.example.modules.automation.AutomationQueueStore
import com.example.modules.automation.AutomationRulesEngine
import com.example.modules.automation.NexioPhoneToolCatalog
import com.example.modules.automation.YouTubeAutomationModule
import com.example.modules.automation.YouTubeContentFormat
import com.example.modules.chat.ChatHistorySnapshot
import com.example.modules.chat.ChatHistoryStore
import com.example.modules.chat.ChatLanguageMode
import com.example.modules.chat.ChatMessage
import com.example.modules.chat.ChatModule
import com.example.modules.chat.ChatRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class NexioUpdate0StabilityTest {

    @Test
    fun `crash recovery store writes redacted local crash log and clears after loading`() = runTest {
        val tempDir = Files.createTempDirectory("nexio_crash_test").toFile()
        try {
            val crashFile = File(tempDir, "nexio_last_crash.txt")
            val dispatcher = UnconfinedTestDispatcher(testScheduler)
            val store = NexioCrashRecoveryStore(crashFile = crashFile, ioDispatcher = dispatcher)

            val secretThrowable = IllegalStateException(
                "Call failed with AIzaSyTestSecretKey1234567890 x-goog-api-key=AIzaAnotherKey999 Bearer ya29.abc.xyz",
            )
            store.recordCrashSync("main", secretThrowable)

            assertTrue(crashFile.exists())
            val savedText = crashFile.readText(Charsets.UTF_8)
            assertFalse(savedText.contains("AIzaSyTestSecretKey"))
            assertFalse(savedText.contains("AIzaAnotherKey999"))
            assertFalse(savedText.contains("ya29.abc.xyz"))
            assertTrue(savedText.contains("[REDACTED_API_KEY]"))
            assertTrue(savedText.contains("Thread: main"))

            store.loadLastCrashAsync()
            advanceUntilIdle()

            val recovered = store.recoveredCrashLog.value
            assertNotNull(recovered)
            assertTrue(recovered!!.contains("IllegalStateException"))
            assertFalse(crashFile.exists())

            store.dismissRecoveredCrash()
            assertNull(store.recoveredCrashLog.value)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `nexio base64 handles standard, url-safe, binary payloads and rejects invalid input cleanly`() {
        val raw = byteArrayOf(0x00, 0x10, -1, 0x42, 0x7F, -128, 0x55)
        val encoded = NexioBase64.encode(raw)
        assertArrayEquals(raw, NexioBase64.decode(encoded))

        val urlEncodedWithoutPadding = encoded.replace('+', '-').replace('/', '_').trimEnd('=')
        assertArrayEquals(raw, NexioBase64.decode(urlEncodedWithoutPadding))

        assertNull(NexioBase64.decode("not*valid!base64"))
        assertEquals(0, NexioBase64.decode("   ")?.size)
    }

    @Test
    fun `chat history store restores messages across process death without overwriting newer edits`() = runTest {
        val tempDir = Files.createTempDirectory("nexio_chat_history").toFile()
        try {
            val historyFile = File(tempDir, "chat_history.json")
            val historyStore = ChatHistoryStore(historyFile)
            historyStore.save(
                ChatHistorySnapshot(
                    messages = listOf(
                        ChatMessage(id = "u1", role = ChatRole.USER, text = "Namaste"),
                        ChatMessage(id = "a1", role = ChatRole.ASSISTANT, text = "Namaste! Kaise ho?", isLiked = true),
                    ),
                    languageMode = ChatLanguageMode.HINGLISH,
                    companionMode = CompanionMode.NORMAL,
                ),
            )

            val context = Update0PrefsContext()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val keyStore = Update0KeyStore().apply { saveApiKey("gemini", "AIzaTestKey123456789012") }
            val connMgr = ConnectionManager(
                context = context,
                keyStore = keyStore,
                provider = Update0FakeProvider(),
                ioDispatcher = dispatcher,
            )

            val restoredChat = ChatModule(
                connectionManager = connMgr,
                dispatcher = dispatcher,
                historyStore = historyStore,
            )
            advanceUntilIdle()

            assertEquals(2, restoredChat.state.value.messages.size)
            assertEquals(ChatLanguageMode.HINGLISH, restoredChat.state.value.languageMode)
            assertTrue(restoredChat.state.value.messages[1].isLiked)

            // Now simulate a fresh ChatModule whose user switches language before init finishes
            val fastChat = ChatModule(
                connectionManager = connMgr,
                dispatcher = dispatcher,
                historyStore = historyStore,
            )
            fastChat.setLanguageMode(ChatLanguageMode.ENGLISH)
            advanceUntilIdle()
            assertEquals(ChatLanguageMode.ENGLISH, fastChat.state.value.languageMode)

            connMgr.release()
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `gemini api client defensively parses empty, html, safety-blocked, malformed, and http error responses`() = runTest {
        fun clientWithResponse(code: Int, body: String): GeminiApiClient {
            val okHttp = OkHttpClient.Builder()
                .addInterceptor(
                    Interceptor { chain ->
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(code)
                            .message("Test")
                            .body(body.toResponseBody("application/json".toMediaType()))
                            .build()
                    },
                )
                .build()
            return GeminiApiClient(
                baseUrl = "https://example.invalid",
                maxRetryAttempts = 1,
                baseRetryDelayMs = 1L,
                maxRetryDelayMs = 2L,
                httpClient = okHttp,
            )
        }

        val req = AiGenerationRequest(prompt = "Hello", modelId = "gemini-3.8-flash")

        val emptyRes = clientWithResponse(200, "").generateContent("AIzaKey1234567890", req)
        assertTrue(emptyRes is AiGenerationResult.Failure && emptyRes.error is AiError.ParseError)

        val htmlRes = clientWithResponse(200, "<html>502 Bad Gateway</html>").generateContent("AIzaKey1234567890", req)
        assertTrue(htmlRes is AiGenerationResult.Failure && htmlRes.error is AiError.ParseError)

        val safetyRes = clientWithResponse(
            200,
            """{"promptFeedback":{"blockReason":"SAFETY"},"candidates":[]}""",
        ).generateContent("AIzaKey1234567890", req)
        assertTrue(safetyRes is AiGenerationResult.Failure && safetyRes.error.message.contains("SAFETY"))

        val missingPartsRes = clientWithResponse(
            200,
            """{"candidates":[{"content":{}}]}""",
        ).generateContent("AIzaKey1234567890", req)
        assertTrue(missingPartsRes is AiGenerationResult.Failure && missingPartsRes.error is AiError.ParseError)

        val invalidKey400 = clientWithResponse(
            400,
            """{"error":{"status":"INVALID_ARGUMENT","message":"API key not valid."}}""",
        ).generateContent("AIzaKey1234567890", req)
        assertTrue(invalidKey400 is AiGenerationResult.Failure && invalidKey400.error is AiError.InvalidApiKey)

        val auth403 = clientWithResponse(
            403,
            """{"error":{"status":"PERMISSION_DENIED","message":"Forbidden"}}""",
        ).generateContent("AIzaKey1234567890", req)
        assertTrue(auth403 is AiGenerationResult.Failure && auth403.error is AiError.InvalidApiKey)

        val missing404 = clientWithResponse(
            404,
            """{"error":{"status":"NOT_FOUND","message":"Model not found"}}""",
        ).generateContent("AIzaKey1234567890", req)
        assertTrue(missing404 is AiGenerationResult.Failure && missing404.error is AiError.ClientError)

        val quota429 = clientWithResponse(
            429,
            """{"error":{"status":"RESOURCE_EXHAUSTED","message":"Quota exceeded"}}""",
        ).generateContent("AIzaKey1234567890", req)
        assertTrue(quota429 is AiGenerationResult.Failure && quota429.error is AiError.QuotaExceeded)

        val server500 = clientWithResponse(
            500,
            """{"error":{"status":"INTERNAL","message":"Backend error"}}""",
        ).generateContent("AIzaKey1234567890", req)
        assertTrue(server500 is AiGenerationResult.Failure && server500.error is AiError.ServerError)

        // Tool turn malformed element list guard (must not throw ClassCastException)
        val rawClient = clientWithResponse(200, "{}")
        val malformedToolTurn = rawClient.parseToolTurnResponse(
            body = """{"candidates":["invalid_entry",{"content":{"parts":["bad_part",{"text":"Clean text fallback"}]}}]}""",
            modelId = "gemini-3.8-flash",
            latencyMs = 12L,
        )
        assertTrue(malformedToolTurn is AiToolTurnResult.TextResponse)
        assertEquals("Clean text fallback", (malformedToolTurn as AiToolTurnResult.TextResponse).text)
    }

    @Test
    fun `chat skips heavy tool declarations on casual messages and caches resolved fast flash model`() = runTest {
        assertFalse(NexioPhoneToolCatalog.shouldAttachToolsForPrompt("hello ai assistant"))
        assertFalse(NexioPhoneToolCatalog.shouldAttachToolsForPrompt("How are you today?"))
        assertTrue(NexioPhoneToolCatalog.shouldAttachToolsForPrompt("Open YouTube"))
        assertTrue(NexioPhoneToolCatalog.shouldAttachToolsForPrompt("Tap Delete message"))
        assertTrue(NexioPhoneToolCatalog.shouldAttachToolsForPrompt("Set a timer for 5 minutes"))
        assertTrue(NexioPhoneToolCatalog.shouldAttachToolsForPrompt("Kholo Chrome"))

        val context = Update0PrefsContext()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val keyStore = Update0KeyStore().apply { saveApiKey("gemini", "AIzaTestKey123456789012") }
        val recordedModels = mutableListOf<String>()
        val fakeProvider = object : Update0FakeProvider() {
            override suspend fun checkHealth(apiKey: String, preferredModelId: String): AiHealthResult {
                return AiHealthResult.Healthy(
                    providerId = AiProviderId.GEMINI,
                    activeModel = "gemini-2.5-flash",
                    availableModels = listOf("gemini-2.5-flash", "gemini-2.5-pro"),
                    latencyMs = 45L,
                    liveAudioModels = emptyList(),
                )
            }

            override suspend fun generateContent(apiKey: String, request: AiGenerationRequest): AiGenerationResult {
                recordedModels.add(request.modelId)
                return if (request.modelId == "gemini-2.5-flash") {
                    AiGenerationResult.Success(text = "Hi!", modelId = request.modelId, latencyMs = 30L)
                } else {
                    AiGenerationResult.Failure(AiError.ClientError(404, "Model not found"))
                }
            }
        }

        val connMgr = ConnectionManager(
            context = context,
            keyStore = keyStore,
            provider = fakeProvider,
            ioDispatcher = dispatcher,
        )

        val firstRes = connMgr.generateContent("hi")
        assertTrue(firstRes is AiGenerationResult.Success)
        assertEquals("gemini-2.5-flash", connMgr.state.value.resolvedRemoteModel)

        recordedModels.clear()
        val secondRes = connMgr.generateContent("how are you")
        assertTrue(secondRes is AiGenerationResult.Success)
        // Second message hits the cached fast flash model directly with 1 call (no 404 cascade)
        assertEquals(listOf("gemini-2.5-flash"), recordedModels)
        assertTrue(connMgr.state.value.status is ConnectionStatus.Connected)

        connMgr.selectModel("gemini-3.8-flash")
        assertNull(connMgr.state.value.resolvedRemoteModel)

        connMgr.release()
    }

    @Test
    fun `automation rules and youtube queue preserve local edits made before initial store load finishes`() = runTest {
        val tempDir = Files.createTempDirectory("nexio_store_race").toFile()
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                produceFile = { File(tempDir, "automation.preferences_pb") },
            )
            val store = AutomationQueueStore(dataStore)
            // Pre-populate store with saved state
            store.saveAutomationRules(
                listOf(
                    com.example.modules.automation.AutomationRule(
                        id = "old_1",
                        name = "Old Rule 1",
                        triggerType = com.example.modules.automation.AutomationTriggerType.MANUAL_ONE_TAP,
                        promptTemplate = "old prompt 1",
                        actionType = com.example.modules.automation.AutomationActionType.SHARE_NOTE_DRAFT,
                    ),
                    com.example.modules.automation.AutomationRule(
                        id = "old_2",
                        name = "Old Rule 2",
                        triggerType = com.example.modules.automation.AutomationTriggerType.MANUAL_ONE_TAP,
                        promptTemplate = "old prompt 2",
                        actionType = com.example.modules.automation.AutomationActionType.SHARE_NOTE_DRAFT,
                    ),
                ),
            )

            val context = Update0PrefsContext()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val keyStore = Update0KeyStore()
            val connMgr = ConnectionManager(context, keyStore, Update0FakeProvider(), ioDispatcher = dispatcher)

            val rulesEngine = AutomationRulesEngine(
                connectionManager = connMgr,
                queueStore = store,
                dispatcher = dispatcher,
            )
            // Create a new rule synchronously before init coroutine finishes loading
            val created = rulesEngine.createRule(
                nameRaw = "New Immediate Rule",
                triggerType = com.example.modules.automation.AutomationTriggerType.MANUAL_ONE_TAP,
                promptRaw = "Fresh prompt",
                actionType = com.example.modules.automation.AutomationActionType.SHARE_NOTE_DRAFT,
            )
            assertNotNull(created)

            advanceUntilIdle()
            rulesEngine.awaitPersistence()

            assertTrue(rulesEngine.state.value.rules.any { it.id == created!!.id })

            val ytModule = YouTubeAutomationModule(
                connectionManager = connMgr,
                queueStore = store,
                dispatcher = dispatcher,
            )
            val queued = ytModule.addIdeaToQueue("Kotlin Coroutines", YouTubeContentFormat.TUTORIAL)
            assertNotNull(queued)
            advanceUntilIdle()
            ytModule.awaitPersistence()

            assertTrue(ytModule.state.value.queueItems.any { it.topic == "Kotlin Coroutines" })
            connMgr.release()
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

private class Update0KeyStore : ApiKeyStore {
    private val map = mutableMapOf<String, String>()
    override fun saveApiKey(providerId: String, rawKey: String): StoredKeyMetadata {
        map[providerId] = rawKey
        return StoredKeyMetadata("••••${rawKey.takeLast(4)}", System.currentTimeMillis(), "AES-256-GCM")
    }
    override fun getApiKey(providerId: String): String? = map[providerId]
    override fun getKeyMetadata(providerId: String): StoredKeyMetadata? =
        map[providerId]?.let { StoredKeyMetadata("••••${it.takeLast(4)}", 0L, "AES-256-GCM") }
    override fun clearApiKey(providerId: String) {
        map.remove(providerId)
    }
}

private open class Update0FakeProvider : AiProvider {
    override val providerId: AiProviderId = AiProviderId.GEMINI
    override val supportedModels: List<AiModelOption> = listOf(
        AiModelOption("gemini-4-hydrogen", "Gemini 4 Hydrogen", "Balanced"),
        AiModelOption("gemini-3.8-flash", "Gemini 3.8 Flash", "Fast"),
    )
    override suspend fun checkHealth(apiKey: String, preferredModelId: String): AiHealthResult =
        AiHealthResult.Healthy(providerId, preferredModelId, supportedModels.map { it.id }, 25L, emptyList())
    override suspend fun generateContent(apiKey: String, request: AiGenerationRequest): AiGenerationResult =
        AiGenerationResult.Success("OK", request.modelId, 20L)
    override suspend fun generateWithRawContents(
        apiKey: String,
        modelId: String,
        systemInstruction: String?,
        contents: List<Map<String, Any?>>,
        tools: List<Map<String, Any>>,
        maxOutputTokens: Int,
    ): AiToolTurnResult = AiToolTurnResult.TextResponse("OK", modelId, 20L)
    override suspend fun synthesizeSpeech(
        apiKey: String,
        text: String,
        voiceName: String,
        modelId: String,
    ): AiTtsResult = AiTtsResult.Success(ByteArray(4), 24_000, modelId)
}

private class Update0PrefsContext : ContextWrapper(null) {
    private val values = mutableMapOf<String, Any?>()
    private val prefs = object : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) values[key] = value
            }
            override fun putStringSet(key: String?, valuesSet: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) values[key] = value
            }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) values[key] = value
            }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) values[key] = value
            }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) values[key] = value
            }
            override fun remove(key: String?): SharedPreferences.Editor = apply { values.remove(key) }
            override fun clear(): SharedPreferences.Editor = apply { values.clear() }
            override fun commit(): Boolean = true
            override fun apply() = Unit
        }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }

    override fun getApplicationContext(): Context = this
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    override fun getSystemService(name: String): Any? = null
}
