package com.knox.app.ui.chat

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knox.app.data.db.LocalModelEntity
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.db.ProviderEntity
import com.knox.app.data.local.formatBytes
import com.knox.app.data.prefs.AppSettings
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxDivider
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxInputField
import com.knox.app.ui.theme.KnoxTheme

/**
 * Searchable model list. Reused inside the Model Settings sheet; it never opens
 * a Popup, so the provider choice for "Use model id" is inline.
 */
@Composable
fun ModelPickerContent(
    models: List<ModelEntity>,
    localModels: List<LocalModelEntity>,
    providers: List<ProviderEntity>,
    thirdPartyEnabled: Boolean,
    activeProviderId: Long,
    activeModelId: String,
    onSelect: (Long, String) -> Unit,
    onSelectLocal: (LocalModelEntity) -> Unit,
    onRemoveCustom: (Long) -> Unit,
    onUseModelId: (Long, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KnoxTheme.colors
    var query by remember { mutableStateOf("") }

    val localReady = localModels.filter { model ->
        (model.status == "ready" || model.status == "missing") &&
            matchesQuery(model.displayName, query)
    }
    val thirdParty = if (thirdPartyEnabled) models else emptyList()

    Column(modifier.fillMaxWidth()) {
        KnoxInputField(
            value = query,
            onValueChange = { query = it },
            placeholder = "Search models",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(6.dp))

        if (localReady.isEmpty() && thirdParty.isEmpty()) {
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
            Spacer(Modifier.weight(1f))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
            ) {
                var firstGroup = true
                if (localReady.isNotEmpty()) {
                    firstGroup = false
                    item(key = "header_local") {
                        KText(
                            "On device (llama.cpp)",
                            color = colors.textSecondary,
                            style = KnoxTheme.typography.small,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                    items(localReady, key = { "local_${it.id}" }) { model ->
                        LocalModelRow(
                            model = model,
                            selected = activeProviderId == AppSettings.LOCAL_PROVIDER_ID &&
                                model.id == activeModelId,
                            onSelect = { onSelectLocal(model) },
                        )
                    }
                }
                if (thirdPartyEnabled) {
                    providers.forEach { provider ->
                        val providerModels = models.filter {
                            it.providerId == provider.id &&
                                it.modelId.contains(query.trim(), ignoreCase = true)
                        }
                        if (providerModels.isNotEmpty()) {
                            if (!firstGroup) {
                                item(key = "divider_${provider.id}") {
                                    KnoxDivider(
                                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp),
                                    )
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
                                    selected = provider.id == activeProviderId &&
                                        model.modelId == activeModelId,
                                    onSelect = { onSelect(provider.id, model.modelId) },
                                    onRemoveCustom = { onRemoveCustom(model.id) },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (thirdPartyEnabled) {
            KnoxDivider(modifier = Modifier.padding(top = 4.dp))
            UseModelIdBlock(
                providers = providers,
                defaultProviderId = if (activeProviderId > 0L) {
                    activeProviderId
                } else {
                    providers.firstOrNull()?.id ?: -1L
                },
                onUse = onUseModelId,
            )
        }
    }
}

private fun matchesQuery(name: String, query: String): Boolean {
    val needle = query.trim()
    return needle.isEmpty() || name.contains(needle, ignoreCase = true)
}

@Composable
private fun LocalModelRow(
    model: LocalModelEntity,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val missing = model.status == "missing"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !missing) { onSelect() }
            .padding(start = 10.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            KText(
                model.displayName,
                color = if (missing) colors.textSecondary else colors.textPrimary,
                style = KnoxTheme.typography.body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PickerChip(model.quantization.ifBlank { "GGUF" })
                Spacer(Modifier.width(6.dp))
                KText(
                    formatBytes(model.sizeBytes),
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small,
                )
                if (!model.isInstruct) {
                    Spacer(Modifier.width(6.dp))
                    PickerChip("Base")
                }
            }
        }
        if (missing) {
            Spacer(Modifier.width(6.dp))
            KText(
                "File missing",
                color = colors.textSecondary.copy(alpha = 0.6f),
                style = KnoxTheme.typography.small,
            )
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            KnoxIcon(Icons.Outlined.Check, null, Modifier.size(20.dp), colors.accent)
        }
    }
}

@Composable
private fun PickerChip(text: String) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.accent.copy(alpha = 0.16f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        KText(text, color = colors.accent, style = KnoxTheme.typography.small)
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
    val selectedShape = RoundedCornerShape(50)
    var modelId by remember { mutableStateOf("") }
    var selectedProviderId by remember { mutableStateOf(defaultProviderId) }

    LaunchedEffect(providers, defaultProviderId) {
        if (providers.none { it.id == selectedProviderId }) {
            selectedProviderId = providers.firstOrNull()?.id ?: -1L
        }
    }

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
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                providers.forEach { provider ->
                    val selected = provider.id == selectedProviderId
                    Row(
                        Modifier
                            .clip(selectedShape)
                            .background(if (selected) colors.modelSelected else colors.surface)
                            .border(1.dp, if (selected) colors.modelSelected else colors.border, selectedShape)
                            .clickable { selectedProviderId = provider.id }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KText(
                            provider.name,
                            color = if (selected) colors.textPrimary else colors.textSecondary,
                            style = KnoxTheme.typography.secondary.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(110.dp),
                        )
                        if (selected) {
                            Spacer(Modifier.width(6.dp))
                            KnoxIcon(Icons.Outlined.Check, null, Modifier.size(16.dp), colors.textPrimary)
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
