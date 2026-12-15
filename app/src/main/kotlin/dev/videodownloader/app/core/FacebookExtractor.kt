package dev.videodownloader.app.core

import dev.videodownloader.app.domain.model.CarouselMediaItem
import dev.videodownloader.app.domain.model.MediaCategory
import dev.videodownloader.app.domain.model.MediaFormatOption
import dev.videodownloader.app.domain.model.MediaProbeResult
import dev.videodownloader.app.domain.model.Platform
import dev.videodownloader.app.domain.model.VideoQualityPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class FacebookResolvedPost(
    val sourceUrl: String,
    val title: String,
    val thumbnailUrl: String?,
    val mediaItems: List<ResolvedMediaItem>
) {
    val videoCount: Int get() = mediaItems.count { !it.isImage }
    val photoCount: Int get() = mediaItems.count { it.isImage }
    val mediaCategory: MediaCategory
        get() = when {
            videoCount > 0 && photoCount > 0 -> MediaCategory.MIXED
            photoCount > 0 -> MediaCategory.PHOTO
            else -> MediaCategory.VIDEO
        }
}

class FacebookExtractor(
    private val cookieStore: CookieStore
) {
    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val probeClient = client.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val activeCalls = ConcurrentHashMap<String, Call>()

    suspend fun probe(url: String, useCookies: Boolean): MediaProbeResult {
        val resolved = resolvePost(url, useCookies)
        val summaryParts = buildList {
            if (resolved.videoCount > 0) add("${resolved.videoCount} 段影片")
            if (resolved.photoCount > 0) add("${resolved.photoCount} 張照片")
        }.joinToString("、")

        val carouselItems = if (resolved.mediaItems.size > 1) {
            resolved.mediaItems.mapIndexed { idx, item ->
                CarouselMediaItem(
                    index = idx,
                    mediaUrl = item.url,
                    thumbnailUrl = item.thumbnailUrl ?: if (item.isImage) item.url else resolved.thumbnailUrl,
                    isImage = item.isImage
                )
            }
        } else {
            emptyList()
        }

        val options = buildList {
            add(
                MediaFormatOption(
                    id = "fb_all_original",
                    label = when (resolved.mediaCategory) {
                        MediaCategory.VIDEO -> if (resolved.videoCount > 1) {
                            "下載全部影片 (${resolved.videoCount} 段)"
                        } else {
                            "下載原始畫質影片 MP4"
                        }
                        MediaCategory.PHOTO -> if (resolved.photoCount > 1) {
                            "下載全部原圖照片 (${resolved.photoCount} 張)"
                        } else {
                            "下載原圖照片"
                        }
                        MediaCategory.MIXED -> "下載全部影片與照片 ($summaryParts)"
                    },
                    detail = "原畫質直連下載，影片存 Movies、照片存 Pictures",
                    mediaCategory = resolved.mediaCategory,
                    qualityPreset = VideoQualityPreset.BEST,
                    rawFormatId = FORMAT_FB_NATIVE
                )
            )
        }

        return MediaProbeResult(
            url = url,
            platform = Platform.FACEBOOK,
            title = resolved.title,
            uploader = null,
            thumbnailUrl = resolved.thumbnailUrl,
            durationSeconds = null,
            mediaCategory = resolved.mediaCategory,
            videoCount = resolved.videoCount,
            photoCount = resolved.photoCount,
            carouselItems = carouselItems,
            formatOptions = options
        )
    }

    suspend fun resolvePost(url: String, useCookies: Boolean): FacebookResolvedPost = withContext(Dispatchers.IO) {
        val cookieHeader = if (useCookies) {
            cookieStore.getCookieHeaderForDomains(listOf("facebook.com"))
        } else {
            null
        }

        val (finalUrl, html) = fetchHtmlWithRedirect(url, cookieHeader)
        val parsed = parseFacebookHtml(html, finalUrl.ifBlank { url })
        if (parsed != null && parsed.mediaItems.isNotEmpty()) {
            return@withContext parsed
        }

        if (html.contains("/login/", ignoreCase = true) ||
            html.contains("login_form", ignoreCase = true)
        ) {
            throw IOException("Facebook 要求登入才能檢視此貼文，請先至設定頁登入 Facebook Cookie 後重試（login required）。")
        }

        throw IOException("無法從此 Facebook 連結解析到公開影片或照片，若為私密或限友貼文請登入 Facebook Cookie 後重試。")
    }

    suspend fun downloadMedia(
        taskId: String,
        resolved: FacebookResolvedPost,
        outputDir: File,
        filterFormatId: String? = null,
        onProgress: (progress: Float, etaSeconds: Long, line: String) -> Unit
    ): List<File> = withContext(Dispatchers.IO) {
        if (!outputDir.exists()) outputDir.mkdirs()

        val selectedIndices = ThreadsExtractor.parseSelectedIndices(filterFormatId)
        val itemsToDownload = when {
            selectedIndices != null -> resolved.mediaItems.filterIndexed { index, _ -> index in selectedIndices }
            else -> resolved.mediaItems
        }

        if (itemsToDownload.isEmpty()) {
            throw IOException("未選取任何可下載的 Facebook 影片或照片。")
        }

        val savedFiles = mutableListOf<File>()
        val totalCount = itemsToDownload.size

        itemsToDownload.forEachIndexed { index, item ->
            val request = Request.Builder()
                .url(item.url)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Referer", "https://www.facebook.com/")
                .build()

            val call = client.newCall(request)
            activeCalls[taskId] = call

            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("下載 Facebook 媒體失敗（HTTP ${response.code}）")
                    }
                    val body = response.body ?: throw IOException("Facebook 媒體串流內容為空")
                    val contentLength = body.contentLength()
                    val ext = detectExtension(
                        isImage = item.isImage,
                        contentType = response.header("Content-Type"),
                        url = item.url
                    )
                    val safePrefix = FileNameSanitizer.sanitize(resolved.title, maxBaseLength = 50)
                    val fileName = if (totalCount > 1) {
                        "%02d_%s.%s".format(index + 1, safePrefix, ext)
                    } else {
                        "$safePrefix.$ext"
                    }
                    val outFile = File(outputDir, fileName)

                    val startTimeMs = System.currentTimeMillis()
                    var downloadedBytes = 0L
                    val buffer = ByteArray(32 * 1024)
                    val mediaLabel = if (item.isImage) "照片" else "影片"

                    body.byteStream().use { input ->
                        outFile.outputStream().use { output ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloadedBytes += read

                                val itemProgress = if (contentLength > 0L) {
                                    (downloadedBytes.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0.5f
                                }
                                val overallProgress = ((index + itemProgress) / totalCount.toFloat()).coerceIn(0f, 1f)
                                val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000L).coerceAtLeast(1L)
                                val speedBps = downloadedBytes / elapsedSec
                                val eta = if (contentLength > 0L && speedBps > 0L) {
                                    ((contentLength - downloadedBytes) / speedBps).coerceAtLeast(0L)
                                } else {
                                    -1L
                                }
                                onProgress(
                                    overallProgress,
                                    eta,
                                    "下載 Facebook $mediaLabel (${index + 1}/$totalCount)"
                                )
                            }
                        }
                    }

                    if (outFile.length() > 0L) {
                        savedFiles.add(outFile)
                    }
                }
            } finally {
                activeCalls.remove(taskId)
            }
        }

        savedFiles
    }

    fun cancel(taskId: String): Boolean {
        val call = activeCalls.remove(taskId) ?: return false
        call.cancel()
        return true
    }

    private fun fetchHtmlWithRedirect(url: String, cookieHeader: String?): Pair<String, String> {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-TW,zh;q=0.9,en-US;q=0.8,en;q=0.7")
            .header("Sec-Fetch-Dest", "document")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", "none")

        if (!cookieHeader.isNullOrBlank()) {
            builder.header("Cookie", cookieHeader)
        }

        probeClient.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Facebook 頁面請求失敗（HTTP ${response.code}）")
            }
            val finalUrl = response.request.url.toString()
            val body = response.body?.string().orEmpty()
            return finalUrl to body
        }
    }

    private fun detectExtension(isImage: Boolean, contentType: String?, url: String): String {
        val lowerType = contentType?.lowercase(Locale.US).orEmpty()
        if (isImage) {
            return when {
                lowerType.contains("png") -> "png"
                lowerType.contains("webp") -> "webp"
                lowerType.contains("gif") -> "gif"
                url.contains(".png", ignoreCase = true) -> "png"
                url.contains(".webp", ignoreCase = true) -> "webp"
                else -> "jpg"
            }
        }
        return when {
            lowerType.contains("webm") -> "webm"
            lowerType.contains("quicktime") -> "mov"
            else -> "mp4"
        }
    }

    companion object {
        const val FORMAT_FB_NATIVE = "fb_native_media"

        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val ogTitleRegex = Regex(
            """<meta[^>]+property=["']og:(?:title|description)["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val ogVideoRegex = Regex(
            """<meta[^>]+property=["']og:video(?::secure_url)?["'][^>]+content=["'](https?://[^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val ogImageRegex = Regex(
            """<meta[^>]+property=["']og:image["'][^>]+content=["'](https?://[^"']+)["']""",
            RegexOption.IGNORE_CASE
        )

        private val hdVideoPatterns = listOf(
            Regex(""""browser_native_hd_url"\s*:\s*"((?:\\.|[^"\\])+)""""),
            Regex(""""playable_url_quality_hd"\s*:\s*"((?:\\.|[^"\\])+)"""")
        )
        private val sdVideoPatterns = listOf(
            Regex(""""browser_native_sd_url"\s*:\s*"((?:\\.|[^"\\])+)""""),
            Regex(""""playable_url"\s*:\s*"((?:\\.|[^"\\])+)"""")
        )
        private val photoImagePatterns = listOf(
            Regex(""""photo_image"\s*:\s*\{[^}]*"uri"\s*:\s*"((?:\\.|[^"\\])+)""""),
            Regex(""""viewer_image"\s*:\s*\{[^}]*"uri"\s*:\s*"((?:\\.|[^"\\])+)""""),
            Regex(""""full_size_image"\s*:\s*\{[^}]*"uri"\s*:\s*"((?:\\.|[^"\\])+)"""")
        )

        fun isLikelyPhotoPostUrl(url: String): Boolean {
            val lower = url.lowercase(Locale.US)
            return lower.contains("/photo") ||
                lower.contains("/photos/") ||
                lower.contains("/share/p/")
        }

        fun parseFacebookHtml(html: String, originalUrl: String): FacebookResolvedPost? {
            if (html.isBlank()) return null

            val title = ogTitleRegex.find(html)?.groupValues?.getOrNull(1)
                ?.let { unescapeHtml(it) }
                ?.takeIf { it.isNotBlank() && !it.equals("Facebook", ignoreCase = true) }
                ?: "Facebook 媒體"
            val ogThumb = ogImageRegex.find(html)?.groupValues?.getOrNull(1)
                ?.let { unescapeHtml(it) }
                ?.takeIf { !isGenericFacebookAsset(it) }

            val mediaItems = mutableListOf<ResolvedMediaItem>()
            val seen = mutableSetOf<String>()

            // 1. Prefer HD native video URLs embedded in Facebook JSON
            for (pattern in hdVideoPatterns) {
                pattern.findAll(html).forEach { match ->
                    val decoded = unescapeJsonUrl(match.groupValues[1])
                    if (decoded.startsWith("http") && seen.add(decoded)) {
                        mediaItems.add(ResolvedMediaItem(url = decoded, thumbnailUrl = ogThumb, isImage = false))
                    }
                }
            }

            // 2. Fallback to SD video URLs only if no HD video URL was found
            if (mediaItems.isEmpty()) {
                for (pattern in sdVideoPatterns) {
                    pattern.findAll(html).forEach { match ->
                        val decoded = unescapeJsonUrl(match.groupValues[1])
                        if (decoded.startsWith("http") && seen.add(decoded)) {
                            mediaItems.add(ResolvedMediaItem(url = decoded, thumbnailUrl = ogThumb, isImage = false))
                        }
                    }
                }
            }

            // 3. Fallback to og:video meta tag
            if (mediaItems.isEmpty()) {
                ogVideoRegex.findAll(html).forEach { match ->
                    val videoUrl = unescapeHtml(match.groupValues[1])
                    if (videoUrl.startsWith("http") && seen.add(videoUrl)) {
                        mediaItems.add(ResolvedMediaItem(url = videoUrl, thumbnailUrl = ogThumb, isImage = false))
                    }
                }
            }

            // 4. Photo URLs (embedded high-res JSON or og:image)
            for (pattern in photoImagePatterns) {
                pattern.findAll(html).forEach { match ->
                    val photoUrl = unescapeJsonUrl(match.groupValues[1])
                    if (photoUrl.startsWith("http") && !isGenericFacebookAsset(photoUrl) && seen.add(photoUrl)) {
                        mediaItems.add(ResolvedMediaItem(url = photoUrl, thumbnailUrl = photoUrl, isImage = true))
                    }
                }
            }

            if (mediaItems.isEmpty() && !ogThumb.isNullOrBlank()) {
                mediaItems.add(ResolvedMediaItem(url = ogThumb, thumbnailUrl = ogThumb, isImage = true))
            }

            if (mediaItems.isEmpty()) return null

            return FacebookResolvedPost(
                sourceUrl = originalUrl,
                title = title,
                thumbnailUrl = ogThumb ?: mediaItems.firstOrNull()?.thumbnailUrl,
                mediaItems = mediaItems
            )
        }

        private fun isGenericFacebookAsset(url: String): Boolean {
            val lower = url.lowercase(Locale.US)
            return lower.contains("fb_icon") ||
                lower.contains("rsrc.php") ||
                lower.contains("static.xx.fbcdn.net/rsrc")
        }

        private fun unescapeJsonUrl(raw: String): String {
            return raw
                .replace("\\/", "/")
                .replace("\\u0026", "&")
                .replace("\\u0025", "%")
                .replace("\\\\", "\\")
                .trim()
        }

        private fun unescapeHtml(raw: String): String {
            return raw
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#x27;", "'")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
        }
    }
}
