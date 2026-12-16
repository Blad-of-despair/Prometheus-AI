package com.example.ui

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.CaptureQuality
import com.example.ui.theme.CyanAura
import com.example.ui.theme.ElectricIndigo
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.MidnightSurfaceElevated
import com.example.ui.theme.MidnightSurfaceHigh
import com.example.ui.theme.MidnightVoid
import com.example.ui.theme.PrometheusEmber
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlin.math.roundToInt

@Composable
fun DeviceSetupScreen(
    viewModel: AssistantViewModel,
    onPreviewHomeAssist: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val currentUser = Firebase.auth.currentUser
    var showLogoutConfirm by remember { mutableStateOf(false) }

    // Increment on ON_RESUME so permission statuses refresh automatically after returning from Settings
    var refreshTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshTick++ }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshTick++ }

    val contactsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshTick++ }

    val callPhoneLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshTick++ }

    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshTick++ }

    val hasOverlay = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Settings.canDrawOverlays(context) else true
    }
    val hasMic = remember(refreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    val hasContacts = remember(refreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    }
    val hasCallPhone = remember(refreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
    }
    val hasLocation = remember(refreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val hasNotif = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
    val deviceDiagnostics = remember(refreshTick) { readDeviceDiagnostics(context) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MidnightVoid),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = stringResource(R.string.device_setup_title),
                style = MaterialTheme.typography.headlineSmall,
                color = InkPrimary
            )
            Text(
                text = "Configure Home-button Assist, Floating Window, and 32-bit RAM tuning.",
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary
            )
        }

        // Real Hardware Telemetry Card
        item {
            Surface(
                color = MidnightSurfaceElevated,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, ElectricIndigo.copy(alpha = 0.4f), RoundedCornerShape(20.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Memory, contentDescription = null, tint = CyanAura)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Device Compatibility Profile",
                            style = MaterialTheme.typography.titleMedium,
                            color = InkPrimary
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = deviceDiagnostics,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = CyanAura
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Zero 64-bit native dependencies • Pure Kotlin + Framework MediaProjection & WindowManager.",
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary
                    )
                }
            }
        }

        // 1. Default Digital Assistant (Home Button Long-Press)
        item {
            SetupActionCard(
                icon = Icons.Filled.TouchApp,
                title = "Home-Button Assist Pop-Up",
                description = "Set Prometheus AI as your Device Assistance App so holding Home pops up over any screen.",
                isReady = false,
                statusLabel = "System Setting",
                primaryButtonLabel = "Open Assist Settings",
                primaryTestTag = "setup_assist_settings_button",
                onPrimaryClick = {
                    val intent = Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        context.startActivity(
                            Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                },
                secondaryButtonLabel = "Preview Pop-Up Now",
                onSecondaryClick = onPreviewHomeAssist
            )
        }

        // 2. Floating Window Overlay
        item {
            SetupActionCard(
                icon = Icons.Filled.Layers,
                title = "Floating Window (Appear on Top)",
                description = "Allows the draggable Prometheus orb and Mini-HUD to float over Chrome, YouTube, and other apps.",
                isReady = hasOverlay,
                statusLabel = if (hasOverlay) "Granted" else "Needed",
                primaryButtonLabel = if (hasOverlay) "Overlay Ready" else "Grant Overlay Permission",
                primaryTestTag = "setup_overlay_permission_button",
                onPrimaryClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    }
                }
            )
        }

        // 3. Microphone
        item {
            SetupActionCard(
                icon = Icons.Filled.Mic,
                title = "Hands-Free Microphone",
                description = "Required for continuous hands-free voice questions during Live Screen Mode.",
                isReady = hasMic,
                statusLabel = if (hasMic) "Granted" else "Needed",
                primaryButtonLabel = if (hasMic) "Microphone Ready" else "Allow Microphone",
                primaryTestTag = "setup_mic_permission_button",
                onPrimaryClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
            )
        }

        // 3b. Contacts for Voice Calling by Name
        item {
            SetupActionCard(
                icon = Icons.Filled.Contacts,
                title = "Contacts (Call by Name)",
                description = "Allows saying \"call Mom\" or \"call Abhishek\" to find saved contacts offline.",
                isReady = hasContacts,
                statusLabel = if (hasContacts) "Granted" else "Optional",
                primaryButtonLabel = if (hasContacts) "Contacts Ready" else "Allow Contacts",
                primaryTestTag = "setup_contacts_permission_button",
                onPrimaryClick = { contactsLauncher.launch(Manifest.permission.READ_CONTACTS) }
            )
        }

        // 3c. Direct Phone Calling
        item {
            SetupActionCard(
                icon = Icons.Filled.Phone,
                title = "Direct Phone Calling",
                description = "Places calls immediately when you say \"call 9235073789\". Without it, opens the dialer pre-filled.",
                isReady = hasCallPhone,
                statusLabel = if (hasCallPhone) "Granted" else "Optional",
                primaryButtonLabel = if (hasCallPhone) "Calling Ready" else "Allow Phone Calls",
                primaryTestTag = "setup_call_phone_permission_button",
                onPrimaryClick = { callPhoneLauncher.launch(Manifest.permission.CALL_PHONE) }
            )
        }

        // 3d. Location Access
        item {
            SetupActionCard(
                icon = Icons.Filled.LocationOn,
                title = "Location Status & Coordinates",
                description = "Lets you ask \"where am I\" or check GPS status offline. Opening Location settings works without permission.",
                isReady = hasLocation,
                statusLabel = if (hasLocation) "Granted" else "Optional",
                primaryButtonLabel = if (hasLocation) "Location Ready" else "Allow Location",
                primaryTestTag = "setup_location_permission_button",
                onPrimaryClick = { locationLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }
            )
        }

        // 4. Notifications (Android 13+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            item {
                SetupActionCard(
                    icon = Icons.Filled.Notifications,
                    title = "Live Service Notification",
                    description = "Shows quick Stop Casting and Floating HUD controls in the notification shade.",
                    isReady = hasNotif,
                    statusLabel = if (hasNotif) "Granted" else "Needed",
                    primaryButtonLabel = if (hasNotif) "Notifications Ready" else "Allow Notifications",
                    primaryTestTag = "setup_notif_permission_button",
                    onPrimaryClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                )
            }
        }

        // Performance & Voice Tuning Section
        item {
            Surface(
                color = MidnightSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MidnightSurfaceHigh, RoundedCornerShape(20.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Helio P20 & Voice Performance",
                        style = MaterialTheme.typography.titleMedium,
                        color = InkPrimary
                    )
                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = "Screen Capture Resolution",
                        style = MaterialTheme.typography.labelLarge,
                        color = InkSecondary
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CaptureQuality.entries.forEach { quality ->
                            val selected = preferences.captureQuality == quality
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.updateCaptureQuality(quality) },
                                label = {
                                    Text(if (quality == CaptureQuality.FAST_480P) "480p Fast" else "720p Crisp")
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = ElectricIndigo.copy(alpha = 0.25f),
                                    selectedLabelColor = ElectricIndigo
                                )
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Text(
                        text = "Auto-Narrate Check Interval: ${preferences.narrateIntervalSeconds}s",
                        style = MaterialTheme.typography.labelLarge,
                        color = InkSecondary
                    )
                    Slider(
                        value = preferences.narrateIntervalSeconds.toFloat(),
                        onValueChange = { viewModel.updateNarrateInterval(it.roundToInt()) },
                        valueRange = 5f..18f,
                        steps = 12,
                        colors = SliderDefaults.colors(
                            thumbColor = CyanAura,
                            activeTrackColor = CyanAura
                        )
                    )

                    Spacer(Modifier.height(8.dp))

                    Text(
                        text = "Voice Speaking Speed: ${"%.2f".format(preferences.ttsSpeechRate)}x",
                        style = MaterialTheme.typography.labelLarge,
                        color = InkSecondary
                    )
                    Slider(
                        value = preferences.ttsSpeechRate,
                        onValueChange = { viewModel.updateSpeechRate(it) },
                        valueRange = 0.8f..1.45f,
                        colors = SliderDefaults.colors(
                            thumbColor = PrometheusEmber,
                            activeTrackColor = PrometheusEmber
                        )
                    )

                    Spacer(Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-Speak Replies in Text Chat",
                                style = MaterialTheme.typography.titleSmall,
                                color = InkPrimary
                            )
                            Text(
                                text = "Read AI answers aloud automatically in normal chat mode",
                                style = MaterialTheme.typography.bodySmall,
                                color = InkSecondary
                            )
                        }
                        Switch(
                            checked = preferences.speakRepliesInChat,
                            onCheckedChange = { viewModel.updateSpeakRepliesInChat(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = MidnightVoid, checkedTrackColor = ElectricIndigo)
                        )
                    }
                }
            }
        }

        // Account & Log Out Card
        item {
            Surface(
                color = MidnightSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, PrometheusEmber.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.AccountCircle,
                            contentDescription = null,
                            tint = ElectricIndigo,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentUser?.displayName?.takeIf { it.isNotBlank() } ?: "Google Account",
                                style = MaterialTheme.typography.titleMedium,
                                color = InkPrimary
                            )
                            Text(
                                text = currentUser?.email ?: "Signed in with Google",
                                style = MaterialTheme.typography.bodySmall,
                                color = InkSecondary
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { showLogoutConfirm = true },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("setup_logout_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = null,
                            tint = PrometheusEmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Log Out", color = PrometheusEmber)
                    }
                }
            }
        }
    }

    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            containerColor = MidnightSurface,
            titleContentColor = InkPrimary,
            textContentColor = InkSecondary,
            title = { Text("Log Out") },
            text = {
                Text("Sign out of your Google account on this device? Your cloud chat history stays saved safely in your account.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutConfirm = false
                        onSignOut()
                    },
                    modifier = Modifier.testTag("setup_confirm_logout_button")
                ) {
                    Text("Log Out", color = PrometheusEmber)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) {
                    Text("Cancel", color = InkSecondary)
                }
            }
        )
    }
}

