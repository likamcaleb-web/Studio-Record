package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat as AndroidAudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Process
import com.example.data.local.RecordingEntity
import com.example.data.model.AudioDiagnosticsSnapshot
import com.example.data.model.AudioFormat
import com.example.data.model.RecordingConfig
import com.example.data.model.RecordingOrigin
import com.example.data.model.RecordingSessionState
import com.example.data.model.RecordingStatus
import com.example.data.model.StorageLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.log10
import kotlin.math.max

class AudioRecorderEngine(
    private val context: Context,
    private val onRecordingSaved: suspend (RecordingEntity) -> Long
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _sessionState = MutableStateFlow(RecordingSessionState())
    val sessionState: StateFlow<RecordingSessionState> = _sessionState.asStateFlow()

    private val _diagnosticsState = MutableStateFlow(
        AudioDiagnosticsSnapshot(
            ffmpegAvailable = FfmpegAudioEngine.isAvailable(),
            rnnoiseInitStatus = if (runCatching { Class.forName("cn.enaium.rnnoise.Rnnoise") }.isSuccess) {
                "Library loaded (untested)"
            } else "Unavailable"
        )
    )
    val diagnosticsState: StateFlow<AudioDiagnosticsSnapshot> = _diagnosticsState.asStateFlow()

    private val isRecordingFlag = AtomicBoolean(false)
    private val isPausedFlag = AtomicBoolean(false)
    private val discardFlag = AtomicBoolean(false)

    private var recordJob: Job? = null
    private var activeConfig: RecordingConfig? = null
    private var activeOutputFile: File? = null
    private var activeTitle: String = ""

    private var livePeaksHistory = ArrayDeque<Float>(64)
    private var allRecordedPeaks = mutableListOf<Float>()

    private var peakHold = 0f

    private fun resolveRecordingsDir(location: StorageLocation): File {
        return when (location) {
            StorageLocation.EXTERNAL_APP -> {
                val ext = context.getExternalFilesDir(android.os.Environment.DIRECTORY_RECORDINGS)
                if (ext != null && (ext.exists() || ext.mkdirs())) ext
                else File(context.filesDir, "recordings").apply { mkdirs() }
            }
            StorageLocation.INTERNAL_APP -> {
                File(context.filesDir, "recordings").apply { mkdirs() }
            }
        }
    }

    private fun supportsUnprocessedSource(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                am?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)
                    .equals("true", ignoreCase = true)
            }.getOrDefault(false)
        } else false
    }

    private fun selectOptimalAudioSource(config: RecordingConfig): Pair<Int, String> {
        val hasUnprocessed = supportsUnprocessedSource()
        return when {
            config.unprocessedMode -> {
                if (hasUnprocessed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED"
                } else {
                    MediaRecorder.AudioSource.MIC to "MIC"
                }
            }
            // Avoid VOICE_COMMUNICATION because hidden VoIP DSP (AEC/NS/AGC) conflicts with RNNoise
            // and adds metallic pumping and background artifacts on mid-range phones like Nokia G21.
            config.liveRnnoiseEnabled -> {
                if (hasUnprocessed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED"
                } else {
                    MediaRecorder.AudioSource.MIC to "MIC"
                }
            }
            hasUnprocessed && !config.noiseReduction && !config.agc && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N -> {
                MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED"
            }
            else -> MediaRecorder.AudioSource.MIC to "MIC"
        }
    }

    @SuppressLint("MissingPermission")
    fun start(config: RecordingConfig, micLabel: String): Boolean {
        if (isRecordingFlag.get()) return false

        val outDir = resolveRecordingsDir(config.storageLocation)
        val freeBytes = runCatching { outDir.usableSpace }.getOrDefault(Long.MAX_VALUE)
        if (freeBytes < MIN_START_FREE_BYTES) {
            failRecording("Not enough storage space to start recording (at least 15 MB free required).")
            return false
        }

        val effectiveFormat = config.format
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val titleTimestamp = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())
        val prefix = config.namingPrefix.ifBlank { "Take" }
        activeTitle = when {
            !config.customSessionTitle.isNullOrBlank() -> config.customSessionTitle.trim().take(80)
            config.autoNamingEnabled -> "$prefix $titleTimestamp"
            else -> "Recording $titleTimestamp"
        }
        val baseSlug = activeTitle.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "recording" }
            .take(32)
        val fileName = "${baseSlug}_${timestamp}.${effectiveFormat.extension}"
        val outFile = File(outDir, fileName)
        activeOutputFile = outFile
        activeConfig = config.copy(format = effectiveFormat)

        livePeaksHistory.clear()
        allRecordedPeaks.clear()
        peakHold = 0f
        isPausedFlag.set(false)
        discardFlag.set(false)
        isRecordingFlag.set(true)

        _sessionState.update {
            it.copy(
                status = RecordingStatus.RECORDING,
                elapsedMs = 0L,
                currentLevel = 0f,
                peakLevel = 0f,
                dbLevel = -60f,
                waveformHistory = emptyList(),
                activeFormat = effectiveFormat,
                activeQuality = config.qualityPreset,
                activeSampleRate = config.sampleRate,
                activeBitrate = if (effectiveFormat == AudioFormat.WAV) {
                    config.sampleRate * (if (config.stereo) 2 else 1) * config.bitDepth
                } else config.bitrate,
                activeBitDepth = config.bitDepth,
                activeStereo = config.stereo,
                activeMicLabel = micLabel,
                noiseReductionActive = false,
                liveRnnoiseActive = false,
                liveSpeechProb = 0f,
                liveCpuOverloadDetected = false,
                agcActive = false,
                peakDbFs = -96f,
                clippingCount = 0,
                noiseFloorDbFs = -96f,
                bufferUnderrunCount = 0,
                avgProcessLatencyMs = 0f,
                liveFallbackReason = null,
                estimatedBytes = 0L,
                statusDetail = when {
                    config.unprocessedMode -> "Unprocessed raw capture"
                    effectiveFormat.recordsViaIntermediateWav -> "Capturing PCM master for ${effectiveFormat.displayName}"
                    else -> null
                },
                warningMessage = null,
                errorMessage = null,
                lastSavedTitle = null,
                lastSavedId = null
            )
        }

        recordJob = scope.launch {
            runRecordingLoop(config.copy(format = effectiveFormat), outFile)
        }
        return true
    }

    fun pause() {
        if (!isRecordingFlag.get() || isPausedFlag.get()) return
        isPausedFlag.set(true)
        _sessionState.update {
            it.copy(
                status = RecordingStatus.PAUSED,
                currentLevel = 0f,
                dbLevel = -60f
            )
        }
    }

    fun resume() {
        if (!isRecordingFlag.get() || !isPausedFlag.get()) return
        isPausedFlag.set(false)
        _sessionState.update {
            it.copy(status = RecordingStatus.RECORDING)
        }
    }

    fun stop(discard: Boolean = false) {
        if (!isRecordingFlag.get()) return
        discardFlag.set(discard)
        isRecordingFlag.set(false)
        isPausedFlag.set(false)
        _sessionState.update {
            it.copy(
                status = if (discard) RecordingStatus.IDLE else RecordingStatus.SAVING,
                currentLevel = 0f,
                dbLevel = -60f
            )
        }
    }

    fun pauseForInterruption(reason: String) {
        if (!isRecordingFlag.get() || isPausedFlag.get()) return
        isPausedFlag.set(true)
        _sessionState.update {
            it.copy(
                status = RecordingStatus.PAUSED,
                currentLevel = 0f,
                dbLevel = -60f,
                warningMessage = reason
            )
        }
    }

    fun clearSavedNotification() {
        _sessionState.update { it.copy(lastSavedTitle = null, lastSavedId = null) }
    }

    fun clearWarning() {
        _sessionState.update { it.copy(warningMessage = null) }
    }

    fun clearError() {
        _sessionState.update {
            it.copy(
                status = if (it.status == RecordingStatus.ERROR) RecordingStatus.IDLE else it.status,
                errorMessage = null
            )
        }
    }

    fun updateDiagnosticsFromTest(snapshot: AudioDiagnosticsSnapshot) {
        _diagnosticsState.value = snapshot
    }

    @SuppressLint("MissingPermission")
    private suspend fun runRecordingLoop(config: RecordingConfig, outFile: File) {
        // Elevate audio thread priority to avoid scheduling jitter & underruns on mid-range CPUs.
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }

        val channelConfig = if (config.stereo) {
            AndroidAudioFormat.CHANNEL_IN_STEREO
        } else {
            AndroidAudioFormat.CHANNEL_IN_MONO
        }

        // MediaCodec AAC expects 16-bit PCM; WAV preserves requested bit depth.
        val resolvedBitDepth = if (config.format == AudioFormat.WAV) config.bitDepth else 16

        val audioEncoding = when (resolvedBitDepth) {
            8 -> AndroidAudioFormat.ENCODING_PCM_8BIT
            24 -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AndroidAudioFormat.ENCODING_PCM_24BIT_PACKED
            } else AndroidAudioFormat.ENCODING_PCM_16BIT
            else -> AndroidAudioFormat.ENCODING_PCM_16BIT
        }
        val actualBitDepth = when (audioEncoding) {
            AndroidAudioFormat.ENCODING_PCM_8BIT -> 8
            AndroidAudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
            else -> 16
        }

        val minBuffer = AudioRecord.getMinBufferSize(config.sampleRate, channelConfig, audioEncoding)
        if (minBuffer <= 0) {
            failRecording("Requested audio settings are not supported by this device.")
            return
        }
        val bytesPerSampleInit = actualBitDepth / 8
        val initFrameSize = (if (config.stereo) 2 else 1) * bytesPerSampleInit
        // Use generous 4x min buffer (aligned to frame size) for rock-solid background capture on Nokia G21.
        val rawBufSize = max(minBuffer * 4, 16384)
        val bufferSize = (rawBufSize / initFrameSize) * initFrameSize

        var audioRecord: AudioRecord? = null
        var noiseSuppressor: NoiseSuppressor? = null
        var agc: AutomaticGainControl? = null
        var aec: AcousticEchoCanceler? = null

        val useIntermediateWav = config.format.recordsViaIntermediateWav
        val captureTargetFile = if (useIntermediateWav) {
            File(outFile.parentFile, "${outFile.nameWithoutExtension}_capture.wav")
        } else outFile

        var wavStream: FileOutputStream? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var adtsStream: FileOutputStream? = null
        var liveRnnoise: LiveRnnoiseProcessor? = null
        var muxerTrack = -1
        var muxerStarted = false

        var totalBytesWritten = 0L
        var totalFramesCaptured = 0L
        var totalFramesEncoded = 0L
        var totalClips = 0
        var sessionMaxPeakDb = -96f
        var droppedEncoderChunks = 0
        var bufferOverrunCount = 0
        var lastReadEndNs = 0L
        val noiseFloorWindow = ArrayList<Float>(128)
        val bufferInfo = MediaCodec.BufferInfo()
        var cpuWarningEmitted = false
        var liveFallbackReason: String? = null
        var rnnoiseInitLabel = "Not active"

        try {
            val (preferredSource, preferredSourceName) = selectOptimalAudioSource(config)
            var activeSourceName = preferredSourceName

            audioRecord = try {
                AudioRecord(preferredSource, config.sampleRate, channelConfig, audioEncoding, bufferSize)
            } catch (_: Exception) {
                activeSourceName = "MIC"
                AudioRecord(MediaRecorder.AudioSource.MIC, config.sampleRate, channelConfig, audioEncoding, bufferSize)
            }

            if (audioRecord.state != AudioRecord.STATE_INITIALIZED && preferredSource != MediaRecorder.AudioSource.MIC) {
                audioRecord.release()
                activeSourceName = "MIC"
                audioRecord = AudioRecord(MediaRecorder.AudioSource.MIC, config.sampleRate, channelConfig, audioEncoding, bufferSize)
            }

            if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                audioRecord.release()
                activeSourceName = "MIC (Mono 16-bit fallback)"
                val fallbackMin = AudioRecord.getMinBufferSize(
                    config.sampleRate,
                    AndroidAudioFormat.CHANNEL_IN_MONO,
                    AndroidAudioFormat.ENCODING_PCM_16BIT
                )
                audioRecord = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    config.sampleRate,
                    AndroidAudioFormat.CHANNEL_IN_MONO,
                    AndroidAudioFormat.ENCODING_PCM_16BIT,
                    max(fallbackMin * 4, 16384)
                )
            }

            if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                failRecording("Could not initialize microphone hardware.")
                return
            }

            DeviceAudioCapabilities.findAudioDeviceById(context, config.micDeviceId)?.let { dev ->
                runCatching { audioRecord.preferredDevice = dev }
            }

            // Explicitly disable AcousticEchoCanceler if attached by OEM firmware so it cannot distort recordings.
            var aecDisabledNote = false
            if (AcousticEchoCanceler.isAvailable()) {
                runCatching {
                    aec = AcousticEchoCanceler.create(audioRecord.audioSessionId)?.apply {
                        enabled = false
                        aecDisabledNote = !enabled
                    }
                }
            }

            // Avoid double-denoising: hardware NS runs ONLY when explicitly requested AND neither live RNNoise nor unprocessed mode is active.
            var nsActive = false
            if (!config.unprocessedMode && !config.liveRnnoiseEnabled && config.noiseReduction && NoiseSuppressor.isAvailable()) {
                runCatching {
                    noiseSuppressor = NoiseSuppressor.create(audioRecord.audioSessionId)?.apply {
                        enabled = true
                        nsActive = enabled
                    }
                }
            }

            // Avoid AGC pumping in unprocessed mode or when user didn't request it.
            var agcActive = false
            if (!config.unprocessedMode && config.agc && AutomaticGainControl.isAvailable()) {
                runCatching {
                    agc = AutomaticGainControl.create(audioRecord.audioSessionId)?.apply {
                        enabled = true
                        agcActive = enabled
                    }
                }
            }

            val actualChannels = audioRecord.channelCount.coerceIn(1, 2)
            val actualSampleRate = audioRecord.sampleRate
            val actualFrameSize = actualChannels * (actualBitDepth / 8).coerceAtLeast(1)

            var liveRnnoiseActive = false
            if (!config.unprocessedMode && config.liveRnnoiseEnabled && actualBitDepth == 16) {
                val initAttempt = runCatching {
                    LiveRnnoiseProcessor(
                        sampleRate = actualSampleRate,
                        channels = actualChannels,
                        strength = config.rnnoiseStrength
                    )
                }
                liveRnnoise = initAttempt.getOrNull()
                if (liveRnnoise != null) {
                    liveRnnoiseActive = true
                    rnnoiseInitLabel = "Initialized (48 kHz / 480 frames)"
                } else {
                    liveFallbackReason = "RNNoise failed to initialize: ${initAttempt.exceptionOrNull()?.localizedMessage ?: "unknown error"}"
                    rnnoiseInitLabel = "Init failed"
                }
            } else if (config.liveRnnoiseEnabled && actualBitDepth != 16) {
                liveFallbackReason = "Live RNNoise requires 16-bit PCM (currently ${actualBitDepth}-bit)"
                rnnoiseInitLabel = "Bypassed (${actualBitDepth}-bit WAV)"
            }

            val activeEffectsDesc = buildList {
                if (config.unprocessedMode) add("Unprocessed")
                if (liveRnnoiseActive) add("Live RNNoise + 75 Hz HPF + Soft Limiter")
                if (nsActive) add("Hardware NS")
                if (agcActive) add("Hardware AGC")
                if (aecDisabledNote) add("AEC Off")
            }.ifEmpty { listOf("None (clean capture)") }.joinToString(" · ")

            _sessionState.update {
                it.copy(
                    noiseReductionActive = nsActive,
                    agcActive = agcActive,
                    liveRnnoiseActive = liveRnnoiseActive,
                    activeSampleRate = actualSampleRate,
                    activeBitDepth = actualBitDepth,
                    activeStereo = actualChannels > 1,
                    activeAudioSource = activeSourceName,
                    liveFallbackReason = liveFallbackReason,
                    statusDetail = when {
                        config.unprocessedMode -> "Unprocessed ($activeSourceName)"
                        liveRnnoiseActive && useIntermediateWav -> "AI NR live · ${config.format.displayName} master"
                        liveRnnoiseActive -> "AI Noise Reduction active"
                        useIntermediateWav -> "Capturing master for ${config.format.displayName}"
                        else -> null
                    }
                )
            }

            when {
                config.format == AudioFormat.WAV || useIntermediateWav -> {
                    wavStream = FileOutputStream(captureTargetFile)
                    wavStream.write(WavUtils.createWavHeader(0L, actualSampleRate, actualChannels, actualBitDepth))
                }
                config.format == AudioFormat.M4A || config.format == AudioFormat.AAC -> {
                    val mediaFormat = MediaFormat.createAudioFormat(
                        MediaFormat.MIMETYPE_AUDIO_AAC,
                        actualSampleRate,
                        actualChannels
                    ).apply {
                        setInteger(
                            MediaFormat.KEY_AAC_PROFILE,
                            MediaCodecInfo.CodecProfileLevel.AACObjectLC
                        )
                        setInteger(MediaFormat.KEY_BIT_RATE, config.bitrate.coerceIn(32000, 320000))
                        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, bufferSize)
                    }
                    encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                    encoder.configure(mediaFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    encoder.start()
                    if (config.format == AudioFormat.M4A) {
                        muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    } else {
                        adtsStream = FileOutputStream(outFile)
                    }
                }
            }

            audioRecord.startRecording()

            // Align read buffer strictly to actualFrameSize so 24-bit WAV never gets corrupted by misaligned reads!
            val targetReadFrames = 1024
            val readBuffer = ByteArray(targetReadFrames * actualFrameSize)
            val expectedChunkMs = (targetReadFrames * 1000.0) / actualSampleRate.coerceAtLeast(1)
            val overrunThresholdMs = max(expectedChunkMs * 2.5, 80.0)
            var lastUiEmitNs = 0L
            var lastStorageCheckNs = 0L
            var stoppedForLowStorage = false
            var readErrorCount = 0
            lastReadEndNs = System.nanoTime()

            while (isRecordingFlag.get()) {
                val read = audioRecord.read(readBuffer, 0, readBuffer.size)
                val afterReadNs = System.nanoTime()
                if (read < 0) {
                    readErrorCount++
                    if (read == AudioRecord.ERROR_DEAD_OBJECT || read == AudioRecord.ERROR_INVALID_OPERATION) {
                        _sessionState.update {
                            it.copy(warningMessage = "Microphone stream interrupted by system.")
                        }
                        break
                    }
                    Thread.sleep(15L)
                    continue
                }
                if (read == 0) {
                    if (isPausedFlag.get()) Thread.sleep(30L)
                    continue
                }
                if (isPausedFlag.get()) {
                    lastReadEndNs = afterReadNs
                    continue
                }
                val readDeltaMs = (afterReadNs - lastReadEndNs) / 1_000_000.0
                if (lastReadEndNs > 0L && readDeltaMs > overrunThresholdMs) {
                    bufferOverrunCount++
                }
                lastReadEndNs = afterReadNs

                // Truncate any partial frame returned by buggy HALs to keep sample framing exact.
                val alignedRead = (read / actualFrameSize) * actualFrameSize
                if (alignedRead <= 0) continue

                val activeProcessor = liveRnnoise
                val processedBytes: ByteArray
                val processedLen: Int
                if (activeProcessor != null && !cpuWarningEmitted) {
                    val out = runCatching { activeProcessor.processChunk(readBuffer, alignedRead) }.getOrElse { err ->
                        cpuWarningEmitted = true
                        liveFallbackReason = "Live NR error: ${err.localizedMessage ?: "fallback to raw capture"}"
                        _sessionState.update {
                            it.copy(
                                liveRnnoiseActive = false,
                                liveFallbackReason = liveFallbackReason,
                                warningMessage = "Live AI NR stopped due to an error. Recording continues cleanly; use Enhance Audio afterward."
                            )
                        }
                        null
                    }
                    if (out != null && !cpuWarningEmitted) {
                        processedBytes = out
                        processedLen = out.size
                        if (activeProcessor.cpuOverloadDetected) {
                            cpuWarningEmitted = true
                            liveFallbackReason = activeProcessor.fallbackReason
                                ?: "CPU busy — switched to unprocessed capture"
                            _sessionState.update {
                                it.copy(
                                    liveCpuOverloadDetected = true,
                                    liveRnnoiseActive = false,
                                    liveFallbackReason = liveFallbackReason,
                                    warningMessage = "Device CPU busy — switched off live AI NR to prevent glitches. Use Enhance Audio after recording."
                                )
                            }
                        }
                    } else if (cpuWarningEmitted) {
                        // Emit raw audio after fallback.
                        processedBytes = readBuffer
                        processedLen = alignedRead
                    } else {
                        processedBytes = readBuffer
                        processedLen = alignedRead
                    }
                } else {
                    processedBytes = readBuffer
                    processedLen = alignedRead
                }

                if (processedLen <= 0) continue

                val framesThisWrite = processedLen / actualFrameSize
                totalFramesCaptured += framesThisWrite.toLong()
                val elapsedExactMs = (totalFramesCaptured * 1000L) / actualSampleRate.coerceAtLeast(1)

                val (rms, peak) = WavUtils.calculateRmsAndPeak(processedBytes, processedLen, actualBitDepth)
                val visualAmp = max(rms * 2.4f, peak * 0.9f).coerceIn(0.03f, 1f)
                val db = RnnoiseDsp.linearToDbFs(rms).coerceIn(-60f, 0f)
                val chunkPeakDb = RnnoiseDsp.linearToDbFs(peak)
                if (chunkPeakDb > sessionMaxPeakDb) sessionMaxPeakDb = chunkPeakDb
                if (peak >= RnnoiseDsp.CLIP_CEILING) totalClips++

                noiseFloorWindow.add(RnnoiseDsp.linearToDbFs(rms))
                if (noiseFloorWindow.size > 120) noiseFloorWindow.removeAt(0)

                peakHold = max(peak, peakHold * 0.94f)

                when {
                    config.format == AudioFormat.WAV || useIntermediateWav -> {
                        wavStream?.write(processedBytes, 0, processedLen)
                        totalBytesWritten += processedLen.toLong()
                    }
                    config.format == AudioFormat.M4A || config.format == AudioFormat.AAC -> {
                        val enc = encoder!!
                        var offset = 0
                        var retries = 0
                        while (offset < processedLen) {
                            val inIdx = enc.dequeueInputBuffer(20_000L)
                            if (inIdx >= 0) {
                                retries = 0
                                val inBuf = enc.getInputBuffer(inIdx)!!
                                inBuf.clear()
                                val copyLen = minOf(inBuf.capacity(), processedLen - offset)
                                val alignedCopy = (copyLen / actualFrameSize) * actualFrameSize
                                if (alignedCopy <= 0) break
                                inBuf.put(processedBytes, offset, alignedCopy)
                                val ptsUs = (totalFramesEncoded * 1_000_000L) / actualSampleRate
                                enc.queueInputBuffer(inIdx, 0, alignedCopy, ptsUs, 0)
                                offset += alignedCopy
                                totalFramesEncoded += alignedCopy / actualFrameSize
                            } else {
                                // Drain output before retrying so encoder buffers clear without dropping audio.
                                totalBytesWritten += drainEncoderOutputs(
                                    enc, bufferInfo, muxer, muxerTrack, muxerStarted, adtsStream, actualSampleRate, actualChannels
                                ) { startedTrack ->
                                    muxerTrack = startedTrack
                                    muxerStarted = true
                                }
                                retries++
                                if (retries >= 4) {
                                    droppedEncoderChunks++
                                    break
                                }
                            }
                        }
                        totalBytesWritten += drainEncoderOutputs(
                            enc, bufferInfo, muxer, muxerTrack, muxerStarted, adtsStream, actualSampleRate, actualChannels
                        ) { startedTrack ->
                            muxerTrack = startedTrack
                            muxerStarted = true
                        }
                    }
                }

                val nowNs = System.nanoTime()
                if (nowNs - lastUiEmitNs >= 45_000_000L) {
                    lastUiEmitNs = nowNs
                    livePeaksHistory.addLast(visualAmp)
                    if (livePeaksHistory.size > 56) livePeaksHistory.removeFirst()
                    allRecordedPeaks.add(visualAmp)

                    val estBytes = if (config.format == AudioFormat.WAV || useIntermediateWav) {
                        totalBytesWritten + 44L
                    } else totalBytesWritten

                    val estNoiseFloor = if (noiseFloorWindow.isNotEmpty()) {
                        val sorted = noiseFloorWindow.sorted()
                        sorted[((sorted.size - 1) * 0.15f).toInt().coerceIn(0, sorted.lastIndex)]
                    } else -96f

                    val avgLat = activeProcessor?.avgFrameLatencyMs ?: 0f
                    val maxLat = activeProcessor?.maxFrameLatencyMs ?: 0f

                    _sessionState.update {
                        it.copy(
                            elapsedMs = elapsedExactMs,
                            currentLevel = rms.coerceIn(0f, 1f),
                            peakLevel = peakHold.coerceIn(0f, 1f),
                            dbLevel = db,
                            peakDbFs = sessionMaxPeakDb,
                            clippingCount = totalClips,
                            noiseFloorDbFs = estNoiseFloor,
                            bufferUnderrunCount = bufferOverrunCount,
                            avgProcessLatencyMs = avgLat,
                            waveformHistory = livePeaksHistory.toList(),
                            liveSpeechProb = activeProcessor?.takeIf { !cpuWarningEmitted }?.lastSpeechProb ?: 0f,
                            estimatedBytes = estBytes
                        )
                    }

                    _diagnosticsState.value = AudioDiagnosticsSnapshot(
                        hasSessionData = true,
                        lastUpdatedMs = System.currentTimeMillis(),
                        micInputRmsDbFs = RnnoiseDsp.linearToDbFs(rms),
                        peakDbFs = sessionMaxPeakDb,
                        clippingCount = totalClips,
                        estimatedNoiseFloorDbFs = estNoiseFloor,
                        actualSampleRate = actualSampleRate,
                        activeFormat = config.format.displayName,
                        activeAudioSource = activeSourceName,
                        activeEffects = activeEffectsDesc,
                        rnnoiseInitStatus = rnnoiseInitLabel,
                        rnnoiseProcessingStatus = when {
                            cpuWarningEmitted -> "Fallback to raw"
                            activeProcessor != null -> "Active (${(config.rnnoiseStrength * 100).toInt()}%)"
                            else -> "Inactive"
                        },
                        ffmpegAvailable = FfmpegAudioEngine.isAvailable(),
                        avgProcessLatencyMs = avgLat,
                        maxProcessLatencyMs = maxLat,
                        bufferUnderrunCount = bufferOverrunCount,
                        droppedEncoderChunks = droppedEncoderChunks + readErrorCount,
                        liveFallbackStatus = liveFallbackReason ?: "None"
                    )
                }

                if (nowNs - lastStorageCheckNs >= 2_000_000_000L) {
                    lastStorageCheckNs = nowNs
                    val remaining = runCatching { outFile.parentFile?.usableSpace ?: Long.MAX_VALUE }
                        .getOrDefault(Long.MAX_VALUE)
                    if (remaining < LOW_STORAGE_STOP_BYTES) {
                        stoppedForLowStorage = true
                        isRecordingFlag.set(false)
                    }
                }
            }

            // Flush any buffered samples from LiveRnnoiseProcessor before stopping output stream.
            val flushedBytes = if (liveRnnoise != null && !cpuWarningEmitted && !discardFlag.get()) {
                runCatching { liveRnnoise!!.flush() }.getOrNull()
            } else null
            if (flushedBytes != null && flushedBytes.isNotEmpty()) {
                if (config.format == AudioFormat.WAV || useIntermediateWav) {
                    wavStream?.write(flushedBytes)
                    totalBytesWritten += flushedBytes.size.toLong()
                    totalFramesCaptured += (flushedBytes.size / actualFrameSize).toLong()
                } else if (encoder != null) {
                    val inIdx = encoder!!.dequeueInputBuffer(20_000L)
                    if (inIdx >= 0) {
                        val inBuf = encoder!!.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        val copyLen = minOf(inBuf.capacity(), flushedBytes.size)
                        inBuf.put(flushedBytes, 0, copyLen)
                        val ptsUs = (totalFramesEncoded * 1_000_000L) / actualSampleRate
                        encoder!!.queueInputBuffer(inIdx, 0, copyLen, ptsUs, 0)
                        totalFramesEncoded += (copyLen / actualFrameSize).toLong()
                    }
                }
            }

            // Finalize recording stream
            runCatching { audioRecord.stop() }

            if (config.format == AudioFormat.WAV || useIntermediateWav) {
                runCatching { wavStream?.flush(); wavStream?.close() }
                wavStream = null
                WavUtils.updateWavHeader(captureTargetFile, actualSampleRate, actualChannels, actualBitDepth)
            } else if (encoder != null) {
                val enc = encoder!!
                val eosIdx = enc.dequeueInputBuffer(20_000L)
                if (eosIdx >= 0) {
                    enc.queueInputBuffer(
                        eosIdx, 0, 0,
                        (totalFramesEncoded * 1_000_000L) / actualSampleRate,
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM
                    )
                }
                var eosReached = false
                var attempts = 0
                while (!eosReached && attempts < 100) {
                    attempts++
                    val outIdx = enc.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (muxer != null && !muxerStarted) {
                                muxerTrack = muxer.addTrack(enc.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = enc.getOutputBuffer(outIdx)
                            val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (outBuf != null && bufferInfo.size > 0 && !isConfig) {
                                if (muxer != null && muxerStarted) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    muxer.writeSampleData(muxerTrack, outBuf, bufferInfo)
                                } else if (adtsStream != null) {
                                    val pkt = ByteArray(bufferInfo.size)
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    outBuf.get(pkt)
                                    adtsStream.write(
                                        AudioConverter.writeAdtsHeader(pkt.size + 7, actualSampleRate, actualChannels)
                                    )
                                    adtsStream.write(pkt)
                                }
                            }
                            enc.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                eosReached = true
                            }
                        }
                    }
                }
                runCatching { adtsStream?.flush(); adtsStream?.close() }
                adtsStream = null
                runCatching {
                    if (muxerStarted) muxer?.stop()
                    muxer?.release()
                }
                muxer = null
                runCatching { enc.stop(); enc.release() }
                encoder = null
            }

            if (discardFlag.get()) {
                runCatching { if (outFile.exists()) outFile.delete() }
                runCatching { if (captureTargetFile != outFile && captureTargetFile.exists()) captureTargetFile.delete() }
                _sessionState.update {
                    RecordingSessionState(
                        activeFormat = it.activeFormat,
                        activeQuality = it.activeQuality,
                        activeSampleRate = it.activeSampleRate,
                        activeBitrate = it.activeBitrate,
                        activeBitDepth = it.activeBitDepth,
                        activeStereo = it.activeStereo,
                        activeMicLabel = it.activeMicLabel
                    )
                }
                return
            }

            val exactDurationMs = (totalFramesCaptured * 1000L) / actualSampleRate.coerceAtLeast(1)

            // Encode intermediate WAV -> target format via FFmpegKit (MP3, FLAC, OGG, Opus).
            var finalFile = outFile
            var finalFormat = config.format
            var encodeFallbackWarning: String? = null
            if (useIntermediateWav && captureTargetFile.exists() && captureTargetFile.length() > 44L) {
                _sessionState.update {
                    it.copy(
                        status = RecordingStatus.SAVING,
                        statusDetail = "Encoding ${config.format.displayName} via FFmpeg…"
                    )
                }
                val wavDuration = WavUtils.readWavHeader(captureTargetFile)?.durationMs ?: exactDurationMs
                val encodeResult = runCatching {
                    FfmpegAudioEngine.convertAudio(
                        source = captureTargetFile,
                        destination = outFile,
                        targetFormat = config.format,
                        bitrate = config.bitrate,
                        sampleRate = actualSampleRate,
                        channels = actualChannels,
                        bitDepth = actualBitDepth,
                        threads = config.performanceMode.ffmpegThreads,
                        durationMs = wavDuration
                    )
                }
                if (encodeResult.isSuccess && outFile.exists() && outFile.length() > 44L) {
                    runCatching { captureTargetFile.delete() }
                } else {
                    val fallbackWav = File(outFile.parentFile, "${outFile.nameWithoutExtension}.wav")
                    val renamed = captureTargetFile.renameTo(fallbackWav)
                    finalFile = if (renamed) fallbackWav else captureTargetFile
                    finalFormat = AudioFormat.WAV
                    encodeFallbackWarning = "${config.format.displayName} encoding failed; saved safely as lossless WAV."
                }
            }

            if (finalFile.exists() && finalFile.length() > 44L) {
                val finalDuration = if (finalFormat == AudioFormat.WAV) {
                    WavUtils.readWavHeader(finalFile)?.durationMs ?: exactDurationMs
                } else exactDurationMs

                val downsampled = WavUtils.downsamplePeaks(allRecordedPeaks, 72)
                val peaksCsv = downsampled.joinToString(",") {
                    String.format(Locale.US, "%.3f", it)
                }

                val summaryParts = mutableListOf<String>()
                if (config.unprocessedMode) {
                    summaryParts.add("Unprocessed")
                } else if (liveRnnoise != null && !cpuWarningEmitted) {
                    summaryParts.add("Live AI NR ${(config.rnnoiseStrength * 100).toInt()}%")
                }
                if (useIntermediateWav && finalFormat == config.format) {
                    summaryParts.add("FFmpeg encoded")
                }

                val entity = RecordingEntity(
                    title = activeTitle,
                    filePath = finalFile.absolutePath,
                    format = finalFormat.extension,
                    qualityLabel = config.qualityPreset.name,
                    sampleRate = actualSampleRate,
                    bitrate = if (finalFormat == AudioFormat.WAV) {
                        actualSampleRate * actualChannels * actualBitDepth
                    } else config.bitrate,
                    bitDepth = actualBitDepth,
                    channels = actualChannels,
                    durationMs = finalDuration.coerceAtLeast(100L),
                    fileSizeBytes = finalFile.length(),
                    createdAt = System.currentTimeMillis(),
                    folderName = "General",
                    waveformPeaksCsv = peaksCsv,
                    originType = RecordingOrigin.ORIGINAL.name,
                    processingSummary = summaryParts.joinToString(" · ")
                )

                val savedId = onRecordingSaved(entity)

                val warning = listOfNotNull(
                    encodeFallbackWarning,
                    if (stoppedForLowStorage) "Storage running low — recording stopped and saved safely." else null,
                    if (cpuWarningEmitted) "Live AI NR paused due to high CPU load — tap Enhance Audio to denoise safely." else null,
                    if (totalClips > 0) "Clipping detected ($totalClips chunk${if (totalClips == 1) "" else "s"}) — hold phone slightly farther away." else null
                ).joinToString(" ").ifBlank { null }

                _sessionState.update {
                    it.copy(
                        status = RecordingStatus.IDLE,
                        elapsedMs = 0L,
                        currentLevel = 0f,
                        peakLevel = 0f,
                        dbLevel = -60f,
                        waveformHistory = emptyList(),
                        estimatedBytes = 0L,
                        liveRnnoiseActive = false,
                        liveSpeechProb = 0f,
                        statusDetail = null,
                        warningMessage = warning,
                        lastSavedTitle = entity.title,
                        lastSavedId = savedId
                    )
                }
            } else {
                runCatching { outFile.delete() }
                runCatching { if (captureTargetFile != outFile) captureTargetFile.delete() }
                failRecording("Recording was too short or empty to save.")
            }
        } catch (t: Throwable) {
            runCatching { if (captureTargetFile != outFile && captureTargetFile.exists()) captureTargetFile.delete() }
            runCatching { outFile.delete() }
            failRecording(t.localizedMessage ?: "Recording interrupted unexpectedly.")
        } finally {
            isRecordingFlag.set(false)
            isPausedFlag.set(false)
            runCatching { liveRnnoise?.close() }
            runCatching { wavStream?.close() }
            runCatching { adtsStream?.close() }
            runCatching {
                if (muxerStarted) muxer?.stop()
                muxer?.release()
            }
            runCatching { encoder?.stop(); encoder?.release() }
            runCatching { noiseSuppressor?.release() }
            runCatching { agc?.release() }
            runCatching { aec?.release() }
            runCatching { audioRecord?.release() }
        }
    }

    private fun drainEncoderOutputs(
        enc: MediaCodec,
        bufferInfo: MediaCodec.BufferInfo,
        muxer: MediaMuxer?,
        muxerTrack: Int,
        muxerStarted: Boolean,
        adtsStream: FileOutputStream?,
        sampleRate: Int,
        channels: Int,
        onMuxerStarted: (Int) -> Unit
    ): Long {
        var bytes = 0L
        var currentTrack = muxerTrack
        var started = muxerStarted
        var draining = true
        while (draining) {
            val outIdx = enc.dequeueOutputBuffer(bufferInfo, 0L)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> draining = false
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (muxer != null && !started) {
                        currentTrack = muxer.addTrack(enc.outputFormat)
                        muxer.start()
                        started = true
                        onMuxerStarted(currentTrack)
                    }
                }
                outIdx >= 0 -> {
                    val outBuf = enc.getOutputBuffer(outIdx)
                    val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (outBuf != null && bufferInfo.size > 0 && !isConfig) {
                        if (muxer != null && started) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(currentTrack, outBuf, bufferInfo)
                            bytes += bufferInfo.size.toLong()
                        } else if (adtsStream != null) {
                            val pkt = ByteArray(bufferInfo.size)
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            outBuf.get(pkt)
                            val adts = AudioConverter.writeAdtsHeader(pkt.size + 7, sampleRate, channels)
                            adtsStream.write(adts)
                            adtsStream.write(pkt)
                            bytes += (adts.size + pkt.size).toLong()
                        }
                    }
                    enc.releaseOutputBuffer(outIdx, false)
                }
                else -> draining = false
            }
        }
        return bytes
    }

    private fun failRecording(message: String) {
        isRecordingFlag.set(false)
        isPausedFlag.set(false)
        _sessionState.update {
            it.copy(
                status = RecordingStatus.ERROR,
                currentLevel = 0f,
                dbLevel = -60f,
                errorMessage = message
            )
        }
    }

    companion object {
        const val MIN_START_FREE_BYTES = 15L * 1024L * 1024L
        const val LOW_STORAGE_STOP_BYTES = 10L * 1024L * 1024L
    }
}
