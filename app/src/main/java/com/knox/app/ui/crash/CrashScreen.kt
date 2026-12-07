package com.knox.app.ui.crash

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.knox.app.ui.components.KText
import com.knox.app.ui.components.KnoxIcon
import com.knox.app.util.copyToClipboard
import com.knox.app.util.toast

private val Background = Color(0xFF0F0F0F)
private val CardBackground = Color(0xFF1C1C1C)
private val BorderColor = Color(0xFF333333)
private val DangerColor = Color(0xFFFF5C5C)
private val AccentColor = Color(0xFF4D6BFE)
private val SecondaryColor = Color(0xFF8E8E93)
private val OutlinedButtonColor = Color(0xFF262626)

@Composable
fun CrashScreen(
    report: String?,
    onExit: () -> Unit,
    onRestart: () -> Unit,
) {
    val context = LocalContext.current
    val headline = remember(report) { report?.let(::headlineOf) }
    val rest = remember(report) { report?.let(::restOf) }

    Column(
        Modifier
            .fillMaxSize()
            .background(Background),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KnoxIcon(Icons.Outlined.WarningAmber, null, Modifier.size(30.dp), DangerColor)
                Spacer(Modifier.width(12.dp))
                KText(
                    "Knox crashed",
                    color = Color.White,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 24.sp,
                    ),
                )
            }
            Spacer(Modifier.height(8.dp))
            KText(
                "Something went wrong and the app had to stop.",
                color = SecondaryColor,
                style = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 15.sp),
            )
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(CardBackground)
                .border(1.dp, BorderColor, RoundedCornerShape(20.dp)),
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KText(
                        "Error output",
                        color = SecondaryColor,
                        style = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 13.sp),
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                context.copyToClipboard(report ?: "No error details available")
                                context.toast("Copied")
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        KnoxIcon(Icons.Outlined.ContentCopy, "Copy error output", Modifier.size(18.dp), SecondaryColor)
                    }
                }

                if (report.isNullOrBlank()) {
                    BasicText(
                        text = "No error details available",
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        style = monoStyle(SecondaryColor),
                    )
                } else {
                    SelectionContainer {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                                .verticalScroll(rememberScrollState())
                                .horizontalScroll(rememberScrollState()),
                        ) {
                            BasicText(text = headline.orEmpty(), style = monoStyle(Color.White), softWrap = false)
                            BasicText(text = rest.orEmpty(), style = monoStyle(SecondaryColor), softWrap = false)
                        }
                    }
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CrashButton(
                text = "Exit",
                onClick = onExit,
                filled = false,
                modifier = Modifier.weight(1f),
            )
            CrashButton(
                text = "Restart",
                onClick = onRestart,
                filled = true,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CrashButton(
    text: String,
    onClick: () -> Unit,
    filled: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(20.dp)
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .height(52.dp)
            .clip(shape)
            .background(if (filled) AccentColor else OutlinedButtonColor)
            .border(1.dp, if (filled) Color.Transparent else BorderColor, shape)
            .alpha(if (pressed) 0.8f else 1f)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = { onClick() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        KText(
            text,
            color = Color.White,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
            ),
        )
    }
}

private fun monoStyle(color: Color) =
    TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = color)

/** The first line of the stack trace: the exception class and message. */
private fun headlineOf(report: String): String {
    val traceStart = traceStart(report)
    val newline = report.indexOf('\n', traceStart)
    return if (newline >= 0) report.substring(traceStart, newline) else report.substring(traceStart)
}

/** Everything but the headline line (metadata header plus the rest of the trace). */
private fun restOf(report: String): String {
    val traceStart = traceStart(report)
    val newline = report.indexOf('\n', traceStart)
    return if (newline >= 0) report.removeRange(traceStart, newline + 1) else report.substring(0, traceStart)
}

private fun traceStart(report: String): Int {
    val separator = report.indexOf("\n\n")
    return if (separator >= 0) separator + 2 else 0
}
