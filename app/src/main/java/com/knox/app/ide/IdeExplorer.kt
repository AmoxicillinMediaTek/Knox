package com.knox.app.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderSpecial
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knox.app.ide.git.GitChange
import com.knox.app.ide.git.GitCommitUi
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp

@Composable
internal fun IdeDrawer(
    state: IdeScreenState,
    viewModel: IdeViewModel,
    light: Boolean,
    onOpenSwitcher: () -> Unit,
    onNewFile: () -> Unit,
    onNewFolder: () -> Unit,
    onRefresh: () -> Unit,
    onSelectFile: (String) -> Unit,
    onRowMenu: (IdeTreeRow) -> Unit,
    onBranch: () -> Unit,
    onStash: () -> Unit,
    onGitSettings: () -> Unit,
    onGitRefresh: () -> Unit,
    onCommit: (String) -> Unit,
    onStage: (GitChange) -> Unit,
    onUnstage: (GitChange) -> Unit,
    onDiscard: (GitChange) -> Unit,
    onOpenDiff: (GitChange, Boolean) -> Unit,
    onLoadMoreHistory: () -> Unit,
    onExpandCommit: (String) -> Unit,
    onOpenCommitFile: (String, String) -> Unit,
    onCommitMenu: (GitCommitUi) -> Unit,
    onInitRepo: () -> Unit,
    onClone: () -> Unit,
    onPull: () -> Unit,
    onFetch: () -> Unit,
    onPush: () -> Unit,
    onCancelGit: () -> Unit,
    onStashCreate: () -> Unit,
    onAbortMerge: () -> Unit,
    onStashApply: (Int) -> Unit,
    onStashPop: (Int) -> Unit,
    onStashDrop: (Int) -> Unit,
    onDismissGitError: () -> Unit,
) {
    val colors = KnoxTheme.colors
    var segment by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(segment) {
        if (segment == 1) onGitRefresh()
    }
    val indigo = Color(0xFF7C8CFF)
    val segmentBg = Color(0xFF232A5C)
    val changeCount = state.gitStatus.staged.size + state.gitStatus.unstaged.size +
        state.gitStatus.conflicts.size

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(colors.settingsCard)
                .border(1.dp, colors.border, RoundedCornerShape(18.dp))
                .clickable { onOpenSwitcher() }
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KnoxIcon(Icons.Outlined.FolderSpecial, null, Modifier.size(24.dp), indigo)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                KText(
                    (state.project as? IdeProjectState.Ready)?.title ?: "No project",
                    color = colors.textPrimary,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = scaledSp(16f),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                KText(
                    (state.project as? IdeProjectState.Ready)?.subtitle ?: "",
                    color = colors.textSecondary,
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = scaledSp(12f),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable { onOpenSwitcher() },
                contentAlignment = Alignment.Center,
            ) {
                KnoxIcon(Icons.Outlined.KeyboardArrowDown, "Switch project", Modifier.size(18.dp), colors.textSecondary)
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (light) Color(0xFFE9E9EE) else Color(0xFF262626))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            SegmentButton(
                "Explorer",
                segment == 0,
                indigo,
                segmentBg,
                Modifier.weight(1f),
            ) { segment = 0 }
            SegmentButton(
                "Git",
                segment == 1,
                indigo,
                segmentBg,
                Modifier.weight(1f),
                badge = changeCount,
            ) { segment = 1 }
        }

        Spacer(Modifier.height(12.dp))
        if (segment == 0) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                KText(
                    "FILES",
                    color = indigo,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = scaledSp(12f),
                    ),
                )
                Spacer(Modifier.weight(1f))
                DrawerIcon(Icons.Outlined.Add, "New file", onNewFile)
                DrawerIcon(Icons.Outlined.CreateNewFolder, "New folder", onNewFolder)
                DrawerIcon(Icons.Outlined.FolderOpen, "Open project", onOpenSwitcher)
                DrawerIcon(Icons.Outlined.Refresh, "Refresh", onRefresh)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.border).padding(top = 8.dp))
            if (state.rows.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    KText(
                        "No files yet",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small,
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(
                        items = state.rows,
                        key = { it.relativePath },
                        contentType = { if (it.isDirectory) "dir" else if (it.isMore) "more" else "file" },
                    ) { row ->
                        if (row.isMore) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .padding(start = (12 + row.depth * 16).dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                KText(
                                    row.name,
                                    color = colors.textSecondary,
                                    style = KnoxTheme.typography.small,
                                )
                            }
                        } else {
                            TreeRow(
                                row = row,
                                active = state.selectedPath == row.relativePath ||
                                    state.activeTab?.path == row.relativePath,
                                colors = colors,
                                onTap = {
                                    if (row.isDirectory) viewModel.toggleFolder(row.relativePath)
                                    else onSelectFile(row.relativePath)
                                },
                                onMenu = { onRowMenu(row) },
                            )
                        }
                    }
                }
            }
        } else {
            GitTab(
                state = state,
                onBranch = onBranch,
                onStash = onStash,
                onSettings = onGitSettings,
                onRefresh = onGitRefresh,
                onCommit = onCommit,
                onStage = onStage,
                onUnstage = onUnstage,
                onDiscard = onDiscard,
                onOpenDiff = onOpenDiff,
                onLoadMoreHistory = onLoadMoreHistory,
                onExpandCommit = onExpandCommit,
                onOpenCommitFile = onOpenCommitFile,
                onCommitMenu = onCommitMenu,
                onInitRepo = onInitRepo,
                onClone = onClone,
                onPull = onPull,
                onFetch = onFetch,
                onPush = onPush,
                onCancel = onCancelGit,
                onStashCreate = onStashCreate,
                onAbortMerge = onAbortMerge,
                onStashApply = onStashApply,
                onStashPop = onStashPop,
                onStashDrop = onStashDrop,
                onDismissError = onDismissGitError,
                light = light,
            )
        }
    }
}

