package com.example.audio

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.example.data.model.AudioFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class AudioProbeResult(
    val durationMs: Long,
    val sampleRate: Int,
    val channels: Int,
    val bitrate: Int,
    val codecName: String
)

data class FfmpegProcessResult(
    val outputFile: File,
    val format: AudioFormat,
    val sampleRate: Int,
    val channels: Int,
    val bitrate: Int,
    val bitDepth: Int,
    val durationMs: Long
)

data class LoudnormStats(
    val inputI: String,
    val inputTp: String,
    val inputLra: String,
    val inputThresh: String,
    val targetOffset: String
)

object FfmpegAudioEngine {

    // Gentle, transparent voice shaping — NO aggressive compressor that pumps background noise/hiss.
    const val VOICE_ENHANCE_FILTER =
        "highpass=f=75,equalizer=f=250:t=q:w=1.2:g=-1.5,equalizer=f=3000:t=q:w=1.4:g=1.8,alimiter=limit=0.95:attack=5:release=50"

    private const val LOUDNORM_TARGET = "loudnorm=I=-16:TP=-1.5:LRA=11"
    private const val SOXR_RESAMPLE_48K = "aresample=48000:resampler=soxr:precision=20"
    private val VALID_OPUS_RATES = listOf(8000, 12000, 16000, 24000, 48000)

    fun isAvailable(): Boolean = runCatching {
        Class.forName("com.arthenica.ffmpegkit.FFmpegKit")
        true
    }.getOrDefault(false)

