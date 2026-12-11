package com.example.modules.automation

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import com.example.core.ai.CompanionMode
import com.example.core.ai.SafeContentGuard
import java.net.URLEncoder
import java.util.UUID

data class PendingToolConfirmation(
    val id: String = UUID.randomUUID().toString(),
    val callId: String,
    val toolName: String,
    val args: Map<String, Any?>,
    val title: String,
    val description: String,
    val fromLiveSession: Boolean = false,
)

data class PhoneToolExecutionResult(
    val success: Boolean,
    val message: String,
    val requiresConfirmation: PendingToolConfirmation? = null,
    val screenLookToggleRequest: Boolean? = null,
)

/**
 * Abstraction for Accessibility / OS intent actions so [NexioPhoneToolExecutor]
 * works identically on real Android devices and deterministic JVM unit tests.
 */
interface PhoneToolPlatformAdapter {
    fun isEmergencyStopped(): Boolean
    fun isAccessibilityConnected(): Boolean
    fun readScreenSummary(): Result<String>
    suspend fun executeAccessibilityAction(request: UiActionRequest): Pair<Boolean, String>
    fun openAppByName(name: String): Result<String>
    fun searchInApp(app: String, query: String): Result<String>
    fun setTimer(seconds: Int, label: String): Result<String>
    fun setAlarm(hour: Int, minute: Int, label: String): Result<String>
}

