package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.RecordingEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `app name matches Studio Record`() {
        assertEquals("Studio Record", context.getString(R.string.app_name))
    }

    @Test
    fun `room persists insert rename move folder and delete`() = runBlocking {
        val dao = db.recordingDao()
        val id = dao.insert(
            RecordingEntity(
                title = "Initial Take",
                filePath = "/tmp/test.wav",
                format = "wav",
                qualityLabel = "STUDIO",
                sampleRate = 48000,
                bitrate = 1536000,
                bitDepth = 16,
                channels = 2,
                durationMs = 12000L,
                fileSizeBytes = 2304044L,
                folderName = "General",
                waveformPeaksCsv = "0.1,0.4,0.8,0.3"
            )
        )

        var list = dao.observeAll().first()
        assertEquals(1, list.size)
        assertEquals("Initial Take", list.first().title)
        assertEquals(4, list.first().waveformPeaks.size)

        dao.rename(id, "Vocal Master")
        dao.moveToFolder(id, "Music")
        list = dao.observeAll().first()
        assertEquals("Vocal Master", list.first().title)
        assertEquals("Music", list.first().folderName)
        assertEquals(listOf("Music"), dao.observeFolders().first())

        dao.deleteById(id)
        assertTrue(dao.observeAll().first().isEmpty())
        assertEquals(0L, dao.observeTotalSizeBytes().first())
    }

    @Test
    fun `enhanced recording copy keeps original intact with origin metadata`() = runBlocking {
        val dao = db.recordingDao()
        val origId = dao.insert(
            RecordingEntity(
                title = "Interview Raw",
                filePath = "/tmp/orig.wav",
                format = "wav",
                qualityLabel = "HIGH",
                sampleRate = 48000,
                bitrate = 768000,
                bitDepth = 16,
                channels = 1,
                durationMs = 5000L,
                fileSizeBytes = 480044L,
                originType = "ORIGINAL"
            )
        )
        dao.insert(
            RecordingEntity(
                title = "Interview Raw (Enhanced)",
                filePath = "/tmp/enhanced.mp3",
                format = "mp3",
                qualityLabel = "HIGH",
                sampleRate = 48000,
                bitrate = 192000,
                bitDepth = 16,
                channels = 1,
                durationMs = 5000L,
                fileSizeBytes = 120000L,
                originType = "ENHANCED",
                sourceRecordingId = origId,
                processingSummary = "RNNoise 75% · Voice EQ"
            )
        )

        val rows = dao.observeAll().first()
        assertEquals(2, rows.size)
        val enhanced = rows.first { it.originType == "ENHANCED" }
        val original = rows.first { it.id == origId }
        assertEquals("/tmp/orig.wav", original.filePath)
        assertEquals(origId, enhanced.sourceRecordingId)
        assertEquals("RNNoise 75% · Voice EQ", enhanced.processingSummary)
    }

    @Test
    fun `bundled licenses asset includes FFmpeg LGPL and RNNoise BSD notices`() {
        val text = context.assets.open("licenses.txt").bufferedReader().use { it.readText() }
        assertTrue(text.contains("FFmpeg", ignoreCase = true))
        assertTrue(text.contains("LGPL", ignoreCase = true))
        assertTrue(text.contains("RNNoise", ignoreCase = true))
        assertTrue(text.contains("BSD", ignoreCase = true))
    }
}
