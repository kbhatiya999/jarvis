package com.kbhatiya999.jarvis.living

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.memory.CalendarSchedule
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
import java.util.Calendar

private const val STRIP_DEFAULT_DAYS = 180L

private val WEEKDAY_SHORT = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val MONTH_SHORT = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val MONTH_FULL = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)

private val REPEAT_OPTIONS: List<Pair<String?, String>> = listOf(
    null to "Once",
    "daily" to "Daily",
    "weekdays" to "Weekdays",
    "weekly" to "Weekly",
    "monthly" to "Monthly",
    "yearly" to "Yearly",
    "every" to "Every N…",
)

private val EVERY_UNIT_OPTIONS: List<Pair<String, String>> = listOf(
    "days" to "Days",
    "weeks" to "Weeks",
    "months" to "Months",
)

private val LEAD_DAYS_PRESETS: List<Pair<Int?, String>> = listOf(
    null to "None",
    1 to "1d",
    3 to "3d",
    7 to "7d",
)

private val DURATION_PRESETS = listOf(30, 45, 60, 90, 120)
private val PREP_PRESETS: List<Pair<Int?, String>> = listOf(
    null to "None",
    15 to "15m",
    30 to "30m",
    45 to "45m",
)

private enum class EndMode { LENGTH, END_TIME }

private sealed interface TimelineBlock {
    val startMin: Int

    data class Appt(val row: CalendarAppointmentRow) : TimelineBlock {
        override val startMin: Int get() = row.startMin
    }

    data class Gap(val row: CalendarGapRow) : TimelineBlock {
        override val startMin: Int get() = row.startMin
    }
}

private data class ApptFormState(
    val editingId: String? = null,
    val title: String = "",
    val dateIso: String,
    val startHm: String = "10:00",
    val endMode: EndMode = EndMode.LENGTH,
    val lengthMinText: String = "60",
    val endHm: String = "11:00",
    val repeat: String? = null,
    val prepLeadMinText: String = "",
    val leadDaysText: String = "",
    val countFromDone: Boolean = false,
    val wasRepeating: Boolean = false,
    val isBill: Boolean = false,
    val amountText: String = "",
    val amountOverrides: String? = null,
) {
    companion object {
        fun newForDay(day: RoutineSchedule.Day) = ApptFormState(
            dateIso = day.toString(),
        )

        fun fromExisting(row: CalendarAppointmentRow): ApptFormState {
            val cal = Calendar.getInstance().apply { timeInMillis = row.seriesStartsMs }
            val day = RoutineSchedule.Day(
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH),
            )
            val durMin = row.seriesEndsMs?.takeIf { it > row.seriesStartsMs }
                ?.let { ((it - row.seriesStartsMs) / 60_000L).toInt().coerceAtLeast(15) }
                ?: 60
            return ApptFormState(
                editingId = row.id,
                title = row.title,
                dateIso = day.toString(),
                startHm = CalendarSchedule.formatHm(row.startMin),
                endMode = if (row.endMin != null) EndMode.END_TIME else EndMode.LENGTH,
                lengthMinText = durMin.toString(),
                endHm = row.endMin?.let { CalendarSchedule.formatHm(it) } ?: CalendarSchedule.formatHm(row.startMin + durMin),
                repeat = row.repeat,
                prepLeadMinText = row.prepLeadMin?.toString().orEmpty(),
                leadDaysText = row.leadDays?.toString().orEmpty(),
                countFromDone = row.countFromDone,
                wasRepeating = row.repeat != null,
                isBill = row.isBill,
                amountText = row.defaultAmount?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }.orEmpty(),
                amountOverrides = row.amountOverrides,
            )
        }
    }
}

/**
 * 86/1.2 Calendar tab: date strip starting today, expandable into future weeks/months,
 * fixed appointments with repeat/prep & plain free gaps, hard deadlines, tickable due tasks,
 * today's missed hard deadlines (Do now, New date, Drop), due weekly review card, and direct
 * appointment add/move/cancel.
 */
