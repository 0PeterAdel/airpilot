// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.bridge

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.pow

enum class NgrokState {
    STOPPED,
    STARTING,
    ONLINE,
    BACKOFF,
    BINARY_MISSING,
    ERROR,
}

data class NgrokStatus(
    val state: NgrokState = NgrokState.STOPPED,
    val publicUrl: String? = null,
    val attempt: Int = 0,
    val nextRetryDelayMs: Long = 0L,
    val lastError: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class NgrokBackoffPolicy(
    val initialDelayMs: Long = 2_000L,
    val maxDelayMs: Long = 60_000L,
    val multiplier: Double = 2.0,
) {
    fun delayForAttempt(attempt: Int): Long {
        if (attempt <= 0) return initialDelayMs
        val scaled = initialDelayMs * multiplier.pow((attempt - 1).toDouble())
        return min(scaled.toLong(), maxDelayMs).coerceAtLeast(initialDelayMs)
    }
}

/**
 * Pure, deterministic state machine for ngrok tunnel supervision and exponential backoff.
 */
class NgrokBackoffStateMachine(
    private val policy: NgrokBackoffPolicy = NgrokBackoffPolicy(),
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private var current = NgrokStatus(updatedAtMs = clockMs())

    fun snapshot(): NgrokStatus = current

    fun onStarting(): NgrokStatus {
        current = current.copy(
            state = NgrokState.STARTING,
            nextRetryDelayMs = 0L,
            lastError = null,
            updatedAtMs = clockMs(),
        )
        return current
    }

    fun onTunnelOnline(publicUrl: String): NgrokStatus {
        current = NgrokStatus(
            state = NgrokState.ONLINE,
            publicUrl = publicUrl,
            attempt = 0,
            nextRetryDelayMs = 0L,
            lastError = null,
            updatedAtMs = clockMs(),
        )
        return current
    }

    fun onFailure(error: String): NgrokStatus {
        val nextAttempt = current.attempt + 1
        val delayMs = policy.delayForAttempt(nextAttempt)
        current = NgrokStatus(
            state = NgrokState.BACKOFF,
            publicUrl = null,
            attempt = nextAttempt,
            nextRetryDelayMs = delayMs,
            lastError = error,
            updatedAtMs = clockMs(),
        )
        return current
    }

    fun onBinaryMissing(error: String): NgrokStatus {
        current = NgrokStatus(
            state = NgrokState.BINARY_MISSING,
            publicUrl = null,
            attempt = current.attempt,
            nextRetryDelayMs = 0L,
            lastError = error,
            updatedAtMs = clockMs(),
        )
        return current
    }

    fun onStopped(): NgrokStatus {
        current = NgrokStatus(
            state = NgrokState.STOPPED,
            publicUrl = null,
            attempt = 0,
            nextRetryDelayMs = 0L,
            lastError = null,
            updatedAtMs = clockMs(),
        )
        return current
    }
}

/**
 * Supervises an `ngrok http 127.0.0.1:<port> --log=stdout` child process:
 * - Generates an Android-safe `ngrok.yml` with explicit `dns_resolver_ips` (8.8.8.8, 1.1.1.1)
 *   so Go's static DNS resolver never fails on Android's missing `/etc/resolv.conf`.
 * - Applies optional static domain (`--url https://<domain>`).
 * - Automatically falls back to staging + launching via `su` when Android 10-15 W^X blocks
 *   direct `execve` from `app_data_file` (`error=13`).
 * - Polls `http://127.0.0.1:<ngrokApiPort>/api/tunnels` (plus stdout `url=https://...`)
 *   and reconnects automatically with exponential backoff.
 */
class NgrokSupervisor(
    private val localPort: Int = RootBridgeConfig.DEFAULT_BIND_PORT,
    private val ngrokApiPort: Int = RootBridgeConfig.DEFAULT_NGROK_PORT,
    private val binaryResolver: () -> String?,
    private val authTokenProvider: () -> String,
    private val domainProvider: () -> String = { "" },
    private val configFileDir: File? = null,
    private val backoffPolicy: NgrokBackoffPolicy = NgrokBackoffPolicy(),
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build(),
) {
    companion object {
        const val TERMUX_NGROK_PATH = "/data/data/com.termux/files/usr/bin/ngrok"
        const val LOCAL_TMP_NGROK_PATH = "/data/local/tmp/ngrok"
        private const val ROOT_STAGED_BIN = "/data/local/tmp/airpilot_ngrok"
        private const val ROOT_STAGED_CFG = "/data/local/tmp/airpilot_ngrok.yml"
        private const val ROOT_STAGED_PID = "/data/local/tmp/airpilot_ngrok.pid"

        private val STDOUT_URL_REGEX = Regex("""\burl=["']?(https://[^\s"']+)""")

        /**
         * Parses ngrok's local agent API JSON response (`/api/tunnels` or `/api/endpoints`)
         * and extracts the best public URL (prefers HTTPS over HTTP).
         */
        fun parsePublicUrlFromTunnelsJson(rawJson: String): String? {
            if (rawJson.isBlank()) return null
            val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
            var fallbackHttp: String? = null

            val tunnels = root.optJSONArray("tunnels")
            if (tunnels != null) {
                for (i in 0 until tunnels.length()) {
                    val obj = tunnels.optJSONObject(i) ?: continue
                    val url = obj.optString("public_url").trim()
                    val proto = obj.optString("proto").trim().lowercase()
                    if (url.startsWith("https://") || (proto == "https" && url.isNotEmpty())) {
                        return url
                    }
                    if (fallbackHttp == null && url.startsWith("http://")) {
                        fallbackHttp = url
                    }
                }
            }

            val endpoints = root.optJSONArray("endpoints")
            if (endpoints != null) {
                for (i in 0 until endpoints.length()) {
                    val obj = endpoints.optJSONObject(i) ?: continue
                    val url = obj.optString("url").ifBlank { obj.optString("public_url") }.trim()
                    if (url.startsWith("https://")) {
                        return url
                    }
                    if (fallbackHttp == null && url.startsWith("http://")) {
                        fallbackHttp = url
                    }
                }
            }

            return fallbackHttp
        }

        /** Extracts `url=https://...` or `url="https://..."` from ngrok `--log=stdout` output lines. */
        fun parsePublicUrlFromLogLine(line: String): String? =
            STDOUT_URL_REGEX.find(line)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.startsWith("https://") }

        /**
         * Extracts the most informative error summary from ngrok's recent stdout/stderr lines
         * (prioritizing `ERR_NGROK_*`, `ERROR:`, and `lvl=eror`/`err=` over trailing blank/exit lines).
         */
        fun extractBestErrorSummary(lines: List<String>): String {
            val nonBlank = lines.map { it.trim() }.filter { it.isNotEmpty() }
            if (nonBlank.isEmpty()) return ""
            val errCode = nonBlank.firstOrNull { it.contains("ERR_NGROK_", ignoreCase = true) }
            val errDetail = nonBlank.firstOrNull { line ->
                val low = line.lowercase()
                (low.startsWith("error:") && line.length > 7 && !low.contains("https://ngrok.com/docs/errors")) ||
                    low.contains("lvl=eror") ||
                    low.contains("lvl=crit") ||
                    low.contains("err=\"") ||
                    low.contains("failed to start")
            }
            return when {
                errDetail != null && errCode != null && errDetail != errCode ->
                    "$errDetail ($errCode)".take(280)
                errDetail != null -> errDetail.take(280)
                errCode != null -> errCode.take(280)
                else -> nonBlank.last().take(280)
            }
        }

        /**
         * Generates a minimal ngrok v2 YAML config with explicit `dns_resolver_ips`
         * so ngrok works reliably on Android (which has no `/etc/resolv.conf`).
         */
        fun buildAndroidConfigYaml(authToken: String, apiPort: Int): String = buildString {
            append("version: \"2\"\n")
            val safeToken = authToken.trim().replace("\"", "\\\"").replace("\n", "")
            if (safeToken.isNotEmpty()) {
                append("authtoken: \"").append(safeToken).append("\"\n")
            }
            append("web_addr: \"127.0.0.1:").append(apiPort).append("\"\n")
            append("update_check: false\n")
            append("dns_resolver_ips:\n")
            append("  - \"8.8.8.8\"\n")
            append("  - \"1.1.1.1\"\n")
            append("  - \"8.8.4.4\"\n")
            append("  - \"1.0.0.1\"\n")
        }

        /** Builds the ngrok CLI argument list (excluding the binary path). */
        fun buildNgrokArgs(localPort: Int, configPath: String?, domain: String): List<String> = buildList {
            add("http")
            add("${RootBridgeConfig.DEFAULT_BIND_HOST}:$localPort")
            if (!configPath.isNullOrBlank()) {
                add("--config")
                add(configPath)
            }
            val cleanDomain = RootBridgeConfigStore.normalizeNgrokDomain(domain)
            if (cleanDomain.isNotEmpty()) {
                add("--url")
                add("https://$cleanDomain")
            }
            add("--log=stdout")
        }

        /**
         * Safely terminates any leftover `airpilot_ngrok` process using its PID file and `killall`
         * (by exact binary comm name — never `pkill -f`, which can self-kill the enclosing `sh -c`).
         */
        fun buildKillStaleCommand(): String =
            "if [ -f $ROOT_STAGED_PID ]; then kill -9 \"$(cat $ROOT_STAGED_PID)\" 2>/dev/null || true; rm -f $ROOT_STAGED_PID; fi; " +
                "killall -9 airpilot_ngrok 2>/dev/null || true"

        /**
         * Builds the `su -c` staging command that kills any leftover `airpilot_ngrok` instance
         * and replaces the staged binary + config atomically via `mv -f` so Linux never raises
         * `ETXTBSY` (`Text file busy`) across app upgrades or service restarts.
         */
        fun buildRootStageCommand(binaryPath: String, configPath: String?): String = buildString {
            append(buildKillStaleCommand()).append("; ")
            append("rm -f ").append(ROOT_STAGED_BIN).append(".tmp && ")
            append("cp ").append(RootBroker.shellQuote(binaryPath)).append(' ').append(ROOT_STAGED_BIN).append(".tmp && ")
            append("chmod 755 ").append(ROOT_STAGED_BIN).append(".tmp && ")
            append("mv -f ").append(ROOT_STAGED_BIN).append(".tmp ").append(ROOT_STAGED_BIN)
            if (!configPath.isNullOrBlank()) {
                append(" && rm -f ").append(ROOT_STAGED_CFG).append(".tmp && ")
                append("cp ").append(RootBroker.shellQuote(configPath)).append(' ').append(ROOT_STAGED_CFG).append(".tmp && ")
                append("chmod 600 ").append(ROOT_STAGED_CFG).append(".tmp && ")
                append("mv -f ").append(ROOT_STAGED_CFG).append(".tmp ").append(ROOT_STAGED_CFG)
            }
        }

        /** Searches standard Android / app / Termux paths for an executable `ngrok` binary. */
        fun findNgrokBinary(context: Context, configuredPath: String = ""): String? =
            NgrokBinaryManager.resolveBinary(context, configuredPath)
    }

    private val stateMachine = NgrokBackoffStateMachine(backoffPolicy)
    private val _status = MutableStateFlow(stateMachine.snapshot())
    val status: StateFlow<NgrokStatus> = _status.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val generation = java.util.concurrent.atomic.AtomicLong(0L)
    private var supervisorJob: Job? = null

    @Volatile
    private var activeProcess: Process? = null

    @Volatile
    private var launchedViaRoot: Boolean = false

    @Synchronized
    fun start() {
        if (supervisorJob?.isActive == true) return
        val myGen = generation.incrementAndGet()
        supervisorJob = scope.launch {
            runLoop(myGen, initialDelayMs = 0L)
        }
    }

    /**
     * Cleanly restarts ngrok off the main thread with a short grace pause so ngrok's edge
     * releases any previously bound static domain before reconnecting (avoids `ERR_NGROK_334`
     * and prevents an exiting coroutine from killing the newly launched process).
     */
    @Synchronized
    fun restart() {
        val myGen = generation.incrementAndGet()
        supervisorJob?.cancel()
        supervisorJob = scope.launch {
            destroyActiveProcess()
            _status.value = stateMachine.onStarting()
            runLoop(myGen, initialDelayMs = 800L)
        }
    }

    @Synchronized
    fun stop() {
        generation.incrementAndGet()
        supervisorJob?.cancel()
        supervisorJob = null
        scope.launch {
            destroyActiveProcess()
            cleanupConfigFile()
        }
        _status.value = stateMachine.onStopped()
    }

    fun shutdown() {
        generation.incrementAndGet()
        supervisorJob?.cancel()
        supervisorJob = null
        destroyActiveProcess()
        cleanupConfigFile()
        _status.value = stateMachine.onStopped()
        scope.cancel()
    }

    private suspend fun runLoop(myGen: Long, initialDelayMs: Long) {
        if (initialDelayMs > 0L) {
            delay(initialDelayMs)
        }
        while (scope.isActive && generation.get() == myGen) {
            val binary = binaryResolver()?.trim().orEmpty()
            if (binary.isEmpty()) {
                _status.value = stateMachine.onBinaryMissing(
                    "ngrok engine not downloaded yet. Tap Download ngrok in Step 2.",
                )
                return
            }

            val token = authTokenProvider().trim()
            if (token.isEmpty()) {
                _status.value = stateMachine.onBinaryMissing(
                    "Add your ngrok authtoken in Step 1 first.",
                )
                return
            }

            val domain = domainProvider().trim()
            val configFile = writeLocalConfigFile(token)
            _status.value = stateMachine.onStarting()

            val proc = try {
                startDirectOrViaRoot(binary, configFile, token, domain)
            } catch (t: Throwable) {
                if (generation.get() != myGen) return
                val msg = t.message ?: t.javaClass.simpleName
                val s = stateMachine.onFailure(msg)
                _status.value = s
                delay(s.nextRetryDelayMs)
                continue
            }

            if (generation.get() != myGen) {
                runCatching { proc.destroyForcibly() }
                return
            }
            activeProcess = proc
            val recentLines = ArrayDeque<String>(32)
            val stdoutDiscoveredUrl = java.util.concurrent.atomic.AtomicReference<String?>(null)
            val drainThread = Thread {
                runCatching {
                    proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                        lines.forEach { line ->
                            parsePublicUrlFromLogLine(line)?.let { discovered ->
                                stdoutDiscoveredUrl.set(discovered)
                            }
                            val trimmed = line.trim()
                            if (trimmed.isNotEmpty()) {
                                synchronized(recentLines) {
                                    if (recentLines.size >= 30) recentLines.removeFirst()
                                    recentLines.addLast(trimmed.take(260))
                                }
                            }
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }

            var consecutivePollMisses = 0
            while (scope.isActive && generation.get() == myGen && proc.isAlive) {
                val url = pollTunnelsApi() ?: stdoutDiscoveredUrl.get()
                if (!url.isNullOrBlank()) {
                    consecutivePollMisses = 0
                    if (_status.value.state != NgrokState.ONLINE || _status.value.publicUrl != url) {
                        _status.value = stateMachine.onTunnelOnline(url)
                    }
                    delay(5_000L)
                } else {
                    consecutivePollMisses++
                    if (consecutivePollMisses >= 20) {
                        break
                    }
                    delay(1_500L)
                }
            }

            if (generation.get() != myGen) {
                runCatching { proc.destroyForcibly() }
                return
            }
            destroyActiveProcess()
            drainThread.join(700L)
            if (!scope.isActive || generation.get() != myGen) break

            val detail = synchronized(recentLines) { extractBestErrorSummary(recentLines.toList()) }
            val reason = if (detail.isNotEmpty()) {
                "ngrok exited: $detail"
            } else {
                "ngrok tunnel disconnected"
            }
            val next = stateMachine.onFailure(reason)
            _status.value = next
            delay(next.nextRetryDelayMs)
        }
    }

    private fun startDirectOrViaRoot(
        binary: String,
        configFile: File?,
        token: String,
        domain: String,
    ): Process {
        val args = buildNgrokArgs(localPort, configFile?.absolutePath, domain)
        val cmd = listOf(binary) + args
        try {
            val pb = ProcessBuilder(cmd).redirectErrorStream(true)
            pb.environment()["NGROK_AUTHTOKEN"] = token
            if (configFileDir != null) {
                pb.environment()["HOME"] = configFileDir.absolutePath
            }
            launchedViaRoot = false
            return pb.start()
        } catch (io: IOException) {
            val msg = io.message.orEmpty().lowercase()
            val isWxBlocked = msg.contains("error=13") || msg.contains("permission denied")
            if (!isWxBlocked) throw io

            // Android 10-15 W^X blocks execve() inside app filesDir; stage to /data/local/tmp and launch via su.
            val suBin = ProcessSuCommandRunner.findWorkingSuBinary()
                ?: throw IOException(
                    "Android 15 W^X blocked executing ngrok directly (error=13). Grant Root (Superuser) to AirPilot in your Root Manager so ngrok can launch.",
                )

            val stageCmd = buildRootStageCommand(binary, configFile?.absolutePath)
            val stageOut = ProcessSuCommandRunner.run(stageCmd, timeoutSec = 10, maxOutputBytes = 4096, stdin = null)
            if (stageOut.exitCode != 0) {
                val errDetail = String(stageOut.stderr, Charsets.UTF_8).trim()
                    .ifEmpty { String(stageOut.stdout, Charsets.UTF_8).trim() }
                    .ifEmpty { "exit=${stageOut.exitCode}" }
                throw IOException("Failed to stage ngrok via su: $errDetail")
            }

            val rootArgs = buildNgrokArgs(
                localPort = localPort,
                configPath = if (configFile != null) ROOT_STAGED_CFG else null,
                domain = domain,
            )
            val execLine = buildString {
                append("echo $$ > ").append(ROOT_STAGED_PID).append(" && exec ").append(ROOT_STAGED_BIN)
                rootArgs.forEach { arg ->
                    append(' ').append(RootBroker.shellQuote(arg))
                }
            }
            val pb = ProcessBuilder(suBin, "-c", execLine).redirectErrorStream(true)
            pb.environment()["NGROK_AUTHTOKEN"] = token
            launchedViaRoot = true
            return pb.start()
        }
    }

    private fun writeLocalConfigFile(token: String): File? {
        val dir = configFileDir ?: return null
        return runCatching {
            if (!dir.exists()) dir.mkdirs()
            val cfg = File(dir, "ngrok.yml")
            cfg.writeText(buildAndroidConfigYaml(token, ngrokApiPort), Charsets.UTF_8)
            cfg.setReadable(false, false)
            cfg.setReadable(true, true)
            cfg.setWritable(false, false)
            cfg.setWritable(true, true)
            cfg
        }.getOrNull()
    }

    private fun cleanupConfigFile() {
        configFileDir?.let { dir ->
            runCatching { File(dir, "ngrok.yml").delete() }
        }
        if (launchedViaRoot) {
            runCatching {
                ProcessSuCommandRunner.run(
                    "${buildKillStaleCommand()}; rm -f $ROOT_STAGED_CFG ${ROOT_STAGED_CFG}.tmp ${ROOT_STAGED_BIN}.tmp $ROOT_STAGED_PID",
                    timeoutSec = 5,
                    maxOutputBytes = 1024,
                    stdin = null,
                )
            }
            launchedViaRoot = false
        }
    }

    internal fun pollTunnelsApi(url: String = "http://127.0.0.1:$ngrokApiPort/api/tunnels"): String? {
        val primary = queryAgentApiForUrl(url)
        if (!primary.isNullOrBlank()) return primary
        if (url.endsWith("/api/tunnels")) {
            val endpointsUrl = url.removeSuffix("/api/tunnels") + "/api/endpoints"
            return queryAgentApiForUrl(endpointsUrl)
        }
        return null
    }

    private fun queryAgentApiForUrl(url: String): String? {
        val req = Request.Builder().url(url).get().build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                parsePublicUrlFromTunnelsJson(resp.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    private fun destroyActiveProcess() {
        val proc = activeProcess
        activeProcess = null
        if (proc != null) {
            runCatching { proc.destroy() }
            runCatching {
                if (!proc.waitFor(1_500L, TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                }
            }
        }
        if (launchedViaRoot) {
            runCatching {
                ProcessSuCommandRunner.run(
                    buildKillStaleCommand(),
                    timeoutSec = 4,
                    maxOutputBytes = 1024,
                    stdin = null,
                )
            }
        }
    }
}
