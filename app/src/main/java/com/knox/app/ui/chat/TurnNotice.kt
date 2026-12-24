package com.knox.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.knox.app.data.db.MessageEntity
import com.knox.app.data.db.MessageListRow
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxAccordion
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import com.knox.app.util.copyToClipboard
import com.knox.app.util.toast

enum class TurnNoticeSeverity { ERROR, NOTICE }

data class TurnNoticeData(
    val severity: TurnNoticeSeverity,
    val title: String,
    val message: String = "",
    val details: String? = null,
    /** A user Stop notice: stop icon and a quieter second line. */
    val interrupted: Boolean = false,
)

/** Builds the inline notice for a stored assistant/compaction row. */
fun MessageEntity.turnNotice(): TurnNoticeData? =
    buildTurnNotice(errorKind, errorDetails, errorMessage)

fun MessageListRow.turnNotice(): TurnNoticeData? =
    buildTurnNotice(errorKind, errorDetails, errorMessage)

private fun buildTurnNotice(
    errorKind: String?,
    errorDetails: String?,
    errorMessage: String?,
): TurnNoticeData? {
    val kind = errorKind ?: return null
    // A dropped connection stores details; a user Stop does not.
    val interrupted = kind == "interrupted" && errorDetails.isNullOrBlank()
    val severity = when {
        interrupted -> TurnNoticeSeverity.NOTICE
        kind in setOf("max_tokens", "round_cap", "tool_args", "tools_unsupported", "tools_disabled") ->
            TurnNoticeSeverity.NOTICE
        else -> TurnNoticeSeverity.ERROR
    }
    val title = when {
        interrupted -> "You interrupted this response."
        else -> when (kind) {
        "http_401", "http_403" -> "Invalid API key or no access (HTTP 401)"
        "http_404" -> "Model or endpoint not found (HTTP 404)"
        "http_429" -> "Rate limit or quota reached (HTTP 429)"
        "http_400" -> "The provider rejected the request (HTTP 400)"
        "http_500" -> "The provider had a server error (HTTP 5xx)"
        "network" -> {
            val host = errorDetails
                ?.lineSequence()
                ?.firstOrNull { it.startsWith("Host: ") }
                ?.removePrefix("Host: ")
                ?.trim()
                ?.takeIf { it.isNotBlank() && it != "(unknown)" }
            if (host != null) {
                "Can't reach $host. Check your connection."
            } else {
                "Can't reach the provider. Check your connection."
            }
        }

        "timeout" -> "The request timed out."
        "interrupted" -> "The connection was interrupted."
        "empty" -> "The model returned an empty response."
        "tool_failed" -> "A tool call failed."
        "compact_failed" -> "Could not compact the context."
        "max_tokens" ->
            "Response was cut off (max tokens). Increase Max tokens in Settings > Personalization."
        // Only old messages still have this notice: the round limit is gone.
        "round_cap" -> "Stopped after 20 tool rounds."
        "tool_args" ->
            "The model sent tool calls without arguments. See Settings > Data controls > Last request log."
        "tools_unsupported" -> "This model doesn't support tools."
        "tools_disabled" ->
            "This model isn't instruction-tuned, so tools are off. Change this in Model Settings > Model Options."
        "local_load" -> "The model couldn't be loaded"
        "upload_failed" -> "The files could not be saved."
        "ended_unexpectedly" -> "The response ended unexpectedly."
        else -> if (kind.startsWith("context_overflow")) {
            val tokens = kind.substringAfter(':', "").takeIf { it.isNotBlank() }
            "The conversation is longer than this model's context" +
                (tokens?.let { " ($it tokens)" } ?: "") + "."
        } else {
            "The request failed."
        }
        }
    }
    return TurnNoticeData(
        severity = severity,
        title = title,
        message = errorMessage.orEmpty(),
        details = errorDetails?.takeIf { it.isNotBlank() },
        interrupted = interrupted,
    )
}

/**
 * Inline block shown inside an AI turn. ERROR is a bordered red card, NOTICE
 * is the quiet gray note used for tool-loop information.
 */
@Composable
fun TurnNotice(
    severity: TurnNoticeSeverity,
    title: String,
    message: String,
    details: String?,
    modifier: Modifier = Modifier,
    interrupted: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = KnoxTheme.colors
    if (severity == TurnNoticeSeverity.NOTICE) {
        Column(modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KnoxIcon(
                    if (interrupted) Icons.Outlined.Stop else Icons.Outlined.Info,
                    null,
                    Modifier.size(if (interrupted) 14.dp else 16.dp),
                    colors.noticeText,
                )
                Spacer(Modifier.width(6.dp))
                KText(
                    title,
                    color = colors.noticeText,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(14f)),
                    modifier = Modifier.weight(1f),
                )
            }
            if (message.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                KText(
                    message,
                    color = colors.noticeText,
                    style = KnoxTheme.typography.small.copy(
                        fontSize = scaledSp(if (interrupted) 13f else 14f),
                    ),
                )
            }
            if (!details.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                NoticeDetails(details)
            }
        }
        return
    }

    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.errorSurface)
            .border(1.dp, colors.errorBorder.copy(alpha = 0.4f), shape)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KnoxIcon(Icons.Outlined.WarningAmber, null, Modifier.size(20.dp), colors.errorBorder)
            Spacer(Modifier.width(8.dp))
            KText(
                title,
                color = colors.errorTitle,
                style = KnotNoticeTitleStyle(),
            )
        }
        if (message.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            androidx.compose.foundation.text.selection.SelectionContainer {
                KText(
                    message,
                    color = colors.errorBody,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(14f)),
                )
            }
        }
        if (!details.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            NoticeDetails(details)
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            actions()
        }
    }
}

@Composable
private fun KnotNoticeTitleStyle(): TextStyle = KnoxTheme.typography.body.copy(
    fontSize = scaledSp(16f),
    fontWeight = FontWeight.Bold,
    color = KnoxTheme.colors.errorTitle,
)

@Composable
fun TurnNoticeAction(text: String, onClick: () -> Unit) {
    val colors = KnoxTheme.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .height(40.dp)
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.border, shape)
            .clickable { onClick() }
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        KText(
            text,
            color = colors.textPrimary,
            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(14f), fontWeight = FontWeight.Bold),
        )
    }
}

@Composable
private fun NoticeDetails(details: String) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    KnoxAccordion(
        expanded = expanded,
        onToggle = { expanded = !expanded },
        header = {
            KText(
                "Details",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.detailBackground),
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(max = 200.dp)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                BasicText(
                    text = details,
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = scaledSp(12f),
                        color = colors.textSecondary,
                    ),
                    softWrap = false,
                )
            }
            Box(
                Modifier
                    .padding(6.dp)
                    .size(32.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable {
                        context.copyToClipboard(details)
                        context.toast("Copied")
                    },
                contentAlignment = Alignment.Center,
            ) {
                KnoxIcon(
                    Icons.Outlined.ContentCopy,
                    "Copy details",
                    Modifier.size(18.dp),
                    colors.textSecondary,
                )
            }
        }
    }
}

/** Fades an interruption notice in over 150 ms. */
@Composable
fun FadeInTurnNotice(
    notice: TurnNoticeData,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    AnimatedVisibility(visible = shown, enter = fadeIn(tween(150)), modifier = modifier) {
        TurnNotice(
            severity = notice.severity,
            title = notice.title,
            message = notice.message,
            details = notice.details,
            interrupted = notice.interrupted,
            actions = actions,
        )
    }
}