class AndroidPhoneToolPlatformAdapter(
    private val context: Context,
) : PhoneToolPlatformAdapter {
    private val appContext = context.applicationContext

    override fun isEmergencyStopped(): Boolean = AccessibilityBridge.isPaused()

    override fun isAccessibilityConnected(): Boolean = AccessibilityBridge.isServiceConnected()

    override fun readScreenSummary(): Result<String> =
        AccessibilityBridge.captureOnDemandSnapshot().map { snap ->
            snap.summaryText.ifBlank { "Screen is active (${snap.packageName}) with no readable text elements." }
        }

    override suspend fun executeAccessibilityAction(request: UiActionRequest): Pair<Boolean, String> =
        AccessibilityBridge.executeApprovedActionSuspend(request)

    override fun openAppByName(name: String): Result<String> {
        val raw = name.trim()
        if (raw.isEmpty()) return Result.failure(IllegalArgumentException("Tell me which app to open."))
        val lower = raw.lowercase()

        // Direct system settings shortcut
        if (lower == "settings" || lower == "device settings" || lower == "phone settings") {
            val intent = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PhoneActionIntentHelper.launchConfirmedIntent(appContext, intent, "Opened Settings.")
        }

        val pm = appContext.packageManager
        val matchedPackage = resolvePackageForAppName(lower)
        if (matchedPackage != null) {
            val launch = pm.getLaunchIntentForPackage(matchedPackage)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launch != null) {
                return PhoneActionIntentHelper.launchConfirmedIntent(appContext, launch, "Opened $raw.")
            }
        }

        // Fallback lookup against declared LAUNCHER activities (via <queries> MAIN/LAUNCHER)
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val candidates = runCatching { pm.queryIntentActivities(launcherIntent, 0) }.getOrDefault(emptyList())
        val exact = candidates.firstOrNull {
            it.loadLabel(pm).toString().equals(raw, ignoreCase = true)
        }
        val partial = exact ?: candidates.firstOrNull {
            it.loadLabel(pm).toString().contains(raw, ignoreCase = true)
        }
        if (partial != null) {
            val pkg = partial.activityInfo.packageName
            val launch = pm.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launch != null) {
                val appLabel = partial.loadLabel(pm).toString()
                return PhoneActionIntentHelper.launchConfirmedIntent(appContext, launch, "Opened $appLabel.")
            }
        }

        return Result.failure(IllegalStateException("I couldn't find $raw installed on this phone."))
    }

    override fun searchInApp(app: String, query: String): Result<String> {
        val cleanApp = app.trim().ifBlank { "youtube" }.lowercase()
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            return openAppByName(app)
        }
        val encoded = URLEncoder.encode(cleanQuery, "UTF-8")

        return when {
            cleanApp.contains("youtube") -> {
                val ytPkg = "com.google.android.youtube"
                val appIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded")).apply {
                    `package` = ytPkg
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (appIntent.resolveActivity(appContext.packageManager) != null) {
                    PhoneActionIntentHelper.launchConfirmedIntent(appContext, appIntent, "Searching \"$cleanQuery\" on YouTube.")
                } else {
                    val webIntent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.youtube.com/results?search_query=$encoded"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    PhoneActionIntentHelper.launchConfirmedIntent(appContext, webIntent, "Searching \"$cleanQuery\" on YouTube.")
                }
            }
            cleanApp.contains("map") -> {
                val mapIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("geo:0,0?q=$encoded"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                PhoneActionIntentHelper.launchConfirmedIntent(appContext, mapIntent, "Searching \"$cleanQuery\" in Maps.")
            }
            cleanApp.contains("play") -> {
                val playIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("market://search?q=$encoded&c=apps"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                PhoneActionIntentHelper.launchConfirmedIntent(appContext, playIntent, "Searching \"$cleanQuery\" on Play Store.")
            }
            cleanApp.contains("spotify") -> {
                val spotifyIntent = Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:$encoded")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (spotifyIntent.resolveActivity(appContext.packageManager) != null) {
                    PhoneActionIntentHelper.launchConfirmedIntent(appContext, spotifyIntent, "Searching \"$cleanQuery\" on Spotify.")
                } else {
                    openAppByName("Spotify")
                }
            }
            cleanApp.contains("google") || cleanApp.contains("chrome") || cleanApp.contains("browser") -> {
                val webSearch = Intent(Intent.ACTION_WEB_SEARCH).apply {
                    putExtra(SearchManager.QUERY, cleanQuery)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (webSearch.resolveActivity(appContext.packageManager) != null) {
                    PhoneActionIntentHelper.launchConfirmedIntent(appContext, webSearch, "Searching Google for \"$cleanQuery\".")
                } else {
                    val urlIntent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/search?q=$encoded"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    PhoneActionIntentHelper.launchConfirmedIntent(appContext, urlIntent, "Searching Google for \"$cleanQuery\".")
                }
            }
            else -> {
                val pkg = resolvePackageForAppName(cleanApp)
                if (pkg != null) {
                    val searchIntent = Intent(Intent.ACTION_SEARCH).apply {
                        `package` = pkg
                        putExtra(SearchManager.QUERY, cleanQuery)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (searchIntent.resolveActivity(appContext.packageManager) != null) {
                        return PhoneActionIntentHelper.launchConfirmedIntent(
                            appContext,
                            searchIntent,
                            "Searching \"$cleanQuery\" in $app.",
                        )
                    }
                }
                openAppByName(app)
            }
        }
    }

    override fun setTimer(seconds: Int, label: String): Result<String> {
        val safeSeconds = seconds.coerceIn(5, 86_400)
        val cleanLabel = label.ifBlank { "NEXIO Timer" }
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, safeSeconds)
            putExtra(AlarmClock.EXTRA_MESSAGE, cleanLabel)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return PhoneActionIntentHelper.launchConfirmedIntent(
            appContext,
            intent,
            "Opened timer for ${formatDuration(safeSeconds)} ($cleanLabel).",
        )
    }

    override fun setAlarm(hour: Int, minute: Int, label: String): Result<String> {
        val safeHour = hour.coerceIn(0, 23)
        val safeMin = minute.coerceIn(0, 59)
        val cleanLabel = label.ifBlank { "NEXIO Alarm" }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, safeHour)
            putExtra(AlarmClock.EXTRA_MINUTES, safeMin)
            putExtra(AlarmClock.EXTRA_MESSAGE, cleanLabel)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return PhoneActionIntentHelper.launchConfirmedIntent(
            appContext,
            intent,
            "Opened alarm for %02d:%02d (%s).".format(safeHour, safeMin, cleanLabel),
        )
    }

    private fun resolvePackageForAppName(lowerName: String): String? =
        KNOWN_APP_PACKAGES.entries.firstOrNull { (alias, _) ->
            lowerName == alias || lowerName.contains(alias)
        }?.value

    private fun formatDuration(seconds: Int): String {
        val mins = seconds / 60
        val rem = seconds % 60
        return when {
            mins > 0 && rem > 0 -> "${mins}m ${rem}s"
            mins > 0 -> "${mins}m"
            else -> "${rem}s"
        }
    }

    private companion object {
        val KNOWN_APP_PACKAGES = linkedMapOf(
            "youtube music" to "com.google.android.apps.youtube.music",
            "youtube studio" to "com.google.android.apps.youtube.creator",
            "youtube" to "com.google.android.youtube",
            "whatsapp" to "com.whatsapp",
            "instagram" to "com.instagram.android",
            "telegram" to "org.telegram.messenger",
            "chrome" to "com.android.chrome",
            "google maps" to "com.google.android.apps.maps",
            "maps" to "com.google.android.apps.maps",
            "gmail" to "com.google.android.gm",
            "spotify" to "com.spotify.music",
            "play store" to "com.android.vending",
            "calendar" to "com.google.android.calendar",
            "photos" to "com.google.android.apps.photos",
            "calculator" to "com.google.android.calculator",
            "clock" to "com.google.android.deskclock",
            "messages" to "com.google.android.apps.messaging",
            "camera" to "com.android.camera2",
        )
    }
}

