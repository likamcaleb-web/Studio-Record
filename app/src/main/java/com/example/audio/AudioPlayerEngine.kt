package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import com.example.data.local.RecordingEntity
import com.example.data.model.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

class AudioPlayerEngine(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null
    private var focusRequest: AudioFocusRequest? = null

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                val vol = (_state.value.volume * 0.35f).coerceIn(0f, 1f)
                runCatching { mediaPlayer?.setVolume(vol, vol) }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                val vol = _state.value.volume
                runCatching { mediaPlayer?.setVolume(vol, vol) }
            }
        }
    }

    fun playRecording(recording: RecordingEntity, startImmediately: Boolean = true) {
        val current = _state.value
        if (current.recordingId == recording.id && mediaPlayer != null) {
            if (current.isPlaying) pause() else resume()
            return
        }

        val file = File(recording.filePath)
        if (!file.exists()) {
            _state.update {
                it.copy(errorMessage = "Audio file could not be found on this device.")
            }
            return
        }

        releasePlayerOnly()

        runCatching {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(file.absolutePath)
                prepare()
                isLooping = _state.value.isRepeatEnabled
                val vol = _state.value.volume
                setVolume(vol, vol)
                setOnCompletionListener {
                    if (!_state.value.isRepeatEnabled) {
                        _state.update {
                            it.copy(isPlaying = false, positionMs = 0L)
                        }
                        stopProgressTicker()
                        abandonFocus()
                    }
                }
                setOnErrorListener { _, _, _ ->
                    _state.update {
                        it.copy(
                            isPlaying = false,
                            errorMessage = "Playback error for ${recording.title}"
                        )
                    }
                    stopProgressTicker()
                    true
                }
            }

            mediaPlayer = mp
            val realDuration = mp.duration.toLong().takeIf { it > 0L } ?: recording.durationMs

            _state.update {
                it.copy(
                    recordingId = recording.id,
                    title = recording.title,
                    format = recording.audioFormat,
                    filePath = recording.filePath,
                    waveformPeaks = recording.waveformPeaks,
                    isPlaying = false,
                    positionMs = 0L,
                    durationMs = realDuration,
                    errorMessage = null
                )
            }

            if (startImmediately) {
                requestFocus()
                mp.start()
                applySpeed(_state.value.playbackSpeed)
                _state.update { it.copy(isPlaying = true) }
                startProgressTicker()
            }
        }.onFailure { err ->
            _state.update {
                it.copy(
                    isPlaying = false,
                    errorMessage = err.localizedMessage ?: "Unable to play recording"
                )
            }
        }
    }

    fun togglePlayPause() {
        if (mediaPlayer == null) return
        if (_state.value.isPlaying) pause() else resume()
    }

    fun pause() {
        val mp = mediaPlayer ?: return
        runCatching {
            if (mp.isPlaying) mp.pause()
            _state.update { it.copy(isPlaying = false, positionMs = mp.currentPosition.toLong()) }
        }
        stopProgressTicker()
    }

    fun resume() {
        val mp = mediaPlayer ?: return
        runCatching {
            requestFocus()
            if (_state.value.positionMs >= _state.value.durationMs - 100L) {
                mp.seekTo(0)
            }
            mp.start()
            applySpeed(_state.value.playbackSpeed)
            _state.update { it.copy(isPlaying = true, errorMessage = null) }
            startProgressTicker()
        }
    }

    fun seekTo(positionMs: Long) {
        val mp = mediaPlayer ?: return
        val clamped = positionMs.coerceIn(0L, _state.value.durationMs.coerceAtLeast(1L))
        runCatching {
            mp.seekTo(clamped.toInt())
            _state.update { it.copy(positionMs = clamped) }
        }
    }

    fun seekRelative(deltaMs: Long) {
        seekTo(_state.value.positionMs + deltaMs)
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        _state.update { it.copy(playbackSpeed = clamped) }
        if (_state.value.isPlaying) {
            applySpeed(clamped)
        }
    }

    private fun applySpeed(speed: Float) {
        val mp = mediaPlayer ?: return
        runCatching {
            val params: PlaybackParams = mp.playbackParams ?: PlaybackParams()
            params.speed = speed
            mp.playbackParams = params
        }
    }

    fun toggleRepeat() {
        val next = !_state.value.isRepeatEnabled
        _state.update { it.copy(isRepeatEnabled = next) }
        runCatching { mediaPlayer?.isLooping = next }
    }

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        _state.update { it.copy(volume = clamped) }
        runCatching { mediaPlayer?.setVolume(clamped, clamped) }
    }

    fun updateMetadataIfCurrent(recording: RecordingEntity) {
        if (_state.value.recordingId == recording.id) {
            _state.update {
                it.copy(title = recording.title)
            }
        }
    }

    fun stopAndClear() {
        releasePlayerOnly()
        abandonFocus()
        _state.value = PlaybackState()
    }

    fun stopIfPlaying(recordingId: Long) {
        if (_state.value.recordingId == recordingId) {
            stopAndClear()
        }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    private fun startProgressTicker() {
        stopProgressTicker()
        progressJob = scope.launch {
            while (isActive) {
                val mp = mediaPlayer
                if (mp != null && _state.value.isPlaying) {
                    val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(_state.value.positionMs)
                    val dur = runCatching { mp.duration.toLong() }.getOrDefault(_state.value.durationMs)
                    _state.update {
                        it.copy(
                            positionMs = pos.coerceAtLeast(0L),
                            durationMs = if (dur > 0L) dur else it.durationMs
                        )
                    }
                }
                delay(50L)
            }
        }
    }

    private fun stopProgressTicker() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun requestFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setOnAudioFocusChangeListener(focusListener)
                .build()
                .also { focusRequest = it }
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
    }

    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusListener)
        }
    }

    private fun releasePlayerOnly() {
        stopProgressTicker()
        mediaPlayer?.let { mp ->
            runCatching {
                if (mp.isPlaying) mp.stop()
                mp.reset()
                mp.release()
            }
        }
        mediaPlayer = null
    }
}
