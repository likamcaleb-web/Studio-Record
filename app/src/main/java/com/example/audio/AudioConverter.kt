package com.example.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.example.data.model.AudioFormat
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.math.min

data class ConversionResult(
    val file: File,
    val format: AudioFormat,
    val sampleRate: Int,
    val channels: Int,
    val bitrate: Int,
    val bitDepth: Int,
    val durationMs: Long,
    val waveformPeaks: List<Float>
)

object AudioConverter {

    private val AAC_SAMPLE_RATES = intArrayOf(
        96000, 88200, 64000, 48000, 44100, 32000,
        24000, 22050, 16000, 12000, 11025, 8000, 7350
    )

    fun writeAdtsHeader(packetLen: Int, sampleRate: Int, channels: Int): ByteArray {
        val profile = 2 // AAC-LC
        val freqIdx = AAC_SAMPLE_RATES.indexOf(sampleRate).let { if (it >= 0) it else 4 } // default 44100Hz
        val chanCfg = channels.coerceIn(1, 2)
        val packet = ByteArray(7)
        packet[0] = 0xFF.toByte()
        packet[1] = 0xF9.toByte()
        packet[2] = (((profile - 1) shl 6) + (freqIdx shl 2) + (chanCfg shr 2)).toByte()
        packet[3] = (((chanCfg and 3) shl 6) + (packetLen shr 11)).toByte()
        packet[4] = ((packetLen and 0x7FF) shr 3).toByte()
        packet[5] = (((packetLen and 7) shl 5) + 0x1F).toByte()
        packet[6] = 0xFC.toByte()
        return packet
    }

