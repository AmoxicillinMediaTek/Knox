package com.knox.app.viewer

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.knox.app.AppContainer
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxDialog
import com.knox.app.ui.components.KnoxDropdown
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxInputField
import com.knox.app.ui.components.KnoxSpinner
import com.knox.app.ui.markdown.MarkdownText
import com.knox.app.ui.markdown.answerMarkdownStyle
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import com.knox.app.util.copyToClipboard
import com.knox.app.util.toast
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.PublishSearchResultEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.event.SubscriptionReceipt
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun FileViewerScreen(
    container: AppContainer,
    chatId: Long,
    path: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val factory = remember(chatId, path) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                FileViewerViewModel(appContext, container.settingsRepository, chatId, path) as T
        }
    }
    val viewModel: FileViewerViewModel = viewModel(
        key = "file-viewer-$chatId-$path",
        factory = factory,
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val conflict by viewModel.conflict.collectAsStateWithLifecycle()

    val colors = KnoxTheme.colors
    val light = colors.background.luminance() > 0.5f
    val pageColor = if (light) Color(0xFFF5F5F5) else colors.background
    val editorBg = if (light) Color.White else Color(0xFF1C1C1C)
    val headerBg = Color(0xFF1C1C1C)

    val keyboard = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    var editor by remember { mutableStateOf<CodeEditor?>(null) }
    var languageReady by remember { mutableStateOf(false) }

    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var matchCase by rememberSaveable { mutableStateOf(false) }
    var searchIndex by remember { mutableStateOf(0) }
    var searchCount by remember { mutableStateOf(0) }

    var moreOpen by remember { mutableStateOf(false) }
    var goToLineOpen by remember { mutableStateOf(false) }
    var lineInput by remember { mutableStateOf("") }
    var discardOpen by remember { mutableStateOf(false) }
    var closeAfterSave by rememberSaveable { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    val requestClose: () -> Unit = {
        if (state.dirty) discardOpen = true else onBack()
    }
    BackHandler { requestClose() }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { message ->
            context.toast(message)
            if (message == "Saved" && closeAfterSave) {
                closeAfterSave = false
                onBack()
            }
        }
    }

    LaunchedEffect(state.saveError) {
        if (state.saveError != null) closeAfterSave = false
    }

    LaunchedEffect(Unit) {
        EditorLanguages.ensureInitialized(appContext)
        languageReady = true
    }

    val saveMime = state.mime.ifBlank { "application/octet-stream" }
    val createDocument = remember(saveMime) { ActivityResultContracts.CreateDocument(saveMime) }
    val saveLauncher = rememberLauncherForActivityResult(createDocument) { uri ->
        val file = state.file
        if (uri != null && file != null) {
            scope.launch(Dispatchers.IO) {
                val ok = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        file.inputStream().use { input -> input.copyTo(output) }
                    }
                }.isSuccess
                withContext(Dispatchers.Main) {
                    context.toast(if (ok) "Saved" else "Could not save file")
                }
            }
        }
    }

    // Editor subscriptions live exactly as long as the editor view.
    DisposableEffect(editor) {
        val current = editor
        if (current == null) {
            onDispose { }
        } else {
            val receipts = mutableListOf<SubscriptionReceipt<*>>()
            receipts += current.subscribeEvent(ContentChangeEvent::class.java) { _, _ ->
                viewModel.onTextChanged(current.text.toString())
            }
            receipts += current.subscribeEvent(SelectionChangeEvent::class.java) { event, _ ->
                viewModel.onSelectionChanged(event.left.line, event.left.column)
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
                runCatching { current.release() }
                if (editor === current) editor = null
            }
        }
    }

    LaunchedEffect(editor, state.editing, state.canEdit) {
        val current = editor ?: return@LaunchedEffect
        current.setEditable(state.editing && state.canEdit)
        if (state.editing && state.canEdit) {
            current.requestFocus()
            keyboard?.show()
        } else {
            current.clearFocus()
            keyboard?.hide()
        }
    }

    LaunchedEffect(editor, state.fontSize) {
        editor?.setTextSize(state.fontSize)
    }

    LaunchedEffect(editor, state.wordWrap) {
        editor?.setWordwrap(state.wordWrap)
    }

    LaunchedEffect(editor, light, languageReady) {
        val current = editor ?: return@LaunchedEffect
        current.setBackgroundColor(editorBg.toArgb())
        val scheme = withContext(Dispatchers.Default) {
            EditorLanguages.colorScheme(light) ?: EditorColorScheme()
        }
        current.setColorScheme(scheme)
        EditorLanguages.applyColors(scheme, light)
        val language = withContext(Dispatchers.Default) {
            EditorLanguages.languageFor(state.name)
        }
        runCatching { current.setEditorLanguage(language) }
    }

    LaunchedEffect(editor, state.originalText, state.dirty) {
        val current = editor ?: return@LaunchedEffect
        if (state.content is ViewerContent.Text && !state.dirty &&
            current.text.toString() != state.originalText
        ) {
            current.setText(state.originalText)
            val line = state.cursorLine.coerceIn(0, (current.lineCount - 1).coerceAtLeast(0))
            val column = state.cursorColumn.coerceIn(0, current.text.getColumnCount(line))
            current.setSelection(line, column)
        }
    }

    LaunchedEffect(editor, searchOpen, searchQuery, matchCase) {
        val current = editor ?: return@LaunchedEffect
        if (!searchOpen || searchQuery.isBlank()) {
            runCatching { current.searcher.stopSearch() }
            searchCount = 0
            searchIndex = 0
            return@LaunchedEffect
        }
        runCatching {
            current.searcher.search(
                searchQuery,
                EditorSearcher.SearchOptions(
                    EditorSearcher.SearchOptions.TYPE_NORMAL,
                    !matchCase,
                ),
            )
        }
    }

    fun toggleEdit() {
        if (!state.canEdit) return
        if (!state.editing) viewModel.setMarkdownPreview(false)
        viewModel.toggleEdit()
    }

    fun shareFile() {
        val file = state.file ?: return
        shareViewerFile(context, file, state.mime)
    }

    fun copyAll() {
        val text = editor?.text?.toString() ?: (state.content as? ViewerContent.Text)?.text ?: return
        context.copyToClipboard(text)
        context.toast("Copied")
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(pageColor)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                ),
            ),
    ) {
        // Top bar is intentionally dark in both themes: white filename and a
        // quiet grey relative path. The background extends under the status bar.
        Row(
            Modifier
                .fillMaxWidth()
                .background(headerBg)
                .statusBarsPadding()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewerButton(Icons.Outlined.ArrowBack, "Back") { requestClose() }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.dirty) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.accent),
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    KText(
                        middleEllipsis(state.name.ifBlank { "File" }, 48),
                        color = Color.White,
                        style = KnoxTheme.typography.body.copy(
                            fontSize = scaledSp(16f),
                            fontWeight = FontWeight.SemiBold,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (state.displayPath.isNotBlank()) {
                    KText(
                        startEllipsis(state.displayPath, 56),
                        color = Color(0xFF9CA3AF),
                        style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (state.canEdit) {
                ViewerButton(
                    if (state.editing) Icons.Outlined.Visibility else Icons.Outlined.Edit,
                    if (state.editing) "View" else "Edit",
                ) { toggleEdit() }
            }
            if (state.content is ViewerContent.Text) {
                ViewerButton(Icons.Outlined.Search, "Search") {
                    searchOpen = !searchOpen
                    if (!searchOpen) {
                        runCatching { editor?.searcher?.stopSearch() }
                    }
                }
            }
            KnoxDropdown(
                expanded = moreOpen,
                onDismiss = { moreOpen = false },
                anchor = {
                    ViewerButton(Icons.Outlined.MoreVert, "More") { moreOpen = true }
                },
            ) {
                ViewerMenuRow(
                    if (state.wordWrap) "Word wrap ✓" else "Word wrap",
                ) {
                    moreOpen = false
                    viewModel.setWordWrap(!state.wordWrap)
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KText("Font size", color = KnoxTheme.colors.textPrimary, style = KnoxTheme.typography.body)
                    Spacer(Modifier.weight(1f))
                    KText(
                        "−",
                        color = colors.accent,
                        style = KnoxTheme.typography.title,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { viewModel.setFontSize((state.fontSize - 1f).coerceIn(10f, 28f)) }
                            .padding(horizontal = 6.dp),
                    )
                    KText(
                        "${state.fontSize.toInt()}",
                        color = KnoxTheme.colors.textPrimary,
                        style = KnoxTheme.typography.body,
                    )
                    KText(
                        "+",
                        color = colors.accent,
                        style = KnoxTheme.typography.title,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { viewModel.setFontSize((state.fontSize + 1f).coerceIn(10f, 28f)) }
                            .padding(horizontal = 6.dp),
                    )
                }
                ViewerMenuRow("Copy all") {
                    moreOpen = false
                    copyAll()
                }
                ViewerMenuRow("Share") {
                    moreOpen = false
                    shareFile()
                }
                ViewerMenuRow("Save to device") {
                    moreOpen = false
                    saveLauncher.launch(state.name.ifBlank { "file" })
                }
                if (state.content is ViewerContent.Text) {
                    ViewerMenuRow("Go to line") {
                        moreOpen = false
                        lineInput = (state.cursorLine + 1).toString()
                        goToLineOpen = true
                    }
                }
            }
        }

        if (state.editing) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF262626))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EditAction(Icons.Outlined.Undo, "Undo", enabled = true) { editor?.undo() }
                EditAction(Icons.Outlined.Redo, "Redo", enabled = true) { editor?.redo() }
                Spacer(Modifier.width(6.dp))
                EditAction(Icons.Outlined.Save, "Save", enabled = state.dirty) { viewModel.requestSave() }
            }
        }

        if (searchOpen) {
            SearchBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                matchCase = matchCase,
                onToggleMatchCase = { matchCase = !matchCase },
                index = searchIndex,
                count = searchCount,
                onPrevious = { runCatching { editor?.searcher?.gotoPrevious() } },
                onNext = { runCatching { editor?.searcher?.gotoNext() } },
                onClose = {
                    searchOpen = false
                    searchQuery = ""
                    runCatching { editor?.searcher?.stopSearch() }
                },
            )
        }

        if (state.saveError != null) {
            KText(
                state.saveError!!,
                color = Color(0xFFFF5C5C),
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (light) Color(0xFFFFEEEE) else Color(0xFF2A1717))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        val textContent = state.content as? ViewerContent.Text
        if (textContent != null && textContent.large) {
            KText(
                "Large file: read-only",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        val markdownFile = state.name.endsWith(".md", true) || state.name.endsWith(".markdown", true)
        if (markdownFile && textContent != null && !state.editing) {
            val preview = state.markdownPreview
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(pageColor)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SegmentChip("Code", !preview, light) { viewModel.setMarkdownPreview(false) }
                Spacer(Modifier.width(8.dp))
                SegmentChip("Preview", preview, light) { viewModel.setMarkdownPreview(true) }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    KnoxSpinner(size = 24.dp, color = colors.textSecondary)
                }

                state.missing -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    KText("File not found", color = colors.textSecondary, style = KnoxTheme.typography.body)
                }

                state.content is ViewerContent.Image -> {
                    val image = state.content as ViewerContent.Image
                    ImagePane(
                        file = image.file,
                        onShare = { shareFile() },
                        onSave = { saveLauncher.launch(state.name.ifBlank { "file" }) },
                    )
                }

                state.content is ViewerContent.Info -> {
                    val info = state.content as ViewerContent.Info
                    InfoPane(
                        name = state.name,
                        info = info,
                        onShare = { shareFile() },
                        onSave = { saveLauncher.launch(state.name.ifBlank { "file" }) },
                    )
                }

                textContent != null -> {
                    if (markdownFile && state.markdownPreview && !state.editing) {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .background(pageColor)
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                        ) {
                            SelectionContainer {
                                MarkdownText(
                                    markdown = state.editorText,
                                    style = answerMarkdownStyle(),
                                    onCopyCode = {
                                        context.copyToClipboard(it)
                                        context.toast("Copied")
                                    },
                                )
                            }
                        }
                    } else {
                        androidx.compose.ui.viewinterop.AndroidView(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(editorBg),
                            factory = { ctx ->
                                CodeEditor(ctx).apply {
                                    setTypefaceText(Typeface.MONOSPACE)
                                    setTextSize(state.fontSize)
                                    setScalable(true)
                                    setScaleTextSizes(10f, 28f)
                                    setLineNumberEnabled(true)
                                    setWordwrap(state.wordWrap)
                                    setTabWidth(4)
                                    setHighlightCurrentLine(true)
                                    setHighlightCurrentBlock(false)
                                    setUndoEnabled(true)
                                    setEditable(state.editing && state.canEdit)
                                    setText(state.editorText)
                                    val line = state.cursorLine.coerceIn(0, (lineCount - 1).coerceAtLeast(0))
                                    val column = state.cursorColumn.coerceIn(0, text.getColumnCount(line))
                                    setSelection(line, column)
                                    editor = this
                                }
                            },
                            update = { },
                            onRelease = { view -> runCatching { view.release() } },
                        )
                    }
                }
            }
        }

        val symbolBarVisible = state.editing && WindowInsets.ime.getBottom(density) > 0
        if (symbolBarVisible) {
            SymbolBar { symbol ->
                runCatching {
                    editor?.commitText(if (symbol == "Tab") "\t" else symbol, false, false)
                }
            }
        }
    }

    if (conflict) {
        KnoxDialog(onDismiss = {
            closeAfterSave = false
            viewModel.cancelConflict()
        }) {
            KText("This file changed on disk", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(8.dp))
            KText(
                "This file changed on disk. Overwrite it, or reload and lose your edits?",
                color = colors.textSecondary,
                style = KnoxTheme.typography.body,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton(
                    "Cancel",
                    onClick = {
                        closeAfterSave = false
                        viewModel.cancelConflict()
                    },
                    filled = false,
                )
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Reload",
                    onClick = {
                        closeAfterSave = false
                        viewModel.reload()
                    },
                    filled = false,
                )
                Spacer(Modifier.width(8.dp))
                KnoxButton("Overwrite", onClick = { viewModel.overwrite() })
            }
        }
    }

    if (discardOpen) {
        KnoxDialog(onDismiss = { discardOpen = false }) {
            KText("Discard changes?", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(8.dp))
            KText(
                "Your edits will be lost.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.body,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton("Cancel", onClick = { discardOpen = false }, filled = false)
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Discard",
                    onClick = {
                        discardOpen = false
                        onBack()
                    },
                    danger = true,
                )
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Save",
                    onClick = {
                        discardOpen = false
                        closeAfterSave = true
                        viewModel.requestSave()
                    },
                    enabled = state.dirty,
                )
            }
        }
    }

    if (goToLineOpen) {
        KnoxDialog(onDismiss = { goToLineOpen = false }) {
            KText("Go to line", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(10.dp))
            KnoxInputField(
                value = lineInput,
                onValueChange = { value -> lineInput = value.filter { it.isDigit() }.take(7) },
                placeholder = "Line number",
                singleLine = true,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton("Cancel", onClick = { goToLineOpen = false }, filled = false)
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Go",
                    onClick = {
                        val current = editor
                        val line = lineInput.toIntOrNull()
                        if (current != null && line != null) {
                            current.jumpToLine((line - 1).coerceIn(0, (current.lineCount - 1).coerceAtLeast(0)))
                        }
                        goToLineOpen = false
                    },
                )
            }
        }
    }
}

