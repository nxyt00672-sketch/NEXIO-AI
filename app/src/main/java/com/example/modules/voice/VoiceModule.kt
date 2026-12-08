package com.example.modules.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.core.ai.AiGenerationResult
import com.example.core.ai.ConnectionManager
import com.example.modules.character.CharacterExpression
import com.example.modules.character.CharacterGesture
import com.example.modules.character.CharacterModule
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

data class VoiceUiState(
    val isListening: Boolean = false,
    val isThinking: Boolean = false,
    val isSpeaking: Boolean = false,
    val isRecognizerAvailable: Boolean = true,
    val hasMicPermission: Boolean = false,
    val ttsReady: Boolean = false,
    val autoSpeakReplies: Boolean = true,
    val wakeWordEnabled: Boolean = false,
    val wakeWordNote: String = "Always-on \"Hello NEXIO\" wake word requires a dedicated on-device keyword model and an Android Foreground Microphone Service.",
    val selectedLanguage: VoiceLanguage = VoiceLanguage.HINGLISH,
    val partialTranscript: String = "",
    val lastTranscript: String = "",
    val lastReply: String = "",
    val statusNote: String = "Tap Start Listening to speak with NEXIO",
    val moduleError: String? = null,
)

/**
 * Isolated Voice Assistant module integrating Android SpeechRecognizer (STT),
 * TextToSpeech (TTS), "Hello NEXIO" wake-word placeholder state, and live
 * CharacterModule expression/lip-sync coordination.
 */
