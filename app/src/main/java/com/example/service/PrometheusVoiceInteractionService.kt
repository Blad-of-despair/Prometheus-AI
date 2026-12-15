package com.example.service

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.example.ui.AssistOverlayActivity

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

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val launchIntent = Intent(serviceContext, AssistOverlayActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(AssistOverlayActivity.EXTRA_AUTO_LISTEN, true)
        }
        runCatching { serviceContext.startActivity(launchIntent) }
        finish()
    }
}
