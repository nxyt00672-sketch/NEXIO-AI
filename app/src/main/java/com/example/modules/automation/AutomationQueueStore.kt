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

enum class PresetTargetKind(val label: String) {
    YOUTUBE_PACK("YouTube Pack"),
    WORKFLOW_RULE("Prompt / Share Task"),
}

enum class TemplateLanguageMode(val label: String) {
    ENGLISH("English"),
    HINDI("Hindi"),
    HINGLISH("Hinglish"),
}

data class TemplateVariableValues(
    val topic: String = "",
    val channel: String = "",
    val audience: String = "",
    val tone: String = "",
)

data class AutomationPresetTemplate(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val targetKind: PresetTargetKind = PresetTargetKind.YOUTUBE_PACK,
    val languageMode: TemplateLanguageMode = TemplateLanguageMode.ENGLISH,
    val youtubeFormat: YouTubeContentFormat = YouTubeContentFormat.LONG_FORM,
    val topicTemplate: String = "{topic}",
    val titleTemplate: String = "",
    val hookTemplate: String = "",
    val descriptionTemplate: String = "",
    val tagsTemplate: String = "",
    val chaptersTemplate: String = "",
    val scriptTemplate: String = "",
    val promptTemplate: String = "",
    val actionType: AutomationActionType = AutomationActionType.SHARE_NOTE_DRAFT,
    val defaultChannel: String = "",
    val defaultAudience: String = "",
    val defaultTone: String = "Clear & Friendly",
    val isBuiltIn: Boolean = false,
)

object AutomationTemplateSubstitutor {

    fun substitute(
        template: String,
        vars: TemplateVariableValues,
        preset: AutomationPresetTemplate,
    ): String {
        if (template.isBlank()) return ""
        val topicVal = vars.topic.trim().ifBlank { "Creator Topic" }
        val channelVal = vars.channel.trim().ifBlank { preset.defaultChannel.trim() }.ifBlank { "My Channel" }
        val audienceVal = vars.audience.trim().ifBlank { preset.defaultAudience.trim() }.ifBlank { "creators" }
        val toneVal = vars.tone.trim().ifBlank { preset.defaultTone.trim() }.ifBlank { "Clear & Friendly" }
        val languageVal = preset.languageMode.label

        val replacements = listOf(
            "topic" to topicVal,
            "channel" to channelVal,
            "audience" to audienceVal,
            "tone" to toneVal,
            "language" to languageVal,
        )
        var resolved = template
        for ((key, value) in replacements) {
            resolved = resolved
                .replace("{{$key}}", value, ignoreCase = true)
                .replace("{$key}", value, ignoreCase = true)
        }
        return resolved.trim()
    }

    fun toYouTubeContentItem(
        preset: AutomationPresetTemplate,
        vars: TemplateVariableValues,
    ): YouTubeContentItem {
        val topic = substitute(
            template = preset.topicTemplate.ifBlank { "{topic}" },
            vars = vars,
            preset = preset,
        )
        val title = substitute(preset.titleTemplate, vars, preset)
        val hook = substitute(preset.hookTemplate, vars, preset)
        val description = substitute(preset.descriptionTemplate, vars, preset)
        val tags = substitute(preset.tagsTemplate, vars, preset)
        val chapters = substitute(preset.chaptersTemplate, vars, preset)
        val scriptOutline = substitute(preset.scriptTemplate, vars, preset)
        val channel = vars.channel.trim().ifBlank { preset.defaultChannel.trim() }
        val hasDraft = title.isNotBlank() && description.isNotBlank()

        return YouTubeContentItem(
            topic = topic,
            format = preset.youtubeFormat,
            status = if (hasDraft) YouTubeQueueStatus.READY else YouTubeQueueStatus.IDEA,
            title = title.ifBlank { topic },
            hook = hook,
            description = description,
            tags = tags,
            chapters = chapters,
            scriptOutline = scriptOutline,
            youtubeTarget = channel,
        )
    }

