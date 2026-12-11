package com.example.modules.automation

import android.content.Intent
import android.net.Uri
import com.example.core.ai.AiGenerationResult
import com.example.core.ai.ConnectionManager
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class YouTubeIdeaSuggestion(
    val title: String,
    val keywordFocus: String,
    val angle: String,
)

enum class YouTubeLaunchKind(val label: String) {
    OPEN_SEARCH("Search Topic on YouTube"),
    OPEN_STUDIO_OR_CHANNEL("Open YouTube Studio / Channel"),
    SHARE_PACKAGE("Share Video Package"),
}

data class PendingYouTubeLaunch(
    val kind: YouTubeLaunchKind,
    val summary: String,
    val previewBody: String,
    val targetUrl: String? = null,
    val linkedQueueItemId: String? = null,
)

data class YouTubeAutomationUiState(
    val researchQuery: String = "",
    val selectedFormat: YouTubeContentFormat = YouTubeContentFormat.LONG_FORM,
    val isResearching: Boolean = false,
    val ideaSuggestions: List<YouTubeIdeaSuggestion> = emptyList(),
    val researchedKeywords: List<String> = emptyList(),
    val activeTopic: String = "",
    val draftTitle: String = "",
    val draftHook: String = "",
    val draftDescription: String = "",
    val draftTags: String = "",
    val draftChapters: String = "",
    val draftScriptOutline: String = "",
    val youtubeTargetInput: String = "",
    val isDraftingPackage: Boolean = false,
    val queueItems: List<YouTubeContentItem> = emptyList(),
    val isBatchRunning: Boolean = false,
    val isBatchPaused: Boolean = false,
    val pendingBatchIds: List<String> = emptyList(),
    val batchProgressText: String? = null,
    val editingQueueItemId: String? = null,
    val pendingLaunch: PendingYouTubeLaunch? = null,
    val lastOutcomeNote: String? = null,
    val moduleError: String? = null,
) {
    fun buildWorkbenchSharePackage(): String {
        val targetHint = youtubeTargetInput.trim()
            .ifBlank { draftTitle.trim() }
            .ifBlank { activeTopic.trim() }
            .ifBlank { researchQuery.trim() }
        return YouTubeContentItem(
            topic = activeTopic.ifBlank { targetHint },
            format = selectedFormat,
            title = draftTitle.ifBlank { targetHint },
            hook = draftHook,
            description = draftDescription,
            tags = draftTags,
            chapters = draftChapters,
            scriptOutline = draftScriptOutline,
            youtubeTarget = youtubeTargetInput,
        ).formattedSharePackage()
    }
}

/**
 * Pure parser and intent builder for YouTube Automation drafts and research results.
 */
object YouTubeDraftParser {

    data class ParsedVideoPackage(
        val title: String,
        val hook: String,
        val description: String,
        val tags: String,
        val chapters: String,
        val scriptOutline: String,
    )

    data class ParsedResearch(
        val ideas: List<YouTubeIdeaSuggestion>,
        val keywords: List<String>,
    )

