package com.knox.app.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.knox.app.AppContainer
import com.knox.app.data.db.LocalModelEntity
import com.knox.app.data.local.EngineState
import com.knox.app.data.local.LocalSupport
import com.knox.app.data.local.TransferProgress
import com.knox.app.data.local.cardTitle
import com.knox.app.data.local.formatBytes
import com.knox.app.data.prefs.AppSettings
import com.knox.app.ui.chat.formatContextLength
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxBottomSheet
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxConfirmDialog
import com.knox.app.ui.components.KnoxDialog
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxIconButton
import com.knox.app.ui.components.KnoxInputField
import com.knox.app.ui.components.KnoxOverlayHost
import com.knox.app.ui.components.KnoxRadio
import com.knox.app.ui.components.KnoxSheetBody
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.util.copyToClipboard
import com.knox.app.util.toast
import com.knox.app.vm.LocalModelsViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import java.util.Locale

private const val INFO_MAIN = 0
private const val INFO_THREADS = 1
private const val INFO_IDLE = 2
private const val INFO_LOG = 3
private const val INFO_REPORT = 4

@Composable
fun LocalModelsScreen(container: AppContainer, onBack: () -> Unit) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    val viewModel: LocalModelsViewModel = viewModel(factory = container.localModelsViewModelFactory)
    val models by viewModel.models.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val engine by viewModel.engine.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val linkError by viewModel.linkError.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val metered by viewModel.metered.collectAsStateWithLifecycle()
    val downloadReport by viewModel.downloadReport.collectAsStateWithLifecycle()
    val supported = viewModel.supported

    var dialOpen by remember { mutableStateOf(false) }
    var showLink by remember { mutableStateOf(false) }
    var showFileNote by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var sheetModel by remember { mutableStateOf<LocalModelEntity?>(null) }
    var renameTarget by remember { mutableStateOf<LocalModelEntity?>(null) }
    var contextTarget by remember { mutableStateOf<LocalModelEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<LocalModelEntity?>(null) }
    var notificationsDenied by remember { mutableStateOf(false) }
    var pendingTransfer by remember { mutableStateOf<(() -> Unit)?>(null) }

    val openDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importUri(uri, null)
    }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationsDenied = !granted
        pendingTransfer?.invoke()
        pendingTransfer = null
    }

    fun startTransfer(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingTransfer = action
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        action()
    }

    BackHandler(enabled = dialOpen) { dialOpen = false }

    LaunchedEffect(Unit) {
        viewModel.events.collectLatest { message ->
            context.toast(message)
            if (message == "Download started") {
                showLink = false
                viewModel.clearLinkError()
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.settingsBackground),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            SettingsTopBar("Local models", onBack)
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!supported) {
                    item(key = "unsupported") {
                        KText(
                            "Local models need a 64-bit ARM device with the llama.cpp engine " +
                                "included in this build.",
                            color = colors.textSecondary,
                            style = KnoxTheme.typography.secondary.copy(fontSize = 13.sp),
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                    }
                }
                if (notificationsDenied) {
                    item(key = "notifications") {
                        KText(
                            "Downloads continue, but progress notifications are off.",
                            color = colors.textSecondary,
                            style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
                if (models.isEmpty()) {
                    item(key = "empty") {
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 64.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            KText(
                                "No local models yet. Tap + to add a GGUF model.",
                                color = colors.textSecondary,
                                style = KnoxTheme.typography.body,
                            )
                        }
                    }
                } else {
                    items(models, key = { it.id }) { model ->
                        ModelCard(
                            model = model,
                            progress = progress[model.id],
                            active = settings.activeProviderId == AppSettings.LOCAL_PROVIDER_ID &&
                                settings.activeModelId == model.id,
                            hasReport = model.status == "failed" && viewModel.hasDownloadReport(model),
                            onTap = { sheetModel = model },
                            onCancel = { viewModel.cancel(model) },
                            onRetry = { viewModel.retry(model) },
                            onDetails = { viewModel.showDownloadReport(model) },
                            onDelete = { deleteTarget = model },
                        )
                    }
                }
            }
        }

        // Bottom-left engine info button. Drawn before the scrim so the scrim
        // covers it while the add menu is open.
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(16.dp),
        ) {
            EngineInfoButton(engine = engine, supported = supported) { showInfo = true }
        }

        AnimatedVisibility(
            visible = dialOpen,
            enter = fadeIn(tween(300)),
            exit = fadeOut(tween(220)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(colors.scrim)
                    .then(if (dialOpen) Modifier.clickable { dialOpen = false } else Modifier),
            )
        }

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val maxPillWidth = maxWidth - 32.dp
            var pillsVisible by remember { mutableStateOf(dialOpen) }
            val linkAnim = remember { Animatable(0f) }
            val filesAnim = remember { Animatable(0f) }
            LaunchedEffect(dialOpen) {
                if (dialOpen) {
                    pillsVisible = true
                    launch { filesAnim.animateTo(1f, tween(150)) }
                    launch { linkAnim.animateTo(1f, tween(150, delayMillis = 40)) }
                } else {
                    val filesJob = launch { filesAnim.animateTo(0f, tween(100)) }
                    linkAnim.animateTo(0f, tween(100))
                    filesJob.join()
                    pillsVisible = false
                }
            }
            Column(
                Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(16.dp),
                horizontalAlignment = Alignment.End,
            ) {
                if (pillsVisible) {
                    Column(horizontalAlignment = Alignment.End) {
                        Box(
                            Modifier.graphicsLayer {
                                alpha = linkAnim.value
                                translationY = (1f - linkAnim.value) * 24.dp.toPx()
                            },
                        ) {
                            SpeedDialPill(
                                label = "Load model from link (GGUF)",
                                icon = Icons.Outlined.Link,
                                maxWidth = maxPillWidth,
                            ) {
                                dialOpen = false
                                showLink = true
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Box(
                            Modifier.graphicsLayer {
                                alpha = filesAnim.value
                                translationY = (1f - filesAnim.value) * 24.dp.toPx()
                            },
                        ) {
                            SpeedDialPill(
                                label = "Load model from files",
                                icon = Icons.Outlined.FolderOpen,
                                maxWidth = maxPillWidth,
                            ) {
                                dialOpen = false
                                showFileNote = true
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
                val rotation by animateFloatAsState(
                    targetValue = if (dialOpen) 45f else 0f,
                    animationSpec = tween(160),
                    label = "dialRotation",
                )
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(colors.accent)
                        .clickable { dialOpen = !dialOpen },
                    contentAlignment = Alignment.Center,
                ) {
                    KnoxIcon(
                        Icons.Outlined.Add,
                        if (dialOpen) "Close add menu" else "Add a local model",
                        Modifier.size(26.dp).rotate(rotation),
                        Color.White,
                    )
                }
            }
        }
    }

    KnoxOverlayHost(if (showLink) Unit else null) {
        LinkSheet(
            error = linkError,
            busy = busy,
            onDismiss = {
                showLink = false
                viewModel.clearLinkError()
            },
            onDownload = { url, token ->
                startTransfer { viewModel.downloadLink(url, token) }
            },
        )
    }

    KnoxOverlayHost(if (showFileNote) Unit else null) {
        KnoxBottomSheet(onDismiss = { showFileNote = false }) {
            KnoxSheetBody {
                KText("Load model from files", style = KnoxTheme.typography.title)
                Spacer(Modifier.height(10.dp))
                KText(
                    "The file is copied into the app's private storage.",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.secondary,
                )
                Spacer(Modifier.height(18.dp))
                KnoxButton(
                    text = "Choose file",
                    onClick = {
                        showFileNote = false
                        openDocument.launch(arrayOf("*/*"))
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    KnoxOverlayHost(if (showInfo) Unit else null) {
        EngineInfoSheet(
            engine = engine,
            version = viewModel.engineVersion,
            supported = supported,
            threads = settings.llamaThreads,
            idleMinutes = settings.llamaIdleMinutes,
            freeStorage = { viewModel.freeStorage },
            serverLog = { viewModel.serverLog() },
            engineReport = { viewModel.engineReport() },
            onThreads = { value ->
                viewModel.setThreads(value)
            },
            onIdle = { value ->
                viewModel.setIdleMinutes(value)
            },
            onStop = viewModel::stopServer,
            onDismiss = { showInfo = false },
        )
    }

    KnoxOverlayHost(sheetModel) { model ->
        ModelSheet(
            model = models.firstOrNull { it.id == model.id } ?: model,
            onDismiss = { sheetModel = null },
            onRename = {
                sheetModel = null
                renameTarget = model
            },
            onContext = {
                sheetModel = null
                contextTarget = model
            },
            onUse = {
                viewModel.selectModel(model)
                sheetModel = null
            },
            onDelete = {
                sheetModel = null
                deleteTarget = model
            },
        )
    }

    KnoxOverlayHost(downloadReport) { report ->
        MonospaceSheet(
            title = "Download details",
            text = report,
            emptyText = "No details",
            onDismiss = viewModel::dismissDownloadReport,
        )
    }

    KnoxOverlayHost(renameTarget) { model ->
        RenameDialog(
            model = model,
            onDismiss = { renameTarget = null },
            onSave = { name ->
                viewModel.rename(model, name)
                renameTarget = null
            },
        )
    }

    KnoxOverlayHost(contextTarget) { model ->
        LocalContextDialog(
            model = model,
            onDismiss = { contextTarget = null },
            onSave = { tokens ->
                viewModel.setContext(model, tokens)
                contextTarget = null
            },
        )
    }

    KnoxOverlayHost(deleteTarget) { model ->
        KnoxConfirmDialog(
            title = "Delete model?",
            message = "This deletes the model file.",
            confirmText = "Delete",
            onConfirm = { viewModel.delete(model) },
            onDismiss = { deleteTarget = null },
        )
    }

    KnoxOverlayHost(metered) { pending ->
        KnoxConfirmDialog(
            title = "You're on mobile data",
            message = "Download ${formatGigabytes(pending.bytes)}?",
            confirmText = "Download",
            onConfirm = { viewModel.confirmMeteredDownload() },
            onDismiss = { viewModel.dismissMeteredDownload() },
        )
    }
}

/* --------------------------------------------------------- engine info */

@Composable
private fun EngineInfoButton(
    engine: EngineState,
    supported: Boolean,
    onClick: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val light = colors.background.luminance() > 0.5f
    val fill = if (light) Color.White else Color(0xFF262626)
    val ring = if (light) Color(0xFFD0D0D0) else Color(0xFF333333)
    val iconColor = if (light) Color(0xFF101014) else Color.White
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val label = engineStateWord(engine)
    val dot = when {
        !supported -> colors.textSecondary
        engine is EngineState.Running -> Color(0xFF34D399)
        engine is EngineState.Starting -> Color(0xFFFBBF24)
        engine is EngineState.Error -> Color(0xFFFF5C5C)
        else -> colors.textSecondary
    }
    Box(Modifier.size(56.dp)) {
        Box(
            Modifier
                .fillMaxSize()
                .alpha(if (pressed) 0.8f else 1f)
                .clip(CircleShape)
                .background(fill)
                .border(1.dp, ring, CircleShape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick,
                )
                .semantics {
                    role = Role.Button
                    contentDescription = "Llama engine info. Server: $label"
                },
            contentAlignment = Alignment.Center,
        ) {
            KnoxIcon(Icons.Outlined.Info, null, Modifier.size(24.dp), iconColor)
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .size(16.dp)
                .background(colors.settingsBackground, CircleShape)
                .padding(2.dp)
                .clip(CircleShape)
                .background(dot),
        )
    }
}

@Composable
private fun EngineInfoSheet(
    engine: EngineState,
    version: String?,
    supported: Boolean,
    threads: Int,
    idleMinutes: Int,
    freeStorage: () -> Long,
    serverLog: () -> String,
    engineReport: () -> String,
    onThreads: (Int) -> Unit,
    onIdle: (Int) -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var page by remember { mutableIntStateOf(INFO_MAIN) }
    var freeMemory by remember { mutableLongStateOf(LocalSupport.freeMemoryBytes(context)) }
    var storage by remember { mutableLongStateOf(freeStorage()) }

    LaunchedEffect(Unit) {
        while (true) {
            freeMemory = LocalSupport.freeMemoryBytes(context)
            storage = freeStorage()
            delay(2_000L)
        }
    }

    KnoxBottomSheet(onDismiss = onDismiss) {
        BackHandler {
            if (page == INFO_MAIN) onDismiss() else page = INFO_MAIN
        }
        AnimatedContent(
            targetState = page,
            modifier = Modifier.fillMaxWidth(),
            transitionSpec = {
                val direction = if (targetState > initialState) 1 else -1
                (slideInHorizontally(tween(200)) { width -> direction * width / 4 } + fadeIn(tween(200))) togetherWith
                    (slideOutHorizontally(tween(200)) { width -> -direction * width / 4 } + fadeOut(tween(200)))
            },
            label = "engineInfo",
        ) { target ->
            when (target) {
                INFO_THREADS -> InfoOptionPage(
                    title = "Threads",
                    selected = threads,
                    options = buildList {
                        add(0 to "Auto")
                        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
                        for (value in 1..cores) add(value to value.toString())
                    },
                    onBack = { page = INFO_MAIN },
                    onSelect = { value ->
                        onThreads(value)
                        page = INFO_MAIN
                    },
                )

                INFO_IDLE -> InfoOptionPage(
                    title = "Unload when idle",
                    selected = idleMinutes,
                    options = listOf(
                        5 to "5 minutes",
                        10 to "10 minutes",
                        30 to "30 minutes",
                        0 to "Never",
                    ),
                    onBack = { page = INFO_MAIN },
                    onSelect = { value ->
                        onIdle(value)
                        page = INFO_MAIN
                    },
                )

                INFO_LOG -> {
                    val text = remember(target) { serverLog() }
                    InfoTextPage(
                        title = "Server log",
                        text = text,
                        emptyText = "No log yet",
                        onBack = { page = INFO_MAIN },
                    )
                }

                INFO_REPORT -> {
                    val text = remember(target) { engineReport() }
                    InfoTextPage(
                        title = "Engine report",
                        text = text,
                        emptyText = "No report yet",
                        onBack = { page = INFO_MAIN },
                    )
                }

                else -> InfoMainPage(
                    engine = engine,
                    version = version,
                    supported = supported,
                    threads = threads,
                    idleMinutes = idleMinutes,
                    freeMemory = freeMemory,
                    freeStorage = storage,
                    onThreads = { page = INFO_THREADS },
                    onIdle = { page = INFO_IDLE },
                    onLog = { page = INFO_LOG },
                    onReport = { page = INFO_REPORT },
                    onStop = onStop,
                )
            }
        }
    }
}

@Composable
private fun InfoMainPage(
    engine: EngineState,
    version: String?,
    supported: Boolean,
    threads: Int,
    idleMinutes: Int,
    freeMemory: Long,
    freeStorage: Long,
    onThreads: () -> Unit,
    onIdle: () -> Unit,
    onLog: () -> Unit,
    onReport: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = KnoxTheme.colors
    KnoxSheetBody {
        Row(verticalAlignment = Alignment.Bottom) {
            KText(
                "llama.cpp",
                color = colors.textPrimary,
                style = KnoxTheme.typography.greeting.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold),
            )
            Spacer(Modifier.width(10.dp))
            KText(
                version ?: "Not installed",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = 14.sp),
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .border(1.dp, colors.border, RoundedCornerShape(20.dp)),
        ) {
            InfoRow(
                label = "Engine",
                value = when {
                    !supported -> "Not supported"
                    version != null -> "llama.cpp $version"
                    else -> "llama.cpp"
                },
            )
            InfoRow(label = "Server", value = engineLabel(engine), valueColor = engineColor(engine))
            InfoRow(
                label = "Threads",
                value = if (threads <= 0) "Auto" else threads.toString(),
                onClick = onThreads,
            )
            InfoRow(
                label = "Unload when idle",
                value = when (idleMinutes) {
                    0 -> "Never"
                    5 -> "5 minutes"
                    30 -> "30 minutes"
                    else -> "10 minutes"
                },
                onClick = onIdle,
            )
            InfoRow(label = "Server log", value = null, onClick = onLog)
            InfoRow(label = "Engine report", value = null, onClick = onReport, last = true)
        }
        if (engine is EngineState.Running) {
            Spacer(Modifier.height(14.dp))
            KnoxButton(
                text = "Stop server",
                onClick = onStop,
                filled = false,
                danger = true,
                cornerRadius = 20.dp,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        KText(
            "Free memory about ${formatGigabytes(freeMemory)} · " +
                "Free storage about ${formatGigabytes(freeStorage)}",
            color = colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
        )
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String?,
    onClick: (() -> Unit)? = null,
    valueColor: Color? = null,
    last: Boolean = false,
) {
    val colors = KnoxTheme.colors
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KText(label, color = colors.textPrimary, style = KnoxTheme.typography.body)
            Spacer(Modifier.weight(1f))
            if (value != null) {
                KText(
                    value,
                    color = valueColor ?: colors.textSecondary,
                    style = KnoxTheme.typography.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onClick != null) {
                Spacer(Modifier.width(6.dp))
                KText("›", color = colors.textSecondary, style = KnoxTheme.typography.body)
            }
        }
        if (!last) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .padding(horizontal = 18.dp)
                    .background(colors.border),
            )
        }
    }
}

@Composable
private fun InfoOptionPage(
    title: String,
    selected: Int,
    options: List<Pair<Int, String>>,
    onBack: () -> Unit,
    onSelect: (Int) -> Unit,
) {
    val colors = KnoxTheme.colors
    KnoxSheetBody {
        InfoPageHeader(title, onBack)
        Spacer(Modifier.height(8.dp))
        options.forEach { (value, label) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelect(value) }
                    .padding(horizontal = 8.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KText(
                    label,
                    color = colors.textPrimary,
                    style = KnoxTheme.typography.body,
                    modifier = Modifier.weight(1f),
                )
                KnoxRadio(selected = value == selected, onClick = { onSelect(value) })
            }
        }
    }
}

@Composable
private fun InfoTextPage(
    title: String,
    text: String,
    emptyText: String,
    onBack: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    KnoxSheetBody {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            InfoPageHeader(title, onBack, modifier = Modifier.weight(1f))
            KnoxIconButton(
                imageVector = Icons.Outlined.ContentCopy,
                contentDescription = "Copy",
                onClick = {
                    context.copyToClipboard(if (text.isBlank()) emptyText else text)
                    context.toast("Copied")
                },
                tint = colors.textSecondary,
                size = 40.dp,
                iconSize = 20.dp,
            )
        }
        Spacer(Modifier.height(12.dp))
        if (text.isBlank()) {
            KText(emptyText, color = colors.textSecondary, style = KnoxTheme.typography.secondary)
        } else {
            MonospaceBlock(text)
        }
    }
}

@Composable
private fun InfoPageHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KnoxTheme.colors
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable { onBack() },
            contentAlignment = Alignment.Center,
        ) {
            KnoxIcon(
                Icons.Outlined.ArrowBack,
                "Back",
                Modifier.size(22.dp),
                colors.textPrimary,
            )
        }
        Spacer(Modifier.width(4.dp))
        KText(
            title,
            color = colors.textPrimary,
            style = KnoxTheme.typography.greeting.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold),
        )
    }
}

@Composable
private fun MonospaceBlock(text: String) {
    val colors = KnoxTheme.colors
    val h = rememberScrollState()
    val v = rememberScrollState()
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 220.dp, max = 420.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(colors.settingsBackground)
            .horizontalScroll(h)
            .verticalScroll(v)
            .padding(12.dp),
    ) {
        SelectionContainer {
            KText(
                text,
                color = colors.textPrimary,
                style = KnoxTheme.typography.small.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                ),
            )
        }
    }
}

