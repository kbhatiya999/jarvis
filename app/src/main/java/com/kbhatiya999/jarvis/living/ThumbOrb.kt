package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/*
 * 145/40.47 ThumbOrbLayer and its arc/fan UI were removed on 2026-12-24 (ADR-038); RedrawBar holds the plain Talk button
 * (tap to talk, hold to add note) and OrbPanel holds Everything. Only the shared state/helpers still referenced by
 * ModeOrb, ConversationSubtitle, RedrawBar, OrbPanel, LivingShell, and pane OrbAnswers remain here.
 */

/** 92/1.2 A place of a verb; [subs] (92/2.1) are the places inside it (contexts, Horizons levels, recent folders). */
class ArcItem(val label: String, val subs: List<ArcItem> = emptyList(), val go: () -> Unit)

/** 92/1.2 A verb group: its name, a count worth noticing (0 hides it) and its places. */
class ArcSector(val label: String, val count: Int, val items: List<ArcItem>)

/** 92/1.3 What the screen in front does with sideways and back navigation. Screens fill it in with [OrbAnswers]. */
class OrbScreen {
    /** Moves [n] steps along (+1 forward) at [scale] 0, 1 or 2 (days, weeks, months on Calendar); the label to show, or null. */
    var along: ((n: Int, scale: Int) -> String?)? by mutableStateOf(null)
    /** Steps back inside the screen (Week → Day, another day → today); false when there is nothing to step back to here. */
    var back: (() -> Boolean)? by mutableStateOf(null)
}

val LocalOrbScreen = staticCompositionLocalOf { OrbScreen() }

/** 92/1.3 The screen in front answers sideways ([along]) and back ([back]) while it is shown. */
@Composable
fun OrbAnswers(along: ((Int, Int) -> String?)?, back: (() -> Boolean)?) {
    val holder = LocalOrbScreen.current
    val a by rememberUpdatedState(along)
    val b by rememberUpdatedState(back)
    DisposableEffect(holder) {
        val fa: (Int, Int) -> String? = { n, s -> a?.invoke(n, s) }
        val fb: () -> Boolean = { b?.invoke() ?: false }
        holder.along = fa
        holder.back = fb
        onDispose {
            if (holder.along === fa) holder.along = null
            if (holder.back === fb) holder.back = null
        }
    }
}

/**
 * 92/3.15 The orbit: the top half of a circle ([c], [r], in the orb layer's pixels), turned [tilt] degrees clockwise.
 */
data class Orbit(val c: Offset, val r: Float, val tilt: Float = 0f) {
    private fun at(deg: Float) = Math.toRadians((deg + tilt).toDouble()).let { c + Offset(cos(it).toFloat(), sin(it).toFloat()) * r }
    fun clamp(w: Float, h: Float, d: Density): Orbit = with(d) {
        if (w <= 0f || h <= 0f) return this@Orbit
        val minR = 150.dp.toPx()
        val o = copy(r = r.coerceIn(minR, (h * 1.6f).coerceAtLeast(minR)))
        val box = Rect(24.dp.toPx(), 48.dp.toPx(), w - 24.dp.toPx(), h - 24.dp.toPx())
        if (box.width <= 0f || box.height <= 0f) return o
        var best = Offset.Zero
        var bestD = Float.MAX_VALUE
        for (k in 0..90) {
            val p = o.at(180f + 2f * k)
            val move = Offset(p.x.coerceIn(box.left, box.right), p.y.coerceIn(box.top, box.bottom)) - p
            if (move.getDistance() < bestD) { bestD = move.getDistance(); best = move }
        }
        o.copy(c = o.c + best)
    }
    fun distance(p: Offset): Float {
        val rel = ((Math.toDegrees(angle(p).toDouble()).toFloat() - tilt) % 360f + 360f) % 360f
        return if (rel in 175f..360f || rel < 5f) abs((p - c).getDistance() - r) else Float.MAX_VALUE
    }
    fun angle(p: Offset) = atan2(p.y - c.y, p.x - c.x)
    companion object {
        fun through(orb: Offset, w: Float, d: Density): Orbit = with(d) {
            val o = orb - Offset(0f, ORBIT_GAP.toPx())
            val c = Offset(w + 30.dp.toPx(), orb.y + 130.dp.toPx())
            Orbit(c, (o - c).getDistance())
        }
    }
}

