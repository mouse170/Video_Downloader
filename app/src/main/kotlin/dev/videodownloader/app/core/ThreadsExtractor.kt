package dev.videodownloader.app.core

import dev.videodownloader.app.domain.model.AudioFormat
import dev.videodownloader.app.domain.model.DownloadMode
import dev.videodownloader.app.domain.model.MediaFormatOption
import dev.videodownloader.app.domain.model.MediaProbeResult
import dev.videodownloader.app.domain.model.Platform
import dev.videodownloader.app.domain.model.VideoQualityPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class ThreadsResolvedPost(
    val sourceUrl: String,
    val title: String,
    val uploader: String?,
    val thumbnailUrl: String?,
    val videoUrls: List<String>
)

class ThreadsExtractor(
    private val cookieStore: CookieStore
) {
    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val activeCalls = ConcurrentHashMap<String, Call>()

    suspend fun probe(url: String, useCookies: Boolean): MediaProbeResult {
        val resolved = resolvePost(url, useCookies)
        val countLabel = if (resolved.videoUrls.size > 1) {
            "共偵測到 ${resolved.videoUrls.size} 段輪播影片"
        } else {
            "原畫質 MP4 直連下載"
        }

        val options = listOf(
            MediaFormatOption(
                id = "threads_video_best",
                label = if (resolved.videoUrls.size > 1) {
                    "全部影片 MP4 (${resolved.videoUrls.size} 段)"
                } else {
                    "原畫質影片 MP4"
                },
                detail = countLabel,
                mode = DownloadMode.VIDEO,
                qualityPreset = VideoQualityPreset.BEST
            ),
            MediaFormatOption(
                id = "threads_audio_m4a",
                label = "純音訊 M4A",
                detail = "從影片提取高音質 M4A 音軌",
                mode = DownloadMode.AUDIO,
                audioFormat = AudioFormat.M4A
            ),
            MediaFormatOption(
                id = "threads_audio_mp3",
                label = "純音訊 MP3",
                detail = "FFmpeg 轉檔 MP3",
                mode = DownloadMode.AUDIO,
                audioFormat = AudioFormat.MP3
            )
        )

        return MediaProbeResult(
            url = url,
            platform = Platform.THREADS,
            title = resolved.title,
            uploader = resolved.uploader,
            thumbnailUrl = resolved.thumbnailUrl,
            durationSeconds = null,
            itemCount = resolved.videoUrls.size,
            isCarousel = resolved.videoUrls.size > 1,
            formatOptions = options
        )
    }

    suspend fun resolvePost(url: String, useCookies: Boolean): ThreadsResolvedPost = withContext(Dispatchers.IO) {
        val cleanUrl = stripQueryAndFragment(url)
        val shortcode = extractShortcode(cleanUrl)
        val cookieHeader = if (useCookies) {
            cookieStore.getCookieHeaderForDomains(listOf("threads.com", "threads.net", "instagram.com"))
        } else {
            null
        }

        val candidateUrls = buildList {
            add(cleanUrl)
            val embedUrl = buildEmbedUrl(cleanUrl)
            if (embedUrl != null) add(embedUrl)
            if (cleanUrl.contains("threads.com")) {
                val netUrl = cleanUrl.replace("threads.com", "threads.net")
                add(netUrl)
                buildEmbedUrl(netUrl)?.let { add(it) }
            }
        }.distinct()

        var lastError: String? = null
        var sawLoginOrBlock = false

        for (target in candidateUrls) {
            val html = runCatching { fetchHtml(target, cookieHeader) }
                .onFailure { lastError = it.message }
                .getOrNull() ?: continue

            if (html.contains("login_required", ignoreCase = true) ||
                html.contains("Please wait a few minutes", ignoreCase = true)
            ) {
                sawLoginOrBlock = true
            }

            val parsed = parseThreadsHtml(html, shortcode, url)
            if (parsed != null && parsed.videoUrls.isNotEmpty()) {
                return@withContext parsed
            }
        }

        if (sawLoginOrBlock) {
            throw IOException("Threads 要求登入驗證或觸發限流，請至設定頁登入 Cookie 後重試（login required）。")
        }
        throw IOException(
            lastError ?: "無法從此 Threads 貼文解析到影片，請確認該貼文包含公開影片或於設定頁登入 Threads Cookie 後重試。"
        )
    }

    suspend fun downloadVideos(
        taskId: String,
        resolved: ThreadsResolvedPost,
        outputDir: File,
        onProgress: (progress: Float, etaSeconds: Long, line: String) -> Unit
    ): List<File> = withContext(Dispatchers.IO) {
        if (!outputDir.exists()) outputDir.mkdirs()
        val savedFiles = mutableListOf<File>()
        val totalCount = resolved.videoUrls.size

        resolved.videoUrls.forEachIndexed { index, videoUrl ->
            val request = Request.Builder()
                .url(videoUrl)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Referer", "https://www.threads.com/")
                .build()

            val call = client.newCall(request)
            activeCalls[taskId] = call

            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("下載 Threads 影片串流失敗（HTTP ${response.code}）")
                    }
                    val body = response.body ?: throw IOException("Threads 影片串流內容為空")
                    val contentLength = body.contentLength()
                    val safePrefix = FileNameSanitizer.sanitize(resolved.title, maxBaseLength = 50)
                    val fileName = if (totalCount > 1) {
                        "%02d_%s.mp4".format(index + 1, safePrefix)
                    } else {
                        "$safePrefix.mp4"
                    }
                    val outFile = File(outputDir, fileName)

                    val startTimeMs = System.currentTimeMillis()
                    var downloadedBytes = 0L
                    val buffer = ByteArray(32 * 1024)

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
                                    "下載 Threads 影片 (${index + 1}/$totalCount)"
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

    private fun fetchHtml(url: String, cookieHeader: String?): String {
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

        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Threads 頁面請求失敗（HTTP ${response.code}）")
            }
            return response.body?.string().orEmpty()
        }
    }

    companion object {
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val shortcodeRegex = Regex("""/(?:post|t)/([A-Za-z0-9_-]+)""")
        private val handleRegex = Regex("""/@([A-Za-z0-9._]+)""")
        private val jsonScriptRegex = Regex(
            """<script[^>]*type=["']application/json["'][^>]*>(.*?)</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        private val videoTagSrcRegex = Regex(
            """<(?:video|source)[^>]+src=["'](https?://[^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val ogVideoRegex = Regex(
            """<meta[^>]+property=["']og:video(?::secure_url)?["'][^>]+content=["'](https?://[^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val ogTitleRegex = Regex(
            """<meta[^>]+property=["']og:(?:description|title)["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val ogImageRegex = Regex(
            """<meta[^>]+property=["']og:image["'][^>]+content=["'](https?://[^"']+)["']""",
            RegexOption.IGNORE_CASE
        )

        fun extractShortcode(url: String): String? = shortcodeRegex.find(url)?.groupValues?.getOrNull(1)

        fun extractHandle(url: String): String? = handleRegex.find(url)?.groupValues?.getOrNull(1)

        fun stripQueryAndFragment(url: String): String {
            return url.substringBefore('#').substringBefore('?').trimEnd('/')
        }

        fun buildEmbedUrl(cleanUrl: String): String? {
            if (cleanUrl.endsWith("/embed")) return cleanUrl
            return if (shortcodeRegex.containsMatchIn(cleanUrl)) "$cleanUrl/embed" else null
        }

        fun parseThreadsHtml(
            html: String,
            shortcode: String?,
            originalUrl: String
        ): ThreadsResolvedPost? {
            val handleFromUrl = extractHandle(originalUrl)
            val fallbackTitle = ogTitleRegex.find(html)?.groupValues?.getOrNull(1)
                ?.let { unescapeHtml(it) }
                ?.takeIf { it.isNotBlank() }
                ?: handleFromUrl?.let { "@$it Threads 影片" }
                ?: "Threads 影片"
            val fallbackThumb = ogImageRegex.find(html)?.groupValues?.getOrNull(1)?.let { unescapeHtml(it) }

            // 1. Parse embedded data-sjs JSON blocks
            var bestPost: JSONObject? = null
            var fallbackPost: JSONObject? = null

            for (match in jsonScriptRegex.findAll(html)) {
                val jsonText = match.groupValues[1]
                if (!jsonText.contains("video_versions")) continue
                val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: continue
                val candidates = mutableListOf<JSONObject>()
                collectPostObjects(root, candidates)

                for (post in candidates) {
                    val code = post.optString("code", "")
                    if (shortcode != null && code == shortcode) {
                        bestPost = post
                        break
                    }
                    if (fallbackPost == null) {
                        fallbackPost = post
                    }
                }
                if (bestPost != null) break
            }

            val chosenPost = bestPost ?: fallbackPost
            if (chosenPost != null) {
                val videos = extractVideoUrlsFromPost(chosenPost)
                if (videos.isNotEmpty()) {
                    val captionText = chosenPost.optJSONObject("caption")
                        ?.optString("text", "")
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                    val username = chosenPost.optJSONObject("user")
                        ?.optString("username", "")
                        ?.takeIf { it.isNotBlank() }
                        ?: handleFromUrl
                    val thumb = chosenPost.optJSONObject("image_versions2")
                        ?.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optString("url", "")
                        ?.takeIf { it.isNotBlank() }
                        ?: fallbackThumb

                    return ThreadsResolvedPost(
                        sourceUrl = originalUrl,
                        title = captionText ?: fallbackTitle,
                        uploader = username,
                        thumbnailUrl = thumb,
                        videoUrls = videos
                    )
                }
            }

            // 2. Fallback: <video>/<source> or og:video (commonly present in /embed HTML)
            val htmlVideos = linkedSetOf<String>()
            videoTagSrcRegex.findAll(html).forEach { m ->
                htmlVideos.add(unescapeHtml(m.groupValues[1]))
            }
            ogVideoRegex.findAll(html).forEach { m ->
                htmlVideos.add(unescapeHtml(m.groupValues[1]))
            }

            if (htmlVideos.isNotEmpty()) {
                return ThreadsResolvedPost(
                    sourceUrl = originalUrl,
                    title = fallbackTitle,
                    uploader = handleFromUrl,
                    thumbnailUrl = fallbackThumb,
                    videoUrls = htmlVideos.toList()
                )
            }

            return null
        }

        private fun collectPostObjects(node: Any?, out: MutableList<JSONObject>) {
            when (node) {
                is JSONObject -> {
                    val hasVideo = node.optJSONArray("video_versions")?.let { it.length() > 0 } == true
                    val hasCarouselVideo = node.optJSONArray("carousel_media")?.let { arr ->
                        (0 until arr.length()).any { idx ->
                            arr.optJSONObject(idx)?.optJSONArray("video_versions")?.let { it.length() > 0 } == true
                        }
                    } == true

                    if (hasVideo || hasCarouselVideo) {
                        out.add(node)
                    }

                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        collectPostObjects(node.opt(key), out)
                    }
                }

                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        collectPostObjects(node.opt(i), out)
                    }
                }
            }
        }

        private fun extractVideoUrlsFromPost(post: JSONObject): List<String> {
            val urls = linkedSetOf<String>()

            val carousel = post.optJSONArray("carousel_media")
            if (carousel != null && carousel.length() > 0) {
                for (i in 0 until carousel.length()) {
                    val item = carousel.optJSONObject(i) ?: continue
                    pickBestVideoUrl(item.optJSONArray("video_versions"))?.let { urls.add(it) }
                }
            }

            if (urls.isEmpty()) {
                pickBestVideoUrl(post.optJSONArray("video_versions"))?.let { urls.add(it) }
            }

            return urls.toList()
        }

        private fun pickBestVideoUrl(versions: JSONArray?): String? {
            if (versions == null || versions.length() == 0) return null
            var bestUrl: String? = null
            var bestScore = -1L

            for (i in 0 until versions.length()) {
                val obj = versions.optJSONObject(i) ?: continue
                val url = obj.optString("url", "").trim()
                if (url.isBlank()) continue
                val width = obj.optLong("width", 0L)
                val height = obj.optLong("height", 0L)
                val score = if (width > 0 && height > 0) width * height else (versions.length() - i).toLong()
                if (score > bestScore) {
                    bestScore = score
                    bestUrl = url
                }
            }
            return bestUrl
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
