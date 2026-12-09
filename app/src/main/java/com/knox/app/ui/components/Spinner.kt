package com.knox.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.knox.app.ui.theme.KnoxTheme
import com.knox.app.ui.theme.scaledSp

/** Small custom progress spinner (no Material components). */
@Composable
fun KnoxSpinner(
    modifier: Modifier = Modifier,
    color: Color = KnoxTheme.colors.accent,
    size: Dp = 16.dp,
) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 800, easing = LinearEasing)),
        label = "spinnerAngle",
    )
    Canvas(modifier.size(size).rotate(angle)) {
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 270f,
            useCenter = false,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}


/**
 * The single "waiting" row: a spinner plus a shimmering label. Used for
 * "Loading..." while a provider connects and "Loading <model>..." while the
 * local engine starts, so only one such line is ever shown.
 */
@Composable
fun LoadingRow(label: String = "Loading...", modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    AnimatedVisibility(
        visible = shown,
        enter = fadeIn(tween(150)),
        modifier = modifier,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 24.dp)
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = "Loading response"
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KnoxSpinner(size = 16.dp, color = Color(0xFF8E8E93))
            Spacer(Modifier.width(8.dp))
            ShimmerText(
                text = label,
                style = KnoxTheme.typography.secondary.copy(fontSize = scaledSp(15f)),
                color = KnoxTheme.colors.textSecondary,
            )
        }
    }
}
