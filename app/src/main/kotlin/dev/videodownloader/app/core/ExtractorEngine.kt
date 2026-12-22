package dev.videodownloader.app.core

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import dev.videodownloader.app.domain.model.DownloadTask
import dev.videodownloader.app.domain.model.MediaCategory
import dev.videodownloader.app.domain.model.MediaFormatOption
import dev.videodownloader.app.domain.model.MediaProbeResult
import dev.videodownloader.app.domain.model.Platform
import dev.videodownloader.app.domain.model.UrlParser
import dev.videodownloader.app.domain.model.VideoQualityPreset
import dev.videodownloader.app.domain.model.YtdlpChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class ExtractorEngine(
    private val context: Context,
    private val cookieStore: CookieStore
) {
    private val metaExtractor = ThreadsExtractor(cookieStore)
    private val facebookExtractor = FacebookExtractor(cookieStore)
    private val initMutex = Mutex()
    @Volatile
    private var initialized = false

    suspend fun ensureInitialized() {
        if (initialized) return
        initMutex.withLock {
            if (initialized) return
            withContext(Dispatchers.IO) {
                YoutubeDL.getInstance().init(context.applicationContext)
                FFmpeg.getInstance().init(context.applicationContext)
                initialized = true
            }
        }
    }

    suspend fun getVersion(): String = withContext(Dispatchers.IO) {
        ensureInitialized()
        YoutubeDL.getInstance().version(context.applicationContext) ?: "未知版本"
    }

    suspend fun updateCore(channel: YtdlpChannel): YoutubeDL.UpdateStatus? = withContext(Dispatchers.IO) {
        ensureInitialized()
        val updateChannel = when (channel) {
            YtdlpChannel.STABLE -> YoutubeDL.UpdateChannel.STABLE
            YtdlpChannel.NIGHTLY -> YoutubeDL.UpdateChannel.NIGHTLY
        }
        YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext, updateChannel)
    }

    suspend fun probeUrl(url: String, useCookies: Boolean): MediaProbeResult = withContext(Dispatchers.IO) {
        val platform = UrlParser.detectPlatform(url)
        val isIgReel = UrlParser.isInstagramReel(url)

        // Threads and Instagram /p/ posts (photos + mixed carousels) are strictly handled by native Meta extractor
        if (platform == Platform.THREADS || (platform == Platform.INSTAGRAM && !isIgReel)) {
            return@withContext metaExtractor.probe(url, useCookies)
        }

        // Facebook explicit photo/album links: probe with native FacebookExtractor first
        if (platform == Platform.FACEBOOK && FacebookExtractor.isLikelyPhotoPostUrl(url)) {
            val fbPhotoProbe = runCatching { facebookExtractor.probe(url, useCookies) }
            if (fbPhotoProbe.isSuccess) {
                return@withContext fbPhotoProbe.getOrThrow()
            }
        }

        // Instagram Reels: try native video-only Meta extractor first; fall back to yt-dlp video extractor only if needed
        var metaReelError: Throwable? = null
        if (platform == Platform.INSTAGRAM && isIgReel) {
            val metaReelProbe = runCatching { metaExtractor.probe(url, useCookies) }
            if (metaReelProbe.isSuccess) {
                return@withContext metaReelProbe.getOrThrow()
            }
            metaReelError = metaReelProbe.exceptionOrNull()
        }

        ensureInitialized()

        val executeProbe: suspend (File?) -> MediaProbeResult = { cookieFile ->
            val request = YoutubeDLRequest(url).apply {
                addOption("--no-warnings")
                if (platform == Platform.YOUTUBE) {
                    addOption("--no-playlist")
                }
                if (cookieFile != null && (platform == Platform.INSTAGRAM || platform == Platform.FACEBOOK)) {
                    addOption("--cookies", cookieFile.absolutePath)
                }
            }

            val info = YoutubeDL.getInstance().getInfo(request)
            val title = info.title?.takeIf { it.isNotBlank() } ?: "${platform.displayName} 影片"
            val uploader = info.uploader?.takeIf { it.isNotBlank() }
            val thumbnail = info.thumbnail?.takeIf { it.isNotBlank() }
            val duration = info.duration.takeIf { it > 0 }?.toLong()

            val videoHeights = info.formats
                ?.mapNotNull { format ->
                    val h = format.height
                    if (h > 0) h else null
                }
                ?.distinct()
                ?.sortedDescending()
                .orEmpty()

            MediaProbeResult(
                url = url,
                platform = platform,
                title = title,
                uploader = uploader,
                thumbnailUrl = thumbnail,
                durationSeconds = duration,
                mediaCategory = MediaCategory.VIDEO,
                videoCount = 1,
                photoCount = 0,
                formatOptions = buildVideoFormatOptions(videoHeights)
            )
        }

        val ytdlpResult = runCatching {
            if (useCookies) {
                cookieStore.withTempCookieFile { cookieFile -> executeProbe(cookieFile) }
            } else {
                executeProbe(null)
            }
        }

        if (ytdlpResult.isSuccess) {
            return@withContext ytdlpResult.getOrThrow()
        }

        if (platform == Platform.FACEBOOK) {
            val fbFallback = runCatching { facebookExtractor.probe(url, useCookies) }
            if (fbFallback.isSuccess) {
                return@withContext fbFallback.getOrThrow()
            }
            throw fbFallback.exceptionOrNull()
                ?: IllegalStateException("無法解析此 Facebook 影片或照片，若為限友或私密內容請登入 Facebook Cookie 後重試。")
        }

        if (platform == Platform.INSTAGRAM) {
            val detail = metaReelError?.message?.takeIf { it.isNotBlank() }
                ?: ytdlpResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
            val suffix = if (detail != null) "\n原因：$detail" else ""
            throw IllegalStateException("無法解析此 Instagram Reels 影片，請確認該 Reels 為公開或於設定頁登入 Instagram Cookie 後重試（login required）。$suffix")
        }

        throw ytdlpResult.exceptionOrNull()!!
    }

    suspend fun downloadTask(
        task: DownloadTask,
        outputDir: File,
        useCookies: Boolean,
        onProgress: (progress: Float, etaSeconds: Long, line: String) -> Unit
    ): List<File> = withContext(Dispatchers.IO) {
        if (!outputDir.exists()) outputDir.mkdirs()

        val isIgReel = UrlParser.isInstagramReel(task.sourceUrl)

        // Strictly route Threads & Instagram /p/ posts & explicit photo/carousel selections to native Meta extractor
        if (task.platform == Platform.THREADS ||
            (task.platform == Platform.INSTAGRAM && !isIgReel) ||
            task.mediaCategory == MediaCategory.PHOTO ||
            task.mediaCategory == MediaCategory.MIXED ||
            task.selectedFormatId == ThreadsExtractor.FORMAT_PHOTOS_ONLY ||
            task.selectedFormatId == ThreadsExtractor.FORMAT_VIDEOS_ONLY ||
            task.selectedFormatId?.startsWith(ThreadsExtractor.FORMAT_INDICES_PREFIX) == true
        ) {
            val resolved = metaExtractor.resolvePost(task.sourceUrl, useCookies)
            return@withContext metaExtractor.downloadMedia(
                taskId = task.id,
                resolved = resolved,
                outputDir = outputDir,
                filterFormatId = task.selectedFormatId,
                onProgress = onProgress
            )
        }

        if (task.platform == Platform.FACEBOOK &&
            (FacebookExtractor.isLikelyPhotoPostUrl(task.sourceUrl) ||
                task.mediaCategory == MediaCategory.PHOTO ||
                task.mediaCategory == MediaCategory.MIXED ||
                task.selectedFormatId == FacebookExtractor.FORMAT_FB_NATIVE ||
                task.selectedFormatId?.startsWith(ThreadsExtractor.FORMAT_INDICES_PREFIX) == true)
        ) {
            val resolved = facebookExtractor.resolvePost(task.sourceUrl, useCookies)
            return@withContext facebookExtractor.downloadMedia(
                taskId = task.id,
                resolved = resolved,
                outputDir = outputDir,
                filterFormatId = task.selectedFormatId,
                onProgress = onProgress
            )
        }

        // Instagram Reels: try native video-only Meta extractor first before yt-dlp fallback
        var nativeMetaAttempted = false
        if (task.platform == Platform.INSTAGRAM && isIgReel) {
            nativeMetaAttempted = true
            val nativeAttempt = runCatching {
                val resolved = metaExtractor.resolvePost(task.sourceUrl, useCookies)
                metaExtractor.downloadMedia(
                    taskId = task.id,
                    resolved = resolved,
                    outputDir = outputDir,
                    filterFormatId = task.selectedFormatId,
                    onProgress = onProgress
                )
            }
            if (nativeAttempt.isSuccess && nativeAttempt.getOrDefault(emptyList()).isNotEmpty()) {
                return@withContext nativeAttempt.getOrThrow()
            }
        }

        ensureInitialized()

        val runYtdlp: suspend (File?) -> List<File> = { cookieFile ->
            val request = YoutubeDLRequest(task.sourceUrl).apply {
                addOption("-o", File(outputDir, "%(autonumber)02d_%(title).60B [%(id)s].%(ext)s").absolutePath)
                addOption("--no-mtime")
                addOption("--restrict-filenames")
                addOption("--newline")

                if (task.platform == Platform.YOUTUBE) {
                    addOption("--no-playlist")
                }

                if (cookieFile != null && (task.platform == Platform.INSTAGRAM || task.platform == Platform.FACEBOOK)) {
                    addOption("--cookies", cookieFile.absolutePath)
                }

                val formatSelector = when {
                    !task.selectedFormatId.isNullOrBlank() -> task.selectedFormatId
                    task.qualityPreset.maxHeight != null -> {
                        val h = task.qualityPreset.maxHeight
                        "bestvideo[height<=$h][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=$h]+bestaudio/best[height<=$h]/best"
                    }
                    else -> "bestvideo+bestaudio/best"
                }
                addOption("-f", formatSelector)
                addOption("--merge-output-format", "mp4")
            }

            YoutubeDL.getInstance().execute(request, task.id) { progress, etaInSeconds, line ->
                val normalized = (progress / 100f).coerceIn(0f, 1f)
                onProgress(normalized, etaInSeconds, line.orEmpty())
            }

            outputDir.listFiles()
                ?.filter { it.isFile && it.length() > 0L && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                ?.sortedBy { it.name }
                .orEmpty()
        }

        val ytdlpAttempt = runCatching {
            if (useCookies) {
                cookieStore.withTempCookieFile { cookieFile -> runYtdlp(cookieFile) }
            } else {
                runYtdlp(null)
            }
        }

        if (ytdlpAttempt.isSuccess && ytdlpAttempt.getOrDefault(emptyList()).isNotEmpty()) {
            return@withContext ytdlpAttempt.getOrThrow()
        }

        if (task.platform == Platform.FACEBOOK) {
            val fbAttempt = runCatching {
                val resolved = facebookExtractor.resolvePost(task.sourceUrl, useCookies)
                facebookExtractor.downloadMedia(
                    taskId = task.id,
                    resolved = resolved,
                    outputDir = outputDir,
                    filterFormatId = task.selectedFormatId,
                    onProgress = onProgress
                )
            }
            if (fbAttempt.isSuccess && fbAttempt.getOrDefault(emptyList()).isNotEmpty()) {
                return@withContext fbAttempt.getOrThrow()
            }
            throw fbAttempt.exceptionOrNull()
                ?: ytdlpAttempt.exceptionOrNull()
                ?: IllegalStateException("無法下載此 Facebook 影片或照片。")
        }

        // If Instagram post is photo-only or yt-dlp failed to find a video (and native wasn't already tried), fall back to Meta media extractor
        if (task.platform == Platform.INSTAGRAM && !nativeMetaAttempted) {
            val fallback = runCatching {
                val resolved = metaExtractor.resolvePost(task.sourceUrl, useCookies)
                metaExtractor.downloadMedia(
                    taskId = task.id,
                    resolved = resolved,
                    outputDir = outputDir,
                    filterFormatId = task.selectedFormatId,
                    onProgress = onProgress
                )
            }
            if (fallback.isSuccess && fallback.getOrDefault(emptyList()).isNotEmpty()) {
                return@withContext fallback.getOrThrow()
            }
        }

        throw ytdlpAttempt.exceptionOrNull()
            ?: IllegalStateException("找不到可下載的影片或照片檔案。")
    }

    fun cancelProcess(taskId: String): Boolean {
        val canceledMeta = metaExtractor.cancel(taskId)
        val canceledFb = facebookExtractor.cancel(taskId)
        val canceledYtdlp = runCatching { YoutubeDL.getInstance().destroyProcessById(taskId) }.getOrDefault(false)
        return canceledMeta || canceledFb || canceledYtdlp
    }

    fun isLikelyCookieOrRateLimitError(message: String?): Boolean {
        val lower = message?.lowercase().orEmpty()
        return lower.contains("login required") ||
            lower.contains("checkpoint") ||
            lower.contains("rate-limit") ||
            lower.contains("rate limit") ||
            lower.contains("sign in") ||
            lower.contains("cookies") ||
            lower.contains("403") ||
            lower.contains("429") ||
            lower.contains("requested content is not available") ||
            (lower.contains("instagram") && lower.contains("not available"))
    }

    private fun buildVideoFormatOptions(detectedHeights: List<Int>): List<MediaFormatOption> {
        val list = mutableListOf<MediaFormatOption>()

        list.add(
            MediaFormatOption(
                id = "video_best",
                label = "原始檔案（最高畫質）",
                detail = if (detectedHeights.isNotEmpty()) "最高 ${detectedHeights.first()}p 原始視訊與音軌" else "自動下載原始最高畫質",
                mediaCategory = MediaCategory.VIDEO,
                qualityPreset = VideoQualityPreset.BEST
            )
        )

        val presets = listOf(
            VideoQualityPreset.P1080 to 1080,
            VideoQualityPreset.P720 to 720,
            VideoQualityPreset.P480 to 480
        )

        for ((preset, height) in presets) {
            if (detectedHeights.isEmpty() || detectedHeights.any { it >= height }) {
                list.add(
                    MediaFormatOption(
                        id = "video_${height}p",
                        label = "${height}p MP4",
                        detail = "上限 ${height}p 視訊 + 最佳音軌",
                        mediaCategory = MediaCategory.VIDEO,
                        qualityPreset = preset
                    )
                )
            }
        }

        return list
    }
}
