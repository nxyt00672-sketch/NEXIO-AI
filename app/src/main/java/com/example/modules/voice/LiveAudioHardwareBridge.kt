package com.example.modules.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import com.example.core.permissions.NexioPermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

interface LiveAudioDevice {
    fun startCapture(
        useSystemAudioCapture: Boolean,
        onPcmChunk: (pcm16kBytes: ByteArray, rmsEnergy: Float) -> Unit,
        onError: (String) -> Unit,
    )
    fun enqueueOutputAudio(pcmBytes: ByteArray, sampleRateHz: Int)
    fun flushOutputAudio()
    fun stopAll()
    fun setOutputRmsListener(listener: ((Float) -> Unit)?) {}
    fun playOneShotPcm(
        pcmBytes: ByteArray,
        sampleRateHz: Int,
        onComplete: (completedCleanly: Boolean) -> Unit,
    ) {
        onComplete(true)
    }
    fun stopOneShotPcm() {}
}

/**
 * Full-duplex low-latency PCM audio engine for Gemini Live API:
 * - Captures 16 kHz 16-bit mono PCM microphone audio (VOICE_COMMUNICATION + AEC + NoiseSuppressor + 10ms AudioFilterEngine).
 * - Optionally mixes or captures 16 kHz Android system/video playback audio on API 29+ when MediaProjection is active.
 * - Streams 24 kHz 16-bit mono PCM output directly through [AudioTrack] with immediate barge-in flush.
 */
