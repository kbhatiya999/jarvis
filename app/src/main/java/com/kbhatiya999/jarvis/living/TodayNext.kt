package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate
import com.kbhatiya999.jarvis.domain.ItemMoment
import com.kbhatiya999.jarvis.domain.KeptWords
import com.kbhatiya999.jarvis.domain.NextStep
import java.util.Calendar

private fun todayIso(): String = Calendar.getInstance().let { "%04d-%02d-%02d".format(it.get(Calendar.YEAR), it.get(Calendar.MONTH) + 1, it.get(Calendar.DAY_OF_MONTH)) }

internal fun nowMinute(): Int = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }

internal fun hhmm(min: Int) = "%02d:%02d".format(min / 60, min % 60)

/** T78b Today in a few lines, what matters first; each line opens its list. */
@Composable
internal fun TodayLines(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val clock = vm.jarvis.agent.clock
    val nowMs = System.currentTimeMillis()
    val context = androidx.compose.ui.platform.LocalContext.current
    val holds = com.kbhatiya999.jarvis.TurnBookBox.holds(context)
    val day = remember(stamp) { host.reads.calendarDay(todayIso()) }
    val catById = remember(stamp) { vm.jarvis.memory.livingCatalogue().associateBy { it.id } }
    val waiting = remember(stamp) { LivingV2.reads.waitingItems() }
    val notes = remember(stamp) { host.reads.inboxCount() }
    val now = nowMinute()
    val next = day.appointments.filter { it.startMin >= now }.minByOrNull { it.startMin }

    @Composable
    fun line(text: String, to: LivingRoute, strong: Boolean = false, small: Boolean = false) = Text(
        text,
        style = if (small) LivingType.small else if (strong) LivingType.body.copy(fontWeight = FontWeight.SemiBold) else LivingType.body,
        color = if (strong) look.amber else if (small) look.muted else look.text,
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { host.open(to) }.padding(vertical = 4.dp),
    )

    Column(modifier.widthIn(max = 520.dp).fillMaxWidth()) {
        // a bill or a dated thing due today (or missed) stands out, above everything else
        (day.missedHardDeadlines + day.hardDeadlines)
            .mapNotNull { d ->
                val dec = ItemMomentGate.check(
                    title = d.title,
                    dueMs = d.dueMs,
                    clock = clock,
                    nowMs = nowMs,
                    isFirm = d.hard,
                    isBill = catById[d.id]?.isBill == true,
                    isAppointment = catById[d.id]?.let { "Appointment" in it.kinds } == true,
                    hold = holds[d.id],
                )
                if (dec.showOnCard) d to dec else null
            }
            .take(2)
            .forEach { (d, dec) ->
                line("${d.title} · ${if (dec.allowOverdueLabel) "overdue" else "today"}", LivingRoute.Calendar, strong = true)
            }
        if (next != null) line("${hhmm(next.startMin)}  ${next.title}", LivingRoute.Calendar, strong = next.isBill)
        else line("Nothing at a set time", LivingRoute.Calendar)
        if (waiting.isNotEmpty()) {
            val who = waiting.firstNotNullOfOrNull { it.who?.takeIf(String::isNotBlank) }
            line(
                if (who == null) "Waiting on ${waiting.size} thing${if (waiting.size == 1) "" else "s"}"
                else "Waiting for $who" + if (waiting.size > 1) " and ${waiting.size - 1} more" else "",
                LivingRoute.List(ListKind.WAITING), // row 80: only what is waited for
            )
        }
        if (notes > 0) line("$notes note${if (notes == 1) "" else "s"} to sort", LivingRoute.InTray, small = true)
    }
}

