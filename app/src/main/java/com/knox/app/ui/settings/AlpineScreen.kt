package com.knox.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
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
import com.knox.app.AppContainer
import com.knox.app.linux.ALPINE_RECOMMENDED_RELEASE
import com.knox.app.linux.ApkPackageManagerStatus
import com.knox.app.linux.AlpineState
import com.knox.app.ui.components.CardContainer
import com.knox.app.ui.components.DiagnosticsCard
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxBottomSheet
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxConfirmDialog
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxIconButton
import com.knox.app.ui.components.KnoxOverlayHost
import com.knox.app.ui.components.KnoxRadio
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.util.copyToClipboard
import com.knox.app.util.toast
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
    var showDelete by remember { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    var showRelease by remember { mutableStateOf(false) }
    var pendingRelease by remember { mutableStateOf<String?>(null) }
    var installedSize by remember { mutableStateOf(0L) }
    val installedRelease = (state as? AlpineState.Ready)?.let { manager.installedRelease() }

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
                    if (installedRelease != null) {
                        StatusLine(
                            "Alpine release",
                            releaseLabel(installedRelease),
                            onClick = { showRelease = true },
                        )
                    }
                    StatusLine(
                        "Package manager (apk)",
                        if (selfTest.shim) "apk (v2 compatibility shim)" else selfTest.status.label,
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
                                "This Alpine release ships apk-tools 3, which cannot publish its " +
                                    "cache files inside proot on some devices. v3.22 uses apk-tools 2.",
                                color = colors.textSecondary,
                                style = KnoxTheme.typography.small,
                            )
                            if (installedRelease != null && installedRelease != ALPINE_RECOMMENDED_RELEASE) {
                                Spacer(Modifier.height(10.dp))
                                KnoxButton(
                                    text = "Switch to v3.22 (recommended)",
                                    onClick = { pendingRelease = ALPINE_RECOMMENDED_RELEASE },
                                    filled = false,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    KnoxOverlayHost(if (showDelete) Unit else null) {
        KnoxConfirmDialog(
            title = "Delete Alpine?",
            message = "The AI will no longer be able to run commands until you download it again.",
            confirmText = "Delete",
            onConfirm = { manager.delete() },
            onDismiss = { showDelete = false },
        )
    }

    KnoxOverlayHost(if (showReport) Unit else null) {
        SelfTestReportSheet(report = selfTest.report, onDismiss = { showReport = false })
    }

    KnoxOverlayHost(
        if (showRelease) installedRelease ?: ALPINE_RECOMMENDED_RELEASE else null,
    ) { installed ->
        ReleaseSheet(
            installed = installed,
            onDismiss = { showRelease = false },
            onSelect = { release ->
                showRelease = false
                if (release != installedRelease) pendingRelease = release
            },
        )
    }

    KnoxOverlayHost(pendingRelease) { target ->
        KnoxConfirmDialog(
            title = "Reinstall Alpine?",
            message = "This reinstalls Alpine. Packages you installed with apk are removed. " +
                "Workspace files are kept.",
            confirmText = "Reinstall",
            onConfirm = { manager.reinstall(target) },
            onDismiss = { pendingRelease = null },
        )
    }
}

@Composable
private fun ReleaseSheet(
    installed: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val colors = KnoxTheme.colors
    KnoxBottomSheet(
        onDismiss = onDismiss,
        surfaceColor = colors.surface,
        borderColor = colors.border,
        cornerRadius = 28.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            KText("Alpine release", style = KnoxTheme.typography.title)
            Spacer(Modifier.height(8.dp))
            ReleaseOptionRow(
                selected = installed == ALPINE_RECOMMENDED_RELEASE,
                title = "v3.22 (recommended)",
                subtitle = "apk-tools 2",
                onClick = { onSelect(ALPINE_RECOMMENDED_RELEASE) },
            )
            ReleaseOptionRow(
                selected = installed != ALPINE_RECOMMENDED_RELEASE,
                title = "Latest stable",
                subtitle = "apk-tools 3. The package manager fails on some devices.",
                onClick = { onSelect("latest-stable") },
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ReleaseOptionRow(
    selected: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KnoxRadio(selected = selected, onClick = onClick)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            KText(title, style = KnoxTheme.typography.row, color = colors.textPrimary)
            Spacer(Modifier.height(2.dp))
            KText(subtitle, style = KnoxTheme.typography.small, color = colors.textSecondary)
        }
    }
}

private fun releaseLabel(release: String): String = when (release) {
    ALPINE_RECOMMENDED_RELEASE -> "$release (recommended)"
    "latest-stable" -> "Latest stable"
    else -> release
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
    onClick: (() -> Unit)? = null,
) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .then(onClick?.let { action -> Modifier.clickable { action() } } ?: Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
        if (onClick != null) {
            Spacer(Modifier.width(6.dp))
            KnoxIcon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), colors.textSecondary)
        }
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
