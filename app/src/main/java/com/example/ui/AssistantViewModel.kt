package com.example.ui

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.CustomLlmClient
import com.example.ai.GeminiAiRepository
import com.example.data.model.AiModelOption
import com.example.data.model.CaptureQuality
import com.example.data.model.ChatMessage
import com.example.data.model.Conversation
import com.example.data.model.ConversationMode
import com.example.data.model.CustomLlmProvider
import com.example.data.model.MessageRole
import com.example.data.model.UserPreferences
import com.example.data.repository.CustomProviderStore
import com.example.data.repository.FirestoreChatRepository
import com.example.data.repository.PreferencesRepository
import com.example.engine.AttachedFile
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface DataUiState<out T> {
    data object Loading : DataUiState<Nothing>
    data class Success<T>(val data: T) : DataUiState<T>
    data class Error(val message: String) : DataUiState<Nothing>
}

sealed interface ImageGenUiState {
    data object Idle : ImageGenUiState
    data class Loading(val prompt: String, val isEdit: Boolean) : ImageGenUiState
    data class Success(val bitmap: Bitmap, val prompt: String) : ImageGenUiState
    data class Error(val message: String) : ImageGenUiState
}

data class GeneratedImageItem(
    val id: Long,
    val prompt: String,
    val isEdit: Boolean,
    val bitmap: Bitmap
)

