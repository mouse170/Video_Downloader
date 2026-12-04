package dev.videodownloader.app.domain.model

import java.net.URI

enum class Platform(val displayName: String) {
    YOUTUBE("YouTube"),
    INSTAGRAM("Instagram"),
    THREADS("Threads"),
    OTHER("其他")
}

enum class DownloadMode(val displayName: String) {
    VIDEO("影片 MP4"),
    AUDIO("純音訊")
}

enum class VideoQualityPreset(val displayName: String, val maxHeight: Int?) {
    BEST("最高畫質", null),
    P1080("1080p", 1080),
    P720("720p", 720),
    P480("480p", 480)
}

enum class AudioFormat(val displayName: String, val ext: String, val mimeType: String) {
    M4A("M4A (推薦)", "m4a", "audio/mp4"),
    MP3("MP3", "mp3", "audio/mpeg")
}

enum class YtdlpChannel(val displayName: String) {
    STABLE("穩定版 (Stable)"),
    NIGHTLY("每日版 (Nightly)")
}

enum class DownloadStatus(val displayName: String) {
    QUEUED("排隊中"),
    FETCHING("解析中"),
    DOWNLOADING("下載中"),
    MUXING("合併封裝中"),
    COMPLETED("已完成"),
    FAILED("失敗"),
    CANCELED("已取消");

    val isActive: Boolean
        get() = this == QUEUED || this == FETCHING || this == DOWNLOADING || this == MUXING
}

data class MediaFormatOption(
    val id: String,
    val label: String,
    val detail: String,
    val mode: DownloadMode,
    val qualityPreset: VideoQualityPreset? = null,
    val audioFormat: AudioFormat? = null,
    val rawFormatId: String? = null,
    val fileSizeBytes: Long? = null
)

data class MediaProbeResult(
    val url: String,
    val platform: Platform,
    val title: String,
    val uploader: String?,
    val thumbnailUrl: String?,
    val durationSeconds: Long?,
    val itemCount: Int = 1,
    val isCarousel: Boolean = false,
    val formatOptions: List<MediaFormatOption>
)

data class DownloadTask(
    val id: String,
    val sourceUrl: String,
    val platform: Platform,
    val title: String,
    val uploader: String?,
    val thumbnailUrl: String?,
    val mode: DownloadMode,
    val qualityPreset: VideoQualityPreset,
    val audioFormat: AudioFormat,
    val selectedFormatId: String?,
    val status: DownloadStatus,
    val progress: Float,
    val statusLine: String,
    val mediaStoreUri: String?,
    val savedFileCount: Int,
    val displayName: String?,
    val errorMessage: String?,
    val needsCookieHint: Boolean,
    val createdAt: Long,
    val updatedAt: Long
)

data class AppSettings(
    val defaultVideoQuality: VideoQualityPreset = VideoQualityPreset.P1080,
    val defaultAudioFormat: AudioFormat = AudioFormat.M4A,
    val maxConcurrentDownloads: Int = 2,
    val useCookiesWhenAvailable: Boolean = true,
    val ytdlpChannel: YtdlpChannel = YtdlpChannel.STABLE
)

object UrlParser {
    private val urlRegex = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)

    fun extractUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val match = urlRegex.find(rawText.trim()) ?: return null
        return match.value.trimEnd('.', ',', ')', ']', '}', '!', '?')
    }

    fun detectPlatform(url: String): Platform {
        val host = runCatching { URI(url).host?.lowercase().orEmpty() }.getOrDefault("")
        return when {
            host.contains("youtube.com") || host.contains("youtu.be") -> Platform.YOUTUBE
            host.contains("instagram.com") || host.contains("instagr.am") -> Platform.INSTAGRAM
            host.contains("threads.net") || host.contains("threads.com") -> Platform.THREADS
            else -> Platform.OTHER
        }
    }

    fun isSupportedUrl(url: String): Boolean {
        val platform = detectPlatform(url)
        return platform == Platform.YOUTUBE || platform == Platform.INSTAGRAM || platform == Platform.THREADS
    }
}
