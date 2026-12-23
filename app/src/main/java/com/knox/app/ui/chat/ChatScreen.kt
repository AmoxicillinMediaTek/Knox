package com.knox.app.ui.chat

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import com.knox.app.AppContainer
import com.knox.app.R
import com.knox.app.data.db.ChatEntity
import com.knox.app.data.export.StoredAttachment
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxConfirmDialog
import com.knox.app.ui.components.KnoxDialog
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxIconButton
import com.knox.app.ui.components.KnoxInputField
import com.knox.app.ui.components.KnoxOverlayHost
import com.knox.app.ui.components.LocalOverlayPresence
import com.knox.app.ui.nav.KnoxDrawerState
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import com.knox.app.util.AttachmentKind
import com.knox.app.util.AttachmentLoader
import com.knox.app.util.AttachmentResult
import com.knox.app.util.PendingAttachment
import com.knox.app.util.copyToClipboard
import com.knox.app.util.findActivity
import com.knox.app.util.shareText
import com.knox.app.util.toast
import com.knox.app.vm.ChatViewModel
import com.knox.app.vm.CompactionStream
import com.knox.app.vm.LiveToolUi
import com.knox.app.vm.StreamingSnapshot
import com.knox.app.vm.StreamingState
import com.knox.app.vm.TurnActivity
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private data class ScrollButtonMetrics(
    val distance: Float,
    val viewport: Float,
    val itemCount: Int,
    val atBottom: Boolean,
)

