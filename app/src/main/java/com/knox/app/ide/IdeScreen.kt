package com.knox.app.ide

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.knox.app.AppContainer
import com.knox.app.data.prefs.AppSettings
import com.knox.app.data.prefs.IdeAutoSave
import com.knox.app.ui.components.FollowEndBlock
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxDialog
import com.knox.app.ui.components.KnoxDropdown
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxInputField
import com.knox.app.ui.components.KnoxSpinner
import com.knox.app.ui.components.KnoxSwitch
import com.knox.app.ui.chat.TurnNotice
import com.knox.app.ui.chat.TurnNoticeAction
import com.knox.app.ui.chat.TurnNoticeSeverity
import com.knox.app.ui.chat.DiffView
import com.knox.app.ui.markdown.MarkdownText
import com.knox.app.ui.markdown.answerMarkdownStyle
import com.knox.app.ui.nav.KnoxDrawerState
import com.knox.app.ui.nav.drawerEdgeSwipe
import com.knox.app.ui.nav.drawerScrimGestures
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import com.knox.app.ui.components.KnoxBottomSheet
import com.knox.app.ui.components.KnoxConfirmDialog
import com.knox.app.ui.components.KnoxSheetBody
import com.knox.app.util.copyToClipboard
import com.knox.app.util.toast
import com.knox.app.viewer.EditorLanguages
import com.knox.app.viewer.ImagePane
import com.knox.app.viewer.InfoPane
import com.knox.app.viewer.KnoxCodeEditor
import com.knox.app.viewer.KnoxSoraEditor
import com.knox.app.viewer.SearchBar
import com.knox.app.viewer.SegmentChip
import com.knox.app.viewer.SymbolBar
import com.knox.app.viewer.humanSize
import com.knox.app.viewer.shareViewerFile
import com.knox.app.viewer.ViewerContent
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.PublishSearchResultEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticDetail
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticRegion
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticsContainer
import io.github.rosemoe.sora.widget.EditorSearcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import com.knox.app.util.startEllipsis

