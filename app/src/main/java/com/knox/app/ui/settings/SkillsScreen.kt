package com.knox.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MenuBook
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.knox.app.AppContainer
import com.knox.app.skills.DiscoveredSkill
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxBottomSheet
import com.knox.app.ui.components.KnoxButton
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxOverlayHost
import com.knox.app.ui.components.KnoxSpinner
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp
import com.knox.app.vm.SkillFindState
import com.knox.app.vm.SkillsViewModel

/** The color of the input fields of the skills page. */
private val FIELD_FILL = Color(0xFF1C1C1C)
private val FIELD_BORDER = Color(0xFF333333)

/**
 * The skills page: a repository can be added and the installed skills are
 * listed below it.
 */
@Composable
fun SkillsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenInstalled: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val viewModel: SkillsViewModel = viewModel(factory = container.skillsViewModelFactory)
    val installed by viewModel.installed.collectAsStateWithLifecycle()
    val findState by viewModel.findState.collectAsStateWithLifecycle()

    var input by remember { mutableStateOf("") }
    var showReview by remember { mutableStateOf(false) }

    val error = (findState as? SkillFindState.Error)?.message
    val success = (findState as? SkillFindState.Done)?.let { "Added ${it.count} skills" }

    // The review sheet opens when the repository was downloaded; a failed
    // download is shown under the field instead.
    LaunchedEffect(findState) {
        when (findState) {
            is SkillFindState.Review -> showReview = true
            is SkillFindState.Done -> showReview = false
            else -> Unit
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.settingsBackground),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            SettingsTopBar("Skills", onBack)
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.settingsCard)
                        .padding(18.dp),
                ) {
                    KText(
                        "Repository",
                        color = colors.textPrimary,
                        style = KnoxTheme.typography.row.copy(
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    Spacer(Modifier.height(12.dp))
                    RepositoryField(
                        value = input,
                        onValueChange = {
                            input = it
                            if (error != null) viewModel.dismiss()
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    KText(
                        "Same format as `npx skills add owner/repo`. A GitHub link works too. " +
                            "Public repositories only.",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                    )
                    if (error != null) {
                        Spacer(Modifier.height(8.dp))
                        KText(
                            error,
                            color = colors.danger,
                            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    val working = findState is SkillFindState.Working
                    KnoxButton(
                        text = if (working) "Downloading..." else "Find skills",
                        onClick = { viewModel.find(input) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        enabled = input.isNotBlank() && !working,
                        cornerRadius = 20.dp,
                    )
                    if (working) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            KnoxSpinner(size = 14.dp, color = colors.textSecondary)
                            Spacer(Modifier.width(8.dp))
                            KText(
                                "Downloading...",
                                color = colors.textSecondary,
                                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                            )
                            Spacer(Modifier.width(12.dp))
                            KText(
                                "Cancel",
                                color = colors.accent,
                                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                                modifier = Modifier.clickable {
                                    viewModel.cancelFind()
                                    showReview = false
                                },
                            )
                        }
                    }
                    if (success != null) {
                        Spacer(Modifier.height(10.dp))
                        KText(
                            success,
                            color = colors.textSecondary,
                            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                        )
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.settingsCard)
                        .clickable { onOpenInstalled() }
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            KText(
                                "${installed.size}",
                                color = colors.textPrimary,
                                style = KnoxTheme.typography.title.copy(
                                    fontSize = 32.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                            )
                            Spacer(Modifier.width(8.dp))
                            KText(
                                "installed",
                                color = colors.textPrimary,
                                style = KnoxTheme.typography.body.copy(fontSize = 16.sp),
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        KText(
                            "${installed.count { it.enabled }} enabled",
                            color = colors.textSecondary,
                            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(14f)),
                        )
                    }
                    KnoxIcon(
                        Icons.Outlined.ChevronRight,
                        "Open the installed skills",
                        Modifier.size(22.dp),
                        colors.textSecondary,
                    )
                }
            }
        }
    }

    KnoxOverlayHost(showReview) { open ->
        if (open) {
            SkillReviewSheet(
                viewModel = viewModel,
                onDismiss = {
                    viewModel.dismiss()
                    showReview = false
                },
            )
        }
    }
}

/** The single line field of the repository. */
@Composable
private fun RepositoryField(
    value: String,
    onValueChange: (String) -> Unit,
) {
    val colors = KnoxTheme.colors
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(shape)
            .background(FIELD_FILL)
            .border(1.dp, FIELD_BORDER, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                KText(
                    "owner/repo",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.body,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = KnoxTheme.typography.body.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) {
            KnoxIcon(
                Icons.Outlined.Close,
                "Clear",
                Modifier
                    .size(20.dp)
                    .clickable { onValueChange("") },
                colors.textSecondary,
            )
        }
    }
}

/**
 * The review sheet: the skills of the repository, their selection and the
 * preview of one skill.
 */
@Composable
private fun SkillReviewSheet(
    viewModel: SkillsViewModel,
    onDismiss: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val state by viewModel.findState.collectAsStateWithLifecycle()
    val review = state as? SkillFindState.Review
    var preview by remember { mutableStateOf<DiscoveredSkill?>(null) }

    BackHandler {
        if (preview != null) preview = null else onDismiss()
    }

    KnoxBottomSheet(onDismiss = { if (preview != null) preview = null else onDismiss() }) {
        val shown = preview
        if (shown != null) {
            SkillPreviewPage(
                skill = shown,
                text = viewModel.previewText(shown),
                onBack = { preview = null },
            )
            return@KnoxBottomSheet
        }
        if (review == null) {
            // The download failed or was cancelled.
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
            ) {
                val message = (state as? SkillFindState.Error)?.message
                if (message != null) {
                    KText(
                        message,
                        color = colors.danger,
                        style = KnoxTheme.typography.body,
                    )
                }
                Spacer(Modifier.height(16.dp))
                KnoxButton(
                    "Close",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            return@KnoxBottomSheet
        }

        val installing = state is SkillFindState.Installing
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .padding(horizontal = 20.dp),
        ) {
            KText(
                "${review.source.label}${review.source.ref?.let { " · $it" } ?: ""}",
                color = colors.textPrimary,
                style = KnoxTheme.typography.title.copy(fontSize = 18.sp),
                maxLines = 1,
            )
            Spacer(Modifier.height(4.dp))
            KText(
                "${review.skills.size} skills found",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
            )
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .padding(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                KnoxIcon(
                    Icons.Outlined.WarningAmber,
                    null,
                    Modifier.size(18.dp),
                    colors.textSecondary,
                )
                Spacer(Modifier.width(10.dp))
                KText(
                    "Skills are instructions the AI follows. Some include scripts it can run in " +
                        "its sandbox. Only add skills from sources you trust.",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                KText(
                    "${review.selected.size} of ${review.skills.size} selected",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                    modifier = Modifier.weight(1f),
                )
                KText(
                    "Select all",
                    color = colors.accent,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                    modifier = Modifier
                        .clickable { viewModel.selectAll() }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
                KText(
                    "Clear",
                    color = colors.accent,
                    style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                    modifier = Modifier
                        .clickable { viewModel.clearSelection() }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                review.skills.forEach { skill ->
                    SkillReviewRow(
                        skill = skill,
                        checked = skill.name in review.selected,
                        onToggle = { viewModel.toggle(skill.name) },
                        onPreview = { preview = skill },
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            KnoxButton(
                text = if (installing) "Adding..." else "Add ${review.selected.size} skills",
                onClick = { viewModel.install() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                enabled = review.selected.isNotEmpty() && !installing,
                cornerRadius = 20.dp,
            )
            Spacer(Modifier.height(20.dp))
        }
    }
}

/** One skill of the review list. */
@Composable
private fun SkillReviewRow(
    skill: DiscoveredSkill,
    checked: Boolean,
    onToggle: () -> Unit,
    onPreview: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .clickable { onToggle() }
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (checked) colors.accent else Color.Transparent)
                    .border(
                        1.dp,
                        if (checked) colors.accent else colors.border,
                        RoundedCornerShape(6.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    KnoxIcon(
                        Icons.Outlined.Check,
                        null,
                        Modifier.size(14.dp),
                        Color.White,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            KText(
                skill.name,
                color = colors.textPrimary,
                style = KnoxTheme.typography.row.copy(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                ),
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            KText(
                "Preview",
                color = colors.accent,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(13f)),
                modifier = Modifier
                    .clickable { onPreview() }
                    .padding(horizontal = 4.dp),
            )
        }
        if (skill.description.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            KText(
                skill.description,
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(14f)),
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (skill.hasScripts) {
                SkillChip("Scripts")
                Spacer(Modifier.width(6.dp))
            }
            SkillChip(formatSize(skill.sizeBytes))
        }
        if (skill.tooLarge) {
            Spacer(Modifier.height(6.dp))
            KText(
                "Too large",
                color = colors.danger,
                style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
            )
        }
    }
}

/** A small gray chip. */
@Composable
private fun SkillChip(text: String) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.border)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        KText(
            text,
            color = colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
        )
    }
}

/** The preview of one skill. */
@Composable
private fun SkillPreviewPage(
    skill: DiscoveredSkill,
    text: String,
    onBack: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 620.dp)
            .padding(horizontal = 20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KText(
                "‹",
                color = colors.accent,
                style = KnoxTheme.typography.title.copy(fontSize = 22.sp),
                modifier = Modifier
                    .clickable { onBack() }
                    .padding(end = 10.dp),
            )
            KText(
                skill.name,
                color = colors.textPrimary,
                style = KnoxTheme.typography.title.copy(fontSize = 18.sp),
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(12.dp))
        KText(
            "SKILL.md",
            color = colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontSize = scaledSp(12f)),
        )
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 380.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(FIELD_FILL)
                .padding(12.dp),
        ) {
            androidx.compose.foundation.text.BasicText(
                text = text,
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = scaledSp(12f),
                    color = colors.textPrimary,
                ),
            )
        }
        Spacer(Modifier.height(20.dp))
    }
}

/** A size in a short form. */
private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "${bytes / (1024 * 1024)} MB"
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}
