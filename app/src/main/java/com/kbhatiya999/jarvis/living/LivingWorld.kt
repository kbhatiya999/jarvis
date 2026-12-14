package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/*
 * 84/1.3 The persona's world, drawn live in code behind everything: a night sky over a city for Default Jarvis, a stadium for a stage
 * persona. It costs nothing in pack size, stays sharp on the unfolded screen and reacts to the moment ([WorldMood], [burst]).
 * [moving] false (Battery Saver, animations off, Stealth) draws one still frame.
 */

enum class WorldMood { CALM, LISTEN, URGENT, DIM, FOCUS, DAWN, NIGHT, CELEBRATE }

/** 86/1.10 About 30 frames a second is smooth for a background and costs far less than every screen refresh. */
private const val FRAME_NANOS = 32_000_000L
private const val SAVER_FRAME_NANOS = 250_000_000L

/** Seconds since the world started, ticking about 30 times a second while [moving]. */
@Composable
fun rememberWorldClock(moving: Boolean, busy: () -> Boolean = { false }): () -> Float {
    var t by remember { mutableFloatStateOf(12f) }
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        val start = withFrameNanos { it } - (t * 1e9f).toLong()
        var drawn = 0L
        val power = context.getSystemService(android.os.PowerManager::class.java)
        // Battery Saver: the idle scenery crawls, a reaction to a real moment still draws smoothly
        while (true) withFrameNanos { if (it - drawn >= (if (power?.isPowerSaveMode == true && !busy()) SAVER_FRAME_NANOS else FRAME_NANOS)) { drawn = it; t = (it - start) / 1e9f } }
    }
    return { t }
}

@Composable
fun LivingWorld(look: LivingLook, mood: WorldMood, burst: Int, moving: Boolean, modifier: Modifier = Modifier) {
    var reacting by remember { mutableStateOf(false) }
    val clock = rememberWorldClock(moving) { reacting || mood != WorldMood.CALM }
    var burstAt by remember { mutableFloatStateOf(-100f) }
    LaunchedEffect(burst) {
        if (burst == 0) return@LaunchedEffect
        burstAt = clock()
        reacting = true
        kotlinx.coroutines.delay(2500)
        reacting = false
    }
    Canvas(modifier.fillMaxSize()) {
        val t = clock()
        drawRect(look.sky)
        if (mood == WorldMood.DAWN) drawRect(Brush.verticalGradient(listOf(Color(0x00000000), Color(0x66FF8A3D))))
        if (look.stage) stadium(t, mood, look) else sky(t, mood, look)
        val since = t - burstAt
        if (since in 0f..2.4f || mood == WorldMood.CELEBRATE) burstFx(if (mood == WorldMood.CELEBRATE) t % 2.2f else since, look)
        when (mood) {
            WorldMood.URGENT -> drawRect(Color(0xFFFF3B30).copy(alpha = 0.08f + 0.05f * sin(t * 4f)))
            WorldMood.DIM -> drawRect(Color.Black.copy(alpha = 0.38f))
            WorldMood.LISTEN -> ripples(t, look)
            else -> Unit
        }
    }
}

private fun hash(i: Int, m: Int) = ((i * 73 + m * 31) % 100) / 100f

private fun DrawScope.softBlob(center: Offset, radius: Float, color: Color, sx: Float, sy: Float) =
    withTransform({ scale(sx, sy, center) }) { drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), center, radius), radius, center) }

