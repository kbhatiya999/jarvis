package com.kbhatiya999.jarvis.living

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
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
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.QuietMode
import com.kbhatiya999.jarvis.core.ListenMode
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.rememberActiveSwitch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

private val MODE_ORB = 60.dp

/** T76a The height, above the navigation bar, that the two circles take where they are now. */
internal fun orbRoom(context: android.content.Context): androidx.compose.ui.unit.Dp {
    OrbSpot.changes.intValue // read again when a circle is moved
    val main = ORB_LIFT + ORB - OrbSpot.read(context).y.dp
    val mode = ORB_LIFT + 5.dp + MODE_ORB - OrbSpot.readMode(context).y.dp
    return maxOf(main, mode, 0.dp) + 8.dp
}

/**
 * 92/3.34 The second orb, apart from the one you navigate with: quiet for an office or a public place, and how Jarvis listens. A tap
 * opens a small card; tapping outside it, Close, Back or the orb again leaves it as it was. Nothing is chosen by sliding, so nothing
 * is chosen by accident. Held to the second buzz ([MOVE_HOLD_MS]) it can be dragged, like the main orb.
 */
@Composable
internal fun ModeOrb(vm: JarvisViewModel, orbit: OrbitState, wide: Boolean, onPayment: () -> Unit) {
    val look = LocalLook.current
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val shell = vm.jarvis.app.shell
    val choices = vm.jarvis.app.choices
    val active = rememberActiveSwitch(vm)
    var open by remember { mutableStateOf(false) }
    var quietUntil by remember { mutableLongStateOf(choices.quietUntil) }
    LaunchedEffect(Unit) {
        while (true) {
            quietUntil = choices.quietUntil // a talk can set it too ("be quiet till three")
            delay(1_000)
        }
    }
    val quiet = quietUntil > System.currentTimeMillis()
    var spot by remember(OrbSpot.changes.intValue) { mutableStateOf(OrbSpot.readMode(context)) }
    var dragPx by remember { mutableStateOf(Offset.Zero) }
    if (orbit.arcOpen) return

    fun hush(q: Memory.QuietFor) {
        QuietMode.stopSounds(context, vm)
        quietUntil = shell.quietFor(q)
        open = false
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val baseX = maxWidth * (if (wide) 0.60f else 0.22f)
        val minDx = -(baseX - MODE_ORB / 2 - 8.dp); val maxDx = maxWidth - baseX - MODE_ORB / 2 - 8.dp
        val minDy = -(maxHeight * 0.6f); val maxDy = ORB_LIFT - 10.dp
        fun clampDp(x: androidx.compose.ui.unit.Dp, y: androidx.compose.ui.unit.Dp) = Offset(x.coerceIn(minDx, maxDx).value, y.coerceIn(minDy, maxDy).value)
        val shown = with(density) { clampDp(spot.x.dp + dragPx.x.toDp(), spot.y.dp + dragPx.y.toDp()) }
        val clampNow by rememberUpdatedState(::clampDp)

        if (open) {
            BackHandler { open = false }
            // anywhere outside the card leaves without changing anything
            Box(Modifier.fillMaxSize().background(look.sheet.copy(alpha = 0.6f)).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close without changing") { open = false })
            val card = RoundedCornerShape(20.dp)
            Column(
                Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = ORB_LIFT + 72.dp)
                    .widthIn(max = 360.dp).clip(card).background(look.sheet).livingOutline(look.line, card)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {} // taps on the card stay on it
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    if (quiet) "Quiet until ${SimpleDateFormat("EEE h:mm a", Locale.getDefault()).format(Date(quietUntil))}" else "Quiet: no sounds, nothing unasked",
                    style = LivingType.body, color = if (quiet) look.amber else look.text,
                )
                LivingButtons {
                    if (quiet) LivingButton("Sound on", primary = true) { shell.clearQuiet(); quietUntil = 0L; open = false }
                    LivingButton("1 hour") { hush(Memory.QuietFor.HOUR) }
                    LivingButton("Till 6 pm") { hush(Memory.QuietFor.EVENING) }
                    LivingButton("Till 7 am") { hush(Memory.QuietFor.TOMORROW) }
                }
                Text("Listening", style = LivingType.body, color = look.text)
                val abilities = com.kbhatiya999.jarvis.rememberPhoneAbilities(vm)
                val shownMode = if (abilities.hearName.works) active.mode else ListenMode.OFF
                LivingButtons {
                    listOf(ListenMode.OFF to "Off", ListenMode.ACTIVE to "Active", ListenMode.HYPER to "Always listening").forEach { (m, label) ->
                        LivingButton(label, primary = shownMode == m) { active.choose(m); open = false }
                    }
                }
                LivingButtons {
                    LivingButton(com.kbhatiya999.jarvis.core.PaymentMode.TITLE) { open = false; onPayment() }
                    LivingButton("✕ Close") { open = false }
                }
            }
        }

        val abilitiesNow = com.kbhatiya999.jarvis.rememberPhoneAbilities(vm)
        val tint = if (quiet) look.amber else if (!abilitiesNow.hearName.works) look.muted else look.text
        val label = if (quiet) "Quiet" else if (!abilitiesNow.hearName.works && active.mode != ListenMode.OFF) "Not\nlistening" else when (active.mode) { ListenMode.OFF -> "Off"; ListenMode.ACTIVE -> "Active"; ListenMode.HYPER -> "Always\nlistening" }
        Box(
            Modifier.align(Alignment.BottomStart).padding(start = baseX - MODE_ORB / 2).navigationBarsPadding()
                .padding(bottom = ORB_LIFT + 5.dp) // centred on the main orb's height
                .offset(shown.x.dp, shown.y.dp)
                .size(MODE_ORB)
                .onGloballyPositioned { val p = it.positionInRoot(); orbit.modeOrb = Offset(p.x + it.size.width / 2f, p.y + it.size.height / 2f) - orbit.origin }
                .pointerInput(Unit) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        val deadline = System.currentTimeMillis() + MOVE_HOLD_MS
                        var armed = false
                        var moved = false
                        var slid = false
                        while (true) {
                            val e = if (!armed && !slid) withTimeoutOrNull((deadline - System.currentTimeMillis()).coerceAtLeast(1L)) { awaitPointerEvent() } else awaitPointerEvent()
                            if (e == null) { armed = true; view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); continue }
                            val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            val delta = ch.positionChange()
                            ch.consume()
                            if ((ch.position - down.position).getDistance() > slop * 2) if (armed) moved = true else slid = true
                            if (moved) dragPx += delta
                        }
                        when {
                            moved -> {
                                val to = with(density) { clampNow(spot.x.dp + dragPx.x.toDp(), spot.y.dp + dragPx.y.toDp()) }
                                spot = to; dragPx = Offset.Zero; OrbSpot.saveMode(context, to)
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                            // a slide does nothing; only a tap (or a still hold) opens or closes the card
                            !slid -> open = !open
                        }
                    }
                }
                .clip(CircleShape)
                .background(look.card)
                .livingOutline(tint, CircleShape)
                .semantics {
                    contentDescription = "Quiet and listening: $label"
                    onClick(label = if (open) "Close quiet and listening" else "Open quiet and listening") { open = !open; true }
                    customActions = buildList {
                        if (quiet) add(CustomAccessibilityAction("Sound on") { shell.clearQuiet(); quietUntil = 0L; open = false; true })
                        add(CustomAccessibilityAction("Quiet 1 hour") { hush(Memory.QuietFor.HOUR); true })
                        add(CustomAccessibilityAction("Quiet till 6 pm") { hush(Memory.QuietFor.EVENING); true })
                        add(CustomAccessibilityAction("Quiet till 7 am") { hush(Memory.QuietFor.TOMORROW); true })
                        listOf(ListenMode.OFF to "Off", ListenMode.ACTIVE to "Active", ListenMode.HYPER to "Always listening").forEach { (m, l) ->
                            add(CustomAccessibilityAction("Listening $l") { active.choose(m); open = false; true })
                        }
                        add(CustomAccessibilityAction(com.kbhatiya999.jarvis.core.PaymentMode.TITLE) { open = false; onPayment(); true })
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // 145/25.1 font scaling is capped here so the words stay inside the circle; "Always listening" takes two lines
            val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            Text(label, style = LivingType.small.copy(fontSize = (13f * minOf(scale, 1f) / scale).sp, lineHeight = (15f / scale).sp, fontWeight = FontWeight.Medium), color = tint, maxLines = 2,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}
