package io.airpilot.android

import io.airpilot.android.agent.AgentAction
import io.airpilot.android.providers.GeminiLiveTransport
import io.airpilot.android.providers.GeminiVisionProvider
import io.airpilot.android.providers.OpenAICompatibleVisionProvider
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionProvidersTest {
    @Test
    fun geminiVisionProviderParsesActionsAndSendsHeaderKey() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {"text": "{\"thought\":\"Tap button 2\",\"actions\":[{\"action\":\"tap_element\",\"element_id\":2}]}"}
                        ]
                      }
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val baseUrl = server.url("/v1beta").toString().trimEnd('/')
            val provider = GeminiVisionProvider("gemini-2.5-flash", "test-secret-key", baseUrl)
            val plan = provider.planStep("sys", "user", byteArrayOf(1, 2, 3))
            assertEquals(listOf(AgentAction.TapElement(2)), plan.actions)

            val recorded = server.takeRequest()
            assertEquals("test-secret-key", recorded.getHeader("x-goog-api-key"))
            assertTrue(recorded.path!!.contains("/models/gemini-2.5-flash:generateContent"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun openAiCompatibleProviderWorksKeylessForOllama() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "choices": [
                    {
                      "message": {
                        "content": "{\"thought\":\"Done\",\"actions\":[{\"action\":\"done\",\"summary\":\"All set\"}]}"
                      }
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val provider = OpenAICompatibleVisionProvider("ollama", "qwen2.5vl:7b", "", baseUrl)
            val plan = provider.planStep("sys", "user", null)
            assertEquals(listOf(AgentAction.Done("All set")), plan.actions)

            val recorded = server.takeRequest()
            assertEquals(null, recorded.getHeader("Authorization"))
            assertEquals("/v1/chat/completions", recorded.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun geminiErrorRedactsApiKey() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(403).setBody("Invalid key: super-secret-123"))
        server.start()
        try {
            val provider = GeminiVisionProvider("gemini-2.5-flash", "super-secret-123", server.url("/v1beta").toString().trimEnd('/'))
            val res = provider.testConnection()
            assertTrue(res.isFailure)
            val msg = res.exceptionOrNull()?.message.orEmpty()
            assertFalse(msg.contains("super-secret-123"))
            assertTrue(msg.contains("[REDACTED]"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun geminiLiveTransportBuildsWsUrlAndDispatchesToolCalls() {
        val wsUrl = GeminiLiveTransport.buildWsUrl("https://generativelanguage.googleapis.com/v1beta")
        assertEquals(
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent",
            wsUrl,
        )

        var readyCalled = false
        var calledTool = ""
        val transport = GeminiLiveTransport(
            model = "gemini-2.5-flash-native-audio-preview-12-2025",
            apiKey = "fake",
            callbacks = object : GeminiLiveTransport.Callbacks {
                override fun onReady() { readyCalled = true }
                override fun onAudioOut(pcm24k: ByteArray) = Unit
                override fun onTranscript(text: String) = Unit
                override fun onInterrupted() = Unit
                override fun onToolCall(callId: String, name: String, args: JSONObject) { calledTool = "$callId:$name" }
                override fun onError(message: String) = Unit
                override fun onClosed() = Unit
            },
        )
        transport.handleServerMessage("""{"setupComplete":{}}""")
        assertTrue(readyCalled)
        transport.handleServerMessage(
            """{"toolCall":{"functionCalls":[{"id":"c1","name":"press_home","args":{}}]}}""",
        )
        assertEquals("c1:press_home", calledTool)
        transport.close()
    }
}
