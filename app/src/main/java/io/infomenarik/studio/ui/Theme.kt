package io.infomenarik.studio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object StudioColors {
    val Ink = Color(0xFF101116)
    val Panel = Color(0xFF17171B)
    val Panel2 = Color(0xFF1D1E24)
    val Canvas = Color(0xFFF2EFE7)
    val Coral = Color(0xFFFF5A3D)
    val Cobalt = Color(0xFF3457D5)
    val Lime = Color(0xFFD8EF69)
    val SoftWhite = Color(0xFFF8F6F0)
    val Muted = Color(0xFF99979A)
    val Lavender = Color(0xFFA48BDA)
    val Line = Color(0xFF2A2B33)
}

private val StudioScheme = darkColorScheme(
    primary = StudioColors.Coral,
    onPrimary = Color(0xFF1A0B08),
    primaryContainer = Color(0xFF3B1812),
    onPrimaryContainer = StudioColors.Coral,
    secondary = StudioColors.Lime,
    onSecondary = Color(0xFF1C2200),
    secondaryContainer = Color(0xFF2A3110),
    onSecondaryContainer = StudioColors.Lime,
    tertiary = StudioColors.Cobalt,
    onTertiary = StudioColors.SoftWhite,
    tertiaryContainer = Color(0xFF1A2347),
    onTertiaryContainer = Color(0xFFB9C6FF),
    background = StudioColors.Ink,
    onBackground = StudioColors.SoftWhite,
    surface = StudioColors.Panel,
    onSurface = StudioColors.SoftWhite,
    surfaceVariant = StudioColors.Panel2,
    onSurfaceVariant = StudioColors.Muted,
    outline = StudioColors.Line,
    outlineVariant = Color(0xFF22232A),
    error = Color(0xFFFF8F7C),
    onError = Color(0xFF2A0F0A),
    errorContainer = Color(0xFF2A1512),
    onErrorContainer = Color(0xFFFFC4B8)
)

private val StudioTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Black,
        fontSize = 32.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.8).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 24.sp,
        lineHeight = 27.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 24.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 19.sp,
        lineHeight = 22.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 13.sp,
        letterSpacing = 0.2.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
        letterSpacing = 0.8.sp
    )
)

@Composable
fun ContentStudioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = StudioScheme,
        typography = StudioTypography,
        content = content
    )
}
