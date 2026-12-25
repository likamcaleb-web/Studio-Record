package com.example.ui.settings

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioRecorderEngine
import com.example.audio.MicDiagnosticsRunner
import com.example.audio.MicTestResult
import com.example.data.local.PreferencesRepository
import com.example.data.model.AppThemeMode
import com.example.data.model.AudioDiagnosticsSnapshot
import com.example.data.model.AudioFormat
import com.example.data.model.AudioPreferences
import com.example.data.model.DeviceCapabilities
import com.example.data.model.NoiseReductionPreset
import com.example.data.model.ProcessingPerformanceMode
import com.example.data.model.QualityPreset
import com.example.data.model.StorageLocation
import com.example.data.repository.RecordingRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class StorageStats(
    val recordingCount: Int = 0,
    val usedBytes: Long = 0L,
    val availableBytes: Long = 0L
)

enum class MicTestPlaybackMode {
    NONE,
    ORIGINAL,
    DENOISED
}

data class MicTestUiState(
    val isRunning: Boolean = false,
    val stageLabel: String = "",
    val progress: Float = 0f,
    val result: MicTestResult? = null,
    val playingMode: MicTestPlaybackMode = MicTestPlaybackMode.NONE,
    val errorMessage: String? = null
)

class SettingsViewModel(
    private val preferencesRepository: PreferencesRepository,
    private val recordingRepository: RecordingRepository,
    private val recorderEngine: AudioRecorderEngine,
    val capabilities: DeviceCapabilities
) : ViewModel() {

    val preferences: StateFlow<AudioPreferences> = preferencesRepository.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = AudioPreferences()
        )

    val diagnostics: StateFlow<AudioDiagnosticsSnapshot> = recorderEngine.diagnosticsState

    val storageStats: StateFlow<StorageStats> = combine(
        recordingRepository.recordingCount,
        recordingRepository.totalSizeBytes,
        preferencesRepository.preferencesFlow
    ) { count, used, prefs ->
        StorageStats(
            recordingCount = count,
            usedBytes = used,
            availableBytes = recordingRepository.availableStorageBytes(prefs.storageLocation)
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = StorageStats(availableBytes = recordingRepository.availableStorageBytes())
    )

    private val _micTestState = MutableStateFlow(MicTestUiState())
    val micTestState: StateFlow<MicTestUiState> = _micTestState.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private var testPlayer: MediaPlayer? = null

    fun setDefaultFormat(format: AudioFormat) {
        viewModelScope.launch { preferencesRepository.setDefaultFormat(format) }
    }

    fun setDefaultQuality(preset: QualityPreset) {
        viewModelScope.launch { preferencesRepository.setDefaultQuality(preset) }
    }

    fun setSampleRate(rate: Int) {
        if (!capabilities.supportedSampleRates.contains(rate)) return
        viewModelScope.launch { preferencesRepository.setSampleRate(rate) }
    }

    fun setBitrate(bitrate: Int) {
        viewModelScope.launch { preferencesRepository.setBitrate(bitrate) }
    }

    fun setBitDepth(bitDepth: Int) {
        if (!capabilities.supportedBitDepths.contains(bitDepth)) return
        viewModelScope.launch { preferencesRepository.setBitDepth(bitDepth) }
    }

    fun setStereo(enabled: Boolean) {
        if (enabled && !capabilities.supportsStereo) {
            _message.value = "Stereo microphone capture is not supported on this device."
            return
        }
        viewModelScope.launch { preferencesRepository.setStereo(enabled) }
    }

    fun setSelectedMicId(micId: Int) {
        viewModelScope.launch { preferencesRepository.setSelectedMicId(micId) }
    }

    fun setNoiseReduction(enabled: Boolean) {
        if (enabled && !capabilities.supportsNoiseSuppressor) {
            _message.value = "Hardware noise suppressor is not available on this device."
            return
        }
        viewModelScope.launch { preferencesRepository.setNoiseReduction(enabled) }
    }

    fun setAgc(enabled: Boolean) {
        if (enabled && !capabilities.supportsAgc) {
            _message.value = "Automatic gain control is not available on this device."
            return
        }
        viewModelScope.launch { preferencesRepository.setAgc(enabled) }
    }

    fun setUnprocessedModeEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setUnprocessedModeEnabled(enabled) }
    }

    fun setNamingPrefix(prefix: String) {
        viewModelScope.launch {
            preferencesRepository.setNamingPrefix(prefix)
            _message.value = "Naming prefix saved"
        }
    }

    fun setAutoNamingEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setAutoNamingEnabled(enabled) }
    }

    fun setKeepRecordingScreenOff(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setKeepRecordingScreenOff(enabled) }
    }

    fun setPreventScreenSleep(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setPreventScreenSleep(enabled) }
    }

    fun setShowNotificationControls(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setShowNotificationControls(enabled) }
    }

    fun setStorageLocation(location: StorageLocation) {
        viewModelScope.launch {
            preferencesRepository.setStorageLocation(location)
            _message.value = "New recordings will save to ${location.label}"
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { preferencesRepository.setThemeMode(mode) }
    }

    fun setAiNoiseReductionEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setAiNoiseReductionEnabled(enabled) }
    }

    fun setNoiseReductionPreset(preset: NoiseReductionPreset) {
        viewModelScope.launch { preferencesRepository.setNoiseReductionPreset(preset) }
    }

    fun setDefaultNoiseStrength(strength: Float) {
        viewModelScope.launch { preferencesRepository.setDefaultNoiseStrength(strength) }
    }

    fun setLiveNoiseReductionEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setLiveNoiseReductionEnabled(enabled) }
    }

    fun setDefaultExportFormat(format: AudioFormat) {
        viewModelScope.launch { preferencesRepository.setDefaultExportFormat(format) }
    }

    fun setDefaultExportQuality(quality: QualityPreset) {
        viewModelScope.launch { preferencesRepository.setDefaultExportQuality(quality) }
    }

    fun setProcessingPerformanceMode(mode: ProcessingPerformanceMode) {
        viewModelScope.launch { preferencesRepository.setProcessingPerformanceMode(mode) }
    }

    fun runMicTest(context: Context) {
        if (_micTestState.value.isRunning) return
        stopMicTestPlayback()
        val strength = preferences.value.defaultNoiseStrength
        _micTestState.value = MicTestUiState(
            isRunning = true,
            stageLabel = "Initializing microphone test…",
            progress = 0.02f
        )
        viewModelScope.launch {
            val result = MicDiagnosticsRunner.runMicTest(
                context = context.applicationContext,
                strength = strength
            ) { stage, progress ->
                _micTestState.update {
                    it.copy(stageLabel = stage, progress = progress)
                }
            }
            result.onSuccess { res ->
                recorderEngine.updateDiagnosticsFromTest(
                    MicDiagnosticsRunner.toDiagnosticsSnapshot(res, strength)
                )
                _micTestState.value = MicTestUiState(
                    isRunning = false,
                    stageLabel = "Test complete — compare Original vs Noise-Reduced",
                    progress = 1f,
                    result = res
                )
            }.onFailure { err ->
                _micTestState.value = MicTestUiState(
                    isRunning = false,
                    errorMessage = err.localizedMessage ?: "Microphone test failed."
                )
            }
        }
    }

    fun playMicTest(mode: MicTestPlaybackMode) {
        val current = _micTestState.value
        val res = current.result ?: return
        if (current.playingMode == mode) {
            stopMicTestPlayback()
            return
        }
        val file: File = when (mode) {
            MicTestPlaybackMode.ORIGINAL -> res.originalFile
            MicTestPlaybackMode.DENOISED -> res.denoisedFile
            MicTestPlaybackMode.NONE -> return
        }
        if (!file.exists()) {
            _message.value = "Test audio file is no longer available. Run test again."
            return
        }
        stopMicTestPlayback()
        runCatching {
            testPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                prepare()
                setOnCompletionListener {
                    stopMicTestPlayback()
                }
                start()
            }
            _micTestState.update { it.copy(playingMode = mode, errorMessage = null) }
        }.onFailure { err ->
            _micTestState.update {
                it.copy(playingMode = MicTestPlaybackMode.NONE, errorMessage = err.localizedMessage)
            }
        }
    }

    fun stopMicTestPlayback() {
        runCatching {
            testPlayer?.let { mp ->
                if (mp.isPlaying) mp.stop()
                mp.reset()
                mp.release()
            }
        }
        testPlayer = null
        _micTestState.update { it.copy(playingMode = MicTestPlaybackMode.NONE) }
    }

    fun loadLicenseNotices(): String = recordingRepository.loadLicenseNotices()

    fun clearTempCache() {
        viewModelScope.launch {
            val freed = recordingRepository.clearTempCache()
            _message.value = if (freed > 0L) {
                "Cleared temporary files"
            } else {
                "Temporary cache is already clean"
            }
        }
    }

    fun clearMessage() {
        _message.value = null
    }

    override fun onCleared() {
        stopMicTestPlayback()
        super.onCleared()
    }

    class Factory(
        private val preferencesRepository: PreferencesRepository,
        private val recordingRepository: RecordingRepository,
        private val recorderEngine: AudioRecorderEngine,
        private val capabilities: DeviceCapabilities
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(
                preferencesRepository,
                recordingRepository,
                recorderEngine,
                capabilities
            ) as T
        }
    }
}
