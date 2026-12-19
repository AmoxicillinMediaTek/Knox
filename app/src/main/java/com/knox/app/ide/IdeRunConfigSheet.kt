package com.knox.app.ide

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knox.app.data.db.RunConfigEntity
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxBottomSheet
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxConfirmDialog
import com.knox.app.ui.components.KnoxDialog
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxInputField
import com.knox.app.ui.components.KnoxSheetBody
import com.knox.app.ui.components.KnoxSwitch
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import java.io.File

@Composable
internal fun RunConfigsSheet(
    state: IdeScreenState,
    startAdd: Boolean,
    onDismiss: () -> Unit,
    onSave: (RunConfigEntity) -> Unit,
    onDelete: (Long) -> Unit,
    onDuplicate: (RunConfigEntity) -> Unit,
    onSelect: (Long) -> Unit,
    onRun: (RunConfigEntity) -> Unit,
) {
    val colors = KnoxTheme.colors
    var page by rememberSaveable(startAdd) { mutableIntStateOf(if (startAdd) 1 else 0) }
    var draft by remember { mutableStateOf<RunConfigEntity?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var deleteId by remember { mutableStateOf<Long?>(null) }
    var menuId by remember { mutableStateOf<Long?>(null) }
    val root = remember(state.rootPath) { File(state.rootPath) }

    KnoxBottomSheet(onDismiss = onDismiss) {
        BackHandler(enabled = page != 0) {
            page = when (page) {
                3 -> 2
                2 -> 0
                else -> 0
            }
        }
        when (page) {
            0 -> KnoxSheetBody {
                KText("Run configurations", style = KnoxTheme.typography.title)
                Spacer(Modifier.height(8.dp))
                if (state.runConfigs.isEmpty()) {
                    KText(
                        "No configurations yet. Add one to run a command in Alpine.",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small,
                    )
                }
                state.runConfigs.forEach { config ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (config.id == state.selectedRunId) colors.accentChipBg else Color.Transparent)
                            .clickable {
                                onSelect(config.id)
                                draft = config
                                error = null
                                page = 2
                            }
                            .padding(horizontal = 8.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KnoxIcon(Icons.Outlined.PlayArrow, null, Modifier.size(18.dp), Color(0xFF34D399))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            KText(
                                config.name,
                                color = colors.textPrimary,
                                style = TextStyle(fontSize = scaledSp(15f), fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            KText(
                                config.command.lineSequence().firstOrNull().orEmpty(),
                                color = colors.textSecondary,
                                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = scaledSp(11f)),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(50))
                                .clickable { menuId = if (menuId == config.id) null else config.id },
                            contentAlignment = Alignment.Center,
                        ) {
                            KnoxIcon(Icons.Outlined.MoreVert, null, Modifier.size(18.dp), colors.textSecondary)
                        }
                    }
                    if (menuId == config.id) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 32.dp, bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            KText(
                                "Duplicate",
                                color = colors.accent,
                                style = TextStyle(fontSize = scaledSp(12f)),
                                modifier = Modifier.clickable {
                                    onDuplicate(config)
                                    menuId = null
                                }.padding(4.dp),
                            )
                            KText(
                                "Delete",
                                color = colors.danger,
                                style = TextStyle(fontSize = scaledSp(12f)),
                                modifier = Modifier.clickable {
                                    deleteId = config.id
                                    menuId = null
                                }.padding(4.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KnoxButton(
                        "Add configuration",
                        onClick = { page = 1 },
                        modifier = Modifier.weight(1f),
                    )
                    state.runConfigs.firstOrNull { it.id == state.selectedRunId }?.let { selected ->
                        KnoxButton(
                            "Run",
                            onClick = { onRun(selected) },
                            filled = false,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            1 -> KnoxSheetBody {
                SheetHeader("Add configuration", onBack = { page = 0 })
                RunConfigTemplateList { type, label, command ->
                    draft = RunConfigEntity(
                        projectKey = state.projectKey.orEmpty(),
                        name = label,
                        templateType = type,
                        command = command,
                        workingDir = ".",
                        envJson = "[]",
                        timeoutSeconds = 600,
                    )
                    error = null
                    page = 2
                }
            }

            2 -> {
                val config = draft
                if (config == null) {
                    // The editor is only reachable with a draft; without one the
                    // sheet shows an empty state instead of writing state
                    // during composition.
                    KnoxSheetBody {
                        SheetHeader("Run configuration", onBack = { page = 0 })
                        KText(
                            "No configuration selected.",
                            color = colors.textSecondary,
                            style = TextStyle(fontSize = scaledSp(13f)),
                        )
                    }
                } else {
                    RunConfigEditorPage(
                        config = config,
                        root = root,
                        error = error,
                        onBack = { page = 0 },
                        onChooseDir = { page = 3 },
                        onChange = { draft = it; error = null },
                        onSave = {
                            val working = ProjectFiles.normalizeRelative(
                                root,
                                config.workingDir.ifBlank { "." },
                                allowEmpty = true,
                            )
                            val envs = IdeRunConfig.decodeEnv(config.envJson)
                            val invalid = envs.firstOrNull {
                                it.name.isNotBlank() && !IdeRunConfig.isValidEnvName(it.name)
                            }
                            when {
                                working == null -> error = "Working directory must stay inside the project"
                                config.name.isBlank() -> error = "Name is required"
                                invalid != null -> error = "Invalid variable name: ${invalid.name}"
                                else -> {
                                    onSave(config)
                                    onDismiss()
                                }
                            }
                        },
                    )
                }
            }

            3 -> KnoxSheetBody {
                SheetHeader("Working directory", onBack = { page = 2 })
                val dirs = listOf(".") + state.rows.filter { it.isDirectory }.map { it.relativePath }
                dirs.distinct().forEach { dir ->
                    SheetRow(
                        title = if (dir == ".") "(project root)" else dir,
                        trailing = if (draft?.workingDir == dir) "✓" else null,
                        onClick = {
                            draft = draft?.copy(workingDir = dir)
                            page = 2
                        },
                    )
                }
            }
        }
    }

    if (deleteId != null) {
        KnoxConfirmDialog(
            title = "Delete configuration?",
            message = "This only removes the configuration.",
            confirmText = "Delete",
            onConfirm = {
                deleteId?.let(onDelete)
                deleteId = null
            },
            onDismiss = { deleteId = null },
        )
    }
}

@Composable
private fun SheetHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(50))
                .clickable { onBack() },
            contentAlignment = Alignment.Center,
        ) {
            KnoxIcon(Icons.Outlined.KeyboardArrowLeft, "Back", Modifier.size(20.dp), KnoxTheme.colors.textPrimary)
        }
        Spacer(Modifier.width(6.dp))
        KText(title, style = KnoxTheme.typography.title, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun RunConfigTemplateList(
    onPick: (String, String, String) -> Unit,
) {
    IdeRunConfig.TEMPLATES.forEach { (type, label, command) ->
        SheetRow(
            title = label,
            subtitle = command.ifBlank { "Write the command yourself" },
            onClick = { onPick(type, label, command) },
        )
    }
}

@Composable
private fun RunConfigEditorPage(
    config: RunConfigEntity,
    root: File,
    error: String?,
    onBack: () -> Unit,
    onChooseDir: () -> Unit,
    onChange: (RunConfigEntity) -> Unit,
    onSave: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val envs = IdeRunConfig.decodeEnv(config.envJson)
    KnoxSheetBody {
        SheetHeader("Run configuration", onBack)
        KText("Name", color = colors.textSecondary, style = TextStyle(fontSize = scaledSp(12f)))
        Spacer(Modifier.height(4.dp))
        KnoxInputField(
            value = config.name,
            onValueChange = { onChange(config.copy(name = it)) },
            placeholder = "Configuration name",
            singleLine = true,
        )
        Spacer(Modifier.height(10.dp))
        KText("Command", color = colors.textSecondary, style = TextStyle(fontSize = scaledSp(12f)))
        Spacer(Modifier.height(4.dp))
        BasicTextField(
            value = config.command,
            onValueChange = { onChange(config.copy(command = it)) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(1.dp, colors.border, RoundedCornerShape(12.dp))
                .padding(10.dp),
            textStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = scaledSp(12f),
                color = colors.textPrimary,
            ),
            cursorBrush = SolidColor(colors.accent),
        )
        KText(
            "Available variables: \$KNOX_FILE (the open file, relative), \$KNOX_FILE_DIR, \$KNOX_PROJECT",
            color = colors.textSecondary,
            style = TextStyle(fontSize = scaledSp(11f)),
            modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surface)
                .clickable { onChooseDir() }
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KText("Working directory", style = KnoxTheme.typography.body, modifier = Modifier.weight(1f))
            KText(
                config.workingDir,
                color = colors.accent,
                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = scaledSp(12f)),
            )
            Spacer(Modifier.width(4.dp))
            KText("Choose...", color = colors.accent, style = TextStyle(fontSize = scaledSp(12f)))
        }
        Spacer(Modifier.height(10.dp))
        KText("Environment variables", style = TextStyle(fontSize = scaledSp(13f), fontWeight = FontWeight.Bold))
        envs.forEachIndexed { index, variable ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = variable.name,
                    onValueChange = { name ->
                        val next = envs.toMutableList()
                        next[index] = variable.copy(name = name.filter { c -> c.isLetterOrDigit() || c == '_' })
                        onChange(config.copy(envJson = IdeRunConfig.encodeEnv(next)))
                    },
                    modifier = Modifier
                        .weight(0.42f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surface)
                        .padding(8.dp),
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = scaledSp(11f),
                        color = colors.textPrimary,
                    ),
                    cursorBrush = SolidColor(colors.accent),
                    singleLine = true,
                )
                Spacer(Modifier.width(4.dp))
                BasicTextField(
                    value = variable.value,
                    onValueChange = { value ->
                        val next = envs.toMutableList()
                        next[index] = variable.copy(value = value.take(4096))
                        onChange(config.copy(envJson = IdeRunConfig.encodeEnv(next)))
                    },
                    modifier = Modifier
                        .weight(0.58f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surface)
                        .padding(8.dp),
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = scaledSp(11f),
                        color = colors.textPrimary,
                    ),
                    cursorBrush = SolidColor(colors.accent),
                    singleLine = true,
                )
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(50))
                        .clickable {
                            val next = envs.toMutableList().apply { removeAt(index) }
                            onChange(config.copy(envJson = IdeRunConfig.encodeEnv(next)))
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    KnoxIcon(Icons.Outlined.Close, "Remove variable", Modifier.size(14.dp), colors.textSecondary)
                }
            }
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .clickable {
                    onChange(
                        config.copy(
                            envJson = IdeRunConfig.encodeEnv(envs + RunEnvVar("", "")),
                        ),
                    )
                }
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KnoxIcon(Icons.Outlined.Add, null, Modifier.size(16.dp), colors.accent)
            Spacer(Modifier.width(4.dp))
            KText("Add variable", color = colors.accent, style = TextStyle(fontSize = scaledSp(12f)))
        }
        Spacer(Modifier.height(8.dp))
        KText("Timeout", color = colors.textSecondary, style = TextStyle(fontSize = scaledSp(12f)))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IdeRunConfig.TIMEOUT_OPTIONS.forEach { (seconds, label) ->
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (config.timeoutSeconds == seconds) colors.accent else colors.surface)
                        .clickable { onChange(config.copy(timeoutSeconds = seconds)) }
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                ) {
                    KText(
                        label,
                        color = if (config.timeoutSeconds == seconds) colors.onAccent else colors.textSecondary,
                        style = TextStyle(fontSize = scaledSp(11f)),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            KText(
                "Save all files before running",
                style = KnoxTheme.typography.small,
                modifier = Modifier.weight(1f),
            )
            KnoxSwitch(
                checked = config.saveAllBeforeRun,
                onCheckedChange = { onChange(config.copy(saveAllBeforeRun = it)) },
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            KText(
                "Show problems from output",
                style = KnoxTheme.typography.small,
                modifier = Modifier.weight(1f),
            )
            KnoxSwitch(
                checked = config.parseProblems,
                onCheckedChange = { onChange(config.copy(parseProblems = it)) },
            )
        }
        if (error != null) {
            Spacer(Modifier.height(6.dp))
            KText(error, color = colors.danger, style = KnoxTheme.typography.small)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KnoxButton("Cancel", onClick = onBack, filled = false, modifier = Modifier.weight(1f))
            KnoxButton("Save", onClick = onSave, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
    }
}