private fun DrawScope.sky(t: Float, mood: WorldMood, look: LivingLook) {
    val w = size.width; val h = size.height
    val pace = if (mood == WorldMood.FOCUS) 0.25f else 1f
    for (i in 0 until 3) softBlob(
        Offset(w * (0.5f + 0.3f * sin(t * 0.3f * pace + i * 2f)), h * (0.12f + i * 0.22f + 0.04f * sin(t * 0.22f * pace + i))), w * 0.55f,
        (if (i == 1) look.second else look.accent).copy(alpha = if (i == 2) 0.32f else 0.5f), 2.2f, 0.5f,
    )
    val starAlpha = if (mood == WorldMood.DAWN) 0.2f else if (mood == WorldMood.NIGHT) 1f else 0.8f
    for (i in 0 until 48) {
        val a = (0.25f + 0.75f * abs(sin(t * 1.1f + i))) * starAlpha
        drawCircle(Color.White.copy(alpha = a), 1.4f * density, Offset(w * hash(i, 1), h * 0.72f * hash(i, 7)))
    }
    val c = Offset(w / 2, h * 0.36f)
    rotate(t * 16f * pace % 360f, c) {
        drawOval(look.accent.copy(alpha = 0.65f), Offset(c.x - w * 0.47f, c.y - w * 0.14f), Size(w * 0.94f, w * 0.28f), style = Stroke(1.5f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f * density, 8f * density))))
    }
    rotate(-t * 11f * pace % 360f, c) {
        drawCircle(look.accent.copy(alpha = 0.42f), w * 0.34f, c, style = Stroke(1f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f * density, 10f * density))))
    }
    val speed = if (mood == WorldMood.URGENT) 3.5f else pace
    for (i in 0 until 12) {
        val y = (((t * speed * (0.18f + 0.06f * (i % 4)) + hash(i, 3)) % 1.2f) - 0.1f) * h
        val x = w * hash(i, 11)
        drawLine(look.accent.copy(alpha = 0.6f), Offset(x, y), Offset(x, y + 70f * density), 1.5f * density)
    }
    // a shooting star every seven seconds
    val sp = (t % 7f) / 7f
    if (sp > 0.85f) { val k = (sp - 0.85f) / 0.15f; val s = Offset(-0.25f * w + k * 1.4f * w, h * 0.08f + k * 0.28f * h); drawLine(Color.White.copy(alpha = 1f - k), s, s - Offset(80f * density, 28f * density), 1.5f * density) }
    // the city: buildings with windows that light and go dark
    val base = h; val bw = w / 12f
    for (b in 0 until 12) {
        val bh = h * (0.08f + 0.1f * hash(b, 5))
        drawRect(Color(0xFF02060D), Offset(b * bw, base - bh), Size(bw - 2f, bh))
        var y = base - bh + 8f * density
        while (y < base - 6f * density) {
            var x = b * bw + 4f * density
            while (x < (b + 1) * bw - 6f * density) {
                if ((x.toInt() * 7 + y.toInt() * 3) % 5 < 2 && sin(t * 0.6f + x * 0.01f + y * 0.02f) > -0.2f)
                    drawRect(look.accent.copy(alpha = if (mood == WorldMood.DAWN) 0.3f else 0.8f), Offset(x, y), Size(3f * density, 4f * density))
                x += 7f * density
            }
            y += 12f * density
        }
    }
}

