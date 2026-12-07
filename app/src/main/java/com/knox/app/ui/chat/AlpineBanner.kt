package com.knox.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.knox.app.linux.AlpineState
import com.knox.app.ui.components.DiagnosticsCard
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.theme.KnoxTheme

/** Download prompt card shown below the chat top bar until Alpine is ready. */
@Composable
fun AlpineBanner(
    state: AlpineState,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onHide: () -> Unit,
    onReinstall: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(20.dp))
            .padding(16.dp),
    ) {
        KText(
            "Alpine Linux required",
            color = colors.textPrimary,
            style = KnoxTheme.typography.body.copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(6.dp))
        KText(
            "Download about 4 MB so the AI can run commands. Reading and writing files works without it.",
            color = colors.textSecondary,
            style = KnoxTheme.typography.secondary,
        )
        Spacer(Modifier.height(12.dp))

        when (state) {
            is AlpineState.Downloading -> {
                BannerProgress(state.progress)
                Spacer(Modifier.height(6.dp))
                KText(
                    "Downloading ${((state.progress * 100).toInt()).coerceIn(0, 99)}%",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small,
                )
                Spacer(Modifier.height(10.dp))
                KnoxButton("Cancel", onCancel, filled = false)
            }

            AlpineState.Extracting -> {
                KText("Extracting...", color = colors.textSecondary, style = KnoxTheme.typography.small)
                Spacer(Modifier.height(10.dp))
                KnoxButton("Cancel", onCancel, filled = false)
            }

            AlpineState.Verifying -> {
                KText("Verifying...", color = colors.textSecondary, style = KnoxTheme.typography.small)
            }

            is AlpineState.Error -> {
                DiagnosticsCard(summary = state.message, report = state.report)
                Spacer(Modifier.height(10.dp))
                Row {
                    KnoxButton("Retry", onDownload)
                    Spacer(Modifier.width(8.dp))
                    KnoxButton("Reinstall", onReinstall, filled = false)
                    Spacer(Modifier.width(8.dp))
                    KnoxButton("Hide", onHide, filled = false)
                }
            }

            else -> {
                Row {
                    KnoxButton("Download", onDownload)
                    Spacer(Modifier.width(8.dp))
                    KnoxButton("Hide", onHide, filled = false)
                }
            }
        }
    }
}

@Composable
private fun BannerProgress(progress: Float) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(colors.border),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .background(colors.accent),
        )
    }
}
