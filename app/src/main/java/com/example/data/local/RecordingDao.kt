package com.example.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RecordingDao {
    @Query("SELECT * FROM recordings ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): RecordingEntity?

    @Query("SELECT DISTINCT folderName FROM recordings ORDER BY folderName ASC")
    fun observeFolders(): Flow<List<String>>

    @Query("SELECT COALESCE(SUM(fileSizeBytes), 0) FROM recordings")
    fun observeTotalSizeBytes(): Flow<Long>

    @Query("SELECT COUNT(*) FROM recordings")
    fun observeCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(recording: RecordingEntity): Long

    @Update
    suspend fun update(recording: RecordingEntity)

    @Delete
    suspend fun delete(recording: RecordingEntity)

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE recordings SET title = :newTitle WHERE id = :id")
    suspend fun rename(id: Long, newTitle: String)

    @Query("UPDATE recordings SET folderName = :folderName WHERE id = :id")
    suspend fun moveToFolder(id: Long, folderName: String)
}
