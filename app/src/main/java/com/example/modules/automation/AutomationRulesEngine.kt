package com.example.modules.automation

import android.content.Intent
import android.net.Uri
import com.example.core.ai.AiGenerationResult
import com.example.core.ai.ConnectionManager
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

data class PendingRuleActionConfirmation(
    val ruleId: String,
    val ruleName: String,
    val actionType: AutomationActionType,
    val intentSummary: String,
    val draftedOutput: String,
    val actionTarget: String,
)

data class AutomationRulesUiState(
    val rules: List<AutomationRule> = defaultAutomationRules(),
    val activeRuleId: String? = null,
    val isQueueRunning: Boolean = false,
    val isQueuePaused: Boolean = false,
    val pendingQueueRuleIds: List<String> = emptyList(),
    val queueStatusNote: String? = null,
    val pendingConfirmation: PendingRuleActionConfirmation? = null,
    val moduleError: String? = null,
)

fun defaultAutomationRules(): List<AutomationRule> = listOf(
    AutomationRule(
        id = "rule_yt_prep",
        name = "YouTube Content Prep",
        triggerType = AutomationTriggerType.QUEUED_PROMPT,
        scheduleLabel = "Pre-Upload Batch",
        promptTemplate = "AI productivity tools for Android creators",
        actionType = AutomationActionType.YOUTUBE_CONTENT_PREP,
        actionTarget = "AI productivity tools for Android creators",
        isEnabled = true,
    ),
    AutomationRule(
        id = "rule_creator_note",
        name = "Creator Note & Share Draft",
        triggerType = AutomationTriggerType.MANUAL_ONE_TAP,
        scheduleLabel = "On-Demand",
        promptTemplate = "Write a crisp 3-bullet creator focus note and upload checklist for today.",
        actionType = AutomationActionType.SHARE_NOTE_DRAFT,
        actionTarget = "Share Sheet",
        isEnabled = true,
    ),
    AutomationRule(
        id = "rule_focus_reminder",
        name = "Morning Filming Reminder",
        triggerType = AutomationTriggerType.SCHEDULED_WINDOW,
        scheduleLabel = "Daily 09:00",
        promptTemplate = "Morning Creator Check-In",
        actionType = AutomationActionType.SET_REMINDER_ALARM,
        actionTarget = "09:00",
        isEnabled = true,
    ),
)

/**
 * Repeatable General Automation Rules runner executing:
 * Trigger -> Automated AI Drafting / Step -> User-Confirmed Action / Intent.
 * Isolates network, AI, and missing-app errors without dropping ConnectionManager
 * and avoids tight polling loops to stay thermal- and battery-friendly.
 */
