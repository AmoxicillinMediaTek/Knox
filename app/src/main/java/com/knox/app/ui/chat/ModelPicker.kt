package com.knox.app.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.db.ProviderEntity
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxBottomSheet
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
    onDismiss: () -> Unit,
) {
    val colors = KnoxTheme.colors
    KnoxBottomSheet(onDismiss = onDismiss) {
        var query by remember { mutableStateOf("") }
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

        if (models.isEmpty()) {
            Box(
                Modifier.fillMaxWidth().padding(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                KText(
                    "No models. Add a provider in Settings",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.body,
                )
            }
            return@KnoxBottomSheet
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp).padding(top = 8.dp),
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
                        val selected = provider.id == activeProviderId && model.modelId == activeModelId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onSelect(provider.id, model.modelId)
                                    onDismiss()
                                }
                                .padding(horizontal = 10.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            KText(
                                model.modelId,
                                style = KnoxTheme.typography.body,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Spacer(Modifier.width(12.dp))
                                KnoxIcon(Icons.Outlined.Check, null, Modifier.size(20.dp), colors.accent)
                            }
                        }
                    }
                }
            }
        }
    }
}