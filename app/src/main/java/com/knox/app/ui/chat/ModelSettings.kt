package com.knox.app.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.knox.app.data.context.ContextEstimator
import com.knox.app.data.context.ContextUsage
import com.knox.app.data.db.LocalModelEntity
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.db.ProviderEntity
import com.knox.app.data.local.ToolsPolicy
import com.knox.app.data.prefs.AppSettings
import com.knox.app.data.prefs.ModelEffort
import com.knox.app.data.prefs.ModelSetting
import com.knox.app.data.prefs.ThinkingMode
import com.knox.app.data.prefs.ToolsMode
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxBottomSheet
import com.knox.app.ui.components.KnoxDialog
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxIconButton
import com.knox.app.ui.components.KnoxInputField
import com.knox.app.ui.components.KnoxOverlayHost
import com.knox.app.ui.theme.KnoxTheme
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val PAGE_MAIN = 0
private const val PAGE_MODELS = 1
private const val PAGE_OPTIONS = 2
private const val PAGE_CONTEXT = 3

/** Full model settings: context use, reasoning effort and capabilities. */
@Composable
fun ModelSettingsSheet(
    models: List<ModelEntity>,
    localModels: List<LocalModelEntity>,
    providers: List<ProviderEntity>,
    thirdPartyEnabled: Boolean,
    activeProviderId: Long,
    activeModelId: String,
    effort: ModelEffort,
    thinking: ThinkingMode,
    tools: ToolsMode,
    contextUsage: ContextUsage?,
    contextOverride: Int?,
    compactHint: String?,
    onSelectModel: (Long, String) -> Unit,
    onSelectLocal: (LocalModelEntity) -> Unit,
    onRemoveCustom: (Long) -> Unit,
    onUseModelId: (Long, String) -> Unit,
    onEffortChange: (ModelEffort) -> Unit,
    onThinkingChange: (ThinkingMode) -> Unit,
    onToolsChange: (ToolsMode) -> Unit,
    onContextOverride: (Int?) -> Unit,
    onCompact: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = KnoxTheme.colors
    var page by remember { mutableIntStateOf(PAGE_MAIN) }

    val activeLocal = localModels.firstOrNull {
        activeProviderId == AppSettings.LOCAL_PROVIDER_ID && it.id == activeModelId
    }
    val activeModel = models.firstOrNull {
        it.providerId == activeProviderId && it.modelId == activeModelId
    }
    val activeProvider = providers.firstOrNull { it.id == activeProviderId }

    KnoxBottomSheet(
        onDismiss = onDismiss,
        surfaceColor = colors.modelSheetSurface,
        borderColor = colors.modelSheetBorder,
        cornerRadius = 44.dp,
        handleColor = colors.modelSheetHandle,
        handleWidth = 32.dp,
        handleHeight = 4.dp,
    ) {
        BackHandler {
            if (page == PAGE_MAIN) onDismiss() else page = PAGE_MAIN
        }

        AnimatedContent(
            targetState = page,
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
            transitionSpec = {
                val forward = targetState > initialState
                val direction = if (forward) 1 else -1
                (slideInHorizontally(tween(200)) { width -> direction * width / 4 } + fadeIn(tween(200))) togetherWith
                    (slideOutHorizontally(tween(200)) { width -> -direction * width / 4 } + fadeOut(tween(200)))
            },
            label = "modelSettings",
        ) { target ->
            when (target) {
                PAGE_MODELS -> ModelsPage(
                    models = models,
                    localModels = localModels,
                    providers = providers,
                    thirdPartyEnabled = thirdPartyEnabled,
                    activeProviderId = activeProviderId,
                    activeModelId = activeModelId,
                    onBack = { page = PAGE_MAIN },
                    onSelect = { providerId, modelId ->
                        onSelectModel(providerId, modelId)
                        page = PAGE_MAIN
                    },
                    onSelectLocal = { model ->
                        onSelectLocal(model)
                        page = PAGE_MAIN
                    },
                    onRemoveCustom = onRemoveCustom,
                    onUseModelId = { providerId, modelId ->
                        onUseModelId(providerId, modelId)
                        page = PAGE_MAIN
                    },
                )

                PAGE_OPTIONS -> ModelOptionsPage(
                    model = activeModel,
                    local = activeLocal,
                    provider = activeProvider,
                    modelId = activeModelId,
                    thinking = thinking,
                    tools = tools,
                    onBack = { page = PAGE_MAIN },
                    onThinkingChange = onThinkingChange,
                    onToolsChange = onToolsChange,
                )

                PAGE_CONTEXT -> ContextPage(
                    usage = contextUsage,
                    contextOverride = contextOverride,
                    compactHint = compactHint,
                    localLimit = activeLocal?.trainCtx?.takeIf { it >= 512L },
                    onBack = { page = PAGE_MAIN },
                    onContextOverride = onContextOverride,
                    onCompact = onCompact,
                )

                else -> MainPage(
                    model = activeModel,
                    local = activeLocal,
                    provider = activeProvider,
                    modelId = activeModelId,
                    effort = effort,
                    tools = tools,
                    contextUsage = contextUsage,
                    onEffortChange = onEffortChange,
                    onOpenModels = { page = PAGE_MODELS },
                    onOpenOptions = { page = PAGE_OPTIONS },
                    onOpenContext = { page = PAGE_CONTEXT },
                )
            }
        }
    }
}