@Composable
private fun ViewerButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Color(0xFF262626))
            .border(1.dp, Color(0xFF333333), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        KnoxIcon(icon, description, Modifier.size(20.dp), Color.White)
    }
}

@Composable
private fun EditAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KnoxIcon(icon, label, Modifier.size(16.dp), Color.White)
        Spacer(Modifier.width(4.dp))
        KText(label, color = Color.White, style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)))
    }
}

@Composable
private fun ViewerMenuRow(label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(label, color = KnoxTheme.colors.textPrimary, style = KnoxTheme.typography.body)
    }
}

@Composable
private fun SearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    matchCase: Boolean,
    onToggleMatchCase: () -> Unit,
    index: Int,
    count: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .weight(1f)
                .heightIn(min = 36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.settingsCard)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            if (query.isEmpty()) {
                KText("Search", color = colors.textSecondary, style = KnoxTheme.typography.small)
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = KnoxTheme.typography.body.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accent),
            )
        }
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { onToggleMatchCase() }
                .padding(horizontal = 6.dp, vertical = 8.dp),
        ) {
            KText(
                "Aa",
                color = if (matchCase) colors.accent else colors.textSecondary,
                style = KnoxTheme.typography.small.copy(
                    fontSize = scaledSp(13f),
                    fontWeight = if (matchCase) FontWeight.Bold else FontWeight.Normal,
                ),
            )
        }
        KText(
            if (count > 0) "$index of $count" else "0 of 0",
            color = colors.textSecondary,
            style = KnoxTheme.typography.small,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        ViewerSmallButton(Icons.Outlined.KeyboardArrowUp, "Previous match", colors.textPrimary, onPrevious)
        ViewerSmallButton(Icons.Outlined.KeyboardArrowDown, "Next match", colors.textPrimary, onNext)
        ViewerSmallButton(Icons.Outlined.Close, "Close search", colors.textPrimary, onClose)
    }
}

