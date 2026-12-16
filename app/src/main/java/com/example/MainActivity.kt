package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ai.CustomLlmClient
import com.example.ai.GeminiAiRepository
import com.example.data.repository.CustomProviderStore
import com.example.data.repository.FirestoreChatRepository
import com.example.data.repository.PreferencesRepository
import com.example.data.repository.signOutUser
import com.example.engine.LiveSessionController
import com.example.firebase.configureAppCheck
import com.example.service.FloatingLiveService
import com.example.ui.AssistOverlayActivity
import com.example.ui.AssistantViewModel
import com.example.ui.AuthScreen
import com.example.ui.ChatWorkspaceScreen
import com.example.ui.DeviceSetupScreen
import com.example.ui.LiveCompanionScreen
import com.example.ui.theme.ElectricIndigo
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.MidnightSurfaceHigh
import com.example.ui.theme.MidnightVoid
import com.example.ui.theme.PrometheusTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

private enum class MainDestination(val label: String, val tag: String) {
    CHAT("Chat", "nav_chat"),
    LIVE("Live Screen", "nav_live"),
    SETUP("Android 8 Setup", "nav_setup")
}

class MainActivity : ComponentActivity() {

    private var openLiveOnStart by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1 (MANDATORY): Configure Firebase App Check with launch intent before any UI or ViewModels.
        configureAppCheck(this, intent)
        enableEdgeToEdge()

        openLiveOnStart = intent?.getBooleanExtra(EXTRA_OPEN_LIVE_TAB, false) ?: false

        setContent {
            PrometheusTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MidnightVoid
                ) {
                    PrometheusAppRoot(
                        initialOpenLive = openLiveOnStart,
                        onConsumedOpenLive = { openLiveOnStart = false }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        configureAppCheck(this, intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_LIVE_TAB, false)) {
            openLiveOnStart = true
        }
    }

    companion object {
        const val EXTRA_OPEN_LIVE_TAB = "extra_open_live_tab"
    }
}

@Composable
private fun PrometheusAppRoot(
    initialOpenLive: Boolean,
    onConsumedOpenLive: () -> Unit
) {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    if (currentUser == null) {
        AuthScreen(
            onAuthSuccess = {
                currentUser = Firebase.auth.currentUser
            }
        )
    } else {
        val uid = currentUser!!.uid
        // Key feature workspace and ViewModel strictly by authenticated UID
        key(uid) {
            AuthenticatedWorkspace(
                currentUserId = uid,
                initialOpenLive = initialOpenLive,
                onConsumedOpenLive = onConsumedOpenLive
            )
        }
    }
}

@Composable
private fun AuthenticatedWorkspace(
    currentUserId: String,
    initialOpenLive: Boolean,
    onConsumedOpenLive: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: AssistantViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                AssistantViewModel(
                    chatRepo = FirestoreChatRepository(context.applicationContext),
                    geminiRepo = GeminiAiRepository(),
                    preferencesRepo = PreferencesRepository(context.applicationContext),
                    customProviderStore = CustomProviderStore(context.applicationContext),
                    customLlmClient = CustomLlmClient()
                )
            }
        }
    )

    var selectedTab by remember {
        mutableStateOf(if (initialOpenLive) MainDestination.LIVE else MainDestination.CHAT)
    }

    if (initialOpenLive && selectedTab != MainDestination.LIVE) {
        selectedTab = MainDestination.LIVE
        onConsumedOpenLive()
    }

    var pendingFloatOnCastStart by remember { mutableStateOf(false) }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            LiveSessionController.storeProjectionGrant(result.resultCode, data)
            FloatingLiveService.startWithProjection(context, showFloatingHud = pendingFloatOnCastStart)
            selectedTab = MainDestination.LIVE
        } else {
            Toast.makeText(context, "Screen casting permission was cancelled.", Toast.LENGTH_SHORT).show()
        }
    }

    val micAndNotifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    val floatVoicePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val hasMic = results[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            FloatingLiveService.startFloatingVoiceOnly(context)
        } else {
            Toast.makeText(context, "Microphone permission is required for floating voice.", Toast.LENGTH_SHORT).show()
        }
    }

    fun launchFloatingVoiceWithPermissions() {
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
            floatVoicePermLauncher.launch(needed.toTypedArray())
        } else {
            FloatingLiveService.startFloatingVoiceOnly(context)
        }
    }

    fun launchScreenCastFlow(floatImmediately: Boolean) {
        pendingFloatOnCastStart = floatImmediately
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
            micAndNotifLauncher.launch(needed.toTypedArray())
        } else {
            val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(mpm.createScreenCaptureIntent())
        }
    }

    fun openHomeAssistPreview() {
        context.startActivity(
            Intent(context, AssistOverlayActivity::class.java).apply {
                putExtra(AssistOverlayActivity.EXTRA_AUTO_LISTEN, false)
            }
        )
    }

    // Back button returns cleanly from secondary tabs to Chat
    BackHandler(enabled = selectedTab != MainDestination.CHAT) {
        selectedTab = MainDestination.CHAT
    }

    Scaffold(
        containerColor = MidnightVoid,
        contentWindowInsets = WindowInsets.statusBars,
        bottomBar = {
            NavigationBar(
                containerColor = MidnightSurface,
                contentColor = InkPrimary
            ) {
                MainDestination.entries.forEach { dest ->
                    val selected = selectedTab == dest
                    val icon = when (dest) {
                        MainDestination.CHAT -> if (selected) Icons.Filled.ChatBubble else Icons.Outlined.ChatBubbleOutline
                        MainDestination.LIVE -> Icons.Filled.GraphicEq
                        MainDestination.SETUP -> if (selected) Icons.Filled.Tune else Icons.Outlined.Tune
                    }
                    NavigationBarItem(
                        selected = selected,
                        onClick = { selectedTab = dest },
                        icon = { Icon(icon, contentDescription = dest.label) },
                        label = { Text(dest.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = ElectricIndigo,
                            selectedTextColor = ElectricIndigo,
                            indicatorColor = MidnightSurfaceHigh,
                            unselectedIconColor = InkSecondary,
                            unselectedTextColor = InkSecondary
                        ),
                        modifier = Modifier.testTag(dest.tag)
                    )
                }
            }
        }
    ) { innerPadding ->
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)

        val performSignOut: () -> Unit = {
            signOutUser(
                credentialManager = credentialManager,
                scope = scope,
                beforeSignOut = { LiveSessionController.stopSession() }
            )
        }

        when (selectedTab) {
            MainDestination.CHAT -> ChatWorkspaceScreen(
                viewModel = viewModel,
                onOpenLiveTab = { selectedTab = MainDestination.LIVE },
                onPreviewHomeAssist = { openHomeAssistPreview() },
                onSignOut = performSignOut,
                modifier = contentModifier
            )
            MainDestination.LIVE -> LiveCompanionScreen(
                viewModel = viewModel,
                onRequestScreenCast = { floatImmediately -> launchScreenCastFlow(floatImmediately) },
                onStartFloatingVoiceOnly = {
                    launchFloatingVoiceWithPermissions()
                },
                onStartWakeWordStandby = {
                    FloatingLiveService.startWakeWordStandby(context)
                },
                modifier = contentModifier
            )
            MainDestination.SETUP -> DeviceSetupScreen(
                viewModel = viewModel,
                onPreviewHomeAssist = { openHomeAssistPreview() },
                onSignOut = performSignOut,
                modifier = contentModifier
            )
        }
    }
}
