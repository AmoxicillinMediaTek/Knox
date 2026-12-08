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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.db.ProviderEntity
import com.knox.app.data.prefs.ModelEffort
import com.knox.app.data.prefs.ThinkingMode
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxBottomSheet
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.ui.components.KnoxIconButton
import com.knox.app.ui.theme.KnoxTheme
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val PAGE_MAIN = 0
private const val PAGE_MODELS = 1
private const val PAGE_OPTIONS = 2

/** Full model settings: reasoning effort and capabilities on three short pages. */
@Composable
fun ModelSettingsSheet(
    models: List<ModelEntity>,
    providers: List<ProviderEntity>,
    activeProviderId: Long,
    activeModelId: String,
    effort: ModelEffort,
    thinking: ThinkingMode,
    onSelectModel: (Long, String) -> Unit,
    onRemoveCustom: (Long) -> Unit,
    onUseModelId: (Long, String) -> Unit,
    onEffortChange: (ModelEffort) -> Unit,
    onThinkingChange: (ThinkingMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = KnoxTheme.colors
    var page by remember { mutableIntStateOf(PAGE_MAIN) }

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
                    providers = providers,
                    activeProviderId = activeProviderId,
                    activeModelId = activeModelId,
                    onBack = { page = PAGE_MAIN },
                    onSelect = { providerId, modelId ->
                        onSelectModel(providerId, modelId)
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
                    provider = activeProvider,
                    modelId = activeModelId,
                    thinking = thinking,
                    onBack = { page = PAGE_MAIN },
                    onThinkingChange = onThinkingChange,
                )

                else -> MainPage(
                    model = activeModel,
                    provider = activeProvider,
                    modelId = activeModelId,
                    effort = effort,
                    onEffortChange = onEffortChange,
                    onOpenModels = { page = PAGE_MODELS },
                    onOpenOptions = { page = PAGE_OPTIONS },
                )
            }
        }
    }
}

@Composable
private fun MainPage(
    model: ModelEntity?,
    provider: ProviderEntity?,
    modelId: String,
    effort: ModelEffort,
    onEffortChange: (ModelEffort) -> Unit,
    onOpenModels: () -> Unit,
    onOpenOptions: () -> Unit,
) {
    val colors = KnoxTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            ModelsPill(provider = provider, onClick = onOpenModels)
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
        val hasActive = model != null && modelId.isNotBlank()
        ModelSummaryCard(
            model = model,
            provider = provider,
            modelId = modelId,
            active = hasActive,
            onClick = {
                if (hasActive) onOpenOptions() else onOpenModels()
            },
        )
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun ModelsPage(
    models: List<ModelEntity>,
    providers: List<ProviderEntity>,
    activeProviderId: Long,
    activeModelId: String,
    onBack: () -> Unit,
    onSelect: (Long, String) -> Unit,
    onRemoveCustom: (Long) -> Unit,
    onUseModelId: (Long, String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().fillMaxHeight()) {
        PageHeader(title = "Models", onBack = onBack)
        Spacer(Modifier.height(8.dp))
        ModelPickerContent(
            models = models,
            providers = providers,
            activeProviderId = activeProviderId,
            activeModelId = activeModelId,
            onSelect = onSelect,
            onRemoveCustom = onRemoveCustom,
            onUseModelId = onUseModelId,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ModelOptionsPage(
    model: ModelEntity?,
    provider: ProviderEntity?,
    modelId: String,
    thinking: ThinkingMode,
    onBack: () -> Unit,
    onThinkingChange: (ThinkingMode) -> Unit,
) {
    val colors = KnoxTheme.colors
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        PageHeader(title = "Model Options", onBack = onBack)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            ModelSummaryCard(
                model = model,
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
private fun ModelsPill(provider: ProviderEntity?, onClick: () -> Unit) {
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
            val letter = provider?.name?.trim()?.firstOrNull()?.uppercaseChar()?.toString()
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
    provider: ProviderEntity?,
    modelId: String,
    active: Boolean,
    onClick: (() -> Unit)?,
) {
    val colors = KnoxTheme.colors
    val shape = RoundedCornerShape(28.dp)
    val letter = provider?.name?.trim()?.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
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
                modelId.ifBlank { "Select model" },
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
                capabilitiesOf(model).forEach { label ->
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

private fun capabilitiesOf(model: ModelEntity?): List<String> {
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
