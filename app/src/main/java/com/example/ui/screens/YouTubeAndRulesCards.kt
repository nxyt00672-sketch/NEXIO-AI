package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.modules.automation.AutomationActionType
import com.example.modules.automation.AutomationRulesEngine
import com.example.modules.automation.AutomationRulesUiState
import com.example.modules.automation.AutomationRunStatus
import com.example.modules.automation.AutomationTriggerType
import com.example.modules.automation.PhoneActionIntentHelper
import com.example.modules.automation.YouTubeAutomationUiState
import com.example.modules.automation.YouTubeContentFormat
import com.example.modules.automation.YouTubeDraftParser
import com.example.modules.automation.YouTubeIdeaSuggestion
import com.example.modules.automation.YouTubeLaunchKind
import com.example.modules.automation.YouTubeQueueStatus
import com.example.ui.components.NexioGlassCard
import com.example.ui.theme.LocalNexioColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun YouTubeAutomationCard(
    state: YouTubeAutomationUiState,
    onUpdateResearchQuery: (String) -> Unit,
    onSelectFormat: (YouTubeContentFormat) -> Unit,
    onResearchIdeas: () -> Unit,
    onSelectIdea: (YouTubeIdeaSuggestion) -> Unit,
    onUpdateActiveTopic: (String) -> Unit,
    onUpdateTitle: (String) -> Unit,
    onUpdateHook: (String) -> Unit,
    onUpdateDescription: (String) -> Unit,
    onUpdateTags: (String) -> Unit,
    onUpdateChapters: (String) -> Unit,
    onUpdateScriptOutline: (String) -> Unit,
    onUpdateYouTubeTarget: (String) -> Unit,
    onDraftPackage: () -> Unit,
    onQueueIdea: (String) -> Unit,
    onSaveWorkbenchToQueue: () -> Unit,
    onUpdateEditingQueueItem: () -> Unit = {},
    onCancelWorkbenchEdit: () -> Unit = {},
    onRunBatchQueue: () -> Unit,
    onPauseBatchQueue: () -> Unit = {},
    onResumeBatchQueue: () -> Unit = {},
    onStopBatchQueue: () -> Unit,
    onDraftOrRetryQueueItem: (String) -> Unit = {},
    onMoveQueueItemUp: (String) -> Unit = {},
    onMoveQueueItemDown: (String) -> Unit = {},
    onLoadQueueItem: (String) -> Unit,
    onRemoveQueueItem: (String) -> Unit,
    onClipboardCopy: (String) -> Unit = {},
    onRequestLaunch: (YouTubeLaunchKind, String?) -> Unit,
    onConfirmLaunch: (Boolean, String?, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val nexioColors = LocalNexioColors.current
    var showFullDraftFields by rememberSaveable { mutableStateOf(false) }

    state.pendingLaunch?.let { pending ->
        AlertDialog(
            onDismissRequest = { onConfirmLaunch(false, null, false) },
            title = { Text("Confirm ${pending.kind.label}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = pending.summary,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = pending.previewBody,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Opens official YouTube / Android Share Intent only after your confirmation.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val intent = YouTubeDraftParser.buildYouTubeIntent(pending)
                        val res = PhoneActionIntentHelper.launchConfirmedIntent(
                            context = context,
                            intent = intent,
                            successMessage = "Opened ${pending.kind.label} safely.",
                        )
                        onConfirmLaunch(
                            true,
                            res.getOrElse { it.message ?: "Unable to open compatible app." },
                            res.isSuccess,
                        )
                    },
                    modifier = Modifier.testTag("yt_confirm_launch_button"),
                ) {
                    Text("Confirm & Open")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { onConfirmLaunch(false, null, false) },
                    modifier = Modifier.testTag("yt_cancel_launch_button"),
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    NexioGlassCard(accentBorder = nexioColors.cyanGlow.copy(alpha = 0.45f)) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.VideoLibrary, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column {
                    Text("YouTube Automation Studio", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Research → Draft Title/Hook/Tags/Chapters → Local Queue → Confirmed Open",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Format selector
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                YouTubeContentFormat.entries.forEach { fmt ->
                    FilterChip(
                        selected = state.selectedFormat == fmt,
                        onClick = { onSelectFormat(fmt) },
                        label = { Text(fmt.label) },
                        modifier = Modifier.testTag("yt_format_${fmt.name.lowercase()}"),
                    )
                }
            }

            // Step 1: Topic / Keyword Research
            OutlinedTextField(
                value = state.researchQuery,
                onValueChange = onUpdateResearchQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("yt_research_input"),
                label = { Text("1. Topic / niche for keyword research") },
                singleLine = true,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onResearchIdeas,
                    enabled = !state.isResearching,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("yt_research_button"),
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(if (state.isResearching) "Researching…" else "Ideas & Keywords")
                }
                OutlinedButton(
                    onClick = { onQueueIdea(state.researchQuery.ifBlank { state.activeTopic }) },
                    enabled = (state.researchQuery.isNotBlank() || state.activeTopic.isNotBlank()),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("yt_queue_idea_button"),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(4.dp))
                    Text("Queue")
                }
            }

            if (state.ideaSuggestions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Tap an idea to load:", style = MaterialTheme.typography.labelSmall)
                    state.ideaSuggestions.forEach { idea ->
                        Surface(
                            onClick = { onSelectIdea(idea) },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                                Text(idea.title, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium))
                                if (idea.keywordFocus.isNotBlank() || idea.angle.isNotBlank()) {
                                    Text(
                                        text = listOf(idea.keywordFocus, idea.angle).filter { it.isNotBlank() }.joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (state.researchedKeywords.isNotEmpty()) {
                Text(
                    text = "Keywords: ${state.researchedKeywords.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            HorizontalDivider()

            // Step 2: Content Package Workbench
            OutlinedTextField(
                value = state.activeTopic,
                onValueChange = onUpdateActiveTopic,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("yt_topic_input"),
                label = { Text("2. Active video topic") },
                singleLine = true,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onDraftPackage,
                    enabled = !state.isDraftingPackage,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("yt_draft_package_button"),
                ) {
                    Text(if (state.isDraftingPackage) "Drafting…" else "Draft Title, Hook & Chapters")
                }
                if (state.editingQueueItemId != null) {
                    Button(
                        onClick = onUpdateEditingQueueItem,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("yt_update_queue_item_button"),
                    ) {
                        Text("Update Item")
                    }
                } else {
                    OutlinedButton(
                        onClick = onSaveWorkbenchToQueue,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("yt_save_queue_button"),
                    ) {
                        Text("Save")
                    }
                }
            }

            if (state.editingQueueItemId != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Editing queued item in workbench",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = onSaveWorkbenchToQueue,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text("Save as New")
                        }
                        TextButton(
                            onClick = onCancelWorkbenchEdit,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("yt_cancel_edit_button"),
                        ) {
                            Text("Cancel")
                        }
                    }
                }
            }

            if (state.draftTitle.isNotBlank() || state.draftDescription.isNotBlank() || showFullDraftFields) {
                OutlinedTextField(
                    value = state.draftTitle,
                    onValueChange = onUpdateTitle,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Title") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = state.draftHook,
                    onValueChange = onUpdateHook,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Opening Hook") },
                    maxLines = 2,
                )
                OutlinedTextField(
                    value = state.draftDescription,
                    onValueChange = onUpdateDescription,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Description") },
                    maxLines = 3,
                )
                OutlinedTextField(
                    value = state.draftTags,
                    onValueChange = onUpdateTags,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Tags") },
                    maxLines = 2,
                )
                OutlinedTextField(
                    value = state.draftChapters,
                    onValueChange = onUpdateChapters,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Chapters") },
                    maxLines = 4,
                )
                OutlinedTextField(
                    value = state.draftScriptOutline,
                    onValueChange = onUpdateScriptOutline,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Script Outline") },
                    maxLines = 4,
                )
                OutlinedTextField(
                    value = state.youtubeTargetInput,
                    onValueChange = onUpdateYouTubeTarget,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Optional @channel or YouTube URL") },
                    singleLine = true,
                )
            } else {
                TextButton(
                    onClick = { showFullDraftFields = true },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Show manual Title / Hook / Chapters fields")
                }
            }

            // Confirmed Launch Actions & One-Tap Copy
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        val pkg = state.buildWorkbenchSharePackage()
                        if (pkg.isNotBlank()) {
                            clipboard.setText(AnnotatedString(pkg))
                            onClipboardCopy("YouTube draft package")
                        }
                    },
                    enabled = state.draftTitle.isNotBlank() ||
                        state.draftDescription.isNotBlank() ||
                        state.activeTopic.isNotBlank(),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("yt_copy_workbench_button"),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(4.dp))
                    Text("Copy Draft")
                }
                OutlinedButton(
                    onClick = { onRequestLaunch(YouTubeLaunchKind.OPEN_SEARCH, null) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("yt_open_search_button"),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(4.dp))
                    Text("Search YT")
                }
                OutlinedButton(
                    onClick = { onRequestLaunch(YouTubeLaunchKind.OPEN_STUDIO_OR_CHANNEL, null) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("yt_open_studio_button"),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(4.dp))
                    Text("Studio / Channel")
                }
                OutlinedButton(
                    onClick = { onRequestLaunch(YouTubeLaunchKind.SHARE_PACKAGE, null) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("yt_share_package_button"),
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(4.dp))
                    Text("Share Draft")
                }
            }

            HorizontalDivider()

            // Step 3: Local Batch Content Queue
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "3. Local Batch Queue (${state.queueItems.size})",
                    style = MaterialTheme.typography.titleSmall,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when {
                        state.isBatchRunning -> {
                            OutlinedButton(
                                onClick = onPauseBatchQueue,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("yt_pause_batch_button"),
                            ) {
                                Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Pause")
                            }
                            OutlinedButton(
                                onClick = onStopBatchQueue,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("yt_stop_batch_button"),
                            ) {
                                Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Stop")
                            }
                        }
                        state.isBatchPaused -> {
                            Button(
                                onClick = onResumeBatchQueue,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("yt_resume_batch_button"),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Resume (${state.pendingBatchIds.size})")
                            }
                            OutlinedButton(
                                onClick = onStopBatchQueue,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("yt_stop_batch_button"),
                            ) {
                                Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Stop")
                            }
                        }
                        else -> {
                            Button(
                                onClick = onRunBatchQueue,
                                enabled = state.queueItems.any {
                                    it.status == YouTubeQueueStatus.IDEA || it.status == YouTubeQueueStatus.FAILED
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("yt_run_batch_button"),
                            ) {
                                Icon(Icons.Rounded.QueuePlayNext, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Run Batch")
                            }
                        }
                    }
                }
            }

            if (state.isBatchRunning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                state.batchProgressText?.let { progress ->
                    Text(progress, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            } else if (state.isBatchPaused) {
                state.batchProgressText?.let { progress ->
                    Text(progress, style = MaterialTheme.typography.labelSmall, color = nexioColors.warning)
                }
            }

            state.lastOutcomeNote?.let { note ->
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = nexioColors.success,
                )
            }

            if (state.queueItems.isEmpty()) {
                Text(
                    text = "Queue video ideas above to batch-generate titles, hooks, descriptions, tags & chapters locally.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.queueItems.forEachIndexed { index, item ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            border = BorderStroke(
                                1.dp,
                                if (state.editingQueueItemId == item.id) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                            ),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${index + 1}. ${item.title.ifBlank { item.topic }}",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                        )
                                        Text(
                                            text = "${item.format.label} · ${item.status.label}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = when (item.status) {
                                                YouTubeQueueStatus.FAILED -> MaterialTheme.colorScheme.error
                                                YouTubeQueueStatus.READY, YouTubeQueueStatus.OPENED -> nexioColors.success
                                                else -> MaterialTheme.colorScheme.primary
                                            },
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = { onMoveQueueItemUp(item.id) },
                                            enabled = index > 0 && !state.isBatchRunning,
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("yt_move_up_${item.id}"),
                                        ) {
                                            Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move queued item up")
                                        }
                                        IconButton(
                                            onClick = { onMoveQueueItemDown(item.id) },
                                            enabled = index < state.queueItems.lastIndex && !state.isBatchRunning,
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("yt_move_down_${item.id}"),
                                        ) {
                                            Icon(Icons.Rounded.ArrowDownward, contentDescription = "Move queued item down")
                                        }
                                        IconButton(
                                            onClick = { onRemoveQueueItem(item.id) },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove queued item")
                                        }
                                    }
                                }
                                item.errorNote?.let { err ->
                                    Text(err, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(
                                        onClick = { onDraftOrRetryQueueItem(item.id) },
                                        enabled = !state.isBatchRunning && item.status != YouTubeQueueStatus.DRAFTING,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("yt_run_item_${item.id}"),
                                    ) {
                                        Icon(
                                            imageVector = if (item.status == YouTubeQueueStatus.FAILED) {
                                                Icons.Rounded.Refresh
                                            } else {
                                                Icons.Rounded.PlayArrow
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.size(4.dp))
                                        Text(if (item.status == YouTubeQueueStatus.FAILED) "Retry" else "Draft")
                                    }
                                    TextButton(
                                        onClick = { onLoadQueueItem(item.id) },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("yt_edit_item_${item.id}"),
                                    ) {
                                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.size(4.dp))
                                        Text("Edit")
                                    }
                                    TextButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(item.formattedSharePackage()))
                                            onClipboardCopy("\"${item.title.ifBlank { item.topic }}\"")
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("yt_copy_item_${item.id}"),
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.size(4.dp))
                                        Text("Copy")
                                    }
                                    TextButton(
                                        onClick = { onRequestLaunch(YouTubeLaunchKind.OPEN_SEARCH, item.id) },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    ) {
                                        Text("Open YT")
                                    }
                                    TextButton(
                                        onClick = { onRequestLaunch(YouTubeLaunchKind.SHARE_PACKAGE, item.id) },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    ) {
                                        Text("Share")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomationRulesCard(
    state: AutomationRulesUiState,
    onToggleRule: (String) -> Unit,
    onRunRule: (String) -> Unit,
    onRetryRule: (String) -> Unit = onRunRule,
    onMoveRuleUp: (String) -> Unit = {},
    onMoveRuleDown: (String) -> Unit = {},
    onUpdateRuleOutput: (String, String) -> Unit = { _, _ -> },
    onRequestRuleActionConfirmation: (String) -> Unit = {},
    onClipboardCopy: (String) -> Unit = {},
    onDeleteRule: (String) -> Unit,
    onCreateRule: (String, AutomationTriggerType, String, AutomationActionType, String, String) -> Unit,
    onRunEnabledQueue: () -> Unit,
    onPauseActiveRun: () -> Unit = {},
    onResumeQueue: () -> Unit = {},
    onStopActiveRun: () -> Unit,
    onConfirmRuleAction: (Boolean, String?, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val nexioColors = LocalNexioColors.current

    var showCreateForm by rememberSaveable { mutableStateOf(false) }
    var ruleName by rememberSaveable { mutableStateOf("") }
    var rulePrompt by rememberSaveable { mutableStateOf("") }
    var ruleTarget by rememberSaveable { mutableStateOf("") }
    var ruleSchedule by rememberSaveable { mutableStateOf("") }
    var selectedTrigger by rememberSaveable { mutableStateOf(AutomationTriggerType.MANUAL_ONE_TAP) }
    var selectedAction by rememberSaveable { mutableStateOf(AutomationActionType.SHARE_NOTE_DRAFT) }
    var editingOutputRuleId by rememberSaveable { mutableStateOf<String?>(null) }
    var editedOutputText by rememberSaveable { mutableStateOf("") }

    state.pendingConfirmation?.let { pending ->
        AlertDialog(
            onDismissRequest = { onConfirmRuleAction(false, null, false) },
            title = { Text("Confirm Workflow Action") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pending.ruleName, style = MaterialTheme.typography.titleSmall)
                    Text(pending.intentSummary, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(pending.draftedOutput, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val intent = AutomationRulesEngine.buildRuleIntent(pending)
                        val res = PhoneActionIntentHelper.launchConfirmedIntent(
                            context = context,
                            intent = intent,
                            successMessage = "Executed ${pending.ruleName} via official Android Intent.",
                        )
                        onConfirmRuleAction(
                            true,
                            res.getOrElse { it.message ?: "Compatible app unavailable." },
                            res.isSuccess,
                        )
                    },
                    modifier = Modifier.testTag("rule_confirm_launch_button"),
                ) {
                    Text("Confirm & Execute")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { onConfirmRuleAction(false, null, false) },
                    modifier = Modifier.testTag("rule_cancel_launch_button"),
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    NexioGlassCard(accentBorder = nexioColors.violetGlow.copy(alpha = 0.45f)) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text("Automation Rules & Queue", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Trigger → Gemini Draft → Confirmed Action",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                OutlinedButton(
                    onClick = { showCreateForm = !showCreateForm },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rules_toggle_add_button"),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(4.dp))
                    Text(if (showCreateForm) "Close" else "New Rule")
                }
            }

            if (showCreateForm) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = ruleName,
                            onValueChange = { ruleName = it },
                            modifier = Modifier.fillMaxWidth().testTag("rule_name_input"),
                            label = { Text("Rule name") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = rulePrompt,
                            onValueChange = { rulePrompt = it },
                            modifier = Modifier.fillMaxWidth().testTag("rule_prompt_input"),
                            label = { Text("Gemini prompt or YouTube topic") },
                            maxLines = 2,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AutomationTriggerType.entries.forEach { trigger ->
                                FilterChip(
                                    selected = selectedTrigger == trigger,
                                    onClick = { selectedTrigger = trigger },
                                    label = { Text(trigger.label) },
                                )
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AutomationActionType.entries.forEach { action ->
                                FilterChip(
                                    selected = selectedAction == action,
                                    onClick = { selectedAction = action },
                                    label = { Text(action.label) },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = ruleTarget,
                            onValueChange = { ruleTarget = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Target (YouTube query, URL, or HH:mm alarm)") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = ruleSchedule,
                            onValueChange = { ruleSchedule = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Schedule label (optional, e.g. Daily 09:00)") },
                            singleLine = true,
                        )
                        Button(
                            onClick = {
                                onCreateRule(ruleName, selectedTrigger, rulePrompt, selectedAction, ruleTarget, ruleSchedule)
                                if (ruleName.isNotBlank() && rulePrompt.isNotBlank()) {
                                    ruleName = ""
                                    rulePrompt = ""
                                    ruleTarget = ""
                                    ruleSchedule = ""
                                    showCreateForm = false
                                }
                            },
                            enabled = ruleName.isNotBlank() && rulePrompt.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("rule_save_button"),
                        ) {
                            Text("Save Automation Rule")
                        }
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    state.isQueueRunning -> {
                        OutlinedButton(
                            onClick = onPauseActiveRun,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("rules_pause_queue_button"),
                        ) {
                            Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Pause Queue")
                        }
                        OutlinedButton(
                            onClick = onStopActiveRun,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("rules_stop_queue_button"),
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Stop")
                        }
                    }
                    state.isQueuePaused -> {
                        Button(
                            onClick = onResumeQueue,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("rules_resume_queue_button"),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Resume (${state.pendingQueueRuleIds.size})")
                        }
                        OutlinedButton(
                            onClick = onStopActiveRun,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("rules_stop_queue_button"),
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Stop")
                        }
                    }
                    else -> {
                        Button(
                            onClick = onRunEnabledQueue,
                            enabled = state.rules.any { it.isEnabled },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("rules_run_queue_button"),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Run Enabled Workflows")
                        }
                    }
                }
            }

            if (state.isQueueRunning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            state.queueStatusNote?.let { note ->
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.isQueuePaused) nexioColors.warning else MaterialTheme.colorScheme.primary,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.rules.forEachIndexed { index, rule ->
                    val isEditingThisOutput = editingOutputRuleId == rule.id
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        border = BorderStroke(
                            1.dp,
                            when (rule.lastRunStatus) {
                                AutomationRunStatus.FAILED -> MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                                AutomationRunStatus.COMPLETED -> nexioColors.success.copy(alpha = 0.5f)
                                AutomationRunStatus.PAUSED -> nexioColors.warning.copy(alpha = 0.5f)
                                else -> MaterialTheme.colorScheme.outlineVariant
                            },
                        ),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${index + 1}. ${rule.name}",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    )
                                    Text(
                                        text = "${rule.triggerType.label} (${rule.scheduleLabel}) → ${rule.actionType.label}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { onMoveRuleUp(rule.id) },
                                        enabled = index > 0 && !state.isQueueRunning,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("rule_move_up_${rule.id}"),
                                    ) {
                                        Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move rule up")
                                    }
                                    IconButton(
                                        onClick = { onMoveRuleDown(rule.id) },
                                        enabled = index < state.rules.lastIndex && !state.isQueueRunning,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("rule_move_down_${rule.id}"),
                                    ) {
                                        Icon(Icons.Rounded.ArrowDownward, contentDescription = "Move rule down")
                                    }
                                    Switch(
                                        checked = rule.isEnabled,
                                        onCheckedChange = { onToggleRule(rule.id) },
                                    )
                                }
                            }

                            Text(
                                text = "Status: ${rule.lastRunStatus.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = when (rule.lastRunStatus) {
                                    AutomationRunStatus.FAILED -> MaterialTheme.colorScheme.error
                                    AutomationRunStatus.COMPLETED -> nexioColors.success
                                    AutomationRunStatus.PAUSED -> nexioColors.warning
                                    else -> MaterialTheme.colorScheme.primary
                                },
                            )

                            if (isEditingThisOutput) {
                                OutlinedTextField(
                                    value = editedOutputText,
                                    onValueChange = { editedOutputText = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("rule_edit_output_field_${rule.id}"),
                                    label = { Text("Edit generated draft") },
                                    maxLines = 5,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            onUpdateRuleOutput(rule.id, editedOutputText)
                                            editingOutputRuleId = null
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("rule_save_output_${rule.id}"),
                                    ) {
                                        Text("Save Draft")
                                    }
                                    TextButton(
                                        onClick = { editingOutputRuleId = null },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    ) {
                                        Text("Cancel")
                                    }
                                }
                            } else if (rule.lastOutput.isNotBlank()) {
                                Text(
                                    text = rule.lastOutput.take(260),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }

                            rule.lastError?.let { err ->
                                Text(err, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }

                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                val needsRetry = rule.lastRunStatus == AutomationRunStatus.FAILED ||
                                    rule.lastRunStatus == AutomationRunStatus.CANCELLED ||
                                    rule.lastRunStatus == AutomationRunStatus.PAUSED
                                OutlinedButton(
                                    onClick = {
                                        if (needsRetry) onRetryRule(rule.id) else onRunRule(rule.id)
                                    },
                                    enabled = !state.isQueueRunning,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("rule_run_${rule.id}"),
                                ) {
                                    Icon(
                                        imageVector = if (needsRetry) Icons.Rounded.Refresh else Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.size(4.dp))
                                    Text(if (needsRetry) "Retry" else "Run")
                                }
                                if (rule.lastOutput.isNotBlank()) {
                                    TextButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(rule.lastOutput))
                                            onClipboardCopy("\"${rule.name}\" draft")
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("rule_copy_${rule.id}"),
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.size(4.dp))
                                        Text("Copy")
                                    }
                                    TextButton(
                                        onClick = {
                                            editingOutputRuleId = rule.id
                                            editedOutputText = rule.lastOutput
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("rule_edit_output_${rule.id}"),
                                    ) {
                                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.size(4.dp))
                                        Text("Edit")
                                    }
                                    TextButton(
                                        onClick = { onRequestRuleActionConfirmation(rule.id) },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("rule_launch_output_${rule.id}"),
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.size(4.dp))
                                        Text("Share/Open")
                                    }
                                }
                                IconButton(
                                    onClick = { onDeleteRule(rule.id) },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete automation rule")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
