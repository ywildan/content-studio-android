package io.infomenarik.studio.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object StudioColors {
    val Ink = Color(0xFF040906)
    val Panel = Color(0xFF08110B)
    val Panel2 = Color(0xFF0C1710)
    val Canvas = Color(0xFF0A150D)
    val Coral = Color(0xFFFF7B72)
    val Cobalt = Color(0xFF6FD3C0)
    val Lime = Color(0xFF7CF59A)
    val SoftWhite = Color(0xFFD8F3DF)
    val Muted = Color(0xFF6E8F78)
    val Lavender = Color(0xFFB6E3BD)
    val Line = Color(0xFF1C3324)
}

private val StudioScheme = darkColorScheme(
    primary = StudioColors.Lime,
    onPrimary = StudioColors.Ink,
    primaryContainer = Color(0xFF12301C),
    onPrimaryContainer = StudioColors.Lime,
    secondary = Color(0xFFA6F0B8),
    onSecondary = StudioColors.Ink,
    secondaryContainer = Color(0xFF14301E),
    onSecondaryContainer = StudioColors.Lime,
    tertiary = StudioColors.Cobalt,
    onTertiary = StudioColors.Ink,
    tertiaryContainer = Color(0xFF0E2A25),
    onTertiaryContainer = Color(0xFFA9E8DD),
    background = StudioColors.Ink,
    onBackground = StudioColors.SoftWhite,
    surface = StudioColors.Panel,
    onSurface = StudioColors.SoftWhite,
    surfaceVariant = StudioColors.Panel2,
    onSurfaceVariant = StudioColors.Muted,
    outline = StudioColors.Line,
    outlineVariant = Color(0xFF13251A),
    error = Color(0xFFFF837A),
    onError = StudioColors.Ink,
    errorContainer = Color(0xFF2A1210),
    onErrorContainer = Color(0xFFFFC4BE)
)

private val Mono = FontFamily.Monospace

private val StudioTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.2).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Bold,
        fontSize = 21.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 23.sp
    ),
    titleLarge = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        lineHeight = 22.sp
    ),
    titleMedium = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    bodySmall = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Bold,
        fontSize = 12.5.sp,
        letterSpacing = 0.2.sp
    ),
    labelMedium = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
        letterSpacing = 0.8.sp
    )
)

private val StudioShapes = Shapes(
    extraSmall = RoundedCornerShape(1.dp),
    small = RoundedCornerShape(2.dp),
    medium = RoundedCornerShape(2.dp),
    large = RoundedCornerShape(2.dp),
    extraLarge = RoundedCornerShape(2.dp)
)

@Composable
fun ContentStudioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = StudioScheme,
        typography = StudioTypography,
        shapes = StudioShapes,
        content = content
    )
}
