package com.knox.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.knox.app.ui.theme.KnoxTheme

/**
 * The shared monospace follow-the-end block. While [running] (and [followEnd])
 * it follows the end of the text unless the user drags; dragging stops
 * following and a 32dp jump button appears. The follow threshold is 24dp. Used
 * by the bash tool console and the IDE run output panel.
 */
@Composable
fun FollowEndBlock(
    text: String,
    running: Boolean,
    modifier: Modifier = Modifier,
    maxHeight: Dp = 240.dp,
    header: String? = null,
    annotated: AnnotatedString? = null,
    textColor: androidx.compose.ui.graphics.Color = KnoxTheme.colors.textPrimary,
    headerColor: androidx.compose.ui.graphics.Color = KnoxTheme.colors.textSecondary,
    onTapOffset: ((Int) -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    /**
     * Follow the end of the text while it grows. It is off for a finished
     * command: the block then opens at the top and keeps its position when
     * the command ends.
     */
    followEnd: Boolean = running,
) {
    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    val density = LocalDensity.current
    val thresholdPx = with(density) { 24.dp.toPx() }
    val active = running && followEnd
    val controller = remember(vertical) {
        FollowEndController(
            scrollState = vertical,
            active = active,
            thresholdPx = thresholdPx,
        )
    }
    SideEffect { controller.active = active }
    LaunchedEffect(controller) { controller.run() }

    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val tapState = rememberUpdatedState(onTapOffset)
    val longPressState = rememberUpdatedState(onLongPress)

    Box(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .clip(RoundedCornerShape(10.dp))
                .background(androidx.compose.ui.graphics.Color(0xFF1C1C1C))
                .horizontalScroll(horizontal),
        ) {
            Column(
                Modifier
                    .verticalScroll(vertical)
                    .padding(10.dp),
            ) {
                if (header != null) {
                    BasicText(
                        text = header,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = headerColor,
                        ),
                        softWrap = false,
                    )
                    if (text.isNotEmpty() || annotated != null) Spacer(Modifier.height(6.dp))
                }
                val tapModifier = if (onTapOffset != null || onLongPress != null) {
                    Modifier.pointerInput(Unit) {
                        detectTapGestures(
                            onLongPress = { longPressState.value?.invoke() },
                            onTap = { position ->
                                val currentLayout = layout
                                if (currentLayout != null && tapState.value != null) {
                                    tapState.value?.invoke(currentLayout.getOffsetForPosition(position))
                                }
                            },
                        )
                    }
                } else {
                    Modifier
                }
                val style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = textColor,
                )
                if (annotated != null) {
                    BasicText(
                        text = annotated,
                        modifier = tapModifier,
                        style = style,
                        softWrap = false,
                        onTextLayout = { layout = it },
                    )
                } else {
                    BasicText(
                        text = text,
                        modifier = tapModifier,
                        style = style,
                        softWrap = false,
                        onTextLayout = { layout = it },
                    )
                }
            }
        }
        if (!controller.follow && active) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .size(32.dp)
                    .clip(RoundedCornerShape(50))
                    .background(androidx.compose.ui.graphics.Color(0xFF262626))
                    .border(1.dp, androidx.compose.ui.graphics.Color(0xFF333333), RoundedCornerShape(50))
                    .clickable { controller.jumpToEnd() },
                contentAlignment = Alignment.Center,
            ) {
                KnoxIcon(
                    Icons.Outlined.ArrowDownward,
                    "Jump to end",
                    Modifier.size(18.dp),
                    androidx.compose.ui.graphics.Color.White,
                )
            }
        }
    }
}
