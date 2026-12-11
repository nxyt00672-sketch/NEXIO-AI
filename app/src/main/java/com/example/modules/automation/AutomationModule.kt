package com.example.modules.automation

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import com.example.core.ai.AiGenerationResult
import com.example.core.ai.ConnectionManager
import com.example.core.entitlement.FeatureGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.URLEncoder

data class PhoneControlSlot(
    val id: String,
    val title: String,
    val description: String,
    val requiredPermissionLabel: String,
    val userConfirmedForPreview: Boolean = false,
)

enum class PhoneActionType(val label: String) {
    SET_ALARM("Set Alarm"),
    SET_TIMER("Start Timer"),
    OPEN_SETTINGS("Open Settings"),
    OPEN_WEB_LINK("Open Link"),
}

data class PhoneActionRequest(
    val type: PhoneActionType,
    val title: String,
    val summary: String,
    val permissionNote: String,
    val hour: Int = 7,
    val minutes: Int = 0,
    val timerSeconds: Int = 300,
    val label: String = "NEXIO Action",
    val settingsAction: String = Settings.ACTION_SETTINGS,
    val url: String = "",
)

enum class ScreenConsentStatus(val label: String) {
    NOT_REQUESTED("Consent Not Requested"),
    CONSENT_GRANTED("System Consent Granted"),
    DENIED("Consent Denied"),
    UNAVAILABLE("Unavailable on Device"),
}

data class ScreenUnderstandingState(
    val consentStatus: ScreenConsentStatus = ScreenConsentStatus.NOT_REQUESTED,
    val statusDetail: String = "On-demand only. Grant Screen Consent or enable NEXIO Accessibility.",
    val accessibilityAvailable: Boolean = false,
    val accessibilityStatus: AccessibilityStatus = AccessibilityStatus.PERMISSION_REQUIRED,
    val capturedScreenContext: String = "",
    val lastCapturedPackage: String = "",
    val redactedFieldCount: Int = 0,
    val pendingUiAction: PendingUiAction? = null,
    val lastUiActionOutcome: String? = null,
    val contextPrompt: String = "",
    val lastSummary: String = "",
    val isAnalyzing: Boolean = false,
    val isolatedError: String? = null,
)

enum class TranslationDirection(val label: String, val targetLanguage: String) {
    TO_HINDI("→ हिंदी (Hindi)", "Hindi (Devanagari script)"),
    TO_ENGLISH("→ English", "English"),
    TO_HINGLISH("→ Hinglish", "natural conversational Hinglish"),
}

enum class EcosystemPlatform(val label: String) {
    YOUTUBE("YouTube"),
    INSTAGRAM("Instagram"),
    WHATSAPP_TELEGRAM("WhatsApp / Telegram"),
}

enum class EcosystemActionPreset(
    val platform: EcosystemPlatform,
    val label: String,
) {
    YT_SUMMARY(EcosystemPlatform.YOUTUBE, "Summarize Topic"),
    YT_TITLE_CHAPTERS(EcosystemPlatform.YOUTUBE, "Titles & Chapters"),
    YT_CHANNEL_OR_SEARCH(EcosystemPlatform.YOUTUBE, "Search / Channel"),
    IG_CAPTION(EcosystemPlatform.INSTAGRAM, "Caption"),
    IG_REEL_SCRIPT(EcosystemPlatform.INSTAGRAM, "Reel Script"),
    IG_CHECKLIST(EcosystemPlatform.INSTAGRAM, "Checklist"),
    CHAT_HINGLISH(EcosystemPlatform.WHATSAPP_TELEGRAM, "Hinglish Reply"),
    CHAT_HINDI(EcosystemPlatform.WHATSAPP_TELEGRAM, "हिंदी Reply"),
    CHAT_ENGLISH(EcosystemPlatform.WHATSAPP_TELEGRAM, "English Reply");

    companion object {
        fun forPlatform(platform: EcosystemPlatform): List<EcosystemActionPreset> =
            entries.filter { it.platform == platform }
    }
}