@Composable
fun IdeScreen(
    container: AppContainer,
    projectKey: String?,
    openPath: String?,
    line: Int?,
    onBack: () -> Unit,
    onOpenAlpineSettings: () -> Unit,
) {
    val factory = remember(projectKey, openPath, line) {
        container.ideViewModelFactory(projectKey, openPath, line)
    }
    // The key keeps one ViewModel per project/open-file combination, so a
    // reused back stack entry never keeps the previous project's state.
    val viewModel: IdeViewModel = viewModel(
        key = "ide:$projectKey:$openPath:$line",
        factory = factory,
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val appSettings by container.settingsRepository.settings.collectAsStateWithLifecycle(
        initialValue = AppSettings(),
        lifecycle = lifecycleOwner.lifecycle,
    )
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val light = colors.background.luminance() > 0.5f
    val compactTopBar = LocalConfiguration.current.screenWidthDp < 400
    val drawerState = remember { KnoxDrawerState() }

    var editor by remember { mutableStateOf<KnoxSoraEditor?>(null) }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }
    var cursorLine by remember { mutableIntStateOf(0) }
    var cursorColumn by remember { mutableIntStateOf(0) }
    var selectionLength by remember { mutableIntStateOf(0) }

    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var replaceOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var replaceQuery by rememberSaveable { mutableStateOf("") }
    var matchCase by rememberSaveable { mutableStateOf(false) }
    var searchIndex by remember { mutableIntStateOf(0) }
    var searchCount by remember { mutableIntStateOf(0) }

    var overflowOpen by remember { mutableStateOf(false) }
    var runMenuOpen by remember { mutableStateOf(false) }
    var runPanelVisible by rememberSaveable { mutableStateOf(true) }
    var runPanelMaximized by rememberSaveable { mutableStateOf(false) }
    var runTick by remember { mutableLongStateOf(0L) }

    var switcherOpen by remember { mutableStateOf(false) }
    var newProjectOpen by remember { mutableStateOf(false) }
    var cloneOpen by remember { mutableStateOf(false) }
    var runConfigsOpen by remember { mutableStateOf(false) }
    var runConfigsStartAdd by remember { mutableStateOf(false) }
    var gitSettingsOpen by remember { mutableStateOf(false) }
    var problemsOpen by remember { mutableStateOf(false) }
    var findFilesOpen by remember { mutableStateOf(false) }
    var ideSettingsOpen by remember { mutableStateOf(false) }
    var branchSheetOpen by remember { mutableStateOf(false) }
    var stashSheetOpen by remember { mutableStateOf(false) }
    var projectMenuTarget by remember { mutableStateOf<StandaloneProjectRow?>(null) }
    var projectRenameTarget by remember { mutableStateOf<StandaloneProjectRow?>(null) }
    var projectDeleteTarget by remember { mutableStateOf<StandaloneProjectRow?>(null) }
    var rowMenuTarget by remember { mutableStateOf<IdeTreeRow?>(null) }
    var tabMenuTarget by remember { mutableStateOf<IdeTab?>(null) }
    var closeTabTarget by remember { mutableStateOf<IdeTab?>(null) }
    var closeManyTarget by remember { mutableStateOf<List<String>?>(null) }
    var newEntryParent by remember { mutableStateOf<String?>(null) }
    var newEntryIsFolder by remember { mutableStateOf(false) }
    var newEntryDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<IdeTreeRow?>(null) }
    var deleteTarget by remember { mutableStateOf<IdeTreeRow?>(null) }
    var goToLineOpen by remember { mutableStateOf(false) }
    var goToLineInput by remember { mutableStateOf("") }
    var exitSaveOpen by remember { mutableStateOf(false) }
    var markerLine by remember { mutableIntStateOf(-1) }
    var markerX by remember { mutableIntStateOf(0) }
    var markerY by remember { mutableIntStateOf(0) }
    var alpineDialog by remember { mutableStateOf(false) }
    var restartRunDialog by remember { mutableStateOf(false) }
    var configureAfterIdentity by remember { mutableStateOf(false) }
    var bulkCloseOpen by remember { mutableStateOf(false) }
    var commitMenuTarget by remember { mutableStateOf<com.knox.app.ide.git.GitCommitUi?>(null) }
    var commitBranchTarget by remember { mutableStateOf<com.knox.app.ide.git.GitCommitUi?>(null) }
    var commitCheckoutTarget by remember { mutableStateOf<com.knox.app.ide.git.GitCommitUi?>(null) }
    var commitBranchName by remember { mutableStateOf("") }
    var discardTarget by remember { mutableStateOf<com.knox.app.ide.git.GitChange?>(null) }
    var remoteEditName by remember { mutableStateOf("") }
    var remoteEditUrl by remember { mutableStateOf("") }
    var remoteDialogOpen by remember { mutableStateOf(false) }
    var selectOutputText by remember { mutableStateOf<String?>(null) }

    val activeTab = state.activeTab
    val textTab = activeTab?.takeIf { it.mode == IdeTabMode.TEXT }
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val openFile = textTab?.path

    DisposableEffect(Unit) {
        viewModel.startFileObservers()
        onDispose {
            viewModel.updateViewport(
                tabId = viewModel.activeTab()?.id ?: "",
                scrollX = editor?.offsetX ?: 0,
                scrollY = editor?.offsetY ?: 0,
            )
            viewModel.onPageLeave()
            container.appScope.launch { drawerState.snapClosed() }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.updateViewport(
            tabId = viewModel.activeTab()?.id ?: "",
            scrollX = editor?.offsetX ?: 0,
            scrollY = editor?.offsetY ?: 0,
        )
        viewModel.onAppBackground()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { context.toast(it) }
    }
    LaunchedEffect(state.exitToChat) {
        if (state.exitToChat) {
            viewModel.consumeExitToChat()
            onBack()
        }
    }
    LaunchedEffect(state.gitIdentityPrompt) {
        if (state.gitIdentityPrompt) configureAfterIdentity = false
    }
    LaunchedEffect(state.cloneState.projectId) {
        if (state.cloneState.projectId != null) {
            cloneOpen = false
        }
    }
    LaunchedEffect(state.run?.phase, state.run?.running) {
        if (state.run != null) runPanelVisible = true
    }
    LaunchedEffect(state.activeTabId) {
        canUndo = editor?.canUndo() ?: false
        canRedo = editor?.canRedo() ?: false
        cursorLine = 0
        cursorColumn = 0
        selectionLength = 0
        runCatching { editor?.searcher?.stopSearch() }
        searchCount = 0
        searchIndex = 0
    }
    LaunchedEffect(state.run?.running, state.run?.startedAt) {
        while (state.run?.running == true) {
            runTick = System.currentTimeMillis()
            delay(1_000)
        }
    }
    LaunchedEffect(editor, activeTab?.id) {
        val current = editor ?: return@LaunchedEffect
        val tab = viewModel.state.value.activeTab ?: return@LaunchedEffect
        val restore = viewModel.takeRestore(tab.id)
        if (restore != null) {
            runCatching {
                val line = restore.line.coerceIn(0, (current.lineCount - 1).coerceAtLeast(0))
                val column = restore.column.coerceIn(0, current.text.getColumnCount(line))
                current.setSelection(line, column)
                current.getScroller().forceFinished(true)
                current.getScroller().startScroll(restore.scrollX, restore.scrollY, 0, 0, 0)
            }
        }
        canUndo = current.canUndo()
        canRedo = current.canRedo()
    }

    DisposableEffect(editor, activeTab?.id) {
        val current = editor
        val tab = activeTab
        if (current == null || tab == null) {
            onDispose { }
        } else {
            val receipts = mutableListOf<io.github.rosemoe.sora.event.SubscriptionReceipt<*>>()
            receipts += current.subscribeEvent(ContentChangeEvent::class.java) { event, _ ->
                // A programmatic text swap (tab switch, reload) is not an edit.
                if (event.action == ContentChangeEvent.ACTION_SET_NEW_TEXT) {
                    return@subscribeEvent
                }
                viewModel.onEditorChanged(tab.id, current.text.toString())
                canUndo = current.canUndo()
                canRedo = current.canRedo()
            }
            receipts += current.subscribeEvent(SelectionChangeEvent::class.java) { event, _ ->
                viewModel.onEditorSelection(tab.id, event.left.line, event.left.column)
                cursorLine = event.left.line
                cursorColumn = event.left.column
                selectionLength = runCatching {
                    if (event.isSelected) {
                        val start = current.text.getCharIndex(event.left.line, event.left.column)
                        val end = current.text.getCharIndex(event.right.line, event.right.column)
                        (end - start).coerceAtLeast(0)
                    } else {
                        0
                    }
                }.getOrDefault(0)
                val searcher = current.searcher
                if (searcher.hasQuery()) {
                    searchCount = searcher.matchedPositionCount
                    val index = searcher.currentMatchedPositionIndex
                    searchIndex = if (index >= 0) index + 1 else 0
                }
            }
            receipts += current.subscribeEvent(PublishSearchResultEvent::class.java) { _, _ ->
                val searcher = current.searcher
                if (searcher.hasQuery()) {
                    searchCount = searcher.matchedPositionCount
                    val index = searcher.currentMatchedPositionIndex
                    searchIndex = if (index >= 0) index + 1 else 0
                } else {
                    searchCount = 0
                    searchIndex = 0
                }
            }
            onDispose {
                receipts.forEach { runCatching { it.unsubscribe() } }
            }
        }
    }

    // Search in the active tab.
    LaunchedEffect(editor, searchOpen, searchQuery, matchCase, textTab?.id) {
        val current = editor ?: return@LaunchedEffect
        if (!searchOpen || searchQuery.isBlank() || textTab == null) {
            runCatching { current.searcher.stopSearch() }
            searchCount = 0
            searchIndex = 0
            return@LaunchedEffect
        }
        runCatching {
            current.searcher.search(
                searchQuery,
                EditorSearcher.SearchOptions(
                    if (matchCase) EditorSearcher.SearchOptions.TYPE_NORMAL
                    else EditorSearcher.SearchOptions.TYPE_NORMAL,
                    !matchCase,
                ),
            )
        }
    }

    // Apply diagnostics to the active tab with char indexes at apply time.
    LaunchedEffect(
        editor,
        textTab?.id,
        state.problems.editorProblems,
        state.problems.buildProblems,
        state.problems.version,
        state.settings.checkProblems,
    ) {
        val current = editor ?: return@LaunchedEffect
        if (textTab == null || !state.settings.checkProblems) {
            current.setDiagnostics(null)
            current.setGutterMarkers(null)
            return@LaunchedEffect
        }
        val problems = viewModel.problemsForActiveFile()
        val container = DiagnosticsContainer(false)
        val markers = IntArray(current.lineCount) { 0 }
        val regions = mutableListOf<DiagnosticRegion>()
        runCatching {
            problems.forEach { problem ->
                val line = (problem.line - 1).coerceIn(0, (current.lineCount - 1).coerceAtLeast(0))
                if (line !in markers.indices) return@forEach
                markers[line] = max(markers[line], if (problem.severity == IdeSeverity.ERROR) 3 else 2)
                val column = (problem.column - 1).coerceIn(0, current.text.getColumnCount(line))
                val start = current.text.getCharIndex(line, column)
                val lineEnd = current.text.getCharIndex(line, current.text.getColumnCount(line))
                val end = min(current.text.length, max(start + 1, lineEnd))
                val severity = if (problem.severity == IdeSeverity.ERROR) DiagnosticRegion.SEVERITY_ERROR
                else DiagnosticRegion.SEVERITY_WARNING
                regions.add(
                    DiagnosticRegion(
                        start,
                        max(start + 1, end),
                        severity,
                        0,
                        DiagnosticDetail(problem.message),
                    ),
                )
            }
            current.setDiagnostics(container.also { it.addDiagnostics(regions) })
            current.setGutterMarkers(markers)
        }
    }

    val requestClose: () -> Unit = {
        if (drawerState.progress > 0.001f || drawerState.target > 0.001f) {
            drawerState.close(scope)
        } else if (searchOpen) {
            searchOpen = false
            replaceOpen = false
            runCatching { editor?.searcher?.stopSearch() }
        } else if (activeTab?.conflict == true) {
            // conflict dialog is handled below
        } else if (state.modifiedCount > 0) {
            exitSaveOpen = true
        } else {
            onBack()
        }
    }
    BackHandler { requestClose() }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val file = activeTab?.imageFile ?: viewModel.fileFor(activeTab?.path.orEmpty())
        if (uri != null && file != null) {
            scope.launch {
                val ok = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        file.inputStream().use { input -> input.copyTo(output) }
                    }
                }.isSuccess
                context.toast(if (ok) "Saved" else "Could not save file")
            }
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val measured = maxWidth > 0.dp
        val screenHeight = maxHeight
        val drawerWidth = if (measured) {
            (maxWidth * 0.72f).coerceIn(280.dp, 360.dp)
        } else {
            0.dp
        }
        val drawerWidthPx = with(density) { drawerWidth.toPx() }.let {
            if (it.isFinite() && it > 0f) it else 0f
        }
        androidx.compose.runtime.SideEffect { drawerState.updateWidth(drawerWidthPx) }
        val drawerProgress = drawerState.progress
        val drawerOffset = (drawerProgress - 1f) * drawerWidthPx
        val safeDrawerOffset = if (!drawerOffset.isFinite()) 0f
        else drawerOffset.coerceIn(-drawerWidthPx, 0f)

        Box(
            Modifier
                .fillMaxSize()
                .drawerEdgeSwipe(drawerState, scope),
        ) {
            Column(Modifier.fillMaxSize()) {
                IdeTopBar(
                    projectTitle = (state.project as? IdeProjectState.Ready)?.title ?: "Knox IDE",
                    canUndo = canUndo,
                    canRedo = canRedo,
                    canSave = activeTab?.dirty == true && textTab != null,
                    running = state.run?.running == true,
                    hasConfig = state.runConfigs.any { it.id == state.selectedRunId },
                    onMenu = { drawerState.open(scope) },
                    onOverflow = { overflowOpen = true },
                    onUndo = { editor?.undo() },
                    onRedo = { editor?.redo() },
                    onSave = { viewModel.saveActive(manual = true) },
                    onRun = {
                        if (state.run?.running == true) {
                            restartRunDialog = true
                        } else {
                            val config = state.runConfigs.firstOrNull { it.id == state.selectedRunId }
                            if (config == null) {
                                runConfigsStartAdd = true
                                runConfigsOpen = true
                            } else if (!viewModel.alpineReady()) {
                                alpineDialog = true
                            } else {
                                viewModel.runConfig(config)
                            }
                        }
                    },
                    onRunMenu = { runMenuOpen = true },
                    onSparkle = { viewModel.prepareAskAi() },
                )
                if (activeTab != null) {
                    IdeBreadcrumb(
                        project = (state.project as? IdeProjectState.Ready)?.title.orEmpty(),
                        path = activeTab.path,
                        header = activeTab.diffHeader,
                    )
                }
                IdeTabStrip(
                    tabs = state.tabs,
                    activeId = state.activeTabId,
                    light = light,
                    onActivate = { tab ->
                        scope.launch { drawerState.snapClosed() }
                        viewModel.activateTab(tab.id, editor?.offsetX ?: 0, editor?.offsetY ?: 0)
                    },
                    onClose = { tab ->
                        if (tab.dirty) closeTabTarget = tab else viewModel.closeTab(tab.id)
                    },
                    onLongPress = { tabMenuTarget = it },
                )
                val notice = state.notice
                if (notice != null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (light) Color(0xFFFFF4E5) else Color(0xFF2A2117))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KText(
                            notice,
                            color = Color(0xFFF59E0B),
                            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                            modifier = Modifier.weight(1f),
                        )
                        KText(
                            "Dismiss",
                            color = colors.accent,
                            style = KnoxTheme.typography.small.copy(fontWeight = FontWeight.Bold),
                            modifier = Modifier.clickable { viewModel.clearNotice() }.padding(6.dp),
                        )
                    }
                }
                if (state.saveError != null) {
                    TurnNotice(
                        severity = TurnNoticeSeverity.ERROR,
                        title = state.saveError!!.message,
                        message = "",
                        details = state.saveError!!.details,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        actions = {
                            TurnNoticeAction("Dismiss") { viewModel.dismissSaveError() }
                        },
                    )
                }
                if (searchOpen) {
                    SearchBar(
                        query = searchQuery,
                        onQueryChange = {
                            searchQuery = it
                            searchIndex = 0
                        },
                        matchCase = matchCase,
                        onToggleMatchCase = { matchCase = !matchCase },
                        index = searchIndex,
                        count = searchCount,
                        onPrevious = { runCatching { editor?.searcher?.gotoPrevious() } },
                        onNext = { runCatching { editor?.searcher?.gotoNext() } },
                        onClose = {
                            searchOpen = false
                            replaceOpen = false
                            runCatching { editor?.searcher?.stopSearch() }
                        },
                        replaceOpen = replaceOpen,
                        onToggleReplace = { replaceOpen = !replaceOpen },
                        replaceQuery = replaceQuery,
                        onReplaceQueryChange = { replaceQuery = it },
                        onReplace = { runCatching { editor?.searcher?.replaceCurrentMatch(replaceQuery) } },
                        onReplaceAll = {
                            runCatching {
                                editor?.searcher?.replaceAll(replaceQuery) { }
                            }
                        },
                    )
                }
                if (activeTab?.staleBanner == true) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (light) Color(0xFFFFF4E5) else Color(0xFF2A2117))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KText(
                            "This file changed on disk.",
                            color = Color(0xFFF59E0B),
                            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                            modifier = Modifier.weight(1f),
                        )
                        KText(
                            "Reload",
                            color = colors.accent,
                            style = KnoxTheme.typography.small.copy(fontWeight = FontWeight.Bold),
                            modifier = Modifier.clickable { viewModel.reloadTab(activeTab.id) }.padding(6.dp),
                        )
                        KText(
                            "Keep mine",
                            color = colors.accent,
                            style = KnoxTheme.typography.small.copy(fontWeight = FontWeight.Bold),
                            modifier = Modifier.clickable { viewModel.keepMine(activeTab.id) }.padding(6.dp),
                        )
                    }
                }
                if (activeTab?.missing == true && textTab != null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (light) Color(0xFFFFEEEE) else Color(0xFF2A1717))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KText(
                            "File was deleted on disk.",
                            color = colors.danger,
                            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                            modifier = Modifier.weight(1f),
                        )
                        KText(
                            "Save to recreate",
                            color = colors.accent,
                            style = KnoxTheme.typography.small.copy(fontWeight = FontWeight.Bold),
                            modifier = Modifier
                                .clickable { viewModel.saveTab(activeTab.id, manual = true) }
                                .padding(6.dp),
                        )
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            KnoxSpinner(size = 24.dp, color = colors.textSecondary)
                        }

                        state.project == IdeProjectState.None -> {
                            NoProjectState(
                                onCreate = { newProjectOpen = true },
                                onClone = { cloneOpen = true },
                            )
                        }

                        activeTab == null -> {
                            EmptyEditorState()
                        }

                        activeTab.mode == IdeTabMode.IMAGE -> {
                            val file = activeTab.imageFile
                            if (file != null) {
                                ImagePane(
                                    file = file,
                                    onShare = { shareViewerFile(context, file, activeTab.mime) },
                                    onSave = { saveLauncher.launch(file.name) },
                                )
                            }
                        }

                        activeTab.mode == IdeTabMode.INFO -> {
                            InfoPane(
                                name = activeTab.name,
                                info = ViewerContent.Info(
                                    extension = activeTab.infoExtension,
                                    size = activeTab.infoSize,
                                    mime = activeTab.mime,
                                    binary = activeTab.infoBinary,
                                ),
                                onShare = {
                                    viewModel.fileFor(activeTab.path)?.let { file ->
                                        shareViewerFile(context, file, activeTab.mime)
                                    }
                                },
                                onSave = { saveLauncher.launch(activeTab.name) },
                            )
                        }

                        activeTab.mode == IdeTabMode.DIFF -> {
                            val diff = activeTab.diff
                            Column(Modifier.fillMaxSize()) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(if (light) Color(0xFFF5F5F5) else Color(0xFF161618))
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    KText(
                                        "${activeTab.diffHeader.orEmpty()} · ${activeTab.path}",
                                        color = colors.textSecondary,
                                        style = TextStyle(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = scaledSp(12f),
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (activeTab.diffCanOpenFile) {
                                        KText(
                                            "Open file",
                                            color = colors.accent,
                                            style = KnoxTheme.typography.small.copy(fontWeight = FontWeight.Bold),
                                            modifier = Modifier
                                                .clickable { viewModel.openFile(activeTab.path) }
                                                .padding(8.dp),
                                        )
                                    }
                                }
                                if (diff != null && diff.note != null) {
                                    KText(
                                        diff.note,
                                        color = colors.textSecondary,
                                        style = KnoxTheme.typography.small,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                                if (diff != null) {
                                    DiffView(
                                        diff = diff,
                                        cacheKey = activeTab.id.hashCode().toLong(),
                                        modifier = Modifier.weight(1f).padding(8.dp),
                                    )
                                }
                            }
                        }

                        textTab != null -> {
                            val markdown = textTab.name.endsWith(".md", true) ||
                                textTab.name.endsWith(".markdown", true)
                            Column(Modifier.fillMaxSize()) {
                                if (markdown) {
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        SegmentChip(
                                            "Code",
                                            !textTab.markdownPreview,
                                            light,
                                            onClick = { viewModel.toggleMarkdownPreview(textTab.id) },
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        SegmentChip(
                                            "Preview",
                                            textTab.markdownPreview,
                                            light,
                                            onClick = { viewModel.toggleMarkdownPreview(textTab.id) },
                                        )
                                    }
                                }
                                if (markdown && textTab.markdownPreview) {
                                    Column(
                                        Modifier
                                            .fillMaxSize()
                                            .background(if (light) Color.White else colors.background)
                                            .verticalScroll(rememberScrollState())
                                            .padding(16.dp),
                                    ) {
                                        MarkdownText(
                                            markdown = viewModel.contentFor(textTab.id)?.toString().orEmpty(),
                                            style = answerMarkdownStyle(),
                                            onCopyCode = {
                                                context.copyToClipboard(it)
                                                context.toast("Copied")
                                            },
                                        )
                                    }
                                } else {
                                    KnoxCodeEditor(
                                        modifier = Modifier.fillMaxSize(),
                                        fileName = textTab.name,
                                        fontSize = appSettings.editorFontSize,
                                        wordWrap = appSettings.editorWordWrap,
                                        light = light,
                                        editable = !textTab.readOnly,
                                        autoComplete = true,
                                        tabWidth = state.settings.tabWidth,
                                        lineNumbers = state.settings.lineNumbers,
                                        indentGuides = state.settings.indentGuides,
                                        content = viewModel.contentFor(textTab.id),
                                        onMarkerTap = { tappedLine ->
                                            val current = editor
                                            markerLine = tappedLine
                                            if (current != null) {
                                                markerX = current.getCharOffsetX(
                                                    tappedLine.coerceIn(0, (current.lineCount - 1).coerceAtLeast(0)),
                                                    0,
                                                ).roundToInt().coerceAtLeast(0)
                                                markerY = current.getCharOffsetY(
                                                    tappedLine.coerceIn(0, (current.lineCount - 1).coerceAtLeast(0)),
                                                    0,
                                                ).roundToInt().coerceAtLeast(0)
                                            }
                                        },
                                        onEditorReady = { editor = it },
                                    )
                                }
                            }
                        }
                    }
                    if (activeTab?.conflict == true) {
                        KnoxDialog(onDismiss = { viewModel.cancelConflict(activeTab.id) }) {
                            KText("This file changed on disk", style = KnoxTheme.typography.title)
                            Spacer(Modifier.height(8.dp))
                            KText(
                                "Overwrite it, or reload and lose your edits?",
                                color = colors.textSecondary,
                                style = KnoxTheme.typography.body,
                            )
                            Spacer(Modifier.height(16.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                KnoxButton(
                                    "Cancel",
                                    onClick = { viewModel.cancelConflict(activeTab.id) },
                                    filled = false,
                                )
                                Spacer(Modifier.width(8.dp))
                                KnoxButton(
                                    "Reload",
                                    onClick = { viewModel.resolveConflictReload(activeTab.id) },
                                    filled = false,
                                )
                                Spacer(Modifier.width(8.dp))
                                KnoxButton(
                                    "Overwrite",
                                    onClick = { viewModel.resolveConflictSave(activeTab.id) },
                                )
                            }
                        }
                    }
                    if (markerLine >= 0) {
                        val lineProblems = viewModel.problemsForActiveFile().filter { it.line - 1 == markerLine }
                        if (lineProblems.isEmpty()) {
                            markerLine = -1
                        } else {
                            Box(
                                Modifier
                                    .offset { IntOffset(markerX, markerY) }
                                    .size(1.dp),
                            ) {
                                KnoxDropdown(
                                    expanded = true,
                                    onDismiss = { markerLine = -1 },
                                    anchor = { Box(Modifier.size(1.dp)) },
                                ) {
                                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                        lineProblems.take(4).forEach { problem ->
                                            Row(verticalAlignment = Alignment.Top) {
                                                KnoxIcon(
                                                    if (problem.severity == IdeSeverity.ERROR) Icons.Outlined.ErrorOutline
                                                    else Icons.Outlined.WarningAmber,
                                                    null,
                                                    Modifier.size(16.dp),
                                                    if (problem.severity == IdeSeverity.ERROR) Color(0xFFFF5C5C)
                                                    else Color(0xFFFBBF24),
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Column(Modifier.weight(1f)) {
                                                    KText(
                                                        problem.message,
                                                        color = colors.textPrimary,
                                                        style = KnoxTheme.typography.small,
                                                    )
                                                    KText(
                                                        "${problem.line}:${problem.column} · ${problem.source}",
                                                        color = colors.textSecondary,
                                                        style = KnoxTheme.typography.small.copy(fontSize = scaledSp(11f)),
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(8.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                val run = state.run
                val panelHeight = if (runPanelMaximized) screenHeight * 0.85f
                else minOf(screenHeight * 0.40f, 320.dp)
                AnimatedVisibility(
                    visible = run != null && runPanelVisible,
                    enter = slideInVertically(tween(300)) { it } + fadeIn(tween(200)),
                    exit = slideOutVertically(tween(300)) { it } + fadeOut(tween(200)),
                ) {
                    if (run != null) {
                        RunPanel(
                            run = run,
                            height = panelHeight,
                            maximized = runPanelMaximized,
                            tick = runTick,
                            projectRoot = state.rootPath,
                            onToggleMaximize = { runPanelMaximized = !runPanelMaximized },
                            onStop = { viewModel.stopRun() },
                            onRerun = {
                                val config = state.runConfigs.firstOrNull { it.id == run.configId }
                                    ?: state.runConfigs.firstOrNull { it.id == state.selectedRunId }
                                if (config != null) {
                                    if (!viewModel.alpineReady()) alpineDialog = true
                                    else viewModel.runConfig(config)
                                }
                            },
                            onCopy = {
                                context.copyToClipboard(run.output)
                                context.toast("Copied")
                            },
                            onClear = { viewModel.clearRunOutput() },
                            onClose = { runPanelVisible = false },
                            onOpenPath = { path, line -> viewModel.openFile(path, line) },
                            onSelect = { selectOutputText = run.output },
                        )
                    }
                }
                val symbolBarVisible = imeVisible && textTab != null && !textTab.readOnly && !textTab.markdownPreview
                if (symbolBarVisible) {
                    SymbolBar { symbol ->
                        val insert = if (symbol == "Tab") " ".repeat(state.settings.tabWidth.coerceIn(2, 8)) else symbol
                        runCatching { editor?.commitText(insert, false, false) }
                    }
                }
                if (!imeVisible) {
                    IdeStatusBar(
                        line = cursorLine,
                        column = cursorColumn,
                        selection = selectionLength,
                        language = languageLabel(textTab?.name.orEmpty()),
                        lineEndings = textTab?.let { viewModel.lineEndings(it.id) } ?: "LF",
                        problems = viewModel.problemsForActiveFile(),
                        onOpenProblems = { problemsOpen = true },
                    )
                }
            }

            // Drawer scrim, only while open.
            if (drawerProgress > 0.001f && drawerWidthPx > 0f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.5f * drawerProgress))
                        .drawerScrimGestures(drawerState, scope),
                )
            }
            if (drawerWidthPx > 0f) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .width(drawerWidth)
                        .offset { IntOffset(safeDrawerOffset.roundToInt(), 0) }
                        .background(if (light) Color(0xFFF5F5F5) else Color(0xFF161618))
                        .border(
                            1.dp,
                            colors.border,
                            RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
                        )
                        .clip(RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)),
                ) {
                    IdeDrawer(
                        state = state,
                        viewModel = viewModel,
                        light = light,
                        onOpenSwitcher = { switcherOpen = true },
                        onNewFile = {
                            newEntryParent = ""
                            newEntryIsFolder = false
                            newEntryDialog = true
                        },
                        onNewFolder = {
                            newEntryParent = ""
                            newEntryIsFolder = true
                            newEntryDialog = true
                        },
                        onRefresh = { viewModel.refresh() },
                        onSelectFile = { path ->
                            viewModel.openFile(path)
                            drawerState.close(scope)
                        },
                        onRowMenu = { rowMenuTarget = it },
                        onBranch = { branchSheetOpen = true },
                        onStash = { stashSheetOpen = true },
                        onGitSettings = { gitSettingsOpen = true },
                        onGitRefresh = {
                            viewModel.refreshGitTab()
                            viewModel.loadGitHistory(reset = true)
                        },
                        onCommit = { message -> viewModel.commit(message) },
                        onStage = { viewModel.stage(it) },
                        onUnstage = { viewModel.unstage(it) },
                        onDiscard = { discardTarget = it },
                        onOpenDiff = { change, staged ->
                            if (staged) viewModel.openIndexDiff(change.path)
                            else viewModel.openWorkingDiff(change.path)
                        },
                        onLoadMoreHistory = { viewModel.loadGitHistory(reset = false) },
                        onExpandCommit = { viewModel.expandCommit(it) },
                        onOpenCommitFile = { hash, path -> viewModel.openCommitDiff(hash, path) },
                        onCommitMenu = { commitMenuTarget = it },
                        onInitRepo = { viewModel.initGitRepository() },
                        onClone = { cloneOpen = true },
                        onPull = { viewModel.pull(fetchOnly = false) },
                        onFetch = { viewModel.pull(fetchOnly = true) },
                        onPush = { viewModel.push() },
                        onCancelGit = { viewModel.cancelGitOperation() },
                        onStashCreate = { viewModel.stashCreate() },
                        onAbortMerge = { viewModel.abortMerge() },
                        onStashApply = { viewModel.stashApply(it) },
                        onStashPop = { viewModel.stashPop(it) },
                        onStashDrop = { viewModel.stashDrop(it) },
                        onDismissGitError = { viewModel.dismissGitError() },
                    )
                }
            }

            // The drawer edge swipe is attached to the screen root above, not
            // to an overlay: an overlay would swallow the taps, the
            // long-press selection and the marker taps of the editor below.

            // Overflow menu
            KnoxDropdown(
                expanded = overflowOpen,
                onDismiss = { overflowOpen = false },
                anchor = { Box(Modifier.size(1.dp)) },
            ) {
                IdeMenuRow("Find in file") {
                    overflowOpen = false
                    searchOpen = true
                }
                IdeMenuRow("Find in files") {
                    overflowOpen = false
                    findFilesOpen = true
                }
                IdeMenuRow("Go to line") {
                    overflowOpen = false
                    goToLineInput = (cursorLine + 1).toString()
                    goToLineOpen = true
                }
                IdeMenuRow("Save all") {
                    overflowOpen = false
                    viewModel.saveAll(manual = true)
                }
                if (compactTopBar) {
                    IdeMenuRow("Undo") {
                        overflowOpen = false
                        runCatching { editor?.undo() }
                    }
                    IdeMenuRow("Redo") {
                        overflowOpen = false
                        runCatching { editor?.redo() }
                    }
                }
                IdeMenuRow(if (appSettings.editorWordWrap) "Word wrap ✓" else "Word wrap") {
                    overflowOpen = false
                    viewModel.setEditorWordWrap(!appSettings.editorWordWrap)
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KText("Font size", color = colors.textPrimary, style = KnoxTheme.typography.body)
                    Spacer(Modifier.weight(1f))
                    KText(
                        "−",
                        color = colors.accent,
                        style = KnoxTheme.typography.title,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                viewModel.setEditorFontSize((appSettings.editorFontSize - 1f).coerceIn(10f, 28f))
                            }
                            .padding(horizontal = 6.dp),
                    )
                    KText(
                        "${appSettings.editorFontSize.toInt()}",
                        color = colors.textPrimary,
                        style = KnoxTheme.typography.body,
                    )
                    KText(
                        "+",
                        color = colors.accent,
                        style = KnoxTheme.typography.title,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                viewModel.setEditorFontSize((appSettings.editorFontSize + 1f).coerceIn(10f, 28f))
                            }
                            .padding(horizontal = 6.dp),
                    )
                }
                IdeMenuRow("Problems") {
                    overflowOpen = false
                    problemsOpen = true
                }
                IdeMenuRow(if (state.settings.showHidden) "Show hidden files ✓" else "Show hidden files") {
                    overflowOpen = false
                    viewModel.setShowHidden(!state.settings.showHidden)
                }
                IdeMenuRow("Close all tabs") {
                    overflowOpen = false
                    if (state.modifiedCount > 0) {
                        bulkCloseOpen = true
                    } else {
                        viewModel.closeAllTabs()
                    }
                }
                IdeMenuRow("IDE settings") {
                    overflowOpen = false
                    ideSettingsOpen = true
                }
                IdeMenuRow("Back to chat") {
                    overflowOpen = false
                    requestClose()
                }
            }

            // Run configuration dropdown.
            KnoxDropdown(
                expanded = runMenuOpen,
                onDismiss = { runMenuOpen = false },
                anchor = { Box(Modifier.size(1.dp)) },
            ) {
                state.runConfigs.forEach { config ->
                    IdeMenuRow(
                        label = config.name,
                        trailing = if (config.id == state.selectedRunId) "✓" else null,
                    ) {
                        runMenuOpen = false
                        viewModel.selectRunConfig(config.id)
                    }
                }
                if (state.runConfigs.isNotEmpty()) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.border))
                }
                IdeMenuRow("Edit configurations...") {
                    runMenuOpen = false
                    runConfigsStartAdd = false
                    runConfigsOpen = true
                }
                IdeMenuRow("Add configuration...") {
                    runMenuOpen = false
                    runConfigsStartAdd = true
                    runConfigsOpen = true
                }
            }

            if (state.cloneState.running) {
                // Keep a compact progress line while the clone runs.
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(colors.settingsCard)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    KText(
                        state.cloneState.task,
                        color = colors.textPrimary,
                        style = KnoxTheme.typography.small,
                    )
                }
            }
        }
    }

    // --------------------------------------------------------------- sheets

    if (switcherOpen) {
        ProjectSwitcherSheet(
            state = state,
            onDismiss = { switcherOpen = false },
            onOpenChatWorkspace = { chatId ->
                switcherOpen = false
                viewModel.openProject("chat:$chatId")
            },
            onOpenProject = { projectId ->
                switcherOpen = false
                viewModel.openProject("proj:$projectId")
            },
            onOpenChat = { chatId ->
                switcherOpen = false
                container.ideBridge.requestChat(chatId, null)
                viewModel.openProject(null, null, null)
                onBack()
            },
            onProjectMenu = { projectMenuTarget = it },
            onNewProject = {
                switcherOpen = false
                newProjectOpen = true
            },
            onClone = {
                switcherOpen = false
                cloneOpen = true
            },
        )
    }
    if (newProjectOpen) {
        NewProjectDialog(
            onDismiss = { newProjectOpen = false },
            onCreate = { name, readme ->
                newProjectOpen = false
                viewModel.createProject(name, readme)
            },
        )
    }
    if (cloneOpen) {
        CloneSheet(
            cloneState = state.cloneState,
            onDismiss = { cloneOpen = false },
            onClone = { url, folder, token, save, shallow ->
                viewModel.cloneRepository(url, folder, token, save, shallow)
            },
            onCancel = { viewModel.cancelClone() },
            onDismissError = { viewModel.dismissCloneError() },
        )
    }
    if (projectMenuTarget != null) {
        ProjectRowMenuSheet(
            project = projectMenuTarget!!,
            onDismiss = { projectMenuTarget = null },
            onRename = {
                projectRenameTarget = projectMenuTarget
                projectMenuTarget = null
            },
            onDelete = {
                projectDeleteTarget = projectMenuTarget
                projectMenuTarget = null
            },
        )
    }
    if (projectRenameTarget != null) {
        RenameProjectDialog(
            project = projectRenameTarget!!,
            onDismiss = { projectRenameTarget = null },
            onRename = { name ->
                viewModel.renameProject(projectRenameTarget!!.id, name)
                projectRenameTarget = null
            },
        )
    }
    if (projectDeleteTarget != null) {
        KnoxConfirmDialog(
            title = "Delete project?",
            message = "This deletes the project folder and all its files.",
            confirmText = "Delete",
            onConfirm = {
                viewModel.deleteProject(projectDeleteTarget!!.id)
                projectDeleteTarget = null
            },
            onDismiss = { projectDeleteTarget = null },
        )
    }
    if (rowMenuTarget != null) {
        RowMenuSheet(
            row = rowMenuTarget!!,
            onDismiss = { rowMenuTarget = null },
            onNewFile = {
                newEntryParent = if (rowMenuTarget!!.isDirectory) rowMenuTarget!!.relativePath
                else rowMenuTarget!!.relativePath.substringBeforeLast('/', "")
                newEntryIsFolder = false
                rowMenuTarget = null
                newEntryDialog = true
            },
            onNewFolder = {
                newEntryParent = if (rowMenuTarget!!.isDirectory) rowMenuTarget!!.relativePath
                else rowMenuTarget!!.relativePath.substringBeforeLast('/', "")
                newEntryIsFolder = true
                rowMenuTarget = null
                newEntryDialog = true
            },
            onRename = {
                renameTarget = rowMenuTarget
                rowMenuTarget = null
            },
            onDuplicate = {
                viewModel.duplicateEntry(rowMenuTarget!!.relativePath)
                rowMenuTarget = null
            },
            onDelete = {
                deleteTarget = rowMenuTarget
                rowMenuTarget = null
            },
            onCopyPath = {
                val file = viewModel.fileFor(rowMenuTarget!!.relativePath)
                if (file != null) {
                    context.copyToClipboard(file.absolutePath)
                    context.toast("Copied")
                }
                rowMenuTarget = null
            },
            onCopyRelative = {
                context.copyToClipboard(rowMenuTarget!!.relativePath)
                context.toast("Copied")
                rowMenuTarget = null
            },
            onShare = {
                viewModel.fileFor(rowMenuTarget!!.relativePath)?.let { file ->
                    shareViewerFile(context, file, com.knox.app.util.FileTypes.mimeFor(file.name))
                }
                rowMenuTarget = null
            },
            onRun = {
                viewModel.runFile(rowMenuTarget!!.relativePath)
                rowMenuTarget = null
            },
        )
    }
    if (newEntryDialog) {
        NewEntryDialog(
            isFolder = newEntryIsFolder,
            onDismiss = { newEntryDialog = false },
            onCreate = { raw ->
                viewModel.createEntry(newEntryParent.orEmpty(), raw, newEntryIsFolder)
            },
            onCreated = { newEntryDialog = false },
        )
    }
    if (renameTarget != null) {
        RenameEntryDialog(
            row = renameTarget!!,
            onDismiss = { renameTarget = null },
            onRename = { name ->
                viewModel.renameEntry(renameTarget!!.relativePath, name)
                renameTarget = null
            },
        )
    }
    if (deleteTarget != null) {
        val target = deleteTarget!!
        KnoxDialog(onDismiss = { deleteTarget = null }) {
            KText(
                if (target.isDirectory) "Delete folder ${target.name} and everything in it?"
                else "Delete ${target.name}? This can't be undone.",
                style = KnoxTheme.typography.title,
            )
            Spacer(Modifier.height(10.dp))
            KText(
                "This can't be undone.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.body,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton("Cancel", onClick = { deleteTarget = null }, filled = false)
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Delete",
                    onClick = {
                        viewModel.deleteEntry(target.relativePath)
                        deleteTarget = null
                    },
                    danger = true,
                )
            }
        }
    }
    if (tabMenuTarget != null) {
        TabMenuSheet(
            tab = tabMenuTarget!!,
            onDismiss = { tabMenuTarget = null },
            onClose = {
                val tab = tabMenuTarget!!
                tabMenuTarget = null
                if (tab.dirty) closeTabTarget = tab else viewModel.closeTab(tab.id)
            },
            onCloseOthers = {
                val keep = tabMenuTarget!!.id
                val modified = state.tabs.any { it.id != keep && it.dirty }
                tabMenuTarget = null
                if (modified) closeManyTarget = state.tabs.filter { it.id != keep }.map { it.id }
                else viewModel.closeOtherTabs(keep)
            },
            onCloseAll = {
                tabMenuTarget = null
                if (state.modifiedCount > 0) bulkCloseOpen = true else viewModel.closeAllTabs()
            },
            onCopyPath = {
                val tab = tabMenuTarget!!
                val file = viewModel.fileFor(tab.path)
                context.copyToClipboard(file?.absolutePath ?: tab.path)
                context.toast("Copied")
                tabMenuTarget = null
            },
        )
    }
    if (closeTabTarget != null) {
        val tab = closeTabTarget!!
        KnoxDialog(onDismiss = { closeTabTarget = null }) {
            KText("Save changes to ${tab.name}?", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(10.dp))
            KText(
                "Your edits will be lost otherwise.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.body,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton("Cancel", onClick = { closeTabTarget = null }, filled = false)
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Don't save",
                    onClick = {
                        viewModel.closeTab(tab.id)
                        closeTabTarget = null
                    },
                    filled = false,
                )
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Save",
                    onClick = {
                        viewModel.saveTabAndClose(tab.id)
                        closeTabTarget = null
                    },
                )
            }
        }
    }
    if (closeManyTarget != null) {
        KnoxDialog(onDismiss = { closeManyTarget = null }) {
            KText("Save changes?", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(10.dp))
            KText(
                "${state.modifiedCount} tab(s) have unsaved changes.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.body,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton("Cancel", onClick = { closeManyTarget = null }, filled = false)
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Discard",
                    onClick = {
                        closeManyTarget!!.forEach { viewModel.closeTab(it) }
                        closeManyTarget = null
                    },
                    filled = false,
                )
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Save all",
                    onClick = {
                        viewModel.saveAllThenClose(closeManyTarget!!)
                        closeManyTarget = null
                    },
                )
            }
        }
    }
    if (bulkCloseOpen) {
        KnoxDialog(onDismiss = { bulkCloseOpen = false }) {
            KText("Save changes?", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(10.dp))
            KText(
                "${state.modifiedCount} tab(s) have unsaved changes.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.body,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton("Cancel", onClick = { bulkCloseOpen = false }, filled = false)
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Discard",
                    onClick = {
                        viewModel.closeAllTabs()
                        bulkCloseOpen = false
                    },
                    filled = false,
                )
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Save all",
                    onClick = {
                        viewModel.saveAllThenClose(state.tabs.map { it.id })
                        bulkCloseOpen = false
                    },
                )
            }
        }
    }
    if (exitSaveOpen) {
        KnoxDialog(onDismiss = { exitSaveOpen = false }) {
            KText("Save changes?", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(10.dp))
            KText(
                "${state.modifiedCount} tab(s) have unsaved changes.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.body,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton("Cancel", onClick = { exitSaveOpen = false }, filled = false)
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Discard",
                    onClick = {
                        exitSaveOpen = false
                        onBack()
                    },
                    filled = false,
                )
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Save all",
                    onClick = {
                        viewModel.saveAllThen {
                            exitSaveOpen = false
                            onBack()
                        }
                    },
                )
            }
        }
    }
    if (goToLineOpen) {
        KnoxDialog(onDismiss = { goToLineOpen = false }) {
            KText("Go to line", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(10.dp))
            KnoxInputField(
                value = goToLineInput,
                onValueChange = { goToLineInput = it.filter { c -> c.isDigit() }.take(7) },
                placeholder = "Line number",
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton("Cancel", onClick = { goToLineOpen = false }, filled = false)
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Go",
                    onClick = {
                        val number = goToLineInput.toIntOrNull()
                        val current = editor
                        if (number != null && current != null) {
                            current.jumpToLine((number - 1).coerceIn(0, (current.lineCount - 1).coerceAtLeast(0)))
                        }
                        goToLineOpen = false
                    },
                )
            }
        }
    }
    if (restartRunDialog) {
        KnoxDialog(onDismiss = { restartRunDialog = false }) {
            KText("Stop the current run and start again?", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(10.dp))
            KText(
                "The running process will be stopped.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.body,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton("Cancel", onClick = { restartRunDialog = false }, filled = false)
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Stop and run",
                    onClick = {
                        restartRunDialog = false
                        val config = state.runConfigs.firstOrNull { it.id == state.run?.configId }
                            ?: state.runConfigs.firstOrNull { it.id == state.selectedRunId }
                        viewModel.stopRun()
                        if (config != null) {
                            scope.launch {
                                delay(250)
                                if (!viewModel.alpineReady()) alpineDialog = true else viewModel.runConfig(config)
                            }
                        }
                    },
                )
            }
        }
    }
    if (alpineDialog) {
        KnoxDialog(onDismiss = { alpineDialog = false }) {
            KText("Alpine Linux is not installed.", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(10.dp))
            KText(
                "Download it in Settings > Linux (Alpine) to run commands.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.body,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton("Cancel", onClick = { alpineDialog = false }, filled = false)
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Open settings",
                    onClick = {
                        alpineDialog = false
                        onOpenAlpineSettings()
                    },
                )
            }
        }
    }
    if (state.gitIdentityPrompt) {
        GitIdentityDialog(
            initialName = state.gitIdentityName,
            initialEmail = state.gitIdentityEmail,
            onDismiss = { viewModel.dismissIdentityPrompt() },
            onSave = { name, email -> viewModel.saveGitIdentity(name, email, thenCommit = true) },
        )
    }
    if (runConfigsOpen) {
        RunConfigsSheet(
            state = state,
            startAdd = runConfigsStartAdd,
            onDismiss = {
                runConfigsOpen = false
                runConfigsStartAdd = false
            },
            onSave = { config -> viewModel.saveRunConfig(config) },
            onDelete = { id -> viewModel.deleteRunConfig(id) },
            onDuplicate = { config -> viewModel.duplicateRunConfig(config) },
            onSelect = { id -> viewModel.selectRunConfig(id) },
            onRun = { config ->
                if (!viewModel.alpineReady()) alpineDialog = true else viewModel.runConfig(config)
            },
        )
    }
    if (gitSettingsOpen) {
        GitSettingsSheet(
            state = state,
            onDismiss = { gitSettingsOpen = false },
            onSaveIdentity = { name, email -> viewModel.saveGitIdentity(name, email, thenCommit = false) },
            onAddRemote = { name, url -> viewModel.addGitRemote(name, url) },
            onRemoveRemote = { name -> viewModel.removeGitRemote(name) },
            onSaveCredential = { host, user, token -> viewModel.saveGitCredential(host, user, token) },
            onRemoveCredential = { host -> viewModel.removeGitCredential(host) },
            onRemoteDialog = { name, url ->
                remoteEditName = name
                remoteEditUrl = url
                remoteDialogOpen = true
            },
        )
    }
    if (remoteDialogOpen) {
        RemoteEditDialog(
            initialName = remoteEditName,
            initialUrl = remoteEditUrl,
            onDismiss = { remoteDialogOpen = false },
            onSave = { name, url ->
                viewModel.addGitRemote(name, url)
                remoteDialogOpen = false
            },
        )
    }
    if (problemsOpen) {
        ProblemsSheet(
            problems = viewModel.allProblems(),
            onDismiss = { problemsOpen = false },
            onOpen = { problem ->
                viewModel.openFile(problem.filePath, problem.line)
                problemsOpen = false
            },
        )
    }
    if (findFilesOpen) {
        FindInFilesSheet(
            state = state.find,
            onDismiss = {
                findFilesOpen = false
                viewModel.clearFind()
            },
            onSearch = { query, matchCase, wholeWord, include ->
                viewModel.searchFiles(query, matchCase, wholeWord, include)
            },
            onOpen = { match ->
                viewModel.openFile(match.path, match.line)
                findFilesOpen = false
                viewModel.clearFind()
            },
        )
    }
    if (ideSettingsOpen) {
        IdeSettingsSheet(
            settings = state.settings,
            fontSize = appSettings.editorFontSize,
            wordWrap = appSettings.editorWordWrap,
            onDismiss = { ideSettingsOpen = false },
            onAutoSave = { viewModel.setAutoSave(it) },
            onTabWidth = { viewModel.setTabWidth(it) },
            onFontSize = { viewModel.setEditorFontSize(it) },
            onWordWrap = { viewModel.setEditorWordWrap(it) },
            onLineNumbers = { viewModel.setLineNumbers(it) },
            onIndentGuides = { viewModel.setIndentGuides(it) },
            onCheckProblems = { viewModel.setCheckProblems(it) },
            onShowHidden = { viewModel.setShowHidden(it) },
        )
    }
    if (branchSheetOpen) {
        BranchSheet(
            branches = state.gitBranches,
            onDismiss = { branchSheetOpen = false },
            onCheckout = {
                viewModel.checkoutBranch(it)
                branchSheetOpen = false
            },
            onCreate = { name, checkOut ->
                viewModel.createBranch(name, checkOut)
                branchSheetOpen = false
            },
            onDelete = { viewModel.deleteBranch(it.name) },
            onMerge = { viewModel.mergeBranch(it) },
        )
    }
    if (stashSheetOpen) {
        StashSheet(
            stashes = state.gitStashes,
            onDismiss = { stashSheetOpen = false },
            onCreate = {
                viewModel.stashCreate()
                stashSheetOpen = false
            },
            onApply = { viewModel.stashApply(it) },
            onPop = { viewModel.stashPop(it) },
            onDrop = { viewModel.stashDrop(it) },
        )
    }
    if (discardTarget != null) {
        val change = discardTarget!!
        KnoxConfirmDialog(
            title = "Discard changes?",
            message = "Discard changes to ${change.path}? This can't be undone.",
            confirmText = "Discard",
            onConfirm = {
                viewModel.discard(change)
                discardTarget = null
            },
            onDismiss = { discardTarget = null },
        )
    }
    if (commitMenuTarget != null) {
        CommitMenuSheet(
            commit = commitMenuTarget!!,
            onDismiss = { commitMenuTarget = null },
            onCopy = {
                context.copyToClipboard(commitMenuTarget!!.hash)
                context.toast("Copied")
                commitMenuTarget = null
            },
            onCreateBranch = {
                commitBranchName = ""
                commitBranchTarget = commitMenuTarget
                commitMenuTarget = null
            },
            onCheckout = {
                commitCheckoutTarget = commitMenuTarget
                commitMenuTarget = null
            },
        )
    }
    if (commitBranchTarget != null) {
        val commit = commitBranchTarget!!
        KnoxDialog(onDismiss = { commitBranchTarget = null }) {
            KText("Create branch here", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(10.dp))
            KnoxInputField(
                value = commitBranchName,
                onValueChange = { commitBranchName = it },
                placeholder = "Branch name",
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton("Cancel", onClick = { commitBranchTarget = null }, filled = false)
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Create",
                    onClick = {
                        viewModel.createBranchAt(commitBranchName.trim(), commit.hash, checkOut = true)
                        commitBranchTarget = null
                    },
                    enabled = commitBranchName.isNotBlank(),
                )
            }
        }
    }
    if (commitCheckoutTarget != null) {
        val commit = commitCheckoutTarget!!
        KnoxConfirmDialog(
            title = "Check out ${commit.shortHash}?",
            message = "This checks out a detached HEAD.",
            confirmText = "Check out",
            onConfirm = {
                viewModel.checkoutDetached(commit.hash)
                commitCheckoutTarget = null
            },
            onDismiss = { commitCheckoutTarget = null },
        )
    }
    if (state.gitOpenRemotes) {
        LaunchedEffect(state.gitOpenRemotes) {
            gitSettingsOpen = true
            viewModel.consumeGitOpenRemotes()
        }
    }
    if (selectOutputText != null) {
        SelectTextSheet(text = selectOutputText!!, onDismiss = { selectOutputText = null })
    }
}

