package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.Candidate
import com.kbhatiya999.jarvis.core.memory.Climb
import com.kbhatiya999.jarvis.core.memory.Digest
import com.kbhatiya999.jarvis.core.memory.PlanReducer
import com.kbhatiya999.jarvis.core.memory.Contract
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
import com.kbhatiya999.jarvis.core.memory.LaterChoices
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.ReorgRequest
import com.kbhatiya999.jarvis.core.memory.GoalDay
import com.kbhatiya999.jarvis.core.memory.Stuck
import com.kbhatiya999.jarvis.core.memory.SkillText
import com.kbhatiya999.jarvis.core.memory.WakeReason
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.coroutines.launch

/**
 * 31/2.4 Today is the "Today" rung of the goal ladder: only what is tied to time (the brief, what needs you and what is stuck, what is due today, today's routine slots, the digest; 36/2.2 the Gemini card moved to the Gemini tab). Where things
 * live (projects, areas, the long list of deadlines, the memory health line) is the Structure tab, and every row here links to its home there ([ParaLink]).
 *
 * Today: what Jarvis has in mind, and where a person changes it (09/3.4). Its next look around and why, what is on today (appointments, routines, what is due soon), the talks it planned, what is in
 * the way, what is unsorted, and when memory was last read. A row can be ticked done, skipped, moved to later or have its reminder cancelled with one tap: no model, the same writes as a typed
 * request. The bar at the bottom changes anything in words (typed or spoken); its answer shows right above it. It shows the plan as the phone last read it.
 */