@Composable
private fun MainPage(
    model: ModelEntity?,
    local: LocalModelEntity?,
    provider: ProviderEntity?,
    modelId: String,
    effort: ModelEffort,
    tools: ToolsMode,
    contextUsage: ContextUsage?,
    onEffortChange: (ModelEffort) -> Unit,
    onOpenModels: () -> Unit,
    onOpenOptions: () -> Unit,
    onOpenContext: () -> Unit,
) {
    val colors = KnoxTheme.colors
    val setting = ModelSetting(tools = tools)
    val decision = ToolsPolicy.resolve(model, local, setting)
    val toolsOn = when (tools) {
        ToolsMode.ON -> true
        ToolsMode.OFF -> false
        ToolsMode.AUTO -> decision.enabled
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ContextGroup(usage = contextUsage, onClick = onOpenContext)
            Spacer(Modifier.weight(1f))
            ModelsPill(provider = provider, local = local, onClick = onOpenModels)
        }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            KText(
                "Reasoning Effort",
                color = colors.textPrimary,
                style = KnoxTheme.typography.title.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                modifier = Modifier.weight(1f),
            )
            KText(
                effort.label,
                color = colors.textSecondary,
                style = KnoxTheme.typography.row.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.height(14.dp))
        ReasoningSlider(value = effort, onValueChange = onEffortChange)
        Spacer(Modifier.height(22.dp))
        val hasActive = (model != null || local != null) && modelId.isNotBlank()
        ModelSummaryCard(
            model = model,
            local = local,
            provider = provider,
            modelId = modelId,
            toolsOn = toolsOn,
            active = hasActive,
            onClick = {
                if (hasActive) onOpenOptions() else onOpenModels()
            },
        )
        if (hasActive && !toolsOn) {
            Spacer(Modifier.height(8.dp))
            KText(
                "Tools are off: ${decision.reason.lowercase().replaceFirstChar { it.uppercase() }}.",
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
            )
        }
        Spacer(Modifier.height(18.dp))
    }
}

/* ------------------------------------------------------------- context */

