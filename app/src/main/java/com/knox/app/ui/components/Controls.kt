package com.knox.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector as VectorIcon
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.knox.app.ui.theme.KnoxTheme

/* ------------------------------------------------------------------ text */

@Composable
fun KText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = KnoxTheme.colors.textPrimary,
    style: TextStyle = KnoxTheme.typography.body,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    textAlign: TextAlign? = null,
) {
    val finalStyle = if (textAlign != null) {
        style.copy(color = color, textAlign = textAlign)
    } else {
        style.copy(color = color)
    }
    BasicText(
        text = text,
        modifier = modifier,
        style = finalStyle,
        maxLines = maxLines,
        overflow = overflow,
    )
}

/* ----------------------------------------------------------------- icons */

@Composable
fun KnoxIcon(
    painter: Painter,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color? = KnoxTheme.colors.textPrimary,
) {
    Image(
        painter = painter,
        contentDescription = contentDescription,
        modifier = modifier,
        colorFilter = tint?.let { ColorFilter.tint(it) },
    )
}

@Composable
fun KnoxIcon(
    imageVector: VectorIcon,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color? = KnoxTheme.colors.textPrimary,
) {
    KnoxIcon(rememberVectorPainter(imageVector), contentDescription, modifier, tint)
}

@Composable
fun KnoxIcon(
    @DrawableRes resId: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color? = KnoxTheme.colors.textPrimary,
) {
    KnoxIcon(painterResource(resId), contentDescription, modifier, tint)
}

/* -------------------------------------------------------------- shimmer */

@Composable
fun ShimmerText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = KnoxTheme.colors.textSecondary,
) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "shimmerAlpha",
    )
    KText(text, modifier = modifier, color = color.copy(alpha = alpha), style = style)
}

/* -------------------------------------------------------------- buttons */

@Composable
fun KnoxIconButton(
    imageVector: VectorIcon,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = KnoxTheme.colors.textPrimary,
    background: Color = Color.Transparent,
    borderColor: Color? = null,
    size: Dp = 40.dp,
    iconSize: Dp = 22.dp,
    enabled: Boolean = true,
) {
    val shape = KnoxTheme.shapes.iconButton
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .then(if (background != Color.Transparent) Modifier.background(background) else Modifier)
            .then(if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier)
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        KnoxIcon(imageVector, contentDescription, Modifier.size(iconSize), tint)
    }
}

@Composable
fun KnoxButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    enabled: Boolean = true,
    danger: Boolean = false,
    leading: VectorIcon? = null,
    cornerRadius: Dp = 16.dp,
) {
    val colors = KnoxTheme.colors
    val shape = RoundedCornerShape(cornerRadius)
    val bg = when {
        !enabled -> colors.surface
        filled && danger -> colors.danger
        filled -> colors.accent
        else -> Color.Transparent
    }
    val fg = when {
        !enabled -> colors.textSecondary
        filled -> colors.onAccent
        danger -> colors.danger
        else -> colors.accent
    }
    Row(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .then(
                if (!filled) {
                    Modifier.border(1.dp, if (danger) colors.danger else colors.border, shape)
                } else {
                    Modifier
                },
            )
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (leading != null) {
            KnoxIcon(leading, null, Modifier.size(18.dp), fg)
            Spacer(Modifier.width(8.dp))
        }
        KText(text, color = fg, style = KnoxTheme.typography.body, maxLines = 1)
    }
}

/* --------------------------------------------------------------- switch */

@Composable
fun KnoxSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = KnoxTheme.colors
    val trackWidth = 52.dp
    val trackHeight = 30.dp
    val thumb = 22.dp
    val progress by animateFloatAsState(if (checked) 1f else 0f, label = "switchProgress")
    Box(
        modifier = modifier
            .size(trackWidth, trackHeight)
            .clip(RoundedCornerShape(trackHeight / 2))
            .background(if (checked) colors.accent else colors.border)
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled) { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart,
    ) {
        val targetOffset = if (checked) trackWidth - thumb - 4.dp else 4.dp
        val offset by animateDpAsState(targetOffset, label = "switchOffset")
        Box(
            Modifier
                .offset(x = offset)
                .size(thumb)
                .clip(RoundedCornerShape(thumb / 2))
                .background(Color.White)
                .alpha(0.55f + 0.45f * progress),
        )
    }
}

/* ---------------------------------------------------------------- radio */

@Composable
fun KnoxRadio(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KnoxTheme.colors
    Box(
        modifier = modifier
            .size(24.dp)
            .clip(RoundedCornerShape(50))
            .border(2.dp, if (selected) colors.accent else colors.textSecondary, RoundedCornerShape(50))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(50)).background(colors.accent))
        }
    }
}

/* --------------------------------------------------------------- slider */

@Composable
fun KnoxSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
) {
    val colors = KnoxTheme.colors
    var trackWidth by remember { mutableStateOf(1f) }
    val span = (valueRange.endInclusive - valueRange.start).takeIf { it != 0f } ?: 1f
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .onSizeChanged { trackWidth = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(enabled, valueRange) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    onValueChange(valueRange.start + (down.position.x / trackWidth).coerceIn(0f, 1f) * span)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        onValueChange(valueRange.start + (change.position.x / trackWidth).coerceIn(0f, 1f) * span)
                        change.consume()
                    }
                }
            },
    ) {
        val trackHeight = 4.dp.toPx()
        val radius = 9.dp.toPx()
        val cy = size.height / 2f
        val usable = (size.width - radius * 2f).coerceAtLeast(0f)
        val cx = radius + usable * fraction
        drawRoundRect(
            color = colors.border,
            topLeft = Offset(0f, cy - trackHeight / 2f),
            size = Size(size.width, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f),
        )
        drawRoundRect(
            color = colors.accent,
            topLeft = Offset(0f, cy - trackHeight / 2f),
            size = Size(cx, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f),
        )
        drawCircle(color = colors.accent, radius = radius, center = Offset(cx, cy))
    }
}

/* ------------------------------------------------------- accent pills */

@Composable
fun AccentPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = true,
    leading: VectorIcon? = null,
) {
    val colors = KnoxTheme.colors
    val shape = RoundedCornerShape(50)
    val bg = if (selected) colors.accentChipBg else colors.surface
    val fg = if (selected) colors.accent else colors.textSecondary
    Row(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, if (selected) colors.accent else colors.border, shape)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            KnoxIcon(leading, null, Modifier.size(16.dp), fg)
            Spacer(Modifier.width(6.dp))
        }
        KText(text, color = fg, style = KnoxTheme.typography.secondary, maxLines = 1)
    }
}

@Composable
fun ChevronPill(
    text: String,
    onClick: () -> Unit,
    chevron: VectorIcon,
    modifier: Modifier = Modifier,
) {
    val colors = KnoxTheme.colors
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.border, shape)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KText(
            text,
            color = colors.textPrimary,
            style = KnoxTheme.typography.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(6.dp))
        KnoxIcon(chevron, null, Modifier.size(16.dp), colors.textSecondary)
    }
}
