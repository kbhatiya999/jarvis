package com.kbhatiya999.jarvis.living

import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.draw.clipToBounds
import kotlin.math.PI
import kotlin.math.sqrt


import androidx.compose.foundation.layout.height

import androidx.compose.foundation.layout.fillMaxWidth

import android.view.HapticFeedbackConstants
import com.kbhatiya999.jarvis.StageEnvironment
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * 92/1.1-1.3 One thumb. Every move starts on the orb, low on the right where a right thumb rests, so nothing needs a reach or a second
 * hand and nothing fights scrolling, row taps or Android's edge gestures:
 *   tap = talk · double-tap = search · hold = capture · slide up = the arc · slide down = back · slide sideways or along the orbit = move along
 * The arc (92/1.2) is the GTD verbs plus PARA and Jarvis. 92/3.32 You go out to a verb, then come back in: its places stand between the
 * verbs and the orb. Letting go on the orb, or where nothing is lit, leaves. Every change ticks.
 */

/** 92/1.2 A place of a verb; [subs] (92/2.1) is its ring 3 scrub list (contexts, Horizons levels, recent folders), first nearest the thumb. */
class ArcItem(val label: String, val subs: List<ArcItem> = emptyList(), val go: () -> Unit)

/** 92/1.2 A verb on the arc: its name, a count worth noticing (0 hides it) and its places, the first being where a bare release lands. */
class ArcSector(val label: String, val count: Int, val items: List<ArcItem>)

/** 92/1.3 What the screen in front does with the orb's sideways and back. Screens fill it in with [OrbAnswers]. */
class OrbScreen {
    /** Moves [n] steps along (+1 forward) at [scale] 0, 1 or 2 (days, weeks, months on Calendar); the label to show, or null. */
    var along: ((n: Int, scale: Int) -> String?)? by androidx.compose.runtime.mutableStateOf(null) // 92/3.4 state: the rail shows only while set
    /** Steps back inside the screen (Week → Day, another day → today); false when there is nothing to step back to here. */
    var back: (() -> Boolean)? by androidx.compose.runtime.mutableStateOf(null)
}

val LocalOrbScreen = staticCompositionLocalOf { OrbScreen() }

