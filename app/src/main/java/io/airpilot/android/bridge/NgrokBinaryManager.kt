// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.bridge

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.math.min

/**
 * Manages automatic 1-tap downloading and extraction of the official statically-linked
 * ngrok v3 Linux ARM64/ARM binary directly into app-private storage (`filesDir/bridge/ngrok`),
 * following the same zero-friction UX pattern as `WakeModelManager`.
 */
object NgrokBinaryManager {
    const val ARM64_TARBALL_URL = "https://bin.equinox.io/c/bNyj1mQVY4c/ngrok-v3-stable-linux-arm64.tgz"
    const val ARM32_TARBALL_URL = "https://bin.equinox.io/c/bNyj1mQVY4c/ngrok-v3-stable-linux-arm.tgz"
    const val ESTIMATED_DOWNLOAD_BYTES = 11_500_000L

    private val ELF_MAGIC = byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())

    fun bridgeDir(context: Context): File = File(context.applicationContext.filesDir, "bridge")

    fun managedBinaryFile(context: Context): File = File(bridgeDir(context), "ngrok")

    fun downloadUrlForAbis(abis: Array<String> = Build.SUPPORTED_ABIS ?: arrayOf("arm64-v8a")): String {
        val prefersArm64 = abis.any { it.contains("arm64", ignoreCase = true) || it.contains("aarch64", ignoreCase = true) }
        return if (prefersArm64) ARM64_TARBALL_URL else ARM32_TARBALL_URL
    }

    fun isTrustedNgrokUrl(url: String): Boolean {
        if (url.isBlank() || url.any { it.isWhitespace() }) return false
        val parsed = url.toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "https") return false
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        val host = parsed.host.lowercase(Locale.ROOT)
        return host == "bin.equinox.io" ||
            host.endsWith(".equinox.io") ||
            host == "ngrok.com" ||
            host.endsWith(".ngrok.com")
    }

    /** Returns true if a valid ELF `ngrok` binary is installed in managed storage or system/Termux paths. */
    fun isReady(context: Context): Boolean = resolveBinary(context) != null

    /** Resolves an installed `ngrok` binary automatically without requiring any user path input. */
    fun resolveBinary(context: Context, configuredPath: String = ""): String? {
        val candidates = buildList {
            if (configuredPath.isNotBlank()) add(configuredPath.trim())
            add(File(context.applicationInfo.nativeLibraryDir, "libngrok.so").absolutePath)
            add(managedBinaryFile(context).absolutePath)
            add(File(context.filesDir, "bin/ngrok").absolutePath)
            add(NgrokSupervisor.TERMUX_NGROK_PATH)
            add(NgrokSupervisor.LOCAL_TMP_NGROK_PATH)
            add("/system/bin/ngrok")
            add("/system/xbin/ngrok")
        }
        for (path in candidates) {
            val f = File(path)
            if (f.exists() && f.isFile && f.length() > 100_000L && hasElfHeader(f)) {
                return f.absolutePath
            }
        }
        return null
    }

    fun hasElfHeader(file: File): Boolean = runCatching {
        if (!file.exists() || file.length() < 4) return false
        val header = ByteArray(4)
        FileInputStream(file).use { it.read(header) == 4 && header.contentEquals(ELF_MAGIC) }
    }.getOrDefault(false)

    /**
     * Downloads the official ngrok v3 `.tgz` tarball over HTTPS, extracts the `ngrok` binary,
     * validates its ELF magic header, and atomically installs it into `filesDir/bridge/ngrok`.
     */
    suspend fun ensureDownloaded(
        context: Context,
        urlOverride: String? = null,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> },
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val target = managedBinaryFile(context)
            if (target.exists() && target.length() > 100_000L && hasElfHeader(target)) {
                target.setExecutable(true, true)
                onProgress(100, target.length(), target.length())
                return@runCatching target
            }

            val url = urlOverride ?: downloadUrlForAbis()
            if (!isTrustedNgrokUrl(url)) {
                throw IOException("Untrusted ngrok download URL")
            }

            val dir = bridgeDir(context)
            if (!dir.exists() && !dir.mkdirs()) {
                throw IOException("Could not create bridge directory")
            }

            val tgzPart = File(dir, "ngrok.tgz.part")
            val binPart = File(dir, "ngrok.part")
            if (tgzPart.exists()) tgzPart.delete()
            if (binPart.exists()) binPart.delete()

            val client = OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(240, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()

            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "AirPilot-Android")
                    .get()
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code} downloading ngrok")
                    }
                    if (!isTrustedNgrokUrl(resp.request.url.toString())) {
                        throw IOException("Untrusted redirect while downloading ngrok")
                    }
                    val body = resp.body ?: throw IOException("Empty response body")
                    val contentLength = body.contentLength().takeIf { it > 0L } ?: ESTIMATED_DOWNLOAD_BYTES
                    val buf = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastPct = -1

                    body.byteStream().use { input ->
                        FileOutputStream(tgzPart).use { out ->
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                downloaded += n
                                val pct = ((downloaded * 90L) / contentLength).toInt().coerceIn(0, 90)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct, downloaded, contentLength)
                                }
                            }
                        }
                    }
                }

                onProgress(92, ESTIMATED_DOWNLOAD_BYTES, ESTIMATED_DOWNLOAD_BYTES)
                val extracted = extractNgrokFromTgz(tgzPart, binPart)
                if (!extracted || !hasElfHeader(binPart)) {
                    throw IOException("Downloaded archive did not contain a valid ngrok ELF binary")
                }

                binPart.setReadable(true, true)
                binPart.setExecutable(true, true)
                if (target.exists()) target.delete()
                if (!binPart.renameTo(target)) {
                    binPart.copyTo(target, overwrite = true)
                    binPart.delete()
                }
                target.setExecutable(true, true)
                onProgress(100, target.length(), target.length())
                target
            } finally {
                runCatching { tgzPart.delete() }
                runCatching { binPart.delete() }
            }
        }
    }

    /**
     * Pure-JVM `.tar.gz` extractor that pulls the `ngrok` file entry out of a POSIX/ustar archive
     * with zero external dependencies.
     */
    internal fun extractNgrokFromTgz(tgzFile: File, outputFile: File): Boolean {
        GZIPInputStream(BufferedInputStream(FileInputStream(tgzFile))).use { tarIn ->
            return extractEntryFromTar(tarIn, "ngrok", outputFile)
        }
    }

    internal fun extractEntryFromTar(tarStream: InputStream, targetBaseName: String, outputFile: File): Boolean {
        val header = ByteArray(512)
        while (true) {
            if (!readFully(tarStream, header)) return false
            if (header.all { it.toInt() == 0 }) return false

            val name = readNullTerminatedAscii(header, 0, 100).trim()
            val sizeStr = readNullTerminatedAscii(header, 124, 12).trim()
            val fileSize = sizeStr.toLongOrNull(8) ?: 0L
            val typeFlag = header[156].toInt().toChar()
            val baseName = name.substringAfterLast('/')
            val isRegularFile = typeFlag == '0' || typeFlag == '\u0000'

            if (isRegularFile && baseName == targetBaseName && fileSize > 0L) {
                FileOutputStream(outputFile).use { out ->
                    var remaining = fileSize
                    val buf = ByteArray(16 * 1024)
                    while (remaining > 0L) {
                        val toRead = min(buf.size.toLong(), remaining).toInt()
                        val n = tarStream.read(buf, 0, toRead)
                        if (n <= 0) throw IOException("Unexpected EOF extracting $targetBaseName")
                        out.write(buf, 0, n)
                        remaining -= n
                    }
                }
                return true
            }

            val paddedBytes = ((fileSize + 511L) / 512L) * 512L
            skipFully(tarStream, paddedBytes)
        }
    }

    private fun readFully(stream: InputStream, dest: ByteArray): Boolean {
        var offset = 0
        while (offset < dest.size) {
            val n = stream.read(dest, offset, dest.size - offset)
            if (n <= 0) return false
            offset += n
        }
        return true
    }

    private fun skipFully(stream: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val discard = ByteArray(4096)
        while (remaining > 0L) {
            val n = stream.read(discard, 0, min(discard.size.toLong(), remaining).toInt())
            if (n <= 0) break
            remaining -= n
        }
    }

    private fun readNullTerminatedAscii(buf: ByteArray, offset: Int, maxLen: Int): String {
        var end = offset
        val limit = min(buf.size, offset + maxLen)
        while (end < limit && buf[end].toInt() != 0) end++
        return String(buf, offset, end - offset, Charsets.US_ASCII)
    }
}
