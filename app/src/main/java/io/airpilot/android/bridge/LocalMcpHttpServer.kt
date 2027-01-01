// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.bridge

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlin.math.min

data class BridgeHealthSnapshot(
    val rootEnabled: Boolean,
    val rootAvailable: Boolean,
    val brokerMode: String,
    val ngrokState: String,
    val publicUrl: String?,
    val uptimeMs: Long,
)

data class AuthCheckResult(
    val authorized: Boolean,
    val statusCode: Int,
    val error: String? = null,
)

data class BridgeRequestLogEntry(
    val timestampMs: Long,
    val method: String,
    val path: String,
    val statusCode: Int,
)

/**
 * Local-only HTTP + SSE + OAuth 2.1 MCP server bound strictly to loopback (`127.0.0.1:8765`).
 *
 * Security & interoperability invariants:
 * - Refuses to bind to `0.0.0.0` or any non-loopback address.
 * - Requires `Authorization: Bearer <token>` on every MCP/API endpoint (`/health`, `/tools`,
 *   `/tools/call`, `/mcp`, `/sse`), accepting either the master AirPilot Bearer Token or an
 *   OAuth 2.1 access token issued by [McpOAuth2Manager] (and revoking all OAuth tokens when the
 *   master Bearer Token is rotated).
 * - Explicitly rejects any token passed in the query string (`?token=...`, `?access_token=...`)
 *   with `401 Unauthorized`.
 * - Publishes RFC 9728 (`/.well-known/oauth-protected-resource`), RFC 8414
 *   (`/.well-known/oauth-authorization-server`), RFC 9207 (`iss`), and RFC 7591 (`/oauth/register`)
 *   metadata plus OAuth 2.1 PKCE (`/oauth/authorize`, `/oauth/token`) so ChatGPT (`chatgpt.com/plugins`),
 *   Claude, and Cursor connect seamlessly out of the box.
 * - Decodes both `Content-Length` and HTTP/1.1 `Transfer-Encoding: chunked` request bodies,
 *   responds to `Expect: 100-continue`, and enforces `maxPayloadBytes` (`413 Payload Too Large`).
 */
