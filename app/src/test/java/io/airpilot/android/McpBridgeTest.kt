// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.agent.ActionParser
import io.airpilot.android.agent.AgentAction
import io.airpilot.android.mcp.McpClient
import io.airpilot.android.mcp.McpClientServerConfig
import io.airpilot.android.mcp.McpConfigStore
import io.airpilot.android.mcp.McpConstants
import io.airpilot.android.mcp.McpHttpServer
import io.airpilot.android.mcp.McpServerDispatcher
import io.airpilot.android.mcp.McpToolResult
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpBridgeTest {

    @Test
    fun dispatcherHandlesInitializePingListAndCall() = runTest {
        val dispatcher = McpServerDispatcher { toolName, args ->
            when (toolName) {
                "open_app" -> McpToolResult(true, "Opened ${args.optString("query")}")
                else -> McpToolResult(false, "Unhandled $toolName")
            }
        }

        val initRes = dispatcher.handle(
            JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize"),
        )!!
        assertEquals(McpConstants.PROTOCOL_VERSION, initRes.getJSONObject("result").getString("protocolVersion"))

        val pingRes = dispatcher.handle(
            JSONObject().put("jsonrpc", "2.0").put("id", 2).put("method", "ping"),
        )!!
        assertTrue(pingRes.has("result"))

        val listRes = dispatcher.handle(
            JSONObject().put("jsonrpc", "2.0").put("id", 3).put("method", "tools/list"),
        )!!
        val tools = listRes.getJSONObject("result").getJSONArray("tools")
        assertEquals(McpServerDispatcher.SERVER_TOOL_NAMES.size, tools.length())

        val callRes = dispatcher.handle(
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 4)
                .put("method", "tools/call")
                .put(
                    "params",
                    JSONObject()
                        .put("name", "open_app")
                        .put("arguments", JSONObject().put("query", "WhatsApp")),
                ),
        )!!
        assertFalse(callRes.getJSONObject("result").getBoolean("isError"))
        val text = callRes.getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text")
        assertEquals("Opened WhatsApp", text)

        val unknownRes = dispatcher.handle(
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 5)
                .put("method", "tools/call")
                .put("params", JSONObject().put("name", "nonexistent_tool")),
        )!!
        assertEquals(-32602, unknownRes.getJSONObject("error").getInt("code"))
    }

    @Test
    fun httpServerEnforcesBearerTokenAndServesHealthAndRpc() {
        val token = "secret-test-token-123456"
        val dispatcher = McpServerDispatcher { toolName, _ ->
            McpToolResult(true, "ok:$toolName")
        }
        val server = McpHttpServer(port = 0, tokenProvider = { token }, dispatcher = dispatcher)
        server.start()
        try {
            val base = "http://127.0.0.1:${server.actualPort}"
            val http = OkHttpClient()
            val media = "application/json; charset=utf-8".toMediaType()

            // /health is open
            http.newCall(Request.Builder().url("$base/health").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertTrue(resp.body!!.string().contains("airpilot-android"))
            }

            val rpcBody = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", "tools/list")
                .toString()

            // Missing token -> 401
            http.newCall(
                Request.Builder().url("$base/mcp").post(rpcBody.toRequestBody(media)).build(),
            ).execute().use { resp ->
                assertEquals(401, resp.code)
            }

            // Wrong token -> 401
            http.newCall(
                Request.Builder()
                    .url("$base/mcp")
                    .header("Authorization", "Bearer wrong")
                    .post(rpcBody.toRequestBody(media))
                    .build(),
            ).execute().use { resp ->
                assertEquals(401, resp.code)
            }

            // Valid token -> 200
            http.newCall(
                Request.Builder()
                    .url("$base/mcp")
                    .header("Authorization", "Bearer $token")
                    .post(rpcBody.toRequestBody(media))
                    .build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                assertTrue(resp.body!!.string().contains("get_screen"))
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun clientParsesBothJsonAndSseResponses() {
        val mock = MockWebServer()
        mock.start()
        try {
            val url = mock.url("/mcp").toString()
            val cfg = McpClientServerConfig(name = "Home Assistant", url = url, bearerToken = "tok123")
            val mcp = McpClient()

            // 1) initialize (plain JSON)
            mock.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setHeader("Mcp-Session-Id", "sess-1")
                    .setBody("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-26"}}"""),
            )
            // 2) tools/list (SSE text/event-stream)
            val sseList = """
                event: message
                data: {"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"turn_off_light","description":"Turn off a room light","inputSchema":{"type":"object","properties":{"room":{"type":"string","description":"Room name"}},"required":["room"]}}]}}

            """.trimIndent()
            mock.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(sseList),
            )
            val tools = mcp.testAndListTools(cfg).getOrThrow()
            assertEquals(1, tools.size)
            assertEquals("mcp__home_assistant__turn_off_light", tools[0].namespacedName)

            // 3) tools/call (plain JSON)
            mock.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"Bedroom light turned off"}],"isError":false}}"""),
            )
            val callOut = mcp.callTool(cfg, "turn_off_light", JSONObject().put("room", "bedroom")).getOrThrow()
            assertEquals("Bedroom light turned off", callOut)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun actionParserAndConfigSnippetWorkCorrectly() {
        val liveCall = ActionParser.parseToolCall(
            "mcp__home__turn_off_light",
            JSONObject().put("room", "bedroom"),
        )
        assertTrue(liveCall is AgentAction.McpToolCall)
        assertEquals("mcp__home__turn_off_light", (liveCall as AgentAction.McpToolCall).toolName)
        assertEquals("bedroom", liveCall.arguments.getString("room"))

        val visionPlan = ActionParser.parsePlanJson(
            """{"thought":"Turn off light","actions":[{"action":"mcp_call","tool":"mcp__home__turn_off_light","arguments":{"room":"bedroom"}}]}""",
        )
        assertEquals(1, visionPlan.actions.size)
        val act = visionPlan.actions[0] as AgentAction.McpToolCall
        assertEquals("mcp__home__turn_off_light", act.toolName)

        val snippet = McpConfigStore.buildClientConfigSnippet("100.64.0.10", 8765, "abc123")
        val parsed = JSONObject(snippet)
        assertEquals(
            "http://100.64.0.10:8765/mcp",
            parsed.getJSONObject("mcpServers").getJSONObject("airpilot").getString("url"),
        )
    }
}
