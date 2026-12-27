// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.bridge

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Self-contained MCP OAuth 2.1 + PKCE (`S256`) + Dynamic Client Registration (RFC 7591)
 * authorization server for [LocalMcpHttpServer].
 *
 * Enables remote MCP clients such as ChatGPT (`chatgpt.com/plugins`), Claude, and Cursor to:
 * 1. Discover protected resource metadata (`/.well-known/oauth-protected-resource`, RFC 9728)
 * 2. Discover authorization server metadata (`/.well-known/oauth-authorization-server`, RFC 8414)
 * 3. Dynamically register a client (`POST /oauth/register`, RFC 7591) or use a CIMD URL `client_id`
 * 4. Authorize via browser using the user's AirPilot Bearer Token (`GET/POST /oauth/authorize`)
 * 5. Exchange authorization code + PKCE `code_verifier` (`POST /oauth/token`), with 30s
 *    deduplication to handle ChatGPT's concurrent double-POST token exchange cleanly.
 *
 * All issued access & refresh tokens are cryptographically bound to the current master
 * AirPilot Bearer Token fingerprint, so rotating the Bearer Token in AirPilot immediately
 * revokes every OAuth session.
 */
class McpOAuth2Manager(
    private val masterTokenProvider: () -> String,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    companion object {
        private const val AUTH_CODE_TTL_MS = 5 * 60 * 1000L
        private const val ACCESS_TOKEN_TTL_SEC = 86_400L // 24 hours
        private const val REFRESH_TOKEN_TTL_MS = 30L * 24 * 60 * 60 * 1000L
        private const val DOUBLE_POST_DEDUPE_MS = 30_000L
        private const val DEFAULT_SCOPE = "mcp:tools"

        fun computePkceS256(codeVerifier: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(codeVerifier.toByteArray(Charsets.US_ASCII))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }

        fun isAllowedRedirectUri(uriStr: String): Boolean {
            val trimmed = uriStr.trim()
            if (trimmed.isEmpty() || trimmed.length > 2048) return false
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase().orEmpty()
            return when (scheme) {
                "https" -> host.isNotEmpty()
                "http" -> host == "localhost" || host == "127.0.0.1" || host == "[::1]"
                else -> false
            }
        }

        fun parseFormUrlEncoded(raw: String): Map<String, String> {
            if (raw.isBlank()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (pair in raw.split('&')) {
                if (pair.isBlank()) continue
                val eq = pair.indexOf('=')
                val k = if (eq >= 0) pair.substring(0, eq) else pair
                val v = if (eq >= 0) pair.substring(eq + 1) else ""
                val dk = runCatching { URLDecoder.decode(k, "UTF-8") }.getOrDefault(k)
                val dv = runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
                out[dk] = dv
            }
            return out
        }

        private fun htmlEscape(s: String): String = s
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

        private fun urlEncode(s: String): String = URLEncoder.encode(s, "UTF-8")
    }

    data class RegisteredClient(
        val clientId: String,
        val clientName: String,
        val redirectUris: List<String>,
        val issuedAtSec: Long,
    )

    private data class AuthCodeRecord(
        val code: String,
        val clientId: String,
        val redirectUri: String,
        val codeChallenge: String,
        val codeChallengeMethod: String,
        val scope: String,
        val resource: String,
        val masterFingerprint: String,
        val expiresAtMs: Long,
    )

    private data class RedeemedCodeReplay(
        val codeVerifier: String,
        val response: JSONObject,
        val expiresAtMs: Long,
    )

    private data class AccessTokenRecord(
        val token: String,
        val scope: String,
        val masterFingerprint: String,
        val expiresAtMs: Long,
    )

    private data class RefreshTokenRecord(
        val token: String,
        val scope: String,
        val masterFingerprint: String,
        val expiresAtMs: Long,
    )

    data class OAuthHttpResult(
        val statusCode: Int,
        val contentType: String = "application/json; charset=utf-8",
        val body: String,
        val headers: Map<String, String> = emptyMap(),
    )

    private val clients = ConcurrentHashMap<String, RegisteredClient>()
    private val authCodes = ConcurrentHashMap<String, AuthCodeRecord>()
    private val redeemedReplays = ConcurrentHashMap<String, RedeemedCodeReplay>()
    private val accessTokens = ConcurrentHashMap<String, AccessTokenRecord>()
    private val refreshTokens = ConcurrentHashMap<String, RefreshTokenRecord>()
    private val codeRedeemLock = Any()

    private fun currentMasterFingerprint(): String = RootBroker.sha256Hex(masterTokenProvider())

    /** Returns true if [bearerToken] matches either the master AirPilot token or an active OAuth access token. */
    fun isValidAccessToken(bearerToken: String): Boolean {
        val provided = bearerToken.trim()
        if (provided.isEmpty()) return false
        val master = masterTokenProvider()
        if (RootBridgeConfigStore.constantTimeEquals(master, provided)) return true

        val rec = accessTokens[provided] ?: return false
        val now = clockMs()
        if (rec.expiresAtMs <= now) {
            accessTokens.remove(provided)
            return false
        }
        if (rec.masterFingerprint != RootBroker.sha256Hex(master)) {
            accessTokens.remove(provided)
            return false
        }
        return true
    }

    /** RFC 9728 Protected Resource Metadata (`/.well-known/oauth-protected-resource`). */
    fun protectedResourceMetadata(origin: String): JSONObject {
        val cleanOrigin = origin.trimEnd('/')
        return JSONObject()
            .put("resource", "$cleanOrigin/mcp")
            .put("authorization_servers", JSONArray().put(cleanOrigin))
            .put("bearer_methods_supported", JSONArray().put("header"))
            .put("scopes_supported", JSONArray().put(DEFAULT_SCOPE))
    }

    /** RFC 8414 Authorization Server Metadata (`/.well-known/oauth-authorization-server`). */
    fun authorizationServerMetadata(origin: String): JSONObject {
        val cleanOrigin = origin.trimEnd('/')
        return JSONObject()
            .put("issuer", cleanOrigin)
            .put("authorization_endpoint", "$cleanOrigin/oauth/authorize")
            .put("token_endpoint", "$cleanOrigin/oauth/token")
            .put("registration_endpoint", "$cleanOrigin/oauth/register")
            .put("response_types_supported", JSONArray().put("code"))
            .put("response_modes_supported", JSONArray().put("query"))
            .put("grant_types_supported", JSONArray().put("authorization_code").put("refresh_token"))
            .put("code_challenge_methods_supported", JSONArray().put("S256"))
            .put(
                "token_endpoint_auth_methods_supported",
                JSONArray().put("none").put("client_secret_post").put("client_secret_basic"),
            )
            .put("scopes_supported", JSONArray().put(DEFAULT_SCOPE))
            .put("client_id_metadata_document_supported", true)
    }

    /** RFC 7591 Dynamic Client Registration (`POST /oauth/register`). */
    fun handleRegister(rawBody: String): OAuthHttpResult {
        val body = runCatching { JSONObject(rawBody) }.getOrNull()
            ?: return jsonError(400, "invalid_client_metadata", "Registration body must be valid JSON")

        val urisArray = body.optJSONArray("redirect_uris")
        val redirectUris = buildList {
            if (urisArray != null) {
                for (i in 0 until urisArray.length()) {
                    val u = urisArray.optString(i).trim()
                    if (u.isNotEmpty()) {
                        if (!isAllowedRedirectUri(u)) {
                            return jsonError(400, "invalid_redirect_uri", "Unsupported redirect_uri: $u")
                        }
                        add(u)
                    }
                }
            }
        }
        val clientName = body.optString("client_name", "MCP Client").trim().ifEmpty { "MCP Client" }.take(120)
        val clientId = "airpilot_mcp_" + RootBridgeConfigStore.generateBearerToken().take(24)
        val issuedAt = clockMs() / 1000L

        if (clients.size > 100) {
            clients.clear()
        }
        clients[clientId] = RegisteredClient(clientId, clientName, redirectUris, issuedAt)

        val resp = JSONObject()
            .put("client_id", clientId)
            .put("client_id_issued_at", issuedAt)
            .put("client_name", clientName)
            .put("redirect_uris", JSONArray(redirectUris))
            .put("grant_types", JSONArray().put("authorization_code").put("refresh_token"))
            .put("response_types", JSONArray().put("code"))
            .put("token_endpoint_auth_method", "none")
        return OAuthHttpResult(statusCode = 201, body = resp.toString())
    }

    /** Renders the Dark OLED consent page for `GET /oauth/authorize`. */
    fun handleAuthorizeGet(query: String?): OAuthHttpResult {
        val params = parseFormUrlEncoded(query.orEmpty())
        val redirectUri = params["redirect_uri"].orEmpty().trim()
        val clientId = params["client_id"].orEmpty().trim()
        val state = params["state"].orEmpty()
        val codeChallenge = params["code_challenge"].orEmpty().trim()
        val codeChallengeMethod = params["code_challenge_method"].orEmpty().ifBlank { "S256" }
        val scope = params["scope"].orEmpty().ifBlank { DEFAULT_SCOPE }
        val resource = params["resource"].orEmpty().trim()

        if (!isAllowedRedirectUri(redirectUri)) {
            return OAuthHttpResult(
                statusCode = 400,
                contentType = "text/html; charset=utf-8",
                body = renderConsentHtml(
                    clientLabel = clientId.ifEmpty { "Unknown Client" },
                    params = params,
                    errorMessage = "Invalid or missing redirect_uri.",
                    disableForm = true,
                ),
            )
        }

        val clientLabel = clients[clientId]?.clientName
            ?: clientId.removePrefix("https://").take(64).ifEmpty { "Remote MCP Client" }
        return OAuthHttpResult(
            statusCode = 200,
            contentType = "text/html; charset=utf-8",
            body = renderConsentHtml(
                clientLabel = clientLabel,
                params = mapOf(
                    "client_id" to clientId,
                    "redirect_uri" to redirectUri,
                    "state" to state,
                    "code_challenge" to codeChallenge,
                    "code_challenge_method" to codeChallengeMethod,
                    "scope" to scope,
                    "resource" to resource,
                ),
                errorMessage = null,
                disableForm = false,
            ),
        )
    }

    /** Validates the user's AirPilot Bearer Token on `POST /oauth/authorize` and issues an OAuth code. */
    fun handleAuthorizePost(rawBody: String): OAuthHttpResult {
        val params = parseFormUrlEncoded(rawBody)
        val redirectUri = params["redirect_uri"].orEmpty().trim()
        val clientId = params["client_id"].orEmpty().trim()
        val state = params["state"].orEmpty()
        val codeChallenge = params["code_challenge"].orEmpty().trim()
        val codeChallengeMethod = params["code_challenge_method"].orEmpty().ifBlank { "S256" }
        val scope = params["scope"].orEmpty().ifBlank { DEFAULT_SCOPE }
        val resource = params["resource"].orEmpty().trim()
        val submittedToken = params["bearer_token"].orEmpty().trim()

        val clientLabel = clients[clientId]?.clientName
            ?: clientId.removePrefix("https://").take(64).ifEmpty { "Remote MCP Client" }

        if (!isAllowedRedirectUri(redirectUri)) {
            return OAuthHttpResult(
                statusCode = 400,
                contentType = "text/html; charset=utf-8",
                body = renderConsentHtml(clientLabel, params, "Invalid redirect_uri.", disableForm = true),
            )
        }

        if (!RootBridgeConfigStore.constantTimeEquals(masterTokenProvider(), submittedToken)) {
            return OAuthHttpResult(
                statusCode = 401,
                contentType = "text/html; charset=utf-8",
                body = renderConsentHtml(
                    clientLabel = clientLabel,
                    params = params,
                    errorMessage = "Invalid AirPilot Bearer Token. Open AirPilot → Root MCP Bridge and tap Copy under Bearer Token.",
                    disableForm = false,
                ),
            )
        }

        val now = clockMs()
        pruneExpired(now)
        val code = RootBridgeConfigStore.generateBearerToken()
        authCodes[code] = AuthCodeRecord(
            code = code,
            clientId = clientId,
            redirectUri = redirectUri,
            codeChallenge = codeChallenge,
            codeChallengeMethod = codeChallengeMethod,
            scope = scope,
            resource = resource,
            masterFingerprint = currentMasterFingerprint(),
            expiresAtMs = now + AUTH_CODE_TTL_MS,
        )

        val sep = if (redirectUri.contains('?')) '&' else '?'
        val location = buildString {
            append(redirectUri)
            append(sep)
            append("code=").append(urlEncode(code))
            if (state.isNotEmpty()) {
                append("&state=").append(urlEncode(state))
            }
        }
        return OAuthHttpResult(
            statusCode = 302,
            contentType = "text/plain; charset=utf-8",
            body = "Redirecting to $location",
            headers = mapOf("Location" to location),
        )
    }

    /** Handles `POST /oauth/token` for `authorization_code` (with PKCE & double-POST dedupe) and `refresh_token`. */
    fun handleToken(rawBody: String, contentType: String?): OAuthHttpResult {
        val params = if (contentType?.lowercase()?.contains("application/json") == true) {
            val obj = runCatching { JSONObject(rawBody) }.getOrNull()
                ?: return jsonError(400, "invalid_request", "Invalid JSON token request")
            buildMap {
                obj.keys().forEach { k -> put(k, obj.optString(k)) }
            }
        } else {
            parseFormUrlEncoded(rawBody)
        }

        val grantType = params["grant_type"].orEmpty().trim()
        return when (grantType) {
            "authorization_code" -> exchangeAuthorizationCode(params)
            "refresh_token" -> exchangeRefreshToken(params)
            else -> jsonError(400, "unsupported_grant_type", "Unsupported grant_type: $grantType")
        }
    }

    private fun exchangeAuthorizationCode(params: Map<String, String>): OAuthHttpResult {
        val code = params["code"].orEmpty().trim()
        val codeVerifier = params["code_verifier"].orEmpty().trim()
        val redirectUri = params["redirect_uri"].orEmpty().trim()
        if (code.isEmpty()) {
            return jsonError(400, "invalid_request", "Missing authorization code")
        }

        synchronized(codeRedeemLock) {
            val now = clockMs()
            pruneExpired(now)

            // Deduplicate ChatGPT's concurrent double-POST token exchange cleanly.
            val replay = redeemedReplays[code]
            if (replay != null && replay.expiresAtMs > now) {
                if (replay.codeVerifier.isEmpty() || replay.codeVerifier == codeVerifier) {
                    return OAuthHttpResult(200, body = replay.response.toString())
                }
            }

            val record = authCodes.remove(code)
                ?: return jsonError(400, "invalid_grant", "Authorization code is invalid or expired")
            if (record.expiresAtMs <= now) {
                return jsonError(400, "invalid_grant", "Authorization code expired")
            }
            if (redirectUri.isNotEmpty() && record.redirectUri != redirectUri) {
                return jsonError(400, "invalid_grant", "redirect_uri mismatch")
            }
            if (record.codeChallenge.isNotEmpty()) {
                if (codeVerifier.isEmpty()) {
                    return jsonError(400, "invalid_grant", "Missing PKCE code_verifier")
                }
                val expectedChallenge = if (record.codeChallengeMethod.equals("plain", ignoreCase = true)) {
                    codeVerifier
                } else {
                    computePkceS256(codeVerifier)
                }
                if (!RootBridgeConfigStore.constantTimeEquals(record.codeChallenge, expectedChallenge)) {
                    return jsonError(400, "invalid_grant", "PKCE code_verifier verification failed")
                }
            }
            if (record.masterFingerprint != currentMasterFingerprint()) {
                return jsonError(400, "invalid_grant", "AirPilot Bearer Token was rotated; re-authorize required")
            }

            val tokenJson = issueTokenPair(record.scope, record.masterFingerprint, now)
            redeemedReplays[code] = RedeemedCodeReplay(
                codeVerifier = codeVerifier,
                response = tokenJson,
                expiresAtMs = now + DOUBLE_POST_DEDUPE_MS,
            )
            return OAuthHttpResult(200, body = tokenJson.toString())
        }
    }

    private fun exchangeRefreshToken(params: Map<String, String>): OAuthHttpResult {
        val refresh = params["refresh_token"].orEmpty().trim()
        if (refresh.isEmpty()) {
            return jsonError(400, "invalid_request", "Missing refresh_token")
        }
        val now = clockMs()
        pruneExpired(now)
        val rec = refreshTokens.remove(refresh)
            ?: return jsonError(400, "invalid_grant", "Invalid or expired refresh_token")
        if (rec.expiresAtMs <= now || rec.masterFingerprint != currentMasterFingerprint()) {
            return jsonError(400, "invalid_grant", "Refresh token expired or revoked")
        }
        val tokenJson = issueTokenPair(rec.scope, rec.masterFingerprint, now)
        return OAuthHttpResult(200, body = tokenJson.toString())
    }

    private fun issueTokenPair(scope: String, masterFingerprint: String, nowMs: Long): JSONObject {
        val access = "ap_oauth_" + RootBridgeConfigStore.generateBearerToken()
        val refresh = "ap_ref_" + RootBridgeConfigStore.generateBearerToken()
        accessTokens[access] = AccessTokenRecord(
            token = access,
            scope = scope,
            masterFingerprint = masterFingerprint,
            expiresAtMs = nowMs + ACCESS_TOKEN_TTL_SEC * 1000L,
        )
        refreshTokens[refresh] = RefreshTokenRecord(
            token = refresh,
            scope = scope,
            masterFingerprint = masterFingerprint,
            expiresAtMs = nowMs + REFRESH_TOKEN_TTL_MS,
        )
        return JSONObject()
            .put("access_token", access)
            .put("token_type", "Bearer")
            .put("expires_in", ACCESS_TOKEN_TTL_SEC)
            .put("refresh_token", refresh)
            .put("scope", scope)
    }

    private fun pruneExpired(nowMs: Long) {
        authCodes.entries.removeIf { it.value.expiresAtMs <= nowMs }
        redeemedReplays.entries.removeIf { it.value.expiresAtMs <= nowMs }
        accessTokens.entries.removeIf { it.value.expiresAtMs <= nowMs }
        refreshTokens.entries.removeIf { it.value.expiresAtMs <= nowMs }
    }

    private fun jsonError(status: Int, error: String, description: String): OAuthHttpResult =
        OAuthHttpResult(
            statusCode = status,
            body = JSONObject()
                .put("error", error)
                .put("error_description", description)
                .toString(),
        )

    private fun renderConsentHtml(
        clientLabel: String,
        params: Map<String, String>,
        errorMessage: String?,
        disableForm: Boolean,
    ): String {
        val hiddenInputs = listOf("client_id", "redirect_uri", "state", "code_challenge", "code_challenge_method", "scope", "resource")
            .joinToString("\n") { key ->
                """<input type="hidden" name="$key" value="${htmlEscape(params[key].orEmpty())}" />"""
            }
        val errHtml = if (!errorMessage.isNullOrBlank()) {
            """<div class="err">${htmlEscape(errorMessage)}</div>"""
        } else {
            ""
        }
        val formHtml = if (disableForm) {
            ""
        } else {
            """
            <form method="POST" action="/oauth/authorize">
              $hiddenInputs
              <label for="bearer_token">AirPilot Bearer Token</label>
              <input id="bearer_token" name="bearer_token" type="password" autocomplete="off" required placeholder="Paste Bearer Token from AirPilot…" />
              <button type="submit">Approve &amp; Connect</button>
            </form>
            """.trimIndent()
        }
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <title>Authorize AirPilot Root MCP Bridge</title>
              <style>
                body{margin:0;background:#000;color:#f4f6fa;font-family:-apple-system,BlinkMacSystemFont,Segoe UI,Roboto,sans-serif;display:flex;align-items:center;justify-content:center;min-height:100vh;padding:20px;box-sizing:border-box}
                .card{width:100%;max-width:420px;background:#111318;border:1px solid #232836;border-radius:18px;padding:22px}
                h1{margin:0 0 8px;font-size:20px}
                p{margin:0 0 14px;color:#a1a8b3;font-size:14px;line-height:1.45}
                .badge{display:inline-block;background:rgba(34,211,238,.15);color:#22d3ee;font-size:12px;font-weight:700;padding:4px 10px;border-radius:999px;margin-bottom:12px}
                .err{background:rgba(239,68,68,.15);border:1px solid rgba(239,68,68,.4);color:#fca5a5;padding:10px 12px;border-radius:12px;font-size:13px;margin-bottom:14px}
                label{display:block;font-size:13px;color:#a1a8b3;margin-bottom:6px}
                input[type=password]{width:100%;box-sizing:border-box;background:#181c24;border:1px solid #232836;border-radius:12px;padding:12px 14px;color:#f4f6fa;font-size:14px;margin-bottom:14px}
                button{width:100%;background:#fff;color:#0a0d12;border:0;border-radius:999px;padding:14px;font-size:15px;font-weight:700;cursor:pointer}
              </style>
            </head>
            <body>
              <div class="card">
                <div class="badge">AirPilot MCP OAuth 2.1</div>
                <h1>Authorize ${htmlEscape(clientLabel)}</h1>
                <p>Paste the <strong>Bearer Token</strong> from AirPilot → Root MCP Bridge to grant secure MCP access to this device.</p>
                $errHtml
                $formHtml
              </div>
            </body>
            </html>
        """.trimIndent()
    }
}
