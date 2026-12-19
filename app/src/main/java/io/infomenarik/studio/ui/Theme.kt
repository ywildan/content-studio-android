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

/**
 * "Meja Produksi" — studio console gelap profesional.
 * Slate netral sebagai kanvas, lime sebagai satu-satunya aksen aksi/status siap,
 * amber untuk peringatan, sky untuk tautan/info, coral untuk bahaya.
 */
object StudioColors {
    val Ink = Color(0xFF0D1114)        // latar aplikasi
    val Panel = Color(0xFF161D22)      // kartu utama
    val Panel2 = Color(0xFF1E282F)     // kartu sisipan / kontrol
    val Canvas = Color(0xFF10161B)     // bidang teks & blok kode
    val Lime = Color(0xFFB8F04D)       // aksen utama: aksi + status siap
    val LimeSoft = Color(0xFF24351A)   // wadah lime redup
    val Amber = Color(0xFFFFB454)      // peringatan / menunggu
    val Coral = Color(0xFFFF7A6B)      // bahaya / gagal
    val Cobalt = Color(0xFF6EC1E4)     // info / tautan
    val SoftWhite = Color(0xFFEEF3F1)  // teks utama
    val Muted = Color(0xFF97A6AD)      // teks sekunder
    val Lavender = Color(0xFFC9D6CE)
    val Line = Color(0xFF2A363E)       // garis tepi
}

private val StudioScheme = darkColorScheme(
    primary = StudioColors.Lime,
    onPrimary = Color(0xFF16210A),
    primaryContainer = StudioColors.LimeSoft,
    onPrimaryContainer = Color(0xFFD8F7A8),
    secondary = Color(0xFFD8F7A8),
    onSecondary = Color(0xFF1D2B10),
    secondaryContainer = Color(0xFF26343C),
    onSecondaryContainer = StudioColors.SoftWhite,
    tertiary = StudioColors.Cobalt,
    onTertiary = Color(0xFF0B2231),
    tertiaryContainer = Color(0xFF17303F),
    onTertiaryContainer = Color(0xFFC4E6F5),
    background = StudioColors.Ink,
    onBackground = StudioColors.SoftWhite,
    surface = StudioColors.Panel,
    onSurface = StudioColors.SoftWhite,
    surfaceVariant = StudioColors.Panel2,
    onSurfaceVariant = StudioColors.Muted,
    surfaceContainer = StudioColors.Panel,
    surfaceContainerHigh = StudioColors.Panel2,
    outline = StudioColors.Line,
    outlineVariant = Color(0xFF212C33),
    error = StudioColors.Coral,
    onError = Color(0xFF33120D),
    errorContainer = Color(0xFF3A1D18),
    onErrorContainer = Color(0xFFFFD2CB)
)

private val Sans = FontFamily.SansSerif

private val StudioTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 33.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Bold,
        fontSize = 23.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 22.sp
    ),
    titleMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    titleSmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.5.sp,
        lineHeight = 18.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
        letterSpacing = 0.9.sp
    ),
    labelSmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Bold,
        fontSize = 10.sp,
        letterSpacing = 0.7.sp
    )
)

private val StudioShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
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
