package com.example.ui.studio

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioRecorderEngine
import com.example.audio.RecordingService
import com.example.data.local.PreferencesRepository
import com.example.data.model.AudioFormat
import com.example.data.model.AudioPreferences
import com.example.data.model.DeviceCapabilities
import com.example.data.model.QualityPreset
import com.example.data.model.RecordingConfig
import com.example.data.model.RecordingSessionState
import com.example.data.model.RecordingStatus
import com.example.data.repository.RecordingRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class StudioViewModel(
    private val recorderEngine: AudioRecorderEngine,
    private val preferencesRepository: PreferencesRepository,
    private val recordingRepository: RecordingRepository,
    val capabilities: DeviceCapabilities
) : ViewModel() {

    val sessionState: StateFlow<RecordingSessionState> = recorderEngine.sessionState

    val preferences: StateFlow<AudioPreferences> = preferencesRepository.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = AudioPreferences()
        )

    fun selectFormat(format: AudioFormat) {
        if (sessionState.value.status != RecordingStatus.IDLE) return
        viewModelScope.launch {
            preferencesRepository.setDefaultFormat(format)
        }
    }

    fun selectQuality(preset: QualityPreset) {
        if (sessionState.value.status != RecordingStatus.IDLE) return
        viewModelScope.launch {
            preferencesRepository.setDefaultQuality(preset)
        }
    }

    fun toggleLiveNoiseReduction(enabled: Boolean) {
        if (sessionState.value.status != RecordingStatus.IDLE) return
        viewModelScope.launch {
            preferencesRepository.setLiveNoiseReductionEnabled(enabled)
        }
    }

    fun startRecording(context: Context, customTitle: String? = null) {
        if (sessionState.value.status != RecordingStatus.IDLE &&
            sessionState.value.status != RecordingStatus.ERROR
        ) return
        val prefs = preferences.value
        val sampleRate = prefs.effectiveSampleRate(capabilities)
        val bitrate = prefs.effectiveBitrate(capabilities)
        val bitDepth = prefs.effectiveBitDepth(capabilities)
        val stereo = prefs.effectiveStereo(capabilities)
        val selectedMic = capabilities.inputDevices
            .firstOrNull { it.id == prefs.selectedMicId }
            ?: capabilities.inputDevices.firstOrNull()
        val format = prefs.defaultFormat

        val useUnprocessed = prefs.unprocessedModeEnabled
        val useLiveRnnoise = !useUnprocessed &&
            prefs.aiNoiseReductionEnabled &&
            prefs.liveNoiseReductionEnabled &&
            capabilities.supportsRnnoise
        val useHardwareNs = !useUnprocessed &&
            !useLiveRnnoise &&
            prefs.noiseReductionEnabled &&
            capabilities.supportsNoiseSuppressor
        val useAgc = !useUnprocessed &&
            prefs.agcEnabled &&
            capabilities.supportsAgc

        val config = RecordingConfig(
            format = format,
            qualityPreset = prefs.defaultQuality,
            sampleRate = sampleRate,
            bitrate = bitrate,
            bitDepth = bitDepth,
            stereo = stereo,
            micDeviceId = prefs.selectedMicId,
            noiseReduction = useHardwareNs,
            agc = useAgc,
            namingPrefix = prefs.namingPrefix,
            autoNamingEnabled = prefs.autoNamingEnabled,
            keepRecordingScreenOff = prefs.keepRecordingScreenOff,
            showNotificationControls = prefs.showNotificationControls,
            storageLocation = prefs.storageLocation,
            customSessionTitle = customTitle,
            liveRnnoiseEnabled = useLiveRnnoise,
            rnnoiseStrength = prefs.defaultNoiseStrength,
            unprocessedMode = useUnprocessed,
            performanceMode = prefs.processingPerformanceMode
        )
        RecordingService.startRecording(
            context = context,
            config = config,
            micLabel = selectedMic?.label ?: "Built-in Mic"
        )
    }

    fun pauseRecording(context: Context) {
        if (sessionState.value.status == RecordingStatus.RECORDING) {
            RecordingService.sendAction(context, RecordingService.ACTION_PAUSE)
        }
    }

    fun resumeRecording(context: Context) {
        if (sessionState.value.status == RecordingStatus.PAUSED) {
            RecordingService.sendAction(context, RecordingService.ACTION_RESUME)
        }
    }

    fun stopRecording(context: Context) {
        if (sessionState.value.status == RecordingStatus.RECORDING ||
            sessionState.value.status == RecordingStatus.PAUSED
        ) {
            RecordingService.sendAction(context, RecordingService.ACTION_STOP)
        }
    }

    fun discardRecording(context: Context) {
        if (sessionState.value.status == RecordingStatus.RECORDING ||
            sessionState.value.status == RecordingStatus.PAUSED
        ) {
            RecordingService.sendAction(context, RecordingService.ACTION_DISCARD)
        }
    }

    fun renameSavedRecording(id: Long, newTitle: String) {
        viewModelScope.launch {
            recordingRepository.rename(id, newTitle)
            recorderEngine.clearSavedNotification()
        }
    }

    fun clearSavedBanner() {
        recorderEngine.clearSavedNotification()
    }

    fun clearWarning() {
        recorderEngine.clearWarning()
    }

    fun clearError() {
        recorderEngine.clearError()
    }

    class Factory(
        private val recorderEngine: AudioRecorderEngine,
        private val preferencesRepository: PreferencesRepository,
        private val recordingRepository: RecordingRepository,
        private val capabilities: DeviceCapabilities
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return StudioViewModel(
                recorderEngine,
                preferencesRepository,
                recordingRepository,
                capabilities
            ) as T
        }
    }
}