/**
 * Shared Gemini Tool declarations and executor used by both Gemini Live (`BidiGenerateContent`)
 * and Gemini Chat (`generateContent`).
 */
object NexioPhoneToolCatalog {

    val GEMINI_FUNCTION_DECLARATIONS: List<Map<String, Any>> = listOf(
        mapOf(
            "name" to "open_app",
            "description" to "Open an installed app on the user's Android phone by its common name (e.g. YouTube, WhatsApp, Chrome, Settings, Clock, Maps, Spotify).",
            "parameters" to mapOf(
                "type" to "OBJECT",
                "properties" to mapOf(
                    "name" to mapOf(
                        "type" to "STRING",
                        "description" to "Friendly name of the app to open.",
                    ),
                ),
                "required" to listOf("name"),
            ),
        ),
        mapOf(
            "name" to "search_in_app",
            "description" to "Search for a query inside a supported app such as YouTube, Google/Chrome, Maps, Spotify, or Play Store.",
            "parameters" to mapOf(
                "type" to "OBJECT",
                "properties" to mapOf(
                    "app" to mapOf(
                        "type" to "STRING",
                        "description" to "Target app name such as YouTube, Google, Maps, Spotify.",
                    ),
                    "query" to mapOf(
                        "type" to "STRING",
                        "description" to "Search keywords.",
                    ),
                ),
                "required" to listOf("app", "query"),
            ),
        ),
        mapOf(
            "name" to "tap_text",
            "description" to "Tap a visible button or text label on the current phone screen using NEXIO Accessibility Service.",
            "parameters" to mapOf(
                "type" to "OBJECT",
                "properties" to mapOf(
                    "text" to mapOf(
                        "type" to "STRING",
                        "description" to "Visible label or button text to tap.",
                    ),
                ),
                "required" to listOf("text"),
            ),
        ),
        mapOf(
            "name" to "scroll",
            "description" to "Scroll the current phone screen up, down, left, or right using Accessibility Service.",
            "parameters" to mapOf(
                "type" to "OBJECT",
                "properties" to mapOf(
                    "direction" to mapOf(
                        "type" to "STRING",
                        "description" to "Direction: up, down, left, or right.",
                    ),
                ),
                "required" to listOf("direction"),
            ),
        ),
        mapOf(
            "name" to "go_back",
            "description" to "Press Android Back button globally using Accessibility Service.",
            "parameters" to mapOf(
                "type" to "OBJECT",
                "properties" to emptyMap<String, Any>(),
            ),
        ),
        mapOf(
            "name" to "go_home",
            "description" to "Return to the Android Home screen using Accessibility Service.",
            "parameters" to mapOf(
                "type" to "OBJECT",
                "properties" to emptyMap<String, Any>(),
            ),
        ),
        mapOf(
            "name" to "read_screen",
            "description" to "Read non-sensitive visible text on the user's current active phone screen via Accessibility Service.",
            "parameters" to mapOf(
                "type" to "OBJECT",
                "properties" to emptyMap<String, Any>(),
            ),
        ),
        mapOf(
            "name" to "set_timer",
            "description" to "Create a countdown timer in the Clock app.",
            "parameters" to mapOf(
                "type" to "OBJECT",
                "properties" to mapOf(
                    "seconds" to mapOf(
                        "type" to "INTEGER",
                        "description" to "Timer duration in seconds.",
                    ),
                    "label" to mapOf(
                        "type" to "STRING",
                        "description" to "Optional timer label.",
                    ),
                ),
                "required" to listOf("seconds"),
            ),
        ),
        mapOf(
            "name" to "set_alarm",
            "description" to "Set an alarm in the Clock app using 24-hour hour and minute.",
            "parameters" to mapOf(
                "type" to "OBJECT",
                "properties" to mapOf(
                    "hour" to mapOf(
                        "type" to "INTEGER",
                        "description" to "Hour in 24-hour format (0-23).",
                    ),
                    "minute" to mapOf(
                        "type" to "INTEGER",
                        "description" to "Minute (0-59).",
                    ),
                    "label" to mapOf(
                        "type" to "STRING",
                        "description" to "Optional alarm label.",
                    ),
                ),
                "required" to listOf("hour", "minute"),
            ),
        ),
        mapOf(
            "name" to "type_text",
            "description" to "Type text into the currently focused non-password input field via Accessibility Service.",
            "parameters" to mapOf(
                "type" to "OBJECT",
                "properties" to mapOf(
                    "text" to mapOf(
                        "type" to "STRING",
                        "description" to "Text to enter into the active input field.",
                    ),
                ),
                "required" to listOf("text"),
            ),
        ),
        mapOf(
            "name" to "look_at_screen",
            "description" to "Start or stop live Pro screen look so NEXIO can visually inspect screenshots every few seconds when requested.",
            "parameters" to mapOf(
                "type" to "OBJECT",
                "properties" to mapOf(
                    "enabled" to mapOf(
                        "type" to "BOOLEAN",
                        "description" to "True to start Screen Look, false to stop.",
                    ),
                ),
                "required" to listOf("enabled"),
            ),
        ),
    )

