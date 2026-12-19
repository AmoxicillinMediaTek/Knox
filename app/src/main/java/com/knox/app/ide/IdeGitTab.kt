package com.knox.app.ide

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knox.app.ide.git.GitChange
import com.knox.app.ide.git.GitCommitFile
import com.knox.app.ide.git.GitCommitUi
import com.knox.app.ui.chat.TurnNoticeAction
import com.knox.app.ui.chat.TurnNoticeSeverity
import com.knox.app.ui.chat.TurnNotice
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import java.util.Date
import java.util.Locale
import com.knox.app.util.startEllipsis

@Composable
internal fun GitTab(
    state: IdeScreenState,
    onBranch: () -> Unit,
    onStash: () -> Unit,
    onSettings: () -> Unit,
    onRefresh: () -> Unit,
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
    onCancel: () -> Unit,
    onStashCreate: () -> Unit,
    onAbortMerge: () -> Unit,
    onStashApply: (Int) -> Unit,
    onStashPop: (Int) -> Unit,
    onStashDrop: (Int) -> Unit,
    onDismissError: () -> Unit,
    light: Boolean,
) {
    val colors = KnoxTheme.colors
    val status = state.gitStatus
    var commitMessage by rememberSaveable { mutableStateOf("") }
    var historyExpanded by rememberSaveable { mutableStateOf(true) }
    var stagedExpanded by rememberSaveable { mutableStateOf(true) }
    var changesExpanded by rememberSaveable { mutableStateOf(true) }
    var conflictsExpanded by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(state.commitCompletedAt) {
        if (state.commitCompletedAt > 0L) commitMessage = ""
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        if (!status.isRepository) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                KText(
                    "This folder is not a Git repository.",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.body,
                )
                Spacer(Modifier.height(16.dp))
                Row {
                    GitPillButton("Initialize repository", onInitRepo)
                    Spacer(Modifier.width(8.dp))
                    GitPillButton("Clone repository...", onClone, filled = false)
                }
            }
            return@Column
        }

        if (state.gitError != null) {
            TurnNotice(
                severity = TurnNoticeSeverity.ERROR,
                title = state.gitError.message,
                message = "",
                details = state.gitError.details.takeIf { it.isNotBlank() },
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                actions = { TurnNoticeAction("Dismiss") { onDismissError() } },
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colors.settingsCard)
                .border(1.dp, colors.border, RoundedCornerShape(16.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(colors.accentChipBg)
                    .clickable { onBranch() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KText("⎇", color = colors.accent, style = TextStyle(fontSize = scaledSp(13f)))
                Spacer(Modifier.width(5.dp))
                KText(
                    status.branch ?: "detached",
                    color = colors.accent,
                    style = TextStyle(fontSize = scaledSp(12f), fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
                Spacer(Modifier.width(4.dp))
                KnoxIcon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(14.dp), colors.accent)
            }
            Spacer(Modifier.weight(1f))
            val ahead = status.ahead
            val behind = status.behind
            GitIconButton(
                Icons.Outlined.CloudDownload,
                "Pull",
                onClick = onPull,
                onLongClick = onFetch,
                badge = if (behind > 0) behind else ahead,
            )
            GitIconButton(Icons.Outlined.CloudUpload, "Push", onPush, badge = if (ahead > 0) ahead else 0)
            GitIconButton(Icons.Outlined.Archive, "Stash", onStash)
            GitIconButton(Icons.Outlined.Settings, "Git settings", onSettings)
            GitIconButton(Icons.Outlined.Refresh, "Refresh", onRefresh)
        }
        if (state.gitProgress != null) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    KText(
                        state.gitProgress.task,
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small,
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(50))
                            .background(colors.border),
                    ) {
                        val fraction = state.gitProgress.fraction
                        if (fraction != null) {
                            Box(
                                Modifier
                                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                                    .height(3.dp)
                                    .background(colors.accent),
                            )
                        } else {
                            Box(
                                Modifier
                                    .fillMaxWidth(0.35f)
                                    .height(3.dp)
                                    .background(colors.accent),
                            )
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                KText(
                    "Cancel",
                    color = colors.accent,
                    style = KnoxTheme.typography.small.copy(fontWeight = FontWeight.Bold),
                    modifier = Modifier.clickable { onCancel() }.padding(6.dp),
                )
            }
        }
        if (state.gitSlow) {
            Spacer(Modifier.height(6.dp))
            KText(
                "Status is slow for this project",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small,
            )
        }

        Spacer(Modifier.height(10.dp))
        if (status.merging || status.conflicts.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (light) Color(0xFFFFEEEE) else Color(0xFF2A1717))
                    .border(1.dp, colors.danger.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KText(
                    "${status.conflicts.size} conflicting file(s)",
                    color = colors.danger,
                    style = KnoxTheme.typography.small,
                    modifier = Modifier.weight(1f),
                )
                KText(
                    "Abort merge",
                    color = colors.danger,
                    style = KnoxTheme.typography.small.copy(fontWeight = FontWeight.Bold),
                    modifier = Modifier.clickable { onAbortMerge() }.padding(4.dp),
                )
            }
        }

        val hasChanges = status.staged.isNotEmpty() || status.unstaged.isNotEmpty() || status.conflicts.isNotEmpty()
        if (!hasChanges) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                KnoxIcon(Icons.Outlined.CheckCircle, null, Modifier.size(20.dp), Color(0xFF34D399))
                Spacer(Modifier.width(8.dp))
                KText(
                    "Working tree is clean",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.body,
                )
            }
        } else {
            GitGroup(
                title = "Staged changes",
                count = status.staged.size,
                expanded = stagedExpanded,
                onToggle = { stagedExpanded = !stagedExpanded },
                actionLabel = if (status.staged.isNotEmpty()) "Unstage all" else null,
                onAction = { status.staged.forEach { onUnstage(it) } },
            ) {
                status.staged.forEach { change ->
                    GitChangeRow(
                        change = change,
                        staged = true,
                        onOpen = { onOpenDiff(change, true) },
                        onStage = { onUnstage(change) },
                        onDiscard = null,
                    )
                }
            }
            GitGroup(
                title = "Changes",
                count = status.unstaged.size,
                expanded = changesExpanded,
                onToggle = { changesExpanded = !changesExpanded },
                actionLabel = if (status.unstaged.isNotEmpty()) "Stage all" else null,
                onAction = { status.unstaged.forEach { onStage(it) } },
            ) {
                status.unstaged.forEach { change ->
                    GitChangeRow(
                        change = change,
                        staged = false,
                        onOpen = { onOpenDiff(change, false) },
                        onStage = { onStage(change) },
                        onDiscard = { onDiscard(change) },
                    )
                }
            }
            if (status.conflicts.isNotEmpty()) {
                GitGroup(
                    title = "Conflicts",
                    count = status.conflicts.size,
                    expanded = conflictsExpanded,
                    onToggle = { conflictsExpanded = !conflictsExpanded },
                    actionLabel = null,
                    onAction = {},
                ) {
                    status.conflicts.forEach { change ->
                        GitChangeRow(
                            change = change,
                            staged = false,
                            onOpen = { onOpenDiff(change, false) },
                            onStage = { onStage(change) },
                            onDiscard = null,
                        )
                    }
                }
            }
            if (status.truncated) {
                KText(
                    "more not shown",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }

            Spacer(Modifier.height(10.dp))
            if (status.staged.isEmpty()) {
                KText(
                    "Stage changes to commit",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            BasicTextField(
                value = commitMessage,
                onValueChange = { commitMessage = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.border, RoundedCornerShape(12.dp))
                    .padding(10.dp),
                textStyle = TextStyle(
                    fontFamily = FontFamily.SansSerif,
                    fontSize = scaledSp(14f),
                    color = colors.textPrimary,
                ),
                cursorBrush = SolidColor(colors.accent),
                decorationBox = { inner ->
                    Box {
                        if (commitMessage.isEmpty()) {
                            KText(
                                "Commit message...",
                                color = colors.textSecondary,
                                style = KnoxTheme.typography.small,
                            )
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.height(8.dp))
            val commitEnabled = status.staged.isNotEmpty() && commitMessage.isNotBlank() &&
                status.conflicts.isEmpty() && !status.merging
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (commitEnabled) colors.accent else Color(0xFF2A2A2D))
                    .clickable(enabled = commitEnabled) { onCommit(commitMessage) }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                KnoxIcon(
                    Icons.Outlined.Check,
                    null,
                    Modifier.size(20.dp),
                    if (commitEnabled) colors.onAccent else colors.textSecondary,
                )
                Spacer(Modifier.width(8.dp))
                KText(
                    "Commit",
                    color = if (commitEnabled) colors.onAccent else colors.textSecondary,
                    style = TextStyle(fontSize = scaledSp(15f), fontWeight = FontWeight.Bold),
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { historyExpanded = !historyExpanded }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KText(
                "COMMIT HISTORY",
                color = colors.textSecondary,
                style = TextStyle(
                    fontFamily = FontFamily.SansSerif,
                    fontSize = scaledSp(12f),
                    fontWeight = FontWeight.Bold,
                ),
            )
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(colors.accentChipBg)
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            ) {
                KText(
                    state.gitHistory.size.toString(),
                    color = colors.accent,
                    style = TextStyle(fontSize = scaledSp(10f), fontWeight = FontWeight.Bold),
                )
            }
            Spacer(Modifier.weight(1f))
            KnoxIcon(
                if (historyExpanded) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowRight,
                null,
                Modifier.size(18.dp),
                colors.textSecondary,
            )
        }
        if (historyExpanded) {
            state.gitHistory.forEach { commit ->
                CommitRow(
                    commit = commit,
                    expanded = commit.hash in state.gitCommitExpanded,
                    files = state.gitCommitFiles[commit.hash].orEmpty(),
                    onExpand = { onExpandCommit(commit.hash) },
                    onMenu = { onCommitMenu(commit) },
                    onOpenFile = { path -> onOpenCommitFile(commit.hash, path) },
                )
            }
            if (state.gitHistoryHasMore) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .clickable { onLoadMoreHistory() },
                    contentAlignment = Alignment.Center,
                ) {
                    KText(
                        "Load more",
                        color = colors.accent,
                        style = KnoxTheme.typography.small,
                    )
                }
            }
        }
    }
}

@Composable
private fun GitGroup(
    title: String,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    actionLabel: String?,
    onAction: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KnoxIcon(
            if (expanded) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowRight,
            null,
            Modifier.size(18.dp),
            colors.textSecondary,
        )
        Spacer(Modifier.width(4.dp))
        KText(
            "$title ($count)",
            color = colors.textPrimary,
            style = TextStyle(fontSize = scaledSp(13f), fontWeight = FontWeight.Bold),
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && count > 0) {
            KText(
                actionLabel,
                color = colors.accent,
                style = KnoxTheme.typography.small.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.clickable { onAction() }.padding(4.dp),
            )
        }
    }
    if (expanded) content()
}

