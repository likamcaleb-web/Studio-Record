package com.example.data.repository

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.audio.AudioConverter
import com.example.audio.FfmpegAudioEngine
import com.example.audio.NoiseReductionMetrics
import com.example.audio.RnnoiseDsp
import com.example.audio.RnnoiseEngine
import com.example.audio.WavUtils
import com.example.data.local.RecordingDao
import com.example.data.local.RecordingEntity
import com.example.data.model.AudioFormat
import com.example.data.model.ProcessingPerformanceMode
import com.example.data.model.RecordingOrigin
import com.example.data.model.StorageLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale

data class EnhancePreviewResult(
    val previewFile: File,
    val averageVadProbability: Float,
    val durationMs: Long,
    val processingTimeMs: Long,
    val waveformPeaks: List<Float>,
    val summary: String,
    val metrics: NoiseReductionMetrics? = null
)

class RecordingRepository(
    private val context: Context,
    private val recordingDao: RecordingDao
) {
    val allRecordings: Flow<List<RecordingEntity>> = recordingDao.observeAll()
    val allFolders: Flow<List<String>> = recordingDao.observeFolders()
    val totalSizeBytes: Flow<Long> = recordingDao.observeTotalSizeBytes()
    val recordingCount: Flow<Int> = recordingDao.observeCount()

    private val recordingsDir: File
        get() = File(context.filesDir, "recordings").apply { mkdirs() }

    private val editCacheDir: File
        get() = File(context.cacheDir, "audio_work").apply { mkdirs() }

    suspend fun insert(recording: RecordingEntity): Long = recordingDao.insert(recording)

    suspend fun rename(id: Long, newTitle: String) {
        val trimmed = newTitle.trim().take(80)
        if (trimmed.isNotEmpty()) {
            recordingDao.rename(id, trimmed)
        }
    }

    suspend fun moveToFolder(id: Long, folderName: String) {
        val cleaned = folderName.trim().ifBlank { "General" }.take(32)
        recordingDao.moveToFolder(id, cleaned)
    }

    suspend fun delete(recording: RecordingEntity) = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(recording.filePath)
            if (file.exists()) file.delete()
        }
        recordingDao.delete(recording)
    }

    fun buildShareIntent(recording: RecordingEntity): Intent? {
        val file = File(recording.filePath)
        if (!file.exists()) return null
        val authority = "${context.packageName}.fileprovider"
        val uri: Uri = FileProvider.getUriForFile(context, authority, file)
        return Intent(Intent.ACTION_SEND).apply {
            type = recording.audioFormat.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, recording.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    suspend fun exportToDevice(recording: RecordingEntity): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val source = File(recording.filePath)
            require(source.exists()) { "Audio file not found." }
            val safeName = sanitizeFilename(recording.title) + ".${recording.audioFormat.extension}"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, safeName)
                    put(MediaStore.Audio.Media.MIME_TYPE, recording.audioFormat.mimeType)
                    put(
                        MediaStore.Audio.Media.RELATIVE_PATH,
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            "${Environment.DIRECTORY_RECORDINGS}/Studio Record"
                        } else {
                            "${Environment.DIRECTORY_MUSIC}/Studio Record"
                        }
                    )
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = resolver.insert(collection, values)
                    ?: throw IllegalStateException("Could not create export destination.")
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(source).use { input ->
                        input.copyTo(out)
                    }
                } ?: throw IllegalStateException("Unable to write exported file.")
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    "Recordings/Studio Record/$safeName"
                } else {
                    "Music/Studio Record/$safeName"
                }
            } else {
                val exportDir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_MUSIC),
                    "Studio Record"
                ).apply { mkdirs() }
                val dest = File(exportDir, safeName)
                source.copyTo(dest, overwrite = true)
                dest.absolutePath
            }
        }
    }

    suspend fun exportToUri(recording: RecordingEntity, targetUri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val source = File(recording.filePath)
                require(source.exists()) { "Source file not found." }
                context.contentResolver.openOutputStream(targetUri)?.use { out ->
                    FileInputStream(source).use { input ->
                        input.copyTo(out)
                    }
                } ?: throw IllegalStateException("Could not open target location.")
                Unit
            }
        }

    suspend fun convertFormat(
        recording: RecordingEntity,
        targetFormat: AudioFormat,
        targetBitrate: Int = 192000,
        performanceMode: ProcessingPerformanceMode = ProcessingPerformanceMode.BALANCED,
        onProgress: ((Float) -> Unit)? = null
    ): Result<RecordingEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val source = File(recording.filePath)
            require(source.exists()) { "Source recording file missing." }
            ensureFreeSpaceForProcessing(source.length())

            val stamp = System.currentTimeMillis()
            val outName = "${sanitizeFilename(recording.title)}_${stamp}.${targetFormat.extension}"
            val outFile = File(recordingsDir, outName)

            val res = FfmpegAudioEngine.convertAudio(
                source = source,
                destination = outFile,
                targetFormat = targetFormat,
                bitrate = targetBitrate,
                threads = performanceMode.ffmpegThreads,
                durationMs = recording.durationMs,
                onProgress = onProgress
            )
            check(res.outputFile.exists() && res.outputFile.length() > 44L) {
                "Conversion produced an empty file and was not saved."
            }
            val peaks = recording.waveformPeaks.ifEmpty {
                FfmpegAudioEngine.extractRealWaveformPeaks(res.outputFile, 72, editCacheDir, 1)
            }
            val entity = RecordingEntity(
                title = "${recording.title} (${targetFormat.displayName})",
                filePath = res.outputFile.absolutePath,
                format = res.format.extension,
                qualityLabel = recording.qualityLabel,
                sampleRate = res.sampleRate,
                bitrate = res.bitrate,
                bitDepth = res.bitDepth,
                channels = res.channels,
                durationMs = res.durationMs,
                fileSizeBytes = res.outputFile.length(),
                createdAt = stamp,
                folderName = recording.folderName,
                waveformPeaksCsv = peaksToCsv(peaks),
                originType = RecordingOrigin.CONVERTED.name,
                sourceRecordingId = recording.id,
                processingSummary = "From ${recording.audioFormat.displayName} → ${targetFormat.displayName}"
            )
            val id = recordingDao.insert(entity)
            entity.copy(id = id)
        }
    }

    suspend fun normalizeRecording(
        recording: RecordingEntity,
        performanceMode: ProcessingPerformanceMode = ProcessingPerformanceMode.BALANCED,
        onProgress: ((Float) -> Unit)? = null
    ): Result<RecordingEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val source = File(recording.filePath)
            require(source.exists()) { "Source recording file missing." }
            ensureFreeSpaceForProcessing(source.length())

            val format = recording.audioFormat
            val stamp = System.currentTimeMillis()
            val outFile = File(
                recordingsDir,
                "${sanitizeFilename(recording.title)}_norm_${stamp}.${format.extension}"
            )
            val res = FfmpegAudioEngine.normalizeAudio(
                source = source,
                destination = outFile,
                targetFormat = format,
                bitrate = recording.bitrate.coerceIn(64000, 320000),
                threads = performanceMode.ffmpegThreads,
                durationMs = recording.durationMs,
                onProgress = onProgress
            )
            val peaks = FfmpegAudioEngine.extractRealWaveformPeaks(res.outputFile, 72, editCacheDir, 1)
            val entity = RecordingEntity(
                title = "${recording.title} (Normalized)",
                filePath = res.outputFile.absolutePath,
                format = res.format.extension,
                qualityLabel = recording.qualityLabel,
                sampleRate = res.sampleRate,
                bitrate = res.bitrate,
                bitDepth = res.bitDepth,
                channels = res.channels,
                durationMs = res.durationMs,
                fileSizeBytes = res.outputFile.length(),
                createdAt = stamp,
                folderName = recording.folderName,
                waveformPeaksCsv = peaksToCsv(peaks),
                originType = RecordingOrigin.NORMALIZED.name,
                sourceRecordingId = recording.id,
                processingSummary = "Loudnorm -16 LUFS"
            )
            val id = recordingDao.insert(entity)
            entity.copy(id = id)
        }
    }

    suspend fun applyEffects(
        recording: RecordingEntity,
        enableVoiceEq: Boolean,
        fadeInSec: Float,
        fadeOutSec: Float,
        performanceMode: ProcessingPerformanceMode = ProcessingPerformanceMode.BALANCED,
        onProgress: ((Float) -> Unit)? = null
    ): Result<RecordingEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val source = File(recording.filePath)
            require(source.exists()) { "Source recording file missing." }
            require(enableVoiceEq || fadeInSec > 0.05f || fadeOutSec > 0.05f) {
                "Enable at least one audio effect."
            }
            ensureFreeSpaceForProcessing(source.length())

            val format = recording.audioFormat
            val stamp = System.currentTimeMillis()
            val outFile = File(
                recordingsDir,
                "${sanitizeFilename(recording.title)}_fx_${stamp}.${format.extension}"
            )
            val res = FfmpegAudioEngine.applyAudioEffects(
                source = source,
                destination = outFile,
                targetFormat = format,
                bitrate = recording.bitrate.coerceIn(64000, 320000),
                enableVoiceEq = enableVoiceEq,
                fadeInSec = fadeInSec,
                fadeOutSec = fadeOutSec,
                durationMs = recording.durationMs,
                threads = performanceMode.ffmpegThreads,
                onProgress = onProgress
            )
            val peaks = FfmpegAudioEngine.extractRealWaveformPeaks(res.outputFile, 72, editCacheDir, 1)
            val summary = buildList {
                if (enableVoiceEq) add("Voice EQ")
                if (fadeInSec > 0.05f) add(String.format(Locale.US, "Fade In %.1fs", fadeInSec))
                if (fadeOutSec > 0.05f) add(String.format(Locale.US, "Fade Out %.1fs", fadeOutSec))
            }.joinToString(" · ")

            val entity = RecordingEntity(
                title = "${recording.title} (FX)",
                filePath = res.outputFile.absolutePath,
                format = res.format.extension,
                qualityLabel = recording.qualityLabel,
                sampleRate = res.sampleRate,
                bitrate = res.bitrate,
                bitDepth = res.bitDepth,
                channels = res.channels,
                durationMs = res.durationMs,
                fileSizeBytes = res.outputFile.length(),
                createdAt = stamp,
                folderName = recording.folderName,
                waveformPeaksCsv = peaksToCsv(peaks),
                originType = RecordingOrigin.FILTERED.name,
                sourceRecordingId = recording.id,
                processingSummary = summary
            )
            val id = recordingDao.insert(entity)
            entity.copy(id = id)
        }
    }

    /**
     * Runs the full offline RNNoise (+ optional FFmpeg Voice EQ / Fade) pipeline into a
     * temporary preview WAV file so the user can compare Before / After without overwriting
     * or committing the original recording.
     */
    suspend fun generateEnhancedPreview(
        recording: RecordingEntity,
        strength: Float,
        voiceEnhancement: Boolean,
        subtleFade: Boolean,
        performanceMode: ProcessingPerformanceMode,
        onStageProgress: (Float, String) -> Unit
    ): Result<EnhancePreviewResult> = withContext(Dispatchers.IO) {
        val stamp = System.nanoTime()
        val decoded48k = File(editCacheDir, "tmp_enh_in_$stamp.wav")
        val denoised48k = File(editCacheDir, "tmp_enh_nr_$stamp.wav")
        val previewOut = File(editCacheDir, "tmp_enh_preview_$stamp.wav")

        runCatching {
            val source = File(recording.filePath)
            require(source.exists()) { "Source recording file missing." }
            ensureFreeSpaceForProcessing(maxOf(source.length() * 3L, 20L * 1024L * 1024L))

            val startWall = System.currentTimeMillis()
            val targetCh = recording.channels.coerceIn(1, 2)

            onStageProgress(0.05f, "Preparing 48 kHz audio for AI denoising…")
            FfmpegAudioEngine.decodeTo48kWav(
                source = source,
                destWav = decoded48k,
                channels = targetCh,
                threads = performanceMode.ffmpegThreads,
                durationMs = recording.durationMs
            ) { p ->
                onStageProgress(0.05f + p * 0.25f, "Decoding audio…")
            }

            val clampedStrength = strength.coerceIn(0f, 1f)
            val vadProb: Float
            val rnnoiseDurationMs: Long
            if (clampedStrength <= 0.01f) {
                onStageProgress(0.35f, "Noise reduction at 0% — bypassing RNNoise…")
                decoded48k.copyTo(denoised48k, overwrite = true)
                vadProb = 0f
                rnnoiseDurationMs = WavUtils.readWavHeader(denoised48k)?.durationMs ?: recording.durationMs
            } else {
                onStageProgress(0.30f, "Running offline RNNoise neural network…")
                val rnnoiseResult = RnnoiseEngine.enhanceWav48k(
                    inputWav48k = decoded48k,
                    outputWav48k = denoised48k,
                    strength = clampedStrength,
                    applyHighPass = true
                ) { p ->
                    onStageProgress(0.30f + p * 0.50f, "Reducing background noise (${(p * 100).toInt()}%)…")
                }
                vadProb = rnnoiseResult.averageVadProbability
                rnnoiseDurationMs = rnnoiseResult.durationMs
            }

            val finalPreview = if (voiceEnhancement || subtleFade) {
                onStageProgress(0.82f, "Applying gentle speech polish…")
                val fadeDur = if (subtleFade && rnnoiseDurationMs > 1200L) 0.25f else 0f
                FfmpegAudioEngine.applyAudioEffects(
                    source = denoised48k,
                    destination = previewOut,
                    targetFormat = AudioFormat.WAV,
                    enableVoiceEq = voiceEnhancement,
                    fadeInSec = fadeDur,
                    fadeOutSec = fadeDur,
                    durationMs = rnnoiseDurationMs,
                    threads = performanceMode.ffmpegThreads
                ) { p ->
                    onStageProgress(0.82f + p * 0.14f, "Shaping voice clarity…")
                }
                previewOut
            } else {
                denoised48k.copyTo(previewOut, overwrite = true)
                previewOut
            }

            onStageProgress(0.96f, "Measuring before/after audio metrics…")
            val metrics = RnnoiseDsp.compareWavFiles(decoded48k, finalPreview)
            val peaks = WavUtils.extractWaveformPeaksFromWav(finalPreview, 72)
            val totalMs = System.currentTimeMillis() - startWall
            val summary = buildList {
                add(if (clampedStrength <= 0.01f) "Bypassed" else "RNNoise ${(clampedStrength * 100).toInt()}%")
                if (voiceEnhancement) add("Gentle Voice EQ")
                if (subtleFade) add("Soft Fade")
            }.joinToString(" · ")

            onStageProgress(1f, "Preview ready")
            EnhancePreviewResult(
                previewFile = finalPreview,
                averageVadProbability = vadProb,
                durationMs = WavUtils.readWavHeader(finalPreview)?.durationMs ?: recording.durationMs,
                processingTimeMs = totalMs,
                waveformPeaks = peaks,
                summary = summary,
                metrics = metrics
            )
        }.onFailure {
            runCatching { previewOut.delete() }
        }.also {
            runCatching { decoded48k.delete() }
            runCatching { denoised48k.delete() }
        }
    }

    suspend fun saveEnhancedRecording(
        original: RecordingEntity,
        previewResult: EnhancePreviewResult,
        outputFormat: AudioFormat,
        targetBitrate: Int,
        performanceMode: ProcessingPerformanceMode
    ): Result<RecordingEntity> = withContext(Dispatchers.IO) {
        runCatching {
            require(previewResult.previewFile.exists() && previewResult.previewFile.length() > 44L) {
                "Preview audio is no longer available. Run Preview again."
            }
            ensureFreeSpaceForProcessing(previewResult.previewFile.length())
            val stamp = System.currentTimeMillis()
            val outFile = File(
                recordingsDir,
                "${sanitizeFilename(original.title)}_enhanced_${stamp}.${outputFormat.extension}"
            )
            val finalRes = if (outputFormat == AudioFormat.WAV) {
                previewResult.previewFile.copyTo(outFile, overwrite = true)
                val header = WavUtils.readWavHeader(outFile)
                com.example.audio.FfmpegProcessResult(
                    outputFile = outFile,
                    format = AudioFormat.WAV,
                    sampleRate = header?.sampleRate ?: 48000,
                    channels = header?.channels ?: original.channels.coerceIn(1, 2),
                    bitrate = (header?.sampleRate ?: 48000) * (header?.channels ?: 1) * 16,
                    bitDepth = 16,
                    durationMs = header?.durationMs ?: previewResult.durationMs
                )
            } else {
                FfmpegAudioEngine.convertAudio(
                    source = previewResult.previewFile,
                    destination = outFile,
                    targetFormat = outputFormat,
                    bitrate = targetBitrate,
                    threads = performanceMode.ffmpegThreads,
                    durationMs = previewResult.durationMs
                )
            }

            val entity = RecordingEntity(
                title = "${original.title} (Enhanced)",
                filePath = finalRes.outputFile.absolutePath,
                format = finalRes.format.extension,
                qualityLabel = original.qualityLabel,
                sampleRate = finalRes.sampleRate,
                bitrate = finalRes.bitrate,
                bitDepth = finalRes.bitDepth,
                channels = finalRes.channels,
                durationMs = finalRes.durationMs,
                fileSizeBytes = finalRes.outputFile.length(),
                createdAt = stamp,
                folderName = original.folderName,
                waveformPeaksCsv = peaksToCsv(previewResult.waveformPeaks),
                originType = RecordingOrigin.ENHANCED.name,
                sourceRecordingId = original.id,
                processingSummary = previewResult.summary
            )
            val id = recordingDao.insert(entity)
            entity.copy(id = id)
        }
    }

    suspend fun trimRecording(
        recording: RecordingEntity,
        startMs: Long,
        endMs: Long,
        performanceMode: ProcessingPerformanceMode = ProcessingPerformanceMode.BALANCED
    ): Result<RecordingEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val source = File(recording.filePath)
            require(source.exists()) { "Source recording missing." }
            require(endMs - startMs >= 200L) { "Trim range must be at least 0.2 seconds." }
            ensureFreeSpaceForProcessing(source.length())

            val outFormat = recording.audioFormat
            val stamp = System.currentTimeMillis()
            val outFile = File(
                recordingsDir,
                "${sanitizeFilename(recording.title)}_trim_${stamp}.${outFormat.extension}"
            )
            val bitrate = recording.bitrate.coerceIn(64000, 320000)
            val res = FfmpegAudioEngine.trimAudio(
                source = source,
                destination = outFile,
                targetFormat = outFormat,
                startMs = startMs,
                endMs = endMs,
                bitrate = bitrate,
                threads = performanceMode.ffmpegThreads
            )
            val peaks = FfmpegAudioEngine.extractRealWaveformPeaks(res.outputFile, 72, editCacheDir, 1)
            val entity = RecordingEntity(
                title = "${recording.title} (Trimmed)",
                filePath = res.outputFile.absolutePath,
                format = res.format.extension,
                qualityLabel = recording.qualityLabel,
                sampleRate = res.sampleRate,
                bitrate = res.bitrate,
                bitDepth = res.bitDepth,
                channels = res.channels,
                durationMs = res.durationMs,
                fileSizeBytes = res.outputFile.length(),
                createdAt = stamp,
                folderName = recording.folderName,
                waveformPeaksCsv = peaksToCsv(peaks),
                originType = RecordingOrigin.TRIMMED.name,
                sourceRecordingId = recording.id,
                processingSummary = "Trimmed clip"
            )
            val id = recordingDao.insert(entity)
            entity.copy(id = id)
        }
    }

    suspend fun splitRecording(
        recording: RecordingEntity,
        splitPointMs: Long,
        performanceMode: ProcessingPerformanceMode = ProcessingPerformanceMode.BALANCED
    ): Result<Pair<RecordingEntity, RecordingEntity>> = withContext(Dispatchers.IO) {
        runCatching {
            val source = File(recording.filePath)
            require(source.exists()) { "Source recording missing." }
            require(splitPointMs in 200L..(recording.durationMs - 200L)) {
                "Split point must leave at least 0.2s in each part."
            }
            ensureFreeSpaceForProcessing(source.length() * 2L)

            val outFormat = recording.audioFormat
            val stamp = System.currentTimeMillis()
            val bitrate = recording.bitrate.coerceIn(64000, 320000)

            val part1File = File(recordingsDir, "${sanitizeFilename(recording.title)}_pt1_${stamp}.${outFormat.extension}")
            val res1 = FfmpegAudioEngine.trimAudio(
                source, part1File, outFormat, 0L, splitPointMs, bitrate, performanceMode.ffmpegThreads
            )
            val part2File = File(recordingsDir, "${sanitizeFilename(recording.title)}_pt2_${stamp}.${outFormat.extension}")
            val res2 = FfmpegAudioEngine.trimAudio(
                source, part2File, outFormat, splitPointMs, recording.durationMs, bitrate, performanceMode.ffmpegThreads
            )
            val peaks1 = FfmpegAudioEngine.extractRealWaveformPeaks(res1.outputFile, 72, editCacheDir, 1)
            val peaks2 = FfmpegAudioEngine.extractRealWaveformPeaks(res2.outputFile, 72, editCacheDir, 1)

            val entity1 = RecordingEntity(
                title = "${recording.title} — Part 1",
                filePath = res1.outputFile.absolutePath,
                format = res1.format.extension,
                qualityLabel = recording.qualityLabel,
                sampleRate = res1.sampleRate,
                bitrate = res1.bitrate,
                bitDepth = res1.bitDepth,
                channels = res1.channels,
                durationMs = res1.durationMs,
                fileSizeBytes = res1.outputFile.length(),
                createdAt = stamp,
                folderName = recording.folderName,
                waveformPeaksCsv = peaksToCsv(peaks1),
                originType = RecordingOrigin.SPLIT.name,
                sourceRecordingId = recording.id,
                processingSummary = "Split part 1 of 2"
            )
            val entity2 = RecordingEntity(
                title = "${recording.title} — Part 2",
                filePath = res2.outputFile.absolutePath,
                format = res2.format.extension,
                qualityLabel = recording.qualityLabel,
                sampleRate = res2.sampleRate,
                bitrate = res2.bitrate,
                bitDepth = res2.bitDepth,
                channels = res2.channels,
                durationMs = res2.durationMs,
                fileSizeBytes = res2.outputFile.length(),
                createdAt = stamp + 1L,
                folderName = recording.folderName,
                waveformPeaksCsv = peaksToCsv(peaks2),
                originType = RecordingOrigin.SPLIT.name,
                sourceRecordingId = recording.id,
                processingSummary = "Split part 2 of 2"
            )
            val id1 = recordingDao.insert(entity1)
            val id2 = recordingDao.insert(entity2)
            entity1.copy(id = id1) to entity2.copy(id = id2)
        }
    }

    suspend fun mergeRecordings(
        recordings: List<RecordingEntity>,
        outputTitle: String,
        outputFormat: AudioFormat = AudioFormat.M4A,
        performanceMode: ProcessingPerformanceMode = ProcessingPerformanceMode.BALANCED
    ): Result<RecordingEntity> = withContext(Dispatchers.IO) {
        runCatching {
            require(recordings.size >= 2) { "Select at least two recordings to merge." }
            val files = recordings.map { File(it.filePath) }.filter { it.exists() }
            require(files.size >= 2) { "At least two audio files must exist on disk." }
            ensureFreeSpaceForProcessing(files.sumOf { it.length() })

            val stamp = System.currentTimeMillis()
            val dest = File(
                recordingsDir,
                "${sanitizeFilename(outputTitle)}_${stamp}.${outputFormat.extension}"
            )
            val totalDur = recordings.sumOf { it.durationMs }
            val res = FfmpegAudioEngine.mergeAudioFiles(
                sources = files,
                destination = dest,
                targetFormat = outputFormat,
                bitrate = 192000,
                threads = performanceMode.ffmpegThreads,
                totalDurationMs = totalDur
            )
            val peaks = FfmpegAudioEngine.extractRealWaveformPeaks(res.outputFile, 72, editCacheDir, 1)
            val entity = RecordingEntity(
                title = outputTitle.trim().ifBlank { "Merged Track" },
                filePath = res.outputFile.absolutePath,
                format = res.format.extension,
                qualityLabel = "HIGH",
                sampleRate = res.sampleRate,
                bitrate = res.bitrate,
                bitDepth = res.bitDepth,
                channels = res.channels,
                durationMs = res.durationMs,
                fileSizeBytes = res.outputFile.length(),
                createdAt = stamp,
                folderName = recordings.first().folderName,
                waveformPeaksCsv = peaksToCsv(peaks),
                originType = RecordingOrigin.MERGED.name,
                processingSummary = "Merged ${recordings.size} clips"
            )
            val id = recordingDao.insert(entity)
            entity.copy(id = id)
        }
    }

    suspend fun extractAudioFromVideoUri(
        uri: Uri,
        targetFormat: AudioFormat,
        performanceMode: ProcessingPerformanceMode = ProcessingPerformanceMode.BALANCED,
        onProgress: ((Float) -> Unit)? = null
    ): Result<RecordingEntity> = withContext(Dispatchers.IO) {
        val tempVideo = File(editCacheDir, "tmp_video_${System.nanoTime()}.mp4")
        runCatching {
            val resolver = context.contentResolver
            val displayName = queryDisplayName(uri) ?: "Video Audio"
            val baseTitle = displayName.substringBeforeLast('.').ifBlank { "Video Audio" }.take(60)

            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempVideo).use { out ->
                    input.copyTo(out)
                }
            } ?: throw IllegalStateException("Could not read selected video file.")
            check(tempVideo.exists() && tempVideo.length() > 128L) {
                "Selected video appears empty or unreadable."
            }
            ensureFreeSpaceForProcessing(maxOf(tempVideo.length() / 2L, 15L * 1024L * 1024L))

            val stamp = System.currentTimeMillis()
            val outFile = File(
                recordingsDir,
                "${sanitizeFilename(baseTitle)}_audio_${stamp}.${targetFormat.extension}"
            )
            val res = FfmpegAudioEngine.extractAudioFromVideo(
                videoFile = tempVideo,
                destination = outFile,
                targetFormat = targetFormat,
                bitrate = 192000,
                threads = performanceMode.ffmpegThreads,
                onProgress = onProgress
            )
            val peaks = FfmpegAudioEngine.extractRealWaveformPeaks(res.outputFile, 72, editCacheDir, 1)
            val entity = RecordingEntity(
                title = "$baseTitle (Audio)",
                filePath = res.outputFile.absolutePath,
                format = res.format.extension,
                qualityLabel = "HIGH",
                sampleRate = res.sampleRate,
                bitrate = res.bitrate,
                bitDepth = res.bitDepth,
                channels = res.channels,
                durationMs = res.durationMs,
                fileSizeBytes = res.outputFile.length(),
                createdAt = stamp,
                folderName = "Extracted",
                waveformPeaksCsv = peaksToCsv(peaks),
                originType = RecordingOrigin.EXTRACTED.name,
                processingSummary = "Extracted from video (${targetFormat.displayName})"
            )
            val id = recordingDao.insert(entity)
            entity.copy(id = id)
        }.also {
            runCatching { if (tempVideo.exists()) tempVideo.delete() }
        }
    }

    suspend fun clearTempCache(): Long = withContext(Dispatchers.IO) {
        var freed = 0L
        editCacheDir.listFiles()?.forEach { f ->
            freed += f.length()
            runCatching { f.delete() }
        }
        freed
    }

    suspend fun importAudioFromUri(uri: Uri): Result<RecordingEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val displayName = queryDisplayName(uri) ?: "Imported Audio"
            val rawExt = displayName.substringAfterLast('.', "").lowercase(Locale.US)
            val mimeType = resolver.getType(uri).orEmpty()
            val resolvedFormat = when {
                rawExt == "mp3" || mimeType.contains("mpeg") -> AudioFormat.MP3
                rawExt == "wav" || mimeType.contains("wav") -> AudioFormat.WAV
                rawExt == "aac" || mimeType.contains("aac") -> AudioFormat.AAC
                rawExt == "flac" || mimeType.contains("flac") -> AudioFormat.FLAC
                rawExt == "ogg" || mimeType.contains("vorbis") || mimeType.contains("ogg") -> AudioFormat.OGG
                rawExt == "opus" || mimeType.contains("opus") -> AudioFormat.OPUS
                else -> AudioFormat.M4A
            }
            val baseTitle = displayName.substringBeforeLast('.').ifBlank { "Imported Audio" }.take(64)
            val destFile = File(
                recordingsDir,
                "${sanitizeFilename(baseTitle)}_${System.currentTimeMillis()}.${resolvedFormat.extension}"
            )
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            } ?: throw IllegalStateException("Could not read selected audio file.")
            check(destFile.exists() && destFile.length() > 44L) {
                "Imported file appears empty or unreadable."
            }

            val probe = FfmpegAudioEngine.probeMetadata(destFile)
            var durationMs = probe?.durationMs ?: 0L
            var sampleRate = probe?.sampleRate ?: 44100
            var bitrate = probe?.bitrate ?: 128000
            val channels = probe?.channels ?: 1

            if (durationMs <= 0L) {
                val retriever = MediaMetadataRetriever()
                runCatching {
                    retriever.setDataSource(destFile.absolutePath)
                    durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: bitrate
                    sampleRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull() ?: sampleRate
                }
                runCatching { retriever.release() }
            }

            // Generate REAL waveform peaks even for compressed imported files via FFmpeg!
            val peaks = FfmpegAudioEngine.extractRealWaveformPeaks(destFile, 72, editCacheDir, 1)

            val entity = RecordingEntity(
                title = baseTitle,
                filePath = destFile.absolutePath,
                format = resolvedFormat.extension,
                qualityLabel = "STANDARD",
                sampleRate = sampleRate,
                bitrate = bitrate,
                bitDepth = 16,
                channels = channels,
                durationMs = durationMs.coerceAtLeast(100L),
                fileSizeBytes = destFile.length(),
                createdAt = System.currentTimeMillis(),
                folderName = "Imported",
                waveformPeaksCsv = peaksToCsv(peaks),
                originType = RecordingOrigin.IMPORTED.name,
                processingSummary = "Imported ${resolvedFormat.displayName}"
            )
            val id = recordingDao.insert(entity)
            entity.copy(id = id)
        }
    }

    fun loadLicenseNotices(): String {
        return runCatching {
            context.assets.open("licenses.txt").bufferedReader().use { it.readText() }
        }.getOrElse {
            "Studio Record bundles FFmpegKit Audio (LGPL-3.0) and RNNoise KMP (BSD-3-Clause) for offline audio processing."
        }
    }

    fun availableStorageBytes(location: StorageLocation = StorageLocation.INTERNAL_APP): Long {
        return runCatching {
            val dir = when (location) {
                StorageLocation.EXTERNAL_APP -> context.getExternalFilesDir(Environment.DIRECTORY_RECORDINGS) ?: context.filesDir
                StorageLocation.INTERNAL_APP -> context.filesDir
            }
            dir.usableSpace
        }.getOrDefault(0L)
    }

    private fun ensureFreeSpaceForProcessing(estimatedNeededBytes: Long) {
        val required = maxOf(estimatedNeededBytes + 8L * 1024L * 1024L, 12L * 1024L * 1024L)
        val free = runCatching { recordingsDir.usableSpace }.getOrDefault(Long.MAX_VALUE)
        if (free < required) {
            throw IllegalStateException("Not enough free storage space to process this recording safely.")
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }

    private fun peaksToCsv(peaks: List<Float>): String {
        return peaks.joinToString(",") { String.format(Locale.US, "%.3f", it) }
    }

    private fun sanitizeFilename(name: String): String {
        return name.trim()
            .replace(Regex("[^A-Za-z0-9_\\- ]"), "")
            .replace(Regex("\\s+"), "_")
            .ifBlank { "studio_recording" }
            .take(56)
    }
}
