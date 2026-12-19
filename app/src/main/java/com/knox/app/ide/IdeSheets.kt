package com.knox.app.ide

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knox.app.data.db.RunConfigEntity
import com.knox.app.data.prefs.IdeAutoSave
import com.knox.app.data.prefs.IdeSettings
import com.knox.app.ide.git.GitBranchUi
import com.knox.app.ide.git.GitCloneState
import com.knox.app.ide.git.GitCommitUi
import com.knox.app.ide.git.GitEnvironment
import com.knox.app.ide.git.GitStashUi
import com.knox.app.ui.chat.TurnNotice
import com.knox.app.ui.chat.TurnNoticeAction
import com.knox.app.ui.chat.TurnNoticeSeverity
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxBottomSheet
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxDialog
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxInputField
import com.knox.app.ui.components.KnoxSheetBody
import com.knox.app.ui.components.KnoxSpinner
import com.knox.app.ui.components.KnoxSwitch
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import java.util.Locale

@Composable
internal fun SheetLabel(text: String) {
    KText(
        text,
        color = KnoxTheme.colors.textSecondary,
        style = TextStyle(fontSize = scaledSp(13f)),
        modifier = Modifier.padding(vertical = 6.dp),
    )
}

@Composable
internal fun SheetRow(
    title: String,
    subtitle: String? = null,
    trailing: String? = null,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            KText(
                title,
                color = if (danger) colors.danger else colors.textPrimary,
                style = TextStyle(fontSize = scaledSp(15f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                KText(
                    subtitle,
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
        if (trailing != null) {
            KText(trailing, color = colors.accent, style = TextStyle(fontSize = scaledSp(13f)))
        }
    }
}

@Composable
internal fun ProjectSwitcherSheet(
    state: IdeScreenState,
    onDismiss: () -> Unit,
    onOpenChatWorkspace: (Long) -> Unit,
    onOpenProject: (Long) -> Unit,
    onOpenChat: (Long) -> Unit,
    onProjectMenu: (StandaloneProjectRow) -> Unit,
    onNewProject: () -> Unit,
    onClone: () -> Unit,
) {
    val colors = KnoxTheme.colors
    KnoxBottomSheet(onDismiss = onDismiss) {
        KnoxSheetBody {
            KText("Projects", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(6.dp))
            val currentChat = state.chatWorkspaces.firstOrNull { it.isCurrent }
            if (currentChat != null) {
                SheetLabel("Current chat")
                WorkspaceRow(
                    name = currentChat.title,
                    path = "~/workspaces/${currentChat.dirName.ifBlank { "(lazy)" }}",
                    current = true,
                    onClick = { onOpenChatWorkspace(currentChat.chatId) },
                    trailing = null,
                )
            }
            val otherChats = state.chatWorkspaces.filterNot { it.isCurrent }
            if (otherChats.isNotEmpty()) {
                SheetLabel("Chat workspaces")
                otherChats.forEach { chat ->
                    WorkspaceRow(
                        name = chat.title,
                        path = "~/workspaces/${chat.dirName.ifBlank { "(lazy)" }}",
                        current = false,
                        onClick = { onOpenChatWorkspace(chat.chatId) },
                        trailing = "Open chat",
                        onTrailing = { onOpenChat(chat.chatId) },
                    )
                }
            }
            SheetLabel("Projects")
            if (state.projects.isEmpty()) {
                KText(
                    "No standalone projects yet.",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
            state.projects.forEach { project ->
                WorkspaceRow(
                    name = project.name,
                    path = "~/projects/${project.dirName}",
                    current = project.isCurrent,
                    onClick = { onOpenProject(project.id) },
                    trailing = "⋮",
                    onTrailing = { onProjectMenu(project) },
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KnoxButton("New project", onClick = onNewProject, modifier = Modifier.weight(1f))
                KnoxButton("Clone repository", onClick = onClone, filled = false, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun WorkspaceRow(
    name: String,
    path: String,
    current: Boolean,
    onClick: () -> Unit,
    trailing: String? = null,
    onTrailing: (() -> Unit)? = null,
) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (current) colors.accentChipBg else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileIcon(name = name, isDirectory = true, expanded = false, size = 22.dp)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            KText(
                name,
                color = colors.textPrimary,
                style = TextStyle(fontSize = scaledSp(15f), fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            KText(
                path,
                color = colors.textSecondary,
                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = scaledSp(12f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (current) {
            KnoxIcon(Icons.Outlined.Check, null, Modifier.size(18.dp), colors.accent)
            Spacer(Modifier.width(4.dp))
        }
        if (trailing != null) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onTrailing?.invoke() }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                KText(trailing, color = colors.accent, style = TextStyle(fontSize = scaledSp(13f)))
            }
        }
    }
}

@Composable
internal fun NewProjectDialog(
    onDismiss: () -> Unit,
    onCreate: (String, Boolean) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var readme by rememberSaveable { mutableStateOf(true) }
    KnoxDialog(onDismiss = onDismiss) {
        KText("New project", style = KnoxTheme.typography.title)
        Spacer(Modifier.height(12.dp))
        KnoxInputField(
            value = name,
            onValueChange = { name = it },
            placeholder = "Project name",
            singleLine = true,
        )
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            KText(
                "Add README.md and .gitignore",
                style = KnoxTheme.typography.body,
                modifier = Modifier.weight(1f),
            )
            KnoxSwitch(checked = readme, onCheckedChange = { readme = it })
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            KnoxButton("Cancel", onClick = onDismiss, filled = false)
            Spacer(Modifier.width(8.dp))
            KnoxButton(
                "Create",
                onClick = { onCreate(name.trim(), readme) },
                enabled = name.isNotBlank(),
            )
        }
    }
}

@Composable
internal fun CloneSheet(
    cloneState: GitCloneState,
    onDismiss: () -> Unit,
    onClone: (String, String, String?, Boolean, Boolean) -> Unit,
    onCancel: () -> Unit,
    onDismissError: () -> Unit,
) {
    val colors = KnoxTheme.colors
    var url by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf("") }
    var token by rememberSaveable { mutableStateOf("") }
    var saveToken by rememberSaveable { mutableStateOf(true) }
    var shallow by rememberSaveable { mutableStateOf(true) }
    var reveal by rememberSaveable { mutableStateOf(false) }
    var cancelConfirm by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    val running = cloneState.running

    KnoxBottomSheet(
        onDismiss = { if (running) cancelConfirm = true else onDismiss() },
    ) {
        BackHandler(enabled = running) { cancelConfirm = true }
        KnoxSheetBody {
            KText("Clone repository", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(12.dp))
            KnoxInputField(
                value = url,
                onValueChange = {
                    url = it
                    if (folder.isBlank()) folder = GitEnvironment.folderNameFromUrl(it)
                    localError = null
                },
                placeholder = "https://github.com/user/repo.git",
                singleLine = true,
                enabled = !running,
            )
            Spacer(Modifier.height(10.dp))
            KnoxInputField(
                value = folder,
                onValueChange = { folder = it },
                placeholder = "Folder name",
                singleLine = true,
                enabled = !running,
            )
            Spacer(Modifier.height(10.dp))
            KnoxInputField(
                value = token,
                onValueChange = { token = it },
                placeholder = "Access token (optional)",
                singleLine = true,
                masked = !reveal,
                enabled = !running,
                trailing = {
                    KText(
                        if (reveal) "Hide" else "Show",
                        color = colors.accent,
                        style = TextStyle(fontSize = scaledSp(12f)),
                        modifier = Modifier.clickable { reveal = !reveal }.padding(6.dp),
                    )
                },
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                KText(
                    "Save token for this host",
                    style = KnoxTheme.typography.small,
                    modifier = Modifier.weight(1f),
                )
                KnoxSwitch(checked = saveToken, onCheckedChange = { saveToken = it }, enabled = !running)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                KText(
                    "Shallow clone (depth 1)",
                    style = KnoxTheme.typography.small,
                    modifier = Modifier.weight(1f),
                )
                KnoxSwitch(checked = shallow, onCheckedChange = { shallow = it }, enabled = !running)
            }
            if (running) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KnoxSpinner(size = 16.dp, color = colors.accent)
                    Spacer(Modifier.width(8.dp))
                    KText(
                        cloneState.task,
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small,
                        modifier = Modifier.weight(1f),
                    )
                    val fraction = cloneState.fraction
                    if (fraction != null) {
                        KText(
                            "${(fraction * 100).toInt()}%",
                            color = colors.textSecondary,
                            style = KnoxTheme.typography.small,
                        )
                    }
                }
            }
            if (cloneState.error != null) {
                Spacer(Modifier.height(10.dp))
                TurnNotice(
                    severity = TurnNoticeSeverity.ERROR,
                    title = cloneState.error.message,
                    message = "",
                    details = cloneState.error.details.takeIf { it.isNotBlank() },
                    actions = { TurnNoticeAction("Dismiss") { onDismissError() } },
                )
            }
            if (localError != null) {
                Spacer(Modifier.height(8.dp))
                KText(localError!!, color = colors.danger, style = KnoxTheme.typography.small)
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KnoxButton("Close", onClick = { if (running) cancelConfirm = true else onDismiss() }, filled = false, modifier = Modifier.weight(1f))
                KnoxButton(
                    if (running) "Cancel clone" else "Clone",
                    onClick = {
                        if (running) {
                            onCancel()
                        } else {
                            val validation = GitEnvironment.validateUrl(url)
                            if (validation != null) {
                                localError = validation
                            } else {
                                onClone(url, folder, token.takeIf { it.isNotBlank() }, saveToken, shallow)
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    if (cancelConfirm) {
        KnoxDialog(onDismiss = { cancelConfirm = false }) {
            KText("Cancel clone?", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(10.dp))
            KText(
                "The partial folder will be deleted.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.body,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton("Keep cloning", onClick = { cancelConfirm = false }, filled = false)
                Spacer(Modifier.width(8.dp))
                KnoxButton(
                    "Cancel clone",
                    onClick = {
                        cancelConfirm = false
                        onCancel()
                    },
                    danger = true,
                )
            }
        }
    }
}

@Composable
internal fun ProjectRowMenuSheet(
    project: StandaloneProjectRow,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    KnoxBottomSheet(onDismiss = onDismiss) {
        KnoxSheetBody {
            KText(project.name, style = KnoxTheme.typography.title)
            Spacer(Modifier.height(8.dp))
            SheetRow("Rename", onClick = onRename)
            SheetRow("Delete", danger = true, onClick = onDelete)
        }
    }
}

@Composable
internal fun RenameProjectDialog(
    project: StandaloneProjectRow,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by rememberSaveable(project.id) { mutableStateOf(project.name) }
    KnoxDialog(onDismiss = onDismiss) {
        KText("Rename project", style = KnoxTheme.typography.title)
        Spacer(Modifier.height(10.dp))
        KnoxInputField(value = name, onValueChange = { name = it }, placeholder = "Project name")
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            KnoxButton("Cancel", onClick = onDismiss, filled = false)
            Spacer(Modifier.width(8.dp))
            KnoxButton("Rename", onClick = { onRename(name.trim()) }, enabled = name.isNotBlank())
        }
    }
}

@Composable
internal fun RowMenuSheet(
    row: IdeTreeRow,
    onDismiss: () -> Unit,
    onNewFile: () -> Unit,
    onNewFolder: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onCopyPath: () -> Unit,
    onCopyRelative: () -> Unit,
    onShare: () -> Unit,
    onRun: () -> Unit,
) {
    KnoxBottomSheet(onDismiss = onDismiss) {
        KnoxSheetBody {
            KText(row.name, style = KnoxTheme.typography.title)
            Spacer(Modifier.height(6.dp))
            SheetRow("New file", onClick = onNewFile)
            SheetRow("New folder", onClick = onNewFolder)
            SheetRow("Rename", onClick = onRename)
            SheetRow("Duplicate", onClick = onDuplicate)
            SheetRow("Delete", danger = true, onClick = onDelete)
            SheetRow("Copy path", onClick = onCopyPath)
            SheetRow("Copy relative path", onClick = onCopyRelative)
            if (!row.isDirectory) {
                SheetRow("Share", onClick = onShare)
                SheetRow("Run this file", onClick = onRun)
            }
        }
    }
}

@Composable
internal fun NewEntryDialog(
    isFolder: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String) -> String?,
    onCreated: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    KnoxDialog(onDismiss = onDismiss) {
        KText(if (isFolder) "New folder" else "New file", style = KnoxTheme.typography.title)
        Spacer(Modifier.height(10.dp))
        KnoxInputField(
            value = name,
            onValueChange = {
                name = it
                error = null
            },
            placeholder = if (isFolder) "Folder name" else "File name",
        )
        if (error != null) {
            Spacer(Modifier.height(6.dp))
            KText(error!!, color = KnoxTheme.colors.danger, style = KnoxTheme.typography.small)
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            KnoxButton("Cancel", onClick = onDismiss, filled = false)
            Spacer(Modifier.width(8.dp))
            KnoxButton(
                "Create",
                onClick = {
                    val message = onCreate(name)
                    if (message == null) onCreated() else error = message
                },
                enabled = name.isNotBlank(),
            )
        }
    }
}

@Composable
internal fun RenameEntryDialog(
    row: IdeTreeRow,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by rememberSaveable(row.relativePath) { mutableStateOf(row.name) }
    var error by remember { mutableStateOf<String?>(null) }
    KnoxDialog(onDismiss = onDismiss) {
        KText("Rename", style = KnoxTheme.typography.title)
        Spacer(Modifier.height(10.dp))
        KnoxInputField(value = name, onValueChange = { name = it; error = null })
        if (error != null) {
            Spacer(Modifier.height(6.dp))
            KText(error!!, color = KnoxTheme.colors.danger, style = KnoxTheme.typography.small)
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            KnoxButton("Cancel", onClick = onDismiss, filled = false)
            Spacer(Modifier.width(8.dp))
            KnoxButton("Rename", onClick = { onRename(name.trim()) }, enabled = name.isNotBlank())
        }
    }
}

@Composable
internal fun TabMenuSheet(
    tab: IdeTab,
    onDismiss: () -> Unit,
    onClose: () -> Unit,
    onCloseOthers: () -> Unit,
    onCloseAll: () -> Unit,
    onCopyPath: () -> Unit,
) {
    KnoxBottomSheet(onDismiss = onDismiss) {
        KnoxSheetBody {
            KText(tab.name, style = KnoxTheme.typography.title)
            Spacer(Modifier.height(8.dp))
            SheetRow("Close", onClick = onClose)
            SheetRow("Close others", onClick = onCloseOthers)
            SheetRow("Close all", onClick = onCloseAll)
            SheetRow("Copy path", onClick = onCopyPath)
        }
    }
}

@Composable
internal fun GitIdentityDialog(
    initialName: String,
    initialEmail: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var email by rememberSaveable { mutableStateOf(initialEmail) }
    KnoxDialog(onDismiss = onDismiss) {
        KText("Git identity", style = KnoxTheme.typography.title)
        Spacer(Modifier.height(8.dp))
        KText(
            "These are used for commits. They are stored only on this device.",
            color = KnoxTheme.colors.textSecondary,
            style = KnoxTheme.typography.small,
        )
        Spacer(Modifier.height(12.dp))
        KnoxInputField(value = name, onValueChange = { name = it }, placeholder = "Name", singleLine = true)
        Spacer(Modifier.height(8.dp))
        KnoxInputField(value = email, onValueChange = { email = it }, placeholder = "Email", singleLine = true)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            KnoxButton("Cancel", onClick = onDismiss, filled = false)
            Spacer(Modifier.width(8.dp))
            KnoxButton(
                "Save",
                onClick = { onSave(name.trim(), email.trim()) },
                enabled = name.isNotBlank() && email.isNotBlank(),
            )
        }
    }
}

@Composable
internal fun IdeSettingsSheet(
    settings: IdeSettings,
    fontSize: Float,
    wordWrap: Boolean,
    onDismiss: () -> Unit,
    onAutoSave: (IdeAutoSave) -> Unit,
    onTabWidth: (Int) -> Unit,
    onFontSize: (Float) -> Unit,
    onWordWrap: (Boolean) -> Unit,
    onLineNumbers: (Boolean) -> Unit,
    onIndentGuides: (Boolean) -> Unit,
    onCheckProblems: (Boolean) -> Unit,
    onShowHidden: (Boolean) -> Unit,
) {
    KnoxBottomSheet(onDismiss = onDismiss) {
        KnoxSheetBody {
            KText("IDE settings", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                KText("Font size", style = KnoxTheme.typography.body, modifier = Modifier.weight(1f))
                KText(
                    "−",
                    color = KnoxTheme.colors.accent,
                    style = KnoxTheme.typography.title,
                    modifier = Modifier.clickable { onFontSize((fontSize - 1f).coerceIn(10f, 28f)) }.padding(horizontal = 8.dp),
                )
                KText("${fontSize.toInt()}", style = KnoxTheme.typography.body)
                KText(
                    "+",
                    color = KnoxTheme.colors.accent,
                    style = KnoxTheme.typography.title,
                    modifier = Modifier.clickable { onFontSize((fontSize + 1f).coerceIn(10f, 28f)) }.padding(horizontal = 8.dp),
                )
            }
            IdeSettingSwitch("Word wrap", wordWrap, onWordWrap)
            SheetLabel("Tab width")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(2, 4, 8).forEach { width ->
                    OptionChip("$width", settings.tabWidth == width) { onTabWidth(width) }
                }
            }
            SheetLabel("Auto-save")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CompletionOption("Off", settings.autoSave == IdeAutoSave.OFF) { onAutoSave(IdeAutoSave.OFF) }
                CompletionOption("On focus change", settings.autoSave == IdeAutoSave.ON_FOCUS_CHANGE) {
                    onAutoSave(IdeAutoSave.ON_FOCUS_CHANGE)
                }
                CompletionOption("After 2 s idle", settings.autoSave == IdeAutoSave.AFTER_2S) {
                    onAutoSave(IdeAutoSave.AFTER_2S)
                }
            }
            IdeSettingSwitch("Line numbers", settings.lineNumbers, onLineNumbers)
            IdeSettingSwitch("Indent guides", settings.indentGuides, onIndentGuides)
            IdeSettingSwitch("Check for problems while editing", settings.checkProblems, onCheckProblems)
            IdeSettingSwitch("Show hidden files", settings.showHidden, onShowHidden)
        }
    }
}

@Composable
private fun IdeSettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(label, style = KnoxTheme.typography.body, modifier = Modifier.weight(1f))
        KnoxSwitch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
internal fun ProblemsSheet(
    problems: List<IdeProblem>,
    onDismiss: () -> Unit,
    onOpen: (IdeProblem) -> Unit,
) {
    val colors = KnoxTheme.colors
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val shown = problems.filter {
        when (filter) {
            1 -> it.severity == IdeSeverity.ERROR
            2 -> it.severity == IdeSeverity.WARNING
            else -> true
        }
    }.sortedWith(compareBy({ it.filePath.lowercase(Locale.US) }, { it.line }, { it.column }))
    KnoxBottomSheet(onDismiss = onDismiss) {
        KnoxSheetBody {
            KText("Problems", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("All", "Errors", "Warnings").forEachIndexed { index, label ->
                    OptionChip(label, filter == index) { filter = index }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (shown.isEmpty()) {
                KText(
                    "No problems found",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.body,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                var lastFile = ""
                shown.forEach { problem ->
                    if (problem.filePath != lastFile) {
                        lastFile = problem.filePath
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FileIcon(
                                name = problem.filePath.substringAfterLast('/'),
                                isDirectory = false,
                                expanded = false,
                                size = 18.dp,
                            )
                            Spacer(Modifier.width(6.dp))
                            KText(
                                problem.filePath,
                                color = colors.textPrimary,
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = scaledSp(12f),
                                    fontWeight = FontWeight.Bold,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onOpen(problem) }
                            .padding(vertical = 7.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        KnoxIcon(
                            if (problem.severity == IdeSeverity.ERROR) Icons.Outlined.ErrorOutline
                            else Icons.Outlined.WarningAmber,
                            null,
                            Modifier.size(16.dp),
                            if (problem.severity == IdeSeverity.ERROR) Color(0xFFFF5C5C)
                            else Color(0xFFFBBF24),
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            KText(
                                problem.message,
                                color = colors.textPrimary,
                                style = TextStyle(fontSize = scaledSp(13f)),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                KText(
                                    "${problem.line}:${problem.column}",
                                    color = colors.textSecondary,
                                    style = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = scaledSp(11f),
                                    ),
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(colors.accentChipBg)
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                ) {
                                    KText(
                                        problem.source,
                                        color = colors.accent,
                                        style = TextStyle(fontSize = scaledSp(10f)),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FindInFilesSheet(
    state: FileSearchUi,
    onDismiss: () -> Unit,
    onSearch: (String, Boolean, Boolean, String) -> Unit,
    onOpen: (FileSearchMatch) -> Unit,
) {
    val colors = KnoxTheme.colors
    var query by rememberSaveable { mutableStateOf(state.query) }
    var matchCase by rememberSaveable { mutableStateOf(false) }
    var wholeWord by rememberSaveable { mutableStateOf(false) }
    var include by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(query, matchCase, wholeWord, include) {
        if (query.isNotBlank()) {
            kotlinx.coroutines.delay(400)
            onSearch(query, matchCase, wholeWord, include)
        }
    }
    KnoxBottomSheet(onDismiss = onDismiss) {
        KnoxSheetBody {
            KText("Find in files", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(10.dp))
            KnoxInputField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Search",
                singleLine = true,
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CompletionOption("Match case", matchCase) { matchCase = !matchCase }
                Spacer(Modifier.width(8.dp))
                CompletionOption("Whole word", wholeWord) { wholeWord = !wholeWord }
            }
            Spacer(Modifier.height(6.dp))
            KnoxInputField(
                value = include,
                onValueChange = { include = it },
                placeholder = "Files to include (e.g. *.kt, src/**)",
                singleLine = true,
            )
            Spacer(Modifier.height(8.dp))
            if (state.running) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KnoxSpinner(size = 16.dp, color = colors.accent)
                    Spacer(Modifier.width(8.dp))
                    KText("Searching…", color = colors.textSecondary, style = KnoxTheme.typography.small)
                }
            }
            if (state.truncated) {
                KText(
                    "Showing the first 500 matches",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            state.groups.forEach { group ->
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FileIcon(
                        name = group.path.substringAfterLast('/'),
                        isDirectory = false,
                        expanded = false,
                        size = 18.dp,
                    )
                    Spacer(Modifier.width(6.dp))
                    KText(
                        group.path,
                        color = colors.textPrimary,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = scaledSp(12f),
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    KText(
                        group.matches.size.toString(),
                        color = colors.accent,
                        style = TextStyle(fontSize = scaledSp(11f)),
                    )
                }
                group.matches.forEach { match ->
                    val annotated = buildAnnotatedString {
                        append(match.preview)
                        if (match.start in 0 until length && match.end <= length) {
                            addStyle(
                                SpanStyle(
                                    color = colors.accent,
                                    fontWeight = FontWeight.Bold,
                                ),
                                match.start,
                                match.end,
                            )
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onOpen(match) }
                            .padding(vertical = 5.dp, horizontal = 4.dp),
                    ) {
                        KText(
                            "${match.line}:",
                            color = colors.textSecondary,
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = scaledSp(11f),
                            ),
                            modifier = Modifier.width(40.dp),
                        )
                        androidx.compose.foundation.text.BasicText(
                            text = annotated,
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = scaledSp(12f),
                                color = colors.textSecondary,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) colors.accent else colors.surface)
            .border(1.dp, if (selected) colors.accent else colors.border, RoundedCornerShape(50))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        KText(
            text,
            color = if (selected) colors.onAccent else colors.textSecondary,
            style = TextStyle(fontSize = scaledSp(12f)),
        )
    }
}

@Composable
private fun CompletionOption(text: String, selected: Boolean, onClick: () -> Unit) {
    OptionChip(text, selected, onClick)
}

@Composable
internal fun BranchSheet(
    branches: List<GitBranchUi>,
    onDismiss: () -> Unit,
    onCheckout: (GitBranchUi) -> Unit,
    onCreate: (String, Boolean) -> Unit,
    onDelete: (GitBranchUi) -> Unit,
    onMerge: (GitBranchUi) -> Unit,
) {
    val colors = KnoxTheme.colors
    var name by rememberSaveable { mutableStateOf("") }
    var checkOut by rememberSaveable { mutableStateOf(true) }
    var menuBranch by remember { mutableStateOf<GitBranchUi?>(null) }
    KnoxBottomSheet(onDismiss = onDismiss) {
        KnoxSheetBody {
            KText("Branches", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(8.dp))
            SheetLabel("Local branches")
            branches.filterNot { it.remote }.forEach { branch ->
                BranchRow(branch, colors, onCheckout, { menuBranch = branch })
            }
            SheetLabel("Remote branches")
            branches.filter { it.remote }.forEach { branch ->
                BranchRow(branch, colors, onCheckout, null)
            }
            Spacer(Modifier.height(10.dp))
            KText("New branch", style = TextStyle(fontSize = scaledSp(14f), fontWeight = FontWeight.Bold))
            Spacer(Modifier.height(6.dp))
            KnoxInputField(value = name, onValueChange = { name = it }, placeholder = "Branch name", singleLine = true)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                KText("Check out after creating", style = KnoxTheme.typography.small, modifier = Modifier.weight(1f))
                KnoxSwitch(checked = checkOut, onCheckedChange = { checkOut = it })
            }
            Spacer(Modifier.height(8.dp))
            KnoxButton(
                "Create branch",
                onClick = {
                    if (name.isNotBlank()) onCreate(name.trim(), checkOut)
                },
                enabled = name.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (menuBranch != null) {
        val branch = menuBranch!!
        KnoxDialog(onDismiss = { menuBranch = null }) {
            KText(branch.name, style = KnoxTheme.typography.title)
            Spacer(Modifier.height(8.dp))
            if (!branch.remote && !branch.current) {
                SheetRow("Delete branch", danger = true, onClick = { onDelete(branch); menuBranch = null })
            }
            SheetRow("Merge into current branch", onClick = { onMerge(branch); menuBranch = null })
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KnoxButton("Cancel", onClick = { menuBranch = null }, filled = false)
            }
        }
    }
}

@Composable
private fun BranchRow(
    branch: GitBranchUi,
    colors: com.knox.app.ui.theme.KnoxColors,
    onCheckout: (GitBranchUi) -> Unit,
    onMenu: (() -> Unit)?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onCheckout(branch) }
            .padding(horizontal = 6.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(
            branch.name,
            color = colors.textPrimary,
            style = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = scaledSp(13f),
                fontWeight = if (branch.current) FontWeight.Bold else FontWeight.Normal,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (branch.ahead > 0) {
            KText(" ↑${branch.ahead}", color = Color(0xFF34D399), style = TextStyle(fontSize = scaledSp(11f)))
        }
        if (branch.behind > 0) {
            KText(" ↓${branch.behind}", color = Color(0xFFF59E0B), style = TextStyle(fontSize = scaledSp(11f)))
        }
        if (branch.current) {
            KnoxIcon(Icons.Outlined.Check, null, Modifier.size(16.dp), colors.accent)
        }
        if (onMenu != null) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable { onMenu() },
                contentAlignment = Alignment.Center,
            ) {
                KnoxIcon(Icons.Outlined.MoreVert, null, Modifier.size(16.dp), colors.textSecondary)
            }
        }
    }
}

@Composable
internal fun StashSheet(
    stashes: List<GitStashUi>,
    onDismiss: () -> Unit,
    onCreate: () -> Unit,
    onApply: (Int) -> Unit,
    onPop: (Int) -> Unit,
    onDrop: (Int) -> Unit,
) {
    val colors = KnoxTheme.colors
    KnoxBottomSheet(onDismiss = onDismiss) {
        KnoxSheetBody {
            KText("Stash", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(8.dp))
            KnoxButton("Stash changes", onClick = onCreate, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            if (stashes.isEmpty()) {
                KText("No stashes", color = colors.textSecondary, style = KnoxTheme.typography.small)
            }
            stashes.forEach { stash ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                ) {
                    KText(
                        stash.message,
                        color = colors.textPrimary,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = scaledSp(12f),
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KText(
                            "Apply",
                            color = colors.accent,
                            style = TextStyle(fontSize = scaledSp(12f)),
                            modifier = Modifier.clickable { onApply(stash.index) }.padding(4.dp),
                        )
                        KText(
                            "Pop",
                            color = colors.accent,
                            style = TextStyle(fontSize = scaledSp(12f)),
                            modifier = Modifier.clickable { onPop(stash.index) }.padding(4.dp),
                        )
                        KText(
                            "Drop",
                            color = colors.danger,
                            style = TextStyle(fontSize = scaledSp(12f)),
                            modifier = Modifier.clickable { onDrop(stash.index) }.padding(4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CommitMenuSheet(
    commit: GitCommitUi,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onCreateBranch: () -> Unit,
    onCheckout: () -> Unit,
) {
    KnoxBottomSheet(onDismiss = onDismiss) {
        KnoxSheetBody {
            KText(commit.shortHash, style = KnoxTheme.typography.title)
            Spacer(Modifier.height(8.dp))
            SheetRow("Copy hash", onClick = onCopy)
            SheetRow("Create branch here", onClick = onCreateBranch)
            SheetRow("Check out (detached HEAD)", onClick = onCheckout)
        }
    }
}

@Composable
internal fun RemoteEditDialog(
    initialName: String,
    initialUrl: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initialName.ifBlank { "origin" }) }
    var url by rememberSaveable { mutableStateOf(initialUrl) }
    var error by remember { mutableStateOf<String?>(null) }
    KnoxDialog(onDismiss = onDismiss) {
        KText("Remote", style = KnoxTheme.typography.title)
        Spacer(Modifier.height(10.dp))
        KnoxInputField(value = name, onValueChange = { name = it }, placeholder = "Name")
        Spacer(Modifier.height(8.dp))
        KnoxInputField(value = url, onValueChange = { url = it; error = null }, placeholder = "https://...")
        if (error != null) {
            Spacer(Modifier.height(6.dp))
            KText(error!!, color = KnoxTheme.colors.danger, style = KnoxTheme.typography.small)
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            KnoxButton("Cancel", onClick = onDismiss, filled = false)
            Spacer(Modifier.width(8.dp))
            KnoxButton(
                "Save",
                onClick = {
                    val validation = GitEnvironment.validateUrl(url)
                    if (validation != null) {
                        error = validation
                    } else {
                        onSave(name.trim(), url.trim())
                    }
                },
                enabled = name.isNotBlank(),
            )
        }
    }
}

@Composable
internal fun SelectTextSheet(text: String, onDismiss: () -> Unit) {
    KnoxBottomSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            KText("Select text", style = KnoxTheme.typography.row)
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    KText(text, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = scaledSp(12f)))
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}