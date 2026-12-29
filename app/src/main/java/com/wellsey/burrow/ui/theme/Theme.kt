package com.wellsey.burrow.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wellsey.burrow.R

/*
 * Burrow's "Bold and compact" look: near-black (or near-white) neutral surfaces, one strong
 * accent colour, Space Grotesk for names and headings, Inter for everything else.
 * The accent comes from Knock-Off's app-wide colour if set, else the wallpaper (Android 12+),
 * else Burrow green.
 */

@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, weight: Int) =
    Font(res, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

val SpaceGrotesk = FontFamily(variable(R.font.space_grotesk, 500), variable(R.font.space_grotesk, 700))
val Inter = FontFamily(
    variable(R.font.inter, 400), variable(R.font.inter, 500), variable(R.font.inter, 600), variable(R.font.inter, 700),
)

private val BurrowTypography: Typography = Typography().let { t ->
    fun TextStyle.heading(size: Int, line: Int, spacing: Double = 0.0) = copy(
        fontFamily = SpaceGrotesk, fontWeight = FontWeight.Bold, fontSize = size.sp, lineHeight = line.sp,
        letterSpacing = spacing.sp,
    )
    fun TextStyle.body(weight: FontWeight = FontWeight.Normal) = copy(fontFamily = Inter, fontWeight = weight)
    t.copy(
        displaySmall = t.displaySmall.heading(32, 38, -0.5),
        headlineLarge = t.headlineLarge.heading(30, 36, -0.5),
        headlineMedium = t.headlineMedium.heading(26, 32, -0.4),
        headlineSmall = t.headlineSmall.heading(24, 30, -0.3),
        titleLarge = t.titleLarge.heading(20, 26, -0.2),
        titleMedium = t.titleMedium.heading(16, 22),
        titleSmall = t.titleSmall.body(FontWeight.SemiBold),
        bodyLarge = t.bodyLarge.body().copy(fontSize = 15.sp, lineHeight = 21.sp),
        bodyMedium = t.bodyMedium.body(),
        bodySmall = t.bodySmall.body().copy(fontSize = 12.sp, lineHeight = 16.sp),
        labelLarge = t.labelLarge.body(FontWeight.SemiBold),
        labelMedium = t.labelMedium.body(FontWeight.SemiBold),
        labelSmall = t.labelSmall.body(FontWeight.SemiBold),
    )
}

private val BurrowShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

private val Ink = Color(0xFF0E1110)
private val Paper = Color(0xFFF5F7F6)

private fun boldDark(accent: Color): ColorScheme = darkColorScheme(
    primary = accent, onPrimary = Ink,
    primaryContainer = lerp(accent, Ink, 0.72f), onPrimaryContainer = Color(0xFFF1F4F2),
    secondary = accent, onSecondary = Ink,
    secondaryContainer = lerp(accent, Ink, 0.84f), onSecondaryContainer = Color(0xFFF1F4F2),
    tertiary = Color(0xFFF2B266), onTertiary = Ink,
    tertiaryContainer = Color(0xFF3A2E1E), onTertiaryContainer = Color(0xFFF7E3C8),
    background = Ink, onBackground = Color(0xFFF1F4F2),
    surface = Ink, onSurface = Color(0xFFF1F4F2),
    surfaceVariant = Color(0xFF1A1F1D), onSurfaceVariant = Color(0xFFA9B3AE),
    surfaceContainerLowest = Color(0xFF0A0C0B), surfaceContainerLow = Color(0xFF151918),
    surfaceContainer = Color(0xFF1A1F1D), surfaceContainerHigh = Color(0xFF222826),
    surfaceContainerHighest = Color(0xFF2A312E), surfaceBright = Color(0xFF2F3633), surfaceDim = Ink,
    surfaceTint = accent,
    outline = Color(0xFF55605B), outlineVariant = Color(0xFF2A312E),
    error = Color(0xFFF4A3A3), onError = Color(0xFF2A0E0E),
    errorContainer = Color(0xFF4A1E1E), onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = Color(0xFFE6EAE8), inverseOnSurface = Color(0xFF1A1F1D), inversePrimary = lerp(accent, Ink, 0.4f),
)

private fun boldLight(accent: Color): ColorScheme = lightColorScheme(
    primary = accent, onPrimary = Color.White,
    primaryContainer = lerp(accent, Color.White, 0.78f), onPrimaryContainer = Ink,
    secondary = accent, onSecondary = Color.White,
    secondaryContainer = lerp(accent, Color.White, 0.86f), onSecondaryContainer = Ink,
    tertiary = Color(0xFF9A5A1E), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFBE3C6), onTertiaryContainer = Color(0xFF2E1A06),
    background = Paper, onBackground = Color(0xFF111513),
    surface = Paper, onSurface = Color(0xFF111513),
    surfaceVariant = Color(0xFFE7ECE9), onSurfaceVariant = Color(0xFF4E5853),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFEFF2F0),
    surfaceContainer = Color(0xFFE9EDEB), surfaceContainerHigh = Color(0xFFE2E7E4),
    surfaceContainerHighest = Color(0xFFDADFDC), surfaceBright = Color.White, surfaceDim = Color(0xFFDDE2DF),
    surfaceTint = accent,
    outline = Color(0xFF75807A), outlineVariant = Color(0xFFCBD2CE),
    error = Color(0xFFB3261E), onError = Color.White,
    errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF410E0B),
    inverseSurface = Color(0xFF1A1F1D), inverseOnSurface = Color(0xFFF1F4F2), inversePrimary = lerp(accent, Color.White, 0.4f),
)

@Composable
fun BurrowTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val suite = com.wellsey.burrow.Suite.accent(context)
    val accent = when {
        // The accent picked for every app in Knock-Off wins over the wallpaper
        suite != 0 -> Color(com.wellsey.burrow.Suite.tuned(suite, dark))
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            (if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).primary
        dark -> Color(0xFF8FD3AE)
        else -> Color(0xFF2E6B4F)
    }
    MaterialTheme(
        colorScheme = if (dark) boldDark(accent) else boldLight(accent),
        typography = BurrowTypography,
        shapes = BurrowShapes,
        content = content,
    )
}
