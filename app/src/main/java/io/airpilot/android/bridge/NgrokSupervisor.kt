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
 * Supervises an `ngrok http 127.0.0.1:<port> --log=stdout` child process, polls
 * `http://127.0.0.1:<ngrokApiPort>/api/tunnels` to discover the public HTTPS URL,
 * and automatically restarts with exponential backoff on crashes or disconnects.
 */
class NgrokSupervisor(
    private val localPort: Int = RootBridgeConfig.DEFAULT_BIND_PORT,
    private val ngrokApiPort: Int = RootBridgeConfig.DEFAULT_NGROK_PORT,
    private val binaryResolver: () -> String?,
    private val authTokenProvider: () -> String,
    private val backoffPolicy: NgrokBackoffPolicy = NgrokBackoffPolicy(),
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build(),
) {
    companion object {
        const val TERMUX_NGROK_PATH = "/data/data/com.termux/files/usr/bin/ngrok"
        const val LOCAL_TMP_NGROK_PATH = "/data/local/tmp/ngrok"

        /**
         * Parses ngrok's `/api/tunnels` JSON response and extracts the best public URL
         * (prefers HTTPS over HTTP).
         */
        fun parsePublicUrlFromTunnelsJson(rawJson: String): String? {
            if (rawJson.isBlank()) return null
            val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
            val tunnels = root.optJSONArray("tunnels") ?: return null
            var fallbackHttp: String? = null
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
            return fallbackHttp
        }

        /** Searches standard Android / app / Termux paths for an executable `ngrok` binary. */
        fun findNgrokBinary(context: Context, configuredPath: String = ""): String? {
            val candidates = buildList {
                if (configuredPath.isNotBlank()) add(configuredPath.trim())
                add(File(context.applicationInfo.nativeLibraryDir, "libngrok.so").absolutePath)
                add(File(context.filesDir, "bin/ngrok").absolutePath)
                add(TERMUX_NGROK_PATH)
                add(LOCAL_TMP_NGROK_PATH)
                add("/system/bin/ngrok")
                add("/system/xbin/ngrok")
            }
            for (candidate in candidates) {
                val f = File(candidate)
                if (f.exists() && f.isFile && f.canExecute()) {
                    return f.absolutePath
                }
            }
            return null
        }
    }

    private val stateMachine = NgrokBackoffStateMachine(backoffPolicy)
    private val _status = MutableStateFlow(stateMachine.snapshot())
    val status: StateFlow<NgrokStatus> = _status.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var supervisorJob: Job? = null

    @Volatile
    private var activeProcess: Process? = null

    @Synchronized
    fun start() {
        if (supervisorJob?.isActive == true) return
        supervisorJob = scope.launch {
            runLoop()
        }
    }

    @Synchronized
    fun stop() {
        supervisorJob?.cancel()
        supervisorJob = null
        destroyActiveProcess()
        _status.value = stateMachine.onStopped()
    }

    fun shutdown() {
        stop()
        scope.cancel()
    }

    private suspend fun runLoop() {
        while (scope.isActive) {
            val binary = binaryResolver()?.trim().orEmpty()
            if (binary.isEmpty()) {
                _status.value = stateMachine.onBinaryMissing(
                    "ngrok binary not found. Place ngrok in app files/bin/ngrok or Termux ($TERMUX_NGROK_PATH).",
                )
                return
            }

            _status.value = stateMachine.onStarting()
            val proc = try {
                val pb = ProcessBuilder(
                    binary,
                    "http",
                    "${RootBridgeConfig.DEFAULT_BIND_HOST}:$localPort",
                    "--log=stdout",
                ).redirectErrorStream(true)
                val token = authTokenProvider().trim()
                if (token.isNotEmpty()) {
                    pb.environment()["NGROK_AUTHTOKEN"] = token
                }
                pb.start()
            } catch (t: Throwable) {
                val s = stateMachine.onFailure("Failed to start ngrok: ${t.message ?: t.javaClass.simpleName}")
                _status.value = s
                delay(s.nextRetryDelayMs)
                continue
            }

            activeProcess = proc
            // Drain stdout on a daemon thread so the child process never blocks on a full pipe.
            val lastLogLine = StringBuilder()
            val drainThread = Thread {
                runCatching {
                    proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                        lines.forEach { line ->
                            synchronized(lastLogLine) {
                                lastLogLine.setLength(0)
                                lastLogLine.append(line.take(220))
                            }
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }

            var consecutivePollMisses = 0
            while (scope.isActive && proc.isAlive) {
                val url = pollTunnelsApi()
                if (!url.isNullOrBlank()) {
                    consecutivePollMisses = 0
                    if (_status.value.state != NgrokState.ONLINE || _status.value.publicUrl != url) {
                        _status.value = stateMachine.onTunnelOnline(url)
                    }
                    delay(5_000L)
                } else {
                    consecutivePollMisses++
                    if (consecutivePollMisses >= 15) {
                        break
                    }
                    delay(1_500L)
                }
            }

            destroyActiveProcess()
            drainThread.join(500L)
            if (!scope.isActive) break

            val detail = synchronized(lastLogLine) { lastLogLine.toString().trim() }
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

    internal fun pollTunnelsApi(url: String = "http://127.0.0.1:$ngrokApiPort/api/tunnels"): String? {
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
    }
}