@Composable
private fun GitChangeRow(
    change: GitChange,
    staged: Boolean,
    onOpen: () -> Unit,
    onStage: () -> Unit,
    onDiscard: (() -> Unit)?,
) {
    val colors = KnoxTheme.colors
    val statusColor = when (change.status) {
        'M' -> Color(0xFFF59E0B)
        'A', 'U' -> Color(0xFF34D399)
        'D', '!' -> Color(0xFFFF5C5C)
        'R' -> Color(0xFF7C8CFF)
        else -> colors.textSecondary
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(10.dp))
            .pointerInput(change.path, staged) {
                detectTapGestures(
                    onTap = { onOpen() },
                    onLongPress = { if (!staged) onDiscard?.invoke() },
                )
            }
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileIcon(
            name = change.path.substringAfterLast('/'),
            isDirectory = false,
            expanded = false,
            size = 20.dp,
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            KText(
                change.path.substringAfterLast('/'),
                color = colors.textPrimary,
                style = TextStyle(fontSize = scaledSp(15f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val folder = change.path.substringBeforeLast('/', "")
            if (folder.isNotEmpty()) {
                KText(
                    startEllipsis(folder, 42),
                    color = colors.textSecondary,
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = scaledSp(12f),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(statusColor.copy(alpha = 0.18f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            KText(
                change.status.toString(),
                color = statusColor,
                style = TextStyle(fontSize = scaledSp(11f), fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.width(4.dp))
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable { onStage() },
            contentAlignment = Alignment.Center,
        ) {
            KText(
                if (staged) "−" else "+",
                color = colors.textPrimary,
                style = TextStyle(fontSize = scaledSp(20f), fontWeight = FontWeight.Bold),
            )
        }
    }
}

@Composable
private fun CommitRow(
    commit: GitCommitUi,
    expanded: Boolean,
    files: List<GitCommitFile>,
    onExpand: () -> Unit,
    onMenu: () -> Unit,
    onOpenFile: (String) -> Unit,
) {
    val colors = KnoxTheme.colors
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(colors.accentChipBg)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                KText(
                    commit.shortHash,
                    color = colors.accent,
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = scaledSp(11f)),
                )
            }
            Spacer(Modifier.width(8.dp))
            KText(
                commit.author,
                color = colors.textSecondary,
                style = KnoxTheme.typography.small,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(6.dp))
            KText(
                relativeTime(commit.timeMillis),
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(11f)),
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable { onMenu() },
                contentAlignment = Alignment.Center,
            ) {
                KText("⋮", color = colors.textSecondary, style = TextStyle(fontSize = scaledSp(16f)))
            }
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable { onExpand() },
                contentAlignment = Alignment.Center,
            ) {
                KnoxIcon(
                    if (expanded) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowRight,
                    "Show commit",
                    Modifier.size(18.dp),
                    colors.textSecondary,
                )
            }
        }
        KText(
            commit.subject,
            color = colors.textPrimary,
            style = TextStyle(fontSize = scaledSp(13f)),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp, top = 2.dp),
        )
        if (expanded) {
            Spacer(Modifier.height(6.dp))
            KText(
                commit.message,
                color = colors.textSecondary,
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = scaledSp(11f),
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.detailBackground)
                    .padding(8.dp),
            )
            Spacer(Modifier.height(4.dp))
            files.forEach { file ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                        .clickable { onOpenFile(file.path) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FileIcon(
                        name = file.path.substringAfterLast('/'),
                        isDirectory = false,
                        expanded = false,
                        size = 16.dp,
                    )
                    Spacer(Modifier.width(6.dp))
                    KText(
                        file.path,
                        color = colors.textSecondary,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = scaledSp(11f),
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    KText(
                        file.status.toString(),
                        color = colors.textSecondary,
                        style = TextStyle(fontSize = scaledSp(11f), fontWeight = FontWeight.Bold),
                    )
                }
            }
        }
    }
}

