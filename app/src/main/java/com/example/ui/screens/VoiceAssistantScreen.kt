package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.ai.ConnectionUiState
import com.example.core.entitlement.EntitlementState
import com.example.core.entitlement.FeatureGate
import com.example.core.ui.ModuleErrorBoundary
import com.example.modules.character.CharacterExpression
import com.example.modules.character.CharacterGesture
import com.example.modules.character.CharacterState
import com.example.modules.character.CharacterViewport
import com.example.modules.character.CharacterViewportMode
import com.example.modules.voice.VoiceLanguage
import com.example.modules.voice.VoiceUiState
import com.example.ui.components.ConnectionStatusPill
import com.example.ui.components.EntitlementBadge
import com.example.ui.components.NexioGlassCard
import com.example.ui.components.NexioSectionHeader

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceAssistantScreen(
    connectionState: ConnectionUiState,
    entitlementState: EntitlementState,
    voiceState: VoiceUiState,
    characterState: CharacterState,
    onUpdateMicPermission: (Boolean) -> Unit,
    onToggleListening: () -> Unit,
    onSubmitTextVoicePrompt: (String) -> Unit,
    onSpeakReply: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    onSelectVoiceLanguage: (VoiceLanguage) -> Unit,
    onSetAutoSpeak: (Boolean) -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onClearVoiceError: () -> Unit,
    onSelectExpression: (CharacterExpression) -> Unit,
    onTriggerGesture: (CharacterGesture) -> Unit,
    onSelectViewportMode: (CharacterViewportMode) -> Unit,
    onPulseLipSync: () -> Unit,
    onClearCharacterError: () -> Unit,
    onOpenSettingsApi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var fallbackPrompt by rememberSaveable { mutableStateOf("") }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onUpdateMicPermission(granted)
        if (granted) {
            onToggleListening()
        }
    }

    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        onUpdateMicPermission(granted)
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Voice & 3D NEXIO",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = if (entitlementState.hasAccess(FeatureGate.VOICE_3D_AVATAR)) {
                                "Pro Avatar & Voice Active"
                            } else {
                                "Base Voice Active · 3D Avatar Pro Slot Ready"
                            },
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

            // 1. CharacterModule 3D Viewport Slot
            item {
                ModuleErrorBoundary(
                    moduleName = "CharacterModule",
                    errorMessage = characterState.moduleError,
                    onRecover = onClearCharacterError,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CharacterViewport(state = characterState)

                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            val modes = CharacterViewportMode.entries
                            modes.forEachIndexed { idx, mode ->
                                SegmentedButton(
                                    selected = characterState.viewportMode == mode,
                                    onClick = { onSelectViewportMode(mode) },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = idx,
                                        count = modes.size,
                                    ),
                                    modifier = Modifier.testTag("viewport_mode_${mode.name.lowercase()}"),
                                ) {
                                    Text(mode.label, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }

            // 2. VoiceModule Controls & STT / TTS
            item {
                ModuleErrorBoundary(
                    moduleName = "VoiceModule",
                    errorMessage = voiceState.moduleError,
                    onRecover = onClearVoiceError,
                ) {
                    NexioGlassCard {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = voiceState.statusNote,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.primary,
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Button(
                                    onClick = {
                                        if (!voiceState.hasMicPermission) {
                                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        } else {
                                            onToggleListening()
                                        }
                                    },
                                    colors = if (voiceState.isListening) {
                                        ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.error,
                                        )
                                    } else {
                                        ButtonDefaults.buttonColors()
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("voice_listen_toggle_button"),
                                ) {
                                    Icon(
                                        imageVector = if (voiceState.isListening) {
                                            Icons.Rounded.MicOff
                                        } else {
                                            Icons.Rounded.Mic
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.size(8.dp))
                                    Text(
                                        when {
                                            !voiceState.hasMicPermission -> "Grant Mic & Listen"
                                            voiceState.isListening -> "Stop Listening"
                                            else -> "Start Listening"
                                        },
                                    )
                                }

                                OutlinedButton(
                                    onClick = {
                                        if (voiceState.isSpeaking) {
                                            onStopSpeaking()
                                        } else {
                                            onSpeakReply(
                                                voiceState.lastReply.ifBlank {
                                                    "Hello! I am NEXIO, your assistant."
                                                },
                                            )
                                        }
                                    },
                                    modifier = Modifier.testTag("voice_tts_toggle_button"),
                                ) {
                                    Icon(
                                        imageVector = if (voiceState.isSpeaking) {
                                            Icons.Rounded.Stop
                                        } else {
                                            Icons.AutoMirrored.Rounded.VolumeUp
                                        },
                                        contentDescription = "Test speech playback",
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Text(if (voiceState.isSpeaking) "Stop TTS" else "Speak")
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                VoiceLanguage.entries.forEach { lang ->
                                    FilterChip(
                                        selected = voiceState.selectedLanguage == lang,
                                        onClick = { onSelectVoiceLanguage(lang) },
                                        label = { Text(lang.label) },
                                        modifier = Modifier.testTag("voice_lang_${lang.name.lowercase()}"),
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Auto-Speak Gemini Replies (TTS)",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Switch(
                                    checked = voiceState.autoSpeakReplies,
                                    onCheckedChange = onSetAutoSpeak,
                                    modifier = Modifier.testTag("voice_autospeak_switch"),
                                )
                            }

                            if (voiceState.partialTranscript.isNotBlank() || voiceState.lastTranscript.isNotBlank()) {
                                Text(
                                    text = "Heard: ${voiceState.partialTranscript.ifBlank { voiceState.lastTranscript }}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (voiceState.lastReply.isNotBlank()) {
                                Text(
                                    text = "NEXIO: ${voiceState.lastReply}",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }

                            // Fallback prompt input when testing on emulator without SpeechRecognizer
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = fallbackPrompt,
                                    onValueChange = { fallbackPrompt = it },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("voice_fallback_input"),
                                    label = { Text("Simulate or type voice prompt") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(
                                        onSend = {
                                            if (fallbackPrompt.isNotBlank()) {
                                                onSubmitTextVoicePrompt(fallbackPrompt)
                                                fallbackPrompt = ""
                                                focusManager.clearFocus()
                                            }
                                        },
                                    ),
                                )
                                FilledIconButton(
                                    onClick = {
                                        if (fallbackPrompt.isNotBlank()) {
                                            onSubmitTextVoicePrompt(fallbackPrompt)
                                            fallbackPrompt = ""
                                            focusManager.clearFocus()
                                        }
                                    },
                                    enabled = fallbackPrompt.isNotBlank() && !voiceState.isThinking,
                                    modifier = Modifier
                                        .size(50.dp)
                                        .testTag("voice_fallback_send"),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = "Send voice prompt",
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. "Hello NEXIO" Wake-Word Slot Placeholder
            item {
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Hearing,
                                    contentDescription = "Hello NEXIO wake word",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = "\"Hello NEXIO\" Wake Word",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                            Switch(
                                checked = voiceState.wakeWordEnabled,
                                onCheckedChange = onToggleWakeWord,
                                modifier = Modifier.testTag("wake_word_toggle_switch"),
                            )
                        }
                        Text(
                            text = voiceState.wakeWordNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 4. 3D Avatar Expression, Gesture & Lip-Sync Hooks
            item {
                NexioSectionHeader(
                    title = "3D Avatar Hooks (Expression · Gesture · Lip-Sync)",
                    subtitle = "Ready to drive a future GLB/GLTF character rig",
                )
            }

            item {
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CharacterExpression.entries.forEach { exp ->
                                FilterChip(
                                    selected = characterState.expression == exp,
                                    onClick = { onSelectExpression(exp) },
                                    label = { Text(exp.label) },
                                    modifier = Modifier.testTag("avatar_exp_${exp.name.lowercase()}"),
                                )
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CharacterGesture.entries.forEach { gesture ->
                                FilterChip(
                                    selected = characterState.gesture == gesture,
                                    onClick = { onTriggerGesture(gesture) },
                                    label = { Text(gesture.label) },
                                    modifier = Modifier.testTag("avatar_gesture_${gesture.name.lowercase()}"),
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onPulseLipSync,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("avatar_test_lipsync_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("Preview Lip-Sync Pulse")
                        }
                    }
                }
            }
        }
    }
}
