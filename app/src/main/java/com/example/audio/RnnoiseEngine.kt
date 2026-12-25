package com.example.audio

import cn.enaium.rnnoise.Rnnoise
import cn.enaium.rnnoise.createRnnoise
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 2nd-order Butterworth biquad filter (high-pass or low-pass).
 * Stateful per channel so streaming chunks are processed continuously with zero boundary clicks.
 */
class BiquadFilter private constructor(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double
) {
    private var z1 = 0.0
    private var z2 = 0.0

    fun processSample(x: Float): Float {
        val xd = x.toDouble()
        val y = b0 * xd + z1
        z1 = b1 * xd - a1 * y + z2
        z2 = b2 * xd - a2 * y
        return y.toFloat()
    }

    fun processInPlace(samples: FloatArray, count: Int = samples.size) {
        val len = minOf(count, samples.size)
        for (i in 0 until len) {
            samples[i] = processSample(samples[i])
        }
    }

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    companion object {
        private const val BUTTERWORTH_Q = 0.7071067811865476

        fun highPass(sampleRate: Int, cutoffHz: Double, q: Double = BUTTERWORTH_Q): BiquadFilter {
            val safeRate = sampleRate.coerceAtLeast(8000).toDouble()
            val fc = cutoffHz.coerceIn(10.0, safeRate * 0.45)
            val omega = 2.0 * PI * fc / safeRate
            val sinW = sin(omega)
            val cosW = cos(omega)
            val alpha = sinW / (2.0 * q)

            val b0 = (1.0 + cosW) * 0.5
            val b1 = -(1.0 + cosW)
            val b2 = (1.0 + cosW) * 0.5
            val a0 = 1.0 + alpha
            val a1 = -2.0 * cosW
            val a2 = 1.0 - alpha

            return BiquadFilter(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        fun lowPass(sampleRate: Int, cutoffHz: Double, q: Double = BUTTERWORTH_Q): BiquadFilter {
            val safeRate = sampleRate.coerceAtLeast(8000).toDouble()
            val fc = cutoffHz.coerceIn(100.0, safeRate * 0.45)
            val omega = 2.0 * PI * fc / safeRate
            val sinW = sin(omega)
            val cosW = cos(omega)
            val alpha = sinW / (2.0 * q)

            val b0 = (1.0 - cosW) * 0.5
            val b1 = 1.0 - cosW
            val b2 = (1.0 - cosW) * 0.5
            val a0 = 1.0 + alpha
            val a1 = -2.0 * cosW
            val a2 = 1.0 - alpha

            return BiquadFilter(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }
    }
}

/**
 * Continuous-phase anti-aliased streaming resampler for live microphone capture.
 * Uses a 2nd-order Butterworth anti-aliasing low-pass filter plus 4-point Catmull-Rom
 * cubic interpolation while carrying fractional phase and tail samples across chunks,
 * eliminating the chunk-boundary clicks and severe aliasing of naive linear resampling.
 */
class StreamingResampler(
    private val fromRate: Int,
    private val toRate: Int
) {
    private val ratio = fromRate.toDouble() / toRate.toDouble()
    private val antiAliasPre = if (toRate < fromRate) {
        BiquadFilter.lowPass(fromRate, toRate * 0.42)
    } else null
    private val antiAliasPost = if (toRate > fromRate) {
        BiquadFilter.lowPass(toRate, fromRate * 0.42)
    } else null

    // Keep 3 previous input samples for cubic interpolation continuity across chunk edges.
    private var prev0 = 0f
    private var prev1 = 0f
    private var prev2 = 0f
    private var fractionalPos = 0.0
    private var workBuf = FloatArray(0)
    private var outBuf = FloatArray(0)

    fun process(input: FloatArray, inputLen: Int = input.size): FloatArray {
        val len = minOf(inputLen, input.size)
        if (len <= 0) return FloatArray(0)
        if (fromRate == toRate) {
            return input.copyOf(len)
        }

        val combinedLen = len + 3
        if (workBuf.size < combinedLen) workBuf = FloatArray(combinedLen + 256)
        workBuf[0] = prev0
        workBuf[1] = prev1
        workBuf[2] = prev2
        for (i in 0 until len) {
            val s = input[i]
            workBuf[3 + i] = antiAliasPre?.processSample(s) ?: s
        }

        // Valid interpolation range is [1, combinedLen - 2).
        val maxReadPos = (combinedLen - 2).toDouble()
        val estOut = (((maxReadPos - (1.0 + fractionalPos)) / ratio).toInt() + 2).coerceAtLeast(1)
        if (outBuf.size < estOut) outBuf = FloatArray(estOut + 256)

        var pos = 1.0 + fractionalPos
        var outCount = 0
        while (pos < maxReadPos) {
            val i1 = pos.toInt()
            val t = (pos - i1).toFloat()
            val y0 = workBuf[(i1 - 1).coerceIn(0, combinedLen - 1)]
            val y1 = workBuf[i1.coerceIn(0, combinedLen - 1)]
            val y2 = workBuf[(i1 + 1).coerceIn(0, combinedLen - 1)]
            val y3 = workBuf[(i1 + 2).coerceIn(0, combinedLen - 1)]
            val sample = cubicHermite(y0, y1, y2, y3, t)
            outBuf[outCount++] = (antiAliasPost?.processSample(sample) ?: sample).coerceIn(-1f, 1f)
            pos += ratio
        }

        // Advance phase relative to next chunk's index 1 (which corresponds to old combinedLen - 2).
        fractionalPos = (pos - maxReadPos).coerceAtLeast(0.0)
        prev0 = workBuf[(combinedLen - 3).coerceAtLeast(0)]
        prev1 = workBuf[(combinedLen - 2).coerceAtLeast(0)]
        prev2 = workBuf[(combinedLen - 1).coerceAtLeast(0)]

        return outBuf.copyOf(outCount)
    }

    fun reset() {
        prev0 = 0f
        prev1 = 0f
        prev2 = 0f
        fractionalPos = 0.0
        antiAliasPre?.reset()
        antiAliasPost?.reset()
    }

    private fun cubicHermite(y0: Float, y1: Float, y2: Float, y3: Float, t: Float): Float {
        val c0 = y1
        val c1 = 0.5f * (y2 - y0)
        val c2 = y0 - 2.5f * y1 + 2f * y2 - 0.5f * y3
        val c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2)
        return ((c3 * t + c2) * t + c1) * t + c0
    }
}

data class AudioSignalMetrics(
    val peakDbFs: Float = -96f,
    val rmsDbFs: Float = -96f,
    val noiseFloorDbFs: Float = -96f,
    val estimatedSnrDb: Float = 0f,
    val clippingCount: Int = 0,
    val dcOffset: Float = 0f,
    val durationMs: Long = 0L,
    val sampleRate: Int = 48000,
    val channels: Int = 1
)

data class NoiseReductionMetrics(
    val original: AudioSignalMetrics,
    val processed: AudioSignalMetrics,
    val noiseFloorDeltaDb: Float, // negative = quieter noise floor
    val speechRmsDeltaDb: Float,  // near 0 = speech volume preserved
    val peakReductionDb: Float
)

/**
 * Pure Kotlin DSP and measurement helpers for RNNoise integration.
 * Verified against cn.enaium.rnnoise:rnnoise-kmp-android:1.0.2-fixed.0.2.0 bytecode & .so:
 * - RnnoiseKt.RNNOISE_SAMPLE_SCALE = 32768.0f
 * - librnnoise_jni.so exports kRnnoiseSampleScale and scales input [-1, 1] -> [-32768, 32768]
 *   internally before calling rnnoise_process_frame, then scales output back to [-1, 1].
 */
object RnnoiseDsp {
    const val RNNOISE_SAMPLE_RATE = 48_000
    const val RNNOISE_FRAME_SIZE = 480 // 10 ms at 48 kHz
    const val LIVE_OVERLOAD_THRESHOLD_MS = 7.5f
    const val DEFAULT_HIGHPASS_HZ = 75.0
    const val SOFT_LIMIT_THRESHOLD = 0.891f // ~ -1.0 dBFS
    const val CLIP_CEILING = 0.999f

    fun pcm16ToNormalizedFloat(src: ShortArray, dst: FloatArray, count: Int = src.size) {
        val len = minOf(count, src.size, dst.size)
        for (i in 0 until len) {
            dst[i] = (src[i] / 32768f).coerceIn(-1f, 1f)
        }
    }

    fun normalizedFloatToPcm16(src: FloatArray, dst: ShortArray, count: Int = src.size) {
        val len = minOf(count, src.size, dst.size)
        for (i in 0 until len) {
            dst[i] = (src[i].coerceIn(-1f, 1f) * 32767f).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
    }

    /**
     * Gentle soft-knee peak limiter to prevent digital clipping on loud speech
     * without lowering overall volume on normal/quiet speech.
     */
    fun applySoftLimiter(samples: FloatArray, count: Int = samples.size, threshold: Float = SOFT_LIMIT_THRESHOLD) {
        val len = minOf(count, samples.size)
        val headroom = (1f - threshold).coerceAtLeast(0.05f)
        for (i in 0 until len) {
            val x = samples[i]
            val mag = abs(x)
            if (mag > threshold) {
                val excess = (mag - threshold) / headroom
                val limited = threshold + headroom * tanh(excess.toDouble()).toFloat()
                samples[i] = if (x >= 0f) limited.coerceAtMost(0.992f) else -limited.coerceAtMost(0.992f)
            }
        }
    }

    fun applyDryWetMix(
        original: FloatArray,
        denoised: FloatArray,
        strength: Float,
        output: FloatArray,
        count: Int = minOf(original.size, denoised.size, output.size)
    ) {
        val wet = strength.coerceIn(0f, 1f)
        val dry = 1f - wet
        for (i in 0 until count) {
            output[i] = (original[i] * dry + denoised[i] * wet).coerceIn(-1f, 1f)
        }
    }

    /**
     * Anti-aliased cubic resampler for batch conversion between sample rates.
     */
    fun resampleAntiAliased(input: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        if (input.isEmpty() || fromRate <= 0 || toRate <= 0 || fromRate == toRate) {
            return input.copyOf()
        }
        val resampler = StreamingResampler(fromRate, toRate)
        val expected = (input.size.toDouble() * toRate / fromRate).roundToInt().coerceAtLeast(1)
        val out = resampler.process(input, input.size)
        return when {
            out.size == expected -> out
            out.size > expected -> out.copyOf(expected)
            else -> out.copyOf(expected) // zero-padded tail to preserve exact sample count
        }
    }

    fun resampleLinear(input: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        if (input.isEmpty() || fromRate <= 0 || toRate <= 0 || fromRate == toRate) {
            return input.copyOf()
        }
        val ratio = fromRate.toDouble() / toRate.toDouble()
        val outLen = (input.size / ratio).roundToInt().coerceAtLeast(1)
        val out = FloatArray(outLen)
        val lastIdx = input.lastIndex
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, lastIdx)
            val idx1 = (idx0 + 1).coerceIn(0, lastIdx)
            val frac = (srcPos - idx0).toFloat()
            out[i] = input[idx0] + (input[idx1] - input[idx0]) * frac
        }
        return out
    }

    fun isCpuOverloaded(avgFrameProcessingMs: Float, thresholdMs: Float = LIVE_OVERLOAD_THRESHOLD_MS): Boolean {
        return avgFrameProcessingMs >= thresholdMs
    }

    fun linearToDbFs(value: Float): Float {
        return if (value > 0.0000158f) { // ~ -96 dBFS
            (20f * log10(value)).coerceIn(-96f, 0f)
        } else -96f
    }

    /**
     * Measures real signal properties from normalized float samples [-1f, 1f]:
     * peak dBFS, RMS dBFS, clipping count, DC offset, and 15th-percentile noise floor.
     */
    fun analyzeSamples(samples: FloatArray, sampleRate: Int, channels: Int = 1): AudioSignalMetrics {
        if (samples.isEmpty()) {
            return AudioSignalMetrics(sampleRate = sampleRate, channels = channels)
        }
        var peak = 0f
        var sumSq = 0.0
        var sum = 0.0
        var clipCount = 0

        for (s in samples) {
            val a = abs(s)
            if (a > peak) peak = a
            if (a >= CLIP_CEILING) clipCount++
            sumSq += s.toDouble() * s.toDouble()
            sum += s.toDouble()
        }

        val overallRms = sqrt(sumSq / samples.size).toFloat()
        val dc = (sum / samples.size).toFloat()

        // Estimate noise floor from 20 ms frame RMS energies (15th percentile ignores speech bursts).
        val frameSamples = max(1, (sampleRate * 0.020 * channels).roundToInt())
        val frameDbList = ArrayList<Float>((samples.size / frameSamples).coerceAtLeast(1))
        var offset = 0
        while (offset < samples.size) {
            val end = minOf(offset + frameSamples, samples.size)
            var fSumSq = 0.0
            for (i in offset until end) {
                val v = samples[i].toDouble()
                fSumSq += v * v
            }
            val fRms = sqrt(fSumSq / (end - offset)).toFloat()
            frameDbList.add(linearToDbFs(fRms))
            offset = end
        }
        frameDbList.sort()
        val p15Idx = ((frameDbList.size - 1) * 0.15f).roundToInt().coerceIn(0, frameDbList.lastIndex)
        val p90Idx = ((frameDbList.size - 1) * 0.90f).roundToInt().coerceIn(0, frameDbList.lastIndex)
        val noiseFloorDb = frameDbList[p15Idx]
        val speechRefDb = frameDbList[p90Idx]
        val snr = (speechRefDb - noiseFloorDb).coerceAtLeast(0f)

        val frames = samples.size / channels.coerceAtLeast(1)
        val durationMs = if (sampleRate > 0) (frames * 1000L) / sampleRate else 0L

        return AudioSignalMetrics(
            peakDbFs = linearToDbFs(peak),
            rmsDbFs = linearToDbFs(overallRms),
            noiseFloorDbFs = noiseFloorDb,
            estimatedSnrDb = snr,
            clippingCount = clipCount,
            dcOffset = dc,
            durationMs = durationMs,
            sampleRate = sampleRate,
            channels = channels
        )
    }

    /**
     * Reads a PCM WAV file and calculates real signal metrics.
     * Downsamples measurement stream evenly in memory if extremely large (> 45 s) to stay fast on Nokia G21.
     */
    fun analyzeWavFile(file: File, maxSecondsToAnalyze: Int = 60): AudioSignalMetrics? {
        val header = WavUtils.readWavHeader(file) ?: return null
        if (header.dataSize <= 0L) return null
        val bytesPerSample = (header.bitsPerSample / 8).coerceAtLeast(1)
        val frameSize = header.channels * bytesPerSample
        val totalFrames = header.dataSize / frameSize
        if (totalFrames <= 0L) return null

        val maxFrames = header.sampleRate.toLong() * maxSecondsToAnalyze
        val framesToRead = minOf(totalFrames, maxFrames).toInt()
        val floats = FloatArray(framesToRead * header.channels)
        val bufBytes = ((16384 / frameSize).coerceAtLeast(1)) * frameSize
        val readBuf = ByteArray(bufBytes)

        var outIdx = 0
        FileInputStream(file).use { input ->
            var skip = header.dataOffset
            while (skip > 0) {
                val s = input.skip(skip)
                if (s <= 0) break
                skip -= s
            }
            while (outIdx < floats.size) {
                val samplesLeft = floats.size - outIdx
                val bytesLeft = samplesLeft * bytesPerSample
                val toRead = minOf(readBuf.size, bytesLeft)
                val read = input.read(readBuf, 0, toRead)
                if (read <= 0) break
                val usable = (read / frameSize) * frameSize
                var bi = 0
                while (bi + bytesPerSample <= usable && outIdx < floats.size) {
                    val sample = when (header.bitsPerSample) {
                        8 -> ((readBuf[bi].toInt() and 0xFF) - 128) / 128f
                        24 -> {
                            var v = (readBuf[bi].toInt() and 0xFF) or
                                ((readBuf[bi + 1].toInt() and 0xFF) shl 8) or
                                (readBuf[bi + 2].toInt() shl 16)
                            if (v and 0x800000 != 0) v = v or -0x1000000
                            (v / 8388608f).coerceIn(-1f, 1f)
                        }
                        else -> {
                            val lo = readBuf[bi].toInt() and 0xFF
                            val hi = readBuf[bi + 1].toInt()
                            (((hi shl 8) or lo).toShort() / 32768f).coerceIn(-1f, 1f)
                        }
                    }
                    floats[outIdx++] = sample
                    bi += bytesPerSample
                }
            }
        }
        val slice = if (outIdx == floats.size) floats else floats.copyOf(outIdx)
        return analyzeSamples(slice, header.sampleRate, header.channels).copy(durationMs = header.durationMs)
    }

    fun compareWavFiles(originalWav: File, processedWav: File): NoiseReductionMetrics? {
        val orig = analyzeWavFile(originalWav) ?: return null
        val proc = analyzeWavFile(processedWav) ?: return null
        return NoiseReductionMetrics(
            original = orig,
            processed = proc,
            noiseFloorDeltaDb = proc.noiseFloorDbFs - orig.noiseFloorDbFs,
            speechRmsDeltaDb = proc.rmsDbFs - orig.rmsDbFs,
            peakReductionDb = orig.peakDbFs - proc.peakDbFs
        )
    }
}

data class RnnoiseResult(
    val outputFile: File,
    val averageVadProbability: Float,
    val frameCount: Int,
    val processingTimeMs: Long,
    val avgFrameLatencyMs: Float,
    val durationMs: Long,
    val metrics: NoiseReductionMetrics? = null
)

object RnnoiseEngine {

    fun isAvailable(): Boolean = runCatching {
        createRnnoise().use { it.frameSize == RnnoiseDsp.RNNOISE_FRAME_SIZE || it.frameSize > 0 }
    }.getOrDefault(false)

    /**
     * Enhances a 48 kHz 16-bit PCM WAV file offline using the bundled RNNoise neural network.
     * - Applies a gentle 75 Hz high-pass filter per channel before denoising to remove rumble/hum.
     * - Uses phase-aligned dry/wet blending (1-frame delay on dry signal to compensate for RNNoise's
     *   10 ms STFT overlap-add lookahead, preventing hollow comb-filtering artifacts).
     * - Applies a transparent soft peak limiter to prevent digital clipping.
     * - Preserves exact original sample count and duration.
     */
    suspend fun enhanceWav48k(
        inputWav48k: File,
        outputWav48k: File,
        strength: Float = 0.72f,
        applyHighPass: Boolean = true,
        onProgress: ((Float) -> Unit)? = null
    ): RnnoiseResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val header = WavUtils.readWavHeader(inputWav48k)
            ?: throw IllegalArgumentException("Input file is not a valid PCM WAV.")
        require(header.sampleRate == RnnoiseDsp.RNNOISE_SAMPLE_RATE) {
            "RNNoise requires 48 kHz input, got ${header.sampleRate} Hz."
        }
        require(header.bitsPerSample == 16) {
            "RNNoise requires 16-bit PCM input, got ${header.bitsPerSample}-bit."
        }

        val channels = header.channels.coerceIn(1, 2)
        val totalFrames = (header.dataSize / (channels * 2L)).coerceAtLeast(0L)
        if (totalFrames == 0L) {
            throw IllegalStateException("Audio file contains no samples.")
        }

        outputWav48k.parentFile?.mkdirs()
        if (outputWav48k.exists()) outputWav48k.delete()

        val instances = ArrayList<Rnnoise>(channels)
        val highPassFilters = Array(channels) {
            BiquadFilter.highPass(RnnoiseDsp.RNNOISE_SAMPLE_RATE, RnnoiseDsp.DEFAULT_HIGHPASS_HZ)
        }
        var vadSum = 0.0
        var totalChunks = 0
        var frameLatencySumMs = 0.0

        try {
            repeat(channels) {
                instances.add(createRnnoise())
            }
            val frameSize = instances.first().frameSize.coerceAtLeast(RnnoiseDsp.RNNOISE_FRAME_SIZE)
            val bytesPerChunk = frameSize * channels * 2
            val readBuf = ByteArray(bytesPerChunk)
            val writeBuf = ByteArray(bytesPerChunk)

            val inFloatPerCh = Array(channels) { FloatArray(frameSize) }
            val delayedDryPerCh = Array(channels) { FloatArray(frameSize) }
            val outFloatPerCh = Array(channels) { FloatArray(frameSize) }
            val mixedFloatPerCh = Array(channels) { FloatArray(frameSize) }
            var hasDelayedFrame = false

            FileInputStream(inputWav48k).use { input ->
                var skip = header.dataOffset
                while (skip > 0) {
                    val skipped = input.skip(skip)
                    if (skipped <= 0) break
                    skip -= skipped
                }

                FileOutputStream(outputWav48k).use { output ->
                    output.write(
                        WavUtils.createWavHeader(
                            pcmDataSize = totalFrames * channels * 2L,
                            sampleRate = RnnoiseDsp.RNNOISE_SAMPLE_RATE,
                            channels = channels,
                            bitsPerSample = 16
                        )
                    )

                    var framesProcessed = 0L
                    var remainingBytes = header.dataSize

                    while (remainingBytes > 0L) {
                        currentCoroutineContext().ensureActive()

                        val toRead = minOf(bytesPerChunk.toLong(), remainingBytes).toInt()
                        var bytesRead = 0
                        while (bytesRead < toRead) {
                            val r = input.read(readBuf, bytesRead, toRead - bytesRead)
                            if (r <= 0) break
                            bytesRead += r
                        }
                        if (bytesRead <= 0) break

                        val validFrames = (bytesRead / (channels * 2)).coerceAtMost(frameSize)
                        val bbIn = ByteBuffer.wrap(readBuf, 0, bytesRead).order(ByteOrder.LITTLE_ENDIAN)

                        // De-interleave & normalize PCM16 -> [-1f, 1f], zero-padding final tail frame.
                        for (i in 0 until frameSize) {
                            for (ch in 0 until channels) {
                                inFloatPerCh[ch][i] = if (i < validFrames) {
                                    (bbIn.short / 32768f).coerceIn(-1f, 1f)
                                } else 0f
                            }
                        }

                        // Gentle rumble/hum high-pass before RNNoise improves SNR & stops low-end pumping.
                        if (applyHighPass) {
                            for (ch in 0 until channels) {
                                highPassFilters[ch].processInPlace(inFloatPerCh[ch], frameSize)
                            }
                        }

                        val frameStartNs = System.nanoTime()
                        var chunkVad = 0f
                        for (ch in 0 until channels) {
                            chunkVad += instances[ch].processFrame(inFloatPerCh[ch], outFloatPerCh[ch])
                            // Use 1-frame delayed dry copy on subsequent frames to stay phase-aligned with RNNoise STFT.
                            val drySource = if (hasDelayedFrame) delayedDryPerCh[ch] else inFloatPerCh[ch]
                            RnnoiseDsp.applyDryWetMix(
                                original = drySource,
                                denoised = outFloatPerCh[ch],
                                strength = strength,
                                output = mixedFloatPerCh[ch],
                                count = frameSize
                            )
                            RnnoiseDsp.applySoftLimiter(mixedFloatPerCh[ch], frameSize)
                            inFloatPerCh[ch].copyInto(delayedDryPerCh[ch])
                        }
                        hasDelayedFrame = true
                        frameLatencySumMs += (System.nanoTime() - frameStartNs) / 1_000_000.0
                        vadSum += (chunkVad / channels)
                        totalChunks++

                        // Re-interleave only validFrames so output duration matches original exactly.
                        val bytesOut = validFrames * channels * 2
                        val bbOut = ByteBuffer.wrap(writeBuf, 0, bytesOut).order(ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until validFrames) {
                            for (ch in 0 until channels) {
                                val pcm = (mixedFloatPerCh[ch][i].coerceIn(-1f, 1f) * 32767f)
                                    .roundToInt()
                                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                    .toShort()
                                bbOut.putShort(pcm)
                            }
                        }
                        output.write(writeBuf, 0, bytesOut)

                        remainingBytes -= bytesRead.toLong()
                        framesProcessed += validFrames.toLong()
                        if (onProgress != null && totalChunks % 10 == 0) {
                            onProgress((framesProcessed.toFloat() / totalFrames.toFloat()).coerceIn(0f, 0.99f))
                        }
                    }
                }
            }

            WavUtils.updateWavHeader(outputWav48k, RnnoiseDsp.RNNOISE_SAMPLE_RATE, channels, 16)
            val metrics = RnnoiseDsp.compareWavFiles(inputWav48k, outputWav48k)
            onProgress?.invoke(1f)
            val elapsed = System.currentTimeMillis() - startMs
            val avgVad = if (totalChunks > 0) (vadSum / totalChunks).toFloat().coerceIn(0f, 1f) else 0f
            val avgLat = if (totalChunks > 0) (frameLatencySumMs / totalChunks).toFloat() else 0f
            val finalDurationMs = WavUtils.readWavHeader(outputWav48k)?.durationMs ?: header.durationMs
            RnnoiseResult(
                outputFile = outputWav48k,
                averageVadProbability = avgVad,
                frameCount = totalChunks,
                processingTimeMs = elapsed,
                avgFrameLatencyMs = avgLat,
                durationMs = finalDurationMs,
                metrics = metrics
            )
        } catch (t: Throwable) {
            runCatching { if (outputWav48k.exists()) outputWav48k.delete() }
            throw t
        } finally {
            instances.forEach { runCatching { it.close() } }
        }
    }
}

