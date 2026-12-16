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
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class CustomChatResult(
    val text: String,
    val generatedImages: List<Bitmap> = emptyList()
)

data class CustomImageGenResult(
    val bitmap: Bitmap?,
    val textFeedback: String? = null,
    val diagnosticError: String? = null
)

/**
 * OpenAI-compatible REST + SSE streaming client for private/third-party LLM gateways
 * (OmniRoute, OpenRouter, Ollama, LM Studio, Groq, LiteLLM, vLLM, etc.).
 *
 * Supports:
 * - Streaming chat (/chat/completions) with automatic extraction of inline images
 *   (delta.images, message.images, content[].image_url, inlineData, markdown base64/URL).
 * - Dedicated image generation & editing with automatic fallback between
 *   /images/generations (or /images/edits) and /chat/completions with modalities=["image","text"].
 * - Strict HTTPS enforcement on public hosts (HTTP allowed only for local/LAN gateways).
 */
class CustomLlmClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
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
    ): String {
        val result = streamChatWithImages(
            provider = provider,
            history = history,
            userPrompt = userPrompt,
            attachedImage = attachedImage,
            attachedFile = attachedFile,
            onChunk = onChunk
        )
        return result.text
    }

    suspend fun streamChatWithImages(
        provider: CustomLlmProvider,
        history: List<ChatMessage>,
        userPrompt: String,
        attachedImage: Bitmap? = null,
        attachedFile: AttachedFile? = null,
        onChunk: (String) -> Unit
    ): CustomChatResult = withContext(Dispatchers.IO) {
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

        val timeoutMs = if (attachedFile != null || attachedImage != null) 80_000L else 60_000L

        withTimeout(timeoutMs) {
            client.newCall(requestBuilder.build()).awaitResponse().use { response ->
                val body = response.body ?: throw IOException("Empty response from ${provider.name}.")
                if (!response.isSuccessful) {
                    val errText = body.string()
                    throw IOException(extractApiError(errText, response.code))
                }

                val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.US)
                val accumulated = StringBuilder()
                val collectedRefs = mutableListOf<ExtractedImageRef>()

                if ("application/json" in contentType && "event-stream" !in contentType) {
                    val fullJson = body.string()
                    val text = extractNonStreamingContent(fullJson)
                    runCatching {
                        collectedRefs.addAll(CustomLlmImageExtractor.extractImageRefsFromJson(JSONObject(fullJson)))
                    }
                    val cleanText = CustomLlmImageExtractor.stripInlineBase64Images(text)
                    if (cleanText.isNotEmpty()) {
                        accumulated.append(cleanText)
                        onChunk(cleanText)
                    }
                } else {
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
                                runCatching {
                                    val jsonObj = JSONObject(dataPayload)
                                    collectedRefs.addAll(CustomLlmImageExtractor.extractImageRefsFromJson(jsonObj))
                                    val deltaText = extractStreamDeltaTextFromObj(jsonObj)
                                    if (deltaText.isNotEmpty()) {
                                        accumulated.append(deltaText)
                                        val displayChunk = CustomLlmImageExtractor.stripInlineBase64Images(accumulated.toString())
                                        if (displayChunk.isNotEmpty()) {
                                            onChunk(displayChunk)
                                        }
                                    }
                                }
                            } else if (!sawSseData) {
                                rawFallbackBuffer.append(line)
                            }
                        }
                    }

                    if (!sawSseData && rawFallbackBuffer.isNotEmpty()) {
                        val rawJson = rawFallbackBuffer.toString()
                        val text = extractNonStreamingContent(rawJson)
                        runCatching {
                            collectedRefs.addAll(CustomLlmImageExtractor.extractImageRefsFromJson(JSONObject(rawJson)))
                        }
                        if (text.isNotEmpty()) {
                            accumulated.append(text)
                            val displayChunk = CustomLlmImageExtractor.stripInlineBase64Images(accumulated.toString())
                            if (displayChunk.isNotEmpty()) onChunk(displayChunk)
                        }
                    }
                }

                val rawText = accumulated.toString()
                collectedRefs.addAll(CustomLlmImageExtractor.extractImageRefsFromText(rawText))

                val bitmaps = collectedRefs.distinct().take(3).mapNotNull { ref ->
                    CustomLlmImageExtractor.resolveFirstBitmap(
                        refs = listOf(ref),
                        client = client,
                        providerBaseUrl = baseUrl,
                        providerApiKey = provider.apiKey
                    )
                }

                val cleanFinalText = CustomLlmImageExtractor.stripInlineBase64Images(rawText).trim()
                CustomChatResult(
                    text = cleanFinalText,
                    generatedImages = bitmaps
                )
            }
        }
    }

    /**
     * Generates or edits an image through an OpenAI-compatible private provider (e.g. OmniRoute,
     * OpenRouter, LiteLLM, self-hosted gateway). Automatically tries both the standard Images API
     * (/images/generations or /images/edits) and multimodal /chat/completions with
     * modalities=["image","text"] so it works regardless of how OmniRoute routes the model.
     */
    suspend fun generateOrEditImage(
        provider: CustomLlmProvider,
        prompt: String,
        sourceImage: Bitmap? = null
    ): CustomImageGenResult = withContext(Dispatchers.IO) {
        val baseUrl = validateAndNormalizeBaseUrl(provider.baseUrl).getOrThrow()
        val errors = mutableListOf<String>()

        if (sourceImage != null) {
            // 1. Prefer multimodal /chat/completions edit first (supported by Gemini/OpenRouter/OmniRoute)
            val chatEdit = tryChatImageGeneration(baseUrl, provider, prompt, sourceImage, includeModalities = true)
            if (chatEdit.bitmap != null) return@withContext chatEdit
            chatEdit.diagnosticError?.let { errors.add(it) }

            // 2. Fallback: /chat/completions without modalities field (some gateways reject unknown fields)
            val chatEditPlain = tryChatImageGeneration(baseUrl, provider, prompt, sourceImage, includeModalities = false)
            if (chatEditPlain.bitmap != null) return@withContext chatEditPlain
            chatEditPlain.diagnosticError?.let { errors.add(it) }

            // 3. Fallback: OpenAI multipart /images/edits
            val multipartEdit = tryImagesEditsEndpoint(baseUrl, provider, prompt, sourceImage)
            if (multipartEdit.bitmap != null) return@withContext multipartEdit
            multipartEdit.diagnosticError?.let { errors.add(it) }

            return@withContext CustomImageGenResult(
                bitmap = null,
                diagnosticError = buildImageFailureMessage(provider, errors)
            )
        }

        val preferImagesEndpoint = looksLikeDedicatedImageModel(provider.modelId)

        if (preferImagesEndpoint) {
            val imgRes = tryImagesGenerationsEndpoint(baseUrl, provider, prompt)
            if (imgRes.bitmap != null) return@withContext imgRes
            imgRes.diagnosticError?.let { errors.add(it) }

            val chatRes = tryChatImageGeneration(baseUrl, provider, prompt, null, includeModalities = true)
            if (chatRes.bitmap != null) return@withContext chatRes
            chatRes.diagnosticError?.let { errors.add(it) }
        } else {
            val chatRes = tryChatImageGeneration(baseUrl, provider, prompt, null, includeModalities = true)
            if (chatRes.bitmap != null) return@withContext chatRes
            chatRes.diagnosticError?.let { errors.add(it) }

            val imgRes = tryImagesGenerationsEndpoint(baseUrl, provider, prompt)
            if (imgRes.bitmap != null) return@withContext imgRes
            imgRes.diagnosticError?.let { errors.add(it) }
        }

        CustomImageGenResult(
            bitmap = null,
            diagnosticError = buildImageFailureMessage(provider, errors)
        )
    }

    private suspend fun tryImagesGenerationsEndpoint(
        baseUrl: String,
        provider: CustomLlmProvider,
        prompt: String
    ): CustomImageGenResult {
        // Omit response_format on first attempt (or fallback) because newer gateways/gpt-image-1/OmniRoute
        // sometimes return empty data[] or HTTP 400 when response_format="b64_json" isn't supported.
        val firstAttempt = postImagesGeneration(baseUrl, provider, prompt, includeB64Format = false)
        if (firstAttempt.bitmap != null) return firstAttempt

        // Retry explicitly requesting b64_json in case the gateway needs it to return image bytes.
        val secondAttempt = postImagesGeneration(baseUrl, provider, prompt, includeB64Format = true)
        if (secondAttempt.bitmap != null) return secondAttempt

        return CustomImageGenResult(
            bitmap = null,
            diagnosticError = firstAttempt.diagnosticError ?: secondAttempt.diagnosticError
        )
    }

    private suspend fun postImagesGeneration(
        baseUrl: String,
        provider: CustomLlmProvider,
        prompt: String,
        includeB64Format: Boolean
    ): CustomImageGenResult {
        val payload = JSONObject().apply {
            put("model", provider.modelId.trim())
            put("prompt", prompt)
            put("n", 1)
            if (includeB64Format) {
                put("response_format", "b64_json")
            }
        }
        val reqBuilder = Request.Builder()
            .url("$baseUrl/images/generations")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
        if (provider.apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${provider.apiKey.trim()}")
        }

        return try {
            withTimeout(75_000L) {
                client.newCall(reqBuilder.build()).awaitResponse().use { resp ->
                    val bodyText = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withTimeout CustomImageGenResult(
                            bitmap = null,
                            diagnosticError = "/images/generations -> ${extractApiError(bodyText, resp.code)}"
                        )
                    }
                    extractImageResultFromBody(bodyText, "/images/generations", baseUrl, provider)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CustomImageGenResult(
                bitmap = null,
                diagnosticError = "/images/generations -> ${e.localizedMessage ?: "Request failed"}"
            )
        }
    }

    private suspend fun tryImagesEditsEndpoint(
        baseUrl: String,
        provider: CustomLlmProvider,
        prompt: String,
        sourceImage: Bitmap
    ): CustomImageGenResult {
        val pngBytes = ByteArrayOutputStream().use { out ->
            sourceImage.compress(Bitmap.CompressFormat.PNG, 92, out)
            out.toByteArray()
        }
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", provider.modelId.trim())
            .addFormDataPart("prompt", prompt)
            .addFormDataPart("n", "1")
            .addFormDataPart(
                "image",
                "source.png",
                pngBytes.toRequestBody("image/png".toMediaType())
            )
            .build()

        val reqBuilder = Request.Builder()
            .url("$baseUrl/images/edits")
            .post(body)
            .header("Accept", "application/json")
        if (provider.apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${provider.apiKey.trim()}")
        }

        return try {
            withTimeout(75_000L) {
                client.newCall(reqBuilder.build()).awaitResponse().use { resp ->
                    val bodyText = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withTimeout CustomImageGenResult(
                            bitmap = null,
                            diagnosticError = "/images/edits -> ${extractApiError(bodyText, resp.code)}"
                        )
                    }
                    extractImageResultFromBody(bodyText, "/images/edits", baseUrl, provider)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CustomImageGenResult(
                bitmap = null,
                diagnosticError = "/images/edits -> ${e.localizedMessage ?: "Request failed"}"
            )
        }
    }

    private suspend fun tryChatImageGeneration(
        baseUrl: String,
        provider: CustomLlmProvider,
        prompt: String,
        sourceImage: Bitmap?,
        includeModalities: Boolean
    ): CustomImageGenResult {
        val userContent: Any = if (sourceImage != null) {
            val base64Jpeg = encodeBitmapToBase64Jpeg(sourceImage)
            JSONArray().apply {
                put(JSONObject().apply {
                    put("type", "text")
                    put("text", "Edit this image as requested and return the resulting image: $prompt")
                })
                put(JSONObject().apply {
                    put("type", "image_url")
                    put("image_url", JSONObject().apply {
                        put("url", "data:image/jpeg;base64,$base64Jpeg")
                    })
                })
            }
        } else {
            "Generate an image matching this description: $prompt"
        }

        val payload = JSONObject().apply {
            put("model", provider.modelId.trim())
            put("stream", false)
            if (includeModalities) {
                put("modalities", JSONArray().apply {
                    put("image")
                    put("text")
                })
            }
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", userContent)
                })
            })
        }

        val reqBuilder = Request.Builder()
            .url("$baseUrl/chat/completions")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
        if (provider.apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${provider.apiKey.trim()}")
        }

        return try {
            withTimeout(75_000L) {
                client.newCall(reqBuilder.build()).awaitResponse().use { resp ->
                    val bodyText = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withTimeout CustomImageGenResult(
                            bitmap = null,
                            diagnosticError = "/chat/completions -> ${extractApiError(bodyText, resp.code)}"
                        )
                    }
                    extractImageResultFromBody(bodyText, "/chat/completions", baseUrl, provider)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CustomImageGenResult(
                bitmap = null,
                diagnosticError = "/chat/completions -> ${e.localizedMessage ?: "Request failed"}"
            )
        }
    }

    private fun extractImageResultFromBody(
        bodyText: String,
        endpointLabel: String,
        baseUrl: String,
        provider: CustomLlmProvider
    ): CustomImageGenResult {
        val trimmed = bodyText.trim()
        if (trimmed.isEmpty() || trimmed == "[]") {
            return CustomImageGenResult(
                bitmap = null,
                diagnosticError = "$endpointLabel returned an empty response ($trimmed)."
            )
        }

        val refs = mutableListOf<ExtractedImageRef>()
        var textNote: String? = null

        if (trimmed.startsWith("{")) {
            val root = runCatching { JSONObject(trimmed) }.getOrNull()
            if (root != null) {
                refs.addAll(CustomLlmImageExtractor.extractImageRefsFromJson(root))
                val extractedText = CustomLlmImageExtractor.stripInlineBase64Images(
                    extractNonStreamingContent(trimmed)
                ).trim()
                if (extractedText.isNotEmpty()) {
                    textNote = extractedText
                }
            }
        } else if (trimmed.startsWith("[")) {
            val arr = runCatching { JSONArray(trimmed) }.getOrNull()
            if (arr != null && arr.length() > 0) {
                val wrapped = JSONObject().put("data", arr)
                refs.addAll(CustomLlmImageExtractor.extractImageRefsFromJson(wrapped))
            }
        }

        refs.addAll(CustomLlmImageExtractor.extractImageRefsFromText(trimmed))

        val bitmap = CustomLlmImageExtractor.resolveFirstBitmap(
            refs = refs.distinct(),
            client = client,
            providerBaseUrl = baseUrl,
            providerApiKey = provider.apiKey
        )

        if (bitmap != null) {
            return CustomImageGenResult(bitmap = bitmap, textFeedback = textNote)
        }

        val detail = when {
            refs.isNotEmpty() -> "$endpointLabel returned an image reference, but downloading or decoding it failed."
            !textNote.isNullOrBlank() -> "$endpointLabel returned text instead of an image: \"${textNote.take(140)}\""
            else -> "$endpointLabel returned no image data (empty array/list) for model \"${provider.modelId}\"."
        }
        return CustomImageGenResult(bitmap = null, textFeedback = textNote, diagnosticError = detail)
    }

    private fun buildImageFailureMessage(provider: CustomLlmProvider, errors: List<String>): String {
        val summary = errors.distinct().take(2).joinToString(" | ")
        return "${provider.name} (${provider.modelId}) did not return an image. $summary " +
            "Make sure the selected Model ID in ${provider.name} is an image-generation model (e.g. flux, gpt-image-1, dall-e-3, or a Gemini image model)."
    }

    private fun looksLikeDedicatedImageModel(modelId: String): Boolean {
        val lower = modelId.lowercase(Locale.US)
        val keywords = listOf(
            "dall-e", "gpt-image", "imagen", "flux", "sdxl", "stable-diffusion",
            "ideogram", "recraft", "midjourney", "playground", "kandinsky",
            "cogview", "wanx", "seedream", "qwen-image", "hidream", "schnell", "dev-image"
        )
        return keywords.any { it in lower }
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
        bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun extractStreamDeltaTextFromObj(obj: JSONObject): String {
        val choices = obj.optJSONArray("choices") ?: return ""
        if (choices.length() == 0) return ""
        val first = choices.optJSONObject(0) ?: return ""
        val delta = first.optJSONObject("delta")
        if (delta != null) {
            return extractContentField(delta.opt("content"))
        }
        val message = first.optJSONObject("message") ?: return ""
        return extractContentField(message.opt("content"))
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
                cleaned.endsWith("/images/generations", ignoreCase = true) ->
                    cleaned.dropLast("/images/generations".length)
                cleaned.endsWith("/images/edits", ignoreCase = true) ->
                    cleaned.dropLast("/images/edits".length)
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

        internal fun isLocalOrPrivateLanHost(host: String): Boolean {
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