@Composable
private fun SegmentButton(
    label: String,
    selected: Boolean,
    selectedText: Color,
    selectedFill: Color,
    modifier: Modifier = Modifier,
    badge: Int = 0,
    onClick: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        modifier
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) selectedFill else Color.Transparent)
            .clickable { onClick() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        KText(
            label,
            color = if (selected) selectedText else colors.textSecondary,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                fontSize = scaledSp(14f),
            ),
        )
        if (badge > 0) {
            Spacer(Modifier.width(5.dp))
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (selected) selectedText else colors.accent)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                KText(
                    badge.coerceAtMost(99).toString(),
                    color = if (selected) selectedFill else Color.White,
                    style = TextStyle(fontSize = scaledSp(10f), fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

@Composable
private fun DrawerIcon(icon: ImageVector, description: String, onClick: () -> Unit) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        KnoxIcon(icon, description, Modifier.size(20.dp), colors.textPrimary)
    }
}

@Composable
private fun TreeRow(
    row: IdeTreeRow,
    active: Boolean,
    colors: com.knox.app.ui.theme.KnoxColors,
    onTap: () -> Unit,
    onMenu: () -> Unit,
) {
    val nameColor = when {
        row.gitDecoration == GitTreeDecoration.CONFLICTED -> Color(0xFFFF5C5C)
        row.gitDecoration == GitTreeDecoration.DELETED -> Color(0xFFFF5C5C)
        row.gitDecoration == GitTreeDecoration.ADDED -> Color(0xFF34D399)
        row.gitDecoration == GitTreeDecoration.MODIFIED -> Color(0xFFF59E0B)
        row.gitDecoration == GitTreeDecoration.IGNORED -> colors.textPrimary.copy(alpha = 0.5f)
        else -> colors.textPrimary
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) Color(0xFF1E2447) else Color.Transparent)
            .pointerInput(row.relativePath) {
                detectTapGestures(
                    onTap = { onTap() },
                    onLongPress = { onMenu() },
                )
            }
            .padding(start = (8 + row.depth * 16).dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row.isDirectory) {
            KnoxIcon(
                if (row.expanded) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowRight,
                null,
                Modifier.size(24.dp),
                colors.textSecondary,
            )
        } else {
            Spacer(Modifier.size(24.dp))
        }
        Spacer(Modifier.width(2.dp))
        FileIcon(
            name = row.name,
            isDirectory = row.isDirectory,
            expanded = row.expanded,
            size = 20.dp,
        )
        Spacer(Modifier.width(8.dp))
        KText(
            row.name,
            color = nameColor,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontSize = scaledSp(16f),
                fontWeight = FontWeight.Normal,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (row.isDirectory && row.folderHasChanges) {
            Spacer(Modifier.width(5.dp))
            Box(Modifier.size(6.dp).clip(CircleShape).background(Color(0xFFF59E0B)))
        }
        if (row.gitDecoration == GitTreeDecoration.CONFLICTED) {
            Spacer(Modifier.width(4.dp))
            KText("!", color = Color(0xFFFF5C5C), style = TextStyle(fontSize = scaledSp(13f), fontWeight = FontWeight.Bold))
        }
        Spacer(Modifier.weight(1f))
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable { onMenu() },
            contentAlignment = Alignment.Center,
        ) {
            KnoxIcon(Icons.Outlined.MoreVert, "File actions", Modifier.size(18.dp), colors.textSecondary)
        }
    }
}