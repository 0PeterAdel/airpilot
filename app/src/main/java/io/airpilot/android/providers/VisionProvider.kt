package io.airpilot.android.providers

import android.util.Base64
import io.airpilot.android.agent.ActionParser
import io.airpilot.android.agent.AgentPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

interface VisionProvider {
    val name: String
    suspend fun planStep(systemPrompt: String, userPrompt: String, screenshotJpeg: ByteArray?): AgentPlan
    suspend fun testConnection(): Result<String>
}

object VisionProviderFactory {
    fun create(config: ProviderConfig, client: OkHttpClient = defaultHttpClient()): VisionProvider {
        val baseUrl = ProviderConfig.validateBaseUrl(config.baseUrl)
        return when (config.providerType) {
            ProviderType.GEMINI -> GeminiVisionProvider(
                model = config.visionModel,
                apiKey = config.effectiveVisionKey(),
                baseUrl = baseUrl,
                client = client,
            )
            else -> OpenAICompatibleVisionProvider(
                vendorName = config.providerType.id,
                model = config.visionModel,
                apiKey = config.effectiveVisionKey(),
                baseUrl = baseUrl,
                client = client,
            )
        }
    }

    fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
}

private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

/**
 * Direct Google Gemini REST adapter (`generateContent`).
 * Works with Google AI Studio Free Tier keys with zero SDK bloat.
 */
class GeminiVisionProvider(
    private val model: String,
    private val apiKey: String,
    private val baseUrl: String,
    private val client: OkHttpClient = VisionProviderFactory.defaultHttpClient(),
) : VisionProvider {
    override val name: String = "gemini:$model"

    override suspend fun planStep(
        systemPrompt: String,
        userPrompt: String,
        screenshotJpeg: ByteArray?,
    ): AgentPlan = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw IOException("Missing Gemini API key")
        val cleanModel = model.removePrefix("models/")
        val url = "$baseUrl/models/$cleanModel:generateContent"

        val parts = JSONArray()
        if (screenshotJpeg != null && screenshotJpeg.isNotEmpty()) {
            parts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "image/jpeg")
                        .put("data", encodeBase64(screenshotJpeg)),
                ),
            )
        }
        parts.put(JSONObject().put("text", userPrompt))

        val payload = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.15)
                    .put("maxOutputTokens", 768)
                    .put("responseMimeType", "application/json"),
            )

        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        client.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Gemini HTTP ${resp.code}: ${sanitizeError(body, apiKey)}")
            }
            val text = extractGeminiText(JSONObject(body))
            ActionParser.parsePlanJson(text)
        }
    }

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (apiKey.isBlank()) throw IOException("Gemini API key is empty")
            val cleanModel = model.removePrefix("models/")
            val payload = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "Reply with OK")))))
                .put("generationConfig", JSONObject().put("maxOutputTokens", 16))
            val req = Request.Builder()
                .url("$baseUrl/models/$cleanModel:generateContent")
                .header("x-goog-api-key", apiKey)
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: ${sanitizeError(body, apiKey)}")
                val reply = extractGeminiText(JSONObject(body)).trim()
                "Connected ($cleanModel): ${reply.take(40)}"
            }
        }
    }

    companion object {
        fun extractGeminiText(root: JSONObject): String {
            val candidates = root.optJSONArray("candidates") ?: throw IOException("Gemini returned no candidates")
            val out = StringBuilder()
            for (i in 0 until candidates.length()) {
                val parts = candidates.optJSONObject(i)?.optJSONObject("content")?.optJSONArray("parts") ?: continue
                for (j in 0 until parts.length()) {
                    val part = parts.optJSONObject(j) ?: continue
                    if (part.optBoolean("thought", false)) continue
                    val t = part.optString("text", "")
                    if (t.isNotEmpty()) out.append(t)
                }
            }
            if (out.isEmpty()) throw IOException("Gemini returned empty text")
            return out.toString()
        }
    }
}

/**
 * OpenAI-compatible Vision adapter for OpenRouter (:free models), Groq,
 * Ollama, LM Studio, vLLM, or any self-hosted `/chat/completions` server.
 */
class OpenAICompatibleVisionProvider(
    private val vendorName: String,
    private val model: String,
    private val apiKey: String,
    private val baseUrl: String,
    private val client: OkHttpClient = VisionProviderFactory.defaultHttpClient(),
) : VisionProvider {
    override val name: String = "$vendorName:$model"

    override suspend fun planStep(
        systemPrompt: String,
        userPrompt: String,
        screenshotJpeg: ByteArray?,
    ): AgentPlan = withContext(Dispatchers.IO) {
        val content = JSONArray()
        if (screenshotJpeg != null && screenshotJpeg.isNotEmpty()) {
            content.put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,${encodeBase64(screenshotJpeg)}")),
            )
        }
        content.put(JSONObject().put("type", "text").put("text", userPrompt))

        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", content))

        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.15)
            .put("max_tokens", 768)

        val builder = Request.Builder()
            .url("$baseUrl/chat/completions")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
        if (apiKey.isNotBlank()) {
            builder.header("Authorization", "Bearer $apiKey")
        }
        if (vendorName == ProviderType.OPENROUTER.id) {
            builder.header("HTTP-Referer", "https://github.com/airpilot-android")
            builder.header("X-Title", "AirPilot Android")
        }

        client.newCall(builder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("$vendorName HTTP ${resp.code}: ${sanitizeError(body, apiKey)}")
            }
            val text = extractChatText(JSONObject(body))
            ActionParser.parsePlanJson(text)
        }
    }

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject()
                .put("model", model)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Reply with OK")))
                .put("max_tokens", 16)
            val builder = Request.Builder()
                .url("$baseUrl/chat/completions")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
            if (apiKey.isNotBlank()) builder.header("Authorization", "Bearer $apiKey")
            client.newCall(builder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: ${sanitizeError(body, apiKey)}")
                val reply = extractChatText(JSONObject(body)).trim()
                "Connected ($model): ${reply.take(40)}"
            }
        }
    }

    companion object {
        fun extractChatText(root: JSONObject): String {
            val choices = root.optJSONArray("choices") ?: throw IOException("Provider returned no choices")
            val msg = choices.optJSONObject(0)?.optJSONObject("message") ?: throw IOException("Missing message in reply")
            val content = msg.opt("content")
            val text = when (content) {
                is String -> content
                is JSONArray -> buildString {
                    for (i in 0 until content.length()) {
                        val item = content.optJSONObject(i) ?: continue
                        append(item.optString("text", ""))
                    }
                }
                else -> ""
            }
            if (text.isBlank()) throw IOException("Provider returned empty text")
            return text
        }
    }
}

internal fun encodeBase64(bytes: ByteArray): String =
    try {
        Base64.encodeToString(bytes, Base64.NO_WRAP)
    } catch (_: Throwable) {
        // Fallback for JVM unit tests where android.util.Base64 is stubbed.
        java.util.Base64.getEncoder().encodeToString(bytes)
    }

internal fun sanitizeError(body: String, secret: String): String {
    val scrubbed = if (secret.isNotBlank()) body.replace(secret, "[REDACTED]") else body
    return scrubbed.replace(Regex("\\s+"), " ").trim().take(200)
}