class LocalMcpHttpServer(
    private val bindHost: String = RootBridgeConfig.DEFAULT_BIND_HOST,
    private val requestedPort: Int = RootBridgeConfig.DEFAULT_BIND_PORT,
    private val tokenProvider: () -> String,
    private val rootBroker: RootBroker,
    private val isRootEnabled: () -> Boolean,
    private val brokerModeProvider: () -> RootBrokerMode = { RootBrokerMode.SU_C },
    private val ngrokStatusProvider: () -> NgrokStatus = { NgrokStatus() },
    private val maxPayloadBytes: Int = RootBridgeConfig.DEFAULT_MAX_PAYLOAD_BYTES,
    private val serverVersion: String = "1.6.0-beta.10",
    internal val oauthManager: McpOAuth2Manager = McpOAuth2Manager(masterTokenProvider = tokenProvider),
    private val onRequestLogged: (BridgeRequestLogEntry) -> Unit = {},
) {
    companion object {
        private const val MAX_HEADER_BYTES = 32 * 1024
        private val SUPPORTED_MCP_VERSIONS = setOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")
        private val FORBIDDEN_QUERY_TOKEN_KEYS = setOf(
            "token",
            "access_token",
            "bearer",
            "auth",
            "authorization",
            "api_key",
            "apikey",
        )
        private val CORS_HEADERS = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Methods" to "GET, POST, DELETE, HEAD, OPTIONS",
            "Access-Control-Allow-Headers" to "Authorization, Content-Type, Accept, Mcp-Session-Id, MCP-Protocol-Version, ngrok-skip-browser-warning",
            "Access-Control-Expose-Headers" to "Mcp-Session-Id, WWW-Authenticate",
            "Access-Control-Max-Age" to "86400",
        )

        fun isLoopbackHost(host: String): Boolean {
            val h = host.trim().lowercase()
            return h == "127.0.0.1" || h == "::1" || h == "localhost"
        }

        /**
         * Validates Bearer authentication from HTTP headers and explicitly rejects
         * tokens passed via URL query parameters.
         */
        fun verifyAuthorization(
            headers: Map<String, String>,
            queryString: String?,
            expectedToken: String,
        ): AuthCheckResult = verifyAuthorization(headers, queryString) { provided ->
            RootBridgeConfigStore.constantTimeEquals(expectedToken, provided)
        }

        fun verifyAuthorization(
            headers: Map<String, String>,
            queryString: String?,
            tokenValidator: (String) -> Boolean,
        ): AuthCheckResult {
            if (!queryString.isNullOrBlank()) {
                val hasQueryToken = queryString.split('&').any { pair ->
                    val key = pair.substringBefore('=').trim().lowercase()
                    key in FORBIDDEN_QUERY_TOKEN_KEYS
                }
                if (hasQueryToken) {
                    return AuthCheckResult(
                        authorized = false,
                        statusCode = 401,
                        error = "Token in query string is forbidden; send Authorization: Bearer <token> header.",
                    )
                }
            }
            val authHeader = headers["authorization"]?.trim().orEmpty()
            if (authHeader.isEmpty()) {
                return AuthCheckResult(
                    authorized = false,
                    statusCode = 401,
                    error = "Missing Authorization: Bearer <token> header.",
                )
            }
            if (!authHeader.startsWith("Bearer ", ignoreCase = true)) {
                return AuthCheckResult(
                    authorized = false,
                    statusCode = 401,
                    error = "Invalid Authorization scheme; expected Bearer token.",
                )
            }
            val provided = authHeader.substring(7).trim()
            if (provided.isEmpty() || !tokenValidator(provided)) {
                return AuthCheckResult(
                    authorized = false,
                    statusCode = 401,
                    error = "Invalid Bearer token.",
                )
            }
            return AuthCheckResult(authorized = true, statusCode = 200)
        }
    }

    private data class StreamSession(
        val id: String,
        val createdAtMs: Long,
        val expiresAtMs: Long,
        val fps: Int,
        val frameSeq: AtomicLong = AtomicLong(0L),
        @Volatile var active: Boolean = true,
        @Volatile var expiryFuture: ScheduledFuture<*>? = null,
    )

    private data class HttpRequest(
        val method: String,
        val path: String,
        val query: String?,
        val headers: Map<String, String>,
        val body: ByteArray,
    )

    private data class ToolOutcome(
        val httpStatus: Int,
        val payload: JSONObject,
        val isError: Boolean = httpStatus >= 400,
    )

    private val running = AtomicBoolean(false)
    private val startedAtMs = AtomicLong(0L)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null
    private var scheduler: ScheduledExecutorService? = null
    private val streamSessions = ConcurrentHashMap<String, StreamSession>()

    @Volatile
    var boundPort: Int = requestedPort
        private set

    fun isRunning(): Boolean = running.get()

    fun uptimeMs(): Long = if (running.get()) System.currentTimeMillis() - startedAtMs.get() else 0L

    @Synchronized
    fun start() {
        require(isLoopbackHost(bindHost)) {
            "LocalMcpHttpServer refuses to bind to non-loopback host: $bindHost"
        }
        if (running.get()) return
        val addr = InetAddress.getByName(bindHost)
        val socket = ServerSocket(requestedPort, 32, addr)
        serverSocket = socket
        boundPort = socket.localPort
        startedAtMs.set(System.currentTimeMillis())
        running.set(true)

        workerPool = Executors.newCachedThreadPool { r ->
            Thread(r, "airpilot-mcp-worker").apply { isDaemon = true }
        }
        scheduler = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "airpilot-mcp-ttl").apply { isDaemon = true }
        }
        acceptThread = Thread({ acceptLoop(socket) }, "airpilot-mcp-accept").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        if (!running.getAndSet(false)) return
        streamSessions.values.forEach { session ->
            session.active = false
            session.expiryFuture?.cancel(false)
        }
        streamSessions.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { workerPool?.shutdownNow() }
        workerPool = null
        runCatching { scheduler?.shutdownNow() }
        scheduler = null
        acceptThread = null
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running.get() && !socket.isClosed) {
            try {
                val client = socket.accept()
                workerPool?.execute { handleClient(client) }
            } catch (_: SocketException) {
                break
            } catch (_: IOException) {
                if (!running.get()) break
            }
        }
    }

    private fun resolvePublicOrigin(headers: Map<String, String>): String {
        val hostHeader = headers["x-forwarded-host"]?.substringBefore(',')?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: headers["host"]?.trim()?.takeIf { it.isNotEmpty() }
        if (!hostHeader.isNullOrBlank()) {
            val forwardedProto = headers["x-forwarded-proto"]?.substringBefore(',')?.trim()?.lowercase()
            val scheme = when {
                forwardedProto == "https" || forwardedProto == "http" -> forwardedProto
                hostHeader.startsWith("127.0.0.1") || hostHeader.startsWith("localhost") -> "http"
                else -> "https"
            }
            return "$scheme://$hostHeader"
        }
        val ngrokUrl = ngrokStatusProvider().publicUrl?.trimEnd('/')
        if (!ngrokUrl.isNullOrBlank()) return ngrokUrl
        return "http://$bindHost:$boundPort"
    }

    private fun handleClient(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 15_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()

            val parsed = try {
                readHttpRequest(input, output)
            } catch (tooLarge: PayloadTooLargeException) {
                writeJsonResponse(output, 413, JSONObject().put("error", tooLarge.message))
                logRequest("?", "?", 413)
                return
            } catch (_: Throwable) {
                writeJsonResponse(output, 400, JSONObject().put("error", "Malformed HTTP request"))
                logRequest("?", "?", 400)
                return
            } ?: return

            val headOnly = parsed.method == "HEAD"
            val normalizedPath = parsed.path.trimEnd('/').ifEmpty { "/" }

            if (parsed.method == "OPTIONS") {
                writeRawResponse(output, 204, "text/plain; charset=utf-8", ByteArray(0), CORS_HEADERS)
                logRequest(parsed.method, parsed.path, 204)
                return
            }

            // Unauthenticated HEAD probe on /mcp (or /) lets ChatGPT verify Streamable HTTP reachability before OAuth.
            if (headOnly && (normalizedPath == "/mcp" || normalizedPath == "/")) {
                val headers = LinkedHashMap<String, String>(CORS_HEADERS).apply {
                    put("Allow", "GET, POST, DELETE, HEAD, OPTIONS")
                }
                writeRawResponse(output, 204, "application/json; charset=utf-8", ByteArray(0), headers, headOnly = true)
                logRequest(parsed.method, parsed.path, 204)
                return
            }

            val origin = resolvePublicOrigin(parsed.headers)

            // Public RFC 9728 / RFC 8414 / RFC 7591 / OAuth 2.1 / MCP Server Card endpoints (unauthenticated per MCP spec).
            val oauthStatus = handlePublicOAuthRoutes(parsed, normalizedPath, origin, output, headOnly)
            if (oauthStatus != null) {
                logRequest(parsed.method, parsed.path, oauthStatus)
                return
            }

            val auth = verifyAuthorization(parsed.headers, parsed.query) { provided ->
                oauthManager.isValidAccessToken(provided)
            }
            if (!auth.authorized) {
                val wwwAuth = "Bearer realm=\"airpilot-mcp\", resource_metadata=\"$origin/.well-known/oauth-protected-resource/mcp\", scope=\"mcp:tools\""
                writeJsonResponse(
                    output = output,
                    statusCode = auth.statusCode,
                    body = JSONObject()
                        .put("error", auth.error ?: "Unauthorized")
                        .put("code", 401),
                    extraHeaders = mapOf("WWW-Authenticate" to wwwAuth),
                    headOnly = headOnly,
                )
                logRequest(parsed.method, parsed.path, auth.statusCode)
                return
            }

            when {
                parsed.method == "GET" && normalizedPath == "/sse" -> {
                    logRequest(parsed.method, parsed.path, 200)
                    handleSseStream(sock, output)
                }
                parsed.method == "GET" && normalizedPath == "/mcp" -> {
                    val accept = parsed.headers["accept"].orEmpty().lowercase()
                    if (accept.contains("text/event-stream")) {
                        logRequest(parsed.method, parsed.path, 200)
                        handleSseStream(sock, output)
                    } else {
                        writeJsonResponse(
                            output,
                            405,
                            JSONObject().put("error", "Use POST /mcp for JSON-RPC or send Accept: text/event-stream for SSE."),
                            extraHeaders = mapOf("Allow" to "POST, GET, DELETE, HEAD, OPTIONS"),
                        )
                        logRequest(parsed.method, parsed.path, 405)
                    }
                }
                headOnly && (normalizedPath == "/health" || normalizedPath == "/tools") -> {
                    writeRawResponse(output, 200, "application/json; charset=utf-8", ByteArray(0), CORS_HEADERS, headOnly = true)
                    logRequest(parsed.method, parsed.path, 200)
                }
                parsed.method == "DELETE" && normalizedPath == "/mcp" -> {
                    writeJsonResponse(output, 200, JSONObject().put("ok", true))
                    logRequest(parsed.method, parsed.path, 200)
                }
                parsed.method == "GET" && normalizedPath == "/health" -> {
                    val res = executeTool("health", JSONObject())
                    writeJsonResponse(output, res.httpStatus, res.payload)
                    logRequest(parsed.method, parsed.path, res.httpStatus)
                }
                parsed.method == "GET" && normalizedPath == "/tools" -> {
                    writeJsonResponse(output, 200, JSONObject().put("tools", buildToolsManifest()))
                    logRequest(parsed.method, parsed.path, 200)
                }
                parsed.method == "POST" && normalizedPath == "/tools/call" -> {
                    val status = handleRestToolCall(parsed, output)
                    logRequest(parsed.method, parsed.path, status)
                }
                parsed.method == "POST" && (normalizedPath == "/mcp" || normalizedPath == "/") -> {
                    val status = handleMcpJsonRpc(parsed, output)
                    logRequest(parsed.method, parsed.path, status)
                }
                else -> {
                    writeJsonResponse(
                        output,
                        404,
                        JSONObject().put("error", "Not found: ${parsed.method} ${parsed.path}"),
                        headOnly = headOnly,
                    )
                    logRequest(parsed.method, parsed.path, 404)
                }
            }
        }
    }

    private fun logRequest(method: String, path: String, statusCode: Int) {
        runCatching {
            onRequestLogged(
                BridgeRequestLogEntry(
                    timestampMs = System.currentTimeMillis(),
                    method = method,
                    path = path.take(96),
                    statusCode = statusCode,
                ),
            )
        }
    }

    private fun buildServerCard(): JSONObject = JSONObject()
        .put("\$schema", "https://static.modelcontextprotocol.io/schemas/mcp-server-card/v1.json")
        .put("protocolVersion", "2025-11-25")
        .put(
            "serverInfo",
            JSONObject()
                .put("name", "airpilot-root-mcp-bridge")
                .put("title", "AirPilot Root MCP Bridge")
                .put("version", serverVersion),
        )
        .put("description", "Local Android Root MCP + ngrok Bridge for shell, filesystem, screen capture, and input control.")
        .put(
            "transport",
            JSONObject()
                .put("type", "streamable-http")
                .put("endpoint", "/mcp"),
        )
        .put(
            "capabilities",
            JSONObject().put("tools", JSONObject().put("listChanged", false)),
        )
        .put(
            "authentication",
            JSONObject()
                .put("required", true)
                .put("schemes", JSONArray().put("oauth2").put("bearer")),
        )

    private fun handlePublicOAuthRoutes(
        req: HttpRequest,
        path: String,
        origin: String,
        output: OutputStream,
        headOnly: Boolean,
    ): Int? {
        val isGetOrHead = req.method == "GET" || headOnly
        when {
            isGetOrHead && (
                path == "/.well-known/mcp.json" ||
                    path == "/.well-known/mcp/server-card.json"
                ) -> {
                writeJsonResponse(output, 200, buildServerCard(), headOnly = headOnly)
                return 200
            }
            isGetOrHead && (
                path == "/.well-known/oauth-protected-resource" ||
                    path == "/.well-known/oauth-protected-resource/mcp"
                ) -> {
                writeJsonResponse(output, 200, oauthManager.protectedResourceMetadata(origin), headOnly = headOnly)
                return 200
            }
            isGetOrHead && (
                path == "/.well-known/oauth-authorization-server" ||
                    path == "/.well-known/oauth-authorization-server/mcp" ||
                    path == "/mcp/.well-known/oauth-authorization-server" ||
                    path == "/.well-known/openid-configuration" ||
                    path == "/.well-known/openid-configuration/mcp" ||
                    path == "/mcp/.well-known/openid-configuration"
                ) -> {
                writeJsonResponse(output, 200, oauthManager.authorizationServerMetadata(origin), headOnly = headOnly)
                return 200
            }
            req.method == "POST" && (path == "/oauth/register" || path == "/register") -> {
                val res = oauthManager.handleRegister(String(req.body, Charsets.UTF_8))
                writeOAuthResult(output, res)
                return res.statusCode
            }
            isGetOrHead && (path == "/oauth/authorize" || path == "/authorize") -> {
                val res = oauthManager.handleAuthorizeGet(req.query)
                writeOAuthResult(output, res, headOnly = headOnly)
                return res.statusCode
            }
            req.method == "POST" && (path == "/oauth/authorize" || path == "/authorize") -> {
                val res = oauthManager.handleAuthorizePost(String(req.body, Charsets.UTF_8), origin)
                writeOAuthResult(output, res)
                return res.statusCode
            }
            req.method == "POST" && (path == "/oauth/token" || path == "/token") -> {
                val res = oauthManager.handleToken(String(req.body, Charsets.UTF_8), req.headers["content-type"])
                writeOAuthResult(output, res)
                return res.statusCode
            }
            else -> return null
        }
    }

    private fun writeOAuthResult(output: OutputStream, res: McpOAuth2Manager.OAuthHttpResult, headOnly: Boolean = false) {
        val headers = LinkedHashMap<String, String>(CORS_HEADERS)
        headers.putAll(res.headers)
        writeRawResponse(output, res.statusCode, res.contentType, res.body.toByteArray(Charsets.UTF_8), headers, headOnly = headOnly)
    }

    private fun handleSseStream(sock: Socket, output: OutputStream) {
        sock.soTimeout = 0
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/event-stream; charset=utf-8\r\n")
            append("Cache-Control: no-cache, no-transform\r\n")
            append("Connection: keep-alive\r\n")
            append("X-Accel-Buffering: no\r\n")
            CORS_HEADERS.forEach { (k, v) -> append(k).append(": ").append(v).append("\r\n") }
            append("\r\n")
        }
        output.write(header.toByteArray(Charsets.UTF_8))
        output.write("event: endpoint\ndata: /mcp\n\n".toByteArray(Charsets.UTF_8))
        output.flush()

        while (running.get() && !sock.isClosed) {
            try {
                Thread.sleep(15_000L)
                val statusJson = JSONObject()
                    .put("root_enabled", isRootEnabled())
                    .put("ngrok_state", ngrokStatusProvider().state.name)
                    .put("uptime_ms", uptimeMs())
                output.write("event: ping\ndata: $statusJson\n\n".toByteArray(Charsets.UTF_8))
                output.flush()
            } catch (_: Throwable) {
                break
            }
        }
    }

    private fun handleRestToolCall(req: HttpRequest, output: OutputStream): Int {
        val bodyJson = runCatching { JSONObject(String(req.body, Charsets.UTF_8)) }.getOrNull()
            ?: run {
                writeJsonResponse(output, 400, JSONObject().put("error", "Request body must be valid JSON"))
                return 400
            }
        val toolName = bodyJson.optString("name").ifBlank { bodyJson.optString("tool") }.trim()
        val args = bodyJson.optJSONObject("arguments") ?: bodyJson.optJSONObject("args") ?: JSONObject()
        if (toolName.isEmpty()) {
            writeJsonResponse(output, 400, JSONObject().put("error", "Missing tool name"))
            return 400
        }
        val outcome = executeTool(toolName, args)
        writeJsonResponse(output, outcome.httpStatus, outcome.payload)
        return outcome.httpStatus
    }

    private fun handleMcpJsonRpc(req: HttpRequest, output: OutputStream): Int {
        val rpc = runCatching { JSONObject(String(req.body, Charsets.UTF_8)) }.getOrNull()
            ?: run {
                writeJsonResponse(output, 400, jsonRpcError(null, -32700, "Parse error"))
                return 400
            }
        val hasId = rpc.has("id") && !rpc.isNull("id")
        val id = if (rpc.has("id")) rpc.get("id") else JSONObject.NULL
        val method = rpc.optString("method").trim()
        val params = rpc.optJSONObject("params") ?: JSONObject()
        val sessionHeader = req.headers["mcp-session-id"]?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()
        val mcpHeaders = mapOf("Mcp-Session-Id" to sessionHeader)

        return when (method) {
            "initialize" -> {
                val clientVer = params.optString("protocolVersion").trim()
                val negotiatedVer = if (clientVer in SUPPORTED_MCP_VERSIONS) clientVer else "2025-03-26"
                val result = JSONObject()
                    .put("protocolVersion", negotiatedVer)
                    .put(
                        "capabilities",
                        JSONObject().put("tools", JSONObject().put("listChanged", false)),
                    )
                    .put(
                        "serverInfo",
                        JSONObject()
                            .put("name", "airpilot-root-mcp-bridge")
                            .put("version", serverVersion),
                    )
                writeJsonResponse(output, 200, jsonRpcResult(id, result), mcpHeaders)
                200
            }
            "notifications/initialized", "notifications/cancelled" -> {
                if (hasId) {
                    writeJsonResponse(output, 200, jsonRpcResult(id, JSONObject()), mcpHeaders)
                    200
                } else {
                    val headers = LinkedHashMap<String, String>(CORS_HEADERS).apply { putAll(mcpHeaders) }
                    writeRawResponse(output, 202, "application/json; charset=utf-8", ByteArray(0), headers)
                    202
                }
            }
            "ping" -> {
                writeJsonResponse(output, 200, jsonRpcResult(id, JSONObject()), mcpHeaders)
                200
            }
            "tools/list" -> {
                writeJsonResponse(output, 200, jsonRpcResult(id, JSONObject().put("tools", buildToolsManifest())), mcpHeaders)
                200
            }
            "resources/list" -> {
                writeJsonResponse(output, 200, jsonRpcResult(id, JSONObject().put("resources", JSONArray())), mcpHeaders)
                200
            }
            "prompts/list" -> {
                writeJsonResponse(output, 200, jsonRpcResult(id, JSONObject().put("prompts", JSONArray())), mcpHeaders)
                200
            }
            "tools/call" -> {
                val toolName = params.optString("name").trim()
                val args = params.optJSONObject("arguments") ?: JSONObject()
                if (toolName.isEmpty()) {
                    writeJsonResponse(output, 400, jsonRpcError(id, -32602, "Missing params.name"), mcpHeaders)
                    return 400
                }
                val outcome = executeTool(toolName, args)
                if (outcome.httpStatus == 403) {
                    writeJsonResponse(
                        output,
                        403,
                        jsonRpcError(id, -32003, outcome.payload.optString("error", "Forbidden")),
                        mcpHeaders,
                    )
                    return 403
                }
                val mcpResult = JSONObject()
                    .put(
                        "content",
                        JSONArray().put(
                            JSONObject()
                                .put("type", "text")
                                .put("text", outcome.payload.toString()),
                        ),
                    )
                    .put("structuredContent", outcome.payload)
                    .put("isError", outcome.isError)
                writeJsonResponse(output, 200, jsonRpcResult(id, mcpResult), mcpHeaders)
                200
            }
            else -> {
                if (method.startsWith("notifications/") && !hasId) {
                    val headers = LinkedHashMap<String, String>(CORS_HEADERS).apply { putAll(mcpHeaders) }
                    writeRawResponse(output, 202, "application/json; charset=utf-8", ByteArray(0), headers)
                    202
                } else {
                    writeJsonResponse(output, 404, jsonRpcError(id, -32601, "Method not found: $method"), mcpHeaders)
                    404
                }
            }
        }
    }

    private fun executeTool(name: String, args: JSONObject): ToolOutcome {
        return when (name) {
            "health" -> {
                val rootCheck = rootBroker.checkRootAvailability(timeoutSec = 3)
                val ngrok = ngrokStatusProvider()
                val activeStreams = streamSessions.values.count { it.active && it.expiresAtMs > System.currentTimeMillis() }
                ToolOutcome(
                    httpStatus = 200,
                    payload = JSONObject()
                        .put("status", "ok")
                        .put("version", serverVersion)
                        .put("bind", "$bindHost:$boundPort")
                        .put("root_enabled", isRootEnabled())
                        .put("root_available", rootCheck.available)
                        .put("root_uid", rootCheck.uidOutput)
                        .put("broker_mode", brokerModeProvider().id)
                        .put("ngrok_state", ngrok.state.name)
                        .put("public_url", ngrok.publicUrl ?: JSONObject.NULL)
                        .put("uptime_ms", uptimeMs())
                        .put("active_streams", activeStreams),
                )
            }

            "device.shell_su" -> {
                val cmd = args.optString("cmd")
                val timeoutSec = args.optInt("timeout_sec", RootBroker.DEFAULT_TIMEOUT_SEC)
                val confirmDestructive = args.optBoolean("confirm_destructive", false)
                val res = rootBroker.execShell(cmd, timeoutSec, confirmDestructive, "device.shell_su")
                ToolOutcome(
                    httpStatus = res.httpStatus,
                    payload = JSONObject()
                        .put("allowed", res.allowed)
                        .put("exit_code", res.exitCode)
                        .put("stdout", res.stdout)
                        .put("stderr", res.stderr)
                        .put("timed_out", res.timedOut)
                        .put("duration_ms", res.durationMs)
                        .put("cmd_hash", res.cmdHash)
                        .put("confirmed_destructive", res.confirmedDestructive)
                        .apply { if (res.error != null) put("error", res.error) },
                )
            }

            "device.fs_list" -> {
                val path = args.optString("path", "/")
                val maxEntries = args.optInt("max_entries", 200)
                val res = rootBroker.listDirectory(path, maxEntries)
                val entries = res.stdout.lines().filter { it.isNotBlank() }
                ToolOutcome(
                    httpStatus = res.httpStatus,
                    payload = JSONObject()
                        .put("path", path)
                        .put("allowed", res.allowed)
                        .put("exit_code", res.exitCode)
                        .put("entries", JSONArray(entries))
                        .put("stderr", res.stderr)
                        .put("duration_ms", res.durationMs)
                        .apply { if (res.error != null) put("error", res.error) },
                )
            }

            "device.fs_read" -> {
                val path = args.optString("path")
                val offset = args.optLong("offset", 0L)
                val limit = args.optInt("limit", 65_536)
                val encoding = args.optString("encoding", "utf8").lowercase()
                val res = rootBroker.readFileSlice(path, offset, limit)
                val encodedData = if (encoding == "base64") {
                    Base64.getEncoder().encodeToString(res.data)
                } else {
                    String(res.data, Charsets.UTF_8)
                }
                ToolOutcome(
                    httpStatus = res.httpStatus,
                    payload = JSONObject()
                        .put("path", path)
                        .put("allowed", res.allowed)
                        .put("offset", offset.coerceAtLeast(0L))
                        .put("limit", limit.coerceIn(1, maxPayloadBytes))
                        .put("bytes_read", res.data.size)
                        .put("encoding", if (encoding == "base64") "base64" else "utf8")
                        .put("content", encodedData)
                        .put("sha256", res.sha256)
                        .put("eof", res.data.size < limit.coerceIn(1, maxPayloadBytes))
                        .put("duration_ms", res.durationMs)
                        .apply { if (res.error != null) put("error", res.error) },
                )
            }

            "device.fs_write" -> {
                val path = args.optString("path")
                val content = args.optString("content")
                val encoding = args.optString("encoding", "utf8").lowercase()
                val append = args.optBoolean("append", false)
                val confirmDestructive = args.optBoolean("confirm_destructive", false)
                val payloadBytes = try {
                    if (encoding == "base64") {
                        Base64.getDecoder().decode(content)
                    } else {
                        content.toByteArray(Charsets.UTF_8)
                    }
                } catch (_: IllegalArgumentException) {
                    return ToolOutcome(400, JSONObject().put("error", "Invalid base64 content"))
                }
                val res = rootBroker.writeFileVerified(path, payloadBytes, append, confirmDestructive)
                ToolOutcome(
                    httpStatus = res.httpStatus,
                    payload = JSONObject()
                        .put("path", res.path)
                        .put("allowed", res.allowed)
                        .put("bytes_written", res.bytesWritten)
                        .put("sha256_before", res.sha256Before ?: JSONObject.NULL)
                        .put("sha256_after", res.sha256After ?: JSONObject.NULL)
                        .put("verified", res.verified)
                        .put("duration_ms", res.durationMs)
                        .apply { if (res.error != null) put("error", res.error) },
                )
            }

            "device.screen_capture" -> {
                val chunkSize = args.optInt("chunk_size", 0)
                val chunkIndex = args.optInt("chunk_index", 0).coerceAtLeast(0)
                val res = rootBroker.captureScreenPng()
                if (!res.allowed || res.httpStatus != 200) {
                    return ToolOutcome(
                        res.httpStatus,
                        JSONObject()
                            .put("allowed", res.allowed)
                            .put("error", res.error ?: "Screen capture failed"),
                    )
                }
                val b64Full = Base64.getEncoder().encodeToString(res.data)
                val obj = JSONObject()
                    .put("allowed", true)
                    .put("mime_type", "image/png")
                    .put("size_bytes", res.data.size)
                    .put("sha256", res.sha256)
                    .put("duration_ms", res.durationMs)
                if (chunkSize > 0) {
                    val safeChunkSize = chunkSize.coerceIn(4096, maxPayloadBytes)
                    val totalChunks = maxOf(1, ceil(b64Full.length.toDouble() / safeChunkSize).toInt())
                    val start = min(chunkIndex * safeChunkSize, b64Full.length)
                    val end = min(start + safeChunkSize, b64Full.length)
                    obj.put("encoding", "base64_chunk")
                        .put("chunk_index", chunkIndex)
                        .put("total_chunks", totalChunks)
                        .put("data", b64Full.substring(start, end))
                } else {
                    obj.put("encoding", "base64")
                        .put("data", b64Full)
                }
                ToolOutcome(200, obj)
            }

            "device.screen_stream" -> handleScreenStreamTool(args)

            "device.input_control" -> {
                val action = args.optString("action")
                val x = if (args.has("x")) args.optInt("x") else null
                val y = if (args.has("y")) args.optInt("y") else null
                val x2 = if (args.has("x2")) args.optInt("x2") else null
                val y2 = if (args.has("y2")) args.optInt("y2") else null
                val durationMs = if (args.has("duration_ms")) args.optInt("duration_ms") else null
                val text = if (args.has("text")) args.optString("text") else null
                val keycode = if (args.has("keycode")) args.optString("keycode") else null
                val res = rootBroker.dispatchInput(action, x, y, x2, y2, durationMs, text, keycode)
                ToolOutcome(
                    httpStatus = res.httpStatus,
                    payload = JSONObject()
                        .put("allowed", res.allowed)
                        .put("action", action)
                        .put("exit_code", res.exitCode)
                        .put("stdout", res.stdout)
                        .put("stderr", res.stderr)
                        .put("duration_ms", res.durationMs)
                        .apply { if (res.error != null) put("error", res.error) },
                )
            }

            else -> ToolOutcome(404, JSONObject().put("error", "Unknown tool: $name"))
        }
    }

    private fun handleScreenStreamTool(args: JSONObject): ToolOutcome {
        if (!isRootEnabled()) {
            return ToolOutcome(
                403,
                JSONObject()
                    .put("allowed", false)
                    .put("error", "Root broker is disabled. Enable Root Broker to stream screen."),
            )
        }
        val action = args.optString("action", "start").trim().lowercase()
        val now = System.currentTimeMillis()
        streamSessions.entries.removeIf { (_, s) -> !s.active || s.expiresAtMs <= now }

        return when (action) {
            "start" -> {
                val ttlSec = args.optInt("ttl_sec", 60).coerceIn(5, 300)
                val fps = args.optInt("fps", 2).coerceIn(1, 10)
                val sessionId = UUID.randomUUID().toString()
                val session = StreamSession(
                    id = sessionId,
                    createdAtMs = now,
                    expiresAtMs = now + ttlSec * 1000L,
                    fps = fps,
                )
                session.expiryFuture = scheduler?.schedule(
                    {
                        session.active = false
                        streamSessions.remove(sessionId)
                    },
                    ttlSec.toLong(),
                    TimeUnit.SECONDS,
                )
                streamSessions[sessionId] = session
                ToolOutcome(
                    200,
                    JSONObject()
                        .put("session_id", sessionId)
                        .put("status", "active")
                        .put("ttl_sec", ttlSec)
                        .put("fps", fps)
                        .put("expires_at_ms", session.expiresAtMs),
                )
            }
            "status" -> {
                val id = args.optString("session_id").trim()
                val s = if (id.isNotEmpty()) streamSessions[id] else streamSessions.values.firstOrNull()
                if (s == null || !s.active || s.expiresAtMs <= now) {
                    ToolOutcome(200, JSONObject().put("status", "stopped").put("active_sessions", streamSessions.size))
                } else {
                    ToolOutcome(
                        200,
                        JSONObject()
                            .put("session_id", s.id)
                            .put("status", "active")
                            .put("fps", s.fps)
                            .put("frames_served", s.frameSeq.get())
                            .put("remaining_ttl_ms", (s.expiresAtMs - now).coerceAtLeast(0L)),
                    )
                }
            }
            "frame" -> {
                val id = args.optString("session_id").trim()
                val s = streamSessions[id]
                if (s == null || !s.active || s.expiresAtMs <= now) {
                    return ToolOutcome(404, JSONObject().put("error", "Stream session not found or TTL expired"))
                }
                val cap = rootBroker.captureScreenPng(timeoutSec = 10)
                if (!cap.allowed || cap.httpStatus != 200) {
                    return ToolOutcome(cap.httpStatus, JSONObject().put("error", cap.error ?: "Frame capture failed"))
                }
                val seq = s.frameSeq.incrementAndGet()
                ToolOutcome(
                    200,
                    JSONObject()
                        .put("session_id", s.id)
                        .put("frame_seq", seq)
                        .put("mime_type", "image/png")
                        .put("sha256", cap.sha256)
                        .put("size_bytes", cap.data.size)
                        .put("remaining_ttl_ms", (s.expiresAtMs - System.currentTimeMillis()).coerceAtLeast(0L))
                        .put("encoding", "base64")
                        .put("data", Base64.getEncoder().encodeToString(cap.data)),
                )
            }
            "stop" -> {
                val id = args.optString("session_id").trim()
                if (id.isNotEmpty()) {
                    val removed = streamSessions.remove(id)
                    removed?.active = false
                    removed?.expiryFuture?.cancel(false)
                } else {
                    streamSessions.values.forEach {
                        it.active = false
                        it.expiryFuture?.cancel(false)
                    }
                    streamSessions.clear()
                }
                ToolOutcome(200, JSONObject().put("status", "stopped"))
            }
            else -> ToolOutcome(400, JSONObject().put("error", "Unsupported stream action: $action"))
        }
    }

    private fun buildToolsManifest(): JSONArray = JSONArray().apply {
        put(
            toolDef(
                "health",
                "Return bridge health, root status, ngrok public URL, and uptime.",
                emptyMap(),
                readOnly = true,
                destructive = false,
                idempotent = true,
            ),
        )
        put(
            toolDef(
                "device.shell_su",
                "Execute an isolated command via su -c with timeout (<=120s), destructive guardrails, and JSONL audit logging.",
                mapOf(
                    "cmd" to "string",
                    "timeout_sec" to "integer",
                    "confirm_destructive" to "boolean",
                ),
                required = listOf("cmd"),
                readOnly = false,
                destructive = true,
                idempotent = false,
            ),
        )
        put(
            toolDef(
                "device.fs_list",
                "List directory entries via RootBroker.",
                mapOf("path" to "string", "max_entries" to "integer"),
                required = listOf("path"),
                readOnly = true,
                destructive = false,
                idempotent = true,
            ),
        )
        put(
            toolDef(
                "device.fs_read",
                "Read a file slice with offset, limit, and SHA-256 checksum.",
                mapOf("path" to "string", "offset" to "integer", "limit" to "integer", "encoding" to "string"),
                required = listOf("path"),
                readOnly = true,
                destructive = false,
                idempotent = true,
            ),
        )
        put(
            toolDef(
                "device.fs_write",
                "Write file content via RootBroker with pre/post SHA-256 verification.",
                mapOf("path" to "string", "content" to "string", "encoding" to "string", "append" to "boolean", "confirm_destructive" to "boolean"),
                required = listOf("path", "content"),
                readOnly = false,
                destructive = true,
                idempotent = false,
            ),
        )
        put(
            toolDef(
                "device.screen_capture",
                "Capture device screen as PNG via su -c screencap -p with SHA-256 and optional chunking.",
                mapOf("chunk_size" to "integer", "chunk_index" to "integer"),
                readOnly = true,
                destructive = false,
                idempotent = true,
            ),
        )
        put(
            toolDef(
                "device.screen_stream",
                "Manage a TTL-bounded temporary screen streaming session (start, status, frame, stop).",
                mapOf("action" to "string", "ttl_sec" to "integer", "fps" to "integer", "session_id" to "string"),
                readOnly = false,
                destructive = false,
                idempotent = false,
            ),
        )
        put(
            toolDef(
                "device.input_control",
                "Inject tap, swipe, text, or keyevent input via su -c input.",
                mapOf("action" to "string", "x" to "integer", "y" to "integer", "x2" to "integer", "y2" to "integer", "duration_ms" to "integer", "text" to "string", "keycode" to "string"),
                required = listOf("action"),
                readOnly = false,
                destructive = true,
                idempotent = false,
            ),
        )
    }

    private fun toolDef(
        name: String,
        description: String,
        properties: Map<String, String>,
        required: List<String> = emptyList(),
        readOnly: Boolean = false,
        destructive: Boolean = false,
        idempotent: Boolean = false,
    ): JSONObject {
        val propsObj = JSONObject()
        properties.forEach { (k, type) ->
            propsObj.put(k, JSONObject().put("type", type))
        }
        val schema = JSONObject()
            .put("type", "object")
            .put("properties", propsObj)
            .apply {
                if (required.isNotEmpty()) put("required", JSONArray(required))
            }
        val annotations = JSONObject()
            .put("readOnlyHint", readOnly)
            .put("destructiveHint", destructive)
            .put("idempotentHint", idempotent)
            .put("openWorldHint", false)
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put("inputSchema", schema)
            .put("annotations", annotations)
    }

    private fun jsonRpcResult(id: Any?, result: JSONObject): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id ?: JSONObject.NULL)
        .put("result", result)

    private fun jsonRpcError(id: Any?, code: Int, message: String): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id ?: JSONObject.NULL)
        .put(
            "error",
            JSONObject()
                .put("code", code)
                .put("message", message),
        )

    private fun readHttpRequest(input: BufferedInputStream, output: OutputStream): HttpRequest? {
        val headerBuf = ByteArrayOutputStream()
        var state = 0
        while (headerBuf.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) {
                if (headerBuf.size() == 0) return null
                break
            }
            headerBuf.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (state == 4) break
        }
        val headerText = headerBuf.toString(Charsets.ISO_8859_1.name())
        val lines = headerText.split("\r\n")
        val requestLine = lines.firstOrNull()?.trim().orEmpty()
        if (requestLine.isEmpty()) return null
        val parts = requestLine.split(' ')
        if (parts.size < 2) throw IllegalArgumentException("Bad request line")

        val method = parts[0].uppercase()
        val rawTarget = parts[1]
        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val query = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else null

        val headers = LinkedHashMap<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                headers[key] = value
            }
        }

        if (headers["expect"]?.equals("100-continue", ignoreCase = true) == true) {
            output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            output.flush()
        }

        val transferEncoding = headers["transfer-encoding"].orEmpty().lowercase()
        val body = if (transferEncoding.contains("chunked")) {
            readChunkedBody(input)
        } else {
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLength < 0) throw IllegalArgumentException("Negative content length")
            if (contentLength > maxPayloadBytes) {
                throw PayloadTooLargeException("Request body ($contentLength bytes) exceeds max_payload_bytes ($maxPayloadBytes)")
            }
            val buf = ByteArray(contentLength)
            var offset = 0
            while (offset < contentLength) {
                val n = input.read(buf, offset, contentLength - offset)
                if (n <= 0) break
                offset += n
            }
            if (offset == contentLength) buf else buf.copyOf(offset)
        }
        return HttpRequest(method, path, query, headers, body)
    }

    private fun readChunkedBody(input: BufferedInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readAsciiLine(input) ?: break
            val hexPart = sizeLine.substringBefore(';').trim()
            val chunkSize = hexPart.toIntOrNull(16) ?: throw IllegalArgumentException("Invalid chunk size")
            if (chunkSize == 0) {
                // Consume optional trailing headers until empty CRLF line
                while (true) {
                    val trailer = readAsciiLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                break
            }
            if (out.size() + chunkSize > maxPayloadBytes) {
                throw PayloadTooLargeException("Chunked body exceeds max_payload_bytes ($maxPayloadBytes)")
            }
            var remaining = chunkSize
            val buf = ByteArray(min(8192, chunkSize))
            while (remaining > 0) {
                val n = input.read(buf, 0, min(buf.size, remaining))
                if (n <= 0) throw IOException("Unexpected EOF in chunked body")
                out.write(buf, 0, n)
                remaining -= n
            }
            // Consume CRLF terminating this chunk
            readAsciiLine(input)
        }
        return out.toByteArray()
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        var prev = -1
        while (sb.length < 4096) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (prev == '\r'.code && b == '\n'.code) {
                if (sb.isNotEmpty()) sb.setLength(sb.length - 1)
                return sb.toString()
            }
            sb.append(b.toChar())
            prev = b
        }
        return sb.toString()
    }

    private fun writeJsonResponse(
        output: OutputStream,
        statusCode: Int,
        body: JSONObject,
        extraHeaders: Map<String, String> = emptyMap(),
        headOnly: Boolean = false,
    ) {
        val merged = LinkedHashMap<String, String>(CORS_HEADERS)
        merged.putAll(extraHeaders)
        writeRawResponse(output, statusCode, "application/json; charset=utf-8", body.toString().toByteArray(Charsets.UTF_8), merged, headOnly = headOnly)
    }

    private fun writeRawResponse(
        output: OutputStream,
        statusCode: Int,
        contentType: String,
        bytes: ByteArray,
        extraHeaders: Map<String, String> = emptyMap(),
        headOnly: Boolean = false,
    ) {
        val reason = when (statusCode) {
            200 -> "OK"
            201 -> "Created"
            202 -> "Accepted"
            204 -> "No Content"
            302 -> "Found"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            413 -> "Payload Too Large"
            504 -> "Gateway Timeout"
            else -> "Internal Server Error"
        }
        val sb = StringBuilder()
            .append("HTTP/1.1 ").append(statusCode).append(' ').append(reason).append("\r\n")
            .append("Content-Type: ").append(contentType).append("\r\n")
            .append("Content-Length: ").append(bytes.size).append("\r\n")
            .append("Cache-Control: no-store\r\n")
            .append("Connection: close\r\n")
        extraHeaders.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        if (!headOnly && bytes.isNotEmpty()) {
            output.write(bytes)
        }
        output.flush()
    }

    private class PayloadTooLargeException(message: String) : IOException(message)
}