@Composable
private fun SetupActionCard(
    icon: ImageVector,
    title: String,
    description: String,
    isReady: Boolean,
    statusLabel: String,
    primaryButtonLabel: String,
    primaryTestTag: String,
    onPrimaryClick: () -> Unit,
    secondaryButtonLabel: String? = null,
    onSecondaryClick: (() -> Unit)? = null
) {
    Surface(
        color = MidnightSurface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = if (isReady) EmeraldSuccess.copy(alpha = 0.45f) else MidnightSurfaceHigh,
                shape = RoundedCornerShape(18.dp)
            )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isReady) EmeraldSuccess else PrometheusEmber,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = InkPrimary,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (isReady) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                    contentDescription = statusLabel,
                    tint = if (isReady) EmeraldSuccess else InkSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onPrimaryClick,
                    modifier = Modifier.testTag(primaryTestTag),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isReady) MidnightSurfaceHigh else ElectricIndigo,
                        contentColor = if (isReady) InkPrimary else MidnightVoid
                    )
                ) {
                    Text(primaryButtonLabel, style = MaterialTheme.typography.labelLarge)
                }
                if (secondaryButtonLabel != null && onSecondaryClick != null) {
                    OutlinedButton(
                        onClick = onSecondaryClick,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(secondaryButtonLabel)
                    }
                }
            }
        }
    }
}

private fun readDeviceDiagnostics(context: Context): String {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    am.getMemoryInfo(memInfo)
    val totalMb = memInfo.totalMem / (1024L * 1024L)
    val availMb = memInfo.availMem / (1024L * 1024L)
    val abis = Build.SUPPORTED_ABIS.joinToString(", ").ifBlank { "armeabi-v7a" }
    return buildString {
        appendLine("Device : ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("ABI    : $abis")
        append("Memory : ${availMb} MB free / ${totalMb} MB total")
    }
}
