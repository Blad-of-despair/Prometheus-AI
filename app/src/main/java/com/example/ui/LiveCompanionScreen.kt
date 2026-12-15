package com.example.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.engine.LiveSessionController
import com.example.engine.VoicePhase
import com.example.ui.theme.CoralError
import com.example.ui.theme.CyanAura
import com.example.ui.theme.ElectricIndigo
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.MidnightSurfaceElevated
import com.example.ui.theme.MidnightSurfaceHigh
import com.example.ui.theme.MidnightVoid
import com.example.ui.theme.PrometheusEmber

@Composable
fun LiveCompanionScreen(
    onRequestScreenCast: (launchFloatingImmediately: Boolean) -> Unit,
    onStartFloatingVoiceOnly: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val liveState by LiveSessionController.state.collectAsStateWithLifecycle()

    val canDrawOverlays = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        Settings.canDrawOverlays(context)
    } else {
        true
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MidnightVoid),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.live_studio_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = InkPrimary
                    )
                    Text(
                        text = if (liveState.isCastingScreen) {
                            "Watching screen & listening hands-free"
                        } else {
                            "Cast your screen to dictate & discuss anything live"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (liveState.isCastingScreen) CyanAura else InkSecondary
                    )
                }

                if (liveState.isCastingScreen) {
                    Surface(
                        color = CyanAura.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "LIVE",
                            style = MaterialTheme.typography.labelMedium,
                            color = CyanAura,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        // Reactive Canvas Prometheus Orb
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(216.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(MidnightSurface)
                    .border(1.dp, MidnightSurfaceHigh, RoundedCornerShape(28.dp))
                    .clickable {
                        if (liveState.isCastingScreen) {
                            LiveSessionController.triggerListenNow()
                        } else {
                            onRequestScreenCast(false)
                        }
                    }
                    .testTag("live_reactive_orb"),
                contentAlignment = Alignment.Center
            ) {
                ReactivePrometheusOrb(
                    phase = liveState.voicePhase,
                    isActive = liveState.isCastingScreen || liveState.isFloatingHudVisible
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp)
                ) {
                    val phaseLabel = when (liveState.voicePhase) {
                        VoicePhase.LISTENING -> "LISTENING HANDS-FREE"
                        VoicePhase.ANALYZING -> "READING YOUR SCREEN..."
                        VoicePhase.SPEAKING -> "SPEAKING ALOUD"
                        VoicePhase.ERROR -> "ATTENTION NEEDED"
                        VoicePhase.IDLE -> if (liveState.isCastingScreen) "TAP ORB TO ASK" else "TAP TO START LIVE SCREEN"
                    }
                    Text(
                        text = phaseLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = when (liveState.voicePhase) {
                            VoicePhase.LISTENING -> CyanAura
                            VoicePhase.ANALYZING -> ElectricIndigo
                            VoicePhase.SPEAKING -> PrometheusEmber
                            VoicePhase.ERROR -> CoralError
                            VoicePhase.IDLE -> InkSecondary
                        }
                    )
                }
            }
        }

        // Live Caption & Screen Preview Card
        item {
            Surface(
                color = MidnightSurfaceElevated,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MidnightSurfaceHigh, RoundedCornerShape(20.dp))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (liveState.livePartialTranscript.isNotBlank()) {
                                "Hearing: \"${liveState.livePartialTranscript}\""
                            } else {
                                "Live Narration"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (liveState.livePartialTranscript.isNotBlank()) CyanAura else PrometheusEmber
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = liveState.latestNarration.ifBlank {
                                "Start screen casting to let Prometheus AI see your screen, answer spoken questions, and dictate changes in real time."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkPrimary
                        )
                        if (!liveState.errorMessage.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = liveState.errorMessage!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = CoralError
                            )
                        }
                    }

                    liveState.screenPreviewBitmap?.let { bmp ->
                        Spacer(Modifier.width(12.dp))
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Latest captured screen preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 70.dp, height = 112.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, CyanAura.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        )
                    }
                }
            }
        }

        // Primary Action Controls
        item {
            if (!liveState.isCastingScreen) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { onRequestScreenCast(false) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("live_start_screen_cast_button"),
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PrometheusEmber,
                            contentColor = MidnightVoid
                        )
                    ) {
                        Icon(Icons.Filled.Cast, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Start Live Screen & Hands-Free Voice", style = MaterialTheme.typography.titleSmall)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                if (canDrawOverlays) {
                                    onRequestScreenCast(true)
                                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                    )
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("live_cast_and_float_button"),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Filled.Layers, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (canDrawOverlays) "Cast + Float HUD" else "Enable Overlay")
                        }

                        OutlinedButton(
                            onClick = onStartFloatingVoiceOnly,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("live_float_voice_only_button"),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Float Voice Orb")
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { LiveSessionController.narrateScreenNow() },
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                                .testTag("live_read_screen_now_button"),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ElectricIndigo,
                                contentColor = MidnightVoid
                            )
                        ) {
                            Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Read Screen Now")
                        }

                        FilledTonalButton(
                            onClick = { LiveSessionController.toggleMicMute() },
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                                .testTag("live_mute_mic_button"),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(
                                imageVector = if (liveState.isMicMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                                contentDescription = null,
                                tint = if (liveState.isMicMuted) CoralError else CyanAura,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (liveState.isMicMuted) "Unmute Mic" else "Mic Active")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                if (canDrawOverlays) {
                                    LiveSessionController.setFloatingHudVisible(!liveState.isFloatingHudVisible)
                                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                    )
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("live_toggle_floating_hud_button"),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Filled.Layers, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (liveState.isFloatingHudVisible) "Hide Float Orb" else "Float Over Apps")
                        }

                        Button(
                            onClick = { LiveSessionController.stopSession() },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("live_stop_button"),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CoralError.copy(alpha = 0.22f),
                                contentColor = CoralError
                            )
                        ) {
                            Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Stop Live")
                        }
                    }

                    // Auto-Narrate Screen Changes Toggle Card
                    Surface(
                        color = MidnightSurface,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MidnightSurfaceHigh, RoundedCornerShape(16.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.RecordVoiceOver,
                                contentDescription = null,
                                tint = CyanAura
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Auto-Narrate Screen Changes",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = InkPrimary
                                )
                                Text(
                                    text = "Automatically speaks aloud when something new appears on screen",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkSecondary
                                )
                            }
                            Switch(
                                checked = liveState.isAutoNarrateOn,
                                onCheckedChange = { LiveSessionController.toggleAutoNarrate() },
                                colors = SwitchDefaults.colors(checkedThumbColor = MidnightVoid, checkedTrackColor = CyanAura),
                                modifier = Modifier.testTag("live_auto_narrate_switch")
                            )
                        }
                    }
                }
            }
        }

        // Live Transcript Log
        if (liveState.recentTranscriptLog.isNotEmpty()) {
            item {
                Text(
                    text = "Session Transcript",
                    style = MaterialTheme.typography.titleSmall,
                    color = InkSecondary
                )
            }
            items(liveState.recentTranscriptLog.reversed(), key = { it.id }) { turn ->
                Surface(
                    color = if (turn.isUser) ElectricIndigo.copy(alpha = 0.14f) else MidnightSurface,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = turn.speakerLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (turn.isUser) ElectricIndigo else PrometheusEmber
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = turn.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkPrimary
                        )
                    }
                }
            }
        } else {
            item {
                Text(
                    text = "Tip: Tap 'Cast + Float HUD', then press Home and open YouTube, Settings, or Chrome — Prometheus floats as a tiny glowing orb and narrates or answers your voice questions live.",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun ReactivePrometheusOrb(
    phase: VoicePhase,
    isActive: Boolean
) {
    val transition = rememberInfiniteTransition(label = "orb_pulse")
    val pulse by transition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    VoicePhase.SPEAKING -> 650
                    VoicePhase.ANALYZING -> 900
                    VoicePhase.LISTENING -> 1400
                    else -> 2200
                },
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    val coreColor = when (phase) {
        VoicePhase.LISTENING -> CyanAura
        VoicePhase.ANALYZING -> ElectricIndigo
        VoicePhase.SPEAKING -> PrometheusEmber
        VoicePhase.ERROR -> CoralError
        VoicePhase.IDLE -> if (isActive) ElectricIndigo else ElectricIndigo.copy(alpha = 0.55f)
    }

    Box(
        modifier = Modifier.size(144.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = (size.minDimension / 2f) * pulse
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        coreColor.copy(alpha = 0.50f),
                        PrometheusEmber.copy(alpha = 0.18f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = maxRadius
                ),
                radius = maxRadius,
                center = center
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.9f),
                        coreColor,
                        ElectricIndigo.copy(alpha = 0.85f)
                    ),
                    center = Offset(center.x - 8f, center.y - 8f),
                    radius = size.minDimension * 0.28f
                ),
                radius = size.minDimension * 0.25f * (0.94f + (pulse - 1f) * 0.3f),
                center = center
            )
        }
        Icon(
            imageVector = Icons.Filled.AutoAwesome,
            contentDescription = null,
            tint = MidnightVoid,
            modifier = Modifier.size(28.dp)
        )
    }
}
