package com.kbhatiya999.jarvis.living

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot

/*
 * 84/1.3 The work layer and the persona take turns. [RevealState.play] opens the work layer ([RevealStyle]), lets the persona say one
 * line, swaps the screen underneath and paints it back in. A tap skips; a second switch while one is playing skips straight through.
 * Workspace switches use the person's speed ("quick" by default, no voice); opening, Done and Peek are never quicker than "peek".
 * Stealth never opens the work layer; Battery Saver and "remove animations" use a short plain fade with no hold.
 */

enum class RevealStyle { IRIS, CURTAIN, FADE }
enum class RevealKind { OPEN, SWITCH, DONE, PEEK }
enum class RevealSpeed(val outMs: Int, val holdMs: Long, val speaks: Boolean) {
    QUICK(380, 120, false), PEEK(750, 1700, true), LINGER(1100, 3200, true);
    companion object { fun of(key: String) = when (key) { "peek" -> PEEK; "linger" -> LINGER; else -> QUICK } }
}

@Stable
class RevealState(val style: RevealStyle) {
    /** 0: the work layer is whole; 1: fully open, the world shows. */
    val progress = Animatable(0f)
    var line by mutableStateOf<String?>(null)
        private set
    var cue by mutableStateOf(Cue.IDLE)
    var playing by mutableStateOf(false)
        private set
    private var skip: CompletableDeferred<Unit>? = null

    fun skip() { skip?.complete(Unit) }

    /**
     * Opens, holds [text] for the speed's time (or until skipped), runs [swap] while open, closes. [speak] gets the line when the
     * speed speaks. With [instant] (Stealth) only [swap] runs.
     */
    suspend fun play(kind: RevealKind, chosen: RevealSpeed, text: String?, cue: Cue, instant: Boolean, still: Boolean, speak: (String) -> Unit = {}, swap: () -> Unit = {}) {
        if (instant) { swap(); return }
        if (playing) { skip(); swap(); return }
        val speed = if (kind == RevealKind.SWITCH) chosen else maxOf(chosen, RevealSpeed.PEEK)
        playing = true
        this.cue = cue
        try {
            val outMs = if (still) 180 else speed.outMs
            progress.animateTo(1f, tween(outMs, easing = FastOutSlowInEasing))
            line = text
            if (text != null && speed.speaks && !still) speak(text)
            val gate = CompletableDeferred<Unit>().also { skip = it }
            withTimeoutOrNull(if (still) 0L else speed.holdMs) { gate.await() }
            line = null
            swap()
            progress.animateTo(0f, tween(if (still) 180 else 520, easing = FastOutSlowInEasing))
        } finally {
            skip = null; line = null; playing = false; this.cue = Cue.IDLE
            if (progress.value != 0f) progress.snapTo(0f)
        }
    }
}

@Composable
fun rememberRevealState(style: RevealStyle) = remember(style) { RevealState(style) }

/** Masks the work layer by [progress]: an iris opening from the persona's face, curtains parting from the middle, or a fade. */
fun Modifier.revealMask(style: RevealStyle, progress: () -> Float): Modifier = this
    .graphicsLayer {
        val p = progress()
        compositingStrategy = CompositingStrategy.Offscreen
        if (style == RevealStyle.FADE) { alpha = 1f - p; scaleX = 1f + 0.08f * p; scaleY = scaleX }
    }
    .drawWithContent {
        val p = progress()
        when {
            p <= 0f || style == RevealStyle.FADE -> drawContent()
            style == RevealStyle.IRIS -> {
                drawContent()
                val c = Offset(size.width / 2f, size.height * 0.42f)
                val r = p * p * hypot(size.width, size.height)
                drawCircle(Color.White, r, c, blendMode = BlendMode.DstOut) // any opaque colour: DstOut only uses its alpha
            }
            else -> {
                val dx = p * size.width / 2f
                clipRect(right = size.width / 2f - dx) { translate(-dx) { this@drawWithContent.drawContent() } }
                clipRect(left = size.width / 2f + dx) { translate(dx) { this@drawWithContent.drawContent() } }
            }
        }
    }
