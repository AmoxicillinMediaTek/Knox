package com.knox.app.vm

import android.os.SystemClock
import android.util.Log
import com.knox.app.data.ChatTitleGenerator
import com.knox.app.data.db.LocalModelEntity
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.db.ProviderEntity
import com.knox.app.data.db.Role
import com.knox.app.data.db.isCarrier
import com.knox.app.data.export.KnoxJson
import com.knox.app.data.export.StoredAttachment
import com.knox.app.data.local.EngineState
import com.knox.app.data.local.LlamaServerManager
import com.knox.app.data.local.LocalModelRepository
import com.knox.app.data.local.ToolsPolicy
import com.knox.app.data.prefs.AppSettings
import com.knox.app.data.prefs.ModelSetting
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.data.remote.RequestLog
import com.knox.app.data.remote.StreamEvent
import com.knox.app.data.remote.ToolArgsState
import com.knox.app.data.remote.ToolCallAccumulator
import com.knox.app.data.remote.Usage
import com.knox.app.data.repo.ChatRepository
import com.knox.app.data.repo.ChatRequestParams
import com.knox.app.data.repo.ProviderRepository
import com.knox.app.data.repo.TurnFailure
import com.knox.app.skills.SkillRepository
import com.knox.app.tools.AgentTools
import com.knox.app.tools.BashExecutor
import com.knox.app.tools.WebFetchClient
import com.knox.app.tools.WebSearchClient
import com.knox.app.util.PendingAttachment
import com.knox.app.workspace.SavedUpload
import com.knox.app.workspace.UploadStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

/** Everything the chat UI shows about the running turn of one chat. */
data class TurnUiState(
    val streaming: StreamingState = StreamingState(),
    val turnActivity: TurnActivity = TurnActivity.Idle,
    val liveTools: List<LiveToolUi> = emptyList(),
    val stalled: Boolean = false,
    val compactionStream: CompactionStream? = null,
    val streamingSnapshot: StreamingSnapshot = StreamingSnapshot(),
    val activeCompactionId: Long? = null,
)

/**
 * The state and the job of one chat turn.
 *
 * A session belongs to the application scope, not to a ViewModel: the turn
 * keeps running when the chat screen is left, when the IDE is opened and when
 * the ViewModel is cleared.
 */
class TurnSession(val chatId: Long) {

    /** The one published state of this chat. */
    val ui = MutableStateFlow(TurnUiState())

    /** The job of the running turn (null when the chat is idle). */
    @Volatile var job: Job? = null

    /** The job of a running compaction. */
    @Volatile var compactionJob: Job? = null

    /** Set only by the Stop button, so a navigation never writes a notice. */
    @Volatile var stopRequested = false

    /** The tool that was stopped, used for the interruption message. */
    @Volatile var stoppedToolName: String? = null

    /** The buffer of the round that is streaming right now. */
    @Volatile var activeStream: StreamingSession? = null

    /** True while the chat is being prepared (user message, workspace, ...). */
    @Volatile var starting = false

    /** Counts the turns of this chat, so a deferred title knows its turn. */
    @Volatile var turnToken = 0L

    /** The last time a tool preview was published (200 ms rate limit). */
    @Volatile var lastLivePreviewAt = 0L

    /** True once the built-in skill was loaded in this conversation. */
    @Volatile var coreLoaded = false

    /** How often the gate blocked a tool call in this turn. */
    @Volatile var gateBlocks = 0

    /** True when the gate stopped blocking for the rest of this turn. */
    @Volatile var gateDisabled = false

    /** The files of the message that still have to be saved. */
    @Volatile var pendingUploads: List<PendingAttachment> = emptyList()

    /** The message whose files are being saved. */
    @Volatile var pendingMessageId: Long? = null

    /** One writer per message: an older buffer version never wins. */
    val persistVersions = ConcurrentHashMap<Long, Long>()

    /** Serializes the writes of the streaming buffer. */
    val persistMutex = Mutex()

    /** The overlay guard of the live snapshot. */
    val snapshotLock = Any()
}

/**
 * Owns every running turn of the app, keyed by chat id.
 *
 * The runner lives in the application scope, so a turn survives navigation,
 * the IDE, a rotation and the clearing of the ViewModel. Only three things
 * end a turn: the Stop button of the user, the deletion of the chat and the
 * deletion of the project the chat is bound to.
 */
