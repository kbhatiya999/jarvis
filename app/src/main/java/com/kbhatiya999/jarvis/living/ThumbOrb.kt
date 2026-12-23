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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width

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
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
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
 * The arc (92/1.2) is the GTD verbs plus PARA and Jarvis. 92/3.38 Slide, lift, tap: a short slide toward a verb picks it by direction
 * (the verbs show high), letting go leaves its places on screen as rows to tap. Nothing has to be held or steered.
 */

/** 92/1.2 A place of a verb; [subs] (92/2.1) are the places inside it (contexts, Horizons levels, recent folders), shown on its row. */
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
        /** 92/3.39 The default follows a right thumb's sweep: centred by the thumb's root (past the right edge, below the orb), passing [ORBIT_GAP] above the orb. */
        fun through(orb: Offset, w: Float, d: androidx.compose.ui.unit.Density): Orbit = with(d) {
            val o = orb - Offset(0f, ORBIT_GAP.toPx())
            val c = Offset(w + 30.dp.toPx(), orb.y + 130.dp.toPx())
            Orbit(c, (o - c).getDistance())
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
    fun read(c: android.content.Context) = prefs(c).let { Offset(it.getFloat("spot39_dx", 0f), it.getFloat("spot39_dy", 0f)) }
    fun save(c: android.content.Context, dp: Offset) = prefs(c).edit().putFloat("spot39_dx", dp.x).putFloat("spot39_dy", dp.y).apply().also { changes.intValue++ }
    /** 92/3.11 The moved orbit: its centre in dp from the orb's centre and its radius in dp; null while never moved. */
    fun readOrbit(c: android.content.Context, density: Float): Orbit? = prefs(c).let {
        if (!it.contains("orbit39_rr")) null
        else Orbit(Offset(it.getFloat("orbit39_ox", 0f), it.getFloat("orbit39_oy", 0f)) * density, it.getFloat("orbit39_rr", 0f) * density, it.getFloat("orbit39_tilt", 0f))
    }
    fun saveOrbit(c: android.content.Context, o: Orbit, density: Float) =
        prefs(c).edit().putFloat("orbit39_ox", o.c.x / density).putFloat("orbit39_oy", o.c.y / density).putFloat("orbit39_rr", o.r / density).putFloat("orbit39_tilt", o.tilt).apply()
    /** 92/3.34 The mode orb's offset from its default spot, in dp. */
    fun readMode(c: android.content.Context) = prefs(c).let { Offset(it.getFloat("mode39_dx", 0f), it.getFloat("mode39_dy", 0f)) }
    fun saveMode(c: android.content.Context, dp: Offset) = prefs(c).edit().putFloat("mode39_dx", dp.x).putFloat("mode39_dy", dp.y).apply().also { changes.intValue++ }
    fun reset(c: android.content.Context) { prefs(c).edit().remove("mode39_dx").remove("mode39_dy").remove("spot39_dx").remove("spot39_dy").remove("orbit39_ox").remove("orbit39_oy").remove("orbit39_rr").remove("orbit39_tilt").apply(); changes.intValue++ }
    fun moved(c: android.content.Context) = read(c) != Offset.Zero || readMode(c) != Offset.Zero || prefs(c).contains("orbit39_rr")
}

private const val HOLD_MS = 450L
/** 92/3.33 Holding this long arms moving the orb; a shorter hold that then slides is an ordinary slide. */
internal const val MOVE_HOLD_MS = 1200L
private const val ORBIT_HOLD_MS = 1000L
private const val DOUBLE_TAP_MS = 260L
internal val ORB = 58.dp
private val CANCEL_R = 40.dp
/** 92/3.38 How far from the orb the dots showing each verb's direction sit; a verb lights as soon as the thumb leaves [CANCEL_R]. */
private val VERB_DOT = 80.dp
private val STEP = 34.dp
/** 92/3.39 The default gap between the orb and the gesture bar: where a right thumb rests slightly bent (was 88 dp in 92/3.2). */
internal val ORB_LIFT = 180.dp
/** 92/3.9 How far above the orb's centre the orbit passes until you move it. */
private val ORBIT_GAP = 64.dp