    fun toAutomationRule(
        preset: AutomationPresetTemplate,
        vars: TemplateVariableValues,
    ): AutomationRule {
        val topic = vars.topic.trim().ifBlank { "Creator Update" }
        val resolvedName = substitute(
            template = if (vars.topic.isNotBlank()) "${preset.name}: {topic}" else preset.name,
            vars = vars,
            preset = preset,
        )
        val rawPrompt = preset.promptTemplate.ifBlank { preset.topicTemplate.ifBlank { "{topic}" } }
        val substitutedPrompt = substitute(rawPrompt, vars, preset)
        val languageHint = when (preset.languageMode) {
            TemplateLanguageMode.ENGLISH -> "Respond in crisp English."
            TemplateLanguageMode.HINDI -> "Respond in natural Hindi (Devanagari)."
            TemplateLanguageMode.HINGLISH -> "Respond in conversational Hinglish."
        }
        val finalPrompt = "$substitutedPrompt\nTone: ${vars.tone.trim().ifBlank { preset.defaultTone }}. $languageHint"
        val resolvedTarget = substitute(preset.defaultChannel, vars, preset).ifBlank { topic }

        return AutomationRule(
            name = resolvedName.take(64),
            triggerType = AutomationTriggerType.QUEUED_PROMPT,
            scheduleLabel = "${preset.languageMode.label} Preset",
            promptTemplate = finalPrompt,
            actionType = preset.actionType,
            actionTarget = resolvedTarget,
            isEnabled = true,
        )
    }
}

fun defaultBuiltInPresets(): List<AutomationPresetTemplate> = listOf(
    AutomationPresetTemplate(
        id = "preset_yt_tech_pack",
        name = "YouTube Video Pack (EN)",
        targetKind = PresetTargetKind.YOUTUBE_PACK,
        languageMode = TemplateLanguageMode.ENGLISH,
        youtubeFormat = YouTubeContentFormat.LONG_FORM,
        topicTemplate = "{topic} for {audience}",
        titleTemplate = "{topic} — Complete Guide ({channel})",
        hookTemplate = "Want faster results with {topic}? Here is the exact workflow for {audience}.",
        descriptionTemplate = "In this {tone} walkthrough from {channel}, we break down {topic} step-by-step for {audience}.",
        tagsTemplate = "{topic}, {channel}, tutorial, android",
        chaptersTemplate = "00:00 Hook & Intro\n01:00 Core Setup\n03:30 Live Demo\n06:00 Takeaways",
        scriptTemplate = "1. Quick Hook\n2. Problem for {audience}\n3. Step-by-step {topic} walkthrough\n4. Subscribe CTA",
        defaultChannel = "@NexioCreator",
        defaultAudience = "Android creators",
        defaultTone = "Clear & Friendly",
        isBuiltIn = true,
    ),
    AutomationPresetTemplate(
        id = "preset_yt_shorts_hinglish",
        name = "Shorts Hook Pack (Hinglish)",
        targetKind = PresetTargetKind.YOUTUBE_PACK,
        languageMode = TemplateLanguageMode.HINGLISH,
        youtubeFormat = YouTubeContentFormat.SHORTS,
        topicTemplate = "{topic} ({tone} Short)",
        titleTemplate = "{topic} in 45 Secs! #shorts",
        hookTemplate = "{audience}, kya aapne {topic} try kiya? Yeh 3 steps miss mat karna!",
        descriptionTemplate = "{channel} ka quick {tone} Shorts breakdown on {topic} for {audience}.",
        tagsTemplate = "{topic}, shorts, hinglish, {channel}",
        chaptersTemplate = "00:00 Fast Hook\n00:15 Main Tip\n00:40 Outro",
        scriptTemplate = "1. Punchy Hinglish hook\n2. 1 crisp tip on {topic}\n3. Follow {channel}",
        defaultChannel = "@NexioCreator",
        defaultAudience = "Indian creators",
        defaultTone = "Energetic & Simple",
        isBuiltIn = true,
    ),
    AutomationPresetTemplate(
        id = "preset_rule_hindi_share",
        name = "Hindi Daily Summary & Share",
        targetKind = PresetTargetKind.WORKFLOW_RULE,
        languageMode = TemplateLanguageMode.HINDI,
        promptTemplate = "Prepare a 3-point creator summary and shareable caption about {topic} for {audience} ({channel}).",
        actionType = AutomationActionType.SHARE_NOTE_DRAFT,
        defaultChannel = "@NexioCreator",
        defaultAudience = "subscribers",
        defaultTone = "Warm & Helpful",
        isBuiltIn = true,
    ),
)

