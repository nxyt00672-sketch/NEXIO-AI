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
                    .body("""{"models":[{"name":"models/gemini-2.5-flash"}]}""".toResponseBody("application/json".toMediaType()))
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

        val result = client.checkHealth("AIzaSyValidMockKey12345", "gemini-2.5-flash")
        assertTrue(result is AiHealthResult.Healthy)
        val healthy = result as AiHealthResult.Healthy
        assertEquals("gemini-2.5-flash", healthy.activeModel)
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

        val result = client.checkHealth("bad-key-value-123456", "gemini-2.5-flash")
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
                modelId = "gemini-2.5-flash",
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
}


