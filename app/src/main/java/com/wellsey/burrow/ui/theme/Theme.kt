package com.wellsey.burrow.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val LightColors = lightColorScheme(
    primary = Color(0xFF2E6B4F),
    secondary = Color(0xFF5B6478),
    tertiary = Color(0xFFB0672A),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FD3AE),
    secondary = Color(0xFFC0C6DC),
    tertiary = Color(0xFFFFB77C),
    background = Color(0xFF121412),
    surface = Color(0xFF121412),
)

@Composable
fun BurrowTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    // Match the phone's wallpaper colours (Material You) on Android 12+.
    val accent = com.wellsey.burrow.Suite.accent(context)
    val colors = when {
        // The accent picked for every app in Knock-Off wins over the wallpaper
        accent != 0 -> Color(com.wellsey.burrow.Suite.tuned(accent, dark)).let { c ->
            val base = if (dark) DarkColors else LightColors
            val soft = androidx.compose.ui.graphics.lerp(c, base.surface, if (dark) 0.7f else 0.82f)
            base.copy(
                primary = c, onPrimary = if (dark) Color(0xFF14161A) else Color.White, primaryContainer = soft, onPrimaryContainer = base.onSurface,
                secondaryContainer = soft, onSecondaryContainer = base.onSurface, surfaceTint = c,
            )
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colors, content = content)
}
