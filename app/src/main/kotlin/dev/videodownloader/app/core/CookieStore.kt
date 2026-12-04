package dev.videodownloader.app.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class CookieStore(private val context: Context) {

    private val encryptedFile: File
        get() = File(context.filesDir, "cookies_store.enc")

    private val _hasSavedCookies = MutableStateFlow(encryptedFile.exists() && encryptedFile.length() > 16)
    val hasSavedCookies: StateFlow<Boolean> = _hasSavedCookies.asStateFlow()

    suspend fun saveFromWebView(): Boolean = withContext(Dispatchers.IO) {
        val cookieManager = CookieManager.getInstance()
        cookieManager.flush()

        val targetDomains = listOf(
            "https://www.instagram.com" to ".instagram.com",
            "https://www.threads.net" to ".threads.net",
            "https://www.threads.com" to ".threads.com"
        )

        val lines = mutableListOf("# Netscape HTTP Cookie File")
        var cookieCount = 0

        for ((url, domain) in targetDomains) {
            val rawHeader = cookieManager.getCookie(url) ?: continue
            rawHeader.split(';')
                .map { it.trim() }
                .filter { it.contains('=') }
                .forEach { pair ->
                    val idx = pair.indexOf('=')
                    val name = pair.substring(0, idx).trim()
                    val value = pair.substring(idx + 1).trim()
                    if (name.isNotEmpty() && value.isNotEmpty()) {
                        // domain \t includeSubdomains \t path \t secure \t expiry \t name \t value
                        lines.add("$domain\tTRUE\t/\tTRUE\t0\t$name\t$value")
                        cookieCount++
                    }
                }
        }

        if (cookieCount == 0) {
            return@withContext false
        }

        val payload = lines.joinToString("\n").toByteArray(Charsets.UTF_8)
        writeEncrypted(payload)
        _hasSavedCookies.value = true
        true
    }

    suspend fun clearCookies() = withContext(Dispatchers.IO) {
        if (encryptedFile.exists()) {
            encryptedFile.delete()
        }
        runCatching {
            val cookieManager = CookieManager.getInstance()
            cookieManager.removeAllCookies(null)
            cookieManager.flush()
        }
        _hasSavedCookies.value = false
    }

    suspend fun getCookieHeaderForDomains(targetDomains: List<String>): String? = withContext(Dispatchers.IO) {
        val plainBytes = readDecrypted() ?: return@withContext null
        val text = plainBytes.toString(Charsets.UTF_8)
        val pairs = linkedMapOf<String, String>()
        text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .forEach { line ->
                val parts = line.split('\t')
                if (parts.size >= 7) {
                    val domain = parts[0].lowercase()
                    val name = parts[5].trim()
                    val value = parts[6].trim()
                    if (name.isNotEmpty() && targetDomains.any { domain.contains(it.lowercase()) }) {
                        pairs[name] = value
                    }
                }
            }
        if (pairs.isEmpty()) null else pairs.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    suspend fun <T> withTempCookieFile(block: suspend (File?) -> T): T {
        val plainBytes = withContext(Dispatchers.IO) { readDecrypted() }
        if (plainBytes == null) {
            return block(null)
        }

        val tempDir = File(context.cacheDir, "cookie_tmp").apply { mkdirs() }
        val tempFile = File(tempDir, "ck_${UUID.randomUUID()}.txt")
        return try {
            withContext(Dispatchers.IO) {
                tempFile.writeBytes(plainBytes)
            }
            block(tempFile)
        } finally {
            withContext(Dispatchers.IO) {
                if (tempFile.exists()) {
                    runCatching { tempFile.writeBytes(ByteArray(0)) }
                    tempFile.delete()
                }
            }
        }
    }

    private fun writeEncrypted(plainText: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plainText)

        encryptedFile.outputStream().use { out ->
            out.write(iv.size)
            out.write(iv)
            out.write(cipherText)
        }
    }

    private fun readDecrypted(): ByteArray? {
        if (!encryptedFile.exists() || encryptedFile.length() <= 16) return null
        return runCatching {
            val bytes = encryptedFile.readBytes()
            val ivLen = bytes[0].toInt() and 0xFF
            val iv = bytes.copyOfRange(1, 1 + ivLen)
            val cipherText = bytes.copyOfRange(1 + ivLen, bytes.size)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            cipher.doFinal(cipherText)
        }.getOrNull()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "video_downloader_cookie_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