@Composable
private fun GitIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    badge: Int = 0,
) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .pointerInput(onClick, onLongClick) {
                detectTapGestures(
                    onTap = { onClick() },
                    onLongPress = { onLongClick?.invoke() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        KnoxIcon(icon, description, Modifier.size(18.dp), colors.textPrimary)
        if (badge > 0) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .clip(CircleShape)
                    .background(colors.accent)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                KText(
                    badge.coerceAtMost(99).toString(),
                    color = Color.White,
                    style = TextStyle(fontSize = scaledSp(8f), fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

@Composable
private fun GitPillButton(text: String, onClick: () -> Unit, filled: Boolean = true) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (filled) colors.accent else Color.Transparent)
            .border(1.dp, if (filled) colors.accent else colors.border, RoundedCornerShape(50))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        KText(
            text,
            color = if (filled) colors.onAccent else colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontWeight = FontWeight.Bold),
        )
    }
}

private fun relativeTime(timeMillis: Long): String {
    if (timeMillis <= 0L) return ""
    val diff = System.currentTimeMillis() - timeMillis
    val minute = 60_000L
    val hour = 60 * minute
    val day = 24 * hour
    return when {
        diff < minute -> "just now"
        diff < hour -> "${diff / minute} minutes ago"
        diff < day -> "${diff / hour} hours ago"
        diff < 30 * day -> "${diff / day} days ago"
        diff < 365 * day -> "${diff / (30 * day)} months ago"
        else -> "${diff / (365 * day)} years ago"
    }
}

