package dev.videodownloader.app

import dev.videodownloader.app.core.ThreadsExtractor
import dev.videodownloader.app.domain.model.MediaCategory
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
        assertEquals(MediaCategory.VIDEO, parsed.mediaCategory)
        assertEquals(listOf("https://cdn.example.com/hd.mp4"), parsed.mediaItems.map { it.url })
    }

    @Test
    fun parseThreadsHtml_extractsMixedPhotoAndVideoCarousel() {
        val html = """
            <html>
              <body>
                <script type="application/json" data-sjs>
                {
                  "post": {
                    "code": "DgaMix777",
                    "caption": {"text": "混合輪播貼文"},
                    "user": {"username": "mouse_170"},
                    "carousel_media": [
                      {
                        "image_versions2": {
                          "candidates": [
                            {"url": "https://cdn.example.com/photo_low.jpg", "width": 640, "height": 640},
                            {"url": "https://cdn.example.com/photo_hd.jpg", "width": 1440, "height": 1440}
                          ]
                        }
                      },
                      {
                        "video_versions": [
                          {"url": "https://cdn.example.com/clip_hd.mp4", "width": 1080, "height": 1920}
                        ]
                      }
                    ]
                  }
                }
                </script>
              </body>
            </html>
        """.trimIndent()

        val url = "https://www.threads.com/@mouse_170/post/DgaMix777"
        val parsed = ThreadsExtractor.parseThreadsHtml(html, "DgaMix777", url)

        assertNotNull(parsed)
        assertEquals(MediaCategory.MIXED, parsed!!.mediaCategory)
        assertEquals(1, parsed.photoCount)
        assertEquals(1, parsed.videoCount)
        assertEquals(
            listOf("https://cdn.example.com/photo_hd.jpg", "https://cdn.example.com/clip_hd.mp4"),
            parsed.mediaItems.map { it.url }
        )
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
        assertEquals(MediaCategory.VIDEO, parsed.mediaCategory)
        assertEquals(listOf("https://cdn.example.com/embed_video.mp4?a=1&b=2"), parsed.mediaItems.map { it.url })
    }

    @Test
    fun parseMetaHtml_instagramReelNeverFallsBackToCoverPhoto() {
        val coverOnlyHtml = """
            <html>
              <head>
                <meta property="og:image" content="https://cdn.example.com/reel_cover.jpg" />
              </head>
              <body></body>
            </html>
        """.trimIndent()

        val reelUrl = "https://www.instagram.com/reel/C9ReelTest123/"
        val parsed = ThreadsExtractor.parseMetaHtml(
            html = coverOnlyHtml,
            shortcode = "C9ReelTest123",
            originalUrl = reelUrl,
            platform = dev.videodownloader.app.domain.model.Platform.INSTAGRAM,
            videoOnly = true
        )
        org.junit.Assert.assertNull(parsed)
        org.junit.Assert.assertTrue(dev.videodownloader.app.domain.model.UrlParser.isInstagramReel(reelUrl))
    }

    @Test
    fun carouselIndexEncoding_roundTripsSelectedIndices() {
        val encoded = ThreadsExtractor.encodeSelectedIndices(setOf(4, 0, 2))
        assertEquals("indices:0,2,4", encoded)
        assertEquals(setOf(0, 2, 4), ThreadsExtractor.parseSelectedIndices(encoded))
    }

    @Test
    fun parseInstagramApiJson_parsesGraphQlMixedSidecarCarousel() {
        val gqlJson = """
            {
              "data": {
                "xdt_shortcode_media": {
                  "shortcode": "DgfHuhxzeZj",
                  "display_url": "https://cdn.example.com/cover.jpg",
                  "owner": {"username": "fallingin_fall"},
                  "edge_media_to_caption": {
                    "edges": [{"node": {"text": "IG 14 張混合貼文"}}]
                  },
                  "edge_sidecar_to_children": {
                    "edges": [
                      {"node": {"is_video": false, "display_url": "https://cdn.example.com/pic1.jpg"}},
                      {"node": {"is_video": true, "display_url": "https://cdn.example.com/vid2_thumb.jpg", "video_url": "https://cdn.example.com/vid2.mp4"}},
                      {"node": {"is_video": false, "display_url": "https://cdn.example.com/pic3.jpg"}}
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val parsed = ThreadsExtractor.parseInstagramApiJson(
            jsonText = gqlJson,
            originalUrl = "https://www.instagram.com/p/DgfHuhxzeZj/"
        )

        assertNotNull(parsed)
        assertEquals("fallingin_fall", parsed!!.uploader)
        assertEquals(MediaCategory.MIXED, parsed.mediaCategory)
        assertEquals(2, parsed.photoCount)
        assertEquals(1, parsed.videoCount)
        assertEquals(
            listOf(
                "https://cdn.example.com/pic1.jpg",
                "https://cdn.example.com/vid2.mp4",
                "https://cdn.example.com/pic3.jpg"
            ),
            parsed.mediaItems.map { it.url }
        )
        org.junit.Assert.assertTrue(ThreadsExtractor.instagramShortcodeToMediaId("DgfHuhxzeZj") > 0L)
    }
}