    val GEMINI_TOOLS_WRAPPER: List<Map<String, Any>> = listOf(
        mapOf("functionDeclarations" to GEMINI_FUNCTION_DECLARATIONS),
    )

    private val SENSITIVE_VERBS = Regex(
        pattern = """\b(send|post|delete|remove|erase|buy|pay|purchase|checkout|order|place\s+order|confirm\s+payment|transfer|publish|tweet|reply\s+all|submit)\b""",
        options = setOf(RegexOption.IGNORE_CASE),
    )

    fun sensitiveActionReason(toolName: String, args: Map<String, Any?>): String? {
        return when (toolName) {
            "tap_text" -> {
                val target = (args["text"] as? String).orEmpty().trim()
                if (SENSITIVE_VERBS.containsMatchIn(target)) {
                    "Tapping \"$target\" looks like a send, post, delete, or purchase action."
                } else {
                    null
                }
            }
            "type_text" -> {
                val text = (args["text"] as? String).orEmpty().trim()
                val confirm = args["confirmed"] == true
                if (!confirm && text.length > 140) {
                    "Long text input requires quick confirmation before typing."
                } else {
                    null
                }
            }
            else -> null
        }
    }

    private val PHONE_ACTION_KEYWORDS = Regex(
        pattern = """\b(open|launch|start|close|search|find|play|tap|click|press|scroll|swipe|back|home|screen|read|type|write|enter|timer|alarm|countdown|remind|youtube|whatsapp|instagram|telegram|chrome|maps|spotify|gmail|settings|camera|calculator|calendar|clock|messages|kholo|khol|chalu|band|dabao|padho|likho|lagao|bajao)\b""",
        options = setOf(RegexOption.IGNORE_CASE),
    )

    fun shouldAttachToolsForPrompt(prompt: String): Boolean {
        val clean = prompt.trim()
        if (clean.isEmpty()) return false
        return PHONE_ACTION_KEYWORDS.containsMatchIn(clean)
    }
}

