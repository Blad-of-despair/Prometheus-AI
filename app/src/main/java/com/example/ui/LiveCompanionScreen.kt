package com.example.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.OpenInNew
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.engine.LiveSessionController
import com.example.engine.VoicePhase
import com.example.ui.theme.CoralError
import com.example.ui.theme.CyanAura
import com.example.ui.theme.ElectricIndigo
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.MidnightSurfaceElevated
import com.example.ui.theme.MidnightSurfaceHigh
import com.example.ui.theme.MidnightVoid
import com.example.ui.theme.PrometheusEmber
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun LiveCompanionScreen(
    viewModel: AssistantViewModel,
    onRequestScreenCast: (launchFloatingImmediately: Boolean) -> Unit,
    onStartFloatingVoiceOnly: () -> Unit,
    onStartWakeWordStandby: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val liveState by LiveSessionController.state.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()

    val canDrawOverlays = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        Settings.canDrawOverlays(context)
    } else {
        true
    }

    val wakePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val hasMic = results[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            onStartWakeWordStandby()
        }
    }

    fun launchWakeStandbyWithPermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isNotEmpty()) {
            wakePermLauncher.launch(needed.toTypedArray())
        } else {
            onStartWakeWordStandby()
        }
    }

    val isSleepingStandby = liveState.isWakeWordStandby && !liveState.isAwakeFromWakeWord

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
                        text = when {
                            liveState.isCastingScreen -> "Watching screen & listening hands-free"
                            isSleepingStandby -> "Wake standby active • Say \"${preferences.wakePhrase}\""
                            liveState.isFloatingHudVisible -> "Floating voice orb & hands-free actions active"
                            else -> "Cast your screen or say \"${preferences.wakePhrase}\" from anywhere"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (liveState.isAnyLiveModeActive) CyanAura else InkSecondary
                    )
                }

                if (liveState.isAnyLiveModeActive) {
                    Surface(
                        color = if (isSleepingStandby) ElectricIndigo.copy(alpha = 0.22f) else CyanAura.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = when {
                                liveState.isCastingScreen -> "LIVE"
                                isSleepingStandby -> "STANDBY"
                                else -> "AWAKE"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isSleepingStandby) ElectricIndigo else CyanAura,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        // Reactive Canvas Prometheus Orb + Real-Time Animated Audio Waveform Visualizer
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(MidnightSurface)
                    .border(
                        width = 1.dp,
                        color = when {
                            liveState.voicePhase == VoicePhase.LISTENING && !isSleepingStandby -> CyanAura.copy(alpha = 0.55f)
                            liveState.voicePhase == VoicePhase.SPEAKING -> PrometheusEmber.copy(alpha = 0.55f)
                            isSleepingStandby -> ElectricIndigo.copy(alpha = 0.5f)
                            else -> MidnightSurfaceHigh
                        },
                        shape = RoundedCornerShape(28.dp)
                    )
                    .clickable {
                        if (liveState.isAnyLiveModeActive) {
                            LiveSessionController.triggerListenNow()
                        } else {
                            onRequestScreenCast(false)
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("live_reactive_orb"),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ReactivePrometheusOrb(
                    phase = liveState.voicePhase,
                    isActive = liveState.isAnyLiveModeActive,
                    micLevel = liveState.micRmsLevel
                )

                Spacer(Modifier.height(8.dp))

                // Real-time animated audio waveform visualizer
                LiveAudioWaveformVisualizer(
                    bars = liveState.waveformBars,
                    phase = liveState.voicePhase,
                    isMicMuted = liveState.isMicMuted,
                    isStandbySleeping = isSleepingStandby,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("live_audio_waveform")
                )

                Spacer(Modifier.height(10.dp))

                val phaseLabel = when {
                    isSleepingStandby && liveState.voicePhase == VoicePhase.LISTENING ->
                        "WAKE STANDBY • SAY \"${preferences.wakePhrase.uppercase()}\""
                    liveState.voicePhase == VoicePhase.LISTENING ->
                        "LISTENING • MIC LEVEL ${(liveState.micRmsLevel * 100).toInt()}%"
                    liveState.voicePhase == VoicePhase.ANALYZING -> "THINKING & ANALYZING..."
                    liveState.voicePhase == VoicePhase.SPEAKING -> "SPEAKING ALOUD"
                    liveState.voicePhase == VoicePhase.ERROR -> "ATTENTION NEEDED"
                    liveState.isAnyLiveModeActive -> "TAP ORB TO SPEAK"
                    else -> "TAP TO START LIVE SCREEN"
                }
                Text(
                    text = phaseLabel,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    color = when {
                        isSleepingStandby -> ElectricIndigo
                        liveState.voicePhase == VoicePhase.LISTENING -> CyanAura
                        liveState.voicePhase == VoicePhase.ANALYZING -> ElectricIndigo
                        liveState.voicePhase == VoicePhase.SPEAKING -> PrometheusEmber
                        liveState.voicePhase == VoicePhase.ERROR -> CoralError
                        else -> InkSecondary
                    }
                )
            }
        }

        // Custom Wake-Word Standby Card ("Hello Prometheus!")
        item {
            Surface(
                color = MidnightSurfaceElevated,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = 1.dp,
                        color = if (liveState.isWakeWordStandby) EmeraldSuccess.copy(alpha = 0.55f) else ElectricIndigo.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(20.dp)
                    )
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Hearing,
                            contentDescription = null,
                            tint = if (liveState.isWakeWordStandby) EmeraldSuccess else CyanAura,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Wake Word: \"${preferences.wakePhrase}\"",
                                style = MaterialTheme.typography.titleSmall,
                                color = InkPrimary
                            )
                            Text(
                                text = "Opens floating orb & greets: \"${preferences.wakeGreeting}\"",
                                style = MaterialTheme.typography.bodySmall,
                                color = InkSecondary
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (liveState.isWakeWordStandby) {
                                    LiveSessionController.stopSession()
                                } else {
                                    launchWakeStandbyWithPermissions()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("live_wake_word_toggle_button"),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (liveState.isWakeWordStandby) CoralError.copy(alpha = 0.22f) else CyanAura,
                                contentColor = if (liveState.isWakeWordStandby) CoralError else MidnightVoid
                            )
                        ) {
                            Icon(
                                imageVector = if (liveState.isWakeWordStandby) Icons.Filled.Stop else Icons.Filled.Hearing,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (liveState.isWakeWordStandby) "Stop Wake Listener" else "Start \"Hello Prometheus\"",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        if (liveState.isWakeWordStandby && liveState.isAwakeFromWakeWord) {
                            OutlinedButton(
                                onClick = { LiveSessionController.returnToWakeStandby() },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("live_return_standby_button"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("Standby")
                            }
                        }
                    }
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
                                "Live Narration & Voice Actions"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (liveState.livePartialTranscript.isNotBlank()) CyanAura else PrometheusEmber
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = liveState.latestNarration.ifBlank {
                                "Start Live Screen or Wake Standby. You can also say \"Open YouTube\", \"Call Mom\", or \"Call 9235073789\"."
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
            if (!liveState.isAnyLiveModeActive) {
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
                        if (liveState.isCastingScreen) {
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
                        } else {
                            Button(
                                onClick = { LiveSessionController.triggerListenNow() },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .testTag("live_speak_now_button"),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ElectricIndigo,
                                    contentColor = MidnightVoid
                                )
                            ) {
                                Icon(Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Speak Command")
                            }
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

                    if (liveState.isCastingScreen) {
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
        }

        // Quick Voice Action Hints (App Opening & Calling)
        item {
            Surface(
                color = MidnightSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MidnightSurfaceHigh, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Hands-Free Android Actions",
                        style = MaterialTheme.typography.titleSmall,
                        color = InkPrimary
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Call, contentDescription = null, tint = CyanAura, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Say \"Call Mom\", \"Call Abhishek\", or \"Call 9235073789\"",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.OpenInNew, contentDescription = null, tint = PrometheusEmber, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Say \"Open YouTube\", \"Open WhatsApp\", or \"Open Settings\"",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary
                        )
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
                    text = "Tip: Start \"Hello Prometheus\" Standby and press Home. Say \"Hello Prometheus\" from any app to pop open the floating orb and give voice commands.",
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

/**
 * Animated real-time audio waveform visualizer powered by SpeechRecognizer RMS input.
 */
@Composable
fun LiveAudioWaveformVisualizer(
    bars: List<Float>,
    phase: VoicePhase,
    isMicMuted: Boolean,
    isStandbySleeping: Boolean,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "waveform_motion")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "waveform_phase"
    )

    val gradientColors = when {
        isMicMuted -> listOf(MidnightSurfaceHigh, MidnightSurfaceHigh)
        isStandbySleeping -> listOf(ElectricIndigo, CyanAura.copy(alpha = 0.7f), ElectricIndigo)
        phase == VoicePhase.LISTENING -> listOf(CyanAura, ElectricIndigo, CyanAura)
        phase == VoicePhase.SPEAKING -> listOf(PrometheusEmber, ElectricIndigo, PrometheusEmber)
        phase == VoicePhase.ANALYZING -> listOf(ElectricIndigo, CyanAura, ElectricIndigo)
        phase == VoicePhase.ERROR -> listOf(CoralError, PrometheusEmber)
        else -> listOf(MidnightSurfaceHigh, ElectricIndigo.copy(alpha = 0.5f), MidnightSurfaceHigh)
    }

    Canvas(
        modifier = modifier.semantics {
            contentDescription = when {
                isMicMuted -> "Microphone muted waveform"
                phase == VoicePhase.LISTENING -> "Active microphone audio waveform"
                phase == VoicePhase.SPEAKING -> "Prometheus speaking waveform"
                else -> "Audio waveform idle"
            }
        }
    ) {
        val count = bars.size.coerceAtLeast(1)
        val centerY = size.height / 2f
        val slotWidth = size.width / count
        val barWidth = (slotWidth * 0.52f).coerceAtLeast(3.dp.toPx())
        val cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
        val maxHalfHeight = (size.height * 0.44f).coerceAtLeast(4f)

        // Subtle horizon baseline
        drawLine(
            color = MidnightSurfaceHigh.copy(alpha = 0.85f),
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = 1.5.dp.toPx()
        )

        val brush = Brush.horizontalGradient(colors = gradientColors)

        for (i in 0 until count) {
            val rawSample = bars[i].coerceIn(0.08f, 1f)
            // Center weighting creates a pleasing symmetrical equalizer envelope
            val normalizedPos = (i.toFloat() / (count - 1).coerceAtLeast(1)) * 2f - 1f
            val envelope = (1f - 0.35f * normalizedPos * normalizedPos).coerceIn(0.45f, 1f)

            val amplitude = when {
                isMicMuted -> 0.08f
                isStandbySleeping && phase == VoicePhase.LISTENING -> {
                    val ambient = 0.14f + 0.16f * ((sin(wavePhase + i * 0.42f) + 1f) * 0.5f)
                    maxOf(rawSample * 0.55f, ambient) * envelope
                }
                phase == VoicePhase.LISTENING -> {
                    val microMotion = 0.06f * ((sin(wavePhase * 1.5f + i * 0.55f) + 1f) * 0.5f)
                    ((rawSample + microMotion) * envelope).coerceIn(0.10f, 1f)
                }
                phase == VoicePhase.SPEAKING -> {
                    val speakWave = 0.24f + 0.56f * ((sin(wavePhase * 2f + i * 0.52f) + 1f) * 0.5f)
                    (speakWave * envelope).coerceIn(0.12f, 1f)
                }
                phase == VoicePhase.ANALYZING -> {
                    val scan = 0.18f + 0.34f * ((sin(wavePhase * 1.4f + i * 0.38f) + 1f) * 0.5f)
                    (scan * envelope).coerceIn(0.10f, 1f)
                }
                else -> 0.10f * envelope
            }

            val barHeight = (maxHalfHeight * 2f * amplitude).coerceAtLeast(4.dp.toPx())
            val x = i * slotWidth + (slotWidth - barWidth) / 2f
            val y = centerY - barHeight / 2f

            drawRoundRect(
                brush = brush,
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = cornerRadius
            )
        }
    }
}

@Composable
private fun ReactivePrometheusOrb(
    phase: VoicePhase,
    isActive: Boolean,
    micLevel: Float
) {
    val transition = rememberInfiniteTransition(label = "orb_pulse")
    val basePulse by transition.animateFloat(
        initialValue = 0.90f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    VoicePhase.SPEAKING -> 650
                    VoicePhase.ANALYZING -> 900
                    VoicePhase.LISTENING -> 1250
                    else -> 2200
                },
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    val animatedMicBoost by animateFloatAsState(
        targetValue = if (phase == VoicePhase.LISTENING) micLevel * 0.24f else 0f,
        animationSpec = tween(durationMillis = 90),
        label = "mic_boost"
    )
    val pulse = (basePulse + animatedMicBoost).coerceIn(0.88f, 1.32f)

    val coreColor = when (phase) {
        VoicePhase.LISTENING -> CyanAura
        VoicePhase.ANALYZING -> ElectricIndigo
        VoicePhase.SPEAKING -> PrometheusEmber
        VoicePhase.ERROR -> CoralError
        VoicePhase.IDLE -> if (isActive) ElectricIndigo else ElectricIndigo.copy(alpha = 0.55f)
    }

    Box(
        modifier = Modifier.size(128.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = (size.minDimension / 2f) * (pulse * 0.88f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        coreColor.copy(alpha = 0.54f),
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
            modifier = Modifier.size(26.dp)
        )
    }
}
