package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.model.AiModelOption
import com.example.data.model.ChatMessage
import com.example.data.model.MessageRole
import com.example.engine.AttachedFile
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

private const val TAG = "GeminiAiRepository"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FILE_ANALYSIS_PRIMARY_TIMEOUT_MS = 45_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val FILE_ANALYSIS_FALLBACK_TIMEOUT_MS = 50_000L
private const val FAST_NARRATE_TIMEOUT_MS = 20_000L
private const val IMAGE_GEN_TIMEOUT_MS = 60_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

class GeminiAiRepository {

    private val chatSystemPrompt = content {
        text(
            "You are Prometheus AI, a fast, helpful, and friendly personal AI assistant built for Android. " +
                "Give clear, accurate, concise answers. Format structured lists cleanly. " +
                "When an image, screen capture, PDF, document, code file, audio, or video is attached, " +
                "analyze its contents thoroughly, cite specific details from the file, and guide the user clearly."
        )
    }

    private val liveVoiceSystemPrompt = content {
        text(
            "You are Prometheus AI running in hands-free Live Voice & Screen Companion mode on an Android phone. " +
                "Your responses are spoken aloud via Text-to-Speech, so keep answers natural, conversational, " +
                "and concise (usually 1 to 3 short sentences unless the user asks for details). " +
                "Avoid markdown asterisks, bullet symbols, or code fences so speech sounds completely natural. " +
                "Directly describe what is visible on the user's screen and answer their spoken question."
        )
    }

    private val chatModelCache = ConcurrentHashMap<AiModelOption, GenerativeModel>()

