package com.knox.app.vm

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.knox.app.data.context.ContextBreakdown
import com.knox.app.data.context.ContextEstimator
import com.knox.app.data.context.ContextUsage
import com.knox.app.data.db.ChatEntity
import com.knox.app.data.db.MessageEntity
import com.knox.app.data.db.MessageListRow
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.db.ProviderEntity
import com.knox.app.data.db.LocalModelEntity
import com.knox.app.data.db.Role
import com.knox.app.data.db.isCarrier
import com.knox.app.data.export.KnoxJson
import com.knox.app.data.export.StoredAttachment
import com.knox.app.data.export.attachments
import com.knox.app.data.local.EngineState
import com.knox.app.data.local.LlamaServerManager
import com.knox.app.data.local.LocalModelRepository
import com.knox.app.data.local.MemoryWarning
import com.knox.app.data.local.ToolsPolicy
import com.knox.app.data.prefs.AppSettings
import com.knox.app.data.prefs.ModelSetting
import com.knox.app.data.prefs.ToolsMode
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.data.remote.RequestLog
import com.knox.app.data.remote.StreamEvent
import com.knox.app.data.remote.ToolArgsState
import com.knox.app.data.remote.ToolCallAccumulator
import com.knox.app.data.remote.Usage
import com.knox.app.data.repo.ChatRepository
import com.knox.app.data.repo.ChatRequestParams
import com.knox.app.data.repo.ProviderRepository
import com.knox.app.data.ChatTitleGenerator
import com.knox.app.ide.IdeRunManager
import com.knox.app.data.repo.TurnFailure
import com.knox.app.tools.AgentTools
import com.knox.app.tools.BashExecutor
import com.knox.app.tools.WebFetchClient
import com.knox.app.tools.WebSearchClient
import com.knox.app.ui.chat.ChatRow
import com.knox.app.ui.chat.buildChatRows
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class StreamingState(
    val active: Boolean = false,
    val startedAt: Long = 0L,
    val answerStarted: Boolean = false,
    val thinkingMs: Long? = null,
    val loadingModel: String? = null,
    /** Waiting for the first real token of a request. */
    val connecting: Boolean = false,
    /** Pre-created assistant row that backs the active streaming snapshot. */
    val messageId: Long? = null,
    /** True once any reasoning/answer text has been emitted this round. */
    val hasOutput: Boolean = false,
)

