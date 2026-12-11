package com.example.modules.automation

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

data class AutomationPresetsUiState(
    val presets: List<AutomationPresetTemplate> = defaultBuiltInPresets(),
    val varTopic: String = "",
    val varChannel: String = "",
    val varAudience: String = "",
    val varTone: String = "",
    val editingPresetId: String? = null,
    val statusNote: String? = null,
    val moduleError: String? = null,
) {
    fun currentVariables(): TemplateVariableValues = TemplateVariableValues(
        topic = varTopic,
        channel = varChannel,
        audience = varAudience,
        tone = varTone,
    )
}

/**
 * Manages locally persisted reusable automation presets & smart input variables,
 * allowing 1-tap queuing into YouTube Automation or Automation Rules without touching
 * Gemini API / Live Conversation stability or adding background polling.
 */
class AutomationPresetsManager(
    private val queueStore: AutomationQueueStore? = null,
    private val youTubeModule: YouTubeAutomationModule? = null,
    private val rulesEngine: AutomationRulesEngine? = null,
    dispatcher: CoroutineDispatcher? = null,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _state.update {
            it.copy(moduleError = throwable.message ?: "Preset operation recovered safely.")
        }
    }

    private val scope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + (dispatcher ?: Dispatchers.Main.immediate) + exceptionHandler)
    }

    private val storeSyncMutex = Mutex()
    private var lastPersistJob: Job? = null
    @Volatile
    private var stateMutationEpoch: Long = 0L

    private val _state = MutableStateFlow(AutomationPresetsUiState())
    val state: StateFlow<AutomationPresetsUiState> = _state.asStateFlow()

    init {
        if (queueStore != null) {
            scope.launch {
                syncFromStoreInternal(isInitialInit = true)
            }
        }
    }

    suspend fun syncFromStore() {
        syncFromStoreInternal(isInitialInit = false)
    }

    private suspend fun syncFromStoreInternal(isInitialInit: Boolean) {
        val store = queueStore ?: return
        if (!isInitialInit) {
            lastPersistJob?.join()
        }
        storeSyncMutex.withLock {
            if (isInitialInit && stateMutationEpoch > 0L) {
                return@withLock
            }
            val epochBefore = stateMutationEpoch
            val snapshot = store.loadSnapshot()
            if (isInitialInit && stateMutationEpoch != epochBefore) {
                return@withLock
            }
            if (snapshot.hasSavedPresets) {
                _state.update { it.copy(presets = snapshot.presets) }
            }
        }
    }

    suspend fun awaitPersistence() {
        lastPersistJob?.join()
    }

    fun updateVarTopic(value: String) {
        _state.update { it.copy(varTopic = value, moduleError = null) }
    }

    fun updateVarChannel(value: String) {
        _state.update { it.copy(varChannel = value, moduleError = null) }
    }

    fun updateVarAudience(value: String) {
        _state.update { it.copy(varAudience = value, moduleError = null) }
    }

    fun updateVarTone(value: String) {
        _state.update { it.copy(varTone = value, moduleError = null) }
    }

    fun startEditingPreset(presetId: String?) {
        _state.update { it.copy(editingPresetId = presetId, moduleError = null) }
    }

    fun savePreset(
        nameRaw: String,
        targetKind: PresetTargetKind,
        languageMode: TemplateLanguageMode,
        youtubeFormat: YouTubeContentFormat,
        topicTemplateRaw: String,
        titleTemplateRaw: String,
        hookTemplateRaw: String,
        descriptionTemplateRaw: String,
        tagsTemplateRaw: String,
        chaptersTemplateRaw: String,
        scriptTemplateRaw: String,
        promptTemplateRaw: String,
        actionType: AutomationActionType,
        defaultChannelRaw: String = "",
        defaultAudienceRaw: String = "",
        defaultToneRaw: String = "Clear & Friendly",
        editingId: String? = _state.value.editingPresetId,
    ): AutomationPresetTemplate? {
        val name = nameRaw.trim()
        if (name.isEmpty()) {
            _state.update { it.copy(moduleError = "Enter a preset name before saving.") }
            return null
        }

        val existing = editingId?.let { id -> _state.value.presets.firstOrNull { it.id == id } }
        val resolvedTopic = topicTemplateRaw.trim().ifBlank { "{topic}" }
        val resolvedPrompt = promptTemplateRaw.trim().ifBlank {
            if (targetKind == PresetTargetKind.WORKFLOW_RULE) {
                "Draft $name for {topic} ({audience}) in {tone} tone."
            } else {
                ""
            }
        }

        val preset = AutomationPresetTemplate(
            id = existing?.id ?: UUID.randomUUID().toString(),
            name = name,
            targetKind = targetKind,
            languageMode = languageMode,
            youtubeFormat = youtubeFormat,
            topicTemplate = resolvedTopic,
            titleTemplate = titleTemplateRaw.trim(),
            hookTemplate = hookTemplateRaw.trim(),
            descriptionTemplate = descriptionTemplateRaw.trim(),
            tagsTemplate = tagsTemplateRaw.trim(),
            chaptersTemplate = chaptersTemplateRaw.trim(),
            scriptTemplate = scriptTemplateRaw.trim(),
            promptTemplate = resolvedPrompt,
            actionType = actionType,
            defaultChannel = defaultChannelRaw.trim(),
            defaultAudience = defaultAudienceRaw.trim(),
            defaultTone = defaultToneRaw.trim().ifBlank { "Clear & Friendly" },
            isBuiltIn = existing?.isBuiltIn ?: false,
        )

        val nextList = if (existing != null) {
            _state.value.presets.map { if (it.id == existing.id) preset else it }
        } else {
            (listOf(preset) + _state.value.presets).take(25)
        }

        _state.update {
            it.copy(
                presets = nextList,
                editingPresetId = null,
                statusNote = if (existing != null) {
                    "Updated preset \"${preset.name}\"."
                } else {
                    "Saved preset \"${preset.name}\" locally."
                },
                moduleError = null,
            )
        }
        persistPresets(nextList)
        return preset
    }

    fun captureFromYouTubeWorkbench(
        presetNameRaw: String,
        ytState: YouTubeAutomationUiState,
        languageMode: TemplateLanguageMode = TemplateLanguageMode.ENGLISH,
    ): AutomationPresetTemplate? {
        val name = presetNameRaw.trim().ifBlank {
            ytState.draftTitle.trim().take(36)
        }.ifBlank {
            ytState.activeTopic.trim().take(36)
        }
        if (name.isEmpty()) {
            _state.update { it.copy(moduleError = "Enter a preset name or draft a YouTube topic first.") }
            return null
        }

        return savePreset(
            nameRaw = name,
            targetKind = PresetTargetKind.YOUTUBE_PACK,
            languageMode = languageMode,
            youtubeFormat = ytState.selectedFormat,
            topicTemplateRaw = ytState.activeTopic.ifBlank { "{topic}" },
            titleTemplateRaw = ytState.draftTitle.ifBlank { "{topic}" },
            hookTemplateRaw = ytState.draftHook,
            descriptionTemplateRaw = ytState.draftDescription,
            tagsTemplateRaw = ytState.draftTags,
            chaptersTemplateRaw = ytState.draftChapters,
            scriptTemplateRaw = ytState.draftScriptOutline,
            promptTemplateRaw = "",
            actionType = AutomationActionType.YOUTUBE_CONTENT_PREP,
            defaultChannelRaw = ytState.youtubeTargetInput.ifBlank { _state.value.varChannel },
            defaultAudienceRaw = _state.value.varAudience,
            defaultToneRaw = _state.value.varTone.ifBlank { "Clear & Friendly" },
            editingId = null,
        )
    }

    fun renamePreset(presetId: String, newNameRaw: String): Boolean {
        val newName = newNameRaw.trim()
        if (newName.isEmpty()) {
            _state.update { it.copy(moduleError = "Preset name cannot be blank.") }
            return false
        }
        if (_state.value.presets.none { it.id == presetId }) return false
        val next = _state.value.presets.map { preset ->
            if (preset.id == presetId) preset.copy(name = newName) else preset
        }
        _state.update {
            it.copy(
                presets = next,
                statusNote = "Renamed preset to \"$newName\".",
                moduleError = null,
            )
        }
        persistPresets(next)
        return true
    }

    fun deletePreset(presetId: String) {
        val target = _state.value.presets.firstOrNull { it.id == presetId } ?: return
        val next = _state.value.presets.filterNot { it.id == presetId }
        _state.update { current ->
            current.copy(
                presets = next,
                editingPresetId = if (current.editingPresetId == presetId) null else current.editingPresetId,
                statusNote = "Removed preset \"${target.name}\".",
                moduleError = null,
            )
        }
        persistPresets(next)
    }

    fun restoreDefaultPresets() {
        val defaults = defaultBuiltInPresets()
        val existingIds = _state.value.presets.map { it.id }.toSet()
        val merged = (_state.value.presets + defaults.filterNot { it.id in existingIds }).take(25)
        _state.update {
            it.copy(
                presets = merged,
                statusNote = "Restored starter templates cleanly.",
                moduleError = null,
            )
        }
        persistPresets(merged)
    }

    fun applyPresetToQueue(presetId: String): Boolean {
        val preset = _state.value.presets.firstOrNull { it.id == presetId } ?: return false
        val vars = _state.value.currentVariables()

        return when (preset.targetKind) {
            PresetTargetKind.YOUTUBE_PACK -> {
                val yt = youTubeModule ?: return false
                val item = AutomationTemplateSubstitutor.toYouTubeContentItem(preset, vars)
                yt.enqueueTemplateItem(item)
                _state.update {
                    it.copy(
                        statusNote = "Queued YouTube pack \"${item.title.ifBlank { item.topic }}\" from \"${preset.name}\".",
                        moduleError = null,
                    )
                }
                true
            }
            PresetTargetKind.WORKFLOW_RULE -> {
                val engine = rulesEngine ?: return false
                val rule = AutomationTemplateSubstitutor.toAutomationRule(preset, vars)
                engine.enqueueRuleFromTemplate(rule)
                _state.update {
                    it.copy(
                        statusNote = "Queued task \"${rule.name}\" from \"${preset.name}\".",
                        moduleError = null,
                    )
                }
                true
            }
        }
    }

    fun loadPresetToYouTubeWorkbench(presetId: String): Boolean {
        val preset = _state.value.presets.firstOrNull { it.id == presetId } ?: return false
        val yt = youTubeModule ?: return false
        val item = AutomationTemplateSubstitutor.toYouTubeContentItem(preset, _state.value.currentVariables())
        yt.loadTemplateIntoWorkbench(item)
        _state.update {
            it.copy(
                statusNote = "Loaded \"${preset.name}\" variables into YouTube workbench.",
                moduleError = null,
            )
        }
        return true
    }

    fun clearModuleError() {
        _state.update { it.copy(moduleError = null) }
    }

    private fun persistPresets(presets: List<AutomationPresetTemplate>) {
        stateMutationEpoch++
        val store = queueStore ?: return
        val previous = lastPersistJob
        lastPersistJob = scope.launch {
            previous?.join()
            store.savePresets(presets)
        }
    }
}
