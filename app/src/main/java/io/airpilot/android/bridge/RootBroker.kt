// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.bridge

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileWriter
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.math.min

data class RawCommandOutput(
    val exitCode: Int,
    val stdout: ByteArray,
    val stderr: ByteArray,
    val timedOut: Boolean,
    val durationMs: Long,
)

fun interface SuCommandRunner {
    fun run(command: String, timeoutSec: Int, maxOutputBytes: Int, stdin: ByteArray?): RawCommandOutput
}

enum class RootStatusKind {
    GRANTED,
    PERMISSION_DENIED,
    NOT_ROOTED,
    TIMEOUT,
    ERROR,
}

data class RootAvailability(
    val available: Boolean,
    val uidOutput: String,
    val durationMs: Long,
    val error: String? = null,
    val statusKind: RootStatusKind = if (available) RootStatusKind.GRANTED else RootStatusKind.ERROR,
    val suBinaryPath: String? = null,
)

data class GuardrailVerdict(
    val destructive: Boolean,
    val matchedRule: String? = null,
)

data class ShellExecResult(
    val allowed: Boolean,
    val httpStatus: Int,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean,
    val durationMs: Long,
    val cmdHash: String,
    val error: String? = null,
    val confirmedDestructive: Boolean = false,
)

data class BinaryExecResult(
    val allowed: Boolean,
    val httpStatus: Int,
    val exitCode: Int,
    val data: ByteArray,
    val stderr: String,
    val timedOut: Boolean,
    val durationMs: Long,
    val sha256: String,
    val error: String? = null,
)

data class FileWriteResult(
    val allowed: Boolean,
    val httpStatus: Int,
    val path: String,
    val bytesWritten: Int,
    val sha256Before: String?,
    val sha256After: String?,
    val verified: Boolean,
    val durationMs: Long,
    val error: String? = null,
)

/**
 * Isolated `su -c` broker with:
 * - Explicit root toggle enforcement (HTTP 403 when disabled)
 * - Strict timeout clamping (1..120s)
 * - Destructive command guardrails unless `confirm_destructive=true`
 * - Thread-safe JSONL audit log (`timestamp`, `tool`, `cmd_hash`, `exit_code`, `duration_ms`)
 * - SHA-256 integrity helpers for reads, writes, and captures
 *
 * The HTTP server itself stays unprivileged; only explicitly gated sub-commands run via `su -c`.
 */
