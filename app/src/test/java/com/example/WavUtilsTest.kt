package com.example

import com.example.audio.AudioConverter
import com.example.audio.WavUtils
import com.example.ui.components.Formatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin

class WavUtilsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createTestWav(
        name: String,
        sampleRate: Int = 16000,
        channels: Int = 1,
        durationMs: Int = 1000,
        frequencyHz: Double = 440.0
    ): File {
        val file = tempFolder.newFile(name)
        val totalFrames = (sampleRate * durationMs) / 1000
        val pcmBytes = ByteBuffer.allocate(totalFrames * channels * 2)
            .order(ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until totalFrames) {
            val sample = (sin(2.0 * Math.PI * frequencyHz * i / sampleRate) * 16000.0).toInt().toShort()
            repeat(channels) { pcmBytes.putShort(sample) }
        }
        val raw = pcmBytes.array()
        FileOutputStream(file).use { out ->
            out.write(WavUtils.createWavHeader(raw.size.toLong(), sampleRate, channels, 16))
            out.write(raw)
        }
        return file
    }

    @Test
    fun `wav header roundtrip preserves metadata and duration`() {
        val wav = createTestWav("sample.wav", sampleRate = 44100, channels = 2, durationMs = 1000)
        val info = WavUtils.readWavHeader(wav)
        assertNotNull(info)
        assertEquals(44100, info!!.sampleRate)
        assertEquals(2, info.channels)
        assertEquals(16, info.bitsPerSample)
        assertEquals(1000L, info.durationMs)
    }

    @Test
    fun `trimWav produces exact requested slice length`() {
        val src = createTestWav("src.wav", sampleRate = 16000, channels = 1, durationMs = 2000)
        val dst = File(tempFolder.root, "trimmed.wav")
        val trimmed = WavUtils.trimWav(src, dst, startMs = 500L, endMs = 1500L)
        assertEquals(1000L, trimmed.durationMs)
        assertTrue(dst.length() > 44L)
        val reread = WavUtils.readWavHeader(dst)
        assertEquals(1000L, reread?.durationMs)
    }

    @Test
    fun `mergeWavs combines two recordings seamlessly`() {
        val a = createTestWav("a.wav", sampleRate = 16000, channels = 1, durationMs = 600)
        val b = createTestWav("b.wav", sampleRate = 22050, channels = 1, durationMs = 400)
        val out = File(tempFolder.root, "merged.wav")
        val info = WavUtils.mergeWavs(listOf(a, b), out)
        assertEquals(16000, info.sampleRate)
        assertTrue("Merged duration should be ~1000ms, got ${info.durationMs}", info.durationMs in 950L..1050L)
    }

    @Test
    fun `extractWaveformPeaksFromWav returns non-silent normalized peaks`() {
        val src = createTestWav("wave.wav", sampleRate = 16000, channels = 1, durationMs = 500)
        val peaks = WavUtils.extractWaveformPeaksFromWav(src, targetBars = 32)
        assertEquals(32, peaks.size)
        assertTrue(peaks.all { it in 0.04f..1f })
        assertTrue(peaks.maxOrNull()!! > 0.3f)
    }

    @Test
    fun `calculateRmsAndPeak returns zero for silence and positive for tone`() {
        val silence = ByteArray(1024)
        val (sRms, sPeak) = WavUtils.calculateRmsAndPeak(silence, silence.size, 16)
        assertEquals(0f, sRms, 0.0001f)
        assertEquals(0f, sPeak, 0.0001f)

        val tone = ByteBuffer.allocate(200).order(ByteOrder.LITTLE_ENDIAN)
        repeat(100) { tone.putShort(16384) }
        val (tRms, tPeak) = WavUtils.calculateRmsAndPeak(tone.array(), 200, 16)
        assertTrue(tRms > 0.45f)
        assertTrue(tPeak > 0.45f)
    }

    @Test
    fun `adts header has valid sync word and 7-byte length`() {
        val header = AudioConverter.writeAdtsHeader(packetLen = 128, sampleRate = 44100, channels = 2)
        assertEquals(7, header.size)
        assertEquals(0xFF.toByte(), header[0])
        assertEquals(0xF9.toByte(), header[1])
    }

    @Test
    fun `formatters produce crisp studio readouts`() {
        assertEquals("00:05.3", Formatters.formatTimer(5320L, showTenths = true))
        assertEquals("00:00:00", Formatters.formatTimerHms(0L))
        assertEquals("00:01:05", Formatters.formatTimerHms(65_000L))
        assertEquals("01:02:03", Formatters.formatTimerHms(3_723_000L))
        assertEquals("01:02:03", Formatters.formatDuration(3_723_000L))
        assertEquals("44.1 kHz", Formatters.formatSampleRate(44100))
        assertEquals("48 kHz", Formatters.formatSampleRate(48000))
        assertEquals("128 kbps", Formatters.formatBitrate(128000))
        assertEquals("−∞ dB", Formatters.formatDb(-60f))
        assertEquals("-6 dB", Formatters.formatDb(-6f).replace("−", "-"))
        assertEquals("1.5 MB", Formatters.formatFileSize((1.5 * 1024 * 1024).toLong()))
    }
}
