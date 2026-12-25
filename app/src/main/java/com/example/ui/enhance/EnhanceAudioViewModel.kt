package com.example.ui.enhance

import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.audio.FfmpegAudioEngine
import com.example.data.local.PreferencesRepository
import com.example.data.local.RecordingEntity
import com.example.data.model.AudioFormat
import com.example.data.model.NoiseReductionPreset
import com.example.data.model.ProcessingPerformanceMode
import com.example.data.model.QualityPreset
import com.example.data.repository.EnhancePreviewResult
import com.example.data.repository.RecordingRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

enum class EnhancePlaybackMode {
    ORIGINAL,
    ENHANCED
}

data class EnhanceAudioUiState(
    val recording: RecordingEntity,
    val aiNoiseReductionEnabled: Boolean = true,
    val noiseReductionPreset: NoiseReductionPreset = NoiseReductionPreset.BALANCED,
    val strength: Float = NoiseReductionPreset.BALANCED.strength,
    val voiceEnhancement: Boolean = false, // Opt-in only so EQ never automatically boosts noise
    val subtleFade: Boolean = false,
    val outputFormat: AudioFormat = AudioFormat.MP3,
    val outputQuality: QualityPreset = QualityPreset.HIGH,
    val performanceMode: ProcessingPerformanceMode = ProcessingPerformanceMode.BALANCED,
    val isProcessing: Boolean = false,
    val progress: Float = 0f,
    val statusMessage: String = "",
    val previewResult: EnhancePreviewResult? = null,
    val playbackMode: EnhancePlaybackMode = EnhancePlaybackMode.ORIGINAL,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
    val savedEntity: RecordingEntity? = null
)

