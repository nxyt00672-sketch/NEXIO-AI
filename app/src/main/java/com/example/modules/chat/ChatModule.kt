package com.example.modules.chat

import com.example.core.ai.AiConversationTurn
import com.example.core.ai.AiError
import com.example.core.ai.AiGenerationResult
import com.example.core.ai.AiTurnRole
import com.example.core.ai.CompanionMode
import com.example.core.ai.ConnectionManager
import com.example.core.ai.SafeContentGuard
import com.example.core.entitlement.EntitlementManager
import com.example.core.entitlement.FeatureGate
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

enum class ChatLanguageMode(
    val label: String,
    val promptHint: String,
) {
    AUTO(
        label = "Auto",
        promptHint = "Match the user's language naturally: reply in Hindi (Devanagari) for Hindi, Hinglish (Roman Hindi + English) for Hinglish, or English for English.",
    ),
    ENGLISH(
        label = "English",
        promptHint = "Reply clearly and concisely in English.",
    ),
    HINDI(
        label = "हिंदी",
        promptHint = "Reply naturally and politely in Hindi (Devanagari script).",
    ),
    HINGLISH(
        label = "Hinglish",
        promptHint = "Reply naturally in conversational Hinglish (Roman script mixing Hindi and English smoothly).",
    ),
}

enum class ChatRole {
    USER,
    ASSISTANT,
    ERROR,
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: ChatRole,
    val text: String,
    val languageLabel: String = "",
    val latencyMs: Long? = null,
    val retryPrompt: String? = null,
    val isLiked: Boolean = false,
    val timestampMillis: Long = System.currentTimeMillis(),
)

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val languageMode: ChatLanguageMode = ChatLanguageMode.AUTO,
    val companionMode: CompanionMode = CompanionMode.NORMAL,
    val isGenerating: Boolean = false,
    val lastError: AiError? = null,
    val moduleError: String? = null,
)

/**
 * Isolated conversational module for NEXIO AI supporting Hindi, English, and Hinglish.
 * Delegates all network calls through [ConnectionManager] so errors or retries never drop
 * the user's stored API connection.
 */
