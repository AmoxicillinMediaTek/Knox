package com.knox.app.ui.chat

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxSpinner
import com.knox.app.ui.components.LoadingRow
import com.knox.app.ui.components.ShimmerText
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import com.knox.app.vm.LiveToolUi
import com.knox.app.vm.TurnActivity
import com.knox.app.vm.liveHost
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * The turn's single live region below the message list. It shows exactly one
 * kind of indicator: the connecting row, in-memory tool rows, or the quiet
 * stall hint. Stored running rows take over as soon as they exist, because the
 * caller filters out live tools that already have a matching stored step.
 */
@Composable
internal fun TurnActivitySection(
    activity: TurnActivity,
    liveTools: List<LiveToolUi>,
    stalled: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        when (activity) {
            is TurnActivity.Connecting -> LoadingRow(activity.label)
            is TurnActivity.PreparingTool,
            is TurnActivity.RunningTool,
            TurnActivity.Idle -> Unit
        }
        if (liveTools.isNotEmpty()) {
            liveTools.forEachIndexed { index, tool ->
                if (index > 0) Spacer(Modifier.height(6.dp))
                LiveToolRow(tool)
            }
        }
        if (stalled && activity is TurnActivity.Idle && liveTools.isEmpty()) {
            LoadingRow()
        }
    }
}

@Composable
private fun LiveToolRow(tool: LiveToolUi) {
    val colors = KnoxTheme.colors
    val elapsed by produceState(
        initialValue = -1L,
        tool.running,
        tool.startedAt,
    ) {
        if (!tool.running || tool.startedAt <= 0L) {
            value = -1L
            return@produceState
        }
        while (true) {
            value = ((SystemClock.elapsedRealtime() - tool.startedAt) / 1_000L)
            delay(250L)
        }
    }
    val preview = tool.preview.replace('\n', ' ').trim().take(300)
    val path = tool.path?.let { if (it.length > 64) "…" + it.takeLast(63) else it }
    val label = when {
        tool.cancelled -> "Cancelled"
        tool.preparing -> when (tool.name) {
            "bash" -> "Preparing command..."
            "write", "edit" -> if (path != null) "Writing/Editing $path..." else "Writing/Editing..."
            "read" -> if (path != null) "Reading $path..." else "Reading ..."
            "web_search" -> "Preparing search..."
            "web_fetch" -> "Preparing fetch..."
            "present_files" -> "Preparing files..."
            else -> "Preparing ${tool.displayName}..."
        }
        else -> when (tool.name) {
            "bash" -> if (preview.isNotBlank()) "Running: ${preview.take(80)}" else "Running command"
            "web_search" -> if (preview.isNotBlank()) "Searching: ${preview.take(80)}" else "Searching the web"
            "web_fetch" -> liveHost(preview).takeIf { it.isNotBlank() }
                ?.let { "Fetching: $it" } ?: "Fetching page"
            "write", "edit" -> if (path != null) "Writing/Editing $path" else "Writing/Editing file"
            "read" -> if (path != null) "Reading $path" else "Reading file"
            "present_files" -> "Presenting files"
            else -> "Running ${tool.displayName}"
        }
    }
    val description = buildString {
        append(label)
        if (tool.running && elapsed >= 2L) append(", $elapsed seconds")
        if (tool.cancelled) append(". Stopped")
    }
    Column(
        Modifier
            .fillMaxWidth()
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = description
            },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 24.dp)
                .padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KnoxIcon(toolIcon(tool.name), null, Modifier.size(18.dp), colors.textSecondary)
            Spacer(Modifier.width(8.dp))
            if (tool.preparing) {
                ShimmerText(
                    text = label,
                    style = KnoxTheme.typography.secondary,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
            } else {
                KText(
                    label,
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (tool.running && elapsed >= 2L) {
                Spacer(Modifier.width(6.dp))
                KText(
                    "${elapsed}s",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                )
            }
            Spacer(Modifier.width(6.dp))
            if (tool.cancelled) {
                KnoxIcon(Icons.Outlined.Stop, "Cancelled", Modifier.size(16.dp), colors.textSecondary)
            } else {
                KnoxSpinner(size = 14.dp, color = colors.textSecondary)
            }
        }
        if (!tool.cancelled) {
            val inlinePreview = if (
                tool.name == "write" || tool.name == "edit" || tool.name == "read" ||
                tool.name == "present_files"
            ) {
                ""
            } else {
                preview
            }
            if (inlinePreview.isNotBlank()) {
                KText(
                    inlinePreview,
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 26.dp),
                )
            }
            if (tool.argChars > 0 &&
                (tool.name == "write" || tool.name == "edit" || tool.name == "read" ||
                    tool.name == "present_files")
            ) {
                KText(
                    formatArgumentSize(tool.argChars),
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(11f)),
                    modifier = Modifier.padding(start = 26.dp, top = 2.dp),
                )
            }
        }
        if (tool.skeletonPaths.isNotEmpty() && !tool.cancelled) {
            Spacer(Modifier.height(6.dp))
            tool.skeletonPaths.forEachIndexed { index, path ->
                if (index > 0) Spacer(Modifier.height(6.dp))
                FileSkeletonCard(path)
            }
        }
    }
}

private fun toolIcon(name: String): ImageVector = when (name) {
    "bash" -> Icons.Outlined.Terminal
    "web_search" -> Icons.Outlined.Search
    "web_fetch" -> Icons.Outlined.Public
    else -> Icons.Outlined.Description
}

private fun formatArgumentSize(chars: Int): String = when {
    chars < 1024 -> "$chars B"
    chars < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", chars / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", chars / (1024.0 * 1024.0))
}
