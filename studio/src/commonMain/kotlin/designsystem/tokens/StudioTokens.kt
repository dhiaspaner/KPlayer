package designsystem.tokens

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class StudioColors(
    val background: Color = Color(color = 0xff090c10),
    val surface: Color = Color(color = 0xff11171d),
    val surfaceElevated: Color = Color(color = 0xff1b242d),
    val primary: Color = Color(color = 0xff22d3ee),
    val onPrimary: Color = Color(color = 0xff090c10),
    val primaryPressed: Color = Color(color = 0xff0891b2),
    val primaryHighlight: Color = Color(color = 0xffa5f3fc),
    val textPrimary: Color = Color(color = 0xfff1f5f9),
    val textSecondary: Color = Color(color = 0xff94a3b8),
    val outline: Color = Color(color = 0xff26333f),
    val success: Color = Color(color = 0xff34d399),
    val warning: Color = Color(color = 0xfffbbf24),
    val error: Color = Color(color = 0xfffb7185),
)

@Immutable
data class StudioTypography(
    val display: TextStyle = TextStyle(fontSize = 46.sp, letterSpacing = (-2).sp, fontWeight = FontWeight.Bold),
    val title: TextStyle = TextStyle(fontSize = 24.sp, letterSpacing = (-0.7).sp, fontWeight = FontWeight.SemiBold),
    val body: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    val label: TextStyle = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    val mono: TextStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, letterSpacing = 0.4.sp),
)

@Immutable
data class StudioSpacing(
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 16.dp,
    val lg: Dp = 24.dp,
    val xl: Dp = 32.dp,
)

@Immutable
data class StudioShapes(
    val small: RoundedCornerShape = RoundedCornerShape(size = 4.dp),
    val panel: RoundedCornerShape = RoundedCornerShape(size = 8.dp),
    val pill: RoundedCornerShape = RoundedCornerShape(percent = 50),
)

@Immutable
data class StudioDimensions(
    val control: Dp = 48.dp,
    val track: Dp = 4.dp,
    val thumb: Dp = 14.dp,
    val indicator: Dp = 20.dp,
)

@Immutable
data class StudioBorders(
    val hairline: Dp = 1.dp,
    val focus: Dp = 2.dp,
)

@Immutable
data class StudioMotion(
    val feedbackMillis: Int = 110,
    val cycleMillis: Int = 1000,
    val transitionMillis: Int = 170,
    val animateIndicators: Boolean = true,
)
