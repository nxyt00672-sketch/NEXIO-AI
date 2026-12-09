package com.example.ui.screens

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.modules.automation.AccessibilityBridge
import com.example.modules.automation.AccessibilityStatus
import com.example.modules.automation.AutomationUiState
import com.example.modules.automation.NavigationAction
import com.example.modules.automation.NexioAccessibilityService
import com.example.modules.automation.PhoneActionIntentHelper
import com.example.modules.automation.PhoneActionRequest
import com.example.modules.automation.PhoneActionType
import com.example.modules.automation.ScreenConsentStatus
import com.example.modules.automation.ScrollDirection
import com.example.modules.automation.UiActionRequest
import com.example.ui.components.NexioGlassCard
import com.example.ui.theme.LocalNexioColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceAndScreenSection(
    automationState: AutomationUiState,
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
    isScreenReadingUnlocked: Boolean = true,
    onRequestUnlockCode: () -> Unit = {},
) {
    val context = LocalContext.current
    val nexioColors = LocalNexioColors.current
    var targetLabelInput by rememberSaveable { mutableStateOf("") }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val granted = result.resultCode == Activity.RESULT_OK && result.data != null
        onMediaProjectionConsent(granted, true)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        fun syncAccessibility() {
            onRefreshAccessibility(isNexioAccessibilityEnabled(context))
        }
        syncAccessibility()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                syncAccessibility()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Explicit User Confirmation Dialog before executing ANY phone intent action
    automationState.pendingPhoneAction?.let { action ->
        AlertDialog(
            onDismissRequest = onDismissPhoneAction,
            title = { Text("Confirm Phone Action") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(action.title, style = MaterialTheme.typography.titleSmall)
                    Text(action.summary, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = action.permissionNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val intent = PhoneActionIntentHelper.buildPhoneIntent(action)
                        val outcome = PhoneActionIntentHelper.launchConfirmedIntent(
                            context = context,
                            intent = intent,
                            successMessage = "${action.title} launched cleanly.",
                        )
                        onRecordPhoneActionResult(
                            outcome.isSuccess,
                            outcome.getOrElse { it.message ?: "Unable to launch Android action." },
                        )
                    },
                    modifier = Modifier.testTag("phone_action_confirm_button"),
                ) {
                    Text("Confirm & Run")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onDismissPhoneAction,
                    modifier = Modifier.testTag("phone_action_cancel_button"),
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    // Explicit User Confirmation Dialog before ANY Accessibility click, tap, scroll, or navigation
    automationState.screenState.pendingUiAction?.let { pending ->
        AlertDialog(
            onDismissRequest = { onConfirmUiAction(false) },
            title = { Text("Confirm Screen Action") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(pending.title, style = MaterialTheme.typography.titleSmall)
                    Text(pending.description, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "Accessibility gesture requires explicit confirmation. Tap Stop / Cancel to halt.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { onConfirmUiAction(true) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("ui_action_confirm_button"),
                ) {
                    Text("Confirm & Execute")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { onConfirmUiAction(false) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("ui_action_cancel_button"),
                ) {
                    Text(
                        text = "Stop / Cancel",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Card 1: Phone Control & App Actions
        NexioGlassCard {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .testTag("phone_control_card"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhoneAndroid,
                        contentDescription = "Phone Control Actions",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column {
                        Text("Phone Control & App Actions", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Every system action prompts for confirmation before running",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            onPreparePhoneAction(
                                PhoneActionRequest(
                                    type = PhoneActionType.SET_ALARM,
                                    title = "Set 07:00 AM Alarm",
                                    summary = "Open Clock to confirm a 07:00 AM NEXIO alarm.",
                                    permissionNote = "Uses SET_ALARM permission · Never fires silently.",
                                    hour = 7,
                                    minutes = 0,
                                    label = "NEXIO Morning Alarm",
                                ),
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("phone_action_alarm_btn"),
                    ) {
                        Icon(Icons.Rounded.Alarm, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" Alarm 07:00")
                    }

                    OutlinedButton(
                        onClick = {
                            onPreparePhoneAction(
                                PhoneActionRequest(
                                    type = PhoneActionType.SET_TIMER,
                                    title = "Start 5-Min Timer",
                                    summary = "Open Clock to start a 5-minute focus timer.",
                                    permissionNote = "Uses SET_ALARM timer intent with Clock UI.",
                                    timerSeconds = 300,
                                    label = "NEXIO Focus Timer",
                                ),
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("phone_action_timer_btn"),
                    ) {
                        Icon(Icons.Rounded.Timer, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" 5m Timer")
                    }

                    OutlinedButton(
                        onClick = {
                            onPreparePhoneAction(
                                PhoneActionRequest(
                                    type = PhoneActionType.OPEN_SETTINGS,
                                    title = "Open Wi-Fi Settings",
                                    summary = "Navigate to Android Wi-Fi & network settings.",
                                    permissionNote = "Standard Android Settings Intent · No background toggle.",
                                    settingsAction = Settings.ACTION_WIFI_SETTINGS,
                                ),
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("phone_action_wifi_btn"),
                    ) {
                        Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" Wi-Fi")
                    }

                    OutlinedButton(
                        onClick = {
                            onPreparePhoneAction(
                                PhoneActionRequest(
                                    type = PhoneActionType.OPEN_SETTINGS,
                                    title = "Open Device Settings",
                                    summary = "Open Android System Settings.",
                                    permissionNote = "Standard Android Settings Intent.",
                                    settingsAction = Settings.ACTION_SETTINGS,
                                ),
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("phone_action_settings_btn"),
                    ) {
                        Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" Settings")
                    }
                }

                if (!automationState.lastPhoneActionOutcome.isNullOrBlank()) {
                    Text(
                        text = automationState.lastPhoneActionOutcome,
                        style = MaterialTheme.typography.labelMedium,
                        color = nexioColors.cyanGlow,
                    )
                }
            }
        }

        // Card 2: Accessibility Screen Assistant & On-Demand Screen Understanding (Premium Gated)
        if (!isScreenReadingUnlocked) {
            NexioGlassCard(accentBorder = nexioColors.violetGlow.copy(alpha = 0.45f)) {
                Column(
                    modifier = Modifier
                        .padding(16.dp)
                        .testTag("screen_understanding_card"),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = "Screen Reading locked",
                            tint = nexioColors.violetGlow,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Screen Reading", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Read screen context & control UI with Premium.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onRequestUnlockCode,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("screen_reading_enter_code_button"),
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
            return@Column
        }

        val screenState = automationState.screenState
        val isGranted = screenState.consentStatus == ScreenConsentStatus.CONSENT_GRANTED
        val a11yStatus = screenState.accessibilityStatus
        val a11yColor = when (a11yStatus) {
            AccessibilityStatus.ENABLED -> nexioColors.success
            AccessibilityStatus.PERMISSION_REQUIRED -> nexioColors.warning
            AccessibilityStatus.PAUSED -> MaterialTheme.colorScheme.error
        }

        NexioGlassCard(
            accentBorder = when {
                a11yStatus == AccessibilityStatus.ENABLED || isGranted -> nexioColors.success.copy(alpha = 0.5f)
                a11yStatus == AccessibilityStatus.PAUSED -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                else -> nexioColors.warning.copy(alpha = 0.45f)
            },
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .testTag("screen_understanding_card"),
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
                            imageVector = Icons.Rounded.ScreenshotMonitor,
                            contentDescription = "Screen Assistant & Understanding",
                            tint = if (a11yStatus == AccessibilityStatus.ENABLED || isGranted) {
                                nexioColors.success
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        )
                        Column {
                            Text("Screen Assistant", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Accessibility: ${a11yStatus.label} · ${screenState.consentStatus.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = a11yColor,
                                modifier = Modifier.testTag("accessibility_status_label"),
                            )
                        }
                    }
                    if (isGranted) {
                        TextButton(
                            onClick = onRevokeScreenConsent,
                            modifier = Modifier.testTag("screen_revoke_consent_button"),
                        ) {
                            Text("Revoke")
                        }
                    }
                }

                Text(
                    text = screenState.statusDetail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Accessibility Permission, Emergency Stop & MediaProjection Controls
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            val outcome = PhoneActionIntentHelper.launchConfirmedIntent(
                                context = context,
                                intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                                successMessage = "Opened Android Accessibility Settings. Enable NEXIO Screen Assistant.",
                            )
                            onRecordPhoneActionResult(
                                outcome.isSuccess,
                                outcome.getOrElse { it.message ?: "Unable to open Accessibility Settings." },
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("screen_accessibility_button"),
                    ) {
                        Icon(Icons.Rounded.AccessibilityNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            if (a11yStatus == AccessibilityStatus.PERMISSION_REQUIRED) {
                                "Enable Accessibility"
                            } else {
                                "Accessibility Settings"
                            },
                        )
                    }

                    if (a11yStatus == AccessibilityStatus.PAUSED) {
                        Button(
                            onClick = { onResumeUiActions(isNexioAccessibilityEnabled(context)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("ui_resume_button"),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("Resume")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onEmergencyStopUi,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("ui_emergency_stop_button"),
                        ) {
                            Icon(Icons.Rounded.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("Emergency Stop")
                        }
                    }

                    OutlinedButton(
                        onClick = { launchMediaProjectionRequest(context, mediaProjectionLauncher::launch, onMediaProjectionConsent) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("screen_consent_button"),
                    ) {
                        Text(if (isGranted) "Re-Verify Consent" else "Screen Consent")
                    }
                }

                // On-Demand Accessibility Screen Read (Password & OTP fields automatically redacted)
                Button(
                    onClick = onReadScreenOnDemand,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("screen_read_ondemand_button"),
                ) {
                    Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.size(8.dp))
                    Text("Read Screen On-Demand")
                }

                if (screenState.capturedScreenContext.isNotBlank()) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "On-Demand Snapshot (${screenState.redactedFieldCount} secure fields redacted)",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = screenState.capturedScreenContext,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                // Confirmation-Gated Accessibility Actions: Click/Tap, Scroll, Navigation
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = targetLabelInput,
                        onValueChange = { targetLabelInput = it },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ui_action_target_input"),
                        label = { Text("Button or UI text to tap") },
                        singleLine = true,
                    )
                    Button(
                        onClick = { onPrepareUiAction(UiActionRequest.ClickNode(targetLabelInput)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("ui_action_tap_label_button"),
                    ) {
                        Icon(Icons.Rounded.TouchApp, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.size(4.dp))
                        Text("Tap")
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ScrollDirection.entries.forEach { dir ->
                        OutlinedButton(
                            onClick = { onPrepareUiAction(UiActionRequest.Scroll(dir)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("ui_scroll_${dir.name.lowercase()}_button"),
                        ) {
                            Text(dir.label)
                        }
                    }
                    NavigationAction.entries.forEach { nav ->
                        OutlinedButton(
                            onClick = { onPrepareUiAction(UiActionRequest.Navigate(nav)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("ui_nav_${nav.name.lowercase()}_button"),
                        ) {
                            Icon(Icons.Rounded.PanTool, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text(nav.label)
                        }
                    }
                }

                if (!screenState.lastUiActionOutcome.isNullOrBlank()) {
                    Text(
                        text = screenState.lastUiActionOutcome,
                        style = MaterialTheme.typography.labelMedium,
                        color = nexioColors.cyanGlow,
                        modifier = Modifier.testTag("ui_action_outcome_label"),
                    )
                }

                OutlinedTextField(
                    value = screenState.contextPrompt,
                    onValueChange = onUpdateScreenPrompt,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("screen_context_input"),
                    label = { Text("What should NEXIO help with on this screen?") },
                    maxLines = 2,
                )

                Button(
                    onClick = onAnalyzeScreenContext,
                    enabled = !screenState.isAnalyzing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("screen_analyze_button"),
                ) {
                    Text(if (screenState.isAnalyzing) "Analyzing…" else "Analyze On-Demand")
                }

                if (!screenState.isolatedError.isNullOrBlank()) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = nexioColors.warning.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, nexioColors.warning.copy(alpha = 0.4f)),
                    ) {
                        Text(
                            text = screenState.isolatedError,
                            style = MaterialTheme.typography.bodySmall,
                            color = nexioColors.warning,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                if (screenState.lastSummary.isNotBlank()) {
                    Text(
                        text = screenState.lastSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

private fun isNexioAccessibilityEnabled(context: Context): Boolean {
    if (AccessibilityBridge.isServiceConnected()) return true
    return runCatching {
        val am = ContextCompat.getSystemService(context, AccessibilityManager::class.java) ?: return@runCatching false
        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo?.serviceInfo?.name == NexioAccessibilityService::class.java.name }
    }.getOrDefault(false)
}

private fun launchMediaProjectionRequest(
    context: Context,
    launchIntent: (Intent) -> Unit,
    onConsentOutcome: (Boolean, Boolean) -> Unit,
) {
    runCatching {
        val mgr = ContextCompat.getSystemService(context, MediaProjectionManager::class.java)
        if (mgr == null) {
            onConsentOutcome(false, false)
            return
        }
        launchIntent(mgr.createScreenCaptureIntent())
    }.onFailure {
        onConsentOutcome(false, false)
    }
}