class VoiceModule(
    context: Context,
    private val connectionManager: ConnectionManager,
    private val characterModule: CharacterModule,
) {
    private val appContext = context.applicationContext

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        characterModule.stopLipSyncAnimation()
        _state.update {
            it.copy(
                isListening = false,
                isThinking = false,
                isSpeaking = false,
                moduleError = throwable.message ?: "VoiceModule recovered from an unexpected fault.",
            )
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)
    private var activeQueryJob: Job? = null

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null

    private val _state = MutableStateFlow(
        VoiceUiState(
            isRecognizerAvailable = runCatching {
                SpeechRecognizer.isRecognitionAvailable(appContext)
            }.getOrDefault(false),
        ),
    )
    val state: StateFlow<VoiceUiState> = _state.asStateFlow()

    init {
        initTextToSpeech()
    }

    private fun initTextToSpeech() {
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                val ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    applyTtsLocale(_state.value.selectedLanguage)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            scope.launch {
                                _state.update { it.copy(isSpeaking = true, statusNote = "NEXIO is speaking...") }
                                characterModule.startLipSyncAnimation()
                            }
                        }

                        override fun onDone(utteranceId: String?) {
                            scope.launch {
                                _state.update { it.copy(isSpeaking = false, statusNote = "Ready") }
                                characterModule.stopLipSyncAnimation()
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            scope.launch {
                                _state.update { it.copy(isSpeaking = false, statusNote = "Voice playback finished") }
                                characterModule.stopLipSyncAnimation()
                            }
                        }
                    })
                }
                _state.update { it.copy(ttsReady = ready) }
            }
        }
    }

    fun updateMicPermission(granted: Boolean) {
        _state.update { it.copy(hasMicPermission = granted) }
    }

    fun setLanguage(language: VoiceLanguage) {
        _state.update { it.copy(selectedLanguage = language) }
        applyTtsLocale(language)
    }

    fun setAutoSpeakReplies(enabled: Boolean) {
        _state.update { it.copy(autoSpeakReplies = enabled) }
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

    fun toggleListening() {
        if (_state.value.isListening) {
            stopListening()
        } else {
            startListening()
        }
    }

    fun startListening() {
        if (!_state.value.hasMicPermission) {
            _state.update {
                it.copy(statusNote = "Microphone permission is required before starting voice input.")
            }
            return
        }

        val available = runCatching {
            SpeechRecognizer.isRecognitionAvailable(appContext)
        }.getOrDefault(false)

        if (!available) {
            _state.update {
                it.copy(
                    isRecognizerAvailable = false,
                    statusNote = "On-device SpeechRecognizer service is unavailable on this device/emulator. Use text prompt fallback below.",
                )
            }
            return
        }

        stopSpeaking()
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
                    partialTranscript = "",
                    statusNote = "Listening (${it.selectedLanguage.label})...",
                    moduleError = null,
                )
            }
        }.onFailure { err ->
            _state.update {
                it.copy(
                    isListening = false,
                    moduleError = err.message ?: "Unable to start speech recognizer.",
                )
            }
        }
    }

    fun stopListening() {
        runCatching { speechRecognizer?.stopListening() }
        _state.update { it.copy(isListening = false, statusNote = "Stopped listening") }
        characterModule.setExpression(CharacterExpression.FRIENDLY)
    }

    fun submitVoicePrompt(transcript: String) {
        val cleaned = transcript.trim()
        if (cleaned.isEmpty()) return

        activeQueryJob?.cancel()
        characterModule.setExpression(CharacterExpression.THINKING)
        _state.update {
            it.copy(
                isListening = false,
                isThinking = true,
                lastTranscript = cleaned,
                partialTranscript = "",
                statusNote = "NEXIO is thinking...",
                moduleError = null,
            )
        }

        activeQueryJob = scope.launch {
            val lang = _state.value.selectedLanguage
            val sysPrompt =
                "You are NEXIO, a warm voice assistant. Keep responses concise (2-4 spoken sentences) and natural for ${lang.label}."
            when (
                val result = connectionManager.generateContent(
                    prompt = cleaned,
                    systemInstruction = sysPrompt,
                    maxOutputTokens = 320,
                )
            ) {
                is AiGenerationResult.Success -> {
                    _state.update {
                        it.copy(
                            isThinking = false,
                            lastReply = result.text,
                            statusNote = "Reply ready (${result.latencyMs} ms)",
                        )
                    }
                    if (_state.value.autoSpeakReplies) {
                        speakText(result.text)
                    } else {
                        characterModule.setExpression(CharacterExpression.FRIENDLY)
                    }
                }
                is AiGenerationResult.Failure -> {
                    characterModule.setExpression(CharacterExpression.ALERT)
                    _state.update {
                        it.copy(
                            isThinking = false,
                            statusNote = result.error.message,
                        )
                    }
                }
            }
        }
    }

    fun speakText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (!_state.value.ttsReady || tts == null) {
            // Still pulse character lip-sync cleanly so the slot behavior is testable
            characterModule.pulseSampleLipSync()
            return
        }
        val utteranceId = UUID.randomUUID().toString()
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }

    fun stopSpeaking() {
        runCatching { tts?.stop() }
        characterModule.stopLipSyncAnimation()
        _state.update { it.copy(isSpeaking = false) }
    }

    fun clearModuleError() {
        _state.update { it.copy(moduleError = null) }
    }

    private fun applyTtsLocale(language: VoiceLanguage) {
        val locale = Locale.forLanguageTag(language.bcp47Tag)
        runCatching { tts?.language = locale }
    }

    private fun createRecognitionListener(): RecognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            _state.update { it.copy(statusNote = "Speak now...") }
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() {
            _state.update { it.copy(isListening = false, statusNote = "Processing speech...") }
        }

        override fun onError(error: Int) {
            characterModule.setExpression(CharacterExpression.FRIENDLY)
            _state.update {
                it.copy(
                    isListening = false,
                    statusNote = mapSpeechError(error),
                )
            }
        }

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val best = matches?.firstOrNull().orEmpty()
            if (best.isNotBlank()) {
                submitVoicePrompt(best)
            } else {
                characterModule.setExpression(CharacterExpression.FRIENDLY)
                _state.update { it.copy(isListening = false, statusNote = "No speech detected.") }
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
        activeQueryJob?.cancel()
        runCatching { speechRecognizer?.destroy() }
        runCatching { tts?.shutdown() }
    }
}