@Composable
fun CalendarPane(host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current

    val todayDay = remember { todayLocalDay() }
    var selectedIso by rememberSaveable { mutableStateOf(todayDay.toString()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val stamp = LocalDataStamp.current

    var showMonthPicker by remember { mutableStateOf(false) }
    var allMissed by remember { mutableStateOf(false) }
    var apptForm by remember { mutableStateOf<ApptFormState?>(null) }
    var confirmCancelAppt by remember { mutableStateOf<CalendarAppointmentRow?>(null) }
    var confirmDropDeadline by remember { mutableStateOf<CalendarDeadlineRow?>(null) }
    var rescheduleDeadline by remember { mutableStateOf<CalendarDeadlineRow?>(null) }
    var billMonthEdit by remember { mutableStateOf<CalendarAppointmentRow?>(null) }
    var showBigThreshold by remember { mutableStateOf(false) }

    val selectedDay = remember(selectedIso, todayDay) {
        val parsed = RoutineSchedule.Day.parse(selectedIso)
        if (parsed != null && parsed.epochDay >= todayDay.epochDay) parsed else todayDay
    }
    val snapshot = remember(selectedDay, refreshTick, stamp) {
        host.reads.calendarDay(selectedDay.toString())
    }

    val stripDays = remember(todayDay, selectedDay) {
        val endEpoch = maxOf(todayDay.epochDay + STRIP_DEFAULT_DAYS, selectedDay.epochDay + 30L)
        (todayDay.epochDay..endEpoch).map { RoutineSchedule.Day.ofEpochDay(it) }
    }
    val stripState = rememberLazyListState()
    LaunchedEffect(selectedDay) {
        val idx = (selectedDay.epochDay - todayDay.epochDay).toInt().coerceIn(0, stripDays.lastIndex)
        stripState.animateScrollToItem(idx)
    }

    fun tickTask(row: CalendarDeadlineRow) {
        host.done(
            TaskRow(
                id = row.id,
                title = row.title,
                dueMs = row.dueMs,
                hard = row.hard,
                kind = "Task",
                projectId = row.projectId,
            ),
        )
        refreshTick++
    }

    fun openDeadlineItem(row: CalendarDeadlineRow) {
        val target = row.projectId?.let { LivingRoute.Project(it) } ?: LivingRoute.Item(row.id)
        host.open(target)
    }

    val scroll = rememberScrollState()
    val compact by remember { derivedStateOf { scroll.value > 90 } }
    // 87/5.1 what needs the owner has its own page, so the day itself stays calm
    // 90/2.1 what needs the owner is today's, whichever day is shown
    val today = remember(todayDay, refreshTick, stamp) { if (snapshot.isToday) snapshot else host.reads.calendarDay(todayDay.toString()) }
    val changed = today.status.changed
    val missed = today.missedHardDeadlines
    val reviewDue = today.reviewDue
    val needCount = missed.size + (if (reviewDue != null) 1 else 0) + (if (changed > 0) 1 else 0)
    // 90/2.1 Needs you is no longer a page: an amber count beside the title; tapped, it lights those things on the Day and dims the rest
    val names = listOf("Day", "Week", "Month")
    val pages = rememberSwipePages(names)
    val scope = rememberCoroutineScope()
    var spotlight by rememberSaveable { mutableStateOf(false) }
    val pointed = LocalPointed.current
    LaunchedEffect(pointed) {
        if (pointed == null) return@LaunchedEffect
        if (missed.any { it.id == pointed }) { selectedIso = todayDay.toString(); spotlight = true }
        pages.animateScrollToPage(0)
    }
    LaunchedEffect(needCount == 0) { if (needCount == 0) spotlight = false }
    // 90/4.1 "what needs me" and "show Thursday" by voice; Day, Week and Month themselves are found by SwipePages
    val ask = LocalPageAsk.current
    LaunchedEffect(ask?.id) {
        val a = ask ?: return@LaunchedEffect
        when {
            a.name == "Needs you" -> { selectedIso = todayDay.toString(); spotlight = needCount > 0; pages.animateScrollToPage(0); a.done() }
            a.name.startsWith("Day:") -> {
                a.name.removePrefix("Day:").toIntOrNull()?.let { dow -> selectedIso = nextDayWithDow(todayDay, dow).toString() }
                pages.animateScrollToPage(0); a.done()
            }
        }
    }
    // 91/2.2 bare: Back from Week or Month comes to the Day
    androidx.activity.compose.BackHandler(enabled = BARE && pages.currentPage != 0) { scope.launch { pages.animateScrollToPage(0) } }
    // 92/1.3 the orb's sideways moves the day (lifting the thumb: weeks, then months), never before today; its back comes to the Day, then to today
    OrbAnswers(
        along = { n, scale ->
            val from = java.time.LocalDate.ofEpochDay(selectedDay.epochDay)
            val to = when (scale) { 2 -> from.plusMonths(n.toLong()); 1 -> from.plusWeeks(n.toLong()); else -> from.plusDays(n.toLong()) }
            val day = RoutineSchedule.Day.ofEpochDay(maxOf(to.toEpochDay(), todayDay.epochDay))
            selectedIso = day.toString()
            if (pages.currentPage != 0) scope.launch { pages.scrollToPage(0) }
            if (day == todayDay) "Today" else formatHeaderDay(day, todayDay)
        },
        back = {
            when {
                pages.currentPage != 0 -> { scope.launch { pages.animateScrollToPage(0) }; true }
                selectedDay != todayDay -> { selectedIso = todayDay.toString(); true }
                else -> false
            }
        },
    )
    fun openDay(picked: RoutineSchedule.Day) { selectedIso = picked.toString(); scope.launch { pages.animateScrollToPage(0) } }
    val dim = if (spotlight) 0.3f else 1f

    SwipePages(
        names, pages, modifier, pinch = true, along = false,
        trailing = if (needCount == 0 || BARE) null else ({
            NeedsYouPill(needCount, on = spotlight) {
                spotlight = !spotlight
                if (spotlight) { selectedIso = todayDay.toString(); scope.launch { pages.animateScrollToPage(0) } }
            }
        }),
    ) { name ->
    if (name == "Week") CalendarRange(CalMode.WEEK, todayDay, host, Modifier.fillMaxSize(), ::openDay)
    else if (name == "Month") CalendarRange(CalMode.MONTH, todayDay, host, Modifier.fillMaxSize(), ::openDay)
    else Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    LayerTag(Layer.HARD_LANDSCAPE)
    // row 82: with nothing at a set time the day starts with your own things, not with "Nothing fixed"
    val somethingSet = snapshot.missedHardDeadlines.isNotEmpty() || snapshot.appointments.any { it.startMin >= java.util.Calendar.getInstance().let { c -> c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE) } }
    if (snapshot.isToday && somethingSet) Box(Modifier.alpha(dim)) { DayHero(snapshot, compact) }
    // 92/2.6 from 18:00 on Today: an offer to look at tomorrow's hard landscape (appointments and day-specific actions only, no to-do list)
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("orb", android.content.Context.MODE_PRIVATE) }
    val offerKey = "plan_tomorrow_${todayDay}"
    var offered by remember(offerKey) { mutableStateOf(!prefs.getBoolean(offerKey, false)) }
    if (snapshot.isToday && offered && java.time.LocalTime.now().hour >= 18) Row(
        Modifier.fillMaxWidth().alpha(dim), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Plan tomorrow?", style = LivingType.body, color = look.text, modifier = Modifier.weight(1f))
        LivingCompactButton("Show tomorrow", highlighted = true) { prefs.edit().putBoolean(offerKey, true).apply(); offered = false; selectedIso = RoutineSchedule.Day.ofEpochDay(todayDay.epochDay + 1).toString() }
        LivingCompactButton("Not now") { prefs.edit().putBoolean(offerKey, true).apply(); offered = false }
    }
    Column(
        Modifier.weight(1f).verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 90/2.1 the spotlight: what needs the owner, in an amber frame, above the dimmed day
        if (spotlight && needCount > 0) LivingFrame {
        // 86/2.6 back from Gemini: a silent card, nothing spoken
        if (changed > 0) LivingCard(onClick = { host.open(LivingRoute.Handover) }) {
            Text("Gemini changed $changed ${if (changed == 1) "thing" else "things"}. Show", style = LivingType.body, color = look.text)
        }
        // Missed hard deadlines: actions on one item, the rest behind "N more"
        if (missed.isNotEmpty()) {
            PathStop(PathMark.MISSED) {
                Text("Still open. Today, later, or drop?", style = LivingType.small, color = look.muted)
                Spacer(Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    (if (allMissed) missed else missed.take(1)).forEach { row ->
                        MissedRow(
                            row = row, onOpen = { openDeadlineItem(row) },
                            // 86/1.9 focus only: the deadline stays as it was, so it stays missed until done or renegotiated
                            onDoNow = { host.note(host.actions.move(row.id, "today")); refreshTick++ },
                            // 87/2.1 most "overdue" items were never real deadlines: take the date off, it goes to Engage
                            onNextAction = { host.note(LivingV2.actions.unschedule(row.id)); refreshTick++ },
                            onNewDate = { rescheduleDeadline = row },
                            onDrop = { confirmDropDeadline = row },
                        )
                    }
                }
                if (!allMissed && missed.size > 1) {
                    Spacer(Modifier.height(8.dp))
                    LivingCompactButton("Show the rest") { allMissed = true }
                }
            }
        }
        // T83 the look-back is one question; "Not now" offers it again tomorrow
        val later = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("screens", android.content.Context.MODE_PRIVATE)
        var offered by remember { androidx.compose.runtime.mutableStateOf(later.getString("later_review", null) != java.time.LocalDate.now().toString()) }
        var said by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
        if (reviewDue != null && offered) {
            LivingCard {
                Text("Want to look at your week?", style = LivingType.body, color = look.text)
                LivingButtons {
                    LivingButton("Start") { host.open(LivingRoute.Review) }
                    LivingButton("Not now") {
                        later.edit().putString("later_review", java.time.LocalDate.now().toString()).apply()
                        offered = false
                        said = "I will ask again tomorrow."
                    }
                }
            }
        }
        said?.let { Text(it, style = LivingType.small, color = look.muted) }
        }
        Column(Modifier.alpha(dim), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // 87/2.1 day-specific information and ticklers arriving: no tick, never overdue
        val info = remember(selectedDay, stamp) { LivingV2.reads.dayInfo(selectedDay.toString()) }
        val back = remember(selectedDay, stamp) { LivingV2.reads.ticklers(selectedDay.toString()) }
        if (info.isNotEmpty() || back.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            info.forEach { LivingCompactButton(it.title) {} }
            back.forEach { t -> LivingCompactButton("Back today: ${t.title}") { host.open(LivingRoute.InTray) } }
        }

        // Date header (tapping opens month/week jumper) + "+ Appointment" button
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .clickable(role = Role.Button, onClickLabel = "Jump to future date") { showMonthPicker = true }
                    .padding(vertical = 2.dp),
            ) {
                Text(
                    formatHeaderDay(selectedDay, todayDay),
                    style = LivingType.title,
                    color = look.text,
                )
                Text(
                    "${selectedDay.year} · Tap to jump weeks or months",
                    style = LivingType.small,
                    color = look.muted,
                )
            }
            if (!snapshot.isToday) {
                LivingCompactButton("Today") { selectedIso = todayDay.toString() }
            }
            LivingButton("+ Appt", tone = LivingTone.GO) {
                apptForm = ApptFormState.newForDay(selectedDay)
            }
        }

        // Scrollable date strip starting today
        LazyRow(
            state = stripState,
            contentPadding = PaddingValues(horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(stripDays, key = { it.epochDay }) { d ->
                val showMonth = d == todayDay || d.day == 1
                val hasItems = d == selectedDay &&
                    (snapshot.appointments.isNotEmpty() || snapshot.hardDeadlines.isNotEmpty() || snapshot.dueTasks.isNotEmpty())
                LivingDatePill(
                    dayNumber = d.day.toString(),
                    weekdayShort = WEEKDAY_SHORT[d.isoDow - 1],
                    monthShort = if (showMonth) MONTH_SHORT[d.month - 1] else null,
                    selected = d == selectedDay,
                    isToday = d == todayDay,
                    hasItems = hasItems,
                    onClick = { selectedIso = d.toString() },
                )
            }
        }

        // T26 One early warning per week when several big payments fall in the same week
        if (snapshot.bigWeekWarnings.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Big payments week", style = LivingType.small, color = look.warn)
                snapshot.bigWeekWarnings.forEach { bw ->
                    val detail = "${bw.weekStartIso} – ${bw.weekEndIso} · ${CalendarSchedule.formatAmount(bw.total)} (big ≥ ${CalendarSchedule.formatAmount(bw.threshold)})"
                    LivingRow(
                        title = "${bw.count} big payments this week",
                        detail = detail,
                        onClick = { showBigThreshold = true },
                    )
                }
            }
        }

        // T27 Early warnings for upcoming items within their lead_days window
        if (snapshot.warnings.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Coming up \u00b7 not on your calendar", style = LivingType.small, color = look.muted)
                snapshot.warnings.forEach { w ->
                    val whenLabel = if (w.daysUntil == 1) "Tomorrow" else "In ${w.daysUntil} days"
                    val meta = listOfNotNull(
                        whenLabel,
                        w.dueDateIso,
                        CalendarSchedule.repeatLabel(w.repeat),
                        if (w.isBill) CalendarSchedule.formatAmount(w.amount) else null,
                    ).joinToString(" · ")
                    LivingRow(title = w.title, detail = meta)
                }
            }
        }

        // Fixed appointments interleaved with plain "free until HH:MM" / "free after HH:MM" gaps
        if (snapshot.appointments.isNotEmpty()) {
            val timeline = remember(snapshot.appointments, snapshot.gaps) {
                (snapshot.appointments.map(TimelineBlock::Appt) + snapshot.gaps.map(TimelineBlock::Gap))
                    .sortedWith(compareBy<TimelineBlock> { it.startMin }.thenBy { if (it is TimelineBlock.Gap) 1 else 0 })
            }
            Column {
                timeline.forEach { block ->
                    when (block) {
                        is TimelineBlock.Gap -> PathStop(PathMark.NONE) {
                            Text(block.row.label, style = LivingType.small, color = look.muted)
                        }
                        is TimelineBlock.Appt -> {
                            val appt = block.row
                            AppointmentCard(
                                onSaid = { startsMs ->
                                    val length = appt.occurrenceEndMs?.let { it - appt.occurrenceStartMs }
                                    host.note(host.actions.moveAppointment(appt.id, startsMs, length?.let { startsMs + it }, appt.repeat, appt.prepLeadMin, appt.leadDays, appt.countFromDone, appt.isBill, appt.defaultAmount, appt.amountOverrides))
                                    refreshTick++
                                },
                                onDone = if (appt.countFromDone) {
                                    {
                                        host.note(host.actions.done(appt.id))
                                        refreshTick++
                                    }
                                } else null,
                                onEditBillAmount = if (appt.isBill) ({ billMonthEdit = appt }) else null,
                                appt = appt,
                                onMove = { apptForm = ApptFormState.fromExisting(appt) },
                                onCancel = { confirmCancelAppt = appt },
                            )
                        }
                    }
                }
            }
        }

        // Hard deadlines due on the selected day
        if (snapshot.hardDeadlines.isNotEmpty()) {
            Column {
                Text("Hard deadlines", style = LivingType.small, color = look.warn)
                Spacer(Modifier.height(6.dp))
                snapshot.hardDeadlines.forEach { row ->
                    DeadlineRowItem(
                        row = row,
                        onTick = if (row.isTask) ({ tickTask(row) }) else null,
                        onClick = { openDeadlineItem(row) },
                    )
                }
            }
        }

        // Tasks due that day (tickable)
        if (snapshot.dueTasks.isNotEmpty()) {
            Column {
                Text("Due today, any time", style = LivingType.small, color = look.muted)
                Spacer(Modifier.height(6.dp))
                snapshot.dueTasks.forEach { row ->
                    DeadlineRowItem(
                        row = row,
                        showTime = false, // 92/3.25 "Due today, any time" rows have no appointment time
                        onTick = { tickTask(row) },
                        onClick = { openDeadlineItem(row) },
                    )
                }
            }
        }

        // T80 today's undated to-dos, set apart from timed things: three is enough
        val open = if (snapshot.isToday) remember(snapshot) { LivingV2.reads.engageRows().filter { it.dueMs == null } } else emptyList()
        if (open.isNotEmpty()) Column {
            Text("On your list, no set time", style = LivingType.small, color = look.muted)
            open.take(3).forEach { r ->
                Text(
                    r.title, style = LivingType.body, color = look.text,
                    modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { host.open(LivingRoute.Item(r.id)) }.padding(vertical = 8.dp),
                )
            }
            LivingButtons { LivingButton(if (open.size > 3) "See all ${open.size}" else "See all") { host.open(LivingRoute.Engage) } }
        }

        val hasAny = open.isNotEmpty() || snapshot.appointments.isNotEmpty() ||
            snapshot.hardDeadlines.isNotEmpty() ||
            snapshot.dueTasks.isNotEmpty() ||
            snapshot.missedHardDeadlines.isNotEmpty()
        if (!hasAny) {
            LivingCard {
                Text(
                    if (snapshot.isToday) "Nothing scheduled today." else "Nothing scheduled for ${formatHeaderDay(selectedDay, todayDay)}.",
                    style = LivingType.body,
                    color = look.muted,
                )
                LivingButtons {
                    LivingButton("+ Appointment", tone = LivingTone.GO) {
                        apptForm = ApptFormState.newForDay(selectedDay)
                    }
                }
            }
        }

        Spacer(Modifier.height(PILL_ROOM))
        // 92/3.29 surface any real sync blocker (signed out, auth issue, skill mismatch, failed writes) via syncBlocked
        val blocked = remember(refreshTick, stamp, snapshot.status) { syncBlocked(host.reads, snapshot.status) }
        if (blocked != null || snapshot.status.offline) { // a queue alone is the top bar's pill
            SyncBannerCard(snapshot.status, blocked) { host.openQueue() }
        }

        }
    }
    }
    }
    }

    if (showMonthPicker) {
        JumpDateSheet(
            todayDay = todayDay,
            selectedDay = selectedDay,
            onPick = { picked ->
                selectedIso = picked.toString()
                showMonthPicker = false
            },
            onClose = { showMonthPicker = false },
        )
    }

    rescheduleDeadline?.let { row ->
        DeadlineNewDateSheet(
            row = row,
            todayDay = todayDay,
            onPick = { dayMs ->
                val outcome = host.actions.pickDate(row.id, dayMs)
                host.note(outcome)
                rescheduleDeadline = null
                refreshTick++
            },
            onClose = { rescheduleDeadline = null },
        )
    }

    confirmDropDeadline?.let { row ->
        ConfirmDropDeadlineSheet(
            row = row,
            onConfirm = {
                val outcome = host.actions.drop(row.id)
                host.note(outcome)
                confirmDropDeadline = null
                refreshTick++
            },
            onClose = { confirmDropDeadline = null },
        )
    }

    confirmCancelAppt?.let { appt ->
        ConfirmCancelAppointmentSheet(
            appt = appt,
            onConfirm = {
                val outcome = host.actions.cancelAppointment(appt.id)
                host.note(outcome)
                confirmCancelAppt = null
                refreshTick++
            },
            onClose = { confirmCancelAppt = null },
        )
    }

    billMonthEdit?.let { bill ->
        val dayIso = bill.occurrenceDay ?: selectedDay.toString()
        val initialText = bill.amount?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }.orEmpty()
        var text by remember(bill.id, dayIso) { mutableStateOf(initialText) }
        var err by remember(bill.id, dayIso) { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { billMonthEdit = null },
            title = { Text("This month's amount", style = LivingType.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${bill.title} · $dayIso (blank = unknown)", style = LivingType.small, color = LocalLook.current.muted)
                    LivingField(text, { text = it; err = null }, "Amount (₹)")
                    err?.let { Text(it, style = LivingType.small, color = LocalLook.current.warn) }
                }
            },
            confirmButton = {
                LivingButton("Save", primary = true, tone = LivingTone.GO) {
                    val parsed = if (text.isBlank()) null else text.trim().toDoubleOrNull()
                    if (text.isNotBlank() && (parsed == null || parsed < 0.0)) {
                        err = "Enter a number (or leave blank)"
                        return@LivingButton
                    }
                    host.note(host.actions.setBillAmountForDay(bill.id, dayIso, parsed))
                    billMonthEdit = null
                    refreshTick++
                }
            },
            dismissButton = { LivingButton("Cancel", onClick = { billMonthEdit = null }) },
        )
    }

    if (showBigThreshold) {
        val current = snapshot.bigBillThreshold
        var text by remember(current) { mutableStateOf(if (current % 1.0 == 0.0) current.toLong().toString() else current.toString()) }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showBigThreshold = false },
            title = { Text("What counts as big", style = LivingType.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Bills at or above this amount count toward the weekly early warning.", style = LivingType.small, color = LocalLook.current.muted)
                    LivingField(text, { text = it; err = null }, "Big bill amount (₹)")
                    err?.let { Text(it, style = LivingType.small, color = LocalLook.current.warn) }
                }
            },
            confirmButton = {
                LivingButton("Save", primary = true, tone = LivingTone.GO) {
                    val parsed = text.trim().toDoubleOrNull()
                    if (parsed == null || parsed <= 0.0) {
                        err = "Enter an amount above 0"
                        return@LivingButton
                    }
                    host.note(host.actions.setBigBillThreshold(parsed))
                    showBigThreshold = false
                    refreshTick++
                }
            },
            dismissButton = { LivingButton("Cancel", onClick = { showBigThreshold = false }) },
        )
    }

    apptForm?.let { initial ->
        AppointmentEditorSheet(
            initial = initial,
            todayDay = todayDay,
            onSave = { title, startsMs, endsMs, repeat, prepLeadMin, leadDays, countFromDone, isBill, amount ->
                val outcome = if (initial.editingId != null) {
                    host.actions.moveAppointment(initial.editingId, startsMs, endsMs, repeat, prepLeadMin, leadDays, countFromDone, isBill, amount, initial.amountOverrides.takeIf { isBill })
                } else {
                    host.actions.createAppointment(title, startsMs, endsMs, repeat, prepLeadMin, leadDays, countFromDone, isBill, amount, null)
                }
                host.note(outcome)
                apptForm = null
                refreshTick++
            },
            bigBillThreshold = snapshot.bigBillThreshold,
            onSaveBigBillThreshold = { amount ->
                host.actions.setBigBillThreshold(amount)
                refreshTick++
            },
            onClose = { apptForm = null },
        )
    }
}