data class EcosystemModuleSlot(
    val platform: EcosystemPlatform,
    val capabilitySummary: String,
    val complianceNote: String,
    val requiredGate: FeatureGate = FeatureGate.ECOSYSTEM_CONNECTORS,
    val selectedPreset: EcosystemActionPreset = EcosystemActionPreset.forPlatform(platform).first(),
    val topicInput: String = "",
    val preparedDraft: String = "",
    val isGeneratingDraft: Boolean = false,
    val lastConfirmedDraft: String? = null,
    val lastLaunchSucceeded: Boolean = true,
    val errorNote: String? = null,
)

data class PendingEcosystemLaunch(
    val platform: EcosystemPlatform,
    val draftText: String,
    val topicHint: String = "",
    val intentDescription: String,
)

data class AutomationUiState(
    val phoneControlSlots: List<PhoneControlSlot> = defaultPhoneControlSlots(),
    val pendingConfirmationSlotId: String? = null,
    val pendingPhoneAction: PhoneActionRequest? = null,
    val lastPhoneActionOutcome: String? = null,
    val screenState: ScreenUnderstandingState = ScreenUnderstandingState(),
    val translationInput: String = "",
    val translationDirection: TranslationDirection = TranslationDirection.TO_HINDI,
    val translationOutput: String = "",
    val isTranslating: Boolean = false,
    val codingPrompt: String = "",
    val codingOutput: String = "",
    val isCodingBusy: Boolean = false,
    val ecosystemSlots: List<EcosystemModuleSlot> = defaultEcosystemSlots(),
    val pendingEcosystemPlatform: EcosystemPlatform? = null,
    val pendingEcosystemLaunch: PendingEcosystemLaunch? = null,
    val moduleError: String? = null,
)

private fun defaultPhoneControlSlots(): List<PhoneControlSlot> = listOf(
    PhoneControlSlot(
        id = "app_intents",
        title = "Phone Control & App Actions",
        description = "Launch alarms, timers, or device settings via official Android Intents only after explicit user confirmation.",
        requiredPermissionLabel = "SET_ALARM + Explicit Action Confirmation",
    ),
    PhoneControlSlot(
        id = "screen_understanding",
        title = "Screen Context Understanding",
        description = "On-demand screen analysis slot. Requires explicit system MediaProjection or Accessibility consent.",
        requiredPermissionLabel = "System Consent Required (Never Bypassed)",
    ),
)

private fun defaultEcosystemSlots(): List<EcosystemModuleSlot> = listOf(
    EcosystemModuleSlot(
        platform = EcosystemPlatform.YOUTUBE,
        capabilitySummary = "Draft video titles/chapters and launch official YouTube search or video intents.",
        complianceNote = "Official YouTube Intent / Data scope · Explicit user confirmation required.",
    ),
    EcosystemModuleSlot(
        platform = EcosystemPlatform.INSTAGRAM,
        capabilitySummary = "Prepare captions & reel hooks and open the official Android Share Sheet.",
        complianceNote = "Official Android Share Intent · No automated scraping or background posting.",
    ),
    EcosystemModuleSlot(
        platform = EcosystemPlatform.WHATSAPP_TELEGRAM,
        capabilitySummary = "Draft bilingual Hindi/English/Hinglish replies and open Share Sheet after review.",
        complianceNote = "Standard Android Share Intent · Explicit user tap required before send.",
    ),
)

/**
 * Policy-safe Android Intent builder & executor for user-confirmed phone & ecosystem actions.
 */
object PhoneActionIntentHelper {

