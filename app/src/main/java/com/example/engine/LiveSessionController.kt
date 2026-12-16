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
    val isWakeWordStandby: Boolean = false,
    val isAwakeFromWakeWord: Boolean = false,
    val activeWakePhrase: String = "hello prometheus",
    val voicePhase: VoicePhase = VoicePhase.IDLE,
    val isMicMuted: Boolean = false,
    val isAutoNarrateOn: Boolean = true,
    val micRmsLevel: Float = 0f,
    val waveformBars: List<Float> = List(WAVEFORM_BAR_COUNT) { IDLE_BAR_LEVEL },
    val livePartialTranscript: String = "",
    val lastUserPrompt: String = "",
    val latestNarration: String = "",
    val errorMessage: String? = null,
    val screenPreviewBitmap: Bitmap? = null,
    val lastChangeScore: Float = 0f,
    val recentTranscriptLog: List<LiveTurn> = emptyList()
) {
    val isAnyLiveModeActive: Boolean
        get() = isCastingScreen || isFloatingHudVisible || isWakeWordStandby

    companion object {
        const val WAVEFORM_BAR_COUNT = 24
        const val IDLE_BAR_LEVEL = 0.08f
    }
}

interface LiveServiceCommandBridge {
    fun onTriggerListenNow()
    fun onToggleMicMute()
    fun onToggleAutoNarrate()
    fun onNarrateScreenNow()
    fun onToggleFloatingHud(show: Boolean)
    fun onAskTypedQuestion(question: String)
    fun onReturnToWakeStandby()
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

    /**
     * Pushes a normalized [0f..1f] real-time microphone RMS sample into the rolling 24-bar waveform.
     */
    fun pushMicRms(normalizedLevel: Float) {
        val clamped = normalizedLevel.coerceIn(0f, 1f)
        _state.update { current ->
            val smoothed = (current.micRmsLevel * 0.35f + clamped * 0.65f).coerceIn(0f, 1f)
            val barAmplitude = (LiveSessionState.IDLE_BAR_LEVEL + smoothed * 0.92f).coerceIn(0.08f, 1f)
            val nextBars = if (current.waveformBars.size >= LiveSessionState.WAVEFORM_BAR_COUNT) {
                current.waveformBars.drop(1) + barAmplitude
            } else {
                List(LiveSessionState.WAVEFORM_BAR_COUNT - 1) { LiveSessionState.IDLE_BAR_LEVEL } + barAmplitude
            }
            current.copy(
                micRmsLevel = smoothed,
                waveformBars = nextBars
            )
        }
    }

    fun resetWaveform() {
        _state.update { current ->
            current.copy(
                micRmsLevel = 0f,
                waveformBars = List(LiveSessionState.WAVEFORM_BAR_COUNT) { LiveSessionState.IDLE_BAR_LEVEL }
            )
        }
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

    fun returnToWakeStandby() {
        commandBridge?.onReturnToWakeStandby()
    }

    fun stopSession() {
        commandBridge?.onStopSession()
        _state.update {
            LiveSessionState(
                isAutoNarrateOn = it.isAutoNarrateOn,
                activeWakePhrase = it.activeWakePhrase
            )
        }
    }
}