/** 92/3.13 A slide within this many degrees of flat moves along; anything steeper is the arc (up) or back (down). */
private const val FLAT_DEG = 20

/**
 * 92/3.37 The thumb directions (degrees, 90 straight up) of [n] verbs, leftmost first: 100 degrees of the thumb's easy side, kept
 * above the flat band so a slide toward a verb never reads as sideways. [left] is an orb moved to the left half.
 */
private fun verbAngles(n: Int, left: Boolean): List<Float> {
    val first = if (left) 125f else 155f
    return List(n) { if (n == 1) first - 50f else first - it * (100f / (n - 1)) }
}

/** The thumb's angle from the orb, -90..270 like [fan]. */
private fun thumbAngle(v: Offset): Float {
    val a = Math.toDegrees(atan2(-v.y.toDouble(), v.x.toDouble())).toFloat()
    return if (a < -90f) a + 360f else a
}

private fun nearest(angle: Float, at: List<Float>) = at.indices.minByOrNull { abs(((at[it] - angle + 540f) % 360f) - 180f) } ?: -1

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
    /** T102: the place in the bar, in root px of the orb's top left; with it the orb does not move and draws no orbit or switch. */
    dock: Offset? = null,
) {
    val docked by rememberUpdatedState(dock != null)
    val look = LocalLook.current
    val view = LocalView.current
    val density = LocalDensity.current
    val screen = LocalOrbScreen.current
    fun tick() = view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    fun thud() = view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

    var mode by remember { mutableStateOf(OrbMode.IDLE) }
    var pull by remember { mutableStateOf(Offset.Zero) } // thumb minus orb centre, px
    var hover1 by remember { mutableIntStateOf(-1) }
    var open by remember { mutableIntStateOf(-1) } // 92/3.38 the verb whose places are on screen, -1 none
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

    val px = with(density) { object { val cancel = CANCEL_R.toPx(); val step = STEP.toPx(); val down = 40.dp.toPx(); val lift1 = 70.dp.toPx(); val lift2 = 140.dp.toPx() } }

    fun angles(n: Int) = verbAngles(n, orbCentre.x - layerOrigin.x < layerSize.width / 2f)

    // 92/3.38 the direction lights a verb; letting go leaves its places on screen
    fun arcMove(v: Offset) {
        val h = if (v.getDistance() < px.cancel) -1 else nearest(thumbAngle(v), angles(now.size))
        if (h != hover1) { hover1 = h; tick() }
    }

    fun arcEnd() {
        if (now.getOrNull(hover1)?.items?.isNotEmpty() == true) { open = hover1; thud() }
        hover1 = -1
    }

    /** 92/3.38 Opens a tapped place (or one of its sub-places) and remembers it, so it is nearest the thumb next time. */
    fun pick(verb: Int, place: Int, go: () -> Unit) {
        lastChild[verb] = place
        open = -1
        thud()
        go()
    }
    androidx.activity.compose.BackHandler(open >= 0) { open = -1 }

    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { layerOrigin = it.positionInRoot(); layerSize = androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()) }) {
        val c = orbCentre - layerOrigin
        val layerWidth = maxWidth
        val layerHeight = maxHeight
        // 92/3.38 while sliding: the screen dims and the verbs stand high, the thumb only gives a direction low down
        if (mode == OrbMode.ARC) {
            Box(Modifier.fillMaxSize().background(look.sheet.copy(alpha = 0.94f))) {
                val s = sectors
                val wLayer = with(density) { layerWidth.toPx() }
                fun dp(v: Int) = with(density) { v.dp.toPx() }
                val toward = angles(s.size)
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(look.line, CANCEL_R.toPx(), c, style = Stroke(1.dp.toPx()))
                    toward.forEachIndexed { i, a -> drawCircle(if (i == hover1) look.go else look.line, (if (i == hover1) 7 else 4).dp.toPx(), c + polar(VERB_DOT.toPx(), a)) }
                    if (pull != Offset.Zero) drawLine(look.go.copy(alpha = 0.5f), c, c + pull, 2.dp.toPx())
                }
                val sector = s.getOrNull(hover1)
                Text(
                    if (sector == null) "Slide a little toward a choice · let go on ✕ to cancel" else "${sector.label} · let go to see its places",
                    style = LivingType.body, color = if (sector != null) look.go else look.muted,
                    modifier = Modifier.statusBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp),
                )
                // the verbs on a shallow bow, in the same left-to-right order as the thumb's directions
                s.forEachIndexed { i, sec ->
                    val a = if (s.size == 1) 90f else 180f - i * (180f / (s.size - 1))
                    val on = polar(1f, a)
                    ArcChip(sec.label, sec.count, i == hover1, Modifier.centredAt(Offset(wLayer / 2f + on.x * (wLayer / 2f - dp(56)), dp(240) + on.y * dp(110))))
                }
            }
        }
        // 92/3.38 the lit verb's places, to tap: the one used last lowest, nearest the thumb; a place's own list sits on its row
        val panel = sectors.getOrNull(open)
        if (panel != null && mode != OrbMode.ARC) {
            val verb = open
            Box(Modifier.fillMaxSize().background(look.sheet.copy(alpha = 0.94f)).pointerInput(Unit) { detectTapGestures { open = -1 } }) {
                val above = with(density) { (c.y - ORB.toPx() / 2f).toDp() }
                Column(
                    Modifier.fillMaxWidth().height((above - 12.dp).coerceAtLeast(200.dp)).statusBarsPadding().padding(horizontal = 16.dp)
                        .verticalScroll(rememberScrollState(), reverseScrolling = true),
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
                ) {
                    Text(panel.label, style = LivingType.title, color = look.text, modifier = Modifier.padding(bottom = 4.dp))
                    val usual = (lastChild[verb] ?: 0).coerceIn(0, panel.items.lastIndex.coerceAtLeast(0))
                    // drawn top down, so the usual one is last
                    (panel.items.indices.filter { it != usual }.reversed() + usual).forEach { j ->
                        val item = panel.items.getOrNull(j) ?: return@forEach
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PlaceButton(item.label, j == usual, if (item.subs.isEmpty()) Modifier.fillMaxWidth() else Modifier.width(132.dp)) { pick(verb, j, item.go) }
                            if (item.subs.isNotEmpty()) Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item.subs.forEach { sub -> PlaceButton(sub.label, false, Modifier) { pick(verb, j, sub.go) } }
                            }
                        }
                    }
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
                modifier = Modifier.centredAt(at).clip(RoundedCornerShape(12.dp)).background(look.card)
                    .livingOutline(look.go.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(horizontal = 18.dp, vertical = 10.dp),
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
            orbit.arcOpen = mode == OrbMode.ARC || open >= 0
            orbit.shown = if (open >= 0) null else line
            orbit.origin = layerOrigin
            orbit.orb = main ?: Offset.Zero
            orbit.tick = { tick() }
            orbit.thud = { thud() }
            orbit.clamp = { it.clamp(wPx, hPx, density) }
            orbit.keep = { OrbSpot.saveOrbit(context, it, density.density) }
        }
        if (dock == null && line != null && open < 0 && (mode == OrbMode.IDLE || mode == OrbMode.MOVING || mode == OrbMode.ALONG) && (screen.along != null || orbit.active || orbit.adjusting)) {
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
        val baseX = maxWidth * (if (wide) 0.80f else 0.74f)
        val minDx = -(baseX - ORB / 2 - 8.dp); val maxDx = maxWidth - baseX - ORB / 2 - 8.dp
        val minDy = -(maxHeight * 0.5f); val maxDy = ORB_LIFT - 10.dp
        fun clampDp(x: androidx.compose.ui.unit.Dp, y: androidx.compose.ui.unit.Dp) = Offset(x.coerceIn(minDx, maxDx).value, y.coerceIn(minDy, maxDy).value)
        val shown = with(density) { clampDp(spot.x.dp + dragPx.x.toDp(), spot.y.dp + dragPx.y.toDp()) }
        val clampNow by rememberUpdatedState(::clampDp)
        // 92/3.35 the preview switch travels just under the orb, and stays above the gesture bar when the orb sits low
        if (dock == null && mode == OrbMode.IDLE && open < 0) OrbPanelSwitch(
            "Show all",
            Modifier.align(Alignment.BottomStart).padding(start = baseX - 46.dp).navigationBarsPadding().padding(bottom = ORB_LIFT - 42.dp)
                .offset(shown.x.dp, minOf(shown.y.dp, ORB_LIFT - 44.dp)),
            onShowAll,
        )
        Box(
            (if (dock != null) Modifier.offset { androidx.compose.ui.unit.IntOffset((dock.x - layerOrigin.x).toInt(), (dock.y - layerOrigin.y).toInt()) }
            else Modifier.align(Alignment.BottomStart).padding(start = baseX - ORB / 2).navigationBarsPadding().padding(bottom = ORB_LIFT)
                .offset(shown.x.dp, shown.y.dp))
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
                                if (m == OrbMode.HELD) armed = !docked else { m = OrbMode.HELD; mode = m }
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
                                // 92/3.38 with places on screen a tap on the orb closes them
                                if (open >= 0) { open = -1; tick(); return@awaitEachGesture }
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
                            OrbMode.DOWN -> if (last.y - start.y > px.down) { tick(); if (open >= 0) open = -1 else back() }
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
                .semantics {
                    contentDescription = if (open >= 0 || mode == OrbMode.ARC) "Jarvis orb: close menu" else "Jarvis orb"
                    onClick(label = if (open >= 0 || mode == OrbMode.ARC) "Close" else "Talk") {
                        if (open >= 0 || mode == OrbMode.ARC) { open = -1; mode = OrbMode.IDLE; tick() } else talk()
                        true
                    }
                    customActions = buildList {
                        add(CustomAccessibilityAction("Talk") { talk(); true })
                        add(CustomAccessibilityAction("Search") { tick(); search(); true })
                        add(CustomAccessibilityAction("Capture") { capture(); true })
                        add(CustomAccessibilityAction("Back") { tick(); if (open >= 0) open = -1 else back(); true })
                        if (screen.along != null) {
                            add(CustomAccessibilityAction("Previous") { screen.along?.invoke(-1, 0); tick(); true })
                            add(CustomAccessibilityAction("Next") { screen.along?.invoke(1, 0); tick(); true })
                        }
                        sectors.forEachIndexed { i, sec ->
                            if (sec.items.isNotEmpty()) {
                                val title = if (sec.count > 0) "Open ${sec.label} (${sec.count})" else "Open ${sec.label}"
                                add(CustomAccessibilityAction(title) { open = i; thud(); true })
                            }
                        }
                        add(CustomAccessibilityAction("Show all") { onShowAll(); true })
                        if (open >= 0 || mode == OrbMode.ARC) {
                            add(CustomAccessibilityAction("Close") { open = -1; mode = OrbMode.IDLE; tick(); true })
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // 92/3.32 while the arc or the places are open the orb is the way out
            if (mode == OrbMode.ARC || open >= 0) Text("✕", style = LivingType.title, color = if (mode == OrbMode.ARC && pull.getDistance() < px.cancel) look.go else look.text)
        }
    }
}

/** 92/3.38 A place to tap, 52 dp high; green outline on the one used last. */
@Composable
private fun PlaceButton(label: String, usual: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.height(52.dp).clip(shape).background(look.card).livingOutline(if (usual) look.go else look.line, shape).clickable(onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(label, style = LivingType.body, color = look.text, maxLines = 1) }
}

/** 92/1.2 A place on the arc: green when the thumb is on it, with an amber count when the sector has one. */
@Composable
private fun ArcChip(label: String, count: Int, on: Boolean, modifier: Modifier) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(99.dp)
    Row(
        modifier.clip(shape).background(if (on) look.go else look.card).livingOutline(if (on) look.go else look.line, shape).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, style = LivingType.body.copy(fontSize = 14.sp, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal), color = if (on) look.onGo else look.text, maxLines = 1)
        if (count > 0) Text("$count", style = LivingType.small.copy(fontWeight = FontWeight.Medium), color = if (on) look.onGo else look.amber)
    }
}
