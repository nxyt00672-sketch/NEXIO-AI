package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ai.CompanionMode
import com.example.core.ai.ConnectionUiState
import com.example.core.entitlement.EntitlementState
import com.example.core.entitlement.FeatureGate
import com.example.core.ui.ModuleErrorBoundary
import com.example.modules.chat.ChatLanguageMode
import com.example.modules.chat.ChatMessage
import com.example.modules.chat.ChatRole
import com.example.modules.chat.ChatUiState
import com.example.modules.ownervoice.OwnerVoiceState
import com.example.ui.components.ConnectionStatusPill
import com.example.ui.components.EntitlementBadge
import com.example.ui.components.LockedFeatureChip
import com.example.ui.components.NexioGlassCard
import com.example.ui.components.NexioLogoEmblem
import com.example.ui.components.OfflineRetryBanner
import com.example.ui.components.ProEndedRenewCard
import com.example.ui.components.SyncModuleChipsRow
import com.example.ui.navigation.NexioRoutes
import com.example.ui.theme.LocalNexioColors
import com.example.ui.theme.ThemeMode

private val starterPrompts = listOf(
    "Explain quantum AI simply" to ChatLanguageMode.ENGLISH,
    "Aaj ka productive schedule banao" to ChatLanguageMode.HINGLISH,
    "मुझे सुबह के लिए 3 अच्छे विचार बताओ" to ChatLanguageMode.HINDI,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeHubScreen(
    connectionState: ConnectionUiState,
    entitlementState: EntitlementState,
    ownerVoiceState: OwnerVoiceState,
    chatState: ChatUiState,
    themeMode: ThemeMode,
    onCycleTheme: () -> Unit,
    onReplayIntro: () -> Unit,
    onRetryConnection: () -> Unit,
    onSelectLanguage: (ChatLanguageMode) -> Unit,
    onSendMessage: (String) -> Unit,
    onRetryMessage: (ChatMessage) -> Unit,
    onStopGeneration: () -> Unit,
    onClearChat: () -> Unit,
    onClearChatModuleError: () -> Unit,
    onNavigate: (String) -> Unit,
    chatAutoSpeakEnabled: Boolean = false,
    activeSpeakingMessageId: String? = null,
    onToggleChatAutoSpeak: (Boolean) -> Unit = {},
    onToggleLikeMessage: (ChatMessage) -> Unit = {},
    onSpeakChatMessage: (ChatMessage) -> Unit = {},
    onStopSpeaking: () -> Unit = {},
    onSelectCompanionMode: (CompanionMode) -> Boolean = { true },
    onConfirmToolAction: (Boolean) -> Unit = {},
    onOpenLicenseDialog: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    val focusManager = LocalFocusManager.current
    var draftPrompt by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(chatState.messages.size) {
        if (chatState.messages.isNotEmpty()) {
            listState.animateScrollToItem(chatState.messages.size - 1)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        nexioColors.gradientStart,
                        MaterialTheme.colorScheme.background,
                    ),
                ),
            ),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HomeHeaderBar(
                themeMode = themeMode,
                onCycleTheme = onCycleTheme,
                onReplayIntro = onReplayIntro,
            )

            // Status Pill + Entitlement + Quick Action Shortcuts
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ConnectionStatusPill(
                    status = connectionState.status,
                    isNetworkAvailable = connectionState.isNetworkAvailable,
                    onClick = { onNavigate(NexioRoutes.ROUTE_SETTINGS_API) },
                    modifier = Modifier.testTag("home_connection_pill"),
                )
                EntitlementBadge(
                    tier = entitlementState.tier,
                    remainingDays = entitlementState.remainingDays,
                    onClick = onOpenLicenseDialog,
                )
            }

            SyncModuleChipsRow(
                activeModelId = connectionState.selectedModelId,
                omGuardianEnabled = ownerVoiceState.guardianEnabled,
                omProfileEnrolled = ownerVoiceState.isProfileEnrolled,
                onModelClick = { onNavigate(NexioRoutes.ROUTE_SETTINGS_API) },
                onOmClick = { onNavigate(NexioRoutes.ROUTE_VOICE_ASSISTANT) },
            )

            OfflineRetryBanner(
                isNetworkAvailable = connectionState.isNetworkAvailable,
                status = connectionState.status,
                hasKeyStored = connectionState.hasKeyStored,
                onRetry = onRetryConnection,
                onOpenSettings = { onNavigate(NexioRoutes.ROUTE_SETTINGS_API) },
            )

            if (entitlementState.proEndedNeedsRenew && !entitlementState.isPro) {
                ProEndedRenewCard(onRenewClick = onOpenLicenseDialog)
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                item {
                    QuickActionShortcut(
                        label = "Voice",
                        icon = Icons.Rounded.AutoAwesome,
                        testTag = "shortcut_voice",
                        onClick = { onNavigate(NexioRoutes.ROUTE_VOICE_ASSISTANT) },
                    )
                }
                item {
                    QuickActionShortcut(
                        label = "Tasks",
                        icon = Icons.Rounded.Bolt,
                        testTag = "shortcut_tasks_agent",
                        onClick = { onNavigate(NexioRoutes.ROUTE_AUTOMATIONS) },
                    )
                }
                item {
                    QuickActionShortcut(
                        label = "Settings",
                        icon = Icons.Rounded.Settings,
                        testTag = "shortcut_settings",
                        onClick = { onNavigate(NexioRoutes.ROUTE_SETTINGS_API) },
                    )
                }
                if (chatState.messages.isNotEmpty()) {
                    item {
                        QuickActionShortcut(
                            label = "Clear",
                            icon = Icons.Rounded.DeleteSweep,
                            testTag = "shortcut_clear_chat",
                            onClick = onClearChat,
                        )
                    }
                }
            }

            // Language selector for Hindi, English, Hinglish + Natural Female Voice Read toggle
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(ChatLanguageMode.entries) { mode ->
                    FilterChip(
                        selected = chatState.languageMode == mode,
                        onClick = { onSelectLanguage(mode) },
                        label = { Text(mode.label) },
                        modifier = Modifier.testTag("chat_lang_${mode.name.lowercase()}"),
                    )
                }
                item {
                    FilterChip(
                        selected = chatAutoSpeakEnabled,
                        onClick = { onToggleChatAutoSpeak(!chatAutoSpeakEnabled) },
                        leadingIcon = {
                            Icon(
                                imageVector = if (chatAutoSpeakEnabled) {
                                    Icons.AutoMirrored.Rounded.VolumeUp
                                } else {
                                    Icons.AutoMirrored.Rounded.VolumeOff
                                },
                                contentDescription = "Toggle voice reading for chat replies",
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = { Text(if (chatAutoSpeakEnabled) "Voice: On" else "Voice: Off") },
                        modifier = Modifier.testTag("chat_voice_read_toggle"),
                    )
                }
            }

            // Mode selector: Normal vs Girlfriend (Premium, strictly SFW)
            val girlfriendUnlocked = entitlementState.hasAccess(FeatureGate.GIRLFRIEND_MODE)
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(CompanionMode.entries) { mode ->
                    val locked = mode.requiresPremium && !girlfriendUnlocked
                    FilterChip(
                        selected = !locked && chatState.companionMode == mode,
                        onClick = {
                            if (locked || !onSelectCompanionMode(mode)) {
                                onOpenLicenseDialog()
                            }
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = when {
                                    locked -> Icons.Rounded.Lock
                                    mode == CompanionMode.GIRLFRIEND -> Icons.Rounded.Favorite
                                    else -> Icons.Rounded.AutoAwesome
                                },
                                contentDescription = if (locked) "Locked feature" else mode.label,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = {
                            Text(if (locked) "${mode.label} · Enter code" else mode.label)
                        },
                        modifier = Modifier.testTag("chat_mode_${mode.name.lowercase()}"),
                    )
                }
                if (!girlfriendUnlocked) {
                    item {
                        LockedFeatureChip(
                            label = "Enter code",
                            onClick = onOpenLicenseDialog,
                            modifier = Modifier.testTag("home_enter_code_chip"),
                        )
                    }
                }
            }

            // Isolated ChatModule with Error Boundary
            ModuleErrorBoundary(
                moduleName = "ChatModule",
                errorMessage = chatState.moduleError,
                onRecover = onClearChatModuleError,
                modifier = Modifier.weight(1f),
            ) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (chatState.messages.isEmpty()) {
                        EmptyChatWelcome(
                            hasKey = connectionState.hasKeyStored,
                            onConfigureKey = { onNavigate(NexioRoutes.ROUTE_SETTINGS_API) },
                            onSelectStarter = { prompt, lang ->
                                onSelectLanguage(lang)
                                onSendMessage(prompt)
                            },
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(vertical = 4.dp),
                        ) {
                            items(chatState.messages, key = { it.id }) { msg ->
                                ChatBubble(
                                    message = msg,
                                    isSpeakingThis = activeSpeakingMessageId == msg.id,
                                    onToggleLike = { onToggleLikeMessage(msg) },
                                    onToggleSpeak = {
                                        if (activeSpeakingMessageId == msg.id) {
                                            onStopSpeaking()
                                        } else {
                                            onSpeakChatMessage(msg)
                                        }
                                    },
                                    onRetry = { onRetryMessage(msg) },
                                    onOpenSettings = { onNavigate(NexioRoutes.ROUTE_SETTINGS_API) },
                                )
                            }
                            if (chatState.isGenerating) {
                                item {
                                    Row(
                                        modifier = Modifier.padding(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                        )
                                        Text(
                                            text = "NEXIO is thinking…",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            chatState.pendingToolConfirmation?.let { pending ->
                NexioGlassCard(
                    accentBorder = nexioColors.warning.copy(alpha = 0.65f),
                    modifier = Modifier.testTag("chat_tool_confirmation_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = pending.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = pending.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { onConfirmToolAction(false) },
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("chat_tool_cancel_button"),
                            ) {
                                Text("Cancel")
                            }
                            Button(
                                onClick = { onConfirmToolAction(true) },
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("chat_tool_confirm_button"),
                            ) {
                                Text("Confirm")
                            }
                        }
                    }
                }
            }

            // Input bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = draftPrompt,
                    onValueChange = { draftPrompt = it },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_prompt_input"),
                    placeholder = {
                        Text("Message NEXIO...")
                    },
                    maxLines = 3,
                    shape = RoundedCornerShape(24.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (draftPrompt.isNotBlank() && !chatState.isGenerating) {
                                onSendMessage(draftPrompt)
                                draftPrompt = ""
                                focusManager.clearFocus()
                            }
                        },
                    ),
                )

                if (chatState.isGenerating) {
                    FilledIconButton(
                        onClick = onStopGeneration,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("chat_stop_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "Stop generating reply",
                        )
                    }
                } else {
                    FilledIconButton(
                        onClick = {
                            if (draftPrompt.isNotBlank()) {
                                onSendMessage(draftPrompt)
                                draftPrompt = ""
                                focusManager.clearFocus()
                            }
                        },
                        enabled = draftPrompt.isNotBlank(),
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("chat_send_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Send message to NEXIO",
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeHeaderBar(
    themeMode: ThemeMode,
    onCycleTheme: () -> Unit,
    onReplayIntro: () -> Unit,
) {
    val themeIcon = when (themeMode) {
        ThemeMode.SYSTEM -> Icons.Rounded.SettingsBrightness
        ThemeMode.LIGHT -> Icons.Rounded.LightMode
        ThemeMode.DARK -> Icons.Rounded.DarkMode
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NexioLogoEmblem(size = 42.dp)
            Column {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "${stringResource(R.string.assistant_name)} Assistant",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(
                onClick = onReplayIntro,
                modifier = Modifier.testTag("home_replay_intro_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayCircle,
                    contentDescription = "Replay animated brand intro",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            FilledTonalButton(
                onClick = onCycleTheme,
                modifier = Modifier.testTag("home_theme_cycle_button"),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Icon(
                    imageVector = themeIcon,
                    contentDescription = "Cycle theme mode",
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.size(4.dp))
                Text(themeMode.label, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun QuickActionShortcut(
    label: String,
    icon: ImageVector,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.testTag(testTag),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyChatWelcome(
    hasKey: Boolean,
    onConfigureKey: () -> Unit,
    onSelectStarter: (String, ChatLanguageMode) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        if (!hasKey) {
            item {
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Add Your Gemini Key",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Save your personal key in Settings to chat in Hindi, English, or Hinglish.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = onConfigureKey,
                            modifier = Modifier.testTag("home_empty_setup_key_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Key,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("Set Up Key")
                        }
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
                    Text(
                        text = "Quick Prompts",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        starterPrompts.forEachIndexed { idx, (prompt, mode) ->
                            OutlinedButton(
                                onClick = { onSelectStarter(prompt, mode) },
                                modifier = Modifier.testTag("starter_prompt_$idx"),
                            ) {
                                Text(prompt, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    message: ChatMessage,
    isSpeakingThis: Boolean,
    onToggleLike: () -> Unit,
    onToggleSpeak: () -> Unit,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val nexioColors = LocalNexioColors.current
    val isUser = message.role == ChatRole.USER
    val isAssistant = message.role == ChatRole.ASSISTANT
    val isError = message.role == ChatRole.ERROR

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 520.dp),
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 18.dp,
            ),
            color = when {
                isUser -> MaterialTheme.colorScheme.primaryContainer
                isError -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                else -> MaterialTheme.colorScheme.surface
            },
            border = when {
                isError -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))
                !isUser -> BorderStroke(1.dp, nexioColors.glassBorder.copy(alpha = 0.55f))
                else -> null
            },
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = when (message.role) {
                            ChatRole.USER -> "You"
                            ChatRole.ASSISTANT -> "NEXIO"
                            ChatRole.ERROR -> "Notice"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                    if (message.latencyMs != null) {
                        Text(
                            text = "${message.latencyMs} ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                if (isAssistant) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            onClick = onToggleLike,
                            shape = CircleShape,
                            color = if (message.isLiked) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (message.isLiked) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                } else {
                                    nexioColors.glassBorder.copy(alpha = 0.45f)
                                },
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chat_like_${message.id}"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = if (message.isLiked) {
                                        Icons.Rounded.ThumbUp
                                    } else {
                                        Icons.Outlined.ThumbUp
                                    },
                                    contentDescription = if (message.isLiked) {
                                        "Unlike reply"
                                    } else {
                                        "Like reply"
                                    },
                                    tint = if (message.isLiked) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = if (message.isLiked) "Liked" else "Like",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (message.isLiked) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (message.isLiked) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }

                        Surface(
                            onClick = onToggleSpeak,
                            shape = CircleShape,
                            color = if (isSpeakingThis) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (isSpeakingThis) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                                } else {
                                    nexioColors.glassBorder.copy(alpha = 0.45f)
                                },
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chat_speak_${message.id}"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = if (isSpeakingThis) {
                                        Icons.Rounded.Stop
                                    } else {
                                        Icons.AutoMirrored.Rounded.VolumeUp
                                    },
                                    contentDescription = if (isSpeakingThis) {
                                        "Stop listening"
                                    } else {
                                        "Listen to reply"
                                    },
                                    tint = if (isSpeakingThis) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = if (isSpeakingThis) "Stop" else "Listen",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (isSpeakingThis) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (isSpeakingThis) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }

                if (isError) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (message.retryPrompt != null) {
                            OutlinedButton(
                                onClick = onRetry,
                                modifier = Modifier.testTag("chat_retry_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Retry message",
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Retry")
                            }
                        }
                        OutlinedButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.testTag("chat_error_settings_button"),
                        ) {
                            Text("API Settings")
                        }
                    }
                }
            }
        }
    }
}
