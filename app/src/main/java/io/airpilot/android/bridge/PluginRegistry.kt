// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.bridge

import android.content.Context
import org.json.JSONObject

data class AirPilotPluginDescriptor(
    val name: String,
    val displayName: String,
    val version: String,
    val enabledByDefault: Boolean,
    val rootBrokerMode: RootBrokerMode,
    val bindHost: String,
    val bindPort: Int,
    val ngrokPort: Int,
    val maxPayloadBytes: Int,
    val auditLogPath: String,
    val tools: List<String>,
)

/**
 * Discovers and parses bundled AirPilot plugin manifests from `assets/plugins/`.
 */
object PluginRegistry {
    const val ROOT_MCP_PLUGIN_ASSET = "plugins/root_mcp_bridge.json"

    fun parseManifest(rawJson: String): AirPilotPluginDescriptor {
        val json = JSONObject(rawJson)
        val transport = json.optJSONObject("transport") ?: JSONObject()
        val toolsArray = json.optJSONArray("tools")
        val tools = buildList {
            if (toolsArray != null) {
                for (i in 0 until toolsArray.length()) {
                    val tool = toolsArray.optString(i).trim()
                    if (tool.isNotEmpty()) add(tool)
                }
            }
        }
        return AirPilotPluginDescriptor(
            name = json.optString("name", "airpilot-root-mcp-bridge"),
            displayName = json.optString("display_name", "Root MCP + ngrok Bridge"),
            version = json.optString("version", "1.6.0-beta.2"),
            enabledByDefault = json.optBoolean("enabled", false),
            rootBrokerMode = RootBrokerMode.fromId(json.optString("root_broker_mode", RootBrokerMode.SU_C.id)),
            bindHost = transport.optString("bind", RootBridgeConfig.DEFAULT_BIND_HOST),
            bindPort = transport.optInt("port", RootBridgeConfig.DEFAULT_BIND_PORT),
            ngrokPort = json.optInt("ngrok_port", RootBridgeConfig.DEFAULT_NGROK_PORT),
            maxPayloadBytes = json.optInt("max_payload_bytes", RootBridgeConfig.DEFAULT_MAX_PAYLOAD_BYTES),
            auditLogPath = json.optString("audit_log_path", RootBridgeConfig.DEFAULT_AUDIT_LOG_PATH),
            tools = tools,
        )
    }

    fun loadRootMcpPlugin(context: Context): AirPilotPluginDescriptor? = runCatching {
        context.assets.open(ROOT_MCP_PLUGIN_ASSET).bufferedReader(Charsets.UTF_8).use { reader ->
            parseManifest(reader.readText())
        }
    }.getOrNull()

    fun listPlugins(context: Context): List<AirPilotPluginDescriptor> = runCatching {
        val files = context.assets.list("plugins").orEmpty().filter { it.endsWith(".json") }.sorted()
        files.mapNotNull { file ->
            runCatching {
                context.assets.open("plugins/$file").bufferedReader(Charsets.UTF_8).use {
                    parseManifest(it.readText())
                }
            }.getOrNull()
        }
    }.getOrDefault(emptyList())
}
