package com.knox.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.knox.app.ui.theme.KnoxTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun KnoxDivider(modifier: Modifier = Modifier, color: Color = KnoxTheme.colors.border) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(color),
    )
}

@Composable
fun CardContainer(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(KnoxTheme.shapes.card)
            .background(KnoxTheme.colors.settingsCard),
        content = content,
    )
}

@Composable
fun SettingRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    showChevron: Boolean = true,
    labelColor: Color? = null,
) {
    val colors = KnoxTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .heightIn(min = 68.dp)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KnoxIcon(icon, null, Modifier.size(22.dp), colors.textSecondary)
        Spacer(Modifier.width(16.dp))
        KText(
            label,
            color = labelColor ?: colors.textPrimary,
            style = KnoxTheme.typography.row,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        if (value != null) {
            KText(value, color = colors.textSecondary, style = KnoxTheme.typography.secondary, maxLines = 1)
        }
        if (showChevron) {
            Spacer(Modifier.width(6.dp))
            KnoxIcon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), colors.textSecondary)
        }
    }
}

/**
 * True while the shared sheet/dialog inside an [KnoxOverlayHost] is playing its
 * exit animation. The host keeps the last non-null payload composed until the
 * animation finishes, so a state that becomes null does not blank the overlay.
 */
private val LocalOverlayExiting = staticCompositionLocalOf { false }
private val LocalOverlayExitFinished = staticCompositionLocalOf<() -> Unit> { {} }

/**
 * Keeps the last non-null overlay payload composed while the shared overlay
 * animates out, then removes it in the animation's finished callback. Use it
 * for every conditionally shown sheet and dialog.
 */
@Composable
fun <T : Any> KnoxOverlayHost(
    value: T?,
    content: @Composable (T) -> Unit,
) {
    var last by remember { mutableStateOf<T?>(value) }
    var visible by remember { mutableStateOf(value != null) }
    var exiting by remember { mutableStateOf(false) }
    val current = rememberUpdatedState(value)

    LaunchedEffect(value) {
        if (value != null) {
            last = value
            visible = true
            exiting = false
        } else if (visible) {
            exiting = true
        }
    }

    val payload = last
    if (visible && payload != null) {
        CompositionLocalProvider(
            LocalOverlayExiting provides exiting,
            LocalOverlayExitFinished provides {
                if (current.value == null) {
                    visible = false
                    exiting = false
                    last = null
                }
            },
        ) {
            content(payload)
        }
    }
}

/**
 * Counts overlays that are currently composed. Dialogs and sheets stay
 * composed while their exit animation plays, so a non-zero count also means
 * "an overlay is still on screen or leaving".
 */
@Stable
class OverlayPresence {
    var activeCount by mutableIntStateOf(0)
        private set

    fun enter() {
        activeCount++
    }

    fun exit() {
        if (activeCount > 0) activeCount--
    }
}

val LocalOverlayPresence = staticCompositionLocalOf<OverlayPresence?> { null }

/**
 * In-composition modal dialog. It lives inside the root composition so the
 * Activity's window insets apply: the scrim covers the whole screen and the
 * surface is centered inside the safe area, capped with scrollable content.
 */
@Composable
fun KnoxDialog(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = KnoxTheme.colors
    val exiting = LocalOverlayExiting.current
    val onExitFinished = LocalOverlayExitFinished.current
    val presence = LocalOverlayPresence.current
    DisposableEffect(presence) {
        presence?.enter()
        onDispose { presence?.exit() }
    }
    val progress = remember { Animatable(1f) }

    LaunchedEffect(exiting) {
        if (exiting) {
            progress.animateTo(1f, tween(160, easing = FastOutLinearInEasing))
            onExitFinished()
        } else {
            progress.animateTo(0f, tween(220, easing = FastOutSlowInEasing))
        }
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.scrim.copy(alpha = colors.scrim.alpha * (1f - progress.value)))
                .then(
                    // While exiting the scrim swallows touches: it must not
                    // dismiss twice and must not tap through to the screen.
                    if (!exiting) {
                        Modifier.pointerInput(Unit) { detectTapGestures { onDismiss() } }
                    } else {
                        Modifier.pointerInput(Unit) { detectTapGestures { } }
                    },
                ),
        )
        // The dialog owns Back while it is open (Back = dismiss) and keeps
        // consuming it while it animates out, so a Back press during the exit
        // animation can never reach the screen behind it.
        BackHandler {
            if (!exiting) onDismiss()
        }
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp)
                    .heightIn(max = maxHeight)
                    .graphicsLayer {
                        val p = progress.value
                        alpha = 1f - p
                        translationY = 32.dp.toPx() * p
                        scaleX = 1f - 0.04f * p
                        scaleY = 1f - 0.04f * p
                    }
                    .clip(KnoxTheme.shapes.card)
                    .background(colors.settingsCard)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                content = content,
            )
        }
    }
}

