// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.mcp

import org.json.JSONArray
import org.json.JSONObject

/**
 * Shared MCP Streamable HTTP / JSON-RPC 2.0 protocol helpers and server dispatcher.
 * Pure Kotlin (uses `org.json`) so it is 100% unit-testable on the JVM.
 */
object McpConstants {
    const val PROTOCOL_VERSION = "2025-03-26"
    const val SERVER_NAME = "airpilot-android"
    const val SERVER_VERSION = "1.5.0"
    const val DEFAULT_PORT = 8765
    const val MCP_PATH = "/mcp"
    const val HEALTH_PATH = "/health"
}

data class McpAuditEntry(
    val timestampMs: Long,
    val toolName: String,
    val ok: Boolean,
    val detail: String,
)

data class McpToolResult(
    val ok: Boolean,
    val text: String,
    val imageBase64: String? = null,
    val imageMime: String = "image/jpeg",
)

object McpJsonRpc {
    fun result(id: Any?, payload: JSONObject): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id ?: JSONObject.NULL)
        .put("result", payload)

    fun error(id: Any?, code: Int, message: String): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id ?: JSONObject.NULL)
        .put(
            "error",
            JSONObject()
                .put("code", code)
                .put("message", message),
        )

    /**
     * Extracts the JSON-RPC object from either a plain `application/json` body
     * or a `text/event-stream` SSE response (`data: {...}`).
     */
    fun extractSseOrJson(body: String, contentType: String?): JSONObject {
        val trimmed = body.trim()
        val isSse = contentType?.contains("event-stream", ignoreCase = true) == true ||
            trimmed.startsWith("event:") ||
            trimmed.startsWith("data:")
        if (!isSse) {
            return JSONObject(trimmed)
        }
        val dataLines = mutableListOf<String>()
        trimmed.lineSequence().forEach { line ->
            if (line.startsWith("data:")) {
                val payload = line.removePrefix("data:").trim()
                if (payload.isNotEmpty() && payload != "[DONE]") {
                    dataLines += payload
                }
            }
        }
        val candidate = dataLines.lastOrNull { it.startsWith("{") }
            ?: throw IllegalArgumentException("SSE response did not contain a JSON-RPC payload")
        return JSONObject(candidate)
    }
}

