package dev.videodownloader.app

import dev.videodownloader.app.core.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun isNewerVersion_comparesFourAndThreePartSemverCorrectly() {
        assertTrue(AppUpdateManager.isNewerVersion("v0.2.0.0", "0.1.2.0"))
        assertTrue(AppUpdateManager.isNewerVersion("v0.1.3.0", "0.1.2.0"))
        assertTrue(AppUpdateManager.isNewerVersion("v1.0.0", "0.1.2.0"))
        assertFalse(AppUpdateManager.isNewerVersion("v0.1.2.0", "0.1.2.0"))
        assertFalse(AppUpdateManager.isNewerVersion("v0.1.1.0", "0.1.2.0"))
    }

    @Test
    fun parseLatestReleaseJson_selectsApkAssetFromGitHubRelease() {
        val json = """
            {
              "tag_name": "v0.2.0.0",
              "html_url": "https://github.com/mouse170/Video_Downloader/releases/tag/v0.2.0.0",
              "body": "新增 GitHub 自動更新與 Facebook 支援",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 128,
                  "browser_download_url": "https://github.com/mouse170/Video_Downloader/releases/download/v0.2.0.0/checksums.txt"
                },
                {
                  "name": "VD_v0.2.0.0.apk",
                  "size": 100959168,
                  "browser_download_url": "https://github.com/mouse170/Video_Downloader/releases/download/v0.2.0.0/VD_v0.2.0.0.apk"
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdateManager.parseLatestReleaseJson(json)
        assertNotNull(release)
        assertEquals("v0.2.0.0", release!!.tagName)
        assertEquals("0.2.0.0", release.versionName)
        assertEquals("VD_v0.2.0.0.apk", release.apkName)
        assertEquals(100959168L, release.apkSizeBytes)
    }
}