/**
 * Low-GC real-time RNNoise processor for live microphone capture.
 * Fixes from audit:
 * 1. Continuous-phase anti-aliased StreamingResampler replaces click-prone chunk linear resampling.
 * 2. Eliminates raw-byte duplication/clicks when buffered samples < 480 (emits empty array until a
 *    full 10 ms frame is ready, and flushes cleanly at stop).
 * 3. Pre-allocated per-channel scratch buffers eliminate GC churn on mid-range phones (Nokia G21).
 * 4. Gentle 75 Hz high-pass rumble cut + phase-aligned dry/wet mix + soft peak limiter.
 */
class LiveRnnoiseProcessor(
    private val sampleRate: Int,
    private val channels: Int,
    private val strength: Float
) : AutoCloseable {

    private val chCount = channels.coerceIn(1, 2)
    private val rnnoiseInstances: List<Rnnoise> = List(chCount) { createRnnoise() }
    private val frameSize = rnnoiseInstances.first().frameSize.coerceAtLeast(RnnoiseDsp.RNNOISE_FRAME_SIZE)

    private val highPassFilters = Array(chCount) {
        BiquadFilter.highPass(RnnoiseDsp.RNNOISE_SAMPLE_RATE, RnnoiseDsp.DEFAULT_HIGHPASS_HZ)
    }
    private val inResamplers = if (sampleRate != RnnoiseDsp.RNNOISE_SAMPLE_RATE) {
        Array(chCount) { StreamingResampler(sampleRate, RnnoiseDsp.RNNOISE_SAMPLE_RATE) }
    } else null
    private val outResamplers = if (sampleRate != RnnoiseDsp.RNNOISE_SAMPLE_RATE) {
        Array(chCount) { StreamingResampler(RnnoiseDsp.RNNOISE_SAMPLE_RATE, sampleRate) }
    } else null

    // Per-channel FIFO residual buffers at 48 kHz (sized generously to avoid reallocations).
    private val fifoBuf = Array(chCount) { FloatArray(frameSize * 12) }
    private val fifoLen = IntArray(chCount)

    // Reusable scratch buffers to keep allocation near zero during live capture.
    private var rawScratch = Array(chCount) { FloatArray(2048) }
    private val frameIn = FloatArray(frameSize)
    private val delayedDry = Array(chCount) { FloatArray(frameSize) }
    private var hasDelayedFrame = false
    private val frameOut = FloatArray(frameSize)
    private val mixedOut = FloatArray(frameSize)
    private var out48kScratch = Array(chCount) { FloatArray(frameSize * 8) }

    private var rollingFrameMs = 0f
    private var maxFrameMs = 0f
    private var totalFramesProcessed = 0
    private var overloadedConsecutiveFrames = 0

    @Volatile
    var lastSpeechProb: Float = 0f
        private set

    @Volatile
    var avgFrameLatencyMs: Float = 0f
        private set

    @Volatile
    var maxFrameLatencyMs: Float = 0f
        private set

    @Volatile
    var cpuOverloadDetected: Boolean = false
        private set

    @Volatile
    var fallbackReason: String? = null
        private set

    /**
     * Processes an interleaved 16-bit PCM byte buffer and returns aligned denoised PCM bytes
     * at the original sample rate. Returns an empty ByteArray if fewer than 480 samples (10 ms at
     * 48 kHz) are accumulated so samples are never duplicated or emitted out of order.
     */
    fun processChunk(pcmBytes: ByteArray, length: Int): ByteArray {
        val samplePairs = length / (chCount * 2)
        if (samplePairs <= 0) return EMPTY_BYTES

        if (rawScratch[0].size < samplePairs) {
            rawScratch = Array(chCount) { FloatArray(samplePairs + 512) }
        }

        var byteOffset = 0
        for (i in 0 until samplePairs) {
            for (ch in 0 until chCount) {
                val lo = pcmBytes[byteOffset].toInt() and 0xFF
                val hi = pcmBytes[byteOffset + 1].toInt()
                rawScratch[ch][i] = (((hi shl 8) or lo).toShort() / 32768f).coerceIn(-1f, 1f)
                byteOffset += 2
            }
        }

        // Resample to 48 kHz and append into pre-allocated per-channel FIFOs.
        for (ch in 0 until chCount) {
            val resampled = inResamplers?.get(ch)?.process(rawScratch[ch], samplePairs)
            val src = resampled ?: rawScratch[ch]
            val srcLen = resampled?.size ?: samplePairs
            val needed = fifoLen[ch] + srcLen
            if (fifoBuf[ch].size < needed) {
                fifoBuf[ch] = fifoBuf[ch].copyOf(needed + frameSize * 4)
            }
            src.copyInto(fifoBuf[ch], fifoLen[ch], 0, srcLen)
            fifoLen[ch] = needed
        }

        val available = fifoLen.minOrNull() ?: 0
        val fullFrames = available / frameSize
        if (fullFrames == 0) {
            return EMPTY_BYTES
        }

        val processedSamples48k = fullFrames * frameSize
        if (out48kScratch[0].size < processedSamples48k) {
            out48kScratch = Array(chCount) { FloatArray(processedSamples48k + frameSize * 2) }
        }

        var vadAccum = 0f
        val startNs = System.nanoTime()

        for (f in 0 until fullFrames) {
            val offset = f * frameSize
            for (ch in 0 until chCount) {
                System.arraycopy(fifoBuf[ch], offset, frameIn, 0, frameSize)
                highPassFilters[ch].processInPlace(frameIn, frameSize)
                vadAccum += rnnoiseInstances[ch].processFrame(frameIn, frameOut)

                val drySrc = if (hasDelayedFrame) delayedDry[ch] else frameIn
                RnnoiseDsp.applyDryWetMix(drySrc, frameOut, strength, mixedOut, frameSize)
                RnnoiseDsp.applySoftLimiter(mixedOut, frameSize)

                System.arraycopy(frameIn, 0, delayedDry[ch], 0, frameSize)
                System.arraycopy(mixedOut, 0, out48kScratch[ch], offset, frameSize)
            }
            hasDelayedFrame = true
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
        val perFrameMs = elapsedMs / (fullFrames * chCount).coerceAtLeast(1)
        totalFramesProcessed += fullFrames

        rollingFrameMs = if (rollingFrameMs == 0f) perFrameMs else rollingFrameMs * 0.8f + perFrameMs * 0.2f
        if (perFrameMs > maxFrameMs) maxFrameMs = perFrameMs
        avgFrameLatencyMs = rollingFrameMs
        maxFrameLatencyMs = maxFrameMs

        if (RnnoiseDsp.isCpuOverloaded(rollingFrameMs)) {
            overloadedConsecutiveFrames++
            if (overloadedConsecutiveFrames >= 12) {
                cpuOverloadDetected = true
                fallbackReason = "CPU busy (${String.format(java.util.Locale.US, "%.1f", rollingFrameMs)} ms/frame >= 7.5 ms)"
            }
        } else {
            overloadedConsecutiveFrames = (overloadedConsecutiveFrames - 1).coerceAtLeast(0)
        }

        lastSpeechProb = (vadAccum / (fullFrames * chCount).coerceAtLeast(1)).coerceIn(0f, 1f)

        // Compact FIFO tails in place (no reallocation).
        for (ch in 0 until chCount) {
            val rem = fifoLen[ch] - processedSamples48k
            if (rem > 0) {
                System.arraycopy(fifoBuf[ch], processedSamples48k, fifoBuf[ch], 0, rem)
            }
            fifoLen[ch] = rem
        }

        val outPerCh = if (outResamplers != null) {
            Array(chCount) { ch -> outResamplers[ch].process(out48kScratch[ch], processedSamples48k) }
        } else {
            out48kScratch
        }
        val outFrames = if (outResamplers != null) {
            outPerCh.minOf { it.size }
        } else {
            processedSamples48k
        }
        if (outFrames <= 0) return EMPTY_BYTES

        val outBytes = ByteArray(outFrames * chCount * 2)
        var outIdx = 0
        for (i in 0 until outFrames) {
            for (ch in 0 until chCount) {
                val s = (outPerCh[ch][i].coerceIn(-1f, 1f) * 32767f)
                    .roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
                outBytes[outIdx++] = (s.toInt() and 0xFF).toByte()
                outBytes[outIdx++] = ((s.toInt() shr 8) and 0xFF).toByte()
            }
        }
        return outBytes
    }

    /**
     * Flushes any trailing samples remaining in the FIFO at the end of a recording session.
     */
    fun flush(): ByteArray {
        val remaining = fifoLen.maxOrNull() ?: 0
        if (remaining <= 0) return EMPTY_BYTES

        for (ch in 0 until chCount) {
            val len = fifoLen[ch]
            for (i in 0 until frameSize) {
                frameIn[i] = if (i < len) fifoBuf[ch][i] else 0f
            }
            highPassFilters[ch].processInPlace(frameIn, frameSize)
            rnnoiseInstances[ch].processFrame(frameIn, frameOut)
            val drySrc = if (hasDelayedFrame) delayedDry[ch] else frameIn
            RnnoiseDsp.applyDryWetMix(drySrc, frameOut, strength, mixedOut, frameSize)
            RnnoiseDsp.applySoftLimiter(mixedOut, frameSize)
            System.arraycopy(mixedOut, 0, out48kScratch[ch], 0, remaining.coerceAtMost(frameSize))
            fifoLen[ch] = 0
        }

        val emit48k = remaining.coerceAtMost(frameSize)
        val outPerCh = if (outResamplers != null) {
            Array(chCount) { ch -> outResamplers[ch].process(out48kScratch[ch], emit48k) }
        } else {
            out48kScratch
        }
        val outFrames = if (outResamplers != null) outPerCh.minOf { it.size } else emit48k
        if (outFrames <= 0) return EMPTY_BYTES

        val outBytes = ByteArray(outFrames * chCount * 2)
        var outIdx = 0
        for (i in 0 until outFrames) {
            for (ch in 0 until chCount) {
                val s = (outPerCh[ch][i].coerceIn(-1f, 1f) * 32767f)
                    .roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
                outBytes[outIdx++] = (s.toInt() and 0xFF).toByte()
                outBytes[outIdx++] = ((s.toInt() shr 8) and 0xFF).toByte()
            }
        }
        return outBytes
    }

    override fun close() {
        rnnoiseInstances.forEach { runCatching { it.close() } }
    }

    companion object {
        private val EMPTY_BYTES = ByteArray(0)
    }
}
