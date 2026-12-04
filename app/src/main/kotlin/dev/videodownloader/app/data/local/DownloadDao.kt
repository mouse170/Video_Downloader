package dev.videodownloader.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {

    @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM download_tasks WHERE status IN ('QUEUED', 'FETCHING', 'DOWNLOADING', 'MUXING') ORDER BY createdAt ASC")
    fun observeActive(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM download_tasks WHERE status IN ('COMPLETED', 'FAILED', 'CANCELED') ORDER BY updatedAt DESC")
    fun observeHistory(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM download_tasks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DownloadEntity?

    @Query("SELECT * FROM download_tasks WHERE status = 'QUEUED' ORDER BY createdAt ASC")
    suspend fun getQueuedTasks(): List<DownloadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DownloadEntity)

    @Query("UPDATE download_tasks SET status = :status, progress = :progress, statusLine = :statusLine, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateProgress(
        id: String,
        status: String,
        progress: Float,
        statusLine: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE download_tasks SET title = :title, uploader = :uploader, thumbnailUrl = :thumbnailUrl, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateMetadata(
        id: String,
        title: String,
        uploader: String?,
        thumbnailUrl: String?,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE download_tasks SET status = 'COMPLETED', progress = 1.0, mediaCategory = :mediaCategory, statusLine = :statusLine, mediaStoreUri = :mediaStoreUri, savedFileCount = :savedFileCount, displayName = :displayName, errorMessage = NULL, needsCookieHint = 0, updatedAt = :updatedAt WHERE id = :id")
    suspend fun markCompleted(
        id: String,
        mediaCategory: String,
        statusLine: String,
        mediaStoreUri: String?,
        savedFileCount: Int,
        displayName: String?,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE download_tasks SET status = 'FAILED', statusLine = '下載失敗', errorMessage = :errorMessage, needsCookieHint = :needsCookieHint, updatedAt = :updatedAt WHERE id = :id")
    suspend fun markFailed(
        id: String,
        errorMessage: String,
        needsCookieHint: Boolean,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE download_tasks SET status = 'CANCELED', statusLine = '已取消', updatedAt = :updatedAt WHERE id = :id")
    suspend fun markCanceled(
        id: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE download_tasks SET status = 'FAILED', statusLine = '上次執行中斷，可重試', errorMessage = '背景下載意外中斷，請點擊重試', updatedAt = :updatedAt WHERE status IN ('QUEUED', 'FETCHING', 'DOWNLOADING', 'MUXING')")
    suspend fun recoverInterruptedTasks(updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM download_tasks WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM download_tasks WHERE status IN ('COMPLETED', 'FAILED', 'CANCELED')")
    suspend fun clearHistory()
}
