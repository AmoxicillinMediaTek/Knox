package com.knox.app.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.knox.app.data.context.ContextEstimator
import com.knox.app.data.db.MessageEntity
import com.knox.app.data.db.Role
import com.knox.app.data.export.KnoxJson
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxAccordion
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxSpinner
import com.knox.app.ui.components.ShimmerText
import com.knox.app.ui.markdown.MarkdownText
import com.knox.app.ui.markdown.MarkdownStyle
import com.knox.app.ui.markdown.answerMarkdownStyle
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import com.knox.app.util.FileKind
import com.knox.app.util.FileTypes
import com.knox.app.util.copyToClipboard
import com.knox.app.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import java.io.File
import java.util.Locale

/* ------------------------------------------------------------- grouping */

sealed interface ChatRow {
    data class User(val message: MessageEntity) : ChatRow
    data class Turn(val messages: List<MessageEntity>) : ChatRow
    data class Compaction(val message: MessageEntity) : ChatRow
}

fun buildChatRows(messages: List<MessageEntity>): List<ChatRow> {
    val rows = mutableListOf<ChatRow>()
    var current: MutableList<MessageEntity>? = null
    for (message in messages) {
        if (message.kind == "compaction") {
            current?.let { rows.add(ChatRow.Turn(it.toList())) }
            current = null
            rows.add(ChatRow.Compaction(message))
            continue
        }
        if (message.roleEnum == Role.USER) {
            current?.let { rows.add(ChatRow.Turn(it.toList())) }
            current = null
            rows.add(ChatRow.User(message))
        } else {
            val list = current ?: mutableListOf<MessageEntity>().also { current = it }
            list.add(message)
        }
    }
    current?.let { rows.add(ChatRow.Turn(it.toList())) }
    return rows
}

/* --------------------------------------------------------------- tools */

data class ToolCallInfo(val id: String, val name: String, val arguments: String)

fun parseToolCalls(text: String?): List<ToolCallInfo> {
    if (text.isNullOrBlank()) return emptyList()
    val array = runCatching { KnoxJson.parseToJsonElement(text).jsonArray }.getOrNull() ?: return emptyList()
    return array.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val id = obj["id"].asString() ?: return@mapNotNull null
        val function = obj["function"] as? JsonObject
        ToolCallInfo(
            id = id,
            name = function?.get("name").asString() ?: "",
            arguments = function?.get("arguments").asString() ?: "",
        )
    }
}

private fun parseArgs(arguments: String): JsonObject? =
    runCatching { KnoxJson.parseToJsonElement(arguments) as? JsonObject }.getOrNull()

private fun JsonElement?.asString(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    return if (primitive is kotlinx.serialization.json.JsonNull) null else primitive.content
}

fun presentedPaths(messages: List<MessageEntity>): List<String> {
    return messages
        .filter { it.roleEnum == Role.TOOL && it.toolName == "present_files" && it.toolStatus == "ok" }
        .flatMap { message ->
            val args = parseArgs(message.toolArgsJson.orEmpty())
            (args?.get("paths") as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it.asString() } ?: emptyList()
        }
}

/* ------------------------------------------------------------- turn UI */