/* ---------------------------------------------------------------- cards */

@Composable
private fun ModelCard(
    model: LocalModelEntity,
    progress: TransferProgress?,
    active: Boolean,
    hasReport: Boolean,
    onTap: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val shape = RoundedCornerShape(20.dp)
    val transferring = model.status == "downloading" || model.status == "importing"
    val dimmed = model.status == "missing"
    val ready = model.status == "ready"
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.settingsCard)
            .then(if (ready) Modifier.clickable { onTap() } else Modifier)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                KText(
                    model.cardTitle(),
                    color = if (dimmed) colors.textSecondary else colors.textPrimary,
                    style = KnoxTheme.typography.body.copy(fontSize = 16.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                KText(
                    "${model.quantization.ifBlank { "GGUF" }} · ${formatBytes(model.sizeBytes)} · " +
                        "${formatContextLength(model.nCtx.toLong())} ctx",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ModelChip(if (model.isInstruct) "Instruct" else "Base", accent = true)
                    if (!model.isInstruct) ModelChip("Tools off", accent = false)
                }
            }
            if (active) {
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(colors.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    KnoxIcon(Icons.Outlined.Check, "Active model", Modifier.size(18.dp), Color.White)
                }
            }
        }

        if (transferring) {
            Spacer(Modifier.height(12.dp))
            val bytes = progress?.bytes ?: 0L
            val total = progress?.total?.takeIf { it > 0L } ?: model.sizeBytes
            val fraction = if (total > 0L) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(colors.border),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(colors.accent),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                KText(
                    if (progress?.verifying == true) {
                        val percent = if (total > 0L) ((bytes * 100) / total).coerceIn(0L, 100L) else 0L
                        "Verifying... $percent%"
                    } else {
                        "${formatBytes(bytes)} / ${formatBytes(total)}" +
                            (progress?.speedBytesPerSecond?.takeIf { it > 0L }?.let {
                                " · ${formatBytes(it)}/s"
                            } ?: "")
                    },
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
                    modifier = Modifier.weight(1f),
                )
                KText(
                    "Cancel",
                    color = colors.danger,
                    style = KnoxTheme.typography.secondary.copy(fontWeight = FontWeight.Bold),
                    modifier = Modifier.clickable { onCancel() }.padding(6.dp),
                )
            }
        }

        if (model.status == "failed") {
            Spacer(Modifier.height(10.dp))
            model.errorMessage?.takeIf { it.isNotBlank() }?.let { message ->
                KText(
                    message,
                    color = colors.danger,
                    style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
                )
                Spacer(Modifier.height(10.dp))
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (hasReport) {
                    KText(
                        "Details",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.secondary.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onDetails() }
                            .padding(horizontal = 10.dp, vertical = 12.dp),
                    )
                }
                if (model.sourceType == "link") {
                    KnoxButton(
                        text = "Retry",
                        onClick = onRetry,
                        filled = false,
                        modifier = Modifier.weight(1f),
                    )
                }
                KnoxButton(
                    text = "Delete",
                    onClick = onDelete,
                    filled = false,
                    danger = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (dimmed) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                KText(
                    "File missing",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
                    modifier = Modifier.weight(1f),
                )
                KnoxButton(text = "Delete", onClick = onDelete, filled = false, danger = true)
            }
        }
    }
}