    private val moshi: Moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java),
    )

    fun parseResearchResponse(rawText: String, fallbackTopic: String): ParsedResearch {
        val clean = stripCodeFence(rawText)
        val jsonParsed = runCatching {
            val obj = mapAdapter.fromJson(extractJsonObject(clean)).orEmpty()
            val rawIdeas = obj["ideas"] as? List<*> ?: emptyList<Any?>()
            val ideas = rawIdeas.mapNotNull { entry ->
                val item = entry as? Map<*, *> ?: return@mapNotNull null
                val title = (item["title"] as? String)?.trim().orEmpty()
                if (title.isEmpty()) return@mapNotNull null
                val kw = ((item["keyword"] as? String) ?: (item["keywordFocus"] as? String)).orEmpty().trim()
                val angle = (item["angle"] as? String).orEmpty().trim()
                YouTubeIdeaSuggestion(title = title, keywordFocus = kw, angle = angle)
            }
            val rawKeywords = obj["keywords"] as? List<*> ?: emptyList<Any?>()
            val keywords = rawKeywords.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }
            if (ideas.isNotEmpty() || keywords.isNotEmpty()) {
                ParsedResearch(ideas = ideas.take(5), keywords = keywords.take(10))
            } else {
                null
            }
        }.getOrNull()
        if (jsonParsed != null) return jsonParsed

        val lines = clean.lines()
            .map { it.trim().trimStart('-', '*', '•').replace(Regex("""^\d+[.)]\s*"""), "").trim() }
            .filter { it.isNotBlank() }
        val extractedKeywords = lines
            .firstOrNull { it.startsWith("Keywords:", ignoreCase = true) }
            ?.substringAfter(":")
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?: emptyList()
        val ideas = lines
            .filterNot { it.startsWith("Keywords:", ignoreCase = true) }
            .take(4)
            .map { line ->
                YouTubeIdeaSuggestion(
                    title = line,
                    keywordFocus = fallbackTopic.trim(),
                    angle = "Creator topic idea",
                )
            }
        return ParsedResearch(ideas = ideas, keywords = extractedKeywords)
    }

    fun parseVideoPackageResponse(rawText: String, fallbackTopic: String): ParsedVideoPackage {
        val clean = stripCodeFence(rawText)
        val jsonParsed = runCatching {
            val obj = mapAdapter.fromJson(extractJsonObject(clean)).orEmpty()
            val title = (obj["title"] as? String)?.trim().orEmpty()
            val hook = (obj["hook"] as? String)?.trim().orEmpty()
            val description = (obj["description"] as? String)?.trim().orEmpty()
            val tags = when (val rawTags = obj["tags"]) {
                is List<*> -> rawTags.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }.joinToString(", ")
                is String -> rawTags.trim()
                else -> ""
            }
            val chapters = when (val rawChapters = obj["chapters"]) {
                is List<*> -> rawChapters.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }.joinToString("\n")
                is String -> rawChapters.trim()
                else -> ""
            }
            val scriptOutline = when (val rawScript = obj["scriptOutline"] ?: obj["script"]) {
                is List<*> -> rawScript.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }.joinToString("\n")
                is String -> rawScript.trim()
                else -> ""
            }
            if (title.isNotEmpty() || description.isNotEmpty()) {
                ParsedVideoPackage(
                    title = title.ifBlank { fallbackTopic },
                    hook = hook,
                    description = description.ifBlank { clean },
                    tags = tags,
                    chapters = chapters,
                    scriptOutline = scriptOutline,
                )
            } else {
                null
            }
        }.getOrNull()
        if (jsonParsed != null) return jsonParsed

        val sections = parseLabeledSections(clean)
        return ParsedVideoPackage(
            title = sections["title"]?.ifBlank { fallbackTopic } ?: fallbackTopic,
            hook = sections["hook"].orEmpty(),
            description = sections["description"]?.ifBlank { clean } ?: clean,
            tags = sections["tags"].orEmpty(),
            chapters = sections["chapters"].orEmpty(),
            scriptOutline = sections["script"] ?: sections["outline"].orEmpty(),
        )
    }

    fun buildYouTubeIntent(pending: PendingYouTubeLaunch): Intent = when (pending.kind) {
        YouTubeLaunchKind.OPEN_SEARCH -> {
            val url = pending.targetUrl
                ?: PhoneActionIntentHelper.resolveYouTubeUrlString(pending.previewBody, pending.summary)
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
        }
        YouTubeLaunchKind.OPEN_STUDIO_OR_CHANNEL -> {
            val url = pending.targetUrl ?: "https://studio.youtube.com"
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
        }
        YouTubeLaunchKind.SHARE_PACKAGE -> {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, pending.previewBody)
            }
            Intent.createChooser(share, "Share YouTube Video Package")
        }
    }

    fun resolveStudioOrChannelUrl(rawTarget: String): String {
        val clean = rawTarget.trim()
        if (clean.isEmpty()) return "https://studio.youtube.com"
        val lower = clean.lowercase()
        return when {
            lower.startsWith("https://www.youtube.com/") ||
                lower.startsWith("https://youtube.com/") ||
                lower.startsWith("https://m.youtube.com/") ||
                lower.startsWith("https://youtu.be/") ||
                lower.startsWith("https://studio.youtube.com") -> clean
            clean.startsWith("@") && !clean.contains(" ") ->
                PhoneActionIntentHelper.resolveYouTubeUrlString(clean, "")
            else -> PhoneActionIntentHelper.resolveYouTubeUrlString(clean, "")
        }
    }

    private fun stripCodeFence(raw: String): String =
        raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

    private fun extractJsonObject(raw: String): String {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        return if (start >= 0 && end > start) raw.substring(start, end + 1) else raw
    }

    private fun parseLabeledSections(raw: String): Map<String, String> {
        val result = mutableMapOf<String, StringBuilder>()
        var currentKey: String? = null
        val keys = listOf("title", "hook", "description", "tags", "chapters", "script", "outline")
        for (line in raw.lines()) {
            val trimmed = line.trim()
            val matchedKey = keys.firstOrNull { k ->
                trimmed.startsWith("$k:", ignoreCase = true)
            }
            if (matchedKey != null) {
                currentKey = matchedKey
                val afterColon = trimmed.substringAfter(":").trim()
                val sb = result.getOrPut(matchedKey) { StringBuilder() }
                if (afterColon.isNotEmpty()) sb.append(afterColon)
            } else if (currentKey != null && trimmed.isNotEmpty()) {
                val sb = result.getOrPut(currentKey) { StringBuilder() }
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(trimmed)
            }
        }
        return result.mapValues { it.value.toString().trim() }
    }
}

/**
 * Dedicated YouTube Automation workflow module:
 * 1) Topic / keyword research & idea generation
 * 2) Automated Title, Hook, Description, Tags, Chapters & Script drafting via Gemini
 * 3) Local DataStore-persisted Batch Content Queue with sequential Run / Pause / Stop
 * 4) Explicit user-confirmation gating before launching official YouTube intents/URLs
 */