@Composable
fun AiTurnRow(
    entries: List<MessageEntity>,
    workspace: File?,
    actionsVisible: Boolean,
    isLastTurn: Boolean,
    onCopy: (String) -> Unit,
    onSelect: (String) -> Unit,
    onShare: (String) -> Unit,
    onRegenerate: () -> Unit,
    onCopyCode: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onDownloadAlpine: () -> Unit,
    onOpenProviders: () -> Unit,
) {
    val joinedAnswer = mutableListOf<String>()
    Column(Modifier.fillMaxWidth()) {
        entries.forEach { message ->
            if (message.roleEnum != Role.ASSISTANT) return@forEach
            if (message.kind == "compaction") return@forEach
            if (!message.reasoning.isNullOrBlank()) {
                ThinkingAccordion(
                    reasoning = message.reasoning,
                    thinkingMs = message.thinkingMs,
                    thinking = false,
                    streaming = false,
                    onCopyCode = onCopyCode,
                )
                Spacer(Modifier.height(10.dp))
            }
            if (message.content.isNotBlank()) {
                MarkdownText(message.content, style = answerMarkdownStyle(), onCopyCode = onCopyCode)
                joinedAnswer.add(message.content)
            }
            val calls = parseToolCalls(message.toolCallsJson)
            if (calls.isNotEmpty() && message.content.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
            }
            calls.forEach { call ->
                val result = entries.firstOrNull { it.toolCallId == call.id }
                ToolStepRow(call = call, result = result, onDownloadAlpine = onDownloadAlpine)
                Spacer(Modifier.height(8.dp))
            }
        }

        // Stored generation notices sit inside the turn, after its rows.
        entries.forEach { message ->
            if (message.roleEnum != Role.ASSISTANT) return@forEach
            if (message.kind == "compaction") return@forEach
            val notice = message.turnNotice() ?: return@forEach
            Spacer(Modifier.height(10.dp))
            val canRetry = isLastTurn && notice.severity == TurnNoticeSeverity.ERROR
            val needsProviders = message.errorKind in setOf("http_401", "http_403", "http_404")
            TurnNotice(
                severity = notice.severity,
                title = notice.title,
                message = notice.message,
                details = notice.details,
            ) {
                if (canRetry) {
                    TurnNoticeAction("Retry", onRegenerate)
                    if (needsProviders) Spacer(Modifier.width(10.dp))
                }
                if (needsProviders) TurnNoticeAction("Open Providers", onOpenProviders)
            }
        }

        val answer = joinedAnswer.joinToString("\n\n")
        if (actionsVisible) {
            MessageActions(
                onCopy = { onCopy(answer) },
                onSelect = { onSelect(answer) },
                onShare = { onShare(answer) },
                onEdit = null,
                onRegenerate = onRegenerate,
                showTextActions = answer.isNotBlank(),
            )
        }

        val paths = presentedPaths(entries).distinct()
        if (paths.isNotEmpty() && workspace != null) {
            Spacer(Modifier.height(12.dp))
            paths.forEach { path ->
                FileCard(workspace = workspace, path = path, onOpen = { onOpenFile(path) })
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/* -------------------------------------------------------- compaction row */

@Composable
fun CompactionMessageBlock(
    message: MessageEntity,
    streamingText: String?,
    onCopyCode: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    val state = message.compactionState ?: "done"

    if (state == "failed") {
        val notice = message.turnNotice()
            ?: TurnNoticeData(
                TurnNoticeSeverity.ERROR,
                "Could not compact the context.",
                message.errorMessage.orEmpty(),
                message.errorDetails,
            )
        TurnNotice(
            severity = notice.severity,
            title = notice.title,
            message = notice.message,
            details = notice.details,
        ) {
            TurnNoticeAction("Retry", onRetry)
        }
        return
    }

    val running = state == "running"
    var expanded by remember(message.id) { mutableStateOf(running) }
    var userToggled by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(running) {
        if (!userToggled) expanded = running
    }

    KnoxAccordion(
        expanded = expanded,
        onToggle = {
            userToggled = true
            expanded = !expanded
        },
        header = {
            KnoxIcon(Icons.Outlined.Layers, null, Modifier.size(18.dp), colors.textSecondary)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                if (running) {
                    ShimmerText("Compacting context...", style = KnoxTheme.typography.secondary)
                } else {
                    KText(
                        "Context compacted",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.secondary,
                    )
                    val before = message.tokensBefore ?: 0L
                    val after = message.completionTokens?.toLong()
                        ?: ContextEstimator.estimateText(message.content)
                    Spacer(Modifier.height(2.dp))
                    KText(
                        "${ContextEstimator.formatTokens(before)} → " +
                            "${ContextEstimator.formatTokens(after)} tokens (est.)",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                    )
                }
            }
        },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .drawBehind {
                    drawRect(
                        color = colors.border,
                        topLeft = Offset(0f, 0f),
                        size = Size(2.dp.toPx(), size.height),
                    )
                },
        ) {
            Column(Modifier.fillMaxWidth().padding(start = 14.dp)) {
                KText(
                    "Earlier messages stay visible but are no longer sent to the AI. " +
                        "It continues from this summary.",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                )
                val summary = streamingText ?: message.content
                if (summary.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    MarkdownText(
                        markdown = summary,
                        modifier = Modifier,
                        style = compactionMarkdownStyle(),
                        streaming = running,
                        onCopyCode = onCopyCode,
                    )
                }
                if (!running && message.content.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                context.copyToClipboard(message.content)
                                context.toast("Copied")
                            }
                            .padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KnoxIcon(
                            Icons.Outlined.ContentCopy,
                            "Copy summary",
                            Modifier.size(16.dp),
                            colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun compactionMarkdownStyle(): MarkdownStyle {
    val colors = KnoxTheme.colors
    return answerMarkdownStyle().copy(
        textColor = Color(0xFFE5E5E5),
        mutedColor = colors.textSecondary,
        baseSizeSp = 15f,
        headingSizesSp = listOf(19f, 17f, 16f, 15f),
        codeTextColor = Color(0xFFE5E5E5),
    )
}

@Composable
private fun ToolStepRow(call: ToolCallInfo, result: MessageEntity?, onDownloadAlpine: () -> Unit) {
    val colors = KnoxTheme.colors
    val status = result?.toolStatus ?: "running"
    val running = status == "running"
    var expanded by remember { mutableStateOf(running) }

    LaunchedEffect(status) { expanded = running }

    Column(Modifier.fillMaxWidth().animateContentSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KnoxIcon(toolIcon(call.name), null, Modifier.size(18.dp), colors.textSecondary)
            Spacer(Modifier.width(8.dp))
            KText(
                toolLabel(call),
                color = colors.textSecondary,
                style = KnoxTheme.typography.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            when {
                running -> KnoxSpinner(size = 14.dp, color = colors.textSecondary)
                status == "ok" -> KnoxIcon(Icons.Outlined.Check, null, Modifier.size(16.dp), colors.accent)
                else -> KnoxIcon(Icons.Outlined.Close, null, Modifier.size(16.dp), colors.danger)
            }
            Spacer(Modifier.width(4.dp))
            KnoxIcon(
                Icons.Outlined.KeyboardArrowDown,
                null,
                Modifier.size(18.dp).rotate(if (expanded) 180f else 0f),
                colors.textSecondary,
            )
        }

        if (expanded) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF1C1C1C))
                    .padding(10.dp),
            ) {
                BasicText(
                    text = describeArgs(call),
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = colors.textSecondary),
                )
                val output = result?.content.orEmpty()
                if (output.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    BasicText(
                        text = output,
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = colors.textPrimary),
                    )
                }
            }
            val alpineMissing = call.name == "bash" && status != "running" &&
                result?.content?.contains("Alpine Linux is not installed") == true
            if (alpineMissing) {
                Spacer(Modifier.height(8.dp))
                KnoxButton("Download Alpine", onDownloadAlpine, filled = false)
            }
        }
    }
}

private fun toolIcon(name: String): ImageVector =
    if (name == "bash") Icons.Outlined.Terminal else Icons.Outlined.Description

private fun toolLabel(call: ToolCallInfo): String {
    val args = parseArgs(call.arguments)
    val path = args?.get("path").asString()
    return when (call.name) {
        "bash" -> "Ran: " + (args?.get("command").asString() ?: call.arguments).replace('\n', ' ').take(60)
        "write" -> "Wrote ${path ?: "file"}"
        "read" -> "Read ${path ?: "file"}"
        "edit" -> "Edited ${path ?: "file"}"
        "present_files" -> "Presented files"
        else -> call.name
    }
}

private fun describeArgs(call: ToolCallInfo): String = when (call.name) {
    "bash" -> "$ " + (parseArgs(call.arguments)?.get("command").asString() ?: call.arguments)
    else -> call.arguments
}

/* --------------------------------------------------------- file cards */

private data class FileCardInfo(val name: String, val length: Long)

@Composable
private fun FileCard(workspace: File, path: String, onOpen: () -> Unit) {
    val colors = KnoxTheme.colors
    var info by remember(path) { mutableStateOf<FileCardInfo?>(null) }
    var checked by remember(path) { mutableStateOf(false) }

    LaunchedEffect(path) {
        info = withContext(Dispatchers.IO) {
            val file = resolveInWorkspace(workspace, path)
            if (file != null && file.isFile) FileCardInfo(file.name, file.length()) else null
        }
        checked = true
    }

    val name = info?.name ?: path.substringAfterLast('/')
    val kind = FileTypes.kind(name)

    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (checked && info == null) 0.5f else 1f)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(16.dp))
            .clickable(enabled = info != null) { onOpen() }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(colors.settingsCard),
            contentAlignment = Alignment.Center,
        ) {
            KnoxIcon(fileKindIcon(kind), null, Modifier.size(22.dp), colors.textSecondary)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            KText(
                middleEllipsis(name),
                color = colors.textPrimary,
                style = KnoxTheme.typography.body,
                maxLines = 1,
            )
            Spacer(Modifier.height(2.dp))
            val subtitle = when {
                info != null -> "${FileTypes.extension(name).uppercase(Locale.US)} · ${humanSize(info!!.length)}"
                checked -> "File not found"
                else -> ""
            }
            KText(subtitle, color = colors.textSecondary, style = KnoxTheme.typography.small)
        }
        KnoxIcon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(18.dp).rotate(-90f), colors.textSecondary)
    }
}

private fun fileKindIcon(kind: FileKind): ImageVector = when (kind) {
    FileKind.CODE, FileKind.TEXT -> Icons.Outlined.Description
    FileKind.IMAGE -> Icons.Outlined.Image
    FileKind.ARCHIVE -> Icons.Outlined.FolderZip
    FileKind.GENERIC -> Icons.Outlined.InsertDriveFile
}

private fun humanSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

private fun middleEllipsis(name: String, max: Int = 34): String {
    if (name.length <= max) return name
    val head = (max - 1) / 2
    val tail = max - 1 - head
    return name.take(head) + "…" + name.takeLast(tail)
}

fun resolveInWorkspace(workspace: File, path: String): File? {
    val relative = path.removePrefix("/workspace/").trimStart('/')
    return try {
        val root = workspace.canonicalFile
        val target = File(workspace, relative).canonicalFile
        if (target.path == root.path || target.path.startsWith(root.path + File.separator)) target else null
    } catch (t: Throwable) {
        null
    }
}
