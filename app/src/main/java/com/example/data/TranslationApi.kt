package com.example.data

import com.example.core.ClaudeEffort
import com.example.core.ClaudeModel
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val RETRY_DELAY_MS = 1_000L

/** One request to a hosted model. [jpegBase64] is only set when the user allows images. */
data class ApiPrompt(
    val system: String,
    val text: String,
    val schema: JSONObject,
    val jpegBase64: String? = null,
)

data class ClaudeOptions(
    val model: ClaudeModel = ClaudeModel.HAIKU,
    val effort: ClaudeEffort = ClaudeEffort.LOW,
)

/** A failure whose message is written for the user. */
class ApiException(message: String, val retryable: Boolean = false, cause: Throwable? = null) :
    Exception(message, cause)

interface TranslationApi {
    /** Returns the model's JSON answer. */
    suspend fun generate(key: String, prompt: ApiPrompt, options: ClaudeOptions): String

    /** Throws [ApiException] unless the service accepts the key. */
    suspend fun checkKey(key: String)
}

private val sharedClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()
}

private class HttpReply(val code: Int, val body: String)

private suspend fun OkHttpClient.send(request: Request, service: String): HttpReply =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) {
                    continuation.resumeWithException(
                        ApiException("Couldn't reach $service. Check your connection.", retryable = true, cause = e)
                    )
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val reply = try {
                    response.use { HttpReply(it.code, it.body?.string().orEmpty()) }
                } catch (e: IOException) {
                    onFailure(call, e)
                    return
                }
                if (continuation.isActive) continuation.resume(reply)
            }
        })
    }

/** Sends the request, trying once more when the failure is likely to be brief. */
private suspend fun OkHttpClient.sendWithRetry(
    request: Request,
    service: String,
    toError: (HttpReply) -> ApiException,
): String {
    repeat(2) { attempt ->
        try {
            val reply = send(request, service)
            if (reply.code in 200..299) return reply.body
            throw toError(reply)
        } catch (e: ApiException) {
            if (!e.retryable || attempt == 1) throw e
            delay(RETRY_DELAY_MS)
        }
    }
    error("unreachable")
}

private fun commonError(reply: HttpReply, service: String): ApiException = when (reply.code) {
    401, 403 -> ApiException("$service didn't accept this key. Check it, or create a new one.")
    404 -> ApiException("$service says this key can't use the selected model.")
    429 -> ApiException("$service is limiting requests, or a spending limit was reached. Try again later.")
    in 500..599 -> ApiException("$service is busy right now. Try again in a moment.", retryable = true)
    else -> ApiException("$service couldn't handle the request (error ${reply.code}).")
}

private val JSON = "application/json".toMediaType()

private inline fun <T> parseReply(service: String, block: () -> T): T = try {
    block()
} catch (e: JSONException) {
    throw ApiException("$service sent a reply the app couldn't read.", cause = e)
}

