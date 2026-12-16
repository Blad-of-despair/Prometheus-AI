package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class ConversationMode {
    CHAT,
    LIVE_SCREEN,
    ASSIST_POPUP;

    companion object {
        fun fromRaw(raw: String?): ConversationMode =
            entries.firstOrNull { it.name == raw } ?: CHAT
    }
}

enum class MessageRole {
    USER,
    MODEL;

    companion object {
        fun fromRaw(raw: String?): MessageRole =
            entries.firstOrNull { it.name == raw } ?: MODEL
    }
}

enum class CaptureQuality(val maxDimensionPx: Int, val jpegQuality: Int, val label: String) {
    FAST_480P(540, 68, "480p Fast (Best for J7 Max)"),
    CRISP_720P(720, 76, "720p Crisp (Text & Small UI)");

    companion object {
        fun fromRaw(raw: String?): CaptureQuality =
            entries.firstOrNull { it.name == raw } ?: FAST_480P
    }
}

enum class AiModelOption(
    val modelId: String,
    val displayName: String,
    val shortName: String,
    val badge: String,
    val subtitle: String,
    val requiresBlaze: Boolean,
    val usesMinimalThinking: Boolean
) {
    HYDROGEN_4(
        modelId = "gemini-4-hydrogen",
        displayName = "Gemini 4 Hydrogen",
        shortName = "4 Hydrogen",
        badge = "Default • Free",
        subtitle = "Flagship balance of speed, vision & document analysis",
        requiresBlaze = false,
        usesMinimalThinking = false
    ),
    FLASH_3_8(
        modelId = "gemini-3.8-flash",
        displayName = "Gemini 3.8 Flash",
        shortName = "3.8 Flash",
        badge = "Balanced • Free",
        subtitle = "Strong general-purpose multimodal chat & file analysis",
        requiresBlaze = false,
        usesMinimalThinking = false
    ),
    FLASH_LITE_3_5(
        modelId = "gemini-3.5-flash-lite",
        displayName = "Gemini 3.5 Flash-Lite",
        shortName = "3.5 Flash-Lite",
        badge = "Fastest • Free",
        subtitle = "Ultra-low latency & lightweight replies on 4GB RAM",
        requiresBlaze = false,
        usesMinimalThinking = true
    ),
    ARGON_4(
        modelId = "gemini-4-argon",
        displayName = "Gemini 4 Argon",
        shortName = "4 Argon",
        badge = "Pro • Blaze",
        subtitle = "Deepest reasoning for complex code, math & long files",
        requiresBlaze = true,
        usesMinimalThinking = false
    );

    companion object {
        fun fromRaw(raw: String?): AiModelOption =
            entries.firstOrNull { it.name == raw || it.modelId == raw } ?: HYDROGEN_4
    }
}

data class UserPreferences(
    val captureQuality: CaptureQuality = CaptureQuality.FAST_480P,
    val autoNarrateEnabled: Boolean = true,
    val narrateIntervalSeconds: Int = 8,
    val ttsSpeechRate: Float = 1.05f,
    val speakRepliesInChat: Boolean = false,
    val selectedModel: AiModelOption = AiModelOption.HYDROGEN_4,
    val activeCustomProviderId: String? = null,
    val wakeWordEnabled: Boolean = false,
    val wakePhrase: String = "hello prometheus",
    val wakeGreeting: String = "Hello master, how can I help you today?"
)

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String? = null,
    val photoUrl: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "New Conversation",
    val lastMessagePreview: String = "",
    val mode: String = ConversationMode.CHAT.name,
    val messageCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedMode: ConversationMode
        get() = ConversationMode.fromRaw(mode)
}

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = MessageRole.USER.name,
    val text: String = "",
    val hadScreenContext: Boolean = false,
    val hadImageAttachment: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    val parsedRole: MessageRole
        get() = MessageRole.fromRaw(role)
}