class ChatModule(
    private val connectionManager: ConnectionManager,
    dispatcher: kotlinx.coroutines.CoroutineDispatcher? = null,
    private val onAssistantReply: ((messageId: String, text: String) -> Unit)? = null,
    private val entitlementManager: EntitlementManager? = null,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _state.update {
            it.copy(
                isGenerating = false,
                moduleError = throwable.message ?: "ChatModule isolated error recovered.",
            )
        }
    }

    private val scope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + (dispatcher ?: Dispatchers.Main.immediate) + exceptionHandler)
    }
    private var activeSendJob: Job? = null

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    fun setLanguageMode(mode: ChatLanguageMode) {
        _state.update { it.copy(languageMode = mode) }
    }

    /**
     * Switches between [CompanionMode.NORMAL] and [CompanionMode.GIRLFRIEND].
     * Returns `true` if applied, or `false` if Premium access is required.
     */
    fun setCompanionMode(mode: CompanionMode): Boolean {
        if (mode.requiresPremium && entitlementManager?.hasAccess(FeatureGate.GIRLFRIEND_MODE) == false) {
            _state.update { it.copy(companionMode = CompanionMode.NORMAL) }
            return false
        }
        _state.update { it.copy(companionMode = mode) }
        return true
    }

    fun sendMessage(rawText: String) {
        val prompt = rawText.trim()
        if (prompt.isEmpty() || _state.value.isGenerating) return

        val language = _state.value.languageMode
        val effectiveMode = resolveEffectiveMode()
        val historyTurns = buildHistoryTurns()
        val userMsg = ChatMessage(
            role = ChatRole.USER,
            text = prompt,
            languageLabel = language.label,
        )

        if (SafeContentGuard.containsExplicitOrNsfwRequest(prompt)) {
            val refusalText = SafeContentGuard.buildPoliteRefusalReply(prompt, effectiveMode)
            val replyMsg = ChatMessage(
                role = ChatRole.ASSISTANT,
                text = refusalText,
                languageLabel = language.label,
            )
            _state.update {
                it.copy(
                    messages = it.messages + userMsg + replyMsg,
                    isGenerating = false,
                    lastError = null,
                    moduleError = null,
                )
            }
            runCatching { onAssistantReply?.invoke(replyMsg.id, replyMsg.text) }
            return
        }

        _state.update {
            it.copy(
                messages = it.messages + userMsg,
                isGenerating = true,
                lastError = null,
                moduleError = null,
            )
        }

        executePrompt(
            prompt = prompt,
            historyTurns = historyTurns,
            language = language,
            companionMode = effectiveMode,
        )
    }

    private fun resolveEffectiveMode(): CompanionMode {
        val requested = _state.value.companionMode
        if (requested.requiresPremium && entitlementManager?.hasAccess(FeatureGate.GIRLFRIEND_MODE) == false) {
            _state.update { it.copy(companionMode = CompanionMode.NORMAL) }
            return CompanionMode.NORMAL
        }
        return requested
    }

    fun retryLastPrompt(failedMessage: ChatMessage) {
        val prompt = failedMessage.retryPrompt ?: return
        if (_state.value.isGenerating) return

        val language = _state.value.languageMode
        // Remove the error bubble before retrying
        _state.update {
            it.copy(
                messages = it.messages.filterNot { msg -> msg.id == failedMessage.id },
                isGenerating = true,
                lastError = null,
            )
        }
        val historyTurns = buildHistoryTurns(excludeTrailingUserPrompt = prompt)
        executePrompt(
            prompt = prompt,
            historyTurns = historyTurns,
            language = language,
            companionMode = resolveEffectiveMode(),
        )
    }

    fun stopGeneration() {
        activeSendJob?.cancel()
        activeSendJob = null
        _state.update { it.copy(isGenerating = false) }
    }

    fun clearConversation() {
        activeSendJob?.cancel()
        activeSendJob = null
        _state.update {
            it.copy(
                messages = emptyList(),
                isGenerating = false,
                lastError = null,
                moduleError = null,
            )
        }
    }

    fun clearModuleError() {
        _state.update { it.copy(moduleError = null) }
    }

    fun toggleLikeMessage(messageId: String) {
        _state.update { current ->
            current.copy(
                messages = current.messages.map { msg ->
                    if (msg.id == messageId && msg.role == ChatRole.ASSISTANT) {
                        msg.copy(isLiked = !msg.isLiked)
                    } else {
                        msg
                    }
                },
            )
        }
    }

    private fun executePrompt(
        prompt: String,
        historyTurns: List<AiConversationTurn>,
        language: ChatLanguageMode,
        companionMode: CompanionMode,
    ) {
        activeSendJob?.cancel()
        activeSendJob = scope.launch {
            try {
                val systemInstruction = SafeContentGuard.buildChatSystemInstruction(
                    mode = companionMode,
                    languageHint = language.promptHint,
                )

                when (
                    val result = connectionManager.generateContent(
                        prompt = prompt,
                        systemInstruction = systemInstruction,
                        history = historyTurns,
                        maxOutputTokens = 768,
                    )
                ) {
                    is AiGenerationResult.Success -> {
                        val replyMsg = ChatMessage(
                            role = ChatRole.ASSISTANT,
                            text = result.text,
                            languageLabel = language.label,
                            latencyMs = result.latencyMs,
                        )
                        _state.update {
                            it.copy(
                                messages = it.messages + replyMsg,
                                isGenerating = false,
                                lastError = null,
                            )
                        }
                        runCatching { onAssistantReply?.invoke(replyMsg.id, replyMsg.text) }
                    }
                    is AiGenerationResult.Failure -> {
                        val errMsg = ChatMessage(
                            role = ChatRole.ERROR,
                            text = result.error.message,
                            retryPrompt = prompt,
                        )
                        _state.update {
                            it.copy(
                                messages = it.messages + errMsg,
                                isGenerating = false,
                                lastError = result.error,
                            )
                        }
                    }
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                _state.update { it.copy(isGenerating = false) }
            }
        }
    }

    private fun buildHistoryTurns(excludeTrailingUserPrompt: String? = null): List<AiConversationTurn> {
        val conversational = _state.value.messages
            .filter { it.role == ChatRole.USER || it.role == ChatRole.ASSISTANT }
            .toMutableList()
        if (excludeTrailingUserPrompt != null &&
            conversational.lastOrNull()?.role == ChatRole.USER &&
            conversational.lastOrNull()?.text == excludeTrailingUserPrompt
        ) {
            conversational.removeAt(conversational.lastIndex)
        }
        return conversational
            .takeLast(10)
            .map { msg ->
                AiConversationTurn(
                    role = if (msg.role == ChatRole.USER) AiTurnRole.USER else AiTurnRole.MODEL,
                    text = msg.text,
                )
            }
    }
}
