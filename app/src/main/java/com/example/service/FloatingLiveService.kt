package com.example.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.ai.GeminiAiRepository
import com.example.data.model.ConversationMode
import com.example.data.model.MessageRole
import com.example.data.model.UserPreferences
import com.example.data.repository.FirestoreChatRepository
import com.example.data.repository.PreferencesRepository
import com.example.engine.DeviceActionEngine
import com.example.engine.DeviceActionResult
import com.example.engine.HandsFreeVoiceEngine
import com.example.engine.LiveServiceCommandBridge
import com.example.engine.LiveSessionController
import com.example.engine.ScreenCaptureEngine
import com.example.engine.VoicePhase
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Foreground service hosting:
 * 1) MediaProjection screen capture (scaled for 4GB RAM Android 8 devices)
 * 2) Hands-free SpeechRecognizer + TextToSpeech voice companion
 * 3) Lightweight WindowManager draggable Prometheus orb + expandable Mini-HUD
 * 4) Auto-Narrate screen-change dictation loop
 */
class FloatingLiveService : Service(), LiveServiceCommandBridge {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var preferencesRepo: PreferencesRepository
    private lateinit var geminiRepo: GeminiAiRepository
    private lateinit var chatRepo: FirestoreChatRepository
    private lateinit var screenEngine: ScreenCaptureEngine
    private lateinit var voiceEngine: HandsFreeVoiceEngine

    private var windowManager: WindowManager? = null
    private var overlayRoot: View? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var isHudExpanded = false

    // Lightweight native overlay views (minimal RAM overhead on Android 8 / Helio P20)
    private var orbView: TextView? = null
    private var hudCard: LinearLayout? = null
    private var statusBadgeView: TextView? = null
    private var captionView: TextView? = null
    private var muteBtnView: TextView? = null
    private var narrateBtnView: TextView? = null

    private var currentPrefs = UserPreferences()
    private var autoNarrateJob: Job? = null
    private var activeInferenceJob: Job? = null
    private var liveConversationId: String? = null
    private val rollingContext = mutableListOf<Pair<String, String>>()

