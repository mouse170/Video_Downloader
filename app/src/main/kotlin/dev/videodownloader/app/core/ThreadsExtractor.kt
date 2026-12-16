package dev.videodownloader.app.core

import dev.videodownloader.app.domain.model.CarouselMediaItem
import dev.videodownloader.app.domain.model.MediaCategory
import dev.videodownloader.app.domain.model.MediaFormatOption
import dev.videodownloader.app.domain.model.MediaProbeResult
import dev.videodownloader.app.domain.model.Platform
import dev.videodownloader.app.domain.model.UrlParser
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
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class ResolvedMediaItem(
    val url: String,
    val thumbnailUrl: String? = null,
    val isImage: Boolean
)

data class ThreadsResolvedPost(
    val sourceUrl: String,
    val platform: Platform,
    val title: String,
    val uploader: String?,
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

class ThreadsExtractor(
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
        .readTimeout(12, TimeUnit.SECONDS)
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
                    id = "meta_all_original",
                    label = when (resolved.mediaCategory) {
                        MediaCategory.VIDEO -> if (resolved.videoCount > 1) {
                            "下載全部影片 (${resolved.videoCount} 段)"
                        } else {
                            "下載原畫質影片 MP4"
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
                    qualityPreset = VideoQualityPreset.BEST
                )
            )
            if (resolved.mediaCategory == MediaCategory.MIXED) {
                add(
                    MediaFormatOption(
                        id = "meta_videos_only",
                        label = "僅下載影片 (${resolved.videoCount} 段)",
                        detail = "只儲存此貼文中的影片檔案",
                        mediaCategory = MediaCategory.VIDEO,
                        qualityPreset = VideoQualityPreset.BEST,
                        rawFormatId = FORMAT_VIDEOS_ONLY
                    )
                )
                add(
                    MediaFormatOption(
                        id = "meta_photos_only",
                        label = "僅下載照片 (${resolved.photoCount} 張)",
                        detail = "只儲存此貼文中的照片檔案",
                        mediaCategory = MediaCategory.PHOTO,
                        qualityPreset = VideoQualityPreset.BEST,
                        rawFormatId = FORMAT_PHOTOS_ONLY
                    )
                )
            }
        }

        return MediaProbeResult(
            url = url,
            platform = resolved.platform,
            title = resolved.title,
            uploader = resolved.uploader,
            thumbnailUrl = resolved.thumbnailUrl,
            durationSeconds = null,
            mediaCategory = resolved.mediaCategory,
            videoCount = resolved.videoCount,
            photoCount = resolved.photoCount,
            carouselItems = carouselItems,
            formatOptions = options
        )
    }

    suspend fun resolvePost(url: String, useCookies: Boolean): ThreadsResolvedPost = withContext(Dispatchers.IO) {
        val rawCleanUrl = stripQueryAndFragment(url)
        val platform = UrlParser.detectPlatform(rawCleanUrl)
        val cookieHeader = if (useCookies) {
            cookieStore.getCookieHeaderForDomains(listOf("threads.com", "threads.net", "instagram.com"))
        } else {
            null
        }

        // Expand Instagram /share/ links to canonical /p/ or /reel/ URL
        val cleanUrl = if (platform == Platform.INSTAGRAM && rawCleanUrl.contains("/share/")) {
            resolveRedirectUrl(rawCleanUrl, cookieHeader) ?: rawCleanUrl
        } else {
            rawCleanUrl
        }

        val isReel = UrlParser.isInstagramReel(cleanUrl)
        val shortcode = extractShortcode(cleanUrl)
        var lastError: String? = null
        var sawLoginOrBlock = false

        // Instagram dedicated API + GraphQL tier (returns complete multi-photo / mixed carousels)
        if (platform == Platform.INSTAGRAM && !shortcode.isNullOrBlank()) {
            val csrfToken = extractCookieValue(cookieHeader, "csrftoken")
            val hasSession = !extractCookieValue(cookieHeader, "sessionid").isNullOrBlank()
            val mediaId = instagramShortcodeToMediaId(shortcode)

            if (hasSession && !cookieHeader.isNullOrBlank()) {
                val authEndpoints = buildList {
                    if (mediaId > 0L) {
                        add("https://www.instagram.com/api/v1/media/$mediaId/info/")
                        add("https://i.instagram.com/api/v1/media/$mediaId/info/")
                    }
                    add("https://www.instagram.com/p/$shortcode/?__a=1&__d=dis")
                    val vars = URLEncoder.encode("""{"shortcode":"$shortcode"}""", "UTF-8")
                    add("https://www.instagram.com/graphql/query/?query_hash=$IG_LEGACY_QUERY_HASH&variables=$vars")
                }

                for (endpoint in authEndpoints) {
                    val attempt = runCatching {
                        fetchInstagramJsonEndpoint(
                            endpoint = endpoint,
                            shortcode = shortcode,
                            originalUrl = url,
                            cookieHeader = cookieHeader,
                            csrfToken = csrfToken,
                            videoOnly = isReel
                        )
                    }.onFailure { err ->
                        val msg = err.message.orEmpty()
                        lastError = msg
                        if (msg.contains("401") || msg.contains("403") || msg.contains("login", ignoreCase = true)) {
                            sawLoginOrBlock = true
                        }
                    }
                    val parsed = attempt.getOrNull()
                    if (parsed != null && parsed.mediaItems.isNotEmpty()) {
                        return@withContext parsed
                    }
                }
            }

            // Try GraphQL query_hash (works for some public posts)
            val gqlAttempt = runCatching {
                fetchInstagramGraphQl(shortcode, url, cookieHeader, csrfToken, videoOnly = isReel)
            }.onFailure { err ->
                val msg = err.message.orEmpty()
                lastError = msg
                if (msg.contains("401") || msg.contains("403")) {
                    sawLoginOrBlock = true
                }
            }
            val gqlPost = gqlAttempt.getOrNull()
            if (gqlPost != null && gqlPost.mediaItems.isNotEmpty()) {
                return@withContext gqlPost
            }

            // If no Instagram session cookie is present, check embed once quickly; otherwise report clear 401/login hint
            if (!hasSession) {
                val embedPair = runCatching {
                    fetchHtmlWithUrl("https://www.instagram.com/p/$shortcode/embed/captioned/", cookieHeader)
                }.getOrNull()
                if (embedPair != null && embedPair.second.isNotBlank()) {
                    val embedParsed = parseMetaHtml(embedPair.second, shortcode, url, platform, videoOnly = isReel)
                    if (embedParsed != null && embedParsed.mediaItems.isNotEmpty()) {
                        return@withContext embedParsed
                    }
                }
                throw IOException("Instagram 限制未登入存取此貼文（HTTP 401），請先點「前往登入 Cookie」登入 Instagram 後重試（login required）。")
            }
        }

        val candidateUrls = buildList {
            add(cleanUrl)
            if (platform == Platform.INSTAGRAM && !shortcode.isNullOrBlank()) {
                add("https://www.instagram.com/p/$shortcode/embed/captioned/")
            }
            buildEmbedUrl(cleanUrl)?.let { add(it) }
            if (cleanUrl.contains("threads.com")) {
                val netUrl = cleanUrl.replace("threads.com", "threads.net")
                add(netUrl)
                buildEmbedUrl(netUrl)?.let { add(it) }
            }
        }.distinct()

        for (target in candidateUrls) {
            val resultPair = runCatching { fetchHtmlWithUrl(target, cookieHeader) }
                .onFailure { lastError = it.message }
                .getOrNull() ?: continue

            val finalUrl = resultPair.first
            val html = resultPair.second

            if (finalUrl.contains("/accounts/login", ignoreCase = true) ||
                html.contains("login_required", ignoreCase = true) ||
                html.contains("Please wait a few minutes", ignoreCase = true)
            ) {
                sawLoginOrBlock = true
            }

            val parsed = parseMetaHtml(
                html = html,
                shortcode = shortcode,
                originalUrl = url,
                platform = platform,
                videoOnly = isReel
            )
            if (parsed != null && parsed.mediaItems.isNotEmpty()) {
                return@withContext parsed
            }
        }

        if (sawLoginOrBlock) {
            throw IOException("${platform.displayName} 登入憑證已過期或要求驗證，請至設定頁重新登入 Cookie 後重試（login required）。")
        }
        val mediaNoun = if (isReel) "Reels 影片" else "影片或照片"
        throw IOException(
            lastError ?: "無法從此 ${platform.displayName} 連結解析到$mediaNoun，請確認貼文為公開或於設定頁登入 Cookie 後重試。"
        )
    }

    private fun fetchInstagramJsonEndpoint(
        endpoint: String,
        shortcode: String,
        originalUrl: String,
        cookieHeader: String,
        csrfToken: String?,
        videoOnly: Boolean
    ): ThreadsResolvedPost? {
        val builder = Request.Builder()
            .url(endpoint)
            .header("User-Agent", DESKTOP_USER_AGENT)
            .header("X-IG-App-ID", IG_WEB_APP_ID)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Accept", "*/*")
            .header("Referer", "https://www.instagram.com/p/$shortcode/")
            .header("Cookie", cookieHeader)

        if (!csrfToken.isNullOrBlank()) {
            builder.header("X-CSRFToken", csrfToken)
        }

        probeClient.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Instagram API 請求失敗（HTTP ${response.code}）")
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank() || body.trimStart().startsWith("<")) {
                throw IOException("Instagram API 未回傳 JSON（可能需重新登入 Cookie）")
            }
            return parseInstagramApiJson(body, originalUrl, videoOnly)
        }
    }

    private fun resolveRedirectUrl(url: String, cookieHeader: String?): String? {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_USER_AGENT)
        if (!cookieHeader.isNullOrBlank()) {
            builder.header("Cookie", cookieHeader)
        }
        return runCatching {
            probeClient.newCall(builder.build()).execute().use { response ->
                response.request.url.toString().substringBefore('?').trimEnd('/')
            }
        }.getOrNull()
    }

    private fun fetchInstagramGraphQl(
        shortcode: String,
        originalUrl: String,
        cookieHeader: String?,
        csrfToken: String?,
        videoOnly: Boolean
    ): ThreadsResolvedPost? {
        val variables = URLEncoder.encode("""{"shortcode":"$shortcode"}""", "UTF-8")
        val endpoint = "https://www.instagram.com/graphql/query/?query_hash=$IG_LEGACY_QUERY_HASH&variables=$variables"

        val builder = Request.Builder()
            .url(endpoint)
            .header("User-Agent", DESKTOP_USER_AGENT)
            .header("X-IG-App-ID", IG_WEB_APP_ID)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Accept", "*/*")
            .header("Referer", "https://www.instagram.com/p/$shortcode/")

        if (!cookieHeader.isNullOrBlank()) {
            builder.header("Cookie", cookieHeader)
        }
        if (!csrfToken.isNullOrBlank()) {
            builder.header("X-CSRFToken", csrfToken)
        }

        probeClient.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Instagram API 請求失敗（HTTP ${response.code}）")
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank() || body.trimStart().startsWith("<")) {
                throw IOException("Instagram API 未回傳 JSON（可能需重新登入 Cookie）")
            }
            return parseInstagramApiJson(body, originalUrl, videoOnly)
        }
    }

    suspend fun downloadMedia(
        taskId: String,
        resolved: ThreadsResolvedPost,
        outputDir: File,
        filterFormatId: String? = null,
        onProgress: (progress: Float, etaSeconds: Long, line: String) -> Unit
    ): List<File> = withContext(Dispatchers.IO) {
        if (!outputDir.exists()) outputDir.mkdirs()

        val selectedIndices = parseSelectedIndices(filterFormatId)
        val itemsToDownload = when {
            selectedIndices != null -> resolved.mediaItems.filterIndexed { index, _ -> index in selectedIndices }
            filterFormatId == FORMAT_VIDEOS_ONLY -> resolved.mediaItems.filter { !it.isImage }
            filterFormatId == FORMAT_PHOTOS_ONLY -> resolved.mediaItems.filter { it.isImage }
            else -> resolved.mediaItems
        }

        if (itemsToDownload.isEmpty()) {
            throw IOException("未選取任何可下載的影片或照片項目。")
        }

        val savedFiles = mutableListOf<File>()
        val totalCount = itemsToDownload.size
        val referer = if (resolved.platform == Platform.INSTAGRAM) {
            "https://www.instagram.com/"
        } else {
            "https://www.threads.com/"
        }

        itemsToDownload.forEachIndexed { index, item ->
            val request = Request.Builder()
                .url(item.url)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Referer", referer)
                .build()

            val call = client.newCall(request)
            activeCalls[taskId] = call

            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("下載媒體串流失敗（HTTP ${response.code}）")
                    }
                    val body = response.body ?: throw IOException("媒體串流內容為空")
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
                                    "下載${mediaLabel} (${index + 1}/$totalCount)"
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

    private fun fetchHtmlWithUrl(url: String, cookieHeader: String?): Pair<String, String> {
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
                throw IOException("頁面請求失敗（HTTP ${response.code}）")
            }
            return response.request.url.toString() to response.body?.string().orEmpty()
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
        const val FORMAT_VIDEOS_ONLY = "meta_videos_only"
        const val FORMAT_PHOTOS_ONLY = "meta_photos_only"
        const val FORMAT_INDICES_PREFIX = "indices:"

        private const val IG_WEB_APP_ID = "936619743392459"
        private const val IG_LEGACY_QUERY_HASH = "b3055c01b4b222b8a47dc12b090e4e64"
        private const val IG_SHORTCODE_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        fun extractCookieValue(cookieHeader: String?, name: String): String? {
            if (cookieHeader.isNullOrBlank()) return null
            return cookieHeader.split(';')
                .map { it.trim() }
                .firstOrNull { it.startsWith("$name=") }
                ?.substringAfter('=')
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        }

        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val shortcodeRegex = Regex("""/(?:post|t|p|reel|reels)/([A-Za-z0-9_-]+)""")
        private val handleRegex = Regex("""/@([A-Za-z0-9._]+)""")
        private val jsonScriptRegex = Regex(
            """<script[^>]*type=["']application/json["'][^>]*>(.*?)</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        private val gqlDataRegex = Regex(
            """"gql_data"\s*:\s*(\{.*?\})\s*,\s*"has_public_story"""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        )
        private val contextJsonRegex = Regex(
            """contextJSON"\s*:\s*"((?:\\.|[^"\\])*)"""",
            setOf(RegexOption.DOT_MATCHES_ALL)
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

        fun instagramShortcodeToMediaId(shortcode: String): Long {
            val baseCode = shortcode.take(11)
            var id = 0L
            for (ch in baseCode) {
                val idx = IG_SHORTCODE_ALPHABET.indexOf(ch)
                if (idx < 0) return -1L
                id = id * 64L + idx
            }
            return id
        }

        fun encodeSelectedIndices(indices: Set<Int>): String {
            return FORMAT_INDICES_PREFIX + indices.sorted().joinToString(",")
        }

        fun parseSelectedIndices(formatId: String?): Set<Int>? {
            if (formatId.isNullOrBlank() || !formatId.startsWith(FORMAT_INDICES_PREFIX)) return null
            return formatId.removePrefix(FORMAT_INDICES_PREFIX)
                .split(',')
                .mapNotNull { it.trim().toIntOrNull() }
                .toSet()
        }

        fun extractShortcode(url: String): String? = shortcodeRegex.find(url)?.groupValues?.getOrNull(1)

        fun extractHandle(url: String): String? = handleRegex.find(url)?.groupValues?.getOrNull(1)

        fun stripQueryAndFragment(url: String): String {
            return url.substringBefore('#').substringBefore('?').trimEnd('/')
        }

        fun buildEmbedUrl(cleanUrl: String): String? {
            if (cleanUrl.endsWith("/embed") || cleanUrl.endsWith("/embed/captioned")) return cleanUrl
            return if (shortcodeRegex.containsMatchIn(cleanUrl)) "$cleanUrl/embed" else null
        }

        fun parseInstagramApiJson(
            jsonText: String,
            originalUrl: String,
            videoOnly: Boolean = false
        ): ThreadsResolvedPost? {
            val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null

            // 1. REST v1 format: { "items": [ { ... } ] } or xdt_api__v1__media__shortcode__web_info
            val webInfoItem = root.optJSONObject("data")
                ?.optJSONObject("xdt_api__v1__media__shortcode__web_info")
                ?.optJSONArray("items")
                ?.optJSONObject(0)
            val v1Item = webInfoItem ?: root.optJSONArray("items")?.optJSONObject(0)
            if (v1Item != null) {
                val rawItems = extractMediaItemsFromPost(v1Item)
                val filtered = if (videoOnly) rawItems.filter { !it.isImage } else rawItems
                if (filtered.isNotEmpty()) {
                    val caption = v1Item.optJSONObject("caption")?.optString("text", "")?.trim()?.takeIf { it.isNotBlank() }
                    val user = v1Item.optJSONObject("user")?.optString("username", "")?.takeIf { it.isNotBlank() }
                    val thumb = pickBestImageUrl(v1Item.optJSONObject("image_versions2"))
                        ?: filtered.firstOrNull()?.thumbnailUrl
                    return ThreadsResolvedPost(
                        sourceUrl = originalUrl,
                        platform = Platform.INSTAGRAM,
                        title = caption ?: user?.let { "@$it Instagram 貼文" } ?: "Instagram 媒體",
                        uploader = user,
                        thumbnailUrl = thumb,
                        mediaItems = filtered
                    )
                }
            }

            // 2. GraphQL format: { "data": { "xdt_shortcode_media": { ... } } } or { "shortcode_media": { ... } }
            val gqlMedia = root.optJSONObject("data")?.optJSONObject("xdt_shortcode_media")
                ?: root.optJSONObject("data")?.optJSONObject("shortcode_media")
                ?: root.optJSONObject("shortcode_media")
            if (gqlMedia != null) {
                return parseGraphQlMediaObject(gqlMedia, originalUrl, videoOnly)
            }

            return null
        }

        private fun parseGraphQlMediaObject(
            media: JSONObject,
            originalUrl: String,
            videoOnly: Boolean
        ): ThreadsResolvedPost? {
            val items = mutableListOf<ResolvedMediaItem>()
            val seen = mutableSetOf<String>()

            val edges = media.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
            if (edges != null && edges.length() > 0) {
                for (i in 0 until edges.length()) {
                    val node = edges.optJSONObject(i)?.optJSONObject("node") ?: continue
                    val isVideo = node.optBoolean("is_video", false)
                    val displayUrl = node.optString("display_url", "").trim().takeIf { it.isNotBlank() }
                    val videoUrl = node.optString("video_url", "").trim().takeIf { it.isNotBlank() }

                    if (isVideo && videoUrl != null && seen.add(videoUrl)) {
                        items.add(ResolvedMediaItem(url = videoUrl, thumbnailUrl = displayUrl, isImage = false))
                    } else if (!isVideo && displayUrl != null && seen.add(displayUrl)) {
                        items.add(ResolvedMediaItem(url = displayUrl, thumbnailUrl = displayUrl, isImage = true))
                    }
                }
            }

            if (items.isEmpty()) {
                val isVideo = media.optBoolean("is_video", false)
                val displayUrl = media.optString("display_url", "").trim().takeIf { it.isNotBlank() }
                val videoUrl = media.optString("video_url", "").trim().takeIf { it.isNotBlank() }
                if (isVideo && videoUrl != null) {
                    items.add(ResolvedMediaItem(url = videoUrl, thumbnailUrl = displayUrl, isImage = false))
                } else if (displayUrl != null) {
                    items.add(ResolvedMediaItem(url = displayUrl, thumbnailUrl = displayUrl, isImage = true))
                }
            }

            val filtered = if (videoOnly) items.filter { !it.isImage } else items
            if (filtered.isEmpty()) return null

            val caption = media.optJSONObject("edge_media_to_caption")
                ?.optJSONArray("edges")
                ?.optJSONObject(0)
                ?.optJSONObject("node")
                ?.optString("text", "")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            val username = media.optJSONObject("owner")?.optString("username", "")?.takeIf { it.isNotBlank() }
            val thumb = media.optString("display_url", "").trim().takeIf { it.isNotBlank() }
                ?: filtered.firstOrNull()?.thumbnailUrl

            return ThreadsResolvedPost(
                sourceUrl = originalUrl,
                platform = Platform.INSTAGRAM,
                title = caption ?: username?.let { "@$it Instagram 貼文" } ?: "Instagram 媒體",
                uploader = username,
                thumbnailUrl = thumb,
                mediaItems = filtered
            )
        }

        fun parseThreadsHtml(
            html: String,
            shortcode: String?,
            originalUrl: String
        ): ThreadsResolvedPost? = parseMetaHtml(html, shortcode, originalUrl, Platform.THREADS, videoOnly = false)

        fun parseMetaHtml(
            html: String,
            shortcode: String?,
            originalUrl: String,
            platform: Platform,
            videoOnly: Boolean = false
        ): ThreadsResolvedPost? {
            // 0. Check Instagram /embed/captioned/ contextJSON or gql_data first
            if (platform == Platform.INSTAGRAM) {
                contextJsonRegex.find(html)?.groupValues?.getOrNull(1)?.let { escaped ->
                    val unescaped = unescapeJsString(escaped)
                    val ctxObj = runCatching { JSONObject(unescaped) }.getOrNull()
                    val gqlData = ctxObj?.optJSONObject("gql_data")
                    if (gqlData != null) {
                        val parsed = parseInstagramApiJson(gqlData.toString(), originalUrl, videoOnly)
                        if (parsed != null && parsed.mediaItems.isNotEmpty()) return parsed
                    }
                }
                gqlDataRegex.find(html)?.groupValues?.getOrNull(1)?.let { rawGql ->
                    val parsed = parseInstagramApiJson(rawGql, originalUrl, videoOnly)
                    if (parsed != null && parsed.mediaItems.isNotEmpty()) return parsed
                }
            }

            val handleFromUrl = extractHandle(originalUrl)
            val fallbackTitle = ogTitleRegex.find(html)?.groupValues?.getOrNull(1)
                ?.let { unescapeHtml(it) }
                ?.takeIf { it.isNotBlank() }
                ?: handleFromUrl?.let { "@$it ${platform.displayName} 媒體" }
                ?: "${platform.displayName} 媒體"
            val fallbackThumb = ogImageRegex.find(html)?.groupValues?.getOrNull(1)?.let { unescapeHtml(it) }

            // 1. Parse embedded data-sjs JSON blocks
            var bestPost: JSONObject? = null
            var fallbackPost: JSONObject? = null

            for (match in jsonScriptRegex.findAll(html)) {
                val jsonText = match.groupValues[1]
                if (!jsonText.contains("video_versions") &&
                    !jsonText.contains("image_versions2") &&
                    !jsonText.contains("edge_sidecar_to_children")
                ) continue
                val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: continue

                // Check if GraphQL shortcode_media is nested inside script JSON
                if (jsonText.contains("edge_sidecar_to_children")) {
                    val gqlCandidate = findFirstObjectWithKey(root, "edge_sidecar_to_children")
                    if (gqlCandidate != null) {
                        val parsedGql = parseGraphQlMediaObject(gqlCandidate, originalUrl, videoOnly)
                        if (parsedGql != null && parsedGql.mediaItems.isNotEmpty()) return parsedGql
                    }
                }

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
                val rawItems = extractMediaItemsFromPost(chosenPost)
                val mediaItems = if (videoOnly) rawItems.filter { !it.isImage } else rawItems
                if (mediaItems.isNotEmpty()) {
                    val captionText = chosenPost.optJSONObject("caption")
                        ?.optString("text", "")
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                    val username = chosenPost.optJSONObject("user")
                        ?.optString("username", "")
                        ?.takeIf { it.isNotBlank() }
                        ?: handleFromUrl
                    val thumb = pickBestImageUrl(chosenPost.optJSONObject("image_versions2"))
                        ?: mediaItems.firstOrNull()?.thumbnailUrl
                        ?: mediaItems.firstOrNull { it.isImage }?.url
                        ?: fallbackThumb

                    return ThreadsResolvedPost(
                        sourceUrl = originalUrl,
                        platform = platform,
                        title = captionText ?: fallbackTitle,
                        uploader = username,
                        thumbnailUrl = thumb,
                        mediaItems = mediaItems
                    )
                }
            }

            // 2. Fallback: <video>/<source> or og:video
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
                    platform = platform,
                    title = fallbackTitle,
                    uploader = handleFromUrl,
                    thumbnailUrl = fallbackThumb,
                    mediaItems = htmlVideos.map {
                        ResolvedMediaItem(url = it, thumbnailUrl = fallbackThumb, isImage = false)
                    }
                )
            }

            // 3. Fallback: og:image photo post (NEVER used when videoOnly=true, e.g. Instagram Reels)
            if (!videoOnly &&
                !fallbackThumb.isNullOrBlank() &&
                !fallbackThumb.contains("static.cdninstagram.com/rsrc", ignoreCase = true)
            ) {
                return ThreadsResolvedPost(
                    sourceUrl = originalUrl,
                    platform = platform,
                    title = fallbackTitle,
                    uploader = handleFromUrl,
                    thumbnailUrl = fallbackThumb,
                    mediaItems = listOf(
                        ResolvedMediaItem(url = fallbackThumb, thumbnailUrl = fallbackThumb, isImage = true)
                    )
                )
            }

            return null
        }

        private fun findFirstObjectWithKey(node: Any?, key: String): JSONObject? {
            when (node) {
                is JSONObject -> {
                    if (node.has(key)) return node
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val found = findFirstObjectWithKey(node.opt(keys.next()), key)
                        if (found != null) return found
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        val found = findFirstObjectWithKey(node.opt(i), key)
                        if (found != null) return found
                    }
                }
            }
            return null
        }

        private fun collectPostObjects(node: Any?, out: MutableList<JSONObject>) {
            when (node) {
                is JSONObject -> {
                    val hasVideo = node.optJSONArray("video_versions")?.let { it.length() > 0 } == true
                    val hasImage = node.optJSONObject("image_versions2")
                        ?.optJSONArray("candidates")
                        ?.let { it.length() > 0 } == true
                    val hasCarousel = node.optJSONArray("carousel_media")?.let { it.length() > 0 } == true

                    if (hasVideo || hasCarousel || (hasImage && node.has("code"))) {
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

        private fun extractMediaItemsFromPost(post: JSONObject): List<ResolvedMediaItem> {
            val items = mutableListOf<ResolvedMediaItem>()
            val seenUrls = mutableSetOf<String>()

            val carousel = post.optJSONArray("carousel_media")
            if (carousel != null && carousel.length() > 0) {
                for (i in 0 until carousel.length()) {
                    val slide = carousel.optJSONObject(i) ?: continue
                    val slideThumb = pickBestImageUrl(slide.optJSONObject("image_versions2"))
                    val videoUrl = pickBestVideoUrl(slide.optJSONArray("video_versions"))
                    if (videoUrl != null && seenUrls.add(videoUrl)) {
                        items.add(ResolvedMediaItem(url = videoUrl, thumbnailUrl = slideThumb, isImage = false))
                    } else if (slideThumb != null && seenUrls.add(slideThumb)) {
                        items.add(ResolvedMediaItem(url = slideThumb, thumbnailUrl = slideThumb, isImage = true))
                    }
                }
            }

            if (items.isEmpty()) {
                val postThumb = pickBestImageUrl(post.optJSONObject("image_versions2"))
                val videoUrl = pickBestVideoUrl(post.optJSONArray("video_versions"))
                if (videoUrl != null && seenUrls.add(videoUrl)) {
                    items.add(ResolvedMediaItem(url = videoUrl, thumbnailUrl = postThumb, isImage = false))
                } else if (postThumb != null && seenUrls.add(postThumb)) {
                    items.add(ResolvedMediaItem(url = postThumb, thumbnailUrl = postThumb, isImage = true))
                }
            }

            return items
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

        private fun pickBestImageUrl(imageVersions2: JSONObject?): String? {
            val candidates = imageVersions2?.optJSONArray("candidates") ?: return null
            if (candidates.length() == 0) return null
            var bestUrl: String? = null
            var bestScore = -1L

            for (i in 0 until candidates.length()) {
                val obj = candidates.optJSONObject(i) ?: continue
                val url = obj.optString("url", "").trim()
                if (url.isBlank()) continue
                val width = obj.optLong("width", 0L)
                val height = obj.optLong("height", 0L)
                val score = if (width > 0 && height > 0) width * height else (candidates.length() - i).toLong()
                if (score > bestScore) {
                    bestScore = score
                    bestUrl = url
                }
            }
            return bestUrl
        }

        private fun unescapeJsString(raw: String): String {
            return raw
                .replace("\\\\", "\\")
                .replace("\\\"", "\"")
                .replace("\\/", "/")
                .replace("\\u0026", "&")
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
