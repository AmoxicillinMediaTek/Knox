package com.knox.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.knox.app.AppContainer
import com.knox.app.linux.ApkPackageManagerStatus
import com.knox.app.linux.ApkSelfTestResult
import com.knox.app.linux.AlpineState
import com.knox.app.ui.components.CardContainer
import com.knox.app.ui.components.DiagnosticsCard
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxBottomSheet
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxConfirmDialog
import com.knox.app.ui.components.KnoxIconButton
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.util.copyToClipboard
import com.knox.app.util.toast
import com.knox.app.vm.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

fun alpineSettingsValue(state: AlpineState): String = when (state) {
    is AlpineState.Ready -> "Ready"
    is AlpineState.Downloading, AlpineState.Extracting, AlpineState.Verifying -> "Installing..."
    is AlpineState.Error -> "Error"
    else -> "Not installed"
}

@Composable
fun AlpineScreen(container: AppContainer, onBack: () -> Unit) {
    val colors = KnoxTheme.colors
    val manager = container.alpineManager
    val state by manager.state.collectAsStateWithLifecycle()
    val selfTest by manager.selfTest.collectAsStateWithLifecycle()
    val viewModel: SettingsViewModel = viewModel(factory = container.settingsViewModelFactory)
    var showDelete by remember { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    var installedSize by remember { mutableStateOf(0L) }

    LaunchedEffect(state) {
        installedSize = withContext(Dispatchers.IO) { manager.installedSizeBytes() }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.settingsBackground)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        SettingsTopBar("Linux (Alpine)", onBack)
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CardContainer {
                Column(Modifier.padding(18.dp)) {
                    StatusLine("Status", alpineSettingsValue(state), accent = true)
                    StatusLine("Version", (state as? AlpineState.Ready)?.version ?: "-")
                    StatusLine("Architecture", (state as? AlpineState.Ready)?.arch ?: "-")
                    StatusLine(
                        "Package manager (apk)",
                        selfTest.status.label,
                        accent = selfTest.status == ApkPackageManagerStatus.WORKING,
                        danger = selfTest.status == ApkPackageManagerStatus.NOT_WORKING,
                    )
                    StatusLine("apk version", selfTest.apkVersion.ifBlank { "-" })
                    StatusLine("Installed size", humanSize(installedSize))
                }
            }

            when (val current = state) {
                is AlpineState.Downloading -> CardContainer {
                    Column(Modifier.padding(18.dp)) {
                        KText("Downloading", style = KnoxTheme.typography.row)
                        Spacer(Modifier.height(10.dp))
                        AlpineProgress(current.progress)
                        Spacer(Modifier.height(6.dp))
                        KText(
                            "${((current.progress * 100).toInt()).coerceIn(0, 99)}%",
                            color = colors.textSecondary,
                            style = KnoxTheme.typography.small,
                        )
                        Spacer(Modifier.height(12.dp))
                        KnoxButton("Cancel", { manager.cancel() }, filled = false)
                    }
                }

                AlpineState.Extracting -> CardContainer {
                    Column(Modifier.padding(18.dp)) {
                        KText("Extracting...", style = KnoxTheme.typography.row)
                        Spacer(Modifier.height(12.dp))
                        KnoxButton("Cancel", { manager.cancel() }, filled = false)
                    }
                }

                AlpineState.Verifying -> CardContainer {
                    KText("Verifying...", style = KnoxTheme.typography.row, modifier = Modifier.padding(18.dp))
                }

                is AlpineState.Error -> CardContainer {
                    Column(Modifier.padding(18.dp)) {
                        KText("Install failed", color = colors.danger, style = KnoxTheme.typography.row)
                        Spacer(Modifier.height(8.dp))
                        DiagnosticsCard(summary = current.message, report = current.report)
                        Spacer(Modifier.height(14.dp))
                        Row {
                            KnoxButton("Retry", { manager.install() })
                            Spacer(Modifier.width(8.dp))
                            KnoxButton("Reinstall", { manager.reinstall() }, filled = false)
                            Spacer(Modifier.width(8.dp))
                            KnoxButton("Delete", { showDelete = true }, filled = false, danger = true)
                        }
                    }
                }

                is AlpineState.Ready -> CardContainer {
                    Column(Modifier.padding(18.dp)) {
                        KText(
                            "Alpine ${current.version} (${current.arch}) is installed.",
                            style = KnoxTheme.typography.body,
                        )
                        Spacer(Modifier.height(14.dp))
                        Row {
                            KnoxButton("Reinstall", { manager.reinstall() })
                            Spacer(Modifier.width(8.dp))
                            KnoxButton("Delete", { showDelete = true }, filled = false, danger = true)
                        }
                    }
                }

                else -> CardContainer {
                    Column(Modifier.padding(18.dp)) {
                        KText(
                            "Download about 4 MB so the AI can run commands.",
                            color = colors.textSecondary,
                            style = KnoxTheme.typography.secondary,
                        )
                        Spacer(Modifier.height(14.dp))
                        KnoxButton("Download", { manager.install() })
                    }
                }
            }

            if (state is AlpineState.Ready) {
                CardContainer {
                    Column(Modifier.padding(18.dp)) {
                        KText("Package manager test", style = KnoxTheme.typography.row)
                        Spacer(Modifier.height(6.dp))
                        KText(
                            "Checks whether apk can download package indexes on this device.",
                            color = colors.textSecondary,
                            style = KnoxTheme.typography.secondary,
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            KnoxButton(
                                text = if (selfTest.status == ApkPackageManagerStatus.TESTING) {
                                    "Testing…"
                                } else {
                                    "Run self-test"
                                },
                                onClick = { manager.runSelfTest() },
                                enabled = selfTest.status != ApkPackageManagerStatus.TESTING,
                            )
                            Spacer(Modifier.width(8.dp))
                            KnoxButton(
                                "View report",
                                { showReport = true },
                                filled = false,
                                enabled = selfTest.report.isNotBlank(),
                            )
                        }
                        if (selfTest.status == ApkPackageManagerStatus.TESTING) {
                            Spacer(Modifier.height(10.dp))
                            KText(
                                "This can take a few minutes. You can leave this page.",
                                color = colors.textSecondary,
                                style = KnoxTheme.typography.small,
                            )
                        }
                        if (selfTest.status == ApkPackageManagerStatus.NOT_WORKING) {
                            Spacer(Modifier.height(12.dp))
                            KText(
                                "apk-tools 3 cannot publish its cache files inside proot. " +
                                    "Alpine v3.22 uses apk-tools 2 and works on most devices.",
                                color = colors.textSecondary,
                                style = KnoxTheme.typography.small,
                            )
                            Spacer(Modifier.height(10.dp))
                            KnoxButton(
                                text = "Try an older Alpine (v3.22, apk-tools 2)",
                                onClick = { manager.reinstall("v3.22") },
                                filled = false,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDelete) {
        KnoxConfirmDialog(
            title = "Delete Alpine?",
            message = "The AI will no longer be able to run commands until you download it again.",
            confirmText = "Delete",
            onConfirm = { manager.delete() },
            onDismiss = { showDelete = false },
        )
    }

    if (showReport) {
        SelfTestReportSheet(report = selfTest.report, onDismiss = { showReport = false })
    }
}

@Composable
private fun SelfTestReportSheet(report: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val colors = KnoxTheme.colors
    val shown = report.take(20_000)
    KnoxBottomSheet(
        onDismiss = onDismiss,
        surfaceColor = colors.surface,
        borderColor = colors.border,
        cornerRadius = 28.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                KText("Self-test report", style = KnoxTheme.typography.title, modifier = Modifier.weight(1f))
                KnoxIconButton(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = "Copy report",
                    onClick = {
                        context.copyToClipboard(shown)
                        context.toast("Copied")
                    },
                    tint = colors.textPrimary,
                    size = 40.dp,
                    iconSize = 20.dp,
                )
            }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF1C1C1C))
                    .horizontalScroll(rememberScrollState())
                    .padding(14.dp),
            ) {
                Box(Modifier.verticalScroll(rememberScrollState())) {
                    SelectionContainer {
                        KText(
                            shown.ifBlank { "No report yet." },
                            color = Color(0xFFEDEDED),
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                            ),
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun StatusLine(
    label: String,
    value: String,
    accent: Boolean = false,
    danger: Boolean = false,
) {
    val colors = KnoxTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        KText(label, color = colors.textSecondary, style = KnoxTheme.typography.secondary, modifier = Modifier.weight(1f))
        KText(
            value,
            color = when {
                danger -> colors.danger
                accent -> colors.accent
                else -> colors.textPrimary
            },
            style = KnoxTheme.typography.secondary,
            maxLines = 2,
        )
    }
}

@Composable
private fun AlpineProgress(progress: Float) {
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

private fun humanSize(bytes: Long): String = when {
    bytes <= 0L -> "-"
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}
