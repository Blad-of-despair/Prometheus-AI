package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.ai.CustomLlmClient
import com.example.ai.GeminiAiRepository
import com.example.data.model.ConversationMode
import com.example.data.model.MessageRole
import com.example.data.repository.CustomProviderStore
import com.example.data.repository.FirestoreChatRepository
import com.example.data.repository.PreferencesRepository
import com.example.engine.DeviceActionEngine
import com.example.engine.DeviceActionResult
import com.example.engine.HandsFreeVoiceEngine
import com.example.engine.LiveSessionController
import com.example.firebase.configureAppCheck
import com.example.service.FloatingLiveService
import com.example.ui.theme.CyanAura
import com.example.ui.theme.ElectricIndigo
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.MidnightSurfaceElevated
import com.example.ui.theme.MidnightVoid
import com.example.ui.theme.PrometheusEmber
import com.example.ui.theme.PrometheusTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Translucent bottom-sheet pop-up triggered when the user long-presses the Home button
 * (via ACTION_ASSIST or VoiceInteractionSession) over any app on Android 8+.
 */
class AssistOverlayActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        // Guard edge-to-edge on translucent overlay windows for Android 8 OEM compatibility
        runCatching { enableEdgeToEdge() }

        val autoListen = intent?.getBooleanExtra(EXTRA_AUTO_LISTEN, false) ?: false

        setContent {
            PrometheusTheme {
                AssistOverlayContent(
                    autoListen = autoListen,
                    onDismiss = { finish() },
                    onOpenFullApp = { openLiveTab ->
                        startActivity(
                            Intent(this, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                putExtra(MainActivity.EXTRA_OPEN_LIVE_TAB, openLiveTab)
                            }
                        )
                        finish()
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    companion object {
        const val EXTRA_AUTO_LISTEN = "extra_auto_listen"
    }
}

@Composable
private fun AssistOverlayContent(
    autoListen: Boolean,
    onDismiss: () -> Unit,
    onOpenFullApp: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val geminiRepo = remember { GeminiAiRepository() }
    val customLlmClient = remember { CustomLlmClient() }
    val chatRepo = remember { FirestoreChatRepository(context.applicationContext) }
    val preferencesRepo = remember { PreferencesRepository(context.applicationContext) }
    val customProviderStore = remember { CustomProviderStore(context.applicationContext) }

    var inputText by remember { mutableStateOf("") }
    var responseText by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var isListening by remember { mutableStateOf(false) }
    var isSpeaking by remember { mutableStateOf(false) }

    var pendingActionCommand by remember { mutableStateOf<String?>(null) }
    val executeLocalCommandHolder = remember { mutableStateOf<(String) -> Boolean>({ false }) }

    val voiceEngine = remember {
        HandsFreeVoiceEngine(
            context = context.applicationContext,
            onPartialText = { partial -> if (partial.isNotBlank()) inputText = partial },
            onFinalSpokenPrompt = { spoken ->
                inputText = spoken
                if (spoken.isNotBlank() && executeLocalCommandHolder.value(spoken)) {
                    inputText = ""
                }
            },
            onListeningChanged = { isListening = it },
            onSpeakingChanged = { isSpeaking = it },
            onVoiceError = { errorText = it }
        )
    }

    DisposableEffect(Unit) {
        onDispose { voiceEngine.release() }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceEngine.listenOnceNow()
        } else {
            errorText = "Microphone permission denied. Type your question below."
        }
    }

    val actionPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingActionCommand
        pendingActionCommand = null
        if (granted && !pending.isNullOrBlank()) {
            executeLocalCommandHolder.value(pending)
        } else if (!granted) {
            errorText = "Permission denied. You can enable it anytime in Device Setup."
        }
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            LiveSessionController.storeProjectionGrant(result.resultCode, data)
            FloatingLiveService.startWithProjection(context, showFloatingHud = true)
            onDismiss()
        } else {
            errorText = "Screen share permission was cancelled."
        }
    }

    LaunchedEffect(autoListen) {
        if (autoListen && ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            // Brief settle delay prevents Android 8 SpeechRecognizer race on translucent launch
            delay(300L)
            runCatching { voiceEngine.listenOnceNow() }
        }
    }

    fun tryExecuteLocalAction(prompt: String): Boolean {
        val clean = prompt.trim()
        if (clean.isEmpty()) return false
        return when (val action = DeviceActionEngine.tryExecuteCommand(context, clean)) {
            is DeviceActionResult.Executed -> {
                errorText = null
                responseText = action.displayMessage
                voiceEngine.speak(action.spokenConfirmation)
                true
            }
            is DeviceActionResult.NeedsPermission -> {
                pendingActionCommand = clean
                errorText = action.displayMessage
                responseText = action.displayMessage
                voiceEngine.speak(action.spokenPrompt)
                actionPermissionLauncher.launch(action.permission)
                true
            }
            is DeviceActionResult.Failed -> {
                errorText = action.displayMessage
                responseText = action.displayMessage
                voiceEngine.speak(action.spokenMessage)
                true
            }
            DeviceActionResult.NotACommand -> false
        }
    }
    executeLocalCommandHolder.value = ::tryExecuteLocalAction

    fun submitPrompt(prompt: String) {
        val clean = prompt.trim()
        if (clean.isEmpty() || isLoading) return
        if (tryExecuteLocalAction(clean)) return
        errorText = null
        responseText = ""
        isLoading = true
        scope.launch {
            try {
                val reply = withContext(Dispatchers.IO) {
                    val prefs = runCatching { preferencesRepo.preferencesFlow.first() }.getOrNull()
                    val customProvider = prefs?.activeCustomProviderId?.let { id ->
                        runCatching { customProviderStore.providersFlow.first() }
                            .getOrNull()
                            ?.firstOrNull { it.id == id }
                    }
                    if (customProvider != null) {
                        customLlmClient.streamChatReply(
                            provider = customProvider,
                            history = emptyList(),
                            userPrompt = clean,
                            attachedImage = null
                        ) { streamed ->
                            responseText = streamed
                        }
                    } else {
                        geminiRepo.streamChatReply(
                            history = emptyList(),
                            userPrompt = clean,
                            attachedImage = null,
                            selectedModel = prefs?.selectedModel ?: com.example.data.model.AiModelOption.HYDROGEN_4
                        ) { streamed ->
                            responseText = streamed
                        }
                    }
                }
                if (reply.isNotBlank()) {
                    responseText = reply
                    voiceEngine.speak(reply)
                    // Sync assist turn to Firestore if user is signed in
                    if (Firebase.auth.currentUser != null) {
                        withContext(Dispatchers.IO) {
                            val convId = chatRepo.createConversation(
                                title = clean.take(64),
                                initialPreview = reply.take(240),
                                mode = ConversationMode.ASSIST_POPUP
                            ).getOrNull()
                            if (convId != null) {
                                chatRepo.appendMessage(convId, MessageRole.USER, clean)
                                chatRepo.appendMessage(convId, MessageRole.MODEL, reply)
                            }
                        }
                    }
                } else {
                    errorText = "Prometheus returned an empty response."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.localizedMessage ?: "Failed to contact Prometheus AI."
            } finally {
                isLoading = false
            }
        }
    }

    // Translucent scrim over the active app
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onDismiss
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = {}
                )
                .border(
                    width = 1.5.dp,
                    brush = Brush.horizontalGradient(
                        listOf(ElectricIndigo, PrometheusEmber, CyanAura)
                    ),
                    shape = RoundedCornerShape(28.dp)
                ),
            shape = RoundedCornerShape(28.dp),
            color = MidnightSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(listOf(ElectricIndigo, PrometheusEmber))
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = "Prometheus AI",
                            tint = MidnightVoid,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Prometheus Assist",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (isListening) "Listening..." else "Pop-up over your current screen",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isListening) CyanAura else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = { onOpenFullApp(false) },
                        modifier = Modifier.testTag("assist_expand_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.OpenInFull,
                            contentDescription = "Open full Prometheus AI app",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("assist_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close overlay",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Quick Screen Cast & Float CTA
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            projectionLauncher.launch(mpm.createScreenCaptureIntent())
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("assist_cast_screen_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PrometheusEmber,
                            contentColor = MidnightVoid
                        ),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Cast,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Live Screen & Float", style = MaterialTheme.typography.labelLarge)
                    }
                    OutlinedButton(
                        onClick = {
                            if (ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                            ) {
                                voiceEngine.listenOnceNow()
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        modifier = Modifier.testTag("assist_voice_button"),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Mic,
                            contentDescription = "Speak question",
                            tint = if (isListening) CyanAura else ElectricIndigo,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (isListening) "Listening" else "Speak")
                    }
                }

                // Error or Response Display
                if (!errorText.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (isLoading && responseText.isBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = ElectricIndigo
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Thinking...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (responseText.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MidnightSurfaceElevated)
                            .padding(12.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Column {
                            Text(
                                text = responseText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                IconButton(
                                    onClick = {
                                        if (isSpeaking) voiceEngine.interruptSpeech()
                                        else voiceEngine.speak(responseText)
                                    },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.VolumeUp,
                                        contentDescription = "Speak answer aloud",
                                        tint = if (isSpeaking) PrometheusEmber else CyanAura,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Quick Text Composer
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = { Text("Ask Prometheus anything...") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("assist_prompt_input"),
                        shape = RoundedCornerShape(22.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricIndigo,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                            focusedContainerColor = MidnightSurfaceElevated,
                            unfocusedContainerColor = MidnightSurfaceElevated
                        )
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        onClick = { submitPrompt(inputText) },
                        enabled = inputText.isNotBlank() && !isLoading,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(
                                if (inputText.isNotBlank() && !isLoading) ElectricIndigo
                                else MidnightSurfaceElevated
                            )
                            .testTag("assist_send_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send question",
                            tint = if (inputText.isNotBlank() && !isLoading) MidnightVoid
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
