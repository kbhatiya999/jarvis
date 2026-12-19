package com.kbhatiya999.jarvis

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.PI
import kotlin.math.sin

/**
 * 95/1.1 A still picture that looks alive: a slow drift and breathing zoom, a tiny sway, and a short "beat" when the cue changes.
 * Only `graphicsLayer` transforms change (no layout, no redraw of the bitmap), so it costs almost nothing. The same call site
 * shows an AI-made looping clip later: the clip replaces the picture and this modifier is simply not applied.
 *
 * [energy] 0..2: how lively (idle about 0.5, talking 1, celebrating 1.6). [moving] false draws the picture flat (Still tier,
 * Battery Saver, animations off, Stealth). [seed] offsets the phase so two stills never move in step.
 */
@Composable
fun Modifier.livingStill(moving: Boolean, energy: Float, beatKey: Any?, seed: Int = 0): Modifier {
    if (!moving) return this
    val e = energy.coerceIn(0f, 2f)
    val t = rememberInfiniteTransition(label = "living still")
    val phase = (seed % 7) / 7f
    // One slow cycle each; different periods so the combined path never visibly repeats within a minute.
    val breathe by t.animateFloat(0f, 1f, infiniteRepeatable(tween(9_000, easing = LinearEasing), RepeatMode.Restart), label = "breathe")
    val drift by t.animateFloat(0f, 1f, infiniteRepeatable(tween(23_000, easing = LinearEasing), RepeatMode.Restart), label = "drift")
    val sway by t.animateFloat(0f, 1f, infiniteRepeatable(tween(14_000, easing = LinearEasing), RepeatMode.Restart), label = "sway")
    val beat = remember { Animatable(0f) }
    LaunchedEffect(beatKey) {
        beat.snapTo(1f)
        beat.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow))
    }
    return this.graphicsLayer {
        // The picture is top-aligned, so zoom around the upper part and keep the face in frame.
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.25f)
        val twoPi = (2 * PI).toFloat()
        val b = sin((breathe + phase) * twoPi)
        val dx = sin((drift + phase) * twoPi)
        val dy = sin((drift * 2f + phase) * twoPi) * 0.6f
        val s = sin((sway + phase) * twoPi)
        // Base zoom 1.08 leaves room to drift without showing an edge; breathing adds up to 2.5 % at full energy.
        val zoom = 1.08f + 0.012f * e * b + 0.03f * e * beat.value
        scaleX = zoom
        scaleY = zoom
        translationX = size.width * 0.012f * e * dx
        translationY = size.height * 0.008f * e * dy - size.height * 0.006f * e * beat.value
        rotationZ = 0.35f * e * s
    }
}

/** How lively each cue is (95/1.1). Calm cues move least; the special move moves most. */
fun cueEnergy(cue: com.kbhatiya999.jarvis.living.Cue): Float = when (cue) {
    com.kbhatiya999.jarvis.living.Cue.IDLE -> 0.5f
    com.kbhatiya999.jarvis.living.Cue.LISTENING, com.kbhatiya999.jarvis.living.Cue.FOCUS -> 0.7f
    com.kbhatiya999.jarvis.living.Cue.MISSED -> 0.4f
    com.kbhatiya999.jarvis.living.Cue.GREETING, com.kbhatiya999.jarvis.living.Cue.BACK_TO_WORK, com.kbhatiya999.jarvis.living.Cue.PEEK, com.kbhatiya999.jarvis.living.Cue.DELAYED -> 1f
    com.kbhatiya999.jarvis.living.Cue.URGENT -> 1.3f
    com.kbhatiya999.jarvis.living.Cue.CELEBRATION -> 1.6f
    com.kbhatiya999.jarvis.living.Cue.SPECIAL_MOVE -> 2f
}
