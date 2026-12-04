package dev.videodownloader.app.service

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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.videodownloader.app.MainActivity
import dev.videodownloader.app.R
import dev.videodownloader.app.VideoDownloaderApp
import dev.videodownloader.app.domain.model.DownloadStatus
import dev.videodownloader.app.domain.model.DownloadTask
import dev.videodownloader.app.domain.model.MediaCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val scheduleMutex = Mutex()
    private val completedNotificationSeq = AtomicInteger(2000)

    private val container get() = (application as VideoDownloaderApp).container
    private val notificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground(buildProgressNotification("準備下載佇列...", -1, 0))

        when (intent?.action) {
            ACTION_CANCEL_TASK -> {
                val taskId = intent.getStringExtra(EXTRA_TASK_ID)
                if (!taskId.isNullOrBlank()) {
                    handleCancelTask(taskId)
                }
            }
            else -> {
                serviceScope.launch { schedulePendingTasks() }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID_FOREGROUND,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID_FOREGROUND, notification)
        }
    }

    private fun handleCancelTask(taskId: String) {
        serviceScope.launch {
            container.extractorEngine.cancelProcess(taskId)
            activeJobs.remove(taskId)?.cancel()
            container.database.downloadDao().markCanceled(taskId)
            cleanupTempDir(taskId)
            schedulePendingTasks()
        }
    }

    private suspend fun schedulePendingTasks() {
        scheduleMutex.withLock {
            val settings = container.settingsRepository.currentSettings()
            val maxConcurrent = settings.maxConcurrentDownloads.coerceIn(1, 3)
            val dao = container.database.downloadDao()
            val queued = dao.getQueuedTasks()

            for (entity in queued) {
                if (activeJobs.size >= maxConcurrent) break
                if (activeJobs.containsKey(entity.id)) continue

                val task = entity.toDomain()
                val job = serviceScope.launch {
                    executeSingleTask(task)
                }
                activeJobs[entity.id] = job
            }

            if (activeJobs.isEmpty() && dao.getQueuedTasks().isEmpty()) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private suspend fun executeSingleTask(initialTask: DownloadTask) {
        val dao = container.database.downloadDao()
        val settings = container.settingsRepository.currentSettings()
        val workDir = File(cacheDir, "downloads/${initialTask.id}")

        try {
            dao.updateProgress(
                id = initialTask.id,
                status = DownloadStatus.FETCHING.name,
                progress = 0f,
                statusLine = "初始化解析引擎..."
            )
            updateForegroundNotification("解析中：${initialTask.title}", -1)

            var lastUpdateMs = 0L
            val files = container.extractorEngine.downloadTask(
                task = initialTask,
                outputDir = workDir,
                useCookies = settings.useCookiesWhenAvailable
            ) { progress, etaSeconds, line ->
                val now = System.currentTimeMillis()
                val isMuxing = line.contains("[Merger]", ignoreCase = true) ||
                    line.contains("ffmpeg", ignoreCase = true)

                if (now - lastUpdateMs >= 350L || isMuxing || progress >= 0.99f) {
                    lastUpdateMs = now
                    val status = if (isMuxing) DownloadStatus.MUXING else DownloadStatus.DOWNLOADING
                    val statusLine = when {
                        isMuxing -> "FFmpeg 合併與封裝中..."
                        etaSeconds > 0 -> "下載中 ${(progress * 100).toInt()}%（剩餘約 ${etaSeconds} 秒）"
                        else -> "下載中 ${(progress * 100).toInt()}%"
                    }
                    serviceScope.launch {
                        dao.updateProgress(
                            id = initialTask.id,
                            status = status.name,
                            progress = progress,
                            statusLine = statusLine
                        )
                    }
                    updateForegroundNotification(
                        title = "${initialTask.title} ($statusLine)",
                        percent = if (isMuxing) -1 else (progress * 100).toInt()
                    )
                }
            }

            if (files.isEmpty()) {
                throw IllegalStateException("找不到下載完成的影片或照片檔案，可能該貼文不含可下載媒體。")
            }

            dao.updateProgress(
                id = initialTask.id,
                status = DownloadStatus.MUXING.name,
                progress = 0.98f,
                statusLine = "寫入系統相簿..."
            )

            val savedResults = files.mapIndexed { index, file ->
                val baseName = if (files.size > 1) {
                    "${initialTask.title}_${index + 1}"
                } else {
                    initialTask.title
                }
                container.mediaStoreSaver.saveToMediaStore(
                    sourceFile = file,
                    desiredBaseName = baseName
                )
            }

            val savedImages = savedResults.count { it.isImage }
            val savedVideos = savedResults.size - savedImages
            val resolvedCategory = when {
                savedVideos > 0 && savedImages > 0 -> MediaCategory.MIXED
                savedImages > 0 -> MediaCategory.PHOTO
                else -> MediaCategory.VIDEO
            }

            val firstSaved = savedResults.first()
            val summaryLine = when {
                savedResults.size > 1 -> {
                    val detail = buildList {
                        if (savedVideos > 0) add("$savedVideos 段影片")
                        if (savedImages > 0) add("$savedImages 張照片")
                    }.joinToString("、")
                    "已完成（共儲存 $detail）"
                }
                firstSaved.isImage -> "已儲存照片至相簿：${firstSaved.displayName}"
                else -> "已儲存影片至相簿：${firstSaved.displayName}"
            }

            dao.markCompleted(
                id = initialTask.id,
                mediaCategory = resolvedCategory.name,
                statusLine = summaryLine,
                mediaStoreUri = firstSaved.uri.toString(),
                savedFileCount = savedResults.size,
                displayName = firstSaved.displayName
            )
            postResultNotification(
                title = "下載完成",
                message = "${initialTask.title}（${savedResults.size} 個檔案）"
            )
        } catch (ce: CancellationException) {
            dao.markCanceled(initialTask.id)
            throw ce
        } catch (e: Exception) {
            val rawMessage = e.message?.trim().orEmpty().ifBlank { "未知下載錯誤" }
            val needsCookie = container.extractorEngine.isLikelyCookieOrRateLimitError(rawMessage)
            val cleanMessage = rawMessage.lineSequence().lastOrNull { it.isNotBlank() } ?: rawMessage
            dao.markFailed(
                id = initialTask.id,
                errorMessage = cleanMessage.take(300),
                needsCookieHint = needsCookie
            )
            postResultNotification(
                title = "下載失敗",
                message = "${initialTask.title}：$cleanMessage"
            )
        } finally {
            cleanupTempDir(initialTask.id)
            activeJobs.remove(initialTask.id)
            schedulePendingTasks()
        }
    }

    private fun cleanupTempDir(taskId: String) {
        runCatching {
            val dir = File(cacheDir, "downloads/$taskId")
            if (dir.exists()) dir.deleteRecursively()
        }
    }

    private fun ensureNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_downloads),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_downloads_desc)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun updateForegroundNotification(title: String, percent: Int) {
        val activeCount = activeJobs.size.coerceAtLeast(1)
        val notification = buildProgressNotification(title, percent, activeCount)
        notificationManager.notify(NOTIFICATION_ID_FOREGROUND, notification)
    }

    private fun buildProgressNotification(contentText: String, percent: Int, activeCount: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(
                if (activeCount > 1) "正在下載 $activeCount 個項目" else "影片下載中"
            )
            .setContentText(contentText)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)

        if (percent in 0..100) {
            builder.setProgress(100, percent, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun postResultNotification(title: String, message: String) {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(message)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(completedNotificationSeq.incrementAndGet(), notification)
    }

    companion object {
        private const val CHANNEL_ID = "video_downloader_tasks"
        private const val NOTIFICATION_ID_FOREGROUND = 1001
        private const val ACTION_ENQUEUE = "dev.videodownloader.app.action.ENQUEUE"
        private const val ACTION_CANCEL_TASK = "dev.videodownloader.app.action.CANCEL_TASK"
        private const val EXTRA_TASK_ID = "extra_task_id"

        fun enqueue(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_ENQUEUE
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancelTask(context: Context, taskId: String) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_CANCEL_TASK
                putExtra(EXTRA_TASK_ID, taskId)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
