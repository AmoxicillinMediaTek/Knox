package com.knox.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class KnoxColors(
    val background: Color,
    val surface: Color,
    val border: Color,
    val settingsBackground: Color,
    val settingsCard: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val accentChipBg: Color,
    val danger: Color,
    val scrim: Color,
    val codeBackground: Color,
    val userBubble: Color,
    val onAccent: Color,
    val modelSheetSurface: Color,
    val modelSheetBorder: Color,
    val modelSheetHandle: Color,
    val modelCardBorder: Color,
    val modelChipBg: Color,
    val modelChipText: Color,
    val modelSliderActive: Color,
    val modelSliderInactive: Color,
    val modelSliderDot: Color,
    val modelSliderThumb: Color,
    val modelSelected: Color,
    val errorSurface: Color,
    val errorBorder: Color,
    val errorTitle: Color,
    val errorBody: Color,
    val noticeText: Color,
    val detailBackground: Color,
    val contextTrack: Color,
    val contextProgress: Color,
    val contextAmber: Color,
    val contextRed: Color,
)

val KnoxDarkColors = KnoxColors(
    background = Color(0xFF0F0F0F),
    surface = Color(0xFF262626),
    border = Color(0xFF333333),
    settingsBackground = Color(0xFF1C1C1C),
    settingsCard = Color(0xFF2A2A2A),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF8E8E93),
    accent = Color(0xFF4D6BFE),
    accentChipBg = Color(0xFF1A2547),
    danger = Color(0xFFFF5C5C),
    scrim = Color(0x99000000),
    codeBackground = Color(0xFF1A1A1A),
    userBubble = Color(0xFF262626),
    onAccent = Color(0xFFFFFFFF),
    modelSheetSurface = Color(0xFF000000),
    modelSheetBorder = Color(0xFF2E2E2E),
    modelSheetHandle = Color(0xFFC7C7CC),
    modelCardBorder = Color(0xFF3A3A3A),
    modelChipBg = Color(0xFF004A64),
    modelChipText = Color(0xFFBFE8FF),
    modelSliderActive = Color(0xFF7DD3FC),
    modelSliderInactive = Color(0xFF004A64),
    modelSliderDot = Color(0xFF6FB5D3),
    modelSliderThumb = Color(0xFFA8DEFF),
    modelSelected = Color(0xFF374A57),
    errorSurface = Color(0xFF2A1717),
    errorBorder = Color(0xFFFF5C5C),
    errorTitle = Color(0xFFFFFFFF),
    errorBody = Color(0xFFD0D0D0),
    noticeText = Color(0xFF8E8E93),
    detailBackground = Color(0xFF1C1C1C),
    contextTrack = Color(0xFF004A64),
    contextProgress = Color(0xFF7DD3FC),
    contextAmber = Color(0xFFFBBF24),
    contextRed = Color(0xFFFF5C5C),
)

val KnoxLightColors = KnoxColors(
    background = Color(0xFFF7F7F9),
    surface = Color(0xFFFFFFFF),
    border = Color(0xFFDADADE),
    settingsBackground = Color(0xFFF0F0F3),
    settingsCard = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF101014),
    textSecondary = Color(0xFF6E6E76),
    accent = Color(0xFF3355EE),
    accentChipBg = Color(0xFFE4E9FF),
    danger = Color(0xFFD92D2D),
    scrim = Color(0x66000000),
    codeBackground = Color(0xFFEDEDF0),
    userBubble = Color(0xFFE9E9EE),
    onAccent = Color(0xFFFFFFFF),
    modelSheetSurface = Color(0xFFFFFFFF),
    modelSheetBorder = Color(0xFFD0D0D0),
    modelSheetHandle = Color(0xFFB0B0B8),
    modelCardBorder = Color(0xFFD0D0D0),
    modelChipBg = Color(0xFFD6F0FF),
    modelChipText = Color(0xFF00536F),
    modelSliderActive = Color(0xFF0288D1),
    modelSliderInactive = Color(0xFFCDE9F5),
    modelSliderDot = Color(0xFF7FB6CE),
    modelSliderThumb = Color(0xFF81D4FA),
    modelSelected = Color(0xFFCFD8DC),
    errorSurface = Color(0xFFFDECEC),
    errorBorder = Color(0xFFC62828),
    errorTitle = Color(0xFF101014),
    errorBody = Color(0xFF5C2A2A),
    noticeText = Color(0xFF6E6E76),
    detailBackground = Color(0xFFF2F2F4),
    contextTrack = Color(0xFFCDE9F5),
    contextProgress = Color(0xFF0288D1),
    contextAmber = Color(0xFFB7791F),
    contextRed = Color(0xFFC62828),
)

@Immutable
data class KnoxTypography(
    val greeting: TextStyle,
    val title: TextStyle,
    val row: TextStyle,
    val body: TextStyle,
    val secondary: TextStyle,
    val small: TextStyle,
    val code: TextStyle,
)

fun knoxTypography(scale: Float): KnoxTypography {
    val s = scale.coerceIn(0.7f, 2.0f)
    return KnoxTypography(
        greeting = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Bold,
            fontSize = (24f * s).sp,
        ),
        title = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Bold,
            fontSize = (20f * s).sp,
        ),
        row = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = (18f * s).sp,
        ),
        body = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = (16f * s).sp,
        ),
        secondary = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = (15f * s).sp,
        ),
        small = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = (13f * s).sp,
        ),
        code = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Normal,
            fontSize = (14f * s).sp,
        ),
    )
}

@Immutable
data class KnoxShapes(
    val composer: RoundedCornerShape = RoundedCornerShape(28.dp),
    val card: RoundedCornerShape = RoundedCornerShape(20.dp),
    val bubble: RoundedCornerShape = RoundedCornerShape(20.dp),
    val sheet: RoundedCornerShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    val chip: RoundedCornerShape = RoundedCornerShape(50),
    val iconButton: RoundedCornerShape = RoundedCornerShape(50),
)

val LocalKnoxColors = staticCompositionLocalOf { KnoxDarkColors }
val LocalKnoxTypography = staticCompositionLocalOf { knoxTypography(1f) }
val LocalKnoxShapes = staticCompositionLocalOf { KnoxShapes() }
val LocalFontScale = staticCompositionLocalOf { 1f }

object KnoxTheme {
    val colors: KnoxColors
        @Composable @ReadOnlyComposable get() = LocalKnoxColors.current

    val typography: KnoxTypography
        @Composable @ReadOnlyComposable get() = LocalKnoxTypography.current

    val shapes: KnoxShapes
        @Composable @ReadOnlyComposable get() = LocalKnoxShapes.current

    val fontScale: Float
        @Composable @ReadOnlyComposable get() = LocalFontScale.current
}

@Composable
fun KnoxTheme(
    darkTheme: Boolean,
    fontScale: Float,
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) KnoxDarkColors else KnoxLightColors
    val typography = remember(fontScale) { knoxTypography(fontScale) }
    CompositionLocalProvider(
        LocalKnoxColors provides colors,
        LocalKnoxTypography provides typography,
        LocalKnoxShapes provides KnoxShapes(),
        LocalFontScale provides fontScale,
        content = content,
    )
}

/** Multiplies a base sp value by the active font scale. */
@Composable
@ReadOnlyComposable
fun scaledSp(base: Float) = (base * LocalFontScale.current).sp