/** 92/3.9 Shared orbit state used by [orbitCatch] and [ModeOrb]. */
class OrbitState {
    var shown: Orbit? = null
    var origin = Offset.Zero
    var shellOrigin = Offset.Zero
    var onLine = false
    var orb = Offset.Zero
    var modeOrb = Offset.Unspecified
    var arcOpen by mutableStateOf(false)
    var tick: () -> Unit = {}
    var thud: () -> Unit = {}
    var clamp: (Orbit) -> Orbit = { it }
    var keep: (Orbit) -> Unit = {}
    var custom by mutableStateOf<Orbit?>(null)
    var active by mutableStateOf(false)
    var adjusting by mutableStateOf(false)
    var angle by mutableFloatStateOf(0f)
    var label by mutableStateOf<String?>(null)
}

private enum class OrbitCatchMode { IDLE, SWEEP, HELD, DRAG, PINCH_ROTATE }

/**
 * 92/3.10 Put on the shell's root when `!REDRAW`. One finger sliding along the orbit steps; hold moves it; two fingers pinch/rotate.
 */
fun Modifier.orbitCatch(orbit: OrbitState, screen: OrbScreen): Modifier = pointerInput(orbit, screen) {
    val step = STEP.toPx(); val lift1 = 70.dp.toPx(); val lift2 = 140.dp.toPx()
    val band = 32.dp.toPx(); val wide = 48.dp.toPx(); val orbR = ORB.toPx() / 2f + 2.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        orbit.onLine = false
        val line = orbit.shown ?: return@awaitEachGesture
        if (screen.along == null) return@awaitEachGesture
        fun local(p: Offset) = p - (orbit.origin - orbit.shellOrigin)
        fun near(p: Offset, within: Float) = line.distance(local(p)) < within && (local(p) - orbit.orb).getDistance() > orbR &&
            (!orbit.modeOrb.isSpecified || (local(p) - orbit.modeOrb).getDistance() > orbR)
        if (!near(down.position, wide)) return@awaitEachGesture
        val oneFinger = near(down.position, band)
        orbit.onLine = oneFinger
        val start = down.position
        val a0 = line.angle(local(start))
        var prevAngle = a0
        var totalDa = 0f
        var stepsDone = 0
        var mode = OrbitCatchMode.IDLE
        var liveOrbit = line
        val holdDeadline = System.currentTimeMillis() + ORBIT_HOLD_MS
        while (true) {
            val e = if (mode == OrbitCatchMode.IDLE && oneFinger) {
                val rem = holdDeadline - System.currentTimeMillis()
                if (rem <= 0L) null else withTimeoutOrNull(rem) { awaitPointerEvent(PointerEventPass.Initial) }
            } else {
                awaitPointerEvent(PointerEventPass.Initial)
            }
            if (e == null) {
                mode = OrbitCatchMode.HELD
                orbit.adjusting = true
                orbit.thud()
                continue
            }
            val pressed = e.changes.filter { it.pressed }
            if (mode == OrbitCatchMode.IDLE) {
                if (pressed.size >= 2) {
                    if (!pressed.take(2).all { near(it.position, wide) }) break
                    mode = OrbitCatchMode.PINCH_ROTATE
                    orbit.adjusting = true
                    orbit.thud()
                    e.changes.forEach { it.consume() }
                    continue
                }
                val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                if (!ch.pressed) break
                val v = ch.position - start
                if (v.getDistance() <= viewConfiguration.touchSlop) continue
                val along = abs(v.x * -sin(a0) + v.y * cos(a0))
                val across = abs(v.x * cos(a0) + v.y * sin(a0))
                if (!oneFinger || along <= across) break
                mode = OrbitCatchMode.SWEEP
                orbit.label = null
                orbit.active = true
                orbit.tick()
            }
            if (mode == OrbitCatchMode.SWEEP) {
                val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                ch.consume()
                if (!ch.pressed) break
                val p = local(ch.position)
                val a = line.angle(p)
                var stepDa = a - prevAngle
                if (stepDa > PI) stepDa -= (2 * PI).toFloat()
                if (stepDa < -PI) stepDa += (2 * PI).toFloat()
                prevAngle = a
                totalDa += stepDa
                orbit.angle = a
                val target = (totalDa * line.r / step).toInt()
                if (target != stepsDone) {
                    val out = (p - line.c).getDistance() - line.r
                    val said = screen.along?.invoke(target - stepsDone, if (out > lift2) 2 else if (out > lift1) 1 else 0)
                    stepsDone = target
                    if (said != null) { orbit.label = said; orbit.tick() }
                }
                continue
            }
            if (mode == OrbitCatchMode.HELD && pressed.size >= 2 && pressed.take(2).all { near(it.position, wide) }) {
                mode = OrbitCatchMode.PINCH_ROTATE
                e.changes.forEach { it.consume() }
                continue
            }
            if (mode == OrbitCatchMode.HELD || mode == OrbitCatchMode.DRAG) {
                val ch = e.changes.firstOrNull { it.id == down.id }
                if (ch != null && ch.pressed) {
                    if (mode == OrbitCatchMode.HELD && (ch.position - start).getDistance() > viewConfiguration.touchSlop) {
                        mode = OrbitCatchMode.DRAG
                        orbit.tick()
                    }
                    if (mode == OrbitCatchMode.DRAG) {
                        val next = orbit.clamp(line.copy(c = line.c + (ch.position - start)))
                        liveOrbit = next
                        orbit.custom = next.copy(c = next.c - orbit.orb)
                    }
                }
                e.changes.forEach { it.consume() }
                if (pressed.isEmpty()) break
                continue
            }
            if (mode == OrbitCatchMode.PINCH_ROTATE) {
                if (pressed.size >= 2) {
                    val zoom = e.calculateZoom()
                    val angle = e.calculateRotation()
                    val mid = local(e.calculateCentroid())
                    val rad = Math.toRadians(angle.toDouble())
                    val cosA = cos(rad).toFloat()
                    val sinA = sin(rad).toFloat()
                    val d = liveOrbit.c - mid
                    val rotated = Offset(d.x * cosA - d.y * sinA, d.x * sinA + d.y * cosA)
                    val clampedR = orbit.clamp(liveOrbit.copy(r = liveOrbit.r * zoom)).r
                    val actualZoom = if (liveOrbit.r > 0f) clampedR / liveOrbit.r else zoom
                    val next = orbit.clamp(Orbit(mid + rotated * actualZoom, clampedR, liveOrbit.tilt + angle))
                    liveOrbit = next
                    orbit.custom = next.copy(c = next.c - orbit.orb)
                }
                e.changes.forEach { it.consume() }
                if (pressed.isEmpty()) break
                continue
            }
        }
        if (mode == OrbitCatchMode.DRAG || mode == OrbitCatchMode.PINCH_ROTATE) {
            val kept = liveOrbit.copy(c = liveOrbit.c - orbit.orb)
            orbit.custom = kept
            orbit.keep(kept)
            orbit.thud()
        }
        orbit.active = false
        orbit.adjusting = false
    }
}

