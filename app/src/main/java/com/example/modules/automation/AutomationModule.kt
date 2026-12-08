package com.example.modules.automation

import com.example.core.ai.AiGenerationResult
import com.example.core.ai.ConnectionManager
import com.example.core.entitlement.FeatureGate
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PhoneControlSlot(
    val id: String,
    val title: String,
    val description: String,
    val requiredPermissionLabel: String,
    val userConfirmedForPreview: Boolean = false,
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

data class EcosystemModuleSlot(
    val platform: EcosystemPlatform,
    val capabilitySummary: String,
    val complianceNote: String,
    val requiredGate: FeatureGate = FeatureGate.ECOSYSTEM_CONNECTORS,
    val lastConfirmedDraft: String? = null,
)

data class AutomationUiState(
    val phoneControlSlots: List<PhoneControlSlot> = defaultPhoneControlSlots(),
    val pendingConfirmationSlotId: String? = null,
    val translationInput: String = "",
    val translationDirection: TranslationDirection = TranslationDirection.TO_HINDI,
    val translationOutput: String = "",
    val isTranslating: Boolean = false,
    val codingPrompt: String = "",
    val codingOutput: String = "",
    val isCodingBusy: Boolean = false,
    val ecosystemSlots: List<EcosystemModuleSlot> = defaultEcosystemSlots(),
    val pendingEcosystemPlatform: EcosystemPlatform? = null,
    val moduleError: String? = null,
)

private fun defaultPhoneControlSlots(): List<PhoneControlSlot> = listOf(
    PhoneControlSlot(
        id = "app_intents",
        title = "Phone Control & App Actions",
        description = "Launch alarms, timers, or settings only via explicit Android Intents after user approval.",
        requiredPermissionLabel = "Explicit Action Confirmation",
    ),
    PhoneControlSlot(
        id = "screen_understanding",
        title = "Screen Context Understanding",
        description = "On-demand screen summary slot. Requires explicit system MediaProjection / Accessibility consent.",
        requiredPermissionLabel = "System Consent Required (Never Bypassed)",
    ),
)

private fun defaultEcosystemSlots(): List<EcosystemModuleSlot> = listOf(
    EcosystemModuleSlot(
        platform = EcosystemPlatform.YOUTUBE,
        capabilitySummary = "Summarize video topics, draft titles/chapters, and open official YouTube intents.",
        complianceNote = "Official YouTube Data API & standard Android Intent · User confirmation required.",
    ),
    EcosystemModuleSlot(
        platform = EcosystemPlatform.INSTAGRAM,
        capabilitySummary = "Caption drafting, reel script ideas, and creator workflow checklists.",
        complianceNote = "Official Share Sheet / Meta Graph scope · No automated scraping.",
    ),
    EcosystemModuleSlot(
        platform = EcosystemPlatform.WHATSAPP_TELEGRAM,
        capabilitySummary = "Draft bilingual Hindi/English/Hinglish replies ready for your review before sending.",
        complianceNote = "Standard Android Share Intent · Explicit user tap required before send.",
    ),
)

/**
 * Modular Automation controller covering Phone Control placeholders, Live Translation,
 * Coding/Dev Assistant, and policy-compliant Ecosystem slots.
 */
class AutomationModule(
    private val connectionManager: ConnectionManager,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _state.update {
            it.copy(
                isTranslating = false,
                isCodingBusy = false,
                moduleError = throwable.message ?: "AutomationModule recovered safely.",
            )
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)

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
        }
    }

    fun requestEcosystemConfirmation(platform: EcosystemPlatform) {
        _state.update { it.copy(pendingEcosystemPlatform = platform) }
    }

    fun confirmEcosystemPreview(platform: EcosystemPlatform, confirmed: Boolean) {
        _state.update { current ->
            current.copy(
                pendingEcosystemPlatform = null,
                ecosystemSlots = current.ecosystemSlots.map { slot ->
                    if (slot.platform == platform) {
                        slot.copy(
                            lastConfirmedDraft = if (confirmed) {
                                "User-confirmed ${platform.label} intent slot armed (no background automation)."
                            } else {
                                null
                            },
                        )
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
