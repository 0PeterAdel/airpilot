// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import io.airpilot.android.providers.VisionProviderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        return patch.compareTo(other.patch)
    }

    override fun toString(): String = "$major.$minor.$patch"
}

data class UpdateInfo(
    val version: String,
    val tag: String,
    val apkUrl: String,
    val releaseUrl: String,
    val sha256: String,
    val apkSizeBytes: Long,
    val notes: String,
    val sha256SumsUrl: String = "",
)

/**
 * Automatic mandatory update manager backed by official GitHub Releases.
 *
 * Security & reliability invariants:
 * - Only stable (non-draft, non-prerelease) releases strictly newer than the installed SemVer trigger updates.
 * - All download URLs (and final HTTP redirect destinations) must be HTTPS on github.com / *.githubusercontent.com.
 * - Once a newer release is discovered, it is persisted locally so toggling airplane mode cannot bypass the modal.
 * - If no update is cached and the user is offline (or GitHub rate-limits), the app fails open rather than locking users out.
 * - Downloaded APKs are verified against SHA-256 on-device before launching Android's Package Installer; mismatches are deleted.
 */
class AppUpdateManager(
    private val context: Context,
    private val updatesDir: File = File(context.cacheDir, "updates"),
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadPendingUpdate(currentVersion: String): UpdateInfo? {
        val version = prefs.getString(KEY_VERSION, null).orEmpty()
        if (version.isBlank()) return null
        if (!isNewerVersion(version, currentVersion)) {
            clearPendingUpdate()
            return null
        }
        val apkUrl = prefs.getString(KEY_APK_URL, null).orEmpty()
        if (apkUrl.isBlank() || !isTrustedDownloadUrl(apkUrl)) {
            clearPendingUpdate()
            return null
        }
        val releaseUrl = prefs.getString(KEY_RELEASE_URL, null).orEmpty()
            .takeIf { it.isNotBlank() && isTrustedDownloadUrl(it) }
            ?: RELEASES_PAGE_URL
        return UpdateInfo(
            version = version,
            tag = prefs.getString(KEY_TAG, "v$version").orEmpty().ifBlank { "v$version" },
            apkUrl = apkUrl,
            releaseUrl = releaseUrl,
            sha256 = prefs.getString(KEY_SHA256, "").orEmpty(),
            apkSizeBytes = prefs.getLong(KEY_SIZE_BYTES, 0L),
            notes = prefs.getString(KEY_NOTES, "").orEmpty(),
            sha256SumsUrl = prefs.getString(KEY_SHA256_SUMS_URL, "").orEmpty(),
        )
    }

    fun savePendingUpdate(info: UpdateInfo) {
        prefs.edit()
            .putString(KEY_VERSION, info.version)
            .putString(KEY_TAG, info.tag)
            .putString(KEY_APK_URL, info.apkUrl)
            .putString(KEY_RELEASE_URL, info.releaseUrl)
            .putString(KEY_SHA256, info.sha256)
            .putLong(KEY_SIZE_BYTES, info.apkSizeBytes)
            .putString(KEY_NOTES, info.notes)
            .putString(KEY_SHA256_SUMS_URL, info.sha256SumsUrl)
            .apply()
    }

    fun clearPendingUpdate() {
        prefs.edit()
            .remove(KEY_VERSION)
            .remove(KEY_TAG)
            .remove(KEY_APK_URL)
            .remove(KEY_RELEASE_URL)
            .remove(KEY_SHA256)
            .remove(KEY_SIZE_BYTES)
            .remove(KEY_NOTES)
            .remove(KEY_SHA256_SUMS_URL)
            .apply()
        runCatching {
            File(updatesDir, APK_FILE_NAME).delete()
            File(updatesDir, PART_FILE_NAME).delete()
        }
    }

    fun cachedVerifiedApk(info: UpdateInfo): File? {
        val file = File(updatesDir, APK_FILE_NAME)
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null
        if (info.sha256.isNotBlank()) {
            val actual = runCatching { sha256File(file) }.getOrNull() ?: return null
            if (!actual.equals(info.sha256, ignoreCase = true)) {
                runCatching { file.delete() }
                return null
            }
        }
        return file
    }

    suspend fun checkForUpdate(
        currentVersion: String,
        force: Boolean = false,
        apiUrl: String = LATEST_RELEASE_API,
        client: OkHttpClient = VisionProviderFactory.fastHttpClient(),
        urlValidator: (String) -> Boolean = ::isTrustedDownloadUrl,
    ): UpdateInfo? {
        val cached = loadPendingUpdate(currentVersion)
        val lastCheck = prefs.getLong(KEY_LAST_CHECK_MS, 0L)
        val now = System.currentTimeMillis()
        if (!force && lastCheck > 0L && now - lastCheck < CHECK_INTERVAL_MS) {
            return cached
        }

        return withContext(Dispatchers.IO) {
            val body = try {
                val req = Request.Builder()
                    .url(apiUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("User-Agent", "AirPilot-Android/$currentVersion")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext cached
                    resp.body?.string().orEmpty()
                }
            } catch (_: Exception) {
                return@withContext cached
            }

            if (body.isBlank()) return@withContext cached

            val parsed = try {
                parseGitHubReleaseJson(JSONObject(body), currentVersion, urlValidator)
            } catch (_: Exception) {
                return@withContext cached
            }

            prefs.edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()

            if (parsed == null) {
                clearPendingUpdate()
                return@withContext null
            }

            val finalInfo = if (parsed.sha256.isBlank() &&
                parsed.sha256SumsUrl.isNotBlank() &&
                urlValidator(parsed.sha256SumsUrl)
            ) {
                val fetchedHash = fetchSha256FromSums(parsed.sha256SumsUrl, client, urlValidator)
                if (!fetchedHash.isNullOrBlank()) parsed.copy(sha256 = fetchedHash) else parsed
            } else {
                parsed
            }

            savePendingUpdate(finalInfo)
            finalInfo
        }
    }

    suspend fun downloadAndVerifyApk(
        info: UpdateInfo,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> },
        client: OkHttpClient = downloadHttpClient(),
        urlValidator: (String) -> Boolean = ::isTrustedDownloadUrl,
    ): Result<File> {
        cachedVerifiedApk(info)?.let { existing ->
            val len = existing.length()
            onProgress(100, len, len)
            return Result.success(existing)
        }
        return downloadApkStream(
            apkUrl = info.apkUrl,
            expectedSha256 = info.sha256,
            expectedTotalBytes = info.apkSizeBytes,
            targetDir = updatesDir,
            client = client,
            urlValidator = urlValidator,
            onProgress = onProgress,
        )
    }

    private fun fetchSha256FromSums(
        sumsUrl: String,
        client: OkHttpClient,
        urlValidator: (String) -> Boolean,
    ): String? = runCatching {
        val req = Request.Builder()
            .url(sumsUrl)
            .header("User-Agent", "AirPilot-Android")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            if (!urlValidator(resp.request.url.toString())) return@runCatching null
            parseSha256Sums(resp.body?.string().orEmpty(), DEFAULT_ASSET_NAME)
        }
    }.getOrNull()

    companion object {
        const val LATEST_RELEASE_API = "https://api.github.com/repos/0PeterAdel/airpilot/releases/latest"
        const val RELEASES_PAGE_URL = "https://github.com/0PeterAdel/airpilot/releases/latest"
        const val CHECK_INTERVAL_MS = 15 * 60 * 1000L
        const val DEFAULT_ASSET_NAME = "AirPilot.apk"
        const val SHA256SUMS_ASSET_NAME = "SHA256SUMS"
        const val APK_FILE_NAME = "AirPilot-update.apk"
        const val PART_FILE_NAME = "AirPilot-update.apk.part"

        private const val PREFS_NAME = "airpilot_update"
        private const val KEY_VERSION = "version"
        private const val KEY_TAG = "tag"
        private const val KEY_APK_URL = "apk_url"
        private const val KEY_RELEASE_URL = "release_url"
        private const val KEY_SHA256 = "sha256"
        private const val KEY_SIZE_BYTES = "size_bytes"
        private const val KEY_NOTES = "notes"
        private const val KEY_SHA256_SUMS_URL = "sha256sums_url"
        private const val KEY_LAST_CHECK_MS = "last_check_ms"
        private const val MIN_UNVERIFIED_APK_BYTES = 100 * 1024L
        private const val MAX_NOTES_CHARS = 1200

        private val SEMVER_RE = Regex("^(\\d+)\\.(\\d+)(?:\\.(\\d+))?$")
        private val SHA256_RE = Regex("^[a-fA-F0-9]{64}$")
        private val SHA256_LINE_RE = Regex("^([a-fA-F0-9]{64})\\s+\\*?(.+)$")
        private val PRERELEASE_HINT_RE = Regex("-(alpha|beta|rc|pre)", RegexOption.IGNORE_CASE)

        fun downloadHttpClient(): OkHttpClient =
            VisionProviderFactory.fastHttpClient().newBuilder()
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(120, TimeUnit.SECONDS)
                .build()

        fun installedVersionName(context: Context): String = runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.versionName.orEmpty()
        }.getOrDefault("")

        fun parseSemVer(raw: String): SemVer? {
            val trimmed = raw.trim()
                .removePrefix("v")
                .removePrefix("V")
                .substringBefore('+')
                .substringBefore('-')
            val match = SEMVER_RE.matchEntire(trimmed) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull() ?: return null
            val patch = match.groupValues[3].ifEmpty { "0" }.toIntOrNull() ?: return null
            return SemVer(major, minor, patch)
        }

        fun isStableReleaseTag(tag: String): Boolean {
            if (PRERELEASE_HINT_RE.containsMatchIn(tag)) return false
            return parseSemVer(tag) != null
        }

        fun isNewerVersion(latestTagOrVersion: String, currentVersion: String): Boolean {
            val latest = parseSemVer(latestTagOrVersion) ?: return false
            val current = parseSemVer(currentVersion) ?: return false
            return latest > current
        }

        fun isTrustedDownloadUrl(url: String): Boolean {
            if (url.isBlank() || url.any { it.isWhitespace() }) return false
            val parsed = url.toHttpUrlOrNull() ?: return false
            if (parsed.scheme != "https") return false
            if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
            val host = parsed.host.lowercase(Locale.ROOT)
            return host == "github.com" ||
                host == "api.github.com" ||
                host.endsWith(".github.com") ||
                host.endsWith(".githubusercontent.com")
        }

        fun parseSha256Sums(content: String, assetName: String = DEFAULT_ASSET_NAME): String? {
            for (rawLine in content.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                val match = SHA256_LINE_RE.matchEntire(line) ?: continue
                val hash = match.groupValues[1].lowercase(Locale.ROOT)
                val file = match.groupValues[2].trim().substringAfterLast('/')
                if (file.equals(assetName, ignoreCase = true)) return hash
            }
            return null
        }

        fun parseGitHubReleaseJson(
            root: JSONObject,
            currentVersion: String,
            urlValidator: (String) -> Boolean = ::isTrustedDownloadUrl,
        ): UpdateInfo? {
            if (root.optBoolean("draft", false)) return null
            if (root.optBoolean("prerelease", false)) return null

            val tag = root.optString("tag_name", "").trim()
            if (!isStableReleaseTag(tag)) return null
            if (!isNewerVersion(tag, currentVersion)) return null
            val parsedVer = parseSemVer(tag) ?: return null

            val assets = root.optJSONArray("assets") ?: return null
            var preferredApk: JSONObject? = null
            var fallbackApk: JSONObject? = null
            var sumsUrl = ""

            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "").trim()
                val downloadUrl = asset.optString("browser_download_url", "").trim()
                if (name.equals(DEFAULT_ASSET_NAME, ignoreCase = true)) {
                    preferredApk = asset
                } else if (fallbackApk == null && name.endsWith(".apk", ignoreCase = true)) {
                    fallbackApk = asset
                } else if (name.equals(SHA256SUMS_ASSET_NAME, ignoreCase = true) && urlValidator(downloadUrl)) {
                    sumsUrl = downloadUrl
                }
            }

            val apkAsset = preferredApk ?: fallbackApk ?: return null
            val apkUrl = apkAsset.optString("browser_download_url", "").trim()
            if (!urlValidator(apkUrl)) return null

            val rawDigest = apkAsset.optString("digest", "").trim()
            val sha256 = rawDigest
                .takeIf { it.startsWith("sha256:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.lowercase(Locale.ROOT)
                ?.takeIf { SHA256_RE.matches(it) }
                .orEmpty()

            val htmlUrl = root.optString("html_url", "").trim()
                .takeIf { it.isNotBlank() && urlValidator(it) }
                ?: RELEASES_PAGE_URL

            val sizeBytes = apkAsset.optLong("size", 0L).coerceAtLeast(0L)
            val notes = formatReleaseNotes(root.optString("body", ""))

            return UpdateInfo(
                version = parsedVer.toString(),
                tag = tag,
                apkUrl = apkUrl,
                releaseUrl = htmlUrl,
                sha256 = sha256,
                apkSizeBytes = sizeBytes,
                notes = notes,
                sha256SumsUrl = sumsUrl,
            )
        }

        internal fun formatReleaseNotes(raw: String): String {
            val cleaned = raw
                .replace("\r\n", "\n")
                .lineSequence()
                .map { it.trim() }
                .filter { line ->
                    line.isNotEmpty() &&
                        !line.startsWith("```") &&
                        !line.startsWith("|") &&
                        !line.startsWith("<!--")
                }
                .map { line ->
                    line
                        .replace(Regex("^#{1,6}\\s*"), "")
                        .replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
                        .replace("`", "")
                }
                .joinToString("\n")
                .trim()
            return if (cleaned.length > MAX_NOTES_CHARS) {
                cleaned.take(MAX_NOTES_CHARS).trimEnd() + "…"
            } else {
                cleaned
            }
        }

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return bytesToHex(digest)
        }

        fun sha256File(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(8192)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                }
            }
            return bytesToHex(md.digest())
        }

        private fun bytesToHex(bytes: ByteArray): String {
            val out = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                val v = b.toInt() and 0xff
                out.append(HEX_CHARS[v ushr 4])
                out.append(HEX_CHARS[v and 0x0f])
            }
            return out.toString()
        }

        private val HEX_CHARS = "0123456789abcdef".toCharArray()

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0L) return ""
            return if (bytes >= 1024L * 1024L) {
                String.format(Locale.US, "%.2f MB", bytes.toDouble() / (1024.0 * 1024.0))
            } else {
                "${(bytes + 512L) / 1024L} KB"
            }
        }

        internal suspend fun downloadApkStream(
            apkUrl: String,
            expectedSha256: String,
            expectedTotalBytes: Long,
            targetDir: File,
            client: OkHttpClient,
            urlValidator: (String) -> Boolean = ::isTrustedDownloadUrl,
            minUnverifiedBytes: Long = MIN_UNVERIFIED_APK_BYTES,
            onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> },
        ): Result<File> = withContext(Dispatchers.IO) {
            runCatching {
                if (!urlValidator(apkUrl)) {
                    throw IOException("Untrusted update URL")
                }
                if (!targetDir.exists() && !targetDir.mkdirs()) {
                    throw IOException("Could not create update cache folder")
                }
                val partFile = File(targetDir, PART_FILE_NAME)
                val finalFile = File(targetDir, APK_FILE_NAME)
                if (partFile.exists()) partFile.delete()

                val req = Request.Builder()
                    .url(apkUrl)
                    .header("User-Agent", "AirPilot-Android")
                    .get()
                    .build()

                try {
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IOException("HTTP ${resp.code}")
                        }
                        if (!urlValidator(resp.request.url.toString())) {
                            throw IOException("Untrusted redirect URL")
                        }
                        val body = resp.body ?: throw IOException("Empty download response")
                        val total = body.contentLength().takeIf { it > 0L } ?: expectedTotalBytes.coerceAtLeast(0L)
                        val md = MessageDigest.getInstance("SHA-256")
                        val buffer = ByteArray(8192)
                        var downloaded = 0L
                        var lastReportedPct = -1
                        var lastReportedBytes = 0L

                        body.byteStream().use { input ->
                            FileOutputStream(partFile).use { output ->
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read <= 0) break
                                    output.write(buffer, 0, read)
                                    md.update(buffer, 0, read)
                                    downloaded += read
                                    val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 99) else 0
                                    if (pct != lastReportedPct || downloaded - lastReportedBytes >= 65536L) {
                                        lastReportedPct = pct
                                        lastReportedBytes = downloaded
                                        onProgress(pct, downloaded, total)
                                    }
                                }
                                output.flush()
                            }
                        }

                        val actualHash = bytesToHex(md.digest())
                        if (expectedSha256.isNotBlank()) {
                            if (!actualHash.equals(expectedSha256, ignoreCase = true)) {
                                partFile.delete()
                                throw IOException("SHA-256 mismatch")
                            }
                        } else if (downloaded < minUnverifiedBytes) {
                            partFile.delete()
                            throw IOException("Downloaded APK is incomplete")
                        }

                        if (finalFile.exists()) finalFile.delete()
                        if (!partFile.renameTo(finalFile)) {
                            partFile.copyTo(finalFile, overwrite = true)
                            partFile.delete()
                        }
                        onProgress(100, downloaded, total.takeIf { it > 0L } ?: downloaded)
                        finalFile
                    }
                } catch (e: Exception) {
                    if (partFile.exists()) partFile.delete()
                    throw e
                }
            }
        }
    }
}
