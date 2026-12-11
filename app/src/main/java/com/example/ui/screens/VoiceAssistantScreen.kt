package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.core.ai.AiTurnRole
import com.example.core.ai.CompanionMode
import com.example.core.ai.ConnectionUiState
import com.example.core.entitlement.EntitlementState
import com.example.core.entitlement.FeatureGate
import com.example.core.ui.ModuleErrorBoundary
import com.example.modules.character.CharacterState
import com.example.modules.ownervoice.OwnerEnrollmentStatus
import com.example.modules.ownervoice.OwnerGateDecision
import com.example.modules.ownervoice.OwnerVoiceState
import com.example.modules.voice.LiveSessionPhase
import com.example.modules.voice.NoiseFilterMode
import com.example.modules.voice.OrbUiState
import com.example.modules.voice.VoiceLanguage
import com.example.modules.voice.VoiceUiState
import com.example.ui.components.ConnectionStatusPill
import com.example.ui.components.EntitlementBadge
import com.example.ui.components.LockedFeatureChip
import com.example.ui.components.NexioGlassCard
import com.example.ui.components.OfflineRetryBanner
import com.example.ui.components.OrbView
import com.example.ui.components.ProEndedRenewCard
import com.example.ui.theme.LocalNexioColors
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceAssistantScreen(
    connectionState: ConnectionUiState,
    entitlementState: EntitlementState,
    voiceState: VoiceUiState,
    ownerVoiceState: OwnerVoiceState,
    orbState: OrbUiState = OrbUiState(),
    characterState: CharacterState = CharacterState(),
    onClearCharacterError: () -> Unit = {},
    onUpdateMicPermission: (Boolean) -> Unit,
    onStartLiveSession: () -> Unit,
    onStopLiveSession: () -> Unit,
    onInterruptAssistant: () -> Unit,
    onSetContinuousTurn: (Boolean) -> Unit,
    onClearLiveHistory: () -> Unit,
    onToggleListening: () -> Unit,
    onSubmitTextVoicePrompt: (String) -> Unit,
    onSpeakReply: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    onSelectVoiceLanguage: (VoiceLanguage) -> Unit,
    onSetAutoSpeak: (Boolean) -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onClearVoiceError: () -> Unit,
    onToggleOmGuardian: (Boolean) -> Unit,
    onSetOmThreshold: (Float) -> Unit,
    onEnrollOmVoice: () -> Unit,
    onVerifyOmVoice: () -> Unit,
    onResetOmVoice: () -> Unit,
    onClearOmError: () -> Unit,
    onToggleOrb: (Boolean) -> Unit = {},
    onRetryConnection: () -> Unit,
    onOpenSettingsApi: () -> Unit,
    onSetAudioFilterEnabled: (Boolean) -> Unit = {},
    onSelectNoiseFilterMode: (NoiseFilterMode) -> Unit = {},
    onClearAudioFilterError: () -> Unit = {},
    onSelectCompanionMode: (CompanionMode) -> Boolean = { true },
    onSetSystemAudioCaptureEnabled: (Boolean) -> Boolean = { false },
    onSystemAudioConsentResult: (Int, Intent?) -> Unit = { _, _ -> },
    onToggleMute: () -> Unit = {},
    onStartScreenLook: () -> Unit = {},
    onStopScreenLook: () -> Unit = {},
    onConfirmToolAction: (Boolean) -> Unit = {},
    onOpenLicenseDialog: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val nexioColors = LocalNexioColors.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var fallbackPrompt by rememberSaveable { mutableStateOf("") }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onUpdateMicPermission(granted)
        if (granted) {
            onStartLiveSession()
        }
    }

    val systemAudioProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        onSystemAudioConsentResult(result.resultCode, result.data)
    }

    val omMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onUpdateMicPermission(granted)
        if (granted) {
            onEnrollOmVoice()
        }
    }

    val omVerifyMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onUpdateMicPermission(granted)
        if (granted) {
            onVerifyOmVoice()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        fun syncMicPermission() {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
            onUpdateMicPermission(granted)
        }
        syncMicPermission()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                syncMicPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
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
                            text = "Voice & Live",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = if (entitlementState.isPro) {
                                "Premium · ${entitlementState.remainingDays ?: 0}d left"
                            } else {
                                "Free Live: ${formatLiveSeconds(entitlementState.freeLiveRemainingSeconds)} left today"
                            },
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
                    OfflineRetryBanner(
                        isNetworkAvailable = connectionState.isNetworkAvailable,
                        status = connectionState.status,
                        hasKeyStored = connectionState.hasKeyStored,
                        onRetry = onRetryConnection,
                        onOpenSettings = onOpenSettingsApi,
                    )
                }
            }

            if (entitlementState.proEndedNeedsRenew && !entitlementState.isPro) {
                item {
                    ProEndedRenewCard(onRenewClick = onOpenLicenseDialog)
                }
            }

            // 1. Live Voice Orb Stage & Floating Orb Toggle
            item {
                ModuleErrorBoundary(
                    moduleName = "CharacterModule",
                    errorMessage = characterState.moduleError,
                    onRecover = onClearCharacterError,
                ) {
                    NexioGlassCard(
                        accentBorder = when (voiceState.sessionPhase) {
                            LiveSessionPhase.LISTENING, LiveSessionPhase.SPEAKING -> nexioColors.cyanGlow.copy(alpha = 0.55f)
                            LiveSessionPhase.THINKING -> nexioColors.violetGlow.copy(alpha = 0.55f)
                            else -> null
                        },
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OrbView(
                                phase = voiceState.sessionPhase,
                                inputAmplitude = voiceState.inputAmplitude,
                                outputAmplitude = voiceState.outputAmplitude,
                                size = 128.dp,
                                modifier = Modifier.testTag("voice_orb_stage"),
                            )

                            Text(
                                text = when (voiceState.sessionPhase) {
                                    LiveSessionPhase.CONNECTING -> "Connecting…"
                                    LiveSessionPhase.LISTENING -> "Listening…"
                                    LiveSessionPhase.THINKING -> "Thinking…"
                                    LiveSessionPhase.SPEAKING -> "Speaking…"
                                    LiveSessionPhase.RECONNECTING -> "Reconnecting…"
                                    LiveSessionPhase.ERROR -> "Voice paused"
                                    LiveSessionPhase.IDLE -> "NEXIO Orb"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Warm natural voice · Interrupt anytime · ~30 fps battery safe",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f),
                                border = BorderStroke(1.dp, nexioColors.glassBorder.copy(alpha = 0.55f)),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Floating Orb",
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                        Text(
                                            text = orbState.statusNote ?: if (orbState.orbEnabled) {
                                                "Active on screen · Tap orb to talk"
                                            } else {
                                                "Show NEXIO Orb over other apps"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Switch(
                                        checked = orbState.orbEnabled,
                                        onCheckedChange = onToggleOrb,
                                        modifier = Modifier.testTag("voice_floating_orb_switch"),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Live Conversation Session & VoiceModule Controls
            item {
                ModuleErrorBoundary(
                    moduleName = "VoiceModule",
                    errorMessage = voiceState.moduleError,
                    onRecover = onClearVoiceError,
                ) {
                    NexioGlassCard(
                        accentBorder = when (voiceState.sessionPhase) {
                            LiveSessionPhase.LISTENING, LiveSessionPhase.SPEAKING -> nexioColors.cyanGlow.copy(alpha = 0.55f)
                            LiveSessionPhase.RECONNECTING -> nexioColors.warning.copy(alpha = 0.6f)
                            LiveSessionPhase.ERROR -> MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                            else -> null
                        },
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Live Conversation",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                LivePhaseChip(
                                    phase = voiceState.sessionPhase,
                                    reconnectAttempt = voiceState.reconnectAttempt,
                                    maxReconnectAttempts = voiceState.maxReconnectAttempts,
                                )
                            }

                            Text(
                                text = voiceState.statusNote,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = if (voiceState.sessionPhase == LiveSessionPhase.ERROR) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                            )

                            // Free daily quota or Premium Live badge + Start Live / Stop primary controls
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (entitlementState.isPro) {
                                    Text(
                                        text = buildString {
                                            append("Unlimited Live")
                                            if (voiceState.firstAudioLatencyMs != null) {
                                                append(" · ${voiceState.firstAudioLatencyMs} ms")
                                            }
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = nexioColors.success,
                                    )
                                } else {
                                    Text(
                                        text = "Free quota: ${formatLiveSeconds(entitlementState.freeLiveRemainingSeconds)} left",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (entitlementState.hasFreeLiveQuotaRemaining) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.error
                                        },
                                    )
                                    LockedFeatureChip(
                                        label = "Enter code",
                                        onClick = onOpenLicenseDialog,
                                        modifier = Modifier.testTag("live_quota_enter_code_chip"),
                                    )
                                }
                            }

                            // Companion Mode: Normal vs Girlfriend (Premium, SFW)
                            val girlfriendUnlocked = entitlementState.hasAccess(FeatureGate.GIRLFRIEND_MODE)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                CompanionMode.entries.forEach { mode ->
                                    val locked = mode.requiresPremium && !girlfriendUnlocked
                                    FilterChip(
                                        selected = !locked && voiceState.companionMode == mode,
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
                                        label = { Text(if (locked) "${mode.label} · Enter code" else mode.label) },
                                        modifier = Modifier.testTag("live_mode_${mode.name.lowercase()}"),
                                    )
                                }
                            }

                            // Primary Start Live / Stop toggle + Interrupt button
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (voiceState.liveSessionActive) {
                                    Button(
                                        onClick = onStopLiveSession,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.error,
                                        ),
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("live_session_stop_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Stop,
                                            contentDescription = "Stop live conversation",
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.size(6.dp))
                                        Text("Stop")
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            if (!voiceState.hasMicPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            } else {
                                                onStartLiveSession()
                                            }
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("live_session_start_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PlayArrow,
                                            contentDescription = "Start live conversation",
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.size(6.dp))
                                        Text(
                                            if (voiceState.sessionPhase == LiveSessionPhase.ERROR) {
                                                "Reconnect Live"
                                            } else {
                                                "Start Live"
                                            },
                                        )
                                    }
                                }

                                val canInterrupt = voiceState.isThinking ||
                                    voiceState.isSpeaking ||
                                    voiceState.sessionPhase == LiveSessionPhase.CONNECTING ||
                                    voiceState.sessionPhase == LiveSessionPhase.RECONNECTING
                                FilledTonalButton(
                                    onClick = onInterruptAssistant,
                                    enabled = canInterrupt,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("live_session_interrupt_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PanTool,
                                        contentDescription = "Interrupt NEXIO",
                                        modifier = Modifier.size(17.dp),
                                    )
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Text("Interrupt")
                                }

                                if (voiceState.liveSessionActive) {
                                    FilledTonalButton(
                                        onClick = onToggleMute,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("voice_mute_button"),
                                    ) {
                                        Icon(
                                            imageVector = if (voiceState.isMuted) {
                                                Icons.Rounded.MicOff
                                            } else {
                                                Icons.Rounded.Mic
                                            },
                                            contentDescription = if (voiceState.isMuted) {
                                                "Unmute microphone"
                                            } else {
                                                "Mute microphone"
                                            },
                                            modifier = Modifier.size(17.dp),
                                        )
                                        Spacer(modifier = Modifier.size(6.dp))
                                        Text(if (voiceState.isMuted) "Unmute" else "Mute")
                                    }

                                    val screenLookUnlocked = entitlementState.hasAccess(FeatureGate.SCREEN_READING)
                                    if (!screenLookUnlocked) {
                                        LockedFeatureChip(
                                            label = "Screen Look · Pro",
                                            onClick = onOpenLicenseDialog,
                                            modifier = Modifier.testTag("voice_screen_look_button"),
                                        )
                                    } else {
                                        FilledTonalButton(
                                            onClick = {
                                                if (voiceState.screenLookActive) {
                                                    onStopScreenLook()
                                                } else {
                                                    onStartScreenLook()
                                                }
                                            },
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("voice_screen_look_button"),
                                        ) {
                                            Icon(
                                                imageVector = if (voiceState.screenLookActive) {
                                                    Icons.Rounded.VisibilityOff
                                                } else {
                                                    Icons.Rounded.Visibility
                                                },
                                                contentDescription = if (voiceState.screenLookActive) {
                                                    "Stop Screen Look"
                                                } else {
                                                    "Start Screen Look"
                                                },
                                                modifier = Modifier.size(17.dp),
                                            )
                                            Spacer(modifier = Modifier.size(6.dp))
                                            Text(if (voiceState.screenLookActive) "Stop Look" else "Screen Look")
                                        }
                                    }
                                }
                            }

                            voiceState.screenLookThermalNote?.let { thermalNote ->
                                Text(
                                    text = thermalNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = nexioColors.warning,
                                )
                            }

                            voiceState.pendingToolConfirmation?.let { pending ->
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                    border = BorderStroke(1.dp, nexioColors.warning.copy(alpha = 0.6f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("voice_tool_confirmation_card"),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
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
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("voice_tool_cancel_button"),
                                            ) {
                                                Text("Cancel")
                                            }
                                            Button(
                                                onClick = { onConfirmToolAction(true) },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("voice_tool_confirm_button"),
                                            ) {
                                                Text("Confirm")
                                            }
                                        }
                                    }
                                }
                            }

                            // Video / System-Audio Listening (Premium)
                            val systemAudioUnlocked = entitlementState.hasAccess(FeatureGate.VIDEO_SYSTEM_AUDIO)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = if (systemAudioUnlocked) Icons.Rounded.MusicNote else Icons.Rounded.Lock,
                                        contentDescription = "Video and system audio listening",
                                        tint = if (systemAudioUnlocked) MaterialTheme.colorScheme.primary else nexioColors.violetGlow,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Column {
                                        Text(
                                            text = "Video / System-Audio Listening",
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Text(
                                            text = if (systemAudioUnlocked) {
                                                "Listen to device playback together in Live mode"
                                            } else {
                                                "Premium feature"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (systemAudioUnlocked) {
                                    Switch(
                                        checked = voiceState.systemAudioCaptureEnabled,
                                        onCheckedChange = { enable ->
                                            if (enable && !voiceState.systemAudioConsentGranted) {
                                                val mgr = ContextCompat.getSystemService(
                                                    context,
                                                    MediaProjectionManager::class.java,
                                                )
                                                if (mgr != null) {
                                                    systemAudioProjectionLauncher.launch(mgr.createScreenCaptureIntent())
                                                } else {
                                                    onSetSystemAudioCaptureEnabled(false)
                                                }
                                            } else {
                                                onSetSystemAudioCaptureEnabled(enable)
                                            }
                                        },
                                        modifier = Modifier.testTag("live_system_audio_switch"),
                                    )
                                } else {
                                    LockedFeatureChip(
                                        label = "Enter code",
                                        onClick = onOpenLicenseDialog,
                                        modifier = Modifier.testTag("live_system_audio_unlock_button"),
                                    )
                                }
                            }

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
                                            !voiceState.hasMicPermission -> "Grant Mic"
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
                                                    "Hello! I am NEXIO."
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
                                    Text(if (voiceState.isSpeaking) "Stop" else "Speak")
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
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Natural Female Voice",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = voiceState.selectedVoiceName?.let { "Active voice: $it" }
                                            ?: "Warm conversational tone (${voiceState.selectedLanguage.label})",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = voiceState.autoSpeakReplies,
                                    onCheckedChange = onSetAutoSpeak,
                                    modifier = Modifier.testTag("voice_autospeak_switch"),
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Continuous Turn",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = "Listen again after each reply",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = voiceState.continuousTurnMode,
                                    onCheckedChange = onSetContinuousTurn,
                                    modifier = Modifier.testTag("live_continuous_turn_switch"),
                                )
                            }

                            // Millisecond Real-Time Audio Clarity Filter
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val filter = voiceState.audioFilter
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "10 ms Audio Clarity Filter",
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        val telemetry = if (filter.framesProcessed > 0L) {
                                            "${filter.backendLabel} · ${"%.2f".format(filter.lastProcessTimeMs)} ms"
                                        } else {
                                            "${filter.backendLabel} · Low-latency noise reduction"
                                        }
                                        Text(
                                            text = telemetry,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Switch(
                                        checked = filter.enabled,
                                        onCheckedChange = onSetAudioFilterEnabled,
                                        modifier = Modifier.testTag("audio_filter_toggle_switch"),
                                    )
                                }

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    NoiseFilterMode.entries.forEach { mode ->
                                        FilterChip(
                                            selected = filter.mode == mode,
                                            onClick = { onSelectNoiseFilterMode(mode) },
                                            label = { Text(mode.label) },
                                            modifier = Modifier.testTag("audio_filter_mode_${mode.name.lowercase()}"),
                                        )
                                    }
                                }

                                if (filter.errorNote != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = filter.errorNote,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = nexioColors.warning,
                                            modifier = Modifier.weight(1f),
                                        )
                                        TextButton(onClick = onClearAudioFilterError) {
                                            Text("Dismiss")
                                        }
                                    }
                                }
                            }

                            if (voiceState.partialTranscript.isNotBlank()) {
                                Text(
                                    text = "Hearing: ${voiceState.partialTranscript}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }

                            if (voiceState.liveTurns.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "Recent Live Turns",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        TextButton(
                                            onClick = onClearLiveHistory,
                                            modifier = Modifier.testTag("live_clear_history_button"),
                                        ) {
                                            Text("Clear")
                                        }
                                    }
                                    voiceState.liveTurns.takeLast(4).forEach { turn ->
                                        val prefix = if (turn.role == AiTurnRole.USER) "You" else "NEXIO"
                                        Text(
                                            text = "$prefix: ${turn.text}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (turn.role == AiTurnRole.MODEL) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }
                                }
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

            // 3. "Om" Owner Voice Guardian (Phase 3A)
            item {
                ModuleErrorBoundary(
                    moduleName = "Om Guardian",
                    errorMessage = ownerVoiceState.moduleError,
                    onRecover = onClearOmError,
                ) {
                    val accent = when {
                        ownerVoiceState.lastDecision == OwnerGateDecision.DROP_FLUSH -> nexioColors.warning
                        ownerVoiceState.guardianEnabled -> nexioColors.success
                        else -> null
                    }
                    NexioGlassCard(accentBorder = accent?.copy(alpha = 0.55f)) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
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
                                        imageVector = Icons.Rounded.Shield,
                                        contentDescription = "Om Owner Voice Guardian",
                                        tint = if (ownerVoiceState.guardianEnabled) {
                                            nexioColors.success
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                    )
                                    Column {
                                        Text(
                                            text = "Om · Owner Voice Guardian",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        Text(
                                            text = "${ownerVoiceState.enrollmentStatus.label} · ~${ownerVoiceState.estimatedModelFootprintMb} MB on-device",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Switch(
                                    checked = ownerVoiceState.guardianEnabled,
                                    onCheckedChange = onToggleOmGuardian,
                                    modifier = Modifier.testTag("om_guardian_toggle_switch"),
                                )
                            }

                            Text(
                                text = ownerVoiceState.statusNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (ownerVoiceState.lastDecision == OwnerGateDecision.DROP_FLUSH) {
                                    nexioColors.warning
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )

                            if (ownerVoiceState.lastMatchScore != null) {
                                val score = ownerVoiceState.lastMatchScore
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = "Owner Match: ${(score * 100).toInt()}%",
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                        Text(
                                            text = ownerVoiceState.lastDecision.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (ownerVoiceState.lastDecision == OwnerGateDecision.PASS) {
                                                nexioColors.success
                                            } else {
                                                nexioColors.warning
                                            },
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { score.coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val presets = listOf(
                                    Triple("Relaxed 70%", 0.70f, "om_threshold_relaxed"),
                                    Triple("Balanced 78%", 0.78f, "om_threshold_balanced"),
                                    Triple("Strict 86%", 0.86f, "om_threshold_strict"),
                                )
                                presets.forEach { (label, value, tag) ->
                                    FilterChip(
                                        selected = abs(ownerVoiceState.matchThreshold - value) < 0.02f,
                                        onClick = { onSetOmThreshold(value) },
                                        label = { Text(label) },
                                        modifier = Modifier.testTag(tag),
                                    )
                                }
                            }

                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val sampling = ownerVoiceState.enrollmentStatus == OwnerEnrollmentStatus.ENROLLING
                                Button(
                                    onClick = {
                                        if (!voiceState.hasMicPermission) {
                                            omMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        } else {
                                            onEnrollOmVoice()
                                        }
                                    },
                                    enabled = !sampling && !ownerVoiceState.isVerifyingMic,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("om_enroll_button"),
                                ) {
                                    Text(
                                        when {
                                            sampling -> "Sampling…"
                                            !voiceState.hasMicPermission -> "Grant Mic & Enroll"
                                            ownerVoiceState.isProfileEnrolled -> "Re-Enroll"
                                            else -> "Enroll Voice"
                                        },
                                    )
                                }

                                OutlinedButton(
                                    onClick = {
                                        if (!voiceState.hasMicPermission) {
                                            omVerifyMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        } else {
                                            onVerifyOmVoice()
                                        }
                                    },
                                    enabled = ownerVoiceState.isProfileEnrolled &&
                                        !ownerVoiceState.isVerifyingMic &&
                                        !sampling,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("om_verify_button"),
                                ) {
                                    Text(if (ownerVoiceState.isVerifyingMic) "Checking…" else "Verify Gate")
                                }

                                if (ownerVoiceState.isProfileEnrolled) {
                                    TextButton(
                                        onClick = onResetOmVoice,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("om_reset_button"),
                                    ) {
                                        Text("Reset")
                                    }
                                }
                            }

                            Text(
                                text = ownerVoiceState.distanceLimitationNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 4. "Hello NEXIO" Wake-Word Slot Placeholder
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

        }
    }
}

@Composable
private fun LivePhaseChip(
    phase: LiveSessionPhase,
    reconnectAttempt: Int,
    maxReconnectAttempts: Int,
) {
    val nexioColors = LocalNexioColors.current
    val (label, accent) = when (phase) {
        LiveSessionPhase.IDLE -> "Idle" to MaterialTheme.colorScheme.onSurfaceVariant
        LiveSessionPhase.CONNECTING -> "Connecting…" to nexioColors.cobaltGlow
        LiveSessionPhase.LISTENING -> "Listening" to nexioColors.cyanGlow
        LiveSessionPhase.THINKING -> "Thinking…" to nexioColors.violetGlow
        LiveSessionPhase.SPEAKING -> "Speaking" to nexioColors.success
        LiveSessionPhase.RECONNECTING ->
            "Reconnecting ($reconnectAttempt/$maxReconnectAttempts)" to nexioColors.warning
        LiveSessionPhase.ERROR -> "Error" to MaterialTheme.colorScheme.error
    }

    Surface(
        modifier = Modifier.testTag("live_session_phase_badge"),
        shape = CircleShape,
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = accent,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

private fun formatLiveSeconds(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    val mins = safe / 60
    val secs = safe % 60
    return if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
}
