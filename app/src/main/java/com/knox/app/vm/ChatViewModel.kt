package com.knox.app.vm

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.knox.app.data.context.ContextBreakdown
import com.knox.app.data.context.ContextEstimator
import com.knox.app.data.context.ContextUsage
import com.knox.app.data.db.ChatEntity
import com.knox.app.data.db.MessageListRow
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.db.ProviderEntity
import com.knox.app.data.db.LocalModelEntity
import com.knox.app.data.db.Role
import com.knox.app.data.db.isCarrier
import com.knox.app.data.export.StoredAttachment
import com.knox.app.util.PendingAttachment
import com.knox.app.data.local.EngineState
import com.knox.app.data.local.LlamaServerManager
import com.knox.app.data.local.LocalModelRepository
import com.knox.app.data.local.MemoryWarning
import com.knox.app.data.local.ToolsPolicy
import com.knox.app.data.prefs.AppSettings
import com.knox.app.data.prefs.ModelSetting
import com.knox.app.data.prefs.ToolsMode
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.data.repo.ChatRepository
import com.knox.app.data.repo.ChatRequestParams
import com.knox.app.data.repo.ProviderRepository
import com.knox.app.data.repo.TurnFailure
import com.knox.app.data.ChatTitleGenerator
import com.knox.app.ide.IdeRunManager
import com.knox.app.ui.chat.ChatRow
import com.knox.app.ui.chat.buildChatRows
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

