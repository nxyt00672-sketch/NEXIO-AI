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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddTask
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.ai.ConnectionUiState
import com.example.core.entitlement.EntitlementState
import com.example.core.entitlement.FeatureGate
import com.example.core.ui.ModuleErrorBoundary
import com.example.modules.automation.AutomationUiState
import com.example.modules.automation.EcosystemPlatform
import com.example.modules.automation.TranslationDirection
import com.example.modules.taskagent.AgentStage
import com.example.modules.taskagent.AgentTask
import com.example.modules.taskagent.AgentTaskStatus
import com.example.modules.taskagent.TaskAgentUiState
import com.example.ui.components.ConnectionStatusPill
import com.example.ui.components.EntitlementBadge
import com.example.ui.components.NexioGlassCard
import com.example.ui.components.NexioSectionHeader
import com.example.ui.theme.LocalNexioColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomationsTasksScreen(
    connectionState: ConnectionUiState,
    entitlementState: EntitlementState,
    automationState: AutomationUiState,
    taskAgentState: TaskAgentUiState,
    onRequestPhoneSlotConfirm: (String) -> Unit,
    onConfirmPhoneSlot: (String, Boolean) -> Unit,
    onUpdateTranslationInput: (String) -> Unit,
    onSelectTranslationDirection: (TranslationDirection) -> Unit,
    onRunTranslation: () -> Unit,
    onUpdateCodingPrompt: (String) -> Unit,
    onRunCodingAssistant: () -> Unit,
    onRequestEcosystemConfirm: (EcosystemPlatform) -> Unit,
    onConfirmEcosystem: (EcosystemPlatform, Boolean) -> Unit,
    onClearAutomationError: () -> Unit,
    onEnqueueTask: (String) -> Unit,
    onApproveTaskPermission: (String) -> Unit,
    onPauseTask: (String) -> Unit,
    onResumeTask: (String) -> Unit,
    onStopTask: (String) -> Unit,
    onRemoveTask: (String) -> Unit,
    onClearTaskAgentError: () -> Unit,
    onOpenSettingsApi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    var taskGoalInput by rememberSaveable { mutableStateOf("") }

    val agentUnlocked = entitlementState.hasAccess(FeatureGate.MULTI_STEP_AUTOMATIONS)
    val ecosystemUnlocked = entitlementState.hasAccess(FeatureGate.ECOSYSTEM_CONNECTORS)

    // Explicit Phone Control consent dialog (never bypasses Android permissions)
    automationState.pendingConfirmationSlotId?.let { slotId ->
        val slot = automationState.phoneControlSlots.firstOrNull { it.id == slotId }
        if (slot != null) {
            AlertDialog(
                onDismissRequest = { onConfirmPhoneSlot(slotId, false) },
                title = { Text("Permission & Consent Check") },
                text = {
                    Text(
                        "${slot.title} requires ${slot.requiredPermissionLabel}. " +
                            "NEXIO never bypasses Android permissions and only prepares actions after your confirmation.",
                    )
                },
                confirmButton = {
                    Button(onClick = { onConfirmPhoneSlot(slotId, true) }) {
                        Text("Acknowledge Slot")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { onConfirmPhoneSlot(slotId, false) }) {
                        Text("Cancel")
                    }
                },
            )
        }
    }

    // Explicit Ecosystem confirmation dialog
    automationState.pendingEcosystemPlatform?.let { platform ->
        AlertDialog(
            onDismissRequest = { onConfirmEcosystem(platform, false) },
            title = { Text("${platform.label} Confirmation") },
            text = {
                Text(
                    "Actions for ${platform.label} use official APIs / Android Share Intents and always require your explicit confirmation before opening or sending.",
                )
            },
            confirmButton = {
                Button(onClick = { onConfirmEcosystem(platform, true) }) {
                    Text("Confirm Draft Slot")
                }
            },
            dismissButton = {
                TextButton(onClick = { onConfirmEcosystem(platform, false) }) {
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
                            text = "Automations & Tasks",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "Modular tools, translation, coding & agent pipelines",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    EntitlementBadge(tier = entitlementState.tier)
                }
            }

            item {
                ConnectionStatusPill(
                    status = connectionState.status,
                    onClick = onOpenSettingsApi,
                )
            }

            // SECTION 1: Phone Control & Screen Understanding
            item {
                NexioSectionHeader(
                    title = "1. Phone Control & Screen Understanding",
                    subtitle = "Strict permission & confirmation boundaries (never bypassed)",
                )
            }

            item {
                ModuleErrorBoundary(
                    moduleName = "AutomationModule",
                    errorMessage = automationState.moduleError,
                    onRecover = onClearAutomationError,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        automationState.phoneControlSlots.forEach { slot ->
                            NexioGlassCard {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PhoneAndroid,
                                        contentDescription = slot.title,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(slot.title, style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            text = slot.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            text = if (slot.userConfirmedForPreview) {
                                                "Consent acknowledged for Step 2 slot"
                                            } else {
                                                slot.requiredPermissionLabel
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (slot.userConfirmedForPreview) {
                                                nexioColors.success
                                            } else {
                                                nexioColors.warning
                                            },
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { onRequestPhoneSlotConfirm(slot.id) },
                                        modifier = Modifier.testTag("phone_slot_btn_${slot.id}"),
                                    ) {
                                        Text("Review")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // SECTION 2: Live Translation & Coding Assistant
            item {
                NexioSectionHeader(
                    title = "2. Live Translation & Coding Assistant",
                    subtitle = "Direct Gemini tools powered by ConnectionManager",
                )
            }

            item {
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
                            Text("Live Multilingual Translator", style = MaterialTheme.typography.titleMedium)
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
                            label = { Text("Enter text in Hindi, English, or Hinglish") },
                            maxLines = 3,
                        )
                        Button(
                            onClick = onRunTranslation,
                            enabled = automationState.translationInput.isNotBlank() && !automationState.isTranslating,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("run_translation_button"),
                        ) {
                            Text(if (automationState.isTranslating) "Translating..." else "Translate with NEXIO")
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
            }

            item {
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
                            Text("Coding & Dev Assistant", style = MaterialTheme.typography.titleMedium)
                        }
                        OutlinedTextField(
                            value = automationState.codingPrompt,
                            onValueChange = onUpdateCodingPrompt,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("coding_prompt_input"),
                            label = { Text("Ask Kotlin, Jetpack Compose, or architecture question") },
                            maxLines = 3,
                        )
                        Button(
                            onClick = onRunCodingAssistant,
                            enabled = automationState.codingPrompt.isNotBlank() && !automationState.isCodingBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("run_coding_button"),
                        ) {
                            Text(if (automationState.isCodingBusy) "Analyzing..." else "Ask Dev Assistant")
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

            // SECTION 3: Long-Running Multi-Step Agent Tasks (Pro Gated via EntitlementManager)
            item {
                NexioSectionHeader(
                    title = "3. Multi-Step Agent Tasks",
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
                                        text = "Pro Tier Gate Active (Free Mode)",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                                Text(
                                    text = "Multi-step agent queues are gated through EntitlementManager. Enable \"Preview Pro Gate Unlock\" in Settings to test the full pipeline without billing or ads.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    onClick = onOpenSettingsApi,
                                    modifier = Modifier.testTag("agent_pro_gate_settings_btn"),
                                ) {
                                    Text("Open Settings & Entitlements")
                                }
                            } else {
                                OutlinedTextField(
                                    value = taskGoalInput,
                                    onValueChange = { taskGoalInput = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("agent_goal_input"),
                                    label = { Text("Enter multi-step goal (e.g., Plan weekly sprint)") },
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
                                        .testTag("agent_enqueue_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AddTask,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.size(8.dp))
                                    Text("Queue Multi-Step Agent Task")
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
                    title = "4. Ecosystem Modules",
                    subtitle = "YouTube, Instagram, WhatsApp & Telegram (Official APIs + User Confirmation)",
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
                        if (slot.lastConfirmedDraft != null) {
                            Text(
                                text = slot.lastConfirmedDraft,
                                style = MaterialTheme.typography.bodySmall,
                                color = nexioColors.success,
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                if (ecosystemUnlocked) {
                                    onRequestEcosystemConfirm(slot.platform)
                                } else {
                                    onOpenSettingsApi()
                                }
                            },
                            modifier = Modifier.testTag("ecosystem_btn_${slot.platform.name.lowercase()}"),
                        ) {
                            Text(
                                if (ecosystemUnlocked) {
                                    "Confirm Action Slot"
                                } else {
                                    "Pro Gated · Open Entitlements"
                                },
                            )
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
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = onRemove) {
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
                    task.planSteps.forEach { step ->
                        Text(
                            text = step,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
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
                        Button(
                            onClick = onApprovePermission,
                            modifier = Modifier.testTag("agent_approve_button"),
                        ) {
                            Text("Approve & Execute")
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
                    color = nexioColors.success,
                )
            }

            // Queue controls: Pause / Resume / Stop
            if (task.status != AgentTaskStatus.COMPLETED && task.status != AgentTaskStatus.STOPPED) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (task.status == AgentTaskStatus.PAUSED) {
                        OutlinedButton(
                            onClick = onResume,
                            modifier = Modifier.testTag("agent_resume_button"),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("Resume")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onPause,
                            modifier = Modifier.testTag("agent_pause_button"),
                        ) {
                            Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("Pause")
                        }
                    }
                    OutlinedButton(
                        onClick = onStop,
                        modifier = Modifier.testTag("agent_stop_button"),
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