data class PersistedAutomationSnapshot(
    val youtubeQueue: List<YouTubeContentItem> = emptyList(),
    val rules: List<AutomationRule> = emptyList(),
    val hasSavedRules: Boolean = false,
    val presets: List<AutomationPresetTemplate> = emptyList(),
    val hasSavedPresets: Boolean = false,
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
        val hasPresets = prefs[KEY_HAS_SAVED_PRESETS] ?: false
        val presets = decodePresets(prefs[KEY_AUTOMATION_PRESETS_JSON])
        return PersistedAutomationSnapshot(
            youtubeQueue = queue,
            rules = rules,
            hasSavedRules = hasRules,
            presets = presets,
            hasSavedPresets = hasPresets,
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

    suspend fun savePresets(presets: List<AutomationPresetTemplate>) {
        val bounded = presets.take(MAX_PRESETS)
        val encoded = encodePresets(bounded)
        runCatching {
            dataStore.edit { prefs ->
                prefs[KEY_HAS_SAVED_PRESETS] = true
                prefs[KEY_AUTOMATION_PRESETS_JSON] = encoded
            }
        }
    }

    companion object {
        private const val MAX_YOUTUBE_QUEUE_ITEMS = 30
        private const val MAX_AUTOMATION_RULES = 25
        private const val MAX_PRESETS = 25
        private val KEY_YOUTUBE_QUEUE_JSON = stringPreferencesKey("youtube_queue_json")
        private val KEY_AUTOMATION_RULES_JSON = stringPreferencesKey("automation_rules_json")
        private val KEY_HAS_SAVED_RULES = booleanPreferencesKey("has_saved_rules")
        private val KEY_AUTOMATION_PRESETS_JSON = stringPreferencesKey("automation_presets_json")
        private val KEY_HAS_SAVED_PRESETS = booleanPreferencesKey("has_saved_presets")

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

        internal fun encodePresets(presets: List<AutomationPresetTemplate>): String {
            val list = presets.map { preset ->
                buildMap<String, Any?> {
                    put("id", preset.id)
                    put("name", preset.name)
                    put("targetKind", preset.targetKind.name)
                    put("languageMode", preset.languageMode.name)
                    put("youtubeFormat", preset.youtubeFormat.name)
                    put("topicTemplate", preset.topicTemplate)
                    put("titleTemplate", preset.titleTemplate)
                    put("hookTemplate", preset.hookTemplate)
                    put("descriptionTemplate", preset.descriptionTemplate)
                    put("tagsTemplate", preset.tagsTemplate)
                    put("chaptersTemplate", preset.chaptersTemplate)
                    put("scriptTemplate", preset.scriptTemplate)
                    put("promptTemplate", preset.promptTemplate)
                    put("actionType", preset.actionType.name)
                    put("defaultChannel", preset.defaultChannel)
                    put("defaultAudience", preset.defaultAudience)
                    put("defaultTone", preset.defaultTone)
                    put("isBuiltIn", preset.isBuiltIn)
                }
            }
            return listMapAdapter.toJson(list)
        }

        internal fun decodePresets(raw: String?): List<AutomationPresetTemplate> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val list = listMapAdapter.fromJson(raw).orEmpty()
                list.mapNotNull { obj ->
                    val name = (obj["name"] as? String)?.trim().orEmpty()
                    if (name.isEmpty()) return@mapNotNull null
                    val targetKind = PresetTargetKind.entries
                        .firstOrNull { it.name == (obj["targetKind"] as? String) }
                        ?: PresetTargetKind.YOUTUBE_PACK
                    val languageMode = TemplateLanguageMode.entries
                        .firstOrNull { it.name == (obj["languageMode"] as? String) }
                        ?: TemplateLanguageMode.ENGLISH
                    val youtubeFormat = YouTubeContentFormat.entries
                        .firstOrNull { it.name == (obj["youtubeFormat"] as? String) }
                        ?: YouTubeContentFormat.LONG_FORM
                    val actionType = AutomationActionType.entries
                        .firstOrNull { it.name == (obj["actionType"] as? String) }
                        ?: AutomationActionType.SHARE_NOTE_DRAFT
                    AutomationPresetTemplate(
                        id = (obj["id"] as? String)?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                        name = name,
                        targetKind = targetKind,
                        languageMode = languageMode,
                        youtubeFormat = youtubeFormat,
                        topicTemplate = (obj["topicTemplate"] as? String).orEmpty().ifBlank { "{topic}" },
                        titleTemplate = (obj["titleTemplate"] as? String).orEmpty(),
                        hookTemplate = (obj["hookTemplate"] as? String).orEmpty(),
                        descriptionTemplate = (obj["descriptionTemplate"] as? String).orEmpty(),
                        tagsTemplate = (obj["tagsTemplate"] as? String).orEmpty(),
                        chaptersTemplate = (obj["chaptersTemplate"] as? String).orEmpty(),
                        scriptTemplate = (obj["scriptTemplate"] as? String).orEmpty(),
                        promptTemplate = (obj["promptTemplate"] as? String).orEmpty(),
                        actionType = actionType,
                        defaultChannel = (obj["defaultChannel"] as? String).orEmpty(),
                        defaultAudience = (obj["defaultAudience"] as? String).orEmpty(),
                        defaultTone = (obj["defaultTone"] as? String).orEmpty().ifBlank { "Clear & Friendly" },
                        isBuiltIn = (obj["isBuiltIn"] as? Boolean) ?: false,
                    )
                }
            }.getOrDefault(emptyList())
        }
    }
}