@Composable
fun TodayScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val ws = memory.workingSet.observe()?.takeIf { memory.currentWorkingSet() != null }
    val next = memory.nextWake.observe()
    val queued = memory.queue.pending.observe()
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf(false) }
    var confirmClean by remember { mutableStateOf(false) }
    val clock = vm.jarvis.agent.clock
    Page("Today", null, action = {
        AppButton("Read again", ButtonKind.Text) { note = "Reading…"; scope.launch { note = if (memory.refreshWorkingSet() != null) "Read just now." else "Could not read your memory now." } }
    }, bottom = {
        Column {
            note?.let { Hint(it) }
            MessageBar(
                vm, "Change anything: move, done, remind…",
                onSend = { text -> note = "Working on it…"; vm.sendFromToday(text) { note = it } },
            )
        }
    }) {
        Block("Next look around") {
            when {
                !settings.proactive -> Text("Jarvis waits until you ask", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                next == null -> { Text("Not armed yet", fontSize = 22.sp, fontWeight = FontWeight.Bold); Hint("It is armed after the next read of your memory.") }
                else -> {
                    Text(clock.describe(next.at), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Hint(when (next.reason) {
                        WakeReason.PLANNED -> "A talk it planned" + (ws?.intentions?.firstOrNull { it.aboutId == next.aboutId }?.let { ": ${it.action} about “${it.about}”" } ?: "")
                        WakeReason.MORNING -> "Its first look of the day"
                        WakeReason.FLOOR -> "Its regular look around"
                        WakeReason.RETRY -> "Trying again what it could not say"
                        WakeReason.FOLLOW_UP -> "Looking at what changed"
                        WakeReason.NIGHT_SORT -> "Sorting the night's pile"
                        else -> "Looking back at the day"
                    })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Look around now", ButtonKind.Secondary) { memory.lookAroundNow(); note = "It will look around in a few seconds." }
                QuietMenu(memory, clock::describe)
            }
            // 31/3.2 the weeks ahead are one tap away
            AppButton("Plan ahead", ButtonKind.Open) { vm.open("plan", vm.screen) }
        }

        // 30/4.2 Items that were raised and nobody answered, or whose step passed: at the top until answered or put off.
        val cards = memory.todayCards()
        if (cards.isNotEmpty()) {
            Group("Needs you") {
                cards.forEachIndexed { i, c ->
                    PrefRow(
                        c.title, c.line(clock::describe), last = i == cards.lastIndex,
                        leading = { TickBox(false, "Mark ${c.title} done") { scope.launch { note = memory.tick(Candidate(c.id, "deadline", c.title, c.dueMs, "normal")).text } } },
                        trailing = { Row { ParaLink(vm, c.id); AppButton("Later", ButtonKind.Text) { memory.cardLater(c.id); note = "It comes back in ${Climb.LATER_MS / 3_600_000L} hours if it still stands." } } },
                    )
                }
            }
        }
        // 31/1.2 A deadline that keeps coming back: five exits, never just "later".
        val stuck = memory.stuckCards()
        if (stuck.isNotEmpty()) {
            Block("Stuck") {
                stuck.forEachIndexed { i, c -> if (i > 0) BlockDivider(); StuckItem(vm, c) { note = it } }
            }
        }
        // 31/6.4 One review at most a day, never spoken: Start queues the pack (36/1.3: the Gemini tab hands it over), Not now hides it for today.
        var reviewTick by remember { mutableStateOf(0) }
        val review = remember(reviewTick, settings, ws) { memory.reviewCard() }
        if (review != null) {
            Block("Review", tone = CardTone.Highlight) {
                Text(review.title, fontWeight = FontWeight.Bold)
                Hint(review.why)
                memory.reviewSkipNote(review)?.let { Hint(it) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("Start", ButtonKind.Done) { memory.startReview(review) { note = it }; reviewTick++; note = "The review is queued." }
                    AppButton("Not now", ButtonKind.Text) { note = memory.reviewNotNow(review); reviewTick++ }
                }
            }
        }
        // 31/6.5 The one item of today that moves a goal, said in one line (the brief says the same, in place of its digest line).
        val focus = remember(ws, settings) { memory.goalFocus() }
        if (focus != null) {
            Group("For a goal") { PrefRow(focus.title, GoalDay.line(focus, clock::describe).replaceFirstChar { it.uppercase() }, last = true) }
        }
        // 31/3.4 suggestions by rule: at most three cards, never an interruption (the speak gate keeps them to cards and the digest)
        val suggestions = memory.suggestions()
        if (suggestions.isNotEmpty()) {
            Block("Suggestions") {
                suggestions.forEachIndexed { i, s -> if (i > 0) BlockDivider(); SuggestionItem(vm, s) { note = it } }
            }
        }
        // 30/4.3 What the gate kept aside instead of interrupting (it is also in the morning brief).
        val kept = memory.digestItems()
        if (kept.isNotEmpty()) {
            Group(Digest.title(kept.size).replaceFirstChar { it.uppercase() }) { kept.forEachIndexed { i, d -> PrefRow(d.title, listOfNotNull(d.dueMs?.let { "due ${clock.describe(it)}" }, d.reason.takeIf { it.isNotBlank() }).joinToString(" · ").ifBlank { null }, last = i == kept.lastIndex) } }
        }

        // 31/2.4 the memory health line moved to the Structure tab
        val appointments = ws?.appointments.orEmpty()
        if (appointments.isNotEmpty()) {
            Group("Appointments") { appointments.forEachIndexed { i, a -> PrefRow(a.title, a.atMs?.let { clock.describe(it) }, last = i == appointments.lastIndex) } }
        }
        // 30/2.3 the routines the graph chose for today, and those whose rrule falls on today (the graph cannot evaluate it).
        val todaySlotIds = ws?.let { w -> RoutineSchedule.slots(w, clock.localDate(clock.now()), clock.parseLocal("${clock.localDate(clock.now())}T00:00") ?: 0L, clock::localDate).map { it.routineId }.toSet() }.orEmpty()
        val routines = ws?.routines.orEmpty() + ws?.ruleRoutines.orEmpty().filter { it.id in todaySlotIds && ws?.routines.orEmpty().none { r -> r.id == it.id } }
        if (routines.isNotEmpty()) {
            Group("Routines today") {
                routines.forEachIndexed { i, r ->
                    val window = listOfNotNull(r.winStart, r.winEnd).takeIf { it.size == 2 }?.joinToString("–") { "%02d:%02d".format(it / 60, it % 60) }
                    TodayRow(
                        vm, Candidate(r.id, "routine", r.title, null, r.visibility), listOfNotNull(window, "essential".takeIf { r.essential }, vm.jarvis.memory.adherenceLine(r)).joinToString(" · ").ifBlank { null },
                        r.reported, hasStep = ws?.intentions?.any { it.aboutId == r.id } == true, last = i == routines.lastIndex,
                    ) { note = it }
                }
            }
        }
        // 31/2.4 only what is due today (or already past) stays; the rest of the list is "Coming up" on the Structure tab
        val endOfToday = clock.parseLocal("${clock.localDate(clock.now())}T23:59") ?: Long.MAX_VALUE
        val deadlines = ws?.deadlines.orEmpty().filter { (it.dueMs ?: 0L) <= endOfToday }
        if (deadlines.isNotEmpty()) {
            Group("Due today") {
                deadlines.forEachIndexed { i, d ->
                    TodayRow(
                        vm, Candidate(d.id, "deadline", d.title, d.dueMs, d.visibility), listOfNotNull(d.dueMs?.let { "due ${clock.describe(it)}" }, "hard".takeIf { d.hard }, "no step planned".takeIf { d.slipping(clock.now()) }).joinToString(" · ").ifBlank { null },
                        null, hasStep = ws?.intentions?.any { it.aboutId == d.id } == true, last = i == deadlines.lastIndex,
                    ) { note = it }
                }
            }
        }

        // 30/4.4 a step past its window lapsed on the phone's copy: shown nowhere (a hard deadline's stays: it is a card above)
        val planned = ws?.let { PlanReducer.apply(it, clock.now()).first }?.intentions.orEmpty().take(8)
        if (planned.isNotEmpty()) {
            Group("Planned talks") {
                planned.forEachIndexed { i, t ->
                    TodayRow(
                        vm, Candidate(t.aboutId, "planned", t.about, t.dueMs, t.visibility), clock.describe(t.dueMs) + " · " + t.action + if (t.reason.isNotBlank()) ": ${t.reason}" else "",
                        null, hasStep = true, last = i == planned.lastIndex,
                    ) { note = it }
                }
            }
        }
        val hurdles = ws?.hurdles.orEmpty()
        if (hurdles.isNotEmpty()) {
            Group("In the way") { hurdles.forEachIndexed { i, h -> PrefRow(h.title, "Blocks “${h.want}”" + (h.dueMs?.let { ", due ${clock.describe(it)}" } ?: ""), last = i == hurdles.lastIndex) } }
        }
        if (ws != null && ws.unsortedRaw + ws.unsortedInbox > 0) {
            Group("Unsorted") {
                PrefRow("${ws.unsortedRaw} raw, ${ws.unsortedInbox} in the inbox", ws.oldestUnsortedMs?.let { "Oldest from ${clock.describe(it)}" } ?: "Already usable; sorting files them for the long run", last = true) {
                }
            }
        }
        if (ws != null && (ws.unsortedJournal > 0 || ws.lastJournalMs != null)) {
            Group("Journal") {
                PrefRow(
                    if (ws.unsortedJournal > 0) "${ws.unsortedJournal} unsorted" else "All sorted",
                    ws.lastJournalMs?.let { "Last entry ${clock.describe(it)}" } ?: "No entries yet", onClick = { vm.go("journal") }, last = true,
                ) {
                }
            }
        }
        // 36/2.2 the skill's version and what keeps the loop from closing are said on the Gemini tab (30/7.1, 33/6.1), not here.

        // 21/7.1 What this phone changed on its own copy and Gemini has not applied: waiting, sent, needs you, conflicts, orphans.
        val log = memory.changes.entries.observe()
        val report = memory.copyReport.observe()
        val open = log.filter { it.transport != Transport.LOCAL && !it.settled && it.kind != ChangeKind.WITHDRAW && !it.bookkeeping }.sortedByDescending { it.at }
        val settledCount = log.count { it.settled }
        if (open.isNotEmpty() || settledCount > 0) {
            Group("Changes on this phone") {
                open.take(12).forEachIndexed { i, c ->
                    val state = when {
                        c.id in report.orphans -> "not applied: the item is not in your memory any more"
                        c.id in report.conflicts -> "your memory changed this item since: it will be checked"
                        c.status == ChangeStatus.NEEDS_ASKING -> "waits for your answer" + (c.note?.let { ": $it" } ?: "")
                        c.stale(clock.now()) -> "not applied for ${(clock.now() - c.at) / 86_400_000L} days: withdraw it, or it goes out with the next hand-off" // 33/4.2
                        c.status == ChangeStatus.SENT -> "sent, not applied yet"
                        c.transport == Transport.CAPTURE -> "in your inbox, not applied yet"
                        c.queued -> "waiting for a connection to be sent"
                        else -> "waiting to be sent"
                    }
                    PrefRow(PhoneChangeText.describe(c, clock::describe).replaceFirstChar { it.uppercase() }, state, last = i == open.take(12).lastIndex) {
                        if (c.status == ChangeStatus.UNSENT && c.transport == Transport.PHONE_CHANGE && !c.queued) AppButton("Undo", ButtonKind.Text) { memory.undoChange(c.id) }
                        else if (c.transport == Transport.PHONE_CHANGE && (c.id in report.orphans || c.id in report.conflicts || c.status == ChangeStatus.SENT)) AppButton("Withdraw", ButtonKind.Text) { scope.launch { memory.withdrawChange(c.id) } }
                    }
                }
                if (settledCount > 0) GroupNote("$settledCount earlier change${if (settledCount == 1) " was" else "s were"} applied: my copy follows your memory.")
                if (confirmClean) {
                    GroupNote("This drops what the phone changed that was not seen, withdraws what was not applied, cancels the phone's reminders for those and reads your memory again.", Ui.Warn)
                    GroupActions {
                        AppButton("Yes, clean my copy", ButtonKind.Danger) { confirmClean = false; note = "Cleaning…"; scope.launch { note = memory.cleanPhoneCopy() } }
                        AppButton("Keep it", ButtonKind.Text) { confirmClean = false }
                    }
                } else GroupActions { AppButton("Clean my phone copy", ButtonKind.Text) { confirmClean = true } }
            }
        }

        // 14/7.3 The briefs the phone runs itself: each kind has its own cooldown; "Run now" ignores it.
        Group("Briefs") {
            com.kbhatiya999.jarvis.core.memory.Briefs.Kind.entries.forEachIndexed { i, kind ->
                val lastRun = settings.briefLast(kind)
                PrefRow(
                    kind.title.replaceFirstChar { it.uppercase() },
                    (lastRun?.let { "Last run ${clock.describe(it.at)}" } ?: "Not run yet") + " · at most every ${com.kbhatiya999.jarvis.core.memory.Briefs.age(settings.briefCooldownMinutes(kind) * 60_000L)}",
                    last = false,
                ) {
                    AppButton("Run now", ButtonKind.Secondary) { note = "Running the ${kind.title}…"; vm.runBrief(kind) { note = it } }
                }
            }
            settings.briefRuns().firstOrNull()?.let { GroupNote("Last brief: " + it.line(clock::describe)) }
            SettingRow("brief-cooldown-today", vm)
            SettingRow("brief-cooldown-checkin", vm)
            SettingRow("brief-cooldown-brief", vm, last = true)
        }

        val wakeLog = settings.wakeLog()
        Block("What it knows") {
            Hint(
                (ws?.let { "Memory read ${clock.describe(it.readAt)} · " } ?: "Nothing read yet · ") +
                    "talks today ${if (wakeLog.day == clock.localDate(System.currentTimeMillis())) wakeLog.spokenToday else 0}" + (if (settings.dailyCap > 0) " of ${settings.dailyCap}" else "") +
                    (if (wakeLog.ignoredInARow >= 2) " · waits longer after talks that get no answer" else "") +
                    (if (queued > 0) " · $queued write(s) waiting to be sent" else ""),
            )
            if (ws != null) {
                AppButton(if (details) "Hide what it knows" else "Everything it knows", ButtonKind.Text) { details = !details }
                if (details) Text(WorkingSetReader.render(ws, clock::describe, privateAllowed = true), fontSize = 13.sp, modifier = Modifier.well().padding(10.dp))
            }
        }
    }
}

/**
 * One row you can act on: a tick (done), and a menu: skipped, later (three times from the clock), and cancel the reminder when one is planned. Each makes the same write as the typed request would,
 * with no model, and says what happened through [say]; the row follows at once (the cache is patched) and the next read confirms.
 */
@Composable
private fun TodayRow(vm: JarvisViewModel, item: Candidate, subtitle: String?, reported: String?, hasStep: Boolean, last: Boolean, say: (String) -> Unit) {
    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    val over = reported == "done" || reported == "skipped"
    val changedHere = memory.workingSet.observe()?.changedOnPhone?.contains(item.id) == true
    fun run(block: suspend () -> Memory.EditNowResult) { scope.launch { say(block().text) } }
    PrefRow(
        item.title, listOfNotNull(subtitle, reported?.takeIf { it.isNotBlank() }?.let { "marked $it" }, "changed on phone".takeIf { changedHere }).joinToString(" · ").ifBlank { null }, last = last,
        leading = { TickBox(over, "Mark ${item.title} done") { run { memory.tick(item) } } },
        trailing = {
          Row {
            ParaLink(vm, item.id)
            OverflowMenu { close ->
                if (!over) MenuItem("Skipped today") { close(); run { memory.tick(item, "skipped") } }
                LaterChoices.choices(clock).forEach { c -> MenuItem("Later: ${c.label}, ${clock.describe(c.atMs)}") { close(); run { memory.later(item, c.atMs) } } }
                if (hasStep) MenuItem("Cancel reminder") { close(); run { memory.cancelReminder(item) } }
            }
          }
        },
    )
}

/** 31/2.4 The name of the project or area an item lives in, as a small button: it opens the Structure tab scrolled to that item. Nothing when the copy does not know the item. */
@Composable
internal fun ParaLink(vm: JarvisViewModel, id: String) {
    vm.jarvis.memory.catalogue.observe()
    val path = vm.jarvis.memory.paraPath(id) ?: return
    val label = path.steps.dropLast(1).lastOrNull()?.title ?: path.steps.lastOrNull()?.title ?: return
    AppButton(label.take(18), ButtonKind.Text) { vm.openPara(path.anchor) }
}

/** 31/1.2 One stuck deadline with its five exits. Done and Keep act at once; Only a reminder and Drop ask Gemini in exact words (the item leaves Today now); Move asks for a date first. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun StuckItem(vm: JarvisViewModel, c: Stuck.Card, say: (String) -> Unit) {
    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    var choosing by remember(c.id) { mutableStateOf(false) }
    fun exit(e: Stuck.Exit, at: Long? = null) { choosing = false; scope.launch { say(memory.stuckExit(c, e, at)) } }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.SpaceBetween) { Text(c.title, fontWeight = FontWeight.Bold); ParaLink(vm, c.id) }
        Hint(c.line(clock::describe))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("Done", ButtonKind.Done) { exit(Stuck.Exit.DONE) }
            AppButton("Move to a date", ButtonKind.Secondary) { choosing = !choosing }
            AppButton("Only a reminder", ButtonKind.Secondary) { exit(Stuck.Exit.ONLY_REMINDER) }
            AppButton("Drop", ButtonKind.Danger) { exit(Stuck.Exit.DROP) }
            AppButton("Keep", ButtonKind.Text) { exit(Stuck.Exit.KEEP) }
        }
        if (choosing) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReorgRequest.dateChoices(clock, ReorgRequest.STUCK_DAYS).forEach { d -> ChoiceChip(d.label) { exit(Stuck.Exit.MOVE, d.atMs) } }
        }
        Hint("Done is a change that is applied later; Only a reminder, Drop and Move are asked in exact words; this phone shows the result now. Keep hides this card for ${Stuck.KEEP_MS / 86_400_000L} days.")
    }
}
