package com.kbhatiya999.jarvis.living

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.rememberWakeButton
import kotlin.math.abs

/*
 * 88/1.1 One focus (docs/ui-design/requirements.md section 2): the home is one thing and the mic. No tabs, no bar. Sideways changes the
 * place, up or down the thing, a tap shows its actions, press and hold opens the map, two fingers toggle Stealth.
 */
private enum class Place(val label: String, val layer: String) {
    CALENDAR("Calendar", "GTD · HARD LANDSCAPE"), ENGAGE("Engage", "GTD · NEXT ACTION"),
    PARA("PARA", "PARA · PROJECT"), HORIZONS("Horizons", "GTD · HORIZONS"),
}

private data class Focus(
    val title: String,
    val line: String = "",
    /** The task behind it, for Done, Start and Not this. */
    val task: ListRow? = null,
    val open: LivingRoute? = null,
    val canStart: Boolean = false,
    /** A title that names a person's thing is masked by Stealth; "Free today" is not. */
    val private: Boolean = true,
)

private fun clock(min: Int) = "%02d:%02d".format(min / 60, min % 60)

private fun focusOf(place: Place, host: LivingHost, today: String, skipped: Set<String>): List<Focus> {
    val day = host.reads.calendarDay(today)
    return when (place) {
        Place.CALENDAR -> {
            val now = java.util.Calendar.getInstance().let { it.get(java.util.Calendar.HOUR_OF_DAY) * 60 + it.get(java.util.Calendar.MINUTE) }
            val fixed = day.appointments.filter { (it.endMin ?: it.startMin) >= now }.map {
                Focus(it.title, "At " + clock(it.startMin) + (it.leaveMin?.let { m -> " · leave " + clock(m) } ?: ""), open = LivingRoute.Item(it.id))
            }
            fun dated(rows: List<CalendarDeadlineRow>, line: String) = rows.map {
                Focus(it.title, line, task = ListRow(it.id, it.title), open = LivingRoute.Item(it.id))
            }
            // the replan warning leads: today no longer fits
            val clash = com.kbhatiya999.jarvis.core.memory.DayClash.warning(
                now,
                day.appointments.map { com.kbhatiya999.jarvis.core.memory.DayClash.Fixed(it.title, it.startMin, it.endMin, it.leaveMin ?: it.startMin) },
                (day.dueTasks + day.hardDeadlines).map { d ->
                    com.kbhatiya999.jarvis.core.memory.DayClash.Due(d.title, java.util.Calendar.getInstance().apply { timeInMillis = d.dueMs }.let { it.get(java.util.Calendar.HOUR_OF_DAY) * 60 + it.get(java.util.Calendar.MINUTE) })
                }.filter { it.at in 1..1438 },
            )
            val warning = listOfNotNull(clash?.let { Focus("This no longer fits", it) })
            (warning + fixed + dated(day.missedHardDeadlines, "Overdue") + dated(day.hardDeadlines, "Hard deadline today") + dated(day.dueTasks, "Due today"))
                .ifEmpty { listOf(Focus("Free today", "Nothing fixed, nothing due", private = false)) }
        }
        Place.ENGAGE -> host.reads.list(ListKind.NEXT_ACTIONS).sections
            .flatMap { s -> s.rows.filter { it.actionable && it.id !in skipped }.map { r ->
                Focus(r.title, listOfNotNull(s.title, r.detail).joinToString(" · "), task = r, open = LivingRoute.Item(r.id), canStart = true)
            } }
            .ifEmpty { listOf(Focus("Nothing waiting", "Talk it through with the mic", private = false)) }
        Place.PARA -> LivingV2.reads.projectIndex().sortedByDescending { it.focus }
            .map { Focus(it.title, it.next?.let { n -> "Next: $n" } ?: "No next step yet", open = LivingRoute.Project(it.id)) }
            .ifEmpty { listOf(Focus("No projects", "Say one to the mic", private = false)) }
        Place.HORIZONS -> buildList {
            if (day.reviewDue != null) add(Focus("Weekly review", "Due", open = LivingRoute.Review, private = false))
            LivingV2.reads.projectIndex().filter { it.stalled }.forEach { add(Focus(it.title, "Stalled: no next step", open = LivingRoute.Project(it.id))) }
            LivingV2.reads.horizonNotes().filter { it.text.isNotBlank() }.sortedByDescending { it.level }
                .forEach { add(Focus(it.text, if (it.level >= 5) "Purpose" else if (it.level == 4) "Vision" else "Goals")) }
            if (isEmpty()) add(Focus("Nothing to review", "Why, vision and goals go here", private = false))
        }
    }
}

