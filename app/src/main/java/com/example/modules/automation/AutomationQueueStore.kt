package com.example.modules.automation

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.util.UUID

enum class YouTubeContentFormat(val label: String, val durationHint: String) {
    LONG_FORM("Long Video", "8–12 min structured video"),
    SHORTS("Shorts", "30–60 sec fast hook"),
    TUTORIAL("Tutorial", "Step-by-step walkthrough"),
}

enum class YouTubeQueueStatus(val label: String) {
    IDEA("Queued Idea"),
    DRAFTING("Drafting…"),
    READY("Draft Ready"),
    OPENED("Opened in YouTube"),
    FAILED("Needs Retry"),
}

data class YouTubeContentItem(
    val id: String = UUID.randomUUID().toString(),
    val topic: String,
    val format: YouTubeContentFormat = YouTubeContentFormat.LONG_FORM,
    val status: YouTubeQueueStatus = YouTubeQueueStatus.IDEA,
    val title: String = "",
    val hook: String = "",
    val description: String = "",
    val tags: String = "",
    val chapters: String = "",
    val scriptOutline: String = "",
    val youtubeTarget: String = "",
    val errorNote: String? = null,
    val updatedAtMillis: Long = System.currentTimeMillis(),
) {
    fun hasCompleteDraft(): Boolean =
        title.isNotBlank() && description.isNotBlank()

    fun formattedSharePackage(): String = buildString {
        val cleanTitle = title.ifBlank { topic }
        appendLine("Title: $cleanTitle")
        if (hook.isNotBlank()) {
            appendLine()
            appendLine("Hook: $hook")
        }
        if (description.isNotBlank()) {
            appendLine()
            appendLine("Description:")
            appendLine(description)
        }
        if (chapters.isNotBlank()) {
            appendLine()
            appendLine("Chapters:")
            appendLine(chapters)
        }
        if (tags.isNotBlank()) {
            appendLine()
            appendLine("Tags: $tags")
        }
        if (scriptOutline.isNotBlank()) {
            appendLine()
            appendLine("Script Outline:")
            appendLine(scriptOutline)
        }
    }.trim()
}

enum class AutomationTriggerType(val label: String) {
    MANUAL_ONE_TAP("One-Tap Trigger"),
    QUEUED_PROMPT("Queued Prompt"),
    SCHEDULED_WINDOW("Scheduled Window"),
}

enum class AutomationActionType(val label: String) {
    YOUTUBE_CONTENT_PREP("YouTube Content Prep"),
    OPEN_YOUTUBE_RESEARCH("Open YouTube Search"),
    SHARE_NOTE_DRAFT("Share / Save Note"),
    SET_REMINDER_ALARM("Set Reminder Alarm"),
    OPEN_SAFE_URL("Open HTTPS Link"),
}

enum class AutomationRunStatus(val label: String) {
    IDLE("Ready"),
    RUNNING("Running"),
    PAUSED("Paused"),
    AWAITING_CONFIRMATION("Confirm Action"),
    COMPLETED("Completed"),
    CANCELLED("Cancelled"),
    FAILED("Needs Attention"),
}

data class AutomationRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val triggerType: AutomationTriggerType,
    val scheduleLabel: String = "On-Demand",
    val promptTemplate: String,
    val actionType: AutomationActionType,
    val actionTarget: String = "",
    val isEnabled: Boolean = true,
    val lastRunStatus: AutomationRunStatus = AutomationRunStatus.IDLE,
    val lastOutput: String = "",
    val lastError: String? = null,
    val lastRunAtMillis: Long? = null,
)

data class PersistedAutomationSnapshot(
    val youtubeQueue: List<YouTubeContentItem> = emptyList(),
    val rules: List<AutomationRule> = emptyList(),
    val hasSavedRules: Boolean = false,
)

/**
 * Lightweight DataStore-backed persistence for the local YouTube content queue
 * and general automation rules. Never touches the network or blocks the main thread.
 */
