// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.mcp

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates external MCP servers configured by the user, caches discovered tools,
 * translates their schemas into Gemini Live tool declarations, and executes calls.
 */
object McpClientManager {
    private val httpClient = McpClient()
    private val toolCache = ConcurrentHashMap<String, McpRemoteTool>()

    suspend fun refreshAllTools(context: Context): List<McpRemoteTool> = withContext(Dispatchers.IO) {
        val store = McpConfigStore(context.applicationContext)
        val enabled = store.listClientServers().filter { it.enabled }
        if (enabled.isEmpty()) {
            toolCache.clear()
            return@withContext emptyList()
        }
        val fetched = enabled.map { server ->
            async {
                val tools = withTimeoutOrNull(3_500L) {
                    httpClient.testAndListTools(server).getOrNull()
                }
                if (tools != null) {
                    store.updateCachedToolCount(server.id, tools.size)
                }
                tools.orEmpty()
            }
        }.awaitAll().flatten()

        toolCache.clear()
        fetched.forEach { toolCache[it.namespacedName] = it }
        fetched
    }

    fun cachedTools(): List<McpRemoteTool> = toolCache.values.toList()

    fun liveToolDeclarations(): List<JSONObject> = cachedTools().map { remote ->
        val params = sanitizeSchemaForGemini(remote.inputSchema)
        val desc = "[${remote.serverName}] ${remote.description.ifBlank { remote.rawName }}".take(220)
        JSONObject()
            .put("name", remote.namespacedName)
            .put("description", desc)
            .put("parameters", params)
    }

    fun smartVisionToolsPromptBlock(): String {
        val tools = cachedTools()
        if (tools.isEmpty()) return ""
        return buildString {
            appendLine()
            appendLine("CONNECTED EXTERNAL MCP TOOLS (call via {\"action\":\"mcp_call\",\"tool\":\"NAME\",\"arguments\":{...}}):")
            tools.forEach { t ->
                val required = t.inputSchema.optJSONArray("required")?.let { arr ->
                    (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                }.orEmpty()
                val reqLabel = if (required.isEmpty()) "" else " required=${required.joinToString(",")}"
                appendLine("- ${t.namespacedName}: [${t.serverName}] ${t.description.ifBlank { t.rawName }}$reqLabel")
            }
        }
    }

    suspend fun executeNamespacedTool(
        context: Context,
        namespacedName: String,
        args: JSONObject,
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val tool = toolCache[namespacedName]
            ?: return@withContext false to "Unknown MCP tool '$namespacedName'"
        val server = McpConfigStore(context.applicationContext).listClientServers()
            .firstOrNull { it.id == tool.serverId && it.enabled }
            ?: return@withContext false to "MCP server '${tool.serverName}' is disabled or removed"
        httpClient.callTool(server, tool.rawName, args)
            .fold(
                onSuccess = { out -> true to out.take(1_500) },
                onFailure = { err -> false to (err.message ?: "MCP call failed") },
            )
    }

    private fun sanitizeSchemaForGemini(schema: JSONObject): JSONObject {
        val out = JSONObject().put("type", "OBJECT")
        val propsIn = schema.optJSONObject("properties")
        if (propsIn != null && propsIn.length() > 0) {
            val propsOut = JSONObject()
            val keys = propsIn.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val p = propsIn.optJSONObject(k) ?: continue
                val t = p.optString("type", "string").lowercase()
                val geminiType = when (t) {
                    "integer" -> "integer"
                    "number" -> "number"
                    "boolean" -> "boolean"
                    "array" -> "array"
                    "object" -> "object"
                    else -> "string"
                }
                propsOut.put(
                    k,
                    JSONObject()
                        .put("type", geminiType)
                        .put("description", p.optString("description", k)),
                )
            }
            out.put("properties", propsOut)
        }
        val req = schema.optJSONArray("required")
        if (req != null && req.length() > 0) {
            out.put("required", JSONArray(req.toString()))
        }
        return out
    }
}
