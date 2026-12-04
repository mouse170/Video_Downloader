package dev.videodownloader.app

import dev.videodownloader.app.core.ThreadsExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ThreadsExtractorTest {

    @Test
    fun parseThreadsHtml_extractsExactShortcodeVideoFromSjsJson() {
        val html = """
            <html>
              <head>
                <meta property="og:image" content="https://cdn.example.com/thumb.jpg" />
              </head>
              <body>
                <script type="application/json" data-sjs>
                {
                  "require": [[
                    "RelayPrefetchedStreamCache", "next", [], [
                      {
                        "__bbox": {
                          "result": {
                            "data": {
                              "containing_thread": {
                                "thread_items": [
                                  {
                                    "post": {
                                      "code": "OTHER123",
                                      "video_versions": [{"url": "https://cdn.example.com/wrong.mp4", "width": 720, "height": 1280}]
                                    }
                                  },
                                  {
                                    "post": {
                                      "code": "DgaTest999",
                                      "caption": {"text": "測試 Threads 影片標題"},
                                      "user": {"username": "mouse_170"},
                                      "video_versions": [
                                        {"url": "https://cdn.example.com/low.mp4", "width": 480, "height": 854},
                                        {"url": "https://cdn.example.com/hd.mp4", "width": 1080, "height": 1920}
                                      ]
                                    }
                                  }
                                ]
                              }
                            }
                          }
                        }
                      }
                    ]
                  ]]
                }
                </script>
              </body>
            </html>
        """.trimIndent()

        val url = "https://www.threads.com/@mouse_170/post/DgaTest999?xmt=AQF"
        val parsed = ThreadsExtractor.parseThreadsHtml(
            html = html,
            shortcode = ThreadsExtractor.extractShortcode(url),
            originalUrl = url
        )

        assertNotNull(parsed)
        assertEquals("測試 Threads 影片標題", parsed!!.title)
        assertEquals("mouse_170", parsed.uploader)
        assertEquals(listOf("https://cdn.example.com/hd.mp4"), parsed.videoUrls)
    }

    @Test
    fun parseThreadsHtml_fallsBackToEmbedVideoTag() {
        val embedHtml = """
            <html>
              <head>
                <meta property="og:description" content="Embed 影片測試" />
              </head>
              <body>
                <video src="https://cdn.example.com/embed_video.mp4?a=1&amp;b=2"></video>
              </body>
            </html>
        """.trimIndent()

        val url = "https://www.threads.com/@mouse_170/post/DgaEmbed1"
        val parsed = ThreadsExtractor.parseThreadsHtml(
            html = embedHtml,
            shortcode = "DgaEmbed1",
            originalUrl = url
        )

        assertNotNull(parsed)
        assertEquals("Embed 影片測試", parsed!!.title)
        assertEquals(listOf("https://cdn.example.com/embed_video.mp4?a=1&b=2"), parsed.videoUrls)
    }
}
