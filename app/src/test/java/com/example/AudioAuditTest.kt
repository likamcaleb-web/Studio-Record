package com.example

import com.example.audio.BiquadFilter
import com.example.audio.FfmpegAudioEngine
import com.example.audio.RnnoiseDsp
import com.example.audio.StreamingResampler
import com.example.audio.WavUtils
import com.example.data.model.AudioFormat
import com.example.data.model.NoiseReductionPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * Automated DSP & pipeline audit tests covering synthetic noise conditions:
 * steady fan noise, background hiss, low-frequency hum (50/60 Hz), speech + noise,
 * quiet speech, loud speech (clipping prevention), and pure silence.
 *
 * NOTE: Native librnnoise_jni.so and FFmpegKit .so binaries do not execute on JVM unit tests;
 * physical-device testing on arm64-v8a hardware (e.g. Nokia G21) is still required to validate
 * neural-network output and real microphone acoustics.
 */
class AudioAuditTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val sampleRate = 48_000

    @Test
    fun `high pass filter strongly attenuates 50Hz and 60Hz hum while preserving speech band`() {
        val hum50 = generateSine(freqHz = 50.0, amp = 0.5f, durationSec = 1.0)
        val hum60 = generateSine(freqHz = 60.0, amp = 0.5f, durationSec = 1.0)
        val speech1k = generateSine(freqHz = 1000.0, amp = 0.5f, durationSec = 1.0)

        val before50 = RnnoiseDsp.analyzeSamples(hum50, sampleRate)
        val before60 = RnnoiseDsp.analyzeSamples(hum60, sampleRate)
        val before1k = RnnoiseDsp.analyzeSamples(speech1k, sampleRate)

        val hpf50 = BiquadFilter.highPass(sampleRate, RnnoiseDsp.DEFAULT_HIGHPASS_HZ)
        val out50 = hum50.copyOf().also { hpf50.processInPlace(it) }
        val after50 = RnnoiseDsp.analyzeSamples(out50, sampleRate)

        val hpf60 = BiquadFilter.highPass(sampleRate, RnnoiseDsp.DEFAULT_HIGHPASS_HZ)
        val out60 = hum60.copyOf().also { hpf60.processInPlace(it) }
        val after60 = RnnoiseDsp.analyzeSamples(out60, sampleRate)

        val hpf1k = BiquadFilter.highPass(sampleRate, RnnoiseDsp.DEFAULT_HIGHPASS_HZ)
        val out1k = speech1k.copyOf().also { hpf1k.processInPlace(it) }
        val after1k = RnnoiseDsp.analyzeSamples(out1k, sampleRate)

        assertTrue("50 Hz hum should drop >= 6 dB (was ${before50.rmsDbFs - after50.rmsDbFs})",
            before50.rmsDbFs - after50.rmsDbFs >= 6.0f)
        assertTrue("60 Hz hum should drop >= 4.5 dB (was ${before60.rmsDbFs - after60.rmsDbFs})",
            before60.rmsDbFs - after60.rmsDbFs >= 4.5f)
        assertTrue("1 kHz speech tone must stay within 0.5 dB",
            abs(before1k.rmsDbFs - after1k.rmsDbFs) < 0.5f)
        assertEquals(0, after1k.clippingCount)
    }

    @Test
    fun `steady fan noise and low-frequency rumble are measurable and attenuated by HPF`() {
        val rng = Random(42)
        // Low-frequency fan rumble (45 Hz) + steady broadband air noise
        val fan = FloatArray(sampleRate) { i ->
            val rumble = 0.25f * sin(2.0 * PI * 45.0 * i / sampleRate).toFloat()
            val hiss = (rng.nextFloat() * 2f - 1f) * 0.04f
            rumble + hiss
        }
        val before = RnnoiseDsp.analyzeSamples(fan, sampleRate)
        val hpf = BiquadFilter.highPass(sampleRate, RnnoiseDsp.DEFAULT_HIGHPASS_HZ)
        val afterSamples = fan.copyOf().also { hpf.processInPlace(it) }
        val after = RnnoiseDsp.analyzeSamples(afterSamples, sampleRate)

        assertTrue("Fan noise RMS should drop materially after 75 Hz HPF",
            before.rmsDbFs - after.rmsDbFs >= 5.0f)
        assertTrue("Fan noise floor should drop", after.noiseFloorDbFs < before.noiseFloorDbFs)
        assertEquals(0, after.clippingCount)
    }

    @Test
    fun `background hiss, quiet speech, speech plus noise, and silence metrics behave accurately`() {
        val rng = Random(7)
        val silence = FloatArray(sampleRate) { 0f }
        val hiss = FloatArray(sampleRate) { (rng.nextFloat() * 2f - 1f) * 0.02f }
        val quietSpeech = FloatArray(sampleRate) { i ->
            if (i in 12000..36000) 0.08f * sin(2.0 * PI * 440.0 * i / sampleRate).toFloat() else 0f
        }
        val speechPlusNoise = FloatArray(sampleRate) { i ->
            val noise = (rng.nextFloat() * 2f - 1f) * 0.02f + 0.12f * sin(2.0 * PI * 55.0 * i / sampleRate).toFloat()
            val voice = if (i in 12000..36000) 0.35f * sin(2.0 * PI * 750.0 * i / sampleRate).toFloat() else 0f
            (voice + noise).coerceIn(-1f, 1f)
        }

        val silenceM = RnnoiseDsp.analyzeSamples(silence, sampleRate)
        val hissM = RnnoiseDsp.analyzeSamples(hiss, sampleRate)
        val quietM = RnnoiseDsp.analyzeSamples(quietSpeech, sampleRate)
        val mixBefore = RnnoiseDsp.analyzeSamples(speechPlusNoise, sampleRate)

        val hpf = BiquadFilter.highPass(sampleRate, RnnoiseDsp.DEFAULT_HIGHPASS_HZ)
        val mixAfter = RnnoiseDsp.analyzeSamples(
            speechPlusNoise.copyOf().also { hpf.processInPlace(it) }, sampleRate
        )

        assertEquals(-96f, silenceM.peakDbFs, 0.01f)
        assertEquals(0, silenceM.clippingCount)
        assertTrue("Background hiss noise floor should be measurable above -50 dBFS", hissM.noiseFloorDbFs > -50f)
        assertTrue("Quiet speech must show positive SNR over silence", quietM.estimatedSnrDb > 40f)
        assertTrue("HPF should improve SNR on speech + low-freq hum", mixAfter.estimatedSnrDb > mixBefore.estimatedSnrDb)
    }

    @Test
    fun `soft peak limiter prevents clipping on loud speech while leaving quiet speech untouched`() {
        val loud = generateSine(freqHz = 440.0, amp = 1.25f, durationSec = 0.5)
        val beforeLoud = RnnoiseDsp.analyzeSamples(loud, sampleRate)
        assertTrue("Expected clipping before limiter", beforeLoud.clippingCount > 0)

        val limited = loud.copyOf()
        RnnoiseDsp.applySoftLimiter(limited)
        val afterLoud = RnnoiseDsp.analyzeSamples(limited, sampleRate)
        assertEquals("Limiter must eliminate digital clipping", 0, afterLoud.clippingCount)
        assertTrue("Limited peak must remain safely below 0 dBFS", afterLoud.peakDbFs < -0.05f)

        val quiet = generateSine(freqHz = 440.0, amp = 0.25f, durationSec = 0.5)
        val quietOut = quiet.copyOf()
        RnnoiseDsp.applySoftLimiter(quietOut)
        assertTrue("Quiet speech must be completely untouched by soft limiter", quiet.contentEquals(quietOut))
    }

    @Test
    fun `streaming anti-aliased resampler preserves signal length and continuity across chunks`() {
        val srcRate = 44_100
        val dstRate = 48_000
        val totalInput = FloatArray(srcRate) { i ->
            0.5f * sin(2.0 * PI * 440.0 * i / srcRate).toFloat()
        }
        val resampler = StreamingResampler(srcRate, dstRate)
        val collected = ArrayList<Float>(dstRate + 100)

        var offset = 0
        val chunkSize = 1024 // simulates AudioRecord aligned reads
        while (offset < totalInput.size) {
            val end = minOf(offset + chunkSize, totalInput.size)
            val chunk = totalInput.copyOfRange(offset, end)
            val out = resampler.process(chunk, chunk.size)
            for (s in out) collected.add(s)
            offset = end
        }

        // Allow small filter/cubic-window tail margin (<= 5 ms)
        assertTrue(
            "Expected ~48000 samples, got ${collected.size}",
            abs(collected.size - dstRate) <= 240
        )

        // Check no sudden click/discontinuity spikes between adjacent samples (440 Hz sine max step << 0.1)
        var maxJump = 0f
        for (i in 10 until collected.size - 10) {
            val jump = abs(collected[i] - collected[i - 1])
            if (jump > maxJump) maxJump = jump
        }
        assertTrue("Detected chunk boundary click/jump: $maxJump", maxJump < 0.08f)
    }

    @Test
    fun `noise reduction presets are ordered and distinct`() {
        assertEquals(3, NoiseReductionPreset.entries.size)
        assertTrue(NoiseReductionPreset.LIGHT.strength < NoiseReductionPreset.BALANCED.strength)
        assertTrue(NoiseReductionPreset.BALANCED.strength < NoiseReductionPreset.STRONG.strength)
        assertEquals(NoiseReductionPreset.BALANCED, NoiseReductionPreset.nearestTo(0.72f))
        assertEquals(NoiseReductionPreset.LIGHT, NoiseReductionPreset.nearestTo(0.35f))
        assertEquals(NoiseReductionPreset.STRONG, NoiseReductionPreset.nearestTo(0.99f))
    }

    @Test
    fun `ffmpeg encoding args fix opus 44_1kHz bug and preserve 24-bit wav`() {
        val opusArgs = FfmpegAudioEngine.buildFormatEncodingArgs(
            format = AudioFormat.OPUS,
            bitrate = 128000,
            sampleRate = 44100,
            channels = 1
        )
        val arIndex = opusArgs.indexOf("-ar")
        assertTrue("Opus must emit -ar", arIndex >= 0)
        assertEquals("Opus must override 44100 to 48000", "48000", opusArgs[arIndex + 1])
        assertTrue(opusArgs.contains("libopus"))

        val wav24Args = FfmpegAudioEngine.buildFormatEncodingArgs(
            format = AudioFormat.WAV,
            sampleRate = 48000,
            channels = 2,
            bitDepth = 24
        )
        assertTrue("24-bit WAV must preserve pcm_s24le", wav24Args.contains("pcm_s24le"))
    }

    @Test
    fun `ffmpeg loudnorm json parser handles valid measurement logs`() {
        val sampleLog = """
            [Parsed_loudnorm_0 @ 0x123]
            {
                "input_i" : "-23.45",
                "input_tp" : "-4.10",
                "input_lra" : "6.80",
                "input_thresh" : "-33.90",
                "target_offset" : "0.15"
            }
        """.trimIndent()
        val parsed = FfmpegAudioEngine.parseLoudnormJson(sampleLog)
        assertNotNull(parsed)
        assertEquals("-23.45", parsed!!.inputI)
        assertEquals("-4.10", parsed.inputTp)
        assertEquals("0.15", parsed.targetOffset)
    }

    @Test
    fun `24-bit wav waveform extraction stays aligned and non-corrupted`() {
        val wav24 = tempFolder.newFile("clean_24bit.wav")
        val frames = 24_000
        val dataBytes = ByteArray(frames * 3)
        for (i in 0 until frames) {
            // Smooth 24-bit sine wave at ~ -6 dBFS
            val sample = (0.5 * 8388607.0 * sin(2.0 * PI * 440.0 * i / 48000.0)).toInt()
            dataBytes[i * 3] = (sample and 0xFF).toByte()
            dataBytes[i * 3 + 1] = ((sample shr 8) and 0xFF).toByte()
            dataBytes[i * 3 + 2] = ((sample shr 16) and 0xFF).toByte()
        }
        FileOutputStream(wav24).use { out ->
            out.write(WavUtils.createWavHeader(dataBytes.size.toLong(), 48000, 1, 24))
            out.write(dataBytes)
        }
        val peaks = WavUtils.extractWaveformPeaksFromWav(wav24, 32)
        assertEquals(32, peaks.size)
        // Must NOT spike to full-scale static (1.0f) from byte misalignment!
        assertTrue("24-bit peaks must reflect ~0.5 sine, got max ${peaks.maxOrNull()}",
            peaks.all { it in 0.45f..0.75f })
    }

    @Test
    fun `wav comparison metrics accurately detect noise reduction delta`() {
        val orig = tempFolder.newFile("orig.wav")
        val proc = tempFolder.newFile("proc.wav")
        val hum = generateSine(55.0, 0.4f, 0.6)
        val filtered = hum.copyOf().also {
            BiquadFilter.highPass(sampleRate, RnnoiseDsp.DEFAULT_HIGHPASS_HZ).processInPlace(it)
        }
        writeFloatWav16(orig, hum, sampleRate)
        writeFloatWav16(proc, filtered, sampleRate)

        val metrics = RnnoiseDsp.compareWavFiles(orig, proc)
        assertNotNull(metrics)
        assertTrue("Expected negative noise floor delta (quieter), got ${metrics!!.noiseFloorDeltaDb}",
            metrics.noiseFloorDeltaDb < -4.0f)
        assertFalse(metrics.processed.clippingCount > 0)
    }

    private fun generateSine(freqHz: Double, amp: Float, durationSec: Double): FloatArray {
        val count = (sampleRate * durationSec).toInt()
        return FloatArray(count) { i ->
            amp * sin(2.0 * PI * freqHz * i / sampleRate).toFloat()
        }
    }

    private fun writeFloatWav16(file: File, samples: FloatArray, rate: Int) {
        val shorts = ShortArray(samples.size)
        RnnoiseDsp.normalizedFloatToPcm16(samples, shorts)
        val bb = ByteBuffer.allocate(shorts.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in shorts) bb.putShort(s)
        val bytes = bb.array()
        FileOutputStream(file).use { out ->
            out.write(WavUtils.createWavHeader(bytes.size.toLong(), rate, 1, 16))
            out.write(bytes)
        }
    }
}
