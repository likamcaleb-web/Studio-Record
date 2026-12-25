package com.example

import com.example.audio.AudioConverter
import com.example.audio.FfmpegAudioEngine
import com.example.audio.RnnoiseDsp
import com.example.audio.WavUtils
import com.example.data.model.AudioFormat
import com.example.data.model.ProcessingPerformanceMode
import com.example.data.model.RecordingOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class AudioProcessingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `pcm16 to normalized float stays in unit range and round trips accurately`() {
        val input = shortArrayOf(Short.MIN_VALUE, -16384, 0, 16384, Short.MAX_VALUE)
        val floats = FloatArray(input.size)
        val output = ShortArray(input.size)

        RnnoiseDsp.pcm16ToNormalizedFloat(input, floats)
        assertTrue(floats.all { it in -1f..1f })
        assertEquals(-1f, floats[0], 0.001f)
        assertEquals(0f, floats[2], 0.0001f)
        assertEquals(1f, floats[4], 0.001f)

        RnnoiseDsp.normalizedFloatToPcm16(floats, output)
        for (i in input.indices) {
            assertTrue("Sample $i mismatch: ${input[i]} vs ${output[i]}", abs(input[i] - output[i]) <= 2)
        }
    }

    @Test
    fun `dry wet mix blends accurately at 0, 50, and 100 percent`() {
        val orig = floatArrayOf(0.8f, -0.4f, 0.2f)
        val denoised = floatArrayOf(0.0f, -0.0f, 0.6f)
        val out = FloatArray(3)

        RnnoiseDsp.applyDryWetMix(orig, denoised, 0f, out)
        assertEquals(0.8f, out[0], 0.0001f)
        assertEquals(-0.4f, out[1], 0.0001f)

        RnnoiseDsp.applyDryWetMix(orig, denoised, 0.5f, out)
        assertEquals(0.4f, out[0], 0.0001f)
        assertEquals(-0.2f, out[1], 0.0001f)
        assertEquals(0.4f, out[2], 0.0001f)

        RnnoiseDsp.applyDryWetMix(orig, denoised, 1f, out)
        assertEquals(0.0f, out[0], 0.0001f)
        assertEquals(0.6f, out[2], 0.0001f)
    }

    @Test
    fun `linear resampler converts 44100 to 48000 preserving duration`() {
        val src = FloatArray(44100) { i -> kotlin.math.sin(2.0 * Math.PI * 440.0 * i / 44100.0).toFloat() }
        val dst = RnnoiseDsp.resampleLinear(src, 44100, 48000)
        assertEquals(48000, dst.size)
        val back = RnnoiseDsp.resampleLinear(dst, 48000, 44100)
        assertEquals(44100, back.size)
    }

    @Test
    fun `cpu overload detector flags sustained slow frames`() {
        assertFalse(RnnoiseDsp.isCpuOverloaded(2.5f))
        assertFalse(RnnoiseDsp.isCpuOverloaded(7.4f))
        assertTrue(RnnoiseDsp.isCpuOverloaded(7.5f))
        assertTrue(RnnoiseDsp.isCpuOverloaded(12.0f))
    }

    @Test
    fun `all 7 audio formats map extensions and intermediate wav flags accurately`() {
        assertEquals(7, AudioFormat.entries.size)
        assertEquals(AudioFormat.MP3, AudioFormat.fromExtension("mp3"))
        assertEquals(AudioFormat.FLAC, AudioFormat.fromExtension("FLAC"))
        assertEquals(AudioFormat.OGG, AudioFormat.fromExtension("ogg"))
        assertEquals(AudioFormat.OPUS, AudioFormat.fromExtension("opus"))

        assertFalse(AudioFormat.WAV.recordsViaIntermediateWav)
        assertFalse(AudioFormat.M4A.recordsViaIntermediateWav)
        assertFalse(AudioFormat.AAC.recordsViaIntermediateWav)

        assertTrue(AudioFormat.MP3.recordsViaIntermediateWav)
        assertTrue(AudioFormat.FLAC.recordsViaIntermediateWav)
        assertTrue(AudioFormat.OGG.recordsViaIntermediateWav)
        assertTrue(AudioFormat.OPUS.recordsViaIntermediateWav)
    }

    @Test
    fun `recording origin and performance modes resolve safely`() {
        assertEquals(RecordingOrigin.ENHANCED, RecordingOrigin.fromName("ENHANCED"))
        assertEquals(RecordingOrigin.ORIGINAL, RecordingOrigin.fromName("UNKNOWN_VALUE"))
        assertEquals(1, ProcessingPerformanceMode.BATTERY_SAVER.ffmpegThreads)
        assertEquals(2, ProcessingPerformanceMode.BALANCED.ffmpegThreads)
        assertEquals(0, ProcessingPerformanceMode.HIGH_PERFORMANCE.ffmpegThreads)
    }

    @Test
    fun `ffmpeg filter chain builds voice eq and fades properly`() {
        val chain = FfmpegAudioEngine.buildEffectFilterChain(
            enableVoiceEq = true,
            fadeInSec = 0.5f,
            fadeOutSec = 1.0f,
            durationMs = 10_000L
        )
        assertTrue(chain.contains("highpass=f=75"))
        assertTrue(chain.contains("alimiter"))
        assertFalse("Must not include noise-boosting acompressor by default", chain.contains("acompressor"))
        assertTrue(chain.contains("afade=t=in:st=0:d=0.50"))
        assertTrue(chain.contains("afade=t=out:st=9.00:d=1.00"))
    }

    @Test
    fun `failed conversion preserves original file untouched`() {
        val sourceWav = tempFolder.newFile("original.wav")
        writeTinyWav(sourceWav, sampleRate = 48000, samples = 4800)
        val originalLength = sourceWav.length()
        val originalBytes = sourceWav.readBytes()

        val destMp3 = File(tempFolder.root, "out.mp3")
        val failed = runCatching {
            AudioConverter.convert(
                source = sourceWav,
                destination = destMp3,
                targetFormat = AudioFormat.MP3,
                targetBitrate = 192000,
                cacheDir = tempFolder.newFolder("cache")
            )
        }
        assertTrue("Expected unsupported fallback error", failed.isFailure)
        assertFalse("Output file must not exist on failure", destMp3.exists())
        assertTrue("Original must remain intact", sourceWav.exists())
        assertEquals(originalLength, sourceWav.length())
        assertTrue(originalBytes.contentEquals(sourceWav.readBytes()))
    }

    private fun writeTinyWav(file: File, sampleRate: Int, samples: Int) {
        val pcmBytes = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(samples) { pcmBytes.putShort(1200) }
        val data = pcmBytes.array()
        FileOutputStream(file).use { out ->
            out.write(WavUtils.createWavHeader(data.size.toLong(), sampleRate, 1, 16))
            out.write(data)
        }
    }
}
