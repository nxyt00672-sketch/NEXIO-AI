package com.example.ui.components

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.core.permissions.NexioPermissionHelper
import com.example.core.permissions.NexioPermissionSnapshot
import com.example.core.permissions.NexioPermissionType
import com.example.ui.theme.LocalNexioColors

@Stable
class NexioPermissionCoordinator(
    initialSnapshot: NexioPermissionSnapshot,
    private val onRefresh: () -> NexioPermissionSnapshot,
    private val onLaunchPermission: (NexioPermissionType) -> Unit,
) {
    var snapshot by mutableStateOf(initialSnapshot)
        internal set

    var feedbackNote by mutableStateOf<String?>(null)
        internal set

    fun refresh() {
        snapshot = onRefresh()
    }

    fun request(type: NexioPermissionType) {
        onLaunchPermission(type)
    }

    fun clearFeedback() {
        feedbackNote = null
    }
}

@Composable
fun rememberNexioPermissionCoordinator(
    onSyncMicPermission: (Boolean) -> Unit = {},
    onSyncAccessibilityPermission: (Boolean) -> Unit = {},
): NexioPermissionCoordinator {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    lateinit var coordinator: NexioPermissionCoordinator

    fun captureAndSync(): NexioPermissionSnapshot {
        val snap = NexioPermissionHelper.captureSnapshot(context)
        onSyncMicPermission(snap.microphoneGranted)
        onSyncAccessibilityPermission(snap.accessibilityEnabled)
        return snap
    }

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        coordinator.refresh()
        coordinator.feedbackNote = if (granted) {
            "Microphone permission allowed."
        } else {
            "Microphone skipped. Allow anytime in Settings."
        }
    }

    val notificationsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        coordinator.refresh()
        coordinator.feedbackNote = if (granted) {
            "Notification permission allowed."
        } else {
            "Notifications skipped. Allow anytime in Settings."
        }
    }

    coordinator = remember(context) {
        NexioPermissionCoordinator(
            initialSnapshot = captureAndSync(),
            onRefresh = { captureAndSync() },
            onLaunchPermission = { type ->
                when (type) {
                    NexioPermissionType.MICROPHONE -> {
                        if (NexioPermissionHelper.isMicrophoneGranted(context)) {
                            coordinator.refresh()
                        } else {
                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                    NexioPermissionType.NOTIFICATIONS -> {
                        if (NexioPermissionHelper.isNotificationsGranted(context)) {
                            coordinator.refresh()
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            val opened = NexioPermissionHelper.launchSettingsIntent(
                                context = context,
                                primaryIntent = NexioPermissionHelper.buildNotificationSettingsIntent(context),
                                fallbackIntent = NexioPermissionHelper.buildAppDetailsSettingsIntent(context),
                            )
                            if (!opened) {
                                coordinator.feedbackNote = "Unable to open notification settings on this device."
                            }
                        }
                    }
                    NexioPermissionType.ACCESSIBILITY -> {
                        val opened = NexioPermissionHelper.launchSettingsIntent(
                            context = context,
                            primaryIntent = NexioPermissionHelper.buildAccessibilitySettingsIntent(),
                            fallbackIntent = NexioPermissionHelper.buildAppDetailsSettingsIntent(context),
                        )
                        coordinator.feedbackNote = if (opened) {
                            "Enable NEXIO Screen Assistant in Accessibility, then return."
                        } else {
                            "Unable to open Accessibility Settings on this device."
                        }
                    }
                    NexioPermissionType.OVERLAY -> {
                        val opened = NexioPermissionHelper.launchSettingsIntent(
                            context = context,
                            primaryIntent = NexioPermissionHelper.buildOverlaySettingsIntent(context),
                            fallbackIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                        coordinator.feedbackNote = if (opened) {
                            "Allow Display Over Other Apps for NEXIO AI, then return."
                        } else {
                            "Overlay settings unavailable on this device."
                        }
                    }
                }
            },
        )
    }

    DisposableEffect(lifecycleOwner, context) {
        coordinator.refresh()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                coordinator.refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    return coordinator
}

@Composable
fun PermissionItemCard(
    type: NexioPermissionType,
    granted: Boolean,
    onAllowClick: () -> Unit,
    modifier: Modifier = Modifier,
    usePrimaryButton: Boolean = false,
) {
    val nexioColors = LocalNexioColors.current
    val icon: ImageVector = when (type) {
        NexioPermissionType.MICROPHONE -> Icons.Rounded.Mic
        NexioPermissionType.NOTIFICATIONS -> Icons.Rounded.NotificationsActive
        NexioPermissionType.ACCESSIBILITY -> Icons.Rounded.AccessibilityNew
        NexioPermissionType.OVERLAY -> Icons.Rounded.Layers
    }

    NexioGlassCard(
        modifier = modifier,
        accentBorder = if (granted) nexioColors.success.copy(alpha = 0.45f) else null,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = if (granted) {
                    nexioColors.success.copy(alpha = 0.14f)
                } else {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = type.title,
                    tint = if (granted) nexioColors.success else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(9.dp),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = type.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = type.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (granted) {
                Surface(
                    shape = CircleShape,
                    color = nexioColors.success.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, nexioColors.success.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("permission_granted_${type.name.lowercase()}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "${type.title} allowed",
                            tint = nexioColors.success,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Allowed",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = nexioColors.success,
                        )
                    }
                }
            } else if (usePrimaryButton) {
                Button(
                    onClick = onAllowClick,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("permission_allow_${type.name.lowercase()}"),
                ) {
                    Text("Allow")
                }
            } else {
                FilledTonalButton(
                    onClick = onAllowClick,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("permission_allow_${type.name.lowercase()}"),
                ) {
                    Text("Allow")
                }
            }
        }
    }
}
