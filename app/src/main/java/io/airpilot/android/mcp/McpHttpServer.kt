// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.mcp

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight embedded HTTP/1.1 Streamable HTTP server for MCP (`POST /mcp`, `GET /health`).
 * Requires constant-time Bearer token validation on `/mcp` and enforces a 256 KB body limit.
 */
class McpHttpServer(
    private val port: Int = McpConstants.DEFAULT_PORT,
    private val tokenProvider: () -> String,
    private val dispatcher: McpServerDispatcher,
) : AutoCloseable {
    companion object {
        private const val MAX_BODY_BYTES = 256 * 1024
        private const val MAX_HEADER_BYTES = 16 * 1024
    }

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "AirPilot-McpHttp").apply { isDaemon = true }
    }

    val actualPort: Int
        get() = serverSocket?.localPort ?: port

    fun isRunning(): Boolean = running.get()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val ss = ServerSocket(port)
        ss.reuseAddress = true
        serverSocket = ss
        pool.execute {
            while (running.get()) {
                val socket = runCatching { ss.accept() }.getOrNull() ?: break
                pool.execute { handleSocket(socket) }
            }
        }
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        pool.shutdownNow()
    }

    private fun handleSocket(socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 15_000
                val input = BufferedInputStream(s.getInputStream())
                val output = s.getOutputStream()

                val headerBlock = readHeaders(input) ?: return
                val lines = headerBlock.split("\r\n")
                val reqLine = lines.firstOrNull()?.split(' ') ?: return
                if (reqLine.size < 2) {
                    writeResponse(output, 400, "Bad Request", "application/json", """{"error":"Bad request"}""")
                    return
                }
                val method = reqLine[0].uppercase()
                val path = reqLine[1].substringBefore('?')
                val headers = mutableMapOf<String, String>()
                for (i in 1 until lines.size) {
                    val idx = lines[i].indexOf(':')
                    if (idx > 0) {
                        headers[lines[i].substring(0, idx).trim().lowercase()] =
                            lines[i].substring(idx + 1).trim()
                    }
                }

                if (path == McpConstants.HEALTH_PATH && method == "GET") {
                    val ok = JSONObject()
                        .put("ok", true)
                        .put("server", McpConstants.SERVER_NAME)
                        .put("protocol", McpConstants.PROTOCOL_VERSION)
                        .toString()
                    writeResponse(output, 200, "OK", "application/json", ok)
                    return
                }

                if (path != McpConstants.MCP_PATH) {
                    writeResponse(output, 404, "Not Found", "application/json", """{"error":"Not found"}""")
                    return
                }

                if (method == "OPTIONS") {
                    writeResponse(output, 204, "No Content", "text/plain", "")
                    return
                }

                if (method != "POST") {
                    writeResponse(output, 405, "Method Not Allowed", "application/json", """{"error":"Use POST /mcp"}""")
                    return
                }

                val expectedToken = tokenProvider().trim()
                val authHeader = headers["authorization"].orEmpty()
                val suppliedToken = if (authHeader.startsWith("Bearer ", ignoreCase = true)) {
                    authHeader.substring(7).trim()
                } else ""
                if (expectedToken.isEmpty() || !constantTimeEquals(expectedToken, suppliedToken)) {
                    writeResponse(output, 401, "Unauthorized", "application/json", """{"error":"Invalid bearer token"}""")
                    return
                }

                val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                if (contentLength < 0 || contentLength > MAX_BODY_BYTES) {
                    writeResponse(output, 413, "Payload Too Large", "application/json", """{"error":"Body too large"}""")
                    return
                }
                val bodyBytes = readFixed(input, contentLength)
                val body = String(bodyBytes, StandardCharsets.UTF_8)
                val rpcReq = runCatching { JSONObject(body) }.getOrNull()
                if (rpcReq == null) {
                    val err = McpJsonRpc.error(null, -32700, "Parse error").toString()
                    writeResponse(output, 400, "Bad Request", "application/json", err)
                    return
                }

                val rpcRes = runBlocking { dispatcher.handle(rpcReq) }
                if (rpcRes == null) {
                    writeResponse(output, 202, "Accepted", "application/json", "")
                } else {
                    writeResponse(output, 200, "OK", "application/json", rpcRes.toString())
                }
            }
        }
    }

    private fun readHeaders(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        var matched = 0
        while (out.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) {
                return out.toString(StandardCharsets.ISO_8859_1.name()).trimEnd('\r', '\n')
            }
        }
        return null
    }

    private fun readFixed(input: BufferedInputStream, length: Int): ByteArray {
        if (length == 0) return ByteArray(0)
        val buf = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buf, offset, length - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == length) buf else buf.copyOf(offset)
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(StandardCharsets.UTF_8), b.toByteArray(StandardCharsets.UTF_8))

    private fun writeResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: String,
    ) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: $contentType; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: Authorization, Content-Type, Accept, Mcp-Session-Id\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(head.toByteArray(StandardCharsets.ISO_8859_1))
        if (bytes.isNotEmpty()) output.write(bytes)
        output.flush()
    }
}