class McpServerDispatcher(
    private val executor: suspend (toolName: String, args: JSONObject) -> McpToolResult,
) {
    companion object {
        val SERVER_TOOL_NAMES = listOf(
            "get_screen",
            "tap",
            "find_and_tap",
            "type_text",
            "scroll",
            "open_app",
            "open_settings",
            "list_notifications",
            "run_routine",
        )

        fun serverToolsJson(): JSONArray = JSONArray().apply {
            put(
                toolDef(
                    "get_screen",
                    "Capture the current Android screen (active package, UI element table with 0..1000 coordinates, and optional JPEG screenshot).",
                    mapOf("include_image" to prop("boolean", "Attach JPEG screenshot base64 (default true)")),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "tap",
                    "Tap a coordinate on a normalized 0..1000 screen grid.",
                    mapOf(
                        "x" to prop("number", "0..1000 X coordinate"),
                        "y" to prop("number", "0..1000 Y coordinate"),
                        "long_press" to prop("boolean", "Optional long press"),
                    ),
                    listOf("x", "y"),
                ),
            )
            put(
                toolDef(
                    "find_and_tap",
                    "Find a visible Android UI control by label/text (English or Arabic) and tap its center.",
                    mapOf(
                        "label" to prop("string", "Visible button or control text"),
                        "long_press" to prop("boolean", "Optional long press"),
                    ),
                    listOf("label"),
                ),
            )
            put(
                toolDef(
                    "type_text",
                    "Type text into the currently focused editable field (blocked on password/banking fields).",
                    mapOf(
                        "text" to prop("string", "Text to insert"),
                        "press_enter" to prop("boolean", "Submit/Enter after typing"),
                    ),
                    listOf("text"),
                ),
            )
            put(
                toolDef(
                    "scroll",
                    "Scroll the screen in a direction (down, up, left, right).",
                    mapOf(
                        "direction" to prop("string", "down, up, left, or right"),
                        "count" to prop("integer", "Number of scrolls 1..10 (default 1)"),
                    ),
                    listOf("direction"),
                ),
            )
            put(
                toolDef(
                    "open_app",
                    "Launch an installed Android app directly by English or Arabic name.",
                    mapOf("query" to prop("string", "App name (e.g. WhatsApp, Settings, واتساب)")),
                    listOf("query"),
                ),
            )
            put(
                toolDef(
                    "open_settings",
                    "Open a specific Android Settings page (wifi, bluetooth, battery, display, sound, alarms, apps, notifications).",
                    mapOf("section" to prop("string", "Settings section name")),
                    listOf("section"),
                ),
            )
            put(
                toolDef(
                    "list_notifications",
                    "Read active notifications from RAM (banking and OTP codes are filtered automatically).",
                    mapOf("app_filter" to prop("string", "Optional app or sender filter")),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "run_routine",
                    "Execute a saved offline AirPilot routine locally with zero AI tokens.",
                    mapOf("query" to prop("string", "Routine name or ID")),
                    listOf("query"),
                ),
            )
        }

        private fun prop(type: String, desc: String): JSONObject = JSONObject()
            .put("type", type)
            .put("description", desc)

        private fun toolDef(
            name: String,
            description: String,
            properties: Map<String, JSONObject>,
            required: List<String>,
        ): JSONObject {
            val propsObj = JSONObject()
            properties.forEach { (k, v) -> propsObj.put(k, v) }
            val schema = JSONObject()
                .put("type", "object")
                .put("properties", propsObj)
            if (required.isNotEmpty()) {
                schema.put("required", JSONArray(required))
            }
            return JSONObject()
                .put("name", name)
                .put("description", description)
                .put("inputSchema", schema)
        }
    }

    suspend fun handle(request: JSONObject): JSONObject? {
        val id = if (request.has("id")) request.opt("id") else null
        val method = request.optString("method", "").trim()
        val params = request.optJSONObject("params") ?: JSONObject()

        return when (method) {
            "initialize" -> {
                val payload = JSONObject()
                    .put("protocolVersion", McpConstants.PROTOCOL_VERSION)
                    .put("capabilities", JSONObject().put("tools", JSONObject()))
                    .put(
                        "serverInfo",
                        JSONObject()
                            .put("name", McpConstants.SERVER_NAME)
                            .put("version", McpConstants.SERVER_VERSION),
                    )
                McpJsonRpc.result(id, payload)
            }
            "notifications/initialized", "notifications/cancelled" -> null
            "ping" -> McpJsonRpc.result(id, JSONObject())
            "tools/list" -> McpJsonRpc.result(id, JSONObject().put("tools", serverToolsJson()))
            "tools/call" -> {
                val name = params.optString("name", "").trim()
                val args = params.optJSONObject("arguments") ?: JSONObject()
                if (name !in SERVER_TOOL_NAMES) {
                    return McpJsonRpc.error(id, -32602, "Unknown tool: $name")
                }
                val res = runCatching { executor(name, args) }
                    .getOrElse { err -> McpToolResult(false, err.message ?: err.javaClass.simpleName) }
                val content = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", res.text))
                if (!res.imageBase64.isNullOrBlank()) {
                    content.put(
                        JSONObject()
                            .put("type", "image")
                            .put("data", res.imageBase64)
                            .put("mimeType", res.imageMime),
                    )
                }
                McpJsonRpc.result(
                    id,
                    JSONObject()
                        .put("content", content)
                        .put("isError", !res.ok),
                )
            }
            else -> {
                if (id == null) null else McpJsonRpc.error(id, -32601, "Method not found: $method")
            }
        }
    }
}