private fun DrawScope.stadium(t: Float, mood: WorldMood, look: LivingLook) {
    val w = size.width; val h = size.height; val d = density
    val still = mood == WorldMood.FOCUS || mood == WorldMood.LISTEN
    val party = mood == WorldMood.CELEBRATE
    // the screen wall behind the stage
    val left = 16f * d; val top = 28f * d; val gw = w - 32f * d; val gh = h * 0.33f
    val cw = gw / 12f; val ch = gh / 8f
    for (x in 0 until 12) for (y in 0 until 8) {
        val wave = 0.5f + 0.5f * sin(t * (if (party) 7f else 2.6f) - (x + y) * 0.4f)
        val col = if (mood == WorldMood.URGENT) Color(0xFFFF5A4A) else if ((x + y) % 3 == 0) look.second else look.accent
        drawRoundRect(col.copy(alpha = 0.38f * (0.08f + 0.92f * wave)), Offset(left + x * cw, top + y * ch), Size(cw - 3f * d, ch - 3f * d), CornerRadius(2f * d))
    }
    softBlob(Offset(w * (0.3f + 0.1f * sin(t * 0.1f)), h * 0.32f), w * 0.5f, Color.White.copy(alpha = 0.08f), 2f, 0.6f)
    softBlob(Offset(w * (0.7f + 0.1f * sin(t * 0.08f + 2f)), h * 0.55f), w * 0.5f, Color.White.copy(alpha = 0.07f), 2f, 0.6f)
    // sweeping beams from the rig
    val beams = listOf(0.14f to Color(0x33FFE6A0), 0.38f to look.second.copy(alpha = 0.2f), 0.62f to Color(0x24FFFFFF), 0.86f to Color(0x33FFE6A0))
    beams.forEachIndexed { i, (fx, col) ->
        val x = w * fx
        val angle = when {
            mood == WorldMood.URGENT -> (fx - 0.5f) * 60f
            still -> 0f
            else -> 30f * sin(t * (if (party) 2.4f else 0.5f) + i * 1.3f)
        }
        val beam = Path().apply { moveTo(x - 0.03f * w, -20f * d); lineTo(x + 0.03f * w, -20f * d); lineTo(x + 0.5f * w, h * 1.1f); lineTo(x - 0.5f * w, h * 1.1f); close() }
        rotate(angle, Offset(x, -20f * d)) { drawPath(beam, if (mood == WorldMood.URGENT) Color(0x3DFF463C) else col) }
    }
    // the crowd: a back row and a front row, bobbing; some hands up, some phone lights
    fun row(n: Int, bottom: Float, pw: Float, col: Color, seed: Int) {
        for (i in 0 until n) {
            val x = w * (i / n.toFloat()) + ((i * 13) % 6 - 5) / 100f * w
            val bob = if (still) 0f else (if (party) 16f else 5f) * d * abs(sin(t * (if (party) 12f else 3.5f) + i * 0.7f + seed))
            val y = h - bottom - ((i * 7) % 12) * d - bob
            val body = pw * 2f
            drawCircle(col, pw * 0.25f, Offset(x + pw / 2, y - body + pw * 0.25f))
            drawRoundRect(col, Offset(x, y - body * 0.78f), Size(pw, body * 0.8f), CornerRadius(pw * 0.45f))
            if (i % 3 == 1) rotate(if (still) 0f else 18f * sin(t * 4.5f + i), Offset(x + pw * 0.8f, y - body * 0.78f)) {
                drawRoundRect(col, Offset(x + pw * 0.74f, y - body * 1.2f), Size(pw * 0.14f, body * 0.46f), CornerRadius(4f * d))
            } else if (i % 4 == 0) drawRect(Color.White.copy(alpha = 0.4f + 0.6f * abs(sin(t * 2f + i))), Offset(x + pw * 0.78f, y - body * 1.26f), Size(5f * d, 7f * d))
        }
    }
    row(15, 64f * d, 24f * d, Color(0xFF1D0F1F), 1)
    row(11, -18f * d, 40f * d, Color(0xFF040205), 2)
}

private fun DrawScope.ripples(t: Float, look: LivingLook) {
    val c = Offset(size.width / 2, size.height * 0.4f)
    for (k in 0 until 3) {
        val p = (t * 0.33f + k / 3f) % 1f
        drawCircle(look.accent.copy(alpha = (1f - p) * 0.6f), p * size.width * 1.1f, c, style = Stroke(2f * density))
    }
}

private fun DrawScope.burstFx(since: Float, look: LivingLook) {
    val w = size.width; val h = size.height
    if (look.stage) {
        val colours = listOf(look.accent, look.second, Color.White, Color(0xFF7FD8FF))
        for (i in 0 until 48) {
            val delay = (i % 10) * 0.06f
            val k = ((since - delay) / 2.4f).coerceIn(0f, 1f)
            if (k <= 0f) continue
            val x = w * hash(i, 37) + ((i % 7) - 3) * 22f * density * k
            val y = -14f * density + k * k * (h + 30f * density)
            rotate(i * 47f * k, Offset(x, y)) { drawRect(colours[i % 4], Offset(x, y), Size(7f * density, 12f * density)) }
        }
    } else {
        val c = Offset(w / 2, h * 0.4f)
        for (r in 0 until 2) {
            val k = ((since - r * 0.25f) / 1.2f).coerceIn(0f, 1f)
            if (k > 0f && k < 1f) drawCircle(look.accent.copy(alpha = 1f - k), 40f * density * (0.3f + 7.7f * k), c, style = Stroke(3f * density))
        }
        val k = (since / 1.3f).coerceIn(0f, 1f)
        if (k < 1f) for (i in 0 until 24) {
            val a = i / 24f * 2f * PI.toFloat()
            drawCircle(look.accent.copy(alpha = 1f - k), 3f * density, c + Offset(cos(a), sin(a)) * (160f * density * k))
        }
    }
}
