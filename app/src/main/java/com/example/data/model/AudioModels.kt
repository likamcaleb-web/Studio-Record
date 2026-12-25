package com.example.data.model

enum class AudioFormat(
    val extension: String,
    val displayName: String,
    val mimeType: String,
    val shortBadge: String,
    val isLossless: Boolean,
    val description: String,
    val supportsDirectRecording: Boolean = true,
    val recordsViaIntermediateWav: Boolean = false
) {
    WAV(
        extension = "wav",
        displayName = "WAV",
        mimeType = "audio/wav",
        shortBadge = "WAV",
        isLossless = true,
        description = "Uncompressed PCM master quality"
    ),
    MP3(
        extension = "mp3",
        displayName = "MP3",
        mimeType = "audio/mpeg",
        shortBadge = "MP3",
        isLossless = false,
        description = "Universal MP3 via bundled LAME/FFmpeg",
        supportsDirectRecording = true,
        recordsViaIntermediateWav = true
    ),
    AAC(
        extension = "aac",
        displayName = "AAC",
        mimeType = "audio/aac",
        shortBadge = "AAC",
        isLossless = false,
        description = "Raw ADTS AAC audio stream"
    ),
    M4A(
        extension = "m4a",
        displayName = "M4A",
        mimeType = "audio/mp4",
        shortBadge = "M4A",
        isLossless = false,
        description = "AAC-LC in MPEG-4 container"
    ),
    FLAC(
        extension = "flac",
        displayName = "FLAC",
        mimeType = "audio/flac",
        shortBadge = "FLAC",
        isLossless = true,
        description = "Lossless compressed audio via FFmpeg",
        supportsDirectRecording = true,
        recordsViaIntermediateWav = true
    ),
    OGG(
        extension = "ogg",
        displayName = "OGG",
        mimeType = "audio/ogg",
        shortBadge = "OGG",
        isLossless = false,
        description = "Vorbis compressed audio via FFmpeg",
        supportsDirectRecording = true,
        recordsViaIntermediateWav = true
    ),
    OPUS(
        extension = "opus",
        displayName = "Opus",
        mimeType = "audio/opus",
        shortBadge = "OPUS",
        isLossless = false,
        description = "Ultra-efficient speech codec via FFmpeg",
        supportsDirectRecording = true,
        recordsViaIntermediateWav = true
    );

    companion object {
        fun fromExtension(ext: String): AudioFormat {
            return entries.firstOrNull { it.extension.equals(ext, ignoreCase = true) } ?: WAV
        }
    }
}

enum class RecordingOrigin(val badgeLabel: String) {
    ORIGINAL("ORIGINAL"),
    ENHANCED("ENHANCED"),
    CONVERTED("CONVERTED"),
    NORMALIZED("NORMALIZED"),
    FILTERED("EFFECTS"),
    EXTRACTED("EXTRACTED"),
    MERGED("MERGED"),
    TRIMMED("TRIMMED"),
    SPLIT("SPLIT"),
    IMPORTED("IMPORTED");

    companion object {
        fun fromName(name: String?): RecordingOrigin {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: ORIGINAL
        }
    }
}

enum class ProcessingPerformanceMode(
    val label: String,
    val subtitle: String,
    val ffmpegThreads: Int
) {
    BATTERY_SAVER("Battery Saver", "1 thread · coolest thermals", 1),
    BALANCED("Balanced", "2 threads · tuned for mid-range", 2),
    HIGH_PERFORMANCE("High Speed", "Auto threads · fastest exports", 0)
}

enum class NoiseReductionPreset(
    val label: String,
    val subtitle: String,
    val strength: Float
) {
    LIGHT("Light", "Gentle reduction · preserves full room tone", 0.40f),
    BALANCED("Balanced", "Natural speech clarity & steady noise cut", 0.72f),
    STRONG("Strong", "Maximum fan/hum suppression for noisy spaces", 0.95f);

    companion object {
        fun fromName(name: String?): NoiseReductionPreset {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: BALANCED
        }

        fun nearestTo(strength: Float): NoiseReductionPreset {
            return entries.minByOrNull { kotlin.math.abs(it.strength - strength) } ?: BALANCED
        }
    }
}

