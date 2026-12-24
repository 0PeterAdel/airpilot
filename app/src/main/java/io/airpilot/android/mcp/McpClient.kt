// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.mcp

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class McpRemoteTool(
    val serverId: String,
    val serverName: String,
    val namespacedName: String,
    val rawName: String,
    val description: String,
    val inputSchema: JSONObject,
)

/**
 * OkHttp-based Streamable HTTP client for external MCP servers (Home Assistant,
 * Google Calendar, Notion, GitHub, n8n, custom endpoints).
 */
class McpClient(
    private val client: OkHttpClient = defaultHttpClient(),
) {
    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val NEXT_ID = AtomicInteger(1)

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        fun sanitizeSlug(raw: String): String =
            raw.lowercase()
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .ifEmpty { "srv" }
                .take(20)

        fun namespacedToolName(serverName: String, rawToolName: String): String {
            val srv = sanitizeSlug(serverName)
            val tool = sanitizeSlug(rawToolName)
            return "mcp__${srv}__${tool}".take(64)
        }
    }

    fun testAndListTools(server: McpClientServerConfig): Result<List<McpRemoteTool>> = runCatching {
        // Initialize session handshake (tolerates stateless servers that skip session IDs)
        val initParams = JSONObject()
            .put("protocolVersion", McpConstants.PROTOCOL_VERSION)
            .put("capabilities", JSONObject())
            .put(
                "clientInfo",
                JSONObject()
                    .put("name", McpConstants.SERVER_NAME)
                    .put("version", McpConstants.SERVER_VERSION),
            )
        val (_, sessionId) = sendRpc(server, "initialize", initParams, sessionId = null)

        val (listRes, _) = sendRpc(server, "tools/list", JSONObject(), sessionId = sessionId)
        val toolsArr = listRes.optJSONObject("result")?.optJSONArray("tools") ?: JSONArray()
        buildList {
            for (i in 0 until toolsArr.length()) {
                val item = toolsArr.optJSONObject(i) ?: continue
                val rawName = item.optString("name", "").trim()
                if (rawName.isEmpty()) continue
                add(
                    McpRemoteTool(
                        serverId = server.id,
                        serverName = server.name,
                        namespacedName = namespacedToolName(server.name, rawName),
                        rawName = rawName,
                        description = item.optString("description", "").trim(),
                        inputSchema = item.optJSONObject("inputSchema") ?: JSONObject().put("type", "object"),
                    ),
                )
            }
        }
    }

    fun callTool(
        server: McpClientServerConfig,
        rawToolName: String,
        arguments: JSONObject,
    ): Result<String> = runCatching {
        val params = JSONObject()
            .put("name", rawToolName)
            .put("arguments", arguments)
        val (resObj, _) = sendRpc(server, "tools/call", params, sessionId = null)
        resObj.optJSONObject("error")?.let { err ->
            error(err.optString("message", "MCP tool error"))
        }
        val result = resObj.optJSONObject("result") ?: JSONObject()
        val isError = result.optBoolean("isError", false)
        val contentArr = result.optJSONArray("content") ?: JSONArray()
        val text = buildString {
            for (i in 0 until contentArr.length()) {
                val block = contentArr.optJSONObject(i) ?: continue
                if (block.optString("type") == "text") {
                    if (isNotEmpty()) append('\n')
                    append(block.optString("text", ""))
                }
            }
        }.ifBlank { result.toString() }
        if (isError) error(text) else text
    }

    private fun sendRpc(
        server: McpClientServerConfig,
        method: String,
        params: JSONObject,
        sessionId: String?,
    ): Pair<JSONObject, String?> {
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", NEXT_ID.getAndIncrement())
            .put("method", method)
            .put("params", params)
            .toString()
        val reqBuilder = Request.Builder()
            .url(server.url.trim())
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA))
        if (server.bearerToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${server.bearerToken.trim()}")
        }
        if (!sessionId.isNullOrBlank()) {
            reqBuilder.header("Mcp-Session-Id", sessionId)
        }
        client.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("HTTP ${resp.code}: ${body.take(180).ifBlank { resp.message }}")
            }
            val newSessionId = resp.header("Mcp-Session-Id") ?: sessionId
            val json = McpJsonRpc.extractSseOrJson(body, resp.header("Content-Type"))
            return json to newSessionId
        }
    }
}
