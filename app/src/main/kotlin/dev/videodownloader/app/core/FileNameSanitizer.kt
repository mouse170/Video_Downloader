package dev.videodownloader.app.core

import java.util.Locale

object FileNameSanitizer {
    private val illegalCharsRegex = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]""")
    private val whitespaceRegex = Regex("""\s+""")

    fun sanitize(rawTitle: String, suffixId: String? = null, maxBaseLength: Int = 80): String {
        val cleaned = rawTitle
            .replace(illegalCharsRegex, " ")
            .replace(whitespaceRegex, " ")
            .trim()
            .trim('.')

        val fallback = if (cleaned.isBlank()) "video" else cleaned
        val suffix = suffixId
            ?.replace(Regex("[^A-Za-z0-9_-]"), "")
            ?.take(8)
            ?.takeIf { it.isNotBlank() }

        val maxTitlePart = if (suffix != null) (maxBaseLength - suffix.length - 1).coerceAtLeast(16) else maxBaseLength
        val truncated = fallback.take(maxTitlePart).trim().trimEnd('.')

        return if (suffix != null) "${truncated}_$suffix" else truncated
    }

    fun mimeTypeForExtension(ext: String, isAudio: Boolean): String {
        return when (ext.lowercase(Locale.US)) {
            "mp4", "m4v" -> "video/mp4"
            "webm" -> if (isAudio) "audio/webm" else "video/webm"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "m4a" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "opus" -> "audio/opus"
            "ogg" -> "audio/ogg"
            "aac" -> "audio/aac"
            else -> if (isAudio) "audio/mp4" else "video/mp4"
        }
    }
}