/** 90/2.1 The amber count beside the title; [on] while the spotlight is lit, when it offers to show the whole day again. */
@Composable
private fun NeedsYouPill(count: Int, on: Boolean, onClick: () -> Unit) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(12.dp)
    Text(
        if (on) "Show all" else "$count need you",
        style = LivingType.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
        color = if (on) look.amber else look.onAmber,
        modifier = Modifier.clip(shape).background(if (on) Color.Transparent else look.amber).livingOutline(look.amber, shape)
            .clickable(role = Role.Button, onClickLabel = if (on) "Show the whole day" else "Show what needs you") { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/** 90/4.1 The first day from [today] on (today included) that falls on ISO weekday [dow] (1 Monday … 7 Sunday). */
internal fun nextDayWithDow(today: RoutineSchedule.Day, dow: Int): RoutineSchedule.Day =
    RoutineSchedule.Day.ofEpochDay(today.epochDay + ((dow - today.isoDow) % 7 + 7) % 7)

/** One missed deadline with its four ways out. */
@Composable
private fun MissedRow(
    row: CalendarDeadlineRow, onOpen: () -> Unit, onDoNow: () -> Unit, onNextAction: () -> Unit, onNewDate: () -> Unit, onDrop: () -> Unit,
) {
    val look = LocalLook.current
    Column(Modifier.fillMaxWidth().pointed(row.id).clickable(role = Role.Button, onClick = onOpen)) {
        Text(row.title, style = LivingType.body.copy(fontWeight = FontWeight.Medium), color = look.text)
        val meta = listOfNotNull("Due ${shortDateText(row.dueMs)}", row.homeTitle?.takeIf { it.isNotBlank() }).joinToString(" · ")
        Text(meta, style = LivingType.small, color = look.muted)
        if (row.inFocus) Text("In focus", style = LivingType.small, color = look.muted)
        LivingButtons {
            if (!row.inFocus) LivingButton("Do now", tone = LivingTone.GO, onClick = onDoNow)
            LivingButton("Next action", tone = LivingTone.MOVE, onClick = onNextAction)
            LivingButton("New date", tone = LivingTone.MOVE, onClick = onNewDate)
            LivingButton("Drop", tone = LivingTone.DESTRUCTIVE, onClick = onDrop)
        }
    }
}

@Composable
private fun SyncBannerCard(status: SyncStatus, blocked: String?, onOpenQueue: () -> Unit) {
    val look = LocalLook.current
    val msg = when {
        blocked != null -> "Some things are not saved to Gemini yet." // row 82: no version numbers here
        status.offline && status.queued > 0 -> "Offline. ${status.queued} to send later."
        status.offline -> "Offline · changes stay on this phone"
        status.queued > 0 -> "${status.queued} to send"
        else -> return
    }
    LivingCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(msg, style = LivingType.small, color = look.muted, modifier = Modifier.weight(1f))
            if (status.queued > 0 || blocked != null) {
                LivingCompactButton("See") { onOpenQueue() }
            }
        }
    }
}

