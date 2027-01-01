// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.bridge.NgrokBackoffPolicy
import io.airpilot.android.bridge.NgrokBackoffStateMachine
import io.airpilot.android.bridge.NgrokState
import io.airpilot.android.bridge.NgrokSupervisor
import io.airpilot.android.bridge.RootBridgeConfigStore
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NgrokSupervisorTest {

    @Test
    fun parsePublicUrl_prefersHttpsAndHandlesMalformedResponses() {
        val mixedJson = """
            {
              "tunnels": [
                {"name": "command_line (http)", "proto": "http", "public_url": "http://abc123.ngrok-free.app"},
                {"name": "command_line", "proto": "https", "public_url": "https://abc123.ngrok-free.app"}
              ]
            }
        """.trimIndent()
        assertEquals("https://abc123.ngrok-free.app", NgrokSupervisor.parsePublicUrlFromTunnelsJson(mixedJson))

        val httpOnly = """
            {"tunnels":[{"proto":"http","public_url":"http://only-http.ngrok.io"}]}
        """.trimIndent()
        assertEquals("http://only-http.ngrok.io", NgrokSupervisor.parsePublicUrlFromTunnelsJson(httpOnly))

        assertNull(NgrokSupervisor.parsePublicUrlFromTunnelsJson("""{"tunnels":[]}"""))
        assertNull(NgrokSupervisor.parsePublicUrlFromTunnelsJson("not-json"))
        assertNull(NgrokSupervisor.parsePublicUrlFromTunnelsJson(""))
    }

    @Test
    fun backoffStateMachine_progressesCapsAndResetsOnOnline() {
        val policy = NgrokBackoffPolicy(initialDelayMs = 2_000L, maxDelayMs = 10_000L, multiplier = 2.0)
        val sm = NgrokBackoffStateMachine(policy = policy, clockMs = { 1000L })

        assertEquals(NgrokState.STOPPED, sm.snapshot().state)

        val starting = sm.onStarting()
        assertEquals(NgrokState.STARTING, starting.state)

        val f1 = sm.onFailure("connection reset")
        assertEquals(NgrokState.BACKOFF, f1.state)
        assertEquals(1, f1.attempt)
        assertEquals(2_000L, f1.nextRetryDelayMs)

        val f2 = sm.onFailure("exit 1")
        assertEquals(2, f2.attempt)
        assertEquals(4_000L, f2.nextRetryDelayMs)

        val f3 = sm.onFailure("exit 1")
        assertEquals(3, f3.attempt)
        assertEquals(8_000L, f3.nextRetryDelayMs)

        val f4 = sm.onFailure("exit 1")
        assertEquals(4, f4.attempt)
        assertEquals(10_000L, f4.nextRetryDelayMs) // capped at maxDelayMs

        val online = sm.onTunnelOnline("https://ok.ngrok-free.app")
        assertEquals(NgrokState.ONLINE, online.state)
        assertEquals("https://ok.ngrok-free.app", online.publicUrl)
        assertEquals(0, online.attempt)
        assertEquals(0L, online.nextRetryDelayMs)

        val missing = sm.onBinaryMissing("ngrok not found")
        assertEquals(NgrokState.BINARY_MISSING, missing.state)
        assertNull(missing.publicUrl)

        val stopped = sm.onStopped()
        assertEquals(NgrokState.STOPPED, stopped.state)
    }

    @Test
    fun pollTunnelsApi_readsMockNgrokEndpoint() {
        val mockServer = MockWebServer()
        mockServer.start()
        try {
            mockServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"tunnels":[{"proto":"https","public_url":"https://live-test.ngrok-free.app"}]}"""),
            )
            val sup = NgrokSupervisor(
                localPort = 8765,
                ngrokApiPort = mockServer.port,
                binaryResolver = { null },
                authTokenProvider = { "" },
            )
            val discovered = sup.pollTunnelsApi(mockServer.url("/api/tunnels").toString())
            assertEquals("https://live-test.ngrok-free.app", discovered)
        } finally {
            mockServer.shutdown()
        }
    }

    @Test
    fun bearerTokenGenerationAndConstantTimeEquals() {
        val t1 = RootBridgeConfigStore.generateBearerToken()
        val t2 = RootBridgeConfigStore.generateBearerToken()
        assertEquals(64, t1.length)
        assertEquals(64, t2.length)
        assertTrue(t1.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(t1, t2)

        assertTrue(RootBridgeConfigStore.constantTimeEquals(t1, t1))
        assertFalse(RootBridgeConfigStore.constantTimeEquals(t1, t2))
        assertFalse(RootBridgeConfigStore.constantTimeEquals(t1, ""))

        val masked = RootBridgeConfigStore.maskSecret(t1)
        assertTrue(masked.contains("••••"))
        assertFalse(masked == t1)
    }

    @Test
    fun domainNormalization_configYaml_argsAndStdoutParsing() {
        assertEquals("my-phone.ngrok-free.app", RootBridgeConfigStore.normalizeNgrokDomain("https://my-phone.ngrok-free.app/mcp"))
        assertEquals("demo.ngrok.dev", RootBridgeConfigStore.normalizeNgrokDomain("  DEMO.NGROK.DEV  "))
        assertEquals("", RootBridgeConfigStore.normalizeNgrokDomain("not a domain"))
        assertEquals("", RootBridgeConfigStore.normalizeNgrokDomain("localhost"))

        val yaml = NgrokSupervisor.buildAndroidConfigYaml("2abc_token", 4040)
        assertTrue(yaml.contains("dns_resolver_ips:"))
        assertTrue(yaml.contains("\"8.8.8.8\""))
        assertTrue(yaml.contains("\"1.1.1.1\""))
        assertTrue(yaml.contains("authtoken: \"2abc_token\""))
        assertTrue(yaml.contains("web_addr: \"127.0.0.1:4040\""))

        val argsWithDomain = NgrokSupervisor.buildNgrokArgs(8765, "/tmp/ngrok.yml", "https://my-phone.ngrok-free.app")
        assertTrue(argsWithDomain.contains("--config"))
        assertTrue(argsWithDomain.contains("--url"))
        assertTrue(argsWithDomain.contains("https://my-phone.ngrok-free.app"))

        val logLine = """t=2026-12-27T18:30:00+0000 lvl=info msg="started tunnel" obj=tunnels name=command_line addr=http://127.0.0.1:8765 url=https://my-phone.ngrok-free.app"""
        assertEquals("https://my-phone.ngrok-free.app", NgrokSupervisor.parsePublicUrlFromLogLine(logLine))
    }

    @Test
    fun ngrokBinaryManager_validatesUrlsAndExtractsElfFromTgz() {
        assertTrue(io.airpilot.android.bridge.NgrokBinaryManager.isTrustedNgrokUrl(io.airpilot.android.bridge.NgrokBinaryManager.ARM64_TARBALL_URL))
        assertFalse(io.airpilot.android.bridge.NgrokBinaryManager.isTrustedNgrokUrl("http://bin.equinox.io/ngrok.tgz"))
        assertFalse(io.airpilot.android.bridge.NgrokBinaryManager.isTrustedNgrokUrl("https://evil.example.com/ngrok.tgz"))
        assertEquals(
            io.airpilot.android.bridge.NgrokBinaryManager.ARM64_TARBALL_URL,
            io.airpilot.android.bridge.NgrokBinaryManager.downloadUrlForAbis(arrayOf("arm64-v8a", "armeabi-v7a")),
        )
        assertEquals(
            io.airpilot.android.bridge.NgrokBinaryManager.ARM32_TARBALL_URL,
            io.airpilot.android.bridge.NgrokBinaryManager.downloadUrlForAbis(arrayOf("armeabi-v7a")),
        )

        // Build a synthetic .tar.gz containing a dummy ELF "ngrok" entry and verify extraction.
        val elfPayload = byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0)
        val tgzFile = java.io.File.createTempFile("airpilot-ngrok-test-", ".tgz").apply { deleteOnExit() }
        val outFile = java.io.File.createTempFile("airpilot-ngrok-bin-", ".bin").apply { deleteOnExit() }
        java.util.zip.GZIPOutputStream(java.io.FileOutputStream(tgzFile)).use { gz ->
            val header = ByteArray(512)
            "ngrok".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
            "0000755\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 100)
            String.format("%011o\u0000", elfPayload.size).toByteArray(Charsets.US_ASCII).copyInto(header, 124)
            header[156] = '0'.code.toByte()
            gz.write(header)
            gz.write(elfPayload)
            gz.write(ByteArray(512 - elfPayload.size))
            gz.write(ByteArray(1024))
        }

        assertTrue(io.airpilot.android.bridge.NgrokBinaryManager.extractNgrokFromTgz(tgzFile, outFile))
        assertTrue(io.airpilot.android.bridge.NgrokBinaryManager.hasElfHeader(outFile))
        assertEquals(elfPayload.size.toLong(), outFile.length())
    }

    @Test
    fun rootStageCommand_killsStaleProcessAndReplacesAtomicallyToAvoidTextFileBusy() {
        val cmd = NgrokSupervisor.buildRootStageCommand("/data/user/0/io.airpilot.android/files/bridge/ngrok", "/data/user/0/io.airpilot.android/files/bridge/ngrok.yml")
        assertFalse("Must never use pkill -f which self-kills enclosing sh -c", cmd.contains("pkill"))
        assertTrue(cmd.contains("/data/local/tmp/airpilot_ngrok.pid"))
        assertTrue(cmd.contains("killall -9 airpilot_ngrok"))
        assertTrue(cmd.contains("/data/local/tmp/airpilot_ngrok.tmp"))
        assertTrue(cmd.contains("mv -f /data/local/tmp/airpilot_ngrok.tmp /data/local/tmp/airpilot_ngrok"))
        assertTrue(cmd.contains("mv -f /data/local/tmp/airpilot_ngrok.yml.tmp /data/local/tmp/airpilot_ngrok.yml"))
        assertFalse("Must never cp directly onto live executable", cmd.contains("cp '/data/user/0/io.airpilot.android/files/bridge/ngrok' /data/local/tmp/airpilot_ngrok "))
    }

    @Test
    fun endpointsApiJson_quotedStdoutUrl_andErrorSummaryExtraction() {
        val endpointsJson = """
            {"endpoints":[{"id":"ep_1","url":"https://viably-postmeiotic-ethyl.ngrok-free.dev"}]}
        """.trimIndent()
        assertEquals(
            "https://viably-postmeiotic-ethyl.ngrok-free.dev",
            NgrokSupervisor.parsePublicUrlFromTunnelsJson(endpointsJson),
        )

        val quotedLog = """t=2026-12-27T22:15:00Z lvl=info msg="started tunnel" url="https://viably-postmeiotic-ethyl.ngrok-free.dev""""
        assertEquals(
            "https://viably-postmeiotic-ethyl.ngrok-free.dev",
            NgrokSupervisor.parsePublicUrlFromLogLine(quotedLog),
        )

        val multiLineErr = listOf(
            "ERROR: failed to start tunnel: The endpoint 'https://viably-postmeiotic-ethyl.ngrok-free.dev' is already online.",
            "ERROR: ERR_NGROK_334",
            "ERROR: https://ngrok.com/docs/errors/err_ngrok_334",
            "",
        )
        val summary = NgrokSupervisor.extractBestErrorSummary(multiLineErr)
        assertTrue("Expected ERR_NGROK_334 in summary, got: $summary", summary.contains("ERR_NGROK_334"))
        assertTrue("Expected failure detail in summary, got: $summary", summary.contains("already online"))
    }

    @Test
    fun noisyApiLogsFiltered_gracefulSigtermFirst_andMobileResilientConfigYaml() {
        val noisyLine = "t=2026-12-29T06:17:50+0000 lvl=info msg=end pg=/api/endpoints id=a433decdc44222a2 status=200 dur=75.729µs"
        assertTrue(NgrokSupervisor.isNoisyLocalApiLogLine(noisyLine))
        assertEquals("", NgrokSupervisor.extractBestErrorSummary(listOf(noisyLine)))

        val mixedWithRealError = listOf(
            "t=2026-12-29T06:17:20+0000 lvl=warn msg=\"failed to reconnect session\" err=\"ERR_NGROK_108: limited to 1 simultaneous session\"",
            noisyLine,
        )
        val extracted = NgrokSupervisor.extractBestErrorSummary(mixedWithRealError)
        assertTrue("Expected ERR_NGROK_108 instead of noisy pg=/api/ line, got: $extracted", extracted.contains("ERR_NGROK_108"))
        assertFalse(extracted.contains("pg=/api/endpoints"))
        assertTrue(NgrokSupervisor.isDisconnectLogLine(mixedWithRealError.first()))

        val killCmd = NgrokSupervisor.buildKillStaleCommand()
        assertTrue("Must send graceful SIGTERM first", killCmd.contains("kill -TERM"))
        assertTrue("Must send graceful killall -TERM first", killCmd.contains("killall -TERM airpilot_ngrok"))
        assertTrue(
            "SIGTERM must appear before SIGKILL fallback",
            killCmd.indexOf("killall -TERM") < killCmd.indexOf("killall -9"),
        )

        val yaml = NgrokSupervisor.buildAndroidConfigYaml(
            authToken = "2abc_token",
            apiPort = 4040,
            systemDnsServers = listOf("41.33.1.1", "127.0.0.1", "2001:4860:4860::8888%wlan0", "bad dns"),
        )
        assertTrue(yaml.contains("connect_timeout: \"20s\""))
        assertTrue(yaml.contains("heartbeat_interval: \"15s\""))
        assertTrue(yaml.contains("heartbeat_tolerance: \"20s\""))
        assertTrue(yaml.contains("crl_noverify: true"))
        assertTrue(yaml.contains("\"41.33.1.1\""))
        assertTrue(yaml.contains("\"2001:4860:4860::8888\""))
        assertFalse(yaml.contains("\"127.0.0.1\""))
        assertFalse(yaml.contains("bad dns"))
        assertTrue("System DNS should appear before fallback 8.8.8.8", yaml.indexOf("\"41.33.1.1\"") < yaml.indexOf("\"8.8.8.8\""))

        val sm = NgrokBackoffStateMachine(clockMs = { 1000L })
        val f1 = sm.onFailure("ERR_NGROK_108", minDelayMs = 5_000L)
        assertEquals(5_000L, f1.nextRetryDelayMs)
        val reset = sm.resetBackoff()
        assertEquals(0, reset.attempt)
    }
}
