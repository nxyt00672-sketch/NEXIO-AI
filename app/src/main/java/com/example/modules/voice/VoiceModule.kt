package com.example.modules.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.core.ai.AiConversationTurn
import com.example.core.ai.AiError
import com.example.core.ai.AiGenerationResult
import com.example.core.ai.AiTurnRole
import com.example.core.ai.CompanionMode
import com.example.core.ai.ConnectionManager
import com.example.core.ai.ConnectionStatus
import com.example.core.ai.SafeContentGuard
import com.example.core.entitlement.EntitlementManager
import com.example.core.entitlement.FeatureGate
import com.example.modules.character.CharacterExpression
import com.example.modules.character.CharacterGesture
import com.example.modules.character.CharacterModule
import com.example.modules.ownervoice.OwnerVoiceModule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

enum class VoiceLanguage(
    val label: String,
    val bcp47Tag: String,
) {
    HINGLISH("Hinglish (en-IN)", "en-IN"),
    HINDI("Hindi (hi-IN)", "hi-IN"),
    ENGLISH("English (en-US)", "en-US"),
}

enum class LiveSessionPhase(val label: String) {
    IDLE("Idle"),
    CONNECTING("Connecting"),
    LISTENING("Listening"),
    THINKING("Thinking"),
    SPEAKING("Speaking"),
    RECONNECTING("Reconnecting"),
    ERROR("Error"),
}

data class LiveTurn(
    val id: String = UUID.randomUUID().toString(),
    val role: AiTurnRole,
    val text: String,
    val timestampMillis: Long = System.currentTimeMillis(),
)

data class VoiceUiState(
    val isListening: Boolean = false,
    val isThinking: Boolean = false,
    val isSpeaking: Boolean = false,
    val liveSessionActive: Boolean = false,
    val liveNativeAudioActive: Boolean = false,
    val liveModelId: String = "",
    val firstAudioLatencyMs: Long? = null,
    val liveDailyQuotaReached: Boolean = false,
    val companionMode: CompanionMode = CompanionMode.NORMAL,
    val systemAudioCaptureEnabled: Boolean = false,
    val systemAudioConsentGranted: Boolean = false,
    val sessionPhase: LiveSessionPhase = LiveSessionPhase.IDLE,
    val reconnectAttempt: Int = 0,
    val maxReconnectAttempts: Int = 3,
    val continuousTurnMode: Boolean = true,
    val liveTurns: List<LiveTurn> = emptyList(),
    val isRecognizerAvailable: Boolean = true,
    val hasMicPermission: Boolean = false,
    val ttsReady: Boolean = false,
    val selectedVoiceName: String? = null,
    val autoSpeakReplies: Boolean = true,
    val chatAutoSpeakEnabled: Boolean = false,
    val activeChatMessageIdSpeaking: String? = null,
    val wakeWordEnabled: Boolean = false,
    val wakeWordNote: String = "Always-on \"Hello NEXIO\" requires an on-device keyword model and mic service.",
    val selectedLanguage: VoiceLanguage = VoiceLanguage.HINGLISH,
    val partialTranscript: String = "",
    val lastTranscript: String = "",
    val lastReply: String = "",
    val inputAmplitude: Float = 0f,
    val outputAmplitude: Float = 0f,
    val audioFilter: AudioFilterState = AudioFilterState(),
    val statusNote: String = "Tap Start Live to speak",
    val moduleError: String? = null,
)

/**
 * Real-time Gemini Live API native-audio & on-demand Chat TTS Voice module:
 * - Primary Live Mode uses [LiveAudioTransport] (`BidiGenerateContent` WebSocket + native-audio models)
 *   streaming 16 kHz filtered mic/system-audio PCM in and 24 kHz warm voice PCM out with instant barge-in.
 * - Enforces Free tier daily Live quota and Premium gating for Unlimited Live, Girlfriend mode,
 *   and Video/System-Audio playback capture.
 * - Preserves on-demand Chat Reply TTS (`speakChatMessage`) and typed fallback prompts cleanly.
 */
