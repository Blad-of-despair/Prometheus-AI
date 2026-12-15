package com.example.service

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.util.Log
import com.example.ui.AssistOverlayActivity

private const val TAG = "PrometheusAssistService"

/**
 * Registers Prometheus AI as a selectable Android Digital Assistant so long-pressing
 * the Home button on Samsung Galaxy J7 Max (Android 8) and newer devices opens the
 * translucent Prometheus pop-up overlay over any running app.
 */
class PrometheusVoiceInteractionService : VoiceInteractionService()

class PrometheusVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return PrometheusVoiceInteractionSession(this)
    }
}

class PrometheusVoiceInteractionSession(
    private val serviceContext: Context
) : VoiceInteractionSession(serviceContext) {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        // Disable the default VoiceInteractionSession SoftInputWindow so Android 8's
        // doShow() never tries to show a null/destroyed overlay window while we launch
        // our own translucent AssistOverlayActivity.
        runCatching { setUiEnabled(false) }
            .onFailure { Log.w(TAG, "setUiEnabled(false) failed: ${it.message}") }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)

        val launchIntent = Intent(serviceContext, AssistOverlayActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
            putExtra(AssistOverlayActivity.EXTRA_AUTO_LISTEN, true)
        }

        // Prefer startAssistantActivity (official VoiceInteractionSession API for launching
        // an assistant UI over any foreground app on Android 8+), falling back to startActivity.
        val startedViaAssist = runCatching {
            startAssistantActivity(launchIntent)
            true
        }.getOrElse { err ->
            Log.w(TAG, "startAssistantActivity failed, trying startActivity: ${err.message}")
            false
        }

        if (!startedViaAssist) {
            runCatching { serviceContext.startActivity(launchIntent) }
                .onFailure { err ->
                    Log.e(TAG, "Failed to launch AssistOverlayActivity", err)
                }
        }

        // CRITICAL for Android 8 (API 26): NEVER call finish() synchronously inside onShow().
        // VoiceInteractionSession.doShow() accesses internal session state right after onShow()
        // returns; tearing down synchronously causes an immediate crash. Post finish() instead.
        mainHandler.postDelayed(
            {
                runCatching { hide() }
                runCatching { finish() }
            },
            350L
        )
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