/** 92/1.3 The screen in front answers the orb's sideways ([along]) and back ([back]) while it is shown. */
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
 * 92/3.15 The orbit: the top half of a circle ([c], [r], in the orb layer's pixels), turned [tilt] degrees clockwise. Only that half,
 * so no lower side hangs down past the orb when the line is dragged above it.
 */
data class Orbit(val c: Offset, val r: Float, val tilt: Float = 0f) {
    /** The point of the line [deg] degrees round (screen angles: 180 left end, 270 top), before the tilt. */
    private fun at(deg: Float) = Math.toRadians((deg + tilt).toDouble()).let { c + Offset(cos(it).toFloat(), sin(it).toFloat()) * r }
    /** 92/3.15 Kept usable: radius in limits, and some of the line on screen; if none is, it is moved just far enough. */
    fun clamp(w: Float, h: Float, d: androidx.compose.ui.unit.Density): Orbit = with(d) {
        if (w <= 0f || h <= 0f) return this@Orbit
        val minR = 150.dp.toPx()
        val o = copy(r = r.coerceIn(minR, (h * 1.6f).coerceAtLeast(minR)))
        val box = androidx.compose.ui.geometry.Rect(24.dp.toPx(), 48.dp.toPx(), w - 24.dp.toPx(), h - 24.dp.toPx())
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
    /** How far [p] is from the drawn half; the other half of the circle is not there. */
    fun distance(p: Offset): Float {
        val rel = ((Math.toDegrees(angle(p).toDouble()).toFloat() - tilt) % 360f + 360f) % 360f
        return if (rel in 175f..360f || rel < 5f) abs((p - c).getDistance() - r) else Float.MAX_VALUE
    }
    fun angle(p: Offset) = atan2(p.y - c.y, p.x - c.x)
    companion object {
        /** The default: through a point [ORBIT_GAP] above the orb and, 77 dp lower, the left edge; centred 20 dp past the right edge. */
        fun through(orb: Offset, w: Float, d: androidx.compose.ui.unit.Density): Orbit = with(d) {
            val o = orb - Offset(0f, ORBIT_GAP.toPx())
            val cx = w + 20.dp.toPx()
            val ya = o.y + 77.dp.toPx()
            val cy = ((o.x - cx) * (o.x - cx) + o.y * o.y - cx * cx - ya * ya) / (2f * (o.y - ya))
            Orbit(Offset(cx, cy), (o - Offset(cx, cy)).getDistance())
        }
    }
}

/** 92/3.9 What the layer (which draws the orbit) and [orbitCatch] (which takes its touches) share. */
class OrbitState {
    /** The line as drawn now, and where the orb layer and the orb are. */
    var shown: Orbit? = null
    var origin = Offset.Zero
    var shellOrigin = Offset.Zero
    /** 92/3.17 The finger now down started on the line, so nothing under it may long-press. */
    var onLine = false
    var orb = Offset.Zero
    /** 92/3.34 The mode orb's centre, so its own hold is never taken by the line. */
    var modeOrb = Offset.Unspecified
    /** 92/3.34 The arc is up, so the mode orb steps aside. */
    var arcOpen by androidx.compose.runtime.mutableStateOf(false)
    var tick: () -> Unit = {}
    var thud: () -> Unit = {}
    var clamp: (Orbit) -> Orbit = { it }
    var keep: (Orbit) -> Unit = {}
    /** 92/3.11 Where you put it, its centre relative to the orb's so it travels with the orb; null for the default. */
    var custom by androidx.compose.runtime.mutableStateOf<Orbit?>(null)
    var active by androidx.compose.runtime.mutableStateOf(false)
    var adjusting by androidx.compose.runtime.mutableStateOf(false)
    var angle by androidx.compose.runtime.mutableFloatStateOf(0f)
    var label by androidx.compose.runtime.mutableStateOf<String?>(null)
}

private enum class OrbitCatchMode { IDLE, SWEEP, HELD, DRAG, PINCH_ROTATE }

/**
 * 92/3.10 Put on the shell's root. One finger sliding along the orbit steps (one per 34 dp, clockwise forward; pulling out past
 * the line gives weeks, then months). Hold one finger still on the line ([ORBIT_HOLD_MS]) until it buzzes, then drag to move it. Two
 * fingers on the line pinch to scale and twist to rotate about their midpoint. A tap, or a drag across before the hold fires, goes
 * to the screen beneath.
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
                // 92/3.10 hold fired while still on the line: buzz and claim all later events of this gesture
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
                // along the line (its tangent) is taken; across it belongs to the screen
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
            // a second finger that lands late, after the hold buzzed but before any drag, still pinches and twists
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

private enum class OrbMode { IDLE, ARC, ALONG, DOWN, HELD, MOVING }

/**
 * 92/3.2 Where you moved the orb: its offset from the default spot, in dp (x right, y down), kept in the `orb` prefs. [changes] lets a
 * reset from Settings move it at once.
 */
object OrbSpot {
    private fun prefs(c: android.content.Context) = c.getSharedPreferences("orb", android.content.Context.MODE_PRIVATE)
    val changes = androidx.compose.runtime.mutableIntStateOf(0)
    fun read(c: android.content.Context) = prefs(c).let { Offset(it.getFloat("spot_dx", 0f), it.getFloat("spot_dy", 0f)) }
    fun save(c: android.content.Context, dp: Offset) = prefs(c).edit().putFloat("spot_dx", dp.x).putFloat("spot_dy", dp.y).apply()
    /** 92/3.11 The moved orbit: its centre in dp from the orb's centre and its radius in dp; null while never moved. */
    fun readOrbit(c: android.content.Context, density: Float): Orbit? = prefs(c).let {
        if (!it.contains("orbit_rr")) null
        else Orbit(Offset(it.getFloat("orbit_ox", 0f), it.getFloat("orbit_oy", 0f)) * density, it.getFloat("orbit_rr", 0f) * density, it.getFloat("orbit_tilt", 0f))
    }
    fun saveOrbit(c: android.content.Context, o: Orbit, density: Float) =
        prefs(c).edit().putFloat("orbit_ox", o.c.x / density).putFloat("orbit_oy", o.c.y / density).putFloat("orbit_rr", o.r / density).putFloat("orbit_tilt", o.tilt).apply()
    /** 92/3.34 The mode orb's offset from its default spot, in dp. */
    fun readMode(c: android.content.Context) = prefs(c).let { Offset(it.getFloat("mode_dx", 0f), it.getFloat("mode_dy", 0f)) }
    fun saveMode(c: android.content.Context, dp: Offset) = prefs(c).edit().putFloat("mode_dx", dp.x).putFloat("mode_dy", dp.y).apply()
    fun reset(c: android.content.Context) { prefs(c).edit().remove("mode_dx").remove("mode_dy").remove("spot_dx").remove("spot_dy").remove("orbit_ox").remove("orbit_oy").remove("orbit_rr").remove("orbit_tilt").apply(); changes.intValue++ }
    fun moved(c: android.content.Context) = read(c) != Offset.Zero || readMode(c) != Offset.Zero || prefs(c).contains("orbit_rr")
}

private const val HOLD_MS = 450L
/** 92/3.33 Holding this long arms moving the orb; a shorter hold that then slides is an ordinary slide. */
internal const val MOVE_HOLD_MS = 1200L
private const val ORBIT_HOLD_MS = 1000L
private const val DOUBLE_TAP_MS = 260L
internal val ORB = 58.dp
private val CANCEL_R = 60.dp
/**
 * 92/3.32 The verbs stand on [VERB_R]; past [VERB_PICK] the thumb picks a verb, inside it picks one of that verb's places.
 * 92/3.36 The thumb stops well short of the verb it picks, so the verb stays in view.
 */
private val VERB_R = 320.dp
private val VERB_PICK = 236.dp
/** 92/3.36 A place lights while the thumb is this far below it, so the finger never covers what it is choosing. */
private val PLACE_LIFT = 64.dp
/** 92/3.32 The places' grid: two columns, the lowest row clear of the cancel circle, its centre over the orb. */
private val PLACE_W = 132.dp
private val PLACE_H = 48.dp
private val PLACE_LOW = 150.dp
private val PLACE_LEFT = 0.dp
private val PLACE_REACH = 58.dp
private val STEP = 34.dp
private const val DWELL_MS = 400L
private val SCRUB = 30.dp
private val SCRUB_LEAVE = 76.dp
/** 92/3.2 The default gap between the orb and the gesture bar (was 18 dp in 92/1.1). */
internal val ORB_LIFT = 88.dp
/** 92/3.9 How far above the orb's centre the orbit passes until you move it. */
private val ORBIT_GAP = 64.dp

/** 92/3.13 A slide within this many degrees of flat moves along; anything steeper is the arc (up) or back (down). */
private const val FLAT_DEG = 20

/**
 * 92/3.12 The angles (degrees, 90 straight up, 180 left) of [n] places [r] from the orb at [c], fitted to the screen: the widest run of
 * angles where a chip stays on screen that lies nearest the usual fan (up and left), [span] wide at most, first place leftmost.
 */
private fun fan(n: Int, c: Offset, r: Float, area: androidx.compose.ui.geometry.Rect, span: Float): List<Float> {
    if (n <= 0) return emptyList()
    fun fits(a: Int) = (c + polar(r, a.toFloat())).let { it.x >= area.left && it.x <= area.right && it.y >= area.top && it.y <= area.bottom }
    val want = 125f
    // the best run of fitting angles within [lo]..[hi]
    fun best(lo: Int, hi: Int): IntRange? {
        val runs = mutableListOf<IntRange>()
        var from: Int? = null
        for (a in lo..hi) {
            if (fits(a)) { if (from == null) from = a } else from?.let { runs += it until a; from = null }
        }
        from?.let { runs += it..hi }
        return runs.maxByOrNull { minOf(it.last - it.first, span.toInt()) * 4 - abs((it.first + it.last) / 2f - want) }
    }
    // 92/3.13 above the flat band, so heading straight for a place never reads as sideways; against a screen edge, where the places
    // would not fit there, anywhere on screen
    val run = best(FLAT_DEG, 180 - FLAT_DEG)?.takeIf { it.last - it.first >= (n - 1) * 17 }
        ?: best(-90, 270) ?: return List(n) { want }
    val width = minOf(span, (run.last - run.first).toFloat())
    val mid = want.coerceIn(run.first + width / 2f, run.last - width / 2f)
    return List(n) { if (n == 1) mid else mid + width / 2f - it * (width / (n - 1)) }
}

/** The thumb's angle from the orb, -90..270 like [fan]. */
private fun thumbAngle(v: Offset): Float {
    val a = Math.toDegrees(atan2(-v.y.toDouble(), v.x.toDouble())).toFloat()
    return if (a < -90f) a + 360f else a
}

private fun nearest(angle: Float, at: List<Float>) = at.indices.minByOrNull { abs(((at[it] - angle + 540f) % 360f) - 180f) } ?: -1

/**
 * 92/3.32 Where a verb's [n] places stand, between the orb at [c] and the verbs: a grid two wide, read top left first, so chips never
 * overlap. Kept inside a layer [w] pixels wide.
 */
private fun placesAt(n: Int, c: Offset, w: Float, d: androidx.compose.ui.unit.Density): List<Offset> = with(d) {
    val col = PLACE_W.toPx()
    val row = PLACE_H.toPx()
    val rows = (n + 1) / 2
    val cx = (c.x - PLACE_LEFT.toPx()).coerceIn(col + 4.dp.toPx(), (w - col - 4.dp.toPx()).coerceAtLeast(col + 4.dp.toPx()))
    val low = c.y - PLACE_LOW.toPx()
    List(n) { i ->
        val alone = i == n - 1 && n % 2 == 1
        val x = if (alone) cx else cx + (if (i % 2 == 0) -col / 2f else col / 2f)
        Offset(x, low - (rows - 1 - i / 2) * row)
    }
}

private fun polar(r: Float, deg: Float) = Offset(r * cos(Math.toRadians(deg.toDouble())).toFloat(), -r * sin(Math.toRadians(deg.toDouble())).toFloat())

/** Places a child with its centre at [p] (in the parent's coordinates). */
private fun Modifier.centredAt(p: Offset) = layout { m, c ->
    val pl = m.measure(c.copy(minWidth = 0, minHeight = 0))
    // 92/3.12 never cut off: kept inside the parent
    val x = (p.x - pl.width / 2f).roundToInt().coerceIn(0, (c.maxWidth - pl.width).coerceAtLeast(0))
    val y = (p.y - pl.height / 2f).roundToInt().coerceIn(0, (c.maxHeight - pl.height).coerceAtLeast(0))
    layout(pl.width, pl.height) { pl.place(x, y) }
}

/**
 * 92/1.1 The orb and, while the thumb slides, the arc or the along label over the whole screen. [listening] fills the orb green.
 * [wide]: the unfolded Fold, where the orb sits under the right pane.
 */
@Composable
fun ThumbOrbLayer(
    orbit: OrbitState,
    sectors: List<ArcSector>,
    listening: Boolean,
    wide: Boolean,
    onTalk: () -> Unit,
    onSearch: () -> Unit,
    onCapture: () -> Unit,
    onBack: () -> Unit,
    onShowAll: () -> Unit,
) {
    val look = LocalLook.current
    val view = LocalView.current
    val density = LocalDensity.current
    val screen = LocalOrbScreen.current
    fun tick() = view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    fun thud() = view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

    var mode by remember { mutableStateOf(OrbMode.IDLE) }
    var pull by remember { mutableStateOf(Offset.Zero) } // thumb minus orb centre, px
    var hover1 by remember { mutableIntStateOf(-1) }
    var hover2 by remember { mutableIntStateOf(-1) }
    var scrub by remember { mutableIntStateOf(-1) } // 92/2.1 ring 3 index, -1 when not scrubbing
    var scrubFrom by remember { mutableStateOf(Offset.Zero) }
    var alongLabel by remember { mutableStateOf<String?>(null) }
    val lastChild = remember { mutableStateMapOf<Int, Int>() } // 92/1.2 each sector reopens where you last were
    var orbCentre by remember { mutableStateOf(Offset.Zero) }
    val context = androidx.compose.ui.platform.LocalContext.current
    // 92/3.2 the saved spot (dp from the default), and the live drag while moving it (px)
    var spot by remember(OrbSpot.changes.intValue) { mutableStateOf(OrbSpot.read(context)) }
    var dragPx by remember { mutableStateOf(Offset.Zero) }
    var layerOrigin by remember { mutableStateOf(Offset.Zero) }
    var layerSize by remember { mutableStateOf(androidx.compose.ui.geometry.Size.Zero) }

    val now by rememberUpdatedState(sectors)
    val talk by rememberUpdatedState(onTalk)
    val search by rememberUpdatedState(onSearch)
    val capture by rememberUpdatedState(onCapture)
    val back by rememberUpdatedState(onBack)

    val px = with(density) { object { val cancel = CANCEL_R.toPx(); val pick = VERB_PICK.toPx(); val reach = PLACE_REACH.toPx(); val lift = PLACE_LIFT.toPx(); val step = STEP.toPx(); val down = 40.dp.toPx(); val lift1 = 70.dp.toPx(); val lift2 = 140.dp.toPx(); val scrubStep = SCRUB.toPx(); val leave = SCRUB_LEAVE.toPx() } }

    // 92/3.12 the verbs' fan, fitted to where the orb is now
    fun verbsAt(n: Int) = with(density) {
        fan(n, orbCentre - layerOrigin, VERB_R.toPx(), androidx.compose.ui.geometry.Rect(40.dp.toPx(), 96.dp.toPx(), layerSize.width - 40.dp.toPx(), layerSize.height - 48.dp.toPx()), 120f)
    }
    fun places(n: Int) = placesAt(n, orbCentre - layerOrigin, layerSize.width, density)

    fun arcMove(v: Offset) {
        val d = v.getDistance()
        val s = now
        // 92/2.1 a list is open (the thumb rested on its place): up and down scrub it; a slide off to the side lets go of it
        val subs = s.getOrNull(hover1)?.items?.getOrNull(hover2)?.subs.orEmpty()
        if (scrub >= 0) {
            if (d >= px.cancel && subs.isNotEmpty() && abs(v.x - scrubFrom.x) < px.leave) {
                val i = ((scrubFrom.y - v.y) / px.scrubStep).toInt().coerceIn(0, subs.lastIndex)
                if (i != scrub) { scrub = i; tick() }
                return
            }
            scrub = -1
        }
        // 92/3.36 the point just above the thumb, and the place it is nearest to among the open verb's
        val at = orbCentre - layerOrigin + v - Offset(0f, px.lift)
        val grid = places(s.getOrNull(hover1)?.items?.size ?: 0)
        val near = grid.indices.minByOrNull { (grid[it] - at).getDistance() } ?: -1
        val onPlace = near >= 0 && (grid[near] - at).getDistance() < px.reach
        val (h1, h2) = when {
            d < px.cancel -> -1 to -1
            // 92/3.32 a verb is picked only out at the verbs; coming back in keeps it and picks among its places
            d >= px.pick -> nearest(thumbAngle(v), verbsAt(s.size)) to -1
            else -> hover1 to (if (onPlace) near else -1)
        }
        if (h1 != hover1 || h2 != hover2) { hover1 = h1; hover2 = h2; tick() }
    }

    /** 92/3.32 Lands on what is lit: a list entry, a place, or (still out on a verb) the place last used there. Anything else leaves. */
    fun arcEnd() {
        val sector = now.getOrNull(hover1)
        val sub = sector?.items?.getOrNull(hover2)?.subs?.getOrNull(scrub)
        val j = when {
            sector == null || sector.items.isEmpty() -> -1
            hover2 >= 0 -> hover2
            pull.getDistance() >= px.pick -> (lastChild[hover1] ?: 0).coerceIn(0, sector.items.lastIndex)
            else -> -1
        }
        if (sector != null && j >= 0) {
            lastChild[hover1] = j
            thud()
            if (sub != null) sub.go() else sector.items[j].go()
        }
        hover1 = -1; hover2 = -1; scrub = -1
    }

    // 92/2.1 resting on a place that has a list opens it
    androidx.compose.runtime.LaunchedEffect(hover1, hover2, mode) {
        if (mode != OrbMode.ARC || hover2 < 0 || scrub >= 0) return@LaunchedEffect
        if (now.getOrNull(hover1)?.items?.getOrNull(hover2)?.subs.isNullOrEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(DWELL_MS)
        scrub = 0; scrubFrom = pull; tick()
    }

    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { layerOrigin = it.positionInRoot(); layerSize = androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()) }) {
        val c = orbCentre - layerOrigin
        val layerWidth = maxWidth
        val layerHeight = maxHeight
        // the arc: the screen dims, the verbs stand round the thumb, the open verb's places between them and the orb, and the top
        // line says where a release lands
        if (mode == OrbMode.ARC) {
            Box(Modifier.fillMaxSize().background(look.sheet.copy(alpha = 0.9f))) {
                val r = with(density) { VERB_R.toPx() }
                val wLayer = with(density) { layerWidth.toPx() }
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(look.line, r, c, style = Stroke(1.dp.toPx()))
                    drawCircle(look.line, CANCEL_R.toPx(), c, style = Stroke(1.dp.toPx()))
                    if (pull != Offset.Zero) drawLine(look.go.copy(alpha = 0.5f), c, c + pull, 2.dp.toPx())
                }
                val s = sectors
                val sector = s.getOrNull(hover1)
                val held = sector?.items?.getOrNull(hover2)
                val sub = held?.subs?.getOrNull(scrub)
                val out = pull.getDistance() >= px.pick
                Text(
                    when {
                        sector == null -> "Slide out to a choice · let go on ✕ to cancel"
                        sub != null -> "${sector.label} › ${held.label} › ${sub.label}"
                        held != null -> "${sector.label} › ${held.label}"
                        out -> "${sector.label} › ${sector.items.getOrNull(lastChild[hover1] ?: 0)?.label.orEmpty()} · or come back in to choose"
                        else -> "${sector.label} · let go here to cancel"
                    },
                    style = LivingType.body, color = if (held != null || (sector != null && out)) look.go else look.muted,
                    modifier = Modifier.statusBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp),
                )
                if (sub == null) {
                    val at = verbsAt(s.size)
                    s.forEachIndexed { i, sec -> ArcChip(sec.label, sec.count, i == hover1, Modifier.centredAt(c + polar(r, at[i]))) }
                    val grid = places(sector?.items?.size ?: 0)
                    sector?.items?.forEachIndexed { j, item -> ArcChip(item.label + if (item.subs.isNotEmpty()) " ›" else "", 0, j == hover2, Modifier.centredAt(grid[j])) }
                } else {
                    // 92/2.1 the hovered place's list takes over from the arc, first entry lowest
                    val gap = with(density) { 42.dp.toPx() }
                    val low = c.y - with(density) { PLACE_LOW.toPx() }
                    val x = (c.x - with(density) { PLACE_LEFT.toPx() }).coerceIn(wLayer * 0.25f, wLayer * 0.75f)
                    held.subs.forEachIndexed { k, item -> ArcChip(item.label, 0, k == scrub, Modifier.centredAt(Offset(x, (low - k * gap).coerceAtLeast(gap * 3f)))) }
                }
            }
        }
        // sideways: the place you are moving to, big, right above the thumb
        val label = if (orbit.active) orbit.label else if (mode == OrbMode.ALONG) alongLabel else null
        if (label != null) {
            val w = with(density) { layerWidth.toPx() }
            val at = Offset(w / 2f, c.y - with(density) { 96.dp.toPx() })
            Text(
                label, style = LivingType.title.copy(fontSize = 28.sp), color = look.text,
                modifier = Modifier.centredAt(at).clip(RoundedCornerShape(14.dp)).background(look.card)
                    .livingOutline(look.go.copy(alpha = 0.6f), RoundedCornerShape(14.dp)).padding(horizontal = 18.dp, vertical = 10.dp),
            )
        }

        // 92/3.15 the orbit: half a circle on screens that move along. Only drawn here;
        // [orbitCatch] on the shell takes its touches, so taps on whatever lies under it still reach the screen.
        val wPx = with(density) { layerWidth.toPx() }
        val hPx = with(density) { layerHeight.toPx() }
        val saved = OrbSpot.changes.intValue
        androidx.compose.runtime.LaunchedEffect(saved) { orbit.custom = OrbSpot.readOrbit(context, density.density) }
        val main = if (orbCentre == Offset.Zero) null else orbCentre - layerOrigin
        val line = main?.let { (orbit.custom?.let { o -> o.copy(c = it + o.c) } ?: Orbit.through(it, wPx, density)).clamp(wPx, hPx, density) }
        androidx.compose.runtime.SideEffect {
            orbit.arcOpen = mode == OrbMode.ARC
            orbit.shown = line
            orbit.origin = layerOrigin
            orbit.orb = main ?: Offset.Zero
            orbit.tick = { tick() }
            orbit.thud = { thud() }
            orbit.clamp = { it.clamp(wPx, hPx, density) }
            orbit.keep = { OrbSpot.saveOrbit(context, it, density.density) }
        }
        if (line != null && (mode == OrbMode.IDLE || mode == OrbMode.MOVING || mode == OrbMode.ALONG) && (screen.along != null || orbit.active || orbit.adjusting)) {
            val on = orbit.active || orbit.adjusting
            Canvas(Modifier.fillMaxSize().clipToBounds()) {
                drawArc(
                    if (on) look.go else look.muted.copy(alpha = 0.45f), 180f + line.tilt, 180f, false,
                    topLeft = line.c - Offset(line.r, line.r), size = androidx.compose.ui.geometry.Size(line.r * 2, line.r * 2),
                    style = Stroke((if (on) 3.dp else 2.dp).toPx()),
                )
                if (orbit.active) drawCircle(look.go, 9.dp.toPx(), line.c + Offset(cos(orbit.angle), sin(orbit.angle)) * line.r)
            }
        }

        // the orb, a little past two thirds across (under the right pane when unfolded), above the system gesture bar
        val active = mode != OrbMode.IDLE
        // 92/3.30 while listening a ring pulses around the orb (a steady ring when the phone's animations are off), so a glance shows Jarvis heard you
        // the ring's clock only runs while the orb listens (an always-on loop would redraw the orb for nothing)
        val ringPulse = remember { Animatable(0f) }
        val ringStill = remember(context) { StageEnvironment.systemAnimationsOff(context) }
        LaunchedEffect(listening, ringStill) {
            if (listening && !ringStill) {
                while (true) { ringPulse.snapTo(0f); ringPulse.animateTo(1f, tween(900, easing = LinearEasing)) }
            } else ringPulse.snapTo(0f)
        }
        val grow by animateFloatAsState(if (active) 1.14f else 1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy), label = "orb grow")
        val stretch = if (mode == OrbMode.ARC || mode == OrbMode.IDLE) Offset.Zero else Offset(pull.x.coerceIn(-60f, 60f) * 0.3f, pull.y.coerceIn(-60f, 60f) * 0.3f)
        // 92/3.2 the default sits ~70 dp above the gesture bar, under the thumb tip rather than its joint; a moved orb stays on screen
        val baseX = maxWidth * (if (wide) 0.80f else 0.66f)
        val minDx = -(baseX - ORB / 2 - 8.dp); val maxDx = maxWidth - baseX - ORB / 2 - 8.dp
        val minDy = -(maxHeight * 0.5f); val maxDy = ORB_LIFT - 10.dp
        fun clampDp(x: androidx.compose.ui.unit.Dp, y: androidx.compose.ui.unit.Dp) = Offset(x.coerceIn(minDx, maxDx).value, y.coerceIn(minDy, maxDy).value)
        val shown = with(density) { clampDp(spot.x.dp + dragPx.x.toDp(), spot.y.dp + dragPx.y.toDp()) }
        val clampNow by rememberUpdatedState(::clampDp)
        // 92/3.35 the preview switch travels just under the orb, and stays above the gesture bar when the orb sits low
        if (mode == OrbMode.IDLE) OrbPanelSwitch(
            "Show all",
            Modifier.align(Alignment.BottomStart).padding(start = baseX - 46.dp).navigationBarsPadding().padding(bottom = ORB_LIFT - 42.dp)
                .offset(shown.x.dp, minOf(shown.y.dp, ORB_LIFT - 44.dp)),
            onShowAll,
        )
        Box(
            Modifier.align(Alignment.BottomStart).padding(start = baseX - ORB / 2).navigationBarsPadding().padding(bottom = ORB_LIFT)
                .offset(shown.x.dp, shown.y.dp)
                .size(ORB)
                .onGloballyPositioned { val p = it.positionInRoot(); orbCentre = Offset(p.x + it.size.width / 2f, p.y + it.size.height / 2f) }
                .pointerInput(Unit) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        val deadline = System.currentTimeMillis() + HOLD_MS
                        val start = down.position
                        val centre = Offset(size.width / 2f, size.height / 2f)
                        var m = OrbMode.IDLE
                        var last = start
                        var stepsDone = 0
                        var armed = false // 92/3.33 held long enough to move the orb
                        while (true) {
                            val until = if (m == OrbMode.IDLE) deadline else if (m == OrbMode.HELD && !armed) deadline - HOLD_MS + MOVE_HOLD_MS else 0L
                            val e = if (until > 0L) withTimeoutOrNull((until - System.currentTimeMillis()).coerceAtLeast(1L)) { awaitPointerEvent() } else awaitPointerEvent()
                            // 92/1.1 + 92/3.33 hold: let go without moving to capture, or keep holding to a second buzz and drag to move the orb
                            if (e == null) {
                                if (m == OrbMode.HELD) armed = true else { m = OrbMode.HELD; mode = m }
                                thud(); continue
                            }
                            val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) { last = ch.position; break }
                            val delta = ch.positionChange()
                            ch.consume()
                            last = ch.position
                            val v = last - start
                            // 92/3.33 a slide that starts before moving is armed is an ordinary slide, not a move
                            if (m == OrbMode.HELD && !armed && v.getDistance() > slop * 2) m = OrbMode.IDLE
                            // 92/3.13 the direction is read a little past the slop, where it is steadier; sideways is a nearly flat
                            // slide on a screen that moves along
                            if (m == OrbMode.IDLE && v.getDistance() > slop * 2) {
                                val flat = screen.along != null && abs(v.y) < abs(v.x) * kotlin.math.tan(Math.toRadians(FLAT_DEG.toDouble())).toFloat()
                                m = if (flat) OrbMode.ALONG else if (v.y < 0) OrbMode.ARC else OrbMode.DOWN
                                mode = m
                                if (m == OrbMode.ARC) tick()
                            }
                            if (m == OrbMode.HELD && armed && v.getDistance() > slop) { m = OrbMode.MOVING; mode = m; tick() }
                            if (m == OrbMode.MOVING) { dragPx += delta; continue }
                            pull = last - centre
                            when (m) {
                                OrbMode.ARC -> arcMove(last - centre)
                                // 92/3.11 sideways moves along, one step per 34 dp; lifting the thumb gives weeks, then months
                                OrbMode.ALONG -> {
                                    val target = (v.x / px.step).toInt()
                                    if (target != stepsDone) {
                                        val scale = if (-v.y > px.lift2) 2 else if (-v.y > px.lift1) 1 else 0
                                        val said = screen.along?.invoke(target - stepsDone, scale)
                                        stepsDone = target
                                        if (said != null) { alongLabel = said; tick() }
                                    }
                                }
                                else -> {}
                            }
                        }
                        when (m) {
                            OrbMode.IDLE -> {
                                // 92/1.1 a tap talks, two taps search; the second tap is waited for briefly
                                val second = withTimeoutOrNull(DOUBLE_TAP_MS) { awaitFirstDown() }
                                if (second != null) { second.consume(); waitForUpOrCancellation(); tick(); search() } else talk()
                            }
                            OrbMode.HELD -> capture()
                            OrbMode.MOVING -> {
                                val to = with(density) { clampNow(spot.x.dp + dragPx.x.toDp(), spot.y.dp + dragPx.y.toDp()) }
                                spot = to; dragPx = Offset.Zero; OrbSpot.save(context, to); thud()
                            }
                            OrbMode.ARC -> arcEnd()
                            OrbMode.DOWN -> if (last.y - start.y > px.down) { tick(); back() }
                            else -> {}
                        }
                        mode = OrbMode.IDLE
                        pull = Offset.Zero
                        alongLabel = null
                    }
                }
                .graphicsLayer { scaleX = grow; scaleY = grow; translationX = stretch.x; translationY = stretch.y }
                .drawBehind {
                    if (listening) {
                        val t = if (ringStill) 0.5f else ringPulse.value
                        drawCircle(look.go.copy(alpha = 0.55f * (1f - t)), radius = size.minDimension / 2f + 4.dp.toPx() + 14.dp.toPx() * t, style = Stroke(width = 3.dp.toPx()))
                    }
                }
                .clip(CircleShape)
                .background(if (listening) look.go else look.accent.copy(alpha = if (active) 0.32f else 0.18f))
                .livingOutline(if (listening) look.go else look.accent, CircleShape)
                .semantics { contentDescription = "Jarvis orb: tap to talk, double-tap to search, hold to capture, slide up to go anywhere and let go on the orb to cancel, down to go back, sideways to move along" },
            contentAlignment = Alignment.Center,
        ) {
            // 92/3.32 while the arc is open the orb is the way out
            if (mode == OrbMode.ARC) Text("✕", style = LivingType.title, color = if (pull.getDistance() < px.cancel) look.go else look.text)
        }
    }
}

/** 92/1.2 A place on the arc: green when the thumb is on it, with an amber count when the sector has one. */
@Composable
private fun ArcChip(label: String, count: Int, on: Boolean, modifier: Modifier) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(99.dp)
    Row(
        modifier.clip(shape).background(if (on) look.go else look.card).livingOutline(if (on) look.go else look.line, shape).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, style = LivingType.body.copy(fontSize = 14.sp, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal), color = if (on) look.onGo else look.text, maxLines = 1)
        if (count > 0) Text("$count", style = LivingType.small.copy(fontWeight = FontWeight.Medium), color = if (on) look.onGo else look.amber)
    }
}
