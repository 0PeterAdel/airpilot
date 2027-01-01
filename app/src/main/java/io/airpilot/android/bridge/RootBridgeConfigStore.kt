// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.bridge

import android.content.Context
import android.content.SharedPreferences
import io.airpilot.android.providers.KeyVault
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom

enum class RootBrokerMode(val id: String, val label: String) {
    SU_C("su_c", "Root su -c"),
    SHIZUKU_FALLBACK("shizuku_fallback", "su -c (Shizuku fallback)"),
    ;

    companion object {
        fun fromId(id: String?): RootBrokerMode =
            entries.firstOrNull { it.id == id } ?: SU_C
    }
}

data class RootBridgeConfig(
    val bridgeEnabled: Boolean = false,
    val rootEnabled: Boolean = false,
    val autoStartNgrok: Boolean = true,
    val brokerMode: RootBrokerMode = RootBrokerMode.SU_C,
    val bindHost: String = DEFAULT_BIND_HOST,
    val bindPort: Int = DEFAULT_BIND_PORT,
    val ngrokApiPort: Int = DEFAULT_NGROK_PORT,
    val ngrokDomain: String = "",
    val ngrokBinaryPath: String = "",
    val maxPayloadBytes: Int = DEFAULT_MAX_PAYLOAD_BYTES,
    val auditLogPath: String = DEFAULT_AUDIT_LOG_PATH,
    val bearerToken: String = "",
    val ngrokAuthToken: String = "",
) {
    companion object {
        const val DEFAULT_BIND_HOST = "127.0.0.1"
        const val DEFAULT_BIND_PORT = 8765
        const val DEFAULT_NGROK_PORT = 4040
        const val DEFAULT_MAX_PAYLOAD_BYTES = 4 * 1024 * 1024
        const val DEFAULT_AUDIT_LOG_PATH = "files/root_mcp_audit.jsonl"
    }
}

/**
 * Encrypted settings store for the Root MCP + ngrok Bridge plugin.
 *
 * All secrets (32-byte random Bearer token and ngrok authtoken) are encrypted at rest
 * via AndroidKeyStore AES-256-GCM ([KeyVault]) and are never persisted in plaintext
 * preferences, logs, or backups.
 */