class EnhanceAudioViewModel(
    private val recording: RecordingEntity,
    private val repository: RecordingRepository,
    private val preferencesRepository: PreferencesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        EnhanceAudioUiState(
            recording = recording,
            durationMs = recording.durationMs.coerceAtLeast(100L)
        )
    )
    val uiState: StateFlow<EnhanceAudioUiState> = _uiState.asStateFlow()

    private var processingJob: Job? = null
    private var progressJob: Job? = null
    private var mediaPlayer: MediaPlayer? = null
    private var loadedFilePath: String? = null

    init {
        viewModelScope.launch {
            val prefs = preferencesRepository.preferencesFlow.first()
            _uiState.update {
                it.copy(
                    aiNoiseReductionEnabled = true,
                    noiseReductionPreset = prefs.noiseReductionPreset,
                    strength = prefs.defaultNoiseStrength.coerceIn(0f, 1f),
                    outputFormat = prefs.defaultExportFormat,
                    outputQuality = prefs.defaultExportQuality,
                    performanceMode = prefs.processingPerformanceMode
                )
            }
        }
    }

    fun setAiNoiseReductionEnabled(enabled: Boolean) {
        _uiState.update { it.copy(aiNoiseReductionEnabled = enabled) }
    }

    fun selectPreset(preset: NoiseReductionPreset) {
        _uiState.update {
            it.copy(
                aiNoiseReductionEnabled = true,
                noiseReductionPreset = preset,
                strength = preset.strength
            )
        }
    }

    fun setStrength(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        _uiState.update {
            it.copy(
                strength = clamped,
                noiseReductionPreset = NoiseReductionPreset.nearestTo(clamped)
            )
        }
    }

    fun setVoiceEnhancement(enabled: Boolean) {
        _uiState.update { it.copy(voiceEnhancement = enabled) }
    }

    fun setSubtleFade(enabled: Boolean) {
        _uiState.update { it.copy(subtleFade = enabled) }
    }

    fun setOutputFormat(format: AudioFormat) {
        _uiState.update { it.copy(outputFormat = format) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun runPreview() {
        if (_uiState.value.isProcessing || _uiState.value.isSaving) return
        stopPlayback()
        val oldPreview = _uiState.value.previewResult?.previewFile

        val snapshot = _uiState.value
        _uiState.update {
            it.copy(
                isProcessing = true,
                progress = 0.02f,
                statusMessage = "Starting offline AI engine…",
                errorMessage = null
            )
        }

        processingJob = viewModelScope.launch {
            val effectiveStrength = if (snapshot.aiNoiseReductionEnabled) snapshot.strength else 0f
            val result = repository.generateEnhancedPreview(
                recording = snapshot.recording,
                strength = effectiveStrength,
                voiceEnhancement = snapshot.voiceEnhancement,
                subtleFade = snapshot.subtleFade,
                performanceMode = snapshot.performanceMode
            ) { progress, stageText ->
                _uiState.update {
                    it.copy(progress = progress, statusMessage = stageText)
                }
            }

            result.onSuccess { preview ->
                if (oldPreview != null && oldPreview != preview.previewFile) {
                    runCatching { oldPreview.delete() }
                }
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        progress = 1f,
                        statusMessage = "Ready to compare Before & After",
                        previewResult = preview,
                        playbackMode = EnhancePlaybackMode.ENHANCED,
                        positionMs = 0L,
                        durationMs = preview.durationMs.coerceAtLeast(100L),
                        errorMessage = null
                    )
                }
                loadedFilePath = null
            }.onFailure { err ->
                val isCancelled = err is kotlinx.coroutines.CancellationException
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        progress = 0f,
                        statusMessage = if (isCancelled) "Processing cancelled" else "",
                        errorMessage = if (isCancelled) null else (err.localizedMessage ?: "Audio enhancement failed.")
                    )
                }
            }
        }
    }

    fun cancelProcessing() {
        processingJob?.cancel()
        processingJob = null
        FfmpegAudioEngine.cancelAll()
        _uiState.update {
            it.copy(
                isProcessing = false,
                progress = 0f,
                statusMessage = "Cancelled"
            )
        }
    }

    fun selectPlaybackMode(mode: EnhancePlaybackMode) {
        val current = _uiState.value
        if (mode == EnhancePlaybackMode.ENHANCED && current.previewResult == null) return
        if (current.playbackMode == mode) return

        val savedPos = current.positionMs
        val wasPlaying = current.isPlaying
        releasePlayer()
        _uiState.update {
            it.copy(
                playbackMode = mode,
                isPlaying = false,
                positionMs = savedPos.coerceAtMost(it.durationMs)
            )
        }
        if (wasPlaying) {
            prepareAndStart(startAtMs = savedPos)
        }
    }

    fun togglePlayPause() {
        val current = _uiState.value
        val targetPath = activePlaybackFile()?.absolutePath ?: run {
            _uiState.update { it.copy(errorMessage = "Audio file not available for playback.") }
            return
        }
        val mp = mediaPlayer
        if (mp != null && loadedFilePath == targetPath) {
            if (current.isPlaying) {
                runCatching {
                    mp.pause()
                    _uiState.update { it.copy(isPlaying = false, positionMs = mp.currentPosition.toLong()) }
                }
                stopTicker()
            } else {
                runCatching {
                    if (current.positionMs >= current.durationMs - 100L) {
                        mp.seekTo(0)
                    }
                    mp.start()
                    _uiState.update { it.copy(isPlaying = true) }
                    startTicker()
                }
            }
        } else {
            prepareAndStart(startAtMs = current.positionMs)
        }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceIn(0L, _uiState.value.durationMs.coerceAtLeast(1L))
        _uiState.update { it.copy(positionMs = clamped) }
        runCatching { mediaPlayer?.seekTo(clamped.toInt()) }
    }

    fun saveAsNewRecording() {
        val current = _uiState.value
        val preview = current.previewResult ?: return
        if (current.isSaving || current.isProcessing) return
        stopPlayback()
        _uiState.update { it.copy(isSaving = true, errorMessage = null) }

        viewModelScope.launch {
            val result = repository.saveEnhancedRecording(
                original = current.recording,
                previewResult = preview,
                outputFormat = current.outputFormat,
                targetBitrate = current.outputQuality.bitrate,
                performanceMode = current.performanceMode
            )
            result.onSuccess { saved ->
                cleanupPreviewFile()
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        savedEntity = saved
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = err.localizedMessage ?: "Could not save enhanced recording."
                    )
                }
            }
        }
    }

    private fun activePlaybackFile(): File? {
        val state = _uiState.value
        return when (state.playbackMode) {
            EnhancePlaybackMode.ORIGINAL -> File(state.recording.filePath).takeIf { it.exists() }
            EnhancePlaybackMode.ENHANCED -> state.previewResult?.previewFile?.takeIf { it.exists() }
        }
    }

    private fun prepareAndStart(startAtMs: Long) {
        val file = activePlaybackFile() ?: return
        releasePlayer()
        runCatching {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                prepare()
                val realDur = duration.toLong().takeIf { it > 0L } ?: _uiState.value.durationMs
                val seekPos = startAtMs.coerceIn(0L, (realDur - 50L).coerceAtLeast(0L)).toInt()
                seekTo(seekPos)
                setOnCompletionListener {
                    stopTicker()
                    _uiState.update { it.copy(isPlaying = false, positionMs = 0L) }
                }
                start()
            }
            mediaPlayer = mp
            loadedFilePath = file.absolutePath
            _uiState.update {
                it.copy(
                    isPlaying = true,
                    durationMs = mp.duration.toLong().takeIf { d -> d > 0L } ?: it.durationMs,
                    errorMessage = null
                )
            }
            startTicker()
        }.onFailure { err ->
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    errorMessage = err.localizedMessage ?: "Could not play audio preview."
                )
            }
        }
    }

    private fun startTicker() {
        stopTicker()
        progressJob = viewModelScope.launch {
            while (isActive) {
                val mp = mediaPlayer
                if (mp != null && _uiState.value.isPlaying) {
                    val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(_uiState.value.positionMs)
                    _uiState.update { it.copy(positionMs = pos.coerceAtLeast(0L)) }
                }
                delay(50L)
            }
        }
    }

    private fun stopTicker() {
        progressJob?.cancel()
        progressJob = null
    }

    fun stopPlayback() {
        releasePlayer()
        _uiState.update { it.copy(isPlaying = false) }
    }

    private fun releasePlayer() {
        stopTicker()
        mediaPlayer?.let { mp ->
            runCatching {
                if (mp.isPlaying) mp.stop()
                mp.reset()
                mp.release()
            }
        }
        mediaPlayer = null
        loadedFilePath = null
    }

    private fun cleanupPreviewFile() {
        val file = _uiState.value.previewResult?.previewFile ?: return
        runCatching { if (file.exists()) file.delete() }
    }

    override fun onCleared() {
        processingJob?.cancel()
        FfmpegAudioEngine.cancelAll()
        releasePlayer()
        cleanupPreviewFile()
        super.onCleared()
    }

    class Factory(
        private val recording: RecordingEntity,
        private val repository: RecordingRepository,
        private val preferencesRepository: PreferencesRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return EnhanceAudioViewModel(recording, repository, preferencesRepository) as T
        }
    }
}
