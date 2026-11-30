package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.kbhatiya999.jarvis.core.memory.Candidate
import com.kbhatiya999.jarvis.core.memory.LaterChoices
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.SkillText
import com.kbhatiya999.jarvis.core.memory.WakeReason
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.coroutines.launch

/**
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
    val clock = vm.jarvis.agent.clock
    Page("Today", null, action = {
        AppButton("Read again", ButtonKind.Text) { note = "Reading…"; scope.launch { note = if (memory.refreshWorkingSet() != null) "Read just now." else "Could not read your memory now." } }
    }, bottom = {
        Column {
            note?.let { Hint(it) }
            MessageBar(
                vm, "Change anything: move, done, remind…",
                onSend = { text -> note = "Working on it…"; vm.sendFromToday(text) { note = it } },
                onGemini = { text -> vm.askGeminiNow(text); note = "Copied for Gemini. It waits in the tray on the chat screen." },
            )
        }
    }) {
        AppCard {
            Text("Next look around", color = Ui.Muted, fontSize = 13.sp)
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
                        WakeReason.FOLLOW_UP -> "Seeing what Gemini changed"
                        WakeReason.NIGHT_SORT -> "Sorting the night's pile"
                        else -> "Looking back at the day"
                    })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Look around now", ButtonKind.Secondary) { memory.lookAroundNow(); note = "It will look around in a few seconds." }
                QuietMenu(memory, clock::describe)
            }
        }

        val appointments = ws?.appointments.orEmpty()
        if (appointments.isNotEmpty()) {
            SectionLabel("Appointments")
            Group { appointments.forEachIndexed { i, a -> PrefRow(a.title, a.atMs?.let { clock.describe(it) }, last = i == appointments.lastIndex) } }
        }
        val routines = ws?.routines.orEmpty()
        if (routines.isNotEmpty()) {
            SectionLabel("Routines today")
            Group {
                routines.forEachIndexed { i, r ->
                    val window = listOfNotNull(r.winStart, r.winEnd).takeIf { it.size == 2 }?.joinToString("–") { "%02d:%02d".format(it / 60, it % 60) }
                    TodayRow(
                        vm, Candidate(r.id, "routine", r.title, null, r.visibility), listOfNotNull(window, "essential".takeIf { r.essential }).joinToString(" · ").ifBlank { null },
                        r.reported, hasStep = ws?.intentions?.any { it.aboutId == r.id } == true, last = i == routines.lastIndex,
                    ) { note = it }
                }
            }
        }
        val deadlines = ws?.deadlines.orEmpty()
        if (deadlines.isNotEmpty()) {
            SectionLabel("Due soon")
            Group {
                deadlines.forEachIndexed { i, d ->
                    TodayRow(
                        vm, Candidate(d.id, "deadline", d.title, d.dueMs, d.visibility), listOfNotNull(d.dueMs?.let { "due ${clock.describe(it)}" }, "hard".takeIf { d.hard }).joinToString(" · ").ifBlank { null },
                        null, hasStep = ws?.intentions?.any { it.aboutId == d.id } == true, last = i == deadlines.lastIndex,
                    ) { note = it }
                }
            }
        }

        val planned = ws?.intentions.orEmpty().take(8)
        if (planned.isNotEmpty()) {
            SectionLabel("Planned talks")
            Group {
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
            SectionLabel("In the way")
            Group { hurdles.forEachIndexed { i, h -> PrefRow(h.title, "Blocks “${h.want}”" + (h.dueMs?.let { ", due ${clock.describe(it)}" } ?: ""), last = i == hurdles.lastIndex) } }
        }
        if (ws != null && ws.unsortedRaw + ws.unsortedInbox > 0) {
            SectionLabel("Unsorted")
            Group {
                PrefRow("${ws.unsortedRaw} raw, ${ws.unsortedInbox} in the inbox", ws.oldestUnsortedMs?.let { "Oldest from ${clock.describe(it)}" } ?: "Already usable; sorting files them for the long run", last = true) {
                    AppButton("Sort in Gemini", ButtonKind.Secondary) { note = memory.sortInGemini() }
                }
            }
        }
        if (ws != null && (ws.unsortedJournal > 0 || ws.lastJournalMs != null)) {
            SectionLabel("Journal")
            Group {
                PrefRow(
                    if (ws.unsortedJournal > 0) "${ws.unsortedJournal} unsorted" else "All sorted",
                    ws.lastJournalMs?.let { "Last entry ${clock.describe(it)}" } ?: "No entries yet", onClick = { vm.go("journal") }, last = true,
                ) {
                    if (ws.unsortedJournal > 0) AppButton("Sort in Gemini", ButtonKind.Secondary) { note = memory.sortJournalInGemini() }
                }
            }
        }
        val gemini = ws?.geminiSkillVersion
        if (gemini != null && gemini != SkillText.SKILL_VERSION) Hint("Gemini's Jarvis runs version $gemini of the skill; this app has version ${SkillText.SKILL_VERSION}. Update it under Settings, Gemini app.", Ui.Warn)

        val log = settings.wakeLog()
        Hint(
            (ws?.let { "Memory read ${clock.describe(it.readAt)} · " } ?: "Nothing read yet · ") +
                "talks today ${if (log.day == clock.localDate(System.currentTimeMillis())) log.spokenToday else 0}" + (if (settings.dailyCap > 0) " of ${settings.dailyCap}" else "") +
                (if (log.ignoredInARow >= 2) " · waits longer after talks that get no answer" else "") +
                (if (queued > 0) " · $queued write(s) waiting to be sent" else ""),
        )
        if (ws != null) {
            AppButton(if (details) "Hide what it knows" else "Everything it knows", ButtonKind.Text) { details = !details }
            if (details) AppCard { Text(WorkingSetReader.render(ws, clock::describe, privateAllowed = true), fontSize = 13.sp) }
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
    fun run(block: suspend () -> Memory.EditNowResult) { scope.launch { say(block().text) } }
    PrefRow(
        item.title, listOfNotNull(subtitle, reported?.takeIf { it.isNotBlank() }?.let { "marked $it" }).joinToString(" · ").ifBlank { null }, last = last,
        leading = { TickBox(over, "Mark ${item.title} done") { run { memory.tick(item) } } },
        trailing = {
            OverflowMenu { close ->
                if (!over) MenuItem("Skipped today") { close(); run { memory.tick(item, "skipped") } }
                LaterChoices.choices(clock).forEach { c -> MenuItem("Later: ${c.label}, ${clock.describe(c.atMs)}") { close(); run { memory.later(item, c.atMs) } } }
                if (hasStep) MenuItem("Cancel reminder") { close(); run { memory.cancelReminder(item) } }
            }
        },
    )
}
