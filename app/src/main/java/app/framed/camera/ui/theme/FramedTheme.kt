package app.framed.camera.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object FramedColors {
    val Obsidian = Color(0xFF0B0B0D)
    val DarkroomSurface = Color(0xFF141418)
    val ElevatedSurface = Color(0xFF1D1D23)
    val HairlineBorder = Color(0xFF2C2C35)

    val TungstenAmber = Color(0xFFE8B059)
    val TungstenGlow = Color(0xFFF6CB7B)
    val FilmCrimson = Color(0xFFD9534F)
    val AlignedEmerald = Color(0xFF54C788)

    val Alabaster = Color(0xFFF4F2EC)
    val WarmGray = Color(0xFFA09D94)
    val MutedAsh = Color(0xFF676560)

    val PaperCream = Color(0xFFF3EFE6)
    val NegativeBlack = Color(0xFF11100F)
}

private val FramedDarkScheme = darkColorScheme(
    primary = FramedColors.TungstenAmber,
    onPrimary = FramedColors.Obsidian,
    primaryContainer = Color(0xFF3A2D18),
    onPrimaryContainer = FramedColors.TungstenGlow,
    secondary = FramedColors.Alabaster,
    onSecondary = FramedColors.Obsidian,
    background = FramedColors.Obsidian,
    onBackground = FramedColors.Alabaster,
    surface = FramedColors.DarkroomSurface,
    onSurface = FramedColors.Alabaster,
    surfaceVariant = FramedColors.ElevatedSurface,
    onSurfaceVariant = FramedColors.WarmGray,
    outline = FramedColors.HairlineBorder,
    error = FramedColors.FilmCrimson,
)

val FramedMono = FontFamily.Monospace

val FramedTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        letterSpacing = (-0.3).sp,
        color = FramedColors.Alabaster,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        letterSpacing = 0.2.sp,
        color = FramedColors.Alabaster,
    ),
    labelLarge = TextStyle(
        fontFamily = FramedMono,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        letterSpacing = 0.8.sp,
        color = FramedColors.Alabaster,
    ),
    labelMedium = TextStyle(
        fontFamily = FramedMono,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.6.sp,
        color = FramedColors.WarmGray,
    ),
    labelSmall = TextStyle(
        fontFamily = FramedMono,
        fontWeight = FontWeight.Normal,
        fontSize = 10.sp,
        letterSpacing = 0.5.sp,
        color = FramedColors.MutedAsh,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = FramedColors.WarmGray,
    ),
)

@Composable
fun FramedTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = FramedDarkScheme,
        typography = FramedTypography,
        content = content,
    )
}