@Composable
fun KnoxConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = true,
) {
    KnoxDialog(onDismiss) {
        KText(title, style = KnoxTheme.typography.title)
        Spacer(Modifier.height(10.dp))
        KText(message, color = KnoxTheme.colors.textSecondary, style = KnoxTheme.typography.secondary)
        Spacer(Modifier.height(22.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            KnoxButton("Cancel", onDismiss, filled = false)
            Spacer(Modifier.width(10.dp))
            KnoxButton(
                confirmText,
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                danger = danger,
            )
        }
    }
}

/**
 * In-composition bottom sheet. The scrim covers the whole screen (behind the
 * bars). The surface background is drawn first so it reaches the bottom edge,
 * then the bottom/horizontal safe inset is applied to the content so it sits
 * above the 3-button bar, gesture bar, keyboard and side bars.
 */
@Composable
fun KnoxBottomSheet(
    onDismiss: () -> Unit,
    surfaceColor: Color = KnoxTheme.colors.surface,
    borderColor: Color? = null,
    cornerRadius: Dp = 28.dp,
    handleColor: Color = KnoxTheme.colors.textSecondary.copy(alpha = 0.5f),
    handleWidth: Dp = 40.dp,
    handleHeight: Dp = 4.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = KnoxTheme.colors
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val exiting = LocalOverlayExiting.current
    val onExitFinished = LocalOverlayExitFinished.current
    val presence = LocalOverlayPresence.current
    DisposableEffect(presence) {
        presence?.enter()
        onDispose { presence?.exit() }
    }

    // 1f is fully hidden below the edge, 0f is open. A single Animatable makes
    // a reopen during the exit reverse smoothly from the current position.
    val progress = remember { Animatable(1f) }
    var sheetHeightPx by remember { mutableFloatStateOf(0f) }
    var dragPx by remember { mutableFloatStateOf(0f) }
    val shape = RoundedCornerShape(topStart = cornerRadius, topEnd = cornerRadius)

    LaunchedEffect(exiting) {
        if (exiting) {
            progress.animateTo(1f, tween(220, easing = FastOutLinearInEasing))
            onExitFinished()
        } else {
            // A reopen while the sheet was sliding away starts from a clean
            // position instead of the finger offset left by a swipe.
            dragPx = 0f
            progress.animateTo(0f, tween(300, easing = FastOutSlowInEasing))
        }
    }

    val dragState = rememberDraggableState { delta ->
        if (!exiting) dragPx = (dragPx + delta).coerceAtLeast(0f)
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.scrim.copy(alpha = colors.scrim.alpha * (1f - progress.value)))
                .then(
                    // While exiting the scrim swallows touches: it must not
                    // dismiss twice and must not tap through to the screen.
                    if (!exiting) {
                        Modifier.pointerInput(Unit) { detectTapGestures { onDismiss() } }
                    } else {
                        Modifier.pointerInput(Unit) { detectTapGestures { } }
                    },
                ),
        )
        // The sheet owns Back while it is open (Back = dismiss) and keeps
        // consuming it while it animates out, so a Back press during the exit
        // animation can never reach the screen behind it.
        BackHandler {
            if (!exiting) onDismiss()
        }
        BoxWithConstraints(
            Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val maxSheetHeight = maxHeight * 0.85f
            val fallbackHeightPx = with(density) { maxHeight.toPx() }
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .onSizeChanged { sheetHeightPx = it.height.toFloat() }
                    .offset {
                        val height = if (sheetHeightPx > 0f) sheetHeightPx else fallbackHeightPx
                        IntOffset(0, (dragPx + progress.value * height).roundToInt())
                    }
                    .clip(shape)
                    .background(surfaceColor)
                    .then(
                        if (borderColor != null) {
                            Modifier.border(1.dp, borderColor, shape)
                        } else {
                            Modifier
                        },
                    )
                    .pointerInput(Unit) { detectTapGestures { } }
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    ),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (!exiting) {
                                Modifier.draggable(
                                    state = dragState,
                                    orientation = Orientation.Vertical,
                                    onDragStopped = { velocity ->
                                        val height = if (sheetHeightPx > 0f) {
                                            sheetHeightPx
                                        } else {
                                            fallbackHeightPx
                                        }
                                        if (dragPx > height * 0.3f || velocity > 1_200f) {
                                            onDismiss()
                                        } else {
                                            scope.launch {
                                                animate(dragPx, 0f, animationSpec = spring()) { value, _ ->
                                                    dragPx = value
                                                }
                                            }
                                        }
                                    },
                                )
                            } else {
                                Modifier
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .padding(vertical = 10.dp)
                            .width(handleWidth)
                            .height(handleHeight)
                            .clip(CircleShape)
                            .background(handleColor),
                    )
                }
                content()
            }
        }
    }
}

