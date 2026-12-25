package com.example.audio

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class WavHeaderInfo(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val dataOffset: Long,
    val dataSize: Long
) {
    val bytesPerSampleFrame: Int
        get() = channels * (bitsPerSample / 8).coerceAtLeast(1)

    val durationMs: Long
        get() {
            val byteRate = sampleRate.toLong() * bytesPerSampleFrame.toLong()
            return if (byteRate > 0L) (dataSize * 1000L) / byteRate else 0L
        }
}

object WavUtils {
    private const val HEADER_SIZE = 44

    fun createWavHeader(
        pcmDataSize: Long,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ): ByteArray {
        val byteRate = sampleRate.toLong() * channels * (bitsPerSample / 8)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()
        val totalDataLen = pcmDataSize + 36L

        val buffer = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(totalDataLen.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16) // PCM subchunk size
        buffer.putShort(1) // PCM audio format = 1
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(byteRate.toInt())
        buffer.putShort(blockAlign)
        buffer.putShort(bitsPerSample.toShort())
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(pcmDataSize.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        return buffer.array()
    }

    fun updateWavHeader(
        file: File,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ) {
        if (!file.exists()) return
        val dataSize = (file.length() - HEADER_SIZE).coerceAtLeast(0L)
        val header = createWavHeader(dataSize, sampleRate, channels, bitsPerSample)
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0L)
            raf.write(header)
        }
    }

    fun readWavHeader(file: File): WavHeaderInfo? {
        if (!file.exists() || file.length() < HEADER_SIZE) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val riff = ByteArray(4)
                raf.readFully(riff)
                if (String(riff, Charsets.US_ASCII) != "RIFF") return null
                raf.skipBytes(4) // file size
                val wave = ByteArray(4)
                raf.readFully(wave)
                if (String(wave, Charsets.US_ASCII) != "WAVE") return null

                var sampleRate = 44100
                var channels = 1
                var bitsPerSample = 16
                var dataOffset = -1L
                var dataSize = 0L

                val chunkHeader = ByteArray(8)
                while (raf.filePointer + 8 <= raf.length()) {
                    raf.readFully(chunkHeader)
                    val chunkId = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                    val size = ByteBuffer.wrap(chunkHeader, 4, 4)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .int
                        .toLong() and 0xFFFFFFFFL

                    when (chunkId) {
                        "fmt " -> {
                            val fmtBytes = ByteArray(size.toInt().coerceAtLeast(16))
                            raf.readFully(fmtBytes, 0, min(fmtBytes.size, (raf.length() - raf.filePointer).toInt()))
                            val bb = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                            bb.short // format tag
                            channels = bb.short.toInt().coerceAtLeast(1)
                            sampleRate = bb.int.coerceAtLeast(8000)
                            bb.int // byte rate
                            bb.short // block align
                            bitsPerSample = bb.short.toInt().coerceAtLeast(8)
                            if (size % 2L == 1L && raf.filePointer < raf.length()) raf.skipBytes(1)
                        }
                        "data" -> {
                            dataOffset = raf.filePointer
                            dataSize = size.coerceAtMost((raf.length() - dataOffset).coerceAtLeast(0L))
                            break
                        }
                        else -> {
                            val skip = size + (size % 2L)
                            raf.seek((raf.filePointer + skip).coerceAtMost(raf.length()))
                        }
                    }
                }
                if (dataOffset < 0) return null
                WavHeaderInfo(sampleRate, channels, bitsPerSample, dataOffset, dataSize)
            }
        }.getOrNull()
    }

    fun calculateRmsAndPeak(buffer: ByteArray, length: Int, bitsPerSample: Int): Pair<Float, Float> {
        if (length <= 0) return 0f to 0f
        var sumSquares = 0.0
        var peak = 0.0
        var sampleCount = 0

        when (bitsPerSample) {
            8 -> {
                for (i in 0 until length) {
                    val sample = ((buffer[i].toInt() and 0xFF) - 128) / 128.0
                    sumSquares += sample * sample
                    peak = max(peak, abs(sample))
                    sampleCount++
                }
            }
            24 -> {
                var i = 0
                while (i + 2 < length) {
                    var value = (buffer[i].toInt() and 0xFF) or
                        ((buffer[i + 1].toInt() and 0xFF) shl 8) or
                        (buffer[i + 2].toInt() shl 16)
                    if (value and 0x800000 != 0) value = value or -0x1000000
                    val sample = value / 8388608.0
                    sumSquares += sample * sample
                    peak = max(peak, abs(sample))
                    sampleCount++
                    i += 3
                }
            }
            else -> {
                var i = 0
                while (i + 1 < length) {
                    val lo = buffer[i].toInt() and 0xFF
                    val hi = buffer[i + 1].toInt()
                    val sample = ((hi shl 8) or lo).toShort() / 32768.0
                    sumSquares += sample * sample
                    peak = max(peak, abs(sample))
                    sampleCount++
                    i += 2
                }
            }
        }
        if (sampleCount == 0) return 0f to 0f
        val rms = sqrt(sumSquares / sampleCount).toFloat().coerceIn(0f, 1f)
        return rms to peak.toFloat().coerceIn(0f, 1f)
    }

    fun downsamplePeaks(peaks: List<Float>, targetCount: Int = 72): List<Float> {
        if (peaks.isEmpty()) return emptyList()
        if (peaks.size <= targetCount) return peaks
        val result = ArrayList<Float>(targetCount)
        val bucketSize = peaks.size.toFloat() / targetCount.toFloat()
        for (i in 0 until targetCount) {
            val start = (i * bucketSize).toInt().coerceIn(0, peaks.lastIndex)
            val end = ((i + 1) * bucketSize).toInt().coerceIn(start + 1, peaks.size)
            var maxVal = 0f
            for (j in start until end) {
                if (peaks[j] > maxVal) maxVal = peaks[j]
            }
            result.add(maxVal.coerceIn(0.04f, 1f))
        }
        return result
    }

    fun extractWaveformPeaksFromWav(file: File, targetBars: Int = 72): List<Float> {
        val header = readWavHeader(file) ?: return emptyList()
        if (header.dataSize <= 0L) return emptyList()
        val bytesPerSample = (header.bitsPerSample / 8).coerceAtLeast(1)
        val frameSize = header.channels * bytesPerSample
        val totalFrames = header.dataSize / frameSize
        if (totalFrames <= 0L) return emptyList()

        val peaks = MutableList(targetBars) { 0.05f }
        val framesPerBar = max(1L, totalFrames / targetBars)
        val alignedBufSize = ((4096 / frameSize).coerceAtLeast(1)) * frameSize
        val readBuf = ByteArray(alignedBufSize)

        RandomAccessFile(file, "r").use { raf ->
            raf.seek(header.dataOffset)
            for (bar in 0 until targetBars) {
                val barStartByte = header.dataOffset + bar * framesPerBar * frameSize
                val rawBytesToInspect = min(framesPerBar * frameSize, 16384L).toInt()
                    .coerceAtMost((file.length() - barStartByte).toInt().coerceAtLeast(0))
                val bytesToInspect = (rawBytesToInspect / frameSize) * frameSize
                if (bytesToInspect <= 0) break
                raf.seek(barStartByte)
                var remaining = bytesToInspect
                var maxPeak = 0f
                while (remaining > 0) {
                    val toRead = min(remaining, readBuf.size)
                    val read = raf.read(readBuf, 0, toRead)
                    if (read <= 0) break
                    val (rms, pk) = calculateRmsAndPeak(readBuf, read, header.bitsPerSample)
                    maxPeak = max(maxPeak, max(rms * 1.4f, pk))
                    remaining -= read
                }
                peaks[bar] = maxPeak.coerceIn(0.04f, 1f)
            }
        }
        return peaks
    }

    fun trimWav(
        source: File,
        destination: File,
        startMs: Long,
        endMs: Long
    ): WavHeaderInfo {
        val header = readWavHeader(source)
            ?: throw IllegalArgumentException("Invalid WAV file")
        val frameSize = header.bytesPerSampleFrame.toLong()
        val byteRate = header.sampleRate.toLong() * frameSize
        val startByte = ((startMs.coerceAtLeast(0L) * byteRate) / 1000L)
            .let { (it / frameSize) * frameSize }
            .coerceIn(0L, header.dataSize)
        val endByte = ((endMs.coerceAtLeast(startMs + 100L) * byteRate) / 1000L)
            .let { (it / frameSize) * frameSize }
            .coerceIn(startByte, header.dataSize)
        val sliceSize = (endByte - startByte).coerceAtLeast(0L)

        destination.parentFile?.mkdirs()
        FileInputStream(source).use { input ->
            FileOutputStream(destination).use { output ->
                output.write(
                    createWavHeader(
                        pcmDataSize = sliceSize,
                        sampleRate = header.sampleRate,
                        channels = header.channels,
                        bitsPerSample = header.bitsPerSample
                    )
                )
                var toSkip = header.dataOffset + startByte
                while (toSkip > 0) {
                    val skipped = input.skip(toSkip)
                    if (skipped <= 0) break
                    toSkip -= skipped
                }
                val buffer = ByteArray(16384)
                var remaining = sliceSize
                while (remaining > 0) {
                    val read = input.read(buffer, 0, min(buffer.size.toLong(), remaining).toInt())
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    remaining -= read
                }
            }
        }
        return header.copy(dataOffset = HEADER_SIZE.toLong(), dataSize = sliceSize)
    }

    fun mergeWavs(sources: List<File>, destination: File): WavHeaderInfo {
        require(sources.size >= 2) { "Select at least two recordings to merge." }
        val firstHeader = readWavHeader(sources.first())
            ?: throw IllegalArgumentException("Invalid source WAV file")
        val targetRate = firstHeader.sampleRate
        val targetChannels = firstHeader.channels
        val targetBits = 16 // standardize merge to 16-bit PCM

        destination.parentFile?.mkdirs()
        var totalDataBytes = 0L

        FileOutputStream(destination).use { output ->
            output.write(createWavHeader(0L, targetRate, targetChannels, targetBits))
            for (src in sources) {
                val h = readWavHeader(src) ?: continue
                val samples = readNormalizedMonoOrStereo16(src, h, targetRate, targetChannels)
                val outBuf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (s in samples) outBuf.putShort(s)
                val bytes = outBuf.array()
                output.write(bytes)
                totalDataBytes += bytes.size.toLong()
            }
        }
        updateWavHeader(destination, targetRate, targetChannels, targetBits)
        return WavHeaderInfo(targetRate, targetChannels, targetBits, HEADER_SIZE.toLong(), totalDataBytes)
    }

    private fun readNormalizedMonoOrStereo16(
        file: File,
        header: WavHeaderInfo,
        targetRate: Int,
        targetChannels: Int
    ): ShortArray {
        val raw = FileInputStream(file).use { input ->
            var skip = header.dataOffset
            while (skip > 0) {
                val s = input.skip(skip)
                if (s <= 0) break
                skip -= s
            }
            val size = header.dataSize.toInt().coerceAtLeast(0)
            val data = ByteArray(size)
            var offset = 0
            while (offset < size) {
                val r = input.read(data, offset, size - offset)
                if (r <= 0) break
                offset += r
            }
            data
        }

        val srcBytesPerSample = (header.bitsPerSample / 8).coerceAtLeast(1)
        val srcFrames = raw.size / (header.channels * srcBytesPerSample)
        if (srcFrames <= 0) return ShortArray(0)

        fun readSample(frameIndex: Int, ch: Int): Short {
            val idx = (frameIndex * header.channels + ch.coerceAtMost(header.channels - 1)) * srcBytesPerSample
            return when (header.bitsPerSample) {
                8 -> (((raw[idx].toInt() and 0xFF) - 128) shl 8).toShort()
                24 -> {
                    var v = (raw[idx].toInt() and 0xFF) or
                        ((raw[idx + 1].toInt() and 0xFF) shl 8) or
                        (raw[idx + 2].toInt() shl 16)
                    if (v and 0x800000 != 0) v = v or -0x1000000
                    (v shr 8).toShort()
                }
                else -> (((raw[idx + 1].toInt()) shl 8) or (raw[idx].toInt() and 0xFF)).toShort()
            }
        }

        val ratio = header.sampleRate.toDouble() / targetRate.toDouble()
        val dstFrames = (srcFrames / ratio).toInt().coerceAtLeast(1)
        val out = ShortArray(dstFrames * targetChannels)

        for (i in 0 until dstFrames) {
            val srcPos = (i * ratio).toInt().coerceIn(0, srcFrames - 1)
            for (ch in 0 until targetChannels) {
                val sample = if (targetChannels == 1 && header.channels > 1) {
                    var sum = 0
                    for (sc in 0 until header.channels) sum += readSample(srcPos, sc).toInt()
                    (sum / header.channels).toShort()
                } else {
                    readSample(srcPos, ch)
                }
                out[i * targetChannels + ch] = sample
            }
        }
        return out
    }
}
