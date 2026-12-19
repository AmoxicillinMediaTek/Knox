package com.knox.app.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.FolderDelete
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.knox.app.AppContainer
import com.knox.app.data.prefs.Appearance
import com.knox.app.ui.components.CardContainer
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxConfirmDialog
import com.knox.app.ui.components.KnoxOverlayHost
import com.knox.app.ui.components.KnoxIconButton
import com.knox.app.ui.components.KnoxSlider
import com.knox.app.ui.components.KnoxSwitch
import com.knox.app.ui.components.PersistedTextField
import com.knox.app.ui.components.SettingRow
import com.knox.app.ui.components.rememberPersistedValue
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.util.SupportedLanguages
import com.knox.app.util.applyLocaleLanguage
import com.knox.app.util.toast
import com.knox.app.vm.SettingsViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsTopBar(title: String, onBack: () -> Unit) {
    val colors = KnoxTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        KnoxIconButton(
            imageVector = Icons.Outlined.ChevronLeft,
            contentDescription = "Back",
            onClick = onBack,
            modifier = Modifier.align(Alignment.CenterStart),
            tint = colors.textPrimary,
            background = colors.settingsCard,
            size = 40.dp,
            iconSize = 22.dp,
        )
        KText(title, style = KnoxTheme.typography.title)
    }
}

@Composable
fun SettingsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenTab: (String) -> Unit,
) {
    val colors = KnoxTheme.colors
    val viewModel: SettingsViewModel = viewModel(factory = container.settingsViewModelFactory)
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val alpine by container.alpineManager.state.collectAsStateWithLifecycle()

    val appearanceLabel = when (settings.appearance) {
        Appearance.SYSTEM -> "System"
        Appearance.LIGHT -> "Light"
        Appearance.DARK -> "Dark"
    }
    val languageLabel = SupportedLanguages.firstOrNull { it.tag == settings.language }?.label ?: "English"

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.settingsBackground)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        SettingsTopBar("Settings", onBack)
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CardContainer { SettingRow(Icons.Outlined.Dns, "Providers", { onOpenTab("providers") }) }
            CardContainer {
                SettingRow(
                    Icons.Outlined.Terminal,
                    "Linux (Alpine)",
                    { onOpenTab("linux") },
                    value = alpineSettingsValue(alpine),
                )
            }
            CardContainer { SettingRow(Icons.Outlined.Storage, "Data controls", { onOpenTab("data") }) }
            CardContainer {
                SettingRow(Icons.Outlined.Language, "Language", { onOpenTab("language") }, value = languageLabel)
            }
            CardContainer {
                SettingRow(Icons.Outlined.Contrast, "Appearance", { onOpenTab("appearance") }, value = appearanceLabel)
            }
            CardContainer { SettingRow(Icons.Outlined.FormatSize, "Font size", { onOpenTab("font") }) }
            CardContainer { SettingRow(Icons.Outlined.Tune, "Personalization", { onOpenTab("personalization") }) }
        }
    }
}

@Composable
fun AppearanceScreen(container: AppContainer, onBack: () -> Unit) {
    val colors = KnoxTheme.colors
    val viewModel: SettingsViewModel = viewModel(factory = container.settingsViewModelFactory)
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.settingsBackground)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        SettingsTopBar("Appearance", onBack)
        Column(Modifier.padding(16.dp)) {
            CardContainer {
                Appearance.entries.forEachIndexed { index, option ->
                    RadioSettingRow(
                        label = when (option) {
                            Appearance.SYSTEM -> "System"
                            Appearance.LIGHT -> "Light"
                            Appearance.DARK -> "Dark"
                        },
                        selected = settings.appearance == option,
                        onClick = { viewModel.setAppearance(option) },
                    )
                    if (index != Appearance.entries.lastIndex) {
                        Box(Modifier.height(1.dp).fillMaxWidth().background(colors.border))
                    }
                }
            }
        }
    }
}

@Composable
fun LanguageScreen(container: AppContainer, onBack: () -> Unit) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    val viewModel: SettingsViewModel = viewModel(factory = container.settingsViewModelFactory)
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.settingsBackground)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        SettingsTopBar("Language", onBack)
        Column(Modifier.padding(16.dp)) {
            CardContainer {
                SupportedLanguages.forEachIndexed { index, option ->
                    CheckSettingRow(
                        label = option.label,
                        checked = settings.language == option.tag,
                        onClick = {
                            viewModel.setLanguage(option.tag)
                            applyLocaleLanguage(context, option.tag)
                        },
                    )
                    if (index != SupportedLanguages.lastIndex) {
                        Box(Modifier.height(1.dp).fillMaxWidth().background(colors.border))
                    }
                }
            }
        }
    }
}

private data class MaxTokensValue(val auto: Boolean, val tokens: Int)