    fun buildPhoneIntent(request: PhoneActionRequest): Intent = when (request.type) {
        PhoneActionType.SET_ALARM -> Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, request.hour.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, request.minutes.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, request.label.ifBlank { "NEXIO Alarm" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        }
        PhoneActionType.SET_TIMER -> Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, request.timerSeconds.coerceIn(5, 86_400))
            putExtra(AlarmClock.EXTRA_MESSAGE, request.label.ifBlank { "NEXIO Timer" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        }
        PhoneActionType.OPEN_SETTINGS -> Intent(request.settingsAction.ifBlank { Settings.ACTION_SETTINGS })
        PhoneActionType.OPEN_WEB_LINK -> {
            val safeUrl = validateHttpsUrl(request.url)
            Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl))
        }
    }

    fun buildEcosystemIntent(
        platform: EcosystemPlatform,
        draftText: String,
        topicHint: String = "",
    ): Intent {
        val cleanDraft = draftText.trim()
        val cleanHint = topicHint.trim()
        return when (platform) {
            EcosystemPlatform.YOUTUBE -> {
                val targetUri = resolveYouTubeUri(cleanHint, cleanDraft)
                Intent(Intent.ACTION_VIEW, targetUri)
            }
            EcosystemPlatform.INSTAGRAM,
            EcosystemPlatform.WHATSAPP_TELEGRAM -> {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, cleanDraft.ifBlank { cleanHint })
                }
                Intent.createChooser(share, "Confirm & share via ${platform.label}")
            }
        }
    }

    fun resolveYouTubeUri(topicHint: String, draftText: String): Uri =
        Uri.parse(resolveYouTubeUrlString(topicHint, draftText))

    fun resolveYouTubeUrlString(topicHint: String, draftText: String): String {
        val candidate = topicHint.ifBlank { draftText }.trim()
        val lower = candidate.lowercase()
        if (lower.startsWith("https://www.youtube.com/") ||
            lower.startsWith("https://youtube.com/") ||
            lower.startsWith("https://m.youtube.com/") ||
            lower.startsWith("https://youtu.be/")
        ) {
            return candidate
        }
        if (candidate.startsWith("@") && candidate.length > 1 && !candidate.contains(" ")) {
            val cleanHandle = URLEncoder.encode(candidate.drop(1), "UTF-8")
            return "https://www.youtube.com/@$cleanHandle"
        }
        val querySource = candidate
            .lineSequence()
            .firstOrNull { it.isNotBlank() }
            ?.take(80)
            .orEmpty()
            .ifBlank { "NEXIO AI" }
        val query = URLEncoder.encode(querySource, "UTF-8")
        return "https://www.youtube.com/results?search_query=$query"
    }

    fun validateHttpsUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("https://", ignoreCase = true)) {
            trimmed
        } else {
            "https://www.google.com/search?q=${URLEncoder.encode(trimmed, "UTF-8")}"
        }
    }

    fun launchConfirmedIntent(context: Context, intent: Intent, successMessage: String): Result<String> =
        try {
            val resolved = intent.resolveActivity(context.packageManager)
            if (resolved == null) {
                Result.failure(IllegalStateException("No compatible app is installed on this device for this action."))
            } else {
                if (context !is android.app.Activity) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                Result.success(successMessage)
            }
        } catch (_: android.content.ActivityNotFoundException) {
            Result.failure(IllegalStateException("No compatible app found on this device to handle this intent."))
        } catch (t: Throwable) {
            Result.failure(IllegalStateException(t.message ?: "Unable to launch external app safely."))
        }
}

/**
 * Modular Automation controller covering Phone Control actions, on-demand Screen Understanding,
 * Live Translation, Coding/Dev Assistant, and policy-compliant Ecosystem connectors.
 */
