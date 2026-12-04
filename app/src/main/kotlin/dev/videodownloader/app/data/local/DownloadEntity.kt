package dev.videodownloader.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import dev.videodownloader.app.domain.model.AudioFormat
import dev.videodownloader.app.domain.model.DownloadMode
import dev.videodownloader.app.domain.model.DownloadStatus
import dev.videodownloader.app.domain.model.DownloadTask
import dev.videodownloader.app.domain.model.Platform
import dev.videodownloader.app.domain.model.VideoQualityPreset

@Entity(tableName = "download_tasks")
data class DownloadEntity(
    @PrimaryKey val id: String,
    val sourceUrl: String,
    val platform: String,
    val title: String,
    val uploader: String?,
    val thumbnailUrl: String?,
    val mode: String,
    val qualityPreset: String,
    val audioFormat: String,
    val selectedFormatId: String?,
    val status: String,
    val progress: Float,
    val statusLine: String,
    val mediaStoreUri: String?,
    val savedFileCount: Int,
    val displayName: String?,
    val errorMessage: String?,
    val needsCookieHint: Boolean,
    val createdAt: Long,
    val updatedAt: Long
) {
    fun toDomain(): DownloadTask = DownloadTask(
        id = id,
        sourceUrl = sourceUrl,
        platform = runCatching { Platform.valueOf(platform) }.getOrDefault(Platform.OTHER),
        title = title,
        uploader = uploader,
        thumbnailUrl = thumbnailUrl,
        mode = runCatching { DownloadMode.valueOf(mode) }.getOrDefault(DownloadMode.VIDEO),
        qualityPreset = runCatching { VideoQualityPreset.valueOf(qualityPreset) }.getOrDefault(VideoQualityPreset.P1080),
        audioFormat = runCatching { AudioFormat.valueOf(audioFormat) }.getOrDefault(AudioFormat.M4A),
        selectedFormatId = selectedFormatId,
        status = runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.FAILED),
        progress = progress,
        statusLine = statusLine,
        mediaStoreUri = mediaStoreUri,
        savedFileCount = savedFileCount,
        displayName = displayName,
        errorMessage = errorMessage,
        needsCookieHint = needsCookieHint,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    companion object {
        fun fromDomain(task: DownloadTask): DownloadEntity = DownloadEntity(
            id = task.id,
            sourceUrl = task.sourceUrl,
            platform = task.platform.name,
            title = task.title,
            uploader = task.uploader,
            thumbnailUrl = task.thumbnailUrl,
            mode = task.mode.name,
            qualityPreset = task.qualityPreset.name,
            audioFormat = task.audioFormat.name,
            selectedFormatId = task.selectedFormatId,
            status = task.status.name,
            progress = task.progress,
            statusLine = task.statusLine,
            mediaStoreUri = task.mediaStoreUri,
            savedFileCount = task.savedFileCount,
            displayName = task.displayName,
            errorMessage = task.errorMessage,
            needsCookieHint = task.needsCookieHint,
            createdAt = task.createdAt,
            updatedAt = task.updatedAt
        )
    }
}
