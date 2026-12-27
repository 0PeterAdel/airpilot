// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.bridge.LocalMcpHttpServer
import io.airpilot.android.bridge.NgrokState
import io.airpilot.android.bridge.NgrokStatus
import io.airpilot.android.bridge.PluginRegistry
import io.airpilot.android.bridge.RawCommandOutput
import io.airpilot.android.bridge.RootBridgeConfigStore
import io.airpilot.android.bridge.RootBroker
import io.airpilot.android.bridge.RootBrokerMode
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class LocalMcpHttpServerTest {

    private val client = OkHttpClient()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    @Test
    fun refusesNonLoopbackBindHost() {
        val broker = RootBroker(isRootEnabled = { false })
        val server = LocalMcpHttpServer(
            bindHost = "0.0.0.0",
            requestedPort = 0,
            tokenProvider = { RootBridgeConfigStore.generateBearerToken() },
            rootBroker = broker,
            isRootEnabled = { false },
        )
        assertThrows(IllegalArgumentException::class.java) {
            server.start()
        }
    }

    @Test
    fun authRejectsMissingInvalidWrongSchemeAndQueryParamTokens() {
        val token = RootBridgeConfigStore.generateBearerToken()
        val rootEnabled = AtomicBoolean(true)
        val broker = RootBroker(
            isRootEnabled = { rootEnabled.get() },
            runner = { cmd, _, _, _ ->
                if (cmd == "id") {
                    RawCommandOutput(0, "uid=0(root)".toByteArray(), ByteArray(0), false, 3L)
                } else {
                    RawCommandOutput(0, "ok".toByteArray(), ByteArray(0), false, 3L)
                }
            },
        )
        val server = LocalMcpHttpServer(
            bindHost = "127.0.0.1",
            requestedPort = 0,
            tokenProvider = { token },
            rootBroker = broker,
            isRootEnabled = { rootEnabled.get() },
            ngrokStatusProvider = {
                NgrokStatus(state = NgrokState.ONLINE, publicUrl = "https://airpilot-demo.ngrok-free.app")
            },
        )
        server.start()
        try {
            val base = "http://127.0.0.1:${server.boundPort}"

            // 1. Missing Authorization header -> 401
            client.newCall(Request.Builder().url("$base/health").get().build()).execute().use { resp ->
                assertEquals(401, resp.code)
            }

            // 2. Invalid Bearer token -> 401
            client.newCall(
                Request.Builder()
                    .url("$base/health")
                    .header("Authorization", "Bearer wrong-token")
                    .get()
                    .build(),
            ).execute().use { resp ->
                assertEquals(401, resp.code)
            }

            // 3. Non-Bearer scheme -> 401
            client.newCall(
                Request.Builder()
                    .url("$base/health")
                    .header("Authorization", "Basic $token")
                    .get()
                    .build(),
            ).execute().use { resp ->
                assertEquals(401, resp.code)
            }

            // 4. Token in query string -> 401 (even if valid header is also sent!)
            client.newCall(
                Request.Builder()
                    .url("$base/health?token=$token")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build(),
            ).execute().use { resp ->
                assertEquals(401, resp.code)
            }

            // 5. Valid Bearer header only -> 200 OK
            client.newCall(
                Request.Builder()
                    .url("$base/health")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                val body = JSONObject(resp.body!!.string())
                assertEquals("ok", body.getString("status"))
                assertTrue(body.getBoolean("root_enabled"))
                assertTrue(body.getBoolean("root_available"))
                assertEquals("https://airpilot-demo.ngrok-free.app", body.getString("public_url"))
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun disablingRootToggleImmediatelyReturns403AndMcpToolsWorkWhenEnabled() {
        val token = RootBridgeConfigStore.generateBearerToken()
        val rootEnabled = AtomicBoolean(false)
        val fakePng = ByteArray(1024) { (it % 251).toByte() }
        val broker = RootBroker(
            isRootEnabled = { rootEnabled.get() },
            runner = { cmd, _, _, _ ->
                when {
                    cmd == "id" -> RawCommandOutput(0, "uid=0(root)".toByteArray(), ByteArray(0), false, 2L)
                    cmd == "screencap -p" -> RawCommandOutput(0, fakePng, ByteArray(0), false, 5L)
                    else -> RawCommandOutput(0, "stdout:$cmd".toByteArray(), ByteArray(0), false, 4L)
                }
            },
        )
        val server = LocalMcpHttpServer(
            bindHost = "127.0.0.1",
            requestedPort = 0,
            tokenProvider = { token },
            rootBroker = broker,
            isRootEnabled = { rootEnabled.get() },
        )
        server.start()
        try {
            val base = "http://127.0.0.1:${server.boundPort}"

            // Root OFF -> REST /tools/call returns 403
            val restShellReq = JSONObject()
                .put("name", "device.shell_su")
                .put("arguments", JSONObject().put("cmd", "uname -a"))
            client.newCall(
                Request.Builder()
                    .url("$base/tools/call")
                    .header("Authorization", "Bearer $token")
                    .post(restShellReq.toString().toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(403, resp.code)
            }

            // Root OFF -> MCP JSON-RPC /mcp also returns 403
            val mcpShellReq = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 7)
                .put("method", "tools/call")
                .put(
                    "params",
                    JSONObject()
                        .put("name", "device.shell_su")
                        .put("arguments", JSONObject().put("cmd", "uname -a")),
                )
            client.newCall(
                Request.Builder()
                    .url("$base/mcp")
                    .header("Authorization", "Bearer $token")
                    .post(mcpShellReq.toString().toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(403, resp.code)
            }

            // Toggle Root ON -> MCP tools/list & tools/call succeed
            rootEnabled.set(true)

            val listReq = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", "tools/list")
            client.newCall(
                Request.Builder()
                    .url("$base/mcp")
                    .header("Authorization", "Bearer $token")
                    .post(listReq.toString().toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                val tools = JSONObject(resp.body!!.string()).getJSONObject("result").getJSONArray("tools")
                assertEquals(8, tools.length())
            }

            // Screen capture + SHA-256 verification
            val capReq = JSONObject()
                .put("name", "device.screen_capture")
                .put("arguments", JSONObject())
            client.newCall(
                Request.Builder()
                    .url("$base/tools/call")
                    .header("Authorization", "Bearer $token")
                    .post(capReq.toString().toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                val body = JSONObject(resp.body!!.string())
                assertEquals(RootBroker.sha256Hex(fakePng), body.getString("sha256"))
                assertEquals(fakePng.size, body.getInt("size_bytes"))
            }

            // Screen stream lifecycle: start -> frame -> stop
            val startStream = JSONObject()
                .put("name", "device.screen_stream")
                .put("arguments", JSONObject().put("action", "start").put("ttl_sec", 30).put("fps", 2))
            val sessionId = client.newCall(
                Request.Builder()
                    .url("$base/tools/call")
                    .header("Authorization", "Bearer $token")
                    .post(startStream.toString().toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                JSONObject(resp.body!!.string()).getString("session_id")
            }

            val frameReq = JSONObject()
                .put("name", "device.screen_stream")
                .put("arguments", JSONObject().put("action", "frame").put("session_id", sessionId))
            client.newCall(
                Request.Builder()
                    .url("$base/tools/call")
                    .header("Authorization", "Bearer $token")
                    .post(frameReq.toString().toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                val body = JSONObject(resp.body!!.string())
                assertEquals(1L, body.getLong("frame_seq"))
                assertEquals(RootBroker.sha256Hex(fakePng), body.getString("sha256"))
            }

            val stopReq = JSONObject()
                .put("name", "device.screen_stream")
                .put("arguments", JSONObject().put("action", "stop").put("session_id", sessionId))
            client.newCall(
                Request.Builder()
                    .url("$base/tools/call")
                    .header("Authorization", "Bearer $token")
                    .post(stopReq.toString().toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("stopped", JSONObject(resp.body!!.string()).getString("status"))
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun pluginManifestAsset_parsesCleanly() {
        val assetFile = File("src/main/assets/plugins/root_mcp_bridge.json")
        assertTrue("Expected root_mcp_bridge.json asset", assetFile.exists())
        val desc = PluginRegistry.parseManifest(assetFile.readText(Charsets.UTF_8))
        assertEquals("airpilot-root-mcp-bridge", desc.name)
        assertEquals("1.6.0-beta.2", desc.version)
        assertFalse(desc.enabledByDefault)
        assertEquals(RootBrokerMode.SU_C, desc.rootBrokerMode)
        assertEquals("127.0.0.1", desc.bindHost)
        assertEquals(8765, desc.bindPort)
        assertEquals(4040, desc.ngrokPort)
        assertTrue(desc.tools.contains("device.shell_su"))
        assertTrue(desc.tools.contains("device.screen_stream"))
    }
}
