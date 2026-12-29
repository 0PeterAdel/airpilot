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
    val maxDelayMs: Long = 20_000L,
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

    fun onFailure(error: String, minDelayMs: Long = 0L): NgrokStatus {
        val nextAttempt = current.attempt + 1
        val delayMs = maxOf(policy.delayForAttempt(nextAttempt), minDelayMs)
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

    fun resetBackoff(): NgrokStatus {
        current = current.copy(
            attempt = 0,
            nextRetryDelayMs = 0L,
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
    private val dnsServersProvider: () -> List<String> = { emptyList() },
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
        private const val MAX_CONSECUTIVE_POLL_MISSES = 30 // 60s at 2s intervals so ngrok's own reconnect finishes on 5G/Wi-Fi handoffs

        private val STDOUT_URL_REGEX = Regex("""\burl=["']?(https://[^\s"']+)""")
        private val VALID_IP_REGEX = Regex("""^[0-9a-fA-F.:]+$""")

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

        /** Returns true for noisy local 127.0.0.1:4040 web-inspector access log lines (`pg=/api/...`). */
        fun isNoisyLocalApiLogLine(line: String): Boolean {
            val low = line.lowercase()
            return low.contains("pg=/api/") ||
                low.contains("pg=/status") ||
                (low.contains("lvl=info") && (low.contains("msg=start pg=") || low.contains("msg=end pg=")))
        }

        /** Returns true when ngrok logs that its cloud session disconnected and is reconnecting. */
        fun isDisconnectLogLine(line: String): Boolean {
            val low = line.lowercase()
            return low.contains("session closed") ||
                low.contains("starting reconnect") ||
                low.contains("heartbeat timeout") ||
                low.contains("failed to reconnect") ||
                low.contains("err_ngrok_108") ||
                low.contains("err_ngrok_334")
        }

        /** Returns true if the line carries an actionable ngrok error or warning. */
        fun isSignificantErrorLine(line: String): Boolean {
            if (isNoisyLocalApiLogLine(line)) return false
            val low = line.lowercase()
            return low.contains("err_ngrok_") ||
                (low.startsWith("error:") && line.length > 7 && !low.contains("https://ngrok.com/docs/errors")) ||
                low.contains("lvl=eror") ||
                low.contains("lvl=crit") ||
                low.contains("err=\"") ||
                (low.contains("lvl=warn") && (low.contains("err=") || low.contains("reconnect") || low.contains("timeout"))) ||
                low.contains("failed to start")
        }

        private val ERR_NGROK_CODE_REGEX = Regex("""\bERR_NGROK_\d+\b""", RegexOption.IGNORE_CASE)

        /**
         * Extracts the most informative error summary from ngrok's recent stdout/stderr lines
         * (filtering out noisy `pg=/api/` polling logs, docs-URL lines, and bare code-only lines,
         * and prioritizing `ERR_NGROK_*` / `ERROR:` / `lvl=eror`).
         */
        fun extractBestErrorSummary(lines: List<String>): String {
            val useful = lines.map { it.trim() }.filter { it.isNotEmpty() && !isNoisyLocalApiLogLine(it) }
            if (useful.isEmpty()) return ""
            val errCode = useful.asReversed().firstNotNullOfOrNull { line ->
                ERR_NGROK_CODE_REGEX.find(line)?.value?.uppercase()
            }
            val errDetail = useful.lastOrNull { line ->
                val low = line.lowercase()
                val isDocsUrl = low.contains("https://ngrok.com/docs/errors")
                val isBareErrorCode = low.removePrefix("error:").trim().matches(Regex("""err_ngrok_\d+"""))
                !isDocsUrl && !isBareErrorCode && (
                    (low.startsWith("error:") && line.length > 7) ||
                        low.contains("lvl=eror") ||
                        low.contains("lvl=crit") ||
                        low.contains("err=\"") ||
                        (low.contains("lvl=warn") && (low.contains("err=") || low.contains("reconnect") || low.contains("timeout"))) ||
                        low.contains("failed to start")
                    )
            }
            return when {
                errDetail != null && errCode != null && !errDetail.contains(errCode, ignoreCase = true) ->
                    "$errDetail ($errCode)".take(280)
                errDetail != null -> errDetail.take(280)
                errCode != null -> errCode.take(280)
                else -> useful.last().take(280)
            }
        }

        /**
         * Generates an Android & mobile-5G resilient ngrok v2 YAML config:
         * - Explicit `dns_resolver_ips` (active carrier/Wi-Fi DNS first, then public IPv4 fallbacks)
         *   because Android has no `/etc/resolv.conf`.
         * - Tolerant mobile heartbeats (`15s` / `20s`) & `connect_timeout: 20s`.
         * - `crl_noverify: true` to avoid plaintext HTTP port-80 CRL stalls on mobile carriers
         *   while still validating ngrok's TLS certificate chain against bundled root CAs.
         */
        fun buildAndroidConfigYaml(
            authToken: String,
            apiPort: Int,
            systemDnsServers: List<String> = emptyList(),
        ): String = buildString {
            append("version: \"2\"\n")
            val safeToken = authToken.trim().replace("\"", "\\\"").replace("\n", "")
            if (safeToken.isNotEmpty()) {
                append("authtoken: \"").append(safeToken).append("\"\n")
            }
            append("web_addr: \"127.0.0.1:").append(apiPort).append("\"\n")
            append("update_check: false\n")
            append("connect_timeout: \"20s\"\n")
            append("heartbeat_interval: \"15s\"\n")
            append("heartbeat_tolerance: \"20s\"\n")
            append("crl_noverify: true\n")

            val resolvers = LinkedHashSet<String>()
            systemDnsServers.forEach { raw ->
                val clean = raw.trim().substringBefore('%')
                if (clean.isNotEmpty() && VALID_IP_REGEX.matches(clean) && !clean.startsWith("127.") && clean != "::1") {
                    resolvers.add(clean)
                }
            }
            resolvers.add("8.8.8.8")
            resolvers.add("1.1.1.1")
            resolvers.add("8.8.4.4")
            resolvers.add("1.0.0.1")

            append("dns_resolver_ips:\n")
            resolvers.forEach { ip ->
                append("  - \"").append(ip).append("\"\n")
            }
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
         * Gracefully terminates any running `airpilot_ngrok` process with `SIGTERM` first so ngrok
         * sends its cloud session-close frame (preventing `ERR_NGROK_108` / `ERR_NGROK_334` zombie
         * sessions on the Free plan), then falls back to `kill -9` / `killall -9` if still alive.
         * Never uses `pkill -f`, which can self-kill the enclosing `sh -c`.
         */
        fun buildKillStaleCommand(): String =
            "if [ -f $ROOT_STAGED_PID ]; then " +
                "PID=\"$(cat $ROOT_STAGED_PID 2>/dev/null)\"; " +
                "if [ -n \"\$PID\" ]; then kill -TERM \"\$PID\" 2>/dev/null || true; fi; " +
                "fi; " +
                "killall -TERM airpilot_ngrok 2>/dev/null || true; " +
                "sleep 1; " +
                "if [ -f $ROOT_STAGED_PID ]; then kill -9 \"$(cat $ROOT_STAGED_PID)\" 2>/dev/null || true; rm -f $ROOT_STAGED_PID; fi; " +
                "killall -9 airpilot_ngrok 2>/dev/null || true"

        /**
         * Builds the `su -c` staging command that cleanly stops any leftover `airpilot_ngrok` instance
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
    fun restart(initialDelayMs: Long = 800L) {
        val myGen = generation.incrementAndGet()
        supervisorJob?.cancel()
        supervisorJob = scope.launch {
            destroyActiveProcess()
            stateMachine.resetBackoff()
            _status.value = stateMachine.onStarting()
            runLoop(myGen, initialDelayMs = initialDelayMs)
        }
    }

    /**
     * Called when Android's default network becomes available or switches (e.g., Wi-Fi <-> 5G).
     * Immediately wakes up a sleeping backoff retry, or cleanly restarts on an interface switch
     * so ngrok refreshes DNS resolvers and doesn't hang on a half-open socket.
     */
    @Synchronized
    fun onNetworkChanged(networkSwitched: Boolean) {
        if (supervisorJob?.isActive != true) return
        val curState = _status.value.state
        when {
            curState == NgrokState.BACKOFF -> {
                restart(initialDelayMs = 400L)
            }
            networkSwitched && (curState == NgrokState.ONLINE || curState == NgrokState.STARTING) -> {
                restart(initialDelayMs = 800L)
            }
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
            val lastSignificantError = java.util.concurrent.atomic.AtomicReference<String?>(null)
            val drainThread = Thread {
                runCatching {
                    proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                        lines.forEach { line ->
                            parsePublicUrlFromLogLine(line)?.let { discovered ->
                                stdoutDiscoveredUrl.set(discovered)
                            }
                            if (isDisconnectLogLine(line)) {
                                stdoutDiscoveredUrl.set(null)
                            }
                            val trimmed = line.trim()
                            if (trimmed.isNotEmpty() && !isNoisyLocalApiLogLine(trimmed)) {
                                if (isSignificantErrorLine(trimmed)) {
                                    lastSignificantError.set(trimmed.take(260))
                                }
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
                val apiUrl = pollTunnelsApi()
                val url = apiUrl ?: stdoutDiscoveredUrl.get()
                if (!url.isNullOrBlank()) {
                    consecutivePollMisses = 0
                    lastSignificantError.set(null)
                    if (_status.value.state != NgrokState.ONLINE || _status.value.publicUrl != url) {
                        _status.value = stateMachine.onTunnelOnline(url)
                    }
                    delay(8_000L)
                } else {
                    consecutivePollMisses++
                    if (consecutivePollMisses == 2 && _status.value.state == NgrokState.ONLINE) {
                        _status.value = stateMachine.onStarting()
                    }
                    if (consecutivePollMisses >= MAX_CONSECUTIVE_POLL_MISSES) {
                        break
                    }
                    delay(2_000L)
                }
            }

            if (generation.get() != myGen) {
                runCatching { proc.destroyForcibly() }
                return
            }
            destroyActiveProcess()
            drainThread.join(700L)
            if (!scope.isActive || generation.get() != myGen) break

            val detail = synchronized(recentLines) {
                extractBestErrorSummary(recentLines.toList())
            }.ifEmpty { lastSignificantError.get().orEmpty() }
            val reason = when {
                detail.isNotEmpty() -> "ngrok exited: $detail"
                consecutivePollMisses >= MAX_CONSECUTIVE_POLL_MISSES ->
                    "ngrok could not reach cloud edge (check internet / 5G signal)"
                else -> "ngrok tunnel disconnected"
            }
            val minCooldownMs = if (
                reason.contains("ERR_NGROK_108", ignoreCase = true) ||
                reason.contains("ERR_NGROK_334", ignoreCase = true)
            ) {
                5_000L
            } else {
                0L
            }
            val next = stateMachine.onFailure(reason, minDelayMs = minCooldownMs)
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
            val activeDns = runCatching { dnsServersProvider() }.getOrDefault(emptyList())
            cfg.writeText(buildAndroidConfigYaml(token, ngrokApiPort, activeDns), Charsets.UTF_8)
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
        if (launchedViaRoot) {
            runCatching {
                ProcessSuCommandRunner.run(
                    buildKillStaleCommand(),
                    timeoutSec = 6,
                    maxOutputBytes = 1024,
                    stdin = null,
                )
            }
        }
        if (proc != null) {
            runCatching { proc.destroy() }
            runCatching {
                if (!proc.waitFor(1_500L, TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                }
            }
        }
    }
}