@Composable
private fun ViewerSmallButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        KnoxIcon(icon, description, Modifier.size(18.dp), tint)
    }
}

@Composable
private fun SegmentChip(text: String, selected: Boolean, light: Boolean, onClick: () -> Unit) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (selected) colors.accent else if (light) Color(0xFFE5E7EB) else Color(0xFF262626),
            )
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        KText(
            text,
            color = if (selected) colors.onAccent else colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f), fontWeight = FontWeight.SemiBold),
        )
    }
}

@Composable
private fun SymbolBar(onSymbol: (String) -> Unit) {
    val symbols = listOf(
        "Tab", "(", ")", "{", "}", "[", "]", "<", ">", "\"", "'", ";", ":",
        "/", "\\", "=", "+", "-", "*", "&", "|", "#", "$", "_",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF262626))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        symbols.forEach { symbol ->
            Box(
                Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF333333))
                    .clickable { onSymbol(symbol) }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                KText(symbol, color = Color.White, style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)))
            }
        }
    }
}

private data class ImageLoad(val bitmap: ImageBitmap?, val attempted: Boolean)

@Composable
private fun ImagePane(
    file: File,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    val load by produceState(ImageLoad(null, false), file) {
        value = withContext(Dispatchers.IO) {
            ImageLoad(decodeSampled(file), true)
        }
    }
    var scale by remember(file) { mutableFloatStateOf(1f) }
    var offset by remember(file) { mutableStateOf(Offset.Zero) }
    val colors = KnoxTheme.colors

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            !load.attempted -> KnoxSpinner(size = 24.dp, color = colors.textSecondary)
            load.bitmap != null -> Image(
                bitmap = load.bitmap!!,
                contentDescription = file.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .pointerInput(file) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 5f)
                            offset = if (scale <= 1f) Offset.Zero else offset + pan
                        }
                    }
                    .pointerInput(file) {
                        detectTapGestures(
                            onDoubleTap = {
                                scale = if (scale > 1f) 1f else 2f
                                offset = Offset.Zero
                            },
                        )
                    }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                KText("Can't open this image", color = colors.textSecondary, style = KnoxTheme.typography.body)
                Spacer(Modifier.height(10.dp))
                Row {
                    KnoxButton("Share", onClick = onShare, filled = false)
                    Spacer(Modifier.width(8.dp))
                    KnoxButton("Save", onClick = onSave, filled = false)
                }
            }
        }
    }
}