data class AudioDiagnosticsSnapshot(
    val hasSessionData: Boolean = false,
    val lastUpdatedMs: Long = 0L,
    val micInputRmsDbFs: Float = -96f,
    val peakDbFs: Float = -96f,
    val clippingCount: Int = 0,
    val estimatedNoiseFloorDbFs: Float = -96f,
    val actualSampleRate: Int = 0,
    val activeFormat: String = "—",
    val activeAudioSource: String = "—",
    val activeEffects: String = "None",
    val rnnoiseInitStatus: String = "Not tested",
    val rnnoiseProcessingStatus: String = "Idle",
    val ffmpegAvailable: Boolean = false,
    val avgProcessLatencyMs: Float = 0f,
    val maxProcessLatencyMs: Float = 0f,
    val bufferUnderrunCount: Int = 0,
    val droppedEncoderChunks: Int = 0,
    val liveFallbackStatus: String = "Not triggered"
)

enum class QualityPreset(
    val label: String,
    val subtitle: String,
    val sampleRate: Int,
    val bitrate: Int,
    val bitDepth: Int,
    val stereo: Boolean
) {
    LOW(
        label = "Low",
        subtitle = "Compact files",
        sampleRate = 16000,
        bitrate = 64000,
        bitDepth = 16,
        stereo = false
    ),
    STANDARD(
        label = "Standard",
        subtitle = "Everyday voice",
        sampleRate = 44100,
        bitrate = 128000,
        bitDepth = 16,
        stereo = false
    ),
    HIGH(
        label = "High",
        subtitle = "Crisp detail",
        sampleRate = 48000,
        bitrate = 192000,
        bitDepth = 16,
        stereo = false
    ),
    STUDIO(
        label = "Studio",
        subtitle = "Max fidelity",
        sampleRate = 48000,
        bitrate = 320000,
        bitDepth = 16,
        stereo = true
    );

    companion object {
        fun fromName(name: String?): QualityPreset {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: STANDARD
        }
    }
}

enum class SortOrder(val label: String) {
    DATE_DESC("Newest first"),
    DATE_ASC("Oldest first"),
    NAME_ASC("Name (A–Z)"),
    DURATION_DESC("Longest first"),
    SIZE_DESC("Largest first")
}

enum class AppThemeMode(val label: String) {
    DARK("Dark Studio"),
    LIGHT("Light Studio")
}

enum class StorageLocation(val label: String, val subtitle: String) {
    INTERNAL_APP("Private App Storage", "Protected inside Studio Record"),
    EXTERNAL_APP("Device Recordings Folder", "App folder accessible via USB/files")
}

data class MicDeviceInfo(
    val id: Int,
    val label: String,
    val detail: String,
    val type: Int
)

data class DeviceCapabilities(
    val supportedSampleRates: List<Int> = listOf(16000, 22050, 44100, 48000),
    val supportsStereo: Boolean = false,
    val supportedBitDepths: List<Int> = listOf(16),
    val supportsNoiseSuppressor: Boolean = false,
    val supportsAgc: Boolean = false,
    val supportsAcousticEchoCanceler: Boolean = false,
    val supportsUnprocessedSource: Boolean = false,
    val supportsAacEncoder: Boolean = true,
    val supportsMp3Encoder: Boolean = true, // Bundled FFmpegKit libmp3lame
    val supportsFfmpeg: Boolean = true,
    val supportsRnnoise: Boolean = true,
    val maxAacBitrate: Int = 320000,
    val inputDevices: List<MicDeviceInfo> = emptyList()
)