/** T77 The only bright card: one next thing, why, and buttons that fit what it is. */
@Composable
internal fun NextStepCard(vm: JarvisViewModel, host: LivingHost, fix: String?, onFix: () -> Unit, onLater: () -> Unit, questions: Int, modifier: Modifier = Modifier,
    given: NextStep.Pick? = null, swampAsked: Int = 0, onActed: () -> Unit = {}, onDone: (String) -> Unit = {},
) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val clock = vm.jarvis.agent.clock
    var tick by remember { mutableIntStateOf(0) }
    var skipped by rememberSaveable { mutableStateOf("") }
    var choosing by remember { mutableStateOf<String?>(null) } // "later", "drop" or "cancel"
    var moved by remember { mutableStateOf<List<String>>(emptyList()) }
    var undoRem by remember { mutableStateOf<com.kbhatiya999.jarvis.core.agent.TimedReminders.Reminder?>(null) }
    var undoDate by remember { mutableStateOf<Pair<String, Long>?>(null) }
    var told by remember { mutableStateOf<String?>(null) }

    val day = remember(stamp, tick) { host.reads.calendarDay(todayIso()) }
    val catById = remember(stamp, tick) { vm.jarvis.memory.livingCatalogue().associateBy { it.id } }
    val rows = remember(stamp, tick) { LivingV2.reads.engageRows() }
    val best = remember(stamp, tick) { vm.jarvis.app.today.nowState().let { listOfNotNull(it.primary) + it.alternates } }
    val now = System.currentTimeMillis()
    val holds = com.kbhatiya999.jarvis.TurnBookBox.holds(context)
    // the app's own best picks first, then the rest of the list in its order; ItemMoment decides what stays on the card
    val order = best.map { it.id }
    val todos = rows.sortedBy { order.indexOf(it.id).let { i -> if (i < 0) order.size else i } }.mapNotNull {
        val due = it.dueMs
        val dec = ItemMomentGate.check(
            title = it.title,
            dueMs = due,
            clock = clock,
            nowMs = now,
            isFirm = it.dueKind?.trim()?.lowercase() == "hard",
            isBill = it.isBill,
            isAppointment = "Appointment" in it.kinds,
            hold = holds[it.id],
        )
        if (!dec.showOnCard) return@mapNotNull null
        NextStep.Todo(it.id, it.title, overdue = dec.allowOverdueLabel, dueToday = dec.isDueToday, movable = due == null)
    }
    val timed = day.appointments
        .filter {
            it.occurrenceStartMs >= now &&
                ItemMomentGate.check(
                    title = it.title,
                    dueMs = it.occurrenceStartMs,
                    clock = clock,
                    nowMs = now,
                    isBill = it.isBill,
                    isFuturePendingAlarm = it.occurrenceStartMs > now,
                    isAppointment = !it.id.startsWith("local-rem:"),
                    hold = holds[it.id],
                ).showOnCard
        }
        .sortedBy { it.startMin }
        .map { NextStep.Timed(it.id, it.title, hhmm(it.startMin)) }
    val pick = given ?: NextStep.pick(fix, questions, timed, todos, skipped.split('|').toSet())
    var kept by remember { mutableStateOf(setOf<String>()) } // T107 "Keep today" on the proposal
    androidx.compose.runtime.LaunchedEffect(swampAsked) { if (swampAsked > 0) { kept = emptySet(); choosing = "swamped" } }

    // Each message owns exactly one Undo: whatever the last message could undo is cleared here.
    fun after(
        line: String?,
        undoMove: List<String> = emptyList(),
        rem: com.kbhatiya999.jarvis.core.agent.TimedReminders.Reminder? = null,
        date: Pair<String, Long>? = null,
    ) {
        moved = undoMove
        undoRem = rem
        undoDate = date
        told = line
        choosing = null
        tick++
        onActed()
    }

    fun dismissLocalRem(rid: String, line: String): Boolean {
        val prev = vm.jarvis.agent.timedReminders.items.value.firstOrNull { it.id == rid }
        if (!vm.jarvis.agent.timedReminders.dismiss(rid)) return false
        com.kbhatiya999.jarvis.TypedReminderActions.cancelNotice(context, rid)
        after(line, rem = prev)
        return true
    }

    /** 148/4.1 The same, for "done": it also goes in the book. */
    fun doneLocalRem(rid: String, line: String): Boolean {
        val prev = vm.jarvis.agent.timedReminders.items.value.firstOrNull { it.id == rid }
        if (!dismissLocalRem(rid, line)) return false
        prev?.let { com.kbhatiya999.jarvis.TurnBookBox.doneReminder(context, it) }
        return true
    }

    Column(modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LivingCard(highlight = true) {
            Text("Next", style = LivingType.small, color = look.muted)
            Text(pick.title, style = LivingType.body.copy(fontWeight = FontWeight.SemiBold), color = look.text)
            Text(pick.why, style = LivingType.small, color = look.muted)
            val id = pick.id
            val localRemId = id?.takeIf { it.startsWith("local-rem:") }?.removePrefix("local-rem:")
            val pickEntry = id?.let { catById[it] }
            val pickRow = id?.let { pid -> rows.firstOrNull { it.id == pid } }
            val pickLocalRem = localRemId?.let { rid -> vm.jarvis.agent.timedReminders.items.value.firstOrNull { it.id == rid } }
            val pickDueMs = pickRow?.dueMs
                ?: pickEntry?.dueMs
                ?: day.appointments.firstOrNull { it.id == id }?.occurrenceStartMs
                ?: pickLocalRem?.at
            val pickIsBill = id?.let { pid ->
                pickRow?.isBill == true ||
                    day.appointments.any { it.id == pid && it.isBill } ||
                    pickEntry?.isBill == true ||
                    pickLocalRem?.billFollowUp == true
            } == true
            val pickIsFirm = pickRow?.dueKind?.trim()?.lowercase() == "hard" ||
                pickEntry?.dueKind?.trim()?.lowercase() == "hard" ||
                (id != null && day.missedHardDeadlines.any { it.id == id })
            val pickIsAppointment = (pickEntry != null && "Appointment" in pickEntry.kinds) ||
                (pickRow != null && "Appointment" in pickRow.kinds)
            val labels = ItemMoment.cardLabels(
                title = pick.title,
                isBill = pickIsBill,
                isFirm = pickIsFirm,
                isAppointment = pickIsAppointment,
            )
            when {
                choosing == "later" && localRemId != null -> LivingButtons {
                    val movedTitle = pick.title
                    LivingButton("Tomorrow") {
                        val prev = pickLocalRem
                        val targetMs = tomorrowAtSameTimeMs(prev?.at, now)
                        when (val res = vm.jarvis.agent.timedReminders.moveById(localRemId, targetMs, includeRung = true)) {
                            is com.kbhatiya999.jarvis.core.agent.TimedReminders.Result.Ok -> {
                                after("\"$movedTitle\" moved to tomorrow.", rem = prev)
                            }
                            is com.kbhatiya999.jarvis.core.agent.TimedReminders.Result.Error -> after(res.message)
                        }
                    }
                    LivingButton(labels.dropLocal, tone = LivingTone.DESTRUCTIVE) { choosing = "drop" }
                    LivingButton("Keep it") { choosing = null }
                }
                choosing == "later" && id != null -> LivingButtons {
                    val movedTitle = pick.title
                    LivingButton("Tomorrow") {
                        if (labels.isMeal && pickDueMs != null) {
                            val out = host.actions.pickDate(id, tomorrowAtSameTimeMs(pickDueMs, now))
                            host.note(out)
                            if (out != Outcome.NOT_SAVED) {
                                after("\"$movedTitle\" moved to tomorrow.", date = id to pickDueMs)
                            } else choosing = null
                        } else {
                            val out = host.actions.swapForToday(id)
                            host.note(out)
                            if (out != Outcome.NOT_SAVED) {
                                after("\"$movedTitle\" comes back tomorrow.", undoMove = listOf(id))
                            } else choosing = null
                        }
                    }
                    LivingButton("Waiting on someone") {
                        val out = host.actions.waiting(id)
                        host.note(out)
                        if (out != Outcome.NOT_SAVED) after("\"$movedTitle\" moved to Waiting for.") else choosing = null
                    }
                    LivingButton("Maybe later") {
                        val out = host.actions.move(id, "future")
                        host.note(out)
                        if (out != Outcome.NOT_SAVED) after("\"$movedTitle\" kept under Maybe later.") else choosing = null
                    }
                    LivingButton(labels.drop, tone = LivingTone.DESTRUCTIVE) { choosing = "drop" }
                    LivingButton("Keep it") { choosing = null }
                }
                (choosing == "drop" || choosing == "cancel") && id != null -> {
                    Text(if (choosing == "drop") labels.dropPrompt else "Cancel this appointment?", style = LivingType.small, color = look.warn)
                    LivingButtons {
                        LivingButton(if (choosing == "drop") labels.dropConfirm else "Yes, cancel it", tone = LivingTone.DESTRUCTIVE) {
                            if (localRemId != null) {
                                if (!dismissLocalRem(localRemId, "\"${pick.title}\" dismissed.")) after(null)
                            } else {
                                host.note(if (choosing == "drop") host.actions.drop(id) else host.actions.cancelAppointment(id))
                                after(null)
                            }
                        }
                        LivingButton("Keep it") { choosing = null }
                    }
                }
                else -> LivingButtons {
                    when (pick.kind) {
                        NextStep.Kind.FIX -> {
                            LivingButton("Fix it", primary = true) { onFix() }
                            LivingButton("Later") { onLater() }
                        }
                        NextStep.Kind.QUESTION -> LivingButton("Answer", primary = true) { host.open(LivingRoute.Handover) }
                        NextStep.Kind.ADD -> LivingButton("Add", primary = true) { host.capture() }
                        NextStep.Kind.TODO -> {
                            LivingButton(labels.done, primary = true) {
                                if (localRemId != null) {
                                    val doneOk = doneLocalRem(localRemId, "\"${pick.title}\" done.")
                                    onDone(pick.title)
                                    if (!doneOk) after(null)
                                } else {
                                    id?.let { host.done(TaskRow(it, pick.title)); onDone(pick.title) }
                                    after(null)
                                }
                            }
                            LivingButton(labels.later) { choosing = "later" }
                        }
                        NextStep.Kind.APPOINTMENT -> {
                            if (localRemId != null) {
                                LivingButton(labels.done, primary = true) {
                                    val doneOk = doneLocalRem(localRemId, "\"${pick.title}\" done.")
                                    onDone(pick.title)
                                    if (!doneOk) after(null)
                                }
                                if (labels.isMeal) {
                                    LivingButton(labels.later) { choosing = "later" }
                                } else {
                                    LivingButton("Cancel") { choosing = "cancel" }
                                }
                            } else {
                                LivingButton("Move", primary = true) { id?.let { host.open(LivingRoute.Item(it)) } }
                                LivingButton("Cancel") { choosing = "cancel" }
                            }
                        }
                    }
                }
            }
            if (choosing == null && id != null) LivingButtons {
                if (given == null) LivingButton("Not this one") { skipped = "$skipped|$id"; told = null }
                if (NextStep.swamped(todos, id).isNotEmpty()) LivingButton("I'm swamped today") { kept = emptySet(); choosing = "swamped" }
            }
            val replyThing = when {
                localRemId != null -> KeptWords.thingOfReminder(localRemId, pickLocalRem?.aboutId)
                else -> id ?: "card:next:${pick.kind}"
            }
            CardReply(replyThing, pick.title)
        }
        // T107 it shows what would move before anything moves; dated and timed things are never in the list
        if (choosing == "swamped") {
            val movable = todos.filter { it.movable && it.id != pick.id }
            val move = movable.filter { it.id !in kept }.map { it.id }
            LivingCard {
                Text(if (movable.isEmpty()) "Nothing can move. Everything left has a date or a time." else "To tomorrow:", style = LivingType.body, color = look.text)
                movable.forEach { t ->
                    Text(t.title, style = LivingType.body, color = if (t.id in kept) look.muted else look.text)
                    if (t.id in kept) Text("Stays today", style = LivingType.small, color = look.muted)
                    else LivingButtons { LivingButton("Keep today") { kept = kept + t.id } }
                }
                LivingButtons {
                    if (move.isNotEmpty()) LivingButton("Move these ${move.size}", primary = true) {
                        move.forEach { host.actions.swapForToday(it) }
                        after("That is enough for today.", undoMove = move)
                    }
                    LivingButton("Play something calm") {
                        com.kbhatiya999.jarvis.SongPlaybackService.playMoodOrNotify(context, com.kbhatiya999.jarvis.SongLibrary.Mood.RELAX)
                    }
                    LivingButton("Leave it all") { choosing = null }
                }
                CardReply("card:swamped")
            }
        }
        told?.let { line ->
            Text(line, style = LivingType.small, color = look.text)
            LivingButtons {
                when {
                    moved.isNotEmpty() -> {
                        LivingButton("Undo") {
                            moved.forEach { host.actions.bringBack(it) }
                            after(null)
                        }
                    }
                    undoRem != null -> {
                        LivingButton("Undo") {
                            val prev = undoRem!!
                            vm.jarvis.agent.timedReminders.restoreSnapshot(prev)
                            com.kbhatiya999.jarvis.TurnBookBox.notDoneReminder(context, prev)
                            after(null)
                        }
                    }
                    undoDate != null -> {
                        LivingButton("Undo") {
                            val (oldId, oldMs) = undoDate!!
                            host.note(host.actions.pickDate(oldId, oldMs))
                            after(null)
                        }
                    }
                    else -> {
                        LivingButton("Got it") { told = null }
                    }
                }
            }
        }
    }
}

private fun tomorrowAtSameTimeMs(baseMs: Long?, nowMs: Long): Long {
    val target = Calendar.getInstance().apply {
        timeInMillis = nowMs
        add(Calendar.DAY_OF_YEAR, 1)
        if (baseMs != null) {
            val src = Calendar.getInstance().apply { timeInMillis = baseMs }
            set(Calendar.HOUR_OF_DAY, src.get(Calendar.HOUR_OF_DAY))
            set(Calendar.MINUTE, src.get(Calendar.MINUTE))
        } else {
            set(Calendar.HOUR_OF_DAY, 9)
            set(Calendar.MINUTE, 0)
        }
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return target.timeInMillis
}