class YouTubeAutomationModule(
    private val connectionManager: ConnectionManager,
    private val queueStore: AutomationQueueStore? = null,
    dispatcher: CoroutineDispatcher? = null,
    private val batchStepPaceMs: Long = 160L,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _state.update {
            it.copy(
                isResearching = false,
                isDraftingPackage = false,
                isBatchRunning = false,
                moduleError = throwable.message ?: "YouTubeAutomationModule recovered safely.",
            )
        }
    }

    private val scope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + (dispatcher ?: Dispatchers.Main.immediate) + exceptionHandler)
    }

    private var batchJob: Job? = null
    private var lastPersistJob: Job? = null
    private val storeSyncMutex = Mutex()
    @Volatile
    private var stateMutationEpoch: Long = 0L
    @Volatile
    private var pauseRequested: Boolean = false

    private val _state = MutableStateFlow(YouTubeAutomationUiState())
    val state: StateFlow<YouTubeAutomationUiState> = _state.asStateFlow()

    init {
        if (queueStore != null) {
            scope.launch {
                syncFromStore(overwriteExisting = false)
            }
        }
    }

    suspend fun syncFromStore() {
        syncFromStore(overwriteExisting = true)
    }

    private suspend fun syncFromStore(overwriteExisting: Boolean) {
        val store = queueStore ?: return
        storeSyncMutex.withLock {
            if (!overwriteExisting && stateMutationEpoch > 0L) return@withLock
            if (overwriteExisting) {
                lastPersistJob?.join()
            }
            val startEpoch = stateMutationEpoch
            val snapshot = store.loadSnapshot()
            if (snapshot.youtubeQueue.isNotEmpty() && (overwriteExisting || stateMutationEpoch == startEpoch)) {
                _state.update { current ->
                    current.copy(queueItems = snapshot.youtubeQueue)
                }
            }
        }
    }

    suspend fun awaitPersistence() {
        lastPersistJob?.join()
    }

    fun updateResearchQuery(text: String) {
        _state.update { it.copy(researchQuery = text, moduleError = null) }
    }

    fun selectFormat(format: YouTubeContentFormat) {
        _state.update { it.copy(selectedFormat = format) }
    }

    fun updateActiveTopic(text: String) {
        _state.update { it.copy(activeTopic = text, moduleError = null) }
    }

    fun updateDraftTitle(text: String) {
        _state.update { it.copy(draftTitle = text) }
    }

    fun updateDraftHook(text: String) {
        _state.update { it.copy(draftHook = text) }
    }

    fun updateDraftDescription(text: String) {
        _state.update { it.copy(draftDescription = text) }
    }

    fun updateDraftTags(text: String) {
        _state.update { it.copy(draftTags = text) }
    }

    fun updateDraftChapters(text: String) {
        _state.update { it.copy(draftChapters = text) }
    }

    fun updateDraftScriptOutline(text: String) {
        _state.update { it.copy(draftScriptOutline = text) }
    }

    fun updateYouTubeTargetInput(text: String) {
        _state.update { it.copy(youtubeTargetInput = text) }
    }

    fun selectIdeaSuggestion(idea: YouTubeIdeaSuggestion) {
        _state.update {
            it.copy(
                activeTopic = idea.title,
                draftTitle = idea.title,
                draftTags = if (idea.keywordFocus.isNotBlank()) idea.keywordFocus else it.draftTags,
                lastOutcomeNote = "Loaded idea into workbench: \"${idea.title}\"",
                moduleError = null,
            )
        }
    }

    fun researchTopicsAndKeywords() {
        val query = _state.value.researchQuery.trim()
            .ifBlank { _state.value.activeTopic.trim() }
        if (query.isEmpty() || _state.value.isResearching) {
            if (query.isEmpty()) {
                _state.update { it.copy(moduleError = "Enter a YouTube niche or topic to research ideas.") }
            }
            return
        }
        val format = _state.value.selectedFormat
        _state.update { it.copy(isResearching = true, moduleError = null) }

        scope.launch {
            try {
                val prompt = """
                    Research YouTube video ideas and high-intent search keywords for:
                    Topic/Niche: "$query"
                    Format: ${format.label} (${format.durationHint})
                    Return ONLY compact JSON matching:
                    {"ideas":[{"title":"...","keyword":"...","angle":"..."}],"keywords":["kw1","kw2","kw3","kw4","kw5"]}
                """.trimIndent()

                when (
                    val result = connectionManager.generateContent(
                        prompt = prompt,
                        systemInstruction = "You are NEXIO's YouTube content strategist. Suggest original, family-friendly, SFW creator topics and concise SEO keywords.",
                        maxOutputTokens = 420,
                    )
                ) {
                    is AiGenerationResult.Success -> {
                        val parsed = YouTubeDraftParser.parseResearchResponse(result.text, query)
                        _state.update {
                            it.copy(
                                isResearching = false,
                                ideaSuggestions = parsed.ideas,
                                researchedKeywords = parsed.keywords,
                                activeTopic = it.activeTopic.ifBlank {
                                    parsed.ideas.firstOrNull()?.title ?: query
                                },
                                lastOutcomeNote = "Generated ${parsed.ideas.size} ideas & ${parsed.keywords.size} keywords.",
                                moduleError = null,
                            )
                        }
                    }
                    is AiGenerationResult.Failure -> {
                        _state.update {
                            it.copy(
                                isResearching = false,
                                moduleError = result.error.message,
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                _state.update { it.copy(isResearching = false) }
            }
        }
    }

    fun draftVideoPackage(topicOverride: String? = null) {
        val topic = (topicOverride ?: _state.value.activeTopic).trim()
            .ifBlank { _state.value.researchQuery.trim() }
        if (topic.isEmpty() || _state.value.isDraftingPackage) {
            if (topic.isEmpty()) {
                _state.update { it.copy(moduleError = "Enter a video topic before drafting the YouTube package.") }
            }
            return
        }

        val format = _state.value.selectedFormat
        val keywordsHint = _state.value.researchedKeywords.take(6).joinToString(", ")
        _state.update { it.copy(activeTopic = topic, isDraftingPackage = true, moduleError = null) }

        scope.launch {
            try {
                when (val result = requestVideoPackageFromGemini(topic, format, keywordsHint)) {
                    is AiGenerationResult.Success -> {
                        val pkg = YouTubeDraftParser.parseVideoPackageResponse(result.text, topic)
                        _state.update {
                            it.copy(
                                isDraftingPackage = false,
                                draftTitle = pkg.title,
                                draftHook = pkg.hook,
                                draftDescription = pkg.description,
                                draftTags = pkg.tags,
                                draftChapters = pkg.chapters,
                                draftScriptOutline = pkg.scriptOutline,
                                lastOutcomeNote = "Drafted Title, Hook, Description, Tags & Chapters.",
                                moduleError = null,
                            )
                        }
                    }
                    is AiGenerationResult.Failure -> {
                        _state.update {
                            it.copy(
                                isDraftingPackage = false,
                                moduleError = result.error.message,
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                _state.update { it.copy(isDraftingPackage = false) }
            }
        }
    }

    fun addIdeaToQueue(
        topicRaw: String,
        format: YouTubeContentFormat = _state.value.selectedFormat,
    ): YouTubeContentItem? {
        val topic = topicRaw.trim()
        if (topic.isEmpty()) return null
        val item = YouTubeContentItem(
            topic = topic,
            format = format,
            status = YouTubeQueueStatus.IDEA,
            youtubeTarget = _state.value.youtubeTargetInput.trim(),
        )
        val next = (listOf(item) + _state.value.queueItems).take(30)
        _state.update {
            it.copy(
                queueItems = next,
                lastOutcomeNote = "Added \"$topic\" to local YouTube queue.",
                moduleError = null,
            )
        }
        persistQueue(next)
        return item
    }

    fun saveWorkbenchToQueue(): YouTubeContentItem? {
        val current = _state.value
        val topic = current.activeTopic.trim()
            .ifBlank { current.draftTitle.trim() }
            .ifBlank { current.researchQuery.trim() }
        if (topic.isEmpty()) {
            _state.update { it.copy(moduleError = "Enter or draft a topic before saving to the queue.") }
            return null
        }
        val hasDraft = current.draftTitle.isNotBlank() || current.draftDescription.isNotBlank()
        val item = YouTubeContentItem(
            topic = topic,
            format = current.selectedFormat,
            status = if (hasDraft) YouTubeQueueStatus.READY else YouTubeQueueStatus.IDEA,
            title = current.draftTitle.trim().ifBlank { topic },
            hook = current.draftHook.trim(),
            description = current.draftDescription.trim(),
            tags = current.draftTags.trim(),
            chapters = current.draftChapters.trim(),
            scriptOutline = current.draftScriptOutline.trim(),
            youtubeTarget = current.youtubeTargetInput.trim(),
        )
        val next = (listOf(item) + current.queueItems).take(30)
        _state.update {
            it.copy(
                queueItems = next,
                editingQueueItemId = null,
                lastOutcomeNote = "Saved \"${item.title}\" to local content queue.",
                moduleError = null,
            )
        }
        persistQueue(next)
        return item
    }

    fun updateEditingQueueItem(): Boolean {
        val current = _state.value
        val targetId = current.editingQueueItemId ?: return false
        val existing = current.queueItems.firstOrNull { it.id == targetId } ?: return false
        val topic = current.activeTopic.trim()
            .ifBlank { current.draftTitle.trim() }
            .ifBlank { existing.topic }
        val hasDraft = current.draftTitle.isNotBlank() || current.draftDescription.isNotBlank()
        val updatedItem = existing.copy(
            topic = topic,
            format = current.selectedFormat,
            status = if (hasDraft) YouTubeQueueStatus.READY else existing.status,
            title = current.draftTitle.trim().ifBlank { topic },
            hook = current.draftHook.trim(),
            description = current.draftDescription.trim(),
            tags = current.draftTags.trim(),
            chapters = current.draftChapters.trim(),
            scriptOutline = current.draftScriptOutline.trim(),
            youtubeTarget = current.youtubeTargetInput.trim(),
            errorNote = null,
            updatedAtMillis = System.currentTimeMillis(),
        )
        val next = current.queueItems.map { if (it.id == targetId) updatedItem else it }
        _state.update {
            it.copy(
                queueItems = next,
                editingQueueItemId = null,
                lastOutcomeNote = "Updated queued item \"${updatedItem.title}\".",
                moduleError = null,
            )
        }
        persistQueue(next)
        return true
    }

    fun cancelWorkbenchEdit() {
        _state.update {
            it.copy(
                editingQueueItemId = null,
                lastOutcomeNote = "Exited queued item editor.",
            )
        }
    }

    fun loadQueueItemToWorkbench(itemId: String) {
        val item = _state.value.queueItems.firstOrNull { it.id == itemId } ?: return
        _state.update {
            it.copy(
                selectedFormat = item.format,
                activeTopic = item.topic,
                draftTitle = item.title,
                draftHook = item.hook,
                draftDescription = item.description,
                draftTags = item.tags,
                draftChapters = item.chapters,
                draftScriptOutline = item.scriptOutline,
                youtubeTargetInput = item.youtubeTarget,
                editingQueueItemId = item.id,
                lastOutcomeNote = "Editing \"${item.title.ifBlank { item.topic }}\" in workbench.",
                moduleError = null,
            )
        }
    }

    fun enqueueTemplateItem(item: YouTubeContentItem): YouTubeContentItem {
        val next = (listOf(item) + _state.value.queueItems).take(30)
        _state.update {
            it.copy(
                queueItems = next,
                lastOutcomeNote = "Loaded preset \"${item.title.ifBlank { item.topic }}\" into YouTube queue.",
                moduleError = null,
            )
        }
        persistQueue(next)
        return item
    }

    fun loadTemplateIntoWorkbench(item: YouTubeContentItem) {
        _state.update {
            it.copy(
                selectedFormat = item.format,
                activeTopic = item.topic,
                draftTitle = item.title,
                draftHook = item.hook,
                draftDescription = item.description,
                draftTags = item.tags,
                draftChapters = item.chapters,
                draftScriptOutline = item.scriptOutline,
                youtubeTargetInput = item.youtubeTarget,
                editingQueueItemId = null,
                lastOutcomeNote = "Loaded preset \"${item.title.ifBlank { item.topic }}\" into workbench.",
                moduleError = null,
            )
        }
    }

    fun moveQueueItemUp(itemId: String) {
        val currentList = _state.value.queueItems
        val idx = currentList.indexOfFirst { it.id == itemId }
        if (idx <= 0) return
        val reordered = currentList.toMutableList().apply {
            val moved = removeAt(idx)
            add(idx - 1, moved)
        }
        _state.update {
            it.copy(
                queueItems = reordered,
                lastOutcomeNote = "Moved \"${reordered[idx - 1].title.ifBlank { reordered[idx - 1].topic }}\" up in queue.",
            )
        }
        persistQueue(reordered)
    }

    fun moveQueueItemDown(itemId: String) {
        val currentList = _state.value.queueItems
        val idx = currentList.indexOfFirst { it.id == itemId }
        if (idx < 0 || idx >= currentList.lastIndex) return
        val reordered = currentList.toMutableList().apply {
            val moved = removeAt(idx)
            add(idx + 1, moved)
        }
        _state.update {
            it.copy(
                queueItems = reordered,
                lastOutcomeNote = "Moved \"${reordered[idx + 1].title.ifBlank { reordered[idx + 1].topic }}\" down in queue.",
            )
        }
        persistQueue(reordered)
    }

    fun removeQueueItem(itemId: String) {
        val next = _state.value.queueItems.filterNot { it.id == itemId }
        _state.update { current ->
            current.copy(
                queueItems = next,
                pendingBatchIds = current.pendingBatchIds.filterNot { it == itemId },
                editingQueueItemId = if (current.editingQueueItemId == itemId) null else current.editingQueueItemId,
            )
        }
        persistQueue(next)
    }

    fun recordClipboardCopy(label: String) {
        _state.update {
            it.copy(
                lastOutcomeNote = "Copied $label to clipboard.",
                moduleError = null,
            )
        }
    }

    fun draftOrRetryQueueItem(itemId: String) {
        if (_state.value.isBatchRunning) return
        val item = _state.value.queueItems.firstOrNull { it.id == itemId } ?: return
        if (item.status == YouTubeQueueStatus.DRAFTING) return

        updateQueueItem(itemId) {
            it.copy(status = YouTubeQueueStatus.DRAFTING, errorNote = null)
        }
        _state.update {
            it.copy(
                isBatchRunning = true,
                isBatchPaused = false,
                batchProgressText = "Drafting 1/1: ${item.topic}",
                moduleError = null,
            )
        }

        batchJob?.cancel()
        pauseRequested = false
        batchJob = scope.launch {
            try {
                val keywordsHint = _state.value.researchedKeywords.take(6).joinToString(", ")
                when (val result = requestVideoPackageFromGemini(item.topic, item.format, keywordsHint)) {
                    is AiGenerationResult.Success -> {
                        val pkg = YouTubeDraftParser.parseVideoPackageResponse(result.text, item.topic)
                        updateQueueItem(itemId) {
                            it.copy(
                                status = YouTubeQueueStatus.READY,
                                title = pkg.title,
                                hook = pkg.hook,
                                description = pkg.description,
                                tags = pkg.tags,
                                chapters = pkg.chapters,
                                scriptOutline = pkg.scriptOutline,
                                errorNote = null,
                                updatedAtMillis = System.currentTimeMillis(),
                            )
                        }
                        _state.update {
                            it.copy(
                                isBatchRunning = false,
                                batchProgressText = null,
                                lastOutcomeNote = "Draft ready for \"${pkg.title}\".",
                            )
                        }
                    }
                    is AiGenerationResult.Failure -> {
                        updateQueueItem(itemId) {
                            it.copy(
                                status = YouTubeQueueStatus.FAILED,
                                errorNote = result.error.message,
                                updatedAtMillis = System.currentTimeMillis(),
                            )
                        }
                        _state.update {
                            it.copy(
                                isBatchRunning = false,
                                batchProgressText = null,
                                lastOutcomeNote = "Item needs retry: ${result.error.message}",
                            )
                        }
                    }
                }
                persistQueue(_state.value.queueItems)
            } catch (_: CancellationException) {
                if (!pauseRequested) {
                    val cleaned = _state.value.queueItems.map { q ->
                        if (q.status == YouTubeQueueStatus.DRAFTING) q.copy(status = YouTubeQueueStatus.IDEA) else q
                    }
                    _state.update {
                        it.copy(
                            queueItems = cleaned,
                            isBatchRunning = false,
                            batchProgressText = null,
                            lastOutcomeNote = "Item run stopped cleanly.",
                        )
                    }
                    persistQueue(cleaned)
                }
                pauseRequested = false
            }
        }
    }

    fun runBatchDraftQueue() {
        if (_state.value.isBatchRunning) return
        val pendingIds = _state.value.queueItems
            .filter { it.status == YouTubeQueueStatus.IDEA || it.status == YouTubeQueueStatus.FAILED }
            .map { it.id }
        if (pendingIds.isEmpty()) {
            _state.update {
                it.copy(
                    isBatchPaused = false,
                    pendingBatchIds = emptyList(),
                    lastOutcomeNote = "No queued ideas waiting to be drafted.",
                )
            }
            return
        }
        launchBatchForIds(pendingIds, initialNote = "Preparing 0/${pendingIds.size} queued videos…")
    }

    fun pauseBatchDraftQueue() {
        if (!_state.value.isBatchRunning) return
        pauseRequested = true
        batchJob?.cancel()
        batchJob = null
        val remainingIds = _state.value.pendingBatchIds.filter { id ->
            _state.value.queueItems.any { it.id == id }
        }
        val cleaned = _state.value.queueItems.map { item ->
            if (item.status == YouTubeQueueStatus.DRAFTING) {
                item.copy(status = YouTubeQueueStatus.IDEA)
            } else {
                item
            }
        }
        _state.update {
            it.copy(
                queueItems = cleaned,
                isBatchRunning = false,
                isBatchPaused = remainingIds.isNotEmpty(),
                pendingBatchIds = remainingIds,
                batchProgressText = if (remainingIds.isNotEmpty()) {
                    "Paused · ${remainingIds.size} queued video(s) remaining"
                } else {
                    null
                },
                lastOutcomeNote = "Batch queue paused safely (${remainingIds.size} remaining).",
            )
        }
        persistQueue(cleaned)
    }

    fun resumeBatchDraftQueue() {
        if (_state.value.isBatchRunning) return
        val candidates = _state.value.pendingBatchIds.filter { id ->
            _state.value.queueItems.any {
                it.id == id && (it.status == YouTubeQueueStatus.IDEA || it.status == YouTubeQueueStatus.FAILED)
            }
        }.ifEmpty {
            _state.value.queueItems
                .filter { it.status == YouTubeQueueStatus.IDEA || it.status == YouTubeQueueStatus.FAILED }
                .map { it.id }
        }
        if (candidates.isEmpty()) {
            _state.update {
                it.copy(
                    isBatchPaused = false,
                    pendingBatchIds = emptyList(),
                    batchProgressText = null,
                    lastOutcomeNote = "No remaining items to resume.",
                )
            }
            return
        }
        launchBatchForIds(candidates, initialNote = "Resuming 0/${candidates.size} queued videos…")
    }

    fun stopBatchDraftQueue() {
        pauseRequested = false
        batchJob?.cancel()
        batchJob = null
        val cleaned = _state.value.queueItems.map { item ->
            if (item.status == YouTubeQueueStatus.DRAFTING) {
                item.copy(status = YouTubeQueueStatus.IDEA)
            } else {
                item
            }
        }
        _state.update {
            it.copy(
                queueItems = cleaned,
                isBatchRunning = false,
                isBatchPaused = false,
                pendingBatchIds = emptyList(),
                batchProgressText = null,
                lastOutcomeNote = "Batch queue stopped by user.",
            )
        }
        persistQueue(cleaned)
    }

    private fun launchBatchForIds(targetIds: List<String>, initialNote: String) {
        pauseRequested = false
        batchJob?.cancel()
        batchJob = scope.launch {
            _state.update {
                it.copy(
                    isBatchRunning = true,
                    isBatchPaused = false,
                    pendingBatchIds = targetIds,
                    batchProgressText = initialNote,
                    moduleError = null,
                )
            }
            var completedCount = 0
            var failedCount = 0

            try {
                for ((idx, itemId) in targetIds.withIndex()) {
                    val remainingFromCurrent = targetIds.drop(idx)
                    val item = _state.value.queueItems.firstOrNull { it.id == itemId } ?: continue
                    updateQueueItem(itemId) {
                        it.copy(status = YouTubeQueueStatus.DRAFTING, errorNote = null)
                    }
                    _state.update {
                        it.copy(
                            pendingBatchIds = remainingFromCurrent,
                            batchProgressText = "Drafting ${idx + 1}/${targetIds.size}: ${item.topic}",
                        )
                    }

                    val keywordsHint = _state.value.researchedKeywords.take(6).joinToString(", ")
                    when (val result = requestVideoPackageFromGemini(item.topic, item.format, keywordsHint)) {
                        is AiGenerationResult.Success -> {
                            val pkg = YouTubeDraftParser.parseVideoPackageResponse(result.text, item.topic)
                            completedCount++
                            updateQueueItem(itemId) {
                                it.copy(
                                    status = YouTubeQueueStatus.READY,
                                    title = pkg.title,
                                    hook = pkg.hook,
                                    description = pkg.description,
                                    tags = pkg.tags,
                                    chapters = pkg.chapters,
                                    scriptOutline = pkg.scriptOutline,
                                    errorNote = null,
                                    updatedAtMillis = System.currentTimeMillis(),
                                )
                            }
                        }
                        is AiGenerationResult.Failure -> {
                            failedCount++
                            updateQueueItem(itemId) {
                                it.copy(
                                    status = YouTubeQueueStatus.FAILED,
                                    errorNote = result.error.message,
                                    updatedAtMillis = System.currentTimeMillis(),
                                )
                            }
                        }
                    }
                    _state.update {
                        it.copy(pendingBatchIds = targetIds.drop(idx + 1))
                    }
                    persistQueue(_state.value.queueItems)
                    delay(batchStepPaceMs)
                }

                _state.update {
                    it.copy(
                        isBatchRunning = false,
                        isBatchPaused = false,
                        pendingBatchIds = emptyList(),
                        batchProgressText = null,
                        lastOutcomeNote = "Batch finished: $completedCount drafted" +
                            if (failedCount > 0) ", $failedCount failed safely (tap Retry or Run Batch)." else ".",
                    )
                }
            } catch (_: CancellationException) {
                if (!pauseRequested) {
                    val cleaned = _state.value.queueItems.map { item ->
                        if (item.status == YouTubeQueueStatus.DRAFTING) {
                            item.copy(status = YouTubeQueueStatus.IDEA)
                        } else {
                            item
                        }
                    }
                    _state.update {
                        it.copy(
                            queueItems = cleaned,
                            isBatchRunning = false,
                            isBatchPaused = false,
                            pendingBatchIds = emptyList(),
                            batchProgressText = null,
                            lastOutcomeNote = "Batch queue stopped safely.",
                        )
                    }
                    persistQueue(cleaned)
                }
                pauseRequested = false
            }
        }
    }

    suspend fun prepAndQueueTopic(
        topic: String,
        format: YouTubeContentFormat = YouTubeContentFormat.LONG_FORM,
    ): Result<YouTubeContentItem> {
        val cleanTopic = topic.trim()
        if (cleanTopic.isEmpty()) {
            return Result.failure(IllegalArgumentException("Topic is required for YouTube content prep."))
        }
        val keywordsHint = _state.value.researchedKeywords.take(6).joinToString(", ")
        return when (val result = requestVideoPackageFromGemini(cleanTopic, format, keywordsHint)) {
            is AiGenerationResult.Success -> {
                val pkg = YouTubeDraftParser.parseVideoPackageResponse(result.text, cleanTopic)
                val item = YouTubeContentItem(
                    topic = cleanTopic,
                    format = format,
                    status = YouTubeQueueStatus.READY,
                    title = pkg.title,
                    hook = pkg.hook,
                    description = pkg.description,
                    tags = pkg.tags,
                    chapters = pkg.chapters,
                    scriptOutline = pkg.scriptOutline,
                )
                val next = (listOf(item) + _state.value.queueItems).take(30)
                _state.update {
                    it.copy(
                        queueItems = next,
                        lastOutcomeNote = "Automation queued YouTube package: \"${item.title}\"",
                    )
                }
                persistQueue(next)
                Result.success(item)
            }
            is AiGenerationResult.Failure -> {
                Result.failure(IllegalStateException(result.error.message))
            }
        }
    }

    fun requestLaunchConfirmation(
        kind: YouTubeLaunchKind,
        queueItemId: String? = null,
    ) {
        val current = _state.value
        val linkedItem = queueItemId?.let { id -> current.queueItems.firstOrNull { it.id == id } }

        val targetHint = linkedItem?.youtubeTarget?.ifBlank { linkedItem.title.ifBlank { linkedItem.topic } }
            ?: current.youtubeTargetInput.trim()
                .ifBlank { current.draftTitle.trim() }
                .ifBlank { current.activeTopic.trim() }
                .ifBlank { current.researchQuery.trim() }
                .ifBlank { "NEXIO AI creator workflow" }

        val sharePackage = linkedItem?.formattedSharePackage()
            ?: YouTubeContentItem(
                topic = current.activeTopic.ifBlank { targetHint },
                format = current.selectedFormat,
                title = current.draftTitle.ifBlank { targetHint },
                hook = current.draftHook,
                description = current.draftDescription,
                tags = current.draftTags,
                chapters = current.draftChapters,
                scriptOutline = current.draftScriptOutline,
            ).formattedSharePackage()

        val pending = when (kind) {
            YouTubeLaunchKind.OPEN_SEARCH -> {
                val url = PhoneActionIntentHelper.resolveYouTubeUrlString(targetHint, sharePackage)
                PendingYouTubeLaunch(
                    kind = kind,
                    summary = "Open official YouTube search / URL ($url)",
                    previewBody = targetHint,
                    targetUrl = url,
                    linkedQueueItemId = queueItemId,
                )
            }
            YouTubeLaunchKind.OPEN_STUDIO_OR_CHANNEL -> {
                val rawTarget = linkedItem?.youtubeTarget?.ifBlank { "" }
                    ?: current.youtubeTargetInput.trim()
                val url = YouTubeDraftParser.resolveStudioOrChannelUrl(rawTarget)
                PendingYouTubeLaunch(
                    kind = kind,
                    summary = "Open official YouTube Studio / channel ($url)",
                    previewBody = sharePackage,
                    targetUrl = url,
                    linkedQueueItemId = queueItemId,
                )
            }
            YouTubeLaunchKind.SHARE_PACKAGE -> PendingYouTubeLaunch(
                kind = kind,
                summary = "Share prepared YouTube video package via Android Share Sheet",
                previewBody = sharePackage,
                targetUrl = null,
                linkedQueueItemId = queueItemId,
            )
        }

        _state.update { it.copy(pendingLaunch = pending, moduleError = null) }
    }

    fun confirmLaunch(
        confirmed: Boolean,
        outcomeMessage: String? = null,
        succeeded: Boolean = confirmed,
    ) {
        val pending = _state.value.pendingLaunch ?: return
        _state.update { it.copy(pendingLaunch = null) }

        if (!confirmed) {
            _state.update {
                it.copy(lastOutcomeNote = "Cancelled before opening external YouTube app.")
            }
            return
        }

        if (succeeded && pending.linkedQueueItemId != null) {
            updateQueueItem(pending.linkedQueueItemId) {
                it.copy(status = YouTubeQueueStatus.OPENED, errorNote = null)
            }
            persistQueue(_state.value.queueItems)
        }

        _state.update {
            if (succeeded) {
                it.copy(
                    lastOutcomeNote = outcomeMessage ?: "Confirmed & opened ${pending.kind.label}.",
                    moduleError = null,
                )
            } else {
                it.copy(
                    moduleError = outcomeMessage ?: "Unable to open compatible YouTube/Share app on this device.",
                )
            }
        }
    }

    fun clearModuleError() {
        _state.update { it.copy(moduleError = null) }
    }

    fun onAppBackgrounded() {
        if (_state.value.isBatchRunning) {
            stopBatchDraftQueue()
        }
    }

    private suspend fun requestVideoPackageFromGemini(
        topic: String,
        format: YouTubeContentFormat,
        keywordsHint: String,
    ): AiGenerationResult {
        val kwLine = if (keywordsHint.isNotBlank()) "\nTarget Keywords: $keywordsHint" else ""
        val prompt = """
            Prepare a complete YouTube video content package:
            Topic: "$topic"
            Format: ${format.label} (${format.durationHint})$kwLine
            Return ONLY compact JSON with keys:
            {"title":"...","hook":"...","description":"...","tags":"tag1, tag2, tag3","chapters":"00:00 Intro\n00:45 Main Point\n02:30 Recap","scriptOutline":"1. Hook\n2. Key steps\n3. CTA"}
        """.trimIndent()

        return connectionManager.generateContent(
            prompt = prompt,
            systemInstruction = "You are NEXIO's YouTube Automation assistant. Keep every title, hook, tag, chapter, and script clean, accurate, and strictly SFW.",
            maxOutputTokens = 580,
        )
    }

    private fun updateQueueItem(itemId: String, transform: (YouTubeContentItem) -> YouTubeContentItem) {
        _state.update { current ->
            current.copy(
                queueItems = current.queueItems.map { item ->
                    if (item.id == itemId) transform(item) else item
                },
            )
        }
    }

    private fun persistQueue(items: List<YouTubeContentItem>) {
        stateMutationEpoch++
        val store = queueStore ?: return
        val previous = lastPersistJob
        lastPersistJob = scope.launch {
            previous?.join()
            store.saveYouTubeQueue(items)
        }
    }
}
