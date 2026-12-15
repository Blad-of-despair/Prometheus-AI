package com.example.engine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.UUID

/**
 * Hands-free voice loop combining Android SpeechRecognizer and TextToSpeech.
 * Pauses recognition automatically while TTS speaks to prevent acoustic echo,
 * and smoothly resumes listening once speech playback finishes.
 */
class HandsFreeVoiceEngine(
    private val context: Context,
    private val onPartialText: (String) -> Unit,
    private val onFinalSpokenPrompt: (String) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onSpeakingChanged: (Boolean) -> Unit,
    private val onVoiceError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var continuousMode = false
    private var muted = false
    private var busyAnalyzing = false
    private var currentlySpeaking = false
    private var currentlyListening = false
    private var speechRate = 1.05f
    private var pendingUtterance: String? = null

    private val restartRunnable = Runnable {
        if (continuousMode && !muted && !busyAnalyzing && !currentlySpeaking && !currentlyListening) {
            beginListeningOnMain()
        }
    }

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.getDefault()
                tts?.setSpeechRate(speechRate)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        mainHandler.post {
                            currentlySpeaking = true
                            onSpeakingChanged(true)
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        mainHandler.post {
                            currentlySpeaking = false
                            onSpeakingChanged(false)
                            scheduleRestartIfEligible(450L)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        mainHandler.post {
                            currentlySpeaking = false
                            onSpeakingChanged(false)
                            scheduleRestartIfEligible(600L)
                        }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        mainHandler.post {
                            currentlySpeaking = false
                            onSpeakingChanged(false)
                            scheduleRestartIfEligible(600L)
                        }
                    }
                })
                ttsReady = true
                pendingUtterance?.let { queued ->
                    pendingUtterance = null
                    speak(queued)
                }
            } else {
                Log.w(TAG, "TextToSpeech init failed with status=$status")
            }
        }
    }

    fun setSpeechRate(rate: Float) {
        speechRate = rate.coerceIn(0.75f, 1.5f)
        if (ttsReady) {
            tts?.setSpeechRate(speechRate)
        }
    }

    fun startContinuousListening() {
        mainHandler.post {
            continuousMode = true
            muted = false
            if (!busyAnalyzing && !currentlySpeaking) {
                beginListeningOnMain()
            }
        }
    }

    fun setMuted(isMuted: Boolean) {
        mainHandler.post {
            muted = isMuted
            if (isMuted) {
                mainHandler.removeCallbacks(restartRunnable)
                stopRecognizerOnMain()
            } else if (continuousMode && !busyAnalyzing && !currentlySpeaking) {
                beginListeningOnMain()
            }
        }
    }

    fun setAnalyzing(analyzing: Boolean) {
        mainHandler.post {
            busyAnalyzing = analyzing
            if (analyzing) {
                mainHandler.removeCallbacks(restartRunnable)
                stopRecognizerOnMain()
            } else if (continuousMode && !muted && !currentlySpeaking) {
                scheduleRestartIfEligible(350L)
            }
        }
    }

    fun listenOnceNow() {
        mainHandler.post {
            interruptSpeechInternal()
            muted = false
            busyAnalyzing = false
            beginListeningOnMain()
        }
    }

    fun speak(rawText: String) {
        val clean = sanitizeForSpeech(rawText)
        if (clean.isBlank()) return
        mainHandler.post {
            mainHandler.removeCallbacks(restartRunnable)
            stopRecognizerOnMain()
            if (!ttsReady) {
                pendingUtterance = clean
                return@post
            }
            currentlySpeaking = true
            onSpeakingChanged(true)
            val id = UUID.randomUUID().toString()
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, id)
        }
    }

    fun interruptSpeech() {
        mainHandler.post {
            interruptSpeechInternal()
        }
    }

    fun stopAll() {
        mainHandler.post {
            continuousMode = false
            mainHandler.removeCallbacks(restartRunnable)
            stopRecognizerOnMain()
            interruptSpeechInternal()
        }
    }

    fun release() {
        mainHandler.post {
            continuousMode = false
            mainHandler.removeCallbacks(restartRunnable)
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
            runCatching {
                tts?.stop()
                tts?.shutdown()
            }
            tts = null
            ttsReady = false
        }
    }

    private fun interruptSpeechInternal() {
        pendingUtterance = null
        runCatching { tts?.stop() }
        if (currentlySpeaking) {
            currentlySpeaking = false
            onSpeakingChanged(false)
        }
    }

    @Suppress("DEPRECATION")
    private fun findExternalRecognitionComponent(): ComponentName? {
        val services = context.packageManager.queryIntentServices(
            Intent(RecognitionService.SERVICE_INTERFACE),
            0
        )
        val match = services.firstOrNull { info ->
            val pkg = info.serviceInfo?.packageName
            !pkg.isNullOrBlank() && pkg != context.packageName
        } ?: return null
        return ComponentName(match.serviceInfo.packageName, match.serviceInfo.name)
    }

    private fun ensureRecognizer(): SpeechRecognizer? {
        val externalComponent = findExternalRecognitionComponent()
        if (externalComponent == null && !SpeechRecognizer.isRecognitionAvailable(context)) {
            onVoiceError("Speech recognition service is unavailable on this device.")
            return null
        }
        if (speechRecognizer == null) {
            speechRecognizer = (if (externalComponent != null) {
                SpeechRecognizer.createSpeechRecognizer(context, externalComponent)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        currentlyListening = true
                        onListeningChanged(true)
                    }

                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() {
                        currentlyListening = false
                        onListeningChanged(false)
                    }

                    override fun onError(error: Int) {
                        currentlyListening = false
                        onListeningChanged(false)
                        when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                            SpeechRecognizer.ERROR_CLIENT -> {
                                scheduleRestartIfEligible(900L)
                            }
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                                onVoiceError("Microphone permission is required for hands-free voice.")
                            }
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                                scheduleRestartIfEligible(1200L)
                            }
                            else -> {
                                Log.w(TAG, "SpeechRecognizer transient error code=$error")
                                scheduleRestartIfEligible(1500L)
                            }
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        currentlyListening = false
                        onListeningChanged(false)
                        val spoken = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        onPartialText("")
                        if (spoken.isNotBlank()) {
                            onFinalSpokenPrompt(spoken)
                        } else {
                            scheduleRestartIfEligible(700L)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (partial.isNotEmpty()) {
                            onPartialText(partial)
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
            }
        }
        return speechRecognizer
    }

    private fun beginListeningOnMain() {
        val recognizer = ensureRecognizer() ?: return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        try {
            recognizer.startListening(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start SpeechRecognizer: ${e.message}")
            scheduleRestartIfEligible(1200L)
        }
    }

    private fun stopRecognizerOnMain() {
        currentlyListening = false
        onListeningChanged(false)
        runCatching { speechRecognizer?.cancel() }
    }

    private fun scheduleRestartIfEligible(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (continuousMode && !muted && !busyAnalyzing && !currentlySpeaking) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun sanitizeForSpeech(input: String): String {
        return input
            .replace(Regex("```[\\s\\S]*?```"), " code block omitted ")
            .replace(Regex("[*_`#>]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    companion object {
        private const val TAG = "HandsFreeVoiceEngine"
    }
}
