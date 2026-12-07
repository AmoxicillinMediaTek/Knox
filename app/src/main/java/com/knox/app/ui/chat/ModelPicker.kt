package com.knox.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.db.ProviderEntity
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxDivider
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxInputField
import com.knox.app.ui.theme.KnoxTheme

@Composable
fun ModelPickerSheet(
    models: List<ModelEntity>,
    providers: List<ProviderEntity>,
    activeProviderId: Long,
    activeModelId: String,
    onSelect: (Long, String) -> Unit,
    onRemoveCustom: (Long) -> Unit,
    onUseModelId: (Long, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = KnoxTheme.colors
    var query by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .background(colors.scrim)
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .clip(KnoxTheme.shapes.sheet)
                .background(colors.surface)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(top = 14.dp),
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                KText("Select model", style = KnoxTheme.typography.title)
                Spacer(Modifier.height(12.dp))
                KnoxInputField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Search models",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(6.dp))

            if (models.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    KText(
                        "No models. Add a provider in Settings",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.body,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    var firstGroup = true
                    providers.forEach { provider ->
                        val providerModels = models.filter {
                            it.providerId == provider.id && it.modelId.contains(query.trim(), ignoreCase = true)
                        }
                        if (providerModels.isNotEmpty()) {
                            if (!firstGroup) {
                                item(key = "divider_${provider.id}") {
                                    KnoxDivider(modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp))
                                }
                            }
                            firstGroup = false
                            item(key = "header_${provider.id}") {
                                KText(
                                    provider.name,
                                    color = colors.textSecondary,
                                    style = KnoxTheme.typography.small,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                )
                            }
                            items(providerModels, key = { "model_${it.id}" }) { model ->
                                ModelRow(
                                    model = model,
                                    selected = provider.id == activeProviderId && model.modelId == activeModelId,
                                    onSelect = {
                                        onSelect(provider.id, model.modelId)
                                        onDismiss()
                                    },
                                    onRemoveCustom = { onRemoveCustom(model.id) },
                                )
                            }
                        }
                    }
                }
            }

            KnoxDivider(modifier = Modifier.padding(top = 8.dp))
            UseModelIdBlock(
                providers = providers,
                defaultProviderId = if (activeProviderId > 0L) {
                    activeProviderId
                } else {
                    providers.firstOrNull()?.id ?: -1L
                },
                onUse = { providerId, modelId ->
                    onUseModelId(providerId, modelId)
                    onDismiss()
                },
            )
        }
    }
}

@Composable
private fun ModelRow(
    model: ModelEntity,
    selected: Boolean,
    onSelect: () -> Unit,
    onRemoveCustom: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onSelect() }
            .padding(start = 10.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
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
                    .background(colors.border)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                KText("custom", color = colors.textSecondary, style = KnoxTheme.typography.small)
            }
            Spacer(Modifier.width(2.dp))
            Box(
                Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable { onRemoveCustom() },
                contentAlignment = Alignment.Center,
            ) {
                KnoxIcon(Icons.Outlined.Close, "Remove custom model", Modifier.size(16.dp), colors.textSecondary)
            }
        }
        if (selected) {
            Spacer(Modifier.width(4.dp))
            KnoxIcon(Icons.Outlined.Check, null, Modifier.size(20.dp), colors.accent)
            Spacer(Modifier.width(4.dp))
        }
    }
}

@Composable
private fun UseModelIdBlock(
    providers: List<ProviderEntity>,
    defaultProviderId: Long,
    onUse: (Long, String) -> Unit,
) {
    val colors = KnoxTheme.colors
    var modelId by remember { mutableStateOf("") }
    var selectedProviderId by remember { mutableStateOf(defaultProviderId) }
    var showProviderPopup by remember { mutableStateOf(false) }

    LaunchedEffect(providers, defaultProviderId) {
        if (providers.none { it.id == selectedProviderId }) {
            selectedProviderId = providers.firstOrNull()?.id ?: -1L
        }
    }
    val selectedProvider = providers.firstOrNull { it.id == selectedProviderId }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp),
    ) {
        KText("Use model id", color = colors.textSecondary, style = KnoxTheme.typography.secondary)
        Spacer(Modifier.height(8.dp))
        KnoxInputField(
            value = modelId,
            onValueChange = { modelId = it },
            placeholder = "Model id (e.g. gpt-4o)",
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))

        if (providers.isEmpty()) {
            KText(
                "Add a provider in Settings",
                color = colors.textSecondary,
                style = KnoxTheme.typography.secondary,
            )
        } else {
            Box {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.background)
                        .border(1.dp, colors.border, RoundedCornerShape(14.dp))
                        .clickable { showProviderPopup = true }
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KText(
                        selectedProvider?.name ?: "Select provider",
                        style = KnoxTheme.typography.body,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    KnoxIcon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(20.dp), colors.textSecondary)
                }
                if (showProviderPopup) {
                    Popup(
                        onDismissRequest = { showProviderPopup = false },
                        properties = PopupProperties(focusable = true),
                    ) {
                        Column(
                            Modifier
                                .widthIn(min = 200.dp, max = 300.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.settingsCard)
                                .padding(vertical = 6.dp),
                        ) {
                            providers.forEach { provider ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedProviderId = provider.id
                                            showProviderPopup = false
                                        }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    KText(
                                        provider.name,
                                        style = KnoxTheme.typography.body,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (provider.id == selectedProviderId) {
                                        Spacer(Modifier.width(10.dp))
                                        KnoxIcon(Icons.Outlined.Check, null, Modifier.size(18.dp), colors.accent)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        KnoxButton(
            text = "Use model id",
            onClick = { onUse(selectedProviderId, modelId.trim()) },
            enabled = modelId.isNotBlank() && providers.isNotEmpty(),
            cornerRadius = 20.dp,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}