@Composable
private fun AppointmentCard(
    appt: CalendarAppointmentRow,
    onMove: () -> Unit,
    onCancel: () -> Unit,
    onSaid: (Long) -> Unit,
    onDone: (() -> Unit)? = null,
    onEditBillAmount: (() -> Unit)? = null,
) {
    val look = LocalLook.current
    val timeRange = buildString {
        append(CalendarSchedule.formatHm(appt.startMin))
        appt.endMin?.let {
            append(" – ")
            append(CalendarSchedule.formatHm(it))
        }
        CalendarSchedule.repeatLabel(appt.repeat)?.let {
            append(" · ")
            append(it)
            if (appt.countFromDone) append(" (from done)")
        }
        appt.leadDays?.takeIf { it > 0 }?.let {
            append(" · warn ${it}d")
        }
    }
    val billLine = if (appt.isBill) {
        val base = "Bill · ${CalendarSchedule.formatAmount(appt.amount)}"
        if (appt.hasAmountOverride) "$base (this month)" else base
    } else null
    var open by remember(appt.id) { mutableStateOf(false) }
    PathStop(PathMark.APPOINTMENT, Modifier.pointed(appt.id).clickable(role = Role.Button, onClickLabel = "Move or cancel") { open = !open }) {
        val leave = if (appt.prepLeadMin != null && appt.leaveMin != null) " · leave at ${CalendarSchedule.formatHm(appt.leaveMin)}" else ""
        Text(timeRange + leave, style = LivingType.small, color = look.muted)
        Text(appt.title, style = LivingType.title, color = look.text)
        billLine?.let { Text(it, style = LivingType.small, color = look.muted) }
        if (open) LivingButtons {
            if (onEditBillAmount != null) LivingButton("This month's amount", tone = LivingTone.MOVE, onClick = { open = false; onEditBillAmount() })
            if (onDone != null) LivingButton("Done", tone = LivingTone.GO, onClick = { open = false; onDone() })
            LivingButton("Move", tone = LivingTone.MOVE, onClick = onMove)
            LivingButton("Cancel", tone = LivingTone.DESTRUCTIVE, onClick = onCancel)
        }
        if (open) DateWordsField(appt.occurrenceStartMs, appt.startMin) { open = false; onSaid(it) }
    }
}

