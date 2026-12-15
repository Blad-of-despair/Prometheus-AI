package com.example.engine

import android.content.Intent
import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class VoicePhase {
    IDLE,
    LISTENING,
    ANALYZING,
    SPEAKING,
    ERROR
}

data class LiveTurn(
    val id: Long,
    val speakerLabel: String,
    val isUser: Boolean,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class LiveSessionState(
    val isCastingScreen: Boolean = false,
    val isFloatingHudVisible: Boolean = false,
    val voicePhase: VoicePhase = VoicePhase.IDLE,
    val isMicMuted: Boolean = false,
    val isAutoNarrateOn: Boolean = true,
    val livePartialTranscript: String = "",
    val lastUserPrompt: String = "",
    val latestNarration: String = "",
    val errorMessage: String? = null,
    val screenPreviewBitmap: Bitmap? = null,
    val lastChangeScore: Float = 0f,
    val recentTranscriptLog: List<LiveTurn> = emptyList()
)

interface LiveServiceCommandBridge {
    fun onTriggerListenNow()
    fun onToggleMicMute()
    fun onToggleAutoNarrate()
    fun onNarrateScreenNow()
    fun onToggleFloatingHud(show: Boolean)
    fun onAskTypedQuestion(question: String)
    fun onStopSession()
}

/**
 * Process-wide reactive bridge coordinating FloatingLiveService, LiveCompanionScreen,
 * and AssistOverlayActivity without leaking Activity contexts.
 */
object LiveSessionController {

    private val _state = MutableStateFlow(LiveSessionState())
    val state: StateFlow<LiveSessionState> = _state.asStateFlow()

    @Volatile
    var pendingProjectionResultCode: Int? = null

    @Volatile
    var pendingProjectionData: Intent? = null

    @Volatile
    private var commandBridge: LiveServiceCommandBridge? = null

    private var turnCounter = 0L

    fun attachBridge(bridge: LiveServiceCommandBridge) {
        commandBridge = bridge
    }

    fun detachBridge(bridge: LiveServiceCommandBridge) {
        if (commandBridge === bridge) {
            commandBridge = null
        }
    }

    fun storeProjectionGrant(resultCode: Int, data: Intent) {
        pendingProjectionResultCode = resultCode
        pendingProjectionData = data
    }

    fun consumeProjectionGrant(): Pair<Int, Intent>? {
        val code = pendingProjectionResultCode ?: return null
        val intent = pendingProjectionData ?: return null
        pendingProjectionResultCode = null
        pendingProjectionData = null
        return code to intent
    }

    fun updateState(transform: (LiveSessionState) -> LiveSessionState) {
        _state.update(transform)
    }

    fun appendTurn(speakerLabel: String, isUser: Boolean, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val turn = LiveTurn(
            id = ++turnCounter,
            speakerLabel = speakerLabel,
            isUser = isUser,
            text = trimmed
        )
        _state.update { current ->
            current.copy(
                recentTranscriptLog = (current.recentTranscriptLog + turn).takeLast(24)
            )
        }
    }

    fun triggerListenNow() {
        commandBridge?.onTriggerListenNow()
    }

    fun toggleMicMute() {
        commandBridge?.onToggleMicMute()
    }

    fun toggleAutoNarrate() {
        commandBridge?.onToggleAutoNarrate()
    }

    fun narrateScreenNow() {
        commandBridge?.onNarrateScreenNow()
    }

    fun setFloatingHudVisible(show: Boolean) {
        commandBridge?.onToggleFloatingHud(show)
    }

    fun askTypedQuestion(question: String) {
        commandBridge?.onAskTypedQuestion(question)
    }

    fun stopSession() {
        commandBridge?.onStopSession()
        _state.update {
            LiveSessionState(isAutoNarrateOn = it.isAutoNarrateOn)
        }
    }
}
