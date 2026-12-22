package dev.videodownloader.app.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import dev.videodownloader.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class GitHubReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long
)

sealed interface AppUpdateCheckResult {
    data class UpdateAvailable(val release: GitHubReleaseInfo) : AppUpdateCheckResult
    data class UpToDate(val currentVersion: String) : AppUpdateCheckResult
    data class Error(val message: String) : AppUpdateCheckResult
}

class AppUpdateManager(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    suspend fun checkForUpdate(
        currentVersion: String = BuildConfig.VERSION_NAME
    ): AppUpdateCheckResult = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "VideoDownloader/${BuildConfig.VERSION_NAME}")
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                if (response.code == 404) {
                    return@withContext AppUpdateCheckResult.Error(
                        "GitHub 倉庫尚未建立任何 Release 版本。"
                    )
                }
                if (response.code == 403) {
                    return@withContext AppUpdateCheckResult.Error(
                        "GitHub API 請求次數已達上限，請稍後再試或直接前往 Releases 頁面下載。"
                    )
                }
                if (!response.isSuccessful) {
                    return@withContext AppUpdateCheckResult.Error(
                        "無法連線至 GitHub 檢查更新（HTTP ${response.code}）。"
                    )
                }
                val body = response.body?.string().orEmpty()
                val release = parseLatestReleaseJson(body)
                    ?: return@withContext AppUpdateCheckResult.Error("此 GitHub Release 尚未附上 APK 安裝檔。")

                if (isNewerVersion(release.versionName, currentVersion)) {
                    AppUpdateCheckResult.UpdateAvailable(release)
                } else {
                    AppUpdateCheckResult.UpToDate(currentVersion)
                }
            }
        }.getOrElse { err ->
            AppUpdateCheckResult.Error(err.message ?: "檢查更新失敗，請確認網路連線。")
        }
    }

    fun getCachedApk(release: GitHubReleaseInfo): File? {
        val updatesDir = File(context.cacheDir, "updates")
        val target = File(updatesDir, safeApkFileName(release.apkName))
        if (!target.exists() || target.length() <= 0L) return null
        if (release.apkSizeBytes > 0L && target.length() != release.apkSizeBytes) return null
        return target
    }

    private fun safeApkFileName(rawName: String): String {
        return FileNameSanitizer.sanitize(
            rawName.removeSuffix(".apk"),
            maxBaseLength = 40
        ) + ".apk"
    }

    suspend fun downloadApk(
        release: GitHubReleaseInfo,
        onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.IO) {
        getCachedApk(release)?.let { cached ->
            onProgress(1f)
            return@withContext cached
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        updatesDir.listFiles()?.forEach { oldFile ->
            if (oldFile.isFile) oldFile.delete()
        }

        val fileName = safeApkFileName(release.apkName)
        val outFile = File(updatesDir, fileName)
        val partFile = File(updatesDir, "$fileName.part")

        val request = Request.Builder()
            .url(release.apkDownloadUrl)
            .header("Accept", "application/octet-stream")
            .header("User-Agent", "VideoDownloader/${BuildConfig.VERSION_NAME}")
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("下載更新檔失敗（HTTP ${response.code}）")
                }
                val body = response.body ?: throw IOException("GitHub APK 回傳內容為空")
                val totalLength = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
                val buffer = ByteArray(32 * 1024)
                var downloaded = 0L
                var lastEmitMs = 0L

                body.byteStream().use { input ->
                    partFile.outputStream().use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (totalLength > 0L && (now - lastEmitMs >= 150L || downloaded >= totalLength)) {
                                lastEmitMs = now
                                onProgress((downloaded.toFloat() / totalLength.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            }

            if (!partFile.exists() || partFile.length() <= 0L) {
                throw IOException("下載完成的 APK 檔案無效。")
            }
            if (outFile.exists()) outFile.delete()
            if (!partFile.renameTo(outFile)) {
                partFile.copyTo(outFile, overwrite = true)
                partFile.delete()
            }
        } catch (e: Exception) {
            partFile.delete()
            throw e
        }

        onProgress(1f)
        outFile
    }

    fun canRequestPackageInstalls(): Boolean {
        return context.packageManager.canRequestPackageInstalls()
    }

    fun buildUnknownSourcesSettingsIntent(): Intent {
        return Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun buildInstallIntent(apkFile: File): Intent {
        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    companion object {
        const val REPO_SLUG = "mouse170/Video_Downloader"
        const val LATEST_RELEASE_API = "https://api.github.com/repos/$REPO_SLUG/releases/latest"

        fun normalizeVersion(raw: String): String {
            return raw.trim().removePrefix("v").removePrefix("V")
        }

        fun isNewerVersion(remoteRaw: String, localRaw: String): Boolean {
            val remoteParts = parseNumericParts(normalizeVersion(remoteRaw))
            val localParts = parseNumericParts(normalizeVersion(localRaw))
            if (remoteParts.isEmpty()) return false
            val maxLen = maxOf(remoteParts.size, localParts.size)
            for (i in 0 until maxLen) {
                val r = remoteParts.getOrElse(i) { 0 }
                val l = localParts.getOrElse(i) { 0 }
                if (r > l) return true
                if (r < l) return false
            }
            return false
        }

        private fun parseNumericParts(version: String): List<Int> {
            val numericPrefix = version.substringBefore('-').substringBefore('+')
            return numericPrefix.split('.')
                .mapNotNull { segment ->
                    segment.takeWhile { it.isDigit() }.toIntOrNull()
                }
        }

        fun parseLatestReleaseJson(jsonText: String): GitHubReleaseInfo? {
            if (jsonText.isBlank()) return null
            val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
            val tagName = root.optString("tag_name", "").trim()
            if (tagName.isBlank()) return null

            val assets = root.optJSONArray("assets") ?: return null
            var chosenAsset: JSONObject? = null
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                if (chosenAsset == null ||
                    name.contains("release", ignoreCase = true) ||
                    name.contains("arm64", ignoreCase = true) ||
                    name.startsWith("VD_", ignoreCase = true)
                ) {
                    chosenAsset = asset
                    if (name.contains("arm64", ignoreCase = true) || name.startsWith("VD_", ignoreCase = true)) {
                        break
                    }
                }
            }

            val apk = chosenAsset ?: return null
            val downloadUrl = apk.optString("browser_download_url", "").trim()
            if (downloadUrl.isBlank()) return null

            return GitHubReleaseInfo(
                tagName = tagName,
                versionName = normalizeVersion(tagName),
                releaseNotes = root.optString("body", "").trim(),
                htmlUrl = root.optString("html_url", "https://github.com/$REPO_SLUG/releases"),
                apkName = apk.optString("name", "VideoDownloader.apk"),
                apkDownloadUrl = downloadUrl,
                apkSizeBytes = apk.optLong("size", 0L)
            )
        }
    }
}