/**
 * The chat screen's view model.
 *
 * It never owns a turn: the turn belongs to the application-scoped
 * [TurnRunner], which is keyed by chat id. The ViewModel only starts a turn,
 * observes the published state of the chat and stops a turn when the user
 * presses Stop. Leaving the screen, opening the IDE or clearing the ViewModel
 * therefore never ends a running turn.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val chatRepository: ChatRepository,
    private val providerRepository: ProviderRepository,
    private val settingsRepository: SettingsRepository,
    private val localModelRepository: LocalModelRepository,
    private val llama: LlamaServerManager,
    private val titleGenerator: ChatTitleGenerator,
    private val turnRunner: TurnRunner,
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

    /** The chat the user is looking at. A new ViewModel picks it up again. */
    private val _activeChatId = MutableStateFlow<Long?>(turnRunner.currentChatId.value)
    val activeChatId: StateFlow<Long?> = _activeChatId.asStateFlow()

    /** Standalone project a brand-new chat will be bound to on first send. */
    private val _pendingProjectId = MutableStateFlow<Long?>(null)
    val pendingProjectId: StateFlow<Long?> = _pendingProjectId.asStateFlow()

    val messages: StateFlow<List<MessageListRow>> = _activeChatId
        .flatMapLatest { id ->
            if (id == null || id <= 0L) flowOf(emptyList()) else chatRepository.observeMessagesForUi(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * The published state of the turn of the active chat. It comes from the
     * runner, so it survives navigation and a new ViewModel.
     */
    private val turnState: StateFlow<TurnUiState> = _activeChatId
        .flatMapLatest { id ->
            if (id == null || id <= 0L) flowOf(TurnUiState()) else turnRunner.observe(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TurnUiState())

    val streaming: StateFlow<StreamingState> = turnState
        .map { it.streaming }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StreamingState())

    /** Text snapshot of the active streaming message, published at most every 80 ms. */
    val streamingSnapshot: StateFlow<StreamingSnapshot> = turnState
        .map { it.streamingSnapshot }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StreamingSnapshot())

    /** The open/closed state of the drop-downs in the chat. */
    val expansions = ExpandedStateHolder()

    /** The one live activity indicator of the turn (never persisted). */
    val turnActivity: StateFlow<TurnActivity> = turnState
        .map { it.turnActivity }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TurnActivity.Idle)

    /**
     * Tool calls whose arguments are still streaming (or that are handed off to
     * their stored running row). Only a short preview is kept here.
     */
    val liveTools: StateFlow<List<LiveToolUi>> = turnState
        .map { it.liveTools }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** True when an active answer pause is long enough to show a quiet hint. */
    val stalled: StateFlow<Boolean> = turnState
        .map { it.stalled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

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
        val id = _activeChatId.value ?: return
        turnRunner.persistNow(id)
    }

    /** Live summary text while a compaction is streaming. */
    val compactionStream: StateFlow<CompactionStream?> = turnState
        .map { it.compactionStream }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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

    val activeCompactionId: StateFlow<Long?> = turnState
        .map { it.activeCompactionId }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _memoryWarning = MutableStateFlow<MemoryWarning?>(null)
    val memoryWarning: StateFlow<MemoryWarning?> = _memoryWarning.asStateFlow()
    private var pendingSend: Pair<String, List<PendingAttachment>>? = null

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

    // --------------------------------------------------------------- chats

    /**
     * Switches to another chat. The turn of the chat that is left keeps
     * running in the application scope.
     */
    fun selectChat(id: Long?) {
        val next = if (id != null && id > 0L) id else null
        _activeChatId.value = next
        turnRunner.setCurrentChat(next)
        _pendingProjectId.value = null
    }

    fun newChat() {
        _activeChatId.value = null
        turnRunner.setCurrentChat(null)
        _pendingProjectId.value = null
    }

    /** Starts a new empty chat that will be created inside [projectId] on first send. */
    fun newChatForProject(projectId: Long) {
        _activeChatId.value = null
        turnRunner.setCurrentChat(null)
        _pendingProjectId.value = projectId
    }

    fun clearPendingProject() {
        _pendingProjectId.value = null
    }

    // ------------------------------------------------------------- sending

    /**
     * Sends a message. Returns true when the message was accepted (stored, or
     * waiting for the memory warning to be confirmed); false when it was
     * rejected, so the composer keeps the text the user typed.
     */
    fun send(text: String, attachments: List<PendingAttachment>): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachments.isEmpty()) return false
        val activeId = _activeChatId.value
        if (activeId != null && activeId > 0L && turnRunner.isRunning(activeId)) return false
        if (!settings.value.hasActiveModel) {
            viewModelScope.launch {
                activeId?.takeIf { it > 0L }?.let { id ->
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
        startConversation(trimmed, attachments)
        return true
    }

    fun loadAnyway() {
        val pending = pendingSend ?: return
        pendingSend = null
        _memoryWarning.value = null
        startConversation(pending.first, pending.second)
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
        val chatId = _activeChatId.value?.takeIf { it > 0L } ?: return
        if (turnRunner.isRunning(chatId)) return
        // The files of the message stay where they are.
        turnRunner.editAndRegenerate(chatId, orderIndex, attachments, trimmed)
    }

    /**
     * Stores the user message and starts the turn. The work runs in the
     * application scope, so leaving the screen never cancels the turn.
     */
    private fun startConversation(
        text: String,
        attachments: List<PendingAttachment>,
    ) {
        val existingId = _activeChatId.value?.takeIf { it > 0L }
        if (existingId != null && turnRunner.isRunning(existingId)) return
        val projectId = _pendingProjectId.value
        if (existingId == null) _pendingProjectId.value = null
        turnRunner.startConversation(
            text = text,
            attachments = attachments,
            editFromIndex = null,
            existingChatId = existingId,
            projectId = projectId,
            onChatReady = { chatId ->
                _activeChatId.value = chatId
                turnRunner.setCurrentChat(chatId)
            },
        )
    }

    /** The messages whose files can be saved again in this process. */
    val retryableUploads: StateFlow<Set<Long>> = turnRunner.retryableUploads

    /** Saves the files of a message again and sends it. */
    fun retryUpload(messageId: Long) {
        val id = _activeChatId.value ?: return
        turnRunner.retryUpload(id, messageId)
    }

    /** The Stop button. Only the user can end a running turn this way. */
    fun stop() {
        val id = _activeChatId.value ?: return
        turnRunner.stop(id)
    }

    fun renameChat(id: Long, title: String) {
        viewModelScope.launch { chatRepository.renameChat(id, title) }
    }

    fun deleteChat(id: Long) {
        viewModelScope.launch {
            if (_activeChatId.value == id) {
                _activeChatId.value = null
                turnRunner.setCurrentChat(null)
            }
            turnRunner.cancelChat(id)
            ideRunManager?.stopAllForChat(id)
            titleGenerator.cancel(id)
            chatRepository.deleteChat(id)
        }
    }

    fun deleteChats(ids: List<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            if (_activeChatId.value in ids) {
                _activeChatId.value = null
                turnRunner.setCurrentChat(null)
            }
            turnRunner.cancelChats(ids)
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
            settingsRepository.setActiveModel(providerId, modelId)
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
        if (turnRunner.isRunning(chatId)) return
        if (!settings.value.hasActiveModel) return
        turnRunner.regenerate(chatId, fromMessageId)
    }

    // ----------------------------------------------------------- compaction

    fun compact(focus: String) {
        val chatId = _activeChatId.value?.takeIf { it > 0L } ?: return
        turnRunner.startCompaction(chatId, focus)
    }

    /** Re-runs a failed compaction in place. */
    fun retryCompaction(messageId: Long, content: String) {
        val chatId = _activeChatId.value?.takeIf { it > 0L } ?: return
        turnRunner.startCompaction(chatId, "", retryId = messageId, retryContent = content)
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
    }
}