@Composable
fun ChatScreen(
    container: AppContainer,
    drawerState: KnoxDrawerState,
    drawerWidth: Dp,
    isStartDestination: Boolean,
    onOpenSettings: () -> Unit,
    onOpenProviders: () -> Unit,
    onOpenThirdPartyProviders: () -> Unit,
    onOpenLocalModels: () -> Unit,
    onOpenFile: (chatId: Long, path: String) -> Unit,
    onOpenIde: (chatId: Long?, path: String?, line: Int?) -> Unit,
) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val viewModel: ChatViewModel = viewModel(factory = container.chatViewModelFactory)

    val chats by viewModel.searchResults.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val rows by viewModel.chatRows.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val models by viewModel.enabledModels.collectAsStateWithLifecycle()
    val allLocalModels by viewModel.localModels.collectAsStateWithLifecycle()
    val localModels = if (settings.localModelsEnabled) allLocalModels else emptyList()
    val streaming by viewModel.streaming.collectAsStateWithLifecycle()
    val turnActivity by viewModel.turnActivity.collectAsStateWithLifecycle()
    val liveTools by viewModel.liveTools.collectAsStateWithLifecycle()
    val stalled by viewModel.stalled.collectAsStateWithLifecycle()
    val activeChatId by viewModel.activeChatId.collectAsStateWithLifecycle()
    val compactionStream by viewModel.compactionStream.collectAsStateWithLifecycle()
    val contextUsage by viewModel.contextUsage.collectAsStateWithLifecycle()
    val memoryWarning by viewModel.memoryWarning.collectAsStateWithLifecycle()
    val hasSomethingToCompact by viewModel.hasSomethingToCompact.collectAsStateWithLifecycle()
    val isTurnActive by viewModel.isTurnActive.collectAsStateWithLifecycle()
    val pendingReturn by container.ideBridge.pending.collectAsStateWithLifecycle()
    val pendingProjectId by viewModel.pendingProjectId.collectAsStateWithLifecycle()
    val pendingProjectName by produceState<String?>(null, pendingProjectId) {
        value = pendingProjectId?.let { id ->
            withContext(Dispatchers.IO) { container.database.projectDao().getById(id)?.name }
        }
    }
    val composerFocus = remember { FocusRequester() }
    var composerFocusTick by remember { mutableIntStateOf(0) }
    val keyboardController = LocalSoftwareKeyboardController.current

    val loadToolMeta: suspend (Long) -> String? = remember(container.chatRepository) {
        { id -> container.chatRepository.getToolMeta(id) }
    }
    val ensureMetaSummary: suspend (Long) -> String? = remember(container.chatRepository) {
        { id -> container.chatRepository.ensureToolMetaSummary(id) }
    }
    val openFileFromChat: (String) -> Unit = remember(activeChatId, onOpenFile) {
        { path ->
            val id = activeChatId
            if (id != null && id > 0L) onOpenFile(id, path)
        }
    }
    val installAlpine: () -> Unit = remember(container.alpineManager) {
        { container.alpineManager.install() }
    }

    // The composer belongs to a session, not to a chat id: the first send of a
    // new chat changes the chat id but keeps the session, so the text is never
    // re-keyed and never carried into another chat.
    var composerSession by rememberSaveable { mutableStateOf(0L) }
    var input by rememberSaveable(composerSession) { mutableStateOf("") }
    var attachments by remember { mutableStateOf(emptyList<PendingAttachment>()) }
    var showExitDialog by rememberSaveable { mutableStateOf(false) }
    var searchFocused by remember { mutableStateOf(false) }
    var showModelSettings by remember { mutableStateOf(false) }
    var selectText by remember { mutableStateOf<String?>(null) }
    var editingMessage by remember { mutableStateOf<ChatRow.User?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<Long>()) }
    var menuChat by remember { mutableStateOf<ChatEntity?>(null) }
    var renameChat by remember { mutableStateOf<ChatEntity?>(null) }
    var deleteChatTarget by remember { mutableStateOf<ChatEntity?>(null) }
    var regenerateTarget by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(pendingReturn) {
        // Taking the request clears it, so it can never be applied twice.
        val request = container.ideBridge.consume() ?: return@LaunchedEffect
        if (request.chatId != null) {
            viewModel.selectChat(request.chatId)
        } else if (request.newProjectId != null) {
            viewModel.newChatForProject(request.newProjectId)
        }
        val prefill = request.prefill
        if (prefill != null && input.isEmpty()) {
            input = prefill
            composerFocusTick++
        }
    }
    LaunchedEffect(composerFocusTick) {
        if (composerFocusTick > 0) {
            runCatching { composerFocus.requestFocus() }
            keyboardController?.show()
        }
    }


    val listState = rememberLazyListState()
    val density = LocalDensity.current
    // The follow loop reads the flag through a state holder, so the
    // controller itself is never recreated.
    val turnActiveFlag = remember { mutableStateOf(false) }
    SideEffect { turnActiveFlag.value = isTurnActive }
    val scrollController = remember(listState, density) {
        ChatScrollController(
            listState = listState,
            spacingPx = with(density) { 16.dp.toPx() },
            anchorHeightPx = with(density) { 1.dp.toPx() },
            dragThresholdPx = with(density) { 24.dp.toPx() },
            turnActive = { turnActiveFlag.value },
        )
    }
    LaunchedEffect(scrollController) {
        launch { scrollController.observeDragInteractions() }
        launch { scrollController.observeReachedBottom() }
        launch { scrollController.runFollowLoop() }
    }
    LaunchedEffect(Unit) { scrollController.onStart() }
    LaunchedEffect(activeChatId) { scrollController.onStart() }

    var showScrollToBottom by remember { mutableStateOf(false) }
    LaunchedEffect(scrollController) {
        var shown = false
        snapshotFlow {
            val state = scrollController.listState
            val info = state.layoutInfo
            val itemCount = (info.totalItemsCount - 1).coerceAtLeast(0)
            val visible = info.visibleItemsInfo
            val last = visible.lastOrNull()
            val average = if (visible.isEmpty()) {
                0f
            } else {
                visible.sumOf { it.size } / visible.size.toFloat()
            }
            val contentEnd = info.viewportEndOffset - info.afterContentPadding
            val hidden = last?.let {
                (it.offset + it.size - contentEnd).coerceAtLeast(0)
            } ?: 0
            val after = last?.let { info.totalItemsCount - it.index - 1 } ?: 0
            val distance = hidden + after * average
            val viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
            ScrollButtonMetrics(
                distance = distance.toFloat(),
                viewport = viewport.toFloat(),
                itemCount = itemCount,
                atBottom = !state.canScrollForward,
            )
        }.distinctUntilChanged().collect { metrics ->
            val next = when {
                // Hysteresis: once visible, stay until under half a viewport;
                // always hide at the bottom or with fewer than 6 items.
                shown && (
                    metrics.atBottom ||
                        metrics.itemCount < 6 ||
                        metrics.distance < metrics.viewport * 0.5f
                    ) -> false

                !shown && !metrics.atBottom &&
                    metrics.itemCount >= 6 &&
                    metrics.distance >= metrics.viewport -> true

                else -> shown
            }
            if (next != shown) {
                shown = next
                showScrollToBottom = next
            }
        }
    }

    // Persist the live stream when the app is sent to the background.
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateAsState()
    val focusManager = LocalFocusManager.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.persistStreamingNow()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(showModelSettings) {
        viewModel.setModelSettingsOpen(showModelSettings)
    }

    // The drawer width comes from the root BoxWithConstraints; it is only used
    // once it is measured (greater than zero) and every offset is clamped.
    val drawerWidthPx = with(LocalDensity.current) { drawerWidth.toPx() }
        .let { if (it.isFinite() && it > 0f) it else 0f }
    SideEffect { drawerState.updateWidth(drawerWidthPx) }
    val drawerProgress = drawerState.progress
    val drawerClosed = drawerProgress <= 0.001f && drawerState.target <= 0.001f
    LaunchedEffect(drawerClosed, searchFocused) {
        if (drawerClosed && searchFocused) focusManager.clearFocus()
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNullOrEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = mutableListOf<PendingAttachment>()
            var unsupported = false
            uris.forEach { uri ->
                when (val result = AttachmentLoader.load(context, uri, System.nanoTime())) {
                    is AttachmentResult.Ok -> loaded.add(result.attachment)
                    AttachmentResult.Unsupported -> unsupported = true
                    AttachmentResult.Failed -> Unit
                }
            }
            if (loaded.isNotEmpty()) attachments = attachments + loaded
            if (unsupported) context.toast("Unsupported file")
        }
    }

    val activeProvider = providers.firstOrNull { it.id == settings.activeProviderId }
    val activeLocal = localModels.firstOrNull {
        settings.activeProviderId == com.knox.app.data.prefs.AppSettings.LOCAL_PROVIDER_ID &&
            it.id == settings.activeModelId
    }
    val activeModelValid = if (activeLocal != null) {
        activeLocal.status == "ready" && settings.activeModelId.isNotBlank()
    } else {
        activeProvider != null && settings.activeModelId.isNotBlank() &&
            models.any { it.providerId == activeProvider.id && it.modelId == settings.activeModelId }
    }
    val modelSetting = settings.settingFor(settings.activeProviderId, settings.activeModelId)
    val sendEnabled = !streaming.active && (input.isNotBlank() || attachments.isNotEmpty()) && activeModelValid

    val compactHint = when {
        streaming.active -> "Wait for the reply to finish"
        !activeModelValid -> "Select a model first"
        !hasSomethingToCompact -> "Nothing to compact"
        else -> null
    }

    val doSend: () -> Unit = {
        val typed = input.trim()
        if (typed.isNotEmpty() || attachments.isNotEmpty()) {
            val inlineBlocks = attachments
                .filter { it.kind == AttachmentKind.TEXT }
                .map { "Attached file: ${it.name}\n\n${it.textContent.orEmpty()}" }
            val body = buildString {
                append(typed)
                if (inlineBlocks.isNotEmpty()) {
                    if (typed.isNotEmpty()) append("\n\n")
                    append(inlineBlocks.joinToString("\n\n"))
                }
            }.trim()
            val stored = attachments
                .filter { it.kind == AttachmentKind.IMAGE }
                .mapNotNull { attachment -> attachment.dataUrl?.let { StoredAttachment("image", attachment.name, it) } }
            val accepted = viewModel.send(body, stored)
            scrollController.onSend()
            if (accepted) {
                // The composer is only written by the user, the one-shot IDE
                // prefill and the edit flow. Nothing puts the sent text back.
                input = ""
                attachments = emptyList()
                editingMessage = null
            }
        }
    }

    val copyText: (String) -> Unit = { text ->
        context.copyToClipboard(text)
        context.toast("Copied")
    }

    val drawerOpen: () -> Unit = { drawerState.open(scope) }
    val drawerClose: () -> Unit = { drawerState.close(scope) }

    val overlayActive = (LocalOverlayPresence.current?.activeCount ?: 0) > 0
    // The drawer owns Back while it is open or still animating: it closes
    // first and the app is never closed behind it.
    val drawerOwnsBack = drawerProgress > 0.001f || drawerState.target > 0.001f
    val exitHandlerEnabled = isStartDestination &&
        lifecycleState == Lifecycle.State.RESUMED &&
        !drawerOwnsBack &&
        !overlayActive &&
        !selecting &&
        editingMessage == null &&
        selectText == null &&
        !searchFocused &&
        !showExitDialog

    // Lowest-priority handler on the chat destination: inner layers (drawer,
    // sheets/dialogs, selection, edit) consume Back first, and the start
    // destination asks for confirmation before closing the app.
    BackHandler(enabled = exitHandlerEnabled) {
        showExitDialog = true
    }

    BackHandler(
        enabled = selectText != null || editingMessage != null || selecting,
    ) {
        when {
            selectText != null -> selectText = null
            editingMessage != null -> editingMessage = null
            else -> {
                selecting = false
                selectedIds = emptySet()
            }
        }
    }

    // Leaving the chat route must not leave any overlay state behind.
    DisposableEffect(Unit) {
        onDispose {
            // A pending IDE request must not survive leaving the chat.
            container.ideBridge.consume()
            showExitDialog = false
            showModelSettings = false
            viewModel.setModelSettingsOpen(false)
            selectText = null
            editingMessage = null
            selecting = false
            selectedIds = emptySet()
            menuChat = null
            renameChat = null
            deleteChatTarget = null
            regenerateTarget = null
        }
    }

    CompositionLocalProvider(
        LocalOpenInIde provides { chatId, path, line -> onOpenIde(chatId, path, line) },
        LocalChatManualToggle provides { scrollController.onManualToggle() },
        LocalExpandedState provides viewModel.expansions,
    ) {
    Box(Modifier.fillMaxSize().background(colors.background)) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { translationX = drawerWidthPx * drawerProgress },
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                ChatTopBar(
                    onMenu = drawerOpen,
                    onOpenIde = { onOpenIde(activeChatId, null, null) },
                    onNewChat = {
                        editingMessage = null
                        composerSession++
                        input = ""
                        attachments = emptyList()
                        viewModel.setSearchQuery("")
                        scrollController.onStart()
                        viewModel.newChat()
                    },
                )
                Box(Modifier.weight(1f)) {
                    MessageList(
                        controller = scrollController,
                        rows = rows,
                        streaming = streaming,
                        streamingSnapshot = viewModel.streamingSnapshot,
                        chatId = activeChatId ?: 0L,
                        turnActivity = turnActivity,
                        liveTools = liveTools,
                        stalled = stalled,
                        compactionStream = compactionStream,
                        showEmpty = rows.isEmpty() && !streaming.active,
                        noProviders = (providers.isEmpty() || !settings.thirdPartyEnabled) &&
                            localModels.none { it.status == "ready" },
                        editingMessageId = editingMessage?.id,
                        onOpenProviders = onOpenProviders,
                        onCopy = copyText,
                        onSelect = { selectText = it },
                        onShare = { context.shareText(it) },
                        onStartEdit = { editingMessage = it },
                        onCancelEdit = { editingMessage = null },
                        onSendEdit = { message, text ->
                            editingMessage = null
                            scrollController.onSend()
                            viewModel.editAndRegenerate(message.orderIndex, message.attachments, text)
                        },
                        onRegenerate = { firstId, isLast ->
                            scrollController.onSend()
                            if (isLast) viewModel.regenerate(firstId) else regenerateTarget = firstId
                        },
                        onRetryCompaction = { id, content -> viewModel.retryCompaction(id, content) },
                        onOpenFile = openFileFromChat,
                        onDownloadAlpine = installAlpine,
                        onOpenThirdPartyProviders = onOpenThirdPartyProviders,
                        onOpenLocalModels = onOpenLocalModels,
                        projectName = pendingProjectName,
                        onClearProject = { viewModel.clearPendingProject() },
                        loadToolMeta = loadToolMeta,
                        ensureMetaSummary = ensureMetaSummary,
                    )
                    ScrollToBottomButton(
                        visible = showScrollToBottom,
                        onClick = { scrollController.goToBottom() },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 12.dp),
                    )
                }
                Composer(
                    input = input,
                    onInputChange = { input = it },
                    attachments = attachments,
                    onRemoveAttachment = { id -> attachments = attachments.filterNot { it.id == id } },
                    onPickFiles = { filePicker.launch(arrayOf("*/*")) },
                    onOpenModelSettings = { showModelSettings = true },
                    streaming = streaming.active,
                    sendEnabled = sendEnabled,
                    onSend = doSend,
                    onStop = viewModel::stop,
                    focusRequester = composerFocus,
                )
            }
        }

        if (drawerProgress > 0.001f && drawerWidthPx > 0f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f * drawerProgress))
                    .pointerInput(Unit) { detectTapGestures { drawerClose() } },
            )
        }

        if (drawerWidthPx > 0f) {
            val rawOffset = (drawerProgress - 1f) * drawerWidthPx
            val safeOffset = if (!rawOffset.isFinite()) {
                Log.w("KnoxDrawer", "Drawer offset was not finite; using 0")
                0f
            } else {
                rawOffset.coerceIn(-drawerWidthPx, 0f).also {
                    if (it != rawOffset) Log.w("KnoxDrawer", "Drawer offset $rawOffset out of range; clamped to $it")
                }
            }
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(drawerWidth)
                    .offset { IntOffset(safeOffset.roundToInt(), 0) },
            ) {
                SidebarContent(
                    chats = chats,
                    activeChatId = activeChatId,
                    searchQuery = searchQuery,
                    onSearchChange = viewModel::setSearchQuery,
                    onSearchFocusChange = { searchFocused = it },
                    onSelectChat = { id ->
                        editingMessage = null
                        // Another chat starts with an empty composer.
                        composerSession++
                        scrollController.onStart()
                        viewModel.selectChat(id)
                        drawerClose()
                    },
                    onChatLongPress = { menuChat = it },
                    selecting = selecting,
                    selectedIds = selectedIds,
                    onStartSelecting = {
                        selecting = true
                        selectedIds = emptySet()
                    },
                    onStopSelecting = {
                        selecting = false
                        selectedIds = emptySet()
                    },
                    onToggleSelected = { id ->
                        selectedIds = if (selectedIds.contains(id)) selectedIds - id else selectedIds + id
                    },
                    onDeleteSelected = {
                        viewModel.deleteChats(selectedIds.toList())
                        selectedIds = emptySet()
                        selecting = false
                    },
                    onOpenSettings = {
                        // The route change snaps the drawer closed without animation.
                        onOpenSettings()
                    },
                )
            }
        }

        if (drawerWidthPx > 0f && drawerProgress < 0.99f) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .width(22.dp)
                    .pointerInput(drawerWidthPx) {
                        detectHorizontalDragGestures(
                            onDragStart = { scope.launch { drawerState.stop() } },
                            onDragEnd = { scope.launch { drawerState.settle() } },
                            onDragCancel = { scope.launch { drawerState.settle() } },
                            onHorizontalDrag = { change, amount ->
                                change.consume()
                                scope.launch { drawerState.dragBy(amount) }
                            },
                        )
                    },
            )
        }

        KnoxOverlayHost(if (showModelSettings) Unit else null) {
            ModelSettingsSheet(
                models = models,
                localModels = localModels,
                providers = providers,
                thirdPartyEnabled = settings.thirdPartyEnabled,
                activeProviderId = settings.activeProviderId,
                activeModelId = settings.activeModelId,
                effort = modelSetting.effort,
                thinking = modelSetting.sendThinking,
                tools = modelSetting.tools,
                contextUsage = contextUsage,
                contextOverride = if (activeLocal != null) activeLocal.nCtx else modelSetting.contextOverride,
                compactHint = compactHint,
                onSelectModel = { providerId, modelId -> viewModel.selectModel(providerId, modelId) },
                onSelectLocal = { model -> viewModel.selectModel(
                    com.knox.app.data.prefs.AppSettings.LOCAL_PROVIDER_ID,
                    model.id,
                ) },
                onRemoveCustom = { modelDatabaseId -> viewModel.removeCustomModel(modelDatabaseId) },
                onUseModelId = { providerId, modelId -> viewModel.useCustomModel(providerId, modelId) },
                onEffortChange = viewModel::setModelEffort,
                onThinkingChange = viewModel::setModelSendThinking,
                onToolsChange = viewModel::setModelTools,
                onContextOverride = viewModel::setModelContextOverride,
                onCompact = { focus ->
                    showModelSettings = false
                    scrollController.goToBottom()
                    viewModel.compact(focus)
                },
                onDismiss = { showModelSettings = false },
            )
        }

        KnoxOverlayHost(memoryWarning) { warning ->
            KnoxConfirmDialog(
                title = "This model may not fit in memory",
                message = "It needs about ${formatMemory(warning.neededBytes)} and about " +
                    "${formatMemory(warning.availableBytes)} is free. Load anyway?",
                confirmText = "Load anyway",
                onConfirm = { viewModel.loadAnyway() },
                onDismiss = { viewModel.dismissMemoryWarning() },
            )
        }

        KnoxOverlayHost(selectText) { text ->
            SelectSheet(text = text, onDismiss = { selectText = null })
        }

        KnoxOverlayHost(regenerateTarget) { target ->
            KnoxConfirmDialog(
                title = "Regenerate this reply?",
                message = "Regenerating removes this reply and every message after it.",
                confirmText = "Regenerate",
                onConfirm = {
                    regenerateTarget = null
                    scrollController.onSend()
                    viewModel.regenerate(target)
                },
                onDismiss = { regenerateTarget = null },
            )
        }

        KnoxOverlayHost(deleteChatTarget) { chat ->
            KnoxConfirmDialog(
                title = "Delete this chat?",
                message = "Its workspace files will be deleted too. This cannot be undone.",
                confirmText = "Delete",
                onConfirm = { viewModel.deleteChat(chat.id) },
                onDismiss = { deleteChatTarget = null },
            )
        }

        KnoxOverlayHost(menuChat) { chat ->
            KnoxDialog(onDismiss = { menuChat = null }) {
                KText(chat.title, style = KnoxTheme.typography.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    KnoxButton("Rename", onClick = {
                        renameChat = chat
                        menuChat = null
                    }, filled = false)
                    Spacer(Modifier.width(10.dp))
                    KnoxButton("Delete", onClick = {
                        deleteChatTarget = chat
                        menuChat = null
                    }, danger = true)
                }
            }
        }

        KnoxOverlayHost(renameChat) { chat ->
            RenameChatDialog(
                initial = chat.title,
                onRename = { title ->
                    viewModel.renameChat(chat.id, title)
                    renameChat = null
                },
                onDismiss = { renameChat = null },
            )
        }

        KnoxOverlayHost(if (showExitDialog) Unit else null) {
            KnoxDialog(onDismiss = { showExitDialog = false }) {
                KText(
                    "Exit Knox?",
                    color = colors.textPrimary,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = scaledSp(18f),
                    ),
                )
                Spacer(Modifier.height(10.dp))
                KText(
                    "Do you want to close the app?",
                    color = colors.textSecondary,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontSize = scaledSp(15f),
                    ),
                )
                Spacer(Modifier.height(22.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ExitDialogButton(
                        text = "Cancel",
                        background = colors.surface,
                        textColor = colors.textPrimary,
                        borderColor = colors.border,
                        modifier = Modifier.weight(1f),
                        onClick = { showExitDialog = false },
                    )
                    ExitDialogButton(
                        text = "Exit",
                        background = colors.accent,
                        textColor = colors.onAccent,
                        borderColor = null,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showExitDialog = false
                            context.findActivity()?.finish()
                        },
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun ExitDialogButton(
    text: String,
    background: Color,
    textColor: Color,
    borderColor: Color?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(shape)
            .background(background)
            .then(if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        KText(
            text,
            color = textColor,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontSize = scaledSp(15f),
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun ChatTopBar(onMenu: () -> Unit, onOpenIde: () -> Unit, onNewChat: () -> Unit) {
    val colors = KnoxTheme.colors
    Box(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .size(40.dp)
                .clip(RoundedCornerShape(50))
                .clickable { onMenu() },
            contentAlignment = Alignment.Center,
        ) {
            KnoxIcon(painterResource(R.drawable.ic_menu), "Open menu", Modifier.size(22.dp), colors.textPrimary)
        }
        Row(
            Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KnoxIconButton(
                imageVector = Icons.Outlined.FolderOpen,
                contentDescription = "Open code workspace",
                onClick = onOpenIde,
                modifier = Modifier.semantics {
                    role = Role.Button
                    contentDescription = "Open code workspace"
                },
                tint = colors.textPrimary,
                background = colors.surface,
                borderColor = colors.border,
                size = 40.dp,
                iconSize = 22.dp,
            )
            Spacer(Modifier.width(8.dp))
            KnoxIconButton(
                imageVector = Icons.Outlined.AddComment,
                contentDescription = "New chat",
                onClick = onNewChat,
                tint = colors.textPrimary,
                size = 40.dp,
                iconSize = 22.dp,
            )
        }
    }
}

@Composable
private fun MessageList(
    controller: ChatScrollController,
    rows: List<ChatRow>,
    streaming: StreamingState,
    streamingSnapshot: StateFlow<StreamingSnapshot>,
    chatId: Long,
    turnActivity: TurnActivity,
    liveTools: List<LiveToolUi>,
    stalled: Boolean,
    compactionStream: CompactionStream?,
    showEmpty: Boolean,
    noProviders: Boolean,
    editingMessageId: Long?,
    onOpenProviders: () -> Unit,
    onOpenThirdPartyProviders: () -> Unit,
    onCopy: (String) -> Unit,
    onSelect: (String) -> Unit,
    onShare: (String) -> Unit,
    onStartEdit: (ChatRow.User) -> Unit,
    onCancelEdit: () -> Unit,
    onSendEdit: (ChatRow.User, String) -> Unit,
    onRegenerate: (Long, Boolean) -> Unit,
    onRetryCompaction: (Long, String) -> Unit,
    onOpenFile: (String) -> Unit,
    onDownloadAlpine: () -> Unit,
    onOpenLocalModels: () -> Unit,
    projectName: String?,
    onClearProject: () -> Unit,
    loadToolMeta: suspend (Long) -> String?,
    ensureMetaSummary: suspend (Long) -> String?,
) {
    val lastTurnKey = remember(rows) {
        rows.lastOrNull { it is ChatRow.Turn }?.key
    }
    val storedSteps = remember(rows) {
        rows.asSequence()
            .filterIsInstance<ChatRow.Turn>()
            .flatMap { it.entries.asSequence() }
            .flatMap { it.steps.asSequence() }
            .toList()
    }
    val storedCallIds = remember(storedSteps) { storedSteps.map { it.callId }.toSet() }
    val storedRunning = storedSteps.any { it.running }
    val visibleLiveTools = remember(liveTools, storedCallIds, storedRunning) {
        val visible = liveTools.filter { it.callId !in storedCallIds }
        // Only one live indicator at a time: cancelled rows stay visible as
        // quiet history, and while a stored row is already spinning the live
        // preparing rows wait for their turn.
        val active = if (storedRunning) null else visible.lastOrNull { !it.cancelled }
        visible.filter { it.cancelled || it === active }
    }
    val showActivity = turnActivity is TurnActivity.Connecting ||
        visibleLiveTools.isNotEmpty() ||
        stalled

    LazyColumn(
        state = controller.listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (showEmpty) {
            item(key = "empty", contentType = 5) {
                Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(
                        noProviders = noProviders,
                        onAddProvider = onOpenProviders,
                        projectName = projectName,
                        onClearProject = onClearProject,
                    )
                }
            }
        }
        items(
            items = rows,
            key = { it.key },
            contentType = { it.contentType },
        ) { row ->
            when (row) {
                is ChatRow.User -> UserMessageRow(
                    message = row,
                    editing = editingMessageId == row.id,
                    onCopy = { onCopy(row.content) },
                    onSelect = { onSelect(row.content) },
                    onShare = { onShare(row.content) },
                    onStartEdit = { onStartEdit(row) },
                    onCancelEdit = onCancelEdit,
                    onSendEdit = { text -> onSendEdit(row, text) },
                )

                is ChatRow.Turn -> {
                    val isLast = row.key == lastTurnKey
                    AiTurnRow(
                        row = row,
                        chatId = chatId,
                        actionsVisible = !streaming.active,
                        isLastTurn = isLast,
                        onCopy = onCopy,
                        onShare = onShare,
                        onRegenerate = {
                            row.firstId?.let { id -> onRegenerate(id, isLast) }
                        },
                        onCopyCode = onCopy,
                        onOpenFile = onOpenFile,
                        onDownloadAlpine = onDownloadAlpine,
                        onOpenThirdPartyProviders = onOpenThirdPartyProviders,
                        onOpenLocalModels = onOpenLocalModels,
                        loadToolMeta = loadToolMeta,
                        ensureMetaSummary = ensureMetaSummary,
                    )
                }

                is ChatRow.Compaction -> CompactionMessageBlock(
                    row = row,
                    streamingText = compactionStream
                        ?.takeIf { it.messageId == row.id }
                        ?.text,
                    onCopyCode = onCopy,
                    onRetry = { onRetryCompaction(row.id, row.content) },
                )
            }
        }
        if (streaming.active && streaming.messageId != null) {
            item(key = "streaming:${streaming.messageId}", contentType = 3) {
                StreamingMessageRow(
                    state = streaming,
                    streamingSnapshot = streamingSnapshot,
                    onCopyCode = onCopy,
                )
            }
        }
        if (showActivity) {
            item(key = "turn-activity", contentType = 6) {
                TurnActivitySection(
                    activity = turnActivity,
                    liveTools = visibleLiveTools,
                    stalled = stalled,
                )
            }
        }
        item(key = CHAT_BOTTOM_ANCHOR_KEY, contentType = 4) {
            Spacer(Modifier.fillMaxWidth().height(1.dp))
        }
    }
}

@Composable
private fun ScrollToBottomButton(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KnoxTheme.colors
    val light = colors.background.luminance() > 0.5f
    val fill = if (light) Color.White else Color(0xFF262626)
    val borderColor = if (light) Color(0xFFD0D0D0) else Color(0xFF333333)
    val iconTint = if (light) colors.textPrimary else Color.White
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val fade by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = if (visible) 150 else 100),
        label = "scrollToBottomAlpha",
    )
    val zoom by animateFloatAsState(
        targetValue = if (visible) 1f else 0.8f,
        animationSpec = tween(durationMillis = if (visible) 150 else 100),
        label = "scrollToBottomScale",
    )
    Box(
        modifier
            .size(40.dp)
            .graphicsLayer {
                alpha = fade * (if (pressed && visible) 0.8f else 1f)
                scaleX = zoom
                scaleY = zoom
            }
            .clip(CircleShape)
            .background(fill)
            .border(1.dp, borderColor, CircleShape)
            .then(
                if (visible) {
                    Modifier
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Button,
                            onClick = onClick,
                        )
                        .semantics { contentDescription = "Scroll to bottom" }
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        KnoxIcon(Icons.Outlined.ArrowDownward, null, Modifier.size(20.dp), iconTint)
    }
}

@Composable
private fun EmptyState(
    noProviders: Boolean,
    onAddProvider: () -> Unit,
    projectName: String?,
    onClearProject: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        KnoxIcon(painterResource(R.drawable.ic_knox_mark), "Knox", Modifier.size(64.dp), colors.accent)
        Spacer(Modifier.height(20.dp))
        KText("Hi. How can I help?", style = KnoxTheme.typography.greeting)
        if (projectName != null) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                KText(
                    "Project: $projectName",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small,
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .clickable { onClearProject() },
                    contentAlignment = Alignment.Center,
                ) {
                    KnoxIcon(Icons.Outlined.Close, "Remove project", Modifier.size(13.dp), colors.textSecondary)
                }
            }
        }
        if (noProviders) {
            Spacer(Modifier.height(24.dp))
            KnoxButton("Set up a model", onClick = onAddProvider, leading = Icons.Outlined.Add)
        }
    }
}

@Composable
private fun SelectSheet(text: String, onDismiss: () -> Unit) {
    com.knox.app.ui.components.KnoxBottomSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            KText("Select text", style = KnoxTheme.typography.row)
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Column {
                    SelectionContainer {
                        KText(text, style = KnoxTheme.typography.body)
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun RenameChatDialog(
    initial: String,
    onRename: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    KnoxDialog(onDismiss) {
        KText("Rename chat", style = KnoxTheme.typography.title)
        Spacer(Modifier.height(14.dp))
        KnoxInputField(
            value = text,
            onValueChange = { text = it },
            placeholder = "Chat title",
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            KnoxButton("Cancel", onDismiss, filled = false)
            Spacer(Modifier.width(10.dp))
            KnoxButton(
                "Rename",
                onClick = { onRename(text.trim()) },
                enabled = text.isNotBlank(),
            )
        }
    }
}

private fun formatMemory(bytes: Long): String {
    if (bytes <= 0L) return "0 GB"
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    return String.format(java.util.Locale.US, "%.1f GB", gb)
}