@Composable
private fun IdeTopBar(
    projectTitle: String,
    canUndo: Boolean,
    canRedo: Boolean,
    canSave: Boolean,
    running: Boolean,
    hasConfig: Boolean,
    onMenu: () -> Unit,
    onOverflow: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
    onRun: () -> Unit,
    onRunMenu: () -> Unit,
    onSparkle: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val configuration = LocalConfiguration.current
    val compact = configuration.screenWidthDp < 400
    val green = Color(0xFF34D399)
    val runFill = Color(0xFF12261A)
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IdeTopButton(Icons.Outlined.Menu, "Open explorer", true, onMenu)
        Spacer(Modifier.width(2.dp))
        KText(
            projectTitle,
            color = colors.textPrimary,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = scaledSp(18f),
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
        )
        if (!compact) {
            IdeTopButton(Icons.Outlined.Undo, "Undo", canUndo, onUndo)
            IdeTopButton(Icons.Outlined.Redo, "Redo", canRedo, onRedo)
        }
        IdeTopButton(Icons.Outlined.MoreVert, "More", true, onOverflow)
        IdeTopButton(Icons.Outlined.Save, "Save", canSave, onSave)
        Spacer(Modifier.width(4.dp))
        Row(
            Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(runFill),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .clickable { onRun() },
                contentAlignment = Alignment.Center,
            ) {
                if (running) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KnoxSpinner(size = 12.dp, color = green)
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.size(10.dp).background(green))
                    }
                } else {
                    KnoxIcon(Icons.Outlined.PlayArrow, "Run", Modifier.size(22.dp), green)
                }
            }
            Box(
                Modifier
                    .width(24.dp)
                    .fillMaxHeight()
                    .clickable { onRunMenu() },
                contentAlignment = Alignment.Center,
            ) {
                KText("▼", color = green, style = TextStyle(fontSize = 9.sp))
            }
        }
        Spacer(Modifier.width(4.dp))
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable { onSparkle() },
            contentAlignment = Alignment.Center,
        ) {
            SparkleGlyph(colors.accent)
        }
    }
}

