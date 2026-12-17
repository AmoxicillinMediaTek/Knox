package com.knox.app.ui.settings

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.knox.app.AppContainer
import com.knox.app.ui.components.CardContainer
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxConfirmDialog
import com.knox.app.ui.components.KnoxOverlayHost
import com.knox.app.ui.components.KnoxIconButton
import com.knox.app.ui.components.KnoxInputField
import com.knox.app.ui.components.KnoxSwitch
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import com.knox.app.util.toast
import com.knox.app.vm.EditorModel
import com.knox.app.vm.ProviderEditorState
import com.knox.app.vm.ProvidersViewModel

@Composable
fun ThirdPartyProvidersScreen(container: AppContainer, onBack: () -> Unit) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    val viewModel: ProvidersViewModel = viewModel(factory = container.providersViewModelFactory)
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.events.collect { context.toast(it) }
    }

    BackHandler(enabled = editor != null) { viewModel.closeEditor() }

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
            SettingsTopBar("Third-party providers", onBack)
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!settings.thirdPartyEnabled) {
                    CardContainer {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            KText(
                                "Third-party providers are turned off.",
                                color = colors.textSecondary,
                                style = KnoxTheme.typography.secondary,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(12.dp))
                            KnoxButton(
                                text = "Turn on",
                                onClick = { viewModel.setThirdPartyEnabled(true) },
                                cornerRadius = 18.dp,
                            )
                        }
                    }
                }
                if (providers.isEmpty()) {
                    KText(
                        "No providers yet. Add one to choose a model and start chatting.",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.secondary,
                    )
                }
                providers.forEach { provider ->
                    CardContainer {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.startEditProvider(provider) }
                                .padding(18.dp),
                        ) {
                            KText(provider.name, style = KnoxTheme.typography.row)
                            Spacer(Modifier.height(6.dp))
                            KText(
                                provider.baseUrl,
                                color = colors.textSecondary,
                                style = KnoxTheme.typography.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                KnoxButton(
                    text = "Add provider",
                    onClick = { viewModel.startNewProvider() },
                    leading = Icons.Outlined.Add,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        editor?.let { state ->
            ProviderEditor(
                state = state,
                viewModel = viewModel,
                onClose = { viewModel.closeEditor() },
            )
        }
    }
}

@Composable
private fun ProviderEditor(
    state: ProviderEditorState,
    viewModel: ProvidersViewModel,
    onClose: () -> Unit,
) {
    val colors = KnoxTheme.colors
    var reveal by remember { mutableStateOf(false) }
    var modelQuery by remember { mutableStateOf("") }
    var showDelete by remember { mutableStateOf(false) }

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
            SettingsTopBar(
                title = if (state.providerId == null) "Add provider" else "Edit provider",
                onBack = onClose,
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                KnoxInputField(
                    value = state.name,
                    onValueChange = viewModel::setName,
                    label = "Provider name",
                    placeholder = "OpenAI",
                    modifier = Modifier.fillMaxWidth(),
                )
                KnoxInputField(
                    value = state.baseUrl,
                    onValueChange = viewModel::setBaseUrl,
                    label = "Base URL",
                    placeholder = "https://api.openai.com/v1",
                    modifier = Modifier.fillMaxWidth(),
                )
                KnoxInputField(
                    value = state.apiKey,
                    onValueChange = viewModel::setApiKey,
                    label = "API key",
                    placeholder = "sk-...",
                    masked = !reveal,
                    modifier = Modifier.fillMaxWidth(),
                    trailing = {
                        KnoxIconButton(
                            imageVector = if (reveal) {
                                Icons.Outlined.VisibilityOff
                            } else {
                                Icons.Outlined.Visibility
                            },
                            contentDescription = "Toggle key visibility",
                            onClick = { reveal = !reveal },
                            tint = colors.textSecondary,
                            size = 36.dp,
                            iconSize = 20.dp,
                        )
                    },
                )

                KnoxButton(
                    text = if (state.loading) "Loading..." else "Load models",
                    onClick = { viewModel.loadModels() },
                    enabled = !state.loading,
                    leading = Icons.Outlined.Refresh,
                    modifier = Modifier.fillMaxWidth(),
                )

                state.status?.let {
                    KText(it, color = colors.accent, style = KnoxTheme.typography.secondary)
                }
                state.error?.let {
                    KText(it, color = colors.danger, style = KnoxTheme.typography.secondary)
                }

                if (state.models.isNotEmpty()) {
                    KText("Models", style = KnoxTheme.typography.row)
                    KnoxInputField(
                        value = modelQuery,
                        onValueChange = { modelQuery = it },
                        placeholder = "Search models",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val query = modelQuery.trim()
                    val scope = if (query.isEmpty()) {
                        state.models
                    } else {
                        state.models.filter { it.modelId.contains(query, ignoreCase = true) }
                    }
                    ModelBulkHeader(
                        enabledCount = scope.count { it.enabled },
                        totalCount = scope.size,
                        loading = state.loading,
                        showSearchNote = query.isNotEmpty(),
                        canSelectAll = scope.isNotEmpty() && scope.any { !it.enabled },
                        canClear = scope.isNotEmpty() && scope.any { it.enabled },
                        onSelectAll = {
                            viewModel.setModelsEnabled(scope.map { it.modelId }, true)
                        },
                        onClear = {
                            viewModel.setModelsEnabled(scope.map { it.modelId }, false)
                        },
                    )
                    CardContainer {
                        scope.forEachIndexed { index, model ->
                            key(model.modelId) {
                                EditorModelRow(
                                    model = model,
                                    onToggle = { viewModel.toggleModel(model.modelId) },
                                )
                            }
                            if (index != scope.lastIndex) {
                                Box(Modifier.height(1.dp).fillMaxWidth().background(colors.border))
                            }
                        }
                    }
                }

                KnoxButton(
                    text = "Save",
                    onClick = { viewModel.save() },
                    enabled = !state.loading,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (state.providerId != null) {
                    KnoxButton(
                        text = "Delete provider",
                        onClick = { showDelete = true },
                        filled = false,
                        danger = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        KnoxOverlayHost(if (showDelete) Unit else null) {
            KnoxConfirmDialog(
                title = "Delete provider?",
                message = "This removes the provider and its cached models. Chats are kept.",
                confirmText = "Delete",
                onConfirm = { viewModel.delete() },
                onDismiss = { showDelete = false },
            )
        }
    }
}



@Composable
private fun ModelBulkHeader(
    enabledCount: Int,
    totalCount: Int,
    loading: Boolean,
    showSearchNote: Boolean,
    canSelectAll: Boolean,
    canClear: Boolean,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val light = colors.background.luminance() > 0.5f
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KText(
                "$enabledCount of $totalCount enabled",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                modifier = Modifier.weight(1f),
            )
            ModelBulkButton(
                text = "Select all",
                color = Color(0xFF4D6BFE),
                enabled = !loading && canSelectAll,
                onClick = onSelectAll,
            )
            Spacer(Modifier.width(4.dp))
            ModelBulkButton(
                text = "Clear",
                color = if (light) colors.textSecondary else Color.White,
                enabled = !loading && canClear,
                onClick = onClear,
            )
        }
        if (showSearchNote) {
            KText(
                "Applies to $totalCount shown models.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
    }
}

@Composable
private fun ModelBulkButton(
    text: String,
    color: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .widthIn(min = 48.dp)
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else 0.35f)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        KText(
            text,
            color = color,
            style = KnoxTheme.typography.secondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun EditorModelRow(model: EditorModel, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(
            model.modelId,
            style = KnoxTheme.typography.body,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (model.isCustom) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(KnoxTheme.colors.border)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                KText("custom", color = KnoxTheme.colors.textSecondary, style = KnoxTheme.typography.small)
            }
        }
        Spacer(Modifier.width(12.dp))
        KnoxSwitch(checked = model.enabled, onCheckedChange = { onToggle() })
    }
}
