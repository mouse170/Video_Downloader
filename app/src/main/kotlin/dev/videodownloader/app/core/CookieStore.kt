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

data class CookieStatus(
    val hasInstagramSession: Boolean = false,
    val hasThreadsSession: Boolean = false,
    val hasFacebookSession: Boolean = false,
    val totalCookieCount: Int = 0,
    val lastUpdatedAt: Long? = null
) {
    val hasAnySession: Boolean get() = hasInstagramSession || hasThreadsSession || hasFacebookSession
    val hasSavedFile: Boolean get() = totalCookieCount > 0
}

class CookieStore(private val context: Context) {

    private val encryptedFile: File
        get() = File(context.filesDir, "cookies_store.enc")

    private val _cookieStatus = MutableStateFlow(loadSavedStatusSync())
    val cookieStatus: StateFlow<CookieStatus> = _cookieStatus.asStateFlow()

    val hasSavedCookies: StateFlow<Boolean>
        get() = _hasSavedCookies
    private val _hasSavedCookies = MutableStateFlow(_cookieStatus.value.hasSavedFile)

    fun inspectLiveWebViewCookies(): CookieStatus {
        val cookieManager = runCatching { CookieManager.getInstance() }.getOrNull()
            ?: return CookieStatus()

        val igPairs = parseCookieHeader(cookieManager.getCookie("https://www.instagram.com"))
        val threadsComPairs = parseCookieHeader(cookieManager.getCookie("https://www.threads.com"))
        val threadsNetPairs = parseCookieHeader(cookieManager.getCookie("https://www.threads.net"))
        val fbPairs = parseCookieHeader(cookieManager.getCookie("https://www.facebook.com"))
        val mFbPairs = parseCookieHeader(cookieManager.getCookie("https://m.facebook.com"))

        val hasIgSession = igPairs.containsKey("sessionid") && igPairs["sessionid"]?.isNotBlank() == true
        val hasThreadsSession =
            (threadsComPairs.containsKey("sessionid") && threadsComPairs["sessionid"]?.isNotBlank() == true) ||
                (threadsNetPairs.containsKey("sessionid") && threadsNetPairs["sessionid"]?.isNotBlank() == true)
        val hasFbSession =
            (fbPairs["c_user"]?.isNotBlank() == true && fbPairs["xs"]?.isNotBlank() == true) ||
                (mFbPairs["c_user"]?.isNotBlank() == true && mFbPairs["xs"]?.isNotBlank() == true)

        return CookieStatus(
            hasInstagramSession = hasIgSession,
            hasThreadsSession = hasThreadsSession,
            hasFacebookSession = hasFbSession,
            totalCookieCount = igPairs.size + threadsComPairs.size + threadsNetPairs.size + fbPairs.size + mFbPairs.size,
            lastUpdatedAt = null
        )
    }

    suspend fun saveFromWebView(): CookieStatus = withContext(Dispatchers.IO) {
        val cookieManager = CookieManager.getInstance()
        cookieManager.flush()

        val targetDomains = listOf(
            "https://www.instagram.com" to ".instagram.com",
            "https://www.threads.net" to ".threads.net",
            "https://www.threads.com" to ".threads.com",
            "https://www.facebook.com" to ".facebook.com",
            "https://m.facebook.com" to ".facebook.com"
        )

        val lines = mutableListOf("# Netscape HTTP Cookie File")
        var cookieCount = 0
        var hasIgSession = false
        var hasThreadsSession = false
        var hasFbCUser = false
        var hasFbXs = false
        val seenEntries = mutableSetOf<String>()

        for ((url, domain) in targetDomains) {
            val pairs = parseCookieHeader(cookieManager.getCookie(url))
            pairs.forEach { (name, value) ->
                if (name.isNotEmpty() && value.isNotEmpty() && seenEntries.add("$domain|$name")) {
                    lines.add("$domain\tTRUE\t/\tTRUE\t0\t$name\t$value")
                    cookieCount++
                    if (name == "sessionid") {
                        if (domain.contains("instagram")) hasIgSession = true
                        if (domain.contains("threads")) hasThreadsSession = true
                    }
                    if (domain.contains("facebook")) {
                        if (name == "c_user") hasFbCUser = true
                        if (name == "xs") hasFbXs = true
                    }
                }
            }
        }
        val hasFbSession = hasFbCUser && hasFbXs

        if (cookieCount == 0 || (!hasIgSession && !hasThreadsSession && !hasFbSession)) {
            return@withContext CookieStatus(
                hasInstagramSession = hasIgSession,
                hasThreadsSession = hasThreadsSession,
                hasFacebookSession = hasFbSession,
                totalCookieCount = cookieCount,
                lastUpdatedAt = null
            )
        }

        val payload = lines.joinToString("\n").toByteArray(Charsets.UTF_8)
        writeEncrypted(payload)
        val status = CookieStatus(
            hasInstagramSession = hasIgSession,
            hasThreadsSession = hasThreadsSession,
            hasFacebookSession = hasFbSession,
            totalCookieCount = cookieCount,
            lastUpdatedAt = System.currentTimeMillis()
        )
        _cookieStatus.value = status
        _hasSavedCookies.value = true
        status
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
        _cookieStatus.value = CookieStatus()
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
                    val domain = parts[0].lowercase().trimStart('.')
                    val name = parts[5].trim()
                    val value = parts[6].trim()
                    val matchesDomain = targetDomains.any { rawTarget ->
                        val target = rawTarget.lowercase().trimStart('.')
                        domain == target || domain.endsWith(".$target")
                    }
                    if (name.isNotEmpty() && value.isNotEmpty() && matchesDomain) {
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

    private fun loadSavedStatusSync(): CookieStatus {
        val plainBytes = readDecrypted() ?: return CookieStatus()
        val text = plainBytes.toString(Charsets.UTF_8)
        var count = 0
        var hasIg = false
        var hasThreads = false
        var hasFbCUser = false
        var hasFbXs = false
        text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .forEach { line ->
                val parts = line.split('\t')
                if (parts.size >= 7) {
                    count++
                    val domain = parts[0].lowercase()
                    val name = parts[5].trim()
                    val value = parts[6].trim()
                    if (value.isNotEmpty()) {
                        if (name == "sessionid") {
                            if (domain.contains("instagram")) hasIg = true
                            if (domain.contains("threads")) hasThreads = true
                        }
                        if (domain.contains("facebook")) {
                            if (name == "c_user") hasFbCUser = true
                            if (name == "xs") hasFbXs = true
                        }
                    }
                }
            }
        return CookieStatus(
            hasInstagramSession = hasIg,
            hasThreadsSession = hasThreads,
            hasFacebookSession = hasFbCUser && hasFbXs,
            totalCookieCount = count,
            lastUpdatedAt = encryptedFile.lastModified().takeIf { it > 0L }
        )
    }

    private fun parseCookieHeader(rawHeader: String?): Map<String, String> {
        if (rawHeader.isNullOrBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        rawHeader.split(';')
            .map { it.trim() }
            .filter { it.contains('=') }
            .forEach { pair ->
                val idx = pair.indexOf('=')
                val name = pair.substring(0, idx).trim()
                val value = pair.substring(idx + 1).trim()
                if (name.isNotEmpty() && value.isNotEmpty()) {
                    result[name] = value
                }
            }
        return result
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