    suspend fun probeMetadata(file: File): AudioProbeResult? = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() == 0L) return@withContext null
        runCatching {
            val session = FFprobeKit.getMediaInformation(file.absolutePath, 4000)
            val info = session.mediaInformation ?: return@runCatching null
            val durationMs = info.duration?.toDoubleOrNull()?.times(1000.0)?.toLong() ?: 0L
            val audioStream = info.streams?.firstOrNull {
                it.type.equals("audio", ignoreCase = true)
            }
            val sampleRate = audioStream?.sampleRate?.toIntOrNull() ?: 44100
            val channels = audioStream?.getNumberProperty("channels")?.toInt()
                ?.coerceIn(1, 2) ?: 1
            val bitrate = audioStream?.bitrate?.toIntOrNull()
                ?: info.bitrate?.toIntOrNull()
                ?: 128000
            val codec = audioStream?.codec.orEmpty()
            AudioProbeResult(
                durationMs = durationMs.coerceAtLeast(0L),
                sampleRate = sampleRate.coerceAtLeast(8000),
                channels = channels,
                bitrate = bitrate.coerceAtLeast(16000),
                codecName = codec
            )
        }.getOrNull()
    }

    suspend fun convertAudio(
        source: File,
        destination: File,
        targetFormat: AudioFormat,
        bitrate: Int = 192000,
        sampleRate: Int? = null,
        channels: Int? = null,
        bitDepth: Int = 16,
        threads: Int = 2,
        durationMs: Long = 0L,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegProcessResult {
        require(source.exists()) { "Source audio file does not exist." }
        destination.parentFile?.mkdirs()
        if (destination.exists()) destination.delete()

        val args = mutableListOf("-y", "-i", source.absolutePath, "-vn")
        val resolvedRate = resolveTargetSampleRate(targetFormat, sampleRate)
        if (resolvedRate != null && sampleRate != null && resolvedRate != sampleRate) {
            args.add("-af")
            args.add("aresample=$resolvedRate:resampler=soxr:precision=20")
        }
        appendThreadArgs(args, threads)
        appendFormatEncodingArgs(args, targetFormat, bitrate, sampleRate, channels, bitDepth)
        args.add(destination.absolutePath)

        return runAndFinalize(
            args = args,
            destination = destination,
            targetFormat = targetFormat,
            bitrate = bitrate,
            requestedRate = resolvedRate,
            requestedChannels = channels,
            requestedBitDepth = if (targetFormat == AudioFormat.WAV) bitDepth else 16,
            expectedDurationMs = durationMs,
            onProgress = onProgress
        )
    }

    suspend fun extractAudioFromVideo(
        videoFile: File,
        destination: File,
        targetFormat: AudioFormat,
        bitrate: Int = 192000,
        threads: Int = 2,
        durationMs: Long = 0L,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegProcessResult {
        require(videoFile.exists()) { "Selected video file could not be read." }
        destination.parentFile?.mkdirs()
        if (destination.exists()) destination.delete()

        val probed = probeMetadata(videoFile)
        val effectiveDuration = if (durationMs > 0L) durationMs else (probed?.durationMs ?: 0L)

        val args = mutableListOf("-y", "-i", videoFile.absolutePath, "-vn")
        appendThreadArgs(args, threads)
        appendFormatEncodingArgs(args, targetFormat, bitrate, null, null, 16)
        args.add(destination.absolutePath)

        return runAndFinalize(args, destination, targetFormat, bitrate, null, null, 16, effectiveDuration, onProgress)
    }

    /**
     * Two-pass linear loudness normalization (-16 LUFS, -1.5 dBTP) so quiet pauses and
     * background noise floors are not dynamically pumped up like single-pass loudnorm does.
     */
    suspend fun normalizeAudio(
        source: File,
        destination: File,
        targetFormat: AudioFormat,
        bitrate: Int = 192000,
        threads: Int = 2,
        durationMs: Long = 0L,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegProcessResult {
        require(source.exists()) { "Source audio file does not exist." }
        destination.parentFile?.mkdirs()
        if (destination.exists()) destination.delete()

        onProgress?.invoke(0.05f)
        val stats = measureLoudnorm(source, threads)
        val filter = if (stats != null) {
            "$LOUDNORM_TARGET:measured_I=${stats.inputI}:measured_TP=${stats.inputTp}:measured_LRA=${stats.inputLra}:measured_thresh=${stats.inputThresh}:offset=${stats.targetOffset}:linear=true:print_format=summary,alimiter=limit=0.95:attack=5:release=50"
        } else {
            // Safe fallback with peak ceiling limiter
            "$LOUDNORM_TARGET:linear=true,alimiter=limit=0.95:attack=5:release=50"
        }

        val args = mutableListOf(
            "-y",
            "-i", source.absolutePath,
            "-vn",
            "-af", filter
        )
        appendThreadArgs(args, threads)
        appendFormatEncodingArgs(args, targetFormat, bitrate, null, null, 16)
        args.add(destination.absolutePath)

        return runAndFinalize(
            args, destination, targetFormat, bitrate, null, null, 16, durationMs
        ) { p ->
            onProgress?.invoke(0.35f + p * 0.65f)
        }
    }

    private suspend fun measureLoudnorm(source: File, threads: Int): LoudnormStats? =
        suspendCancellableCoroutine { cont ->
            val args = mutableListOf(
                "-i", source.absolutePath,
                "-vn",
                "-af", "$LOUDNORM_TARGET:print_format=json"
            )
            appendThreadArgs(args, threads)
            args.add("-f")
            args.add("null")
            args.add("-")

            val session = FFmpegKit.executeWithArgumentsAsync(
                args.toTypedArray(),
                { completed ->
                    if (!cont.isActive) return@executeWithArgumentsAsync
                    val logs = completed.allLogsAsString.orEmpty()
                    cont.resume(parseLoudnormJson(logs))
                },
                null,
                null
            )
            cont.invokeOnCancellation {
                runCatching { FFmpegKit.cancel(session.sessionId) }
            }
        }

    fun parseLoudnormJson(logs: String): LoudnormStats? {
        fun extract(key: String): String? {
            val regex = Regex("\"$key\"\\s*:\\s*\"(-?[0-9]+(?:\\.[0-9]+)?)\"")
            return regex.find(logs)?.groupValues?.getOrNull(1)
        }
        val i = extract("input_i") ?: return null
        val tp = extract("input_tp") ?: return null
        val lra = extract("input_lra") ?: return null
        val thresh = extract("input_thresh") ?: return null
        val offset = extract("target_offset") ?: return null
        return LoudnormStats(i, tp, lra, thresh, offset)
    }

    suspend fun applyAudioEffects(
        source: File,
        destination: File,
        targetFormat: AudioFormat,
        bitrate: Int = 192000,
        enableVoiceEq: Boolean = false,
        fadeInSec: Float = 0f,
        fadeOutSec: Float = 0f,
        durationMs: Long = 0L,
        threads: Int = 2,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegProcessResult {
        require(source.exists()) { "Source audio file does not exist." }
        val filters = buildEffectFilterChain(enableVoiceEq, fadeInSec, fadeOutSec, durationMs)
        destination.parentFile?.mkdirs()
        if (destination.exists()) destination.delete()

        val args = mutableListOf("-y", "-i", source.absolutePath, "-vn")
        if (filters.isNotEmpty()) {
            args.add("-af")
            args.add(filters)
        }
        appendThreadArgs(args, threads)
        appendFormatEncodingArgs(args, targetFormat, bitrate, null, null, 16)
        args.add(destination.absolutePath)

        return runAndFinalize(args, destination, targetFormat, bitrate, null, null, 16, durationMs, onProgress)
    }

    suspend fun mergeAudioFiles(
        sources: List<File>,
        destination: File,
        targetFormat: AudioFormat,
        bitrate: Int = 192000,
        threads: Int = 2,
        totalDurationMs: Long = 0L,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegProcessResult {
        require(sources.size >= 2) { "Select at least two recordings to merge." }
        sources.forEach { require(it.exists()) { "Missing file: ${it.name}" } }
        destination.parentFile?.mkdirs()
        if (destination.exists()) destination.delete()

        val args = mutableListOf("-y")
        sources.forEach { src ->
            args.add("-i")
            args.add(src.absolutePath)
        }

        // Standardize every input with high-precision soxr resampling to 48 kHz stereo float.
        val filterBuilder = StringBuilder()
        sources.indices.forEach { idx ->
            filterBuilder.append(
                "[$idx:a]$SOXR_RESAMPLE_48K,aformat=sample_fmts=fltp:channel_layouts=stereo[a$idx];"
            )
        }
        sources.indices.forEach { idx ->
            filterBuilder.append("[a$idx]")
        }
        filterBuilder.append("concat=n=${sources.size}:v=0:a=1[outa]")

        args.add("-filter_complex")
        args.add(filterBuilder.toString())
        args.add("-map")
        args.add("[outa]")
        appendThreadArgs(args, threads)
        appendFormatEncodingArgs(args, targetFormat, bitrate, 48000, 2, 16)
        args.add(destination.absolutePath)

        return runAndFinalize(args, destination, targetFormat, bitrate, 48000, 2, 16, totalDurationMs, onProgress)
    }

    suspend fun trimAudio(
        source: File,
        destination: File,
        targetFormat: AudioFormat,
        startMs: Long,
        endMs: Long,
        bitrate: Int = 192000,
        threads: Int = 2,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegProcessResult {
        require(source.exists()) { "Source audio file does not exist." }
        require(endMs > startMs) { "End time must be after start time." }
        destination.parentFile?.mkdirs()
        if (destination.exists()) destination.delete()

        val startSec = String.format(Locale.US, "%.3f", startMs.coerceAtLeast(0L) / 1000.0)
        val durSec = String.format(Locale.US, "%.3f", (endMs - startMs).coerceAtLeast(100L) / 1000.0)
        val args = mutableListOf(
            "-y",
            "-ss", startSec,
            "-t", durSec,
            "-i", source.absolutePath,
            "-vn"
        )
        appendThreadArgs(args, threads)
        appendFormatEncodingArgs(args, targetFormat, bitrate, null, null, 16)
        args.add(destination.absolutePath)

        return runAndFinalize(args, destination, targetFormat, bitrate, null, null, 16, endMs - startMs, onProgress)
    }

    suspend fun decodeTo48kWav(
        source: File,
        destWav: File,
        channels: Int = 1,
        threads: Int = 2,
        durationMs: Long = 0L,
        onProgress: ((Float) -> Unit)? = null
    ): File {
        require(source.exists()) { "Source audio file does not exist." }
        destWav.parentFile?.mkdirs()
        if (destWav.exists()) destWav.delete()

        val safeChannels = channels.coerceIn(1, 2)
        // Use soxr resampler to prevent aliasing hiss when converting 44.1 kHz / 16 kHz -> 48 kHz for RNNoise.
        val args = mutableListOf(
            "-y",
            "-i", source.absolutePath,
            "-vn",
            "-af", SOXR_RESAMPLE_48K,
            "-ac", safeChannels.toString(),
            "-c:a", "pcm_s16le"
        )
        appendThreadArgs(args, threads)
        args.add(destWav.absolutePath)

        executeSuspend(args.toTypedArray(), durationMs, onProgress)
        check(destWav.exists() && destWav.length() > 44L) {
            "Audio decoding produced an empty WAV file."
        }
        return destWav
    }

    suspend fun extractRealWaveformPeaks(
        source: File,
        targetBars: Int = 72,
        cacheDir: File,
        threads: Int = 1
    ): List<Float> = withContext(Dispatchers.IO) {
        if (!source.exists()) return@withContext emptyList()
        WavUtils.readWavHeader(source)?.let {
            return@withContext WavUtils.extractWaveformPeaksFromWav(source, targetBars)
        }
        val tmpWav = File(cacheDir, "tmp_wave_${System.nanoTime()}.wav")
        try {
            val args = mutableListOf(
                "-y",
                "-i", source.absolutePath,
                "-vn",
                "-ar", "8000",
                "-ac", "1",
                "-c:a", "pcm_s16le"
            )
            appendThreadArgs(args, threads)
            args.add(tmpWav.absolutePath)
            executeSuspend(args.toTypedArray(), 0L, null)
            if (tmpWav.exists() && tmpWav.length() > 44L) {
                WavUtils.extractWaveformPeaksFromWav(tmpWav, targetBars)
            } else emptyList()
        } catch (_: Throwable) {
            emptyList()
        } finally {
            runCatching { if (tmpWav.exists()) tmpWav.delete() }
        }
    }

    fun buildEffectFilterChain(
        enableVoiceEq: Boolean,
        fadeInSec: Float,
        fadeOutSec: Float,
        durationMs: Long
    ): String {
        val parts = mutableListOf<String>()
        if (enableVoiceEq) {
            parts.add(VOICE_ENHANCE_FILTER)
        }
        val safeFadeIn = fadeInSec.coerceIn(0f, 10f)
        if (safeFadeIn > 0.05f) {
            parts.add(String.format(Locale.US, "afade=t=in:st=0:d=%.2f", safeFadeIn))
        }
        val safeFadeOut = fadeOutSec.coerceIn(0f, 10f)
        val totalSec = durationMs / 1000.0
        if (safeFadeOut > 0.05f && totalSec > safeFadeOut + 0.2) {
            val start = (totalSec - safeFadeOut).coerceAtLeast(0.0)
            parts.add(String.format(Locale.US, "afade=t=out:st=%.2f:d=%.2f", start, safeFadeOut))
        }
        return parts.joinToString(",")
    }

    fun resolveTargetSampleRate(format: AudioFormat, requestedRate: Int?): Int? {
        if (format == AudioFormat.OPUS) {
            return if (requestedRate == null || requestedRate !in VALID_OPUS_RATES) {
                48000
            } else requestedRate
        }
        return requestedRate?.takeIf { it > 0 }
    }

    fun buildFormatEncodingArgs(
        format: AudioFormat,
        bitrate: Int = 192000,
        sampleRate: Int? = null,
        channels: Int? = null,
        bitDepth: Int = 16
    ): List<String> {
        val args = mutableListOf<String>()
        appendFormatEncodingArgs(args, format, bitrate, sampleRate, channels, bitDepth)
        return args
    }

    fun cancelAll() {
        runCatching { FFmpegKit.cancel() }
    }

    private fun appendThreadArgs(args: MutableList<String>, threads: Int) {
        if (threads > 0) {
            args.add("-threads")
            args.add(threads.toString())
        }
    }

    private fun appendFormatEncodingArgs(
        args: MutableList<String>,
        format: AudioFormat,
        bitrate: Int,
        sampleRate: Int?,
        channels: Int?,
        bitDepth: Int = 16
    ) {
        // Resolve Opus-compatible rate BEFORE emitting -ar so we never emit invalid "-ar 44100 -c:a libopus".
        val resolvedRate = resolveTargetSampleRate(format, sampleRate)
        if (resolvedRate != null && resolvedRate > 0) {
            args.add("-ar")
            args.add(resolvedRate.toString())
        }
        if (channels != null && channels in 1..2) {
            args.add("-ac")
            args.add(channels.toString())
        }
        val safeBitrateKbps = (bitrate.coerceIn(32000, 320000) / 1000).coerceAtLeast(32)
        when (format) {
            AudioFormat.WAV -> {
                args.add("-c:a")
                args.add(if (bitDepth == 24) "pcm_s24le" else "pcm_s16le")
            }
            AudioFormat.MP3 -> {
                args.add("-c:a")
                args.add("libmp3lame")
                args.add("-b:a")
                args.add("${safeBitrateKbps}k")
            }
            AudioFormat.AAC -> {
                args.add("-c:a")
                args.add("aac")
                args.add("-b:a")
                args.add("${safeBitrateKbps}k")
                args.add("-f")
                args.add("adts")
            }
            AudioFormat.M4A -> {
                args.add("-c:a")
                args.add("aac")
                args.add("-b:a")
                args.add("${safeBitrateKbps}k")
                args.add("-movflags")
                args.add("+faststart")
                args.add("-f")
                args.add("mp4")
            }
            AudioFormat.FLAC -> {
                args.add("-c:a")
                args.add("flac")
                args.add("-compression_level")
                args.add("5")
            }
            AudioFormat.OGG -> {
                args.add("-c:a")
                args.add("libvorbis")
                args.add("-b:a")
                args.add("${safeBitrateKbps}k")
            }
            AudioFormat.OPUS -> {
                args.add("-c:a")
                args.add("libopus")
                args.add("-b:a")
                args.add("${safeBitrateKbps.coerceIn(32, 256)}k")
                args.add("-f")
                args.add("opus")
            }
        }
    }

    private suspend fun runAndFinalize(
        args: List<String>,
        destination: File,
        targetFormat: AudioFormat,
        bitrate: Int,
        requestedRate: Int?,
        requestedChannels: Int?,
        requestedBitDepth: Int,
        expectedDurationMs: Long,
        onProgress: ((Float) -> Unit)?
    ): FfmpegProcessResult = withContext(Dispatchers.IO) {
        try {
            executeSuspend(args.toTypedArray(), expectedDurationMs, onProgress)
            check(destination.exists() && destination.length() > 44L) {
                "Audio processing produced an empty file."
            }
            val probe = probeMetadata(destination)
            val resolvedRate = probe?.sampleRate ?: requestedRate ?: 44100
            val resolvedChannels = probe?.channels ?: requestedChannels ?: 1
            val resolvedBitrate = if (targetFormat == AudioFormat.WAV) {
                resolvedRate * resolvedChannels * requestedBitDepth
            } else {
                probe?.bitrate ?: bitrate
            }
            val resolvedDuration = (probe?.durationMs ?: expectedDurationMs).coerceAtLeast(100L)
            onProgress?.invoke(1f)
            FfmpegProcessResult(
                outputFile = destination,
                format = targetFormat,
                sampleRate = resolvedRate,
                channels = resolvedChannels,
                bitrate = resolvedBitrate,
                bitDepth = requestedBitDepth,
                durationMs = resolvedDuration
            )
        } catch (t: Throwable) {
            runCatching { if (destination.exists()) destination.delete() }
            throw t
        }
    }

    private suspend fun executeSuspend(
        arguments: Array<String>,
        expectedDurationMs: Long,
        onProgress: ((Float) -> Unit)?
    ) = suspendCancellableCoroutine<Unit> { cont ->
        val session = FFmpegKit.executeWithArgumentsAsync(
            arguments,
            { completed ->
                if (!cont.isActive) return@executeWithArgumentsAsync
                val rc = completed.returnCode
                when {
                    ReturnCode.isSuccess(rc) -> cont.resume(Unit)
                    ReturnCode.isCancel(rc) -> cont.cancel()
                    else -> {
                        val tail = completed.allLogsAsString
                            ?.lines()
                            ?.filter { it.isNotBlank() }
                            ?.takeLast(3)
                            ?.joinToString(" | ")
                            .orEmpty()
                        val msg = if (tail.isNotBlank()) {
                            "FFmpeg failed: $tail"
                        } else {
                            "FFmpeg failed with return code ${rc?.value ?: -1}."
                        }
                        cont.resumeWithException(IllegalStateException(msg))
                    }
                }
            },
            null,
            { stats ->
                if (expectedDurationMs > 0L && onProgress != null) {
                    val progress = (stats.time / expectedDurationMs.toDouble())
                        .toFloat()
                        .coerceIn(0f, 0.98f)
                    onProgress(progress)
                }
            }
        )
        cont.invokeOnCancellation {
            runCatching { FFmpegKit.cancel(session.sessionId) }
        }
    }
}
