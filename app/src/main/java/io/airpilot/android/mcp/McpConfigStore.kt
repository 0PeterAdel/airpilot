// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.mcp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.UUID

data class McpClientServerConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
    val bearerToken: String = "",
    val enabled: Boolean = true,
    val cachedToolCount: Int = 0,
)

/**
 * Local storage and network helpers for AirPilot's MCP Server and MCP Client bridges.
 */
class McpConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS_NAME = "airpilot_mcp"
        private const val KEY_SERVER_ENABLED = "server_enabled"
        private const val KEY_SERVER_PORT = "server_port"
        private const val KEY_BEARER_TOKEN = "server_bearer_token"
        private const val KEY_CLIENT_SERVERS = "client_servers_json"

        fun generateToken(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        /**
         * Detects local IPv4 addresses, prioritizing Tailscale (`100.64.0.0/10`)
         * before Wi-Fi/LAN interfaces.
         */
        fun detectLocalAddresses(): List<Pair<String, String>> {
            val results = mutableListOf<Pair<String, String>>()
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                        val ip = addr.hostAddress ?: continue
                        val tag = when {
                            isTailscaleIp(ip) -> "Tailscale"
                            iface.name.startsWith("wlan", true) -> "Wi-Fi"
                            iface.name.startsWith("tun", true) -> "VPN"
                            else -> iface.name
                        }
                        results += tag to ip
                    }
                }
            }
            return results.sortedBy { (tag, _) ->
                when (tag) {
                    "Tailscale" -> 0
                    "Wi-Fi" -> 1
                    "VPN" -> 2
                    else -> 3
                }
            }
        }

        private fun isTailscaleIp(ip: String): Boolean {
            val parts = ip.split('.').mapNotNull { it.toIntOrNull() }
            return parts.size == 4 && parts[0] == 100 && parts[1] in 64..127
        }

        fun buildClientConfigSnippet(host: String, port: Int, token: String): String {
            val serverObj = JSONObject()
                .put("url", "http://$host:$port${McpConstants.MCP_PATH}")
                .put("headers", JSONObject().put("Authorization", "Bearer $token"))
            return JSONObject()
                .put("mcpServers", JSONObject().put("airpilot", serverObj))
                .toString(2)
        }
    }

    var serverEnabled: Boolean
        get() = prefs.getBoolean(KEY_SERVER_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SERVER_ENABLED, value).apply()
        }

    var serverPort: Int
        get() = prefs.getInt(KEY_SERVER_PORT, McpConstants.DEFAULT_PORT).coerceIn(1024, 65535)
        set(value) {
            prefs.edit().putInt(KEY_SERVER_PORT, value.coerceIn(1024, 65535)).apply()
        }

    fun getOrCreateToken(): String {
        val existing = prefs.getString(KEY_BEARER_TOKEN, "").orEmpty().trim()
        if (existing.length >= 16) return existing
        return regenerateToken()
    }

    fun regenerateToken(): String {
        val next = generateToken()
        prefs.edit().putString(KEY_BEARER_TOKEN, next).apply()
        return next
    }

    fun listClientServers(): List<McpClientServerConfig> {
        val raw = prefs.getString(KEY_CLIENT_SERVERS, "[]").orEmpty()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name", "").trim()
                    val url = o.optString("url", "").trim()
                    if (name.isEmpty() || url.isEmpty()) continue
                    add(
                        McpClientServerConfig(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            name = name,
                            url = url,
                            bearerToken = o.optString("bearerToken", ""),
                            enabled = o.optBoolean("enabled", true),
                            cachedToolCount = o.optInt("cachedToolCount", 0),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun upsertClientServer(server: McpClientServerConfig) {
        val current = listClientServers().toMutableList()
        val idx = current.indexOfFirst { it.id == server.id }
        if (idx >= 0) current[idx] = server else current.add(0, server)
        saveClientServers(current)
    }

    fun deleteClientServer(id: String) {
        saveClientServers(listClientServers().filterNot { it.id == id })
    }

    fun setClientServerEnabled(id: String, enabled: Boolean) {
        val next = listClientServers().map { if (it.id == id) it.copy(enabled = enabled) else it }
        saveClientServers(next)
    }

    fun updateCachedToolCount(id: String, count: Int) {
        val next = listClientServers().map { if (it.id == id) it.copy(cachedToolCount = count) else it }
        saveClientServers(next)
    }

    private fun saveClientServers(list: List<McpClientServerConfig>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name.trim())
                    .put("url", s.url.trim())
                    .put("bearerToken", s.bearerToken.trim())
                    .put("enabled", s.enabled)
                    .put("cachedToolCount", s.cachedToolCount),
            )
        }
        prefs.edit().putString(KEY_CLIENT_SERVERS, arr.toString()).apply()
    }
}
