package com.example.modules.ownervoice

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.example.core.permissions.NexioPermissionHelper
import com.example.modules.voice.AudioFilterEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

enum class OwnerEnrollmentStatus(val label: String) {
    NOT_ENROLLED("Not Enrolled"),
    ENROLLING("Sampling Voice…"),
    ENROLLED("Profile Ready"),
}

enum class OwnerGateDecision(val label: String) {
    NONE("Standby"),
    PASS("PASS · Owner Matched"),
    DROP_FLUSH("DROP · Filtered"),
    BYPASSED("Bypassed"),
}

data class OwnerGateEvaluation(
    val matchScore: Float,
    val rmsEnergy: Float,
    val decision: OwnerGateDecision,
    val passed: Boolean,
    val reason: String,
)

data class OwnerVoiceState(
    val ownerName: String = "Om",
    val guardianEnabled: Boolean = false,
    val enrollmentStatus: OwnerEnrollmentStatus = OwnerEnrollmentStatus.NOT_ENROLLED,
    val isVerifyingMic: Boolean = false,
    val matchThreshold: Float = DEFAULT_MATCH_THRESHOLD,
    val lastMatchScore: Float? = null,
    val lastRmsEnergy: Float = 0f,
    val lastDecision: OwnerGateDecision = OwnerGateDecision.NONE,
    val statusNote: String = "Enroll your voice so NEXIO prioritizes you over background speech.",
    val distanceLimitationNote: String = "Best accuracy within 0.5–2 m. Far-field audio across rooms or heavy TV echo reduces match confidence.",
    val passedCount: Int = 0,
    val droppedCount: Int = 0,
    val isOnDeviceOnly: Boolean = true,
    val estimatedModelFootprintMb: Int = 45,
    val wakePhrase: String = "Hello NEXIO",
    val lastVerifiedOwner: Boolean? = null,
    val moduleError: String? = null,
) {
    val isProfileEnrolled: Boolean
        get() = enrollmentStatus == OwnerEnrollmentStatus.ENROLLED

    companion object {
        const val DEFAULT_MATCH_THRESHOLD = 0.78f
    }
}

/**
 * Phase 3A "Om" (Owner Voice Guardian) on-device speaker enrollment & short-frame gating engine.
 *
 * Uses a lightweight 12-band normalized spectral/pitch/dynamics signature evaluated over short
 * 80 ms PCM frames (16 kHz) so voice filtering is low-latency and thermal-safe within the
 * 200–300 MB app asset budget, without touching external servers or dropping Gemini connections.
 */
