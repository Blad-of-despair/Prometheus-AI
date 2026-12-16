package com.example.service

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import com.example.engine.LiveSessionState
import com.example.engine.VoicePhase
import kotlin.math.sin

/**
 * Ultra-lightweight native Android View rendering a real-time multi-bar audio waveform
 * inside the WindowManager floating Mini-HUD (zero Compose overhead on 4GB RAM Android 8).
 */
class FloatingWaveformView(context: Context) : View(context) {

    private var bars: List<Float> = List(LiveSessionState.WAVEFORM_BAR_COUNT) { 0.08f }
    private var phase: VoicePhase = VoicePhase.IDLE
    private var wakeStandbySleeping: Boolean = false
    private var tick = 0f

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.parseColor("#33446B")
    }
    private val rect = RectF()
    private var lastGradientWidth = 0f
    private var lastGradientPhase: VoicePhase? = null

    fun updateWaveform(
        waveformBars: List<Float>,
        voicePhase: VoicePhase,
        isStandbySleeping: Boolean
    ) {
        this.bars = waveformBars
        this.phase = voicePhase
        this.wakeStandbySleeping = isStandbySleeping
        tick += 0.35f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val centerY = h / 2f
        canvas.drawLine(0f, centerY, w, centerY, baselinePaint)

        ensureShader(w)

        val count = bars.size.coerceAtLeast(1)
        val slotW = w / count
        val barW = (slotW * 0.56f).coerceAtLeast(3f)
        val radius = barW / 2f
        val maxHalfHeight = (h * 0.45f).coerceAtLeast(4f)

        for (i in 0 until count) {
            val raw = bars[i].coerceIn(0.08f, 1f)
            val amplitude = when {
                wakeStandbySleeping && phase == VoicePhase.LISTENING -> {
                    // Subtle ambient breathing wave while waiting for "Hello Prometheus"
                    val wave = 0.14f + 0.12f * ((sin(tick + i * 0.45f) + 1f) * 0.5f)
                    maxOf(raw * 0.45f, wave)
                }
                phase == VoicePhase.LISTENING -> raw
                phase == VoicePhase.SPEAKING -> {
                    0.22f + 0.52f * ((sin(tick * 1.4f + i * 0.55f) + 1f) * 0.5f)
                }
                phase == VoicePhase.ANALYZING -> {
                    0.18f + 0.30f * ((sin(tick + i * 0.4f) + 1f) * 0.5f)
                }
                else -> 0.10f
            }

            val halfBarH = (maxHalfHeight * amplitude).coerceAtLeast(3f)
            val cx = i * slotW + slotW / 2f
            rect.set(cx - barW / 2f, centerY - halfBarH, cx + barW / 2f, centerY + halfBarH)
            canvas.drawRoundRect(rect, radius, radius, barPaint)
        }
    }

    private fun ensureShader(widthPx: Float) {
        if (lastGradientWidth == widthPx && lastGradientPhase == phase) return
        lastGradientWidth = widthPx
        lastGradientPhase = phase

        val colors = when (phase) {
            VoicePhase.LISTENING -> intArrayOf(
                Color.parseColor("#2EE6D6"),
                Color.parseColor("#7B8CFF"),
                Color.parseColor("#2EE6D6")
            )
            VoicePhase.SPEAKING -> intArrayOf(
                Color.parseColor("#FF8A3D"),
                Color.parseColor("#FFB46E"),
                Color.parseColor("#7B8CFF")
            )
            VoicePhase.ANALYZING -> intArrayOf(
                Color.parseColor("#7B8CFF"),
                Color.parseColor("#2EE6D6"),
                Color.parseColor("#7B8CFF")
            )
            VoicePhase.ERROR -> intArrayOf(
                Color.parseColor("#FF6B6B"),
                Color.parseColor("#FF8A3D")
            )
            VoicePhase.IDLE -> intArrayOf(
                Color.parseColor("#4B5B87"),
                Color.parseColor("#6B7CA8")
            )
        }

        barPaint.shader = LinearGradient(
            0f,
            0f,
            widthPx,
            0f,
            colors,
            null,
            Shader.TileMode.CLAMP
        )
    }
}
