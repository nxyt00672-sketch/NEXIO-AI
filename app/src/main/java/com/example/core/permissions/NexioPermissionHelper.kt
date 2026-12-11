package com.example.core.permissions

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.modules.automation.AccessibilityBridge
import com.example.modules.automation.NexioAccessibilityService

enum class NexioPermissionType(
    val title: String,
    val description: String,
) {
    MICROPHONE(
        title = "Microphone",
        description = "Used for live voice conversation and Om voice verification.",
    ),
    NOTIFICATIONS(
        title = "Notifications",
        description = "Shows helpful reminders and task progress alerts.",
    ),
    ACCESSIBILITY(
        title = "Accessibility (Screen Control)",
        description = "Optional on-demand screen reading, scrolling, and tap actions.",
    ),
    OVERLAY(
        title = "Display Over Other Apps",
        description = "Optional floating mini assistant overlay across apps.",
    ),
}

data class NexioPermissionSnapshot(
    val microphoneGranted: Boolean = false,
    val notificationsGranted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val overlayGranted: Boolean = false,
) {
    fun isGranted(type: NexioPermissionType): Boolean = when (type) {
        NexioPermissionType.MICROPHONE -> microphoneGranted
        NexioPermissionType.NOTIFICATIONS -> notificationsGranted
        NexioPermissionType.ACCESSIBILITY -> accessibilityEnabled
        NexioPermissionType.OVERLAY -> overlayGranted
    }

    val grantedCount: Int
        get() = listOf(
            microphoneGranted,
            notificationsGranted,
            accessibilityEnabled,
            overlayGranted,
        ).count { it }
}

object NexioPermissionHelper {

    fun captureSnapshot(context: Context): NexioPermissionSnapshot = NexioPermissionSnapshot(
        microphoneGranted = isMicrophoneGranted(context),
        notificationsGranted = isNotificationsGranted(context),
        accessibilityEnabled = isAccessibilityEnabled(context),
        overlayGranted = isOverlayGranted(context),
    )

    fun isMicrophoneGranted(context: Context): Boolean = runCatching {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun isNotificationsGranted(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }.getOrDefault(false)

    fun isAccessibilityEnabled(context: Context): Boolean {
        if (AccessibilityBridge.isServiceConnected()) return true
        return runCatching {
            val am = ContextCompat.getSystemService(context, AccessibilityManager::class.java)
                ?: return@runCatching false
            am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo?.serviceInfo?.name == NexioAccessibilityService::class.java.name }
        }.getOrDefault(false)
    }

    fun isOverlayGranted(context: Context): Boolean = runCatching {
        Settings.canDrawOverlays(context)
    }.getOrDefault(false)

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        }.getOrDefault(false)
    }

    fun buildBatteryOptimizationSettingsIntent(): Intent =
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildAccessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildOverlaySettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildNotificationSettingsIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            buildAppDetailsSettingsIntent(context)
        }

    fun buildAppDetailsSettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun launchSettingsIntent(
        context: Context,
        primaryIntent: Intent,
        fallbackIntent: Intent? = null,
    ): Boolean {
        val launchedPrimary = runCatching {
            context.startActivity(primaryIntent)
            true
        }.getOrDefault(false)
        if (launchedPrimary) return true
        if (fallbackIntent != null) {
            return runCatching {
                context.startActivity(fallbackIntent)
                true
            }.getOrDefault(false)
        }
        return false
    }
}
