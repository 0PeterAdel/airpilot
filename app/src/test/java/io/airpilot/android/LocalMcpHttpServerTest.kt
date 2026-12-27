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
        assertEquals("1.6.0-beta.6", desc.version)
        assertFalse(desc.enabledByDefault)
        assertEquals(RootBrokerMode.SU_C, desc.rootBrokerMode)
        assertEquals("127.0.0.1", desc.bindHost)
        assertEquals(8765, desc.bindPort)
        assertEquals(4040, desc.ngrokPort)
        assertTrue(desc.tools.contains("device.shell_su"))
        assertTrue(desc.tools.contains("device.screen_stream"))
    }

    @Test
    fun oauth21DiscoveryDcrPkceDoublePostAndTokenRotationWorkEndToEnd() {
        val currentMasterToken = java.util.concurrent.atomic.AtomicReference(RootBridgeConfigStore.generateBearerToken())
        val broker = RootBroker(
            isRootEnabled = { true },
            runner = { _, _, _, _ ->
                RawCommandOutput(0, "uid=0(root)".toByteArray(), ByteArray(0), false, 2L)
            },
        )
        val server = LocalMcpHttpServer(
            bindHost = "127.0.0.1",
            requestedPort = 0,
            tokenProvider = { currentMasterToken.get() },
            rootBroker = broker,
            isRootEnabled = { true },
        )
        val noRedirectClient = client.newBuilder().followRedirects(false).build()
        server.start()
        try {
            val base = "http://127.0.0.1:${server.boundPort}"
            val forwardedHost = "demo-airpilot.ngrok-free.app"

            // 1. Unauthenticated POST /mcp returns 401 with RFC 9728 WWW-Authenticate resource_metadata
            noRedirectClient.newCall(
                Request.Builder()
                    .url("$base/mcp")
                    .header("Host", forwardedHost)
                    .header("X-Forwarded-Proto", "https")
                    .post("""{"jsonrpc":"2.0","id":1,"method":"initialize"}""".toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(401, resp.code)
                val wwwAuth = resp.header("WWW-Authenticate").orEmpty()
                assertTrue(wwwAuth.contains("resource_metadata=\"https://$forwardedHost/.well-known/oauth-protected-resource\""))
            }

            // 2. Protected resource metadata (RFC 9728) works unauthenticated
            noRedirectClient.newCall(
                Request.Builder()
                    .url("$base/.well-known/oauth-protected-resource")
                    .header("Host", forwardedHost)
                    .header("X-Forwarded-Proto", "https")
                    .get()
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                val prm = JSONObject(resp.body!!.string())
                assertEquals("https://$forwardedHost/mcp", prm.getString("resource"))
                assertEquals("https://$forwardedHost", prm.getJSONArray("authorization_servers").getString(0))
            }

            // 3. Authorization server metadata (RFC 8414) advertises PKCE S256 & DCR
            noRedirectClient.newCall(
                Request.Builder()
                    .url("$base/.well-known/oauth-authorization-server")
                    .header("Host", forwardedHost)
                    .header("X-Forwarded-Proto", "https")
                    .get()
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                val asm = JSONObject(resp.body!!.string())
                assertEquals("https://$forwardedHost", asm.getString("issuer"))
                assertEquals("https://$forwardedHost/oauth/authorize", asm.getString("authorization_endpoint"))
                assertEquals("https://$forwardedHost/oauth/token", asm.getString("token_endpoint"))
                assertEquals("https://$forwardedHost/oauth/register", asm.getString("registration_endpoint"))
                assertEquals("S256", asm.getJSONArray("code_challenge_methods_supported").getString(0))
            }

            // 4. Dynamic Client Registration (RFC 7591)
            val callbackUri = "https://chatgpt.com/connector/oauth/cb123"
            val regBody = JSONObject()
                .put("client_name", "ChatGPT")
                .put("redirect_uris", org.json.JSONArray().put(callbackUri))
            val clientId = noRedirectClient.newCall(
                Request.Builder()
                    .url("$base/oauth/register")
                    .post(regBody.toString().toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(201, resp.code)
                JSONObject(resp.body!!.string()).getString("client_id")
            }

            // 5. Authorize GET renders HTML consent form, POST with wrong token returns 401
            val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
            val challenge = io.airpilot.android.bridge.McpOAuth2Manager.computePkceS256(verifier)
            val formType = "application/x-www-form-urlencoded".toMediaType()

            noRedirectClient.newCall(
                Request.Builder()
                    .url("$base/oauth/authorize?client_id=$clientId&redirect_uri=${java.net.URLEncoder.encode(callbackUri, "UTF-8")}&code_challenge=$challenge&code_challenge_method=S256&state=xyz")
                    .get()
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                assertTrue(resp.body!!.string().contains("AirPilot Bearer Token"))
            }

            val badAuthForm = "client_id=$clientId&redirect_uri=${java.net.URLEncoder.encode(callbackUri, "UTF-8")}&state=xyz&code_challenge=$challenge&code_challenge_method=S256&bearer_token=wrong"
            noRedirectClient.newCall(
                Request.Builder()
                    .url("$base/oauth/authorize")
                    .post(badAuthForm.toRequestBody(formType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(401, resp.code)
            }

            // 6. Authorize POST with valid AirPilot Bearer Token redirects 302 with code & state
            val goodAuthForm = "client_id=$clientId&redirect_uri=${java.net.URLEncoder.encode(callbackUri, "UTF-8")}&state=xyz&code_challenge=$challenge&code_challenge_method=S256&bearer_token=${currentMasterToken.get()}"
            val redirectLocation = noRedirectClient.newCall(
                Request.Builder()
                    .url("$base/oauth/authorize")
                    .post(goodAuthForm.toRequestBody(formType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(302, resp.code)
                resp.header("Location")!!
            }
            assertTrue(redirectLocation.startsWith("$callbackUri?"))
            val queryParams = io.airpilot.android.bridge.McpOAuth2Manager.parseFormUrlEncoded(redirectLocation.substringAfter('?'))
            assertEquals("xyz", queryParams["state"])
            val code = queryParams["code"]!!

            // 7. Token exchange + ChatGPT Double-POST deduplication
            val tokenForm = "grant_type=authorization_code&code=$code&code_verifier=$verifier&redirect_uri=${java.net.URLEncoder.encode(callbackUri, "UTF-8")}"
            val accessToken1 = noRedirectClient.newCall(
                Request.Builder()
                    .url("$base/oauth/token")
                    .post(tokenForm.toRequestBody(formType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                JSONObject(resp.body!!.string()).getString("access_token")
            }
            val accessToken2 = noRedirectClient.newCall(
                Request.Builder()
                    .url("$base/oauth/token")
                    .post(tokenForm.toRequestBody(formType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                JSONObject(resp.body!!.string()).getString("access_token")
            }
            assertEquals(accessToken1, accessToken2)

            // 8. Issued OAuth access_token works on POST /mcp (initialize & notifications/initialized)
            noRedirectClient.newCall(
                Request.Builder()
                    .url("$base/mcp")
                    .header("Authorization", "Bearer $accessToken1")
                    .post("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}""".toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                val initRes = JSONObject(resp.body!!.string()).getJSONObject("result")
                assertEquals("2025-03-26", initRes.getString("protocolVersion"))
            }

            noRedirectClient.newCall(
                Request.Builder()
                    .url("$base/mcp")
                    .header("Authorization", "Bearer $accessToken1")
                    .post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""".toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(202, resp.code)
            }

            // 9. Rotating master Bearer Token immediately revokes OAuth access_token
            currentMasterToken.set(RootBridgeConfigStore.generateBearerToken())
            noRedirectClient.newCall(
                Request.Builder()
                    .url("$base/mcp")
                    .header("Authorization", "Bearer $accessToken1")
                    .post("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""".toRequestBody(jsonType))
                    .build(),
            ).execute().use { resp ->
                assertEquals(401, resp.code)
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun chunkedTransferEncodingRequestDecodesProperly() {
        val token = RootBridgeConfigStore.generateBearerToken()
        val broker = RootBroker(isRootEnabled = { true })
        val server = LocalMcpHttpServer(
            bindHost = "127.0.0.1",
            requestedPort = 0,
            tokenProvider = { token },
            rootBroker = broker,
            isRootEnabled = { true },
        )
        server.start()
        try {
            val payload = """{"jsonrpc":"2.0","id":42,"method":"ping"}"""
            val chunk1 = payload.substring(0, 15)
            val chunk2 = payload.substring(15)
            val rawReq = buildString {
                append("POST /mcp HTTP/1.1\r\n")
                append("Host: 127.0.0.1:${server.boundPort}\r\n")
                append("Authorization: Bearer $token\r\n")
                append("Content-Type: application/json\r\n")
                append("Transfer-Encoding: chunked\r\n\r\n")
                append(Integer.toHexString(chunk1.toByteArray().size)).append("\r\n").append(chunk1).append("\r\n")
                append(Integer.toHexString(chunk2.toByteArray().size)).append("\r\n").append(chunk2).append("\r\n")
                append("0\r\n\r\n")
            }
            java.net.Socket("127.0.0.1", server.boundPort).use { sock ->
                sock.soTimeout = 5_000
                sock.getOutputStream().write(rawReq.toByteArray(Charsets.UTF_8))
                sock.getOutputStream().flush()
                val rawResp = sock.getInputStream().bufferedReader(Charsets.UTF_8).readText()
                assertTrue("Expected 200 OK for chunked request, got: $rawResp", rawResp.startsWith("HTTP/1.1 200 OK"))
                assertTrue(rawResp.contains("\"id\":42"))
            }
        } finally {
            server.stop()
        }
    }
}