@Composable
private fun InfoPane(
    name: String,
    info: ViewerContent.Info,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(colors.settingsCard),
            contentAlignment = Alignment.Center,
        ) {
            KnoxIcon(Icons.Outlined.InsertDriveFile, null, Modifier.size(28.dp), colors.textSecondary)
        }
        Spacer(Modifier.height(14.dp))
        KText(
            name,
            color = colors.textPrimary,
            style = KnoxTheme.typography.title,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        val extension = info.extension.ifBlank { "FILE" }
        KText(
            "$extension · ${humanSize(info.size)} · ${info.mime}",
            color = colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
        )
        if (info.binary) {
            Spacer(Modifier.height(4.dp))
            KText(
                "This file can't be shown as text.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small,
            )
        }
        Spacer(Modifier.height(18.dp))
        Row {
            KnoxButton("Share", onClick = onShare, filled = false)
            Spacer(Modifier.width(8.dp))
            KnoxButton("Save", onClick = onSave, filled = false)
        }
    }
}

private fun decodeSampled(file: File): ImageBitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeFile(file.absolutePath, options)?.asImageBitmap()
} catch (_: Throwable) {
    null
}

private fun shareViewerFile(context: Context, file: File, mime: String) {
    try {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime.ifBlank { "application/octet-stream" }
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, "Share file").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (_: Throwable) {
        context.toast("Could not share file")
    }
}

private fun humanSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

private fun middleEllipsis(name: String, max: Int): String =
    if (name.length <= max) name else name.take(max / 2) + "…" + name.takeLast(max / 2)

private fun startEllipsis(value: String, max: Int): String =
    if (value.length <= max) value else "…" + value.takeLast(max - 1)

private fun Color.toArgb(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(),
    (red * 255).toInt(),
    (green * 255).toInt(),
    (blue * 255).toInt(),
)