class AndroidLiveAudioDevice(
    private val context: Context,
    private val audioFilterEngine: AudioFilterEngine,
) : LiveAudioDevice {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var captureJob: Job? = null
    private var playbackJob: Job? = null
    private var oneShotJob: Job? = null

    private var audioRecord: AudioRecord? = null
    private var playbackCaptureRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null

    @Volatile
    private var audioTrack: AudioTrack? = null

    @Volatile
    private var oneShotTrack: AudioTrack? = null

    @Volatile
    private var currentOutputRateHz: Int = OUTPUT_SAMPLE_RATE_HZ

    @Volatile
    private var outputRmsListener: ((Float) -> Unit)? = null

    private data class OutputChunk(val bytes: ByteArray, val rateHz: Int)
    private val outputQueue = Channel<OutputChunk>(capacity = 256)

    override fun setOutputRmsListener(listener: ((Float) -> Unit)?) {
        outputRmsListener = listener
    }

    @SuppressLint("MissingPermission")
    override fun startCapture(
        useSystemAudioCapture: Boolean,
        onPcmChunk: (pcm16kBytes: ByteArray, rmsEnergy: Float) -> Unit,
        onError: (String) -> Unit,
    ) {
        stopCaptureInternal()
        ensurePlaybackLoop()

        captureJob = ioScope.launch {
            if (!NexioPermissionHelper.isMicrophoneGranted(context)) {
                onError("Microphone permission was revoked. Grant mic access to continue.")
                return@launch
            }
            val minBufBytes = AudioRecord.getMinBufferSize(
                INPUT_SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(CHUNK_BYTES_20MS * 4)

            val micRecord = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    INPUT_SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBufBytes,
                )
            }.getOrNull()

            if (micRecord == null || micRecord.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { micRecord?.release() }
                onError("Unable to open microphone audio stream.")
                return@launch
            }
            audioRecord = micRecord

            if (AcousticEchoCanceler.isAvailable()) {
                runCatching {
                    aec = AcousticEchoCanceler.create(micRecord.audioSessionId)?.apply { enabled = true }
                }
            }
            if (NoiseSuppressor.isAvailable()) {
                runCatching {
                    ns = NoiseSuppressor.create(micRecord.audioSessionId)?.apply { enabled = true }
                }
            }

            if (useSystemAudioCapture && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val projection = MediaCaptureConsentHolder.activeProjection
                if (projection != null) {
                    runCatching {
                        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .build()
                        val sysFormat = AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(INPUT_SAMPLE_RATE_HZ)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                        playbackCaptureRecord = AudioRecord.Builder()
                            .setAudioFormat(sysFormat)
                            .setBufferSizeInBytes(minBufBytes)
                            .setAudioPlaybackCaptureConfig(captureConfig)
                            .build()
                            .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
                        playbackCaptureRecord?.startRecording()
                    }
                }
            }

            runCatching { micRecord.startRecording() }.onFailure { err ->
                stopCaptureInternal()
                onError(err.message ?: "Unable to start mic capture.")
                return@launch
            }

            val micShorts = ShortArray(CHUNK_SAMPLES_20MS)
            val sysShorts = ShortArray(CHUNK_SAMPLES_20MS)
            val pcmOutBytes = ByteArray(CHUNK_BYTES_20MS)
            val byteBuf = ByteBuffer.wrap(pcmOutBytes).order(ByteOrder.LITTLE_ENDIAN)

            try {
                while (isActive && audioRecord === micRecord) {
                    val readCount = micRecord.read(micShorts, 0, micShorts.size, AudioRecord.READ_BLOCKING)
                    if (readCount <= 0) {
                        delay(10L)
                        continue
                    }

                    val slice = if (readCount == micShorts.size) micShorts else micShorts.copyOf(readCount)
                    val filteredMic = audioFilterEngine.processBuffer(slice, INPUT_SAMPLE_RATE_HZ)

                    // Mix system/video playback audio if Premium MediaProjection playback capture is active
                    val sysRec = playbackCaptureRecord
                    if (sysRec != null && sysRec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        val sysRead = sysRec.read(sysShorts, 0, filteredMic.size, AudioRecord.READ_NON_BLOCKING)
                        if (sysRead > 0) {
                            for (i in 0 until minOf(sysRead, filteredMic.size)) {
                                val mixed = filteredMic[i].toInt() + sysShorts[i].toInt()
                                filteredMic[i] = mixed.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                            }
                        }
                    }

                    var sumSq = 0.0
                    byteBuf.clear()
                    for (i in filteredMic.indices) {
                        val s = filteredMic[i]
                        sumSq += (s * s).toDouble()
                        byteBuf.putShort(s)
                    }
                    val rms = sqrt(sumSq / filteredMic.size.coerceAtLeast(1)).toFloat()
                    val chunkCopy = if (filteredMic.size == CHUNK_SAMPLES_20MS) {
                        pcmOutBytes.copyOf()
                    } else {
                        pcmOutBytes.copyOf(filteredMic.size * 2)
                    }
                    onPcmChunk(chunkCopy, rms)
                }
            } catch (_: SecurityException) {
                onError("Microphone permission was revoked while listening.")
            } finally {
                if (audioRecord === micRecord) {
                    runCatching { aec?.release() }
                    aec = null
                    runCatching { ns?.release() }
                    ns = null
                    runCatching { micRecord.stop() }
                    runCatching { micRecord.release() }
                    audioRecord = null
                    runCatching { playbackCaptureRecord?.stop() }
                    runCatching { playbackCaptureRecord?.release() }
                    playbackCaptureRecord = null
                }
            }
        }
    }

    private fun ensurePlaybackLoop() {
        if (playbackJob?.isActive == true) return
        playbackJob = ioScope.launch {
            while (isActive) {
                val chunk = outputQueue.receive()
                val track = getOrCreateTrack(chunk.rateHz) ?: continue
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    runCatching { track.play() }
                }
                outputRmsListener?.invoke(computePcm16RmsNormalized(chunk.bytes))
                runCatching {
                    track.write(chunk.bytes, 0, chunk.bytes.size, AudioTrack.WRITE_BLOCKING)
                }
            }
        }
    }

    private fun getOrCreateTrack(sampleRateHz: Int): AudioTrack? {
        val existing = audioTrack
        if (existing != null && currentOutputRateHz == sampleRateHz && existing.state == AudioTrack.STATE_INITIALIZED) {
            return existing
        }
        runCatching {
            existing?.pause()
            existing?.flush()
            existing?.release()
        }
        val minSize = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val created = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRateHz)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(minSize * 2)
                .build()
        }.getOrNull()

        if (created == null || created.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { created?.release() }
            audioTrack = null
            return null
        }
        currentOutputRateHz = sampleRateHz
        audioTrack = created
        runCatching { created.play() }
        return created
    }

    override fun enqueueOutputAudio(pcmBytes: ByteArray, sampleRateHz: Int) {
        if (pcmBytes.isEmpty()) return
        ensurePlaybackLoop()
        outputQueue.trySend(OutputChunk(pcmBytes, sampleRateHz))
    }

    override fun flushOutputAudio() {
        while (outputQueue.tryReceive().isSuccess) {
            // drain queued output PCM immediately for instant barge-in
        }
        outputRmsListener?.invoke(0f)
        val track = audioTrack ?: return
        runCatching {
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                track.pause()
                track.flush()
                track.play()
            }
        }
    }

    override fun playOneShotPcm(
        pcmBytes: ByteArray,
        sampleRateHz: Int,
        onComplete: (completedCleanly: Boolean) -> Unit,
    ) {
        stopOneShotPcm()
        if (pcmBytes.isEmpty()) {
            onComplete(true)
            return
        }
        oneShotJob = ioScope.launch {
            var completed = false
            var track: AudioTrack? = null
            try {
                val minSize = AudioTrack.getMinBufferSize(
                    sampleRateHz,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(4096)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRateHz)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(minSize * 2)
                    .build()

                if (track.state != AudioTrack.STATE_INITIALIZED) {
                    runCatching { track.release() }
                    onComplete(false)
                    return@launch
                }
                oneShotTrack = track
                track.play()

                val chunkBytes = 4096
                var offset = 0
                while (isActive && offset < pcmBytes.size) {
                    val count = minOf(chunkBytes, pcmBytes.size - offset)
                    val written = track.write(pcmBytes, offset, count, AudioTrack.WRITE_BLOCKING)
                    if (written <= 0) break
                    outputRmsListener?.invoke(computePcm16RmsNormalized(pcmBytes.copyOfRange(offset, offset + count)))
                    offset += written
                }

                val totalFrames = pcmBytes.size / 2
                val expectedMs = ((totalFrames * 1000L) / sampleRateHz.coerceAtLeast(8_000)).coerceAtLeast(150L)
                val deadline = System.currentTimeMillis() + expectedMs + 600L
                while (isActive && System.currentTimeMillis() < deadline) {
                    val head = runCatching { track.playbackHeadPosition }.getOrDefault(totalFrames)
                    if (head >= totalFrames) break
                    delay(40L)
                }
                completed = isActive
            } catch (_: Throwable) {
                completed = false
            } finally {
                outputRmsListener?.invoke(0f)
                oneShotTrack = null
                runCatching {
                    track?.pause()
                    track?.flush()
                    track?.release()
                }
                onComplete(completed)
            }
        }
    }

    override fun stopOneShotPcm() {
        oneShotJob?.cancel()
        oneShotJob = null
        val track = oneShotTrack
        oneShotTrack = null
        outputRmsListener?.invoke(0f)
        runCatching {
            track?.pause()
            track?.flush()
            track?.release()
        }
    }

    override fun stopAll() {
        stopCaptureInternal()
        stopOneShotPcm()
        while (outputQueue.tryReceive().isSuccess) { }
        outputRmsListener?.invoke(0f)
        playbackJob?.cancel()
        playbackJob = null
        val track = audioTrack
        audioTrack = null
        runCatching {
            track?.pause()
            track?.flush()
            track?.release()
        }
    }

    private fun computePcm16RmsNormalized(bytes: ByteArray): Float {
        if (bytes.size < 2) return 0f
        var sumSq = 0.0
        val sampleCount = bytes.size / 2
        var i = 0
        while (i + 1 < bytes.size) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt()
            val sample = (hi shl 8) or lo
            sumSq += (sample * sample).toDouble()
            i += 2
        }
        val rms = sqrt(sumSq / sampleCount.coerceAtLeast(1)).toFloat()
        return (rms / 6_500f).coerceIn(0f, 1f)
    }

    private fun stopCaptureInternal() {
        captureJob?.cancel()
        captureJob = null
        runCatching { aec?.release() }
        aec = null
        runCatching { ns?.release() }
        ns = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        runCatching {
            playbackCaptureRecord?.stop()
            playbackCaptureRecord?.release()
        }
        playbackCaptureRecord = null
    }

    companion object {
        const val INPUT_SAMPLE_RATE_HZ = 16_000
        const val OUTPUT_SAMPLE_RATE_HZ = 24_000
        const val CHUNK_SAMPLES_20MS = 320 // 20 ms at 16 kHz
        const val CHUNK_BYTES_20MS = CHUNK_SAMPLES_20MS * 2
    }
}