    /**
     * Decodes any Android-supported audio file (M4A, AAC, MP3, WAV) into a canonical 16-bit PCM WAV file.
     */
    fun decodeToWav(source: File, tempWav: File): WavHeaderInfo {
        val existingWav = WavUtils.readWavHeader(source)
        if (existingWav != null) {
            source.copyTo(tempWav, overwrite = true)
            return existingWav
        }

        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(source.absolutePath)
            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    trackFormat = format
                    break
                }
            }
            if (trackIndex < 0 || trackFormat == null) {
                throw IllegalStateException("No audio track found in ${source.name}")
            }

            extractor.selectTrack(trackIndex)
            val mime = trackFormat.getString(MediaFormat.KEY_MIME)!!
            var sampleRate = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(trackFormat, null, null, 0)
            decoder.start()

            tempWav.parentFile?.mkdirs()
            var totalPcmBytes = 0L
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            FileOutputStream(tempWav).use { output ->
                output.write(WavUtils.createWavHeader(0L, sampleRate, channels, 16))

                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = decoder.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = decoder.getInputBuffer(inIdx)!!
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(
                                    inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(
                                    inIdx, 0, sampleSize, extractor.sampleTime, 0
                                )
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = decoder.dequeueOutputBuffer(info, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = decoder.outputFormat
                            if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = decoder.getOutputBuffer(outIdx)
                            if (outBuf != null && info.size > 0) {
                                val chunk = ByteArray(info.size)
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                outBuf.get(chunk)
                                output.write(chunk)
                                totalPcmBytes += chunk.size.toLong()
                            }
                            decoder.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
            }

            WavUtils.updateWavHeader(tempWav, sampleRate, channels, 16)
            return WavHeaderInfo(sampleRate, channels, 16, 44L, totalPcmBytes)
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Encodes a 16-bit PCM WAV file into real M4A (MP4/AAC-LC) or raw ADTS AAC.
     */
    fun encodeWavToAacOrM4a(
        wavFile: File,
        destination: File,
        targetFormat: AudioFormat,
        targetBitrate: Int
    ): ConversionResult {
        require(targetFormat == AudioFormat.M4A || targetFormat == AudioFormat.AAC) {
            "Target format must be M4A or AAC"
        }
        val header = WavUtils.readWavHeader(wavFile)
            ?: throw IllegalStateException("Source WAV header invalid")

        val safeRate = if (AAC_SAMPLE_RATES.contains(header.sampleRate)) header.sampleRate else 44100
        val channels = header.channels.coerceIn(1, 2)
        val safeBitrate = targetBitrate.coerceIn(32000, 320000)

        destination.parentFile?.mkdirs()
        if (destination.exists()) destination.delete()

        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            safeRate,
            channels
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, safeBitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32768)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()

        val muxer: MediaMuxer? = if (targetFormat == AudioFormat.M4A) {
            MediaMuxer(destination.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } else null
        var muxerTrack = -1
        var muxerStarted = false

        val adtsStream: FileOutputStream? = if (targetFormat == AudioFormat.AAC) {
            FileOutputStream(destination)
        } else null

        val info = MediaCodec.BufferInfo()
        val bytesPerSample = (header.bitsPerSample / 8).coerceAtLeast(1)
        val frameSize = header.channels * bytesPerSample
        var totalFramesRead = 0L
        var inputDone = false
        var outputDone = false
        val readBuf = ByteArray(8192)

        try {
            FileInputStream(wavFile).use { input ->
                var skip = header.dataOffset
                while (skip > 0) {
                    val s = input.skip(skip)
                    if (s <= 0) break
                    skip -= s
                }
                var remainingBytes = header.dataSize

                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = encoder.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = encoder.getInputBuffer(inIdx)!!
                            inBuf.clear()
                            val toRead = min(min(readBuf.size, inBuf.capacity()), remainingBytes.toInt().coerceAtLeast(0))
                            val bytesRead = if (toRead > 0) input.read(readBuf, 0, toRead) else -1
                            if (bytesRead <= 0) {
                                encoder.queueInputBuffer(
                                    inIdx, 0, 0,
                                    (totalFramesRead * 1_000_000L) / safeRate,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                inBuf.put(readBuf, 0, bytesRead)
                                val ptsUs = (totalFramesRead * 1_000_000L) / safeRate
                                encoder.queueInputBuffer(inIdx, 0, bytesRead, ptsUs, 0)
                                totalFramesRead += bytesRead / frameSize.coerceAtLeast(1)
                                remainingBytes -= bytesRead.toLong()
                            }
                        }
                    }

                    var drain = true
                    while (drain) {
                        val outIdx = encoder.dequeueOutputBuffer(info, 10_000L)
                        when {
                            outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> drain = false
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                if (muxer != null && !muxerStarted) {
                                    muxerTrack = muxer.addTrack(encoder.outputFormat)
                                    muxer.start()
                                    muxerStarted = true
                                }
                            }
                            outIdx >= 0 -> {
                                val outBuf = encoder.getOutputBuffer(outIdx)
                                if (outBuf != null && info.size > 0) {
                                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                                    if (!isConfig) {
                                        if (muxer != null && muxerStarted) {
                                            outBuf.position(info.offset)
                                            outBuf.limit(info.offset + info.size)
                                            muxer.writeSampleData(muxerTrack, outBuf, info)
                                        } else if (adtsStream != null) {
                                            val packetData = ByteArray(info.size)
                                            outBuf.position(info.offset)
                                            outBuf.limit(info.offset + info.size)
                                            outBuf.get(packetData)
                                            adtsStream.write(
                                                writeAdtsHeader(packetData.size + 7, safeRate, channels)
                                            )
                                            adtsStream.write(packetData)
                                        }
                                    }
                                }
                                encoder.releaseOutputBuffer(outIdx, false)
                                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    outputDone = true
                                    drain = false
                                }
                            }
                            else -> drain = false
                        }
                    }
                }
            }
        } finally {
            runCatching { adtsStream?.flush(); adtsStream?.close() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching {
                if (muxerStarted) muxer?.stop()
                muxer?.release()
            }
        }

        val peaks = WavUtils.extractWaveformPeaksFromWav(wavFile, 72)
        return ConversionResult(
            file = destination,
            format = targetFormat,
            sampleRate = safeRate,
            channels = channels,
            bitrate = safeBitrate,
            bitDepth = 16,
            durationMs = header.durationMs,
            waveformPeaks = peaks
        )
    }

    fun convert(
        source: File,
        destination: File,
        targetFormat: AudioFormat,
        targetBitrate: Int,
        cacheDir: File
    ): ConversionResult {
        if (targetFormat.recordsViaIntermediateWav) {
            throw UnsupportedOperationException(
                "${targetFormat.displayName} conversion is handled by the bundled FFmpeg engine."
            )
        }
        val tempWav = File(cacheDir, "tmp_convert_${System.nanoTime()}.wav")
        try {
            val wavInfo = decodeToWav(source, tempWav)
            return when (targetFormat) {
                AudioFormat.WAV -> {
                    destination.parentFile?.mkdirs()
                    tempWav.copyTo(destination, overwrite = true)
                    ConversionResult(
                        file = destination,
                        format = AudioFormat.WAV,
                        sampleRate = wavInfo.sampleRate,
                        channels = wavInfo.channels,
                        bitrate = wavInfo.sampleRate * wavInfo.channels * wavInfo.bitsPerSample,
                        bitDepth = wavInfo.bitsPerSample,
                        durationMs = wavInfo.durationMs,
                        waveformPeaks = WavUtils.extractWaveformPeaksFromWav(destination, 72)
                    )
                }
                AudioFormat.M4A, AudioFormat.AAC -> {
                    encodeWavToAacOrM4a(tempWav, destination, targetFormat, targetBitrate)
                }
                AudioFormat.MP3,
                AudioFormat.FLAC,
                AudioFormat.OGG,
                AudioFormat.OPUS -> throw UnsupportedOperationException(
                    "Use FfmpegAudioEngine for ${targetFormat.displayName}."
                )
            }
        } finally {
            runCatching { if (tempWav.exists()) tempWav.delete() }
        }
    }

    fun trimRecording(
        source: File,
        destination: File,
        outputFormat: AudioFormat,
        startMs: Long,
        endMs: Long,
        bitrate: Int,
        cacheDir: File
    ): ConversionResult {
        val tempSrcWav = File(cacheDir, "tmp_trim_src_${System.nanoTime()}.wav")
        val tempOutWav = File(cacheDir, "tmp_trim_out_${System.nanoTime()}.wav")
        try {
            decodeToWav(source, tempSrcWav)
            val trimmedInfo = WavUtils.trimWav(tempSrcWav, tempOutWav, startMs, endMs)
            return finishFromWav(tempOutWav, destination, outputFormat, bitrate, trimmedInfo)
        } finally {
            runCatching { tempSrcWav.delete() }
            runCatching { tempOutWav.delete() }
        }
    }

    fun mergeRecordings(
        sources: List<File>,
        destination: File,
        outputFormat: AudioFormat,
        bitrate: Int,
        cacheDir: File
    ): ConversionResult {
        val tempWavs = mutableListOf<File>()
        val mergedWav = File(cacheDir, "tmp_merged_${System.nanoTime()}.wav")
        try {
            sources.forEachIndexed { idx, src ->
                val wav = File(cacheDir, "tmp_merge_${idx}_${System.nanoTime()}.wav")
                decodeToWav(src, wav)
                tempWavs.add(wav)
            }
            val mergedInfo = WavUtils.mergeWavs(tempWavs, mergedWav)
            return finishFromWav(mergedWav, destination, outputFormat, bitrate, mergedInfo)
        } finally {
            tempWavs.forEach { runCatching { it.delete() } }
            runCatching { mergedWav.delete() }
        }
    }

    private fun finishFromWav(
        wavFile: File,
        destination: File,
        outputFormat: AudioFormat,
        bitrate: Int,
        info: WavHeaderInfo
    ): ConversionResult {
        return when (outputFormat) {
            AudioFormat.WAV -> {
                destination.parentFile?.mkdirs()
                wavFile.copyTo(destination, overwrite = true)
                ConversionResult(
                    file = destination,
                    format = AudioFormat.WAV,
                    sampleRate = info.sampleRate,
                    channels = info.channels,
                    bitrate = info.sampleRate * info.channels * info.bitsPerSample,
                    bitDepth = info.bitsPerSample,
                    durationMs = info.durationMs,
                    waveformPeaks = WavUtils.extractWaveformPeaksFromWav(destination, 72)
                )
            }
            AudioFormat.M4A, AudioFormat.AAC -> {
                encodeWavToAacOrM4a(wavFile, destination, outputFormat, bitrate)
            }
            AudioFormat.MP3,
            AudioFormat.FLAC,
            AudioFormat.OGG,
            AudioFormat.OPUS -> {
                // Fall back honestly to M4A if somehow called without FFmpeg
                val m4aDest = File(destination.parentFile, destination.nameWithoutExtension + ".m4a")
                encodeWavToAacOrM4a(wavFile, m4aDest, AudioFormat.M4A, bitrate)
            }
        }
    }
}
