package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AppThemeMode
import com.example.data.model.AudioFormat
import com.example.data.model.AudioPreferences
import com.example.data.model.NoiseReductionPreset
import com.example.data.model.ProcessingPerformanceMode
import com.example.data.model.QualityPreset
import com.example.data.model.StorageLocation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.studioDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "studio_record_preferences"
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val DEFAULT_FORMAT = stringPreferencesKey("default_format")
        val DEFAULT_QUALITY = stringPreferencesKey("default_quality")
        val USE_CUSTOM_ADVANCED = booleanPreferencesKey("use_custom_advanced")
        val CUSTOM_SAMPLE_RATE = intPreferencesKey("custom_sample_rate")
        val CUSTOM_BITRATE = intPreferencesKey("custom_bitrate")
        val CUSTOM_BIT_DEPTH = intPreferencesKey("custom_bit_depth")
        val CUSTOM_STEREO = booleanPreferencesKey("custom_stereo")
        val SELECTED_MIC_ID = intPreferencesKey("selected_mic_id")
        val NOISE_REDUCTION = booleanPreferencesKey("noise_reduction")
        val AGC = booleanPreferencesKey("agc")
        val NAMING_PREFIX = stringPreferencesKey("naming_prefix")
        val AUTO_NAMING = booleanPreferencesKey("auto_naming_enabled")
        val KEEP_RECORDING_SCREEN_OFF = booleanPreferencesKey("keep_recording_screen_off")
        val PREVENT_SCREEN_SLEEP = booleanPreferencesKey("prevent_screen_sleep")
        val SHOW_NOTIFICATION_CONTROLS = booleanPreferencesKey("show_notification_controls")
        val STORAGE_LOCATION = stringPreferencesKey("storage_location")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val AI_NOISE_REDUCTION = booleanPreferencesKey("ai_noise_reduction_enabled")
        val NOISE_REDUCTION_PRESET = stringPreferencesKey("noise_reduction_preset")
        val DEFAULT_NOISE_STRENGTH = stringPreferencesKey("default_noise_strength")
        val LIVE_NOISE_REDUCTION = booleanPreferencesKey("live_noise_reduction_enabled")
        val UNPROCESSED_MODE = booleanPreferencesKey("unprocessed_mode_enabled")
        val DEFAULT_EXPORT_FORMAT = stringPreferencesKey("default_export_format")
        val DEFAULT_EXPORT_QUALITY = stringPreferencesKey("default_export_quality")
        val PERFORMANCE_MODE = stringPreferencesKey("processing_performance_mode")
    }

    val preferencesFlow: Flow<AudioPreferences> = context.studioDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val formatName = prefs[Keys.DEFAULT_FORMAT] ?: AudioFormat.M4A.name
            val qualityName = prefs[Keys.DEFAULT_QUALITY] ?: QualityPreset.STANDARD.name
            val themeName = prefs[Keys.THEME_MODE] ?: AppThemeMode.DARK.name
            val storageName = prefs[Keys.STORAGE_LOCATION] ?: StorageLocation.INTERNAL_APP.name
            val exportFmtName = prefs[Keys.DEFAULT_EXPORT_FORMAT] ?: AudioFormat.MP3.name
            val exportQualName = prefs[Keys.DEFAULT_EXPORT_QUALITY] ?: QualityPreset.HIGH.name
            val perfModeName = prefs[Keys.PERFORMANCE_MODE] ?: ProcessingPerformanceMode.BALANCED.name
            val presetName = prefs[Keys.NOISE_REDUCTION_PRESET]
            val parsedPreset = NoiseReductionPreset.fromName(presetName)
            val strength = prefs[Keys.DEFAULT_NOISE_STRENGTH]?.toFloatOrNull()?.coerceIn(0f, 1f)
                ?: parsedPreset.strength
            val effectivePreset = if (presetName != null) parsedPreset else NoiseReductionPreset.nearestTo(strength)
            AudioPreferences(
                defaultFormat = AudioFormat.entries.firstOrNull { it.name == formatName } ?: AudioFormat.M4A,
                defaultQuality = QualityPreset.fromName(qualityName),
                useCustomAdvanced = prefs[Keys.USE_CUSTOM_ADVANCED] ?: false,
                customSampleRate = prefs[Keys.CUSTOM_SAMPLE_RATE] ?: 44100,
                customBitrate = prefs[Keys.CUSTOM_BITRATE] ?: 128000,
                customBitDepth = prefs[Keys.CUSTOM_BIT_DEPTH] ?: 16,
                customStereo = prefs[Keys.CUSTOM_STEREO] ?: false,
                selectedMicId = prefs[Keys.SELECTED_MIC_ID] ?: -1,
                noiseReductionEnabled = prefs[Keys.NOISE_REDUCTION] ?: false,
                agcEnabled = prefs[Keys.AGC] ?: false,
                unprocessedModeEnabled = prefs[Keys.UNPROCESSED_MODE] ?: false,
                namingPrefix = prefs[Keys.NAMING_PREFIX]?.ifBlank { "Take" } ?: "Take",
                autoNamingEnabled = prefs[Keys.AUTO_NAMING] ?: true,
                keepRecordingScreenOff = prefs[Keys.KEEP_RECORDING_SCREEN_OFF] ?: true,
                preventScreenSleep = prefs[Keys.PREVENT_SCREEN_SLEEP] ?: false,
                showNotificationControls = prefs[Keys.SHOW_NOTIFICATION_CONTROLS] ?: true,
                storageLocation = StorageLocation.entries.firstOrNull { it.name == storageName }
                    ?: StorageLocation.INTERNAL_APP,
                themeMode = AppThemeMode.entries.firstOrNull { it.name == themeName } ?: AppThemeMode.DARK,
                aiNoiseReductionEnabled = prefs[Keys.AI_NOISE_REDUCTION] ?: false,
                noiseReductionPreset = effectivePreset,
                defaultNoiseStrength = strength,
                liveNoiseReductionEnabled = prefs[Keys.LIVE_NOISE_REDUCTION] ?: false,
                defaultExportFormat = AudioFormat.entries.firstOrNull { it.name == exportFmtName }
                    ?: AudioFormat.MP3,
                defaultExportQuality = QualityPreset.fromName(exportQualName),
                processingPerformanceMode = ProcessingPerformanceMode.entries.firstOrNull {
                    it.name == perfModeName
                } ?: ProcessingPerformanceMode.BALANCED
            )
        }

    suspend fun setDefaultFormat(format: AudioFormat) {
        context.studioDataStore.edit { it[Keys.DEFAULT_FORMAT] = format.name }
    }

    suspend fun setDefaultQuality(preset: QualityPreset) {
        context.studioDataStore.edit {
            it[Keys.DEFAULT_QUALITY] = preset.name
            it[Keys.USE_CUSTOM_ADVANCED] = false
            it[Keys.CUSTOM_SAMPLE_RATE] = preset.sampleRate
            it[Keys.CUSTOM_BITRATE] = preset.bitrate
            it[Keys.CUSTOM_BIT_DEPTH] = preset.bitDepth
            it[Keys.CUSTOM_STEREO] = preset.stereo
        }
    }

    suspend fun setUseCustomAdvanced(enabled: Boolean) {
        context.studioDataStore.edit { it[Keys.USE_CUSTOM_ADVANCED] = enabled }
    }

    suspend fun setSampleRate(sampleRate: Int) {
        context.studioDataStore.edit {
            it[Keys.USE_CUSTOM_ADVANCED] = true
            it[Keys.CUSTOM_SAMPLE_RATE] = sampleRate
        }
    }

    suspend fun setBitrate(bitrate: Int) {
        context.studioDataStore.edit {
            it[Keys.USE_CUSTOM_ADVANCED] = true
            it[Keys.CUSTOM_BITRATE] = bitrate
        }
    }

    suspend fun setBitDepth(bitDepth: Int) {
        context.studioDataStore.edit {
            it[Keys.USE_CUSTOM_ADVANCED] = true
            it[Keys.CUSTOM_BIT_DEPTH] = bitDepth
        }
    }

    suspend fun setStereo(stereo: Boolean) {
        context.studioDataStore.edit {
            it[Keys.USE_CUSTOM_ADVANCED] = true
            it[Keys.CUSTOM_STEREO] = stereo
        }
    }

    suspend fun setSelectedMicId(micId: Int) {
        context.studioDataStore.edit { it[Keys.SELECTED_MIC_ID] = micId }
    }

    suspend fun setNoiseReduction(enabled: Boolean) {
        context.studioDataStore.edit { it[Keys.NOISE_REDUCTION] = enabled }
    }

    suspend fun setAgc(enabled: Boolean) {
        context.studioDataStore.edit { it[Keys.AGC] = enabled }
    }

    suspend fun setNamingPrefix(prefix: String) {
        val cleaned = prefix.trim().replace(Regex("[^A-Za-z0-9_\\- ]"), "").ifBlank { "Take" }.take(24)
        context.studioDataStore.edit { it[Keys.NAMING_PREFIX] = cleaned }
    }

    suspend fun setAutoNamingEnabled(enabled: Boolean) {
        context.studioDataStore.edit { it[Keys.AUTO_NAMING] = enabled }
    }

    suspend fun setKeepRecordingScreenOff(enabled: Boolean) {
        context.studioDataStore.edit { it[Keys.KEEP_RECORDING_SCREEN_OFF] = enabled }
    }

    suspend fun setPreventScreenSleep(enabled: Boolean) {
        context.studioDataStore.edit { it[Keys.PREVENT_SCREEN_SLEEP] = enabled }
    }

    suspend fun setShowNotificationControls(enabled: Boolean) {
        context.studioDataStore.edit { it[Keys.SHOW_NOTIFICATION_CONTROLS] = enabled }
    }

    suspend fun setStorageLocation(location: StorageLocation) {
        context.studioDataStore.edit { it[Keys.STORAGE_LOCATION] = location.name }
    }

    suspend fun setThemeMode(themeMode: AppThemeMode) {
        context.studioDataStore.edit { it[Keys.THEME_MODE] = themeMode.name }
    }

    suspend fun setAiNoiseReductionEnabled(enabled: Boolean) {
        context.studioDataStore.edit {
            it[Keys.AI_NOISE_REDUCTION] = enabled
            if (!enabled) {
                it[Keys.LIVE_NOISE_REDUCTION] = false
            }
        }
    }

    suspend fun setNoiseReductionPreset(preset: NoiseReductionPreset) {
        context.studioDataStore.edit {
            it[Keys.NOISE_REDUCTION_PRESET] = preset.name
            it[Keys.DEFAULT_NOISE_STRENGTH] = preset.strength.toString()
        }
    }

    suspend fun setDefaultNoiseStrength(strength: Float) {
        val clamped = strength.coerceIn(0f, 1f)
        val nearest = NoiseReductionPreset.nearestTo(clamped)
        context.studioDataStore.edit {
            it[Keys.DEFAULT_NOISE_STRENGTH] = clamped.toString()
            it[Keys.NOISE_REDUCTION_PRESET] = nearest.name
        }
    }

    suspend fun setLiveNoiseReductionEnabled(enabled: Boolean) {
        context.studioDataStore.edit {
            it[Keys.LIVE_NOISE_REDUCTION] = enabled
            if (enabled) {
                it[Keys.AI_NOISE_REDUCTION] = true
                it[Keys.UNPROCESSED_MODE] = false
            }
        }
    }

    suspend fun setUnprocessedModeEnabled(enabled: Boolean) {
        context.studioDataStore.edit {
            it[Keys.UNPROCESSED_MODE] = enabled
            if (enabled) {
                it[Keys.NOISE_REDUCTION] = false
                it[Keys.AGC] = false
                it[Keys.LIVE_NOISE_REDUCTION] = false
            }
        }
    }

    suspend fun setDefaultExportFormat(format: AudioFormat) {
        context.studioDataStore.edit { it[Keys.DEFAULT_EXPORT_FORMAT] = format.name }
    }

    suspend fun setDefaultExportQuality(quality: QualityPreset) {
        context.studioDataStore.edit { it[Keys.DEFAULT_EXPORT_QUALITY] = quality.name }
    }

    suspend fun setProcessingPerformanceMode(mode: ProcessingPerformanceMode) {
        context.studioDataStore.edit { it[Keys.PERFORMANCE_MODE] = mode.name }
    }
}
