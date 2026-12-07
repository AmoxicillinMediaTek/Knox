package com.knox.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.knox.app.data.remote.RequestLog
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxBottomSheet
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.util.copyToClipboard
import com.knox.app.util.toast

/** Shows the last request/stream log (in-memory only, no API key). */
@Composable
fun RequestLogSheet(onDismiss: () -> Unit) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    val summary = remember { RequestLog.summary() }
    val details = remember { RequestLog.details() }
    val log = if (summary.isBlank()) "" else summary + details

    KnoxBottomSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KText("Last request log", style = KnoxTheme.typography.title, modifier = Modifier.weight(1f))
                if (log.isNotBlank()) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                context.copyToClipboard(log)
                                context.toast("Copied")
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        KnoxIcon(Icons.Outlined.ContentCopy, "Copy log", Modifier.size(18.dp), colors.textSecondary)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (log.isBlank()) {
                KText("No request yet", color = colors.textSecondary, style = KnoxTheme.typography.body)
            } else {
                KText(
                    summary.trimEnd(),
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.secondary,
                )
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFF1C1C1C))
                        .padding(12.dp),
                ) {
                    SelectionContainer {
                        Column(
                            Modifier
                                .verticalScroll(rememberScrollState())
                                .horizontalScroll(rememberScrollState()),
                        ) {
                            BasicText(
                                text = details.trimStart(),
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = Color(0xFF8E8E93),
                                ),
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}
