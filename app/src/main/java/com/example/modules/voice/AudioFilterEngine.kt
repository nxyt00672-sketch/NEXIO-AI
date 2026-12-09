package com.example.modules.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tanh

enum class NoiseFilterMode(val label: String, val attenuationFloor: Float, val gateThresholdMultiplier: Float) {
    BALANCED("Balanced", attenuationFloor = 0.24f, gateThresholdMultiplier = 1.65f),
    STRONG("Strong", attenuationFloor = 0.10f, gateThresholdMultiplier = 2.05f),
    OFF("Bypass", attenuationFloor = 1.0f, gateThresholdMultiplier = 0.0f),
}

data class AudioFilterState(
    val enabled: Boolean = true,
    val mode: NoiseFilterMode = NoiseFilterMode.BALANCED,
    val frameDurationMs: Int = AudioFilterEngine.FRAME_DURATION_MS,
    val backendLabel: String = AudioFilterEngine.DEFAULT_BACKEND_LABEL,
    val framesProcessed: Long = 0L,
    val lastProcessTimeMs: Float = 0f,
    val lastNoiseFloorRms: Float = 0f,
    val fallbackActive: Boolean = false,
    val errorNote: String? = null,
)

/**
 * Optional external native denoiser hook (e.g. RNNoise / DeepFilterNet JNI wrapper).
 * Any exception thrown here triggers automatic fallback to [AudioFilterEngine]'s built-in 10 ms DSP filter.
 */
interface ExternalFrameDenoiser {
    val name: String
    fun process10MsFrame(frame: FloatArray, sampleRateHz: Int): FloatArray
    fun reset() {}
}

/**
 * Modular, thermal-safe 10 ms real-time audio clarity & noise filter engine.
 *
 * Processes 16 kHz mono PCM frames in 10 ms chunks (160 samples/frame):
 * 1. 85 Hz 1st-order high-pass filter removes handling rumble and 50/60 Hz hum.
 * 2. Asymmetric minimum-floor RMS tracker estimates ambient stationary noise.
 * 3. Smooth soft-gate attenuation reduces background noise without clipping human speech.
 * 4. Soft clarity limiter prevents digital clipping spikes before STT / Om voice gating.
 *
 * Zero model asset bloat, sub-millisecond per-frame CPU overhead, and full error isolation.
 */