class TurnRunner(
    private val appScope: CoroutineScope,
    private val chatRepository: ChatRepository,
    private val providerRepository: ProviderRepository,
    private val settingsRepository: SettingsRepository,
    private val shell: BashExecutor,
    private val webSearchClient: WebSearchClient,
    private val webFetchClient: WebFetchClient,
    private val localModelRepository: LocalModelRepository,
    private val llama: LlamaServerManager,
    private val titleGenerator: ChatTitleGenerator,
    private val skillRepository: SkillRepository? = null,
    private val uploadStore: UploadStore? = null,
) {

    private val sessions = ConcurrentHashMap<Long, TurnSession>()

    /** The chat the user is looking at. It survives a new ViewModel. */
    private val _currentChatId = MutableStateFlow<Long?>(null)
    val currentChatId: StateFlow<Long?> = _currentChatId.asStateFlow()

    /** The session of one chat. It is created on demand and kept. */
    fun session(chatId: Long): TurnSession =
        sessions.computeIfAbsent(chatId) { TurnSession(it) }

    /** The published state of one chat. */
    fun observe(chatId: Long): StateFlow<TurnUiState> = session(chatId).ui.asStateFlow()

    /** True while a turn or a compaction of this chat is running. */
    fun isRunning(chatId: Long): Boolean {
        val session = sessions[chatId] ?: return false
        return session.job?.isActive == true ||
            session.compactionJob?.isActive == true ||
            session.starting
    }

    /** The chat the user is looking at; a new ViewModel picks it up again. */
    fun setCurrentChat(chatId: Long?) {
        _currentChatId.value = chatId
    }

    /** The messages whose files can be saved again in this process. */
    private val _retryableUploads = MutableStateFlow<Set<Long>>(emptySet())
    val retryableUploads: StateFlow<Set<Long>> = _retryableUploads.asStateFlow()

    /** Saves the files of a message again and sends it. */
    fun retryUpload(chatId: Long, messageId: Long) {
        val turn = session(chatId)
        if (turn.pendingUploads.isEmpty()) return
        if (turn.pendingMessageId != messageId) return
        turn.job?.cancel()
        turn.job = appScope.launch {
            // The notice of the failed copy is removed and the files are
            // saved again.
            chatRepository.clearMessageError(messageId)
            chatRepository.updateAttachments(
                messageId,
                savingAttachments(turn.pendingUploads),
            )
            runAssistant(turn)
        }
    }

    // ------------------------------------------------------------- turn

    /**
     * Stores the user message and starts the turn of the chat. The whole work
     * runs in the application scope, so leaving the screen, opening the IDE
     * or clearing the ViewModel never cancels it.
     */
    fun startConversation(
        text: String,
        attachments: List<PendingAttachment>,
        editFromIndex: Int?,
        existingChatId: Long?,
        projectId: Long?,
        onChatReady: (Long) -> Unit,
    ) {
        appScope.launch(Dispatchers.IO) {
            var newChatId: Long? = null
            var chatId: Long? = null
            try {
                if (existingChatId != null) {
                    if (editFromIndex != null) {
                        chatRepository.truncateFrom(existingChatId, editFromIndex)
                    }
                    chatId = existingChatId
                } else {
                    // 1) insert the chat, 2) show it, 3) insert the message.
                    val newId = chatRepository.createChatWithTitle(
                        ChatRepository.temporaryTitle(text),
                        projectId,
                    )
                    newChatId = newId
                    chatId = newId
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                Log.e(TAG, "Could not start conversation", t)
                return@launch
            }
            val id = chatId ?: return@launch
            onChatReady(id)
            // The message is stored at once, so the bubble shows the files
            // while they are still being saved.
            val messageId = chatRepository.addUserMessage(id, text, savingAttachments(attachments))
            val turn = session(id)
            turn.pendingUploads = attachments
            turn.pendingMessageId = messageId
            turn.turnToken++
            // Only a new chat is named after its first message. The title
            // request does not wait for the files.
            newChatId?.let { requestChatTitle(it, text, attachments.map { item -> item.name }) }
            startTurn(id)
        }
    }

    /** The stored attachments of files that are not saved yet. */
    private fun savingAttachments(attachments: List<PendingAttachment>): List<StoredAttachment> =
        attachments.map { item ->
            StoredAttachment(
                name = item.name,
                path = "${uploadStore?.folderName ?: "Uploads"}/${item.name}",
                size = item.size,
                mime = item.mime,
                kind = "binary",
                state = "saving",
            )
        }

    /**
     * Saves the files of the message in the workspace of the chat.
     *
     * The copy runs inside the job of the turn, so the Stop button cancels
     * it and the partial files are removed. It returns false when a file
     * could not be saved; the notice was written in that case.
     */
    private suspend fun prepareUploads(session: TurnSession): Boolean {
        val pending = session.pendingUploads
        val messageId = session.pendingMessageId
        val store = uploadStore
        if (pending.isEmpty() || messageId == null || store == null) return true
        val label = appScope.launch {
            // The row only shows when the copy takes a moment.
            delay(300)
            session.ui.update {
                it.copy(turnActivity = TurnActivity.Connecting("Saving files..."))
            }
        }
        val results = try {
            store.saveAll(session.chatId, pending)
        } finally {
            label.cancel()
        }
        chatRepository.updateAttachments(messageId, results.map { it.attachment })
        val failed = results.filter { it.reason != null }
        if (failed.isEmpty()) {
            session.pendingUploads = emptyList()
            _retryableUploads.value = _retryableUploads.value - messageId
            return true
        }
        // A file that could not be read cannot be read again either.
        val retryable = failed.any { it.reason != UNREADABLE_REASON }
        if (retryable) {
            _retryableUploads.value = _retryableUploads.value + messageId
        } else {
            _retryableUploads.value = _retryableUploads.value - messageId
        }
        writeUploadFailure(messageId, failed)
        return false
    }

    /** The notice under a user message whose files could not be saved. */
    private suspend fun writeUploadFailure(messageId: Long, failed: List<SavedUpload>) {
        val first = failed.firstOrNull() ?: return
        val name = first.attachment.name
        val reason = first.reason ?: "The file could not be saved."
        val details = failed.joinToString("\n") { "${it.attachment.name}: ${it.reason}" }
        chatRepository.setMessageError(
            messageId,
            TurnFailure("upload_failed", "Couldn't save $name. $reason", details),
        )
    }

    /**
     * Replaces the text of a user message and runs the turn again. The files
     * of the message are kept; they are never copied a second time.
     */
    fun editAndRegenerate(
        chatId: Long,
        orderIndex: Int,
        attachments: List<StoredAttachment>,
        newText: String,
    ) {
        appScope.launch(Dispatchers.IO) {
            try {
                chatRepository.truncateFrom(chatId, orderIndex)
                val messageId = chatRepository.addUserMessage(chatId, newText, attachments)
                val session = session(chatId)
                session.pendingUploads = emptyList()
                session.pendingMessageId = messageId
                startTurn(chatId)
            } catch (t: Exception) {
                Log.e(TAG, "Could not edit the message", t)
            }
        }
    }

    /**
     * Deletes the whole turn that starts at [fromMessageId] (and everything
     * after it) but keeps the user message that started it, then runs the turn
     * again.
     */
    fun regenerate(chatId: Long, fromMessageId: Long) {
        appScope.launch(Dispatchers.IO) {
            try {
                val all = chatRepository.getMessages(chatId)
                val start = all.firstOrNull { it.id == fromMessageId }
                if (start == null) return@launch
                val userBefore = all.lastOrNull {
                    it.orderIndex < start.orderIndex && it.roleEnum == Role.USER
                }
                val fromIndex = (userBefore?.orderIndex ?: (start.orderIndex - 1)) + 1
                chatRepository.truncateFrom(chatId, fromIndex)
                chatRepository.touchChat(chatId)
                session(chatId).turnToken++
                startTurn(chatId)
            } catch (t: Exception) {
                Log.e(TAG, "Regenerate failed", t)
                session(chatId).ui.update { it.copy(streaming = StreamingState()) }
            }
        }
    }

    /**
     * Asks the model for a title. The temporary title stays until the answer
     * arrives, and a rename by the user always wins. The request runs on its
     * own job inside the title generator.
     */
    private suspend fun requestChatTitle(
        chatId: Long,
        text: String,
        attachmentNames: List<String>,
    ) {
        val current = settingsRepository.readSettings()
        if (!current.hasActiveModel) return
        if (current.activeModelId.isBlank()) return
        val local = activeLocalModel(current)
        val provider = if (local != null) {
            localProvider(local)
        } else {
            providerRepository.getProviders()
                .firstOrNull { it.id == current.activeProviderId } ?: return
        }
        titleGenerator.onFirstMessage(
            ChatTitleGenerator.Request(
                chatId = chatId,
                text = text,
                attachmentNames = attachmentNames.filter { it.isNotBlank() },
                provider = provider,
                modelId = if (local != null) local.id else current.activeModelId,
                localModel = local,
                turnToken = session(chatId).turnToken,
            ),
        )
    }

    /** Starts the turn of a chat. The job belongs to the application scope. */
    fun startTurn(chatId: Long) {
        val session = session(chatId)
        session.job?.cancel()
        session.stopRequested = false
        session.stoppedToolName = null
        resetTurnUi(session)
        session.job = appScope.launch { runAssistant(session) }
    }

    /**
     * The Stop button. It marks the turn as stopped by the user, so the
     * finalizer writes the interruption instead of a failure notice.
     */
    fun stop(chatId: Long) {
        val session = sessions[chatId] ?: return
        // A tap after the turn finished (or a second tap) does nothing.
        if (session.stopRequested) return
        val compaction = session.compactionJob
        if (compaction?.isActive == true) {
            compaction.cancel()
            return
        }
        val job = session.job
        if (job == null || !job.isActive) return
        session.stopRequested = true
        session.ui.update {
            it.copy(
                streaming = it.streaming.copy(connecting = false),
                stalled = false,
                turnActivity = TurnActivity.Idle,
            )
        }
        cancelLiveTools(session)
        job.cancel()
    }

    /** The chat was deleted: the turn of this chat ends. */
    fun cancelChat(chatId: Long) {
        val session = sessions.remove(chatId) ?: return
        session.stopRequested = true
        session.compactionJob?.cancel()
        session.job?.cancel()
    }

    /** The project of this chat was deleted: the turn of this chat ends. */
    fun cancelChats(chatIds: Collection<Long>) {
        chatIds.forEach { cancelChat(it) }
    }

    /** Every chat is gone: every turn ends. */
    fun cancelAll() {
        sessions.keys.toList().forEach { cancelChat(it) }
    }

    /** Writes the live stream of a chat to the database right now. */
    fun persistNow(chatId: Long) {
        val session = sessions[chatId] ?: return
        val stream = session.activeStream ?: return
        appScope.launch(Dispatchers.IO) {
            withContext(NonCancellable) {
                runCatching { persistSessionProgress(session, stream) }
            }
        }
    }

    // -------------------------------------------------------- compaction

    /** Starts a compaction for a chat. The job belongs to the application scope. */
    fun startCompaction(
        chatId: Long,
        focus: String,
        retryId: Long? = null,
        retryContent: String = "",
    ) {
        val session = session(chatId)
        if (session.starting || isRunning(chatId)) return
        resetTurnUi(session)
        // After a compaction the core skill has to be loaded again.
        session.coreLoaded = false
        session.compactionJob = appScope.launch(Dispatchers.IO) {
            try {
                val params = compactionParams()
                if (params == null) {
                    session.ui.update { it.copy(streaming = StreamingState()) }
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
                        session.ui.update { it.copy(streaming = StreamingState()) }
                        return@launch
                    }
                }
                val transcript = chatRepository.buildCompactionTranscript(
                    chatId = chatId,
                    previousSummary = marker?.content,
                    focus = focus,
                    contextLimit = params.contextLimit,
                )
                val tokensBefore = 0L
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
                session.ui.update {
                    it.copy(
                        activeCompactionId = messageId,
                        compactionStream = CompactionStream(messageId, ""),
                    )
                }
                runCompactionStream(session, messageId, params.params, transcript)
            } catch (ce: CancellationException) {
                session.ui.update { it.copy(streaming = StreamingState()) }
                throw ce
            } catch (t: Exception) {
                Log.e(TAG, "Could not start compaction", t)
                session.ui.update { it.copy(streaming = StreamingState()) }
            }
        }
    }

    private suspend fun runCompactionStream(
        session: TurnSession,
        messageId: Long,
        params: ChatRequestParams,
        transcript: String,
    ) {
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
                                session.ui.update {
                                    it.copy(compactionStream = CompactionStream(messageId, text.toString()))
                                }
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
                runCatching {
                    chatRepository.updateCompaction(messageId, "failed", "", null, failure)
                }
            }
        } finally {
            RequestLog.finishTurn(finalState)
            session.ui.update {
                it.copy(compactionStream = null, activeCompactionId = null, streaming = StreamingState())
            }
        }
    }

    private data class CompactionParams(
        val params: ChatRequestParams,
        val contextLimit: Long?,
    )

    private suspend fun compactionParams(): CompactionParams? {
        val current = settingsRepository.readSettings()
        if (!current.hasActiveModel) return null
        val local = activeLocalModel(current)
        val provider = if (local != null) {
            localProvider(local)
        } else {
            providerRepository.getProviders().firstOrNull { it.id == current.activeProviderId }
        } ?: return null
        val model = providerRepository.getModels(provider.id)
            .firstOrNull { it.modelId == current.activeModelId && it.enabled }
        val modelSetting = current.settingFor(provider.id, current.activeModelId)
        val contextLimit = if (local != null) {
            local.nCtx.toLong()
        } else {
            modelSetting.contextOverride?.takeIf { it > 0 }?.toLong()
                ?: model?.contextLength?.takeIf { it > 0L }
        }
        val params = buildParams(provider, model, local, modelSetting, enableTools = false)
            ?: return null
        return CompactionParams(params, contextLimit)
    }

    // ------------------------------------------------------------- turn

    private suspend fun runAssistant(session: TurnSession) {
        val chatId = session.chatId
        RequestLog.beginTurn()
        var rounds = 0
        var turnSucceeded = false
        var cancelledUnexpectedly = false
        var turnError: Throwable? = null
        var argumentFailureStreak = 0
        var finalState = RequestLog.TurnState.FINISHED
        // The parameters of the request, so a failure can be described.
        var requestParams: ChatRequestParams? = null
        // The engine of a local model stays loaded while the turn runs, also
        // between two rounds.
        llama.beginRequest()
        try {
            // The files of the message are saved before anything else, so the
            // model can read them with its own tools.
            if (!prepareUploads(session)) {
                // The notice under the user message explains the failure.
                return
            }
            val current = settingsRepository.readSettings()
            val local = activeLocalModel(current)
            val provider = if (local != null) {
                localProvider(local)
            } else {
                providerRepository.getProviders().firstOrNull { it.id == current.activeProviderId }
            }
            if (provider == null || current.activeModelId.isBlank()) {
                chatRepository.addErrorMessage(
                    chatId,
                    TurnFailure("unknown", "Select a model before sending.", ""),
                )
                session.ui.update { it.copy(streaming = StreamingState()) }
                return
            }
            val model = providerRepository.getModels(provider.id)
                .firstOrNull { it.modelId == current.activeModelId && it.enabled }
            val modelSetting = current.settingFor(provider.id, current.activeModelId)
            var params = buildParams(provider, model, local, modelSetting, enableTools = true)
                ?: run {
                    chatRepository.addErrorMessage(
                        chatId,
                        TurnFailure("unknown", "Select a model before sending.", ""),
                    )
                    session.ui.update { it.copy(streaming = StreamingState()) }
                    return
                }
            requestParams = params
            val workspace = chatRepository.workspaceFor(chatId)
            if (workspace == null) {
                chatRepository.addErrorMessage(
                    chatId,
                    TurnFailure("unknown", "Could not create the chat workspace.", ""),
                )
                session.ui.update { it.copy(streaming = StreamingState()) }
                return
            }
            val tools = AgentTools(
                chatId = chatId,
                workspaceRoot = workspace,
                shell = shell,
                json = KnoxJson,
                webSearchClient = webSearchClient,
                webFetchClient = webFetchClient,
                skillRepository = skillRepository,
            )
            // The loop runs until a round ends without tool calls, until the
            // user stops the turn or until a real error happens.
            while (true) {
                coroutineContext.ensureActive()
                rounds++
                val round = streamRound(
                    session,
                    chatId,
                    params.copy(allowToolsFallback = rounds == 1),
                    rounds,
                )
                // After the gate stopped blocking, the built-in skill is added
                // to the system message of every following request of this
                // turn. It is never stored and never shown.
                if (session.gateDisabled && params.extraSystemText == null) {
                    val coreText = skillRepository?.coreSkillText()
                    if (!coreText.isNullOrBlank()) {
                        params = params.copy(extraSystemText = coreText)
                        requestParams = params
                    }
                }
                if (round.failure != null) {
                    chatRepository.setMessageError(round.messageId, round.failure)
                    finalState = RequestLog.TurnState.FAILED
                    break
                }
                val empty = round.content.isBlank() &&
                    round.reasoning.isBlank() &&
                    round.toolCalls.isEmpty()
                val messageId = round.messageId

                if (empty) {
                    chatRepository.setMessageError(messageId, TurnFailure("empty", "", ""))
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
                    turnSucceeded = true
                    break
                }
                if (round.cutOff) {
                    persistCutOffResults(chatId, round.toolCalls)
                    chatRepository.setMessageError(messageId, TurnFailure("max_tokens", "", ""))
                    break
                }

                // Keep streaming for the whole turn; clear only the round's text.
                session.ui.update { it.copy(streaming = StreamingState(active = true)) }
                val toolResult = executeTools(session, chatId, tools, round.toolCalls)
                // The stop button takes effect within one step.
                coroutineContext.ensureActive()
                argumentFailureStreak =
                    if (toolResult.allArgsFailed) argumentFailureStreak + 1 else 0
                if (argumentFailureStreak >= 2) {
                    chatRepository.setMessageError(messageId, TurnFailure("tool_args", "", ""))
                    break
                }
                toolResult.failure?.let { chatRepository.setMessageError(messageId, it) }
            }
        } catch (ce: CancellationException) {
            finalState = RequestLog.TurnState.STOPPED
            if (session.stopRequested) {
                withContext(NonCancellable) {
                    runCatching { completeInterruptedTurn(session, chatId) }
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
                val failure = requestParams?.let { chatRepository.describeFailure(it, t) }
                    ?: TurnFailure("unknown", t.message ?: t.javaClass.simpleName, "")
                chatRepository.addErrorMessage(chatId, failure)
            }
        } finally {
            llama.endRequest()
            // The finalizer always runs, also when the turn was cancelled.
            withContext(NonCancellable) {
                finalizeTurn(session, chatId, cancelledUnexpectedly, turnError)
            }
            if (turnSucceeded) titleGenerator.onTurnFinished(chatId, session.turnToken)
            val enabledSkills = skillRepository?.enabledSkills().orEmpty()
                .count { !it.name.equals(SkillRepository.CORE_NAME, ignoreCase = true) }
            RequestLog.noteSkills(enabledSkills, session.coreLoaded, session.gateBlocks)
            RequestLog.finishTurn(finalState)
            publishSnapshot(session, StreamingSnapshot())
            session.ui.update {
                it.copy(
                    streaming = StreamingState(),
                    stalled = false,
                    turnActivity = TurnActivity.Idle,
                    // Stop keeps its cancelled in-memory rows until the next
                    // turn, so a never-started preparing call still explains
                    // itself.
                    liveTools = it.liveTools.filter { tool -> tool.cancelled },
                )
            }
            session.stopRequested = false
            session.stoppedToolName = null
        }
    }

    /**
     * Ends a turn. It flushes what the buffer still holds, makes sure the turn
     * shows something and never swallows a cancellation: the caller rethrows
     * it after this ran.
     */
    private suspend fun finalizeTurn(
        session: TurnSession,
        chatId: Long,
        cancelledUnexpectedly: Boolean,
        error: Throwable?,
    ) {
        // The buffer of a round that never reached its final write.
        val stream = session.activeStream
        if (stream != null) {
            runCatching { persistSessionProgress(session, stream) }
            runCatching { stream.close() }
            session.activeStream = null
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
    private suspend fun completeInterruptedTurn(session: TurnSession, chatId: Long) {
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

        val message = when (session.stoppedToolName) {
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

    private suspend fun persistSessionProgress(session: TurnSession, stream: StreamingSession) {
        session.persistMutex.withLock {
            if (stream.isClosed()) return
            val persist = stream.pendingPersist() ?: return
            val written = session.persistVersions[stream.messageId] ?: 0L
            if (persist.version < written) return
            session.persistVersions[stream.messageId] = persist.version
            chatRepository.persistStreamingProgress(
                id = stream.messageId,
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
        session: TurnSession,
        stream: StreamingSession,
        final: StreamingFinal,
        toolCallsJson: String?,
        usage: Usage?,
    ) {
        session.persistMutex.withLock {
            chatRepository.finalizeAssistantRow(
                id = stream.messageId,
                content = final.content,
                reasoning = final.reasoning,
                thinkingMs = final.thinkingMs,
                toolCallsJson = toolCallsJson,
                usage = usage,
            )
            stream.close()
        }
        if (session.activeStream === stream) session.activeStream = null
    }

    private suspend fun streamRound(
        session: TurnSession,
        chatId: Long,
        params: ChatRequestParams,
        roundNumber: Int,
    ): RoundData = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        RequestLog.beginRound(roundNumber)
        resetTurnUi(session)
        val loadingModel = params.localModel
            ?.takeIf { !llama.isRunningModel(it.id) }
            ?.displayName
        session.ui.update {
            it.copy(
                turnActivity = TurnActivity.Connecting(
                    loadingModel?.let { name -> "Loading $name..." } ?: "Loading...",
                ),
            )
        }
        val messageId = chatRepository.addAssistantMessage(
            chatId = chatId,
            content = "",
            reasoning = null,
            thinkingMs = null,
        )
        val stream = StreamingSession(messageId, startedAt)
        session.activeStream = stream
        publishSnapshot(session, StreamingSnapshot(messageId = messageId))
        session.ui.update {
            it.copy(
                streaming = StreamingState(
                    active = true,
                    startedAt = startedAt,
                    loadingModel = loadingModel,
                    connecting = true,
                    messageId = messageId,
                ),
            )
        }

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
                val snapshot = stream.snapshotIfNewer(published)
                if (snapshot != null) {
                    published = snapshot.version
                    publishSnapshot(session, snapshot)
                }
                delay(80)
            }
        }
        val writer = launch(Dispatchers.IO) {
            while (isActive) {
                delay(1_000)
                runCatching { persistSessionProgress(session, stream) }
            }
        }
        // A quiet hint only when nothing else on screen is animating and the
        // provider has sent no event for 1.5 s.
        val stallJob = launch(Dispatchers.Default) {
            while (isActive) {
                delay(250)
                val state = session.ui.value
                val waiting = state.streaming.active &&
                    !state.streaming.connecting &&
                    state.turnActivity is TurnActivity.Idle &&
                    System.currentTimeMillis() - stream.lastEventAtValue > 1_500L
                session.ui.update { it.copy(stalled = waiting) }
            }
        }

        try {
            chatRepository.streamReply(chatId, params).collect { event ->
                stream.touch()
                session.ui.update { it.copy(stalled = false) }
                when (event) {
                    is StreamEvent.Delta -> {
                        val signal = !event.reasoning.isNullOrEmpty() ||
                            !event.content.isNullOrEmpty() ||
                            event.toolCalls.isNotEmpty()
                        if (signal && !sawSignal) {
                            sawSignal = true
                            session.ui.update {
                                it.copy(
                                    streaming = it.streaming.copy(connecting = false),
                                )
                            }
                        }
                        event.reasoning?.takeIf { it.isNotEmpty() }?.let { delta ->
                            val flipped = stream.addReasoningDelta(delta)
                            if (flipped && !hasOutput) {
                                hasOutput = true
                                session.ui.update {
                                    it.copy(streaming = it.streaming.copy(hasOutput = true))
                                }
                            }
                        }
                        event.content?.takeIf { it.isNotEmpty() }?.let { delta ->
                            val flipped = stream.addContentDelta(delta)
                            if (!answerStarted && stream.answerStartedFlag) {
                                answerStarted = true
                                val ms = stream.thinkingMsValue
                                session.ui.update {
                                    it.copy(
                                        streaming = it.streaming.copy(
                                            answerStarted = true,
                                            thinkingMs = ms,
                                        ),
                                    )
                                }
                            }
                            if (flipped && !hasOutput) {
                                hasOutput = true
                                session.ui.update {
                                    it.copy(streaming = it.streaming.copy(hasOutput = true))
                                }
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
                                session,
                                accumulator,
                                force = session.ui.value.liveTools.isEmpty(),
                            )
                        } else if (signal && session.ui.value.liveTools.isEmpty() &&
                            session.ui.value.turnActivity is TurnActivity.Connecting
                        ) {
                            session.ui.update { it.copy(turnActivity = TurnActivity.Idle) }
                        }
                    }

                    StreamEvent.Completed -> Unit

                    StreamEvent.ToolsUnsupported -> {
                        toolsUnsupported = true
                    }
                }
            }
        } catch (ce: CancellationException) {
            stream.finish()
            flusher.cancel()
            writer.cancel()
            stallJob.cancel()
            withContext(NonCancellable) {
                runCatching { flusher.join() }
                runCatching { writer.join() }
                runCatching { stallJob.join() }
                val final = stream.finish()
                runCatching {
                    finalizeRow(session, stream, final, toolCallsJson = null, usage = usage)
                }
                if (session.activeStream === stream) session.activeStream = null
            }
            publishSnapshot(session, StreamingSnapshot())
            session.ui.update {
                it.copy(
                    streaming = StreamingState(),
                    stalled = false,
                    turnActivity = TurnActivity.Idle,
                )
            }
            throw ce
        } catch (t: Exception) {
            Log.e(TAG, "Stream round failed", t)
            failure = chatRepository.describeFailure(params, t)
        }

        stream.finish()
        flusher.cancel()
        writer.cancel()
        stallJob.cancel()
        runCatching { flusher.join() }
        runCatching { writer.join() }
        runCatching { stallJob.join() }
        session.ui.update { it.copy(stalled = false) }
        if (accumulator.previewCalls().isNotEmpty()) {
            publishLivePreviews(session, accumulator, force = true)
        }
        val final = stream.finish()
        val finalized = accumulator.finalize()
        if (accumulator.droppedWithoutName.isNotEmpty()) {
            Log.w(
                TAG,
                "Dropped tool calls without a name: " + accumulator.droppedWithoutName.joinToString(),
            )
        }
        val cutOff = lastFinishReason == "length"
        val nativeCalls = finalized.map { call ->
            ToolCall(call.stableId, call.name, call.rawArguments)
        }
        val toolCalls = if (nativeCalls.isNotEmpty()) {
            nativeCalls
        } else {
            parseTextToolCalls(stream.toolCallBlocks())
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
            finalizeRow(session, stream, final, toolCallsJson, usage)
        }
        // Keep the turn active while tools run; only this round's text is
        // cleared. Clear the overlay before exposing the stored DB row so a
        // shorter partial copy can never replace the live snapshot.
        publishSnapshot(session, StreamingSnapshot())
        session.ui.update { it.copy(streaming = StreamingState(active = true)) }
        if (toolCalls.isNotEmpty()) {
            val previous = session.ui.value.liveTools.associateBy { it.callId }
            session.ui.update {
                it.copy(
                    liveTools = toolCalls.map { call ->
                        val old = previous[call.id]
                        buildLiveTool(
                            callId = call.id,
                            name = call.name,
                            rawArguments = call.arguments,
                            status = old?.status ?: "preparing",
                            startedAt = old?.startedAt ?: 0L,
                        )
                    },
                )
            }
            if (session.ui.value.turnActivity !is TurnActivity.RunningTool) {
                val first = toolCalls.first()
                session.ui.update {
                    it.copy(
                        turnActivity = TurnActivity.PreparingTool(
                            first.id,
                            first.name.ifBlank { "tool" },
                        ),
                    )
                }
            }
        } else {
            session.ui.update {
                it.copy(liveTools = emptyList(), turnActivity = TurnActivity.Idle)
            }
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
    private suspend fun executeTools(
        session: TurnSession,
        chatId: Long,
        tools: AgentTools,
        calls: List<ToolCall>,
    ): ToolRunResult {
        var allArgsError = calls.isNotEmpty()
        var failure: TurnFailure? = null
        val cachedResults = mutableMapOf<String, AgentTools.ToolResult>()
        for (call in calls) {
            // The phase changes before the first suspend call so the preparing
            // row is replaced by its running row without a frame of nothing.
            val startedAt = SystemClock.elapsedRealtime()
            markLiveRunning(session, call, startedAt)
            val messageId = chatRepository.addToolMessage(
                chatId = chatId,
                callId = call.id,
                name = call.name,
                argsJson = call.arguments,
                status = "running",
                output = "",
            )
            val cacheKey = call.name + "\u0000" + call.arguments.trim()
            // The gate: the built-in skill must be loaded before any other
            // tool is used. A blocked call gets a notice instead of a result.
            if (call.name != "load_skill" && !session.gateDisabled && !coreSkillLoaded(session)) {
                session.gateBlocks++
                allArgsError = false
                chatRepository.updateToolMessage(messageId, GATE_MESSAGE, "notice")
                if (session.gateBlocks >= MAX_GATE_BLOCKS) {
                    session.gateDisabled = true
                }
                continue
            }
            val cached = if (call.arguments.isNotBlank()) cachedResults[cacheKey] else null
            if (cached != null) {
                chatRepository.updateToolMessage(messageId, cached.output, cached.status, cached.meta)
                if (!cached.argsError) allArgsError = false
                continue
            }
            val latest = AtomicReference("")
            val done = AtomicBoolean(false)
            val updater = appScope.launch(Dispatchers.IO) {
                var lastWritten = ""
                while (!done.get()) {
                    delay(1_000)
                    val text = latest.get()
                    if (text.isNotEmpty() && text != lastWritten) {
                        lastWritten = text
                        runCatching {
                            chatRepository.updateToolMessage(messageId, capOutput(text), "running")
                        }
                    }
                }
            }
            try {
                val result = tools.executeFromJson(call.name, call.arguments) { output ->
                    latest.set(output)
                }
                done.set(true)
                updater.join()
                session.stoppedToolName = null
                if (call.name == "load_skill" && result.status == "ok" &&
                    skillNameOf(call.arguments).equals(SkillRepository.CORE_NAME, ignoreCase = true)
                ) {
                    session.coreLoaded = true
                }
                chatRepository.updateToolMessage(messageId, result.output, result.status, result.meta)
                if (!result.argsError) allArgsError = false
                if (call.arguments.isNotBlank()) cachedResults[cacheKey] = result
            } catch (ce: CancellationException) {
                // Stop the progress writer before writing the final status, so
                // a late 100 ms update can never put the row back to running.
                done.set(true)
                session.stoppedToolName = call.name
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
        session.ui.update {
            it.copy(
                liveTools = it.liveTools.filter { tool -> tool.cancelled },
                turnActivity = TurnActivity.Connecting("Loading..."),
            )
        }
        return ToolRunResult(allArgsFailed = allArgsError, failure = failure)
    }

    /**
     * True when the built-in skill was loaded in this conversation: either
     * earlier in this turn or in a message that is still sent (after the last
     * compaction).
     */
    private suspend fun coreSkillLoaded(session: TurnSession): Boolean {
        // The flag is checked first, so a long turn does not read the whole
        // history for every tool call. A compaction clears it.
        if (session.coreLoaded) return true
        val messages = chatRepository.getMessages(session.chatId)
        val compaction = messages.lastOrNull {
            it.kind == "compaction" && it.compactionState == "done"
        }?.orderIndex ?: -1
        val loaded = messages.any { message ->
            message.orderIndex > compaction &&
                message.roleEnum == Role.TOOL &&
                message.toolName == "load_skill" &&
                message.toolStatus == "ok" &&
                skillNameOf(message.toolArgsJson.orEmpty())
                    .equals(SkillRepository.CORE_NAME, ignoreCase = true)
        }
        // The flag follows the messages, so a compaction resets it.
        session.coreLoaded = loaded
        return loaded
    }

    /** The name of a `load_skill` call. */
    private fun skillNameOf(arguments: String): String {
        if (arguments.isBlank()) return ""
        return runCatching {
            val element = KnoxJson.parseToJsonElement(arguments)
            val obj = element as? JsonObject ?: return@runCatching ""
            (obj["name"] as? JsonPrimitive)?.content.orEmpty()
        }.getOrDefault("")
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
        val validTools = setOf(
            "bash",
            "read",
            "write",
            "edit",
            "present_files",
            "web_search",
            "web_fetch",
            "load_skill",
        )
        return blocks.mapNotNull { block ->
            val obj = runCatching {
                KnoxJson.parseToJsonElement(ToolCallAccumulator.stripJsonFences(block)) as? JsonObject
            }.getOrNull() ?: return@mapNotNull null
            val nameElement = obj["name"]
            val name = if (nameElement is JsonPrimitive && nameElement !is JsonNull) {
                nameElement.content
            } else {
                null
            }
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

    // ------------------------------------------------------- turn helpers

    private fun resetTurnUi(session: TurnSession) {
        session.ui.update {
            it.copy(
                turnActivity = TurnActivity.Idle,
                stalled = false,
                liveTools = emptyList(),
            )
        }
    }

    /** Stop: preparing/running rows become quiet cancelled rows, skeletons go. */
    private fun cancelLiveTools(session: TurnSession) {
        session.ui.update { state ->
            state.copy(
                liveTools = state.liveTools.map { tool ->
                    if (tool.cancelled) {
                        tool
                    } else {
                        tool.copy(
                            status = "cancelled",
                            startedAt = 0L,
                            skeletonPaths = emptyList(),
                        )
                    }
                },
            )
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
            "write", "edit", "read", "present_files", "load_skill", "" -> ""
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
    private fun publishLivePreviews(
        session: TurnSession,
        accumulator: ToolCallAccumulator,
        force: Boolean,
    ) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - session.lastLivePreviewAt < 200L) return
        session.lastLivePreviewAt = now
        val previews = accumulator.previewCalls()
        if (previews.isEmpty()) return
        val previous = session.ui.value.liveTools.associateBy { it.callId }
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
        session.ui.update { it.copy(liveTools = items) }
        if (session.ui.value.turnActivity is TurnActivity.RunningTool) return
        val active = items.lastOrNull { it.name.isNotBlank() } ?: items.last()
        session.ui.update {
            it.copy(turnActivity = TurnActivity.PreparingTool(active.callId, active.displayName))
        }
    }

    /** Running is set before any suspend DB/tool work, so the row never blinks out. */
    private fun markLiveRunning(session: TurnSession, call: ToolCall, startedAt: Long) {
        val item = buildLiveTool(call.id, call.name, call.arguments, "running", startedAt)
        session.ui.update { state ->
            val withoutOtherRunning = state.liveTools.filter {
                it.callId == call.id || it.status != "running"
            }
            val next = if (withoutOtherRunning.any { it.callId == call.id }) {
                withoutOtherRunning.map { if (it.callId == call.id) item else it }
            } else {
                withoutOtherRunning + item
            }
            state.copy(
                liveTools = next,
                turnActivity = TurnActivity.RunningTool(call.id, call.name, startedAt),
            )
        }
    }

    /**
     * Overlay guard: for the same message the live snapshot only moves
     * forward (version and text length); a stale shorter copy is ignored.
     * Clearing (messageId null) is always applied.
     */
    private fun publishSnapshot(session: TurnSession, snapshot: StreamingSnapshot) {
        synchronized(session.snapshotLock) {
            val current = session.ui.value.streamingSnapshot
            val id = snapshot.messageId
            if (id != null && id == current.messageId) {
                if (snapshot.version < current.version) return
                if (snapshot.reasoning.length < current.reasoning.length ||
                    snapshot.answer.length < current.answer.length
                ) {
                    return
                }
            }
            session.ui.update { it.copy(streamingSnapshot = snapshot) }
        }
    }

    // ------------------------------------------------------------- models

    private suspend fun activeLocalModel(current: AppSettings): LocalModelEntity? {
        if (!current.localModelsEnabled) return null
        if (current.activeProviderId != AppSettings.LOCAL_PROVIDER_ID) return null
        if (current.activeModelId.isBlank()) return null
        return localModelRepository.get(current.activeModelId)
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
        // instructions, the temperature and the max token limit.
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

    private fun capOutput(text: String): String {
        if (text.length <= MAX_OUTPUT) return text
        val half = MAX_OUTPUT / 2
        return text.take(half) + "\n...[truncated]...\n" + text.takeLast(half)
    }

    private companion object {
        const val TAG = "TurnRunner"
        const val MAX_OUTPUT = 20 * 1024
        const val CUT_OFF_MESSAGE =
            "Response was cut off (max tokens) before the arguments were complete."

        /** The answer of the gate when a tool is used before the core skill. */
        const val GATE_MESSAGE =
            "Load the built-in skill first: call load_skill with {\"name\":\"knox\"}, " +
                "then repeat this call."

        /** After this many blocks the gate stops for the rest of the turn. */
        const val MAX_GATE_BLOCKS = 2

        /** The reason of a file whose source cannot be read any more. */
        const val UNREADABLE_REASON = "The file could not be read."
    }
}
