package com.knox.app.vm

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.knox.app.data.db.ChatEntity
import com.knox.app.data.db.MessageEntity
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.db.ProviderEntity
import com.knox.app.data.export.KnoxJson
import com.knox.app.data.export.StoredAttachment
import com.knox.app.data.export.attachments
import com.knox.app.data.prefs.AppSettings
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.data.remote.RequestLog
import com.knox.app.data.remote.StreamEvent
import com.knox.app.data.remote.ToolArgsState
import com.knox.app.data.remote.ToolCallAccumulator
import com.knox.app.data.repo.ChatRepository
import com.knox.app.data.repo.ChatRequestParams
import com.knox.app.data.repo.ProviderRepository
import com.knox.app.tools.AgentTools
import com.knox.app.tools.BashExecutor
import com.knox.app.util.ThinkingParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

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
    private val shell: BashExecutor,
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

    val workspace: StateFlow<File?> = _activeChatId
        .map { id -> if (id != null && id > 0L) chatRepository.workspaceFor(id) else null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _streaming = MutableStateFlow(StreamingState())
    val streaming: StateFlow<StreamingState> = _streaming.asStateFlow()

    private val _toolsNote = MutableStateFlow<String?>(null)
    val toolsNote: StateFlow<String?> = _toolsNote.asStateFlow()

    private val _turnNotice = MutableStateFlow<String?>(null)
    val turnNotice: StateFlow<String?> = _turnNotice.asStateFlow()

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
        _toolsNote.value = null
        _turnNotice.value = null
        _activeChatId.value = if (id != null && id > 0L) id else null
    }

    fun newChat() {
        streamJob?.cancel()
        _toolsNote.value = null
        _turnNotice.value = null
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
        _toolsNote.value = null
        _turnNotice.value = null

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
        streamJob = viewModelScope.launch { runAssistant(chatId) }
    }

    fun stop() {
        streamJob?.cancel()
    }

    private data class ToolCall(val id: String, val name: String, val arguments: String)

    private data class RoundData(
        val content: String,
        val reasoning: String,
        val thinkingMs: Long?,
        val toolCalls: List<ToolCall>,
        val toolCallsJson: String?,
        val failure: String?,
        val finishReason: String?,
        val cutOff: Boolean,
    )

    private suspend fun runAssistant(chatId: Long) {
        val current = settings.value
        val provider = providers.value.firstOrNull { it.id == current.activeProviderId }
        if (provider == null || current.activeModelId.isBlank()) {
            _events.tryEmit("No model selected.")
            _streaming.value = StreamingState()
            return
        }
        val modelSetting = current.settingFor(provider.id, current.activeModelId)
        val params = ChatRequestParams(
            provider = provider,
            modelId = current.activeModelId,
            systemPrompt = current.systemPrompt,
            temperature = current.temperature,
            maxTokens = current.maxTokens,
            effort = modelSetting.effort,
            sendThinking = modelSetting.sendThinking,
        )
        val workspace = chatRepository.workspaceFor(chatId)
        if (workspace == null) {
            _events.tryEmit("Could not create the chat workspace.")
            _streaming.value = StreamingState()
            return
        }
        val tools = AgentTools(workspace, shell, KnoxJson)

        RequestLog.beginTurn()
        var rounds = 0
        var completed = false
        var argumentFailureStreak = 0
        var finalState = RequestLog.TurnState.FINISHED
        try {
            while (rounds < MAX_ROUNDS) {
                rounds++
                val round = streamRound(chatId, params.copy(allowToolsFallback = rounds == 1), rounds)
                if (round.failure != null) {
                    _turnNotice.value = round.failure
                    _events.tryEmit(round.failure)
                    finalState = RequestLog.TurnState.FAILED
                    break
                }
                val empty = round.content.isBlank() && round.reasoning.isBlank() && round.toolCalls.isEmpty()
                if (empty) {
                    _turnNotice.value = "The model returned an empty response."
                }
                chatRepository.addAssistantMessage(
                    chatId = chatId,
                    content = round.content,
                    reasoning = round.reasoning.ifBlank { null },
                    thinkingMs = round.thinkingMs,
                    toolCallsJson = round.toolCallsJson,
                )
                chatRepository.finalizeTitleIfTemporary(chatId)

                if (round.toolCalls.isEmpty()) {
                    if (round.finishReason == "length") {
                        _turnNotice.value = "Response was cut off (max tokens). Increase Max tokens in Settings > Personalization."
                    }
                    completed = true
                    break
                }
                if (round.cutOff) {
                    persistCutOffResults(chatId, round.toolCalls)
                    _turnNotice.value = "Response was cut off (max tokens). Increase Max tokens in Settings > Personalization."
                    completed = true
                    break
                }

                // Keep streaming for the whole turn; clear only the round's text.
                _streaming.value = StreamingState(active = true)
                val allArgsFailed = executeTools(chatId, tools, round.toolCalls)
                argumentFailureStreak = if (allArgsFailed) argumentFailureStreak + 1 else 0
                if (argumentFailureStreak >= 2) {
                    val message = "The model sent tool calls without arguments. See Settings > Data controls > Last request log."
                    _turnNotice.value = message
                    _events.tryEmit(message)
                    break
                }
            }
            if (!completed && rounds >= MAX_ROUNDS) {
                _turnNotice.value = "Stopped after $MAX_ROUNDS tool rounds."
                _events.tryEmit("Stopped after $MAX_ROUNDS tool rounds.")
            }
        } catch (ce: CancellationException) {
            finalState = RequestLog.TurnState.STOPPED
            throw ce
        } catch (t: Exception) {
            Log.e(TAG, "Assistant loop failed", t)
            finalState = RequestLog.TurnState.FAILED
            _turnNotice.value = "Request failed: ${t.message ?: t.javaClass.simpleName}"
            _events.tryEmit(t.message ?: "Request failed.")
        } finally {
            RequestLog.finishTurn(finalState)
            _streaming.value = StreamingState()
        }
    }

    private suspend fun streamRound(
        chatId: Long,
        params: ChatRequestParams,
        roundNumber: Int,
    ): RoundData {
        val startedAt = System.currentTimeMillis()
        RequestLog.beginRound(roundNumber)
        _streaming.value = StreamingState(active = true, startedAt = startedAt)
        val parser = ThinkingParser()
        val accumulator = ToolCallAccumulator()
        var answerStarted = false
        var thinkingMs: Long? = null
        var lastFinishReason: String? = null
        var failure: String? = null

        try {
            chatRepository.streamReply(chatId, params).collect { event ->
                when (event) {
                    is StreamEvent.Delta -> {
                        event.reasoning?.let { parser.addReasoningDelta(it) }
                        event.content?.let { parser.addContentDelta(it) }
                        event.finishReason?.let { lastFinishReason = it }
                        event.toolCalls.forEach { accumulator.accept(it) }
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

                    StreamEvent.ToolsUnsupported -> {
                        _toolsNote.value = "This model doesn't support tools."
                    }
                }
            }
        } catch (ce: CancellationException) {
            parser.finish()
            withContext(NonCancellable) {
                persistAssistantPartial(chatId, parser.answerText(), parser.reasoningText(), thinkingMs, startedAt)
            }
            _streaming.value = StreamingState()
            throw ce
        } catch (t: Exception) {
            Log.e(TAG, "Stream round failed", t)
            failure = "Request failed: ${t.message ?: t.javaClass.simpleName}"
        }

        parser.finish()
        val finalized = accumulator.finalize()
        if (accumulator.droppedWithoutName.isNotEmpty()) {
            Log.w(TAG, "Dropped tool calls without a name: " + accumulator.droppedWithoutName.joinToString())
        }
        val cutOff = lastFinishReason == "length"
        val nativeCalls = finalized.map { call ->
            ToolCall(call.stableId, call.name, call.rawArguments)
        }
        val toolCalls = if (nativeCalls.isNotEmpty()) nativeCalls else parseTextToolCalls(parser.toolCallBlocks())
        val snapshots = if (finalized.isNotEmpty()) {
            finalized.map { call ->
                RequestLog.CallSnapshot(
                    stableId = call.stableId,
                    providerId = call.providerId,
                    index = call.index,
                    name = call.name,
                    arguments = call.rawArguments,
                    state = call.argsState(cutOff),
                )
            }
        } else {
            toolCalls.map { call ->
                RequestLog.CallSnapshot(
                    stableId = call.id,
                    providerId = null,
                    index = null,
                    name = call.name,
                    arguments = call.arguments,
                    state = argsState(call.arguments, cutOff),
                )
            }
        }
        RequestLog.setParsedCalls(snapshots)

        return RoundData(
            content = parser.answerText(),
            reasoning = parser.reasoningText(),
            thinkingMs = thinkingMs,
            toolCalls = toolCalls,
            toolCallsJson = if (toolCalls.isEmpty()) null else encodeToolCalls(toolCalls),
            failure = failure,
            finishReason = lastFinishReason,
            cutOff = cutOff && toolCalls.isNotEmpty(),
        )
    }

    /** Returns true when every call failed because its arguments were empty or invalid. */
    private suspend fun executeTools(chatId: Long, tools: AgentTools, calls: List<ToolCall>): Boolean {
        var allArgsError = calls.isNotEmpty()
        val cachedResults = mutableMapOf<String, AgentTools.ToolResult>()
        for (call in calls) {
            val messageId = chatRepository.addToolMessage(
                chatId = chatId,
                callId = call.id,
                name = call.name,
                argsJson = call.arguments,
                status = "running",
                output = "",
            )
            val cacheKey = call.name + "\u0000" + call.arguments.trim()
            val cached = if (call.arguments.isNotBlank()) cachedResults[cacheKey] else null
            if (cached != null) {
                chatRepository.updateToolMessage(messageId, cached.output, cached.status)
                if (!cached.argsError) allArgsError = false
                continue
            }
            val latest = AtomicReference("")
            val done = AtomicBoolean(false)
            val updater = viewModelScope.launch(Dispatchers.IO) {
                while (!done.get()) {
                    val text = latest.get()
                    if (text.isNotEmpty()) {
                        runCatching { chatRepository.updateToolMessage(messageId, capOutput(text), "running") }
                    }
                    delay(100)
                }
            }
            try {
                val result = tools.executeFromJson(call.name, call.arguments) { output -> latest.set(output) }
                done.set(true)
                updater.join()
                chatRepository.updateToolMessage(messageId, result.output, result.status)
                if (!result.argsError) allArgsError = false
                if (call.arguments.isNotBlank()) cachedResults[cacheKey] = result
            } catch (ce: CancellationException) {
                done.set(true)
                withContext(NonCancellable) {
                    chatRepository.updateToolMessage(messageId, "Cancelled by user", "cancelled")
                }
                throw ce
            } catch (t: Exception) {
                Log.e(TAG, "Tool execution failed", t)
                done.set(true)
                allArgsError = false
                runCatching {
                    chatRepository.updateToolMessage(
                        messageId,
                        "Tool call failed: ${t.message ?: t.javaClass.simpleName}",
                        "error",
                    )
                }
                _turnNotice.value = "Tool call failed: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                done.set(true)
                updater.cancel()
            }
        }
        return allArgsError
    }

    private fun encodeToolCalls(calls: List<ToolCall>): String = buildJsonArray {
        calls.forEach { call ->
            addJsonObject {
                put("id", call.id)
                put("type", "function")
                putJsonObject("function") {
                    put("name", call.name)
                    put("arguments", call.arguments)
                }
            }
        }
    }.toString()

    private fun parseTextToolCalls(blocks: List<String>): List<ToolCall> {
        if (blocks.isEmpty()) return emptyList()
        val validTools = setOf("bash", "read", "write", "edit", "present_files")
        return blocks.mapNotNull { block ->
            val obj = runCatching {
                KnoxJson.parseToJsonElement(ToolCallAccumulator.stripJsonFences(block)) as? JsonObject
            }.getOrNull() ?: return@mapNotNull null
            val nameElement = obj["name"]
            val name = if (nameElement is JsonPrimitive && nameElement !is JsonNull) nameElement.content else null
            if (name == null || name !in validTools) return@mapNotNull null
            val argsElement = obj["arguments"]
            val arguments = when (argsElement) {
                null, is JsonNull -> "{}"
                is JsonPrimitive -> argsElement.content
                else -> argsElement.toString()
            }
            ToolCall(ToolCallAccumulator.generateCallId(), name, arguments)
        }
    }

    private fun argsState(raw: String, cutOff: Boolean): ToolArgsState {
        if (cutOff) return ToolArgsState.CUT_OFF
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ToolArgsState.EMPTY
        val element = runCatching {
            KnoxJson.parseToJsonElement(ToolCallAccumulator.stripJsonFences(trimmed))
        }.getOrNull()
        return if (element is JsonObject) ToolArgsState.VALID else ToolArgsState.INVALID
    }

    private suspend fun persistCutOffResults(chatId: Long, calls: List<ToolCall>) {
        calls.forEach { call ->
            chatRepository.addToolMessage(
                chatId = chatId,
                callId = call.id,
                name = call.name,
                argsJson = call.arguments,
                status = "error",
                output = CUT_OFF_MESSAGE,
            )
        }
    }

    private fun capOutput(text: String): String {
        if (text.length <= MAX_OUTPUT) return text
        val half = MAX_OUTPUT / 2
        return text.take(half) + "\n...[truncated]...\n" + text.takeLast(half)
    }

    private suspend fun persistAssistantPartial(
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
            if (_activeChatId.value == id) {
                streamJob?.cancel()
                _activeChatId.value = null
            }
            chatRepository.deleteChat(id)
        }
    }

    fun deleteChats(ids: List<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            if (_activeChatId.value in ids) {
                streamJob?.cancel()
                _activeChatId.value = null
            }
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

    fun setModelEffort(effort: com.knox.app.data.prefs.ModelEffort) {
        val current = settings.value
        if (current.activeProviderId <= 0L || current.activeModelId.isBlank()) return
        val key = "${current.activeProviderId}:${current.activeModelId}"
        viewModelScope.launch { settingsRepository.setModelEffort(key, effort) }
    }

    fun setModelSendThinking(mode: com.knox.app.data.prefs.ThinkingMode) {
        val current = settings.value
        if (current.activeProviderId <= 0L || current.activeModelId.isBlank()) return
        val key = "${current.activeProviderId}:${current.activeModelId}"
        viewModelScope.launch { settingsRepository.setModelSendThinking(key, mode) }
    }

    private companion object {
        const val TAG = "ChatViewModel"
        const val MAX_ROUNDS = 20
        const val MAX_OUTPUT = 20 * 1024
        const val CUT_OFF_MESSAGE =
            "Response was cut off (max tokens) before the arguments were complete."
    }
}