@Composable
private fun SparkleGlyph(color: Color) {
    Canvas(Modifier.size(24.dp)) {
        val path = Path()
        val cx = size.width / 2f
        val cy = size.height / 2f
        val outer = size.width * 0.48f
        val inner = size.width * 0.10f
        path.moveTo(cx, cy - outer)
        path.lineTo(cx + inner, cy - inner)
        path.lineTo(cx + outer, cy)
        path.lineTo(cx + inner, cy + inner)
        path.lineTo(cx, cy + outer)
        path.lineTo(cx - inner, cy + inner)
        path.lineTo(cx - outer, cy)
        path.lineTo(cx - inner, cy - inner)
        path.close()
        drawPath(path, color)
    }
}

@Composable
private fun IdeTopButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .size(40.dp)
            .alpha(if (enabled) 1f else 0.35f)
            .clip(CircleShape)
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        KnoxIcon(icon, description, Modifier.size(22.dp), colors.textPrimary)
    }
}

@Composable
private fun IdeBreadcrumb(project: String, path: String, header: String?) {
    val colors = KnoxTheme.colors
    val text = buildString {
        if (project.isNotBlank()) append(project)
        if (path.isNotBlank()) {
            if (isNotEmpty()) append('/')
            append(path)
        }
    }
    if (text.isBlank()) return
    Row(
        Modifier
            .fillMaxWidth()
            .height(28.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(
            startEllipsis(text, 80),
            color = colors.textSecondary,
            style = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = scaledSp(12f),
            ),
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
        if (header != null) {
            Spacer(Modifier.width(8.dp))
            KText(
                header,
                color = colors.accent,
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = scaledSp(11f),
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun IdeTabStrip(
    tabs: List<IdeTab>,
    activeId: String?,
    light: Boolean,
    onActivate: (IdeTab) -> Unit,
    onClose: (IdeTab) -> Unit,
    onLongPress: (IdeTab) -> Unit,
) {
    val colors = KnoxTheme.colors
    val stripBg = if (light) Color(0xFFF5F5F5) else Color(0xFF161618)
    val activeBg = if (light) Color.White else Color(0xFF1C1C1C)
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(stripBg)
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { tab ->
            val active = tab.id == activeId
            Row(
                Modifier
                    .height(44.dp)
                    .background(if (active) activeBg else Color.Transparent)
                    .pointerInput(tab.id) {
                        detectTapGestures(
                            onTap = { onActivate(tab) },
                            onLongPress = { onLongPress(tab) },
                        )
                    }
                    .padding(start = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (tab.mode == IdeTabMode.DIFF) {
                    DiffGlyph(16.dp, colors.textSecondary)
                } else {
                    FileIcon(
                        name = tab.name,
                        isDirectory = false,
                        expanded = false,
                        size = 16.dp,
                    )
                }
                Spacer(Modifier.width(6.dp))
                KText(
                    tab.name,
                    color = colors.textPrimary,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontSize = scaledSp(14f),
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        fontStyle = if (tab.mode == IdeTabMode.DIFF) androidx.compose.ui.text.font.FontStyle.Italic
                        else androidx.compose.ui.text.font.FontStyle.Normal,
                        textDecoration = if (tab.missing) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (tab.dirty) {
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.size(6.dp).clip(CircleShape).background(colors.accent))
                }
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable { onClose(tab) },
                    contentAlignment = Alignment.Center,
                ) {
                    KnoxIcon(Icons.Outlined.Close, "Close tab", Modifier.size(14.dp), colors.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun DiffGlyph(size: Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        drawRect(color.copy(alpha = 0.35f), topLeft = Offset(w * 0.12f, h * 0.12f), size = Size(w * 0.55f, h * 0.70f))
        drawRect(color, topLeft = Offset(w * 0.32f, h * 0.28f), size = Size(w * 0.55f, h * 0.70f))
        drawLine(color, Offset(w * 0.42f, h * 0.48f), Offset(w * 0.76f, h * 0.48f), strokeWidth = w * 0.07f)
        drawLine(color, Offset(w * 0.42f, h * 0.66f), Offset(w * 0.68f, h * 0.66f), strokeWidth = w * 0.07f)
    }
}

@Composable
private fun IdeStatusBar(
    line: Int,
    column: Int,
    selection: Int,
    language: String,
    lineEndings: String,
    problems: List<IdeProblem>,
    onOpenProblems: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val errors = problems.count { it.severity == IdeSeverity.ERROR }
    val warnings = problems.count { it.severity == IdeSeverity.WARNING }
    Row(
        Modifier
            .fillMaxWidth()
            .height(28.dp)
            .background(if (colors.background.luminance() > 0.5f) Color(0xFFF0F0F3) else Color(0xFF161618))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(
            "Ln ${line + 1}, Col ${column + 1}" + if (selection > 0) " ($selection selected)" else "",
            color = colors.textSecondary,
            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = scaledSp(12f)),
        )
        Spacer(Modifier.width(12.dp))
        KText(language, color = colors.textSecondary, style = TextStyle(fontSize = scaledSp(12f)))
        Spacer(Modifier.width(12.dp))
        KText(lineEndings, color = colors.textSecondary, style = TextStyle(fontSize = scaledSp(12f)))
        Spacer(Modifier.width(8.dp))
        KText("UTF-8", color = colors.textSecondary, style = TextStyle(fontSize = scaledSp(12f)))
        Spacer(Modifier.weight(1f))
        if (errors > 0) {
            ProblemCount(errors, true, onOpenProblems)
            Spacer(Modifier.width(6.dp))
        }
        if (warnings > 0) {
            ProblemCount(warnings, false, onOpenProblems)
            Spacer(Modifier.width(6.dp))
        }
    }
}

@Composable
private fun ProblemCount(count: Int, error: Boolean, onClick: () -> Unit) {
    val color = if (error) Color(0xFFFF5C5C) else Color(0xFFFBBF24)
    val textPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        }
    }
    Box(
        Modifier
            .size(18.dp)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(18.dp)) {
            if (error) {
                drawCircle(color, radius = size.minDimension / 2f)
            } else {
                val path = Path().apply {
                    moveTo(size.width / 2f, 1f)
                    lineTo(size.width - 1f, size.height - 1f)
                    lineTo(1f, size.height - 1f)
                    close()
                }
                drawPath(path, color)
            }
            textPaint.color = android.graphics.Color.WHITE
            textPaint.textSize = size.height * 0.56f
            textPaint.textAlign = android.graphics.Paint.Align.CENTER
            val baseline = size.height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
            drawContext.canvas.nativeCanvas.drawText(count.toString(), size.width / 2f, baseline, textPaint)
        }
    }
}

@Composable
private fun EmptyEditorState() {
    val colors = KnoxTheme.colors
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        KText(
            "</>",
            color = colors.textSecondary,
            style = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = scaledSp(40f),
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(Modifier.height(12.dp))
        KText(
            "Select a file from the sidebar to start editing",
            color = colors.textSecondary,
            style = KnoxTheme.typography.body,
        )
    }
}

@Composable
private fun NoProjectState(onCreate: () -> Unit, onClone: () -> Unit) {
    val colors = KnoxTheme.colors
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        KText("No project open", color = colors.textPrimary, style = KnoxTheme.typography.title)
        Spacer(Modifier.height(14.dp))
        Row {
            KnoxButton("New project", onClick = onCreate)
            Spacer(Modifier.width(10.dp))
            KnoxButton("Clone repository", onClick = onClone, filled = false)
        }
    }
}

@Composable
private fun IdeMenuRow(label: String, trailing: String? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(label, color = KnoxTheme.colors.textPrimary, style = KnoxTheme.typography.body, modifier = Modifier.weight(1f))
        if (trailing != null) {
            KText(trailing, color = KnoxTheme.colors.accent, style = KnoxTheme.typography.body)
        }
    }
}

@Composable
private fun RunPanel(
    run: IdeRunUi,
    height: Dp,
    maximized: Boolean,
    tick: Long,
    projectRoot: String,
    onToggleMaximize: () -> Unit,
    onStop: () -> Unit,
    onRerun: () -> Unit,
    onCopy: () -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
    onOpenPath: (String, Int) -> Unit,
    onSelect: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    val root = remember(projectRoot) { File(projectRoot) }
    val annotated = remember(run.output, projectRoot) { buildOutputAnnotated(run.output, root) }
    val statusText = runStatusText(run)
    Column(
        Modifier
            .fillMaxWidth()
            .height(height)
            .background(if (colors.background.luminance() > 0.5f) Color(0xFFF5F5F5) else Color(0xFF161618))
            .border(1.dp, colors.border),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (run.running) {
                KnoxSpinner(size = 14.dp, color = Color(0xFF34D399))
            } else {
                Box(Modifier.size(10.dp).clip(CircleShape).background(
                    when (run.phase) {
                        IdeRunPhase.FINISHED -> if (run.exitCode == 0) Color(0xFF34D399) else Color(0xFFFF5C5C)
                        IdeRunPhase.TIMED_OUT -> Color(0xFFFBBF24)
                        IdeRunPhase.STOPPED -> colors.textSecondary
                        IdeRunPhase.FAILED -> Color(0xFFFF5C5C)
                        else -> colors.textSecondary
                    },
                ))
            }
            Spacer(Modifier.width(8.dp))
            KText(
                run.configName,
                color = colors.textPrimary,
                style = KnoxTheme.typography.small.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
            KText(
                statusText,
                color = colors.textSecondary,
                style = KnoxTheme.typography.small,
                modifier = Modifier.weight(1f),
            )
            if (run.running) {
                RunIconButton(Icons.Outlined.Stop, "Stop", onStop)
            }
            RunIconButton(Icons.Outlined.PlayArrow, "Rerun", onRerun)
            RunIconButton(Icons.Outlined.ContentCopy, "Copy all", onCopy)
            KText(
                "Clear",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small,
                modifier = Modifier.clickable { onClear() }.padding(8.dp),
            )
            RunIconButton(
                Icons.Outlined.KeyboardArrowDown,
                if (maximized) "Restore" else "Maximize",
                onToggleMaximize,
                rotate = maximized,
            )
            RunIconButton(Icons.Outlined.Close, "Close panel", onClose)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            FollowEndBlock(
                modifier = Modifier.fillMaxSize(),
                text = run.output,
                annotated = annotated,
                running = run.running,
                followEnd = true,
                maxHeight = height,
                textColor = colors.textPrimary,
                onTapOffset = { offset ->
                    val links = annotated.getStringAnnotations("IDE_LINK", offset, offset + 1)
                    val first = links.firstOrNull()
                    if (first != null) {
                        val item = first.item
                        if (item.startsWith("http://localhost") || item.startsWith("http://127.0.0.1") ||
                            item.startsWith("https://localhost") || item.startsWith("https://127.0.0.1")
                        ) {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item)))
                            }
                        } else {
                            val parts = item.split(':', limit = 3)
                            val path = parts.getOrNull(0).orEmpty()
                            val line = parts.getOrNull(1)?.toIntOrNull() ?: 1
                            if (path.isNotBlank()) onOpenPath(path, line)
                        }
                    }
                },
                onLongPress = onSelect,
            )
            if (run.hint != null) {
                KText(
                    run.hint,
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .background(Color(0xFF262626))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun RunIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
    rotate: Boolean = false,
) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        KnoxIcon(
            icon,
            description,
            Modifier
                .size(18.dp)
                .then(
                    if (rotate) Modifier.graphicsLayer { rotationZ = 180f } else Modifier,
                ),
            colors.textPrimary,
        )
    }
}

private fun runStatusText(run: IdeRunUi): String {
    val now = System.currentTimeMillis()
    return when (run.phase) {
        IdeRunPhase.RUNNING -> {
            val seconds = ((now - run.startedAt) / 1000L).coerceAtLeast(0)
            "Running ${formatDuration(seconds)}"
        }
        IdeRunPhase.TIMED_OUT -> "Timed out"
        IdeRunPhase.STOPPED -> "Stopped"
        IdeRunPhase.FAILED -> run.errorMessage ?: "Failed"
        IdeRunPhase.FINISHED -> {
            val seconds = run.finishedAt?.let { ((it - run.startedAt) / 1000.0) } ?: 0.0
            if (run.exitCode == 0) "Finished in ${String.format(Locale.US, "%.1f", seconds)} s"
            else "Exit code ${run.exitCode} in ${String.format(Locale.US, "%.1f", seconds)} s"
        }
        IdeRunPhase.IDLE -> "Ready"
    }
}

private fun formatDuration(seconds: Long): String =
    if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"

private val OUTPUT_PATH_PATTERN = Regex("""((?:\./)?[A-Za-z0-9_./-]+\.[A-Za-z0-9_+-]+):(\d+)(?::(\d+))?""")
private val OUTPUT_LOCALHOST_PATTERN = Regex("""https?://(?:localhost|127\.0\.0\.1):\d+(?:/[^\s]*)?""")

private fun buildOutputAnnotated(output: String, root: File): AnnotatedString =
    buildAnnotatedString {
        append(output)
        if (output.isEmpty()) return@buildAnnotatedString
        OUTPUT_PATH_PATTERN.findAll(output).forEach { match ->
            val path = match.groupValues[1]
            val line = match.groupValues[2]
            val column = match.groupValues[3]
            val target = IdeDiagnostics.resolveProjectFile(root, path)
            if (target != null) {
                val value = if (column.isBlank()) "$path:$line" else "$path:$line:$column"
                addStringAnnotation("IDE_LINK", value, match.range.first, match.range.last + 1)
                addStyle(
                    SpanStyle(color = Color(0xFF4D6BFE), textDecoration = TextDecoration.Underline),
                    match.range.first,
                    match.range.last + 1,
                )
            }
        }
        OUTPUT_LOCALHOST_PATTERN.findAll(output).forEach { match ->
            addStringAnnotation("IDE_LINK", match.value, match.range.first, match.range.last + 1)
            addStyle(
                SpanStyle(color = Color(0xFF4D6BFE), textDecoration = TextDecoration.Underline),
                match.range.first,
                match.range.last + 1,
            )
        }
    }

private fun languageLabel(fileName: String): String {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "kt", "kts" -> "Kotlin"
        "java" -> "Java"
        "py" -> "Python"
        "js", "mjs", "cjs" -> "JavaScript"
        "ts", "tsx" -> "TypeScript"
        "html", "htm" -> "HTML"
        "xml", "svg" -> "XML"
        "md", "markdown" -> "Markdown"
        "json" -> "JSON"
        "yaml", "yml" -> "YAML"
        "sh", "bash", "zsh" -> "Shell"
        "css", "scss" -> "CSS"
        "sql" -> "SQL"
        "gradle", "kts" -> "Gradle"
        else -> if (fileName.isBlank()) "Plain text" else "Plain text"
    }
}