data class ChatComposerState(
    val isGenerating: Boolean = false,
    val streamingReply: String = "",
    val errorMessage: String? = null,
    val lastCompletedReply: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModel(
    private val chatRepo: FirestoreChatRepository,
    private val geminiRepo: GeminiAiRepository,
    private val preferencesRepo: PreferencesRepository,
    private val customProviderStore: CustomProviderStore,
    private val customLlmClient: CustomLlmClient
) : ViewModel() {

    private val _selectedConversationId = MutableStateFlow<String?>(null)
    val selectedConversationId: StateFlow<String?> = _selectedConversationId.asStateFlow()

    private val _composerState = MutableStateFlow(ChatComposerState())
    val composerState: StateFlow<ChatComposerState> = _composerState.asStateFlow()

    private val _isImageGenMode = MutableStateFlow(false)
    val isImageGenMode: StateFlow<Boolean> = _isImageGenMode.asStateFlow()

    private val _imageGenState = MutableStateFlow<ImageGenUiState>(ImageGenUiState.Idle)
    val imageGenState: StateFlow<ImageGenUiState> = _imageGenState.asStateFlow()

    private val _sessionGeneratedImages = MutableStateFlow<List<GeneratedImageItem>>(emptyList())
    val sessionGeneratedImages: StateFlow<List<GeneratedImageItem>> = _sessionGeneratedImages.asStateFlow()

    private var generatedImageCounter = 0L

    val preferences: StateFlow<UserPreferences> = preferencesRepo.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UserPreferences()
        )

    val customProviders: StateFlow<List<CustomLlmProvider>> = customProviderStore.providersFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = emptyList()
        )

    val conversationsState: StateFlow<DataUiState<List<Conversation>>> = chatRepo
        .observeConversations()
        .map<List<Conversation>, DataUiState<List<Conversation>>> { DataUiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val root = firestoreError ?: error
            emit(DataUiState.Error(root.message ?: "Unable to sync conversations."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = DataUiState.Loading
        )

    val messagesState: StateFlow<DataUiState<List<ChatMessage>>> = _selectedConversationId
        .flatMapLatest { convId ->
            if (convId.isNullOrBlank()) {
                flowOf<DataUiState<List<ChatMessage>>>(DataUiState.Success(emptyList()))
            } else {
                chatRepo.observeMessages(convId)
                    .map<List<ChatMessage>, DataUiState<List<ChatMessage>>> { DataUiState.Success(it) }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val root = firestoreError ?: error
                        emit(DataUiState.Error(root.message ?: "Unable to load messages."))
                    }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = DataUiState.Success(emptyList())
        )

    init {
        viewModelScope.launch {
            chatRepo.syncUserProfile()
        }
    }

    fun selectConversation(conversationId: String) {
        _selectedConversationId.value = conversationId
        _composerState.value = ChatComposerState()
    }

    fun startNewConversation() {
        _selectedConversationId.value = null
        _composerState.value = ChatComposerState()
    }

    fun clearError() {
        _composerState.value = _composerState.value.copy(errorMessage = null)
    }

    fun sendMessage(
        rawPrompt: String,
        attachedImage: Bitmap? = null,
        attachedFile: AttachedFile? = null,
        onReplyReadyToSpeak: (String) -> Unit = {}
    ) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() && attachedImage == null && attachedFile == null) return
        if (_composerState.value.isGenerating) return

        val effectivePrompt = when {
            prompt.isNotEmpty() -> prompt
            attachedFile != null -> "Analyze and summarize the attached file \"${attachedFile.displayName}\" clearly."
            else -> "Describe and explain this image clearly."
        }
        val storedUserText = if (attachedFile != null) {
            "[File: ${attachedFile.displayName} (${attachedFile.formattedSize})]\n$effectivePrompt"
        } else {
            effectivePrompt
        }
        val activeModel = preferences.value.selectedModel
        val activeCustomProvider = preferences.value.activeCustomProviderId?.let { id ->
            customProviders.value.firstOrNull { it.id == id }
        }
        val existingHistory = (messagesState.value as? DataUiState.Success)?.data.orEmpty()

        viewModelScope.launch {
            _composerState.value = ChatComposerState(isGenerating = true, streamingReply = "")
            try {
                // Ensure a conversation exists in Firestore
                val conversationId = _selectedConversationId.value ?: run {
                    val initialTitle = if (attachedFile != null) {
                        "File: ${attachedFile.displayName}".take(72)
                    } else {
                        effectivePrompt.take(72)
                    }
                    val created = chatRepo.createConversation(
                        title = initialTitle,
                        initialPreview = storedUserText.take(240),
                        mode = ConversationMode.CHAT
                    )
                    created.getOrElse { err ->
                        _composerState.value = ChatComposerState(
                            isGenerating = false,
                            errorMessage = err.localizedMessage ?: "Failed to create cloud conversation."
                        )
                        return@launch
                    }.also { newId ->
                        _selectedConversationId.value = newId
                    }
                }

                // Persist user prompt first
                val userWrite = chatRepo.appendMessage(
                    conversationId = conversationId,
                    role = MessageRole.USER,
                    text = storedUserText,
                    hadScreenContext = false,
                    hadImageAttachment = attachedImage != null || attachedFile != null
                )
                if (userWrite.isFailure) {
                    _composerState.value = ChatComposerState(
                        isGenerating = false,
                        errorMessage = userWrite.exceptionOrNull()?.localizedMessage
                            ?: "Could not save message to cloud history."
                    )
                    return@launch
                }

                // Stream response from either the selected private LLM provider or built-in Firebase AI Logic
                val fullReply = withContext(Dispatchers.IO) {
                    if (activeCustomProvider != null) {
                        customLlmClient.streamChatReply(
                            provider = activeCustomProvider,
                            history = existingHistory,
                            userPrompt = effectivePrompt,
                            attachedImage = attachedImage,
                            attachedFile = attachedFile
                        ) { partial ->
                            _composerState.value = _composerState.value.copy(
                                isGenerating = true,
                                streamingReply = partial
                            )
                        }
                    } else {
                        geminiRepo.streamChatReply(
                            history = existingHistory,
                            userPrompt = effectivePrompt,
                            attachedImage = attachedImage,
                            attachedFile = attachedFile,
                            selectedModel = activeModel
                        ) { partial ->
                            _composerState.value = _composerState.value.copy(
                                isGenerating = true,
                                streamingReply = partial
                            )
                        }
                    }
                }

                if (fullReply.isBlank()) {
                    _composerState.value = ChatComposerState(
                        isGenerating = false,
                        errorMessage = "Prometheus AI returned an empty response. Please try again."
                    )
                    return@launch
                }

                // Persist model reply
                val modelWrite = chatRepo.appendMessage(
                    conversationId = conversationId,
                    role = MessageRole.MODEL,
                    text = fullReply,
                    hadScreenContext = false,
                    hadImageAttachment = false
                )
                if (modelWrite.isFailure) {
                    Log.w(TAG, "Failed to persist model reply: ${modelWrite.exceptionOrNull()?.message}")
                }

                _composerState.value = ChatComposerState(
                    isGenerating = false,
                    streamingReply = "",
                    lastCompletedReply = fullReply
                )

                if (preferences.value.speakRepliesInChat) {
                    onReplyReadyToSpeak(fullReply)
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Gemini streaming timed out", e)
                _composerState.value = ChatComposerState(
                    isGenerating = false,
                    errorMessage = "Response timed out. Check your connection or try a smaller file / faster model."
                )
            } catch (e: QuotaExceededException) {
                Log.e(TAG, "Gemini quota exceeded on ${activeModel.modelId}", e)
                val quotaMsg = if (activeModel.requiresBlaze) {
                    "${activeModel.displayName} requires the Firebase Blaze plan or hit its quota. Switch to Gemini 4 Hydrogen, 3.8 Flash, or 3.5 Flash-Lite."
                } else {
                    "Rate limit or free quota reached for ${activeModel.displayName}. Wait a moment or switch to Gemini 3.5 Flash-Lite."
                }
                _composerState.value = ChatComposerState(
                    isGenerating = false,
                    errorMessage = quotaMsg
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Chat generation failed", e)
                _composerState.value = ChatComposerState(
                    isGenerating = false,
                    errorMessage = e.localizedMessage ?: "Generation failed."
                )
            }
        }
    }

    fun setImageGenMode(enabled: Boolean) {
        _isImageGenMode.value = enabled
        if (!enabled && _imageGenState.value is ImageGenUiState.Error) {
            _imageGenState.value = ImageGenUiState.Idle
        }
    }

    fun clearImageGenError() {
        if (_imageGenState.value is ImageGenUiState.Error) {
            _imageGenState.value = ImageGenUiState.Idle
        }
    }

    fun generateOrEditImage(
        rawPrompt: String,
        sourceImage: Bitmap? = null
    ) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() && sourceImage == null) return
        if (_imageGenState.value is ImageGenUiState.Loading) return

        val effectivePrompt = prompt.ifEmpty { "Enhance and creatively restyle this image." }
        val isEdit = sourceImage != null

        viewModelScope.launch {
            _imageGenState.value = ImageGenUiState.Loading(effectivePrompt, isEdit)
            try {
                // Ensure a cloud conversation exists so the prompt & confirmation are saved to history
                val conversationId = _selectedConversationId.value ?: run {
                    chatRepo.createConversation(
                        title = (if (isEdit) "Image Edit: " else "Image: ") + effectivePrompt.take(56),
                        initialPreview = effectivePrompt.take(240),
                        mode = ConversationMode.CHAT
                    ).getOrNull()?.also { newId ->
                        _selectedConversationId.value = newId
                    }
                }

                if (conversationId != null) {
                    chatRepo.appendMessage(
                        conversationId = conversationId,
                        role = MessageRole.USER,
                        text = (if (isEdit) "[Image Edit] " else "[Generate Image] ") + effectivePrompt,
                        hadScreenContext = false,
                        hadImageAttachment = isEdit
                    )
                }

                val generatedBitmap = withContext(Dispatchers.IO) {
                    geminiRepo.generateOrEditImage(
                        prompt = effectivePrompt,
                        sourceImage = sourceImage
                    )
                }

                if (generatedBitmap != null) {
                    val item = GeneratedImageItem(
                        id = ++generatedImageCounter,
                        prompt = effectivePrompt,
                        isEdit = isEdit,
                        bitmap = generatedBitmap
                    )
                    // Keep last 8 bitmaps in memory to respect 4GB RAM on Samsung J7 Max
                    _sessionGeneratedImages.update { (it + item).takeLast(8) }
                    _imageGenState.value = ImageGenUiState.Success(generatedBitmap, effectivePrompt)

                    if (conversationId != null) {
                        chatRepo.appendMessage(
                            conversationId = conversationId,
                            role = MessageRole.MODEL,
                            text = "Generated image for: \"$effectivePrompt\"",
                            hadScreenContext = false,
                            hadImageAttachment = false
                        )
                    }
                } else {
                    _imageGenState.value = ImageGenUiState.Error(
                        "No image was returned by the model. Try rephrasing your prompt."
                    )
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Image generation timed out after 60s", e)
                _imageGenState.value = ImageGenUiState.Error(
                    "Image generation timed out after 60 seconds. Please try again."
                )
            } catch (e: QuotaExceededException) {
                Log.e(TAG, "Image generation quota exceeded", e)
                _imageGenState.value = ImageGenUiState.Error(
                    "Image generation quota exceeded or requires the Firebase Blaze plan. Please check your Firebase billing/quota."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image generation failed", e)
                _imageGenState.value = ImageGenUiState.Error(
                    e.localizedMessage ?: "Image generation failed."
                )
            }
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            val result = chatRepo.deleteConversation(conversationId)
            if (result.isSuccess && _selectedConversationId.value == conversationId) {
                _selectedConversationId.value = null
            } else if (result.isFailure) {
                _composerState.value = _composerState.value.copy(
                    errorMessage = result.exceptionOrNull()?.localizedMessage
                        ?: "Failed to delete conversation."
                )
            }
        }
    }

    fun updateCaptureQuality(quality: CaptureQuality) {
        viewModelScope.launch { preferencesRepo.setCaptureQuality(quality) }
    }

    fun updateAutoNarrate(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setAutoNarrateEnabled(enabled) }
    }

    fun updateNarrateInterval(seconds: Int) {
        viewModelScope.launch { preferencesRepo.setNarrateIntervalSeconds(seconds) }
    }

    fun updateSpeechRate(rate: Float) {
        viewModelScope.launch { preferencesRepo.setTtsSpeechRate(rate) }
    }

    fun updateSpeakRepliesInChat(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setSpeakRepliesInChat(enabled) }
    }

    fun updateSelectedModel(model: AiModelOption) {
        viewModelScope.launch { preferencesRepo.setSelectedModel(model) }
    }

    fun selectCustomProvider(providerId: String) {
        viewModelScope.launch { preferencesRepo.setActiveCustomProviderId(providerId) }
    }

    fun saveCustomProvider(provider: CustomLlmProvider, selectImmediately: Boolean = true) {
        viewModelScope.launch {
            customProviderStore.upsertProvider(provider)
            if (selectImmediately) {
                preferencesRepo.setActiveCustomProviderId(provider.id)
            }
        }
    }

    fun deleteCustomProvider(providerId: String) {
        viewModelScope.launch {
            customProviderStore.deleteProvider(providerId)
            if (preferences.value.activeCustomProviderId == providerId) {
                preferencesRepo.setActiveCustomProviderId(null)
            }
        }
    }

    suspend fun fetchModelsForEndpoint(baseUrl: String, apiKey: String): Result<List<String>> {
        return customLlmClient.fetchAvailableModels(baseUrl, apiKey)
    }

    companion object {
        private const val TAG = "AssistantViewModel"
    }
}
