package com.knox.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.util.copyToClipboard
import com.knox.app.util.toast

/**
 * Summary + monospace diagnostics block (copyable), with the full report in a
 * shared inset-safe bottom sheet.
 */
@Composable
fun DiagnosticsCard(summary: String, report: String, modifier: Modifier = Modifier) {
    val colors = KnoxTheme.colors
    val context = LocalContext.current
    var showFull by remember { mutableStateOf(false) }

    Column(modifier.fillMaxWidth()) {
        KText(summary, color = colors.danger, style = KnoxTheme.typography.small)
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 160.dp)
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
                    BasicText(text = report, style = monoStyle(), softWrap = false)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KnoxButton("View full", { showFull = true }, filled = false)
            KnoxButton(
                "Copy",
                onClick = {
                    context.copyToClipboard(report)
                    context.toast("Copied")
                },
                filled = false,
            )
        }
    }

    KnoxOverlayHost(if (showFull) Unit else null) {
        KnoxBottomSheet(onDismiss = { showFull = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KText("Diagnostics", style = KnoxTheme.typography.title, modifier = Modifier.weight(1f))
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                context.copyToClipboard(report)
                                context.toast("Copied")
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        KnoxIcon(Icons.Outlined.ContentCopy, "Copy diagnostics", Modifier.size(18.dp), colors.textSecondary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                KText(summary, color = colors.danger, style = KnoxTheme.typography.small)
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
                            BasicText(text = report, style = monoStyle(), softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

private fun monoStyle() = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 12.sp,
    color = Color(0xFF8E8E93),
)
