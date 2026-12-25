package com.example.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.StudioRecordApp
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import com.example.data.model.AudioFormat
import com.example.data.model.QualityPreset
import com.example.data.model.RecordingConfig
import com.example.data.model.RecordingStatus
import com.example.data.model.StorageLocation
import com.example.ui.components.Formatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale

class RecordingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateObserverJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var showNotificationControls: Boolean = true
    private var keepRecordingScreenOff: Boolean = true
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (recorderEngine.sessionState.value.status == RecordingStatus.RECORDING) {
                    recorderEngine.pauseForInterruption("Recording paused due to an incoming call or audio interruption.")
                }
            }
        }
    }

    private val recorderEngine: AudioRecorderEngine
        get() = (application as StudioRecordApp).container.recorderEngine

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val config = extractConfig(intent)
                val micLabel = intent.getStringExtra(EXTRA_MIC_LABEL) ?: "Built-in Mic"
                showNotificationControls = config.showNotificationControls
                keepRecordingScreenOff = config.keepRecordingScreenOff
                if (keepRecordingScreenOff) acquireWakeLock() else releaseWakeLock()
                requestAudioFocus()
                startForegroundWithNotification(isPaused = false, elapsedMs = 0L)
                val started = recorderEngine.start(config, micLabel)
                if (started) {
                    observeSession()
                } else {
                    stopSelfSafe()
                }
            }
            ACTION_PAUSE -> {
                recorderEngine.pause()
            }
            ACTION_RESUME -> {
                recorderEngine.resume()
            }
            ACTION_STOP -> {
                recorderEngine.stop(discard = false)
            }
            ACTION_DISCARD -> {
                recorderEngine.stop(discard = true)
            }
        }
        return START_NOT_STICKY
    }

    private fun observeSession() {
        stateObserverJob?.cancel()
        stateObserverJob = serviceScope.launch {
            var lastNotificationSecond = -1L
            var lastPaused = false
            recorderEngine.sessionState.collectLatest { state ->
                when (state.status) {
                    RecordingStatus.RECORDING,
                    RecordingStatus.PAUSED -> {
                        val currentSec = state.elapsedMs / 1000L
                        val paused = state.status == RecordingStatus.PAUSED
                        if (currentSec != lastNotificationSecond || paused != lastPaused) {
                            lastNotificationSecond = currentSec
                            lastPaused = paused
                            val manager = getSystemService(NotificationManager::class.java)
                            manager.notify(
                                NOTIFICATION_ID,
                                buildNotification(paused, state.elapsedMs, state.activeFormat.displayName)
                            )
                        }
                    }
                    RecordingStatus.IDLE,
                    RecordingStatus.ERROR -> {
                        stopSelfSafe()
                    }
                    RecordingStatus.SAVING -> Unit
                }
            }
        }
    }

    private fun startForegroundWithNotification(isPaused: Boolean, elapsedMs: Long) {
        val notification = buildNotification(isPaused, elapsedMs, "")
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    private fun buildNotification(
        isPaused: Boolean,
        elapsedMs: Long,
        formatLabel: String
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleAction = if (isPaused) {
            val resumeIntent = Intent(this, RecordingService::class.java).apply {
                action = ACTION_RESUME
            }
            val resumePending = PendingIntent.getService(
                this,
                1,
                resumeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_play,
                getString(R.string.action_resume),
                resumePending
            ).build()
        } else {
            val pauseIntent = Intent(this, RecordingService::class.java).apply {
                action = ACTION_PAUSE
            }
            val pausePending = PendingIntent.getService(
                this,
                2,
                pauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_pause,
                getString(R.string.action_pause),
                pausePending
            ).build()
        }

        val stopIntent = Intent(this, RecordingService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            3,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val timeText = Formatters.formatTimerHms(elapsedMs)
        val subtitle = buildString {
            append(timeText)
            if (formatLabel.isNotBlank()) {
                append(" · ")
                append(formatLabel)
            }
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(
                if (isPaused) getString(R.string.notification_recording_paused)
                else getString(R.string.notification_recording_title)
            )
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(contentPending)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (showNotificationControls) {
            builder.addAction(toggleAction)
            builder.addAction(
                NotificationCompat.Action.Builder(
                    android.R.drawable.ic_delete,
                    getString(R.string.action_stop),
                    stopPending
                ).build()
            )
        }
        return builder.build()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "StudioRecord::RecordingWakeLock"
        )?.apply {
            acquire(6 * 60 * 60 * 1000L) // max 6 hour safety cap
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun requestAudioFocus() {
        val am = audioManager ?: getSystemService(AudioManager::class.java).also { audioManager = it } ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener(focusListener)
                .build()
                .also { focusRequest = it }
            am.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(focusListener)
        }
    }

    private fun stopSelfSafe() {
        stateObserverJob?.cancel()
        stateObserverJob = null
        abandonAudioFocus()
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        abandonAudioFocus()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun extractConfig(intent: Intent): RecordingConfig {
        val formatName = intent.getStringExtra(EXTRA_FORMAT) ?: AudioFormat.M4A.name
        val qualityName = intent.getStringExtra(EXTRA_QUALITY) ?: QualityPreset.STANDARD.name
        return RecordingConfig(
            format = AudioFormat.entries.firstOrNull { it.name == formatName } ?: AudioFormat.M4A,
            qualityPreset = QualityPreset.fromName(qualityName),
            sampleRate = intent.getIntExtra(EXTRA_SAMPLE_RATE, 44100),
            bitrate = intent.getIntExtra(EXTRA_BITRATE, 128000),
            bitDepth = intent.getIntExtra(EXTRA_BIT_DEPTH, 16),
            stereo = intent.getBooleanExtra(EXTRA_STEREO, false),
            micDeviceId = intent.getIntExtra(EXTRA_MIC_ID, -1),
            noiseReduction = intent.getBooleanExtra(EXTRA_NOISE_REDUCTION, false),
            agc = intent.getBooleanExtra(EXTRA_AGC, false),
            namingPrefix = intent.getStringExtra(EXTRA_NAMING_PREFIX) ?: "Take",
            autoNamingEnabled = intent.getBooleanExtra(EXTRA_AUTO_NAMING, true),
            keepRecordingScreenOff = intent.getBooleanExtra(EXTRA_KEEP_SCREEN_OFF, true),
            showNotificationControls = intent.getBooleanExtra(EXTRA_SHOW_NOTIF_CONTROLS, true),
            storageLocation = StorageLocation.entries.firstOrNull {
                it.name == intent.getStringExtra(EXTRA_STORAGE_LOCATION)
            } ?: StorageLocation.INTERNAL_APP,
            customSessionTitle = intent.getStringExtra(EXTRA_CUSTOM_TITLE),
            liveRnnoiseEnabled = intent.getBooleanExtra(EXTRA_LIVE_RNNOISE, false),
            rnnoiseStrength = intent.getFloatExtra(EXTRA_RNNOISE_STRENGTH, 0.72f),
            unprocessedMode = intent.getBooleanExtra(EXTRA_UNPROCESSED_MODE, false),
            performanceMode = com.example.data.model.ProcessingPerformanceMode.entries.firstOrNull {
                it.name == intent.getStringExtra(EXTRA_PERFORMANCE_MODE)
            } ?: com.example.data.model.ProcessingPerformanceMode.BALANCED
        )
    }

    companion object {
        const val CHANNEL_ID = "studio_record_recording_channel"
        const val NOTIFICATION_ID = 1042

        const val ACTION_START = "com.example.action.RECORD_START"
        const val ACTION_PAUSE = "com.example.action.RECORD_PAUSE"
        const val ACTION_RESUME = "com.example.action.RECORD_RESUME"
        const val ACTION_STOP = "com.example.action.RECORD_STOP"
        const val ACTION_DISCARD = "com.example.action.RECORD_DISCARD"

        private const val EXTRA_FORMAT = "extra_format"
        private const val EXTRA_QUALITY = "extra_quality"
        private const val EXTRA_SAMPLE_RATE = "extra_sample_rate"
        private const val EXTRA_BITRATE = "extra_bitrate"
        private const val EXTRA_BIT_DEPTH = "extra_bit_depth"
        private const val EXTRA_STEREO = "extra_stereo"
        private const val EXTRA_MIC_ID = "extra_mic_id"
        private const val EXTRA_NOISE_REDUCTION = "extra_noise_reduction"
        private const val EXTRA_AGC = "extra_agc"
        private const val EXTRA_NAMING_PREFIX = "extra_naming_prefix"
        private const val EXTRA_MIC_LABEL = "extra_mic_label"
        private const val EXTRA_AUTO_NAMING = "extra_auto_naming"
        private const val EXTRA_KEEP_SCREEN_OFF = "extra_keep_screen_off"
        private const val EXTRA_SHOW_NOTIF_CONTROLS = "extra_show_notif_controls"
        private const val EXTRA_STORAGE_LOCATION = "extra_storage_location"
        private const val EXTRA_CUSTOM_TITLE = "extra_custom_title"
        private const val EXTRA_LIVE_RNNOISE = "extra_live_rnnoise"
        private const val EXTRA_RNNOISE_STRENGTH = "extra_rnnoise_strength"
        private const val EXTRA_UNPROCESSED_MODE = "extra_unprocessed_mode"
        private const val EXTRA_PERFORMANCE_MODE = "extra_performance_mode"

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(NotificationManager::class.java) ?: return
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notification_channel_recording),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.notification_channel_recording_desc)
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }

        fun startRecording(context: Context, config: RecordingConfig, micLabel: String) {
            val intent = Intent(context, RecordingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_FORMAT, config.format.name)
                putExtra(EXTRA_QUALITY, config.qualityPreset.name)
                putExtra(EXTRA_SAMPLE_RATE, config.sampleRate)
                putExtra(EXTRA_BITRATE, config.bitrate)
                putExtra(EXTRA_BIT_DEPTH, config.bitDepth)
                putExtra(EXTRA_STEREO, config.stereo)
                putExtra(EXTRA_MIC_ID, config.micDeviceId)
                putExtra(EXTRA_NOISE_REDUCTION, config.noiseReduction)
                putExtra(EXTRA_AGC, config.agc)
                putExtra(EXTRA_NAMING_PREFIX, config.namingPrefix)
                putExtra(EXTRA_AUTO_NAMING, config.autoNamingEnabled)
                putExtra(EXTRA_KEEP_SCREEN_OFF, config.keepRecordingScreenOff)
                putExtra(EXTRA_SHOW_NOTIF_CONTROLS, config.showNotificationControls)
                putExtra(EXTRA_STORAGE_LOCATION, config.storageLocation.name)
                putExtra(EXTRA_CUSTOM_TITLE, config.customSessionTitle)
                putExtra(EXTRA_LIVE_RNNOISE, config.liveRnnoiseEnabled)
                putExtra(EXTRA_RNNOISE_STRENGTH, config.rnnoiseStrength)
                putExtra(EXTRA_UNPROCESSED_MODE, config.unprocessedMode)
                putExtra(EXTRA_PERFORMANCE_MODE, config.performanceMode.name)
                putExtra(EXTRA_MIC_LABEL, micLabel)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, RecordingService::class.java).apply {
                this.action = action
            }
            context.startService(intent)
        }
    }
}
