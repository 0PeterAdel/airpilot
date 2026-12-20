// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.update.AppUpdateManager
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AppUpdateManagerTest {
    @Test
    fun semverComparison_handlesPrefixesAndSuffixes() {
        assertTrue(AppUpdateManager.isNewerVersion("v1.2.1", "1.2.0"))
        assertTrue(AppUpdateManager.isNewerVersion("1.3.0", "1.2.9"))
        assertTrue(AppUpdateManager.isNewerVersion("v2.0.0", "1.9.9"))
        assertTrue(AppUpdateManager.isNewerVersion("v1.2.1", "1.2.0-debug"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.2.0", "1.2.0"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.2.0", "1.2.0-debug"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.1.9", "1.2.0"))
        assertFalse(AppUpdateManager.isNewerVersion("not-a-version", "1.2.0"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.2.1", ""))
        assertFalse(AppUpdateManager.isStableReleaseTag("v1.3.0-beta.1"))
        assertFalse(AppUpdateManager.isStableReleaseTag("v1.3.0-rc1"))
        assertTrue(AppUpdateManager.isStableReleaseTag("v1.2.0"))
    }

    @Test
    fun trustedDownloadUrl_allowsOnlyGitHubHttpsWithoutCredentials() {
        assertTrue(AppUpdateManager.isTrustedDownloadUrl("https://github.com/0PeterAdel/airpilot/releases/download/v1.2.1/AirPilot.apk"))
        assertTrue(AppUpdateManager.isTrustedDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/123"))
        assertTrue(AppUpdateManager.isTrustedDownloadUrl("https://release-assets.githubusercontent.com/file.apk"))
        assertTrue(AppUpdateManager.isTrustedDownloadUrl("https://api.github.com/repos/0PeterAdel/airpilot/releases/latest"))

        assertFalse(AppUpdateManager.isTrustedDownloadUrl("http://github.com/0PeterAdel/airpilot/releases/download/v1.2.1/AirPilot.apk"))
        assertFalse(AppUpdateManager.isTrustedDownloadUrl("https://evil.example.com/AirPilot.apk"))
        assertFalse(AppUpdateManager.isTrustedDownloadUrl("https://github.com.evil.example/AirPilot.apk"))
        assertFalse(AppUpdateManager.isTrustedDownloadUrl("https://user:pass@github.com/0PeterAdel/airpilot/releases/download/v1.2.1/AirPilot.apk"))
        assertFalse(AppUpdateManager.isTrustedDownloadUrl("https://github.com/bad url"))
    }

    @Test
    fun parseSha256Sums_supportsStandardAndBinaryFormats() {
        val hash = "a".repeat(64)
        val content = """
            ${"b".repeat(64)}  Other.apk
            $hash  AirPilot.apk
        """.trimIndent()
        assertEquals(hash, AppUpdateManager.parseSha256Sums(content))

        val starFormat = "${hash.uppercase()} *dist/AirPilot.apk"
        assertEquals(hash, AppUpdateManager.parseSha256Sums(starFormat))

        assertNull(AppUpdateManager.parseSha256Sums("short  AirPilot.apk"))
        assertNull(AppUpdateManager.parseSha256Sums("${"c".repeat(64)}  SomethingElse.apk"))
    }

    @Test
    fun parseGitHubReleaseJson_acceptsNewerStableReleaseWithDigest() {
        val digestHex = "1234567890abcdef".repeat(4)
        val json = sampleReleaseJson(
            tag = "v1.2.1",
            apkUrl = "https://github.com/0PeterAdel/airpilot/releases/download/v1.2.1/AirPilot.apk",
            digest = "sha256:$digestHex",
        )
        val info = AppUpdateManager.parseGitHubReleaseJson(json, currentVersion = "1.2.0")
        assertNotNull(info)
        assertEquals("1.2.1", info!!.version)
        assertEquals("v1.2.1", info.tag)
        assertEquals(digestHex, info.sha256)
        assertEquals(845_000L, info.apkSizeBytes)
        assertTrue(info.notes.contains("Faster voice startup"))
    }

    @Test
    fun parseGitHubReleaseJson_rejectsSameVersionDraftPrereleaseAndUntrustedUrl() {
        val validUrl = "https://github.com/0PeterAdel/airpilot/releases/download/v1.2.0/AirPilot.apk"
        assertNull(AppUpdateManager.parseGitHubReleaseJson(sampleReleaseJson("v1.2.0", validUrl), "1.2.0"))
        assertNull(AppUpdateManager.parseGitHubReleaseJson(sampleReleaseJson("v1.2.0", validUrl), "1.2.0-debug"))
        assertNull(AppUpdateManager.parseGitHubReleaseJson(sampleReleaseJson("v1.2.1", validUrl, draft = true), "1.2.0"))
        assertNull(AppUpdateManager.parseGitHubReleaseJson(sampleReleaseJson("v1.2.1", validUrl, prerelease = true), "1.2.0"))
        assertNull(
            AppUpdateManager.parseGitHubReleaseJson(
                sampleReleaseJson("v1.2.1", "https://evil.example.com/AirPilot.apk"),
                "1.2.0",
            ),
        )
    }

    @Test
    fun downloadApkStream_verifiesSha256AndRejectsTamperedOrFailedResponses() = runBlocking {
        val tempDir = Files.createTempDirectory("airpilot-update-test").toFile()
        val server = MockWebServer()
        server.start()
        try {
            val payload = ByteArray(4096) { (it % 251).toByte() }
            val goodHash = AppUpdateManager.sha256Hex(payload)
            val badHash = "0".repeat(64)
            val client = OkHttpClient()
            val progressMarks = mutableListOf<Int>()

            // 1. Valid payload + matching hash succeeds and writes AirPilot-update.apk
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(Buffer().write(payload)),
            )
            val ok = AppUpdateManager.downloadApkStream(
                apkUrl = server.url("/AirPilot.apk").toString(),
                expectedSha256 = goodHash,
                expectedTotalBytes = payload.size.toLong(),
                targetDir = tempDir,
                client = client,
                urlValidator = { true },
                minUnverifiedBytes = 1L,
                onProgress = { pct, _, _ -> progressMarks += pct },
            )
            assertTrue(ok.isSuccess)
            val savedFile = ok.getOrThrow()
            assertEquals(AppUpdateManager.APK_FILE_NAME, savedFile.name)
            assertEquals(payload.size.toLong(), savedFile.length())
            assertEquals(100, progressMarks.last())

            // 2. Tampered payload fails SHA-256 and deletes .part file
            val tamperDir = File(tempDir, "tamper")
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(Buffer().write(payload)),
            )
            val mismatch = AppUpdateManager.downloadApkStream(
                apkUrl = server.url("/AirPilot.apk").toString(),
                expectedSha256 = badHash,
                expectedTotalBytes = payload.size.toLong(),
                targetDir = tamperDir,
                client = client,
                urlValidator = { true },
                minUnverifiedBytes = 1L,
            )
            assertTrue(mismatch.isFailure)
            assertFalse(File(tamperDir, AppUpdateManager.PART_FILE_NAME).exists())
            assertFalse(File(tamperDir, AppUpdateManager.APK_FILE_NAME).exists())

            // 3. HTTP 500 fails cleanly
            val errDir = File(tempDir, "err")
            server.enqueue(MockResponse().setResponseCode(500))
            val failed = AppUpdateManager.downloadApkStream(
                apkUrl = server.url("/AirPilot.apk").toString(),
                expectedSha256 = goodHash,
                expectedTotalBytes = payload.size.toLong(),
                targetDir = errDir,
                client = client,
                urlValidator = { true },
                minUnverifiedBytes = 1L,
            )
            assertTrue(failed.isFailure)
            assertFalse(File(errDir, AppUpdateManager.APK_FILE_NAME).exists())
        } finally {
            server.shutdown()
            tempDir.deleteRecursively()
        }
    }

    private fun sampleReleaseJson(
        tag: String,
        apkUrl: String,
        digest: String = "",
        draft: Boolean = false,
        prerelease: Boolean = false,
    ): JSONObject {
        val asset = JSONObject()
            .put("name", "AirPilot.apk")
            .put("browser_download_url", apkUrl)
            .put("size", 845_000L)
        if (digest.isNotEmpty()) asset.put("digest", digest)
        return JSONObject()
            .put("tag_name", tag)
            .put("html_url", "https://github.com/0PeterAdel/airpilot/releases/tag/$tag")
            .put("draft", draft)
            .put("prerelease", prerelease)
            .put("body", "## Highlights\n- **Faster voice startup**\n- Security improvements")
            .put("assets", JSONArray().put(asset))
    }
}