class AutomationModule(
    private val connectionManager: ConnectionManager,
    dispatcher: CoroutineDispatcher? = null,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _state.update {
            it.copy(
                isTranslating = false,
                isCodingBusy = false,
                screenState = it.screenState.copy(isAnalyzing = false),
                moduleError = throwable.message ?: "AutomationModule recovered safely.",
            )
        }
    }

    private val scope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + (dispatcher ?: Dispatchers.Main.immediate) + exceptionHandler)
    }

    private val _state = MutableStateFlow(AutomationUiState())
    val state: StateFlow<AutomationUiState> = _state.asStateFlow()

    fun requestPhoneSlotConfirmation(slotId: String) {
        _state.update { it.copy(pendingConfirmationSlotId = slotId) }
    }

    fun confirmPhoneSlotPermission(slotId: String, granted: Boolean) {
        _state.update { current ->
            current.copy(
                pendingConfirmationSlotId = null,
                phoneControlSlots = current.phoneControlSlots.map { slot ->
                    if (slot.id == slotId) slot.copy(userConfirmedForPreview = granted) else slot
                },
            )
        }
    }

    fun preparePhoneAction(request: PhoneActionRequest) {
        _state.update {
            it.copy(
                pendingPhoneAction = request,
                moduleError = null,
            )
        }
    }

    fun dismissPendingPhoneAction() {
        _state.update {
            it.copy(
                pendingPhoneAction = null,
                lastPhoneActionOutcome = "Action cancelled before execution.",
            )
        }
    }

    fun recordPhoneActionResult(success: Boolean, outcomeMessage: String) {
        _state.update { current ->
            current.copy(
                pendingPhoneAction = null,
                lastPhoneActionOutcome = outcomeMessage,
                phoneControlSlots = current.phoneControlSlots.map { slot ->
                    if (slot.id == "app_intents" && success) {
                        slot.copy(userConfirmedForPreview = true)
                    } else {
                        slot
                    }
                },
            )
        }
    }

    fun onMediaProjectionConsentResult(granted: Boolean, systemAvailable: Boolean = true) {
        _state.update { current ->
            val nextStatus = when {
                !systemAvailable -> ScreenConsentStatus.UNAVAILABLE
                granted -> ScreenConsentStatus.CONSENT_GRANTED
                else -> ScreenConsentStatus.DENIED
            }
            val detail = when (nextStatus) {
                ScreenConsentStatus.CONSENT_GRANTED ->
                    "System screen-capture consent granted for on-demand analysis (no continuous recording)."
                ScreenConsentStatus.DENIED ->
                    "Screen capture consent declined. Screen Understanding stays paused safely."
                ScreenConsentStatus.UNAVAILABLE ->
                    "MediaProjection screen capture service is unavailable on this device."
                ScreenConsentStatus.NOT_REQUESTED ->
                    "On-demand only."
            }
            current.copy(
                phoneControlSlots = current.phoneControlSlots.map { slot ->
                    if (slot.id == "screen_understanding") {
                        slot.copy(userConfirmedForPreview = nextStatus == ScreenConsentStatus.CONSENT_GRANTED)
                    } else {
                        slot
                    }
                },
                screenState = current.screenState.copy(
                    consentStatus = nextStatus,
                    statusDetail = detail,
                    isolatedError = if (nextStatus == ScreenConsentStatus.DENIED || nextStatus == ScreenConsentStatus.UNAVAILABLE) {
                        detail
                    } else {
                        null
                    },
                ),
            )
        }
    }

    fun refreshAccessibilityAvailability(available: Boolean) {
        val status = AccessibilityBridge.currentStatus(systemSettingEnabled = available)
        _state.update {
            it.copy(
                screenState = it.screenState.copy(
                    accessibilityAvailable = status == AccessibilityStatus.ENABLED,
                    accessibilityStatus = status,
                ),
            )
        }
    }

    fun readScreenOnDemand(snapshotOverride: ScreenSnapshot? = null) {
        val snapshotResult = snapshotOverride?.let { Result.success(it) }
            ?: AccessibilityBridge.captureOnDemandSnapshot()
        snapshotResult
            .onSuccess { snapshot ->
                _state.update {
                    it.copy(
                        screenState = it.screenState.copy(
                            capturedScreenContext = snapshot.summaryText,
                            lastCapturedPackage = snapshot.packageName,
                            redactedFieldCount = snapshot.redactionCount,
                            isolatedError = null,
                            lastUiActionOutcome = "Captured ${snapshot.nodes.size} UI items (${snapshot.redactionCount} secure redacted).",
                        ),
                    )
                }
            }
            .onFailure { err ->
                _state.update {
                    it.copy(
                        screenState = it.screenState.copy(
                            isolatedError = err.message ?: "Enable NEXIO Screen Assistant in Accessibility Settings.",
                        ),
                    )
                }
            }
    }

    fun prepareUiAction(request: UiActionRequest) {
        val currentScreen = _state.value.screenState
        if (currentScreen.accessibilityStatus == AccessibilityStatus.PERMISSION_REQUIRED &&
            !AccessibilityBridge.isServiceConnected()
        ) {
            _state.update {
                it.copy(
                    screenState = it.screenState.copy(
                        isolatedError = "Permission Required: enable NEXIO Screen Assistant in Android Accessibility Settings first.",
                    ),
                )
            }
            return
        }
        if (currentScreen.accessibilityStatus == AccessibilityStatus.PAUSED || AccessibilityBridge.isPaused()) {
            _state.update {
                it.copy(
                    screenState = it.screenState.copy(
                        accessibilityStatus = AccessibilityStatus.PAUSED,
                        accessibilityAvailable = false,
                        isolatedError = "Accessibility actions are paused. Tap Resume before scheduling an action.",
                    ),
                )
            }
            return
        }

        val (title, description) = when (request) {
            is UiActionRequest.ClickNode -> {
                val target = request.queryText.trim()
                if (target.isEmpty()) {
                    _state.update {
                        it.copy(
                            screenState = it.screenState.copy(
                                isolatedError = "Enter a visible button or text label to tap.",
                            ),
                        )
                    }
                    return
                }
                "Tap \"$target\"" to "Uses NexioAccessibilityService to locate and tap \"$target\" on the active screen."
            }
            is UiActionRequest.TapCoordinate ->
                "Tap (${request.x.toInt()}, ${request.y.toInt()})" to
                    "Dispatches a single gesture tap at (${request.x.toInt()}, ${request.y.toInt()})."
            is UiActionRequest.Scroll ->
                request.direction.label to "Performs a single ${request.direction.label.lowercase()} swipe gesture on screen."
            is UiActionRequest.Navigate ->
                "Navigate: ${request.action.label}" to "Triggers Android ${request.action.label} global navigation."
            is UiActionRequest.TypeText -> {
                val preview = request.text.trim().take(32)
                "Type text" to "Types \"$preview\" into the focused non-password input field."
            }
        }

        _state.update {
            it.copy(
                screenState = it.screenState.copy(
                    pendingUiAction = PendingUiAction(
                        request = request,
                        title = title,
                        description = description,
                    ),
                    isolatedError = null,
                ),
            )
        }
    }

    fun confirmAndExecuteUiAction(
        confirmed: Boolean,
        testExecutor: ((UiActionRequest, (Boolean, String) -> Unit) -> Unit)? = null,
    ) {
        val pending = _state.value.screenState.pendingUiAction ?: return
        _state.update {
            it.copy(screenState = it.screenState.copy(pendingUiAction = null))
        }
        if (!confirmed) {
            _state.update {
                it.copy(
                    screenState = it.screenState.copy(
                        lastUiActionOutcome = "Action stopped/cancelled before execution.",
                    ),
                )
            }
            return
        }

        val executor = testExecutor ?: AccessibilityBridge::executeApprovedAction
        runCatching {
            executor(pending.request) { ok, message ->
                _state.update {
                    it.copy(
                        screenState = it.screenState.copy(
                            lastUiActionOutcome = message,
                            isolatedError = if (ok) null else message,
                        ),
                    )
                }
            }
        }.onFailure { err ->
            _state.update {
                it.copy(
                    screenState = it.screenState.copy(
                        isolatedError = err.message ?: "UI action failed safely.",
                    ),
                )
            }
        }
    }

    fun emergencyStopAccessibility() {
        AccessibilityBridge.emergencyStop()
        _state.update {
            it.copy(
                screenState = it.screenState.copy(
                    pendingUiAction = null,
                    accessibilityStatus = if (it.screenState.accessibilityStatus == AccessibilityStatus.PERMISSION_REQUIRED &&
                        !AccessibilityBridge.isServiceConnected()
                    ) {
                        AccessibilityStatus.PERMISSION_REQUIRED
                    } else {
                        AccessibilityStatus.PAUSED
                    },
                    accessibilityAvailable = false,
                    lastUiActionOutcome = "Emergency stop triggered — screen actions paused.",
                ),
            )
        }
    }

    fun resumeAccessibilityActions(systemAccessibilityEnabled: Boolean = AccessibilityBridge.isServiceConnected()) {
        AccessibilityBridge.resumeActions()
        val status = AccessibilityBridge.currentStatus(systemSettingEnabled = systemAccessibilityEnabled)
        _state.update {
            it.copy(
                screenState = it.screenState.copy(
                    accessibilityStatus = status,
                    accessibilityAvailable = status == AccessibilityStatus.ENABLED,
                    isolatedError = null,
                    lastUiActionOutcome = if (status == AccessibilityStatus.ENABLED) {
                        "Screen Assistant resumed cleanly."
                    } else {
                        "Enable NEXIO Screen Assistant in Android Accessibility Settings."
                    },
                ),
            )
        }
    }

    fun updateScreenContextPrompt(text: String) {
        _state.update {
            it.copy(
                screenState = it.screenState.copy(
                    contextPrompt = text,
                    isolatedError = null,
                ),
            )
        }
    }

    fun revokeScreenConsent() {
        _state.update { current ->
            current.copy(
                phoneControlSlots = current.phoneControlSlots.map { slot ->
                    if (slot.id == "screen_understanding") {
                        slot.copy(userConfirmedForPreview = false)
                    } else {
                        slot
                    }
                },
                screenState = current.screenState.copy(
                    consentStatus = ScreenConsentStatus.NOT_REQUESTED,
                    statusDetail = "Screen consent revoked. Request consent again when needed.",
                    isAnalyzing = false,
                    isolatedError = null,
                ),
            )
        }
    }

    /**
     * Runs on-demand screen context understanding ONLY if explicit system consent was granted
     * or an on-demand Accessibility snapshot was explicitly captured by the user.
     * Any permission denial or Gemini error is isolated to [ScreenUnderstandingState] and never drops ConnectionManager.
     */
    fun analyzeScreenContext(screenSourceLabel: String = "User-consented active screen context") {
        val currentScreen = _state.value.screenState
        if (currentScreen.isAnalyzing) return

        val hasMediaConsent = currentScreen.consentStatus == ScreenConsentStatus.CONSENT_GRANTED
        val hasAccessibilitySnapshot = currentScreen.capturedScreenContext.isNotBlank() &&
            currentScreen.accessibilityStatus == AccessibilityStatus.ENABLED
        if (!hasMediaConsent && !hasAccessibilitySnapshot) {
            _state.update {
                it.copy(
                    screenState = it.screenState.copy(
                        isolatedError = "Grant MediaProjection Screen Consent or capture an on-demand Accessibility screen read first.",
                    ),
                )
            }
            return
        }

        val userFocus = currentScreen.contextPrompt.trim().ifBlank {
            "Summarize key visible UI details, helpful next steps, and safety checks."
        }
        val capturedSection = if (currentScreen.capturedScreenContext.isNotBlank()) {
            "\nOn-demand UI snapshot:\n${currentScreen.capturedScreenContext}"
        } else {
            ""
        }

        _state.update {
            it.copy(
                screenState = it.screenState.copy(
                    isAnalyzing = true,
                    isolatedError = null,
                ),
            )
        }

        scope.launch {
            try {
                val result = connectionManager.generateContent(
                    prompt = "Context source: $screenSourceLabel$capturedSection\nUser focus: $userFocus\nProvide a concise, privacy-safe 3-point screen help summary.",
                    systemInstruction = "You are NEXIO Screen Understanding. Respect privacy, never ask for passwords, and keep insights concise.",
                    maxOutputTokens = 320,
                )
                when (result) {
                    is AiGenerationResult.Success -> {
                        _state.update {
                            it.copy(
                                screenState = it.screenState.copy(
                                    isAnalyzing = false,
                                    lastSummary = result.text,
                                    isolatedError = null,
                                ),
                            )
                        }
                    }
                    is AiGenerationResult.Failure -> {
                        _state.update {
                            it.copy(
                                screenState = it.screenState.copy(
                                    isAnalyzing = false,
                                    isolatedError = result.error.message,
                                ),
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                _state.update {
                    it.copy(screenState = it.screenState.copy(isAnalyzing = false))
                }
            }
        }
    }

    fun updateTranslationInput(text: String) {
        _state.update { it.copy(translationInput = text) }
    }

    fun setTranslationDirection(direction: TranslationDirection) {
        _state.update { it.copy(translationDirection = direction) }
    }

    fun runTranslation() {
        val input = _state.value.translationInput.trim()
        if (input.isEmpty() || _state.value.isTranslating) return

        val target = _state.value.translationDirection.targetLanguage
        _state.update { it.copy(isTranslating = true, moduleError = null) }

        scope.launch {
            try {
                val result = connectionManager.generateContent(
                    prompt = "Translate the following text into $target. Return only the clean translation:\n\n$input",
                    systemInstruction = "You are NEXIO's accurate multilingual translator for Hindi, English, and Hinglish.",
                    maxOutputTokens = 320,
                )
                when (result) {
                    is AiGenerationResult.Success -> {
                        _state.update { it.copy(isTranslating = false, translationOutput = result.text) }
                    }
                    is AiGenerationResult.Failure -> {
                        _state.update {
                            it.copy(
                                isTranslating = false,
                                translationOutput = "Error: ${result.error.message}",
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                _state.update { it.copy(isTranslating = false) }
            }
        }
    }

    fun updateCodingPrompt(text: String) {
        _state.update { it.copy(codingPrompt = text) }
    }

    fun runCodingAssistant() {
        val prompt = _state.value.codingPrompt.trim()
        if (prompt.isEmpty() || _state.value.isCodingBusy) return

        _state.update { it.copy(isCodingBusy = true, moduleError = null) }

        scope.launch {
            try {
                val result = connectionManager.generateContent(
                    prompt = prompt,
                    systemInstruction = "You are NEXIO's concise Android/Kotlin and software engineering assistant. Give accurate, actionable answers.",
                    maxOutputTokens = 640,
                )
                when (result) {
                    is AiGenerationResult.Success -> {
                        _state.update { it.copy(isCodingBusy = false, codingOutput = result.text) }
                    }
                    is AiGenerationResult.Failure -> {
                        _state.update {
                            it.copy(
                                isCodingBusy = false,
                                codingOutput = "Error: ${result.error.message}",
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                _state.update { it.copy(isCodingBusy = false) }
            }
        }
    }

    fun selectEcosystemPreset(platform: EcosystemPlatform, preset: EcosystemActionPreset) {
        if (preset.platform != platform) return
        _state.update { current ->
            current.copy(
                ecosystemSlots = current.ecosystemSlots.map { slot ->
                    if (slot.platform == platform) {
                        slot.copy(selectedPreset = preset, errorNote = null)
                    } else {
                        slot
                    }
                },
            )
        }
    }

    fun updateEcosystemTopic(platform: EcosystemPlatform, topic: String) {
        _state.update { current ->
            current.copy(
                ecosystemSlots = current.ecosystemSlots.map { slot ->
                    if (slot.platform == platform) slot.copy(topicInput = topic, errorNote = null) else slot
                },
            )
        }
    }

    fun updateEcosystemDraft(platform: EcosystemPlatform, draft: String) {
        _state.update { current ->
            current.copy(
                ecosystemSlots = current.ecosystemSlots.map { slot ->
                    if (slot.platform == platform) slot.copy(preparedDraft = draft, errorNote = null) else slot
                },
            )
        }
    }

    fun generateEcosystemDraft(platform: EcosystemPlatform) {
        val slot = _state.value.ecosystemSlots.firstOrNull { it.platform == platform } ?: return
        if (slot.isGeneratingDraft) return
        val topic = slot.topicInput.trim().ifBlank { "NEXIO AI assistant update" }

        _state.update { current ->
            current.copy(
                ecosystemSlots = current.ecosystemSlots.map {
                    if (it.platform == platform) it.copy(isGeneratingDraft = true, errorNote = null) else it
                },
                moduleError = null,
            )
        }

        val prompt = when (slot.selectedPreset) {
            EcosystemActionPreset.YT_SUMMARY ->
                "Summarize these YouTube video notes/topic into 3 concise bullet takeaways:\n$topic"
            EcosystemActionPreset.YT_TITLE_CHAPTERS ->
                "Generate 1 sharp YouTube title, a 2-line description, and 3 timestamp chapters for:\n$topic"
            EcosystemActionPreset.YT_CHANNEL_OR_SEARCH ->
                "Return 1 concise YouTube search query (max 6 words) for:\n$topic"
            EcosystemActionPreset.IG_CAPTION ->
                "Write a crisp, friendly 2-line Instagram caption with 3 hashtags for:\n$topic"
            EcosystemActionPreset.IG_REEL_SCRIPT ->
                "Write a short, clean 15-second Instagram Reel script (Hook, Value, CTA) for:\n$topic"
            EcosystemActionPreset.IG_CHECKLIST ->
                "Write a concise 4-item Instagram creator pre-publish checklist for:\n$topic"
            EcosystemActionPreset.CHAT_HINGLISH ->
                "Write a warm, natural conversational Hinglish reply for WhatsApp/Telegram about:\n$topic"
            EcosystemActionPreset.CHAT_HINDI ->
                "Write a polite, clear Hindi (Devanagari script) reply for WhatsApp/Telegram about:\n$topic"
            EcosystemActionPreset.CHAT_ENGLISH ->
                "Write a warm, concise English reply for WhatsApp/Telegram about:\n$topic"
        }

        scope.launch {
            try {
                val result = connectionManager.generateContent(
                    prompt = prompt,
                    systemInstruction = "Keep outputs clean, respectful, SFW, and ready for user review before sending.",
                    maxOutputTokens = 240,
                )
                _state.update { current ->
                    current.copy(
                        ecosystemSlots = current.ecosystemSlots.map {
                            if (it.platform == platform) {
                                when (result) {
                                    is AiGenerationResult.Success -> it.copy(
                                        isGeneratingDraft = false,
                                        preparedDraft = result.text.trim(),
                                        errorNote = null,
                                    )
                                    is AiGenerationResult.Failure -> it.copy(
                                        isGeneratingDraft = false,
                                        errorNote = "${result.error.message} (You can still type or edit manually.)",
                                    )
                                }
                            } else {
                                it
                            }
                        },
                    )
                }
            } catch (_: CancellationException) {
                _state.update { current ->
                    current.copy(
                        ecosystemSlots = current.ecosystemSlots.map {
                            if (it.platform == platform) it.copy(isGeneratingDraft = false) else it
                        },
                    )
                }
            }
        }
    }

    fun requestEcosystemConfirmation(platform: EcosystemPlatform) {
        val slot = _state.value.ecosystemSlots.firstOrNull { it.platform == platform }
        val topicHint = slot?.topicInput?.trim().orEmpty()
        val draft = slot?.preparedDraft?.trim()
            ?.ifBlank { topicHint }
            ?.ifBlank { "NEXIO AI companion update" }
            ?: "NEXIO AI companion update"

        val intentDescription = when (platform) {
            EcosystemPlatform.YOUTUBE -> {
                val url = PhoneActionIntentHelper.resolveYouTubeUrlString(topicHint, draft)
                if (url.contains("/@") || topicHint.startsWith("https://")) {
                    "Open official YouTube link/channel ($url)"
                } else {
                    "Open official YouTube search intent for \"$draft\""
                }
            }
            EcosystemPlatform.INSTAGRAM ->
                "Open Android Share Sheet for Instagram ${slot?.selectedPreset?.label ?: "draft"}"
            EcosystemPlatform.WHATSAPP_TELEGRAM ->
                "Open Android Share Sheet to review & send ${slot?.selectedPreset?.label ?: "message"}"
        }

        _state.update {
            it.copy(
                pendingEcosystemPlatform = platform,
                pendingEcosystemLaunch = PendingEcosystemLaunch(
                    platform = platform,
                    draftText = draft,
                    topicHint = topicHint,
                    intentDescription = intentDescription,
                ),
            )
        }
    }

    fun confirmEcosystemPreview(
        platform: EcosystemPlatform,
        confirmed: Boolean,
        launchResultNote: String? = null,
        succeeded: Boolean = confirmed,
    ) {
        _state.update { current ->
            current.copy(
                pendingEcosystemPlatform = null,
                pendingEcosystemLaunch = null,
                ecosystemSlots = current.ecosystemSlots.map { slot ->
                    if (slot.platform == platform) {
                        if (!confirmed) {
                            slot.copy(
                                lastConfirmedDraft = "Cancelled before external app launch.",
                                lastLaunchSucceeded = true,
                                errorNote = null,
                            )
                        } else if (succeeded) {
                            slot.copy(
                                lastConfirmedDraft = launchResultNote ?: "User-confirmed ${platform.label} intent executed.",
                                lastLaunchSucceeded = true,
                                errorNote = null,
                            )
                        } else {
                            slot.copy(
                                lastConfirmedDraft = null,
                                lastLaunchSucceeded = false,
                                errorNote = launchResultNote ?: "Unable to open compatible app on this device.",
                            )
                        }
                    } else {
                        slot
                    }
                },
            )
        }
    }

    fun clearModuleError() {
        _state.update { it.copy(moduleError = null) }
    }
}
