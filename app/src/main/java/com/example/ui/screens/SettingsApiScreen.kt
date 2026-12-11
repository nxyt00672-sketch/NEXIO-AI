package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.core.ai.AiError
import com.example.core.ai.CompanionMode
import com.example.core.ai.ConnectionStatus
import com.example.core.ai.ConnectionUiState
import com.example.core.architecture.NexioRolloutPlan
import com.example.core.architecture.RolloutPhase
import com.example.core.entitlement.EntitlementState
import com.example.core.entitlement.FeatureGate
import com.example.core.entitlement.ProSource
import com.example.core.permissions.NexioPermissionHelper
import com.example.core.permissions.NexioPermissionType
import com.example.core.profile.UserProfileState
import com.example.modules.chat.ChatLanguageMode
import com.example.modules.voice.LiveAudioTransport
import com.example.modules.voice.OrbUiState
import com.example.modules.voice.VoiceUiState
import com.example.ui.components.ConnectionStatusPill
import com.example.ui.components.EntitlementBadge
import com.example.ui.components.NexioGlassCard
import com.example.ui.components.NexioSectionHeader
import com.example.ui.components.PermissionItemCard
import com.example.ui.components.ProEndedRenewCard
import com.example.ui.components.rememberNexioPermissionCoordinator
import com.example.ui.theme.AccentPreset
import com.example.ui.theme.LocalNexioColors
import com.example.ui.theme.ThemeMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsApiScreen(
    connectionState: ConnectionUiState,
    entitlementState: EntitlementState,
    themeMode: ThemeMode,
    accentPreset: AccentPreset = AccentPreset.CYAN,
    orbState: OrbUiState = OrbUiState(),
    voiceState: VoiceUiState = VoiceUiState(),
    userProfileState: UserProfileState = UserProfileState(),
    chatLanguageMode: ChatLanguageMode = ChatLanguageMode.AUTO,
    companionMode: CompanionMode = CompanionMode.NORMAL,
    onSaveAndTestKey: (String) -> Unit,
    onTestConnection: () -> Unit,
    onClearKey: () -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectAccentPreset: (AccentPreset) -> Unit = {},
    onToggleOrb: (Boolean) -> Unit = {},
    onChangeOrbSize: (Float) -> Unit = {},
    onGoogleSignIn: () -> Unit = {},
    onSignOut: () -> Unit = {},
    onSyncPro: () -> Unit = {},
    onToggleDebugProPreview: (Boolean) -> Unit = {},
    onReplayIntro: () -> Unit,
    onOpenLicenseDialog: () -> Unit = {},
    onClearLicense: () -> Unit = {},
    onSaveUserProfile: (preferredName: String, ageInput: String?) -> Unit = { _, _ -> },
    onSyncMicPermission: (Boolean) -> Unit = {},
    onSyncAccessibilityPermission: (Boolean) -> Unit = {},
    onSelectChatLanguage: (ChatLanguageMode) -> Unit = {},
    onSelectCompanionMode: (CompanionMode) -> Boolean = { true },
    onSelectLiveVoice: (String) -> Unit = {},
    onSelectLiveModel: (String) -> Unit = {},
    onSetBackgroundLive: (Boolean) -> Unit = {},
    onSetIdleTimeoutMinutes: (Int) -> Unit = {},
    onDismissBatteryOptPrompt: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var apiKeyInput by rememberSaveable { mutableStateOf("") }
    var showKeyText by rememberSaveable { mutableStateOf(false) }
    var profileNameInput by rememberSaveable(userProfileState.preferredName) {
        mutableStateOf(userProfileState.preferredName)
    }
    var profileAgeInput by rememberSaveable(userProfileState.age) {
        mutableStateOf(userProfileState.age?.toString().orEmpty())
    }
    var profileSavedFeedback by remember { mutableStateOf(false) }

    val permissionCoordinator = rememberNexioPermissionCoordinator(
        onSyncMicPermission = onSyncMicPermission,
        onSyncAccessibilityPermission = onSyncAccessibilityPermission,
    )

    val isChecking = connectionState.status is ConnectionStatus.Checking

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }

            // 1. Live Connection & Diagnostics Card
            item {
                NexioGlassCard(
                    accentBorder = when (connectionState.status) {
                        is ConnectionStatus.Connected -> nexioColors.success.copy(alpha = 0.5f)
                        is ConnectionStatus.DegradedOrError -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                        else -> nexioColors.cyanGlow.copy(alpha = 0.4f)
                    },
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ConnectionStatusPill(
                                status = connectionState.status,
                                isNetworkAvailable = connectionState.isNetworkAvailable,
                            )
                            if (isChecking) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.5.dp,
                                )
                            }
                        }

                        if (isChecking) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_connection_progress"),
                            )
                        }

                        ConnectionStatusDetails(connectionState = connectionState)

                        connectionState.keyMetadata?.let { meta ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Security,
                                    contentDescription = "Hardware encrypted storage",
                                    tint = nexioColors.cyanGlow,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "${meta.maskedPreview} · ${meta.encryptionStandard}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        if (connectionState.status is ConnectionStatus.DegradedOrError &&
                            connectionState.hasKeyStored
                        ) {
                            OutlinedButton(
                                onClick = onTestConnection,
                                enabled = !isChecking,
                                modifier = Modifier.testTag("settings_retry_test_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Retry Gemini connection test",
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.size(6.dp))
                                Text("Retry Test")
                            }
                        }
                    }
                }
            }

            // 2. User Gemini API Key Vault Form
            item {
                NexioSectionHeader(
                    title = "Gemini API Key",
                    subtitle = "Encrypted on-device via Keystore · Never bundled",
                )
            }

            item {
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedTextField(
                            value = apiKeyInput,
                            onValueChange = { apiKeyInput = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("api_key_input"),
                            label = {
                                Text(
                                    if (connectionState.hasKeyStored) {
                                        "Replace Gemini API key"
                                    } else {
                                        "Paste Gemini API key"
                                    },
                                )
                            },
                            placeholder = { Text("AIzaSy...") },
                            singleLine = true,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Key,
                                    contentDescription = null,
                                )
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = { showKeyText = !showKeyText },
                                    modifier = Modifier.testTag("api_key_visibility_toggle"),
                                ) {
                                    Icon(
                                        imageVector = if (showKeyText) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = if (showKeyText) {
                                            "Hide API key"
                                        } else {
                                            "Show API key"
                                        },
                                    )
                                }
                            },
                            visualTransformation = if (showKeyText) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    focusManager.clearFocus()
                                    onSaveAndTestKey(apiKeyInput)
                                    if (apiKeyInput.trim().length >= 16) {
                                        apiKeyInput = ""
                                    }
                                },
                            ),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    onSaveAndTestKey(apiKeyInput)
                                    if (apiKeyInput.trim().length >= 16) {
                                        apiKeyInput = ""
                                    }
                                },
                                enabled = !isChecking,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("save_test_api_key_button"),
                            ) {
                                Text(if (isChecking) "Testing Key…" else "Save & Test Key")
                            }

                            OutlinedButton(
                                onClick = onTestConnection,
                                enabled = !isChecking,
                                modifier = Modifier.testTag("test_connection_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Test saved key",
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.size(6.dp))
                                Text(if (isChecking) "Testing…" else "Test")
                            }
                        }

                        if (connectionState.hasKeyStored) {
                            OutlinedButton(
                                onClick = {
                                    apiKeyInput = ""
                                    onClearKey()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("clear_api_key_button"),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.error.copy(alpha = 0.5f),
                                ),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Remove saved API key",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.size(8.dp))
                                Text(
                                    text = "Remove Key",
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }

            // 3. Model Selection & Provider Architecture
            item {
                NexioSectionHeader(
                    title = "AI Model",
                    subtitle = "Provider: ${connectionState.providerName}",
                )
            }

            item {
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            connectionState.supportedModels.forEach { model ->
                                FilterChip(
                                    selected = model.id == connectionState.selectedModelId,
                                    onClick = { onSelectModel(model.id) },
                                    label = { Text(model.displayName) },
                                    modifier = Modifier.testTag("model_chip_${model.id}"),
                                )
                            }
                        }

                        val selectedModelObj = connectionState.supportedModels
                            .firstOrNull { it.id == connectionState.selectedModelId }
                        if (selectedModelObj != null) {
                            Text(
                                text = "${selectedModelObj.id} — ${selectedModelObj.summary}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 3b. Live Voice, Persona & Background Controls
            item {
                NexioSectionHeader(
                    title = "Live Voice & Background",
                    subtitle = "Female voice, live model, language & background timer",
                )
            }

            item {
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Female Voice",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                LiveAudioTransport.FEMALE_PREBUILT_VOICES.forEach { voice ->
                                    FilterChip(
                                        selected = voiceState.selectedLiveVoiceName == voice,
                                        onClick = { onSelectLiveVoice(voice) },
                                        label = { Text(voice) },
                                        modifier = Modifier.testTag("settings_live_voice_${voice.lowercase()}"),
                                    )
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Live Native-Audio Model",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            val liveCandidates = remember(connectionState.discoveredLiveModels) {
                                (connectionState.discoveredLiveModels + LiveAudioTransport.DEFAULT_NATIVE_AUDIO_MODELS)
                                    .distinct()
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilterChip(
                                    selected = voiceState.selectedLiveModelId.isBlank(),
                                    onClick = { onSelectLiveModel("") },
                                    label = { Text("Auto (Newest)") },
                                    modifier = Modifier.testTag("settings_live_model_auto"),
                                )
                                liveCandidates.forEach { modelId ->
                                    FilterChip(
                                        selected = voiceState.selectedLiveModelId == modelId,
                                        onClick = { onSelectLiveModel(modelId) },
                                        label = { Text(modelId) },
                                        modifier = Modifier.testTag("settings_live_model_$modelId"),
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Keep Live in Background",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                )
                                Text(
                                    text = "Uses foreground notification with Mute & Stop",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = voiceState.backgroundLiveEnabled,
                                onCheckedChange = onSetBackgroundLive,
                                modifier = Modifier.testTag("settings_background_live_switch"),
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Idle Auto-Stop",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(5, 10, 20, 30).forEach { minutes ->
                                    FilterChip(
                                        selected = voiceState.idleTimeoutMinutes == minutes,
                                        onClick = { onSetIdleTimeoutMinutes(minutes) },
                                        label = { Text("$minutes min") },
                                        modifier = Modifier.testTag("settings_idle_timeout_$minutes"),
                                    )
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Reply Language",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                ChatLanguageMode.entries.forEach { lang ->
                                    FilterChip(
                                        selected = chatLanguageMode == lang,
                                        onClick = { onSelectChatLanguage(lang) },
                                        label = { Text(lang.label) },
                                        modifier = Modifier.testTag("settings_language_${lang.name.lowercase()}"),
                                    )
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Companion Mode",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            val girlfriendUnlocked = entitlementState.hasAccess(FeatureGate.GIRLFRIEND_MODE)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                CompanionMode.entries.forEach { mode ->
                                    val locked = mode.requiresPremium && !girlfriendUnlocked
                                    FilterChip(
                                        selected = !locked && companionMode == mode,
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
                                        label = { Text(if (locked) "${mode.label} · Pro" else mode.label) },
                                        modifier = Modifier.testTag("settings_mode_${mode.name.lowercase()}"),
                                    )
                                }
                            }
                        }

                        val showBatteryPrompt = !voiceState.batteryOptPromptDismissed &&
                            !NexioPermissionHelper.isIgnoringBatteryOptimizations(context)
                        if (showBatteryPrompt) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                border = BorderStroke(1.dp, nexioColors.glassBorder.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_battery_opt_card"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.BatteryChargingFull,
                                            contentDescription = "Battery settings",
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            text = "Keep Live Reliable in Background",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        )
                                    }
                                    Text(
                                        text = "Optional: allow Unrestricted battery for NEXIO in Android Settings so voice stays connected when the screen turns off.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        TextButton(
                                            onClick = onDismissBatteryOptPrompt,
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("settings_battery_opt_skip_button"),
                                        ) {
                                            Text("Skip")
                                        }
                                        Button(
                                            onClick = {
                                                NexioPermissionHelper.launchSettingsIntent(
                                                    context = context,
                                                    primaryIntent = NexioPermissionHelper.buildBatteryOptimizationSettingsIntent(),
                                                    fallbackIntent = NexioPermissionHelper.buildAppDetailsSettingsIntent(context),
                                                )
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("settings_battery_opt_button"),
                                        ) {
                                            Text("Battery Settings")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Theme Controller, 6 Accent Presets & Floating Orb
            item {
                NexioSectionHeader(
                    title = "Appearance",
                    subtitle = "Theme & accent color",
                )
            }

            item {
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            val modes = ThemeMode.entries
                            modes.forEachIndexed { index, mode ->
                                SegmentedButton(
                                    selected = themeMode == mode,
                                    onClick = { onSelectThemeMode(mode) },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = index,
                                        count = modes.size,
                                    ),
                                    modifier = Modifier.testTag("theme_mode_${mode.name.lowercase()}"),
                                ) {
                                    Text(mode.label)
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Accent color · ${accentPreset.label}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                AccentPreset.entries.forEach { preset ->
                                    val selected = preset == accentPreset
                                    Surface(
                                        onClick = { onSelectAccentPreset(preset) },
                                        shape = CircleShape,
                                        color = Color.Transparent,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("accent_preset_${preset.name.lowercase()}"),
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.fillMaxSize(),
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .clip(CircleShape)
                                                    .background(preset.swatchColor)
                                                    .border(
                                                        width = if (selected) 2.5.dp else 1.dp,
                                                        color = if (selected) {
                                                            MaterialTheme.colorScheme.onSurface
                                                        } else {
                                                            nexioColors.glassBorder
                                                        },
                                                        shape = CircleShape,
                                                    ),
                                            ) {
                                                if (selected) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Check,
                                                        contentDescription = "${preset.label} accent selected",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = onReplayIntro,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_replay_intro_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("Replay Brand Intro")
                        }
                    }
                }
            }

            // 4a. Floating Orb Settings
            item {
                NexioSectionHeader(
                    title = "Floating Orb",
                    subtitle = "Tap to talk · Double-tap opens app",
                )
            }

            item {
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.BlurOn,
                                    contentDescription = "Floating Orb",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Column {
                                    Text(
                                        text = "Floating Orb",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    )
                                    Text(
                                        text = if (orbState.orbEnabled) "On · Visible over other apps" else "Off",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Switch(
                                checked = orbState.orbEnabled,
                                onCheckedChange = onToggleOrb,
                                modifier = Modifier.testTag("settings_orb_toggle"),
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Orb size",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = "${orbState.orbSizeDp.toInt()} dp",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Slider(
                                value = orbState.orbSizeDp,
                                onValueChange = onChangeOrbSize,
                                valueRange = OrbUiState.MIN_ORB_SIZE_DP..OrbUiState.MAX_ORB_SIZE_DP,
                                modifier = Modifier.testTag("settings_orb_size_slider"),
                            )
                        }

                        if (!orbState.statusNote.isNullOrBlank()) {
                            Text(
                                text = orbState.statusNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = nexioColors.warning,
                            )
                        }

                        Text(
                            text = "Drag to move and snap to an edge. Drag to bottom X or long-press to hide.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 4b. Re-accessible Device Permissions (Microphone, Notifications, Accessibility, Overlay)
            item {
                NexioSectionHeader(
                    title = "Permissions",
                    subtitle = "${permissionCoordinator.snapshot.grantedCount}/${NexioPermissionType.entries.size} enabled · Grant or manage anytime",
                )
            }

            permissionCoordinator.feedbackNote?.let { note ->
                item {
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            items(NexioPermissionType.entries) { permissionType ->
                PermissionItemCard(
                    type = permissionType,
                    granted = permissionCoordinator.snapshot.isGranted(permissionType),
                    onAllowClick = { permissionCoordinator.request(permissionType) },
                )
            }

            // 4c. On-Device Personal Profile (Name & Age used in NEXIO system context)
            item {
                NexioSectionHeader(
                    title = "Your Profile",
                    subtitle = "Saved locally on-device · Used in NEXIO replies",
                )
            }

            item {
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedTextField(
                            value = profileNameInput,
                            onValueChange = {
                                if (it.length <= 40) {
                                    profileNameInput = it
                                    profileSavedFeedback = false
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_profile_name_input"),
                            label = { Text("Preferred Name") },
                            placeholder = { Text("e.g. Boss or Saif Raja") },
                            singleLine = true,
                            leadingIcon = {
                                Icon(imageVector = Icons.Rounded.Badge, contentDescription = null)
                            },
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Words,
                                imeAction = ImeAction.Next,
                            ),
                        )

                        OutlinedTextField(
                            value = profileAgeInput,
                            onValueChange = { raw ->
                                profileAgeInput = raw.filter { it.isDigit() }.take(3)
                                profileSavedFeedback = false
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_profile_age_input"),
                            label = { Text("Age (optional)") },
                            placeholder = { Text("e.g. 24") },
                            singleLine = true,
                            leadingIcon = {
                                Icon(imageVector = Icons.Rounded.Cake, contentDescription = null)
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (profileSavedFeedback) "Saved locally." else "Never uploaded.",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (profileSavedFeedback) nexioColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    onSaveUserProfile(profileNameInput, profileAgeInput)
                                    profileSavedFeedback = true
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("settings_save_profile_button"),
                            ) {
                                Text("Save Profile")
                            }
                        }
                    }
                }
            }

            // 5. Optional Google Sign-In + 30-Day Pro
            item {
                NexioSectionHeader(
                    title = "Pro & Account",
                    subtitle = "Sign-in optional · Free needs no account",
                )
            }

            if (entitlementState.proEndedNeedsRenew && !entitlementState.isPro) {
                item {
                    ProEndedRenewCard(onRenewClick = onOpenLicenseDialog)
                }
            }

            item {
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (entitlementState.isPro) {
                                        "Pro · ${entitlementState.remainingDays ?: 0} days left"
                                    } else {
                                        "Free Plan"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = if (entitlementState.isPro) {
                                        val exp = entitlementState.expiresDateLabel?.let { "Ends $it" }.orEmpty()
                                        val dev = if (entitlementState.linkedDevicesCount > 0) {
                                            " · ${entitlementState.linkedDevicesCount}/2 devices"
                                        } else {
                                            ""
                                        }
                                        val grace = if (entitlementState.proSource == ProSource.OFFLINE_GRACE) {
                                            " · Offline grace"
                                        } else {
                                            ""
                                        }
                                        "$exp$dev$grace".trimStart(' ', '·').ifBlank { "30-day Pro active" }
                                    } else {
                                        val rem = entitlementState.freeLiveRemainingSeconds
                                        "Live today: ${rem / 60}m ${rem % 60}s left"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (entitlementState.isPro) nexioColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("settings_license_status_subtitle"),
                                )
                            }
                            EntitlementBadge(
                                tier = entitlementState.tier,
                                remainingDays = entitlementState.remainingDays,
                                onClick = onOpenLicenseDialog,
                            )
                        }

                        // Optional Google Sign-In status & controls
                        if (entitlementState.isSignedIn) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                border = BorderStroke(1.dp, nexioColors.glassBorder.copy(alpha = 0.55f)),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AccountCircle,
                                            contentDescription = "Google account",
                                            tint = nexioColors.success,
                                        )
                                        Text(
                                            text = entitlementState.accountEmail ?: "Signed in with Google",
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(
                                            onClick = onSyncPro,
                                            enabled = !entitlementState.syncBusy,
                                            modifier = Modifier.testTag("settings_sync_pro_button"),
                                        ) {
                                            Text(if (entitlementState.syncBusy) "Syncing…" else "Sync")
                                        }
                                        TextButton(
                                            onClick = onSignOut,
                                            enabled = !entitlementState.authBusy,
                                            modifier = Modifier.testTag("settings_google_signout_button"),
                                        ) {
                                            Text("Sign out")
                                        }
                                    }
                                }
                            }
                        } else {
                            OutlinedButton(
                                onClick = onGoogleSignIn,
                                enabled = !entitlementState.authBusy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("settings_google_signin_button"),
                            ) {
                                if (entitlementState.authBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.size(8.dp))
                                    Text("Signing in…")
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.AccountCircle,
                                        contentDescription = "Sign in with Google",
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.size(8.dp))
                                    Text("Sign in with Google")
                                }
                            }
                        }

                        if (!entitlementState.activatedCodePreview.isNullOrBlank()) {
                            Text(
                                text = "Code: ${entitlementState.activatedCodePreview}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        val activeErr = entitlementState.authError ?: entitlementState.licenseError
                        if (!activeErr.isNullOrBlank()) {
                            Text(
                                text = activeErr,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }

                        FeatureGate.entries.forEach { gate ->
                            val unlocked = entitlementState.hasAccess(gate)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = if (unlocked) Icons.Rounded.CheckCircle else Icons.Rounded.Lock,
                                    contentDescription = if (unlocked) "Unlocked" else "Locked",
                                    tint = if (unlocked) nexioColors.success else nexioColors.violetGlow,
                                    modifier = Modifier.size(18.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = gate.title,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    )
                                    Text(
                                        text = gate.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        Button(
                            onClick = onOpenLicenseDialog,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("settings_enter_license_code_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Key,
                                contentDescription = "Redeem code",
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("Redeem code")
                        }

                        if (entitlementState.proSource == ProSource.OFFLINE_LICENSE) {
                            OutlinedButton(
                                onClick = onClearLicense,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 44.dp)
                                    .testTag("settings_remove_license_button"),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.error.copy(alpha = 0.5f),
                                ),
                            ) {
                                Text(
                                    text = "Clear Offline License",
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }

                        // Debug builds only: Pro Preview switch (never compiled into release APKs)
                        if (BuildConfig.DEBUG) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Pro Preview",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = "Test Pro tools locally (debug builds only)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = entitlementState.debugProPreviewEnabled,
                                    onCheckedChange = onToggleDebugProPreview,
                                    modifier = Modifier.testTag("settings_debug_pro_preview_switch"),
                                )
                            }
                        }
                    }
                }
            }

            // 6. On-Device Status Summary
            item {
                val rollout = remember(connectionState) { NexioRolloutPlan.evaluate(connectionState) }
                NexioSectionHeader(
                    title = "Performance & Privacy",
                    subtitle = rollout.budget.label,
                )
            }

            item {
                val rollout = remember(connectionState) { NexioRolloutPlan.evaluate(connectionState) }
                NexioGlassCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RolloutPhase.entries.forEach { phase ->
                            val statusText = when (phase) {
                                RolloutPhase.PHASE_1_API_AND_CHAT ->
                                    if (rollout.phase1ApiAndChatReady) "Connected" else "Needs Gemini key"
                                RolloutPhase.PHASE_2_LIVE_CONVERSATION ->
                                    if (rollout.phase2LiveConversationReady) "Ready" else "Needs Gemini key"
                                RolloutPhase.PHASE_3_OWNER_VOICE_AND_MODULES ->
                                    "Ready on-device"
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = phase.title,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                )
                                Text(
                                    text = phase.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun ConnectionStatusDetails(connectionState: ConnectionUiState) {
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val checkedLabel = connectionState.lastCheckedAtMillis?.let {
        "Last check: ${timeFormatter.format(Date(it))}"
    }

    when (val status = connectionState.status) {
        is ConnectionStatus.NotConfigured -> {
            Text(
                text = "Paste your personal Gemini API key below. Stored encrypted on-device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is ConnectionStatus.ConfiguredUnverified -> {
            Text(
                text = "Key saved locally. Tap Test to verify connection.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is ConnectionStatus.Checking -> {
            Text(
                text = "Verifying Gemini connection…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is ConnectionStatus.Connected -> {
            val modelsCount = connectionState.discoveredRemoteModels.size
            Text(
                text = "Connected to ${status.activeModel} (${status.latencyMs} ms)" +
                    if (modelsCount > 0) " · $modelsCount models available." else ".",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        is ConnectionStatus.DegradedOrError -> {
            val (categoryLabel, hint) = when (val err = status.error) {
                is AiError.MissingApiKey ->
                    "Missing / Empty Key" to "Paste your Gemini API key above. Stored key (if any) remains safe."
                is AiError.InvalidApiKey ->
                    "Invalid / Unauthorized Key" to "Check your key in Google AI Studio. Previous saved key stays safe unless cleared."
                is AiError.ClientError ->
                    (if (err.statusCode == 404) "Model Not Found" else "Model / Request Error") to
                        "NEXIO automatically falls back to Gemini 4 Hydrogen or 3.8 Flash if needed."
                is AiError.QuotaExceeded ->
                    "Quota Exceeded" to "Project quota reached in Google AI Studio. Saved key stays intact."
                is AiError.RateLimited ->
                    "Rate Limit Reached" to "Too many requests briefly. Tap Test again shortly."
                is AiError.Timeout, is AiError.NetworkUnavailable ->
                    "Network / Timeout Error" to "Check internet connectivity and tap Test to retry."
                is AiError.ServerError ->
                    "Gemini Service Busy" to "Temporary server issue. Retry cleanly in a moment."
                is AiError.ParseError ->
                    "Unexpected Response" to "Connection preserved safely."
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = categoryLabel,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.error,
                )
                Text(
                    text = "${status.error.message} $hint",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }

    if (checkedLabel != null) {
        Text(
            text = "$checkedLabel · Checks: ${connectionState.successfulChecks}/${connectionState.totalHealthChecks}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