/** 92/3.2 Saved offsets for orb and orbit, retained for [ModeOrb]. */
object OrbSpot {
    private fun prefs(c: android.content.Context) = c.getSharedPreferences("orb", android.content.Context.MODE_PRIVATE)
    val changes = mutableIntStateOf(0)
    fun read(c: android.content.Context) = prefs(c).let { Offset(it.getFloat("spot39_dx", 0f), it.getFloat("spot39_dy", 0f)) }
    fun readMode(c: android.content.Context) = prefs(c).let { Offset(it.getFloat("mode39_dx", 0f), it.getFloat("mode39_dy", 0f)) }
    fun saveMode(c: android.content.Context, dp: Offset) = prefs(c).edit().putFloat("mode39_dx", dp.x).putFloat("mode39_dy", dp.y).apply().also { changes.intValue++ }
}

/** 92/3.33 Holding this long arms moving [ModeOrb]. */
internal const val MOVE_HOLD_MS = 1200L
private const val ORBIT_HOLD_MS = 1000L
internal val ORB = 58.dp
private val STEP = 34.dp
/** 92/3.39 Default gap above the gesture bar, kept for [ModeOrb] and [ConversationSubtitle]. */
internal val ORB_LIFT = 180.dp
private val ORBIT_GAP = 64.dp
