package dev.videodownloader.app

import dev.videodownloader.app.core.FacebookExtractor
import dev.videodownloader.app.domain.model.MediaCategory
import dev.videodownloader.app.domain.model.Platform
import dev.videodownloader.app.domain.model.UrlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FacebookExtractorTest {

    @Test
    fun detectPlatform_recognizesAllFacebookDomains() {
        assertEquals(Platform.FACEBOOK, UrlParser.detectPlatform("https://www.facebook.com/watch/?v=123456"))
        assertEquals(Platform.FACEBOOK, UrlParser.detectPlatform("https://fb.watch/abc123XYZ/"))
        assertEquals(Platform.FACEBOOK, UrlParser.detectPlatform("https://m.facebook.com/reel/987654321"))
        assertEquals(Platform.FACEBOOK, UrlParser.detectPlatform("https://www.facebook.com/share/p/1AbCdEf/"))
        assertTrue(UrlParser.isSupportedUrl("https://fb.watch/abc123XYZ/"))
        assertTrue(FacebookExtractor.isLikelyPhotoPostUrl("https://www.facebook.com/share/p/1AbCdEf/"))
    }

    @Test
    fun parseFacebookHtml_prefersHdVideoOverSd() {
        val html = """
            <html>
              <head>
                <meta property="og:title" content="測試 Facebook 影片標題" />
                <meta property="og:image" content="https://scontent.xx.fbcdn.net/thumb.jpg" />
              </head>
              <body>
                <script>
                  {"browser_native_sd_url":"https:\/\/video.xx.fbcdn.net\/sd.mp4?a=1\u0026b=2",
                   "browser_native_hd_url":"https:\/\/video.xx.fbcdn.net\/hd.mp4?a=1\u0026b=2"}
                </script>
              </body>
            </html>
        """.trimIndent()

        val parsed = FacebookExtractor.parseFacebookHtml(html, "https://www.facebook.com/reel/123")
        assertNotNull(parsed)
        assertEquals("測試 Facebook 影片標題", parsed!!.title)
        assertEquals(MediaCategory.VIDEO, parsed.mediaCategory)
        assertEquals(listOf("https://video.xx.fbcdn.net/hd.mp4?a=1&b=2"), parsed.mediaItems.map { it.url })
    }

    @Test
    fun parseFacebookHtml_extractsMultiplePhotos() {
        val html = """
            <html>
              <head>
                <meta property="og:title" content="FB 相簿貼文" />
              </head>
              <body>
                <script>
                  {"photo_image":{"uri":"https:\/\/scontent.xx.fbcdn.net\/p1.jpg"}},
                  {"photo_image":{"uri":"https:\/\/scontent.xx.fbcdn.net\/p2.jpg"}}
                </script>
              </body>
            </html>
        """.trimIndent()

        val parsed = FacebookExtractor.parseFacebookHtml(html, "https://www.facebook.com/share/p/xyz")
        assertNotNull(parsed)
        assertEquals(MediaCategory.PHOTO, parsed!!.mediaCategory)
        assertEquals(2, parsed.photoCount)
        assertEquals(
            listOf("https://scontent.xx.fbcdn.net/p1.jpg", "https://scontent.xx.fbcdn.net/p2.jpg"),
            parsed.mediaItems.map { it.url }
        )
    }
}
