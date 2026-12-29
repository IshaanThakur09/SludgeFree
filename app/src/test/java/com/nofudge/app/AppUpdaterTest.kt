package com.nofudge.app

import com.nofudge.app.data.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppUpdaterTest {

    private val sampleDigest = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

    @Test
    fun versionComparisonHandlesSemverAndPrefixes() {
        assertTrue(AppUpdater.isNewerVersion("v2.0.5", "2.0.4"))
        assertTrue(AppUpdater.isNewerVersion("v2.0.10", "2.0.4"))
        assertTrue(AppUpdater.isNewerVersion("2.1", "2.0.9"))
        assertTrue(AppUpdater.isNewerVersion("v2.0.5", "2.0.5-rc.1"))
        assertFalse(AppUpdater.isNewerVersion("v2.0.4", "2.0.4"))
        assertFalse(AppUpdater.isNewerVersion("V2.0.4", "2.0.4"))
        assertFalse(AppUpdater.isNewerVersion("v2.0.3", "2.0.4"))
        assertFalse(AppUpdater.isNewerVersion("v2.0.5-rc.1", "2.0.5"))
        assertFalse(AppUpdater.isNewerVersion("nightly", "2.0.4"))
        assertNull(AppUpdater.parseVersion("release-latest"))
    }

    @Test
    fun parseReleasePrefersNonDebugApkAndDigestField() {
        val json = """
            {
              "tag_name": "v2.0.5",
              "name": "SludgeFree v2.0.5",
              "body": "Bug fixes and updater",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-29T10:00:00Z",
              "html_url": "https://github.com/IshaanThakur09/SludgeFree/releases/tag/v2.0.5",
              "assets": [
                {
                  "name": "SludgeFree-v2.0.5-debug.apk",
                  "size": 12000000,
                  "browser_download_url": "https://github.com/IshaanThakur09/SludgeFree/releases/download/v2.0.5/SludgeFree-v2.0.5-debug.apk",
                  "digest": "sha256:0000000000000000000000000000000000000000000000000000000000000000"
                },
                {
                  "name": "SludgeFree-v2.0.5.apk",
                  "size": 11352045,
                  "browser_download_url": "https://github.com/IshaanThakur09/SludgeFree/releases/download/v2.0.5/SludgeFree-v2.0.5.apk",
                  "digest": "sha256:$sampleDigest"
                }
              ]
            }
        """.trimIndent()

        val rel = AppUpdater.parseLatestReleaseJson(json)
        assertNotNull(rel)
        assertEquals("v2.0.5", rel!!.tagName)
        assertEquals("2.0.5", rel.version)
        assertEquals("SludgeFree-v2.0.5.apk", rel.apkName)
        assertEquals(11352045L, rel.apkSizeBytes)
        assertEquals(sampleDigest, rel.expectedSha256)
        assertEquals("GitHub asset digest", rel.sha256Source)
        assertNull(rel.sha256AssetUrl)
    }

    @Test
    fun parseReleaseDetectsCompanionSha256AndBodyFallback() {
        val withSidecar = """
            {
              "tag_name": "v2.0.6",
              "name": "v2.0.6",
              "body": "Minor fix",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/IshaanThakur09/SludgeFree/releases/tag/v2.0.6",
              "assets": [
                {
                  "name": "SludgeFree-v2.0.6.apk",
                  "size": 11000000,
                  "browser_download_url": "https://github.com/IshaanThakur09/SludgeFree/releases/download/v2.0.6/SludgeFree-v2.0.6.apk"
                },
                {
                  "name": "SludgeFree-v2.0.6.apk.sha256",
                  "size": 90,
                  "browser_download_url": "https://github.com/IshaanThakur09/SludgeFree/releases/download/v2.0.6/SludgeFree-v2.0.6.apk.sha256"
                }
              ]
            }
        """.trimIndent()

        val relSidecar = AppUpdater.parseLatestReleaseJson(withSidecar)
        assertNotNull(relSidecar)
        assertNull(relSidecar!!.expectedSha256)
        assertEquals(
            "https://github.com/IshaanThakur09/SludgeFree/releases/download/v2.0.6/SludgeFree-v2.0.6.apk.sha256",
            relSidecar.sha256AssetUrl
        )
        assertEquals("SHA-256 checksum asset", relSidecar.sha256Source)

        val withBody = """
            {
              "tag_name": "v2.0.7",
              "name": "v2.0.7",
              "body": "Notes here\nSHA256: $sampleDigest\n",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/IshaanThakur09/SludgeFree/releases/tag/v2.0.7",
              "assets": [
                {
                  "name": "SludgeFree-v2.0.7.apk",
                  "size": 11000000,
                  "browser_download_url": "https://github.com/IshaanThakur09/SludgeFree/releases/download/v2.0.7/SludgeFree-v2.0.7.apk"
                }
              ]
            }
        """.trimIndent()

        val relBody = AppUpdater.parseLatestReleaseJson(withBody)
        assertNotNull(relBody)
        assertEquals(sampleDigest, relBody!!.expectedSha256)
        assertEquals("Release notes", relBody.sha256Source)
    }

    @Test
    fun parseReleaseRejectsDraftPrereleaseUntrustedUrlAndMissingApk() {
        val draft = """
            {"tag_name":"v2.0.5","draft":true,"prerelease":false,"assets":[{"name":"a.apk","size":10,"browser_download_url":"https://github.com/a/b/a.apk"}]}
        """.trimIndent()
        val pre = """
            {"tag_name":"v2.0.5","draft":false,"prerelease":true,"assets":[{"name":"a.apk","size":10,"browser_download_url":"https://github.com/a/b/a.apk"}]}
        """.trimIndent()
        val untrusted = """
            {"tag_name":"v2.0.5","draft":false,"prerelease":false,"assets":[{"name":"a.apk","size":10,"browser_download_url":"https://evil.example/a.apk"}]}
        """.trimIndent()
        val httpOnly = """
            {"tag_name":"v2.0.5","draft":false,"prerelease":false,"assets":[{"name":"a.apk","size":10,"browser_download_url":"http://github.com/a/b/a.apk"}]}
        """.trimIndent()
        val noApk = """
            {"tag_name":"v2.0.5","draft":false,"prerelease":false,"assets":[{"name":"notes.txt","size":10,"browser_download_url":"https://github.com/a/b/notes.txt"}]}
        """.trimIndent()
        val uploading = """
            {"tag_name":"v2.0.5","draft":false,"prerelease":false,"assets":[{"name":"a.apk","state":"starter","size":10,"browser_download_url":"https://github.com/a/b/a.apk"}]}
        """.trimIndent()

        assertNull(AppUpdater.parseLatestReleaseJson(draft))
        assertNull(AppUpdater.parseLatestReleaseJson(pre))
        assertNull(AppUpdater.parseLatestReleaseJson(untrusted))
        assertNull(AppUpdater.parseLatestReleaseJson(httpOnly))
        assertNull(AppUpdater.parseLatestReleaseJson(noApk))
        assertNull(AppUpdater.parseLatestReleaseJson(uploading))
    }

    @Test
    fun parseSha256TextSupportsSingleAndMultiLineFormats() {
        val otherDigest = "1111111111111111111111111111111111111111111111111111111111111111"
        val multi = """
            $otherDigest  other.apk
            ${sampleDigest.uppercase()} *SludgeFree-v2.0.5.apk
        """.trimIndent()
        assertEquals(sampleDigest, AppUpdater.parseSha256Text(multi, "SludgeFree-v2.0.5.apk"))
        assertNull(AppUpdater.parseSha256Text(multi, "missing.apk"))
        assertEquals(sampleDigest, AppUpdater.parseSha256Text(sampleDigest))
        assertEquals(sampleDigest, AppUpdater.parseSha256Text("$sampleDigest  SludgeFree-v2.0.5.apk"))
        assertNull(AppUpdater.parseSha256Text("not-a-hash"))
    }

    @Test
    fun urlAllowlistAndSanitizationAndFileDigest() {
        assertTrue(AppUpdater.isAllowedDownloadUrl("https://github.com/IshaanThakur09/SludgeFree/releases/download/v2.0.5/app.apk"))
        assertTrue(AppUpdater.isAllowedDownloadUrl("https://objects.githubusercontent.com/some/path"))
        assertTrue(AppUpdater.isAllowedDownloadUrl("https://release-assets.githubusercontent.com/some/path"))
        assertFalse(AppUpdater.isAllowedDownloadUrl("http://github.com/IshaanThakur09/SludgeFree/releases/download/v2.0.5/app.apk"))
        assertFalse(AppUpdater.isAllowedDownloadUrl("https://evil.example/app.apk"))
        assertFalse(AppUpdater.isAllowedDownloadUrl("https://github.com@evil.example/app.apk"))
        assertFalse(AppUpdater.isAllowedDownloadUrl("file:///sdcard/app.apk"))

        assertEquals("evil.apk", AppUpdater.sanitizeApkFileName("../../evil.apk"))
        assertEquals("SludgeFree_v2.0.5.apk", AppUpdater.sanitizeApkFileName("SludgeFree v2.0.5"))

        val tmp = File.createTempFile("sludgefree-sha-test", ".bin")
        try {
            tmp.writeBytes("abc".toByteArray(Charsets.UTF_8))
            assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                AppUpdater.computeSha256Hex(tmp)
            )
        } finally {
            tmp.delete()
        }
    }
}