/** Live summary text while a compaction is streaming. */
data class CompactionStream(
    val messageId: Long,
    val text: String,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val chatRepository: ChatRepository,
    private val providerRepository: ProviderRepository,
    private val settingsRepository: SettingsRepository,
    private val shell: BashExecutor,
    private val appScope: kotlinx.coroutines.CoroutineScope,
    private val webSearchClient: WebSearchClient,
    private val webFetchClient: WebFetchClient,
    private val localModelRepository: LocalModelRepository,
    private val llama: LlamaServerManager,
    private val titleGenerator: ChatTitleGenerator,
    private val ideRunManager: IdeRunManager? = null,
) : ViewModel() {

    val chats: StateFlow<List<ChatEntity>> = chatRepository.observeChats()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val providers: StateFlow<List<ProviderEntity>> = providerRepository.observeProviders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val enabledModels: StateFlow<List<ModelEntity>> = providerRepository.observeEnabledModels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val localModels: StateFlow<List<LocalModelEntity>> = localModelRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // A source that is turned off must not stay active.
        viewModelScope.launch {
            combine(
                settingsRepository.settings,
                providers,
                localModels,
            ) { current, providerList, localList ->
                Triple(current, providerList, localList)
            }.collect { (current, providerList, localList) ->
                if (current.activeModelId.isBlank()) return@collect
                val belongsToThirdParty = current.activeProviderId > 0L
                val belongsToLocal = current.activeProviderId == AppSettings.LOCAL_PROVIDER_ID &&
                    localList.any { it.id == current.activeModelId }
                if ((!current.thirdPartyEnabled && belongsToThirdParty) ||
                    (!current.localModelsEnabled && belongsToLocal)
                ) {
                    settingsRepository.setActiveModel(-1L, "")
                }
            }
        }
    }

    private val _activeChatId = MutableStateFlow<Long?>(null)
    val activeChatId: StateFlow<Long?> = _activeChatId.asStateFlow()

    /** Standalone project a brand-new chat will be bound to on first send. */
    private val _pendingProjectId = MutableStateFlow<Long?>(null)
    val pendingProjectId: StateFlow<Long?> = _pendingProjectId.asStateFlow()

    val messages: StateFlow<List<MessageListRow>> = _activeChatId
        .flatMapLatest { id ->
            if (id == null || id <= 0L) flowOf(emptyList()) else chatRepository.observeMessagesForUi(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _streaming = MutableStateFlow(StreamingState())
    val streaming: StateFlow<StreamingState> = _streaming.asStateFlow()

    /** Text snapshot of the active streaming message, published at most every 80 ms. */
    private val _streamingSnapshot = MutableStateFlow(StreamingSnapshot())
    val streamingSnapshot: StateFlow<StreamingSnapshot> = _streamingSnapshot.asStateFlow()
    private val streamingSnapshotLock = Any()

    /**
     * Overlay guard: for the same message the live snapshot only moves
     * forward (version and text length); a stale shorter copy is ignored.
     * Clearing (messageId null) is always applied.
     */
    private fun publishStreamingSnapshot(snapshot: StreamingSnapshot) {
        synchronized(streamingSnapshotLock) {
            val current = _streamingSnapshot.value
            val id = snapshot.messageId
            if (id != null && id == current.messageId) {
                if (snapshot.version < current.version) return
                if (snapshot.reasoning.length < current.reasoning.length ||
                    snapshot.answer.length < current.answer.length
                ) {
                    return
                }
            }
            _streamingSnapshot.value = snapshot
        }
    }

    /** The one live activity indicator of the turn (never persisted). */
    /** The open/closed state of the drop-downs in the chat. */
    val expansions = ExpandedStateHolder()

    private val _turnActivity = MutableStateFlow<TurnActivity>(TurnActivity.Idle)
    val turnActivity: StateFlow<TurnActivity> = _turnActivity.asStateFlow()

    /**
     * Tool calls whose arguments are still streaming (or that are handed off to
     * their stored running row). Only a short preview is kept here.
     */
    private val _liveTools = MutableStateFlow<List<LiveToolUi>>(emptyList())
    val liveTools: StateFlow<List<LiveToolUi>> = _liveTools.asStateFlow()

    /** True when an active answer pause is long enough to show a quiet hint. */
    private val _stalled = MutableStateFlow(false)
    val stalled: StateFlow<Boolean> = _stalled.asStateFlow()

    private var lastLivePreviewAt = 0L

    /** Immutable render rows mapped once off the main thread. */
    val chatRows: StateFlow<List<ChatRow>> = combine(
        messages,
        streaming.map { if (it.active) it.messageId else null }.distinctUntilChanged(),
    ) { list, hiddenId ->
        list to hiddenId
    }.mapLatest { (list, hiddenId) ->
        withContext(Dispatchers.Default) { buildChatRows(list, hiddenId) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Whether anything remains after the last completed compaction. */
    val hasSomethingToCompact: StateFlow<Boolean> = messages.map { list ->
        val lastCompactionIndex = list.lastOrNull {
            it.kind == "compaction" && it.compactionState == "done"
        }?.orderIndex ?: -1
        list.any { message ->
            message.orderIndex > lastCompactionIndex &&
                message.kind != "compaction" &&
                message.roleEnum != Role.SYSTEM &&
                !message.isCarrier()
        }
    }.flowOn(Dispatchers.Default).distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _modelSettingsOpen = MutableStateFlow(false)

    fun setModelSettingsOpen(open: Boolean) {
        _modelSettingsOpen.value = open
    }

    /** Persists the active streamed text immediately (called when the app goes to background). */
    fun persistStreamingNow() {
        val session = activeSession ?: return
        appScope.launch(Dispatchers.IO) {
            withContext(NonCancellable) {
                runCatching { persistSessionProgress(session) }
            }
        }
    }

    private val _compactionStream = MutableStateFlow<CompactionStream?>(null)
    val compactionStream: StateFlow<CompactionStream?> = _compactionStream.asStateFlow()

    /**
     * True while a turn is running: connecting, streaming the answer, a tool
     * preparing or running, or a compaction in progress. The chat list only
     * follows the content while this is true, so a finished chat never scrolls
     * by itself.
     */
    val isTurnActive: StateFlow<Boolean> = combine(
        streaming,
        turnActivity,
        compactionStream,
    ) { state, activity, compaction ->
        state.active ||
            state.connecting ||
            activity is TurnActivity.Connecting ||
            activity is TurnActivity.PreparingTool ||
            activity is TurnActivity.RunningTool ||
            compaction != null
    }.distinctUntilChanged().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        false,
    )

    private val _activeCompactionId = MutableStateFlow<Long?>(null)
    val activeCompactionId: StateFlow<Long?> = _activeCompactionId.asStateFlow()

    private val _memoryWarning = MutableStateFlow<MemoryWarning?>(null)
    val memoryWarning: StateFlow<MemoryWarning?> = _memoryWarning.asStateFlow()
    private var pendingSend: Pair<String, List<StoredAttachment>>? = null

    private data class ContextTick(
        val inputs: ContextInputs,
        val streamingActive: Boolean,
        val sheetOpen: Boolean,
    )

    /** Current context-window use, computed off the main thread. */
    val contextUsage: StateFlow<ContextUsage?> = run {
        // Minimum interval between estimates; updated only inside mapLatest.
        var lastEmit = 0L
        combine(
            combine(messages, settings, enabledModels, localModels) { list, current, modelList, localList ->
                ContextInputs(list, current, modelList, localList)
            },
            streaming,
            _modelSettingsOpen,
        ) { inputs, stream, sheetOpen ->
            ContextTick(inputs, stream.active, sheetOpen)
        }
            .filter { tick ->
                // During streaming recompute only while Model Settings is open.
                !(tick.streamingActive && !tick.sheetOpen)
            }
            .mapLatest { tick ->
                // At most one estimate per period. A newer tick restarts the wait,
                // so intermediate inputs are dropped rather than queued.
                val period = if (tick.streamingActive) 1_000L else 300L
                val wait = (lastEmit + period - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                if (wait > 0L) delay(wait)
                lastEmit = SystemClock.elapsedRealtime()
                computeContextUsage(tick)
            }
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    /** Diagnostics for a failing estimate; log once until a computation succeeds. */
    @Volatile private var contextUsageFailureLogged = false

    /**
     * Maps one context tick to a usage estimate. Runs on Dispatchers.Default via
     * `flowOn` and returns a value; it never emits into another flow's collector.
     * An estimator failure is logged once and shown as an unknown length instead
     * of crashing the app.
     */
    private suspend fun computeContextUsage(tick: ContextTick): ContextUsage? {
        val (list, current, modelList, localList) = tick.inputs
        if (list.isEmpty() || !current.hasActiveModel) return null
        return try {
            val activeLocal = localList.firstOrNull {
                current.activeProviderId == AppSettings.LOCAL_PROVIDER_ID && it.id == current.activeModelId
            }
            val provider = if (activeLocal != null) {
                localProvider(activeLocal)
            } else {
                providers.value.firstOrNull { it.id == current.activeProviderId } ?: return null
            }
            val model = modelList.firstOrNull {
                it.providerId == provider.id && it.modelId == current.activeModelId
            }
            val setting = current.settingFor(provider.id, current.activeModelId)
            val params = buildParams(provider, model, activeLocal, setting, enableTools = true) ?: return null
            val body = chatRepository.buildDryRunBodyForUi(list, params)
            buildContextUsage(
                list,
                body,
                model,
                setting.contextOverride,
                activeLocal?.nCtx?.toLong(),
            ).also { contextUsageFailureLogged = false }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Exception) {
            if (!contextUsageFailureLogged) {
                contextUsageFailureLogged = true
                Log.e(TAG, "Could not estimate context usage", t)
            }
            null
        }
    }

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val searchResults: StateFlow<List<ChatEntity>> = _searchQuery
        .flatMapLatest { query -> chatRepository.observeChatsFiltered(query.trim()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private data class ContextInputs(
        val messages: List<MessageListRow>,
        val settings: AppSettings,
        val models: List<ModelEntity>,
        val localModels: List<LocalModelEntity>,
    )

    private var streamJob: Job? = null
    private var compactionJob: Job? = null
    @Volatile private var activeSession: StreamingSession? = null
    private val streamingPersistMutex = Mutex()
    private val persistVersions = ConcurrentHashMap<Long, Long>()
    private var starting = false
    /** Counts the turns, so a deferred chat title knows whether a new one started. */
    private var turnToken = 0L
    /** Set only by [stop] so navigation cancellations never write a notice. */
    private var stopRequested = false
    private var stoppedToolName: String? = null

    fun selectChat(id: Long?) {
        streamJob?.cancel()
        compactionJob?.cancel()
        _activeChatId.value = if (id != null && id > 0L) id else null
        _pendingProjectId.value = null
        resetTurnUi()
    }

    fun newChat() {
        streamJob?.cancel()
        compactionJob?.cancel()
        _activeChatId.value = null
        _pendingProjectId.value = null
        resetTurnUi()
    }

    /** Starts a new empty chat that will be created inside [projectId] on first send. */
    fun newChatForProject(projectId: Long) {
        streamJob?.cancel()
        compactionJob?.cancel()
        _activeChatId.value = null
        _pendingProjectId.value = projectId
        resetTurnUi()
    }

    fun clearPendingProject() {
        _pendingProjectId.value = null
    }

    private fun resetTurnUi() {
        _turnActivity.value = TurnActivity.Idle
        _stalled.value = false
        _liveTools.value = emptyList()
        lastLivePreviewAt = 0L
    }

    /** Stop: preparing/running rows become quiet cancelled rows, skeletons go. */
    private fun cancelLiveTools() {
        _liveTools.update { list ->
            list.map { tool ->
                if (tool.cancelled) tool else tool.copy(
                    status = "cancelled",
                    startedAt = 0L,
                    skeletonPaths = emptyList(),
                )
            }
        }
    }

    private fun buildLiveTool(
        callId: String,
        name: String,
        rawArguments: String,
        status: String,
        startedAt: Long,
        argChars: Int = rawArguments.length,
    ): LiveToolUi {
        val hasPath = name == "write" || name == "edit" || name == "read"
        val preview = when (name) {
            "bash" -> partialToolCommand(rawArguments)
            "web_search" -> partialSearchQuery(rawArguments)
            "web_fetch" -> partialFetchUrl(rawArguments)
            "write", "edit", "read", "present_files", "" -> ""
            else -> rawArguments.replace('\n', ' ').trim().take(300)
        }
        return LiveToolUi(
            callId = callId,
            name = name,
            status = status,
            path = if (hasPath) partialToolPath(rawArguments) else null,
            argChars = argChars,
            preview = preview,
            startedAt = startedAt,
            skeletonPaths = if (name == "present_files") partialPresentPaths(rawArguments) else emptyList(),
        )
    }

    /**
     * Publishes streams of tool arguments at most once every 200 ms. Only a
     * path, a character count or a short preview reaches the UI; a write/edit
     * body is never rendered while it streams.
     */
    private fun publishLivePreviews(accumulator: ToolCallAccumulator, force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastLivePreviewAt < 200L) return
        lastLivePreviewAt = now
        val previews = accumulator.previewCalls()
        if (previews.isEmpty()) return
        val previous = _liveTools.value.associateBy { it.callId }
        val items = previews.map { call ->
            val old = previous[call.stableId]
            buildLiveTool(
                callId = call.stableId,
                name = call.name,
                rawArguments = call.rawArguments,
                status = old?.status ?: "preparing",
                startedAt = old?.startedAt ?: 0L,
                argChars = call.argChars,
            )
        }
        _liveTools.value = items
        if (_turnActivity.value is TurnActivity.RunningTool) return
        val active = items.lastOrNull { it.name.isNotBlank() } ?: items.last()
        _turnActivity.value = TurnActivity.PreparingTool(active.callId, active.displayName)
    }

    /** Running is set before any suspend DB/tool work, so the row never blinks out. */
    private fun markLiveRunning(call: ToolCall, startedAt: Long) {
        val item = buildLiveTool(call.id, call.name, call.arguments, "running", startedAt)
        _liveTools.update { list ->
            // Only the call that is starting now may animate. A finished
            // previous call is already represented by its stored row.
            val withoutOtherRunning = list.filter { it.callId == call.id || it.status != "running" }
            if (withoutOtherRunning.any { it.callId == call.id }) {
                withoutOtherRunning.map { if (it.callId == call.id) item else it }
            } else {
                withoutOtherRunning + item
            }
        }
        _turnActivity.value = TurnActivity.RunningTool(call.id, call.name, startedAt)
    }

    /**
     * Sends a message. Returns true when the message was accepted (stored, or
     * waiting for the memory warning to be confirmed); false when it was
     * rejected, so the composer keeps the text the user typed.
     */
    fun send(text: String, attachments: List<StoredAttachment>): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachments.isEmpty()) return false
        if (_streaming.value.active || compactionJob?.isActive == true) return false
        if (!settings.value.hasActiveModel) {
            viewModelScope.launch {
                _activeChatId.value?.takeIf { it > 0L }?.let { id ->
                    chatRepository.addErrorMessage(
                        id,
                        TurnFailure("unknown", "Select a model before sending.", ""),
                    )
                }
            }
            return false
        }
        val local = activeLocalModel()
        if (local != null) {
            val warning = llama.memoryWarning(local)
            if (warning != null && !llama.isRunningModel(local.id)) {
                pendingSend = trimmed to attachments
                _memoryWarning.value = warning
                return true
            }
        }
        startConversation(trimmed, attachments, editFromIndex = null)
        return true
    }

    fun loadAnyway() {
        val pending = pendingSend ?: return
        pendingSend = null
        _memoryWarning.value = null
        startConversation(pending.first, pending.second, editFromIndex = null)
    }

    fun dismissMemoryWarning() {
        pendingSend = null
        _memoryWarning.value = null
    }

    fun editAndRegenerate(
        orderIndex: Int,
        attachments: List<StoredAttachment>,
        newText: String,
    ) {
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) return
        if (!settings.value.hasActiveModel) return
        startConversation(trimmed, attachments, editFromIndex = orderIndex)
    }

    private fun startConversation(
        text: String,
        attachments: List<StoredAttachment>,
        editFromIndex: Int?,
    ) {
        if (starting || streamJob?.isActive == true) return
        starting = true
        turnToken++

        // Persist on IO in viewModelScope so the chat survives navigation and Stop.
        viewModelScope.launch(Dispatchers.IO) {
            var newChatId: Long? = null
            val chatId = try {
                val existingId = _activeChatId.value?.takeIf { it > 0L }
                if (existingId != null) {
                    if (editFromIndex != null) chatRepository.truncateFrom(existingId, editFromIndex)
                    chatRepository.addUserMessage(existingId, text, attachments)
                    existingId
                } else {
                    // 1) insert the chat first, 2) set the active id, 3) insert the message.
                    val projectId = _pendingProjectId.value
                    val newId = chatRepository.createChatWithTitle(
                        ChatRepository.temporaryTitle(text),
                        projectId,
                    )
                    _pendingProjectId.value = null
                    _activeChatId.value = newId
                    chatRepository.addUserMessage(newId, text, attachments)
                    newChatId = newId
                    newId
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                Log.e(TAG, "Could not start conversation", t)
                starting = false
                return@launch
            }

            starting = false
            // Only a new chat is named after its first message.
            newChatId?.let { requestChatTitle(it, text, attachments) }
            startStreaming(chatId)
        }
    }

    /**
     * Asks the model for a title. The temporary title stays until the answer
     * arrives, and a rename by the user always wins.
     */
    private fun requestChatTitle(
        chatId: Long,
        text: String,
        attachments: List<StoredAttachment>,
    ) {
        val current = settings.value
        if (!current.hasActiveModel) return
        val local = activeLocalModel()
        val provider = if (local != null) {
            localProvider(local)
        } else {
            providers.value.firstOrNull { it.id == current.activeProviderId }
        } ?: return
        if (current.activeModelId.isBlank()) return
        titleGenerator.onFirstMessage(
            ChatTitleGenerator.Request(
                chatId = chatId,
                text = text,
                attachmentNames = attachments.map { it.name }.filter { it.isNotBlank() },
                provider = provider,
                modelId = if (local != null) local.id else current.activeModelId,
                localModel = local,
                turnToken = turnToken,
            ),
        )
    }

    private fun startStreaming(chatId: Long) {
        streamJob?.cancel()
        stopRequested = false
        stoppedToolName = null
        resetTurnUi()
        streamJob = viewModelScope.launch { runAssistant(chatId) }
    }

    fun stop() {
        // Stop during compaction keeps its old behavior: the partial summary is
        // deleted and nothing is shown.
        val compaction = compactionJob
        if (compaction?.isActive == true) {
            compaction.cancel()
            return
        }
        val job = streamJob
        // A tap after the turn finished (or a second tap) does nothing.
        if (job == null || !job.isActive || stopRequested) return
        stopRequested = true
        _streaming.value = _streaming.value.copy(connecting = false)
        _stalled.value = false
        _turnActivity.value = TurnActivity.Idle
        cancelLiveTools()
        job.cancel()
    }

    private data class ToolCall(val id: String, val name: String, val arguments: String)

    private data class RoundData(
        val messageId: Long,
        val content: String,
        val reasoning: String,
        val thinkingMs: Long?,
        val toolCalls: List<ToolCall>,
        val toolCallsJson: String?,
        val failure: TurnFailure?,
        val finishReason: String?,
        val cutOff: Boolean,
        val usage: Usage?,
        val toolsUnsupported: Boolean,
    )

    private data class ToolRunResult(
        val allArgsFailed: Boolean,
        val failure: TurnFailure?,
    )

    private suspend fun runAssistant(chatId: Long) {
        val current = settings.value
        val local = activeLocalModel()
        val provider = if (local != null) {
            localProvider(local)
        } else {
            providers.value.firstOrNull { it.id == current.activeProviderId }
        }
        if (provider == null || current.activeModelId.isBlank()) {
            chatRepository.addErrorMessage(chatId, TurnFailure("unknown", "Select a model before sending.", ""))
            _streaming.value = StreamingState()
            return
        }
        val model = enabledModels.value.firstOrNull {
            it.providerId == provider.id && it.modelId == current.activeModelId
        }
        val modelSetting = current.settingFor(provider.id, current.activeModelId)
        val params = buildParams(provider, model, local, modelSetting, enableTools = true)
            ?: run {
                chatRepository.addErrorMessage(chatId, TurnFailure("unknown", "Select a model before sending.", ""))
                _streaming.value = StreamingState()
                return
            }
        val workspace = chatRepository.workspaceFor(chatId)
        if (workspace == null) {
            chatRepository.addErrorMessage(
                chatId,
                TurnFailure("unknown", "Could not create the chat workspace.", ""),
            )
            _streaming.value = StreamingState()
            return
        }
        val tools = AgentTools(chatId, workspace, shell, KnoxJson, webSearchClient, webFetchClient)

        RequestLog.beginTurn()
        var rounds = 0
        var completed = false
        var turnSucceeded = false
        var cancelledUnexpectedly = false
        var turnError: Throwable? = null
        var argumentFailureStreak = 0
        var finalState = RequestLog.TurnState.FINISHED
        var lastAssistantId: Long? = null
        try {
            while (rounds < MAX_ROUNDS) {
                rounds++
                val round = streamRound(chatId, params.copy(allowToolsFallback = rounds == 1), rounds)
                if (round.failure != null) {
                    val id = round.messageId
                    chatRepository.setMessageError(id, round.failure)
                    finalState = RequestLog.TurnState.FAILED
                    break
                }
                val empty = round.content.isBlank() && round.reasoning.isBlank() && round.toolCalls.isEmpty()
                val messageId = round.messageId
                lastAssistantId = messageId

                if (empty) {
                    chatRepository.setMessageError(messageId, TurnFailure("empty", "", ""))
                    completed = true
                    break
                }
                if (round.toolsUnsupported) {
                    chatRepository.setMessageError(messageId, TurnFailure("tools_unsupported", "", ""))
                }

                if (round.toolCalls.isEmpty()) {
                    if (round.finishReason == "length") {
                        chatRepository.setMessageError(messageId, TurnFailure("max_tokens", "", ""))
                    } else if (rounds == 1 && !params.toolsDisabledReason.isNullOrBlank()) {
                        chatRepository.setMessageError(
                            messageId,
                            TurnFailure("tools_disabled", "", ""),
                        )
                    }
                    completed = true
                    turnSucceeded = true
                    break
                }
                if (round.cutOff) {
                    persistCutOffResults(chatId, round.toolCalls)
                    chatRepository.setMessageError(messageId, TurnFailure("max_tokens", "", ""))
                    completed = true
                    break
                }

                // Keep streaming for the whole turn; clear only the round's text.
                _streaming.value = StreamingState(active = true)
                val toolResult = executeTools(chatId, tools, round.toolCalls)
                argumentFailureStreak = if (toolResult.allArgsFailed) argumentFailureStreak + 1 else 0
                if (argumentFailureStreak >= 2) {
                    chatRepository.setMessageError(messageId, TurnFailure("tool_args", "", ""))
                    break
                }
                toolResult.failure?.let { chatRepository.setMessageError(messageId, it) }
            }
            if (!completed && rounds >= MAX_ROUNDS) {
                val id = lastAssistantId
                if (id != null) {
                    chatRepository.setMessageError(id, TurnFailure("round_cap", "", ""))
                } else {
                    chatRepository.addErrorMessage(chatId, TurnFailure("round_cap", "", ""))
                }
            }
        } catch (ce: CancellationException) {
            finalState = RequestLog.TurnState.STOPPED
            if (stopRequested) {
                withContext(NonCancellable) {
                    runCatching { completeInterruptedTurn(chatId) }
                }
                RequestLog.noteStoppedByUser(rounds.coerceAtLeast(1))
            } else {
                // Something other than the Stop button ended the turn.
                cancelledUnexpectedly = true
                turnError = ce
            }
            throw ce
        } catch (t: Exception) {
            Log.e(TAG, "Assistant loop failed", t)
            finalState = RequestLog.TurnState.FAILED
            turnError = t
            runCatching {
                chatRepository.addErrorMessage(chatId, chatRepository.describeFailure(params, t))
            }
        } finally {
            // The finalizer always runs, also when the turn was cancelled.
            withContext(NonCancellable) {
                finalizeTurn(chatId, cancelledUnexpectedly, turnError)
            }
            if (turnSucceeded) titleGenerator.onTurnFinished(chatId, turnToken)
            RequestLog.finishTurn(finalState)
            publishStreamingSnapshot(StreamingSnapshot())
            _streaming.value = StreamingState()
            _stalled.value = false
            _turnActivity.value = TurnActivity.Idle
            // Stop keeps its cancelled in-memory rows until the next turn so a
            // never-started preparing call still explains itself.
            _liveTools.update { list -> list.filter { it.cancelled } }
            stopRequested = false
            stoppedToolName = null
        }
    }

    /**
     * Ends a turn. It flushes what the buffer still holds, makes sure the turn
     * shows something and never swallows a cancellation: the caller rethrows
     * it after this ran.
     */
    private suspend fun finalizeTurn(
        chatId: Long,
        cancelledUnexpectedly: Boolean,
        error: Throwable?,
    ) {
        // The buffer of a round that never reached its final write.
        val session = activeSession
        if (session != null) {
            runCatching { persistSessionProgress(session) }
            runCatching { session.close() }
            activeSession = null
        }
        val kind = if (cancelledUnexpectedly) "ended_unexpectedly" else "empty"
        val message = if (cancelledUnexpectedly) {
            "The response ended unexpectedly."
        } else {
            "The model returned an empty response."
        }
        val details = error?.let { cause ->
            val text = cause.message.orEmpty().take(240)
            if (text.isBlank()) cause.javaClass.simpleName else "${cause.javaClass.simpleName}: $text"
        }
        val written = runCatching {
            chatRepository.ensureTurnHasNotice(chatId, kind, message, details)
        }.getOrDefault(false)
        if (written) {
            Log.w(TAG, "The turn ended without a visible answer; a notice was written")
        }
    }

    /**
     * Records the interruption on the last assistant row of the current turn,
     * or on a new empty carrier when the turn has no assistant row yet or the
     * last row is a tool result. Runs inside NonCancellable.
     */
    private suspend fun completeInterruptedTurn(chatId: Long) {
        val all = chatRepository.getMessages(chatId)
        val lastUser = all.indexOfLast { it.roleEnum == Role.USER }
        val turn = if (lastUser >= 0) all.drop(lastUser + 1) else all
        if (turn.isEmpty()) return
        // Only one interruption per turn.
        if (turn.any { it.errorKind == "interrupted" && it.errorDetails.isNullOrBlank() }) return

        // Calls that were emitted but never started have no row yet. Give each
        // a cancelled row so no tool row can keep spinning after the stop.
        turn.filter { it.roleEnum == Role.TOOL && it.toolStatus == "running" }
            .forEach { tool ->
                chatRepository.updateToolMessage(
                    tool.id,
                    "Cancelled by user",
                    "cancelled",
                )
            }
        val toolCallIds = turn.filter { it.roleEnum == Role.TOOL }
            .mapNotNull { it.toolCallId }
            .toSet()
        turn.filter { it.roleEnum == Role.ASSISTANT && !it.toolCallsJson.isNullOrBlank() }
            .forEach { assistant ->
                parseStoredToolCalls(assistant.toolCallsJson).forEach { call ->
                    if (call.id !in toolCallIds) {
                        chatRepository.addToolMessage(
                            chatId = chatId,
                            callId = call.id,
                            name = call.name,
                            argsJson = call.arguments,
                            status = "cancelled",
                            output = "Cancelled by user",
                        )
                    }
                }
            }

        val message = when (stoppedToolName) {
            null -> null
            "bash" -> "The running command was stopped. Files it already changed are kept."
            else -> "The running tool was stopped."
        }
        val last = chatRepository.getMessages(chatId).lastOrNull() ?: return
        if (last.roleEnum == Role.ASSISTANT && last.kind == null) {
            chatRepository.setInterruption(last.id, message)
        } else {
            chatRepository.addInterruptedMessage(chatId, message)
        }
    }

    private fun parseStoredToolCalls(text: String?): List<ToolCall> {
        if (text.isNullOrBlank()) return emptyList()
        val array = runCatching { KnoxJson.parseToJsonElement(text) as? JsonArray }.getOrNull()
            ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = (obj["id"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
                ?: return@mapNotNull null
            val function = obj["function"] as? JsonObject
            val name = (function?.get("name") as? JsonPrimitive)
                ?.takeIf { it !is JsonNull }?.content.orEmpty()
            val arguments = (function?.get("arguments") as? JsonPrimitive)
                ?.takeIf { it !is JsonNull }?.content.orEmpty()
            ToolCall(id, name, arguments)
        }
    }

    private suspend fun persistSessionProgress(session: StreamingSession) {
        streamingPersistMutex.withLock {
            if (session.isClosed()) return
            val persist = session.pendingPersist() ?: return
            // One writer per message: an older buffer version never wins.
            val written = persistVersions[session.messageId] ?: 0L
            if (persist.version < written) return
            persistVersions[session.messageId] = persist.version
            chatRepository.persistStreamingProgress(
                id = session.messageId,
                content = persist.content,
                contentChanged = persist.contentChanged,
                reasoning = persist.reasoning,
                reasoningChanged = persist.reasoningChanged,
                thinkingMs = persist.thinkingMs,
                thinkingChanged = persist.thinkingChanged,
            )
        }
    }

    private suspend fun finalizeRow(
        session: StreamingSession,
        final: StreamingFinal,
        toolCallsJson: String?,
        usage: Usage?,
    ) {
        streamingPersistMutex.withLock {
            chatRepository.finalizeAssistantRow(
                id = session.messageId,
                content = final.content,
                reasoning = final.reasoning,
                thinkingMs = final.thinkingMs,
                toolCallsJson = toolCallsJson,
                usage = usage,
            )
            session.close()
        }
        activeSession = null
    }

    private suspend fun streamRound(
        chatId: Long,
        params: ChatRequestParams,
        roundNumber: Int,
    ): RoundData = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        RequestLog.beginRound(roundNumber)
        resetTurnUi()
        val loadingModel = params.localModel
            ?.takeIf { !llama.isRunningModel(it.id) }
            ?.displayName
        _turnActivity.value = TurnActivity.Connecting(
            loadingModel?.let { "Loading $it..." } ?: "Loading...",
        )
        val messageId = chatRepository.addAssistantMessage(
            chatId = chatId,
            content = "",
            reasoning = null,
            thinkingMs = null,
        )
        val session = StreamingSession(messageId, startedAt)
        activeSession = session
        publishStreamingSnapshot(StreamingSnapshot(messageId = messageId))
        _streaming.value = StreamingState(
            active = true,
            startedAt = startedAt,
            loadingModel = loadingModel,
            connecting = true,
            messageId = messageId,
        )

        var sawSignal = false
        var hasOutput = false
        var answerStarted = false
        var lastFinishReason: String? = null
        var failure: TurnFailure? = null
        var usage: Usage? = null
        var toolsUnsupported = false
        val accumulator = ToolCallAccumulator()

        val flusher = launch(Dispatchers.Default) {
            var published = -1L
            while (isActive) {
                val snapshot = session.snapshotIfNewer(published)
                if (snapshot != null) {
                    published = snapshot.version
                    publishStreamingSnapshot(snapshot)
                }
                delay(80)
            }
        }
        val writer = launch(Dispatchers.IO) {
            while (isActive) {
                delay(1_000)
                runCatching { persistSessionProgress(session) }
            }
        }
        // A quiet hint only when nothing else on screen is animating and the
        // provider has sent no event for 1.5 s.
        val stallJob = launch(Dispatchers.Default) {
            while (isActive) {
                delay(250)
                val waiting = _streaming.value.active &&
                    !_streaming.value.connecting &&
                    _turnActivity.value is TurnActivity.Idle &&
                    System.currentTimeMillis() - session.lastEventAtValue > 1_500L
                _stalled.value = waiting
            }
        }

        try {
            chatRepository.streamReply(chatId, params).collect { event ->
                session.touch()
                _stalled.value = false
                when (event) {
                    is StreamEvent.Delta -> {
                        val signal = !event.reasoning.isNullOrEmpty() ||
                            !event.content.isNullOrEmpty() ||
                            event.toolCalls.isNotEmpty()
                        if (signal && !sawSignal) {
                            sawSignal = true
                            _streaming.update { if (it.connecting) it.copy(connecting = false) else it }
                        }
                        event.reasoning?.takeIf { it.isNotEmpty() }?.let { delta ->
                            val flipped = session.addReasoningDelta(delta)
                            if (flipped && !hasOutput) {
                                hasOutput = true
                                _streaming.update { it.copy(hasOutput = true) }
                            }
                        }
                        event.content?.takeIf { it.isNotEmpty() }?.let { delta ->
                            val flipped = session.addContentDelta(delta)
                            if (!answerStarted && session.answerStartedFlag) {
                                answerStarted = true
                                val ms = session.thinkingMsValue
                                _streaming.update { it.copy(answerStarted = true, thinkingMs = ms) }
                            }
                            if (flipped && !hasOutput) {
                                hasOutput = true
                                _streaming.update { it.copy(hasOutput = true) }
                            }
                        }
                        event.finishReason?.let { lastFinishReason = it }
                        event.usage?.let {
                            usage = it
                            RequestLog.noteUsage(it)
                        }
                        if (event.toolCalls.isNotEmpty()) {
                            event.toolCalls.forEach { accumulator.accept(it) }
                            publishLivePreviews(
                                accumulator,
                                force = _liveTools.value.isEmpty(),
                            )
                        } else if (signal && _liveTools.value.isEmpty() &&
                            _turnActivity.value is TurnActivity.Connecting
                        ) {
                            _turnActivity.value = TurnActivity.Idle
                        }
                    }

                    StreamEvent.Completed -> Unit

                    StreamEvent.ToolsUnsupported -> {
                        toolsUnsupported = true
                    }
                }
            }
        } catch (ce: CancellationException) {
            session.finish()
            flusher.cancel()
            writer.cancel()
            stallJob.cancel()
            withContext(NonCancellable) {
                runCatching { flusher.join() }
                runCatching { writer.join() }
                runCatching { stallJob.join() }
                val final = session.finish()
                runCatching { finalizeRow(session, final, toolCallsJson = null, usage = usage) }
                activeSession = null
            }
            publishStreamingSnapshot(StreamingSnapshot())
            _streaming.value = StreamingState()
            _stalled.value = false
            _turnActivity.value = TurnActivity.Idle
            throw ce
        } catch (t: Exception) {
            Log.e(TAG, "Stream round failed", t)
            failure = chatRepository.describeFailure(params, t)
        }

        session.finish()
        flusher.cancel()
        writer.cancel()
        stallJob.cancel()
        runCatching { flusher.join() }
        runCatching { writer.join() }
        runCatching { stallJob.join() }
        _stalled.value = false
        if (accumulator.previewCalls().isNotEmpty()) publishLivePreviews(accumulator, force = true)
        val final = session.finish()
        val finalized = accumulator.finalize()
        if (accumulator.droppedWithoutName.isNotEmpty()) {
            Log.w(TAG, "Dropped tool calls without a name: " + accumulator.droppedWithoutName.joinToString())
        }
        val cutOff = lastFinishReason == "length"
        val nativeCalls = finalized.map { call ->
            ToolCall(call.stableId, call.name, call.rawArguments)
        }
        val toolCalls = if (nativeCalls.isNotEmpty()) {
            nativeCalls
        } else {
            parseTextToolCalls(session.toolCallBlocks())
        }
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
        val toolCallsJson = if (toolCalls.isEmpty()) null else encodeToolCalls(toolCalls)
        withContext(NonCancellable) {
            finalizeRow(session, final, toolCallsJson, usage)
        }
        // Keep the turn active while tools run; only this round's text is
        // cleared. Clear the overlay before exposing the stored DB row so a
        // shorter partial copy can never replace the live snapshot.
        publishStreamingSnapshot(StreamingSnapshot())
        _streaming.value = StreamingState(active = true)
        if (toolCalls.isNotEmpty()) {
            val previous = _liveTools.value.associateBy { it.callId }
            _liveTools.value = toolCalls.map { call ->
                val old = previous[call.id]
                buildLiveTool(
                    callId = call.id,
                    name = call.name,
                    rawArguments = call.arguments,
                    status = old?.status ?: "preparing",
                    startedAt = old?.startedAt ?: 0L,
                )
            }
            if (_turnActivity.value !is TurnActivity.RunningTool) {
                val first = toolCalls.first()
                _turnActivity.value = TurnActivity.PreparingTool(
                    first.id,
                    first.name.ifBlank { "tool" },
                )
            }
        } else {
            _liveTools.value = emptyList()
            _turnActivity.value = TurnActivity.Idle
        }

        RoundData(
            messageId = messageId,
            content = final.content,
            reasoning = final.reasoning.orEmpty(),
            thinkingMs = final.thinkingMs,
            toolCalls = toolCalls,
            toolCallsJson = toolCallsJson,
            failure = failure,
            finishReason = lastFinishReason,
            cutOff = cutOff && toolCalls.isNotEmpty(),
            usage = usage,
            toolsUnsupported = toolsUnsupported,
        )
    }

    /** Returns whether every call failed on arguments, plus any hard tool failure. */
    private suspend fun executeTools(chatId: Long, tools: AgentTools, calls: List<ToolCall>): ToolRunResult {
        var allArgsError = calls.isNotEmpty()
        var failure: TurnFailure? = null
        val cachedResults = mutableMapOf<String, AgentTools.ToolResult>()
        for (call in calls) {
            // The phase changes before the first suspend call so the preparing
            // row is replaced by its running row without a frame of nothing.
            val startedAt = SystemClock.elapsedRealtime()
            markLiveRunning(call, startedAt)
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
                chatRepository.updateToolMessage(messageId, cached.output, cached.status, cached.meta)
                if (!cached.argsError) allArgsError = false
                continue
            }
            val latest = AtomicReference("")
            val done = AtomicBoolean(false)
            val updater = viewModelScope.launch(Dispatchers.IO) {
                var lastWritten = ""
                while (!done.get()) {
                    delay(1_000)
                    val text = latest.get()
                    if (text.isNotEmpty() && text != lastWritten) {
                        lastWritten = text
                        runCatching { chatRepository.updateToolMessage(messageId, capOutput(text), "running") }
                    }
                }
            }
            try {
                val result = tools.executeFromJson(call.name, call.arguments) { output -> latest.set(output) }
                done.set(true)
                updater.join()
                stoppedToolName = null
                chatRepository.updateToolMessage(messageId, result.output, result.status, result.meta)
                if (!result.argsError) allArgsError = false
                if (call.arguments.isNotBlank()) cachedResults[cacheKey] = result
            } catch (ce: CancellationException) {
                // Stop the progress writer before writing the final status, so
                // a late 100 ms update can never put the row back to running.
                done.set(true)
                stoppedToolName = call.name
                withContext(NonCancellable) {
                    runCatching {
                        updater.cancel()
                        updater.join()
                    }
                    runCatching {
                        chatRepository.updateToolMessage(messageId, "Cancelled by user", "cancelled")
                    }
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
                failure = TurnFailure(
                    "tool_failed",
                    t.message ?: t.javaClass.simpleName,
                    "",
                )
            } finally {
                done.set(true)
                updater.cancel()
            }
        }
        // Every tool of this round is done; the next request is connecting.
        // Stored running rows take over; keep only cancelled in-memory rows.
        _liveTools.update { list -> list.filter { it.cancelled } }
        _turnActivity.value = TurnActivity.Connecting("Loading...")
        return ToolRunResult(allArgsFailed = allArgsError, failure = failure)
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
        val validTools = setOf("bash", "read", "write", "edit", "present_files", "web_search", "web_fetch")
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

    fun renameChat(id: Long, title: String) {
        viewModelScope.launch { chatRepository.renameChat(id, title) }
    }

    fun deleteChat(id: Long) {
        viewModelScope.launch {
            if (_activeChatId.value == id) {
                streamJob?.cancel()
                compactionJob?.cancel()
                _activeChatId.value = null
                resetTurnUi()
            }
            ideRunManager?.stopAllForChat(id)
            titleGenerator.cancel(id)
            chatRepository.deleteChat(id)
        }
    }

    fun deleteChats(ids: List<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            if (_activeChatId.value in ids) {
                streamJob?.cancel()
                compactionJob?.cancel()
                _activeChatId.value = null
                resetTurnUi()
            }
            ids.forEach {
                ideRunManager?.stopAllForChat(it)
                titleGenerator.cancel(it)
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
        if (!current.hasActiveModel) return
        val key = "${current.activeProviderId}:${current.activeModelId}"
        viewModelScope.launch { settingsRepository.setModelEffort(key, effort) }
    }

    fun setModelSendThinking(mode: com.knox.app.data.prefs.ThinkingMode) {
        val current = settings.value
        if (!current.hasActiveModel) return
        val key = "${current.activeProviderId}:${current.activeModelId}"
        viewModelScope.launch { settingsRepository.setModelSendThinking(key, mode) }
    }

    fun setModelTools(mode: ToolsMode) {
        val current = settings.value
        if (!current.hasActiveModel) return
        val key = "${current.activeProviderId}:${current.activeModelId}"
        viewModelScope.launch { settingsRepository.setModelTools(key, mode) }
    }

    fun setModelContextOverride(tokens: Int?) {
        val current = settings.value
        if (!current.hasActiveModel) return
        val local = activeLocalModel()
        if (local != null) {
            if (tokens != null) {
                viewModelScope.launch { localModelRepository.setContext(local, tokens) }
            }
            return
        }
        val key = "${current.activeProviderId}:${current.activeModelId}"
        viewModelScope.launch { settingsRepository.setModelContextOverride(key, tokens) }
    }

    private fun activeLocalModel(): LocalModelEntity? {
        val current = settings.value
        if (!current.localModelsEnabled) return null
        if (current.activeProviderId != AppSettings.LOCAL_PROVIDER_ID) return null
        return localModels.value.firstOrNull { it.id == current.activeModelId }
    }

    private fun localProvider(local: LocalModelEntity): ProviderEntity = ProviderEntity(
        id = AppSettings.LOCAL_PROVIDER_ID,
        name = "Local models",
        baseUrl = "http://127.0.0.1",
        createdAt = 0L,
    )

    private suspend fun buildParams(
        provider: ProviderEntity,
        model: ModelEntity?,
        local: LocalModelEntity?,
        setting: ModelSetting,
        enableTools: Boolean,
    ): ChatRequestParams? {
        if (provider.id == AppSettings.LOCAL_PROVIDER_ID && local == null) return null
        val templateCaps = (llama.state.value as? EngineState.Running)?.supportsTools
        val decision = ToolsPolicy.resolve(model, local, setting, templateCaps)
        val toolsAllowed = enableTools && decision.enabled
        // Fresh read: the cached flow starts at the default settings, so a
        // request sent right after start would otherwise drop the stored
        // instructions, the temperature and the max token limit. The
        // instructions come from the exact repository function the
        // Personalization editor uses, so both always see the same key.
        val stored = settingsRepository.readSettings()
        return ChatRequestParams(
            provider = provider,
            modelId = if (local != null) local.id else stored.activeModelId,
            systemPrompt = settingsRepository.readSystemPrompt(),
            temperature = stored.temperature,
            maxTokens = stored.maxTokens,
            effort = setting.effort,
            sendThinking = setting.sendThinking,
            enableTools = toolsAllowed,
            localModel = local,
            toolsNote = decision.reason,
            toolsDisabledReason = if (enableTools && !decision.enabled) decision.reason else null,
        )
    }

    // ---------------------------------------------------------- regenerate

    /**
     * Deletes the whole turn that starts at [fromMessageId] (and everything
     * after it) but keeps the user message that started it, then runs the turn
     * again through the normal streaming entry point.
     */
    fun regenerate(fromMessageId: Long) {
        val chatId = _activeChatId.value?.takeIf { it > 0L } ?: return
        if (starting || streamJob?.isActive == true) return
        if (!settings.value.hasActiveModel) return
        starting = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val all = chatRepository.getMessages(chatId)
                val start = all.firstOrNull { it.id == fromMessageId }
                if (start == null) {
                    starting = false
                    return@launch
                }
                val userBefore = all.lastOrNull {
                    it.orderIndex < start.orderIndex && it.roleEnum == Role.USER
                }
                val fromIndex = (userBefore?.orderIndex ?: (start.orderIndex - 1)) + 1
                chatRepository.truncateFrom(chatId, fromIndex)
                chatRepository.touchChat(chatId)
                starting = false
                turnToken++
                startStreaming(chatId)
            } catch (t: Exception) {
                Log.e(TAG, "Regenerate failed", t)
                starting = false
                _streaming.value = StreamingState()
            }
        }
    }

    // ----------------------------------------------------------- compaction

    fun compact(focus: String) = startCompaction(focus)

    /** Re-runs a failed compaction in place. */
    fun retryCompaction(messageId: Long, content: String) =
        startCompaction("", retryId = messageId, retryContent = content)

    private fun startCompaction(
        focus: String,
        retryId: Long? = null,
        retryContent: String = "",
    ) {
        val chatId = _activeChatId.value?.takeIf { it > 0L } ?: return
        if (starting || streamJob?.isActive == true || compactionJob?.isActive == true) return
        resetTurnUi()
        val current = settings.value
        val local = activeLocalModel()
        val provider = if (local != null) {
            localProvider(local)
        } else {
            providers.value.firstOrNull { it.id == current.activeProviderId }
        }
        if (provider == null || current.activeModelId.isBlank()) return
        val model = enabledModels.value.firstOrNull {
            it.providerId == provider.id && it.modelId == current.activeModelId
        }
        val modelSetting = current.settingFor(provider.id, current.activeModelId)
        val contextLimit = if (local != null) {
            local.nCtx.toLong()
        } else {
            modelSetting.contextOverride?.takeIf { it > 0 }?.toLong()
                ?: model?.contextLength?.takeIf { it > 0L }
        }

        starting = true
        _streaming.value = StreamingState(active = true)
        compactionJob = appScope.launch(Dispatchers.IO) {
            try {
                val params = buildParams(provider, model, local, modelSetting, enableTools = false)
                if (params == null) {
                    starting = false
                    _streaming.value = StreamingState()
                    return@launch
                }
                val all = chatRepository.getMessages(chatId)
                val marker = all.lastOrNull {
                    it.kind == "compaction" && it.compactionState == "done"
                }
                if (retryId == null) {
                    val after = if (marker != null) {
                        all.filter { it.orderIndex > marker.orderIndex }
                    } else {
                        all
                    }
                    val hasSomething = after.any {
                        it.kind != "compaction" && !it.isCarrier() && it.roleEnum != Role.SYSTEM
                    }
                    if (!hasSomething) {
                        starting = false
                        _streaming.value = StreamingState()
                        return@launch
                    }
                }
                val transcript = chatRepository.buildCompactionTranscript(
                    chatId = chatId,
                    previousSummary = marker?.content,
                    focus = focus,
                    contextLimit = contextLimit,
                )
                val tokensBefore = contextUsage.value?.tokens ?: 0L
                val messageId = if (retryId != null) {
                    chatRepository.updateCompaction(retryId, "running", retryContent)
                    retryId
                } else {
                    chatRepository.addCompactionMessage(
                        chatId = chatId,
                        state = "running",
                        content = "",
                        tokensBefore = tokensBefore,
                    )
                }
                _activeCompactionId.value = messageId
                _compactionStream.value = CompactionStream(messageId, "")
                starting = false
                startCompactionStream(chatId, messageId, params, transcript)
            } catch (ce: CancellationException) {
                starting = false
                _streaming.value = StreamingState()
                throw ce
            } catch (t: Exception) {
                Log.e(TAG, "Could not start compaction", t)
                starting = false
                _streaming.value = StreamingState()
            }
        }
    }

    private fun startCompactionStream(
        chatId: Long,
        messageId: Long,
        params: ChatRequestParams,
        transcript: String,
    ) {
        streamJob?.cancel()
        compactionJob = appScope.launch {
            RequestLog.beginTurn(compaction = true)
            var finalState = RequestLog.TurnState.FINISHED
            val text = StringBuilder()
            var lastPushedAt = 0L
            var usage: Usage? = null
            try {
                chatRepository.streamCompaction(
                    params = params,
                    systemPrompt = ChatRepository.COMPACTION_SYSTEM_PROMPT,
                    transcript = transcript,
                ).collect { event ->
                    when (event) {
                        is StreamEvent.Delta -> {
                            event.content?.let {
                                text.append(it)
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastPushedAt >= 80L) {
                                    lastPushedAt = now
                                    _compactionStream.value = CompactionStream(messageId, text.toString())
                                }
                            }
                            event.usage?.let {
                                usage = it
                                RequestLog.noteUsage(it)
                            }
                        }

                        StreamEvent.Completed -> Unit
                        StreamEvent.ToolsUnsupported -> Unit
                    }
                }
                val summary = text.toString().trim()
                if (summary.isBlank()) {
                    chatRepository.updateCompaction(
                        messageId,
                        "failed",
                        "",
                        usage?.completionTokens,
                        TurnFailure("empty", "", ""),
                    )
                    finalState = RequestLog.TurnState.FAILED
                } else {
                    chatRepository.updateCompaction(
                        messageId,
                        "done",
                        summary,
                        usage?.completionTokens,
                        null,
                    )
                }
            } catch (ce: CancellationException) {
                finalState = RequestLog.TurnState.STOPPED
                withContext(NonCancellable) {
                    runCatching { chatRepository.deleteMessage(messageId) }
                }
                throw ce
            } catch (t: Exception) {
                Log.e(TAG, "Compaction failed", t)
                finalState = RequestLog.TurnState.FAILED
                val failure = chatRepository.describeFailure(params, t)
                withContext(NonCancellable) {
                    runCatching { chatRepository.updateCompaction(messageId, "failed", "", null, failure) }
                }
            } finally {
                RequestLog.finishTurn(finalState)
                _compactionStream.value = null
                _activeCompactionId.value = null
                _streaming.value = StreamingState()
            }
        }
    }

    // -------------------------------------------------------------- context

    private fun buildContextUsage(
        messages: List<MessageListRow>,
        bodyJson: String,
        model: ModelEntity?,
        override: Int?,
        localContext: Long? = null,
    ): ContextUsage {
        val limit = localContext?.takeIf { it > 0L }
            ?: override?.takeIf { it > 0 }?.toLong()
            ?: model?.contextLength?.takeIf { it > 0L }
        val source = when {
            localContext != null && localContext > 0L -> "model"
            override != null && override > 0 -> "manual"
            model?.contextLength?.let { it > 0L } == true -> "provider"
            else -> "unknown"
        }
        val marker = messages.lastOrNull {
            it.kind == "compaction" && it.compactionState == "done"
        }
        val sent = if (marker != null) {
            messages.filter { it.orderIndex > marker.orderIndex }
        } else {
            messages
        }
        var messageTokens = 0L
        var toolTokens = 0L
        sent.forEach { message ->
            if (message.kind == "compaction" || message.isCarrier()) return@forEach
            val estimate = ContextEstimator.estimateStoredMessage(
                role = message.role,
                content = message.content,
                reasoning = message.reasoning,
                toolCallsJson = message.toolCallsJson,
                attachmentsJson = message.attachmentsJson,
            )
            if (message.roleEnum == Role.TOOL) toolTokens += estimate else messageTokens += estimate
        }
        val summaryTokens = marker?.let { ContextEstimator.estimateText(it.content) } ?: 0L
        val full = ContextEstimator.estimateRequestBody(bodyJson)
        val systemTokens = (full - messageTokens - toolTokens - summaryTokens).coerceAtLeast(0L)
        val breakdown = ContextBreakdown(
            systemAndTools = systemTokens,
            messages = messageTokens,
            toolResults = toolTokens,
            summary = summaryTokens,
        )

        val anchor = messages.lastOrNull { message ->
            message.kind == null &&
                (message.promptTokens != null || message.completionTokens != null) &&
                (marker == null || message.orderIndex > marker.orderIndex)
        }
        val tokens: Long
        val estimated: Boolean
        if (anchor != null) {
            val afterTokens = messages
                .filter {
                    it.orderIndex > anchor.orderIndex &&
                        it.kind != "compaction" &&
                        !it.isCarrier()
                }
                .sumOf {
                    ContextEstimator.estimateStoredMessage(
                        role = it.role,
                        content = it.content,
                        reasoning = it.reasoning,
                        toolCallsJson = it.toolCallsJson,
                        attachmentsJson = it.attachmentsJson,
                    )
                }
            tokens = (anchor.promptTokens?.toLong() ?: 0L) +
                (anchor.completionTokens?.toLong() ?: 0L) + afterTokens
            val lastVisible = messages.lastOrNull { it.kind != "compaction" }
            estimated = anchor.id != lastVisible?.id
        } else {
            tokens = full
            estimated = true
        }
        return ContextUsage(
            tokens = tokens,
            limit = limit,
            estimated = estimated,
            breakdown = breakdown,
            source = source,
        )
    }

    private companion object {
        const val TAG = "ChatViewModel"
        const val MAX_ROUNDS = 20
        const val MAX_OUTPUT = 20 * 1024
        const val CUT_OFF_MESSAGE =
            "Response was cut off (max tokens) before the arguments were complete."
    }
}