class AutomationQueueStore(
    private val dataStore: DataStore<Preferences>,
) {
    suspend fun loadSnapshot(): PersistedAutomationSnapshot {
        val prefs = runCatching {
            dataStore.data
                .catch { exception ->
                    if (exception is IOException) emit(emptyPreferences()) else throw exception
                }
                .first()
        }.getOrElse { emptyPreferences() }

        val queue = decodeYouTubeQueue(prefs[KEY_YOUTUBE_QUEUE_JSON])
        val hasRules = prefs[KEY_HAS_SAVED_RULES] ?: false
        val rules = decodeRules(prefs[KEY_AUTOMATION_RULES_JSON])
        return PersistedAutomationSnapshot(
            youtubeQueue = queue,
            rules = rules,
            hasSavedRules = hasRules,
        )
    }

    suspend fun saveYouTubeQueue(items: List<YouTubeContentItem>) {
        val bounded = items.take(MAX_YOUTUBE_QUEUE_ITEMS)
        val encoded = encodeYouTubeQueue(bounded)
        runCatching {
            dataStore.edit { prefs ->
                prefs[KEY_YOUTUBE_QUEUE_JSON] = encoded
            }
        }
    }

    suspend fun saveAutomationRules(rules: List<AutomationRule>) {
        val bounded = rules.take(MAX_AUTOMATION_RULES)
        val encoded = encodeRules(bounded)
        runCatching {
            dataStore.edit { prefs ->
                prefs[KEY_HAS_SAVED_RULES] = true
                prefs[KEY_AUTOMATION_RULES_JSON] = encoded
            }
        }
    }

    companion object {
        private const val MAX_YOUTUBE_QUEUE_ITEMS = 30
        private const val MAX_AUTOMATION_RULES = 25
        private val KEY_YOUTUBE_QUEUE_JSON = stringPreferencesKey("youtube_queue_json")
        private val KEY_AUTOMATION_RULES_JSON = stringPreferencesKey("automation_rules_json")
        private val KEY_HAS_SAVED_RULES = booleanPreferencesKey("has_saved_rules")

        private val moshi: Moshi = Moshi.Builder().build()
        private val listMapAdapter = moshi.adapter<List<Map<String, Any?>>>(
            Types.newParameterizedType(
                List::class.java,
                Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java),
            ),
        )

        fun create(context: Context): AutomationQueueStore {
            val appCtx = context.applicationContext
            val store = PreferenceDataStoreFactory.create(
                scope = CoroutineScope(
                    SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> },
                ),
                produceFile = { appCtx.preferencesDataStoreFile("nexio_automation_store") },
            )
            return AutomationQueueStore(dataStore = store)
        }

        internal fun encodeYouTubeQueue(items: List<YouTubeContentItem>): String {
            val list = items.map { item ->
                val safeStatus = if (item.status == YouTubeQueueStatus.DRAFTING) {
                    YouTubeQueueStatus.IDEA
                } else {
                    item.status
                }
                buildMap<String, Any?> {
                    put("id", item.id)
                    put("topic", item.topic)
                    put("format", item.format.name)
                    put("status", safeStatus.name)
                    put("title", item.title)
                    put("hook", item.hook)
                    put("description", item.description)
                    put("tags", item.tags)
                    put("chapters", item.chapters)
                    put("scriptOutline", item.scriptOutline)
                    put("youtubeTarget", item.youtubeTarget)
                    if (item.errorNote != null) put("errorNote", item.errorNote)
                    put("updatedAtMillis", item.updatedAtMillis)
                }
            }
            return listMapAdapter.toJson(list)
        }

        internal fun decodeYouTubeQueue(raw: String?): List<YouTubeContentItem> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val list = listMapAdapter.fromJson(raw).orEmpty()
                list.mapNotNull { obj ->
                    val topic = (obj["topic"] as? String)?.trim().orEmpty()
                    if (topic.isEmpty()) return@mapNotNull null
                    val format = YouTubeContentFormat.entries
                        .firstOrNull { it.name == (obj["format"] as? String) }
                        ?: YouTubeContentFormat.LONG_FORM
                    val status = YouTubeQueueStatus.entries
                        .firstOrNull { it.name == (obj["status"] as? String) }
                        ?: YouTubeQueueStatus.IDEA
                    YouTubeContentItem(
                        id = (obj["id"] as? String)?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                        topic = topic,
                        format = format,
                        status = if (status == YouTubeQueueStatus.DRAFTING) YouTubeQueueStatus.IDEA else status,
                        title = (obj["title"] as? String).orEmpty(),
                        hook = (obj["hook"] as? String).orEmpty(),
                        description = (obj["description"] as? String).orEmpty(),
                        tags = (obj["tags"] as? String).orEmpty(),
                        chapters = (obj["chapters"] as? String).orEmpty(),
                        scriptOutline = (obj["scriptOutline"] as? String).orEmpty(),
                        youtubeTarget = (obj["youtubeTarget"] as? String).orEmpty(),
                        errorNote = (obj["errorNote"] as? String)?.takeIf { it.isNotBlank() },
                        updatedAtMillis = (obj["updatedAtMillis"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                    )
                }
            }.getOrDefault(emptyList())
        }

        internal fun encodeRules(rules: List<AutomationRule>): String {
            val list = rules.map { rule ->
                val stableStatus = if (rule.lastRunStatus == AutomationRunStatus.RUNNING ||
                    rule.lastRunStatus == AutomationRunStatus.AWAITING_CONFIRMATION
                ) {
                    AutomationRunStatus.IDLE
                } else {
                    rule.lastRunStatus
                }
                buildMap<String, Any?> {
                    put("id", rule.id)
                    put("name", rule.name)
                    put("triggerType", rule.triggerType.name)
                    put("scheduleLabel", rule.scheduleLabel)
                    put("promptTemplate", rule.promptTemplate)
                    put("actionType", rule.actionType.name)
                    put("actionTarget", rule.actionTarget)
                    put("isEnabled", rule.isEnabled)
                    put("lastRunStatus", stableStatus.name)
                    put("lastOutput", rule.lastOutput)
                    if (rule.lastError != null) put("lastError", rule.lastError)
                    if (rule.lastRunAtMillis != null) put("lastRunAtMillis", rule.lastRunAtMillis)
                }
            }
            return listMapAdapter.toJson(list)
        }

        internal fun decodeRules(raw: String?): List<AutomationRule> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val list = listMapAdapter.fromJson(raw).orEmpty()
                list.mapNotNull { obj ->
                    val name = (obj["name"] as? String)?.trim().orEmpty()
                    val prompt = (obj["promptTemplate"] as? String)?.trim().orEmpty()
                    if (name.isEmpty() || prompt.isEmpty()) return@mapNotNull null
                    val trigger = AutomationTriggerType.entries
                        .firstOrNull { it.name == (obj["triggerType"] as? String) }
                        ?: AutomationTriggerType.MANUAL_ONE_TAP
                    val action = AutomationActionType.entries
                        .firstOrNull { it.name == (obj["actionType"] as? String) }
                        ?: AutomationActionType.SHARE_NOTE_DRAFT
                    val status = AutomationRunStatus.entries
                        .firstOrNull { it.name == (obj["lastRunStatus"] as? String) }
                        ?: AutomationRunStatus.IDLE
                    AutomationRule(
                        id = (obj["id"] as? String)?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                        name = name,
                        triggerType = trigger,
                        scheduleLabel = (obj["scheduleLabel"] as? String)?.takeIf { it.isNotBlank() } ?: "On-Demand",
                        promptTemplate = prompt,
                        actionType = action,
                        actionTarget = (obj["actionTarget"] as? String).orEmpty(),
                        isEnabled = (obj["isEnabled"] as? Boolean) ?: true,
                        lastRunStatus = status,
                        lastOutput = (obj["lastOutput"] as? String).orEmpty(),
                        lastError = (obj["lastError"] as? String)?.takeIf { it.isNotBlank() },
                        lastRunAtMillis = (obj["lastRunAtMillis"] as? Number)?.toLong(),
                    )
                }
            }.getOrDefault(emptyList())
        }
    }
}
