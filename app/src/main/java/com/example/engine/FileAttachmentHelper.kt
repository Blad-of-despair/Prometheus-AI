package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipInputStream

data class AttachedFile(
    val displayName: String,
    val mimeType: String,
    val categoryLabel: String,
    val sizeBytes: Long,
    val bytes: ByteArray,
    val extractedText: String? = null
) {
    val formattedSize: String
        get() = when {
            sizeBytes < 1024L -> "$sizeBytes B"
            sizeBytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", sizeBytes / 1024.0)
            else -> String.format(Locale.US, "%.2f MB", sizeBytes / (1024.0 * 1024.0))
        }
}

sealed interface FileReadResult {
    data class Document(val file: AttachedFile) : FileReadResult
    data class Image(val bitmap: Bitmap, val displayName: String) : FileReadResult
    data class Error(val message: String) : FileReadResult
}

/**
 * Zero-permission Storage Access Framework (SAF) file reader designed for Android 8–16
 * and 4 GB RAM devices (e.g. Samsung Galaxy J7 Max). Caps payloads at 12 MB to prevent OOM
 * and stay comfortably under the 20 MB inline Gemini payload ceiling.
 */
object FileAttachmentHelper {

    private const val TAG = "FileAttachmentHelper"
    private const val MAX_FILE_BYTES = 12L * 1024L * 1024L
    private const val MAX_EXTRACTED_TEXT_CHARS = 100_000
    private const val MAX_DOCX_XML_BYTES = 4L * 1024L * 1024L

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif"
    )

    private val TEXT_CODE_EXTENSIONS = setOf(
        "txt", "md", "markdown", "csv", "tsv", "json", "jsonl", "xml", "html", "htm",
        "css", "js", "mjs", "cjs", "ts", "tsx", "jsx", "kt", "kts", "java", "py",
        "rb", "go", "rs", "c", "cpp", "cc", "h", "hpp", "cs", "php", "swift",
        "sh", "bash", "zsh", "bat", "ps1", "sql", "yaml", "yml", "toml", "ini",
        "cfg", "conf", "properties", "gradle", "log", "rtf", "svg"
    )

    private val AUDIO_EXTENSION_TO_MIME = mapOf(
        "mp3" to "audio/mpeg",
        "wav" to "audio/wav",
        "aac" to "audio/aac",
        "ogg" to "audio/ogg",
        "flac" to "audio/flac",
        "m4a" to "audio/mp4",
        "opus" to "audio/ogg",
        "3gp" to "audio/3gpp"
    )

    private val VIDEO_EXTENSION_TO_MIME = mapOf(
        "mp4" to "video/mp4",
        "webm" to "video/webm",
        "mov" to "video/quicktime",
        "3gpp" to "video/3gpp"
    )

    private val TEXT_MIME_EXACT = setOf(
        "application/json",
        "application/xml",
        "application/javascript",
        "application/x-javascript",
        "application/ecmascript",
        "application/sql",
        "application/x-yaml",
        "application/yaml",
        "application/csv",
        "application/rtf"
    )

    private const val DOCX_MIME =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    fun readFileForAnalysis(context: Context, uri: Uri): FileReadResult {
        val resolver = context.contentResolver
        var displayName = "attached_file"
        var reportedSize = -1L

        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) {
                            cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                        }
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            reportedSize = cursor.getLong(sizeIdx)
                        }
                    }
                }
        }

        val rawMime = resolver.getType(uri)?.lowercase(Locale.US).orEmpty()
        val extension = displayName.substringAfterLast('.', "").lowercase(Locale.US)

        // Route image files through memory-safe scaled bitmap decoding so they also work with Image Studio.
        if (rawMime.startsWith("image/") || extension in IMAGE_EXTENSIONS) {
            val bitmap = ImageMediaHelper.decodeScaledBitmap(context, uri, maxEdge = 1024)
            return if (bitmap != null) {
                FileReadResult.Image(bitmap, displayName)
            } else {
                FileReadResult.Error("Could not decode image \"$displayName\".")
            }
        }

        if (reportedSize > MAX_FILE_BYTES) {
            val sizeMb = String.format(Locale.US, "%.1f", reportedSize / (1024.0 * 1024.0))
            return FileReadResult.Error(
                "\"$displayName\" is $sizeMb MB. Files up to 12 MB are supported for analysis."
            )
        }

        val bytes = readBytesCapped(context, uri, MAX_FILE_BYTES)
            ?: return FileReadResult.Error(
                "Could not read \"$displayName\" or it exceeds the 12 MB limit."
            )

        if (bytes.isEmpty()) {
            return FileReadResult.Error("\"$displayName\" is empty.")
        }

        val actualSize = bytes.size.toLong()

        // 1. PDF documents (native Gemini inlineData support)
        if (rawMime == "application/pdf" || extension == "pdf") {
            return FileReadResult.Document(
                AttachedFile(
                    displayName = displayName,
                    mimeType = "application/pdf",
                    categoryLabel = "PDF",
                    sizeBytes = actualSize,
                    bytes = bytes
                )
            )
        }

        // 2. Word .docx documents (extract clean text locally so Gemini reads it reliably)
        if (rawMime == DOCX_MIME || extension == "docx") {
            val docxText = extractDocxText(bytes)
            return if (!docxText.isNullOrBlank()) {
                FileReadResult.Document(
                    AttachedFile(
                        displayName = displayName,
                        mimeType = "text/plain",
                        categoryLabel = "DOCX",
                        sizeBytes = actualSize,
                        bytes = ByteArray(0),
                        extractedText = docxText
                    )
                )
            } else {
                FileReadResult.Error("Could not extract readable text from \"$displayName\". Try exporting it as PDF.")
            }
        }

        // 3. Plain text, CSV, JSON, Markdown, XML, HTML, source code
        if (rawMime.startsWith("text/") || rawMime in TEXT_MIME_EXACT || extension in TEXT_CODE_EXTENSIONS) {
            val text = decodeUtf8Capped(bytes)
            val label = extension.uppercase(Locale.US).ifBlank { "TEXT" }.take(6)
            return FileReadResult.Document(
                AttachedFile(
                    displayName = displayName,
                    mimeType = "text/plain",
                    categoryLabel = label,
                    sizeBytes = actualSize,
                    bytes = ByteArray(0),
                    extractedText = text
                )
            )
        }

        // 4. Audio files (native Gemini multimodal audio understanding)
        val audioMime = when {
            rawMime.startsWith("audio/") -> rawMime
            extension in AUDIO_EXTENSION_TO_MIME -> AUDIO_EXTENSION_TO_MIME[extension]
            else -> null
        }
        if (audioMime != null) {
            return FileReadResult.Document(
                AttachedFile(
                    displayName = displayName,
                    mimeType = audioMime,
                    categoryLabel = "AUDIO",
                    sizeBytes = actualSize,
                    bytes = bytes
                )
            )
        }

        // 5. Short video clips (<= 12 MB, native Gemini video understanding)
        val videoMime = when {
            rawMime.startsWith("video/") -> rawMime
            extension in VIDEO_EXTENSION_TO_MIME -> VIDEO_EXTENSION_TO_MIME[extension]
            else -> null
        }
        if (videoMime != null) {
            return FileReadResult.Document(
                AttachedFile(
                    displayName = displayName,
                    mimeType = videoMime,
                    categoryLabel = "VIDEO",
                    sizeBytes = actualSize,
                    bytes = bytes
                )
            )
        }

        // 6. Heuristic check: if Android SAF gave application/octet-stream for a plain text file
        if ((rawMime.isEmpty() || rawMime == "application/octet-stream") && looksLikeUtf8Text(bytes)) {
            return FileReadResult.Document(
                AttachedFile(
                    displayName = displayName,
                    mimeType = "text/plain",
                    categoryLabel = "TEXT",
                    sizeBytes = actualSize,
                    bytes = ByteArray(0),
                    extractedText = decodeUtf8Capped(bytes)
                )
            )
        }

        return FileReadResult.Error(
            "Unsupported file type \"$displayName\". Try PDF, DOCX, TXT, CSV, JSON, code, audio, short video, or images."
        )
    }

    private fun readBytesCapped(context: Context, uri: Uri, maxBytes: Long): ByteArray? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        return null
                    }
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed reading file URI $uri", e)
            null
        }
    }

    private fun decodeUtf8Capped(bytes: ByteArray): String {
        val raw = String(bytes, StandardCharsets.UTF_8)
        return if (raw.length > MAX_EXTRACTED_TEXT_CHARS) {
            raw.substring(0, MAX_EXTRACTED_TEXT_CHARS) +
                "\n\n[Note: File truncated to first $MAX_EXTRACTED_TEXT_CHARS characters for analysis.]"
        } else {
            raw
        }
    }

    private fun looksLikeUtf8Text(bytes: ByteArray): Boolean {
        val sampleLen = minOf(bytes.size, 2048)
        var nonPrintable = 0
        for (i in 0 until sampleLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return false
            if (b < 0x09 || (b in 0x0E..0x1F)) {
                nonPrintable++
            }
        }
        return nonPrintable * 20 < sampleLen
    }

    private fun extractDocxText(docxBytes: ByteArray): String? {
        return try {
            ZipInputStream(ByteArrayInputStream(docxBytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name == "word/document.xml") {
                        val xmlOut = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            val n = zis.read(buffer)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_DOCX_XML_BYTES) break
                            xmlOut.write(buffer, 0, n)
                        }
                        val xml = xmlOut.toString(StandardCharsets.UTF_8.name())
                        val cleaned = xml
                            .replace(Regex("</w:p>"), "\n")
                            .replace(Regex("<w:tab/>"), "\t")
                            .replace(Regex("<w:br[^>]*/>"), "\n")
                            .replace(Regex("<[^>]+>"), "")
                            .replace("&amp;", "&")
                            .replace("&lt;", "<")
                            .replace("&gt;", ">")
                            .replace("&quot;", "\"")
                            .replace("&apos;", "'")
                            .replace(Regex("\n{3,}"), "\n\n")
                            .trim()
                        return if (cleaned.length > MAX_EXTRACTED_TEXT_CHARS) {
                            cleaned.substring(0, MAX_EXTRACTED_TEXT_CHARS) +
                                "\n\n[Note: Document truncated to first $MAX_EXTRACTED_TEXT_CHARS characters.]"
                        } else {
                            cleaned
                        }
                    }
                    entry = zis.nextEntry
                }
            }
            null
        } catch (e: Exception) {
            Log.e(TAG, "DOCX text extraction failed", e)
            null
        }
    }
}