    private fun createChatModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = chatSystemPrompt
        )

    private fun getChatModel(option: AiModelOption): GenerativeModel =
        chatModelCache.getOrPut(option) {
            val level = if (option.usesMinimalThinking) ThinkingLevel.MINIMAL else ThinkingLevel.LOW
            createChatModel(modelName = option.modelId, level = level)
        }

    private fun createLiveModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                maxOutputTokens = 1024
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = liveVoiceSystemPrompt
        )

    // Lazy initialization so FirebaseApp & App Check are guaranteed ready before first call.
    private val fallbackChatModel by lazy {
        getChatModel(AiModelOption.FLASH_LITE_3_5)
    }

    private val primaryLiveModel by lazy {
        createLiveModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
    }

    private val fastLiveModel by lazy {
        createLiveModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
        fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS,
        allowFallbackOnQuota: Boolean = true,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(primaryTimeoutMs) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${primaryTimeoutMs}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!allowFallbackOnQuota && e is QuotaExceededException) {
                throw e
            }
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(fallbackTimeoutMs) { block(fallback) }
    }

    suspend fun streamChatReply(
        history: List<ChatMessage>,
        userPrompt: String,
        attachedImage: Bitmap? = null,
        attachedFile: AttachedFile? = null,
        selectedModel: AiModelOption = AiModelOption.HYDROGEN_4,
        onChunk: (String) -> Unit
    ): String {
        val recentHistory: List<Content> = history
            .takeLast(14)
            .map { msg ->
                val role = if (msg.parsedRole == MessageRole.USER) "user" else "model"
                content(role) { text(msg.text) }
            }

        val promptContent = content("user") {
            if (attachedImage != null) {
                image(attachedImage)
            }
            if (attachedFile != null) {
                val extracted = attachedFile.extractedText
                if (extracted != null) {
                    text(
                        "Attached file: ${attachedFile.displayName} (${attachedFile.categoryLabel}, ${attachedFile.formattedSize})\n" +
                            "--- BEGIN FILE CONTENT ---\n$extracted\n--- END FILE CONTENT ---"
                    )
                } else {
                    inlineData(attachedFile.bytes, attachedFile.mimeType)
                    text("Attached file: ${attachedFile.displayName} (${attachedFile.mimeType}, ${attachedFile.formattedSize}).")
                }
            }
            text(userPrompt)
        }

        val primaryModel = getChatModel(selectedModel)
        val hasHeavyAttachment = attachedFile != null || attachedImage != null
        val primaryTimeout = if (hasHeavyAttachment) FILE_ANALYSIS_PRIMARY_TIMEOUT_MS else PRIMARY_TIMEOUT_MS
        val fallbackTimeout = if (hasHeavyAttachment) FILE_ANALYSIS_FALLBACK_TIMEOUT_MS else FALLBACK_TIMEOUT_MS

        val executeStream: suspend (GenerativeModel) -> String = { model ->
            val chat = model.startChat(history = recentHistory)
            val accumulated = StringBuilder()
            chat.sendMessageStream(promptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            accumulated.toString().trim()
        }

        if (selectedModel == AiModelOption.FLASH_LITE_3_5) {
            return withTimeout(fallbackTimeout) { executeStream(primaryModel) }
        }

        return runWithFallback(
            primary = primaryModel,
            fallback = fallbackChatModel,
            primaryTimeoutMs = primaryTimeout,
            fallbackTimeoutMs = fallbackTimeout,
            allowFallbackOnQuota = !selectedModel.requiresBlaze,
            block = executeStream
        )
    }

    suspend fun streamLiveScreenAnswer(
        userSpokenPrompt: String,
        screenBitmap: Bitmap?,
        rollingContext: List<Pair<String, String>>,
        onChunk: (String) -> Unit
    ): String {
        val history = rollingContext.takeLast(6).flatMap { (userLine, modelLine) ->
            listOf(
                content("user") { text(userLine) },
                content("model") { text(modelLine) }
            )
        }
        val promptContent = content("user") {
            if (screenBitmap != null) {
                image(screenBitmap)
                text("Here is what is currently on my Android screen. $userSpokenPrompt")
            } else {
                text(userSpokenPrompt)
            }
        }

        return runWithFallback(primaryLiveModel, fastLiveModel) { model ->
            val chat = model.startChat(history = history)
            val accumulated = StringBuilder()
            chat.sendMessageStream(promptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            accumulated.toString().trim()
        }
    }

    /**
     * Ultra-low-latency narration for periodic hands-free Auto-Narrate ticks.
     * Uses gemini-3.5-flash-lite with ThinkingLevel.MINIMAL directly so TTS speaks immediately.
     */
    suspend fun narrateScreenChange(
        screenBitmap: Bitmap,
        previousNarration: String?
    ): String {
        val prompt = content("user") {
            image(screenBitmap)
            val contextHint = if (!previousNarration.isNullOrBlank()) {
                "Previously you described: \"$previousNarration\". "
            } else {
                ""
            }
            text(
                "${contextHint}Briefly dictate in 1 to 2 natural spoken sentences what is happening " +
                    "on this Android screen right now. Focus on what changed or the main content/buttons visible."
            )
        }
        return withTimeout(FAST_NARRATE_TIMEOUT_MS) {
            val accumulated = StringBuilder()
            fastLiveModel.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                }
            }
            accumulated.toString().trim()
        }
    }

    // Minimal, safe zero-configuration baseline for Nano Banana image generation & editing
    private val imageGenModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    /**
     * Generates a new image from a text prompt, or edits/remixes a user-supplied image
     * using gemini-nano-banana-2.1 via Firebase AI Logic. Uses a realistic 60-second timeout.
     */
    suspend fun generateOrEditImage(
        prompt: String,
        sourceImage: Bitmap? = null
    ): Bitmap? = withTimeout(IMAGE_GEN_TIMEOUT_MS) {
        val response = if (sourceImage != null) {
            imageGenModel.generateContent(
                content {
                    image(sourceImage)
                    text(prompt)
                }
            )
        } else {
            imageGenModel.generateContent(prompt)
        }
        response.candidates.firstOrNull()
            ?.content?.parts
            ?.filterIsInstance<ImagePart>()
            ?.firstOrNull()
            ?.image
    }
}