class VoiceModule(
    context: Context,
    private val connectionManager: ConnectionManager,
    private val characterModule: CharacterModule,
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val enablePlatformSpeechApis: Boolean = true,
    private val reconnectBaseDelayMs: Long = 400L,
    private val ownerVoiceModule: OwnerVoiceModule? = null,
    val audioFilterEngine: AudioFilterEngine = AudioFilterEngine(),
    private val entitlementManager: EntitlementManager? = null,
    liveTransport: LiveAudioTransport? = null,
    liveAudioDevice: LiveAudioDevice? = null,
    private val deviceSdkInt: Int = Build.VERSION.SDK_INT,
) {
    private val appContext = context.applicationContext

    private val activeLiveTransport: LiveAudioTransport? =
        liveTransport ?: if (enablePlatformSpeechApis) GeminiLiveAudioClient() else null

    private val activeAudioDevice: LiveAudioDevice? =
        liveAudioDevice ?: if (enablePlatformSpeechApis) AndroidLiveAudioDevice(appContext, audioFilterEngine) else null

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        characterModule.stopLipSyncAnimation()
        activeAudioDevice?.stopAll()
        activeLiveTransport?.disconnect()
        _state.update {
            it.copy(
                isListening = false,
                isThinking = false,
                isSpeaking = false,
                liveSessionActive = false,
                liveNativeAudioActive = false,
                sessionPhase = LiveSessionPhase.ERROR,
                moduleError = throwable.message ?: "VoiceModule recovered from an unexpected fault.",
            )
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatcher + exceptionHandler)
    private var activeQueryJob: Job? = null
    private var liveConnectJob: Job? = null
    private var liveEventsJob: Job? = null
    private var liveQuotaTickerJob: Job? = null
    private var rearmListeningJob: Job? = null

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null

    private var consecutiveBargeInFrames = 0
    private var lastTurnInputSentAtMs = 0L
    private var lastInputAmpUpdateMs = 0L
    private var lastOutputAmpUpdateMs = 0L

    @Volatile
    private var overlayServiceOwnsLive = false

    private val _state = MutableStateFlow(
        VoiceUiState(
            isRecognizerAvailable = if (enablePlatformSpeechApis) {
                runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)
            } else {
                false
            },
            audioFilter = audioFilterEngine.state.value,
        ),
    )
    val state: StateFlow<VoiceUiState> = _state.asStateFlow()

    init {
        scope.launch {
            audioFilterEngine.state.collect { filterState ->
                _state.update { it.copy(audioFilter = filterState) }
            }
        }
        activeAudioDevice?.setOutputRmsListener { amp ->
            val now = System.currentTimeMillis()
            if (amp == 0f || now - lastOutputAmpUpdateMs >= 32L) {
                lastOutputAmpUpdateMs = now
                _state.update { it.copy(outputAmplitude = amp) }
            }
        }
    }

    fun setOverlayServiceOwnsLive(owned: Boolean) {
        overlayServiceOwnsLive = owned
    }

    fun isOverlayServiceOwningLive(): Boolean = overlayServiceOwnsLive

    private var ttsInitialized = false
    private var pendingSpeakClean: String? = null
    private var pendingSpeakChatId: String? = null

    fun setCompanionMode(mode: CompanionMode): Boolean {
        if (mode.requiresPremium && entitlementManager?.hasAccess(FeatureGate.GIRLFRIEND_MODE) == false) {
            _state.update { it.copy(companionMode = CompanionMode.NORMAL) }
            return false
        }
        val changed = _state.value.companionMode != mode
        _state.update { it.copy(companionMode = mode) }
        if (changed && _state.value.liveSessionActive && _state.value.liveNativeAudioActive) {
            // Re-apply Live setup cleanly if switched mid-session
            stopLiveSession()
            startLiveSession()
        }
        return true
    }

    fun setSystemAudioCaptureEnabled(enabled: Boolean): Boolean {
        if (enabled && entitlementManager?.hasAccess(FeatureGate.VIDEO_SYSTEM_AUDIO) == false) {
            _state.update {
                it.copy(
                    systemAudioCaptureEnabled = false,
                    statusNote = "Video & system-audio listening requires Premium.",
                )
            }
            return false
        }
        if (enabled && deviceSdkInt < Build.VERSION_CODES.Q) {
            _state.update {
                it.copy(
                    systemAudioCaptureEnabled = false,
                    moduleError = "System-audio capture requires Android 10 or newer.",
                )
            }
            return false
        }
        _state.update {
            it.copy(
                systemAudioCaptureEnabled = enabled,
                statusNote = if (enabled) {
                    "Video & system-audio listening enabled for Live mode."
                } else {
                    "Microphone-only Live listening."
                },
            )
        }
        if (!enabled) {
            NexioMediaCaptureService.stop(appContext)
        } else if (_state.value.liveSessionActive && _state.value.liveNativeAudioActive && MediaCaptureConsentHolder.hasConsent()) {
            NexioMediaCaptureService.start(appContext)
            startLiveMicAndSystemAudioCapture()
        }
        return true
    }

    fun onSystemAudioConsentResult(resultCode: Int, data: Intent?) {
        val granted = resultCode == android.app.Activity.RESULT_OK && data != null
        if (granted) {
            MediaCaptureConsentHolder.setConsent(resultCode, data)
            _state.update {
                it.copy(
                    systemAudioConsentGranted = true,
                    systemAudioCaptureEnabled = true,
                    moduleError = null,
                    statusNote = "System audio permission granted. Start Live to listen together.",
                )
            }
            if (_state.value.liveSessionActive && _state.value.liveNativeAudioActive) {
                NexioMediaCaptureService.start(appContext)
                startLiveMicAndSystemAudioCapture()
            }
        } else {
            MediaCaptureConsentHolder.clear()
            _state.update {
                it.copy(
                    systemAudioConsentGranted = false,
                    systemAudioCaptureEnabled = false,
                    statusNote = "System audio permission cancelled.",
                )
            }
        }
    }

    private fun ensureTtsInitialized() {
        if (!enablePlatformSpeechApis || ttsInitialized) return
        ttsInitialized = true
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                val ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    applyTtsLocale(_state.value.selectedLanguage)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            scope.launch {
                                _state.update {
                                    it.copy(
                                        isSpeaking = true,
                                        sessionPhase = if (it.liveSessionActive) LiveSessionPhase.SPEAKING else it.sessionPhase,
                                        statusNote = if (it.liveSessionActive) "NEXIO is speaking..." else it.statusNote,
                                    )
                                }
                                characterModule.startLipSyncAnimation()
                            }
                        }

                        override fun onDone(utteranceId: String?) {
                            scope.launch {
                                handleSpeechPlaybackFinished(completedCleanly = true)
                            }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            scope.launch {
                                handleSpeechPlaybackFinished(completedCleanly = false)
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            scope.launch {
                                handleSpeechPlaybackFinished(completedCleanly = false)
                            }
                        }
                    })
                } else {
                    runCatching { tts?.shutdown() }
                    tts = null
                    ttsInitialized = false
                    pendingSpeakClean = null
                    pendingSpeakChatId = null
                }
                _state.update { it.copy(ttsReady = ready) }
                if (ready) {
                    val queuedText = pendingSpeakClean
                    val queuedId = pendingSpeakChatId
                    pendingSpeakClean = null
                    pendingSpeakChatId = null
                    if (!queuedText.isNullOrBlank()) {
                        scope.launch {
                            speakTextInternal(clean = queuedText, fromChatMessageId = queuedId)
                        }
                    }
                }
            }
        }.onFailure {
            tts = null
            ttsInitialized = false
            pendingSpeakClean = null
            pendingSpeakChatId = null
        }
    }

    private fun handleSpeechPlaybackFinished(completedCleanly: Boolean) {
        val current = _state.value
        val nextExpr = if (current.liveSessionActive) {
            CharacterExpression.LISTENING
        } else {
            CharacterExpression.FRIENDLY
        }
        characterModule.stopLipSyncAnimation(returnExpression = nextExpr)
        if (current.liveSessionActive) {
            _state.update {
                it.copy(
                    isSpeaking = false,
                    activeChatMessageIdSpeaking = null,
                    sessionPhase = LiveSessionPhase.LISTENING,
                    statusNote = if (completedCleanly) "Listening..." else "Voice playback finished. Listening...",
                )
            }
            if (!current.liveNativeAudioActive &&
                current.continuousTurnMode &&
                current.hasMicPermission &&
                current.isRecognizerAvailable &&
                enablePlatformSpeechApis
            ) {
                scheduleRearmListening(delayMs = 350L)
            }
        } else {
            _state.update {
                it.copy(
                    isSpeaking = false,
                    activeChatMessageIdSpeaking = null,
                    sessionPhase = LiveSessionPhase.IDLE,
                    statusNote = if (completedCleanly) "Ready" else "Voice playback finished",
                )
            }
        }
    }

    private fun scheduleRearmListening(delayMs: Long) {
        rearmListeningJob?.cancel()
        rearmListeningJob = scope.launch {
            delay(delayMs)
            val snap = _state.value
            if (snap.liveSessionActive &&
                !snap.liveNativeAudioActive &&
                !snap.isThinking &&
                !snap.isSpeaking &&
                snap.hasMicPermission &&
                snap.isRecognizerAvailable
            ) {
                startListeningInternal(fromLiveSession = true)
            }
        }
    }

    fun updateMicPermission(granted: Boolean) {
        val wasListening = _state.value.isListening
        if (!granted) {
            rearmListeningJob?.cancel()
            rearmListeningJob = null
            if (_state.value.liveNativeAudioActive) {
                activeAudioDevice?.stopAll()
            } else if (enablePlatformSpeechApis && wasListening) {
                runCatching { speechRecognizer?.stopListening() }
            }
            if (wasListening) {
                characterModule.setExpression(
                    if (_state.value.liveSessionActive) CharacterExpression.LISTENING else CharacterExpression.FRIENDLY,
                )
            }
        }
        _state.update { current ->
            current.copy(
                hasMicPermission = granted,
                isListening = if (granted) current.isListening else false,
                partialTranscript = if (granted) current.partialTranscript else "",
                statusNote = if (!granted && wasListening) {
                    "Microphone permission revoked. Grant mic access to resume voice input."
                } else {
                    current.statusNote
                },
            )
        }
        if (granted && _state.value.liveSessionActive && _state.value.liveNativeAudioActive) {
            startLiveMicAndSystemAudioCapture()
        }
    }

    /**
     * Releases transient mic/audio/WebSocket resources when app enters background without
     * losing conversation turns or the Gemini API connection.
     */
    fun onAppBackgrounded() {
        if (overlayServiceOwnsLive && _state.value.liveSessionActive) {
            return
        }
        liveConnectJob?.cancel()
        liveConnectJob = null
        liveEventsJob?.cancel()
        liveEventsJob = null
        liveQuotaTickerJob?.cancel()
        liveQuotaTickerJob = null
        activeQueryJob?.cancel()
        activeQueryJob = null
        rearmListeningJob?.cancel()
        rearmListeningJob = null

        pendingSpeakClean = null
        pendingSpeakChatId = null
        activeAudioDevice?.stopAll()
        activeLiveTransport?.disconnect()
        if (enablePlatformSpeechApis) {
            runCatching { speechRecognizer?.cancel() }
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
            runCatching { tts?.stop() }
            NexioMediaCaptureService.stop(appContext)
        }
        audioFilterEngine.resetSessionBuffers()
        characterModule.stopLipSyncAnimation()

        val hadLiveOrActive = _state.value.liveSessionActive ||
            _state.value.isListening ||
            _state.value.isThinking ||
            _state.value.isSpeaking

        _state.update { current ->
            current.copy(
                liveSessionActive = false,
                liveNativeAudioActive = false,
                sessionPhase = LiveSessionPhase.IDLE,
                isListening = false,
                isThinking = false,
                isSpeaking = false,
                activeChatMessageIdSpeaking = null,
                reconnectAttempt = 0,
                partialTranscript = "",
                inputAmplitude = 0f,
                outputAmplitude = 0f,
                statusNote = if (hadLiveOrActive) {
                    "Paused in background · Tap Start Live"
                } else {
                    current.statusNote
                },
            )
        }
    }

    fun setAudioFilterEnabled(enabled: Boolean) {
        audioFilterEngine.setEnabled(enabled)
        _state.update {
            it.copy(
                statusNote = if (enabled) {
                    "10 ms noise & clarity filter enabled."
                } else {
                    "10 ms audio filter bypassed."
                },
            )
        }
    }

    fun setNoiseFilterMode(mode: NoiseFilterMode) {
        audioFilterEngine.setMode(mode)
        _state.update {
            it.copy(
                statusNote = if (mode == NoiseFilterMode.OFF) {
                    "10 ms audio filter bypassed."
                } else {
                    "Audio filter set to ${mode.label} (10 ms frames)."
                },
            )
        }
    }

    fun clearAudioFilterError() {
        audioFilterEngine.clearError()
    }

    fun setChatAutoSpeakEnabled(enabled: Boolean) {
        _state.update { it.copy(chatAutoSpeakEnabled = enabled) }
        if (!enabled && _state.value.activeChatMessageIdSpeaking != null) {
            stopSpeaking()
        }
    }

    fun setLanguage(language: VoiceLanguage) {
        _state.update { it.copy(selectedLanguage = language) }
        applyTtsLocale(language)
    }

    fun setAutoSpeakReplies(enabled: Boolean) {
        _state.update { it.copy(autoSpeakReplies = enabled) }
    }

    fun setContinuousTurnMode(enabled: Boolean) {
        _state.update { it.copy(continuousTurnMode = enabled) }
    }

    fun clearLiveHistory() {
        _state.update {
            it.copy(
                liveTurns = emptyList(),
                lastTranscript = "",
                lastReply = "",
                firstAudioLatencyMs = null,
            )
        }
    }

    fun toggleWakeWordPlaceholder(enabled: Boolean) {
        _state.update {
            it.copy(
                wakeWordEnabled = enabled,
                statusNote = if (enabled) {
                    "\"Hello NEXIO\" wake-word slot armed (foreground mic service required for background trigger)."
                } else {
                    "Wake-word listener disarmed."
                },
            )
        }
    }

    /**
     * Live Mode entry point:
     * Opens a Gemini Live API (`BidiGenerateContent`) native-audio WebSocket stream when a live transport
     * is available, streams mic/system-audio PCM in, and plays streamed warm audio out with barge-in.
     * Falls back seamlessly for test harnesses when no WebSocket transport is configured.
     */
    fun startLiveSession() {
        val current = _state.value
        if (current.liveSessionActive &&
            (current.sessionPhase == LiveSessionPhase.CONNECTING ||
                current.sessionPhase == LiveSessionPhase.LISTENING ||
                current.sessionPhase == LiveSessionPhase.THINKING ||
                current.sessionPhase == LiveSessionPhase.SPEAKING ||
                current.sessionPhase == LiveSessionPhase.RECONNECTING)
        ) {
            return
        }

        if (entitlementManager != null && !entitlementManager.canStartLiveSession()) {
            _state.update {
                it.copy(
                    liveSessionActive = false,
                    liveNativeAudioActive = false,
                    liveDailyQuotaReached = true,
                    sessionPhase = LiveSessionPhase.IDLE,
                    moduleError = null,
                    statusNote = "Daily Free Live limit reached. Enter license code for Unlimited Live.",
                )
            }
            return
        }

        liveConnectJob?.cancel()
        liveEventsJob?.cancel()
        liveQuotaTickerJob?.cancel()
        activeQueryJob?.cancel()
        rearmListeningJob?.cancel()
        stopSpeakingInternal(resetPhase = false)

        characterModule.setExpression(CharacterExpression.THINKING)
        _state.update {
            it.copy(
                liveSessionActive = true,
                liveNativeAudioActive = false,
                liveDailyQuotaReached = false,
                sessionPhase = LiveSessionPhase.CONNECTING,
                reconnectAttempt = 0,
                isListening = false,
                isThinking = false,
                isSpeaking = false,
                moduleError = null,
                statusNote = "Connecting Live voice…",
            )
        }

        liveConnectJob = scope.launch {
            try {
                if (!ensureLiveConnectionWithBackoff(contextLabel = "Live session")) {
                    return@launch
                }
                val snap = _state.value
                if (!snap.liveSessionActive) return@launch

                val transport = activeLiveTransport
                if (transport != null) {
                    val apiKey = connectionManager.currentApiKeyOrNull()
                    if (apiKey.isNullOrBlank()) {
                        stopLiveSessionWithError("API Key Required: paste your personal Gemini API key in Settings.")
                        return@launch
                    }

                    val effectiveMode = resolveEffectiveCompanionMode()
                    val systemInstruction = SafeContentGuard.buildLiveVoiceSystemInstruction(
                        mode = effectiveMode,
                        languageLabel = snap.selectedLanguage.label,
                        userProfileContext = connectionManager.userProfileContextNote(),
                    )
                    val candidates = connectionManager.state.value.discoveredLiveModels +
                        LiveAudioTransport.DEFAULT_NATIVE_AUDIO_MODELS

                    val connectResult = transport.connect(
                        apiKey = apiKey,
                        candidateModels = candidates,
                        systemInstruction = systemInstruction,
                        voiceName = LiveAudioTransport.DEFAULT_WARM_FEMALE_VOICE,
                    )

                    if (!_state.value.liveSessionActive) {
                        transport.disconnect()
                        return@launch
                    }

                    connectResult.onSuccess { connectedModel ->
                        observeLiveTransportEvents(transport)
                        startFreeDailyQuotaTicker()

                        _state.update {
                            it.copy(
                                liveNativeAudioActive = true,
                                liveModelId = connectedModel,
                                sessionPhase = LiveSessionPhase.LISTENING,
                                reconnectAttempt = 0,
                                statusNote = if (it.hasMicPermission) {
                                    "Live active · Speak anytime (barge-in on)"
                                } else {
                                    "Live connected · Grant mic or type prompt"
                                },
                            )
                        }
                        characterModule.setExpression(CharacterExpression.LISTENING)
                        if (_state.value.hasMicPermission) {
                            startLiveMicAndSystemAudioCapture()
                        }
                    }.onFailure { err ->
                        stopLiveSessionWithError(
                            err.message ?: "Unable to open Gemini Live native-audio stream.",
                        )
                    }
                } else {
                    startFreeDailyQuotaTicker()
                    if (snap.hasMicPermission && snap.isRecognizerAvailable && enablePlatformSpeechApis) {
                        startListeningInternal(fromLiveSession = true)
                    } else {
                        characterModule.setExpression(CharacterExpression.LISTENING)
                        _state.update {
                            it.copy(
                                sessionPhase = LiveSessionPhase.LISTENING,
                                reconnectAttempt = 0,
                                statusNote = if (!it.hasMicPermission) {
                                    "Live session ready. Grant mic permission or type a prompt below."
                                } else {
                                    "Live session connected. Ready for voice or typed prompts."
                                },
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Handled by stopLiveSession
            }
        }
    }

    private fun observeLiveTransportEvents(transport: LiveAudioTransport) {
        liveEventsJob?.cancel()
        liveEventsJob = scope.launch {
            transport.events.collect { event ->
                if (!_state.value.liveSessionActive) return@collect
                when (event) {
                    is LiveServerEvent.SetupComplete -> {
                        _state.update {
                            it.copy(
                                liveModelId = event.modelId,
                                liveNativeAudioActive = true,
                            )
                        }
                    }

                    is LiveServerEvent.AudioChunk -> {
                        val firstAudioMs = if (lastTurnInputSentAtMs > 0L) {
                            (System.currentTimeMillis() - lastTurnInputSentAtMs).coerceAtLeast(1L).also {
                                lastTurnInputSentAtMs = 0L
                            }
                        } else {
                            _state.value.firstAudioLatencyMs
                        }
                        activeAudioDevice?.enqueueOutputAudio(event.pcmBytes, event.sampleRateHz)
                        characterModule.startLipSyncAnimation()
                        _state.update {
                            it.copy(
                                isSpeaking = true,
                                isThinking = false,
                                firstAudioLatencyMs = firstAudioMs,
                                sessionPhase = LiveSessionPhase.SPEAKING,
                                statusNote = "NEXIO speaking · Speak anytime to interrupt",
                            )
                        }
                    }

                    is LiveServerEvent.InputTranscript -> {
                        lastTurnInputSentAtMs = System.currentTimeMillis()
                        if (SafeContentGuard.containsExplicitOrNsfwRequest(event.text)) {
                            activeAudioDevice?.flushOutputAudio()
                        }
                        appendOrMergeLiveTurn(role = AiTurnRole.USER, chunkText = event.text)
                    }

                    is LiveServerEvent.OutputTranscript -> {
                        appendOrMergeLiveTurn(role = AiTurnRole.MODEL, chunkText = event.text)
                    }

                    LiveServerEvent.Interrupted -> {
                        handleBargeInFlush(reason = "Listening...")
                    }

                    LiveServerEvent.TurnComplete -> {
                        characterModule.stopLipSyncAnimation(returnExpression = CharacterExpression.LISTENING)
                        _state.update {
                            it.copy(
                                isSpeaking = false,
                                isThinking = false,
                                outputAmplitude = 0f,
                                sessionPhase = LiveSessionPhase.LISTENING,
                                statusNote = "Listening...",
                            )
                        }
                    }

                    is LiveServerEvent.Error -> {
                        activeAudioDevice?.flushOutputAudio()
                        characterModule.setExpression(CharacterExpression.ALERT)
                        _state.update {
                            it.copy(
                                isSpeaking = false,
                                isThinking = false,
                                outputAmplitude = 0f,
                                moduleError = event.message,
                                sessionPhase = LiveSessionPhase.ERROR,
                                statusNote = event.message,
                            )
                        }
                    }

                    is LiveServerEvent.Closed -> {
                        if (!event.wasClean && _state.value.liveSessionActive) {
                            attemptLiveTransportReconnect(transport, event.reason)
                        }
                    }
                }
            }
        }
    }

    private fun attemptLiveTransportReconnect(
        transport: LiveAudioTransport,
        closeReason: String,
    ) {
        liveConnectJob?.cancel()
        liveConnectJob = scope.launch {
            activeAudioDevice?.flushOutputAudio()
            characterModule.stopLipSyncAnimation()
            _state.update {
                it.copy(
                    isSpeaking = false,
                    outputAmplitude = 0f,
                )
            }
            val maxAttempts = _state.value.maxReconnectAttempts
            for (attempt in 1..maxAttempts) {
                if (!_state.value.liveSessionActive) return@launch
                _state.update {
                    it.copy(
                        sessionPhase = LiveSessionPhase.RECONNECTING,
                        reconnectAttempt = attempt,
                        statusNote = "Reconnecting Live ($attempt/$maxAttempts)…",
                    )
                }
                delay(reconnectBaseDelayMs * (1L shl (attempt - 1)))
                if (!_state.value.liveSessionActive) return@launch

                val apiKey = connectionManager.currentApiKeyOrNull() ?: break
                val effectiveMode = resolveEffectiveCompanionMode()
                val systemInstruction = SafeContentGuard.buildLiveVoiceSystemInstruction(
                    mode = effectiveMode,
                    languageLabel = _state.value.selectedLanguage.label,
                    userProfileContext = connectionManager.userProfileContextNote(),
                )
                val candidates = connectionManager.state.value.discoveredLiveModels +
                    LiveAudioTransport.DEFAULT_NATIVE_AUDIO_MODELS

                val reconnected = transport.connect(
                    apiKey = apiKey,
                    candidateModels = candidates,
                    systemInstruction = systemInstruction,
                    voiceName = LiveAudioTransport.DEFAULT_WARM_FEMALE_VOICE,
                )
                if (reconnected.isSuccess && _state.value.liveSessionActive) {
                    observeLiveTransportEvents(transport)
                    _state.update {
                        it.copy(
                            liveNativeAudioActive = true,
                            liveModelId = reconnected.getOrDefault(it.liveModelId),
                            sessionPhase = LiveSessionPhase.LISTENING,
                            reconnectAttempt = 0,
                            statusNote = "Reconnected · Listening",
                        )
                    }
                    if (_state.value.hasMicPermission && !_state.value.isListening) {
                        startLiveMicAndSystemAudioCapture()
                    }
                    return@launch
                }
            }
            stopLiveSessionWithError(closeReason.ifBlank { "Live connection dropped. Tap Start Live to retry." })
        }
    }

    private fun appendOrMergeLiveTurn(role: AiTurnRole, chunkText: String) {
        val clean = chunkText.trim()
        if (clean.isEmpty()) return
        _state.update { current ->
            val existing = current.liveTurns.toMutableList()
            val last = existing.lastOrNull()
            if (last != null && last.role == role) {
                val merged = if (last.text.endsWith(clean)) {
                    last.text
                } else {
                    "${last.text} $clean".trim()
                }
                existing[existing.lastIndex] = last.copy(text = merged)
            } else {
                existing.add(LiveTurn(role = role, text = clean))
            }
            val latestReply = if (role == AiTurnRole.MODEL) existing.last().text else current.lastReply
            val latestInput = if (role == AiTurnRole.USER) existing.last().text else current.lastTranscript
            current.copy(
                liveTurns = existing.takeLast(20),
                lastReply = latestReply,
                lastTranscript = latestInput,
            )
        }
    }

    private fun startLiveMicAndSystemAudioCapture() {
        val useSystemAudio = _state.value.systemAudioCaptureEnabled &&
            (entitlementManager?.hasAccess(FeatureGate.VIDEO_SYSTEM_AUDIO) != false) &&
            MediaCaptureConsentHolder.hasConsent()

        if (useSystemAudio) {
            NexioMediaCaptureService.start(appContext)
        }

        consecutiveBargeInFrames = 0
        activeAudioDevice?.startCapture(
            useSystemAudioCapture = useSystemAudio,
            onPcmChunk = { pcmBytes, rmsEnergy ->
                if (!_state.value.liveSessionActive || !_state.value.liveNativeAudioActive) return@startCapture

                val nowMs = System.currentTimeMillis()
                if (nowMs - lastInputAmpUpdateMs >= 32L) {
                    lastInputAmpUpdateMs = nowMs
                    val normalizedAmp = (rmsEnergy / 6_500f).coerceIn(0f, 1f)
                    _state.update { it.copy(inputAmplitude = normalizedAmp) }
                }

                // Fast local barge-in: if user starts speaking clearly while NEXIO is talking, flush audio immediately
                if (_state.value.isSpeaking) {
                    if (rmsEnergy >= LOCAL_BARGE_IN_RMS_THRESHOLD) {
                        consecutiveBargeInFrames++
                        if (consecutiveBargeInFrames >= LOCAL_BARGE_IN_FRAMES_REQUIRED) {
                            consecutiveBargeInFrames = 0
                            handleBargeInFlush(reason = "Listening...")
                        }
                    } else {
                        consecutiveBargeInFrames = 0
                    }
                } else {
                    consecutiveBargeInFrames = 0
                }

                activeLiveTransport?.sendAudioChunk(pcmBytes)
            },
            onError = { errMsg ->
                _state.update {
                    it.copy(
                        isListening = false,
                        moduleError = errMsg,
                    )
                }
            },
        )
        _state.update {
            it.copy(
                isListening = true,
                sessionPhase = if (it.isSpeaking) LiveSessionPhase.SPEAKING else LiveSessionPhase.LISTENING,
            )
        }
    }

    private fun handleBargeInFlush(reason: String) {
        activeAudioDevice?.flushOutputAudio()
        characterModule.stopLipSyncAnimation(returnExpression = CharacterExpression.LISTENING)
        _state.update {
            if (!it.liveSessionActive) it else it.copy(
                isSpeaking = false,
                isThinking = false,
                isListening = it.hasMicPermission,
                sessionPhase = LiveSessionPhase.LISTENING,
                statusNote = reason,
            )
        }
    }

    private fun startFreeDailyQuotaTicker() {
        liveQuotaTickerJob?.cancel()
        val manager = entitlementManager ?: return
        if (manager.state.value.isPro) return
        liveQuotaTickerJob = scope.launch {
            while (isActive && _state.value.liveSessionActive) {
                delay(1_000L)
                if (!_state.value.liveSessionActive) break
                if (manager.state.value.isPro) break
                val stillAllowed = manager.consumeLiveSeconds(1)
                if (!stillAllowed) {
                    stopLiveSession()
                    _state.update {
                        it.copy(
                            liveDailyQuotaReached = true,
                            statusNote = "Daily Free Live limit reached. Enter license code for Unlimited Live.",
                        )
                    }
                    break
                }
            }
        }
    }

    private fun stopLiveSessionWithError(message: String) {
        liveEventsJob?.cancel()
        liveEventsJob = null
        liveQuotaTickerJob?.cancel()
        liveQuotaTickerJob = null
        activeAudioDevice?.stopAll()
        activeLiveTransport?.disconnect()
        if (enablePlatformSpeechApis) {
            NexioMediaCaptureService.stop(appContext)
        }
        characterModule.stopLipSyncAnimation(returnExpression = CharacterExpression.ALERT)
        _state.update {
            it.copy(
                liveSessionActive = false,
                liveNativeAudioActive = false,
                isListening = false,
                isThinking = false,
                isSpeaking = false,
                sessionPhase = LiveSessionPhase.ERROR,
                statusNote = message,
            )
        }
    }

    private fun resolveEffectiveCompanionMode(): CompanionMode {
        val requested = _state.value.companionMode
        if (requested.requiresPremium && entitlementManager?.hasAccess(FeatureGate.GIRLFRIEND_MODE) == false) {
            _state.update { it.copy(companionMode = CompanionMode.NORMAL) }
            return CompanionMode.NORMAL
        }
        return requested
    }

    /**
     * Interrupts any in-flight NEXIO response, Live audio playback, or TTS playback without tearing down the Live Session.
     */
    fun interruptAssistant() {
        liveConnectJob?.cancel()
        liveConnectJob = null
        activeQueryJob?.cancel()
        activeQueryJob = null
        rearmListeningJob?.cancel()
        rearmListeningJob = null
        activeAudioDevice?.flushOutputAudio()
        stopSpeakingInternal(resetPhase = false)

        val current = _state.value
        if (current.liveSessionActive) {
            _state.update {
                it.copy(
                    isThinking = false,
                    isSpeaking = false,
                    reconnectAttempt = 0,
                    sessionPhase = LiveSessionPhase.LISTENING,
                    statusNote = "Interrupted. Listening...",
                )
            }
            if (current.liveNativeAudioActive) {
                characterModule.setExpression(CharacterExpression.LISTENING)
            } else if (current.hasMicPermission && current.isRecognizerAvailable && enablePlatformSpeechApis) {
                startListeningInternal(fromLiveSession = true)
            } else {
                characterModule.setExpression(CharacterExpression.LISTENING)
            }
        } else {
            characterModule.setExpression(CharacterExpression.FRIENDLY)
            _state.update {
                it.copy(
                    isThinking = false,
                    isSpeaking = false,
                    sessionPhase = LiveSessionPhase.IDLE,
                    statusNote = "Response interrupted.",
                )
            }
        }
    }

    /**
     * Cleanly terminates the active Live Conversation session, stopping mic, WebSocket & audio playback safely.
     */
    fun stopLiveSession() {
        liveConnectJob?.cancel()
        liveConnectJob = null
        liveEventsJob?.cancel()
        liveEventsJob = null
        liveQuotaTickerJob?.cancel()
        liveQuotaTickerJob = null
        activeQueryJob?.cancel()
        activeQueryJob = null
        rearmListeningJob?.cancel()
        rearmListeningJob = null

        activeAudioDevice?.stopAll()
        activeLiveTransport?.disconnect()
        if (enablePlatformSpeechApis) {
            runCatching { speechRecognizer?.cancel() }
            NexioMediaCaptureService.stop(appContext)
        }
        audioFilterEngine.resetSessionBuffers()
        stopSpeakingInternal(resetPhase = false)
        characterModule.setExpression(CharacterExpression.FRIENDLY)

        _state.update {
            it.copy(
                liveSessionActive = false,
                liveNativeAudioActive = false,
                sessionPhase = LiveSessionPhase.IDLE,
                isListening = false,
                isThinking = false,
                isSpeaking = false,
                activeChatMessageIdSpeaking = null,
                reconnectAttempt = 0,
                partialTranscript = "",
                inputAmplitude = 0f,
                outputAmplitude = 0f,
                statusNote = "Live session stopped",
            )
        }
    }

    fun toggleListening() {
        if (_state.value.isListening) {
            stopListening()
        } else {
            startListening()
        }
    }

    fun startListening() {
        if (_state.value.liveSessionActive && _state.value.liveNativeAudioActive) {
            if (_state.value.hasMicPermission) {
                startLiveMicAndSystemAudioCapture()
            }
            return
        }
        startListeningInternal(fromLiveSession = _state.value.liveSessionActive)
    }

    private fun startListeningInternal(fromLiveSession: Boolean) {
        if (_state.value.isListening) return
        if (!_state.value.hasMicPermission) {
            _state.update {
                it.copy(
                    sessionPhase = if (fromLiveSession) LiveSessionPhase.LISTENING else LiveSessionPhase.IDLE,
                    statusNote = "Microphone permission is required before starting voice input.",
                )
            }
            return
        }

        val available = if (enablePlatformSpeechApis) {
            runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)
        } else {
            false
        }

        if (!available) {
            _state.update {
                it.copy(
                    isRecognizerAvailable = false,
                    sessionPhase = if (fromLiveSession) LiveSessionPhase.LISTENING else LiveSessionPhase.IDLE,
                    statusNote = "Use Start Live for Gemini native-audio voice or type below.",
                )
            }
            return
        }

        stopSpeakingInternal(resetPhase = false)
        runCatching {
            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
                    setRecognitionListener(createRecognitionListener())
                }
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, _state.value.selectedLanguage.bcp47Tag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            speechRecognizer?.startListening(intent)
            characterModule.setExpression(CharacterExpression.LISTENING)
            characterModule.triggerGesture(CharacterGesture.ATTENTIVE_NOD)
            _state.update {
                it.copy(
                    isListening = true,
                    sessionPhase = LiveSessionPhase.LISTENING,
                    partialTranscript = "",
                    statusNote = "Listening (${it.selectedLanguage.label})...",
                    moduleError = null,
                )
            }
        }.onFailure { err ->
            _state.update {
                it.copy(
                    isListening = false,
                    sessionPhase = if (fromLiveSession) LiveSessionPhase.LISTENING else LiveSessionPhase.IDLE,
                    moduleError = err.message ?: "Unable to start speech recognizer.",
                )
            }
        }
    }

    fun stopListening() {
        rearmListeningJob?.cancel()
        if (_state.value.liveNativeAudioActive) {
            activeAudioDevice?.stopAll()
        } else if (enablePlatformSpeechApis) {
            runCatching { speechRecognizer?.stopListening() }
        }
        audioFilterEngine.resetSessionBuffers()
        val activeLive = _state.value.liveSessionActive
        _state.update {
            it.copy(
                isListening = false,
                sessionPhase = if (activeLive) LiveSessionPhase.LISTENING else LiveSessionPhase.IDLE,
                statusNote = if (activeLive) "Mic paused · Live session ready" else "Stopped listening",
            )
        }
        characterModule.setExpression(if (activeLive) CharacterExpression.LISTENING else CharacterExpression.FRIENDLY)
    }

    fun evaluateVoiceFrame(samples: ShortArray): Boolean {
        val cleanedSamples = audioFilterEngine.processBuffer(samples, OwnerVoiceModule.SAMPLE_RATE_HZ)
        return runCatching { ownerVoiceModule?.evaluateFrame(cleanedSamples)?.passed ?: true }
            .getOrDefault(true)
    }

    fun submitVoicePrompt(transcript: String, fromVoiceInput: Boolean = false) {
        val cleaned = transcript.trim()
        if (cleaned.isEmpty()) return
        if (_state.value.isThinking && cleaned == _state.value.lastTranscript) return

        if (fromVoiceInput) {
            val allowed = runCatching { ownerVoiceModule?.shouldAllowSpokenPrompt() ?: true }
                .getOrDefault(true)
            if (!allowed) {
                val activeLive = _state.value.liveSessionActive
                characterModule.setExpression(if (activeLive) CharacterExpression.LISTENING else CharacterExpression.FRIENDLY)
                _state.update {
                    it.copy(
                        isListening = false,
                        isThinking = false,
                        partialTranscript = "",
                        sessionPhase = if (activeLive) LiveSessionPhase.LISTENING else LiveSessionPhase.IDLE,
                        statusNote = "Om Guardian: non-owner / background audio dropped",
                    )
                }
                return
            }
        }

        val effectiveMode = resolveEffectiveCompanionMode()
        if (SafeContentGuard.containsExplicitOrNsfwRequest(cleaned)) {
            val refusal = SafeContentGuard.buildPoliteRefusalReply(cleaned, effectiveMode)
            val userTurn = LiveTurn(role = AiTurnRole.USER, text = cleaned)
            val modelTurn = LiveTurn(role = AiTurnRole.MODEL, text = refusal)
            _state.update {
                it.copy(
                    isThinking = false,
                    liveTurns = (it.liveTurns + userTurn + modelTurn).takeLast(20),
                    lastTranscript = cleaned,
                    lastReply = refusal,
                    statusNote = "Kept conversation respectful.",
                )
            }
            if (_state.value.autoSpeakReplies && !_state.value.liveNativeAudioActive) {
                speakText(refusal)
            }
            return
        }

        // If native-audio Live WebSocket is active, route typed prompt directly through Live stream
        val liveClient = activeLiveTransport
        if (_state.value.liveSessionActive && _state.value.liveNativeAudioActive && liveClient != null && liveClient.isConnected) {
            lastTurnInputSentAtMs = System.currentTimeMillis()
            val sent = liveClient.sendTextTurn(cleaned)
            if (sent) {
                val userTurn = LiveTurn(role = AiTurnRole.USER, text = cleaned)
                _state.update {
                    it.copy(
                        liveTurns = (it.liveTurns + userTurn).takeLast(20),
                        lastTranscript = cleaned,
                        partialTranscript = "",
                        sessionPhase = LiveSessionPhase.THINKING,
                        isThinking = true,
                        statusNote = "Streaming response…",
                    )
                }
                return
            }
        }

        activeQueryJob?.cancel()
        rearmListeningJob?.cancel()

        val historySnapshot = _state.value.liveTurns
            .takeLast(8)
            .map { AiConversationTurn(role = it.role, text = it.text) }
        val userTurn = LiveTurn(role = AiTurnRole.USER, text = cleaned)

        characterModule.setExpression(CharacterExpression.THINKING)
        _state.update {
            it.copy(
                isListening = false,
                isThinking = true,
                sessionPhase = LiveSessionPhase.THINKING,
                liveTurns = (it.liveTurns + userTurn).takeLast(16),
                lastTranscript = cleaned,
                partialTranscript = "",
                statusNote = "NEXIO is thinking...",
                moduleError = null,
            )
        }

        activeQueryJob = scope.launch {
            try {
                val lang = _state.value.selectedLanguage
                val sysPrompt = SafeContentGuard.buildLiveVoiceSystemInstruction(
                    mode = effectiveMode,
                    languageLabel = lang.label,
                    userProfileContext = null,
                )

                var result = connectionManager.generateContent(
                    prompt = cleaned,
                    systemInstruction = sysPrompt,
                    history = historySnapshot,
                    maxOutputTokens = 320,
                )

                if (result is AiGenerationResult.Failure && result.error.retryable && _state.value.liveSessionActive) {
                    val recovered = ensureLiveConnectionWithBackoff(contextLabel = "Live turn")
                    if (recovered && _state.value.liveSessionActive) {
                        _state.update {
                            it.copy(
                                sessionPhase = LiveSessionPhase.THINKING,
                                reconnectAttempt = 0,
                                statusNote = "Reconnected. Retrying response...",
                            )
                        }
                        result = connectionManager.generateContent(
                            prompt = cleaned,
                            systemInstruction = sysPrompt,
                            history = historySnapshot,
                            maxOutputTokens = 320,
                        )
                    } else if (!_state.value.liveSessionActive) {
                        return@launch
                    }
                }

                when (result) {
                    is AiGenerationResult.Success -> {
                        val modelTurn = LiveTurn(role = AiTurnRole.MODEL, text = result.text)
                        val activeLive = _state.value.liveSessionActive
                        _state.update {
                            it.copy(
                                isThinking = false,
                                reconnectAttempt = 0,
                                liveTurns = (it.liveTurns + modelTurn).takeLast(16),
                                lastReply = result.text,
                                statusNote = "Reply ready (${result.latencyMs} ms)",
                            )
                        }
                        if (_state.value.autoSpeakReplies) {
                            speakText(result.text)
                        } else {
                            _state.update {
                                it.copy(
                                    sessionPhase = if (activeLive) LiveSessionPhase.LISTENING else LiveSessionPhase.IDLE,
                                )
                            }
                            characterModule.setExpression(
                                if (activeLive) CharacterExpression.LISTENING else CharacterExpression.FRIENDLY,
                            )
                        }
                    }

                    is AiGenerationResult.Failure -> {
                        if (!_state.value.liveSessionActive && result.error.retryable) {
                            val recovered = connectionManager.ensureConnectedOrRecover()
                            if (recovered) {
                                _state.update {
                                    it.copy(
                                        isThinking = false,
                                        sessionPhase = LiveSessionPhase.IDLE,
                                        statusNote = "Connection recovered cleanly. Please repeat or resend.",
                                    )
                                }
                                characterModule.setExpression(CharacterExpression.FRIENDLY)
                                return@launch
                            }
                        }

                        characterModule.setExpression(CharacterExpression.ALERT)
                        _state.update {
                            it.copy(
                                isThinking = false,
                                liveSessionActive = false,
                                liveNativeAudioActive = false,
                                sessionPhase = LiveSessionPhase.ERROR,
                                statusNote = result.error.message,
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                val activeLive = _state.value.liveSessionActive
                _state.update {
                    it.copy(
                        isThinking = false,
                        sessionPhase = if (activeLive) LiveSessionPhase.LISTENING else LiveSessionPhase.IDLE,
                    )
                }
            }
        }
    }

    private suspend fun ensureLiveConnectionWithBackoff(contextLabel: String): Boolean {
        val currentStatus = connectionManager.state.value.status
        if (currentStatus is ConnectionStatus.Connected) {
            return true
        }

        if (connectionManager.ensureConnectedOrRecover()) {
            return true
        }

        val initialFailureStatus = connectionManager.state.value.status
        if (!isRecoverableConnectionStatus(initialFailureStatus)) {
            val message = extractFailureMessage(initialFailureStatus)
            characterModule.setExpression(CharacterExpression.ALERT)
            _state.update {
                it.copy(
                    isThinking = false,
                    isListening = false,
                    liveSessionActive = false,
                    liveNativeAudioActive = false,
                    sessionPhase = LiveSessionPhase.ERROR,
                    reconnectAttempt = 0,
                    statusNote = message,
                )
            }
            return false
        }

        val maxAttempts = _state.value.maxReconnectAttempts
        for (attempt in 1..maxAttempts) {
            if (!_state.value.liveSessionActive) return false
            _state.update {
                it.copy(
                    sessionPhase = LiveSessionPhase.RECONNECTING,
                    reconnectAttempt = attempt,
                    statusNote = "Reconnecting $contextLabel ($attempt/$maxAttempts)...",
                )
            }
            delay(reconnectBaseDelayMs * (1L shl (attempt - 1)))
            if (!_state.value.liveSessionActive) return false

            if (connectionManager.ensureConnectedOrRecover()) {
                _state.update { it.copy(reconnectAttempt = 0) }
                return true
            }

            val latestStatus = connectionManager.state.value.status
            if (!isRecoverableConnectionStatus(latestStatus)) {
                val message = extractFailureMessage(latestStatus)
                characterModule.setExpression(CharacterExpression.ALERT)
                _state.update {
                    it.copy(
                        isThinking = false,
                        isListening = false,
                        liveSessionActive = false,
                        liveNativeAudioActive = false,
                        sessionPhase = LiveSessionPhase.ERROR,
                        reconnectAttempt = 0,
                        statusNote = message,
                    )
                }
                return false
            }
        }

        characterModule.setExpression(CharacterExpression.ALERT)
        _state.update {
            it.copy(
                isThinking = false,
                isListening = false,
                liveSessionActive = false,
                liveNativeAudioActive = false,
                sessionPhase = LiveSessionPhase.ERROR,
                reconnectAttempt = maxAttempts,
                statusNote = "Connection paused after $maxAttempts reconnect attempts. Saved API key is intact — tap Start Live to retry.",
            )
        }
        return false
    }

    private fun isRecoverableConnectionStatus(status: ConnectionStatus): Boolean = when (status) {
        is ConnectionStatus.DegradedOrError -> status.error.retryable
        is ConnectionStatus.Checking -> true
        is ConnectionStatus.ConfiguredUnverified -> true
        is ConnectionStatus.NotConfigured -> false
        is ConnectionStatus.Connected -> true
    }

    private fun extractFailureMessage(status: ConnectionStatus): String = when (status) {
        is ConnectionStatus.NotConfigured ->
            "API Key Required: paste and test your personal Gemini API key in Settings."
        is ConnectionStatus.DegradedOrError -> status.error.message
        else -> "Unable to establish Gemini connection."
    }

    fun speakChatMessage(messageId: String, text: String) {
        val clean = NexioVoiceTtsHelper.prepareTextForNaturalSpeech(text)
        if (clean.isEmpty()) return
        if (_state.value.isSpeaking && _state.value.activeChatMessageIdSpeaking == messageId) {
            stopSpeaking()
            return
        }
        _state.update { it.copy(activeChatMessageIdSpeaking = messageId) }
        speakTextInternal(clean = clean, fromChatMessageId = messageId)
    }

    fun speakText(text: String) {
        val clean = NexioVoiceTtsHelper.prepareTextForNaturalSpeech(text)
        if (clean.isEmpty()) return
        _state.update { it.copy(activeChatMessageIdSpeaking = null) }
        speakTextInternal(clean = clean, fromChatMessageId = null)
    }

    private fun speakTextInternal(clean: String, fromChatMessageId: String?) {
        if (enablePlatformSpeechApis && !_state.value.ttsReady) {
            pendingSpeakClean = clean
            pendingSpeakChatId = fromChatMessageId
            ensureTtsInitialized()
            _state.update {
                it.copy(
                    isSpeaking = true,
                    activeChatMessageIdSpeaking = fromChatMessageId,
                    statusNote = "Preparing NEXIO voice...",
                )
            }
            return
        }
        ensureTtsInitialized()
        if (!enablePlatformSpeechApis || !_state.value.ttsReady || tts == null) {
            val returnExpr = if (_state.value.liveSessionActive) {
                CharacterExpression.LISTENING
            } else {
                CharacterExpression.FRIENDLY
            }
            characterModule.pulseSampleLipSync(returnExpression = returnExpr)
            _state.update {
                it.copy(
                    isSpeaking = false,
                    activeChatMessageIdSpeaking = null,
                    sessionPhase = if (it.liveSessionActive) LiveSessionPhase.LISTENING else LiveSessionPhase.IDLE,
                )
            }
            return
        }
        applyTtsLocale(_state.value.selectedLanguage)
        val utteranceId = if (fromChatMessageId != null) {
            "chat:$fromChatMessageId"
        } else {
            UUID.randomUUID().toString()
        }
        val speakStatus = runCatching {
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, utteranceId) ?: TextToSpeech.ERROR
        }.getOrDefault(TextToSpeech.ERROR)
        if (speakStatus == TextToSpeech.SUCCESS) {
            _state.update {
                it.copy(
                    isSpeaking = true,
                    activeChatMessageIdSpeaking = fromChatMessageId,
                    sessionPhase = if (it.liveSessionActive) LiveSessionPhase.SPEAKING else it.sessionPhase,
                )
            }
        } else {
            handleSpeechPlaybackFinished(completedCleanly = false)
        }
    }

    fun stopSpeaking() {
        stopSpeakingInternal(resetPhase = true)
    }

    private fun stopSpeakingInternal(resetPhase: Boolean) {
        pendingSpeakClean = null
        pendingSpeakChatId = null
        if (enablePlatformSpeechApis) {
            runCatching { tts?.stop() }
        }
        val returnExpr = if (_state.value.liveSessionActive) {
            CharacterExpression.LISTENING
        } else {
            CharacterExpression.FRIENDLY
        }
        characterModule.stopLipSyncAnimation(returnExpression = returnExpr)
        _state.update { current ->
            val nextPhase = if (resetPhase) {
                if (current.liveSessionActive) LiveSessionPhase.LISTENING else LiveSessionPhase.IDLE
            } else {
                current.sessionPhase
            }
            current.copy(
                isSpeaking = false,
                activeChatMessageIdSpeaking = null,
                sessionPhase = nextPhase,
            )
        }
    }

    fun clearModuleError() {
        _state.update { it.copy(moduleError = null) }
    }

    private fun applyTtsLocale(language: VoiceLanguage) {
        if (!enablePlatformSpeechApis) return
        val locale = Locale.forLanguageTag(language.bcp47Tag)
        val selectedVoice = NexioVoiceTtsHelper.applyNaturalFemaleProfile(tts, locale)
        if (!selectedVoice.isNullOrBlank()) {
            _state.update { it.copy(selectedVoiceName = selectedVoice) }
        }
    }

    private fun createRecognitionListener(): RecognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            _state.update {
                it.copy(
                    sessionPhase = LiveSessionPhase.LISTENING,
                    statusNote = "Speak now...",
                )
            }
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() {
            _state.update { it.copy(isListening = false, statusNote = "Processing speech...") }
        }

        override fun onError(error: Int) {
            val activeLive = _state.value.liveSessionActive
            val permRevoked = error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
            characterModule.setExpression(if (activeLive) CharacterExpression.LISTENING else CharacterExpression.FRIENDLY)
            _state.update {
                it.copy(
                    isListening = false,
                    hasMicPermission = if (permRevoked) false else it.hasMicPermission,
                    sessionPhase = if (activeLive) LiveSessionPhase.LISTENING else LiveSessionPhase.IDLE,
                    statusNote = mapSpeechError(error),
                )
            }
        }

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val best = matches?.firstOrNull().orEmpty()
            if (best.isNotBlank()) {
                submitVoicePrompt(best, fromVoiceInput = true)
            } else {
                val activeLive = _state.value.liveSessionActive
                characterModule.setExpression(if (activeLive) CharacterExpression.LISTENING else CharacterExpression.FRIENDLY)
                _state.update {
                    it.copy(
                        isListening = false,
                        sessionPhase = if (activeLive) LiveSessionPhase.LISTENING else LiveSessionPhase.IDLE,
                        statusNote = "No speech detected.",
                    )
                }
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                .orEmpty()
            if (partial.isNotBlank()) {
                _state.update { it.copy(partialTranscript = partial) }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun mapSpeechError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "Speech recognition network timeout."
        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Tap Start Listening to try again."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer busy; please retry."
        else -> "Voice input paused (code $code)."
    }

    fun release() {
        liveConnectJob?.cancel()
        liveConnectJob = null
        liveEventsJob?.cancel()
        liveEventsJob = null
        liveQuotaTickerJob?.cancel()
        liveQuotaTickerJob = null
        activeQueryJob?.cancel()
        activeQueryJob = null
        rearmListeningJob?.cancel()
        rearmListeningJob = null
        activeAudioDevice?.stopAll()
        activeLiveTransport?.disconnect()
        if (enablePlatformSpeechApis) {
            runCatching { speechRecognizer?.cancel() }
            runCatching { speechRecognizer?.destroy() }
            runCatching { tts?.stop() }
            runCatching { tts?.shutdown() }
            NexioMediaCaptureService.stop(appContext)
        }
        speechRecognizer = null
        tts = null
        ttsInitialized = false
        audioFilterEngine.resetSessionBuffers()
        characterModule.stopLipSyncAnimation()
        _state.update {
            it.copy(
                ttsReady = false,
                isListening = false,
                isThinking = false,
                isSpeaking = false,
                activeChatMessageIdSpeaking = null,
                liveSessionActive = false,
                liveNativeAudioActive = false,
                sessionPhase = LiveSessionPhase.IDLE,
                partialTranscript = "",
            )
        }
    }

    private companion object {
        const val LOCAL_BARGE_IN_RMS_THRESHOLD = 1_450f
        const val LOCAL_BARGE_IN_FRAMES_REQUIRED = 3
    }
}