class RootBroker(
    private val isRootEnabled: () -> Boolean,
    private val auditLogFile: File? = null,
    private val maxOutputBytes: Int = RootBridgeConfig.DEFAULT_MAX_PAYLOAD_BYTES,
    private val runner: SuCommandRunner = ProcessSuCommandRunner,
) {
    companion object {
        const val DEFAULT_TIMEOUT_SEC = 30
        const val MAX_TIMEOUT_SEC = 120

        private val HEX = "0123456789abcdef".toCharArray()
        private val SHA256_REGEX = Regex("\\b([0-9a-fA-F]{64})\\b")
        private val SAFE_KEYCODE_REGEX = Regex("^[A-Za-z0-9_]{1,40}$")

        private val DESTRUCTIVE_RULES: List<Pair<String, Regex>> = listOf(
            "rm_no_preserve_root" to Regex("""\brm\b[^\n;|&]*--no-preserve-root""", RegexOption.IGNORE_CASE),
            "rm_rf_root_or_system" to Regex(
                """\brm\b[^\n;|&]*(?:-[a-zA-Z]*r[a-zA-Z]*f[a-zA-Z]*|-[a-zA-Z]*f[a-zA-Z]*r[a-zA-Z]*|-[a-zA-Z]*r\s+-[a-zA-Z]*f|-[a-zA-Z]*f\s+-[a-zA-Z]*r)[^\n;|&]*\s+/(?:\*|\s|$|;|&&|\|\||\||system\b|vendor\b|data\b|boot\b|dev\b|proc\b|sys\b|apex\b|product\b|odm\b)""",
                RegexOption.IGNORE_CASE,
            ),
            "mkfs_format" to Regex("""\b(?:mkfs(?:\.[a-z0-9_+-]+)?|mke2fs|newfs_msdos)\b""", RegexOption.IGNORE_CASE),
            "dd_raw_io" to Regex("""\bdd\b[^\n;|&]*(?:\bif=|\bof=/dev/)""", RegexOption.IGNORE_CASE),
            "reboot_power" to Regex("""\b(?:reboot|poweroff|halt)\b|\bsvc\s+power\s+reboot\b|sys\.powerctl""", RegexOption.IGNORE_CASE),
            "fastboot" to Regex("""\bfastboot\b""", RegexOption.IGNORE_CASE),
            "flash_partition" to Regex("""\b(?:flash|flash_image|bmlwrite)\b|>\s*/dev/block/""", RegexOption.IGNORE_CASE),
            "wipe_device" to Regex("""\b(?:wipe|shred)\b[^\n;|&]*(?:/dev/|/data\b|/system\b)""", RegexOption.IGNORE_CASE),
        )

        private val SENSITIVE_WRITE_PREFIXES = listOf(
            "/system",
            "/vendor",
            "/product",
            "/odm",
            "/boot",
            "/dev/block",
            "/apex",
        )

        /** Evaluates whether a shell command matches destructive guardrails. */
        fun evaluateCommandSafety(command: String): GuardrailVerdict {
            val normalized = command.trim()
            if (normalized.isEmpty()) return GuardrailVerdict(destructive = false)
            for ((ruleName, regex) in DESTRUCTIVE_RULES) {
                if (regex.containsMatchIn(normalized)) {
                    return GuardrailVerdict(destructive = true, matchedRule = ruleName)
                }
            }
            return GuardrailVerdict(destructive = false)
        }

        /** Checks whether writing to [path] targets a protected system/block location. */
        fun isSensitiveWritePath(path: String): Boolean {
            val clean = path.trim()
            if (clean == "/" || clean.isEmpty()) return true
            return SENSITIVE_WRITE_PREFIXES.any { prefix ->
                clean == prefix || clean.startsWith("$prefix/")
            }
        }

        /** Strict POSIX single-quoting so user arguments cannot break out of shell quoting. */
        fun shellQuote(arg: String): String = "'" + arg.replace("'", "'\"'\"'") + "'"

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val out = CharArray(digest.size * 2)
            for (i in digest.indices) {
                val v = digest[i].toInt() and 0xff
                out[i * 2] = HEX[v ushr 4]
                out[i * 2 + 1] = HEX[v and 0x0f]
            }
            return String(out)
        }

        fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

        fun sha256File(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            val bytes = digest.digest()
            val out = CharArray(bytes.size * 2)
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xff
                out[i * 2] = HEX[v ushr 4]
                out[i * 2 + 1] = HEX[v and 0x0f]
            }
            return String(out)
        }

        fun parseSha256FromOutput(output: String): String? =
            SHA256_REGEX.find(output)?.groupValues?.getOrNull(1)?.lowercase()

        fun clampTimeoutSec(timeoutSec: Int): Int = timeoutSec.coerceIn(1, MAX_TIMEOUT_SEC)

        /** Escapes text for Android `input text` (spaces become `%s`, shell-quoted safely). */
        fun escapeForAndroidInputText(text: String): String =
            shellQuote(text.replace(" ", "%s"))
        /** Classifies a root probe failure message into a structured [RootStatusKind]. */
        fun classifyRootFailure(exitCode: Int, timedOut: Boolean, stderrOrException: String): RootStatusKind {
            if (timedOut) return RootStatusKind.TIMEOUT
            val msg = stderrOrException.lowercase()
            return when {
                msg.contains("error=13") ||
                    msg.contains("permission denied") ||
                    msg.contains("eacces") ||
                    msg.contains("denied") ||
                    msg.contains("not allowed") ||
                    msg.contains("sulist") -> RootStatusKind.PERMISSION_DENIED
                msg.contains("error=2") ||
                    msg.contains("no such file") ||
                    msg.contains("not found") ||
                    exitCode == 127 -> RootStatusKind.NOT_ROOTED
                else -> RootStatusKind.ERROR
            }
        }
    }

    private val auditLock = Any()

    /** Checks whether `su` succeeds and returns `uid=0`, distinguishing permission-denied from unrooted. */
    fun checkRootAvailability(timeoutSec: Int = 5): RootAvailability {
        val clamped = clampTimeoutSec(timeoutSec)
        val started = System.currentTimeMillis()
        return try {
            val out = runner.run("id", clamped, 4096, null)
            val text = String(out.stdout, Charsets.UTF_8).trim()
            val err = String(out.stderr, Charsets.UTF_8).trim()
            val ok = !out.timedOut && out.exitCode == 0 && text.contains("uid=0")
            if (ok) {
                RootAvailability(
                    available = true,
                    uidOutput = text,
                    durationMs = out.durationMs,
                    error = null,
                    statusKind = RootStatusKind.GRANTED,
                    suBinaryPath = (runner as? ProcessSuCommandRunner)?.cachedSuPath(),
                )
            } else {
                val errText = when {
                    out.timedOut -> "Timed out waiting for su -c id"
                    err.isNotEmpty() -> err
                    else -> "su exited with code ${out.exitCode}"
                }
                RootAvailability(
                    available = false,
                    uidOutput = text,
                    durationMs = out.durationMs,
                    error = errText,
                    statusKind = classifyRootFailure(out.exitCode, out.timedOut, errText),
                )
            }
        } catch (t: Throwable) {
            val msg = t.message ?: t.javaClass.simpleName
            RootAvailability(
                available = false,
                uidOutput = "",
                durationMs = System.currentTimeMillis() - started,
                error = msg,
                statusKind = classifyRootFailure(-1, false, msg),
            )
        }
    }

    fun execShell(
        cmd: String,
        timeoutSec: Int = DEFAULT_TIMEOUT_SEC,
        confirmDestructive: Boolean = false,
        toolName: String = "device.shell_su",
    ): ShellExecResult {
        val trimmed = cmd.trim()
        val cmdHash = sha256Hex(trimmed)
        if (trimmed.isEmpty()) {
            writeAudit(toolName, cmdHash, exitCode = -400, durationMs = 0L, allowed = false, error = "empty_command")
            return ShellExecResult(
                allowed = false,
                httpStatus = 400,
                exitCode = -1,
                stdout = "",
                stderr = "",
                timedOut = false,
                durationMs = 0L,
                cmdHash = cmdHash,
                error = "Command must not be empty",
            )
        }
        if (!isRootEnabled()) {
            writeAudit(toolName, cmdHash, exitCode = -403, durationMs = 0L, allowed = false, error = "root_disabled")
            return ShellExecResult(
                allowed = false,
                httpStatus = 403,
                exitCode = -1,
                stdout = "",
                stderr = "",
                timedOut = false,
                durationMs = 0L,
                cmdHash = cmdHash,
                error = "Root broker is disabled. Enable Root Broker in AirPilot settings or notification.",
            )
        }
        val verdict = evaluateCommandSafety(trimmed)
        if (verdict.destructive && !confirmDestructive) {
            writeAudit(
                tool = toolName,
                cmdHash = cmdHash,
                exitCode = -403,
                durationMs = 0L,
                allowed = false,
                error = "destructive_blocked:${verdict.matchedRule}",
            )
            return ShellExecResult(
                allowed = false,
                httpStatus = 403,
                exitCode = -1,
                stdout = "",
                stderr = "",
                timedOut = false,
                durationMs = 0L,
                cmdHash = cmdHash,
                error = "Destructive command blocked by guardrail (${verdict.matchedRule}). Pass confirm_destructive=true to execute.",
            )
        }
        val clampedTimeout = clampTimeoutSec(timeoutSec)
        val raw = runSafe(trimmed, clampedTimeout, maxOutputBytes, null)
        writeAudit(
            tool = toolName,
            cmdHash = cmdHash,
            exitCode = raw.exitCode,
            durationMs = raw.durationMs,
            allowed = true,
            confirmedDestructive = verdict.destructive && confirmDestructive,
            error = if (raw.timedOut) "timeout" else null,
        )
        return ShellExecResult(
            allowed = true,
            httpStatus = if (raw.timedOut) 504 else 200,
            exitCode = raw.exitCode,
            stdout = String(raw.stdout, Charsets.UTF_8),
            stderr = String(raw.stderr, Charsets.UTF_8),
            timedOut = raw.timedOut,
            durationMs = raw.durationMs,
            cmdHash = cmdHash,
            error = if (raw.timedOut) "Command timed out after ${clampedTimeout}s" else null,
            confirmedDestructive = verdict.destructive && confirmDestructive,
        )
    }

    fun listDirectory(path: String, maxEntries: Int = 200): ShellExecResult {
        val cleanPath = path.trim()
        if (cleanPath.isEmpty() || cleanPath.contains('\u0000')) {
            return ShellExecResult(
                allowed = false,
                httpStatus = 400,
                exitCode = -1,
                stdout = "",
                stderr = "",
                timedOut = false,
                durationMs = 0L,
                cmdHash = sha256Hex("fs_list:$cleanPath"),
                error = "Invalid directory path",
            )
        }
        val limit = maxEntries.coerceIn(1, 1000)
        val cmd = "ls -la -- ${shellQuote(cleanPath)} | head -n ${limit + 3}"
        return execShell(cmd, timeoutSec = 15, confirmDestructive = false, toolName = "device.fs_list")
    }

    fun readFileSlice(path: String, offset: Long = 0L, limit: Int = 65536): BinaryExecResult {
        val cleanPath = path.trim()
        val safeOffset = offset.coerceAtLeast(0L)
        val safeLimit = limit.coerceIn(1, maxOutputBytes)
        val cmdHash = sha256Hex("fs_read:$cleanPath:$safeOffset:$safeLimit")
        if (cleanPath.isEmpty() || cleanPath.contains('\u0000')) {
            writeAudit("device.fs_read", cmdHash, -400, 0L, allowed = false, error = "invalid_path")
            return BinaryExecResult(false, 400, -1, ByteArray(0), "", false, 0L, "", "Invalid file path")
        }
        if (!isRootEnabled()) {
            writeAudit("device.fs_read", cmdHash, -403, 0L, allowed = false, error = "root_disabled")
            return BinaryExecResult(false, 403, -1, ByteArray(0), "", false, 0L, "", "Root broker is disabled")
        }
        // Uses tail + head so arbitrary byte offsets work on toybox/busybox without triggering dd guardrails.
        val quoted = shellQuote(cleanPath)
        val cmd = "tail -c +${safeOffset + 1} $quoted | head -c $safeLimit"
        val raw = runSafe(cmd, timeoutSec = 20, maxBytes = safeLimit, stdin = null)
        val hash = sha256Hex(raw.stdout)
        writeAudit(
            tool = "device.fs_read",
            cmdHash = cmdHash,
            exitCode = raw.exitCode,
            durationMs = raw.durationMs,
            allowed = true,
            error = if (raw.timedOut) "timeout" else null,
        )
        return BinaryExecResult(
            allowed = true,
            httpStatus = if (raw.timedOut) 504 else if (raw.exitCode == 0) 200 else 500,
            exitCode = raw.exitCode,
            data = raw.stdout,
            stderr = String(raw.stderr, Charsets.UTF_8),
            timedOut = raw.timedOut,
            durationMs = raw.durationMs,
            sha256 = hash,
            error = if (raw.timedOut) "Timed out reading file" else if (raw.exitCode != 0) String(raw.stderr, Charsets.UTF_8).ifBlank { "Read failed" } else null,
        )
    }

    fun writeFileVerified(
        path: String,
        payload: ByteArray,
        append: Boolean = false,
        confirmDestructive: Boolean = false,
    ): FileWriteResult {
        val cleanPath = path.trim()
        val cmdHash = sha256Hex("fs_write:$cleanPath:${payload.size}:$append")
        if (cleanPath.isEmpty() || cleanPath.contains('\u0000')) {
            writeAudit("device.fs_write", cmdHash, -400, 0L, allowed = false, error = "invalid_path")
            return FileWriteResult(false, 400, cleanPath, 0, null, null, false, 0L, "Invalid file path")
        }
        if (payload.size > maxOutputBytes) {
            writeAudit("device.fs_write", cmdHash, -413, 0L, allowed = false, error = "payload_too_large")
            return FileWriteResult(false, 413, cleanPath, 0, null, null, false, 0L, "Payload exceeds max_payload_bytes ($maxOutputBytes)")
        }
        if (!isRootEnabled()) {
            writeAudit("device.fs_write", cmdHash, -403, 0L, allowed = false, error = "root_disabled")
            return FileWriteResult(false, 403, cleanPath, 0, null, null, false, 0L, "Root broker is disabled")
        }
        if (isSensitiveWritePath(cleanPath) && !confirmDestructive) {
            writeAudit("device.fs_write", cmdHash, -403, 0L, allowed = false, error = "sensitive_write_blocked")
            return FileWriteResult(
                allowed = false,
                httpStatus = 403,
                path = cleanPath,
                bytesWritten = 0,
                sha256Before = null,
                sha256After = null,
                verified = false,
                durationMs = 0L,
                error = "Writing to protected path ($cleanPath) requires confirm_destructive=true",
            )
        }

        val started = System.currentTimeMillis()
        val quoted = shellQuote(cleanPath)
        val beforeOut = runSafe("if [ -f $quoted ]; then sha256sum $quoted; fi", timeoutSec = 10, maxBytes = 4096, stdin = null)
        val shaBefore = parseSha256FromOutput(String(beforeOut.stdout, Charsets.UTF_8))

        val b64 = Base64.getEncoder().encode(payload)
        val redirect = if (append) ">>" else ">"
        val writeCmd = "base64 -d $redirect $quoted"
        val writeOut = runSafe(writeCmd, timeoutSec = 30, maxBytes = 4096, stdin = b64)
        if (writeOut.timedOut || writeOut.exitCode != 0) {
            val dur = System.currentTimeMillis() - started
            val errMsg = if (writeOut.timedOut) "Write timed out" else String(writeOut.stderr, Charsets.UTF_8).ifBlank { "Write failed (exit ${writeOut.exitCode})" }
            writeAudit("device.fs_write", cmdHash, writeOut.exitCode, dur, allowed = true, confirmedDestructive = confirmDestructive, error = errMsg)
            return FileWriteResult(
                allowed = true,
                httpStatus = if (writeOut.timedOut) 504 else 500,
                path = cleanPath,
                bytesWritten = 0,
                sha256Before = shaBefore,
                sha256After = null,
                verified = false,
                durationMs = dur,
                error = errMsg,
            )
        }

        val afterOut = runSafe("sha256sum $quoted", timeoutSec = 10, maxBytes = 4096, stdin = null)
        val shaAfter = parseSha256FromOutput(String(afterOut.stdout, Charsets.UTF_8))
        val expectedHash = sha256Hex(payload)
        val verified = if (append) {
            shaAfter != null && shaAfter != shaBefore
        } else {
            shaAfter != null && shaAfter == expectedHash
        }
        val duration = System.currentTimeMillis() - started
        writeAudit("device.fs_write", cmdHash, 0, duration, allowed = true, confirmedDestructive = confirmDestructive)
        return FileWriteResult(
            allowed = true,
            httpStatus = 200,
            path = cleanPath,
            bytesWritten = payload.size,
            sha256Before = shaBefore,
            sha256After = shaAfter,
            verified = verified,
            durationMs = duration,
        )
    }

    fun captureScreenPng(timeoutSec: Int = 15): BinaryExecResult {
        val cmdHash = sha256Hex("screencap -p")
        if (!isRootEnabled()) {
            writeAudit("device.screen_capture", cmdHash, -403, 0L, allowed = false, error = "root_disabled")
            return BinaryExecResult(false, 403, -1, ByteArray(0), "", false, 0L, "", "Root broker is disabled")
        }
        val clamped = clampTimeoutSec(timeoutSec)
        val raw = runSafe("screencap -p", timeoutSec = clamped, maxBytes = maxOf(maxOutputBytes, 8 * 1024 * 1024), stdin = null)
        val hash = sha256Hex(raw.stdout)
        writeAudit(
            tool = "device.screen_capture",
            cmdHash = cmdHash,
            exitCode = raw.exitCode,
            durationMs = raw.durationMs,
            allowed = true,
            error = if (raw.timedOut) "timeout" else null,
        )
        return BinaryExecResult(
            allowed = true,
            httpStatus = if (raw.timedOut) 504 else if (raw.exitCode == 0) 200 else 500,
            exitCode = raw.exitCode,
            data = raw.stdout,
            stderr = String(raw.stderr, Charsets.UTF_8),
            timedOut = raw.timedOut,
            durationMs = raw.durationMs,
            sha256 = hash,
            error = if (raw.timedOut) "Screen capture timed out" else if (raw.exitCode != 0) String(raw.stderr, Charsets.UTF_8).ifBlank { "screencap failed" } else null,
        )
    }

    fun dispatchInput(
        action: String,
        x: Int? = null,
        y: Int? = null,
        x2: Int? = null,
        y2: Int? = null,
        durationMs: Int? = null,
        text: String? = null,
        keycode: String? = null,
    ): ShellExecResult {
        val normalizedAction = action.trim().lowercase()
        val cmd = when (normalizedAction) {
            "tap" -> {
                if (x == null || y == null || x < 0 || y < 0) {
                    return invalidInput("tap requires non-negative integer x and y")
                }
                "input tap $x $y"
            }
            "swipe" -> {
                if (x == null || y == null || x2 == null || y2 == null || x < 0 || y < 0 || x2 < 0 || y2 < 0) {
                    return invalidInput("swipe requires non-negative x, y, x2, y2")
                }
                val dur = (durationMs ?: 300).coerceIn(10, 5000)
                "input swipe $x $y $x2 $y2 $dur"
            }
            "text" -> {
                val rawText = text ?: return invalidInput("text action requires non-null text")
                if (rawText.length > 2048 || rawText.contains('\u0000')) {
                    return invalidInput("text exceeds limit or contains null bytes")
                }
                "input text ${escapeForAndroidInputText(rawText)}"
            }
            "key" -> {
                val code = keycode?.trim().orEmpty()
                if (!SAFE_KEYCODE_REGEX.matches(code)) {
                    return invalidInput("key action requires alphanumeric keycode (e.g. KEYCODE_HOME or 3)")
                }
                "input keyevent $code"
            }
            else -> return invalidInput("Unsupported input action '$action'. Expected tap, swipe, text, or key.")
        }
        return execShell(cmd, timeoutSec = 10, confirmDestructive = false, toolName = "device.input_control")
    }

    private fun invalidInput(message: String): ShellExecResult = ShellExecResult(
        allowed = false,
        httpStatus = 400,
        exitCode = -1,
        stdout = "",
        stderr = "",
        timedOut = false,
        durationMs = 0L,
        cmdHash = sha256Hex("invalid_input:$message"),
        error = message,
    )

    private fun runSafe(command: String, timeoutSec: Int, maxBytes: Int, stdin: ByteArray?): RawCommandOutput {
        val started = System.currentTimeMillis()
        return try {
            runner.run(command, timeoutSec, maxBytes, stdin)
        } catch (t: Throwable) {
            RawCommandOutput(
                exitCode = -1,
                stdout = ByteArray(0),
                stderr = (t.message ?: t.javaClass.simpleName).toByteArray(Charsets.UTF_8),
                timedOut = false,
                durationMs = System.currentTimeMillis() - started,
            )
        }
    }

    private fun writeAudit(
        tool: String,
        cmdHash: String,
        exitCode: Int,
        durationMs: Long,
        allowed: Boolean,
        confirmedDestructive: Boolean = false,
        error: String? = null,
    ) {
        val file = auditLogFile ?: return
        val record = JSONObject().apply {
            put("timestamp", Instant.now().toString())
            put("tool", tool)
            put("cmd_hash", cmdHash)
            put("exit_code", exitCode)
            put("duration_ms", durationMs)
            put("allowed", allowed)
            if (confirmedDestructive) put("confirmed_destructive", true)
            if (!error.isNullOrBlank()) put("error", error.take(240))
        }
        synchronized(auditLock) {
            runCatching {
                file.parentFile?.mkdirs()
                FileWriter(file, true).use { fw ->
                    fw.append(record.toString())
                    fw.append('\n')
                }
            }
        }
    }
}