/**
 * Standard content body for [KnoxBottomSheet]. The sheet already applies the
 * horizontal/bottom safe insets to its surface, so this adds the side margin
 * that keeps text and buttons off the screen edge (in landscape the inset and
 * this padding add up).
 *
 * Sheets that already pad their content themselves (Model Settings) should not
 * wrap it in this.
 */
@Composable
fun KnoxSheetBody(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp),
        content = content,
    )
}

/**
 * Anchored dropdown. Uses a Popup window (unavoidable for an anchored overlay)
 * with a position provider that keeps it fully inside the screen minus the
 * status bar, navigation bar and IME insets, and caps its max height.
 */
@Composable
fun KnoxDropdown(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    anchor: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = KnoxTheme.colors
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val topInset = WindowInsets.safeDrawing.getTop(density)
    val bottomInset = WindowInsets.safeDrawing.getBottom(density)
    val availableHeightPx = (with(density) { configuration.screenHeightDp.dp.toPx() } - topInset - bottomInset)
        .coerceAtLeast(0f)
    val maxHeight = with(density) { (availableHeightPx * 0.9f).toDp() }

    Box(modifier) {
        anchor()
        var shown by remember { mutableStateOf(expanded) }
        val progress = remember { Animatable(if (expanded) 0f else 1f) }
        LaunchedEffect(expanded) {
            if (expanded) {
                shown = true
                progress.animateTo(0f, tween(150, easing = FastOutSlowInEasing))
            } else if (shown) {
                progress.animateTo(1f, tween(100, easing = FastOutLinearInEasing))
                shown = false
            }
        }
        if (shown) {
            Popup(
                popupPositionProvider = remember(topInset, bottomInset) {
                    DropdownPositionProvider(topInset, bottomInset)
                },
                onDismissRequest = onDismiss,
                properties = PopupProperties(focusable = true),
            ) {
                Column(
                    Modifier
                        .widthIn(min = 200.dp, max = 300.dp)
                        .heightIn(max = maxHeight)
                        .graphicsLayer {
                            val p = progress.value
                            alpha = 1f - p
                            scaleX = 0.92f + 0.08f * (1f - p)
                            scaleY = 0.92f + 0.08f * (1f - p)
                            transformOrigin = TransformOrigin(0f, 0f)
                        }
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.settingsCard)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 6.dp),
                    content = content,
                )
            }
        }
    }
}

/**
 * Shared disclosure row + body. The header content is laid out in a Row and a
 * chevron is appended, so every accordion (thinking, details, compaction)
 * looks and behaves the same.
 */
@Composable
fun KnoxAccordion(
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    header: @Composable RowScope.() -> Unit,
    body: @Composable ColumnScope.() -> Unit,
) {
    val colors = KnoxTheme.colors
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "accordionChevron")
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { onToggle() }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            header()
            Spacer(Modifier.width(6.dp))
            KnoxIcon(
                Icons.Outlined.KeyboardArrowDown,
                null,
                Modifier.size(18.dp).rotate(rotation),
                colors.textSecondary,
            )
        }
        AccordionBodyAnimation(expanded = expanded) {
            Column { body() }
        }
    }
}

/**
 * Measures the accordion body at its final size and animates only the visible
 * clipped height. Streaming content growth is never height-animated, and the
 * body is never remeasured with a smaller constraint mid-animation.
 */
@Composable
private fun AccordionBodyAnimation(
    expanded: Boolean,
    content: @Composable () -> Unit,
) {
    var retained by remember { mutableStateOf(expanded) }
    LaunchedEffect(expanded) {
        if (expanded) retained = true
    }
    val fraction by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = tween(200),
        finishedListener = { if (!expanded) retained = false },
        label = "accordionBodyHeight",
    )
    if (!retained) return
    Box(
        Modifier
            .fillMaxWidth()
            .clipToBounds()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(
                    constraints.copy(maxHeight = Constraints.Infinity),
                )
                val visibleHeight = (placeable.height * fraction)
                    .roundToInt()
                    .coerceIn(0, placeable.height)
                layout(placeable.width, visibleHeight) {
                    placeable.placeRelative(0, 0)
                }
            },
    ) {
        content()
    }
}

private class DropdownPositionProvider(
    private val topInsetPx: Int,
    private val bottomInsetPx: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val minY = topInsetPx
        val maxY = windowSize.height - bottomInsetPx
        val below = anchorBounds.bottom
        val above = anchorBounds.top - popupContentSize.height
        val y = when {
            below + popupContentSize.height <= maxY -> below
            above >= minY -> above
            else -> (maxY - popupContentSize.height).coerceAtLeast(minY)
        }
        val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val x = anchorBounds.left.coerceIn(0, maxX)
        return IntOffset(x, y)
    }
}