class OwnerVoiceModule(
    context: Context? = null,
    dispatcher: CoroutineDispatcher? = null,
    private val enablePlatformMic: Boolean = context != null,
    private val audioFilterEngine: AudioFilterEngine = AudioFilterEngine(),
) {
    private val appContext: Context? = context?.applicationContext
    private val prefs: SharedPreferences? = appContext?.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _state.update {
            it.copy(
                isVerifyingMic = false,
                enrollmentStatus = if (ownerSignature != null) {
                    OwnerEnrollmentStatus.ENROLLED
                } else {
                    OwnerEnrollmentStatus.NOT_ENROLLED
                },
                moduleError = throwable.message ?: "Om Guardian recovered safely.",
            )
        }
    }

    private val scope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + (dispatcher ?: Dispatchers.Main.immediate) + exceptionHandler)
    }
    private var activeMicJob: Job? = null
    private var ownerSignature: FloatArray? = loadSavedSignature()

    private val _state = MutableStateFlow(buildInitialState())
    val state: StateFlow<OwnerVoiceState> = _state.asStateFlow()

    private fun buildInitialState(): OwnerVoiceState {
        val hasProfile = ownerSignature != null
        val savedEnabled = prefs?.getBoolean(KEY_GUARDIAN_ENABLED, false) ?: false
        val savedThreshold = prefs?.getFloat(KEY_THRESHOLD, OwnerVoiceState.DEFAULT_MATCH_THRESHOLD)
            ?.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
            ?: OwnerVoiceState.DEFAULT_MATCH_THRESHOLD

        return OwnerVoiceState(
            guardianEnabled = hasProfile && savedEnabled,
            enrollmentStatus = if (hasProfile) {
                OwnerEnrollmentStatus.ENROLLED
            } else {
                OwnerEnrollmentStatus.NOT_ENROLLED
            },
            matchThreshold = savedThreshold,
            statusNote = if (hasProfile) {
                if (savedEnabled) "Om Guardian active on-device." else "Owner profile ready. Toggle on to filter speech."
            } else {
                "Enroll your voice so NEXIO prioritizes you over background speech."
            },
        )
    }

    fun setGuardianEnabled(enabled: Boolean) {
        if (enabled && ownerSignature == null) {
            _state.update {
                it.copy(
                    guardianEnabled = false,
                    statusNote = "Record an owner voice sample first to enable Om Guardian.",
                )
            }
            return
        }
        prefs?.edit()?.putBoolean(KEY_GUARDIAN_ENABLED, enabled)?.apply()
        _state.update {
            it.copy(
                guardianEnabled = enabled,
                statusNote = if (enabled) {
                    "Om Guardian active · threshold ${(it.matchThreshold * 100).toInt()}%"
                } else {
                    "Om Guardian paused · all speech allowed"
                },
            )
        }
    }

    fun setThreshold(threshold: Float) {
        val clamped = threshold.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
        prefs?.edit()?.putFloat(KEY_THRESHOLD, clamped)?.apply()
        _state.update {
            it.copy(
                matchThreshold = clamped,
                statusNote = "Sensitivity updated to ${(clamped * 100).toInt()}%",
            )
        }
    }

    fun setEnrollmentStatus(status: OwnerEnrollmentStatus) {
        _state.update { it.copy(enrollmentStatus = status) }
    }

    /**
     * Enrolls the owner's voiceprint directly from raw 16 kHz mono PCM samples.
     * Computes averaged short-frame spectral/pitch signatures and ignores silent frames.
     */
    fun enrollFromSamples(samples: ShortArray): Boolean {
        val signature = buildVoiceSignatureFromStream(samples) ?: run {
            _state.update {
                it.copy(
                    enrollmentStatus = if (ownerSignature != null) {
                        OwnerEnrollmentStatus.ENROLLED
                    } else {
                        OwnerEnrollmentStatus.NOT_ENROLLED
                    },
                    statusNote = "Voice too quiet or brief. Speak clearly near the mic (~0.5–1.5 m).",
                )
            }
            return false
        }

        ownerSignature = signature
        saveSignature(signature)
        prefs?.edit()?.putBoolean(KEY_GUARDIAN_ENABLED, true)?.apply()
        _state.update {
            it.copy(
                guardianEnabled = true,
                enrollmentStatus = OwnerEnrollmentStatus.ENROLLED,
                lastMatchScore = 1.0f,
                lastDecision = OwnerGateDecision.PASS,
                lastVerifiedOwner = true,
                statusNote = "Owner voiceprint enrolled on-device.",
                moduleError = null,
            )
        }
        return true
    }

    /**
     * Evaluates a short incoming audio frame/chunk against the enrolled owner voiceprint.
     * Returns PASS when score >= threshold, or DROP_FLUSH for non-owner voices / background TV/music.
     */
    fun evaluateFrame(samples: ShortArray): OwnerGateEvaluation {
        val current = _state.value
        val profile = ownerSignature

        if (!current.guardianEnabled || profile == null) {
            val eval = OwnerGateEvaluation(
                matchScore = 1.0f,
                rmsEnergy = computeRms(samples),
                decision = OwnerGateDecision.BYPASSED,
                passed = true,
                reason = "Om Guardian inactive; prompt passed.",
            )
            _state.update {
                it.copy(
                    lastMatchScore = null,
                    lastRmsEnergy = eval.rmsEnergy,
                    lastDecision = OwnerGateDecision.BYPASSED,
                    lastVerifiedOwner = null,
                )
            }
            return eval
        }

        val rms = computeRms(samples)
        if (rms < MIN_SPEECH_RMS) {
            val eval = OwnerGateEvaluation(
                matchScore = 0f,
                rmsEnergy = rms,
                decision = OwnerGateDecision.DROP_FLUSH,
                passed = false,
                reason = "Quiet / ambient hum dropped.",
            )
            _state.update {
                it.copy(
                    lastMatchScore = 0f,
                    lastRmsEnergy = rms,
                    lastDecision = OwnerGateDecision.DROP_FLUSH,
                    lastVerifiedOwner = false,
                    droppedCount = it.droppedCount + 1,
                    statusNote = eval.reason,
                )
            }
            return eval
        }

        val frameSig = buildVoiceSignatureFromStream(samples) ?: extractFrameSignature(samples)
        val rawSimilarity = cosineSimilarity(profile, frameSig).coerceIn(0f, 1f)
        val passed = rawSimilarity >= current.matchThreshold
        val decision = if (passed) OwnerGateDecision.PASS else OwnerGateDecision.DROP_FLUSH
        val reason = if (passed) {
            "Owner voice matched (${(rawSimilarity * 100).toInt()}%)."
        } else {
            "Non-owner or background audio dropped (${(rawSimilarity * 100).toInt()}% < ${(current.matchThreshold * 100).toInt()}%)."
        }

        _state.update {
            it.copy(
                lastMatchScore = rawSimilarity,
                lastRmsEnergy = rms,
                lastDecision = decision,
                lastVerifiedOwner = passed,
                passedCount = if (passed) it.passedCount + 1 else it.passedCount,
                droppedCount = if (!passed) it.droppedCount + 1 else it.droppedCount,
                statusNote = reason,
            )
        }

        return OwnerGateEvaluation(
            matchScore = rawSimilarity,
            rmsEnergy = rms,
            decision = decision,
            passed = passed,
            reason = reason,
        )
    }

    /**
     * Checks whether a spoken prompt should pass to Gemini or be flushed/dropped if the most
     * recent Om Guardian check explicitly rejected non-owner/background speech.
     */
    fun shouldAllowSpokenPrompt(): Boolean {
        val current = _state.value
        if (!current.guardianEnabled || ownerSignature == null) return true
        return current.lastDecision != OwnerGateDecision.DROP_FLUSH
    }

    /**
     * Captures ~2.2 seconds of short 80 ms microphone frames on a background IO coroutine
     * to enroll the owner's voiceprint safely on-device.
     */
    fun startMicEnrollment(hasMicPermission: Boolean) {
        val grantedNow = hasMicPermission &&
            (!enablePlatformMic || appContext == null || NexioPermissionHelper.isMicrophoneGranted(appContext))
        if (!grantedNow) {
            _state.update { it.copy(statusNote = "Microphone permission is required to enroll Om.") }
            return
        }
        if (!enablePlatformMic) {
            _state.update { it.copy(statusNote = "Microphone hardware unavailable in this environment.") }
            return
        }
        if (_state.value.enrollmentStatus == OwnerEnrollmentStatus.ENROLLING || _state.value.isVerifyingMic) {
            return
        }

        activeMicJob?.cancel()
        _state.update {
            it.copy(
                enrollmentStatus = OwnerEnrollmentStatus.ENROLLING,
                isVerifyingMic = false,
                moduleError = null,
                statusNote = "Speak naturally for ~2 seconds near the mic…",
            )
        }

        activeMicJob = scope.launch {
            try {
                val captured = withContext(Dispatchers.IO) {
                    captureShortBurstPcm(durationMs = ENROLL_CAPTURE_MS)
                }
                if (captured.isEmpty()) {
                    _state.update {
                        it.copy(
                            enrollmentStatus = if (ownerSignature != null) {
                                OwnerEnrollmentStatus.ENROLLED
                            } else {
                                OwnerEnrollmentStatus.NOT_ENROLLED
                            },
                            statusNote = "Unable to access microphone. Check audio permissions or close other mic apps.",
                        )
                    }
                } else {
                    enrollFromSamples(captured)
                }
            } catch (_: CancellationException) {
                _state.update {
                    it.copy(
                        enrollmentStatus = if (ownerSignature != null) {
                            OwnerEnrollmentStatus.ENROLLED
                        } else {
                            OwnerEnrollmentStatus.NOT_ENROLLED
                        },
                    )
                }
            }
        }
    }

    /**
     * Captures a short ~900 ms burst of 80 ms mic chunks and runs Pass / Drop gating.
     */
    fun runQuickMicVerification(hasMicPermission: Boolean) {
        val grantedNow = hasMicPermission &&
            (!enablePlatformMic || appContext == null || NexioPermissionHelper.isMicrophoneGranted(appContext))
        if (!grantedNow) {
            _state.update { it.copy(statusNote = "Microphone permission is required to verify voice.") }
            return
        }
        if (ownerSignature == null) {
            _state.update { it.copy(statusNote = "Enroll an owner profile before verifying.") }
            return
        }
        if (!enablePlatformMic) {
            _state.update { it.copy(statusNote = "Microphone hardware unavailable in this environment.") }
            return
        }
        if (_state.value.isVerifyingMic || _state.value.enrollmentStatus == OwnerEnrollmentStatus.ENROLLING) {
            return
        }

        activeMicJob?.cancel()
        _state.update {
            it.copy(
                isVerifyingMic = true,
                moduleError = null,
                statusNote = "Listening for quick owner check…",
            )
        }

        activeMicJob = scope.launch {
            try {
                val captured = withContext(Dispatchers.IO) {
                    captureShortBurstPcm(durationMs = VERIFY_CAPTURE_MS)
                }
                _state.update { it.copy(isVerifyingMic = false) }
                if (captured.isEmpty()) {
                    _state.update { it.copy(statusNote = "Microphone busy or unavailable.") }
                } else {
                    evaluateFrame(captured)
                }
            } catch (_: CancellationException) {
                _state.update { it.copy(isVerifyingMic = false) }
            }
        }
    }

    fun resetVerification() {
        activeMicJob?.cancel()
        activeMicJob = null
        ownerSignature = null
        prefs?.edit()
            ?.remove(KEY_SIGNATURE)
            ?.putBoolean(KEY_GUARDIAN_ENABLED, false)
            ?.apply()
        _state.update {
            it.copy(
                guardianEnabled = false,
                enrollmentStatus = OwnerEnrollmentStatus.NOT_ENROLLED,
                isVerifyingMic = false,
                lastMatchScore = null,
                lastRmsEnergy = 0f,
                lastDecision = OwnerGateDecision.NONE,
                lastVerifiedOwner = null,
                passedCount = 0,
                droppedCount = 0,
                statusNote = "Owner voice profile cleared.",
                moduleError = null,
            )
        }
    }

    fun clearModuleError() {
        _state.update { it.copy(moduleError = null) }
    }

    /**
     * Cancels active AudioRecord mic capture safely when app backgrounds without
     * altering the saved owner voice signature or threshold.
     */
    fun onAppBackgrounded() {
        activeMicJob?.cancel()
        activeMicJob = null
        audioFilterEngine.resetSessionBuffers()
        _state.update { current ->
            val wasSampling = current.enrollmentStatus == OwnerEnrollmentStatus.ENROLLING || current.isVerifyingMic
            current.copy(
                isVerifyingMic = false,
                enrollmentStatus = if (ownerSignature != null) {
                    OwnerEnrollmentStatus.ENROLLED
                } else {
                    OwnerEnrollmentStatus.NOT_ENROLLED
                },
                statusNote = if (wasSampling) {
                    "Mic sampling paused safely in background."
                } else {
                    current.statusNote
                },
            )
        }
    }

    fun release() {
        onAppBackgrounded()
    }

    @SuppressLint("MissingPermission")
    private fun captureShortBurstPcm(durationMs: Int): ShortArray {
        val ctx = appContext
        if (ctx != null && !NexioPermissionHelper.isMicrophoneGranted(ctx)) {
            return ShortArray(0)
        }
        val minBufBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufBytes <= 0) return ShortArray(0)

        val chunkSamples = (SAMPLE_RATE_HZ * FRAME_MS) / 1000 // 80 ms = 1280 samples
        val totalTargetSamples = (SAMPLE_RATE_HZ * durationMs) / 1000
        val bufferBytes = maxOf(minBufBytes, chunkSamples * 2 * 2)

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
        } catch (_: SecurityException) {
            return ShortArray(0)
        } catch (_: IllegalArgumentException) {
            return ShortArray(0)
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return ShortArray(0)
        }

        val collected = ArrayList<Short>(totalTargetSamples)
        val chunk = ShortArray(chunkSamples)
        return try {
            recorder.startRecording()
            while (collected.size < totalTargetSamples && coroutineContextActive()) {
                val read = recorder.read(chunk, 0, chunk.size)
                if (read > 0) {
                    for (i in 0 until read) {
                        collected.add(chunk[i])
                    }
                } else {
                    break
                }
            }
            val rawPcm = collected.toShortArray()
            audioFilterEngine.processBuffer(rawPcm, SAMPLE_RATE_HZ)
        } catch (_: Exception) {
            ShortArray(0)
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
    }

    private fun coroutineContextActive(): Boolean = scope.isActive

    private fun saveSignature(signature: FloatArray) {
        val serialized = signature.joinToString(",") { it.toString() }
        prefs?.edit()?.putString(KEY_SIGNATURE, serialized)?.apply()
    }

    private fun loadSavedSignature(): FloatArray? {
        val raw = prefs?.getString(KEY_SIGNATURE, null) ?: return null
        val parts = raw.split(",").mapNotNull { it.toFloatOrNull() }
        return if (parts.size == SIGNATURE_DIMS) parts.toFloatArray() else null
    }

    companion object {
        private const val PREFS_NAME = "nexio_owner_voice_prefs"
        private const val KEY_SIGNATURE = "owner_signature_v1"
        private const val KEY_GUARDIAN_ENABLED = "guardian_enabled"
        private const val KEY_THRESHOLD = "match_threshold"

        const val SAMPLE_RATE_HZ = 16_000
        const val FRAME_MS = 80
        private const val ENROLL_CAPTURE_MS = 2_200
        private const val VERIFY_CAPTURE_MS = 960
        private const val SIGNATURE_DIMS = 12
        private const val MIN_THRESHOLD = 0.60f
        private const val MAX_THRESHOLD = 0.94f
        private const val MIN_SPEECH_RMS = 0.012f

        private val BAND_FREQUENCIES_HZ = floatArrayOf(
            150f, 260f, 420f, 680f, 1100f, 1750f, 2700f, 3900f,
        )

        internal fun computeRms(samples: ShortArray): Float {
            if (samples.isEmpty()) return 0f
            var sumSq = 0.0
            for (s in samples) {
                val norm = s / 32768.0
                sumSq += norm * norm
            }
            return sqrt(sumSq / samples.size).toFloat()
        }

        internal fun buildVoiceSignatureFromStream(samples: ShortArray): FloatArray? {
            if (samples.size < 320) return null
            val frameLen = (SAMPLE_RATE_HZ * FRAME_MS) / 1000
            if (samples.size <= frameLen) {
                if (computeRms(samples) < MIN_SPEECH_RMS) return null
                return extractFrameSignature(samples)
            }

            val acc = FloatArray(SIGNATURE_DIMS)
            var voicedFrames = 0
            var offset = 0
            while (offset + frameLen <= samples.size) {
                val slice = samples.copyOfRange(offset, offset + frameLen)
                if (computeRms(slice) >= MIN_SPEECH_RMS) {
                    val feat = extractFrameSignature(slice)
                    for (i in 0 until SIGNATURE_DIMS) {
                        acc[i] += feat[i]
                    }
                    voicedFrames++
                }
                offset += frameLen
            }

            if (voicedFrames == 0) return null
            for (i in 0 until SIGNATURE_DIMS) {
                acc[i] /= voicedFrames.toFloat()
            }
            return normalizeL2(acc)
        }

        internal fun extractFrameSignature(frame: ShortArray): FloatArray {
            val out = FloatArray(SIGNATURE_DIMS)
            if (frame.isEmpty()) return out

            val n = frame.size
            val normalized = FloatArray(n) { frame[it] / 32768f }

            // 1. 8 vocal formant Goertzel band energies (log compressed)
            var weightedFreqSum = 0f
            var bandEnergySum = 0f
            for (b in BAND_FREQUENCIES_HZ.indices) {
                val power = goertzelPower(normalized, BAND_FREQUENCIES_HZ[b], SAMPLE_RATE_HZ)
                val logMag = ln(1.0 + power * 100.0).toFloat()
                out[b] = logMag
                weightedFreqSum += BAND_FREQUENCIES_HZ[b] * logMag
                bandEnergySum += logMag
            }

            // 2. Zero-crossing rate proxy
            var zcrCount = 0
            var peak = 0f
            var sumSq = 0f
            for (i in 0 until n) {
                val v = normalized[i]
                val absV = if (v < 0f) -v else v
                if (absV > peak) peak = absV
                sumSq += v * v
                if (i > 0 && ((normalized[i - 1] >= 0f && v < 0f) || (normalized[i - 1] < 0f && v >= 0f))) {
                    zcrCount++
                }
            }
            val rms = sqrt(sumSq / n).coerceAtLeast(1e-5f)
            out[8] = (zcrCount.toFloat() / n.toFloat()) * 4.0f

            // 3. Human vocal pitch proxy via normalized lag autocorrelation (85 Hz .. 320 Hz)
            val minLag = (SAMPLE_RATE_HZ / 320).coerceAtLeast(10)
            val maxLag = (SAMPLE_RATE_HZ / 85).coerceAtMost(n / 2)
            var bestCorr = 0f
            var bestLag = minLag
            if (maxLag > minLag) {
                for (lag in minLag..maxLag step 2) {
                    var corr = 0f
                    for (i in 0 until (n - lag)) {
                        corr += normalized[i] * normalized[i + lag]
                    }
                    if (corr > bestCorr) {
                        bestCorr = corr
                        bestLag = lag
                    }
                }
            }
            val pitchHz = SAMPLE_RATE_HZ.toFloat() / bestLag.toFloat()
            out[9] = ((pitchHz - 75f) / 260f).coerceIn(0f, 1.5f) * 2.5f

            // 4. Spectral centroid proxy
            val centroidHz = if (bandEnergySum > 1e-4f) weightedFreqSum / bandEnergySum else 0f
            out[10] = (centroidHz / 2500f).coerceIn(0f, 1.5f) * 2.0f

            // 5. Crest factor (live speech dynamics vs compressed TV/music background)
            val crest = (peak / rms).coerceIn(1f, 8f)
            out[11] = (crest / 6f) * 1.5f

            return normalizeL2(out)
        }

        private fun goertzelPower(samples: FloatArray, targetHz: Float, sampleRate: Int): Double {
            val omega = (2.0 * PI * targetHz) / sampleRate.toDouble()
            val coeff = 2.0 * cos(omega)
            var sPrev = 0.0
            var sPrev2 = 0.0
            for (x in samples) {
                val s = x + coeff * sPrev - sPrev2
                sPrev2 = sPrev
                sPrev = s
            }
            val power = sPrev2 * sPrev2 + sPrev * sPrev - coeff * sPrev * sPrev2
            return (power / (samples.size.toDouble() * samples.size.toDouble())).coerceAtLeast(0.0)
        }

        private fun normalizeL2(vec: FloatArray): FloatArray {
            var sumSq = 0f
            for (v in vec) sumSq += v * v
            val norm = sqrt(sumSq)
            if (norm <= 1e-6f) return vec
            return FloatArray(vec.size) { vec[it] / norm }
        }

        internal fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size || a.isEmpty()) return 0f
            var dot = 0f
            var na = 0f
            var nb = 0f
            for (i in a.indices) {
                dot += a[i] * b[i]
                na += a[i] * a[i]
                nb += b[i] * b[i]
            }
            val denom = sqrt(na) * sqrt(nb)
            return if (denom <= 1e-6f) 0f else (dot / denom)
        }
    }
}
