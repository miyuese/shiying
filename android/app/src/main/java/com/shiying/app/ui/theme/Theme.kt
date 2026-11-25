package com.shiying.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 色彩体系沿用 PC 端的「暗房·电影感」：近黑墨底 + 电蓝→紫的冷调高光。
 *
 * 但版式做了手机化调整——PC 侧边栏宽 400px 撑得住 40px 的超大标题和 01–05 区块编号，
 * 手机屏幕撑不住：同样字号会把首屏塞满，区块编号在小屏上还会显得像任务清单。
 * 所以保留色板、圆角、发丝线这些「气质」，砍掉超大字号和编号，改用更适合单手操作的密度。
 */
object Ink {
    val Base = Color(0xFF0A0A0C)
    val Surface = Color(0xFF121216)
    val SurfaceHigh = Color(0xFF1A1A21)
    val Line = Color(0x14FFFFFF)
    val TextPrimary = Color(0xFFF2F2F5)
    val TextSecondary = Color(0xFF9A9AA6)
    val TextTertiary = Color(0xFF5C5C68)
    val Blue = Color(0xFF4C7DF0)
    val Violet = Color(0xFFB985F4)
    val Coral = Color(0xFFE0653C)
    val Green = Color(0xFF3FA57A)
}

private val Colors = darkColorScheme(
    primary = Ink.Blue,
    onPrimary = Color.White,
    secondary = Ink.Violet,
    onSecondary = Color.White,
    background = Ink.Base,
    onBackground = Ink.TextPrimary,
    surface = Ink.Surface,
    onSurface = Ink.TextPrimary,
    surfaceVariant = Ink.SurfaceHigh,
    onSurfaceVariant = Ink.TextSecondary,
    outline = Ink.Line,
    outlineVariant = Ink.Line,
    error = Ink.Coral,
    onError = Color.White,
)

private val AppTypography = Typography(
    displaySmall = TextStyle(
        fontSize = 30.sp,
        lineHeight = 36.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = (-0.6).sp,
    ),
    headlineMedium = TextStyle(
        fontSize = 21.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontSize = 17.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Medium,
    ),
    titleMedium = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Medium,
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 23.sp,
        fontWeight = FontWeight.Normal,
    ),
    bodyMedium = TextStyle(
        fontSize = 13.5.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Normal,
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal,
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp,
    ),
    /** micro-label：高字距小字，PC 端区块标签的延续。 */
    labelSmall = TextStyle(
        fontSize = 10.5.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 1.6.sp,
    ),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun ShiYingTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Colors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