@Composable
fun FocusHome(vm: JarvisViewModel, host: LivingHost, stealth: Boolean, onToggleStealth: () -> Unit, today: String, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val haptic = LocalHapticFeedback.current
    val wake = rememberWakeButton(vm)
    val prefs = remember { context.getSharedPreferences("focus", android.content.Context.MODE_PRIVATE) }
    // the gestures are hidden, so the first opens say what they are
    val hint = remember { prefs.getInt("opens", 0).also { prefs.edit().putInt("opens", it + 1).apply() } < 6 }

    var placeName by rememberSaveable { mutableStateOf(Place.CALENDAR.name) }
    val place = Place.valueOf(placeName)
    var index by rememberSaveable { mutableIntStateOf(0) }
    var turned by remember { mutableStateOf(0 to 0) } // which way the last change came from, for the slide
    var actions by remember { mutableStateOf(false) }
    var map by rememberSaveable { mutableStateOf(false) }
    var skipped by rememberSaveable { mutableStateOf("") }
    var notThis by remember { mutableStateOf<ListRow?>(null) }
    var tick by remember { mutableIntStateOf(0) }

    val items = remember(place, stamp, today, skipped, tick) { focusOf(place, host, today, skipped.split('|').toSet()) }
    val at = index.mod(items.size)
    val item = items[at]
    val tray = remember(stamp, tick) { host.reads.inboxCount() }
    fun shown(f: Focus) = if (stealth && f.private) "Task" else f.title

    fun toPlace(step: Int) { turned = step to 0; placeName = Place.entries[(place.ordinal + step).mod(Place.entries.size)].name; index = 0; actions = false }
    fun toItem(step: Int) { turned = 0 to step; index = (at + step).mod(items.size); actions = false }
    fun openMap() { haptic.performHapticFeedback(HapticFeedbackType.LongPress); map = true; actions = false }

    // 86/3.3 the voice is told what is in front of them
    LaunchedEffect(place, item.title, stealth) {
        memory.screenNow = "open: ${place.label.lowercase()}" + if (stealth) "" else ". On screen: ${item.title}"
    }
    BackHandler(enabled = map || actions) { map = false; actions = false }

    val onTap by rememberUpdatedState { actions = !actions }
    val onSwipe by rememberUpdatedState { dx: Float, dy: Float ->
        if (abs(dx) > abs(dy)) toPlace(if (dx < 0) 1 else -1) else toItem(if (dy < 0) 1 else -1)
    }
    val onHold by rememberUpdatedState { openMap() }
    val onTwoFingers by rememberUpdatedState { onToggleStealth() }

    Box(
        modifier.fillMaxSize()
            .pointerInput(Unit) {
                val far = 56.dp.toPx()
                awaitEachGesture {
                    // a button takes its own touch; only the open screen is a gesture
                    val down = awaitFirstDown()
                    var last = down.position
                    var fingers = 1
                    var moved = false
                    var up = false
                    fun track(event: androidx.compose.ui.input.pointer.PointerEvent) {
                        fingers = maxOf(fingers, event.changes.count { it.pressed })
                        event.changes.firstOrNull { it.id == down.id }?.let { c ->
                            last = c.position
                            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                            if (!c.pressed) up = true
                        }
                        if (event.changes.none { it.pressed }) up = true
                    }
                    // null: still down and still after the hold time
                    val inTime = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (!up && !moved && fingers == 1) track(awaitPointerEvent())
                        true
                    }
                    if (inTime == null) onHold()
                    while (!up) track(awaitPointerEvent())
                    val d = last - down.position
                    when {
                        inTime == null -> {}
                        fingers > 1 -> onTwoFingers()
                        d.getDistance() > far -> onSwipe(d.x, d.y)
                        !moved -> onTap()
                    }
                }
            }
            .semantics {
                contentDescription = place.label + ", " + shown(item) + ", " + item.line
                customActions = listOf(
                    CustomAccessibilityAction("Next") { toItem(1); true },
                    CustomAccessibilityAction("Previous") { toItem(-1); true },
                    CustomAccessibilityAction("Next place") { toPlace(1); true },
                    CustomAccessibilityAction("Actions") { actions = true; true },
                    CustomAccessibilityAction("Map") { openMap(); true },
                )
            },
    ) {
        AnimatedContent(
            targetState = Triple(place, at, item),
            modifier = Modifier.align(Alignment.CenterStart).widthIn(max = 560.dp).fillMaxWidth().safeDrawingPadding().padding(horizontal = 30.dp),
            contentKey = { it.first to it.second },
            transitionSpec = {
                val (x, y) = turned
                (slideInHorizontally { x * it / 3 } + slideInVertically { y * it / 3 } + fadeIn()) togetherWith
                    (slideOutHorizontally { -x * it / 3 } + slideOutVertically { -y * it / 3 } + fadeOut())
            },
            label = "focus",
        ) { (p, _, f) ->
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(p.layer, style = LivingType.small, color = look.accent)
                Text(shown(f), style = LivingType.hero, color = look.text, maxLines = 6)
                if (f.line.isNotBlank() && !(stealth && f.private)) Text(f.line, style = LivingType.body, color = look.muted)
                if (actions && p == place) LivingButtons {
                    f.task?.let { t ->
                        if (f.canStart) LivingButton("Start", primary = true, tone = LivingTone.GO) { host.note(host.actions.move(t.id, "today")); actions = false; tick++ }
                        LivingButton("Done") { host.done(TaskRow(t.id, t.title)); actions = false; tick++ }
                        if (f.canStart) LivingButton("Not this") { notThis = t }
                    }
                    f.open?.let { r -> LivingButton(if (r == LivingRoute.Review) "Start review" else "Open") { host.open(r) } }
                    LivingButton("All of ${p.label}") { host.open(LivingRoute.of(Workspace.valueOf(p.name))) }
                }
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(bottom = 22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (hint) Text("Swipe to move · tap for actions · hold for the map", style = LivingType.small, color = look.muted, textAlign = TextAlign.Center)
            if (wake.awake) Text("Listening. Tap the mic to stop.", style = LivingType.small, color = look.text)
            Box(contentAlignment = Alignment.TopEnd) {
                Box(
                    Modifier.size(68.dp).clip(CircleShape).background(if (wake.awake) look.go else look.accent)
                        .clickable(role = Role.Button, onClickLabel = if (wake.awake) "Stop listening" else "Talk to Jarvis") { wake.onTap() }
                        .semantics { contentDescription = "Microphone" },
                    contentAlignment = Alignment.Center,
                ) { MicGlyph(look.onAccent) }
                // something waits in the In-Tray
                if (tray > 0) Box(Modifier.size(14.dp).clip(CircleShape).background(look.text))
            }
        }

        if (map) FocusMap(
            host = host, place = place, tray = tray, stealth = stealth, onToggleStealth = onToggleStealth,
            summary = { p -> focusOf(p, host, today, emptySet()).let { l -> if (l.first().private) "${l.size}" else l.first().title } },
            onPlace = { p -> turned = 0 to 0; placeName = p.name; index = 0; map = false },
            onClose = { map = false },
        )
    }
    notThis?.let { row ->
        // the third time, ask what is in the way instead of offering it again
        val passes = prefs.getInt("not_${row.id}", 0) + 1
        LaunchedEffect(row.id) { if (passes >= 3) host.beat("No shame. Shrink it, move it, or say what is in the way.") }
        NotThisSheet(row, host, onUpdated = { tick++ }, onClose = { prefs.edit().putInt("not_${row.id}", passes).apply(); skipped = "$skipped|${row.id}"; notThis = null; index = 0; actions = false }, stuck = passes >= 3)
    }
}

