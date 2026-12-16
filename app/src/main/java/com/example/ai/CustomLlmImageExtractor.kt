package com.example.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

sealed interface ExtractedImageRef {
    data class Base64Data(val base64: String) : ExtractedImageRef
    data class RemoteUrl(val url: String) : ExtractedImageRef
}

/**
 * Recursively extracts generated images from any OpenAI-compatible, OpenRouter,
 * OmniRoute, LiteLLM, or Gemini-proxied JSON payload (including /images/generations,
 * /chat/completions message.images / delta.images, multimodal content arrays,
 * inlineData/inline_data blocks, and markdown data/URL image links).
 */
object CustomLlmImageExtractor {

    private const val MAX_DOWNLOAD_BYTES = 15L * 1024L * 1024L
    private const val MAX_BITMAP_EDGE = 1536

    private val DATA_URI_REGEX = Regex(
        "data:image/[a-zA-Z0-9.+-]+;base64,([A-Za-z0-9+/=\\r\\n]+)"
    )
    private val MARKDOWN_DATA_IMAGE_REGEX = Regex(
        "!\\[[^\\]]*]\\(\\s*data:image/[a-zA-Z0-9.+-]+;base64,[A-Za-z0-9+/=\\r\\n]+\\s*\\)"
    )
    private val MARKDOWN_URL_IMAGE_REGEX = Regex(
        "!\\[[^\\]]*]\\(\\s*(https?://[^\\s)]+)\\s*\\)"
    )

    fun extractImageRefsFromJson(root: JSONObject): List<ExtractedImageRef> {
        val found = mutableListOf<ExtractedImageRef>()
        collectFromObject(root, found, depth = 0)
        return found.distinct()
    }

    fun extractImageRefsFromText(text: String): List<ExtractedImageRef> {
        if (text.isBlank()) return emptyList()
        val found = mutableListOf<ExtractedImageRef>()
        DATA_URI_REGEX.findAll(text).forEach { match ->
            val b64 = match.groupValues.getOrNull(1)?.replace(Regex("\\s+"), "").orEmpty()
            if (b64.length > 64) {
                found.add(ExtractedImageRef.Base64Data(b64))
            }
        }
        MARKDOWN_URL_IMAGE_REGEX.findAll(text).forEach { match ->
            val url = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (url.isNotBlank()) {
                found.add(ExtractedImageRef.RemoteUrl(url))
            }
        }
        return found.distinct()
    }

