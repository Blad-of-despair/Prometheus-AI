package com.example.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.data.model.ChatMessage
import com.example.data.model.Conversation
import com.example.data.model.ConversationMode
import com.example.data.model.CustomLlmProvider
import com.example.data.model.MessageRole
import com.example.engine.AttachedFile
import com.example.engine.DeviceActionEngine
import com.example.engine.DeviceActionResult
import com.example.engine.FileAttachmentHelper
import com.example.engine.FileReadResult
import com.example.engine.HandsFreeVoiceEngine
import com.example.engine.ImageMediaHelper
import com.example.ui.theme.CyanAura
import com.example.ui.theme.ElectricIndigo
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MidnightOutline
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.MidnightSurfaceElevated
import com.example.ui.theme.MidnightSurfaceHigh
import com.example.ui.theme.MidnightVoid
import com.example.ui.theme.PrometheusEmber
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ChatWorkspaceScreen(
    viewModel: AssistantViewModel,
    onOpenLiveTab: () -> Unit,
    onPreviewHomeAssist: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    val conversationsState by viewModel.conversationsState.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val selectedConversationId by viewModel.selectedConversationId.collectAsStateWithLifecycle()
    val composerState by viewModel.composerState.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val customProviders by viewModel.customProviders.collectAsStateWithLifecycle()
    val activeCustomProvider = remember(preferences.activeCustomProviderId, customProviders) {
        preferences.activeCustomProviderId?.let { id -> customProviders.firstOrNull { it.id == id } }
    }
    val isImageGenMode by viewModel.isImageGenMode.collectAsStateWithLifecycle()
    val imageGenState by viewModel.imageGenState.collectAsStateWithLifecycle()
    val generatedImages by viewModel.sessionGeneratedImages.collectAsStateWithLifecycle()

    var inputText by remember { mutableStateOf("") }
    var attachedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var attachedFile by remember { mutableStateOf<AttachedFile?>(null) }
    var isDecodingImage by remember { mutableStateOf(false) }
    var isReadingFile by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }
    var showAddProviderDialog by remember { mutableStateOf(false) }
    var editingProvider by remember { mutableStateOf<CustomLlmProvider?>(null) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var isDictating by remember { mutableStateOf(false) }
    var pendingSaveBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pendingActionCommand by remember { mutableStateOf<String?>(null) }
    val executeLocalCommandHolder = remember { mutableStateOf<(String) -> Boolean>({ false }) }

    val listState = rememberLazyListState()

    val chatVoiceEngine = remember {
        HandsFreeVoiceEngine(
            context = context.applicationContext,
            onPartialText = { partial -> if (partial.isNotBlank()) inputText = partial },
            onFinalSpokenPrompt = { spoken ->
                inputText = spoken
                if (spoken.isNotBlank() && executeLocalCommandHolder.value(spoken)) {
                    inputText = ""
                }
            },
            onListeningChanged = { isDictating = it },
            onSpeakingChanged = {},
            onVoiceError = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
        )
    }

    LaunchedEffect(preferences.ttsSpeechRate) {
        chatVoiceEngine.setSpeechRate(preferences.ttsSpeechRate)
    }

    DisposableEffect(Unit) {
        onDispose { chatVoiceEngine.release() }
    }

    fun handlePickedUri(uri: Uri?) {
        if (uri == null) return
        scope.launch {
            isDecodingImage = true
            val bmp = withContext(Dispatchers.IO) {
                ImageMediaHelper.decodeScaledBitmap(context, uri, maxEdge = 1024)
            }
            isDecodingImage = false
            if (bmp != null) {
                attachedBitmap = bmp
                attachedFile = null
            } else {
                Toast.makeText(context, "Could not load that image. Try another photo.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun handlePickedFileUri(uri: Uri?) {
        if (uri == null) return
        scope.launch {
            isReadingFile = true
            val result = withContext(Dispatchers.IO) {
                FileAttachmentHelper.readFileForAnalysis(context, uri)
            }
            isReadingFile = false
            when (result) {
                is FileReadResult.Document -> {
                    attachedFile = result.file
                    attachedBitmap = null
                    if (isImageGenMode) {
                        viewModel.setImageGenMode(false)
                    }
                }
                is FileReadResult.Image -> {
                    attachedBitmap = result.bitmap
                    attachedFile = null
                }
                is FileReadResult.Error -> {
                    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // Zero-permission multi-tier image pickers (reliable on Android 8 Samsung J7 Max through Android 16)
    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> handlePickedUri(uri) }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> handlePickedUri(uri) }

    val getContentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> handlePickedUri(uri) }

    // Zero-permission general file pickers (PDF, DOCX, TXT, CSV, JSON, code, audio, video, images)
    val openAnyFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> handlePickedFileUri(uri) }

    val getAnyFileContentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> handlePickedFileUri(uri) }

    fun launchZeroPermissionImagePicker() {
        val useModernPhotoPicker = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)
        try {
            if (useModernPhotoPicker) {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            } else {
                // On Android 8-12 (including Samsung J7 Max), OpenDocument / GetContent is rock-solid
                openDocumentLauncher.launch(arrayOf("image/*"))
            }
        } catch (_: Exception) {
            runCatching { getContentLauncher.launch("image/*") }
                .onFailure {
                    Toast.makeText(context, "No gallery or file picker available on this device.", Toast.LENGTH_SHORT).show()
                }
        }
    }

    fun launchZeroPermissionFilePicker() {
        try {
            openAnyFileLauncher.launch(arrayOf("*/*"))
        } catch (_: Exception) {
            runCatching { getAnyFileContentLauncher.launch("*/*") }
                .onFailure {
                    Toast.makeText(context, "No file picker available on this device.", Toast.LENGTH_SHORT).show()
                }
        }
    }

    // Zero-permission SAF save launcher for Android 8/9
    val createDocumentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val bmp = pendingSaveBitmap
        pendingSaveBitmap = null
        if (uri != null && bmp != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    ImageMediaHelper.writeBitmapToUri(context, uri, bmp)
                }
                Toast.makeText(
                    context,
                    if (ok) "Image saved!" else "Failed to save image.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    fun saveGeneratedImage(bitmap: Bitmap) {
        val name = "prometheus_${System.currentTimeMillis()}"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    ImageMediaHelper.saveToMediaStoreApi29Plus(context, bitmap, name)
                }
                Toast.makeText(
                    context,
                    if (ok) "Saved to Pictures/PrometheusAI" else "Failed to save image.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } else {
            pendingSaveBitmap = bitmap
            runCatching { createDocumentLauncher.launch("$name.png") }
                .onFailure {
                    pendingSaveBitmap = null
                    Toast.makeText(context, "Unable to open save dialog.", Toast.LENGTH_SHORT).show()
                }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            chatVoiceEngine.listenOnceNow()
        } else {
            Toast.makeText(context, "Microphone permission is needed for voice input.", Toast.LENGTH_SHORT).show()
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
            Toast.makeText(context, "Permission denied. Enable it anytime in Device Setup.", Toast.LENGTH_SHORT).show()
        }
    }

    fun tryExecuteLocalAction(prompt: String): Boolean {
        val clean = prompt.trim()
        if (clean.isEmpty() || isImageGenMode || attachedBitmap != null || attachedFile != null) return false
        return when (val action = DeviceActionEngine.tryExecuteCommand(context, clean)) {
            is DeviceActionResult.Executed -> {
                Toast.makeText(context, action.displayMessage, Toast.LENGTH_SHORT).show()
                chatVoiceEngine.speak(action.spokenConfirmation)
                true
            }
            is DeviceActionResult.NeedsPermission -> {
                pendingActionCommand = clean
                Toast.makeText(context, action.displayMessage, Toast.LENGTH_LONG).show()
                chatVoiceEngine.speak(action.spokenPrompt)
                actionPermissionLauncher.launch(action.permission)
                true
            }
            is DeviceActionResult.Failed -> {
                Toast.makeText(context, action.displayMessage, Toast.LENGTH_LONG).show()
                chatVoiceEngine.speak(action.spokenMessage)
                true
            }
            DeviceActionResult.NotACommand -> false
        }
    }
    executeLocalCommandHolder.value = ::tryExecuteLocalAction

    val messages = (messagesState as? DataUiState.Success)?.data.orEmpty()
    val isBusy = composerState.isGenerating || imageGenState is ImageGenUiState.Loading

    LaunchedEffect(
        messages.size,
        composerState.streamingReply.length,
        generatedImages.size,
        imageGenState is ImageGenUiState.Loading
    ) {
        val total = messages.size +
            generatedImages.size +
            (if (composerState.isGenerating) 1 else 0) +
            (if (imageGenState is ImageGenUiState.Loading) 1 else 0)
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ConversationHistoryDrawer(
                conversationsState = conversationsState,
                selectedConversationId = selectedConversationId,
                onNewChat = {
                    viewModel.startNewConversation()
                    scope.launch { drawerState.close() }
                },
                onSelectConversation = { id ->
                    viewModel.selectConversation(id)
                    scope.launch { drawerState.close() }
                },
                onDeleteConversation = { id ->
                    viewModel.deleteConversation(id)
                },
                onSignOut = {
                    scope.launch { drawerState.close() }
                    showLogoutConfirm = true
                }
            )
        }
    ) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(MidnightVoid)
                .imePadding()
        ) {
            // Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { scope.launch { drawerState.open() } },
                    modifier = Modifier.testTag("chat_history_drawer_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Menu,
                        contentDescription = "Open conversation history",
                        tint = InkPrimary
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                        color = InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Surface(
                        color = if (isImageGenMode) PrometheusEmber.copy(alpha = 0.16f) else MidnightSurfaceElevated,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(
                                1.dp,
                                if (isImageGenMode) PrometheusEmber.copy(alpha = 0.55f) else MidnightOutline,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { showModelSheet = true }
                            .testTag("chat_model_selector_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (!isImageGenMode && activeCustomProvider != null) {
                                    Icons.Filled.Hub
                                } else {
                                    Icons.Filled.AutoAwesome
                                },
                                contentDescription = null,
                                tint = if (isImageGenMode) PrometheusEmber else CyanAura,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = when {
                                    isImageGenMode -> "Nano Banana • Switch model"
                                    activeCustomProvider != null -> "${activeCustomProvider.name} • ${activeCustomProvider.modelId}"
                                    else -> preferences.selectedModel.displayName
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isImageGenMode) PrometheusEmber else CyanAura,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowDown,
                                contentDescription = "Select AI model",
                                tint = if (isImageGenMode) PrometheusEmber else CyanAura,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onPreviewHomeAssist,
                    modifier = Modifier.testTag("chat_home_popup_preview_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.TouchApp,
                        contentDescription = "Launch Home-button Assist pop-up",
                        tint = PrometheusEmber
                    )
                }

                IconButton(
                    onClick = { viewModel.startNewConversation() },
                    modifier = Modifier.testTag("chat_new_conversation_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = "Start new conversation",
                        tint = InkPrimary
                    )
                }

                Box {
                    IconButton(
                        onClick = { showOverflowMenu = true },
                        modifier = Modifier.testTag("chat_more_menu_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = "Account and options menu",
                            tint = InkPrimary
                        )
                    }

                    val currentUser = Firebase.auth.currentUser
                    DropdownMenu(
                        expanded = showOverflowMenu,
                        onDismissRequest = { showOverflowMenu = false },
                        containerColor = MidnightSurfaceElevated
                    ) {
                        if (currentUser != null) {
                            Column(
                                modifier = Modifier
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                                    .widthIn(max = 220.dp)
                            ) {
                                Text(
                                    text = currentUser.displayName?.takeIf { it.isNotBlank() } ?: "Signed In",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!currentUser.email.isNullOrBlank()) {
                                    Text(
                                        text = currentUser.email!!,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = InkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            HorizontalDivider(color = MidnightSurfaceHigh)
                        }

                        DropdownMenuItem(
                            text = { Text("Select Model / Private LLM", color = InkPrimary) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Hub,
                                    contentDescription = null,
                                    tint = CyanAura
                                )
                            },
                            onClick = {
                                showOverflowMenu = false
                                showModelSheet = true
                            },
                            modifier = Modifier.testTag("menu_select_model_button")
                        )

                        DropdownMenuItem(
                            text = { Text("Home Assist Pop-Up", color = InkPrimary) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.TouchApp,
                                    contentDescription = null,
                                    tint = PrometheusEmber
                                )
                            },
                            onClick = {
                                showOverflowMenu = false
                                onPreviewHomeAssist()
                            },
                            modifier = Modifier.testTag("menu_home_assist_button")
                        )

                        HorizontalDivider(color = MidnightSurfaceHigh)

                        DropdownMenuItem(
                            text = { Text("Log Out", color = PrometheusEmber) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Logout,
                                    contentDescription = null,
                                    tint = PrometheusEmber
                                )
                            },
                            onClick = {
                                showOverflowMenu = false
                                showLogoutConfirm = true
                            },
                            modifier = Modifier.testTag("menu_logout_button")
                        )
                    }
                }
            }

            HorizontalDivider(color = MidnightSurfaceElevated, thickness = 1.dp)

            // Message & Generated Image Feed
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (val state = messagesState) {
                    is DataUiState.Loading -> {
                        CircularProgressIndicator(
                            modifier = Modifier.align(Alignment.Center),
                            color = ElectricIndigo
                        )
                    }
                    is DataUiState.Error -> {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp)
                        ) {
                            Text(
                                text = state.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                    is DataUiState.Success -> {
                        if (messages.isEmpty() && generatedImages.isEmpty() && !isBusy) {
                            EmptyChatWelcome(
                                onPromptPicked = { prompt ->
                                    viewModel.setImageGenMode(false)
                                    viewModel.sendMessage(prompt) { reply ->
                                        chatVoiceEngine.speak(reply)
                                    }
                                },
                                onStartLive = onOpenLiveTab,
                                onPickPhoto = { launchZeroPermissionImagePicker() },
                                onPickFile = { launchZeroPermissionFilePicker() },
                                onStartImageGen = {
                                    viewModel.setImageGenMode(true)
                                }
                            )
                        } else {
                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(messages, key = { it.id.ifBlank { "${it.role}_${it.text.hashCode()}" } }) { msg ->
                                    ChatMessageBubble(
                                        message = msg,
                                        onSpeak = { chatVoiceEngine.speak(msg.text) },
                                        onCopy = {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("Prometheus AI", msg.text))
                                            Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                }

                                items(generatedImages, key = { "gen_img_${it.id}" }) { genItem ->
                                    GeneratedImageCard(
                                        item = genItem,
                                        onSave = { saveGeneratedImage(genItem.bitmap) },
                                        onEditThis = {
                                            attachedBitmap = genItem.bitmap
                                            viewModel.setImageGenMode(true)
                                            Toast.makeText(
                                                context,
                                                "Loaded image for editing — describe your change below.",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    )
                                }

                                if (composerState.isGenerating) {
                                    item(key = "streaming_bubble") {
                                        StreamingReplyBubble(partialText = composerState.streamingReply)
                                    }
                                }

                                val imgState = imageGenState
                                if (imgState is ImageGenUiState.Loading) {
                                    item(key = "image_gen_loading") {
                                        ImageGeneratingCard(
                                            prompt = imgState.prompt,
                                            isEdit = imgState.isEdit
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Chat or Image Generation Error Banner
            val activeError = composerState.errorMessage
                ?: (imageGenState as? ImageGenUiState.Error)?.message
            if (!activeError.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                viewModel.clearError()
                                viewModel.clearImageGenError()
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Dismiss error",
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // Attached File or Photo Preview Strip
            if (isDecodingImage || isReadingFile) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = CyanAura)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isReadingFile) "Reading selected file..." else "Loading selected image...",
                        style = MaterialTheme.typography.bodySmall,
                        color = CyanAura
                    )
                }
            } else {
                attachedFile?.let { file ->
                    AttachedFilePreviewCard(
                        file = file,
                        onRemove = { attachedFile = null },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                    )
                }
                attachedBitmap?.let { bmp ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Selected photo attachment",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(
                                        1.5.dp,
                                        if (isImageGenMode) PrometheusEmber else ElectricIndigo,
                                        RoundedCornerShape(12.dp)
                                    )
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(MidnightVoid)
                                    .clickable { attachedBitmap = null },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Remove image",
                                    tint = InkPrimary,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isImageGenMode) "Reference image for AI edit" else "Photo attached to analyze",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isImageGenMode) PrometheusEmber else CyanAura
                            )
                            Text(
                                text = if (isImageGenMode) "Describe how to remix or edit it" else "Ask a question or switch to Create/Edit",
                                style = MaterialTheme.typography.bodySmall,
                                color = InkSecondary
                            )
                        }
                    }
                }
            }

            // Bottom Composer Surface (Mode Chips + Input Bar)
            Surface(
                color = MidnightSurface,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MidnightSurfaceElevated, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Mode Switch Row: Chat vs Create / Edit Image
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = !isImageGenMode,
                            onClick = { viewModel.setImageGenMode(false) },
                            label = { Text("Ask & Analyze") },
                            leadingIcon = {
                                Icon(
                                    Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ElectricIndigo.copy(alpha = 0.24f),
                                selectedLabelColor = ElectricIndigo,
                                selectedLeadingIconColor = ElectricIndigo
                            ),
                            modifier = Modifier.testTag("mode_chat_chip")
                        )

                        FilterChip(
                            selected = isImageGenMode,
                            onClick = {
                                if (attachedFile != null) {
                                    attachedFile = null
                                    Toast.makeText(
                                        context,
                                        "Cleared document — attach a photo to edit it in Image Studio.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                viewModel.setImageGenMode(true)
                            },
                            label = { Text(if (attachedBitmap != null) "Edit Image" else "Create Image") },
                            leadingIcon = {
                                Icon(
                                    if (attachedBitmap != null) Icons.Filled.AutoFixHigh else Icons.Filled.Brush,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = PrometheusEmber.copy(alpha = 0.24f),
                                selectedLabelColor = PrometheusEmber,
                                selectedLeadingIconColor = PrometheusEmber
                            ),
                            modifier = Modifier.testTag("mode_image_gen_chip")
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { launchZeroPermissionFilePicker() },
                            modifier = Modifier.testTag("chat_attach_file_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AttachFile,
                                contentDescription = "Upload file for analysis (PDF, DOCX, text, audio)",
                                tint = if (attachedFile != null) PrometheusEmber else InkSecondary
                            )
                        }

                        IconButton(
                            onClick = { launchZeroPermissionImagePicker() },
                            modifier = Modifier.testTag("chat_attach_photo_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AddPhotoAlternate,
                                contentDescription = "Upload photo from gallery",
                                tint = if (attachedBitmap != null) CyanAura else InkSecondary
                            )
                        }

                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            placeholder = {
                                Text(
                                    when {
                                        isImageGenMode && attachedBitmap != null -> "Describe edits to this image..."
                                        isImageGenMode -> "Describe an image to generate..."
                                        attachedFile != null -> "Ask about ${attachedFile!!.displayName}..."
                                        else -> stringResource(R.string.chat_input_placeholder)
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            maxLines = 4,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("chat_prompt_input"),
                            shape = RoundedCornerShape(22.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = if (isImageGenMode) PrometheusEmber else ElectricIndigo,
                                unfocusedBorderColor = MidnightOutline,
                                focusedContainerColor = MidnightSurfaceElevated,
                                unfocusedContainerColor = MidnightSurfaceElevated
                            )
                        )

                        Spacer(Modifier.width(4.dp))

                        IconButton(
                            onClick = {
                                if (ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                ) {
                                    chatVoiceEngine.listenOnceNow()
                                } else {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            modifier = Modifier.testTag("chat_mic_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Mic,
                                contentDescription = "Dictate prompt by voice",
                                tint = if (isDictating) CyanAura else InkSecondary
                            )
                        }

                        val canSend = (inputText.isNotBlank() || attachedBitmap != null || (!isImageGenMode && attachedFile != null)) && !isBusy
                        if (canSend) {
                            IconButton(
                                onClick = {
                                    val textToSend = inputText
                                    val bmpToSend = attachedBitmap
                                    val fileToSend = attachedFile
                                    inputText = ""
                                    attachedBitmap = null
                                    attachedFile = null
                                    if (isImageGenMode) {
                                        viewModel.generateOrEditImage(textToSend, bmpToSend)
                                    } else if (bmpToSend == null && fileToSend == null && tryExecuteLocalAction(textToSend)) {
                                        // Handled locally offline by DeviceActionEngine
                                    } else {
                                        viewModel.sendMessage(
                                            rawPrompt = textToSend,
                                            attachedImage = bmpToSend,
                                            attachedFile = fileToSend
                                        ) { reply ->
                                            chatVoiceEngine.speak(reply)
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(if (isImageGenMode) PrometheusEmber else ElectricIndigo)
                                    .testTag("chat_send_button")
                            ) {
                                Icon(
                                    imageVector = if (isImageGenMode) Icons.Filled.AutoFixHigh else Icons.AutoMirrored.Filled.Send,
                                    contentDescription = if (isImageGenMode) "Generate image" else "Send prompt",
                                    tint = MidnightVoid
                                )
                            }
                        } else {
                            IconButton(
                                onClick = onOpenLiveTab,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(listOf(ElectricIndigo, PrometheusEmber))
                                    )
                                    .testTag("chat_live_orb_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.GraphicEq,
                                    contentDescription = "Open Live Screen & Voice Companion",
                                    tint = MidnightVoid
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showModelSheet) {
        ModelSelectorSheet(
            selectedModel = preferences.selectedModel,
            activeCustomProviderId = preferences.activeCustomProviderId,
            customProviders = customProviders,
            onSelectModel = { chosen ->
                viewModel.updateSelectedModel(chosen)
                if (isImageGenMode) {
                    viewModel.setImageGenMode(false)
                }
                Toast.makeText(context, "Switched to ${chosen.displayName}", Toast.LENGTH_SHORT).show()
            },
            onSelectCustomProvider = { provider ->
                viewModel.selectCustomProvider(provider.id)
                if (isImageGenMode) {
                    viewModel.setImageGenMode(false)
                }
                Toast.makeText(context, "Switched to ${provider.name} (${provider.modelId})", Toast.LENGTH_SHORT).show()
            },
            onAddCustomProvider = {
                showModelSheet = false
                editingProvider = null
                showAddProviderDialog = true
            },
            onEditCustomProvider = { provider ->
                showModelSheet = false
                editingProvider = provider
                showAddProviderDialog = true
            },
            onDeleteCustomProvider = { provider ->
                viewModel.deleteCustomProvider(provider.id)
                Toast.makeText(context, "Removed ${provider.name}", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showModelSheet = false }
        )
    }

    if (showAddProviderDialog) {
        AddPrivateProviderDialog(
            initialProvider = editingProvider,
            onFetchModels = { url, key -> viewModel.fetchModelsForEndpoint(url, key) },
            onSave = { saved ->
                viewModel.saveCustomProvider(saved, selectImmediately = true)
                if (isImageGenMode) {
                    viewModel.setImageGenMode(false)
                }
                showAddProviderDialog = false
                editingProvider = null
                Toast.makeText(context, "Activated ${saved.name} (${saved.modelId})", Toast.LENGTH_SHORT).show()
            },
            onDismiss = {
                showAddProviderDialog = false
                editingProvider = null
            }
        )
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
                    modifier = Modifier.testTag("confirm_logout_button")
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
private fun GeneratedImageCard(
    item: GeneratedImageItem,
    onSave: () -> Unit,
    onEditThis: () -> Unit
) {
    Surface(
        color = MidnightSurfaceElevated,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                Brush.horizontalGradient(listOf(PrometheusEmber.copy(alpha = 0.65f), ElectricIndigo.copy(alpha = 0.65f))),
                RoundedCornerShape(22.dp)
            )
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (item.isEdit) Icons.Filled.AutoFixHigh else Icons.Filled.Brush,
                    contentDescription = null,
                    tint = PrometheusEmber,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (item.isEdit) "Edited Image • Prometheus AI" else "Generated Image • Prometheus AI",
                    style = MaterialTheme.typography.labelMedium,
                    color = PrometheusEmber
                )
            }
            Spacer(Modifier.height(8.dp))
            Image(
                bitmap = item.bitmap.asImageBitmap(),
                contentDescription = "AI generated image for ${item.prompt}",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MidnightVoid)
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.prompt,
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onEditThis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("generated_image_edit_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Edit This")
                }
                OutlinedButton(
                    onClick = onSave,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("generated_image_save_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save PNG")
                }
            }
        }
    }
}

@Composable
private fun ImageGeneratingCard(
    prompt: String,
    isEdit: Boolean
) {
    Surface(
        color = MidnightSurfaceElevated,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, PrometheusEmber.copy(alpha = 0.55f), RoundedCornerShape(22.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator(
                color = PrometheusEmber,
                strokeWidth = 3.dp,
                modifier = Modifier.size(36.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = if (isEdit) "Editing your image (may take 30–60s)..." else "Generating image (may take 30–60s)...",
                style = MaterialTheme.typography.titleSmall,
                color = InkPrimary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "\"$prompt\"",
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun EmptyChatWelcome(
    onPromptPicked: (String) -> Unit,
    onStartLive: () -> Unit,
    onPickPhoto: () -> Unit,
    onPickFile: () -> Unit,
    onStartImageGen: () -> Unit
) {
    val user = Firebase.auth.currentUser
    val firstName = user?.displayName?.substringBefore(" ")?.takeIf { it.isNotBlank() } ?: "there"

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(ElectricIndigo, PrometheusEmber, CyanAura))),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = MidnightVoid,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "Hello, $firstName",
                style = MaterialTheme.typography.displaySmall,
                color = InkPrimary
            )
            Text(
                text = "How can Prometheus AI help you right now?",
                style = MaterialTheme.typography.titleMedium,
                color = InkSecondary
            )
            Spacer(Modifier.height(12.dp))
        }

        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MidnightSurfaceElevated,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        Brush.horizontalGradient(listOf(PrometheusEmber, CyanAura)),
                        RoundedCornerShape(22.dp)
                    )
                    .clickable(onClick = onStartLive)
                    .testTag("welcome_start_live_card")
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(PrometheusEmber.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Cast,
                            contentDescription = null,
                            tint = PrometheusEmber,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Hands-Free Live Voice & Screen Cast",
                            style = MaterialTheme.typography.titleMedium,
                            color = InkPrimary
                        )
                        Text(
                            text = "Share your screen and let Prometheus watch, answer, and narrate aloud over any app.",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StarterPromptChip(
                    title = "Analyze a file",
                    subtitle = "PDF, DOCX, code or audio",
                    modifier = Modifier
                        .weight(1f)
                        .testTag("welcome_upload_file_card"),
                    onClick = onPickFile
                )
                StarterPromptChip(
                    title = "Upload a photo",
                    subtitle = "Analyze or restyle it",
                    modifier = Modifier.weight(1f),
                    onClick = onPickPhoto
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StarterPromptChip(
                    title = "Create or edit image",
                    subtitle = "Prompt or remix a photo",
                    modifier = Modifier.weight(1f),
                    onClick = onStartImageGen
                )
                StarterPromptChip(
                    title = "Speed up Android 8",
                    subtitle = "J7 Max battery & RAM tips",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onPromptPicked("Give me 5 practical tips to keep a Samsung Galaxy J7 Max on Android 8 fast and smooth with 4GB RAM.")
                    }
                )
            }
        }
    }
}

@Composable
private fun StarterPromptChip(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = MidnightSurface,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .border(1.dp, MidnightSurfaceHigh, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ChatMessageBubble(
    message: ChatMessage,
    onSpeak: () -> Unit,
    onCopy: () -> Unit
) {
    val isUser = message.parsedRole == MessageRole.USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isUser) ElectricIndigo.copy(alpha = 0.22f) else MidnightSurfaceElevated,
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (isUser) 20.dp else 6.dp,
                bottomEnd = if (isUser) 6.dp else 20.dp
            ),
            modifier = Modifier
                .widthIn(max = 330.dp)
                .border(
                    width = 1.dp,
                    color = if (isUser) ElectricIndigo.copy(alpha = 0.45f) else MidnightSurfaceHigh,
                    shape = RoundedCornerShape(
                        topStart = 20.dp,
                        topEnd = 20.dp,
                        bottomStart = if (isUser) 20.dp else 6.dp,
                        bottomEnd = if (isUser) 6.dp else 20.dp
                    )
                )
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                if (!isUser) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = PrometheusEmber,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Prometheus AI",
                            style = MaterialTheme.typography.labelMedium,
                            color = PrometheusEmber
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }

                if (message.hadScreenContext || message.hadImageAttachment) {
                    Text(
                        text = if (message.hadScreenContext) "[Screen context attached]" else "[Image attached]",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanAura,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }

                FormattedMessageText(text = message.text)

                if (!isUser) {
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(
                            onClick = onSpeak,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.VolumeUp,
                                contentDescription = "Read response aloud",
                                tint = InkSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = onCopy,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = "Copy response",
                                tint = InkSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormattedMessageText(text: String) {
    val segments = remember(text) { text.split("```") }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        segments.forEachIndexed { idx, raw ->
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                if (idx % 2 == 1) {
                    val codeBody = trimmed.substringAfter('\n', trimmed)
                    Surface(
                        color = MidnightVoid,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = codeBody,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = JetBrainsMonoFontFamily
                            ),
                            color = CyanAura,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                } else {
                    Text(
                        text = trimmed.replace("**", ""),
                        style = MaterialTheme.typography.bodyLarge,
                        color = InkPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun StreamingReplyBubble(partialText: String) {
    Surface(
        color = MidnightSurfaceElevated,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .border(1.dp, ElectricIndigo.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = ElectricIndigo
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Prometheus AI is thinking...",
                    style = MaterialTheme.typography.labelMedium,
                    color = ElectricIndigo
                )
            }
            if (partialText.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = partialText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = InkPrimary
                )
            }
        }
    }
}

@Composable
private fun ConversationHistoryDrawer(
    conversationsState: DataUiState<List<Conversation>>,
    selectedConversationId: String?,
    onNewChat: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onSignOut: () -> Unit
) {
    val user = Firebase.auth.currentUser

    ModalDrawerSheet(
        drawerContainerColor = MidnightSurface,
        drawerContentColor = InkPrimary,
        modifier = Modifier.width(304.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Cloud History",
                    style = MaterialTheme.typography.titleLarge,
                    color = InkPrimary,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onNewChat,
                    modifier = Modifier.testTag("drawer_new_chat_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New")
                }
            }

            Spacer(Modifier.height(10.dp))

            when (conversationsState) {
                is DataUiState.Loading -> {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = ElectricIndigo)
                    }
                }
                is DataUiState.Error -> {
                    Text(
                        text = conversationsState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                }
                is DataUiState.Success -> {
                    val items = conversationsState.data
                    if (items.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "Your synced chats and live screen sessions will appear here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = InkSecondary
                            )
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(items, key = { it.id }) { conv ->
                                val isSelected = conv.id == selectedConversationId
                                val modeColor = when (conv.parsedMode) {
                                    ConversationMode.LIVE_SCREEN -> CyanAura
                                    ConversationMode.ASSIST_POPUP -> PrometheusEmber
                                    ConversationMode.CHAT -> ElectricIndigo
                                }
                                Surface(
                                    color = if (isSelected) ElectricIndigo.copy(alpha = 0.18f) else MidnightSurfaceElevated,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelectConversation(conv.id) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = conv.title,
                                                style = MaterialTheme.typography.titleSmall.copy(
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                                ),
                                                color = InkPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = conv.parsedMode.name.replace("_", " "),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = modeColor
                                            )
                                        }
                                        IconButton(
                                            onClick = { onDeleteConversation(conv.id) },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.DeleteOutline,
                                                contentDescription = "Delete conversation",
                                                tint = InkMuted,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MidnightSurfaceHigh, modifier = Modifier.padding(vertical = 10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (user?.photoUrl != null) {
                    AsyncImage(
                        model = user.photoUrl,
                        contentDescription = "Profile avatar",
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(ElectricIndigo.copy(alpha = 0.25f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = user?.displayName?.firstOrNull()?.uppercase() ?: "P",
                            style = MaterialTheme.typography.titleMedium,
                            color = ElectricIndigo
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = user?.displayName ?: "Signed In",
                        style = MaterialTheme.typography.titleSmall,
                        color = InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = user?.email.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onSignOut,
                    modifier = Modifier.testTag("drawer_sign_out_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Logout,
                        contentDescription = "Sign out",
                        tint = InkSecondary
                    )
                }
            }
        }
    }
}
