package com.knox.app.ui.chat

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.knox.app.data.context.ContextEstimator
import com.knox.app.data.db.MessageListRow
import com.knox.app.data.db.Role
import com.knox.app.data.export.KnoxJson
import com.knox.app.data.export.attachments
import com.knox.app.tools.DiffSummary
import com.knox.app.tools.FileDiff
import com.knox.app.tools.LineDiff
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxAccordion
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.FollowEndBlock
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ide.FileIcon
import com.knox.app.ui.components.KnoxSpinner
import com.knox.app.ui.components.ShimmerText
import com.knox.app.ui.markdown.MarkdownText
import com.knox.app.ui.markdown.MarkdownStyle
import com.knox.app.ui.markdown.answerMarkdownStyle
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import com.knox.app.util.FileKind
import com.knox.app.util.FileTypes
import com.knox.app.util.SniffKind
import com.knox.app.util.copyToClipboard
import com.knox.app.util.toast
import com.knox.app.vm.partialPresentPaths
import com.knox.app.workspace.WorkspaceFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import java.util.Locale
import kotlin.math.roundToInt
import com.knox.app.vm.ExpandedStateHolder
import com.knox.app.vm.Expansion

/* ------------------------------------------------------------- grouping */

/**
 * Maps stored entities into immutable render models. Runs off the main thread
 * from the ViewModel; the streaming row is hidden here while it is live.
 */
internal fun buildChatRows(
    messages: List<MessageListRow>,
    hiddenAssistantId: Long? = null,
): List<ChatRow> {
    val rows = mutableListOf<ChatRow>()
    var current: MutableList<MessageListRow>? = null

    fun flushTurn() {
        val list = current ?: return
        current = null
        val assistant = list.filter { it.roleEnum == Role.ASSISTANT }
        val entries = assistant.map { message ->
            val calls = parseToolCalls(message.toolCallsJson)
            val steps = calls.map { call ->
                val result = list.firstOrNull {
                    it.roleEnum == Role.TOOL && it.toolCallId == call.id
                }
                buildToolStep(call, result)
            }
            AssistantEntryUi(
                id = message.id,
                reasoning = message.reasoning,
                thinkingMs = message.thinkingMs,
                content = message.content,
                steps = steps,
                notice = message.turnNotice(),
                errorKind = message.errorKind,
            )
        }
        if (entries.isEmpty()) return
        val joined = assistant
            .map { it.content }
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
        val turnId = list.firstOrNull { it.kind == null }?.id ?: list.firstOrNull()?.id ?: 0L
        // Every round is its own item of the chat list, so a turn with many
        // rounds stays fast.
        entries.forEachIndexed { index, entry ->
            rows.add(ChatRow.Round(turnId, index, entry))
        }
        val skeletonPaths = entries
            .flatMap { entry ->
                entry.steps
                    .filter { it.name == "present_files" && it.running }
                    .flatMap { it.presentPaths }
            }
            .distinct()
        rows.add(
            ChatRow.TurnEnd(
                turnId = turnId,
                notices = entries.filter { it.notice != null },
                joinedAnswer = joined,
                paths = presentedPaths(list).distinct(),
                skeletonPaths = skeletonPaths,
            ),
        )
    }

    for (message in messages) {
        if (message.kind == "compaction") {
            flushTurn()
            rows.add(
                ChatRow.Compaction(
                    id = message.id,
                    content = message.content,
                    state = message.compactionState ?: "done",
                    tokensBefore = message.tokensBefore,
                    completionTokens = message.completionTokens,
                    notice = message.turnNotice(),
                    errorMessage = message.errorMessage,
                    errorDetails = message.errorDetails,
                ),
            )
            continue
        }
        if (hiddenAssistantId != null &&
            message.roleEnum == Role.ASSISTANT &&
            message.id == hiddenAssistantId
        ) {
            continue
        }
        if (message.roleEnum == Role.USER) {
            flushTurn()
            rows.add(
                ChatRow.User(
                    id = message.id,
                    content = message.content,
                    orderIndex = message.orderIndex,
                    attachments = message.attachments(),
                    notice = message.turnNotice(),
                ),
            )
        } else {
            val list = current ?: mutableListOf<MessageListRow>().also { current = it }
            list.add(message)
        }
    }
    flushTurn()
    return rows
}