@Composable
private fun DeadlineRowItem(
    row: CalendarDeadlineRow,
    onTick: (() -> Unit)?,
    showTime: Boolean = row.hard,
    onClick: () -> Unit,
) {
    val look = LocalLook.current
    val name = row.title
    PathStop(
        PathMark.ACTION,
        Modifier.pointed(row.id).clickable(role = Role.Button, onClick = onClick),
        tick = onTick?.let { tick -> { LivingTickCircle(onClickLabel = "Mark $name done", onClick = tick) } },
    ) {
        Text(name, style = LivingType.body, color = look.text)
        // 92/3.25 a time only for timed hard deadlines; "Due today, any time" and date-only items omit clock times
        val minute = localMinuteOf(row.dueMs)
        val detail = listOfNotNull(
            if (!showTime || minute == 0 || minute == 1439) null else CalendarSchedule.formatHm(minute),
            CalendarSchedule.repeatLabel(row.repeat),
            row.homeTitle?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        if (detail.isNotBlank()) Text(detail, style = LivingType.small, color = look.muted)
    }
}

/** The next fixed thing, large; one line once the path is scrolled. With nothing fixed it says how the day stands. */
@Composable
private fun DayHero(snapshot: CalendarDaySnapshot, compact: Boolean) {
    val look = LocalLook.current
    val calendar = Calendar.getInstance()
    val nowMin = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
    val next = snapshot.appointments.firstOrNull { it.startMin >= nowMin }
    val over = snapshot.missedHardDeadlines.size
    val title = when {
        next != null -> next.title
        over > 0 -> "Still open: ${snapshot.missedHardDeadlines.first().title}"
        else -> "Nothing fixed"
    }
    val above = if (next != null) "Next, ${CalendarSchedule.formatHm(next.startMin)}" else "Today"
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        if (compact) {
            Text("$above · $title", style = LivingType.body.copy(fontWeight = FontWeight.Medium), color = look.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            Text(above, style = LivingType.small, color = look.muted)
            Text(title, style = LivingType.hero, color = look.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
            next?.leaveMin?.let { Text("Leave at ${CalendarSchedule.formatHm(it)}", style = LivingType.body, color = look.muted) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JumpDateSheet(
    todayDay: RoutineSchedule.Day,
    selectedDay: RoutineSchedule.Day,
    onPick: (RoutineSchedule.Day) -> Unit,
    onClose: () -> Unit,
) {
    val look = LocalLook.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var viewYear by remember { mutableIntStateOf(selectedDay.year) }
    var viewMonth by remember { mutableIntStateOf(selectedDay.month) }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = look.sheet,
        contentColor = look.text,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Jump to date", style = LivingType.title, color = look.text)
            LivingButtons {
                LivingButton("Today") { onPick(todayDay) }
                LivingButton("+1 week") { onPick(RoutineSchedule.Day.ofEpochDay(todayDay.epochDay + 7)) }
                LivingButton("+2 weeks") { onPick(RoutineSchedule.Day.ofEpochDay(todayDay.epochDay + 14)) }
                LivingButton("+1 month") { onPick(RoutineSchedule.Day.ofEpochDay(todayDay.epochDay + 30)) }
                LivingButton("+3 months") { onPick(RoutineSchedule.Day.ofEpochDay(todayDay.epochDay + 90)) }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                LivingCompactButton("<") {
                    if (viewMonth == 1) { viewMonth = 12; viewYear-- } else viewMonth--
                }
                Text(
                    "${MONTH_FULL[viewMonth - 1]} $viewYear",
                    style = LivingType.body.copy(fontWeight = FontWeight.Medium),
                    color = look.text,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                LivingCompactButton(">") {
                    if (viewMonth == 12) { viewMonth = 1; viewYear++ } else viewMonth++
                }
            }

            Row(Modifier.fillMaxWidth()) {
                WEEKDAY_SHORT.forEach { w ->
                    Text(
                        w.take(2),
                        style = LivingType.small,
                        color = look.muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            val firstOfMonth = RoutineSchedule.Day(viewYear, viewMonth, 1)
            val leadingBlanks = firstOfMonth.isoDow - 1
            val daysCount = CalendarSchedule.daysInMonth(viewYear, viewMonth)
            val totalCells = leadingBlanks + daysCount
            val rows = (totalCells + 6) / 7

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (r in 0 until rows) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (c in 0 until 7) {
                            val cellIdx = r * 7 + c
                            val dayNum = cellIdx - leadingBlanks + 1
                            if (dayNum !in 1..daysCount) {
                                Spacer(Modifier.weight(1f).height(38.dp))
                            } else {
                                val cellDay = RoutineSchedule.Day(viewYear, viewMonth, dayNum)
                                val enabled = cellDay.epochDay >= todayDay.epochDay
                                val isSel = cellDay == selectedDay
                                val cellBg = when {
                                    isSel -> look.accent
                                    cellDay == todayDay -> look.card
                                    else -> look.sheet
                                }
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .height(38.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(cellBg)
                                        .let { m -> if (enabled) m.clickable(role = Role.Button) { onPick(cellDay) } else m },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        dayNum.toString(),
                                        style = LivingType.body,
                                        color = when {
                                            isSel -> look.onAccent
                                            enabled -> look.text
                                            else -> look.muted.copy(alpha = 0.4f)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            LivingButtons { LivingButton("Close", onClick = onClose) }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeadlineNewDateSheet(
    row: CalendarDeadlineRow,
    todayDay: RoutineSchedule.Day,
    onPick: (Long) -> Unit,
    onClose: () -> Unit,
) {
    val look = LocalLook.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = look.sheet,
        contentColor = look.text,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LayerTag(Layer.HARD_LANDSCAPE)
            Text("New date · ${row.title}", style = LivingType.title, color = look.text)
            LivingButtons {
                LivingButton("Tomorrow", tone = LivingTone.MOVE) {
                    onPick(dayTimeToEpochMs(RoutineSchedule.Day.ofEpochDay(todayDay.epochDay + 1), 18 * 60))
                }
                LivingButton("+2 days", tone = LivingTone.MOVE) {
                    onPick(dayTimeToEpochMs(RoutineSchedule.Day.ofEpochDay(todayDay.epochDay + 2), 18 * 60))
                }
                LivingButton("+1 week", tone = LivingTone.MOVE) {
                    onPick(dayTimeToEpochMs(RoutineSchedule.Day.ofEpochDay(todayDay.epochDay + 7), 18 * 60))
                }
                LivingButton("+1 month", tone = LivingTone.MOVE) {
                    onPick(dayTimeToEpochMs(RoutineSchedule.Day.ofEpochDay(todayDay.epochDay + 30), 18 * 60))
                }
            }
            DateWordsField(row.dueMs, 18 * 60, onPick)
            LivingButtons { LivingButton("Cancel", onClick = onClose) }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfirmDropDeadlineSheet(
    row: CalendarDeadlineRow,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
) {
    val look = LocalLook.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = look.sheet,
        contentColor = look.text,
        dragHandle = null,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Drop \"${row.title}\"?", style = LivingType.title, color = look.text)
            Text(
                "Removes it from your active schedule and queues the drop for Gemini.",
                style = LivingType.small,
                color = look.muted,
            )
            LivingButtons {
                LivingButton("Drop", primary = true, tone = LivingTone.DESTRUCTIVE, onClick = onConfirm)
                LivingButton("Keep", onClick = onClose)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfirmCancelAppointmentSheet(
    appt: CalendarAppointmentRow,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
) {
    val look = LocalLook.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = look.sheet,
        contentColor = look.text,
        dragHandle = null,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Cancel \"${appt.title}\"?", style = LivingType.title, color = look.text)
            val noteText = if (appt.isRepeating) {
                "This is a repeating appointment (${CalendarSchedule.repeatLabel(appt.repeat)}). Cancelling drops the whole series."
            } else {
                "Marks this appointment cancelled immediately and syncs with your memory."
            }
            Text(noteText, style = LivingType.small, color = if (appt.isRepeating) look.warn else look.muted)
            LivingButtons {
                LivingButton("Cancel appointment", primary = true, tone = LivingTone.DESTRUCTIVE, onClick = onConfirm)
                LivingButton("Keep", onClick = onClose)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppointmentEditorSheet(
    initial: ApptFormState,
    todayDay: RoutineSchedule.Day,
    onSave: (title: String, startsMs: Long, endsMs: Long?, repeat: String?, prepLeadMin: Int?, leadDays: Int?, countFromDone: Boolean, isBill: Boolean, amount: Double?) -> Unit,
    bigBillThreshold: Double = CalendarSchedule.DEFAULT_BIG_BILL_THRESHOLD,
    onSaveBigBillThreshold: (Double) -> Unit = {},
    onClose: () -> Unit,
) {
    val look = LocalLook.current
    val isEdit = initial.editingId != null
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var title by remember(initial) { mutableStateOf(initial.title) }
    var dateIso by remember(initial) { mutableStateOf(initial.dateIso) }
    var startHm by remember(initial) { mutableStateOf(initial.startHm) }
    var endMode by remember(initial) { mutableStateOf(initial.endMode) }
    var lengthMinText by remember(initial) { mutableStateOf(initial.lengthMinText) }
    var endHm by remember(initial) { mutableStateOf(initial.endHm) }
    val initialEvery = remember(initial) { CalendarSchedule.parseEveryRepeat(initial.repeat) }
    var repeatChoice by remember(initial) { mutableStateOf(if (initialEvery != null) "every" else CalendarSchedule.normalizeRepeat(initial.repeat)) }
    var everyCountText by remember(initial) { mutableStateOf(initialEvery?.first?.toString() ?: "10") }
    var everyUnit by remember(initial) { mutableStateOf(initialEvery?.second ?: "days") }
    var prepText by remember(initial) { mutableStateOf(initial.prepLeadMinText) }
    var leadDaysText by remember(initial) { mutableStateOf(initial.leadDaysText) }
    var countFromDone by remember(initial) { mutableStateOf(initial.countFromDone) }
    var isBill by remember(initial) { mutableStateOf(initial.isBill) }
    var amountText by remember(initial) { mutableStateOf(initial.amountText) }
    var bigThresholdText by remember(bigBillThreshold) {
        mutableStateOf(if (bigBillThreshold % 1.0 == 0.0) bigBillThreshold.toLong().toString() else bigBillThreshold.toString())
    }
    var error by remember(initial) { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = look.sheet,
        contentColor = look.text,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (isEdit) "Move · ${initial.title}" else "New appointment",
                style = LivingType.title,
                color = look.text,
            )
            if (isEdit && initial.wasRepeating) {
                Text(
                    "Repeating appointment — moving applies to the whole series.",
                    style = LivingType.small,
                    color = look.warn,
                )
            }

            if (!isEdit) {
                LivingField(title, { title = it; error = null }, "Title")
            }

            Text("Date (YYYY-MM-DD)", style = LivingType.small, color = look.muted)
            LivingButtons {
                LivingButton("Today") { dateIso = todayDay.toString(); error = null }
                LivingButton("Tomorrow") { dateIso = RoutineSchedule.Day.ofEpochDay(todayDay.epochDay + 1).toString(); error = null }
                LivingButton("+1 week") { dateIso = RoutineSchedule.Day.ofEpochDay(todayDay.epochDay + 7).toString(); error = null }
            }
            LivingField(dateIso, { dateIso = it; error = null }, "YYYY-MM-DD")

            Text("Start time (HH:MM)", style = LivingType.small, color = look.muted)
            LivingField(startHm, { startHm = it; error = null }, "10:00")

            Text("End or length", style = LivingType.small, color = look.muted)
            LivingChips(
                options = listOf(EndMode.LENGTH to "Length (min)", EndMode.END_TIME to "End time"),
                selected = { it == endMode },
                onPick = { endMode = it; error = null },
            )
            if (endMode == EndMode.LENGTH) {
                LivingChips(
                    options = DURATION_PRESETS.map { it to "${it}m" },
                    selected = { lengthMinText.trim().toIntOrNull() == it },
                    onPick = { lengthMinText = it.toString(); error = null },
                )
                LivingField(lengthMinText, { lengthMinText = it; error = null }, "Minutes (e.g. 60)")
            } else {
                LivingField(endHm, { endHm = it; error = null }, "11:00")
            }

            Text("Repeat", style = LivingType.small, color = look.muted)
            LivingChips(
                options = REPEAT_OPTIONS,
                selected = { it == repeatChoice },
                onPick = { repeatChoice = it; error = null },
            )
            if (repeatChoice == "every") {
                LivingField(everyCountText, { everyCountText = it; error = null }, "Every N (e.g. 10)")
                LivingChips(
                    options = EVERY_UNIT_OPTIONS,
                    selected = { it == everyUnit },
                    onPick = { everyUnit = it; error = null },
                )
            }
            if (repeatChoice != null) {
                LivingChips(
                    options = listOf(false to "Fixed date", true to "Count from when last done"),
                    selected = { it == countFromDone },
                    onPick = { countFromDone = it },
                )
            }

            Text("Warn days before (optional)", style = LivingType.small, color = look.muted)
            LivingChips(
                options = LEAD_DAYS_PRESETS,
                selected = { (leadDaysText.trim().toIntOrNull()?.takeIf { n -> n > 0 }) == it },
                onPick = { leadDaysText = it?.toString().orEmpty(); error = null },
            )
            LivingField(leadDaysText, { leadDaysText = it; error = null }, "Days before to warn (optional)")

            Text("Bill / payment (never paid automatically)", style = LivingType.small, color = look.muted)
            LivingChips(
                options = listOf(false to "Not a bill", true to "Bill"),
                selected = { it == isBill },
                onPick = { isBill = it; error = null },
            )
            if (isBill) {
                LivingField(amountText, { amountText = it; error = null }, "Amount ₹ (optional, blank = unknown)")
                LivingField(bigThresholdText, { bigThresholdText = it; error = null }, "Counts as big ≥ ₹ (default 5000)")
            }

            Text("Prep / leave time (optional)", style = LivingType.small, color = look.muted)
            LivingChips(
                options = PREP_PRESETS,
                selected = { (prepText.trim().toIntOrNull()?.takeIf { n -> n > 0 }) == it },
                onPick = { prepText = it?.toString().orEmpty() },
            )
            LivingField(prepText, { prepText = it; error = null }, "Prep minutes before start (optional)")

            error?.let { Text(it, style = LivingType.small, color = look.warn) }

            LivingButtons {
                LivingButton(
                    label = if (isEdit) "Save move" else "Add appointment",
                    primary = true,
                    tone = if (isEdit) LivingTone.MOVE else LivingTone.GO,
                ) {
                    val cleanTitle = title.trim()
                    if (!isEdit && cleanTitle.isEmpty()) {
                        error = "Enter a title"
                        return@LivingButton
                    }
                    val parsedDay = RoutineSchedule.Day.parse(dateIso.trim())
                    if (parsedDay == null) {
                        error = "Invalid date — use YYYY-MM-DD"
                        return@LivingButton
                    }
                    val startMin = parseHmMinutes(startHm)
                    if (startMin == null) {
                        error = "Invalid start time — use HH:MM (24h)"
                        return@LivingButton
                    }
                    val startsMs = dayTimeToEpochMs(parsedDay, startMin)
                    val endsMs = when (endMode) {
                        EndMode.LENGTH -> {
                            val mins = lengthMinText.trim().toIntOrNull()
                            if (mins == null || mins <= 0) {
                                error = "Enter length in minutes (e.g. 60)"
                                return@LivingButton
                            }
                            startsMs + mins * 60_000L
                        }
                        EndMode.END_TIME -> {
                            val endMin = parseHmMinutes(endHm)
                            if (endMin == null || endMin <= startMin) {
                                error = "End time must be after start time (HH:MM)"
                                return@LivingButton
                            }
                            dayTimeToEpochMs(parsedDay, endMin)
                        }
                    }
                    val prepMin = if (prepText.isBlank()) {
                        null
                    } else {
                        val p = prepText.trim().toIntOrNull()
                        if (p == null || p < 0) {
                            error = "Prep minutes must be a number"
                            return@LivingButton
                        }
                        p.takeIf { it > 0 }
                    }
                    val resolvedRepeat = if (repeatChoice == "every") {
                        val n = everyCountText.trim().toIntOrNull()
                        val fmt = if (n != null) CalendarSchedule.formatEveryRepeat(n, everyUnit) else null
                        if (fmt == null) {
                            error = "Enter a valid repeat interval (1–${CalendarSchedule.MAX_EVERY_INTERVAL})"
                            return@LivingButton
                        }
                        fmt
                    } else {
                        repeatChoice
                    }
                    val leadDays = if (leadDaysText.isBlank()) {
                        null
                    } else {
                        val d = leadDaysText.trim().toIntOrNull()
                        if (d == null || d < 0) {
                            error = "Warn days must be a number"
                            return@LivingButton
                        }
                        d.takeIf { it > 0 }
                    }
                    val billAmount = if (!isBill || amountText.isBlank()) {
                        null
                    } else {
                        val a = amountText.trim().toDoubleOrNull()
                        if (a == null || a < 0.0) {
                            error = "Amount must be a number (or leave blank)"
                            return@LivingButton
                        }
                        a
                    }
                    if (isBill && bigThresholdText.isNotBlank()) {
                        val t = bigThresholdText.trim().toDoubleOrNull()
                        if (t != null && t > 0.0 && t != bigBillThreshold) {
                            onSaveBigBillThreshold(t)
                        }
                    }
                    onSave(cleanTitle, startsMs, endsMs, resolvedRepeat, prepMin, leadDays, countFromDone && resolvedRepeat != null, isBill, billAmount)
                }
                LivingButton("Close", onClick = onClose)
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

private fun todayLocalDay(): RoutineSchedule.Day {
    val c = Calendar.getInstance()
    return RoutineSchedule.Day(
        c.get(Calendar.YEAR),
        c.get(Calendar.MONTH) + 1,
        c.get(Calendar.DAY_OF_MONTH),
    )
}

private fun dayTimeToEpochMs(day: RoutineSchedule.Day, minuteOfDay: Int): Long {
    val c = Calendar.getInstance()
    c.set(day.year, day.month - 1, day.day, minuteOfDay / 60, minuteOfDay % 60, 0)
    c.set(Calendar.MILLISECOND, 0)
    return c.timeInMillis
}

private fun localMinuteOf(ms: Long): Int {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
}

private fun shortDateText(ms: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    val month = MONTH_SHORT[c.get(Calendar.MONTH)]
    val day = c.get(Calendar.DAY_OF_MONTH)
    return "$month $day"
}

private fun formatHeaderDay(day: RoutineSchedule.Day, today: RoutineSchedule.Day): String {
    val label = "${WEEKDAY_SHORT[day.isoDow - 1]}, ${MONTH_SHORT[day.month - 1]} ${day.day}"
    return if (day == today) "Today · $label" else label
}

private fun parseHmMinutes(raw: String): Int? {
    val m = Regex("""^(\d{1,2}):(\d{2})$""").matchEntire(raw.trim()) ?: return null
    val h = m.groupValues[1].toInt()
    val mi = m.groupValues[2].toInt()
    return if (h in 0..23 && mi in 0..59) h * 60 + mi else null
}

private enum class CalMode(val label: String) { DAY("Day"), WEEK("Week"), MONTH("Month") }

/** 87/2.1 Week: seven compact rows. Month: a grid with a dot on busy days. Tapping a day opens it. Ticklers show on the day they arrive. */
@Composable
private fun CalendarRange(mode: CalMode, today: RoutineSchedule.Day, host: LivingHost, modifier: Modifier, onPick: (RoutineSchedule.Day) -> Unit) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    var start by remember { mutableStateOf(today) }
    val days = remember(mode, start) {
        if (mode == CalMode.WEEK) (0L until 7L).map { RoutineSchedule.Day.ofEpochDay(start.epochDay + it) }
        else {
            val first = RoutineSchedule.Day(start.year, start.month, 1)
            val next = if (start.month == 12) RoutineSchedule.Day(start.year + 1, 1, 1) else RoutineSchedule.Day(start.year, start.month + 1, 1)
            (first.epochDay until next.epochDay).map { RoutineSchedule.Day.ofEpochDay(it) }
        }
    }
    val lines = remember(days, stamp) {
        days.associateWith { d ->
            val snap = host.reads.calendarDay(d.toString())
            buildList {
                LivingV2.reads.dayInfo(d.toString()).forEach { add(it.title) }
                snap.appointments.forEach { add("${CalendarSchedule.formatHm(it.startMin)} ${it.title}") }
                (snap.hardDeadlines + snap.dueTasks).forEach { add(it.title) }
                LivingV2.reads.ticklers(d.toString()).forEach { add("tickler: ${it.title}") }
            }
        }
    }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val canBack = if (mode == CalMode.WEEK) start.epochDay > today.epochDay else (start.year > today.year || start.month > today.month)
            if (canBack) LivingCompactButton("‹") { start = if (mode == CalMode.WEEK) RoutineSchedule.Day.ofEpochDay(start.epochDay - 7) else RoutineSchedule.Day.ofEpochDay(RoutineSchedule.Day(start.year, start.month, 1).epochDay - 1).let { RoutineSchedule.Day(it.year, it.month, 1) } }
            Text(if (mode == CalMode.WEEK) "From ${WEEKDAY_SHORT[days.first().isoDow - 1]} ${days.first().day} ${MONTH_SHORT[days.first().month - 1]}" else "${MONTH_FULL[start.month - 1]} ${start.year}", style = LivingType.body, color = look.text, modifier = Modifier.weight(1f))
            LivingCompactButton("›") { start = if (mode == CalMode.WEEK) RoutineSchedule.Day.ofEpochDay(start.epochDay + 7) else RoutineSchedule.Day.ofEpochDay(days.last().epochDay + 1) }
        }
        if (mode == CalMode.WEEK) {
            // T128 Coming up: plain summary line + days as written lines, keeping free days quiet ("Nothing set").
            val busy = days.filter { lines[it].orEmpty().isNotEmpty() }
            val heaviest = busy.maxByOrNull { lines[it].orEmpty().size }
            val summary = when {
                busy.isEmpty() -> "A clear week."
                busy.size == 1 && heaviest != null -> "A light week, apart from ${WEEKDAY_SHORT[heaviest.isoDow - 1]}."
                heaviest != null && lines[heaviest].orEmpty().size >= 2 -> "A few things set; ${WEEKDAY_SHORT[heaviest.isoDow - 1]} is busiest."
                else -> "A light week ahead."
            }
            Text(
                summary,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                fontSize = androidx.compose.ui.unit.TextUnit(28f, androidx.compose.ui.unit.TextUnitType.Sp),
                color = look.text,
                modifier = Modifier.padding(top = 4.dp, bottom = if (busy.isNotEmpty()) 2.dp else 10.dp),
            )
            if (busy.isNotEmpty()) {
                Text("Not on your calendar.", style = LivingType.small, color = look.muted, modifier = Modifier.padding(bottom = 8.dp))
            }
            days.forEach { d ->
                val dayLines = lines[d].orEmpty()
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(d) }.hairline(look.line).padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "${WEEKDAY_SHORT[d.isoDow - 1]} ${d.day}",
                        style = LivingType.small,
                        color = if (d == today) look.accent else look.muted,
                        modifier = Modifier.width(58.dp).padding(top = 2.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (dayLines.isEmpty()) {
                            Text("Nothing set", style = LivingType.body, color = look.muted)
                        } else {
                            dayLines.forEach { line ->
                                Text(line, style = LivingType.body, color = look.text)
                            }
                        }
                    }
                }
            }
        } else {
            Row { WEEKDAY_SHORT.forEach { Text(it.take(1), style = LivingType.small, color = look.muted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)) } }
            val cells = List(days.first().isoDow - 1) { null } + days
            cells.chunked(7).forEach { week ->
                Row {
                    (week + List(7 - week.size) { null }).forEach { d ->
                        Column(
                            Modifier.weight(1f).height(44.dp).let { m -> if (d != null && d.epochDay >= today.epochDay) m.clickable(role = Role.Button) { onPick(d) } else m },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            if (d != null) {
                                Text(d.day.toString(), style = LivingType.body, color = if (d == today) look.accent else look.text)
                                if (lines[d].orEmpty().isNotEmpty()) Box(Modifier.width(5.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(look.accent))
                            }
                        }
                    }
                }
            }
        }
    }
}