/** Everything at once, only while asked for. */
@Composable
private fun FocusMap(
    host: LivingHost, place: Place, tray: Int, stealth: Boolean, onToggleStealth: () -> Unit,
    summary: (Place) -> String, onPlace: (Place) -> Unit, onClose: () -> Unit,
) {
    val look = LocalLook.current
    // 88/2.2 words floating on the dark, no tiles; the place you are in is gold
    @Composable fun tile(title: String, under: String?, modifier: Modifier, strong: Boolean = false, onClick: () -> Unit) = Column(
        modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 16.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = LivingType.title.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Light), color = if (strong) look.accent else look.text, maxLines = 1)
        under?.let { Text(it, style = LivingType.small, color = look.muted, maxLines = 1) }
    }
    Box(Modifier.fillMaxSize().background(look.sky.copy(alpha = 1f)).clickable(onClickLabel = "Close the map", onClick = onClose), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 420.dp).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tile(if (tray > 0) "In-Tray · $tray" else "In-Tray", if (tray > 0) null else "Empty", Modifier.fillMaxWidth(), strong = tray > 0) { onClose(); host.open(LivingRoute.InTray) }
            Place.entries.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { p -> tile(p.label, summary(p), Modifier.weight(1f), strong = p == place) { onPlace(p) } }
                }
            }
            LivingButtons {
                LivingButton("Chat") { onClose(); host.open(LivingRoute.Coach) }
                LivingButton("Add") { onClose(); host.capture() }
                LivingButton("Search") { onClose(); host.open(LivingRoute.Search) }
                LivingButton(if (stealth) "Show titles" else "Stealth") { onToggleStealth() }
                LivingButton("Settings") { onClose(); host.openSettings() }
                if (look.stage && !stealth) LivingButton("Peek") { onClose(); host.peek() }
            }
        }
    }
}