private fun buildToolStep(call: ToolCallInfo, result: MessageListRow?): ToolStepUi {
    val status = result?.toolStatus ?: "running"
    val running = status == "running"
    val output = result?.content.orEmpty()
    val summary = result?.toolMetaSummary?.let { LineDiff.parseSummary(it) }
    val webSearch = if (call.name == "web_search" && status != "error") {
        parseWebSearchOutput(output)
    } else {
        null
    }
    val webFetch = if (call.name == "web_fetch" && status != "error") {
        parseWebFetchOutput(output)
    } else {
        null
    }
    val command = parseArgs(call.arguments)?.get("command").asString() ?: call.arguments
    val alpineMissing = call.name == "bash" && status != "running" &&
        output.contains("Alpine Linux is not installed")
    return ToolStepUi(
        callId = call.id,
        name = call.name,
        command = command,
        status = status,
        running = running,
        label = toolLabel(call, status),
        path = toolPath(call),
        messageId = result?.id,
        hasMeta = result?.hasMeta == true,
        diffSummary = summary,
        argsJson = call.arguments,
        startedAt = result?.createdAt,
        presentPaths = if (call.name == "present_files") partialPresentPaths(call.arguments) else emptyList(),
        webSearch = webSearch,
        webFetch = webFetch,
        argsDescription = describeArgs(call),
        output = output,
        alpineMissing = alpineMissing,
    )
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

fun presentedPaths(messages: List<MessageListRow>): List<String> {
    return messages
        .filter {
            it.roleEnum == Role.TOOL && it.toolName == "present_files" &&
                it.toolStatus != "running" && it.toolStatus != "cancelled"
        }
        .flatMap { message -> partialPresentPaths(message.toolArgsJson.orEmpty()) }
}

/* ------------------------------------------------------------- turn UI */

@Composable
internal fun RoundRow(
    row: ChatRow.Round,
    chatId: Long,
    onCopyCode: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onDownloadAlpine: () -> Unit,
    loadToolMeta: suspend (Long) -> String?,
    ensureMetaSummary: suspend (Long) -> String?,
) {
    val entry = row.entry
    Column(Modifier.fillMaxWidth()) {
        if (!entry.reasoning.isNullOrBlank()) {
            ThinkingAccordion(
                key = ExpandedStateHolder.thinkingKey(entry.id),
                reasoning = entry.reasoning,
                thinkingMs = entry.thinkingMs,
                thinking = false,
                streaming = false,
                onCopyCode = onCopyCode,
            )
            Spacer(Modifier.height(10.dp))
        }
        if (entry.content.isNotBlank()) {
            // A finished answer is selected with a long press and the
            // system toolbar. The live answer lives in its own row and is
            // never inside a selection registrar, so the blocks of a
            // finished answer are never recreated and never flicker.
            SelectionContainer {
                MarkdownText(entry.content, style = answerMarkdownStyle(), onCopyCode = onCopyCode)
            }
        }
        if (entry.steps.isNotEmpty() && entry.content.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
        }
        entry.steps.forEach { step ->
            ToolStepRow(
                step = step,
                chatId = chatId,
                onDownloadAlpine = onDownloadAlpine,
                onOpenFile = onOpenFile,
                loadToolMeta = loadToolMeta,
                ensureMetaSummary = ensureMetaSummary,
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * The last item of a turn: the notices, the action row and the files. The
 * action row is only shown when the turn is finished.
 */
@Composable
internal fun TurnEndRow(
    row: ChatRow.TurnEnd,
    chatId: Long,
    actionsVisible: Boolean,
    isLastTurn: Boolean,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onRegenerate: () -> Unit,
    onOpenFile: (String) -> Unit,
    onOpenThirdPartyProviders: () -> Unit,
    onOpenLocalModels: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        // Stored generation notices sit at the end of the turn.
        row.notices.forEach { entry ->
            val notice = entry.notice ?: return@forEach
            Spacer(Modifier.height(10.dp))
            val canRetry = isLastTurn && notice.severity == TurnNoticeSeverity.ERROR
            val needsProviders = entry.errorKind in setOf("http_401", "http_403", "http_404")
            val needsLocalModels = entry.errorKind?.startsWith("context_overflow") == true
            val noticeActions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
                if (canRetry) {
                    TurnNoticeAction("Retry", onRegenerate)
                    if (needsProviders || needsLocalModels) Spacer(Modifier.width(10.dp))
                }
                if (needsProviders) TurnNoticeAction("Open Providers", onOpenThirdPartyProviders)
                if (needsLocalModels) TurnNoticeAction("Open Local models", onOpenLocalModels)
            }
            if (notice.interrupted) {
                FadeInTurnNotice(notice, actions = noticeActions)
            } else {
                TurnNotice(
                    severity = notice.severity,
                    title = notice.title,
                    message = notice.message,
                    details = notice.details,
                    actions = noticeActions,
                )
            }
        }

        val answer = row.joinedAnswer
        if (actionsVisible) {
            MessageActions(
                onCopy = { onCopy(answer) },
                onShare = { onShare(answer) },
                onEdit = null,
                onRegenerate = onRegenerate,
                showTextActions = answer.isNotBlank(),
            )
        }

        val skeletonPaths = row.skeletonPaths
        if (row.paths.isNotEmpty() || skeletonPaths.isNotEmpty()) {
            if (chatId > 0L) {
                Spacer(Modifier.height(12.dp))
                row.paths.forEach { path ->
                    FileCard(chatId = chatId, path = path, onOpen = { onOpenFile(path) })
                    Spacer(Modifier.height(8.dp))
                }
                skeletonPaths
                    .filter { it !in row.paths }
                    .forEach { path ->
                        FileSkeletonCard(path)
                        Spacer(Modifier.height(8.dp))
                    }
            }
        }
    }
}

/* -------------------------------------------------------- compaction row */

@Composable
internal fun CompactionMessageBlock(
    row: ChatRow.Compaction,
    streamingText: String?,
    onCopyCode: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    val state = row.state

    if (state == "failed") {
        val notice = row.notice
            ?: TurnNoticeData(
                TurnNoticeSeverity.ERROR,
                "Could not compact the context.",
                row.errorMessage.orEmpty(),
                row.errorDetails,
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
    val expansions = LocalExpandedState.current
    val expansionKey = ExpandedStateHolder.compactionKey(row.id)
    val expansion = expansions?.expansion(expansionKey, running) ?: Expansion(running)
    LaunchedEffect(running, expansionKey) {
        if (!expansion.userToggled) expansions?.setExpanded(expansionKey, running)
    }

    val manualToggle = LocalChatManualToggle.current
    KnoxAccordion(
        expanded = expansion.expanded,
        onToggle = {
            // A manual toggle never scrolls the chat list.
            manualToggle?.invoke()
            expansions?.toggle(expansionKey, running)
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
                    val before = row.tokensBefore ?: 0L
                    val after = row.completionTokens?.toLong()
                        ?: ContextEstimator.estimateText(row.content)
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
                val summary = streamingText ?: row.content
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
                if (!running && row.content.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                context.copyToClipboard(row.content)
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
private fun ToolStepRow(
    step: ToolStepUi,
    chatId: Long,
    onDownloadAlpine: () -> Unit,
    onOpenFile: (String) -> Unit,
    loadToolMeta: suspend (Long) -> String?,
    ensureMetaSummary: suspend (Long) -> String?,
) {
    val colors = KnoxTheme.colors
    val status = step.status
    val running = step.running
    val expansions = LocalExpandedState.current
    val manualToggle = LocalChatManualToggle.current
    val expansionKey = ExpandedStateHolder.toolKey(step.callId)
    val expansion = expansions?.expansion(expansionKey, running) ?: Expansion(running)
    var summary by remember(step.callId) { mutableStateOf(step.diffSummary) }
    var expandedDiff by remember(step.callId) { mutableStateOf<FileDiff?>(null) }
    var diffLoading by remember(step.callId) { mutableStateOf(false) }

    LaunchedEffect(status, running) {
        // A tool that starts opens, a tool that ends closes; a manual toggle wins.
        if (!expansion.userToggled) expansions?.setExpanded(expansionKey, running)
    }

    // Old rows carry the heavy JSON but no header summary; compute it once off
    // the main thread and write it back so this never runs again.
    LaunchedEffect(step.callId, step.diffSummary, step.hasMeta, step.messageId) {
        if (step.diffSummary != null) {
            summary = step.diffSummary
        } else if (step.hasMeta && step.messageId != null) {
            val computed = runCatching { ensureMetaSummary(step.messageId) }.getOrNull()
            computed?.let { summary = LineDiff.parseSummary(it) }
        }
    }

    LaunchedEffect(expansion.expanded, step.hasMeta, step.messageId) {
        if (expansion.expanded && step.hasMeta && step.messageId != null &&
            expandedDiff == null && !diffLoading
        ) {
            diffLoading = true
            try {
                val json = withContext(Dispatchers.IO) {
                    runCatching { loadToolMeta(step.messageId) }.getOrNull()
                }
                expandedDiff = withContext(Dispatchers.Default) { LineDiff.decode(json) }
            } finally {
                diffLoading = false
            }
        }
    }

    val startedAt = step.startedAt
    val elapsedSeconds by produceState(
        initialValue = -1L,
        running,
        startedAt,
    ) {
        if (!running || startedAt == null) {
            value = -1L
            return@produceState
        }
        val startedElapsed = SystemClock.elapsedRealtime() -
            (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
        while (true) {
            value = ((SystemClock.elapsedRealtime() - startedElapsed) / 1_000L)
            delay(250L)
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable {
                    // A manual toggle never scrolls the chat list.
                    manualToggle?.invoke()
                    expansions?.toggle(expansionKey, running)
                }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KnoxIcon(
                if (status == "notice") Icons.Outlined.Info else toolIcon(step.name),
                null,
                Modifier.size(18.dp),
                colors.textSecondary,
            )
            Spacer(Modifier.width(8.dp))
            KText(
                step.label,
                color = colors.textSecondary,
                style = KnoxTheme.typography.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (running && elapsedSeconds >= 2L) {
                Spacer(Modifier.width(6.dp))
                KText(
                    "${elapsedSeconds}s",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                )
            }
            if (!running) {
                summary?.let { stats ->
                    Spacer(Modifier.width(6.dp))
                    DiffStats(stats)
                }
            }
            Spacer(Modifier.width(6.dp))
            when {
                running -> KnoxSpinner(size = 14.dp, color = colors.textSecondary)
                status == "ok" -> KnoxIcon(Icons.Outlined.Check, null, Modifier.size(16.dp), colors.accent)
                status == "cancelled" ->
                    KnoxIcon(Icons.Outlined.Stop, "Cancelled", Modifier.size(16.dp), colors.textSecondary)
                status == "notice" ->
                    KnoxIcon(Icons.Outlined.Info, "Notice", Modifier.size(16.dp), colors.textSecondary)
                else -> KnoxIcon(Icons.Outlined.Close, null, Modifier.size(16.dp), colors.danger)
            }
            Spacer(Modifier.width(4.dp))
            KnoxIcon(
                Icons.Outlined.KeyboardArrowDown,
                null,
                Modifier.size(18.dp).rotate(if (expansion.expanded) 180f else 0f),
                colors.textSecondary,
            )
        }

        ExpandableToolBody(expanded = expansion.expanded) {
            when {
                step.webFetch != null -> WebFetchBody(step.webFetch)
                step.webSearch != null -> WebSearchBody(step.webSearch)
                step.name == "bash" && status != "error" && status != "cancelled" ->
                    BashConsole(command = step.command, output = step.output, running = running)
                (step.name == "write" || step.name == "edit") && (step.hasMeta || expandedDiff != null) -> {
                    val diff = expandedDiff
                    when {
                        diff != null -> DiffBody(
                            chatId = chatId,
                            path = step.path,
                            diff = diff,
                            messageId = step.messageId,
                            onOpenFile = onOpenFile,
                        )
                        diffLoading -> Box(
                            Modifier.fillMaxWidth().height(48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            KnoxSpinner(size = 18.dp, color = colors.textSecondary)
                        }
                        else -> RawToolBody(argsDescription = step.argsDescription, output = step.output)
                    }
                }
                else -> RawToolBody(argsDescription = step.argsDescription, output = step.output)
            }
            if (step.alpineMissing) {
                Spacer(Modifier.height(8.dp))
                KnoxButton("Download Alpine", onDownloadAlpine, filled = false)
            }
        }
    }
}

/**
 * Height animation that measures the heavy body exactly once at its final
 * size, then only clamps the visible height during the transition. The body is
 * composed only while expanding/open/collapsing, never for a collapsed row.
 */
@Composable
private fun ExpandableToolBody(
    expanded: Boolean,
    content: @Composable () -> Unit,
) {
    var retained by remember { mutableStateOf(expanded) }
    LaunchedEffect(expanded) {
        if (expanded) retained = true
    }
    val fraction by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = tween(durationMillis = if (expanded) 180 else 150),
        finishedListener = { if (!expanded) retained = false },
        label = "toolBodyHeight",
    )
    if (!retained) return
    Box(
        Modifier
            .fillMaxWidth()
            .clipToBounds()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(
                    constraints.copy(maxHeight = Constraints.Infinity),
                )
                val visibleHeight = (placeable.height * fraction)
                    .roundToInt()
                    .coerceIn(0, placeable.height)
                layout(placeable.width, visibleHeight) {
                    placeable.placeRelative(0, 0)
                }
            },
    ) {
        content()
    }
}

@Composable
private fun RawToolBody(argsDescription: String, output: String) {
    val colors = KnoxTheme.colors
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
            text = argsDescription,
            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = colors.textSecondary),
        )
        if (output.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            BasicText(
                text = output,
                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = colors.textPrimary),
            )
        }
    }
}

@Composable
private fun DiffBody(
    chatId: Long,
    path: String,
    diff: FileDiff,
    messageId: Long?,
    onOpenFile: (String) -> Unit,
) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    var fileExists by remember(chatId, path) { mutableStateOf(false) }
    LaunchedEffect(chatId, path) {
        fileExists = chatId > 0L && withContext(Dispatchers.IO) {
            val file = WorkspaceFiles.resolve(chatId, path)
            file != null && file.isFile
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            KText(
                path,
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (fileExists) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(colors.accent)
                        .clickable { onOpenFile(path) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    KText(
                        "Open",
                        color = colors.onAccent,
                        style = KnoxTheme.typography.small.copy(
                            fontSize = scaledSp(12f),
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                }
                Spacer(Modifier.width(4.dp))
                val openInIde = LocalOpenInIde.current
                if (openInIde != null) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(colors.accentChipBg)
                            .border(1.dp, colors.accent, RoundedCornerShape(50))
                            .clickable { openInIde(chatId, path, null) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        KText(
                            "IDE",
                            color = colors.accent,
                            style = KnoxTheme.typography.small.copy(
                                fontSize = scaledSp(12f),
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
            }
            Box(
                Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable {
                        context.copyToClipboard(LineDiff.unified(diff, path))
                        context.toast("Copied")
                    },
                contentAlignment = Alignment.Center,
            ) {
                KnoxIcon(Icons.Outlined.ContentCopy, "Copy diff", Modifier.size(16.dp), colors.textSecondary)
            }
        }
        diff.note?.takeIf { it.isNotBlank() }?.let { note ->
            Spacer(Modifier.height(4.dp))
            KText(
                note,
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
            )
        }
        if (diff.hunks.any { it.lines.isNotEmpty() }) {
            Spacer(Modifier.height(8.dp))
            DiffView(
                diff = diff,
                cacheKey = messageId ?: diff.hashCode().toLong(),
            )
        }
    }
}

private fun toolPath(call: ToolCallInfo): String =
    parseArgs(call.arguments)?.get("path").asString()?.takeIf { it.isNotBlank() } ?: call.name

/**
 * Bash output block. While the command runs it follows the end of the output;
 * a user drag away from the bottom turns follow off and shows a jump button.
 */
@Composable
private fun BashConsole(command: String, output: String, running: Boolean) {
    FollowEndBlock(
        text = output,
        running = running,
        maxHeight = 240.dp,
        header = "$ $command",
    )
}

/* ------------------------------------------------------------- web search */

/** Parses the stored web_search JSON, or returns null for errors and bad JSON. */
private fun parseWebSearchOutput(text: String): ToolWebSearchUi? {
    if (text.isBlank()) return null
    val obj = runCatching { KnoxJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
    if (obj.containsKey("error")) return null
    if (obj["tool"].asString() != "web_search") return null
    val array = obj["results"] as? JsonArray
    val results = array?.mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val title = item["title"].asString().orEmpty().trim()
        val url = item["url"].asString().orEmpty().trim()
        if (title.isEmpty() || url.isEmpty()) return@mapNotNull null
        ToolWebSearchItemUi(title, url, item["snippet"].asString().orEmpty().trim())
    } ?: emptyList()
    return ToolWebSearchUi(
        abstractText = obj["abstract"].asString().orEmpty().trim(),
        sourceUrl = obj["source_url"].asString().orEmpty().trim(),
        note = obj["note"].asString().orEmpty().trim(),
        results = results,
    )
}

@Composable
private fun WebSearchBody(view: ToolWebSearchUi) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp)
            .verticalScroll(rememberScrollState())
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1C1C1C))
            .padding(10.dp),
    ) {
        if (view.abstractText.isNotBlank()) {
            KText(
                view.abstractText,
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
            )
            val sourceHost = hostOf(view.sourceUrl)
            if (sourceHost.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                KText(
                    sourceHost,
                    color = Color(0xFF4D6BFE),
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                )
            }
            if (view.results.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
            }
        }
        view.results.forEachIndexed { index, item ->
            if (index > 0) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(colors.border))
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { openWebUrl(context, item.url) }
                    .padding(vertical = 6.dp),
            ) {
                KText(
                    item.title,
                    color = colors.textPrimary,
                    style = KnoxTheme.typography.body.copy(
                        fontSize = scaledSp(14f),
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val host = hostOf(item.url)
                if (host.isNotBlank()) {
                    KText(
                        host,
                        color = Color(0xFF4D6BFE),
                        style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.snippet.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    KText(
                        item.snippet,
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val fallbackNote = view.note.ifBlank {
            if (view.results.isEmpty() && view.abstractText.isBlank()) {
                "No results found. Try different keywords."
            } else {
                ""
            }
        }
        if (fallbackNote.isNotBlank()) {
            KText(
                fallbackNote,
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
            )
        }
    }
}

private fun hostOf(url: String): String {
    val value = url.trim()
    if (value.isEmpty()) return ""
    return runCatching { Uri.parse(value).host.orEmpty() }
        .getOrDefault("")
        .removePrefix("www.")
}

private fun openWebUrl(context: Context, url: String) {
    val value = url.trim()
    val lower = value.lowercase(Locale.US)
    if (!lower.startsWith("http://") && !lower.startsWith("https://")) return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(value)))
    } catch (t: Throwable) {
        // No browser installed; ignore.
    }
}

/* -------------------------------------------------------------- web fetch */

/** Parses the stored web_fetch JSON, or returns null for errors and bad JSON. */
private fun parseWebFetchOutput(text: String): ToolWebFetchUi? {
    if (text.isBlank()) return null
    val obj = runCatching { KnoxJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
    if (obj.containsKey("error")) return null
    if (obj["tool"].asString() != "web_fetch") return null
    val url = obj["final_url"].asString() ?: obj["url"].asString().orEmpty()
    return ToolWebFetchUi(
        title = obj["title"].asString().orEmpty().trim(),
        url = url,
        statusCode = obj["status_code"].asString()?.toIntOrNull() ?: 0,
        contentType = obj["content_type"].asString().orEmpty(),
        content = obj["content"].asString().orEmpty(),
        startIndex = obj["start_index"].asString()?.toIntOrNull() ?: 0,
        totalChars = obj["total_chars"].asString()?.toIntOrNull() ?: 0,
        truncated = obj["truncated"].asString() == "true",
        note = obj["note"].asString().orEmpty().trim(),
    )
}

@Composable
private fun WebFetchBody(view: ToolWebFetchUi) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth()) {
        if (view.title.isNotBlank()) {
            KText(
                view.title,
                color = colors.textPrimary,
                style = KnoxTheme.typography.body.copy(
                    fontSize = scaledSp(14f),
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
        }
        KText(
            view.url,
            color = Color(0xFF4D6BFE),
            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clickable { openWebUrl(context, view.url) },
        )
        Spacer(Modifier.height(2.dp))
        val meta = buildString {
            append("HTTP ").append(view.statusCode)
            if (view.contentType.isNotBlank()) append(" · ").append(view.contentType)
            append(" · ").append(formatCount(view.totalChars)).append(" chars")
        }
        KText(
            meta,
            color = colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
        )
        if (view.truncated) {
            val end = view.startIndex + view.content.length
            KText(
                "Showing characters ${formatCount(view.startIndex)} to ${formatCount(end)}",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
            )
        }
        if (view.content.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            SelectionContainer {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    KText(
                        view.content,
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                    )
                }
            }
        }
        if (view.note.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            KText(
                view.note,
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(
                    fontSize = scaledSp(13f),
                    fontStyle = FontStyle.Italic,
                ),
            )
        }
    }
}

private fun formatCount(value: Int): String = String.format(Locale.US, "%,d", value)

private fun toolIcon(name: String): ImageVector = when (name) {
    "bash" -> Icons.Outlined.Terminal
    "web_search" -> Icons.Outlined.Search
    "web_fetch" -> Icons.Outlined.Public
    "load_skill" -> Icons.Outlined.MenuBook
    else -> Icons.Outlined.Description
}

private fun toolLabel(call: ToolCallInfo, status: String): String {
    if (status == "cancelled") return "Cancelled"
    val args = parseArgs(call.arguments)
    val path = args?.get("path").asString()
    return when (call.name) {
        "bash" -> {
            val command = (args?.get("command").asString() ?: call.arguments).replace('\n', ' ').take(60)
            when (status) {
                "running" -> "Running: $command"
                "cancelled" -> "Cancelled: $command"
                else -> "Ran: $command"
            }
        }
        "web_search" -> {
            val query = (args?.get("query") ?: args?.get("q") ?: args?.get("search_query"))
                .asString()
                ?.replace('\n', ' ')
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: call.arguments.replace('\n', ' ').trim()
            val prefix = when (status) {
                "running" -> "Searching: "
                "cancelled" -> "Cancelled: "
                else -> "Searched: "
            }
            prefix + query.take(80)
        }
        "web_fetch" -> {
            val url = fetchArg(args)
            when (status) {
                "running" -> "Fetching: " + fetchHost(url)
                "cancelled" -> "Cancelled: " + fetchHost(url)
                else -> "Fetched: " + middleEllipsis(fetchTitle(url), 64)
            }
        }
        "write" -> when (status) {
            "running" -> "Writing ${path ?: "file"}"
            "cancelled" -> "Cancelled: ${path ?: "file"}"
            else -> "Wrote ${path ?: "file"}"
        }
        "read" -> when (status) {
            "running" -> "Reading ${path ?: "file"}"
            "cancelled" -> "Cancelled: ${path ?: "file"}"
            else -> "Read ${path ?: "file"}"
        }
        "edit" -> when (status) {
            "running" -> "Editing ${path ?: "file"}"
            "cancelled" -> "Cancelled: ${path ?: "file"}"
            else -> "Edited ${path ?: "file"}"
        }
        "present_files" -> when (status) {
            "running" -> "Presenting files"
            "cancelled" -> "Cancelled"
            else -> "Presented files"
        }
        "load_skill" -> {
            val name = args?.get("name").asString()?.trim().orEmpty()
            if (name.equals("knox", ignoreCase = true)) {
                when (status) {
                    "running" -> "Loading core instructions"
                    "cancelled" -> "Cancelled"
                    "notice" -> "Needs core instructions first"
                    else -> "Loaded core instructions"
                }
            } else {
                val label = name.ifBlank { "skill" }
                when (status) {
                    "running" -> "Loading $label"
                    "cancelled" -> "Cancelled"
                    "notice" -> "Needs core instructions first"
                    else -> "Loaded skill: $label"
                }
            }
        }
        else -> call.name
    }
}

private fun describeArgs(call: ToolCallInfo): String = when (call.name) {
    "bash" -> "$ " + (parseArgs(call.arguments)?.get("command").asString() ?: call.arguments)
    "web_search" -> {
        val args = parseArgs(call.arguments)
        val query = (args?.get("query") ?: args?.get("q") ?: args?.get("search_query")).asString()
        if (query.isNullOrBlank()) call.arguments else "Search: $query"
    }
    "web_fetch" -> {
        val url = fetchArg(parseArgs(call.arguments))
        if (url.isBlank()) call.arguments else "Fetch: $url"
    }
    else -> call.arguments
}

private fun fetchArg(args: JsonObject?): String =
    (args?.get("url") ?: args?.get("uri") ?: args?.get("link") ?: args?.get("target_url"))
        .asString()
        .orEmpty()
        .trim()

private fun fetchHost(url: String): String {
    val host = runCatching { Uri.parse(url).host }.getOrNull().orEmpty()
    return host.ifBlank { url }
}

private fun fetchTitle(url: String): String {
    val uri = runCatching { Uri.parse(url) }.getOrNull()
    val host = uri?.host.orEmpty()
    if (host.isEmpty()) return url
    return host + uri?.path.orEmpty()
}

/* --------------------------------------------------------- file cards */

private data class FileCardInfo(val name: String, val length: Long, val kind: FileKind)

@Composable
private fun FileCard(chatId: Long, path: String, onOpen: () -> Unit) {
    val colors = KnoxTheme.colors
    var info by remember(chatId, path) { mutableStateOf<FileCardInfo?>(null) }
    var checked by remember(chatId, path) { mutableStateOf(false) }

    LaunchedEffect(chatId, path) {
        // A negative answer is never cached for long: re-check every two
        // seconds while this card is visible and the file has not appeared.
        while (true) {
            val loaded = withContext(Dispatchers.IO) { loadFileCardInfo(chatId, path) }
            info = loaded
            checked = true
            if (loaded != null) return@LaunchedEffect
            delay(2_000L)
        }
    }

    val name = info?.name ?: path.substringAfterLast('/')
    val kind = info?.kind ?: FileTypes.kind(name)

    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (checked && info == null) 0.5f else 1f)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(16.dp))
            .clickable { onOpen() }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(colors.settingsCard),
            contentAlignment = Alignment.Center,
        ) {
            FileIcon(name = name, isDirectory = false, expanded = false, size = 26.dp)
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

private suspend fun loadFileCardInfo(chatId: Long, path: String): FileCardInfo? {
    val file = WorkspaceFiles.resolve(chatId, path)
    if (file == null || !file.isFile) return null
    val name = file.name
    val sniff = FileTypes.sniff(file)
    val byName = FileTypes.kind(name)
    val kind = when {
        sniff.kind == SniffKind.IMAGE -> FileKind.IMAGE
        byName == FileKind.GENERIC && sniff.kind == SniffKind.TEXT -> FileKind.TEXT
        else -> byName
    }
    return FileCardInfo(name, file.length(), kind)
}

/** Same footprint and look as a file card, while present_files is still running. */
@Composable
internal fun FileSkeletonCard(path: String) {
    val colors = KnoxTheme.colors
    val name = path.substringAfterLast('/').ifBlank { path }
    val ext = FileTypes.extension(name).uppercase(Locale.US)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(16.dp))
            .padding(12.dp)
            .semantics {
                liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
                contentDescription = "Preparing file $name"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(colors.settingsCard),
            contentAlignment = Alignment.Center,
        ) {
            FileIcon(name = name, isDirectory = false, expanded = false, size = 26.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            ShimmerText(
                text = middleEllipsis(name, 26),
                style = KnoxTheme.typography.body,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(2.dp))
            ShimmerText(
                text = if (ext.isBlank()) "File" else "$ext · …",
                style = KnoxTheme.typography.small,
                color = colors.textSecondary,
            )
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

internal fun middleEllipsis(name: String, max: Int = 34): String {
    if (name.length <= max) return name
    val head = (max - 1) / 2
    val tail = max - 1 - head
    return name.take(head) + "…" + name.takeLast(tail)
}