class RootBridgeConfigStore(
    private val appContext: Context,
    private val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    private val secretRead: (String) -> String = KeyVault(appContext)::getKey,
    private val secretWrite: (String, String) -> Unit = KeyVault(appContext)::putKey,
) {
    companion object {
        private const val PREFS_NAME = "airpilot_root_mcp_bridge"
        private const val KEY_BRIDGE_ENABLED = "bridge_enabled"
        private const val KEY_ROOT_ENABLED = "root_enabled"
        private const val KEY_AUTO_START_NGROK = "auto_start_ngrok"
        private const val KEY_BROKER_MODE = "root_broker_mode"
        private const val KEY_BIND_PORT = "bind_port"
        private const val KEY_NGROK_PORT = "ngrok_port"
        private const val KEY_NGROK_DOMAIN = "ngrok_domain"
        private const val KEY_NGROK_BIN_PATH = "ngrok_binary_path"
        private const val KEY_MAX_PAYLOAD_BYTES = "max_payload_bytes"
        private const val KEY_AUDIT_LOG_PATH = "audit_log_path"

        private const val SECRET_BEARER_TOKEN = "root_mcp_bearer_token"
        private const val SECRET_NGROK_AUTHTOKEN = "root_mcp_ngrok_authtoken"

        const val BEARER_TOKEN_BYTES = 32

        private val HEX_CHARS = "0123456789abcdef".toCharArray()
        private val VALID_DOMAIN_REGEX = Regex("^[A-Za-z0-9](?:[A-Za-z0-9.-]{0,251}[A-Za-z0-9])?$")

        /** Generates a cryptographically strong 32-byte (256-bit) random token encoded as 64 lowercase hex chars. */
        fun generateBearerToken(random: SecureRandom = SecureRandom()): String {
            val bytes = ByteArray(BEARER_TOKEN_BYTES)
            random.nextBytes(bytes)
            val out = CharArray(bytes.size * 2)
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xff
                out[i * 2] = HEX_CHARS[v ushr 4]
                out[i * 2 + 1] = HEX_CHARS[v and 0x0f]
            }
            return String(out)
        }

        /** Constant-time string comparison to avoid timing side channels during Bearer token verification. */
        fun constantTimeEquals(expected: String, actual: String): Boolean {
            if (expected.isEmpty() || actual.isEmpty()) return false
            return MessageDigest.isEqual(
                expected.toByteArray(Charsets.UTF_8),
                actual.toByteArray(Charsets.UTF_8),
            )
        }

        /** Masks sensitive secrets for safe UI display. */
        fun maskSecret(secret: String): String {
            val trimmed = secret.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.length <= 10) return "••••" + trimmed.takeLast(2)
            return trimmed.take(6) + "••••••••" + trimmed.takeLast(4)
        }

        /**
         * Normalizes a user-supplied ngrok static domain (e.g. `https://my-app.ngrok-free.app/mcp`
         * -> `my-app.ngrok-free.app`). Returns empty string if blank or invalid.
         */
        fun normalizeNgrokDomain(raw: String): String {
            val cleaned = raw.trim()
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
                .trim()
                .lowercase()
            if (cleaned.isEmpty() || !cleaned.contains('.')) return ""
            return if (VALID_DOMAIN_REGEX.matches(cleaned)) cleaned else ""
        }
    }

    @Synchronized
    fun getOrCreateBearerToken(): String {
        val existing = secretRead(SECRET_BEARER_TOKEN).trim()
        if (existing.length >= 32) return existing
        val generated = generateBearerToken()
        secretWrite(SECRET_BEARER_TOKEN, generated)
        return generated
    }

    @Synchronized
    fun rotateBearerToken(): String {
        val fresh = generateBearerToken()
        secretWrite(SECRET_BEARER_TOKEN, fresh)
        return fresh
    }

    fun load(): RootBridgeConfig {
        val token = getOrCreateBearerToken()
        val ngrokToken = secretRead(SECRET_NGROK_AUTHTOKEN).trim()
        return RootBridgeConfig(
            bridgeEnabled = prefs.getBoolean(KEY_BRIDGE_ENABLED, false),
            rootEnabled = prefs.getBoolean(KEY_ROOT_ENABLED, false),
            autoStartNgrok = prefs.getBoolean(KEY_AUTO_START_NGROK, true),
            brokerMode = RootBrokerMode.fromId(prefs.getString(KEY_BROKER_MODE, RootBrokerMode.SU_C.id)),
            bindHost = RootBridgeConfig.DEFAULT_BIND_HOST,
            bindPort = prefs.getInt(KEY_BIND_PORT, RootBridgeConfig.DEFAULT_BIND_PORT).coerceIn(1024, 65535),
            ngrokApiPort = prefs.getInt(KEY_NGROK_PORT, RootBridgeConfig.DEFAULT_NGROK_PORT).coerceIn(1024, 65535),
            ngrokDomain = normalizeNgrokDomain(prefs.getString(KEY_NGROK_DOMAIN, "").orEmpty()),
            ngrokBinaryPath = prefs.getString(KEY_NGROK_BIN_PATH, "").orEmpty().trim(),
            maxPayloadBytes = prefs.getInt(KEY_MAX_PAYLOAD_BYTES, RootBridgeConfig.DEFAULT_MAX_PAYLOAD_BYTES)
                .coerceIn(64 * 1024, 16 * 1024 * 1024),
            auditLogPath = prefs.getString(KEY_AUDIT_LOG_PATH, RootBridgeConfig.DEFAULT_AUDIT_LOG_PATH)
                .orEmpty()
                .ifBlank { RootBridgeConfig.DEFAULT_AUDIT_LOG_PATH },
            bearerToken = token,
            ngrokAuthToken = ngrokToken,
        )
    }

    fun save(config: RootBridgeConfig) {
        prefs.edit()
            .putBoolean(KEY_BRIDGE_ENABLED, config.bridgeEnabled)
            .putBoolean(KEY_ROOT_ENABLED, config.rootEnabled)
            .putBoolean(KEY_AUTO_START_NGROK, config.autoStartNgrok)
            .putString(KEY_BROKER_MODE, config.brokerMode.id)
            .putInt(KEY_BIND_PORT, config.bindPort.coerceIn(1024, 65535))
            .putInt(KEY_NGROK_PORT, config.ngrokApiPort.coerceIn(1024, 65535))
            .putString(KEY_NGROK_DOMAIN, normalizeNgrokDomain(config.ngrokDomain))
            .putString(KEY_NGROK_BIN_PATH, config.ngrokBinaryPath.trim())
            .putInt(KEY_MAX_PAYLOAD_BYTES, config.maxPayloadBytes.coerceIn(64 * 1024, 16 * 1024 * 1024))
            .putString(KEY_AUDIT_LOG_PATH, config.auditLogPath.ifBlank { RootBridgeConfig.DEFAULT_AUDIT_LOG_PATH })
            .apply()
        if (config.bearerToken.isNotBlank()) {
            secretWrite(SECRET_BEARER_TOKEN, config.bearerToken.trim())
        }
        secretWrite(SECRET_NGROK_AUTHTOKEN, config.ngrokAuthToken.trim())
    }

    fun isBridgeEnabled(): Boolean = prefs.getBoolean(KEY_BRIDGE_ENABLED, false)

    fun setBridgeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BRIDGE_ENABLED, enabled).apply()
    }

    fun isRootEnabled(): Boolean = prefs.getBoolean(KEY_ROOT_ENABLED, false)

    fun setRootEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ROOT_ENABLED, enabled).apply()
    }

    fun isAutoStartNgrok(): Boolean = prefs.getBoolean(KEY_AUTO_START_NGROK, true)

    fun setAutoStartNgrok(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_START_NGROK, enabled).apply()
    }

    fun setBrokerMode(mode: RootBrokerMode) {
        prefs.edit().putString(KEY_BROKER_MODE, mode.id).apply()
    }

    fun setNgrokAuthToken(token: String) {
        secretWrite(SECRET_NGROK_AUTHTOKEN, token.trim())
    }

    fun getNgrokAuthToken(): String = secretRead(SECRET_NGROK_AUTHTOKEN).trim()

    fun hasNgrokAuthToken(): Boolean = getNgrokAuthToken().isNotBlank()

    fun setNgrokDomain(domain: String) {
        prefs.edit().putString(KEY_NGROK_DOMAIN, normalizeNgrokDomain(domain)).apply()
    }

    fun getNgrokDomain(): String = normalizeNgrokDomain(prefs.getString(KEY_NGROK_DOMAIN, "").orEmpty())

    fun setNgrokBinaryPath(path: String) {
        prefs.edit().putString(KEY_NGROK_BIN_PATH, path.trim()).apply()
    }

    fun auditLogFile(): File {
        val raw = prefs.getString(KEY_AUDIT_LOG_PATH, RootBridgeConfig.DEFAULT_AUDIT_LOG_PATH)
            .orEmpty()
            .ifBlank { RootBridgeConfig.DEFAULT_AUDIT_LOG_PATH }
        val fileName = raw.removePrefix("files/").trimStart('/').ifBlank { "root_mcp_audit.jsonl" }
        return File(appContext.filesDir, fileName)
    }
}
