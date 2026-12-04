package dev.videodownloader.app.core

import java.util.Locale

object FileNameSanitizer {
    private val illegalCharsRegex = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]""")
    private val whitespaceRegex = Regex("""\s+""")
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif")

    fun sanitize(rawTitle: String, suffixId: String? = null, maxBaseLength: Int = 80): String {
        val cleaned = rawTitle
            .replace(illegalCharsRegex, " ")
            .replace(whitespaceRegex, " ")
            .trim()
            .trim('.')

        val fallback = if (cleaned.isBlank()) "media" else cleaned
        val suffix = suffixId
            ?.replace(Regex("[^A-Za-z0-9_-]"), "")
            ?.take(8)
            ?.takeIf { it.isNotBlank() }

        val maxTitlePart = if (suffix != null) (maxBaseLength - suffix.length - 1).coerceAtLeast(16) else maxBaseLength
        val truncated = fallback.take(maxTitlePart).trim().trimEnd('.')

        return if (suffix != null) "${truncated}_$suffix" else truncated
    }

    fun isImageExtension(ext: String): Boolean = ext.lowercase(Locale.US) in imageExtensions

    fun mimeTypeForExtension(ext: String): String {
        return when (ext.lowercase(Locale.US)) {
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "gif" -> "image/gif"
            else -> "video/mp4"
        }
    }
}
