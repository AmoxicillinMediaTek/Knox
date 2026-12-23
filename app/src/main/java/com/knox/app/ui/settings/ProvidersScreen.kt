package com.knox.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.knox.app.AppContainer
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxSwitch
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.vm.ProvidersViewModel

@Composable
fun ProvidersScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenThirdParty: () -> Unit,
    onOpenLocal: () -> Unit,
    onOpenSkills: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val viewModel: ProvidersViewModel = viewModel(factory = container.providersViewModelFactory)
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val localModels by viewModel.localModels.collectAsStateWithLifecycle()
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val supported = viewModel.localSupported

    val localReady = localModels.count { it.status == "ready" }
    val skillCount by viewModel.skillCount.collectAsStateWithLifecycle()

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
            SettingsTopBar("Providers", onBack)
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.settingsCard),
                ) {
                    ProviderSourceRow(
                        title = "Third-party providers",
                        subtitle = if (providers.isEmpty()) {
                            "No providers"
                        } else {
                            "${providers.size} " + if (providers.size == 1) "provider" else "providers"
                        },
                        icon = {
                            KnoxIcon(
                                Icons.Outlined.CloudQueue,
                                null,
                                Modifier.size(22.dp),
                                colors.textPrimary,
                            )
                        },
                        checked = settings.thirdPartyEnabled,
                        onCheckedChange = viewModel::setThirdPartyEnabled,
                        enabled = true,
                        onOpen = onOpenThirdParty,
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .padding(start = 18.dp, end = 18.dp)
                            .background(colors.border),
                    )
                    ProviderSourceRow(
                        title = "Local models",
                        subtitle = when {
                            !supported -> "Not supported on this device"
                            localReady == 0 -> "No models"
                            localReady == 1 -> "1 model · llama.cpp"
                            else -> "$localReady models · llama.cpp"
                        },
                        icon = {
                            KnoxIcon(
                                Icons.Outlined.Memory,
                                null,
                                Modifier.size(22.dp),
                                if (supported) colors.textPrimary else colors.textSecondary,
                            )
                        },
                        checked = settings.localModelsEnabled && supported,
                        onCheckedChange = viewModel::setLocalModelsEnabled,
                        enabled = supported,
                        onOpen = onOpenLocal,
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .padding(start = 18.dp, end = 18.dp)
                            .background(colors.border),
                    )
                    ProviderLinkRow(
                        title = "Skills",
                        subtitle = if (skillCount == 0) "No skills" else "$skillCount skills",
                        icon = {
                            KnoxIcon(
                                Icons.Outlined.AutoStories,
                                null,
                                Modifier.size(22.dp),
                                colors.textPrimary,
                            )
                        },
                        onOpen = onOpenSkills,
                    )
                }
            }
        }
    }
}

/** A row that only opens another page: it has no switch and no gear. */
@Composable
private fun ProviderLinkRow(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    onOpen: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(68.dp)
            .clickable { onOpen() }
            .padding(start = 18.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(28.dp),
            contentAlignment = Alignment.Center,
        ) {
            icon()
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            KText(
                title,
                color = colors.textPrimary,
                style = KnoxTheme.typography.body.copy(fontSize = 18.sp, fontWeight = FontWeight.Normal),
            )
            Spacer(Modifier.height(2.dp))
            KText(
                subtitle,
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
            )
        }
        KnoxIcon(
            Icons.Outlined.ChevronRight,
            "Open $title",
            Modifier.size(22.dp),
            colors.textSecondary,
        )
    }
}

@Composable
private fun ProviderSourceRow(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean,
    onOpen: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(68.dp)
            .clickable { onOpen() }
            .padding(start = 18.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(28.dp),
            contentAlignment = Alignment.Center,
        ) {
            icon()
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            KText(
                title,
                color = if (enabled) colors.textPrimary else colors.textSecondary,
                style = KnoxTheme.typography.body.copy(fontSize = 18.sp, fontWeight = FontWeight.Normal),
            )
            Spacer(Modifier.height(2.dp))
            KText(
                subtitle,
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
            )
        }
        KnoxSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable { onOpen() },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.border),
                contentAlignment = Alignment.Center,
            ) {
                KnoxIcon(
                    Icons.Outlined.Settings,
                    "Open $title",
                    Modifier.size(22.dp),
                    if (enabled) colors.textPrimary else colors.textSecondary,
                )
            }
        }
    }
}
