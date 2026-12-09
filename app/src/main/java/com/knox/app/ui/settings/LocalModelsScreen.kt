package com.knox.app.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.util.copyToClipboard
import com.knox.app.util.toast
import com.knox.app.vm.LocalModelsViewModel
import kotlinx.coroutines.flow.collectLatest
import java.util.Locale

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
    val supported = viewModel.supported

    var dialOpen by remember { mutableStateOf(false) }
    var showLink by remember { mutableStateOf(false) }
    var showFileNote by remember { mutableStateOf(false) }
    var showThreads by remember { mutableStateOf(false) }
    var showIdle by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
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
                item(key = "engine") {
                    EngineCard(
                        engine = engine,
                        version = viewModel.engineVersion,
                        supported = supported,
                        threads = settings.llamaThreads,
                        idleMinutes = settings.llamaIdleMinutes,
                        onThreads = { showThreads = true },
                        onIdle = { showIdle = true },
                        onLog = { showLog = true },
                        onReport = { showReport = true },
                        onStop = viewModel::stopServer,
                    )
                }
                item(key = "free") {
                    KText(
                        "Free memory about ${formatGigabytes(LocalSupport.freeMemoryBytes(context))} · " +
                            "Free storage about ${formatGigabytes(viewModel.freeStorage)}",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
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
                            onTap = { sheetModel = model },
                            onCancel = { viewModel.cancel(model) },
                            onRetry = { viewModel.retry(model) },
                            onDelete = { deleteTarget = model },
                        )
                    }
                }
            }
        }

        if (dialOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(colors.scrim)
                    .clickable { dialOpen = false },
            )
        }

        Column(
            Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(16.dp),
            horizontalAlignment = Alignment.End,
        ) {
            AnimatedVisibility(
                visible = dialOpen,
                enter = fadeIn(tween(150)) + slideInVertically(tween(180)) { it / 3 },
                exit = fadeOut(tween(120)) + slideOutVertically(tween(150)) { it / 3 },
            ) {
                Column(horizontalAlignment = Alignment.End) {
                    SpeedDialPill(
                        label = "Load model from link (GGUF)",
                        icon = Icons.Outlined.Link,
                    ) {
                        dialOpen = false
                        showLink = true
                    }
                    Spacer(Modifier.height(10.dp))
                    SpeedDialPill(
                        label = "Load model from files",
                        icon = Icons.Outlined.FolderOpen,
                    ) {
                        dialOpen = false
                        showFileNote = true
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

    if (showLink) {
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

    if (showFileNote) {
        KnoxBottomSheet(onDismiss = { showFileNote = false }) {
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
            Spacer(Modifier.height(10.dp))
        }
    }

    if (showThreads) {
        OptionSheet(
            title = "Threads",
            selected = settings.llamaThreads,
            options = buildList {
                add(0 to "Auto")
                val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
                for (value in 1..cores) add(value to value.toString())
            },
            onSelect = { value ->
                viewModel.setThreads(value)
                showThreads = false
            },
            onDismiss = { showThreads = false },
        )
    }

    if (showIdle) {
        OptionSheet(
            title = "Unload when idle",
            selected = settings.llamaIdleMinutes,
            options = listOf(
                5 to "5 minutes",
                10 to "10 minutes",
                30 to "30 minutes",
                0 to "Never",
            ),
            onSelect = { value ->
                viewModel.setIdleMinutes(value)
                showIdle = false
            },
            onDismiss = { showIdle = false },
        )
    }

    if (showLog) {
        MonospaceSheet(
            title = "Server log",
            emptyText = "No log yet",
            text = viewModel.serverLog(),
            onDismiss = { showLog = false },
        )
    }

    if (showReport) {
        MonospaceSheet(
            title = "Engine report",
            emptyText = "No report yet",
            text = viewModel.engineReport(),
            onDismiss = { showReport = false },
        )
    }

    sheetModel?.let { model ->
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

    renameTarget?.let { model ->
        RenameDialog(
            model = model,
            onDismiss = { renameTarget = null },
            onSave = { name ->
                viewModel.rename(model, name)
                renameTarget = null
            },
        )
    }

    contextTarget?.let { model ->
        LocalContextDialog(
            model = model,
            onDismiss = { contextTarget = null },
            onSave = { tokens ->
                viewModel.setContext(model, tokens)
                contextTarget = null
            },
        )
    }

    deleteTarget?.let { model ->
        KnoxConfirmDialog(
            title = "Delete model?",
            message = "This deletes the model file.",
            confirmText = "Delete",
            onConfirm = { viewModel.delete(model) },
            onDismiss = { deleteTarget = null },
        )
    }

    metered?.let { pending ->
        KnoxConfirmDialog(
            title = "You're on mobile data",
            message = "Download ${formatGigabytes(pending.bytes)}?",
            confirmText = "Download",
            onConfirm = { viewModel.confirmMeteredDownload() },
            onDismiss = { viewModel.dismissMeteredDownload() },
        )
    }
}

@Composable
private fun EngineCard(
    engine: EngineState,
    version: String?,
    supported: Boolean,
    threads: Int,
    idleMinutes: Int,
    onThreads: () -> Unit,
    onIdle: () -> Unit,
    onLog: () -> Unit,
    onReport: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.settingsCard)
            .padding(vertical = 6.dp),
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
        if (engine is EngineState.Running) {
            Spacer(Modifier.height(8.dp))
            KnoxButton(
                text = "Stop server",
                onClick = onStop,
                filled = false,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            )
        }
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
private fun ModelCard(
    model: LocalModelEntity,
    progress: TransferProgress?,
    active: Boolean,
    onTap: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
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
                    model.displayName,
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
                        "Verifying..."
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
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
    onClick: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .clip(CircleShape)
            .background(colors.surface)
            .border(1.dp, colors.border, CircleShape)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KnoxIcon(icon, null, Modifier.size(18.dp), colors.textPrimary)
        Spacer(Modifier.width(8.dp))
        KText(label, color = colors.textPrimary, style = KnoxTheme.typography.body.copy(fontSize = 16.sp))
    }
}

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
        KText("Load model from link", style = KnoxTheme.typography.title)
        Spacer(Modifier.height(14.dp))
        KnoxInputField(
            value = url,
            onValueChange = { url = it },
            placeholder = "https://huggingface.co/.../model.gguf",
            singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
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
        Spacer(Modifier.height(10.dp))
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
        KText(model.displayName, style = KnoxTheme.typography.title)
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
        Spacer(Modifier.height(10.dp))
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
    var text by remember { mutableStateOf(model.displayName) }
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
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = KeyboardType.Number,
            ),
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
private fun OptionSheet(
    title: String,
    selected: Int,
    options: List<Pair<Int, String>>,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = KnoxTheme.colors
    KnoxBottomSheet(onDismiss = onDismiss) {
        KText(title, style = KnoxTheme.typography.title)
        Spacer(Modifier.height(12.dp))
        options.forEach { (value, label) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(value) }
                    .padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KText(
                    label,
                    color = colors.textPrimary,
                    style = KnoxTheme.typography.body,
                    modifier = Modifier.weight(1f),
                )
                if (value == selected) {
                    KnoxIcon(Icons.Outlined.Check, null, Modifier.size(20.dp), colors.accent)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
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
            val h = rememberScrollState()
            val v = rememberScrollState()
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 420.dp)
                    .clip(RoundedCornerShape(12.dp))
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
        Spacer(Modifier.height(12.dp))
    }
}

private fun engineLabel(state: EngineState): String = when (state) {
    is EngineState.Stopped -> "Stopped"
    is EngineState.Starting -> "Loading ${state.modelName}"
    is EngineState.Running -> "Running ${state.modelName}"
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
