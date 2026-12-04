package dev.videodownloader.app.data

import android.content.Context
import dev.videodownloader.app.data.local.DownloadDao
import dev.videodownloader.app.data.local.DownloadEntity
import dev.videodownloader.app.domain.model.AudioFormat
import dev.videodownloader.app.domain.model.DownloadMode
import dev.videodownloader.app.domain.model.DownloadStatus
import dev.videodownloader.app.domain.model.DownloadTask
import dev.videodownloader.app.domain.model.MediaProbeResult
import dev.videodownloader.app.domain.model.UrlParser
import dev.videodownloader.app.domain.model.VideoQualityPreset
import dev.videodownloader.app.service.DownloadForegroundService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

class DownloadRepository(
    private val context: Context,
    private val dao: DownloadDao
) {
    val activeTasks: Flow<List<DownloadTask>> = dao.observeActive().map { list ->
        list.map { it.toDomain() }
    }

    val historyTasks: Flow<List<DownloadTask>> = dao.observeHistory().map { list ->
        list.map { it.toDomain() }
    }

    suspend fun enqueueDownload(
        url: String,
        probe: MediaProbeResult?,
        mode: DownloadMode,
        qualityPreset: VideoQualityPreset,
        audioFormat: AudioFormat,
        selectedFormatId: String? = null
    ): String {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val platform = probe?.platform ?: UrlParser.detectPlatform(url)
        val title = probe?.title ?: "${platform.displayName} 影片"

        val entity = DownloadEntity(
            id = id,
            sourceUrl = url,
            platform = platform.name,
            title = title,
            uploader = probe?.uploader,
            thumbnailUrl = probe?.thumbnailUrl,
            mode = mode.name,
            qualityPreset = qualityPreset.name,
            audioFormat = audioFormat.name,
            selectedFormatId = selectedFormatId,
            status = DownloadStatus.QUEUED.name,
            progress = 0f,
            statusLine = "等待下載佇列...",
            mediaStoreUri = null,
            savedFileCount = 0,
            displayName = null,
            errorMessage = null,
            needsCookieHint = false,
            createdAt = now,
            updatedAt = now
        )

        dao.upsert(entity)
        DownloadForegroundService.enqueue(context)
        return id
    }

    suspend fun retryTask(taskId: String) {
        val existing = dao.getById(taskId) ?: return
        val reset = existing.copy(
            status = DownloadStatus.QUEUED.name,
            progress = 0f,
            statusLine = "重新排隊中...",
            errorMessage = null,
            needsCookieHint = false,
            updatedAt = System.currentTimeMillis()
        )
        dao.upsert(reset)
        DownloadForegroundService.enqueue(context)
    }

    fun cancelTask(taskId: String) {
        DownloadForegroundService.cancelTask(context, taskId)
    }

    suspend fun deleteTask(taskId: String) {
        dao.deleteById(taskId)
    }

    suspend fun clearHistory() {
        dao.clearHistory()
    }
}