class NexioPhoneToolExecutor(
    private val platform: PhoneToolPlatformAdapter,
) {
    suspend fun execute(
        callId: String,
        toolName: String,
        args: Map<String, Any?>,
        fromLiveSession: Boolean,
        bypassConfirmation: Boolean = false,
    ): PhoneToolExecutionResult {
        if (!bypassConfirmation) {
            val sensitiveReason = NexioPhoneToolCatalog.sensitiveActionReason(toolName, args)
            if (sensitiveReason != null) {
                val targetLabel = when (toolName) {
                    "tap_text" -> "Tap \"${(args["text"] as? String).orEmpty()}\""
                    "type_text" -> "Type text into active field"
                    else -> toolName
                }
                return PhoneToolExecutionResult(
                    success = false,
                    message = "Needs user confirmation on screen: $sensitiveReason",
                    requiresConfirmation = PendingToolConfirmation(
                        callId = callId,
                        toolName = toolName,
                        args = args,
                        title = targetLabel,
                        description = sensitiveReason,
                        fromLiveSession = fromLiveSession,
                    ),
                )
            }
        }

        // Reject explicit/NSFW text typing
        if (toolName == "type_text") {
            val content = (args["text"] as? String).orEmpty()
            if (SafeContentGuard.containsExplicitOrNsfwRequest(content)) {
                return PhoneToolExecutionResult(
                    success = false,
                    message = SafeContentGuard.buildPoliteRefusalReply(content, CompanionMode.NORMAL),
                )
            }
        }

        val usesAccessibility = toolName in setOf(
            "tap_text",
            "scroll",
            "go_back",
            "go_home",
            "read_screen",
            "type_text",
        )
        if (usesAccessibility) {
            if (platform.isEmergencyStopped()) {
                return PhoneToolExecutionResult(
                    success = false,
                    message = "Emergency Stop is active. Resume Screen Assistant in Tasks before running screen actions.",
                )
            }
            if (!platform.isAccessibilityConnected()) {
                return PhoneToolExecutionResult(
                    success = false,
                    message = "NEXIO Screen Assistant Accessibility Service is off. Enable it in Settings > Permissions.",
                )
            }
        }

        return when (toolName) {
            "open_app" -> {
                val appName = ((args["name"] as? String) ?: (args["app_name"] as? String)).orEmpty()
                val res = platform.openAppByName(appName)
                PhoneToolExecutionResult(
                    success = res.isSuccess,
                    message = res.getOrElse { it.message ?: "Unable to open $appName." },
                )
            }

            "search_in_app" -> {
                val app = (args["app"] as? String).orEmpty()
                val query = (args["query"] as? String).orEmpty()
                val res = platform.searchInApp(app, query)
                PhoneToolExecutionResult(
                    success = res.isSuccess,
                    message = res.getOrElse { it.message ?: "Unable to search $query in $app." },
                )
            }

            "tap_text" -> {
                val text = (args["text"] as? String).orEmpty().trim()
                if (text.isEmpty()) {
                    PhoneToolExecutionResult(false, "Tell me which button or text on screen to tap.")
                } else {
                    val (ok, msg) = platform.executeAccessibilityAction(UiActionRequest.ClickNode(text))
                    PhoneToolExecutionResult(ok, msg)
                }
            }

            "scroll" -> {
                val rawDir = (args["direction"] as? String).orEmpty().trim().lowercase()
                val dir = when {
                    rawDir.contains("up") -> ScrollDirection.UP
                    rawDir.contains("left") -> ScrollDirection.LEFT
                    rawDir.contains("right") -> ScrollDirection.RIGHT
                    else -> ScrollDirection.DOWN
                }
                val (ok, msg) = platform.executeAccessibilityAction(UiActionRequest.Scroll(dir))
                PhoneToolExecutionResult(ok, msg)
            }

            "go_back" -> {
                val (ok, msg) = platform.executeAccessibilityAction(UiActionRequest.Navigate(NavigationAction.BACK))
                PhoneToolExecutionResult(ok, msg)
            }

            "go_home" -> {
                val (ok, msg) = platform.executeAccessibilityAction(UiActionRequest.Navigate(NavigationAction.HOME))
                PhoneToolExecutionResult(ok, msg)
            }

            "read_screen" -> {
                val res = platform.readScreenSummary()
                PhoneToolExecutionResult(
                    success = res.isSuccess,
                    message = res.getOrElse { it.message ?: "Unable to read the screen right now." },
                )
            }

            "set_timer" -> {
                val seconds = parseIntArg(args["seconds"], defaultVal = 60)
                val label = (args["label"] as? String).orEmpty()
                val res = platform.setTimer(seconds, label)
                PhoneToolExecutionResult(
                    success = res.isSuccess,
                    message = res.getOrElse { it.message ?: "Unable to set timer." },
                )
            }

            "set_alarm" -> {
                val hour = parseIntArg(args["hour"], defaultVal = 7)
                val minute = parseIntArg(args["minute"], defaultVal = 0)
                val label = (args["label"] as? String).orEmpty()
                val res = platform.setAlarm(hour, minute, label)
                PhoneToolExecutionResult(
                    success = res.isSuccess,
                    message = res.getOrElse { it.message ?: "Unable to set alarm." },
                )
            }

            "type_text" -> {
                val text = (args["text"] as? String).orEmpty()
                val (ok, msg) = platform.executeAccessibilityAction(UiActionRequest.TypeText(text))
                PhoneToolExecutionResult(ok, msg)
            }

            "look_at_screen" -> {
                val enabled = (args["enabled"] as? Boolean) ?: true
                PhoneToolExecutionResult(
                    success = true,
                    message = if (enabled) {
                        "Screen Look requested."
                    } else {
                        "Screen Look stopped."
                    },
                    screenLookToggleRequest = enabled,
                )
            }

            else -> PhoneToolExecutionResult(
                success = false,
                message = "Unsupported phone action: $toolName",
            )
        }
    }

    private fun parseIntArg(raw: Any?, defaultVal: Int): Int = when (raw) {
        is Int -> raw
        is Long -> raw.toInt()
        is Double -> raw.toInt()
        is Float -> raw.toInt()
        is Number -> raw.toInt()
        is String -> raw.toDoubleOrNull()?.toInt() ?: defaultVal
        else -> defaultVal
    }
}
