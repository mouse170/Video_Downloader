package dev.videodownloader.app.core

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

data class SavedMediaResult(
    val uri: Uri,
    val displayName: String
)

class MediaStoreSaver(private val context: Context) {

    fun saveToMediaStore(
        sourceFile: File,
        desiredBaseName: String,
        isAudio: Boolean
    ): SavedMediaResult {
        val ext = sourceFile.extension.ifBlank { if (isAudio) "m4a" else "mp4" }
        val safeBase = FileNameSanitizer.sanitize(desiredBaseName)
        val displayName = "$safeBase.$ext"
        val mimeType = FileNameSanitizer.mimeTypeForExtension(ext, isAudio)

        val collectionUri = if (isAudio) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }

        val relativePath = if (isAudio) {
            "${Environment.DIRECTORY_MUSIC}/VideoDownloader"
        } else {
            "${Environment.DIRECTORY_MOVIES}/VideoDownloader"
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val targetUri = resolver.insert(collectionUri, values)
            ?: throw IOException("無法建立 MediaStore 媒體項目：$displayName")

        try {
            resolver.openOutputStream(targetUri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: throw IOException("無法開啟 MediaStore 輸出串流：$targetUri")

            val publishValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(targetUri, publishValues, null, null)

            return SavedMediaResult(uri = targetUri, displayName = displayName)
        } catch (e: Exception) {
            runCatching { resolver.delete(targetUri, null, null) }
            throw e
        }
    }
}
