package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat as AndroidAudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import android.os.Process
import com.example.data.model.AudioDiagnosticsSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

data class MicTestResult(
    val originalFile: File,
    val denoisedFile: File,
    val metrics: NoiseReductionMetrics?,
    val actualSampleRate: Int,
    val audioSource: String,
    val rnnoiseInitOk: Boolean,
    val rnnoiseLatencyAvgMs: Float,
    val underrunCount: Int,
    val aecDisabled: Boolean,
    val errorNote: String? = null
)

object MicDiagnosticsRunner {

    private const val TARGET_TEST_RATE = 48000
    private const val FALLBACK_TEST_RATE = 44100

    /**
     * Captures a short (~5 s) real microphone clip to cacheDir (never modifies Library recordings),
     * runs RNNoise denoising (+ 75 Hz HPF + soft limiter), and measures real before/after audio stats.
     */
    @SuppressLint("MissingPermission")
    suspend fun runMicTest(
        context: Context,
        strength: Float,
        onStage: (String, Float) -> Unit
    ): Result<MicTestResult> = withContext(Dispatchers.IO) {
        val diagDir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        val rawWav = File(diagDir, "mic_test_original.wav")
        val input48k = File(diagDir, "mic_test_48k.wav")
        val denoisedWav = File(diagDir, "mic_test_denoised.wav")

        runCatching {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }

            val rate = if (AudioRecord.getMinBufferSize(
                    TARGET_TEST_RATE,
                    AndroidAudioFormat.CHANNEL_IN_MONO,
                    AndroidAudioFormat.ENCODING_PCM_16BIT
                ) > 0
            ) TARGET_TEST_RATE else FALLBACK_TEST_RATE

            val minBuf = AudioRecord.getMinBufferSize(
                rate,
                AndroidAudioFormat.CHANNEL_IN_MONO,
                AndroidAudioFormat.ENCODING_PCM_16BIT
            )
            require(minBuf > 0) { "Microphone could not be configured for diagnostic capture." }
            val bufSize = max(minBuf * 4, 16384)

            val supportsUnprocessed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching {
                    val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    am?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)
                        .equals("true", ignoreCase = true)
                }.getOrDefault(false)
            } else false

            var sourceName = if (supportsUnprocessed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                "UNPROCESSED"
            } else "MIC"
            val audioSource = if (supportsUnprocessed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                MediaRecorder.AudioSource.UNPROCESSED
            } else MediaRecorder.AudioSource.MIC

            var recorder = runCatching {
                AudioRecord(audioSource, rate, AndroidAudioFormat.CHANNEL_IN_MONO, AndroidAudioFormat.ENCODING_PCM_16BIT, bufSize)
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder?.release()
                sourceName = "MIC"
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    rate,
                    AndroidAudioFormat.CHANNEL_IN_MONO,
                    AndroidAudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
            }
            check(recorder.state == AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                "Unable to initialize microphone hardware for test."
            }

            var aec: AcousticEchoCanceler? = null
            var aecDisabled = false
            try {
                if (AcousticEchoCanceler.isAvailable()) {
                    runCatching {
                        aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply {
                            enabled = false
                            aecDisabled = !enabled
                        }
                    }
                }

                val actualRate = recorder.sampleRate
                val targetFrames = actualRate * 4 // 4 seconds for quick diagnostic feedback
                val readBuf = ByteArray(2048) // 1024 mono 16-bit samples
                val expectedChunkMs = (1024 * 1000.0) / actualRate.coerceAtLeast(1)
                val overrunThresholdMs = max(expectedChunkMs * 2.5, 80.0)
                var overrunCount = 0

                onStage("Recording 4-second mic sample…", 0.05f)
                recorder.startRecording()
                var lastReadNs = System.nanoTime()

                var framesRecorded = 0
                FileOutputStream(rawWav).use { out ->
                    out.write(WavUtils.createWavHeader(0L, actualRate, 1, 16))
                    while (framesRecorded < targetFrames) {
                        val read = recorder.read(readBuf, 0, readBuf.size)
                        val nowNs = System.nanoTime()
                        if (read > 0) {
                            if ((nowNs - lastReadNs) / 1_000_000.0 > overrunThresholdMs) {
                                overrunCount++
                            }
                            lastReadNs = nowNs
                            val aligned = (read / 2) * 2
                            if (aligned > 0) {
                                out.write(readBuf, 0, aligned)
                                framesRecorded += aligned / 2
                                val frac = (framesRecorded.toFloat() / targetFrames).coerceIn(0f, 1f)
                                onStage("Recording 4-second mic sample…", 0.05f + frac * 0.55f)
                            }
                        } else if (read < 0) {
                            break
                        }
                    }
                }

                runCatching { recorder.stop() }
                val underruns = overrunCount

                WavUtils.updateWavHeader(rawWav, actualRate, 1, 16)
                check(rawWav.length() > 44L) { "No audio captured from microphone." }

                onStage("Preparing 48 kHz test clip…", 0.65f)
                val rnnoiseInput = if (actualRate == RnnoiseDsp.RNNOISE_SAMPLE_RATE) {
                    rawWav
                } else {
                    FfmpegAudioEngine.decodeTo48kWav(
                        source = rawWav,
                        destWav = input48k,
                        channels = 1,
                        threads = 2
                    )
                }

                onStage("Running offline RNNoise denoising…", 0.72f)
                var rnnoiseInitOk = false
                var avgLatMs = 0f
                var errorNote: String? = null
                val nrAttempt = runCatching {
                    RnnoiseEngine.enhanceWav48k(
                        inputWav48k = rnnoiseInput,
                        outputWav48k = denoisedWav,
                        strength = strength.coerceIn(0f, 1f),
                        applyHighPass = true
                    )
                }
                nrAttempt.onSuccess { res ->
                    rnnoiseInitOk = true
                    avgLatMs = res.avgFrameLatencyMs
                }.onFailure { err ->
                    errorNote = "RNNoise failed: ${err.localizedMessage ?: "unknown error"}"
                    rnnoiseInput.copyTo(denoisedWav, overwrite = true)
                }

                onStage("Measuring before & after noise levels…", 0.92f)
                val metrics = RnnoiseDsp.compareWavFiles(rnnoiseInput, denoisedWav)
                onStage("Diagnostic test complete", 1f)

                MicTestResult(
                    originalFile = rawWav,
                    denoisedFile = denoisedWav,
                    metrics = metrics,
                    actualSampleRate = actualRate,
                    audioSource = sourceName,
                    rnnoiseInitOk = rnnoiseInitOk,
                    rnnoiseLatencyAvgMs = avgLatMs,
                    underrunCount = underruns,
                    aecDisabled = aecDisabled,
                    errorNote = errorNote
                )
            } finally {
                runCatching { aec?.release() }
                runCatching { recorder.release() }
                runCatching { if (input48k.exists()) input48k.delete() }
            }
        }
    }

    fun toDiagnosticsSnapshot(res: MicTestResult, strength: Float): AudioDiagnosticsSnapshot {
        val orig = res.metrics?.original
        return AudioDiagnosticsSnapshot(
            hasSessionData = true,
            lastUpdatedMs = System.currentTimeMillis(),
            micInputRmsDbFs = orig?.rmsDbFs ?: -96f,
            peakDbFs = orig?.peakDbFs ?: -96f,
            clippingCount = orig?.clippingCount ?: 0,
            estimatedNoiseFloorDbFs = orig?.noiseFloorDbFs ?: -96f,
            actualSampleRate = res.actualSampleRate,
            activeFormat = "WAV (16-bit PCM test)",
            activeAudioSource = res.audioSource,
            activeEffects = if (res.aecDisabled) "75 Hz HPF + RNNoise · AEC Off" else "75 Hz HPF + RNNoise",
            rnnoiseInitStatus = if (res.rnnoiseInitOk) "Initialized OK (48 kHz / 480 frames)" else "Init failed",
            rnnoiseProcessingStatus = if (res.rnnoiseInitOk) {
                "Verified (${(strength * 100).toInt()}%)"
            } else (res.errorNote ?: "Unavailable"),
            ffmpegAvailable = FfmpegAudioEngine.isAvailable(),
            avgProcessLatencyMs = res.rnnoiseLatencyAvgMs,
            maxProcessLatencyMs = res.rnnoiseLatencyAvgMs,
            bufferUnderrunCount = res.underrunCount,
            droppedEncoderChunks = 0,
            liveFallbackStatus = if (res.rnnoiseInitOk) "Healthy" else "Fallback needed"
        )
    }
}