data class RootManagerInfo(
    val displayName: String,
    val packageName: String,
)

object RootManagerDetector {
    private val KNOWN_MANAGERS = listOf(
        RootManagerInfo("KernelSU Next", "com.rifsxd.ksunext"),
        RootManagerInfo("SukiSU Ultra", "com.sukisu.ultra"),
        RootManagerInfo("KernelSU", "me.weishu.kernelsu"),
        RootManagerInfo("APatch", "me.bmax.apatch"),
        RootManagerInfo("Magisk", "com.topjohnwu.magisk"),
        RootManagerInfo("Kitsune / Magisk Delta", "io.github.huskydg.magisk"),
    )

    fun detectInstalled(context: android.content.Context): RootManagerInfo? {
        val pm = context.packageManager
        for (mgr in KNOWN_MANAGERS) {
            val found = runCatching {
                pm.getLaunchIntentForPackage(mgr.packageName) != null
            }.getOrDefault(false)
            if (found) return mgr
        }
        return null
    }
}

internal object ProcessSuCommandRunner : SuCommandRunner {
    private val SU_CANDIDATES = listOf(
        "/debug_ramdisk/su",
        "/sbin/su",
        "/system/xbin/su",
        "/system/bin/su",
        "/vendor/bin/su",
        "/su/bin/su",
        "/data/adb/ksu/bin/su",
        "/data/adb/ap/bin/su",
        "/data/adb/magisk/su",
        "su",
    )

