package com.example

import android.app.Application
import com.example.audio.AudioPlayerEngine
import com.example.audio.AudioRecorderEngine
import com.example.audio.DeviceAudioCapabilities
import com.example.audio.RecordingService
import com.example.data.local.AppDatabase
import com.example.data.local.PreferencesRepository
import com.example.data.model.DeviceCapabilities
import com.example.data.repository.RecordingRepository

class AppContainer(application: Application) {
    val database: AppDatabase = AppDatabase.getInstance(application)
    val recordingRepository: RecordingRepository = RecordingRepository(
        context = application,
        recordingDao = database.recordingDao()
    )
    val preferencesRepository: PreferencesRepository = PreferencesRepository(application)
    val playerEngine: AudioPlayerEngine = AudioPlayerEngine(application)
    val recorderEngine: AudioRecorderEngine = AudioRecorderEngine(
        context = application,
        onRecordingSaved = { entity -> recordingRepository.insert(entity) }
    )
    val deviceCapabilities: DeviceCapabilities by lazy {
        DeviceAudioCapabilities.probe(application)
    }
}

class StudioRecordApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        RecordingService.ensureNotificationChannel(this)
    }
}