class AutomationRulesEngine(
    private val connectionManager: ConnectionManager,
    private val queueStore: AutomationQueueStore? = null,
    private val youTubeModule: YouTubeAutomationModule? = null,
    dispatcher: CoroutineDispatcher? = null,
    private val stepPaceMs: Long = 120L,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _state.update {
            it.copy(
                activeRuleId = null,
                isQueueRunning = false,
                moduleError = throwable.message ?: "AutomationRulesEngine recovered safely.",
            )
        }
    }

    private val scope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + (dispatcher ?: Dispatchers.Main.immediate) + exceptionHandler)
    }

    private var activeRunJob: Job? = null
    private var lastPersistJob: Job? = null
    private val storeSyncMutex = Mutex()
    @Volatile
    private var stateMutationEpoch: Long = 0L
    @Volatile
    private var pauseRequested: Boolean = false

    private val _state = MutableStateFlow(AutomationRulesUiState())
    val state: StateFlow<AutomationRulesUiState> = _state.asStateFlow()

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
            if (snapshot.hasSavedRules && (overwriteExisting || stateMutationEpoch == startEpoch)) {
                _state.update { it.copy(rules = snapshot.rules) }
            }
        }
    }

    suspend fun awaitPersistence() {
        lastPersistJob?.join()
    }

    fun createRule(
        nameRaw: String,
        triggerType: AutomationTriggerType,
        promptRaw: String,
        actionType: AutomationActionType,
        targetRaw: String = "",
        scheduleRaw: String = "",
    ): AutomationRule? {
        val name = nameRaw.trim()
        val prompt = promptRaw.trim()
        if (name.isEmpty() || prompt.isEmpty()) {
            _state.update { it.copy(moduleError = "Enter both a rule name and an automation prompt.") }
            return null
        }
        val schedule = scheduleRaw.trim().ifBlank {
            when (triggerType) {
                AutomationTriggerType.MANUAL_ONE_TAP -> "On-Demand"
                AutomationTriggerType.QUEUED_PROMPT -> "Batch Queue"
                AutomationTriggerType.SCHEDULED_WINDOW -> "Scheduled Window"
            }
        }
        val newRule = AutomationRule(
            name = name,
            triggerType = triggerType,
            scheduleLabel = schedule,
            promptTemplate = prompt,
            actionType = actionType,
            actionTarget = targetRaw.trim(),
            isEnabled = true,
        )
        val updated = (listOf(newRule) + _state.value.rules).take(25)
        _state.update {
            it.copy(
                rules = updated,
                queueStatusNote = "Saved rule \"${newRule.name}\" locally.",
                moduleError = null,
            )
        }
        persistRules(updated)
        return newRule
    }

    fun enqueueRuleFromTemplate(rule: AutomationRule): AutomationRule {
        val updated = (listOf(rule) + _state.value.rules).take(25)
        _state.update {
            it.copy(
                rules = updated,
                queueStatusNote = "Queued workflow from preset: \"${rule.name}\".",
                moduleError = null,
            )
        }
        persistRules(updated)
        return rule
    }

    fun toggleRuleEnabled(ruleId: String) {
        val updated = _state.value.rules.map { rule ->
            if (rule.id == ruleId) rule.copy(isEnabled = !rule.isEnabled) else rule
        }
        _state.update { it.copy(rules = updated) }
        persistRules(updated)
    }

    fun deleteRule(ruleId: String) {
        if (_state.value.activeRuleId == ruleId) {
            stopActiveRun()
        }
        val updated = _state.value.rules.filterNot { it.id == ruleId }
        _state.update { current ->
            current.copy(
                rules = updated,
                pendingQueueRuleIds = current.pendingQueueRuleIds.filterNot { it == ruleId },
            )
        }
        persistRules(updated)
    }

    fun moveRuleUp(ruleId: String) {
        val currentList = _state.value.rules
        val idx = currentList.indexOfFirst { it.id == ruleId }
        if (idx <= 0) return
        val reordered = currentList.toMutableList().apply {
            val moved = removeAt(idx)
            add(idx - 1, moved)
        }
        _state.update {
            it.copy(
                rules = reordered,
                queueStatusNote = "Moved \"${reordered[idx - 1].name}\" up in workflow order.",
            )
        }
        persistRules(reordered)
    }

    fun moveRuleDown(ruleId: String) {
        val currentList = _state.value.rules
        val idx = currentList.indexOfFirst { it.id == ruleId }
        if (idx < 0 || idx >= currentList.lastIndex) return
        val reordered = currentList.toMutableList().apply {
            val moved = removeAt(idx)
            add(idx + 1, moved)
        }
        _state.update {
            it.copy(
                rules = reordered,
                queueStatusNote = "Moved \"${reordered[idx + 1].name}\" down in workflow order.",
            )
        }
        persistRules(reordered)
    }

    fun updateRuleOutput(ruleId: String, newOutput: String) {
        val rule = _state.value.rules.firstOrNull { it.id == ruleId } ?: return
        updateRule(ruleId) {
            it.copy(
                lastOutput = newOutput,
                lastError = null,
            )
        }
        _state.update {
            it.copy(
                queueStatusNote = "Saved edited output for \"${rule.name}\".",
                moduleError = null,
            )
        }
        persistRules(_state.value.rules)
    }

    fun requestRuleActionConfirmation(ruleId: String) {
        val rule = _state.value.rules.firstOrNull { it.id == ruleId } ?: return
        val output = rule.lastOutput.trim().ifBlank { rule.promptTemplate }
        val confirmation = PendingRuleActionConfirmation(
            ruleId = rule.id,
            ruleName = rule.name,
            actionType = rule.actionType,
            intentSummary = describeActionIntent(rule),
            draftedOutput = output,
            actionTarget = rule.actionTarget,
        )
        updateRule(rule.id) {
            it.copy(lastRunStatus = AutomationRunStatus.AWAITING_CONFIRMATION)
        }
        _state.update {
            it.copy(
                pendingConfirmation = confirmation,
                moduleError = null,
            )
        }
    }

    fun recordClipboardCopy(label: String) {
        _state.update {
            it.copy(
                queueStatusNote = "Copied $label to clipboard.",
                moduleError = null,
            )
        }
    }

    fun runRule(ruleId: String) {
        val rule = _state.value.rules.firstOrNull { it.id == ruleId } ?: return
        if (_state.value.isQueueRunning) return

        pauseRequested = false
        activeRunJob?.cancel()
        activeRunJob = scope.launch {
            _state.update {
                it.copy(
                    isQueueRunning = true,
                    isQueuePaused = false,
                    pendingQueueRuleIds = listOf(rule.id),
                    activeRuleId = rule.id,
                    queueStatusNote = "Running \"${rule.name}\"…",
                    moduleError = null,
                )
            }
            try {
                executeRulePipeline(rule, offerIntentConfirmation = true)
            } catch (_: CancellationException) {
                if (!pauseRequested) {
                    markRuleCancelled(rule.id, "Run stopped cleanly by user.")
                }
            } finally {
                val paused = pauseRequested
                pauseRequested = false
                if (!paused) {
                    _state.update {
                        it.copy(
                            isQueueRunning = false,
                            activeRuleId = null,
                            pendingQueueRuleIds = emptyList(),
                        )
                    }
                    persistRules(_state.value.rules)
                }
            }
        }
    }

    fun retryRule(ruleId: String) {
        runRule(ruleId)
    }

    fun runEnabledQueue() {
        if (_state.value.isQueueRunning) return
        val enabledIds = _state.value.rules.filter { it.isEnabled }.map { it.id }
        if (enabledIds.isEmpty()) {
            _state.update {
                it.copy(
                    isQueuePaused = false,
                    pendingQueueRuleIds = emptyList(),
                    queueStatusNote = "Enable at least one rule to run the queue.",
                )
            }
            return
        }
        launchRuleQueue(enabledIds, initialNote = "Running 0/${enabledIds.size} enabled workflows…")
    }

    fun pauseActiveRun() {
        if (!_state.value.isQueueRunning) return
        pauseRequested = true
        activeRunJob?.cancel()
        activeRunJob = null
        val remainingIds = _state.value.pendingQueueRuleIds.filter { id ->
            _state.value.rules.any { it.id == id }
        }
        val cleaned = _state.value.rules.map { rule ->
            if (rule.lastRunStatus == AutomationRunStatus.RUNNING) {
                rule.copy(
                    lastRunStatus = AutomationRunStatus.PAUSED,
                    lastError = null,
                )
            } else {
                rule
            }
        }
        _state.update {
            it.copy(
                rules = cleaned,
                activeRuleId = null,
                isQueueRunning = false,
                isQueuePaused = remainingIds.isNotEmpty(),
                pendingQueueRuleIds = remainingIds,
                queueStatusNote = if (remainingIds.isNotEmpty()) {
                    "Workflow queue paused safely (${remainingIds.size} remaining)."
                } else {
                    "Workflow run paused safely."
                },
            )
        }
        persistRules(cleaned)
    }

    fun resumeQueue() {
        if (_state.value.isQueueRunning) return
        val candidates = _state.value.pendingQueueRuleIds.filter { id ->
            _state.value.rules.any { it.id == id && it.isEnabled }
        }.ifEmpty {
            _state.value.rules
                .filter {
                    it.isEnabled && (
                        it.lastRunStatus == AutomationRunStatus.PAUSED ||
                            it.lastRunStatus == AutomationRunStatus.FAILED ||
                            it.lastRunStatus == AutomationRunStatus.IDLE
                        )
                }
                .map { it.id }
        }
        if (candidates.isEmpty()) {
            _state.update {
                it.copy(
                    isQueuePaused = false,
                    pendingQueueRuleIds = emptyList(),
                    queueStatusNote = "No remaining workflows to resume.",
                )
            }
            return
        }
        launchRuleQueue(candidates, initialNote = "Resuming 0/${candidates.size} workflows…")
    }

    fun stopActiveRun() {
        pauseRequested = false
        activeRunJob?.cancel()
        activeRunJob = null
        val cleaned = _state.value.rules.map { rule ->
            if (rule.lastRunStatus == AutomationRunStatus.RUNNING ||
                rule.lastRunStatus == AutomationRunStatus.PAUSED
            ) {
                rule.copy(
                    lastRunStatus = AutomationRunStatus.CANCELLED,
                    lastError = "Stopped by user.",
                )
            } else {
                rule
            }
        }
        _state.update {
            it.copy(
                rules = cleaned,
                activeRuleId = null,
                isQueueRunning = false,
                isQueuePaused = false,
                pendingQueueRuleIds = emptyList(),
                queueStatusNote = "Stopped active automation run.",
            )
        }
        persistRules(cleaned)
    }

    private fun launchRuleQueue(ruleIds: List<String>, initialNote: String) {
        pauseRequested = false
        activeRunJob?.cancel()
        activeRunJob = scope.launch {
            _state.update {
                it.copy(
                    isQueueRunning = true,
                    isQueuePaused = false,
                    pendingQueueRuleIds = ruleIds,
                    queueStatusNote = initialNote,
                    moduleError = null,
                )
            }
            var completed = 0
            var failed = 0
            var firstPendingConfirmation: PendingRuleActionConfirmation? = null

            try {
                for ((idx, id) in ruleIds.withIndex()) {
                    val remainingFromCurrent = ruleIds.drop(idx)
                    val rule = _state.value.rules.firstOrNull { it.id == id } ?: continue
                    _state.update {
                        it.copy(
                            activeRuleId = id,
                            pendingQueueRuleIds = remainingFromCurrent,
                            queueStatusNote = "Workflow ${idx + 1}/${ruleIds.size}: ${rule.name}",
                        )
                    }
                    val stepResult = executeRulePipeline(
                        rule = rule,
                        offerIntentConfirmation = firstPendingConfirmation == null,
                    )
                    if (stepResult.pendingConfirmation != null && firstPendingConfirmation == null) {
                        firstPendingConfirmation = stepResult.pendingConfirmation
                    }
                    if (stepResult.succeeded) completed++ else failed++
                    _state.update {
                        it.copy(pendingQueueRuleIds = ruleIds.drop(idx + 1))
                    }
                    delay(stepPaceMs)
                }

                _state.update {
                    it.copy(
                        isQueueRunning = false,
                        isQueuePaused = false,
                        activeRuleId = null,
                        pendingQueueRuleIds = emptyList(),
                        queueStatusNote = "Queue finished: $completed succeeded" +
                            if (failed > 0) ", $failed isolated error(s)." else ".",
                    )
                }
                persistRules(_state.value.rules)
            } catch (_: CancellationException) {
                if (!pauseRequested) {
                    val cleaned = _state.value.rules.map { rule ->
                        if (rule.lastRunStatus == AutomationRunStatus.RUNNING) {
                            rule.copy(
                                lastRunStatus = AutomationRunStatus.CANCELLED,
                                lastError = "Queue stopped safely.",
                            )
                        } else {
                            rule
                        }
                    }
                    _state.update {
                        it.copy(
                            rules = cleaned,
                            isQueueRunning = false,
                            isQueuePaused = false,
                            activeRuleId = null,
                            pendingQueueRuleIds = emptyList(),
                            queueStatusNote = "Automation queue stopped safely.",
                        )
                    }
                    persistRules(cleaned)
                }
                pauseRequested = false
            }
        }
    }

    fun confirmRuleAction(
        confirmed: Boolean,
        launchOutcomeMessage: String? = null,
        succeeded: Boolean = confirmed,
    ) {
        val pending = _state.value.pendingConfirmation ?: return
        _state.update { it.copy(pendingConfirmation = null) }

        if (!confirmed) {
            updateRule(pending.ruleId) {
                it.copy(
                    lastRunStatus = AutomationRunStatus.CANCELLED,
                    lastError = "External action cancelled before opening app.",
                    lastRunAtMillis = System.currentTimeMillis(),
                )
            }
            _state.update { it.copy(queueStatusNote = "Cancelled action for \"${pending.ruleName}\".") }
            persistRules(_state.value.rules)
            return
        }

        updateRule(pending.ruleId) {
            it.copy(
                lastRunStatus = if (succeeded) AutomationRunStatus.COMPLETED else AutomationRunStatus.FAILED,
                lastError = if (succeeded) null else (launchOutcomeMessage ?: "Target app unavailable on this device."),
                lastRunAtMillis = System.currentTimeMillis(),
            )
        }
        _state.update {
            it.copy(
                queueStatusNote = launchOutcomeMessage
                    ?: if (succeeded) "Executed \"${pending.ruleName}\"." else "Target app missing.",
            )
        }
        persistRules(_state.value.rules)
    }

    fun clearModuleError() {
        _state.update { it.copy(moduleError = null) }
    }

    fun onAppBackgrounded() {
        if (_state.value.isQueueRunning) {
            stopActiveRun()
        }
    }

    private data class RuleExecutionResult(
        val succeeded: Boolean,
        val pendingConfirmation: PendingRuleActionConfirmation? = null,
    )

    private suspend fun executeRulePipeline(
        rule: AutomationRule,
        offerIntentConfirmation: Boolean,
    ): RuleExecutionResult {
        updateRule(rule.id) {
            it.copy(
                lastRunStatus = AutomationRunStatus.RUNNING,
                lastError = null,
            )
        }

        // Step 1 -> Step 2: Automated AI drafting / preparation
        if (rule.actionType == AutomationActionType.YOUTUBE_CONTENT_PREP && youTubeModule != null) {
            val prepResult = youTubeModule.prepAndQueueTopic(
                topic = rule.actionTarget.ifBlank { rule.promptTemplate },
                format = YouTubeContentFormat.LONG_FORM,
            )
            return prepResult.fold(
                onSuccess = { item ->
                    val summary = item.formattedSharePackage()
                    updateRule(rule.id) {
                        it.copy(
                            lastRunStatus = AutomationRunStatus.COMPLETED,
                            lastOutput = summary,
                            lastError = null,
                            lastRunAtMillis = System.currentTimeMillis(),
                        )
                    }
                    RuleExecutionResult(succeeded = true)
                },
                onFailure = { err ->
                    val message = err.message ?: "YouTube prep step failed safely."
                    updateRule(rule.id) {
                        it.copy(
                            lastRunStatus = AutomationRunStatus.FAILED,
                            lastError = message,
                            lastRunAtMillis = System.currentTimeMillis(),
                        )
                    }
                    RuleExecutionResult(succeeded = false)
                },
            )
        }

        val aiPrompt = when (rule.actionType) {
            AutomationActionType.OPEN_YOUTUBE_RESEARCH ->
                "Provide 1 crisp YouTube search query (max 6 words) and 2 content angle bullets for: ${rule.promptTemplate}"
            AutomationActionType.SET_REMINDER_ALARM ->
                "Write a concise, motivating 1-sentence reminder note for (${rule.scheduleLabel}): ${rule.promptTemplate}"
            AutomationActionType.OPEN_SAFE_URL ->
                "Summarize the goal before opening (${rule.actionTarget.ifBlank { "link" }}) in 2 short bullets: ${rule.promptTemplate}"
            AutomationActionType.SHARE_NOTE_DRAFT,
            AutomationActionType.YOUTUBE_CONTENT_PREP ->
                rule.promptTemplate
        }

        return when (
            val aiResult = connectionManager.generateContent(
                prompt = aiPrompt,
                systemInstruction = "You are NEXIO Automation Runner. Keep outputs concise, practical, respectful, and strictly SFW.",
                maxOutputTokens = 240,
            )
        ) {
            is AiGenerationResult.Success -> {
                val drafted = aiResult.text.trim()
                val confirmation = if (offerIntentConfirmation) {
                    PendingRuleActionConfirmation(
                        ruleId = rule.id,
                        ruleName = rule.name,
                        actionType = rule.actionType,
                        intentSummary = describeActionIntent(rule),
                        draftedOutput = drafted,
                        actionTarget = rule.actionTarget,
                    )
                } else {
                    null
                }
                updateRule(rule.id) {
                    it.copy(
                        lastRunStatus = if (confirmation != null) {
                            AutomationRunStatus.AWAITING_CONFIRMATION
                        } else {
                            AutomationRunStatus.COMPLETED
                        },
                        lastOutput = drafted,
                        lastError = null,
                        lastRunAtMillis = System.currentTimeMillis(),
                    )
                }
                if (confirmation != null) {
                    _state.update { it.copy(pendingConfirmation = confirmation) }
                }
                RuleExecutionResult(succeeded = true, pendingConfirmation = confirmation)
            }
            is AiGenerationResult.Failure -> {
                updateRule(rule.id) {
                    it.copy(
                        lastRunStatus = AutomationRunStatus.FAILED,
                        lastError = aiResult.error.message,
                        lastRunAtMillis = System.currentTimeMillis(),
                    )
                }
                RuleExecutionResult(succeeded = false)
            }
        }
    }

    private fun markRuleCancelled(ruleId: String, reason: String) {
        updateRule(ruleId) {
            it.copy(
                lastRunStatus = AutomationRunStatus.CANCELLED,
                lastError = reason,
            )
        }
    }

    private fun updateRule(ruleId: String, transform: (AutomationRule) -> AutomationRule) {
        _state.update { current ->
            current.copy(
                rules = current.rules.map { if (it.id == ruleId) transform(it) else it },
            )
        }
    }

    private fun persistRules(rules: List<AutomationRule>) {
        stateMutationEpoch++
        val store = queueStore ?: return
        val previous = lastPersistJob
        lastPersistJob = scope.launch {
            previous?.join()
            store.saveAutomationRules(rules)
        }
    }

    companion object {
        fun describeActionIntent(rule: AutomationRule): String = when (rule.actionType) {
            AutomationActionType.YOUTUBE_CONTENT_PREP ->
                "Save prepared YouTube draft & share via Share Sheet"
            AutomationActionType.OPEN_YOUTUBE_RESEARCH ->
                "Open official YouTube search for \"${rule.actionTarget.ifBlank { rule.promptTemplate }}\""
            AutomationActionType.SHARE_NOTE_DRAFT ->
                "Open Android Share Sheet to save or send drafted note"
            AutomationActionType.SET_REMINDER_ALARM ->
                "Open system Clock to set reminder alarm (${rule.actionTarget.ifBlank { "09:00" }})"
            AutomationActionType.OPEN_SAFE_URL ->
                "Open verified HTTPS link in browser"
        }

        fun buildRuleIntent(pending: PendingRuleActionConfirmation): Intent = when (pending.actionType) {
            AutomationActionType.OPEN_YOUTUBE_RESEARCH -> {
                val uri = PhoneActionIntentHelper.resolveYouTubeUri(
                    topicHint = pending.actionTarget,
                    draftText = pending.draftedOutput,
                )
                Intent(Intent.ACTION_VIEW, uri)
            }
            AutomationActionType.SET_REMINDER_ALARM -> {
                val (hour, minute) = parseHourMinute(pending.actionTarget)
                PhoneActionIntentHelper.buildPhoneIntent(
                    PhoneActionRequest(
                        type = PhoneActionType.SET_ALARM,
                        title = pending.ruleName,
                        summary = pending.draftedOutput,
                        permissionNote = "Alarm Clock Intent",
                        hour = hour,
                        minutes = minute,
                        label = pending.draftedOutput.lineSequence().firstOrNull()?.take(48)
                            ?: pending.ruleName,
                    ),
                )
            }
            AutomationActionType.OPEN_SAFE_URL -> {
                val safeUrl = PhoneActionIntentHelper.validateHttpsUrl(
                    pending.actionTarget.ifBlank { pending.draftedOutput },
                )
                Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl))
            }
            AutomationActionType.SHARE_NOTE_DRAFT,
            AutomationActionType.YOUTUBE_CONTENT_PREP -> {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, pending.draftedOutput)
                }
                Intent.createChooser(share, "Confirm & share ${pending.ruleName}")
            }
        }

        internal fun parseHourMinute(raw: String): Pair<Int, Int> {
            val match = Regex("""(\d{1,2})\s*:\s*(\d{2})""").find(raw)
            val hour = match?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 23) ?: 9
            val minute = match?.groupValues?.getOrNull(2)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
            return hour to minute
        }
    }
}
