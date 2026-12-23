@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.wellsey.burrow

import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.Month
import kotlin.math.PI
import kotlin.math.sin

/*
 * Seasonal looks, shared across all of wellsey001's apps. Christmas runs from 1 December to 6 January:
 * gentle snow, twinkling fairy lights along the top and festive red and gold. Settings has Auto, Off
 * and Preview. Nothing here takes touches: it's drawn over the app and everything taps through.
 */
object Seasonal {
    enum class Mode(val label: String) { AUTO("Auto"), OFF("Off"), PREVIEW("Preview") }

    private const val PREFS = "seasonal"
    /** Watched by the screen, so changing the setting shows straight away. */
    val mode = mutableStateOf(Mode.AUTO)
    private var loaded = false

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val v = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("mode", null)
        mode.value = Mode.entries.firstOrNull { it.name == v } ?: Mode.AUTO
    }

    fun set(ctx: Context, m: Mode) {
        mode.value = m
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("mode", m.name).apply()
    }

    fun christmasDates(d: LocalDate = LocalDate.now()) =
        d.month == Month.DECEMBER || (d.month == Month.JANUARY && d.dayOfMonth <= 6)

    /** Is it Christmas in the app right now? */
    val christmas: Boolean
        get() = when (mode.value) {
            Mode.OFF -> false
            Mode.PREVIEW -> true
            Mode.AUTO -> christmasDates()
        }

    val Red = Color(0xFFD7263D)
    val Gold = Color(0xFFF5C451)
    val Pine = Color(0xFF3BB273)
}

/** The app's theme with festive red and gold while it's Christmas. Wrap it just inside the app's own theme. */
@Composable
fun SeasonalTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    remember { Seasonal.load(ctx) }
    if (!Seasonal.christmas) { content(); return }
    val c = MaterialTheme.colorScheme
    MaterialTheme(
        colorScheme = c.copy(primary = Seasonal.Red, onPrimary = Color.White, secondary = Seasonal.Gold, onSecondary = Color(0xFF2B1D00), tertiary = Seasonal.Pine),
        typography = MaterialTheme.typography, shapes = MaterialTheme.shapes, content = content,
    )
}

/** Snow and fairy lights over the whole app. Put it last in the app's root Box. */
@Composable
fun SeasonalLayer(modifier: Modifier = Modifier, snow: Color = Color.White) {
    val ctx = LocalContext.current
    remember { Seasonal.load(ctx) }
    if (!Seasonal.christmas) return
    val t = rememberInfiniteTransition(label = "snow")
    val fall by t.animateFloat(0f, 1f, infiniteRepeatable(tween(14_000, easing = LinearEasing)), label = "fall")
    val glow by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "glow")
    val flakes = remember {
        val r = java.util.Random(7)
        List(42) { floatArrayOf(r.nextFloat(), r.nextFloat(), 1.4f + r.nextFloat() * 2.6f, 0.6f + r.nextFloat() * 0.9f, r.nextFloat() * 6.28f) }
    }
    Box(modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            for (f in flakes) {
                val y = ((f[1] + fall * f[3]) % 1f) * (h + 20f) - 10f
                val x = f[0] * w + sin(fall * 2 * PI.toFloat() * 3 * f[3] + f[4]) * 14f * density
                drawCircle(snow.copy(alpha = 0.55f + 0.25f * f[3] / 1.5f), f[2] * density, Offset(x, y))
            }
        }
        // Fairy lights along the top, under the status bar's edge
        Canvas(Modifier.fillMaxWidth().statusBarsPadding().height(22.dp)) {
            val w = size.width
            val wire = Path().apply {
                moveTo(0f, 4f)
                var x = 0f
                val span = w / 4
                while (x < w) { quadraticBezierTo(x + span / 2, 4f + 14f * density, x + span, 4f); x += span }
            }
            drawPath(wire, Color(0xFF1F3A2E).copy(alpha = 0.8f), style = Stroke(1.4f * density))
            val colours = listOf(Seasonal.Red, Seasonal.Gold, Seasonal.Pine, Color(0xFF4FA3FF))
            val n = 12
            for (i in 0 until n) {
                val x = (i + 0.5f) * w / n
                val phase = ((x / (w / 4)) % 1f)
                val y = 4f + 14f * density * (1 - (2 * phase - 1) * (2 * phase - 1)) * 0.75f + 4f * density
                val on = 0.45f + 0.55f * (if (i % 2 == 0) glow else 1 - glow)
                val c = colours[i % colours.size]
                drawCircle(c.copy(alpha = 0.25f * on), 7f * density, Offset(x, y))
                drawOval(c.copy(alpha = on), Offset(x - 3f * density, y - 4f * density), androidx.compose.ui.geometry.Size(6f * density, 8.5f * density))
            }
        }
    }
}

/** "Seasonal looks: Auto / Off / Preview", for the app's settings. */
@Composable
fun SeasonalSetting(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    remember { Seasonal.load(ctx) }
    val mode by Seasonal.mode
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text("Seasonal looks", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        Text(
            "Snow, fairy lights and festive colours from 1 December to 6 January. Preview shows them now.",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp),
        )
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Seasonal.Mode.entries.forEach { m ->
                FilterChip(selected = mode == m, onClick = { Seasonal.set(ctx, m) }, label = { Text(m.label) })
            }
        }
    }
}
