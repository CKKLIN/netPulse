package com.netpulse.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun compareSemanticVersions_handlesStandardAndMultiDigitVersions() {
        assertTrue(AppUpdater.compareSemanticVersions("0.1.1", "0.1.0") > 0)
        assertTrue(AppUpdater.compareSemanticVersions("v0.2.0", "0.1.9") > 0)
        assertTrue(AppUpdater.compareSemanticVersions("0.1.10", "0.1.2") > 0)
        assertEquals(0, AppUpdater.compareSemanticVersions("v0.1.0", "0.1.0"))
        assertTrue(AppUpdater.compareSemanticVersions("0.1.0", "0.1.1") < 0)
    }

    @Test
    fun compareSemanticVersions_prefersStableOverPrerelease() {
        assertTrue(AppUpdater.compareSemanticVersions("0.2.0", "0.2.0-rc1") > 0)
        assertTrue(AppUpdater.compareSemanticVersions("0.2.0-beta", "0.2.0") < 0)
    }

    @Test
    fun parseLatestReleaseJson_extractsApkAndSha256Assets() {
        val json = """
            {
              "tag_name": "v0.1.2",
              "draft": false,
              "html_url": "https://github.com/CKKLIN/netPulse/releases/tag/v0.1.2",
              "body": "Fix TLS issue\nAdd auto updater",
              "assets": [
                {
                  "name": "NetPulse-v0.1.2.apk",
                  "size": 12345678,
                  "browser_download_url": "https://github.com/CKKLIN/netPulse/releases/download/v0.1.2/NetPulse-v0.1.2.apk"
                },
                {
                  "name": "NetPulse-v0.1.2.apk.sha256",
                  "size": 84,
                  "browser_download_url": "https://github.com/CKKLIN/netPulse/releases/download/v0.1.2/NetPulse-v0.1.2.apk.sha256"
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdater.parseLatestReleaseJson(json)
        assertNotNull(release)
        assertEquals("v0.1.2", release?.tagName)
        assertEquals("0.1.2", release?.versionName)
        assertEquals("NetPulse-v0.1.2.apk", release?.apkName)
        assertEquals(12345678L, release?.apkSizeBytes)
        assertTrue(release?.sha256Url?.endsWith(".sha256") == true)
    }

    @Test
    fun parseLatestReleaseJson_returnsNullWhenNoApkAsset() {
        val json = """
            {
              "tag_name": "v0.1.2",
              "draft": false,
              "assets": []
            }
        """.trimIndent()

        assertNull(AppUpdater.parseLatestReleaseJson(json))
    }
}
