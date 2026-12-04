package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.Lookahead
import com.kbhatiya999.jarvis.core.memory.Reviews
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.Suggest
import kotlinx.coroutines.launch

/**
 * 31/3.2 Plan ahead: the coming days and weeks from the phone's own copies ([Lookahead], pure; no model, no read of its own beyond the horizon read behind "Read again"). A scale of three stops (3 days, 2 weeks, 2
 * months), a row per day (or per week at the long scale) with a load bar in points and the flags (overloaded, overlap, squeeze, idle), tap a day to open what is in it, the suggestions by rule (31/3.4), the routines
 * to try a new rhythm on, and the what-if (31/3.3): a draft of changes shown as a diff of load, flags and deadlines, sent to Gemini only on "Send to Gemini". Kit pieces only. Reached from Structure and from Today.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    memory.horizon.observe()
    memory.catalogue.observe()
    memory.workingSet.observe()
    memory.changes.entries.observe()
    val settings = memory.settings.live()
    var scale by remember { mutableStateOf(Scale.TWO_WEEKS) }
    var draft by remember { mutableStateOf(listOf<Lookahead.Change>()) }
    var openDay by remember { mutableStateOf<Day?>(null) }
    var editing by remember { mutableStateOf<String?>(null) }
    var editDays by remember { mutableStateOf(setOf<Int>()) }
    var note by remember { mutableStateOf<String?>(null) }

    val whatIf = memory.whatIf(scale.days, draft)
    val plan = whatIf?.after ?: memory.lookaheadPlan(scale.days)
    val input = memory.lookaheadInput()
    fun time(ms: Long) = clock.describe(ms).substringAfter(", ")

    Page("Plan ahead", onBack = { vm.closeScreen() }, action = {
        AppButton("Read again", ButtonKind.Text) { note = "Reading…"; scope.launchPlan { memory.refreshCatalogueIfStale(force = true); memory.refreshHorizonIfStale(force = true); memory.refreshWorkingSet(); note = "Read just now." } }
    }) {
        if (note != null || plan == null || input == null) Block("Plan") {
            note?.let { Hint(it) }
            if (plan == null || input == null) Hint("Nothing read yet: the plan is built from your routines, steps and deadlines. Tap Read again.")
        }
        if (plan == null || input == null) return@Page

        Block("Look ahead") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Scale.entries.forEach { s -> ChoiceChip(s.label, scale == s) { scale = s; openDay = null } } }
            Hint("Load is in points: a routine 1, a step 1, an appointment 2, a hard deadline 3 on its day and 1 on each lead day. The cap is ${settings.loadCapWeekday} on weekdays and ${settings.loadCapWeekend} at weekends.")
        }

        // 31/3.3 the draft: what changes if, before anything is sent
        if (draft.isNotEmpty() && whatIf != null) {
            Block("A draft of ${draft.size} change${if (draft.size == 1) "" else "s"}", tone = CardTone.Highlight) {
                whatIf.diff.lines(memory::dayName).forEach { Hint("• $it", Ui.Text) }
                Hint("Nothing is queued until you tap Queue.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("Queue", ButtonKind.Done) { note = memory.sendWhatIf(draft); draft = emptyList() }
                    AppButton("Clear", ButtonKind.Text) { draft = emptyList() }
                }
            }
        }

        val cards = memory.suggestionsAll()
        if (cards.isNotEmpty()) {
            Block("Suggestions (${cards.size})") {
                cards.take(Suggest.MAX_CARDS).forEachIndexed { i, c -> if (i > 0) BlockDivider(); SuggestionItem(vm, c) { m -> note = m } }
                if (cards.size > Suggest.MAX_CARDS) Hint("${cards.size - Suggest.MAX_CARDS} more wait in the digest.")
            }
        }

        if (scale == Scale.TWO_MONTHS) {
            val weeks = Lookahead.weeks(plan)
            Group("Weeks") {
                weeks.forEachIndexed { i, w ->
                    PrefRow(
                        "Week of ${memory.dayName(w.first)}", listOfNotNull(bar(w.load, w.cap), "load ${w.load} of ${w.cap}", "${w.deadlines} deadline${if (w.deadlines == 1) "" else "s"}".takeIf { w.deadlines > 0 }, "${w.overloaded} overloaded".takeIf { w.overloaded > 0 }).joinToString(" · "),
                        onClick = { scale = Scale.TWO_WEEKS; openDay = w.first }, last = i == weeks.lastIndex,
                    )
                }
                GroupNote("Steps and appointments are read for ${com.kbhatiya999.jarvis.core.memory.local.Horizon.STEP_DAYS} days; deadlines for ${com.kbhatiya999.jarvis.core.memory.local.Horizon.DEADLINE_DAYS}. Tap a week to see its days.")
            }
        } else {
            Group(if (draft.isEmpty()) "Days" else "Days with the draft") {
                plan.days.forEachIndexed { i, d ->
                    PrefRow(
                        memory.dayName(d.day) + if (i == 0) " (today)" else "",
                        listOfNotNull(bar(d.load, d.cap) + "  ${d.load} of ${d.cap}", summary(d), d.flags.joinToString("; ") { it.kind.label + ": " + it.text }.ifBlank { null }).joinToString(" · "),
                        onClick = { openDay = if (openDay == d.day) null else d.day }, last = i == plan.days.lastIndex,
                    )
                    if (openDay == d.day) DayCard(d, input, draft, ::time, { draft = draft + it })
                }
            }
        }

        Group("Routines") {
            input.routines.forEachIndexed { i, h ->
                val r = h.routine
                PrefRow(r.title, listOfNotNull(daysText(r.days), r.rrule?.let { "a rule" }, r.nextDueMs?.let { "on ${time(it)}" }.takeIf { r.days.isEmpty() }, "essential".takeIf { r.essential }, "${h.done60} done in 60 days").joinToString(" · "), onClick = {
                    editing = if (editing == r.id) null else r.id; editDays = r.days
                }, last = i == input.routines.lastIndex)
                if (editing == r.id) GroupDetail {
                    Hint("Try a different rhythm for “${r.title}”:")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        (1..7).forEach { dow -> ChoiceChip(DAYS[dow - 1], dow in editDays) { editDays = if (dow in editDays) editDays - dow else editDays + dow } }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton("Try it", ButtonKind.Done, enabled = editDays.isNotEmpty() && editDays != r.days) { draft = draft.filterNot { it is Lookahead.Change.Rhythm && it.routineId == r.id } + Lookahead.Change.Rhythm(r.id, editDays); editing = null }
                        AppButton("Try without it", ButtonKind.Secondary) { draft = draft + Lookahead.Change.RoutineOff(r.id); editing = null }
                        AppButton("Close", ButtonKind.Text) { editing = null }
                    }
                }
            }
        }

        Group("Planning") {
            ChoiceRow("Daily load cap, weekdays", "More than this many points in a day is flagged as overloaded.", (4..12 step 2).map { it to "$it" }.let { o -> if (o.any { it.first == settings.loadCapWeekday }) o else (o + (settings.loadCapWeekday to "${settings.loadCapWeekday}")).sortedBy { it.first } }, settings.loadCapWeekday) { settings.loadCapWeekday = it }
            ChoiceRow("Daily load cap, weekends", null, (2..10 step 2).map { it to "$it" }.let { o -> if (o.any { it.first == settings.loadCapWeekend }) o else (o + (settings.loadCapWeekend to "${settings.loadCapWeekend}")).sortedBy { it.first } }, settings.loadCapWeekend) { settings.loadCapWeekend = it }
            val off = settings.suggestOff()
            Suggest.Rule.entries.forEachIndexed { i, rule ->
                PrefSwitch("Suggest: ${rule.label.lowercase()}", if (rule.key in off) "off" else "on", rule.key !in off) { settings.setSuggestOff(rule.key, !it) }
            }
            // 31/6.4 the review rituals: a card on Today and a line in the evening wrap, never a voice
            val reviewsOff = settings.reviewsOff()
            Reviews.Kind.entries.forEachIndexed { i, k ->
                PrefSwitch("Review: ${k.title.lowercase()}", if (k.wire in reviewsOff) "off" else "on", k.wire !in reviewsOff, last = i == Reviews.Kind.entries.lastIndex) { settings.setReviewOff(k.wire, !it) }
            }
            GroupNote("Reviews are a card on Today and a line in the evening wrap, never a voice: the weekly one on Sunday evening, the monthly one from the first Sunday, the yearly one in the last week of December, a Season goal's at its midpoint and its end. Suggestions are cards and digest lines, never interruptions. An item you answer Not now twice is muted for ${Suggest.MUTE_DAYS} days.")
        }
    }
}

/** The three stops of the scale: hours (3 days), days (2 weeks) and weeks (2 months). */
internal enum class Scale(val label: String, val days: Int) { THREE_DAYS("3 days", 3), TWO_WEEKS("2 weeks", 14), TWO_MONTHS("2 months", 60) }

