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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.modules.automation.AutomationActionType
import com.example.modules.automation.AutomationPresetsUiState
import com.example.modules.automation.AutomationTemplateSubstitutor
import com.example.modules.automation.PresetTargetKind
import com.example.modules.automation.TemplateLanguageMode
import com.example.modules.automation.YouTubeAutomationUiState
import com.example.modules.automation.YouTubeContentFormat
import com.example.ui.components.NexioGlassCard
import com.example.ui.theme.LocalNexioColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomationPresetsCard(
    state: AutomationPresetsUiState,
    youTubeState: YouTubeAutomationUiState,
    onUpdateVarTopic: (String) -> Unit,
    onUpdateVarChannel: (String) -> Unit,
    onUpdateVarAudience: (String) -> Unit,
    onUpdateVarTone: (String) -> Unit,
    onApplyPresetToQueue: (String) -> Unit,
    onLoadPresetToWorkbench: (String) -> Unit,
    onCaptureFromYouTubeWorkbench: (String, TemplateLanguageMode) -> Unit,
    onStartEditingPreset: (String?) -> Unit,
    onSavePreset: (
        name: String,
        targetKind: PresetTargetKind,
        languageMode: TemplateLanguageMode,
        youtubeFormat: YouTubeContentFormat,
        topicTemplate: String,
        titleTemplate: String,
        hookTemplate: String,
        descriptionTemplate: String,
        tagsTemplate: String,
        chaptersTemplate: String,
        scriptTemplate: String,
        promptTemplate: String,
        actionType: AutomationActionType,
        defaultChannel: String,
        defaultAudience: String,
        defaultTone: String,
        editingId: String?,
    ) -> Unit,
    onDeletePreset: (String) -> Unit,
    onRestoreDefaults: () -> Unit,
) {
    val nexioColors = LocalNexioColors.current
    var showVariablesExtra by rememberSaveable { mutableStateOf(false) }
    var showForm by rememberSaveable { mutableStateOf(false) }

    var presetName by rememberSaveable { mutableStateOf("") }
    var targetKind by rememberSaveable { mutableStateOf(PresetTargetKind.YOUTUBE_PACK) }
    var languageMode by rememberSaveable { mutableStateOf(TemplateLanguageMode.ENGLISH) }
    var youtubeFormat by rememberSaveable { mutableStateOf(YouTubeContentFormat.LONG_FORM) }
    var actionType by rememberSaveable { mutableStateOf(AutomationActionType.SHARE_NOTE_DRAFT) }
    var topicTemplate by rememberSaveable { mutableStateOf("{topic}") }
    var titleTemplate by rememberSaveable { mutableStateOf("") }
    var hookTemplate by rememberSaveable { mutableStateOf("") }
    var descriptionTemplate by rememberSaveable { mutableStateOf("") }
    var tagsTemplate by rememberSaveable { mutableStateOf("") }
    var chaptersTemplate by rememberSaveable { mutableStateOf("") }
    var scriptTemplate by rememberSaveable { mutableStateOf("") }
    var promptTemplate by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(state.editingPresetId) {
        val editing = state.editingPresetId?.let { id ->
            state.presets.firstOrNull { it.id == id }
        }
        if (editing != null) {
            presetName = editing.name
            targetKind = editing.targetKind
            languageMode = editing.languageMode
            youtubeFormat = editing.youtubeFormat
            actionType = editing.actionType
            topicTemplate = editing.topicTemplate
            titleTemplate = editing.titleTemplate
            hookTemplate = editing.hookTemplate
            descriptionTemplate = editing.descriptionTemplate
            tagsTemplate = editing.tagsTemplate
            chaptersTemplate = editing.chaptersTemplate
            scriptTemplate = editing.scriptTemplate
            promptTemplate = editing.promptTemplate
            showForm = true
        }
    }

    NexioGlassCard(accentBorder = nexioColors.cyanGlow.copy(alpha = 0.4f)) {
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
                    Icon(
                        imageVector = Icons.Rounded.Bookmarks,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column {
                        Text("Reusable Presets & Variables", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Fill {topic}, {channel}, {audience}, {tone} → 1-tap queue",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                OutlinedButton(
                    onClick = {
                        if (showForm) {
                            onStartEditingPreset(null)
                            showForm = false
                        } else {
                            presetName = ""
                            topicTemplate = "{topic}"
                            titleTemplate = ""
                            hookTemplate = ""
                            descriptionTemplate = ""
                            tagsTemplate = ""
                            chaptersTemplate = ""
                            scriptTemplate = ""
                            promptTemplate = ""
                            showForm = true
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("presets_toggle_add_button"),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(4.dp))
                    Text(if (showForm) "Close" else "New Preset")
                }
            }

            // Smart Input Variables section
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = state.varTopic,
                    onValueChange = onUpdateVarTopic,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("presets_var_topic_input"),
                    label = { Text("{topic}") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = state.varChannel,
                    onValueChange = onUpdateVarChannel,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("presets_var_channel_input"),
                    label = { Text("{channel}") },
                    singleLine = true,
                )
            }

            if (showVariablesExtra) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = state.varAudience,
                        onValueChange = onUpdateVarAudience,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("presets_var_audience_input"),
                        label = { Text("{audience}") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = state.varTone,
                        onValueChange = onUpdateVarTone,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("presets_var_tone_input"),
                        label = { Text("{tone}") },
                        singleLine = true,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TextButton(
                    onClick = { showVariablesExtra = !showVariablesExtra },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("presets_toggle_extra_vars"),
                ) {
                    Text(if (showVariablesExtra) "Hide {audience} / {tone}" else "Set {audience} & {tone}")
                }
                val canCaptureYt = youTubeState.activeTopic.isNotBlank() ||
                    youTubeState.draftTitle.isNotBlank() ||
                    youTubeState.draftDescription.isNotBlank()
                if (canCaptureYt) {
                    OutlinedButton(
                        onClick = {
                            val suggested = youTubeState.draftTitle.ifBlank { youTubeState.activeTopic }.take(32)
                            onCaptureFromYouTubeWorkbench(suggested, languageMode)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("presets_save_from_yt_button"),
                    ) {
                        Text("Save Current YT Draft")
                    }
                }
            }

            if (showForm) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (state.editingPresetId != null) "Edit / Rename Preset" else "Create Reusable Preset",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        OutlinedTextField(
                            value = presetName,
                            onValueChange = { presetName = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("preset_name_input"),
                            label = { Text("Preset name") },
                            singleLine = true,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PresetTargetKind.entries.forEach { kind ->
                                FilterChip(
                                    selected = targetKind == kind,
                                    onClick = { targetKind = kind },
                                    label = { Text(kind.label) },
                                )
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TemplateLanguageMode.entries.forEach { lang ->
                                FilterChip(
                                    selected = languageMode == lang,
                                    onClick = { languageMode = lang },
                                    label = { Text(lang.label) },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = topicTemplate,
                            onValueChange = { topicTemplate = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Topic pattern (supports {topic}, {audience})") },
                            singleLine = true,
                        )

                        if (targetKind == PresetTargetKind.YOUTUBE_PACK) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                YouTubeContentFormat.entries.forEach { fmt ->
                                    FilterChip(
                                        selected = youtubeFormat == fmt,
                                        onClick = { youtubeFormat = fmt },
                                        label = { Text(fmt.label) },
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = titleTemplate,
                                onValueChange = { titleTemplate = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Title template (e.g. {topic} | {channel})") },
                                singleLine = true,
                            )
                            OutlinedTextField(
                                value = hookTemplate,
                                onValueChange = { hookTemplate = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Hook template") },
                                maxLines = 2,
                            )
                            OutlinedTextField(
                                value = descriptionTemplate,
                                onValueChange = { descriptionTemplate = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Description template") },
                                maxLines = 3,
                            )
                            OutlinedTextField(
                                value = tagsTemplate,
                                onValueChange = { tagsTemplate = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Tags template") },
                                singleLine = true,
                            )
                            OutlinedTextField(
                                value = chaptersTemplate,
                                onValueChange = { chaptersTemplate = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Chapters template") },
                                maxLines = 3,
                            )
                            OutlinedTextField(
                                value = scriptTemplate,
                                onValueChange = { scriptTemplate = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Script outline template") },
                                maxLines = 3,
                            )
                        } else {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AutomationActionType.entries.forEach { act ->
                                    FilterChip(
                                        selected = actionType == act,
                                        onClick = { actionType = act },
                                        label = { Text(act.label) },
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = promptTemplate,
                                onValueChange = { promptTemplate = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("preset_prompt_input"),
                                label = { Text("Prompt template (supports {topic}, {audience}, {tone})") },
                                maxLines = 3,
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    onSavePreset(
                                        presetName,
                                        targetKind,
                                        languageMode,
                                        youtubeFormat,
                                        topicTemplate,
                                        titleTemplate,
                                        hookTemplate,
                                        descriptionTemplate,
                                        tagsTemplate,
                                        chaptersTemplate,
                                        scriptTemplate,
                                        promptTemplate,
                                        actionType,
                                        state.varChannel,
                                        state.varAudience,
                                        state.varTone.ifBlank { "Clear & Friendly" },
                                        state.editingPresetId,
                                    )
                                    if (presetName.isNotBlank()) {
                                        showForm = false
                                    }
                                },
                                enabled = presetName.isNotBlank(),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("preset_save_button"),
                            ) {
                                Text(if (state.editingPresetId != null) "Update Preset" else "Save Preset")
                            }
                            TextButton(
                                onClick = {
                                    onStartEditingPreset(null)
                                    showForm = false
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text("Cancel")
                            }
                        }
                    }
                }
            }

            state.statusNote?.let { note ->
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = nexioColors.success,
                )
            }

            HorizontalDivider()

            if (state.presets.isEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "No saved presets yet. Create one above or restore built-in starter packs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = onRestoreDefaults,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Restore Starter Presets")
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.presets.forEach { preset ->
                        val vars = state.currentVariables()
                        val previewLine = if (preset.targetKind == PresetTargetKind.YOUTUBE_PACK) {
                            AutomationTemplateSubstitutor.substitute(
                                preset.titleTemplate.ifBlank { preset.topicTemplate },
                                vars,
                                preset,
                            )
                        } else {
                            AutomationTemplateSubstitutor.substitute(
                                preset.promptTemplate.ifBlank { preset.topicTemplate },
                                vars,
                                preset,
                            )
                        }
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            border = BorderStroke(
                                1.dp,
                                if (state.editingPresetId == preset.id) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                            ),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = preset.name,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                        )
                                        Text(
                                            text = buildString {
                                                append(preset.targetKind.label)
                                                append(" · ")
                                                append(preset.languageMode.label)
                                                if (preset.targetKind == PresetTargetKind.YOUTUBE_PACK) {
                                                    append(" · ")
                                                    append(preset.youtubeFormat.label)
                                                }
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeletePreset(preset.id) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("preset_delete_${preset.id}"),
                                    ) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete preset")
                                    }
                                }
                                if (previewLine.isNotBlank()) {
                                    Text(
                                        text = previewLine.take(140),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(
                                        onClick = { onApplyPresetToQueue(preset.id) },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("preset_queue_${preset.id}"),
                                    ) {
                                        Icon(Icons.Rounded.QueuePlayNext, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.size(4.dp))
                                        Text("Load to Queue")
                                    }
                                    if (preset.targetKind == PresetTargetKind.YOUTUBE_PACK) {
                                        TextButton(
                                            onClick = { onLoadPresetToWorkbench(preset.id) },
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("preset_load_wb_${preset.id}"),
                                        ) {
                                            Text("Fill Workbench")
                                        }
                                    }
                                    TextButton(
                                        onClick = { onStartEditingPreset(preset.id) },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("preset_edit_${preset.id}"),
                                    ) {
                                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.size(4.dp))
                                        Text("Edit")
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
