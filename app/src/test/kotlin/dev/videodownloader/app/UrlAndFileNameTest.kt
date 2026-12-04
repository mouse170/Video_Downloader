package dev.videodownloader.app

import dev.videodownloader.app.core.FileNameSanitizer
import dev.videodownloader.app.domain.model.Platform
import dev.videodownloader.app.domain.model.UrlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlAndFileNameTest {

    @Test
    fun extractUrl_extractsFromSharedTextWithCaption() {
        val raw = "看看這支影片 https://youtu.be/dQw4w9WgXcQ?si=abc123! 超讚"
        assertEquals("https://youtu.be/dQw4w9WgXcQ?si=abc123", UrlParser.extractUrl(raw))
        assertEquals(Platform.YOUTUBE, UrlParser.detectPlatform("https://youtu.be/dQw4w9WgXcQ"))
    }

    @Test
    fun detectPlatform_recognizesInstagramAndThreads() {
        assertEquals(
            Platform.INSTAGRAM,
            UrlParser.detectPlatform("https://www.instagram.com/reel/C1234567890/")
        )
        assertEquals(
            Platform.THREADS,
            UrlParser.detectPlatform("https://www.threads.net/@user/post/C987654321")
        )
        assertEquals(
            Platform.THREADS,
            UrlParser.detectPlatform("https://www.threads.com/@user/post/C987654321")
        )
        assertNull(UrlParser.extractUrl("這段文字沒有任何網址"))
    }

    @Test
    fun fileNameSanitizer_stripsIllegalCharsAndLimitsLength() {
        val dirty = "測試:影片/標題*含?非法<字元>|" + "A".repeat(120)
        val result = FileNameSanitizer.sanitize(dirty, suffixId = "id123456", maxBaseLength = 80)
        assertTrue(result.length <= 80)
        assertTrue(!result.contains('/'))
        assertTrue(!result.contains(':'))
        assertTrue(!result.contains('*'))
        assertTrue(result.endsWith("_id123456"))
    }
}
