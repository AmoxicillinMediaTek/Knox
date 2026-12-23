package com.knox.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.knox.app.AppContainer
import com.knox.app.skills.InstalledSkill
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxBottomSheet
import com.knox.app.ui.components.KnoxDialog
import com.knox.app.ui.components.KnoxDropdown
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxOverlayHost
import com.knox.app.ui.components.KnoxSwitch
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import com.knox.app.vm.SkillUpdateState
import com.knox.app.vm.SkillsViewModel

/** The color of the preview box. */
private val PREVIEW_FILL = Color(0xFF1C1C1C)

/**
 * The installed skills: every skill with its switch, its files and the
 * actions of the menu.
 */
@Composable
fun InstalledSkillsScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val viewModel: SkillsViewModel = viewModel(factory = container.skillsViewModelFactory)
    val installed by viewModel.installed.collectAsStateWithLifecycle()
    val updateStates by viewModel.updateStates.collectAsStateWithLifecycle()

    var viewing by remember { mutableStateOf<InstalledSkill?>(null) }
    var removing by remember { mutableStateOf<InstalledSkill?>(null) }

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
            SettingsTopBar("Installed skills", onBack)
            if (installed.isEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    KText(
                        "No skills yet",
                        color = colors.textPrimary,
                        style = KnoxTheme.typography.title.copy(fontSize = 18.sp),
                    )
                    Spacer(Modifier.height(6.dp))
                    KText(
                        "Add a repository above to get started.",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small.copy(fontSize = scaledSp(14f)),
                    )
                }
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    installed.forEach { skill ->
                        InstalledSkillRow(
                            skill = skill,
                            update = updateStates[skill.name] ?: SkillUpdateState.Idle,
                            onToggle = { enabled -> viewModel.setEnabled(skill.name, enabled) },
                            onView = { viewing = skill },
                            onUpdate = { viewModel.update(skill.name) },
                            onRemove = { removing = skill },
                        )
                    }
                }
            }
        }
    }

    KnoxOverlayHost(viewing) { skill ->
        InstalledSkillSheet(
            name = skill.name,
            text = viewModel.installedText(skill.name).orEmpty(),
            files = viewModel.files(skill.name),
            onDismiss = { viewing = null },
        )
    }

    KnoxOverlayHost(removing) { skill ->
        KnoxDialog(onDismiss = { removing = null }) {
            KText(
                "Remove ${skill.name}?",
                color = colors.textPrimary,
                style = KnoxTheme.typography.title.copy(fontSize = 18.sp),
            )
            Spacer(Modifier.height(10.dp))
            KText(
                "Copies already loaded into chat workspaces are kept.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.body,
            )
            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                com.knox.app.ui.components.KnoxButton(
                    "Cancel",
                    onClick = { removing = null },
                    filled = false,
                )
                Spacer(Modifier.width(8.dp))
                com.knox.app.ui.components.KnoxButton(
                    "Remove",
                    onClick = {
                        viewModel.remove(skill.name)
                        removing = null
                    },
                    danger = true,
                )
            }
        }
    }
}

/** One installed skill. */
@Composable
private fun InstalledSkillRow(
    skill: InstalledSkill,
    update: SkillUpdateState,
    onToggle: (Boolean) -> Unit,
    onView: () -> Unit,
    onUpdate: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = KnoxTheme.colors
    var menuOpen by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(colors.settingsCard)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KnoxIcon(
                Icons.Outlined.MenuBook,
                null,
                Modifier.size(22.dp),
                colors.textSecondary,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                KText(
                    skill.name,
                    color = colors.textPrimary,
                    style = KnoxTheme.typography.row.copy(
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
                if (skill.description.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    KText(
                        skill.description,
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small.copy(fontSize = scaledSp(14f)),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(4.dp))
                KText(
                    skill.sourceRepo,
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(10.dp))
            KnoxSwitch(checked = skill.enabled, onCheckedChange = onToggle)
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable { menuOpen = true },
                contentAlignment = Alignment.Center,
            ) {
                KnoxIcon(
                    Icons.Outlined.MoreVert,
                    "The actions of ${skill.name}",
                    Modifier.size(20.dp),
                    colors.textSecondary,
                )
            }
            KnoxDropdown(
                expanded = menuOpen,
                onDismiss = { menuOpen = false },
                anchor = { Box(Modifier.size(1.dp)) },
            ) {
                SkillMenuRow(Icons.Outlined.Visibility, "View") {
                    menuOpen = false
                    onView()
                }
                SkillMenuRow(Icons.Outlined.Refresh, "Update") {
                    menuOpen = false
                    onUpdate()
                }
                SkillMenuRow(Icons.Outlined.Delete, "Remove") {
                    menuOpen = false
                    onRemove()
                }
            }
        }
        when (update) {
            is SkillUpdateState.Idle -> Unit
            SkillUpdateState.Updating -> KText(
                "Updating...",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                modifier = Modifier.padding(top = 8.dp, start = 34.dp),
            )

            SkillUpdateState.Updated -> KText(
                "Updated",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                modifier = Modifier.padding(top = 8.dp, start = 34.dp),
            )

            SkillUpdateState.UpToDate -> KText(
                "Up to date",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                modifier = Modifier.padding(top = 8.dp, start = 34.dp),
            )

            is SkillUpdateState.Failed -> KText(
                update.message,
                color = colors.danger,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                modifier = Modifier.padding(top = 8.dp, start = 34.dp),
            )
        }
    }
}

/** One row of the menu of a skill. */
@Composable
private fun SkillMenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KnoxIcon(icon, null, Modifier.size(18.dp), colors.textSecondary)
        Spacer(Modifier.width(10.dp))
        KText(
            label,
            color = colors.textPrimary,
            style = KnoxTheme.typography.body,
        )
    }
}

/** The sheet that shows the files and the text of an installed skill. */
@Composable
private fun InstalledSkillSheet(
    name: String,
    text: String,
    files: List<com.knox.app.skills.SkillFile>,
    onDismiss: () -> Unit,
) {
    val colors = KnoxTheme.colors
    KnoxBottomSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .padding(horizontal = 20.dp),
        ) {
            KText(
                name,
                color = colors.textPrimary,
                style = KnoxTheme.typography.title.copy(fontSize = 18.sp),
                maxLines = 1,
            )
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(PREVIEW_FILL)
                    .padding(12.dp),
            ) {
                BasicText(
                    text = text,
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = scaledSp(12f),
                        color = colors.textPrimary,
                    ),
                )
            }
            Spacer(Modifier.height(14.dp))
            KText(
                "Files",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
            )
            Spacer(Modifier.height(6.dp))
            files.take(100).forEach { file ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KText(
                        file.path,
                        color = colors.textPrimary,
                        style = KnoxTheme.typography.small.copy(
                            fontSize = scaledSp(12f),
                            fontFamily = FontFamily.Monospace,
                        ),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    KText(
                        "${file.sizeBytes} B",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
