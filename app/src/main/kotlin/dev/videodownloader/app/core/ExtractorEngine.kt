package dev.videodownloader.app.core

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import dev.videodownloader.app.domain.model.AudioFormat
import dev.videodownloader.app.domain.model.DownloadMode
import dev.videodownloader.app.domain.model.DownloadTask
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
    private val threadsExtractor = ThreadsExtractor(cookieStore)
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
        if (platform == Platform.THREADS) {
            return@withContext threadsExtractor.probe(url, useCookies)
        }

        ensureInitialized()

        val executeProbe: suspend (File?) -> MediaProbeResult = { cookieFile ->
            val request = YoutubeDLRequest(url).apply {
                addOption("--no-warnings")
                if (platform == Platform.YOUTUBE) {
                    addOption("--no-playlist")
                }
                if (cookieFile != null && (platform == Platform.INSTAGRAM || platform == Platform.THREADS)) {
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

            val options = buildFormatOptions(videoHeights)

            MediaProbeResult(
                url = url,
                platform = platform,
                title = title,
                uploader = uploader,
                thumbnailUrl = thumbnail,
                durationSeconds = duration,
                itemCount = 1,
                isCarousel = platform == Platform.INSTAGRAM || platform == Platform.THREADS,
                formatOptions = options
            )
        }

        if (useCookies) {
            cookieStore.withTempCookieFile { cookieFile ->
                executeProbe(cookieFile)
            }
        } else {
            executeProbe(null)
        }
    }

    suspend fun downloadTask(
        task: DownloadTask,
        outputDir: File,
        useCookies: Boolean,
        onProgress: (progress: Float, etaSeconds: Long, line: String) -> Unit
    ): List<File> = withContext(Dispatchers.IO) {
        if (!outputDir.exists()) outputDir.mkdirs()

        if (task.platform == Platform.THREADS) {
            val resolved = threadsExtractor.resolvePost(task.sourceUrl, useCookies)
            if (task.mode == DownloadMode.VIDEO) {
                return@withContext threadsExtractor.downloadVideos(
                    taskId = task.id,
                    resolved = resolved,
                    outputDir = outputDir,
                    onProgress = onProgress
                )
            } else {
                ensureInitialized()
                resolved.videoUrls.forEachIndexed { index, directUrl ->
                    val request = YoutubeDLRequest(directUrl).apply {
                        val prefix = if (resolved.videoUrls.size > 1) "%02d_".format(index + 1) else ""
                        val safeTitle = FileNameSanitizer.sanitize(resolved.title, maxBaseLength = 50)
                        addOption("-o", File(outputDir, "$prefix$safeTitle.%(ext)s").absolutePath)
                        addOption("--no-mtime")
                        addOption("--newline")
                        addOption("-x")
                        addOption("--audio-format", task.audioFormat.ext)
                        addOption("--audio-quality", "0")
                    }
                    YoutubeDL.getInstance().execute(request, task.id) { progress, etaInSeconds, line ->
                        val normalized = ((index + (progress / 100f).coerceIn(0f, 1f)) / resolved.videoUrls.size.toFloat())
                            .coerceIn(0f, 1f)
                        onProgress(normalized, etaInSeconds, line.orEmpty())
                    }
                }
                return@withContext outputDir.listFiles()
                    ?.filter { it.isFile && it.length() > 0L && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                    ?.sortedBy { it.name }
                    .orEmpty()
            }
        }

        ensureInitialized()

        val runDownload: suspend (File?) -> List<File> = { cookieFile ->
            val request = YoutubeDLRequest(task.sourceUrl).apply {
                addOption("-o", File(outputDir, "%(autonumber)02d_%(title).60B [%(id)s].%(ext)s").absolutePath)
                addOption("--no-mtime")
                addOption("--restrict-filenames")
                addOption("--newline")

                if (task.platform == Platform.YOUTUBE) {
                    addOption("--no-playlist")
                }

                if (cookieFile != null && (task.platform == Platform.INSTAGRAM || task.platform == Platform.THREADS)) {
                    addOption("--cookies", cookieFile.absolutePath)
                }

                when (task.mode) {
                    DownloadMode.AUDIO -> {
                        addOption("-x")
                        addOption("--audio-format", task.audioFormat.ext)
                        addOption("--audio-quality", "0")
                    }

                    DownloadMode.VIDEO -> {
                        val formatSelector = when {
                            !task.selectedFormatId.isNullOrBlank() -> task.selectedFormatId
                            task.qualityPreset.maxHeight != null -> {
                                val h = task.qualityPreset.maxHeight
                                "bestvideo[height<=$h][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=$h]+bestaudio/best[height<=$h]/best"
                            }
                            else -> "bestvideo[ext=mp4]+bestaudio[ext=m4a]/bestvideo+bestaudio/best"
                        }
                        addOption("-f", formatSelector)
                        addOption("--merge-output-format", "mp4")
                    }
                }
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

        if (useCookies) {
            cookieStore.withTempCookieFile { cookieFile ->
                runDownload(cookieFile)
            }
        } else {
            runDownload(null)
        }
    }

    fun cancelProcess(taskId: String): Boolean {
        val canceledHttp = threadsExtractor.cancel(taskId)
        val canceledYtdlp = runCatching { YoutubeDL.getInstance().destroyProcessById(taskId) }.getOrDefault(false)
        return canceledHttp || canceledYtdlp
    }

    fun isLikelyCookieOrRateLimitError(message: String?): Boolean {
        val lower = message?.lowercase().orEmpty()
        return lower.contains("login required") ||
            lower.contains("rate-limit") ||
            lower.contains("rate limit") ||
            lower.contains("sign in") ||
            lower.contains("cookies") ||
            lower.contains("403") ||
            lower.contains("429") ||
            lower.contains("requested content is not available") ||
            lower.contains("instagram") && lower.contains("not available")
    }

    private fun buildFormatOptions(detectedHeights: List<Int>): List<MediaFormatOption> {
        val list = mutableListOf<MediaFormatOption>()

        list.add(
            MediaFormatOption(
                id = "video_best",
                label = "最高畫質 MP4",
                detail = if (detectedHeights.isNotEmpty()) "最高 ${detectedHeights.first()}p（自動合併音訊）" else "自動選擇最佳畫質",
                mode = DownloadMode.VIDEO,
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
                        detail = "上限 ${height}p 視訊 + 最佳音訊",
                        mode = DownloadMode.VIDEO,
                        qualityPreset = preset
                    )
                )
            }
        }

        list.add(
            MediaFormatOption(
                id = "audio_m4a",
                label = "純音訊 M4A",
                detail = "高音質 AAC / M4A，免重編碼速度快",
                mode = DownloadMode.AUDIO,
                audioFormat = AudioFormat.M4A
            )
        )

        list.add(
            MediaFormatOption(
                id = "audio_mp3",
                label = "純音訊 MP3",
                detail = "FFmpeg 轉檔 MP3，相容性最高",
                mode = DownloadMode.AUDIO,
                audioFormat = AudioFormat.MP3
            )
        )

        return list
    }
}