    override fun onCreate() {
        super.onCreate()
        preferencesRepo = PreferencesRepository(applicationContext)
        geminiRepo = GeminiAiRepository()
        chatRepo = FirestoreChatRepository(applicationContext)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        screenEngine = ScreenCaptureEngine(applicationContext) {
            serviceScope.launch {
                stopSelfAndCleanup()
            }
        }

        voiceEngine = HandsFreeVoiceEngine(
            context = applicationContext,
            onPartialText = { partial ->
                LiveSessionController.updateState { it.copy(livePartialTranscript = partial) }
            },
            onFinalSpokenPrompt = { spoken ->
                handleUserPrompt(spoken, includeScreen = true)
            },
            onListeningChanged = { listening ->
                LiveSessionController.updateState { state ->
                    if (state.voicePhase == VoicePhase.ANALYZING || state.voicePhase == VoicePhase.SPEAKING) {
                        state
                    } else {
                        state.copy(
                            voicePhase = if (listening) VoicePhase.LISTENING else VoicePhase.IDLE
                        )
                    }
                }
            },
            onSpeakingChanged = { speaking ->
                LiveSessionController.updateState { state ->
                    state.copy(
                        voicePhase = when {
                            speaking -> VoicePhase.SPEAKING
                            state.isMicMuted -> VoicePhase.IDLE
                            else -> VoicePhase.LISTENING
                        }
                    )
                }
            },
            onVoiceError = { err ->
                LiveSessionController.updateState {
                    it.copy(voicePhase = VoicePhase.ERROR, errorMessage = err)
                }
            }
        )

        LiveSessionController.attachBridge(this)
        observePreferences()
        observeUiOverlayUpdates()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelfAndCleanup()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_HUD -> {
                onToggleFloatingHud(!LiveSessionController.state.value.isFloatingHudVisible)
                return START_STICKY
            }
            ACTION_START_FLOATING_ONLY -> {
                startSafeForeground(includeMediaProjection = false)
                showFloatingOverlay(expanded = true)
                startVoiceIfPermitted()
                return START_STICKY
            }
            else -> {
                val showOverlayOnStart = intent?.getBooleanExtra(EXTRA_SHOW_FLOATING_HUD, false) ?: false
                startSafeForeground(includeMediaProjection = true)
                val grant = LiveSessionController.consumeProjectionGrant()
                if (grant == null) {
                    Log.w(TAG, "No MediaProjection grant available; starting floating voice assistant only.")
                    LiveSessionController.updateState {
                        it.copy(
                            isCastingScreen = false,
                            errorMessage = "Screen cast permission was not granted."
                        )
                    }
                    if (showOverlayOnStart) showFloatingOverlay(expanded = true)
                    startVoiceIfPermitted()
                    return START_STICKY
                }

                try {
                    val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    val projection = mpm.getMediaProjection(grant.first, grant.second)
                    if (projection != null) {
                        screenEngine.start(projection, currentPrefs.captureQuality)
                        LiveSessionController.updateState {
                            it.copy(
                                isCastingScreen = true,
                                isAutoNarrateOn = currentPrefs.autoNarrateEnabled,
                                errorMessage = null,
                                latestNarration = "Screen sharing active. Speak anytime or let Auto-Narrate describe what's on screen."
                            )
                        }
                        if (showOverlayOnStart) {
                            showFloatingOverlay(expanded = false)
                        }
                        startVoiceIfPermitted()
                        startAutoNarrateLoop()
                        // Perform an initial orientation capture after virtual display warms up
                        serviceScope.launch {
                            delay(900L)
                            if (screenEngine.isRunning) {
                                narrateCurrentScreen(force = true)
                            }
                        }
                    } else {
                        LiveSessionController.updateState {
                            it.copy(
                                isCastingScreen = false,
                                voicePhase = VoicePhase.ERROR,
                                errorMessage = "Unable to acquire screen projection from Android."
                            )
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to initialize MediaProjection", e)
                    LiveSessionController.updateState {
                        it.copy(
                            isCastingScreen = false,
                            voicePhase = VoicePhase.ERROR,
                            errorMessage = e.localizedMessage ?: "Screen casting failed to start."
                        )
                    }
                }
                return START_STICKY
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        LiveSessionController.detachBridge(this)
        autoNarrateJob?.cancel()
        activeInferenceJob?.cancel()
        removeFloatingOverlay()
        screenEngine.stop()
        voiceEngine.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observePreferences() {
        serviceScope.launch {
            preferencesRepo.preferencesFlow.collectLatest { prefs ->
                currentPrefs = prefs
                voiceEngine.setSpeechRate(prefs.ttsSpeechRate)
            }
        }
    }

    private fun observeUiOverlayUpdates() {
        serviceScope.launch {
            LiveSessionController.state.collectLatest { state ->
                updateOverlayVisuals(state)
            }
        }
    }

    private fun startVoiceIfPermitted() {
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            LiveSessionController.updateState { it.copy(isMicMuted = false) }
            voiceEngine.startContinuousListening()
        } else {
            LiveSessionController.updateState {
                it.copy(
                    isMicMuted = true,
                    errorMessage = "Grant microphone permission for hands-free voice."
                )
            }
        }
    }

    private fun startAutoNarrateLoop() {
        autoNarrateJob?.cancel()
        autoNarrateJob = serviceScope.launch {
            while (isActive) {
                delay(currentPrefs.narrateIntervalSeconds * 1000L)
                val state = LiveSessionController.state.value
                if (state.isCastingScreen &&
                    state.isAutoNarrateOn &&
                    state.voicePhase != VoicePhase.ANALYZING &&
                    state.voicePhase != VoicePhase.SPEAKING &&
                    activeInferenceJob?.isActive != true
                ) {
                    narrateCurrentScreen(force = false)
                }
            }
        }
    }

    private fun narrateCurrentScreen(force: Boolean) {
        if (!screenEngine.isRunning) return
        if (activeInferenceJob?.isActive == true) return

        activeInferenceJob = serviceScope.launch {
            val bitmap = withContext(Dispatchers.Default) {
                screenEngine.captureLatestBitmap()
            } ?: return@launch

            val delta = withContext(Dispatchers.Default) {
                screenEngine.measureVisualDelta(bitmap, saveAsBaseline = false)
            }

            if (!force && delta < SCREEN_CHANGE_THRESHOLD) {
                bitmap.recycle()
                return@launch
            }

            // Commit baseline and publish tiny preview thumbnail
            val preview = withContext(Dispatchers.Default) {
                screenEngine.measureVisualDelta(bitmap, saveAsBaseline = true)
                screenEngine.makeSmallPreview(bitmap)
            }

            voiceEngine.setAnalyzing(true)
            LiveSessionController.updateState {
                it.copy(
                    voicePhase = VoicePhase.ANALYZING,
                    screenPreviewBitmap = preview,
                    lastChangeScore = delta,
                    errorMessage = null
                )
            }

            try {
                val previous = LiveSessionController.state.value.latestNarration
                val narration = withContext(Dispatchers.IO) {
                    geminiRepo.narrateScreenChange(bitmap, previous)
                }
                if (narration.isNotBlank()) {
                    LiveSessionController.updateState {
                        it.copy(
                            latestNarration = narration,
                            voicePhase = VoicePhase.SPEAKING
                        )
                    }
                    LiveSessionController.appendTurn("Prometheus (Screen)", isUser = false, text = narration)
                    voiceEngine.speak(narration)
                    persistLiveTurn(userPrompt = null, modelReply = narration, hadScreen = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Auto-narrate failed", e)
                LiveSessionController.updateState {
                    it.copy(
                        voicePhase = VoicePhase.ERROR,
                        errorMessage = e.localizedMessage ?: "Screen narration failed."
                    )
                }
            } finally {
                bitmap.recycle()
                voiceEngine.setAnalyzing(false)
            }
        }
    }

    private fun handleUserPrompt(prompt: String, includeScreen: Boolean) {
        val clean = prompt.trim()
        if (clean.isEmpty()) return

        // Execute local offline device actions (calls, app launch, Wi-Fi, flashlight, location) first
        when (val action = DeviceActionEngine.tryExecuteCommand(this, clean)) {
            is DeviceActionResult.Executed -> {
                activeInferenceJob?.cancel()
                voiceEngine.interruptSpeech()
                LiveSessionController.appendTurn("You", isUser = true, text = clean)
                LiveSessionController.appendTurn("Prometheus Action", isUser = false, text = action.displayMessage)
                LiveSessionController.updateState {
                    it.copy(
                        lastUserPrompt = clean,
                        livePartialTranscript = "",
                        latestNarration = action.displayMessage,
                        voicePhase = VoicePhase.SPEAKING,
                        errorMessage = null
                    )
                }
                voiceEngine.speak(action.spokenConfirmation)
                serviceScope.launch {
                    persistLiveTurn(userPrompt = clean, modelReply = action.displayMessage, hadScreen = false)
                }
                return
            }
            is DeviceActionResult.NeedsPermission -> {
                activeInferenceJob?.cancel()
                voiceEngine.interruptSpeech()
                LiveSessionController.appendTurn("You", isUser = true, text = clean)
                LiveSessionController.appendTurn("Prometheus Action", isUser = false, text = action.displayMessage)
                LiveSessionController.updateState {
                    it.copy(
                        lastUserPrompt = clean,
                        livePartialTranscript = "",
                        latestNarration = action.displayMessage,
                        voicePhase = VoicePhase.SPEAKING,
                        errorMessage = action.displayMessage
                    )
                }
                voiceEngine.speak(action.spokenPrompt)
                return
            }
            is DeviceActionResult.Failed -> {
                activeInferenceJob?.cancel()
                voiceEngine.interruptSpeech()
                LiveSessionController.appendTurn("You", isUser = true, text = clean)
                LiveSessionController.appendTurn("Prometheus Action", isUser = false, text = action.displayMessage)
                LiveSessionController.updateState {
                    it.copy(
                        lastUserPrompt = clean,
                        livePartialTranscript = "",
                        latestNarration = action.displayMessage,
                        voicePhase = VoicePhase.SPEAKING,
                        errorMessage = action.displayMessage
                    )
                }
                voiceEngine.speak(action.spokenMessage)
                return
            }
            DeviceActionResult.NotACommand -> Unit
        }

        activeInferenceJob?.cancel()
        activeInferenceJob = serviceScope.launch {
            voiceEngine.interruptSpeech()
            voiceEngine.setAnalyzing(true)

            val bitmap = if (includeScreen && screenEngine.isRunning) {
                withContext(Dispatchers.Default) { screenEngine.captureLatestBitmap() }
            } else {
                null
            }

            val preview = bitmap?.let {
                withContext(Dispatchers.Default) {
                    screenEngine.measureVisualDelta(it, saveAsBaseline = true)
                    screenEngine.makeSmallPreview(it)
                }
            }

            LiveSessionController.appendTurn("You", isUser = true, text = clean)
            LiveSessionController.updateState {
                it.copy(
                    voicePhase = VoicePhase.ANALYZING,
                    lastUserPrompt = clean,
                    livePartialTranscript = "",
                    screenPreviewBitmap = preview ?: it.screenPreviewBitmap,
                    errorMessage = null
                )
            }

            try {
                val answer = withContext(Dispatchers.IO) {
                    geminiRepo.streamLiveScreenAnswer(
                        userSpokenPrompt = clean,
                        screenBitmap = bitmap,
                        rollingContext = rollingContext.toList()
                    ) { partial ->
                        LiveSessionController.updateState { it.copy(latestNarration = partial) }
                    }
                }
                if (answer.isNotBlank()) {
                    rollingContext.add(clean to answer)
                    if (rollingContext.size > 8) rollingContext.removeAt(0)
                    LiveSessionController.updateState {
                        it.copy(
                            latestNarration = answer,
                            voicePhase = VoicePhase.SPEAKING
                        )
                    }
                    LiveSessionController.appendTurn("Prometheus AI", isUser = false, text = answer)
                    voiceEngine.speak(answer)
                    persistLiveTurn(userPrompt = clean, modelReply = answer, hadScreen = bitmap != null)
                } else {
                    LiveSessionController.updateState {
                        it.copy(
                            voicePhase = VoicePhase.ERROR,
                            errorMessage = "Prometheus returned an empty response."
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Live Q&A failed", e)
                LiveSessionController.updateState {
                    it.copy(
                        voicePhase = VoicePhase.ERROR,
                        errorMessage = e.localizedMessage ?: "Live voice response failed."
                    )
                }
            } finally {
                bitmap?.recycle()
                voiceEngine.setAnalyzing(false)
            }
        }
    }

    private suspend fun persistLiveTurn(userPrompt: String?, modelReply: String, hadScreen: Boolean) {
        if (Firebase.auth.currentUser == null) return
        withContext(Dispatchers.IO) {
            val convId = liveConversationId ?: run {
                val title = (userPrompt ?: "Live Screen Session").take(60)
                chatRepo.createConversation(
                    title = title,
                    initialPreview = modelReply.take(240),
                    mode = ConversationMode.LIVE_SCREEN
                ).getOrNull()?.also { liveConversationId = it }
            } ?: return@withContext

            if (!userPrompt.isNullOrBlank()) {
                chatRepo.appendMessage(
                    conversationId = convId,
                    role = MessageRole.USER,
                    text = userPrompt,
                    hadScreenContext = hadScreen
                )
            }
            chatRepo.appendMessage(
                conversationId = convId,
                role = MessageRole.MODEL,
                text = modelReply,
                hadScreenContext = hadScreen
            )
        }
    }

    // --- LiveServiceCommandBridge ---

    override fun onTriggerListenNow() {
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            LiveSessionController.updateState {
                it.copy(errorMessage = "Microphone permission required for voice input.")
            }
            return
        }
        LiveSessionController.updateState { it.copy(isMicMuted = false, errorMessage = null) }
        voiceEngine.listenOnceNow()
    }

    override fun onToggleMicMute() {
        val nextMuted = !LiveSessionController.state.value.isMicMuted
        LiveSessionController.updateState { it.copy(isMicMuted = nextMuted) }
        voiceEngine.setMuted(nextMuted)
    }

    override fun onToggleAutoNarrate() {
        val next = !LiveSessionController.state.value.isAutoNarrateOn
        LiveSessionController.updateState { it.copy(isAutoNarrateOn = next) }
        serviceScope.launch { preferencesRepo.setAutoNarrateEnabled(next) }
    }

    override fun onNarrateScreenNow() {
        narrateCurrentScreen(force = true)
    }

    override fun onToggleFloatingHud(show: Boolean) {
        if (show) {
            showFloatingOverlay(expanded = false)
        } else {
            removeFloatingOverlay()
        }
    }

    override fun onAskTypedQuestion(question: String) {
        handleUserPrompt(question, includeScreen = screenEngine.isRunning)
    }

    override fun onStopSession() {
        stopSelfAndCleanup()
    }

    private fun stopSelfAndCleanup() {
        autoNarrateJob?.cancel()
        activeInferenceJob?.cancel()
        removeFloatingOverlay()
        screenEngine.stop()
        voiceEngine.stopAll()
        LiveSessionController.updateState {
            it.copy(
                isCastingScreen = false,
                isFloatingHudVisible = false,
                voicePhase = VoicePhase.IDLE,
                livePartialTranscript = ""
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // --- Lightweight Native WindowManager Floating Orb + Mini-HUD ---

    @SuppressLint("ClickableViewAccessibility")
    private fun showFloatingOverlay(expanded: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            LiveSessionController.updateState {
                it.copy(
                    isFloatingHudVisible = false,
                    errorMessage = "Enable 'Appear on top' permission to float over other apps."
                )
            }
            return
        }
        if (overlayRoot != null) {
            isHudExpanded = expanded
            applyHudExpansionState()
            LiveSessionController.updateState { it.copy(isFloatingHudVisible = true) }
            return
        }

        val wm = windowManager ?: return
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(140)
        }
        overlayParams = params

        val rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
        }

        // 1. Draggable Glowing Prometheus Orb
        val orb = TextView(this).apply {
            text = "✦"
            setTextColor(Color.parseColor("#F4F7FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            gravity = Gravity.CENTER
            contentDescription = "Prometheus AI floating orb"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E6101524"))
                setStroke(dp(2), Color.parseColor("#FF8A3D"))
            }
            elevation = dp(8).toFloat()
        }
        val orbSize = dp(56)
        rootContainer.addView(orb, LinearLayout.LayoutParams(orbSize, orbSize))
        orbView = orb

        // 2. Expandable Midnight Glass Mini-HUD Card
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#F00E1320"))
                setStroke(dp(1), Color.parseColor("#3B4B75"))
            }
            elevation = dp(10).toFloat()
        }

        // Header Row
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = TextView(this).apply {
            text = "✦ PROMETHEUS LIVE"
            setTextColor(Color.parseColor("#2EE6D6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(Typeface.DEFAULT_BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusBadgeView = badge
        headerRow.addView(badge)

        val collapseBtn = makeMiniPill("—", "#1D263D", "#9AA6C4") {
            isHudExpanded = false
            applyHudExpansionState()
        }
        val closeBtn = makeMiniPill("✕", "#4A181B", "#FF6B6B") {
            stopSelfAndCleanup()
        }
        headerRow.addView(collapseBtn)
        headerRow.addView(closeBtn)
        card.addView(headerRow)

        // Caption Text
        val caption = TextView(this).apply {
            text = "Listening hands-free & watching screen..."
            setTextColor(Color.parseColor("#F4F7FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(8), 0, dp(10))
        }
        captionView = caption
        card.addView(caption)

        // Control Row 1
        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val askBtn = makeHudActionButton("Ask", "#7B8CFF", "#080E26") {
            onTriggerListenNow()
        }
        val readScreenBtn = makeHudActionButton("Read Screen", "#FF8A3D", "#2B1000") {
            onNarrateScreenNow()
        }
        row1.addView(askBtn)
        row1.addView(readScreenBtn)
        card.addView(row1)

        // Control Row 2
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        val muteBtn = makeHudActionButton("Mic On", "#1D263D", "#F4F7FF") {
            onToggleMicMute()
        }
        val narrateBtn = makeHudActionButton("Auto: ON", "#0D3B38", "#2EE6D6") {
            onToggleAutoNarrate()
        }
        val openAppBtn = makeHudActionButton("Studio", "#1D263D", "#9AA6C4") {
            val openIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(MainActivity.EXTRA_OPEN_LIVE_TAB, true)
            }
            startActivity(openIntent)
        }
        muteBtnView = muteBtn
        narrateBtnView = narrateBtn
        row2.addView(muteBtn)
        row2.addView(narrateBtn)
        row2.addView(openAppBtn)
        card.addView(row2)

        val cardParams = LinearLayout.LayoutParams(dp(292), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        }
        rootContainer.addView(card, cardParams)
        hudCard = card

        // Smooth drag & tap gesture on the Prometheus Orb
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var dragging = false
        orb.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) {
                        dragging = true
                    }
                    params.x = startX + dx
                    params.y = startY + dy
                    runCatching { wm.updateViewLayout(rootContainer, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        isHudExpanded = !isHudExpanded
                        applyHudExpansionState()
                    }
                    true
                }
                else -> false
            }
        }

        try {
            wm.addView(rootContainer, params)
            overlayRoot = rootContainer
            isHudExpanded = expanded
            applyHudExpansionState()
            LiveSessionController.updateState { it.copy(isFloatingHudVisible = true) }
            updateOverlayVisuals(LiveSessionController.state.value)
        } catch (e: Exception) {
            Log.e(TAG, "Unable to attach floating window", e)
            LiveSessionController.updateState {
                it.copy(
                    isFloatingHudVisible = false,
                    errorMessage = "Overlay error: ${e.localizedMessage}"
                )
            }
        }
    }

    private fun applyHudExpansionState() {
        hudCard?.visibility = if (isHudExpanded) View.VISIBLE else View.GONE
    }

    private fun updateOverlayVisuals(state: com.example.engine.LiveSessionState) {
        val ringColor = when (state.voicePhase) {
            VoicePhase.LISTENING -> Color.parseColor("#2EE6D6")
            VoicePhase.ANALYZING -> Color.parseColor("#7B8CFF")
            VoicePhase.SPEAKING -> Color.parseColor("#FF8A3D")
            VoicePhase.ERROR -> Color.parseColor("#FF6B6B")
            VoicePhase.IDLE -> Color.parseColor("#4B5B87")
        }
        (orbView?.background as? GradientDrawable)?.setStroke(dp(2), ringColor)

        statusBadgeView?.text = when (state.voicePhase) {
            VoicePhase.LISTENING -> "● LISTENING • SCREEN LIVE"
            VoicePhase.ANALYZING -> "✦ ANALYZING SCREEN..."
            VoicePhase.SPEAKING -> "◉ SPEAKING..."
            VoicePhase.ERROR -> "! CHECK CONNECTION"
            VoicePhase.IDLE -> if (state.isCastingScreen) "✦ SCREEN READY" else "✦ VOICE READY"
        }
        statusBadgeView?.setTextColor(ringColor)

        captionView?.text = when {
            !state.errorMessage.isNullOrBlank() -> state.errorMessage
            state.livePartialTranscript.isNotBlank() -> "\"${state.livePartialTranscript}\""
            state.latestNarration.isNotBlank() -> state.latestNarration
            else -> "Speak naturally or tap Read Screen."
        }

        muteBtnView?.text = if (state.isMicMuted) "Mic Off" else "Mic On"
        narrateBtnView?.text = if (state.isAutoNarrateOn) "Auto: ON" else "Auto: OFF"
    }

    private fun makeMiniPill(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(fgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor(bgHex))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(6)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makeHudActionButton(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(fgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor(bgHex))
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun removeFloatingOverlay() {
        val view = overlayRoot ?: return
        runCatching { windowManager?.removeView(view) }
        overlayRoot = null
        orbView = null
        hudCard = null
        statusBadgeView = null
        captionView = null
        muteBtnView = null
        narrateBtnView = null
        LiveSessionController.updateState { it.copy(isFloatingHudVisible = false) }
    }

    private fun startSafeForeground(includeMediaProjection: Boolean) {
        ensureNotificationChannel()
        val notification = buildLiveNotification()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasMic = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            var fgsType = 0
            if (includeMediaProjection) {
                fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && hasMic) {
                fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            if (fgsType != 0) {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } else {
            // Android 8.0 / 8.1 (API 26-27) & Android 9
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Prometheus Live Companion",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Active screen casting and hands-free voice companion"
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun buildLiveNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_LIVE_TAB, true)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleHudPending = PendingIntent.getService(
            this,
            102,
            Intent(this, FloatingLiveService::class.java).setAction(ACTION_TOGGLE_HUD),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPending = PendingIntent.getService(
            this,
            103,
            Intent(this, FloatingLiveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Prometheus AI Live")
            .setContentText("Hands-free voice & screen companion is active")
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(0, "Floating HUD", toggleHudPending)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    companion object {
        private const val TAG = "FloatingLiveService"
        private const val CHANNEL_ID = "prometheus_live_channel"
        private const val NOTIFICATION_ID = 4802
        private const val SCREEN_CHANGE_THRESHOLD = 0.065f

        const val ACTION_START = "com.example.action.START_LIVE"
        const val ACTION_START_FLOATING_ONLY = "com.example.action.START_FLOATING_ONLY"
        const val ACTION_TOGGLE_HUD = "com.example.action.TOGGLE_HUD"
        const val ACTION_STOP = "com.example.action.STOP_LIVE"
        const val EXTRA_SHOW_FLOATING_HUD = "extra_show_floating_hud"

        fun startWithProjection(context: Context, showFloatingHud: Boolean) {
            val intent = Intent(context, FloatingLiveService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SHOW_FLOATING_HUD, showFloatingHud)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startFloatingVoiceOnly(context: Context) {
            val intent = Intent(context, FloatingLiveService::class.java).apply {
                action = ACTION_START_FLOATING_ONLY
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
