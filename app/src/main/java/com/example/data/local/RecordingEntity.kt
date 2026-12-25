package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.model.AudioFormat
import com.example.data.model.QualityPreset
import com.example.data.model.RecordingOrigin

@Entity(tableName = "recordings")
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val filePath: String,
    val format: String,
    val qualityLabel: String,
    val sampleRate: Int,
    val bitrate: Int,
    val bitDepth: Int,
    val channels: Int,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val createdAt: Long = System.currentTimeMillis(),
    val folderName: String = "General",
    val waveformPeaksCsv: String = "",
    val originType: String = RecordingOrigin.ORIGINAL.name,
    val sourceRecordingId: Long? = null,
    val processingSummary: String = ""
) {
    val audioFormat: AudioFormat
        get() = AudioFormat.fromExtension(format)

    val qualityPreset: QualityPreset
        get() = QualityPreset.fromName(qualityLabel)

    val origin: RecordingOrigin
        get() = RecordingOrigin.fromName(originType)

    val waveformPeaks: List<Float>
        get() = if (waveformPeaksCsv.isBlank()) {
            emptyList()
        } else {
            waveformPeaksCsv.split(',')
                .mapNotNull { it.toFloatOrNull()?.coerceIn(0f, 1f) }
        }
}
