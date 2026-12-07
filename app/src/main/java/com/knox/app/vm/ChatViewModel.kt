package com.knox.app.vm

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.knox.app.data.db.ChatEntity
import com.knox.app.data.db.MessageEntity
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.db.ProviderEntity
import com.knox.app.data.export.StoredAttachment
import com.knox.app.data.export.attachments
import com.knox.app.data.prefs.AppSettings
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.data.remote.StreamEvent
import com.knox.app.data.repo.ChatRepository
import com.knox.app.data.repo.ChatRequestParams
import com.knox.app.data.repo.ProviderRepository
import com.knox.app.util.ThinkingParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class StreamingState(
    val active: Boolean = false,
    val content: String = "",
    val reasoning: String = "",
    val startedAt: Long = 0L,
    val answerStarted: Boolean = false,
    val thinkingMs: Long? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val chatRepository: ChatRepository,
    private val providerRepository: ProviderRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val chats: StateFlow<List<ChatEntity>> = chatRepository.observeChats()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val providers: StateFlow<List<ProviderEntity>> = providerRepository.observeProviders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val enabledModels: StateFlow<List<ModelEntity>> = providerRepository.observeEnabledModels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _activeChatId = MutableStateFlow<Long?>(null)
    val activeChatId: StateFlow<Long?> = _activeChatId.asStateFlow()

    val messages: StateFlow<List<MessageEntity>> = _activeChatId
        .flatMapLatest { id ->
            if (id == null || id <= 0L) flowOf(emptyList()) else chatRepository.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _streaming = MutableStateFlow(StreamingState())
    val streaming: StateFlow<StreamingState> = _streaming.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val searchResults: StateFlow<List<ChatEntity>> = _searchQuery
        .flatMapLatest { query -> chatRepository.observeChatsFiltered(query.trim()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events

    private var streamJob: Job? = null
    private var starting = false

    fun selectChat(id: Long?) {
        streamJob?.cancel()
        _activeChatId.value = if (id != null && id > 0L) id else null
    }

    fun newChat() {
        streamJob?.cancel()
        _activeChatId.value = null
    }

    fun send(text: String, attachments: List<StoredAttachment>) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachments.isEmpty()) return
        if (!settings.value.hasActiveModel) {
            _events.tryEmit("Add a provider and select a model first.")
            return
        }
        startConversation(trimmed, attachments, editFromIndex = null)
    }

    fun editAndRegenerate(message: MessageEntity, newText: String) {
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) return
        if (!settings.value.hasActiveModel) {
            _events.tryEmit("Add a provider and select a model first.")
            return
        }
        startConversation(trimmed, message.attachments(), editFromIndex = message.orderIndex)
    }

    private fun startConversation(
        text: String,
        attachments: List<StoredAttachment>,
        editFromIndex: Int?,
    ) {
        if (starting || streamJob?.isActive == true) return
        starting = true

        // Persist on IO in viewModelScope so the chat survives navigation and Stop.
        viewModelScope.launch(Dispatchers.IO) {
            val chatId = try {
                val existingId = _activeChatId.value?.takeIf { it > 0L }
                if (existingId != null) {
                    if (editFromIndex != null) chatRepository.truncateFrom(existingId, editFromIndex)
                    chatRepository.addUserMessage(existingId, text, attachments)
                    existingId
                } else {
                    // 1) insert the chat first, 2) set the active id, 3) insert the message.
                    val newId = chatRepository.createChatWithTitle(ChatRepository.temporaryTitle(text))
                    _activeChatId.value = newId
                    chatRepository.addUserMessage(newId, text, attachments)
                    newId
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                Log.e(TAG, "Could not start conversation", t)
                _events.tryEmit("Could not save the message.")
                starting = false
                return@launch
            }

            starting = false
            startStreaming(chatId)
        }
    }

    private fun startStreaming(chatId: Long) {
        streamJob?.cancel()
        streamJob = viewModelScope.launch { streamAssistant(chatId) }
    }

    fun stop() {
        streamJob?.cancel()
    }

    private suspend fun streamAssistant(chatId: Long) {
        val current = settings.value
        val provider = providers.value.firstOrNull { it.id == current.activeProviderId }
        if (provider == null || current.activeModelId.isBlank()) {
            _events.tryEmit("No model selected.")
            return
        }
        val params = ChatRequestParams(
            provider = provider,
            modelId = current.activeModelId,
            systemPrompt = current.systemPrompt,
            temperature = current.temperature,
            maxTokens = current.maxTokens,
        )
        val modelKey = chatRepository.modelKey(params)
        val startedAt = System.currentTimeMillis()
        _streaming.value = StreamingState(active = true, startedAt = startedAt)

        // One parser builds reasoning and answer for this message.
        val parser = ThinkingParser()
        var answerStarted = false
        var thinkingMs: Long? = null
        var failure: String? = null

        try {
            chatRepository.streamReply(chatId, params).collect { event ->
                when (event) {
                    is StreamEvent.Delta -> {
                        event.reasoning?.let { parser.addReasoningDelta(it) }
                        event.content?.let { parser.addContentDelta(it) }
                        val answer = parser.answerText()
                        if (!answerStarted && answer.isNotBlank()) {
                            answerStarted = true
                            thinkingMs = System.currentTimeMillis() - startedAt
                        }
                        _streaming.value = StreamingState(
                            active = true,
                            content = answer,
                            reasoning = parser.reasoningText(),
                            startedAt = startedAt,
                            answerStarted = answerStarted,
                            thinkingMs = thinkingMs,
                        )
                    }

                    StreamEvent.Completed -> Unit
                }
            }
        } catch (ce: CancellationException) {
            parser.finish()
            withContext(NonCancellable) {
                persistAssistant(chatId, parser.answerText(), parser.reasoningText(), thinkingMs, startedAt)
            }
            _streaming.value = StreamingState()
            throw ce
        } catch (t: Exception) {
            failure = t.message ?: "Request failed."
        }

        parser.finish()
        val answer = parser.answerText()
        val reasoning = parser.reasoningText()
        if (failure != null) {
            persistAssistant(chatId, answer, reasoning, thinkingMs, startedAt)
            _streaming.value = StreamingState()
            _events.tryEmit(failure)
        } else {
            persistAssistant(chatId, answer, reasoning, thinkingMs, startedAt)
            updateReasoningMemory(modelKey, parser)
            _streaming.value = StreamingState()
        }
    }

    /**
     * Remember, per provider+model, whether the hidden thinking instruction is
     * needed: set it when a completed reply carried no reasoning at all, and
     * clear it once the model streams native reasoning.
     */
    private suspend fun updateReasoningMemory(modelKey: String, parser: ThinkingParser) {
        try {
            when {
                parser.hasNativeReasoning -> settingsRepository.setNeedsPromptReasoning(modelKey, false)
                !parser.hadAnyReasoning -> settingsRepository.setNeedsPromptReasoning(modelKey, true)
            }
        } catch (t: Exception) {
            Log.e(TAG, "Could not update reasoning memory for $modelKey", t)
        }
    }

    private suspend fun persistAssistant(
        chatId: Long,
        content: String,
        reasoning: String,
        thinkingMs: Long?,
        startedAt: Long,
    ) {
        val text = content.trim()
        val think = reasoning.trim()
        if (text.isEmpty() && think.isEmpty()) return
        try {
            chatRepository.addAssistantMessage(
                chatId = chatId,
                content = text,
                reasoning = think.ifEmpty { null },
                thinkingMs = if (think.isEmpty()) null else (thinkingMs ?: (System.currentTimeMillis() - startedAt)),
            )
            chatRepository.finalizeTitleIfTemporary(chatId)
        } catch (t: Exception) {
            Log.e(TAG, "Could not persist assistant message for chat $chatId", t)
        }
    }

    fun renameChat(id: Long, title: String) {
        viewModelScope.launch { chatRepository.renameChat(id, title) }
    }

    fun deleteChat(id: Long) {
        viewModelScope.launch {
            if (_activeChatId.value == id) _activeChatId.value = null
            chatRepository.deleteChat(id)
        }
    }

    fun deleteChats(ids: List<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            if (_activeChatId.value in ids) _activeChatId.value = null
            chatRepository.deleteChats(ids)
        }
    }

    fun selectModel(providerId: Long, modelId: String) {
        viewModelScope.launch { settingsRepository.setActiveModel(providerId, modelId) }
    }

    /** Sets a hand-typed model as active and stores it as a custom model. */
    fun useCustomModel(providerId: Long, modelId: String) {
        val trimmed = modelId.trim()
        if (providerId <= 0L || trimmed.isEmpty()) return
        viewModelScope.launch {
            providerRepository.addCustomModel(providerId, trimmed)
            settingsRepository.setActiveModel(providerId, trimmed)
        }
    }

    fun removeCustomModel(modelDatabaseId: Long) {
        viewModelScope.launch { providerRepository.removeModel(modelDatabaseId) }
    }

    fun setSearchQuery(value: String) {
        _searchQuery.value = value
    }

    private companion object {
        const val TAG = "ChatViewModel"
    }
}