    @Volatile
    private var resolvedSuPath: String? = null

    @Volatile
    private var useInteractiveMode: Boolean = false

    fun cachedSuPath(): String? = resolvedSuPath

    fun resetCache() {
        resolvedSuPath = null
        useInteractiveMode = false
    }

    /** Returns the first working `su` binary path (probing if needed), or null if unavailable. */
    fun findWorkingSuBinary(): String? {
        resolvedSuPath?.let { return it }
        val probe = runCatching { run("id", 5, 4096, null) }.getOrNull() ?: return null
        if (!probe.timedOut && probe.exitCode == 0 && String(probe.stdout, Charsets.UTF_8).contains("uid=0")) {
            return resolvedSuPath ?: "su"
        }
        return null
    }

    override fun run(command: String, timeoutSec: Int, maxOutputBytes: Int, stdin: ByteArray?): RawCommandOutput {
        val cached = resolvedSuPath
        if (cached != null) {
            val res = try {
                if (useInteractiveMode && stdin == null) {
                    executeInteractive(cached, command, timeoutSec, maxOutputBytes)
                } else {
                    executeDashC(cached, command, timeoutSec, maxOutputBytes, stdin)
                }
            } catch (_: Throwable) {
                resetCache()
                null
            }
            if (res != null && (res.exitCode == 0 || !isExecDenied(res))) {
                return res
            }
            resetCache()
        }

        var lastError: Throwable? = null
        var lastDeniedOutput: RawCommandOutput? = null

        val orderedCandidates = buildList {
            for (c in SU_CANDIDATES) {
                if (c == "su" || File(c).exists()) add(c)
            }
            if ("su" !in this) add("su")
        }

        for (candidate in orderedCandidates) {
            // 1. Try `candidate -c <command>`
            try {
                val out = executeDashC(candidate, command, timeoutSec, maxOutputBytes, stdin)
                if (!out.timedOut && out.exitCode == 0) {
                    resolvedSuPath = candidate
                    useInteractiveMode = false
                    return out
                }
                if (isExecDenied(out)) {
                    lastDeniedOutput = out
                } else if (command != "id") {
                    // Non-zero command exit (not an su failure) from a valid su binary
                    resolvedSuPath = candidate
                    useInteractiveMode = false
                    return out
                }
            } catch (t: Throwable) {
                if (lastError == null || t.message?.contains("error=13") == true) {
                    lastError = t
                }
            }

            // 2. Fallback: interactive `su` piping `<command>\nexit\n` on stdin (libsu pattern for Magisk/KSU).
            if (stdin == null) {
                try {
                    val out = executeInteractive(candidate, command, timeoutSec, maxOutputBytes)
                    if (!out.timedOut && out.exitCode == 0) {
                        resolvedSuPath = candidate
                        useInteractiveMode = true
                        return out
                    }
                    if (isExecDenied(out)) {
                        lastDeniedOutput = out
                    }
                } catch (t: Throwable) {
                    if (lastError == null || t.message?.contains("error=13") == true) {
                        lastError = t
                    }
                }
            }
        }

        if (lastDeniedOutput != null) return lastDeniedOutput
        if (lastError != null) throw lastError
        return RawCommandOutput(-1, ByteArray(0), "su binary not found".toByteArray(Charsets.UTF_8), false, 0L)
    }

