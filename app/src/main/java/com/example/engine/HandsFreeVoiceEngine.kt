package com.example.engine

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.UUID

/**
 * Crash-hardened hands-free voice loop combining Android SpeechRecognizer and TextToSpeech.
 *
 * Android 8 (Samsung J7 Max) protections:
 * - Strictly filters RecognitionService candidates to enabled, exported, zero-permission external
 *   services, prioritizing Google Speech over Samsung S Voice/Bixby to prevent async SecurityException
 *   crashes inside SpeechRecognizer's internal bindService() call.
 * - Destroys & recreates SpeechRecognizer after fatal/client errors and cycles fallback components
 *   so recognition never gets stuck silently.
 * - Guards all callbacks on the main looper and ignores late callbacks after release().
 */
class HandsFreeVoiceEngine(
    private val context: Context,
    private val onPartialText: (String) -> Unit,
    private val onFinalSpokenPrompt: (String) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onSpeakingChanged: (Boolean) -> Unit,
    private val onVoiceError: (String) -> Unit,
    private val onRmsChanged: (Float) -> Unit = {},
    private val onFallbackToSystemVoiceDialog: (() -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    @Volatile
    private var released = false

    private var continuousMode = false
    private var muted = false
    private var busyAnalyzing = false
    private var currentlySpeaking = false
    private var currentlyListening = false
    private var speechRate = 1.05f
    private var pendingUtterance: String? = null
    private var onSpeechFinishedCallback: (() -> Unit)? = null

    private var candidateComponents: List<ComponentName?> = emptyList()
    private var candidateIndex = 0
    private var consecutiveHardErrors = 0

    private val restartRunnable = Runnable {
        if (!released && continuousMode && !muted && !busyAnalyzing && !currentlySpeaking && !currentlyListening) {
            beginListeningOnMain()
        }
    }

    init {
        try {
            tts = TextToSpeech(appContext) { status ->
                if (released) return@TextToSpeech
                if (status == TextToSpeech.SUCCESS) {
                    runCatching {
                        tts?.language = Locale.getDefault()
                        tts?.setSpeechRate(speechRate)
                        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                postIfAlive {
                                    currentlySpeaking = true
                                    onSpeakingChanged(true)
                                }
                            }

                            override fun onDone(utteranceId: String?) {
                                postIfAlive {
                                    currentlySpeaking = false
                                    onSpeakingChanged(false)
                                    val callback = onSpeechFinishedCallback
                                    onSpeechFinishedCallback = null
                                    if (callback != null) {
                                        callback()
                                    } else {
                                        scheduleRestartIfEligible(450L)
                                    }
                                }
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                handleTtsFailure()
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                handleTtsFailure()
                            }
                        })
                    }
                    ttsReady = true
                    postIfAlive {
                        pendingUtterance?.let { queued ->
                            val cb = onSpeechFinishedCallback
                            pendingUtterance = null
                            speak(queued, cb)
                        }
                    }
                } else {
                    Log.w(TAG, "TextToSpeech init failed with status=$status")
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "TextToSpeech construction failed", t)
        }
    }

    private fun handleTtsFailure() {
        postIfAlive {
            currentlySpeaking = false
            onSpeakingChanged(false)
            val callback = onSpeechFinishedCallback
            onSpeechFinishedCallback = null
            if (callback != null) {
                callback()
            } else {
                scheduleRestartIfEligible(600L)
            }
        }
    }

    private fun postIfAlive(block: () -> Unit) {
        if (released) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (!released) runCatching { block() }
        } else {
            mainHandler.post {
                if (!released) runCatching { block() }
            }
        }
    }

    fun setSpeechRate(rate: Float) {
        speechRate = rate.coerceIn(0.75f, 1.5f)
        if (ttsReady && !released) {
            runCatching { tts?.setSpeechRate(speechRate) }
        }
    }

    fun startContinuousListening() {
        postIfAlive {
            continuousMode = true
            muted = false
            consecutiveHardErrors = 0
            if (!busyAnalyzing && !currentlySpeaking) {
                beginListeningOnMain()
            }
        }
    }

    fun setMuted(isMuted: Boolean) {
        postIfAlive {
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
        postIfAlive {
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
        postIfAlive {
            interruptSpeechInternal()
            muted = false
            busyAnalyzing = false
            consecutiveHardErrors = 0
            if (currentlyListening) {
                stopRecognizerOnMain()
                return@postIfAlive
            }
            beginListeningOnMain()
        }
    }

    fun stopListeningNow() {
        postIfAlive {
            mainHandler.removeCallbacks(restartRunnable)
            stopRecognizerOnMain()
        }
    }

    fun speak(rawText: String, onFinished: (() -> Unit)? = null) {
        val clean = sanitizeForSpeech(rawText)
        if (clean.isBlank()) {
            postIfAlive { onFinished?.invoke() }
            return
        }
        postIfAlive {
            mainHandler.removeCallbacks(restartRunnable)
            stopRecognizerOnMain()
            onSpeechFinishedCallback = onFinished
            if (!ttsReady) {
                pendingUtterance = clean
                return@postIfAlive
            }
            currentlySpeaking = true
            onSpeakingChanged(true)
            val id = UUID.randomUUID().toString()
            val result = runCatching {
                tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, id)
            }.getOrNull()
            if (result != TextToSpeech.SUCCESS) {
                handleTtsFailure()
            }
        }
    }

    fun interruptSpeech() {
        postIfAlive {
            interruptSpeechInternal()
        }
    }

    fun stopAll() {
        postIfAlive {
            continuousMode = false
            mainHandler.removeCallbacks(restartRunnable)
            destroyRecognizerOnMain()
            interruptSpeechInternal()
        }
    }

    fun release() {
        released = true
        mainHandler.post {
            continuousMode = false
            mainHandler.removeCallbacks(restartRunnable)
            runCatching { speechRecognizer?.cancel() }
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
        onSpeechFinishedCallback = null
        runCatching { tts?.stop() }
        if (currentlySpeaking) {
            currentlySpeaking = false
            onSpeakingChanged(false)
        }
    }

    /**
     * Builds an ordered list of safe, bindable external RecognitionService components.
     * Critically filters out:
     * - our own PrometheusRecognitionService (prevents infinite recursion),
     * - disabled or non-exported services, and
     * - permission-protected OEM services (which throw uncaught async SecurityException on Android 8!).
     */
    private fun resolveSafeRecognitionCandidates(): List<ComponentName?> {
        val result = mutableListOf<ComponentName?>()

        // 1. Query all installed RecognitionServices that are exported and require no special bind permission
        val safeExternal = findSafeExternalRecognitionComponents(appContext)
        result.addAll(safeExternal)

        // 2. Also include default system recognizer (null component) ONLY if the system default
        //    is NOT our own PrometheusRecognitionService (which would recurse).
        val defaultSetting = runCatching {
            Settings.Secure.getString(appContext.contentResolver, "voice_recognition_service")
        }.getOrNull().orEmpty()
        val defaultIsUs = defaultSetting.startsWith("${appContext.packageName}/")
        if (!defaultIsUs && SpeechRecognizer.isRecognitionAvailable(appContext)) {
            if (result.isEmpty()) {
                result.add(null)
            } else {
                // Put system default as fallback if Google explicit component fails
                result.add(null)
            }
        }

        return result.distinct()
    }

    private fun ensureRecognizer(): SpeechRecognizer? {
        if (released) return null

        val hasMicPerm = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPerm) {
            onVoiceError("Microphone permission is required for voice input.")
            return null
        }

        if (candidateComponents.isEmpty()) {
            candidateComponents = resolveSafeRecognitionCandidates()
            candidateIndex = 0
        }

        if (candidateComponents.isEmpty()) {
            Log.w(TAG, "No safe background RecognitionService available on this device.")
            if (onFallbackToSystemVoiceDialog != null && !continuousMode) {
                onFallbackToSystemVoiceDialog.invoke()
            } else {
                onVoiceError("No compatible voice recognition engine found. Install or enable Google Speech Services.")
            }
            return null
        }

        if (speechRecognizer == null) {
            val component = candidateComponents.getOrNull(candidateIndex % candidateComponents.size)
            Log.d(TAG, "Creating SpeechRecognizer using component=${component?.flattenToShortString() ?: "system-default"}")
            speechRecognizer = try {
                val created = if (component != null) {
                    SpeechRecognizer.createSpeechRecognizer(appContext, component)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(appContext)
                }
                created.setRecognitionListener(createRecognitionListener())
                created
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to create SpeechRecognizer for component=$component", t)
                advanceCandidateAndRetryOrFallback("Speech recognizer could not initialize on this device.")
                null
            }
        }
        return speechRecognizer
    }

    private fun createRecognitionListener(): RecognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            postIfAlive {
                consecutiveHardErrors = 0
                currentlyListening = true
                onListeningChanged(true)
            }
        }

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) {
            if (released) return
            // Android SpeechRecognizer typically reports -2dB (silence) to +10dB (loud voice)
            val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            postIfAlive { onRmsChanged(normalized) }
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            postIfAlive {
                currentlyListening = false
                onRmsChanged(0f)
                onListeningChanged(false)
            }
        }

        override fun onError(error: Int) {
            postIfAlive {
                currentlyListening = false
                onRmsChanged(0f)
                onListeningChanged(false)
                Log.w(TAG, "SpeechRecognizer onError code=$error continuous=$continuousMode")

                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        if (continuousMode) {
                            scheduleRestartIfEligible(750L)
                        } else {
                            onVoiceError("Didn't catch that. Tap the mic and speak clearly.")
                        }
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        destroyRecognizerOnMain()
                        onVoiceError("Microphone permission is required for voice input.")
                    }
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        // On Android 8 Samsung, destroy & recreate to unstick a busy recognizer
                        destroyRecognizerOnMain()
                        if (continuousMode) {
                            scheduleRestartIfEligible(1100L)
                        } else {
                            advanceCandidateAndRetryOrFallback("Voice service was busy. Try tapping the mic again.")
                        }
                    }
                    SpeechRecognizer.ERROR_CLIENT,
                    SpeechRecognizer.ERROR_AUDIO,
                    SpeechRecognizer.ERROR_SERVER,
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                        destroyRecognizerOnMain()
                        consecutiveHardErrors++
                        if (!continuousMode) {
                            advanceCandidateAndRetryOrFallback(
                                if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) {
                                    "Voice recognition needs an internet connection."
                                } else {
                                    "Background voice service unavailable — switching to system voice input."
                                }
                            )
                        } else {
                            if (candidateComponents.size > 1 && consecutiveHardErrors >= 2) {
                                candidateIndex = (candidateIndex + 1) % candidateComponents.size
                                consecutiveHardErrors = 0
                            }
                            scheduleRestartIfEligible(1400L)
                        }
                    }
                    else -> {
                        destroyRecognizerOnMain()
                        if (continuousMode) {
                            scheduleRestartIfEligible(1500L)
                        } else {
                            advanceCandidateAndRetryOrFallback("Voice recognition error ($error).")
                        }
                    }
                }
            }
        }

        override fun onResults(results: Bundle?) {
            postIfAlive {
                consecutiveHardErrors = 0
                currentlyListening = false
                onRmsChanged(0f)
                onListeningChanged(false)
                val spoken = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                onPartialText("")
                if (spoken.isNotBlank()) {
                    onFinalSpokenPrompt(spoken)
                } else if (continuousMode) {
                    scheduleRestartIfEligible(700L)
                }
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (partial.isNotEmpty()) {
                postIfAlive { onPartialText(partial) }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun advanceCandidateAndRetryOrFallback(fallbackErrorMsg: String) {
        if (released) return
        destroyRecognizerOnMain()
        if (candidateIndex + 1 < candidateComponents.size) {
            candidateIndex++
            mainHandler.postDelayed({
                if (!released && !muted && !busyAnalyzing && !currentlySpeaking) {
                    beginListeningOnMain()
                }
            }, 250L)
        } else if (onFallbackToSystemVoiceDialog != null && !continuousMode) {
            onFallbackToSystemVoiceDialog.invoke()
        } else {
            onVoiceError(fallbackErrorMsg)
        }
    }

    private fun beginListeningOnMain() {
        if (released) return
        val recognizer = ensureRecognizer() ?: return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 2200L)
        }
        try {
            recognizer.startListening(intent)
        } catch (t: Throwable) {
            Log.e(TAG, "startListening failed", t)
            destroyRecognizerOnMain()
            if (continuousMode) {
                scheduleRestartIfEligible(1200L)
            } else {
                advanceCandidateAndRetryOrFallback("Unable to start voice recognition on this device.")
            }
        }
    }

    private fun stopRecognizerOnMain() {
        currentlyListening = false
        onRmsChanged(0f)
        onListeningChanged(false)
        runCatching { speechRecognizer?.cancel() }
    }

    private fun destroyRecognizerOnMain() {
        currentlyListening = false
        onRmsChanged(0f)
        onListeningChanged(false)
        runCatching { speechRecognizer?.cancel() }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    private fun scheduleRestartIfEligible(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (!released && continuousMode && !muted && !busyAnalyzing && !currentlySpeaking) {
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

        private val PREFERRED_RECOGNITION_PACKAGES = listOf(
            "com.google.android.googlequicksearchbox",
            "com.google.android.tts",
            "com.google.android.as"
        )

        /**
         * Returns external, enabled, exported, zero-permission RecognitionServices prioritized by
         * reliability (Google Speech first). Filtering out permission-protected and non-exported
         * OEM services prevents uncaught SecurityExceptions inside Android 8 SpeechRecognizer.
         */
        @Suppress("DEPRECATION")
        fun findSafeExternalRecognitionComponents(context: Context): List<ComponentName> {
            val services = runCatching {
                context.packageManager.queryIntentServices(
                    Intent(RecognitionService.SERVICE_INTERFACE),
                    PackageManager.MATCH_DEFAULT_ONLY
                )
            }.getOrDefault(emptyList()).ifEmpty {
                runCatching {
                    context.packageManager.queryIntentServices(
                        Intent(RecognitionService.SERVICE_INTERFACE),
                        0
                    )
                }.getOrDefault(emptyList())
            }

            val safe = services.mapNotNull { info ->
                val svc = info.serviceInfo ?: return@mapNotNull null
                val pkg = svc.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                if (!svc.enabled || !svc.exported) return@mapNotNull null
                if (svc.applicationInfo?.enabled == false) return@mapNotNull null
                // CRITICAL: Services declaring a bind permission crash SpeechRecognizer.bindService()
                // asynchronously with SecurityException on Android 8 Samsung devices.
                if (!svc.permission.isNullOrBlank()) return@mapNotNull null
                ComponentName(pkg, svc.name)
            }.distinct()

            return safe.sortedBy { comp ->
                val idx = PREFERRED_RECOGNITION_PACKAGES.indexOf(comp.packageName)
                if (idx >= 0) idx else PREFERRED_RECOGNITION_PACKAGES.size
            }
        }

        fun buildSystemVoiceDialogIntent(promptHint: String = "Speak to Prometheus AI"): Intent {
            return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PROMPT, promptHint)
            }
        }
    }
}
