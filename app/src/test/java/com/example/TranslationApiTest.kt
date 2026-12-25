package com.example

import com.example.core.ClaudeEffort
import com.example.core.ClaudeModel
import com.example.data.ApiException
import com.example.data.ApiPrompt
import com.example.data.ClaudeApi
import com.example.data.ClaudeOptions
import com.example.data.GeminiApi
import com.example.data.TranslationApi
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TranslationApiTest {
    private val server = MockWebServer().apply { start() }
    private val url = server.url("").toString().removeSuffix("/")
    private val claude = ClaudeApi(OkHttpClient(), url)
    private val gemini = GeminiApi(OkHttpClient(), url)
    private val schema = JSONObject().put("type", "object")
    private val prompt = ApiPrompt("system", "Hola", schema)

    @After
    fun stop() = server.shutdown()

    private fun reply(code: Int, body: String) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    private fun generate(api: TranslationApi, options: ClaudeOptions = ClaudeOptions(), prompt: ApiPrompt = this.prompt) =
        runBlocking { api.generate("my-key", prompt, options) }

    private fun failure(api: TranslationApi): String =
        assertThrows(ApiException::class.java) { generate(api) }.message.orEmpty()

    private val claudeAnswer = """{"stop_reason":"end_turn","content":[
        {"type":"thinking","thinking":""},{"type":"text","text":"{\"translatedText\":\"Hello\"}"}]}"""

    @Test
    fun `claude request carries the key, model, effort and schema`() {
        reply(200, claudeAnswer)
        assertEquals("""{"translatedText":"Hello"}""", generate(claude))

        val request = server.takeRequest()
        assertEquals("/v1/messages", request.path)
        assertEquals("my-key", request.getHeader("x-api-key"))
        assertNull(request.getHeader("anthropic-beta"))
        val body = JSONObject(request.body.readUtf8())
        assertEquals("claude-haiku-5-5", body.getString("model"))
        assertEquals("low", body.getJSONObject("output_config").getString("effort"))
        assertEquals(
            "json_schema",
            body.getJSONObject("output_config").getJSONObject("format").getString("type"),
        )
        assertFalse(body.has("fallbacks"))
        assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
        val content = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals("text only", 1, content.length())
    }

    @Test
    fun `chosen claude model and effort are used, with fallback where supported`() {
        reply(200, claudeAnswer)
        generate(claude, ClaudeOptions(ClaudeModel.OPUS, ClaudeEffort.HIGH), prompt.copy(jpegBase64 = "abc"))
        val request = server.takeRequest()
        val body = JSONObject(request.body.readUtf8())
        assertEquals("claude-opus-5-6", body.getString("model"))
        assertEquals("high", body.getJSONObject("output_config").getString("effort"))
        assertEquals("default", body.getString("fallbacks"))
        assertFalse("other models reject this", body.has("thinking"))
        assertEquals("server-side-fallback-2026-07-01", request.getHeader("anthropic-beta"))
        val image = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content").getJSONObject(0)
        assertEquals("abc", image.getJSONObject("source").getString("data"))
    }

    @Test
    fun `gemini request keeps the key out of the address`() {
        reply(200, """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"thought":true,"text":"hm"},{"text":"{}"}]}}]}""")
        assertEquals("{}", generate(gemini))
        val request = server.takeRequest()
        assertEquals("/v1beta/models/gemini-3.5-flash-lite:generateContent", request.path)
        assertEquals("my-key", request.getHeader("x-goog-api-key"))
        val config = JSONObject(request.body.readUtf8()).getJSONObject("generationConfig")
        assertEquals("application/json", config.getString("responseMimeType"))
        assertTrue(config.has("responseJsonSchema"))
    }

    @Test
    fun `rejected keys are explained and not retried`() {
        reply(401, """{"error":{"type":"authentication_error"}}""")
        assertTrue("didn't accept this key" in failure(claude))
        reply(400, """{"error":{"details":[{"reason":"API_KEY_INVALID"}]}}""")
        assertTrue("didn't accept this key" in failure(gemini))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `other failures have their own message`() {
        reply(400, """{"error":{"message":"Your credit balance is too low"}}""")
        assertTrue("out of credit" in failure(claude))
        reply(429, "{}")
        assertTrue("limiting requests" in failure(claude))
        reply(200, """{"stop_reason":"refusal","content":[]}""")
        assertTrue("declined" in failure(claude))
        reply(200, """{"stop_reason":"max_tokens","content":[]}""")
        assertTrue("didn't finish" in failure(claude))
        reply(200, """{"promptFeedback":{"blockReason":"SAFETY"}}""")
        assertTrue("declined" in failure(gemini))
        reply(200, "<html>")
        assertTrue("couldn't read" in failure(claude))
    }

    @Test
    fun `a brief outage is retried once`() {
        reply(529, "{}")
        reply(200, claudeAnswer)
        generate(claude)
        assertEquals(2, server.requestCount)
    }
}