data class AudioPreferences(
    val defaultFormat: AudioFormat = AudioFormat.M4A,
    val defaultQuality: QualityPreset = QualityPreset.STANDARD,
    val useCustomAdvanced: Boolean = false,
    val customSampleRate: Int = 44100,
    val customBitrate: Int = 128000,
    val customBitDepth: Int = 16,
    val customStereo: Boolean = false,
    val selectedMicId: Int = -1,
    val noiseReductionEnabled: Boolean = false,
    val agcEnabled: Boolean = false,
    val unprocessedModeEnabled: Boolean = false,
    val namingPrefix: String = "Take",
    val autoNamingEnabled: Boolean = true,
    val keepRecordingScreenOff: Boolean = true,
    val preventScreenSleep: Boolean = false,
    val showNotificationControls: Boolean = true,
    val storageLocation: StorageLocation = StorageLocation.INTERNAL_APP,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    // Audio Processing (FFmpeg + RNNoise)
    val aiNoiseReductionEnabled: Boolean = false,
    val noiseReductionPreset: NoiseReductionPreset = NoiseReductionPreset.BALANCED,
    val defaultNoiseStrength: Float = NoiseReductionPreset.BALANCED.strength,
    val liveNoiseReductionEnabled: Boolean = false,
    val defaultExportFormat: AudioFormat = AudioFormat.MP3,
    val defaultExportQuality: QualityPreset = QualityPreset.HIGH,
    val processingPerformanceMode: ProcessingPerformanceMode = ProcessingPerformanceMode.BALANCED
) {
    fun effectiveSampleRate(capabilities: DeviceCapabilities): Int {
        val desired = if (useCustomAdvanced) customSampleRate else defaultQuality.sampleRate
        return when {
            capabilities.supportedSampleRates.contains(desired) -> desired
            capabilities.supportedSampleRates.contains(44100) -> 44100
            else -> capabilities.supportedSampleRates.firstOrNull() ?: 44100
        }
    }

    fun effectiveBitrate(capabilities: DeviceCapabilities): Int {
        val desired = if (useCustomAdvanced) customBitrate else defaultQuality.bitrate
        return desired.coerceIn(32000, capabilities.maxAacBitrate.coerceAtLeast(128000))
    }

    fun effectiveBitDepth(capabilities: DeviceCapabilities): Int {
        val desired = if (useCustomAdvanced) customBitDepth else defaultQuality.bitDepth
        return if (capabilities.supportedBitDepths.contains(desired)) desired else 16
    }

    fun effectiveStereo(capabilities: DeviceCapabilities): Boolean {
        val desired = if (useCustomAdvanced) customStereo else defaultQuality.stereo
        return desired && capabilities.supportsStereo
    }
}

enum class RecordingStatus {
    IDLE,
    RECORDING,
    PAUSED,
    SAVING,
    ERROR
}

data class RecordingSessionState(
    val status: RecordingStatus = RecordingStatus.IDLE,
    val elapsedMs: Long = 0L,
    val currentLevel: Float = 0f,
    val peakLevel: Float = 0f,
    val dbLevel: Float = -60f,
    val waveformHistory: List<Float> = emptyList(),
    val activeFormat: AudioFormat = AudioFormat.M4A,
    val activeQuality: QualityPreset = QualityPreset.STANDARD,
    val activeSampleRate: Int = 44100,
    val activeBitrate: Int = 128000,
    val activeBitDepth: Int = 16,
    val activeStereo: Boolean = false,
    val activeMicLabel: String = "Built-in Mic",
    val noiseReductionActive: Boolean = false,
    val liveRnnoiseActive: Boolean = false,
    val liveSpeechProb: Float = 0f,
    val liveCpuOverloadDetected: Boolean = false,
    val agcActive: Boolean = false,
    val activeAudioSource: String = "MIC",
    val peakDbFs: Float = -96f,
    val clippingCount: Int = 0,
    val noiseFloorDbFs: Float = -96f,
    val bufferUnderrunCount: Int = 0,
    val avgProcessLatencyMs: Float = 0f,
    val liveFallbackReason: String? = null,
    val estimatedBytes: Long = 0L,
    val statusDetail: String? = null,
    val warningMessage: String? = null,
    val errorMessage: String? = null,
    val lastSavedTitle: String? = null,
    val lastSavedId: Long? = null
)

data class PlaybackState(
    val recordingId: Long? = null,
    val title: String = "",
    val format: AudioFormat = AudioFormat.M4A,
    val filePath: String = "",
    val waveformPeaks: List<Float> = emptyList(),
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val isRepeatEnabled: Boolean = false,
    val volume: Float = 1.0f,
    val errorMessage: String? = null
)

data class RecordingConfig(
    val format: AudioFormat,
    val qualityPreset: QualityPreset,
    val sampleRate: Int,
    val bitrate: Int,
    val bitDepth: Int,
    val stereo: Boolean,
    val micDeviceId: Int,
    val noiseReduction: Boolean,
    val agc: Boolean,
    val namingPrefix: String,
    val autoNamingEnabled: Boolean = true,
    val keepRecordingScreenOff: Boolean = true,
    val showNotificationControls: Boolean = true,
    val storageLocation: StorageLocation = StorageLocation.INTERNAL_APP,
    val customSessionTitle: String? = null,
    val liveRnnoiseEnabled: Boolean = false,
    val rnnoiseStrength: Float = NoiseReductionPreset.BALANCED.strength,
    val unprocessedMode: Boolean = false,
    val performanceMode: ProcessingPerformanceMode = ProcessingPerformanceMode.BALANCED
)
