package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddTask
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.ai.ConnectionUiState
import com.example.core.entitlement.EntitlementState
import com.example.core.entitlement.FeatureGate
import com.example.core.ui.ModuleErrorBoundary
import com.example.modules.automation.AutomationActionType
import com.example.modules.automation.AutomationPresetsUiState
import com.example.modules.automation.AutomationRulesUiState
import com.example.modules.automation.AutomationTriggerType
import com.example.modules.automation.AutomationUiState
import com.example.modules.automation.EcosystemActionPreset
import com.example.modules.automation.EcosystemPlatform
import com.example.modules.automation.PhoneActionIntentHelper
import com.example.modules.automation.PhoneActionRequest
import com.example.modules.automation.PresetTargetKind
import com.example.modules.automation.TemplateLanguageMode
import com.example.modules.automation.TranslationDirection
import com.example.modules.automation.UiActionRequest
import com.example.modules.automation.YouTubeAutomationUiState
import com.example.modules.automation.YouTubeContentFormat
import com.example.modules.automation.YouTubeIdeaSuggestion
import com.example.modules.automation.YouTubeLaunchKind
import com.example.modules.ownervoice.OwnerVoiceState
import com.example.modules.taskagent.AgentStage
import com.example.modules.taskagent.AgentTask
import com.example.modules.taskagent.AgentTaskStatus
import com.example.modules.taskagent.TaskAgentUiState
import com.example.ui.components.ConnectionStatusPill
import com.example.ui.components.EntitlementBadge
import com.example.ui.components.NexioGlassCard
import com.example.ui.components.NexioSectionHeader
import com.example.ui.components.OfflineRetryBanner
import com.example.ui.components.SyncModuleChipsRow
import com.example.ui.theme.LocalNexioColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomationsTasksScreen(
    connectionState: ConnectionUiState,
    entitlementState: EntitlementState,
    ownerVoiceState: OwnerVoiceState,
    automationState: AutomationUiState,
    youTubeState: YouTubeAutomationUiState = YouTubeAutomationUiState(),
    rulesState: AutomationRulesUiState = AutomationRulesUiState(),
    presetsState: AutomationPresetsUiState = AutomationPresetsUiState(),
    taskAgentState: TaskAgentUiState,
    onRetryConnection: () -> Unit,
    onPreparePhoneAction: (PhoneActionRequest) -> Unit,
    onDismissPhoneAction: () -> Unit,
    onRecordPhoneActionResult: (Boolean, String) -> Unit,
    onMediaProjectionConsent: (Boolean, Boolean) -> Unit,
    onRefreshAccessibility: (Boolean) -> Unit,
    onReadScreenOnDemand: () -> Unit,
    onPrepareUiAction: (UiActionRequest) -> Unit,
    onConfirmUiAction: (Boolean) -> Unit,
    onEmergencyStopUi: () -> Unit,
    onResumeUiActions: (Boolean) -> Unit,
    onUpdateScreenPrompt: (String) -> Unit,
    onAnalyzeScreenContext: () -> Unit,
    onRevokeScreenConsent: () -> Unit,
    onUpdateTranslationInput: (String) -> Unit,
    onSelectTranslationDirection: (TranslationDirection) -> Unit,
    onRunTranslation: () -> Unit,
    onUpdateCodingPrompt: (String) -> Unit,
    onRunCodingAssistant: () -> Unit,
    onSelectEcosystemPreset: (EcosystemPlatform, EcosystemActionPreset) -> Unit,
    onUpdateEcosystemTopic: (EcosystemPlatform, String) -> Unit,
    onUpdateEcosystemDraft: (EcosystemPlatform, String) -> Unit,
    onGenerateEcosystemDraft: (EcosystemPlatform) -> Unit,
    onRequestEcosystemConfirm: (EcosystemPlatform) -> Unit,
    onConfirmEcosystem: (EcosystemPlatform, Boolean, String?, Boolean) -> Unit,
    onClearAutomationError: () -> Unit,
    onYtUpdateResearchQuery: (String) -> Unit = {},
    onYtSelectFormat: (YouTubeContentFormat) -> Unit = {},
    onYtResearchIdeas: () -> Unit = {},
    onYtSelectIdea: (YouTubeIdeaSuggestion) -> Unit = {},
    onYtUpdateActiveTopic: (String) -> Unit = {},
    onYtUpdateTitle: (String) -> Unit = {},
    onYtUpdateHook: (String) -> Unit = {},
    onYtUpdateDescription: (String) -> Unit = {},
    onYtUpdateTags: (String) -> Unit = {},
    onYtUpdateChapters: (String) -> Unit = {},
    onYtUpdateScriptOutline: (String) -> Unit = {},
    onYtUpdateTarget: (String) -> Unit = {},
    onYtDraftPackage: () -> Unit = {},
    onYtQueueIdea: (String) -> Unit = {},
    onYtSaveWorkbenchToQueue: () -> Unit = {},
    onYtUpdateEditingQueueItem: () -> Unit = {},
    onYtCancelWorkbenchEdit: () -> Unit = {},
    onYtRunBatchQueue: () -> Unit = {},
    onYtPauseBatchQueue: () -> Unit = {},
    onYtResumeBatchQueue: () -> Unit = {},
    onYtStopBatchQueue: () -> Unit = {},
    onYtDraftOrRetryQueueItem: (String) -> Unit = {},
    onYtMoveQueueItemUp: (String) -> Unit = {},
    onYtMoveQueueItemDown: (String) -> Unit = {},
    onYtLoadQueueItem: (String) -> Unit = {},
    onYtRemoveQueueItem: (String) -> Unit = {},
    onYtClipboardCopy: (String) -> Unit = {},
    onYtRequestLaunch: (YouTubeLaunchKind, String?) -> Unit = { _, _ -> },
    onYtConfirmLaunch: (Boolean, String?, Boolean) -> Unit = { _, _, _ -> },
    onYtClearError: () -> Unit = {},
    onRuleToggle: (String) -> Unit = {},
    onRuleRun: (String) -> Unit = {},
    onRuleRetry: (String) -> Unit = {},
    onRuleMoveUp: (String) -> Unit = {},
    onRuleMoveDown: (String) -> Unit = {},
    onRuleUpdateOutput: (String, String) -> Unit = { _, _ -> },
    onRuleRequestActionConfirm: (String) -> Unit = {},
    onRuleClipboardCopy: (String) -> Unit = {},
    onRuleDelete: (String) -> Unit = {},
    onRuleCreate: (String, AutomationTriggerType, String, AutomationActionType, String, String) -> Unit = { _, _, _, _, _, _ -> },
    onRulesRunQueue: () -> Unit = {},
    onRulesPauseQueue: () -> Unit = {},
    onRulesResumeQueue: () -> Unit = {},
    onRulesStopQueue: () -> Unit = {},
    onRuleConfirmAction: (Boolean, String?, Boolean) -> Unit = { _, _, _ -> },
    onRulesClearError: () -> Unit = {},
    onPresetUpdateVarTopic: (String) -> Unit = {},
    onPresetUpdateVarChannel: (String) -> Unit = {},
    onPresetUpdateVarAudience: (String) -> Unit = {},
    onPresetUpdateVarTone: (String) -> Unit = {},
    onPresetApplyToQueue: (String) -> Unit = {},
    onPresetLoadToWorkbench: (String) -> Unit = {},
    onPresetCaptureFromYt: (String, TemplateLanguageMode) -> Unit = { _, _ -> },
    onPresetStartEditing: (String?) -> Unit = {},
    onPresetSave: (
        String,
        PresetTargetKind,
        TemplateLanguageMode,
        YouTubeContentFormat,
        String,
        String,
        String,
        String,
        String,
        String,
        String,
        String,
        AutomationActionType,
        String,
        String,
        String,
        String?,
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
    onPresetDelete: (String) -> Unit = {},
    onPresetRestoreDefaults: () -> Unit = {},
    onPresetClearError: () -> Unit = {},
    onEnqueueTask: (String) -> Unit,
    onApproveTaskPermission: (String) -> Unit,
    onRejectTaskPermission: (String) -> Unit,
    onPauseTask: (String) -> Unit,
    onResumeTask: (String) -> Unit,
    onStopTask: (String) -> Unit,
    onRemoveTask: (String) -> Unit,
    onClearTaskAgentError: () -> Unit,
    onOpenVoiceAssistant: () -> Unit,
    onOpenSettingsApi: () -> Unit,
    onOpenLicenseDialog: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val nexioColors = LocalNexioColors.current
    var taskGoalInput by rememberSaveable { mutableStateOf("") }

    val screenReadingUnlocked = entitlementState.hasAccess(FeatureGate.SCREEN_READING)
    val agentUnlocked = entitlementState.hasAccess(FeatureGate.MULTI_STEP_AUTOMATIONS)
    val ecosystemUnlocked = entitlementState.hasAccess(FeatureGate.ECOSYSTEM_CONNECTORS)

    // Explicit Ecosystem confirmation dialog before launching Share / View Intent
    automationState.pendingEcosystemLaunch?.let { pending ->
        AlertDialog(
            onDismissRequest = { onConfirmEcosystem(pending.platform, false, null, false) },
            title = { Text("Confirm ${pending.platform.label} Action") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = pending.intentDescription,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = pending.draftText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Uses official Android Intents / Share Sheet. Nothing is posted or sent automatically.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val intent = PhoneActionIntentHelper.buildEcosystemIntent(
                            platform = pending.platform,
                            draftText = pending.draftText,
                            topicHint = pending.topicHint,
                        )
                        val result = PhoneActionIntentHelper.launchConfirmedIntent(
                            context = context,
                            intent = intent,
                            successMessage = "Opened ${pending.platform.label} intent with confirmed draft.",
                        )
                        onConfirmEcosystem(
                            pending.platform,
                            true,
                            result.getOrElse { it.message ?: "Unable to open external app." },
                            result.isSuccess,
                        )
                    },
                    modifier = Modifier.testTag("ecosystem_confirm_launch_button"),
                ) {
                    Text("Confirm & Open")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { onConfirmEcosystem(pending.platform, false, null, false) },
                    modifier = Modifier.testTag("ecosystem_cancel_launch_button"),
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Tasks",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "Device, translation & agent workflows",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    EntitlementBadge(
                        tier = entitlementState.tier,
                        remainingDays = entitlementState.remainingDays,
                        onClick = onOpenLicenseDialog,
                    )
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConnectionStatusPill(
                        status = connectionState.status,
                        isNetworkAvailable = connectionState.isNetworkAvailable,
                        onClick = onOpenSettingsApi,
                    )
                    SyncModuleChipsRow(
                        activeModelId = connectionState.selectedModelId,
                        omGuardianEnabled = ownerVoiceState.guardianEnabled,
                        omProfileEnrolled = ownerVoiceState.isProfileEnrolled,
                        onModelClick = onOpenSettingsApi,
                        onOmClick = onOpenVoiceAssistant,
                    )
                    OfflineRetryBanner(
                        isNetworkAvailable = connectionState.isNetworkAvailable,
                        status = connectionState.status,
                        hasKeyStored = connectionState.hasKeyStored,
                        onRetry = onRetryConnection,
                        onOpenSettings = onOpenSettingsApi,
                    )
                }
            }

            // SECTION 0: Reusable Presets & Smart Variables + YouTube & Rules
            item {
                NexioSectionHeader(
                    title = "Presets & Templates",
                    subtitle = "Saved setups & {topic}/{channel}/{audience}/{tone} variables",
                )
            }

            item {
                ModuleErrorBoundary(
                    moduleName = "AutomationPresetsManager",
                    errorMessage = presetsState.moduleError,
                    onRecover = onPresetClearError,
                ) {
                    AutomationPresetsCard(
                        state = presetsState,
                        youTubeState = youTubeState,
                        onUpdateVarTopic = onPresetUpdateVarTopic,
                        onUpdateVarChannel = onPresetUpdateVarChannel,
                        onUpdateVarAudience = onPresetUpdateVarAudience,
                        onUpdateVarTone = onPresetUpdateVarTone,
                        onApplyPresetToQueue = onPresetApplyToQueue,
                        onLoadPresetToWorkbench = onPresetLoadToWorkbench,
                        onCaptureFromYouTubeWorkbench = onPresetCaptureFromYt,
                        onStartEditingPreset = onPresetStartEditing,
                        onSavePreset = onPresetSave,
                        onDeletePreset = onPresetDelete,
                        onRestoreDefaults = onPresetRestoreDefaults,
                    )
                }
            }

            // SECTION 0B: YouTube Automation & Repeatable Workflow Rules
            item {
                NexioSectionHeader(
                    title = "YouTube Automation",
                    subtitle = "Ideas, Gemini package drafting & local batch queue",
                )
            }

            item {
                ModuleErrorBoundary(
                    moduleName = "YouTubeAutomationModule",
                    errorMessage = youTubeState.moduleError,
                    onRecover = onYtClearError,
                ) {
                    YouTubeAutomationCard(
                        state = youTubeState,
                        onUpdateResearchQuery = onYtUpdateResearchQuery,
                        onSelectFormat = onYtSelectFormat,
                        onResearchIdeas = onYtResearchIdeas,
                        onSelectIdea = onYtSelectIdea,
                        onUpdateActiveTopic = onYtUpdateActiveTopic,
                        onUpdateTitle = onYtUpdateTitle,
                        onUpdateHook = onYtUpdateHook,
                        onUpdateDescription = onYtUpdateDescription,
                        onUpdateTags = onYtUpdateTags,
                        onUpdateChapters = onYtUpdateChapters,
                        onUpdateScriptOutline = onYtUpdateScriptOutline,
                        onUpdateYouTubeTarget = onYtUpdateTarget,
                        onDraftPackage = onYtDraftPackage,
                        onQueueIdea = onYtQueueIdea,
                        onSaveWorkbenchToQueue = onYtSaveWorkbenchToQueue,
                        onUpdateEditingQueueItem = onYtUpdateEditingQueueItem,
                        onCancelWorkbenchEdit = onYtCancelWorkbenchEdit,
                        onRunBatchQueue = onYtRunBatchQueue,
                        onPauseBatchQueue = onYtPauseBatchQueue,
                        onResumeBatchQueue = onYtResumeBatchQueue,
                        onStopBatchQueue = onYtStopBatchQueue,
                        onDraftOrRetryQueueItem = onYtDraftOrRetryQueueItem,
                        onMoveQueueItemUp = onYtMoveQueueItemUp,
                        onMoveQueueItemDown = onYtMoveQueueItemDown,
                        onLoadQueueItem = onYtLoadQueueItem,
                        onRemoveQueueItem = onYtRemoveQueueItem,
                        onClipboardCopy = onYtClipboardCopy,
                        onRequestLaunch = onYtRequestLaunch,
                        onConfirmLaunch = onYtConfirmLaunch,
                    )
                }
            }

            item {
                NexioSectionHeader(
                    title = "Automation Rules",
                    subtitle = "Trigger → AI Draft → Confirmed Action",
                )
            }

            item {
                ModuleErrorBoundary(
                    moduleName = "AutomationRulesEngine",
                    errorMessage = rulesState.moduleError,
                    onRecover = onRulesClearError,
                ) {
                    AutomationRulesCard(
                        state = rulesState,
                        onToggleRule = onRuleToggle,
                        onRunRule = onRuleRun,
                        onRetryRule = onRuleRetry,
                        onMoveRuleUp = onRuleMoveUp,
                        onMoveRuleDown = onRuleMoveDown,
                        onUpdateRuleOutput = onRuleUpdateOutput,
                        onRequestRuleActionConfirmation = onRuleRequestActionConfirm,
                        onClipboardCopy = onRuleClipboardCopy,
                        onDeleteRule = onRuleDelete,
                        onCreateRule = onRuleCreate,
                        onRunEnabledQueue = onRulesRunQueue,
                        onPauseActiveRun = onRulesPauseQueue,
                        onResumeQueue = onRulesResumeQueue,
                        onStopActiveRun = onRulesStopQueue,
                        onConfirmRuleAction = onRuleConfirmAction,
                    )
                }
            }

            // SECTION 1: Phone Control & Screen Understanding (Permission & Confirmation Safe)
            item {
                NexioSectionHeader(
                    title = "1. Device & Screen",
                    subtitle = "Explicit permission & confirmation required",
                )
            }

            item {
                ModuleErrorBoundary(
                    moduleName = "AutomationModule",
                    errorMessage = automationState.moduleError,
                    onRecover = onClearAutomationError,
                ) {
                    DeviceAndScreenSection(
                        automationState = automationState,
                        onPreparePhoneAction = onPreparePhoneAction,
                        onDismissPhoneAction = onDismissPhoneAction,
                        onRecordPhoneActionResult = onRecordPhoneActionResult,
                        onMediaProjectionConsent = onMediaProjectionConsent,
                        onRefreshAccessibility = onRefreshAccessibility,
                        onReadScreenOnDemand = onReadScreenOnDemand,
                        onPrepareUiAction = onPrepareUiAction,
                        onConfirmUiAction = onConfirmUiAction,
                        onEmergencyStopUi = onEmergencyStopUi,
                        onResumeUiActions = onResumeUiActions,
                        onUpdateScreenPrompt = onUpdateScreenPrompt,
                        onAnalyzeScreenContext = onAnalyzeScreenContext,
                        onRevokeScreenConsent = onRevokeScreenConsent,
                        isScreenReadingUnlocked = screenReadingUnlocked,
                        onRequestUnlockCode = onOpenLicenseDialog,
                    )
                }
            }

            // SECTION 2: Live Translation & Coding Assistant
            item {
                NexioSectionHeader(
                    title = "2. Translate & Code",
                    subtitle = "Direct Gemini tools",
                )
            }

            item {
                ModuleErrorBoundary(
                    moduleName = "Automation Tools",
                    errorMessage = automationState.moduleError,
                    onRecover = onClearAutomationError,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        NexioGlassCard {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.Translate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Text("Live Translator", style = MaterialTheme.typography.titleMedium)
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TranslationDirection.entries.forEach { dir ->
                                        FilterChip(
                                            selected = automationState.translationDirection == dir,
                                            onClick = { onSelectTranslationDirection(dir) },
                                            label = { Text(dir.label) },
                                            modifier = Modifier.testTag("translate_dir_${dir.name.lowercase()}"),
                                        )
                                    }
                                }
                                OutlinedTextField(
                                    value = automationState.translationInput,
                                    onValueChange = onUpdateTranslationInput,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("translation_input"),
                                    label = { Text("Hindi, English, or Hinglish text") },
                                    maxLines = 3,
                                )
                                Button(
                                    onClick = onRunTranslation,
                                    enabled = automationState.translationInput.isNotBlank() && !automationState.isTranslating,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("run_translation_button"),
                                ) {
                                    Text(if (automationState.isTranslating) "Translating…" else "Translate")
                                }
                                if (automationState.translationOutput.isNotBlank()) {
                                    Text(
                                        text = automationState.translationOutput,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }

                        NexioGlassCard {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Text("Dev Assistant", style = MaterialTheme.typography.titleMedium)
                                }
                                OutlinedTextField(
                                    value = automationState.codingPrompt,
                                    onValueChange = onUpdateCodingPrompt,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("coding_prompt_input"),
                                    label = { Text("Ask a Kotlin or Android question") },
                                    maxLines = 3,
                                )
                                Button(
                                    onClick = onRunCodingAssistant,
                                    enabled = automationState.codingPrompt.isNotBlank() && !automationState.isCodingBusy,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("run_coding_button"),
                                ) {
                                    Text(if (automationState.isCodingBusy) "Thinking…" else "Ask Dev Assistant")
                                }
                                if (automationState.codingOutput.isNotBlank()) {
                                    Text(
                                        text = automationState.codingOutput,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // SECTION 3: Multi-Step Agent Tasks (Pro Gated via EntitlementManager)
            item {
                NexioSectionHeader(
                    title = "3. Multi-Step Agent",
                    subtitle = "Understand → Plan → Ask Permission → Execute → Verify → Report",
                )
            }

            item {
                ModuleErrorBoundary(
                    moduleName = "TaskAgentModule",
                    errorMessage = taskAgentState.moduleError,
                    onRecover = onClearTaskAgentError,
                ) {
                    NexioGlassCard(
                        accentBorder = if (agentUnlocked) {
                            nexioColors.cyanGlow.copy(alpha = 0.45f)
                        } else {
                            nexioColors.violetGlow.copy(alpha = 0.45f)
                        },
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (!agentUnlocked) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = "Pro gate",
                                        tint = nexioColors.violetGlow,
                                    )
                                    Text(
                                        text = "Premium Required",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                                Text(
                                    text = "Unlock multi-step checkpointed agent tasks with a Premium license code.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    onClick = onOpenLicenseDialog,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("agent_pro_gate_settings_btn"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = "Enter license code",
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Text("Enter code")
                                }
                            } else {
                                OutlinedTextField(
                                    value = taskGoalInput,
                                    onValueChange = { taskGoalInput = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("agent_goal_input"),
                                    label = { Text("Enter goal (e.g. Scroll down and tap Settings)") },
                                    singleLine = true,
                                )
                                Button(
                                    onClick = {
                                        onEnqueueTask(taskGoalInput)
                                        taskGoalInput = ""
                                    },
                                    enabled = taskGoalInput.isNotBlank(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("agent_enqueue_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AddTask,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.size(8.dp))
                                    Text("Queue Agent Task")
                                }
                            }
                        }
                    }
                }
            }

            if (agentUnlocked) {
                items(taskAgentState.tasks, key = { it.id }) { task ->
                    AgentTaskCard(
                        task = task,
                        onApprovePermission = { onApproveTaskPermission(task.id) },
                        onRejectPermission = { onRejectTaskPermission(task.id) },
                        onPause = { onPauseTask(task.id) },
                        onResume = { onResumeTask(task.id) },
                        onStop = { onStopTask(task.id) },
                        onRemove = { onRemoveTask(task.id) },
                    )
                }
            }

            // SECTION 4: YouTube, Instagram, WhatsApp/Telegram Modules
            item {
                NexioSectionHeader(
                    title = "4. App Connectors",
                    subtitle = "Official APIs & intents with confirmation",
                )
            }

            items(automationState.ecosystemSlots) { slot ->
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = slot.platform.label,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Icon(
                                imageVector = if (ecosystemUnlocked) Icons.Rounded.CheckCircle else Icons.Rounded.Lock,
                                contentDescription = if (ecosystemUnlocked) "Pro unlocked" else "Pro gated",
                                tint = if (ecosystemUnlocked) nexioColors.success else nexioColors.violetGlow,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = slot.capabilitySummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = slot.complianceNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        if (ecosystemUnlocked) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                EcosystemActionPreset.forPlatform(slot.platform).forEach { preset ->
                                    FilterChip(
                                        selected = slot.selectedPreset == preset,
                                        onClick = { onSelectEcosystemPreset(slot.platform, preset) },
                                        label = { Text(preset.label) },
                                        modifier = Modifier.testTag("ecosystem_preset_${preset.name.lowercase()}"),
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = slot.topicInput,
                                onValueChange = { onUpdateEcosystemTopic(slot.platform, it) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ecosystem_topic_${slot.platform.name.lowercase()}"),
                                label = {
                                    Text(
                                        when (slot.platform) {
                                            EcosystemPlatform.YOUTUBE -> "Topic, notes, @channel, or YouTube URL"
                                            EcosystemPlatform.INSTAGRAM -> "Reel / post topic or creator checklist goal"
                                            EcosystemPlatform.WHATSAPP_TELEGRAM -> "Message context or reply goal"
                                        },
                                    )
                                },
                                singleLine = true,
                            )
                            if (slot.preparedDraft.isNotBlank()) {
                                OutlinedTextField(
                                    value = slot.preparedDraft,
                                    onValueChange = { onUpdateEcosystemDraft(slot.platform, it) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ecosystem_draft_${slot.platform.name.lowercase()}"),
                                    label = { Text("Review & edit draft before opening") },
                                    maxLines = 4,
                                )
                            }
                        }

                        if (!slot.errorNote.isNullOrBlank()) {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = nexioColors.warning.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, nexioColors.warning.copy(alpha = 0.4f)),
                            ) {
                                Text(
                                    text = slot.errorNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = nexioColors.warning,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }

                        if (!slot.lastConfirmedDraft.isNullOrBlank()) {
                            Text(
                                text = slot.lastConfirmedDraft,
                                style = MaterialTheme.typography.bodySmall,
                                color = nexioColors.success,
                            )
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (ecosystemUnlocked) {
                                OutlinedButton(
                                    onClick = { onGenerateEcosystemDraft(slot.platform) },
                                    enabled = !slot.isGeneratingDraft,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("ecosystem_gen_${slot.platform.name.lowercase()}"),
                                ) {
                                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Text(if (slot.isGeneratingDraft) "Drafting…" else "Draft with NEXIO")
                                }
                                Button(
                                    onClick = { onRequestEcosystemConfirm(slot.platform) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("ecosystem_btn_${slot.platform.name.lowercase()}"),
                                ) {
                                    Text("Review & Open")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onOpenLicenseDialog,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("ecosystem_btn_${slot.platform.name.lowercase()}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = "Enter license code",
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Text("Enter code")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentTaskCard(
    task: AgentTask,
    onApprovePermission: () -> Unit,
    onRejectPermission: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onRemove: () -> Unit,
) {
    val nexioColors = LocalNexioColors.current
    val progress = task.currentStage.order.toFloat() / AgentStage.REPORT.order.toFloat()

    NexioGlassCard(
        accentBorder = when (task.status) {
            AgentTaskStatus.AWAITING_PERMISSION -> nexioColors.warning.copy(alpha = 0.65f)
            AgentTaskStatus.COMPLETED -> nexioColors.success.copy(alpha = 0.55f)
            AgentTaskStatus.FAILED -> MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
            else -> nexioColors.cyanGlow.copy(alpha = 0.45f)
        },
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .testTag("agent_task_card_${task.id}"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.goal,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Stage ${task.currentStage.order}/6: ${task.currentStage.label} · ${task.status.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = when (task.status) {
                            AgentTaskStatus.FAILED -> MaterialTheme.colorScheme.error
                            AgentTaskStatus.COMPLETED -> nexioColors.success
                            else -> MaterialTheme.colorScheme.primary
                        },
                    )
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove task",
                    )
                }
            }

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
            )

            if (task.planSteps.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    task.planSteps.forEachIndexed { idx, step ->
                        val stepOutcome = task.stepResults.firstOrNull { it.stepIndex == idx }
                        val prefix = when {
                            stepOutcome?.verified == true -> "✓ "
                            stepOutcome != null && !stepOutcome.verified -> "⚠ "
                            idx < task.executedStepsCount -> "✓ "
                            else -> ""
                        }
                        val stepColor = when {
                            stepOutcome?.verified == true || (stepOutcome == null && idx < task.executedStepsCount) ->
                                nexioColors.success
                            stepOutcome != null && !stepOutcome.verified ->
                                MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Text(
                            text = "$prefix$step",
                            style = MaterialTheme.typography.bodySmall,
                            color = stepColor,
                        )
                        if (stepOutcome != null) {
                            Text(
                                text = "   ↳ ${stepOutcome.verificationDetail}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (stepOutcome.verified) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                        }
                    }
                }
            }

            if (task.status == AgentTaskStatus.AWAITING_PERMISSION) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = nexioColors.warning.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, nexioColors.warning.copy(alpha = 0.45f)),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = "Permission prompt",
                                tint = nexioColors.warning,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = task.permissionPrompt,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onApprovePermission,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("agent_approve_button"),
                            ) {
                                Text("Approve & Execute")
                            }
                            OutlinedButton(
                                onClick = onRejectPermission,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("agent_decline_button"),
                            ) {
                                Text("Decline")
                            }
                        }
                    }
                }
            }

            if (task.checkpoints.isNotEmpty()) {
                Text(
                    text = "Checkpoints (${task.checkpoints.size}): ${task.checkpoints.last().summary}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (task.finalReport != null) {
                Text(
                    text = "Report: ${task.finalReport}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (task.status == AgentTaskStatus.FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        nexioColors.success
                    },
                )
            }

            if (task.status != AgentTaskStatus.COMPLETED &&
                task.status != AgentTaskStatus.STOPPED &&
                task.status != AgentTaskStatus.FAILED
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (task.status == AgentTaskStatus.PAUSED) {
                        OutlinedButton(
                            onClick = onResume,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("agent_resume_button"),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("Resume")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onPause,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("agent_pause_button"),
                        ) {
                            Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("Pause")
                        }
                    }
                    OutlinedButton(
                        onClick = onStop,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("agent_stop_button"),
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.size(4.dp))
                        Text("Stop")
                    }
                }
            }
        }
    }
}