private val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

private fun daysText(days: Set<Int>): String? = when {
    days.isEmpty() -> null
    days.size == 7 -> "every day"
    else -> days.sorted().joinToString(" ") { DAYS[it - 1] }
}

/** A bar of ten cells in text: filled in proportion to the load against the cap (a full bar is the cap, an overloaded day is longer). */
internal fun bar(load: Int, cap: Int): String {
    val cells = if (cap <= 0) 0 else (load * 10 / cap).coerceIn(0, 14)
    return "■".repeat(minOf(cells, 10)) + "□".repeat((10 - cells).coerceAtLeast(0)) + "▲".repeat((cells - 10).coerceAtLeast(0))
}

private fun summary(d: Lookahead.DayPlan): String? = listOfNotNull(
    "${d.count(Lookahead.ItemKind.SLOT)} routines".takeIf { d.count(Lookahead.ItemKind.SLOT) > 0 },
    "${d.count(Lookahead.ItemKind.STEP)} steps".takeIf { d.count(Lookahead.ItemKind.STEP) > 0 },
    "${d.count(Lookahead.ItemKind.REMINDER)} reminders".takeIf { d.count(Lookahead.ItemKind.REMINDER) > 0 },
    "${d.count(Lookahead.ItemKind.DEADLINE) + d.count(Lookahead.ItemKind.OVERDUE)} deadlines".takeIf { d.count(Lookahead.ItemKind.DEADLINE) + d.count(Lookahead.ItemKind.OVERDUE) > 0 },
    "${d.count(Lookahead.ItemKind.LEAD)} lead".takeIf { d.count(Lookahead.ItemKind.LEAD) > 0 },
    "${d.count(Lookahead.ItemKind.APPOINTMENT)} appointments".takeIf { d.count(Lookahead.ItemKind.APPOINTMENT) > 0 },
).joinToString(", ").ifBlank { null }

