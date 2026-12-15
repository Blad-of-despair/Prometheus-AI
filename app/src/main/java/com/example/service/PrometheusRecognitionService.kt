package com.example.service

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * Required RecognitionService paired with PrometheusVoiceInteractionService so Android 8+
 * Default Assist App Settings can assign Prometheus AI without crashing on a null
 * recognitionService component. Delegates speech recognition to the device's system
 * RecognitionService (excluding our own package to prevent recursion).
 */
class PrometheusRecognitionService : RecognitionService() {

    private var delegateRecognizer: SpeechRecognizer? = null

    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        if (listener == null) return
        val externalComponent = findExternalRecognitionComponent()
        if (externalComponent == null) {
            runCatching { listener.error(SpeechRecognizer.ERROR_CLIENT) }
            return
        }

        runCatching { delegateRecognizer?.destroy() }
        delegateRecognizer = SpeechRecognizer.createSpeechRecognizer(this, externalComponent).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    runCatching { listener.readyForSpeech(params ?: Bundle.EMPTY) }
                }

                override fun onBeginningOfSpeech() {
                    runCatching { listener.beginningOfSpeech() }
                }

                override fun onRmsChanged(rmsdB: Float) {
                    runCatching { listener.rmsChanged(rmsdB) }
                }

                override fun onBufferReceived(buffer: ByteArray?) {
                    if (buffer != null) runCatching { listener.bufferReceived(buffer) }
                }

                override fun onEndOfSpeech() {
                    runCatching { listener.endOfSpeech() }
                }

                override fun onError(error: Int) {
                    runCatching { listener.error(error) }
                }

                override fun onResults(results: Bundle?) {
                    runCatching { listener.results(results ?: Bundle.EMPTY) }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    runCatching { listener.partialResults(partialResults ?: Bundle.EMPTY) }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
        }

        try {
            delegateRecognizer?.startListening(recognizerIntent ?: Intent())
        } catch (e: Exception) {
            Log.w(TAG, "Delegate recognizer failed to start: ${e.message}")
            runCatching { listener.error(SpeechRecognizer.ERROR_CLIENT) }
        }
    }

    override fun onStopListening(listener: Callback?) {
        runCatching { delegateRecognizer?.stopListening() }
    }

    override fun onCancel(listener: Callback?) {
        runCatching { delegateRecognizer?.cancel() }
    }

    override fun onDestroy() {
        runCatching { delegateRecognizer?.destroy() }
        delegateRecognizer = null
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun findExternalRecognitionComponent(): ComponentName? {
        val services = packageManager.queryIntentServices(Intent(SERVICE_INTERFACE), 0)
        val match = services.firstOrNull { info ->
            val pkg = info.serviceInfo?.packageName
            !pkg.isNullOrBlank() && pkg != packageName
        } ?: return null
        return ComponentName(match.serviceInfo.packageName, match.serviceInfo.name)
    }

    companion object {
        private const val TAG = "PrometheusRecService"
    }
}