@Composable
fun FontSizeScreen(container: AppContainer, onBack: () -> Unit) {
    val colors = KnoxTheme.colors
    val repository = container.settingsRepository
    val fontScaleFlow = remember(repository) { repository.settings.map { it.fontScale } }
    val fontScale = rememberPersistedValue(
        load = { repository.settings.first().fontScale },
        external = fontScaleFlow,
        save = { repository.setFontScale(it) },
        appScope = container.appScope,
        fallback = 1.0f,
    )
    val localScale = fontScale.value

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.settingsBackground)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        SettingsTopBar("Font size", onBack)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            CardContainer {
                Column(Modifier.padding(18.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        KText("Preview", color = colors.textSecondary, style = KnoxTheme.typography.secondary)
                        KText(
                            if (localScale != null) "${(localScale * 100).roundToInt()}%" else "…",
                            color = colors.accent,
                            style = KnoxTheme.typography.secondary,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    if (localScale != null) {
                        KnoxSlider(
                            value = localScale,
                            onValueChange = fontScale.onValueChange,
                            valueRange = 0.85f..1.3f,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Spacer(Modifier.height(36.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    KText(
                        "The quick brown fox jumps over the lazy dog.",
                        style = KnoxTheme.typography.body,
                    )
                }
            }
        }
    }
}

@Composable
fun PersonalizationScreen(container: AppContainer, onBack: () -> Unit) {
    val colors = KnoxTheme.colors
    val repository = container.settingsRepository
    val promptFlow = remember(repository) { repository.systemPrompt }
    val temperatureFlow = remember(repository) { repository.settings.map { it.temperature } }
    val maxTokensFlow = remember(repository) {
        repository.settings.map { settings ->
            MaxTokensValue(settings.maxTokens == null, settings.maxTokens ?: 4096)
        }
    }
    val temperature = rememberPersistedValue(
        load = { repository.settings.first().temperature },
        external = temperatureFlow,
        save = { repository.setTemperature(it) },
        appScope = container.appScope,
        fallback = 0.7f,
    )
    val maxTokens = rememberPersistedValue(
        load = {
            val stored = repository.settings.first()
            MaxTokensValue(stored.maxTokens == null, stored.maxTokens ?: 4096)
        },
        external = maxTokensFlow,
        save = { value -> repository.setMaxTokens(if (value.auto) null else value.tokens) },
        appScope = container.appScope,
        fallback = MaxTokensValue(auto = true, tokens = 4096),
    )
    val aiTitlesFlow = remember(repository) { repository.settings.map { it.aiChatTitles } }
    val aiTitles = rememberPersistedValue(
        load = { repository.settings.first().aiChatTitles },
        external = aiTitlesFlow,
        save = { repository.setAiChatTitles(it) },
        appScope = container.appScope,
        fallback = true,
    )
    val tempValue = temperature.value
    val maxTokensValue = maxTokens.value

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.settingsBackground)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        SettingsTopBar("Personalization", onBack)
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CardContainer {
                Column(Modifier.padding(18.dp)) {
                    KText("Default system prompt", style = KnoxTheme.typography.row)
                    Spacer(Modifier.height(10.dp))
                    PersistedTextField(
                        load = { repository.readSystemPrompt() },
                        external = promptFlow,
                        save = { repository.setSystemPrompt(it) },
                        appScope = container.appScope,
                        placeholder = "You are Knox, a helpful assistant.",
                        singleLine = false,
                        minHeight = 120.dp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            CardContainer {
                Column(Modifier.padding(18.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        KText("Temperature", style = KnoxTheme.typography.row)
                        KText(
                            if (tempValue != null) String.format(Locale.US, "%.2f", tempValue) else "…",
                            color = colors.accent,
                            style = KnoxTheme.typography.secondary,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    if (tempValue != null) {
                        KnoxSlider(
                            value = tempValue,
                            onValueChange = temperature.onValueChange,
                            valueRange = 0f..2f,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Spacer(Modifier.height(36.dp))
                    }
                }
            }

            CardContainer {
                Column(Modifier.padding(18.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KText(
                            "Generate chat titles with AI",
                            style = KnoxTheme.typography.row,
                            modifier = Modifier.weight(1f),
                        )
                        val aiTitlesValue = aiTitles.value
                        if (aiTitlesValue != null) {
                            KnoxSwitch(
                                checked = aiTitlesValue,
                                onCheckedChange = { aiTitles.onValueChange(it) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    KText(
                        "Sends your first message to the selected model in a separate request.",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.secondary,
                    )
                }
            }

            CardContainer {
                Column(Modifier.padding(18.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KText("Max tokens", style = KnoxTheme.typography.row)
                        KText(
                            when {
                                maxTokensValue == null -> "…"
                                maxTokensValue.auto -> "Auto"
                                else -> "${maxTokensValue.tokens}"
                            },
                            color = colors.accent,
                            style = KnoxTheme.typography.secondary,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    if (maxTokensValue != null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            KText(
                                "Auto (recommended)",
                                style = KnoxTheme.typography.row,
                                modifier = Modifier.weight(1f),
                            )
                            KnoxSwitch(
                                checked = maxTokensValue.auto,
                                onCheckedChange = { auto ->
                                    maxTokens.onValueChange(maxTokensValue.copy(auto = auto))
                                },
                            )
                        }
                        if (!maxTokensValue.auto) {
                            Spacer(Modifier.height(10.dp))
                            KnoxSlider(
                                value = maxTokensValue.tokens.toFloat(),
                                onValueChange = { raw ->
                                    val rounded = ((raw / 256f).roundToInt() * 256).coerceIn(256, 8192)
                                    maxTokens.onValueChange(maxTokensValue.copy(tokens = rounded))
                                },
                                valueRange = 256f..8192f,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    } else {
                        Spacer(Modifier.height(30.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun DataControlsScreen(container: AppContainer, onBack: () -> Unit) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    val viewModel: SettingsViewModel = viewModel(factory = container.settingsViewModelFactory)
    val exportJson by viewModel.exportJson.collectAsStateWithLifecycle()

    var pendingExportUri by remember { mutableStateOf<Uri?>(null) }
    var showDeleteAll by remember { mutableStateOf(false) }
    var showDeleteWorkspaces by remember { mutableStateOf(false) }
    var showRequestLog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { context.toast(it) }
    }

    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            pendingExportUri = uri
            viewModel.requestExport()
        }
    }

    val openDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (text != null) viewModel.importJson(text) else context.toast("Could not read file")
        }
    }

    LaunchedEffect(exportJson) {
        val json = exportJson ?: return@LaunchedEffect
        val uri = pendingExportUri ?: return@LaunchedEffect
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { output ->
                output.write(json.toByteArray(Charsets.UTF_8))
            }
        }.onSuccess { context.toast("Chats exported") }
            .onFailure { context.toast("Export failed") }
        pendingExportUri = null
        viewModel.consumeExport()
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
        SettingsTopBar("Data controls", onBack)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CardContainer {
                SettingRow(
                    icon = Icons.Outlined.FileUpload,
                    label = "Export chats to JSON",
                    onClick = { createDocument.launch("knox-chats.json") },
                    showChevron = false,
                )
            }
            CardContainer {
                SettingRow(
                    icon = Icons.Outlined.FileDownload,
                    label = "Import chats from JSON",
                    onClick = { openDocument.launch(arrayOf("application/json")) },
                    showChevron = false,
                )
            }
            CardContainer {
                SettingRow(
                    icon = Icons.Outlined.ReceiptLong,
                    label = "Last request log",
                    onClick = { showRequestLog = true },
                    showChevron = false,
                )
            }
            CardContainer {
                SettingRow(
                    icon = Icons.Outlined.CleaningServices,
                    label = "Clear cached models",
                    onClick = { viewModel.clearModels() },
                    showChevron = false,
                )
            }
            CardContainer {
                SettingRow(
                    icon = Icons.Outlined.FolderDelete,
                    label = "Delete all workspaces",
                    onClick = { showDeleteWorkspaces = true },
                    showChevron = false,
                )
            }
            CardContainer {
                SettingRow(
                    icon = Icons.Outlined.Delete,
                    label = "Delete all chats",
                    onClick = { showDeleteAll = true },
                    showChevron = false,
                    labelColor = colors.danger,
                )
            }
        }
    }

    KnoxOverlayHost(if (showDeleteAll) Unit else null) {
        KnoxConfirmDialog(
            title = "Delete all chats?",
            message = "This removes every chat and message from this device. It cannot be undone.",
            confirmText = "Delete all",
            onConfirm = viewModel::deleteAllChats,
            onDismiss = { showDeleteAll = false },
        )
    }
    KnoxOverlayHost(if (showDeleteWorkspaces) Unit else null) {
        KnoxConfirmDialog(
            title = "Delete all workspaces?",
            message = "All files the AI wrote in every chat will be removed. This cannot be undone.",
            confirmText = "Delete",
            onConfirm = { viewModel.deleteAllWorkspaces() },
            onDismiss = { showDeleteWorkspaces = false },
        )
    }
    KnoxOverlayHost(if (showRequestLog) Unit else null) {
        RequestLogSheet(onDismiss = { showRequestLog = false })
    }
    }
}

/* ---------------------------------------------------------------- rows */

@Composable
private fun RadioSettingRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(label, style = KnoxTheme.typography.row, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        com.knox.app.ui.components.KnoxRadio(selected = selected, onClick = onClick)
    }
}

@Composable
private fun CheckSettingRow(label: String, checked: Boolean, onClick: () -> Unit) {
    val colors = KnoxTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 18.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(label, style = KnoxTheme.typography.row, modifier = Modifier.weight(1f))
        if (checked) {
            Spacer(Modifier.width(12.dp))
            com.knox.app.ui.components.KnoxIcon(Icons.Outlined.Check, null, Modifier.size(20.dp), colors.accent)
        }
    }
}