@Composable
private fun ContextGroup(usage: ContextUsage?, onClick: () -> Unit) {
    val colors = KnoxTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val percent = usage?.percent
    val description = if (percent != null) {
        "Context window, $percent percent used. Tap to manage."
    } else {
        "Context window, length unknown. Tap to manage."
    }
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .alpha(if (pressed) 0.8f else 1f)
            .clip(RoundedCornerShape(16.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .semantics {
                role = androidx.compose.ui.semantics.Role.Button
                contentDescription = description
            }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ContextRing(usage = usage, size = 52.dp, stroke = 6.dp) {
            KText(
                text = percent?.let { "$it%" } ?: "?",
                color = colors.textPrimary,
                style = KnoxTheme.typography.small.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column {
            KText(
                "Context",
                color = colors.textPrimary,
                style = KnoxTheme.typography.body.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
            )
            Spacer(Modifier.height(2.dp))
            val line = when {
                usage == null || !usage.hasLimit -> "Length unknown"
                else -> "${if (usage?.estimated == true) "~" else ""}" +
                    "${ContextEstimator.formatTokens(usage?.tokens ?: 0L)} / " +
                    formatContextLength(usage?.limit ?: 0L)
            }
            KText(
                line,
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The same ring on the main row and on the Context page. */
@Composable
private fun ContextRing(
    usage: ContextUsage?,
    size: Dp,
    stroke: Dp,
    content: @Composable () -> Unit,
) {
    val colors = KnoxTheme.colors
    val known = usage?.hasLimit == true
    val percent = usage?.percent ?: 0
    val target = if (known) (percent.coerceAtLeast(0) / 100f).coerceIn(0f, 1f) else 0f
    val fraction by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(600),
        label = "contextSweep",
    )
    val progressColor = when {
        !known -> colors.contextTrack
        percent >= 90 -> colors.contextRed
        percent >= 70 -> colors.contextAmber
        else -> colors.contextProgress
    }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val strokePx = stroke.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
            drawArc(
                color = colors.contextTrack,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            if (known && fraction > 0f) {
                drawArc(
                    color = progressColor,
                    startAngle = -90f,
                    sweepAngle = 360f * fraction,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
        }
        content()
    }
}

@Composable
private fun ContextPage(
    usage: ContextUsage?,
    contextOverride: Int?,
    compactHint: String?,
    localLimit: Long?,
    onBack: () -> Unit,
    onContextOverride: (Int?) -> Unit,
    onCompact: (String) -> Unit,
) {
    val colors = KnoxTheme.colors
    var showLengthDialog by remember { mutableStateOf(false) }
    val known = usage?.hasLimit == true
    val percent = usage?.percent

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 20.dp),
    ) {
        PageHeader(title = "Context", onBack = onBack)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                ContextRing(usage = usage, size = 140.dp, stroke = 12.dp) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        KText(
                            text = percent?.let { "$it%" } ?: "?",
                            color = colors.textPrimary,
                            style = KnoxTheme.typography.greeting.copy(
                                fontSize = 32.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                        )
                        if (known) {
                            KText(
                                "used",
                                color = colors.textSecondary,
                                style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                val tokens = usage?.tokens ?: 0L
                KText(
                    text = if (known) {
                        "${ContextEstimator.formatTokens(tokens)} of " +
                            "${formatContextLength(usage?.limit ?: 0L)} tokens"
                    } else if (usage != null) {
                        "${ContextEstimator.formatTokens(tokens)} tokens"
                    } else {
                        "Length unknown"
                    },
                    color = colors.textPrimary,
                    style = KnoxTheme.typography.body.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                KText(
                    text = when {
                        usage == null -> "Estimated"
                        usage.estimated -> "Estimated"
                        else -> "From the provider's last response"
                    },
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = 14.sp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }

            Spacer(Modifier.height(20.dp))
            val shape = RoundedCornerShape(28.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .border(1.5.dp, colors.modelCardBorder, shape)
                    .padding(16.dp),
            ) {
                val breakdown = usage?.breakdown
                val breakdownTilde = if (usage?.estimated == false) "" else "~"
                BreakdownRow(
                    "System prompt and tools",
                    "$breakdownTilde${ContextEstimator.formatTokens(breakdown?.systemAndTools ?: 0L)}",
                )
                BreakdownRow(
                    "Messages",
                    "$breakdownTilde${ContextEstimator.formatTokens(breakdown?.messages ?: 0L)}",
                )
                BreakdownRow(
                    "Tool results",
                    "$breakdownTilde${ContextEstimator.formatTokens(breakdown?.toolResults ?: 0L)}",
                )
                val summaryTokens = breakdown?.summary ?: 0L
                if (summaryTokens > 0L) {
                    BreakdownRow(
                        "Summary",
                        "$breakdownTilde${ContextEstimator.formatTokens(summaryTokens)}",
                    )
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(colors.modelCardBorder))
                val lengthValue = when {
                    contextOverride != null && contextOverride > 0 ->
                        "${formatContextLength(contextOverride.toLong())} (manual)"

                    known -> "${formatContextLength(usage?.limit ?: 0L)} (from provider)"
                    else -> "Unknown"
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { showLengthDialog = true }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KText(
                        "Context length",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small.copy(fontSize = 14.sp),
                        modifier = Modifier.weight(1f),
                    )
                    KText(
                        lengthValue,
                        color = colors.textPrimary,
                        style = KnoxTheme.typography.small.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(4.dp))
                    KnoxIcon(
                        Icons.Outlined.ChevronRight,
                        null,
                        Modifier.size(18.dp),
                        colors.textSecondary,
                    )
                }
                if (localLimit != null && localLimit > 0L) {
                    KText(
                        "This applies the next time the model loads.",
                        color = colors.textSecondary,
                        style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            CompactContextCard(compactHint = compactHint, onCompact = onCompact)
        }
    }

    KnoxOverlayHost(if (showLengthDialog) Unit else null) {
        ContextLengthDialog(
            initial = contextOverride?.toString().orEmpty(),
            maxValue = localLimit?.takeIf { it > 0L }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt(),
            allowReset = localLimit == null,
            onSave = { tokens ->
                onContextOverride(tokens)
                showLengthDialog = false
            },
            onReset = {
                onContextOverride(null)
                showLengthDialog = false
            },
            onDismiss = { showLengthDialog = false },
        )
    }
}

@Composable
private fun BreakdownRow(label: String, value: String) {
    val colors = KnoxTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(
            label,
            color = colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontSize = 14.sp),
            modifier = Modifier.weight(1f),
        )
        KText(
            value,
            color = colors.textPrimary,
            style = KnoxTheme.typography.small.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
        )
    }
}

@Composable
private fun CompactContextCard(compactHint: String?, onCompact: (String) -> Unit) {
    val colors = KnoxTheme.colors
    var focus by remember { mutableStateOf("") }
    val shape = RoundedCornerShape(28.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.5.dp, colors.modelCardBorder, shape)
            .padding(16.dp),
    ) {
        KText(
            "Compact context",
            color = colors.textPrimary,
            style = KnoxTheme.typography.body.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(8.dp))
        KText(
            "The AI writes a summary of this chat and its workspace files so it can continue the " +
                "project with far fewer tokens. Earlier messages stay visible but are no longer sent.",
            color = colors.textSecondary,
            style = KnoxTheme.typography.small.copy(fontSize = 15.sp),
        )
        Spacer(Modifier.height(12.dp))
        KnoxInputField(
            value = focus,
            onValueChange = { focus = it },
            placeholder = "Optional: what should the summary focus on?",
            singleLine = false,
            minHeight = 80.dp,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(14.dp))
        val enabled = compactHint == null
        Box(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(if (enabled) Color(0xFF4D6BFE) else colors.surface)
                .clickable(enabled = enabled) { onCompact(focus) },
            contentAlignment = Alignment.Center,
        ) {
            KText(
                "Compact context",
                color = if (enabled) Color.White else colors.textSecondary,
                style = KnoxTheme.typography.body.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
            )
        }
        if (compactHint != null) {
            Spacer(Modifier.height(6.dp))
            KText(
                compactHint,
                color = colors.textSecondary,
                style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
            )
        }
    }
}

@Composable
private fun ContextLengthDialog(
    initial: String,
    maxValue: Int?,
    allowReset: Boolean = true,
    onSave: (Int?) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val raw = text.trim().toIntOrNull()
    val parsed = raw?.takeIf { value ->
        if (maxValue == null) value > 0 else value in 512..maxValue
    }
    KnoxDialog(onDismiss) {
        KText("Context length", style = KnoxTheme.typography.title)
        Spacer(Modifier.height(8.dp))
        KText(
            if (maxValue != null) {
                "Tokens the model can use at once. Between 512 and ${formatContextLength(maxValue.toLong())}."
            } else {
                "Maximum tokens for this model. Leave it empty to use the provider value."
            },
            color = KnoxTheme.colors.textSecondary,
            style = KnoxTheme.typography.secondary,
        )
        Spacer(Modifier.height(14.dp))
        KnoxInputField(
            value = text,
            onValueChange = { value -> text = value.filter { it.isDigit() } },
            placeholder = "For example 128000",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (allowReset && initial.isNotBlank()) {
                KText(
                    "Reset to provider value",
                    color = KnoxTheme.colors.accent,
                    style = KnoxTheme.typography.secondary,
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .clickable { onReset() },
                )
                Spacer(Modifier.weight(1f))
            }
            KText(
                "Cancel",
                color = KnoxTheme.colors.textSecondary,
                style = KnoxTheme.typography.row,
                modifier = Modifier
                    .clickable { onDismiss() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
            Spacer(Modifier.width(4.dp))
            KText(
                "Save",
                color = if (parsed != null) {
                    KnoxTheme.colors.accent
                } else {
                    KnoxTheme.colors.textSecondary
                },
                style = KnoxTheme.typography.row.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier
                    .clickable(enabled = parsed != null) {
                        onSave(parsed)
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun ModelsPage(
    models: List<ModelEntity>,
    localModels: List<LocalModelEntity>,
    providers: List<ProviderEntity>,
    thirdPartyEnabled: Boolean,
    activeProviderId: Long,
    activeModelId: String,
    onBack: () -> Unit,
    onSelect: (Long, String) -> Unit,
    onSelectLocal: (LocalModelEntity) -> Unit,
    onRemoveCustom: (Long) -> Unit,
    onUseModelId: (Long, String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().fillMaxHeight()) {
        PageHeader(title = "Models", onBack = onBack)
        Spacer(Modifier.height(8.dp))
        ModelPickerContent(
            models = models,
            localModels = localModels,
            providers = providers,
            thirdPartyEnabled = thirdPartyEnabled,
            activeProviderId = activeProviderId,
            activeModelId = activeModelId,
            onSelect = onSelect,
            onSelectLocal = onSelectLocal,
            onRemoveCustom = onRemoveCustom,
            onUseModelId = onUseModelId,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ModelOptionsPage(
    model: ModelEntity?,
    local: LocalModelEntity?,
    provider: ProviderEntity?,
    modelId: String,
    thinking: ThinkingMode,
    tools: ToolsMode,
    onBack: () -> Unit,
    onThinkingChange: (ThinkingMode) -> Unit,
    onToolsChange: (ToolsMode) -> Unit,
) {
    val colors = KnoxTheme.colors
    val decision = ToolsPolicy.resolve(model, local, ModelSetting(tools = tools))
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        PageHeader(title = "Model Options", onBack = onBack)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            ModelSummaryCard(
                model = model,
                local = local,
                provider = provider,
                modelId = modelId,
                active = false,
                onClick = null,
            )
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .border(1.5.dp, colors.modelCardBorder, RoundedCornerShape(28.dp))
                    .padding(16.dp),
            ) {
                KText(
                    "Send Thinking Content",
                    color = colors.textPrimary,
                    style = KnoxTheme.typography.row.copy(fontWeight = FontWeight.Bold),
                )
                Spacer(Modifier.height(8.dp))
                KText(
                    "Send the assistant's earlier reasoning back to the model as reasoning_content. " +
                        "On always sends it, Off never does, and Auto sends it only when the chat has used tools.",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.secondary,
                )
                Spacer(Modifier.height(16.dp))
                ThinkingSegment(value = thinking, onValueChange = onThinkingChange)
            }
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .border(1.5.dp, colors.modelCardBorder, RoundedCornerShape(28.dp))
                    .padding(16.dp),
            ) {
                KText(
                    "Tools",
                    color = colors.textPrimary,
                    style = KnoxTheme.typography.row.copy(fontWeight = FontWeight.Bold),
                )
                Spacer(Modifier.height(8.dp))
                KText(
                    "Auto turns tools off for models that are not instruction-tuned. " +
                        "On always sends them. Off never does.",
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.secondary.copy(fontSize = 15.sp),
                )
                Spacer(Modifier.height(16.dp))
                ToolsSegment(value = tools, onValueChange = onToolsChange)
                Spacer(Modifier.height(10.dp))
                val stateText = when (tools) {
                    ToolsMode.ON -> "Tools are always on."
                    ToolsMode.OFF -> "Tools are always off."
                    ToolsMode.AUTO -> if (decision.enabled) {
                        "Tools are on: ${decision.reason.lowercase()}."
                    } else {
                        "Tools are off: ${decision.reason.lowercase()}."
                    }
                }
                KText(
                    stateText,
                    color = colors.textSecondary,
                    style = KnoxTheme.typography.small.copy(fontSize = 13.sp),
                )
            }
        }
    }
}

@Composable
private fun ToolsSegment(value: ToolsMode, onValueChange: (ToolsMode) -> Unit) {
    val colors = KnoxTheme.colors
    val modes = listOf(ToolsMode.AUTO, ToolsMode.ON, ToolsMode.OFF)
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(shape)
            .border(1.dp, colors.modelCardBorder, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        modes.forEachIndexed { index, mode ->
            if (index > 0) {
                Box(Modifier.width(1.dp).fillMaxHeight().background(colors.modelCardBorder))
            }
            val selected = mode == value
            Row(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (selected) colors.modelSelected else Color.Transparent)
                    .clickable { onValueChange(mode) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (selected) {
                    KnoxIcon(Icons.Outlined.Check, null, Modifier.size(16.dp), colors.textPrimary)
                    Spacer(Modifier.width(6.dp))
                }
                KText(
                    when (mode) {
                        ToolsMode.AUTO -> "Auto"
                        ToolsMode.ON -> "On"
                        ToolsMode.OFF -> "Off"
                    },
                    color = if (selected) colors.textPrimary else colors.textSecondary,
                    style = KnoxTheme.typography.secondary.copy(fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

@Composable
private fun PageHeader(title: String, onBack: () -> Unit) {
    val colors = KnoxTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KnoxIconButton(
            imageVector = Icons.Outlined.ArrowBack,
            contentDescription = "Back",
            onClick = onBack,
            tint = colors.textPrimary,
            size = 40.dp,
            iconSize = 22.dp,
        )
        Spacer(Modifier.width(4.dp))
        KText(
            title,
            color = colors.textPrimary,
            style = KnoxTheme.typography.greeting.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold),
        )
    }
}

@Composable
private fun ModelsPill(provider: ProviderEntity?, local: LocalModelEntity?, onClick: () -> Unit) {
    val colors = KnoxTheme.colors
    Row(
        Modifier
            .clip(CircleShape)
            .clickable { onClick() }
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(
            "Models",
            color = colors.textPrimary,
            style = KnoxTheme.typography.body.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Color.Black)
                .border(1.dp, colors.modelSheetBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            val letter = if (local != null) {
                "L"
            } else {
                provider?.name?.trim()?.firstOrNull()?.uppercaseChar()?.toString()
            }
            if (letter != null) {
                KText(
                    letter,
                    color = Color.White,
                    style = KnoxTheme.typography.small.copy(fontWeight = FontWeight.Bold),
                )
            } else {
                KnoxIcon(Icons.Outlined.GridView, null, Modifier.size(16.dp), Color.White)
            }
        }
    }
}

@Composable
private fun ModelSummaryCard(
    model: ModelEntity?,
    local: LocalModelEntity? = null,
    provider: ProviderEntity?,
    modelId: String,
    toolsOn: Boolean = true,
    active: Boolean,
    onClick: (() -> Unit)?,
) {
    val colors = KnoxTheme.colors
    val shape = RoundedCornerShape(28.dp)
    val letter = if (local != null) {
        "L"
    } else {
        provider?.name?.trim()?.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    }
    val title = local?.displayName?.takeIf { it.isNotBlank() } ?: modelId.ifBlank { "Select model" }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.5.dp, colors.modelCardBorder, shape)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.modelSelected),
            contentAlignment = Alignment.Center,
        ) {
            KText(
                letter,
                color = colors.textPrimary,
                style = KnoxTheme.typography.greeting.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            KText(
                title,
                color = colors.textPrimary,
                style = KnoxTheme.typography.row.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                capabilitiesOf(model, local, toolsOn).forEach { label ->
                    CapabilityChip(label)
                }
            }
        }
        if (active) {
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(colors.modelSelected),
                contentAlignment = Alignment.Center,
            ) {
                KnoxIcon(Icons.Outlined.Check, null, Modifier.size(18.dp), colors.textPrimary)
            }
        }
        if (onClick != null) {
            Spacer(Modifier.width(6.dp))
            KnoxIcon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), colors.textSecondary)
        }
    }
}

@Composable
private fun CapabilityChip(label: String) {
    val colors = KnoxTheme.colors
    Box(
        Modifier
            .height(36.dp)
            .clip(CircleShape)
            .background(colors.modelChipBg)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        KText(
            label,
            color = colors.modelChipText,
            style = KnoxTheme.typography.small.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
    }
}

private fun capabilitiesOf(
    model: ModelEntity?,
    local: LocalModelEntity? = null,
    toolsOn: Boolean = true,
): List<String> {
    if (local != null) {
        val labels = mutableListOf("Chat")
        if (local.nCtx > 0) labels.add(formatContextLength(local.nCtx.toLong()))
        if (toolsOn) labels.add("Tools")
        return labels
    }
    if (model == null) return listOf("Chat")
    val labels = mutableListOf("Chat")
    if (!model.isCustom) {
        model.contextLength?.let { labels.add(formatContextLength(it)) }
        if (model.supportsVision == true) labels.add("Vision")
        if (model.supportsReasoning == true) labels.add("Reasoning")
        if (model.supportsTools == true) labels.add("Tools")
    }
    return labels
}

/** 131072 and 128000 both become "128k"; 1_000_000 becomes "1M". */
internal fun formatContextLength(tokens: Long): String {
    if (tokens <= 0L) return "0k"
    if (tokens >= 1_000_000L) {
        val millions = tokens / 1_000_000.0
        val text = if (millions == millions.roundToLong().toDouble()) {
            millions.roundToLong().toString()
        } else {
            String.format(Locale.US, "%.1f", millions).trimEnd('0').trimEnd('.')
        }
        return "${text}M"
    }
    // Binary context sizes print as kibi (131072 -> 128k); decimal round
    // sizes such as 128000 also collapse to 128k through the /1000 path.
    if (tokens % 1024L == 0L && tokens % 1000L != 0L) return "${tokens / 1024}k"
    return "${(tokens / 1000.0).roundToLong()}k"
}

@Composable
private fun ReasoningSlider(value: ModelEffort, onValueChange: (ModelEffort) -> Unit) {
    val colors = KnoxTheme.colors
    val haptics = LocalHapticFeedback.current
    val stops = ModelEffort.entries
    val index = stops.indexOf(value).coerceAtLeast(0)
    val animated by animateFloatAsState(
        targetValue = index.toFloat(),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "effortPosition",
    )
    val fraction = animated / (stops.size - 1).coerceAtLeast(1)

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
            .semantics {
                contentDescription = "Reasoning effort"
                stateDescription = value.label
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = index.toFloat(),
                    range = 0f..(stops.size - 1).toFloat(),
                    steps = stops.size - 2,
                )
            }
            .pointerInput(stops) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var last = index
                    fun apply(x: Float) {
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val radius = 18.dp.toPx()
                        val usable = (width - radius * 2f).coerceAtLeast(1f)
                        val f = ((x - radius) / usable).coerceIn(0f, 1f)
                        val next = (f * (stops.size - 1)).roundToInt().coerceIn(0, stops.size - 1)
                        if (next != last) {
                            last = next
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        onValueChange(stops[next])
                    }
                    apply(down.position.x)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        apply(change.position.x)
                        change.consume()
                    }
                }
            },
    ) {
        val trackHeight = 12.dp.toPx()
        val radius = 18.dp.toPx()
        val cy = size.height / 2f
        val startX = radius
        val endX = size.width - radius
        val cx = startX + (endX - startX) * fraction
        drawRoundRect(
            color = colors.modelSliderInactive,
            topLeft = Offset(startX, cy - trackHeight / 2f),
            size = Size(endX - startX, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f),
        )
        drawRoundRect(
            color = colors.modelSliderActive,
            topLeft = Offset(startX, cy - trackHeight / 2f),
            size = Size((cx - startX).coerceAtLeast(0f), trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f),
        )
        for (i in 0 until stops.size) {
            val dotX = startX + (endX - startX) * (i.toFloat() / (stops.size - 1))
            drawCircle(
                color = colors.modelSliderDot,
                radius = 2.5.dp.toPx(),
                center = Offset(dotX, cy),
            )
        }
        drawCircle(
            color = colors.modelSliderThumb,
            radius = radius,
            center = Offset(cx, cy),
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        stops.forEach { stop ->
            KText(
                stop.label,
                color = if (stop == value) colors.textPrimary else colors.textSecondary,
                style = KnoxTheme.typography.secondary.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                ),
            )
        }
    }
}

@Composable
private fun ThinkingSegment(value: ThinkingMode, onValueChange: (ThinkingMode) -> Unit) {
    val colors = KnoxTheme.colors
    val modes = listOf(ThinkingMode.AUTO, ThinkingMode.ON, ThinkingMode.OFF)
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(shape)
            .border(1.dp, colors.modelCardBorder, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        modes.forEachIndexed { index, mode ->
            if (index > 0) {
                Box(Modifier.width(1.dp).fillMaxHeight().background(colors.modelCardBorder))
            }
            val selected = mode == value
            Row(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (selected) colors.modelSelected else Color.Transparent)
                    .clickable { onValueChange(mode) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (selected) {
                    KnoxIcon(Icons.Outlined.Check, null, Modifier.size(16.dp), colors.textPrimary)
                    Spacer(Modifier.width(6.dp))
                }
                KText(
                    mode.label,
                    color = if (selected) colors.textPrimary else colors.textSecondary,
                    style = KnoxTheme.typography.secondary.copy(fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}