class ClaudeApi(
    private val client: OkHttpClient = sharedClient,
    private val baseUrl: String = "https://api.anthropic.com",
) : TranslationApi {

    private fun request(path: String, key: String) = Request.Builder()
        .url("$baseUrl/v1/$path")
        .header("x-api-key", key)
        .header("anthropic-version", "2026-10-21")

    override suspend fun generate(key: String, prompt: ApiPrompt, options: ClaudeOptions): String {
        val content = JSONArray()
        prompt.jpegBase64?.let { data ->
            content.put(
                JSONObject().put("type", "image").put(
                    "source",
                    JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", data),
                )
            )
        }
        content.put(JSONObject().put("type", "text").put("text", prompt.text))

        val body = JSONObject()
            .put("model", options.model.id)
            // Includes the model's thinking, so it is far above what a subtitle needs.
            .put("max_tokens", 8_000)
            .put("system", prompt.system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            .put(
                "output_config",
                JSONObject()
                    .put("effort", options.effort.id)
                    .put("format", JSONObject().put("type", "json_schema").put("schema", prompt.schema)),
            )
        if (options.model == ClaudeModel.HAIKU && options.effort == ClaudeEffort.LOW) {
            // Answers sooner. Only Haiku allows this.
            body.put("thinking", JSONObject().put("type", "disabled"))
        }
        val request = request("messages", key)
        if (options.model.supportsFallback) {
            // Lets Anthropic answer with another model when this one declines a line of dialogue.
            body.put("fallbacks", "default")
            request.header("anthropic-beta", "server-side-fallback-2026-07-01")
        }

        val reply = client.sendWithRetry(
            request.post(body.toString().toRequestBody(JSON)).build(), "Claude", ::error,
        )
        return parseReply("Claude") {
            val json = JSONObject(reply)
            when (val reason = json.optString("stop_reason")) {
                "end_turn" -> Unit
                "refusal" -> throw ApiException("Claude declined to translate this line.")
                else -> throw ApiException("Claude didn't finish this line ($reason). Try again.")
            }
            val blocks = json.getJSONArray("content")
            (0 until blocks.length())
                .map { blocks.getJSONObject(it) }
                .last { it.optString("type") == "text" }
                .getString("text")
        }
    }

    override suspend fun checkKey(key: String) {
        client.sendWithRetry(request("models/${ClaudeModel.HAIKU.id}", key).build(), "Claude", ::error)
    }

    private fun error(reply: HttpReply): ApiException {
        val outOfCredit = reply.code == 402 ||
            (reply.code == 400 && reply.body.contains("credit balance", ignoreCase = true))
        return if (outOfCredit) {
            ApiException("Your Claude account is out of credit. Add some in the Claude Console.")
        } else {
            commonError(reply, "Claude")
        }
    }
}

class GeminiApi(
    private val client: OkHttpClient = sharedClient,
    private val baseUrl: String = "https://generativelanguage.googleapis.com",
) : TranslationApi {

    private fun request(path: String, key: String) = Request.Builder()
        .url("$baseUrl/v1beta/models/$MODEL$path")
        .header("x-goog-api-key", key)

    override suspend fun generate(key: String, prompt: ApiPrompt, options: ClaudeOptions): String {
        val parts = JSONArray()
        prompt.jpegBase64?.let { data ->
            parts.put(
                JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", data))
            )
        }
        parts.put(JSONObject().put("text", prompt.text))

        val body = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt.system))),
            )
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put(
                "generationConfig",
                JSONObject()
                    .put("maxOutputTokens", 4_096)
                    .put("responseMimeType", "application/json")
                    .put("responseJsonSchema", prompt.schema)
                    .put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL")),
            )
        val reply = client.sendWithRetry(
            request(":generateContent", key).post(body.toString().toRequestBody(JSON)).build(), "Gemini", ::error,
        )
        return parseReply("Gemini") {
            val candidate = JSONObject(reply).optJSONArray("candidates")?.optJSONObject(0)
                ?: throw ApiException("Gemini declined to translate this line.")
            val text = StringBuilder()
            val answer = candidate.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
            for (i in 0 until answer.length()) {
                val part = answer.getJSONObject(i)
                if (!part.optBoolean("thought")) text.append(part.optString("text"))
            }
            if (candidate.optString("finishReason") != "STOP" || text.isEmpty()) {
                throw ApiException("Gemini didn't translate this line (${candidate.optString("finishReason")}).")
            }
            text.toString()
        }
    }

    override suspend fun checkKey(key: String) {
        client.sendWithRetry(request("", key).build(), "Gemini", ::error)
    }

    private fun error(reply: HttpReply): ApiException = when {
        reply.code == 400 && "API_KEY_INVALID" in reply.body -> commonError(HttpReply(401, ""), "Gemini")
        reply.code == 401 ->
            ApiException("Gemini didn't accept this key. New keys can take a minute to start working.")
        else -> commonError(reply, "Gemini")
    }

    private companion object {
        const val MODEL = "gemini-3.5-flash-lite"
    }
}
