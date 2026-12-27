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
}
