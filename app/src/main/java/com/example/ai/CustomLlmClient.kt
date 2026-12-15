package com.example.ai

import android.graphics.Bitmap
import android.util.Base64
import com.example.data.model.ChatMessage
import com.example.data.model.CustomLlmProvider
import com.example.data.model.MessageRole
import com.example.engine.AttachedFile
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * OpenAI-compatible REST + SSE streaming client for private/third-party LLM gateways
 * (OmniRoute, OpenRouter, Ollama, LM Studio, Groq, LiteLLM, vLLM, etc.).
 *
 * Enforces HTTPS for all public internet endpoints while allowing HTTP strictly on
 * private LAN / localhost addresses for self-hosted gateways. Never logs API keys.
 */
class CustomLlmClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun fetchAvailableModels(
        rawBaseUrl: String,
        apiKey: String
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        val baseUrl = validateAndNormalizeBaseUrl(rawBaseUrl).getOrElse {
            return@withContext Result.failure(it)
        }
        val modelsUrl = "$baseUrl/models"
        val requestBuilder = Request.Builder()
            .url(modelsUrl)
            .get()
            .header("Accept", "application/json")

        if (apiKey.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        }

        try {
            withTimeout(15_000L) {
                client.newCall(requestBuilder.build()).awaitResponse().use { response ->
                    val bodyText = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val msg = extractApiError(bodyText, response.code)
                        return@withTimeout Result.failure(IOException(msg))
                    }
                    val ids = parseModelIds(bodyText)
                    Result.success(ids)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IOException(e.localizedMessage ?: "Failed to connect to provider."))
        }
    }

    suspend fun streamChatReply(
        provider: CustomLlmProvider,
        history: List<ChatMessage>,
        userPrompt: String,
        attachedImage: Bitmap? = null,
        attachedFile: AttachedFile? = null,
        onChunk: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val baseUrl = validateAndNormalizeBaseUrl(provider.baseUrl).getOrThrow()

        if (attachedFile != null && attachedFile.extractedText == null) {
            throw IllegalArgumentException(
                "Private OpenAI-compatible providers support text/code/DOCX files and images. " +
                    "Switch to a built-in Gemini model to analyze binary ${attachedFile.categoryLabel} files."
            )
        }

        val messagesArray = JSONArray()

        messagesArray.put(
            JSONObject().apply {
                put("role", "system")
                put(
                    "content",
                    "You are Prometheus AI, a fast, helpful personal AI assistant on Android. " +
                        "Give clear, accurate, concise answers and reference any attached text, code, or image directly."
                )
            }
        )

        history.takeLast(14).forEach { msg ->
            messagesArray.put(
                JSONObject().apply {
                    put("role", if (msg.parsedRole == MessageRole.USER) "user" else "assistant")
                    put("content", msg.text)
                }
            )
        }

        val combinedPromptText = buildString {
            if (attachedFile?.extractedText != null) {
                append("Attached file: ${attachedFile.displayName} (${attachedFile.categoryLabel}, ${attachedFile.formattedSize})\n")
                append("--- BEGIN FILE CONTENT ---\n")
                append(attachedFile.extractedText)
                append("\n--- END FILE CONTENT ---\n\n")
            }
            append(userPrompt)
        }

        val currentUserMessage = JSONObject().apply {
            put("role", "user")
            if (attachedImage != null && provider.supportsVision) {
                val base64Jpeg = encodeBitmapToBase64Jpeg(attachedImage)
                val parts = JSONArray().apply {
                    put(
                        JSONObject().apply {
                            put("type", "text")
                            put("text", combinedPromptText)
                        }
                    )
                    put(
                        JSONObject().apply {
                            put("type", "image_url")
                            put(
                                "image_url",
                                JSONObject().apply {
                                    put("url", "data:image/jpeg;base64,$base64Jpeg")
                                }
                            )
                        }
                    )
                }
                put("content", parts)
            } else {
                put("content", combinedPromptText)
            }
        }
        messagesArray.put(currentUserMessage)

        val requestPayload = JSONObject().apply {
            put("model", provider.modelId.trim())
            put("stream", true)
            put("messages", messagesArray)
        }

        val completionsUrl = "$baseUrl/chat/completions"
        val requestBuilder = Request.Builder()
            .url(completionsUrl)
            .post(requestPayload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "text/event-stream, application/json")
            .header("Content-Type", "application/json")

        if (provider.apiKey.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${provider.apiKey.trim()}")
        }

        val timeoutMs = if (attachedFile != null || attachedImage != null) 75_000L else 55_000L

        withTimeout(timeoutMs) {
            client.newCall(requestBuilder.build()).awaitResponse().use { response ->
                val body = response.body ?: throw IOException("Empty response from ${provider.name}.")
                if (!response.isSuccessful) {
                    val errText = body.string()
                    throw IOException(extractApiError(errText, response.code))
                }

                val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.US)
                val accumulated = StringBuilder()

                if ("application/json" in contentType && "event-stream" !in contentType) {
                    val fullJson = body.string()
                    val text = extractNonStreamingContent(fullJson)
                    if (text.isNotEmpty()) {
                        accumulated.append(text)
                        onChunk(text)
                    }
                    return@withTimeout accumulated.toString().trim()
                }

                val rawFallbackBuffer = StringBuilder()
                var sawSseData = false

                body.source().use { source ->
                    while (!source.exhausted()) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line() ?: break
                        val trimmed = line.trim()
                        if (trimmed.isEmpty() || trimmed.startsWith(":")) continue

                        if (trimmed.startsWith("data:")) {
                            sawSseData = true
                            val dataPayload = trimmed.removePrefix("data:").trim()
                            if (dataPayload == "[DONE]") break
                            val deltaText = extractStreamDeltaText(dataPayload)
                            if (deltaText.isNotEmpty()) {
                                accumulated.append(deltaText)
                                onChunk(accumulated.toString())
                            }
                        } else if (!sawSseData) {
                            rawFallbackBuffer.append(line)
                        }
                    }
                }

                if (!sawSseData && rawFallbackBuffer.isNotEmpty()) {
                    val text = extractNonStreamingContent(rawFallbackBuffer.toString())
                    if (text.isNotEmpty()) {
                        accumulated.append(text)
                        onChunk(text)
                    }
                }

                accumulated.toString().trim()
            }
        }
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) {
                    cont.resume(response)
                } else {
                    response.close()
                }
            }
        })
    }

    private fun encodeBitmapToBase64Jpeg(bitmap: Bitmap): String {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun extractStreamDeltaText(jsonPayload: String): String {
        return try {
            val obj = JSONObject(jsonPayload)
            val choices = obj.optJSONArray("choices") ?: return ""
            if (choices.length() == 0) return ""
            val first = choices.optJSONObject(0) ?: return ""
            val delta = first.optJSONObject("delta")
            if (delta != null) {
                extractContentField(delta.opt("content"))
            } else {
                val message = first.optJSONObject("message") ?: return ""
                extractContentField(message.opt("content"))
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun extractNonStreamingContent(jsonPayload: String): String {
        return try {
            val obj = JSONObject(jsonPayload)
            val choices = obj.optJSONArray("choices") ?: return ""
            if (choices.length() == 0) return ""
            val message = choices.optJSONObject(0)?.optJSONObject("message") ?: return ""
            extractContentField(message.opt("content"))
        } catch (_: Exception) {
            ""
        }
    }

    private fun extractContentField(rawContent: Any?): String {
        return when (rawContent) {
            is String -> rawContent
            is JSONArray -> buildString {
                for (i in 0 until rawContent.length()) {
                    val part = rawContent.optJSONObject(i)
                    val text = part?.optString("text")
                    if (!text.isNullOrEmpty()) append(text)
                }
            }
            else -> ""
        }
    }

    private fun parseModelIds(bodyText: String): List<String> {
        val result = linkedSetOf<String>()
        runCatching {
            val trimmed = bodyText.trim()
            if (trimmed.startsWith("{")) {
                val root = JSONObject(trimmed)
                val dataArray = root.optJSONArray("data") ?: root.optJSONArray("models")
                if (dataArray != null) {
                    for (i in 0 until dataArray.length()) {
                        val item = dataArray.opt(i)
                        val id = when (item) {
                            is JSONObject -> item.optString("id").ifBlank { item.optString("name") }
                            is String -> item
                            else -> ""
                        }
                        if (id.isNotBlank()) result.add(id)
                    }
                }
            } else if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                for (i in 0 until arr.length()) {
                    val item = arr.opt(i)
                    val id = when (item) {
                        is JSONObject -> item.optString("id").ifBlank { item.optString("name") }
                        is String -> item
                        else -> ""
                    }
                    if (id.isNotBlank()) result.add(id)
                }
            }
        }
        return result.sorted().take(120)
    }

    private fun extractApiError(bodyText: String, statusCode: Int): String {
        val parsed = runCatching {
            val root = JSONObject(bodyText)
            val errObj = root.optJSONObject("error")
            errObj?.optString("message")?.takeIf { it.isNotBlank() }
                ?: root.optString("message").takeIf { it.isNotBlank() }
                ?: root.optString("detail").takeIf { it.isNotBlank() }
        }.getOrNull()

        val summary = (parsed ?: bodyText.take(180)).trim()
        return if (summary.isNotBlank()) {
            "Provider error (HTTP $statusCode): ${summary.take(220)}"
        } else {
            "Provider returned HTTP $statusCode. Verify your URL, model ID, and API key."
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /**
         * Validates and normalizes an OpenAI-compatible base URL.
         * - Public internet endpoints MUST use https:// so API keys are never sent in plaintext.
         * - Local / private LAN endpoints (localhost, 127.0.0.1, 10.x, 172.16-31.x, 192.168.x, *.local)
         *   may use http:// or https:// for self-hosted gateways like OmniRoute or Ollama.
         * - Cloud metadata addresses (169.254.x.x) and non-HTTP(S) schemes are rejected.
         */
        fun validateAndNormalizeBaseUrl(rawUrl: String): Result<String> {
            val cleaned = rawUrl.trim().trimEnd('/')
            if (cleaned.isBlank()) {
                return Result.failure(IllegalArgumentException("Base URL is required."))
            }

            val withoutSuffix = when {
                cleaned.endsWith("/chat/completions", ignoreCase = true) ->
                    cleaned.dropLast("/chat/completions".length)
                cleaned.endsWith("/models", ignoreCase = true) ->
                    cleaned.dropLast("/models".length)
                else -> cleaned
            }.trimEnd('/')

            val parsed = withoutSuffix.toHttpUrlOrNull()
                ?: return Result.failure(
                    IllegalArgumentException("Enter a valid URL starting with https:// (or http:// for a local LAN gateway).")
                )

            val host = parsed.host.lowercase(Locale.US)
            if (host.startsWith("169.254.")) {
                return Result.failure(IllegalArgumentException("Link-local metadata addresses are not allowed."))
            }

            val isLocalOrLan = isLocalOrPrivateLanHost(host)
            if (parsed.scheme == "http" && !isLocalOrLan) {
                return Result.failure(
                    IllegalArgumentException("Public endpoints must use https:// to protect your API key. Use http:// only for local LAN gateways (e.g. 192.168.x.x).")
                )
            }

            return Result.success(withoutSuffix)
        }

        private fun isLocalOrPrivateLanHost(host: String): Boolean {
            if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host.endsWith(".local")) {
                return true
            }
            val octets = host.split('.')
            if (octets.size == 4) {
                val a = octets[0].toIntOrNull() ?: return false
                val b = octets[1].toIntOrNull() ?: return false
                val c = octets[2].toIntOrNull() ?: return false
                val d = octets[3].toIntOrNull() ?: return false
                if (a !in 0..255 || b !in 0..255 || c !in 0..255 || d !in 0..255) return false
                return a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
            }
            return false
        }
    }
}