/** What is in one day, each deadline and step with the moves a draft can try ("+1 day", "+3 days", "+7 days"; "Pause" for a project). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayCard(d: Lookahead.DayPlan, input: Lookahead.Input, draft: List<Lookahead.Change>, time: (Long) -> String, add: (Lookahead.Change) -> Unit) {
    val day = 86_400_000L
    GroupDetail {
        d.items.forEach { it0 ->
            Text("${it0.kind.label}: ${it0.title}" + (it0.startMs?.let { ms -> " · ${time(ms)}" } ?: "") + " · ${it0.points} pt", fontSize = 14.sp)
            when (it0.kind) {
                Lookahead.ItemKind.DEADLINE, Lookahead.ItemKind.OVERDUE -> input.dues.firstOrNull { x -> x.id == it0.id }?.let { due ->
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1, 3, 7).forEach { n -> ChoiceChip("Try +$n day${if (n == 1) "" else "s"}") { add(Lookahead.Change.MoveDeadline(due.id, maxOf(due.dueMs, input.nowMs) + n * day)) } }
                        if (due.kind == "Project") ChoiceChip("Try pausing a month") { add(Lookahead.Change.PauseProject(due.id, input.nowMs + 30 * day)) }
                    }
                }
                Lookahead.ItemKind.STEP -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 3, 7).forEach { n -> ChoiceChip("Try +$n day${if (n == 1) "" else "s"}") { add(Lookahead.Change.MoveStep(it0.id, (it0.startMs ?: d.dayStartMs) + n * day)) } }
                }
                else -> {}
            }
        }
        if (d.items.isEmpty()) Hint("Nothing planned.")
        d.flags.forEach { Hint("${it.kind.label}: ${it.text}", Ui.Text) }
    }
}


private fun kotlinx.coroutines.CoroutineScope.launchPlan(block: suspend () -> Unit) {
    launch { try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* the screen shows what it has */ } }
}