    private fun isExecDenied(out: RawCommandOutput): Boolean {
        val err = String(out.stderr, Charsets.UTF_8).lowercase()
        return err.contains("permission denied") || err.contains("not allowed") || err.contains("error=13")
    }

    private fun executeDashC(
        suPath: String,
        command: String,
        timeoutSec: Int,
        maxOutputBytes: Int,
        stdin: ByteArray?,
    ): RawCommandOutput {
        val started = System.currentTimeMillis()
        val process = ProcessBuilder(suPath, "-c", command).start()
        return collectProcess(process, timeoutSec, maxOutputBytes, stdin, started)
    }

    private fun executeInteractive(
        suPath: String,
        command: String,
        timeoutSec: Int,
        maxOutputBytes: Int,
    ): RawCommandOutput {
        val started = System.currentTimeMillis()
        val process = ProcessBuilder(suPath).start()
        val script = "$command\nexit $?\n".toByteArray(Charsets.UTF_8)
        return collectProcess(process, timeoutSec, maxOutputBytes, script, started)
    }

    private fun collectProcess(
        process: Process,
        timeoutSec: Int,
        maxOutputBytes: Int,
        stdin: ByteArray?,
        started: Long,
    ): RawCommandOutput {
        val stdoutBuf = ByteArrayOutputStream()
        val stderrBuf = ByteArrayOutputStream()

        val outThread = Thread { readBounded(process.inputStream, stdoutBuf, maxOutputBytes) }.apply {
            isDaemon = true
            start()
        }
        val errThread = Thread { readBounded(process.errorStream, stderrBuf, min(maxOutputBytes, 256 * 1024)) }.apply {
            isDaemon = true
            start()
        }

        if (stdin != null && stdin.isNotEmpty()) {
            runCatching {
                process.outputStream.use { it.write(stdin) }
            }
        } else {
            runCatching { process.outputStream.close() }
        }

        val finished = process.waitFor(timeoutSec.toLong(), TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
        }
        outThread.join(1_000L)
        errThread.join(1_000L)
        val exitCode = if (finished) process.exitValue() else -124
        return RawCommandOutput(
            exitCode = exitCode,
            stdout = stdoutBuf.toByteArray(),
            stderr = stderrBuf.toByteArray(),
            timedOut = !finished,
            durationMs = System.currentTimeMillis() - started,
        )
    }

    private fun readBounded(stream: InputStream, sink: ByteArrayOutputStream, maxBytes: Int) {
        runCatching {
            val buf = ByteArray(8192)
            var remaining = maxBytes
            while (true) {
                val n = stream.read(buf)
                if (n <= 0) break
                if (remaining > 0) {
                    val toWrite = min(n, remaining)
                    sink.write(buf, 0, toWrite)
                    remaining -= toWrite
                }
            }
        }
    }
}
