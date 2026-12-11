package com.example.modules.chat

import android.content.Context
import com.example.core.ai.CompanionMode
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class ChatHistorySnapshot(
    val messages: List<ChatMessage> = emptyList(),
    val languageMode: ChatLanguageMode = ChatLanguageMode.AUTO,
    val companionMode: CompanionMode = CompanionMode.NORMAL,
)

/**
 * Lightweight local JSON persistence for recent chat turns and mode preferences so
 * configuration changes, split-screen, and process death restore seamlessly off the main thread.
 */
class ChatHistoryStore(
    private val historyFile: File,
    private val ioDispatcher: CoroutineDispatcher? = null,
) {
    private val moshi: Moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java),
    )

    @Suppress("UNCHECKED_CAST")
    suspend fun load(): ChatHistorySnapshot = runOffMainThread {
        runCatching {
            if (!historyFile.exists()) return@runCatching ChatHistorySnapshot()
            val text = historyFile.readText(Charsets.UTF_8)
            if (text.isBlank()) return@runCatching ChatHistorySnapshot()
            val root = mapAdapter.fromJson(text) ?: return@runCatching ChatHistorySnapshot()
            val langName = root["languageMode"] as? String
            val modeName = root["companionMode"] as? String
            val language = ChatLanguageMode.entries.firstOrNull { it.name == langName } ?: ChatLanguageMode.AUTO
            val companion = CompanionMode.entries.firstOrNull { it.name == modeName } ?: CompanionMode.NORMAL
            val rawMsgs = (root["messages"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
            val messages = rawMsgs.mapNotNull { m ->
                val roleName = m["role"] as? String ?: return@mapNotNull null
                val role = ChatRole.entries.firstOrNull { it.name == roleName } ?: return@mapNotNull null
                val msgText = (m["text"] as? String).orEmpty()
                if (msgText.isBlank()) return@mapNotNull null
                ChatMessage(
                    id = (m["id"] as? String).orEmpty().ifBlank { java.util.UUID.randomUUID().toString() },
                    role = role,
                    text = msgText,
                    languageLabel = (m["languageLabel"] as? String).orEmpty(),
                    latencyMs = (m["latencyMs"] as? Number)?.toLong(),
                    retryPrompt = m["retryPrompt"] as? String,
                    isLiked = (m["isLiked"] as? Boolean) ?: false,
                    timestampMillis = (m["timestampMillis"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                )
            }.takeLast(MAX_PERSISTED_MESSAGES)

            ChatHistorySnapshot(
                messages = messages,
                languageMode = language,
                companionMode = companion,
            )
        }.getOrDefault(ChatHistorySnapshot())
    }

    suspend fun save(snapshot: ChatHistorySnapshot) = runOffMainThread {
        runCatching {
            historyFile.parentFile?.mkdirs()
            val payload = mapOf(
                "languageMode" to snapshot.languageMode.name,
                "companionMode" to snapshot.companionMode.name,
                "messages" to snapshot.messages.takeLast(MAX_PERSISTED_MESSAGES).map { msg ->
                    mapOf(
                        "id" to msg.id,
                        "role" to msg.role.name,
                        "text" to msg.text,
                        "languageLabel" to msg.languageLabel,
                        "latencyMs" to msg.latencyMs,
                        "retryPrompt" to msg.retryPrompt,
                        "isLiked" to msg.isLiked,
                        "timestampMillis" to msg.timestampMillis,
                    )
                },
            )
            historyFile.writeText(mapAdapter.toJson(payload), Charsets.UTF_8)
        }
    }

    private suspend fun <T> runOffMainThread(block: suspend () -> T): T {
        val explicit = ioDispatcher
        if (explicit != null) {
            return withContext(explicit) { block() }
        }
        val onMainThread = runCatching {
            val looper = android.os.Looper.myLooper()
            looper != null && looper == android.os.Looper.getMainLooper()
        }.getOrDefault(false)
        return if (onMainThread) {
            withContext(Dispatchers.IO) { block() }
        } else {
            block()
        }
    }

    companion object {
        private const val FILE_NAME = "nexio_chat_history.json"
        private const val MAX_PERSISTED_MESSAGES = 30

        fun create(context: Context): ChatHistoryStore =
            ChatHistoryStore(File(context.applicationContext.filesDir, FILE_NAME))
    }
}
