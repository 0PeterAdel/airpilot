// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.providers

import android.util.Base64
import android.util.Log
import io.airpilot.android.agent.ActionParser
import io.airpilot.android.agent.PromptBuilder
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Bidirectional WebSocket transport for Google Gemini Live API (`BidiGenerateContent`).
 * Supports:
 * - Real-time 16 kHz PCM16LE mic audio streaming
 * - Strictly <= 1 FPS JPEG screen frame streaming
 * - 24 kHz PCM16LE assistant audio playback + barge-in interruption
 * - Tool calling (`toolCall` -> `toolResponse`)
 * - Context window compression and automatic session resumption on `goAway`
 */
class GeminiLiveTransport(
    private val model: String,
    private val apiKey: String,
    private val baseUrl: String = ProviderType.GEMINI.defaultBaseUrl,
    private val callbacks: Callbacks,
    private val client: OkHttpClient = defaultWsClient(),
    private val memoryBlock: String = "",
) : AutoCloseable {

    interface Callbacks {
        fun onReady()
        fun onAudioOut(pcm24k: ByteArray)
        fun onTranscript(text: String)
        fun onInterrupted()
        fun onToolCall(callId: String, name: String, args: JSONObject)
        fun onError(message: String)
        fun onClosed()
    }

    companion object {
        const val MIN_FRAME_INTERVAL_MS = 1000L // Idle Gemini Live video cap: <= 1 FPS
        const val FORCE_FRAME_INTERVAL_MS = 300L // Immediate post-action screen refresh guard

        fun defaultWsClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()

        fun buildWsUrl(restBaseUrl: String): String {
            val trimmed = restBaseUrl.trim().trimEnd('/')
            if ((trimmed.startsWith("wss://") || trimmed.startsWith("ws://")) && trimmed.contains("BidiGenerateContent")) {
                return trimmed
            }
            val uri = URI(trimmed)
            val scheme = if (uri.scheme == "http" || uri.scheme == "ws") "ws" else "wss"
            val host = uri.authority ?: "generativelanguage.googleapis.com"
            val version = uri.path.split('/').firstOrNull { it.startsWith("v") } ?: "v1beta"
            return "$scheme://$host/ws/google.ai.generativelanguage.$version.GenerativeService.BidiGenerateContent"
        }

        fun buildSetupPayload(
            model: String,
            systemInstruction: String = PromptBuilder.GEMINI_LIVE_SYSTEM_PROMPT,
            tools: JSONArray = ActionParser.liveToolDeclarations(),
            resumptionHandle: String? = null,
        ): JSONObject {
            val resource = if (model.startsWith("models/")) model else "models/$model"
            val resumption = JSONObject()
            if (!resumptionHandle.isNullOrBlank()) {
                resumption.put("handle", resumptionHandle)
            }
            val setup = JSONObject()
                .put("model", resource)
                .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO")))
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
                .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", tools)))
                .put("outputAudioTranscription", JSONObject())
                .put("inputAudioTranscription", JSONObject())
                .put("realtimeInputConfig", JSONObject().put("activityHandling", "START_OF_ACTIVITY_INTERRUPTS"))
                .put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))
                .put("sessionResumption", resumption)
            return JSONObject().put("setup", setup)
        }
    }

    private val closed = AtomicBoolean(false)
    private val ready = AtomicBoolean(false)
    private val lastFrameAtMs = AtomicLong(0L)
    @Volatile private var ws: WebSocket? = null
    @Volatile private var resumptionHandle: String? = null
    @Volatile private var rotating = false

    fun connect() {
        if (closed.get()) return
        if (apiKey.isBlank()) {
            callbacks.onError("Missing Gemini API key")
            return
        }
        val url = buildWsUrl(baseUrl)
        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .build()

        ws = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val sysPrompt = if (memoryBlock.isNotBlank()) {
                        "${PromptBuilder.GEMINI_LIVE_SYSTEM_PROMPT}\n\n$memoryBlock"
                    } else {
                        PromptBuilder.GEMINI_LIVE_SYSTEM_PROMPT
                    }
                    val setup = buildSetupPayload(model = model, systemInstruction = sysPrompt, resumptionHandle = resumptionHandle)
                    webSocket.send(setup.toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleServerMessage(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                    handleServerMessage(bytes.utf8())
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (closed.get()) return
                    val code = response?.code
                    if (!rotating && resumptionHandle != null && ready.get()) {
                        rotateSocket()
                        return
                    }
                    val detail = sanitizeError(t.message ?: t.javaClass.simpleName, apiKey)
                    callbacks.onError(if (code != null) "Gemini Live HTTP $code: $detail" else "Gemini Live error: $detail")
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (closed.get() || rotating) return
                    callbacks.onClosed()
                }
            },
        )
    }

    fun sendAudioChunk(pcm16k: ByteArray) {
        if (closed.get() || !ready.get() || pcm16k.isEmpty()) return
        val msg = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject()
                    .put("mimeType", "audio/pcm;rate=16000")
                    .put("data", encodeBase64(pcm16k)),
            ),
        )
        ws?.send(msg.toString())
    }

    fun sendScreenFrame(
        jpeg: ByteArray,
        nowMs: Long = System.currentTimeMillis(),
        force: Boolean = false,
    ): Boolean {
        if (closed.get() || !ready.get() || jpeg.isEmpty()) return false
        val minGap = if (force) FORCE_FRAME_INTERVAL_MS else MIN_FRAME_INTERVAL_MS
        val prev = lastFrameAtMs.get()
        if (nowMs - prev < minGap) return false
        if (!lastFrameAtMs.compareAndSet(prev, nowMs)) return false
        val msg = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "video",
                JSONObject()
                    .put("mimeType", "image/jpeg")
                    .put("data", encodeBase64(jpeg)),
            ),
        )
        return ws?.send(msg.toString()) == true
    }

    fun sendTextContext(text: String) {
        if (closed.get() || !ready.get() || text.isBlank()) return
        val msg = JSONObject().put("realtimeInput", JSONObject().put("text", text))
        ws?.send(msg.toString())
    }

    fun sendToolResponse(callId: String, name: String, responseObj: JSONObject) {
        if (closed.get()) return
        val fnResp = JSONObject()
            .put("id", callId)
            .put("name", name)
            .put("response", responseObj)
        val payload = JSONObject().put(
            "toolResponse",
            JSONObject().put("functionResponses", JSONArray().put(fnResp)),
        )
        ws?.send(payload.toString())
    }

    internal fun handleServerMessage(raw: String) {
        if (closed.get()) return
        val msg = runCatching { JSONObject(raw) }.getOrNull() ?: return

        msg.optJSONObject("error")?.let { err ->
            val detail = sanitizeError(err.optString("message", err.optString("status", "unknown")), apiKey)
            callbacks.onError("Gemini Live error: $detail")
            return
        }

        val resumption = msg.optJSONObject("sessionResumptionUpdate") ?: msg.optJSONObject("session_resumption_update")
        if (resumption != null) {
            val handle = resumption.optString("newHandle", resumption.optString("new_handle", ""))
            if (handle.isNotBlank()) resumptionHandle = handle
        }

        if (msg.has("goAway") || msg.has("go_away")) {
            if (resumptionHandle != null) rotateSocket()
        }

        if (msg.has("setupComplete") || msg.has("setup_complete")) {
            val wasReady = ready.getAndSet(true)
            rotating = false
            if (!wasReady) callbacks.onReady()
            return
        }

        val toolCall = msg.optJSONObject("toolCall")
        if (toolCall != null) {
            val calls = toolCall.optJSONArray("functionCalls")
            if (calls != null) {
                for (i in 0 until calls.length()) {
                    val fc = calls.optJSONObject(i) ?: continue
                    val id = fc.optString("id", "")
                    val name = fc.optString("name", "")
                    val args = fc.optJSONObject("args") ?: JSONObject()
                    if (name.isNotBlank()) callbacks.onToolCall(id, name, args)
                }
            }
        }

        val serverContent = msg.optJSONObject("serverContent") ?: msg.optJSONObject("server_content") ?: return
        if (serverContent.optBoolean("interrupted", false)) {
            callbacks.onInterrupted()
            return
        }

        val outTx = serverContent.optJSONObject("outputTranscription") ?: serverContent.optJSONObject("output_transcription")
        outTx?.optString("text", "")?.takeIf { it.isNotBlank() }?.let(callbacks::onTranscript)

        val modelTurn = serverContent.optJSONObject("modelTurn") ?: serverContent.optJSONObject("model_turn") ?: return
        val parts = modelTurn.optJSONArray("parts") ?: return
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optBoolean("thought", false)) continue
            val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data")
            if (inline != null) {
                val b64 = inline.optString("data", "")
                if (b64.isNotEmpty()) {
                    val audio = decodeBase64(b64)
                    if (audio.isNotEmpty()) callbacks.onAudioOut(audio)
                }
            }
            val text = part.optString("text", "")
            if (text.isNotBlank()) callbacks.onTranscript(text)
        }
    }

    private fun rotateSocket() {
        if (closed.get() || rotating) return
        rotating = true
        Log.i("AirPilot", "Rotating Gemini Live WebSocket using resumption handle")
        val old = ws
        ws = null
        old?.close(1000, "resuming")
        connect()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        ready.set(false)
        ws?.close(1000, "session ended")
        ws = null
    }

    private fun decodeBase64(b64: String): ByteArray =
        try {
            Base64.decode(b64, Base64.DEFAULT)
        } catch (_: Throwable) {
            java.util.Base64.getDecoder().decode(b64)
        }
}