@Composable
private fun ModelChip(text: String, accent: Boolean) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (accent) colors.accentChipBg else colors.border)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        KText(
            text,
            color = if (accent) colors.accent else colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontWeight = FontWeight.Bold),
        )
    }
}

@Composable
private fun SpeedDialPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    maxWidth: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .widthIn(max = maxWidth)
            .clip(CircleShape)
            .background(colors.surface)
            .border(1.dp, colors.border, CircleShape)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KnoxIcon(icon, null, Modifier.size(18.dp), colors.textPrimary)
        Spacer(Modifier.width(8.dp))
        KText(
            label,
            color = colors.textPrimary,
            style = KnoxTheme.typography.body.copy(fontSize = 16.sp),
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/* --------------------------------------------------------------- sheets */

@Composable
private fun LinkSheet(
    error: String?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onDownload: (String, String) -> Unit,
) {
    val colors = KnoxTheme.colors
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }

    KnoxBottomSheet(onDismiss = onDismiss) {
        KnoxSheetBody {
            KText("Load model from link", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(14.dp))
            KnoxInputField(
                value = url,
                onValueChange = { url = it },
                placeholder = "https://huggingface.co/.../model.gguf",
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            KnoxInputField(
                value = token,
                onValueChange = { token = it },
                label = "Access token (for gated Hugging Face models)",
                placeholder = "",
                masked = !reveal,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                trailing = {
                    KnoxIconButton(
                        imageVector = if (reveal) {
                            Icons.Outlined.VisibilityOff
                        } else {
                            Icons.Outlined.Visibility
                        },
                        contentDescription = "Toggle token visibility",
                        onClick = { reveal = !reveal },
                        tint = colors.textSecondary,
                        size = 36.dp,
                        iconSize = 20.dp,
                    )
                },
            )
            Spacer(Modifier.height(6.dp))
            KText(
                "Only sent to huggingface.co",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
            )
            error?.let {
                Spacer(Modifier.height(10.dp))
                KText(it, color = colors.danger, style = KnoxTheme.typography.secondary)
            }
            Spacer(Modifier.height(18.dp))
            KnoxButton(
                text = if (busy) "Checking..." else "Download",
                onClick = { onDownload(url, token) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ModelSheet(
    model: LocalModelEntity,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onContext: () -> Unit,
    onUse: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = KnoxTheme.colors
    KnoxBottomSheet(onDismiss = onDismiss) {
        KnoxSheetBody {
            KText(model.cardTitle(), style = KnoxTheme.typography.title)
            Spacer(Modifier.height(4.dp))
            KText(
                "${model.quantization.ifBlank { "GGUF" }} · ${formatBytes(model.sizeBytes)} · " +
                    "${formatContextLength(model.nCtx.toLong())} ctx",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
            )
            if (!model.isInstruct) {
                Spacer(Modifier.height(10.dp))
                KText(
                    "This model isn't instruction-tuned. Tools are off and replies may be poor. " +
                        "Instruction-tuned models (names with instruct, it or chat) work best.",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
                )
            }
            Spacer(Modifier.height(16.dp))
            SheetAction("Rename", onRename)
            SheetAction("Context length", onContext)
            Spacer(Modifier.height(16.dp))
            KnoxButton(text = "Use this model", onClick = onUse, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            KnoxButton(
                text = "Delete",
                onClick = onDelete,
                filled = false,
                danger = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SheetAction(label: String, onClick: () -> Unit) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(label, color = colors.textPrimary, style = KnoxTheme.typography.body)
        Spacer(Modifier.weight(1f))
        KText("›", color = colors.textSecondary, style = KnoxTheme.typography.body)
    }
}

@Composable
private fun RenameDialog(
    model: LocalModelEntity,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember { mutableStateOf(model.cardTitle()) }
    KnoxDialog(onDismiss = onDismiss) {
        KText("Rename model", style = KnoxTheme.typography.title)
        Spacer(Modifier.height(14.dp))
        KnoxInputField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            KnoxButton("Cancel", onDismiss, filled = false)
            Spacer(Modifier.width(10.dp))
            KnoxButton("Save", { onSave(text) }, enabled = text.isNotBlank())
        }
    }
}

@Composable
private fun LocalContextDialog(
    model: LocalModelEntity,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit,
) {
    val colors = KnoxTheme.colors
    val max = model.trainCtx.takeIf { it >= 512L }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
        ?: 32768
    var text by remember { mutableStateOf(model.nCtx.toString()) }
    val parsed = text.trim().toIntOrNull()?.takeIf { it in 512..max }
    val kvEstimate = parsed?.let { estimateKvBytes(model, it.toLong()) } ?: 0L

    KnoxDialog(onDismiss = onDismiss) {
        KText("Context length", style = KnoxTheme.typography.title)
        Spacer(Modifier.height(10.dp))
        KText(
            "Tokens the model can use at once. Between 512 and ${formatContextLength(max.toLong())}.",
            color = colors.textSecondary,
            style = KnoxTheme.typography.secondary,
        )
        Spacer(Modifier.height(14.dp))
        KnoxInputField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        if (kvEstimate > 0L) {
            Spacer(Modifier.height(8.dp))
            KText(
                "KV cache about ${formatBytes(kvEstimate)}",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
            )
        }
        Spacer(Modifier.height(6.dp))
        KText(
            "This applies the next time the model loads.",
            color = colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
        )
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            KnoxButton("Cancel", onDismiss, filled = false)
            Spacer(Modifier.width(10.dp))
            KnoxButton("Save", { parsed?.let(onSave) }, enabled = parsed != null)
        }
    }
}

@Composable
private fun MonospaceSheet(
    title: String,
    text: String,
    emptyText: String,
    onDismiss: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    KnoxBottomSheet(onDismiss = onDismiss) {
        KnoxSheetBody {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                KText(title, style = KnoxTheme.typography.title, modifier = Modifier.weight(1f))
                KnoxIconButton(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = "Copy",
                    onClick = {
                        context.copyToClipboard(if (text.isBlank()) emptyText else text)
                        context.toast("Copied")
                    },
                    tint = colors.textSecondary,
                    size = 40.dp,
                    iconSize = 20.dp,
                )
            }
            Spacer(Modifier.height(12.dp))
            if (text.isBlank()) {
                KText(emptyText, color = colors.textSecondary, style = KnoxTheme.typography.secondary)
            } else {
                MonospaceBlock(text)
            }
        }
    }
}

/* ------------------------------------------------------------- helpers */

private fun engineLabel(state: EngineState): String = when (state) {
    is EngineState.Stopped -> "Stopped"
    is EngineState.Starting -> "Loading ${state.modelName}"
    is EngineState.Running -> "Running ${state.modelName}"
    is EngineState.Error -> "Error"
}

private fun engineStateWord(state: EngineState): String = when (state) {
    is EngineState.Stopped -> "Stopped"
    is EngineState.Starting -> "Loading"
    is EngineState.Running -> "Running"
    is EngineState.Error -> "Error"
}

@Composable
private fun engineColor(state: EngineState): Color? {
    val colors = KnoxTheme.colors
    return when (state) {
        is EngineState.Error -> colors.danger
        is EngineState.Running -> colors.accent
        else -> null
    }
}

private fun formatGigabytes(bytes: Long): String {
    if (bytes <= 0L) return "0 GB"
    return String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

private fun estimateKvBytes(model: LocalModelEntity, ctx: Long): Long {
    val layers = model.blockCount
    val embed = model.embeddingLength
    val heads = model.headCount
    val headsKv = model.headCountKv.takeIf { it > 0L } ?: heads
    if (layers <= 0L || ctx <= 0L || embed <= 0L) return 0L
    val embedKv = if (heads > 0L) embed * headsKv / heads else embed
    return 2L * layers * ctx * embedKv * 2L
}