    /**
     * Strips huge embedded base64 data URIs from chat text so the UI displays a crisp
     * GeneratedImageCard instead of hundreds of thousands of raw base64 characters.
     */
    fun stripInlineBase64Images(text: String): String {
        if (!text.contains("data:image/", ignoreCase = true)) return text
        return text
            .replace(MARKDOWN_DATA_IMAGE_REGEX, "")
            .replace(DATA_URI_REGEX, "")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    fun resolveFirstBitmap(
        refs: List<ExtractedImageRef>,
        client: OkHttpClient,
        providerBaseUrl: String,
        providerApiKey: String
    ): Bitmap? {
        for (ref in refs) {
            val bmp = when (ref) {
                is ExtractedImageRef.Base64Data -> decodeBase64Scaled(ref.base64)
                is ExtractedImageRef.RemoteUrl -> downloadAndDecodeScaled(
                    url = ref.url,
                    client = client,
                    providerBaseUrl = providerBaseUrl,
                    providerApiKey = providerApiKey
                )
            }
            if (bmp != null) return bmp
        }
        return null
    }

    private fun collectFromObject(obj: JSONObject, out: MutableList<ExtractedImageRef>, depth: Int) {
        if (depth > 8) return

        // 1. Direct OpenAI / Images API fields
        obj.optString("b64_json").takeIf { it.length > 64 }?.let {
            out.add(ExtractedImageRef.Base64Data(cleanBase64(it)))
        }
        obj.optString("base64").takeIf { it.length > 64 }?.let {
            out.add(ExtractedImageRef.Base64Data(cleanBase64(it)))
        }

        // 2. Gemini inlineData / inline_data / Anthropic source.data
        val mime = obj.optString("mimeType").ifBlank {
            obj.optString("mime_type").ifBlank { obj.optString("media_type") }
        }.lowercase(Locale.US)
        if (mime.startsWith("image/")) {
            val data = obj.optString("data")
            if (data.length > 64) {
                out.add(ExtractedImageRef.Base64Data(cleanBase64(data)))
            }
        }

        // 3. image_url (object or string)
        when (val imgUrlVal = obj.opt("image_url")) {
            is JSONObject -> parseUrlOrDataUri(imgUrlVal.optString("url"), out)
            is String -> parseUrlOrDataUri(imgUrlVal, out)
        }

        // 4. Direct url field when object looks like an image item
        val directUrl = obj.optString("url")
        if (directUrl.isNotBlank()) {
            val type = obj.optString("type").lowercase(Locale.US)
            if (directUrl.startsWith("data:image/", ignoreCase = true) ||
                type.contains("image") ||
                obj.has("revised_prompt") ||
                looksLikeImageUrl(directUrl) ||
                depth <= 2
            ) {
                parseUrlOrDataUri(directUrl, out)
            }
        }

        // 5. Direct image field (string base64 or url)
        when (val imgVal = obj.opt("image")) {
            is String -> parseUrlOrDataUriOrRawB64(imgVal, out)
            is JSONObject -> collectFromObject(imgVal, out, depth + 1)
        }

        // 6. Inspect well-known nested containers
        val nestedKeys = listOf(
            "data", "images", "choices", "message", "delta", "content",
            "parts", "candidates", "inlineData", "inline_data", "source", "output"
        )
        for (key in nestedKeys) {
            when (val child = obj.opt(key)) {
                is JSONObject -> collectFromObject(child, out, depth + 1)
                is JSONArray -> collectFromArray(child, out, depth + 1)
                is String -> {
                    if (key == "content") {
                        out.addAll(extractImageRefsFromText(child))
                    } else if (key == "images" || key == "output") {
                        parseUrlOrDataUriOrRawB64(child, out)
                    }
                }
            }
        }
    }

    private fun collectFromArray(arr: JSONArray, out: MutableList<ExtractedImageRef>, depth: Int) {
        if (depth > 8) return
        for (i in 0 until arr.length()) {
            when (val item = arr.opt(i)) {
                is JSONObject -> collectFromObject(item, out, depth + 1)
                is JSONArray -> collectFromArray(item, out, depth + 1)
                is String -> parseUrlOrDataUriOrRawB64(item, out)
            }
        }
    }

    private fun parseUrlOrDataUri(raw: String, out: MutableList<ExtractedImageRef>) {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return
        val dataMatch = DATA_URI_REGEX.find(trimmed)
        if (dataMatch != null) {
            val b64 = dataMatch.groupValues[1].replace(Regex("\\s+"), "")
            if (b64.length > 64) out.add(ExtractedImageRef.Base64Data(b64))
            return
        }
        if (trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        ) {
            out.add(ExtractedImageRef.RemoteUrl(trimmed))
        }
    }

    private fun parseUrlOrDataUriOrRawB64(raw: String, out: MutableList<ExtractedImageRef>) {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return
        if (trimmed.startsWith("data:image/", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        ) {
            parseUrlOrDataUri(trimmed, out)
            return
        }
        val cleaned = cleanBase64(trimmed)
        if (cleaned.length > 256 && cleaned.all { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' }) {
            out.add(ExtractedImageRef.Base64Data(cleaned))
        }
    }

    private fun cleanBase64(raw: String): String {
        val stripped = if (raw.contains("base64,", ignoreCase = true)) {
            raw.substringAfter("base64,")
        } else {
            raw
        }
        return stripped.replace(Regex("\\s+"), "")
    }

    private fun looksLikeImageUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US).substringBefore('?')
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
            lower.endsWith(".webp") || lower.endsWith(".gif") || lower.contains("/image")
    }

    private fun decodeBase64Scaled(base64: String): Bitmap? {
        return runCatching {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            decodeBytesScaled(bytes)
        }.getOrNull()
    }

    private fun downloadAndDecodeScaled(
        url: String,
        client: OkHttpClient,
        providerBaseUrl: String,
        providerApiKey: String
    ): Bitmap? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val host = parsed.host.lowercase(Locale.US)
        if (host.startsWith("169.254.")) return null

        val providerParsed = providerBaseUrl.toHttpUrlOrNull()
        val sameOriginAsProvider = providerParsed != null &&
            providerParsed.scheme == parsed.scheme &&
            providerParsed.host.equals(parsed.host, ignoreCase = true) &&
            providerParsed.port == parsed.port

        if (parsed.scheme == "http" && !sameOriginAsProvider && !CustomLlmClient.isLocalOrPrivateLanHost(host)) {
            return null
        }

        val reqBuilder = Request.Builder()
            .url(parsed)
            .get()
        // Never leak the provider Bearer token to third-party CDN hosts; only attach on same origin.
        if (sameOriginAsProvider && providerApiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${providerApiKey.trim()}")
        }

        return runCatching {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body ?: return@use null
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_DOWNLOAD_BYTES) {
                            throw IOException("Returned image exceeded 15 MB limit.")
                        }
                        out.write(buf, 0, read)
                    }
                }
                decodeBytesScaled(out.toByteArray())
            }
        }.getOrNull()
    }

    private fun decodeBytesScaled(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > MAX_BITMAP_EDGE || bounds.outHeight / sample > MAX_BITMAP_EDGE) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }
}