class AudioFilterEngine(
    private val externalDenoiser: ExternalFrameDenoiser? = null,
) {
    private val _state = MutableStateFlow(
        AudioFilterState(
            backendLabel = externalDenoiser?.name ?: DEFAULT_BACKEND_LABEL,
        ),
    )
    val state: StateFlow<AudioFilterState> = _state.asStateFlow()

    // Filter state protected by lock for thread-safe audio IO and UI resets
    private val lock = Any()
    private var prevInput = 0f
    private var prevOutput = 0f
    private var prevPreEmphasis = 0f
    private var estimatedNoiseFloor = INITIAL_NOISE_FLOOR_RMS
    private var smoothedGain = 1.0f

    fun setEnabled(enabled: Boolean) {
        _state.update { current ->
            current.copy(
                enabled = enabled,
                mode = if (enabled && current.mode == NoiseFilterMode.OFF) {
                    NoiseFilterMode.BALANCED
                } else {
                    current.mode
                },
                errorNote = null,
            )
        }
        if (!enabled) {
            resetSessionBuffers()
        }
    }

    fun setMode(mode: NoiseFilterMode) {
        _state.update {
            it.copy(
                enabled = mode != NoiseFilterMode.OFF,
                mode = mode,
                errorNote = null,
            )
        }
        if (mode == NoiseFilterMode.OFF) {
            resetSessionBuffers()
        }
    }

    fun clearError() {
        _state.update { it.copy(errorNote = null, fallbackActive = false) }
    }

    fun resetSessionBuffers() {
        synchronized(lock) {
            prevInput = 0f
            prevOutput = 0f
            prevPreEmphasis = 0f
            estimatedNoiseFloor = INITIAL_NOISE_FLOOR_RMS
            smoothedGain = 1.0f
            runCatching { externalDenoiser?.reset() }
        }
    }

    /**
     * Filters an entire PCM buffer in 10 ms frames.
     * On any error, returns the original [samples] safely with [AudioFilterState.fallbackActive] = true.
     */
    fun processBuffer(samples: ShortArray, sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ): ShortArray {
        val snapshot = _state.value
        if (!snapshot.enabled || snapshot.mode == NoiseFilterMode.OFF || samples.isEmpty()) {
            return samples
        }

        val startNs = System.nanoTime()
        return try {
            val safeRate = sampleRateHz.coerceIn(8_000, 48_000)
            val frameLen = ((safeRate * FRAME_DURATION_MS) / 1000).coerceAtLeast(80)
            val out = ShortArray(samples.size)
            val floatFrame = FloatArray(frameLen)
            var processedFrames = 0L

            synchronized(lock) {
                var offset = 0
                while (offset < samples.size) {
                    val count = minOf(frameLen, samples.size - offset)
                    for (i in 0 until count) {
                        floatFrame[i] = samples[offset + i] / 32768f
                    }
                    if (count < frameLen) {
                        for (i in count until frameLen) {
                            floatFrame[i] = 0f
                        }
                    }

                    val filtered = processFrameInternal(
                        frame = floatFrame,
                        validLength = count,
                        sampleRateHz = safeRate,
                        mode = snapshot.mode,
                    )

                    for (i in 0 until count) {
                        val clamped = (filtered[i].coerceIn(-1f, 1f) * 32767f).toInt()
                        out[offset + i] = clamped.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    }
                    processedFrames++
                    offset += count
                }
            }

            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000f).coerceAtLeast(0.01f)
            _state.update {
                it.copy(
                    framesProcessed = it.framesProcessed + processedFrames,
                    lastProcessTimeMs = elapsedMs,
                    lastNoiseFloorRms = estimatedNoiseFloor,
                    fallbackActive = it.fallbackActive && externalDenoiser != null,
                )
            }
            out
        } catch (t: Throwable) {
            _state.update {
                it.copy(
                    fallbackActive = true,
                    errorNote = "Audio filter bypassed safely (${t.message ?: "recoverable error"}).",
                )
            }
            samples
        }
    }

    /**
     * Processes a single 10 ms frame (`160` floats at `16 kHz`) cleanly inside [lock].
     */
    private fun processFrameInternal(
        frame: FloatArray,
        validLength: Int,
        sampleRateHz: Int,
        mode: NoiseFilterMode,
    ): FloatArray {
        val external = externalDenoiser
        if (external != null && !_state.value.fallbackActive) {
            try {
                val denoised = external.process10MsFrame(frame.copyOf(), sampleRateHz)
                if (denoised.size >= validLength) {
                    return denoised
                }
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        fallbackActive = true,
                        backendLabel = DEFAULT_BACKEND_LABEL,
                        errorNote = "External denoiser unavailable; using built-in 10 ms DSP.",
                    )
                }
            }
        }

        // Stage 1: 85 Hz 1st-order high-pass filter (removes mic rumble / DC / AC hum)
        // alpha = RC / (RC + dt) ~ 0.967 at 16 kHz for 85 Hz cutoff
        val rc = 1.0f / (2f * kotlin.math.PI.toFloat() * HIGH_PASS_CUTOFF_HZ)
        val dt = 1.0f / sampleRateHz.toFloat()
        val hpAlpha = (rc / (rc + dt)).coerceIn(0.85f, 0.99f)

        var sumSq = 0.0
        for (i in 0 until validLength) {
            val x = frame[i]
            val hp = hpAlpha * (prevOutput + x - prevInput)
            prevInput = x
            prevOutput = hp
            frame[i] = hp
            sumSq += (hp * hp).toDouble()
        }

        val frameRms = sqrt((sumSq / validLength.coerceAtLeast(1))).toFloat()

        // Stage 2: Asymmetric noise-floor estimator (fast decay down to quiet floor, very slow rise)
        estimatedNoiseFloor = if (frameRms < estimatedNoiseFloor) {
            estimatedNoiseFloor * 0.78f + frameRms * 0.22f
        } else {
            val capped = minOf(frameRms, estimatedNoiseFloor * 1.35f)
            estimatedNoiseFloor * 0.985f + capped * 0.015f
        }.coerceIn(0.0015f, 0.08f)

        // Stage 3: Soft-gate gain computation (RNNoise-style smooth VAD probability curve)
        val speechThreshold = estimatedNoiseFloor * mode.gateThresholdMultiplier
        val targetGain = when {
            frameRms >= speechThreshold * 1.4f -> 1.0f
            frameRms <= estimatedNoiseFloor * 1.05f -> mode.attenuationFloor
            else -> {
                val ratio = ((frameRms - estimatedNoiseFloor * 1.05f) /
                    (speechThreshold * 1.4f - estimatedNoiseFloor * 1.05f).coerceAtLeast(1e-4f))
                    .coerceIn(0f, 1f)
                mode.attenuationFloor + ratio * (1.0f - mode.attenuationFloor)
            }
        }

        // Smooth envelope per 10 ms frame: rapid attack for speech onsets, gentle release
        val envCoeff = if (targetGain > smoothedGain) 0.65f else 0.25f
        val startGain = smoothedGain
        val endGain = startGain + envCoeff * (targetGain - startGain)
        smoothedGain = endGain

        // Stage 4: Linear gain ramp + subtle clarity emphasis + soft clip guard
        val invLen = 1.0f / validLength.coerceAtLeast(1)
        for (i in 0 until validLength) {
            val g = startGain + (endGain - startGain) * (i * invLen)
            val gated = frame[i] * g
            val emphasized = gated + 0.14f * (gated - prevPreEmphasis)
            prevPreEmphasis = gated
            frame[i] = if (abs(emphasized) > 0.88f) tanh(emphasized.toDouble()).toFloat() else emphasized
        }

        return frame
    }

    companion object {
        const val FRAME_DURATION_MS = 10
        const val DEFAULT_SAMPLE_RATE_HZ = 16_000
        const val DEFAULT_BACKEND_LABEL = "10 ms Low-Latency DSP"
        private const val HIGH_PASS_CUTOFF_HZ = 85f
        private const val INITIAL_NOISE_FLOOR_RMS = 0.008f
    }
}
