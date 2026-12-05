package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.Candidate
import com.kbhatiya999.jarvis.core.memory.Decide
import com.kbhatiya999.jarvis.core.memory.Reviews
import com.kbhatiya999.jarvis.core.memory.Stuck
import kotlinx.coroutines.launch

/**
 * Step 8.3 Dedicated `Review` surface (Daily/Weekly Triage, Waiting For, Chronological Agenda, Future Log):
 * keeps BuJo migration, GTD Waiting For, weekly review checklists, and Someday/Maybe out of `NowScreen`.
 */
@Composable
fun ReviewScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    val ws = memory.workingSet.observe()
    memory.catalogue.observe()
    memory.horizon.observe()
    memory.changes.entries.observe()

    var section by rememberSaveable { mutableStateOf("triage") }
    var note by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    var weeklyReviewDialog by remember { mutableStateOf<Reviews.Due?>(null) }

    weeklyReviewDialog?.let { review ->
        val steps = remember(tick, ws) { memory.weeklyReviewSteps() }
        AlertDialog(
            onDismissRequest = { weeklyReviewDialog = null },
            title = { Text("Weekly review checklist") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    steps.forEach { step ->
                        Text(step.title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("${step.summary} — ${step.detail}", fontSize = 12.sp, color = Ui.Muted)
                    }
                }
            },
            confirmButton = {
                AppButton("Start review", ButtonKind.Done, compact = true) {
                    memory.startReview(review) { note = it }
                    tick++
                    weeklyReviewDialog = null
                    note = "Review queued for Gemini."
                }
            },
            dismissButton = { AppButton("Close", ButtonKind.Text, compact = true) { weeklyReviewDialog = null } },
        )
    }

    val decideCards = remember(tick, ws) { memory.decideCards() }
    val waitingFor = ws?.waitingFor.orEmpty()
    val futureItems = remember(tick, memory.catalogue.observe()) { memory.futureLog() }

    Page(
        "Review",
        null,
        action = {
            AppButton("Read", ButtonKind.Text) {
                note = "Reading…"
                scope.launch {
                    memory.refreshWorkingSet()
                    memory.refreshCatalogueIfStale(force = true)
                    memory.refreshHorizonIfStale(force = true)
                    note = "Updated."
                    tick++
                }
            }
            SettingsGearButton(geminiTabBadge(vm)) { vm.open("settings", "review") }
        },
    ) {
        Block {
            PrefChoice(
                listOf(
                    "triage" to if (decideCards.isEmpty()) "Triage" else "Triage (${decideCards.size})",
                    "waiting" to if (waitingFor.isEmpty()) "Waiting" else "Waiting (${waitingFor.size})",
                    "agenda" to "Agenda",
                    "future" to "Future",
                ),
                section,
            ) { section = it }
            note?.let { Hint(it) }
        }

        when (section) {
            "triage" -> {
                val raw = (ws?.unsortedRaw ?: 0) + (ws?.unsortedInbox ?: 0)
                val journal = ws?.unsortedJournal ?: 0
                if (raw > 0 || journal > 0) {
                    Block("Inbox & Journal") {
                        Hint("$raw captures and $journal journal entries waiting to be sorted by Gemini.")
                        AppButton("Open sync & hand over", ButtonKind.Open, compact = true) { vm.open("gemini", "review") }
                    }
                }
                if (decideCards.isEmpty()) {
                    Block("Triage") { Hint("Nothing needs a decision right now.") }
                } else {
                    Block("Decisions (${decideCards.size})") {
                        decideCards.forEachIndexed { idx, card ->
                            if (idx > 0) BlockDivider()
                            ReviewDecideItem(vm, card, clock::describe, onWeekly = { weeklyReviewDialog = it }) {
                                note = it
                                tick++
                            }
                        }
                    }
                }
            }
            "waiting" -> {
                Group("Waiting For") {
                    if (waitingFor.isEmpty()) {
                        GroupNote("Nothing waiting on anyone else.")
                    } else {
                        waitingFor.forEachIndexed { i, w ->
                            val who = w.person?.let { "waiting on $it" } ?: w.waitingOn.takeIf { it.isNotBlank() }
                            val wake = w.wakeMs?.let { "follow up ${clock.describe(it)}" }
                            val sub = listOfNotNull(who, wake).joinToString(" · ").ifBlank { "Waiting for reply" }
                            PrefRow(
                                w.title,
                                sub,
                                last = i == waitingFor.lastIndex,
                                leading = {
                                    TickBox(false, "Mark ${w.title} received") {
                                        scope.launch { note = memory.tick(Candidate(w.id, "deadline", w.title, w.wakeMs, w.visibility)).text; tick++ }
                                    }
                                },
                            )
                        }
                    }
                }
            }
            "agenda" -> {
                val plan = memory.lookaheadPlan(14)
                val appts = ws?.appointments.orEmpty()
                if (appts.isNotEmpty()) {
                    Group("Upcoming Appointments") {
                        appts.forEachIndexed { i, a ->
                            PrefRow(a.title, a.atMs?.let(clock::describe), last = i == appts.lastIndex)
                        }
                    }
                }
                if (plan == null) {
                    Block("Agenda") { Hint("Tap Read above to load upcoming dates.") }
                } else {
                    Group("Next 14 Days") {
                        val datedDays = plan.days.filter { d ->
                            d.items.any { it.kind == com.kbhatiya999.jarvis.core.memory.Lookahead.ItemKind.APPOINTMENT || it.kind == com.kbhatiya999.jarvis.core.memory.Lookahead.ItemKind.DEADLINE || it.kind == com.kbhatiya999.jarvis.core.memory.Lookahead.ItemKind.OVERDUE }
                        }
                        if (datedDays.isEmpty()) {
                            GroupNote("No upcoming appointments or hard deadlines in the next 14 days.")
                        } else {
                            datedDays.forEachIndexed { i, d ->
                                val lines = d.items
                                    .filter { it.kind == com.kbhatiya999.jarvis.core.memory.Lookahead.ItemKind.APPOINTMENT || it.kind == com.kbhatiya999.jarvis.core.memory.Lookahead.ItemKind.DEADLINE || it.kind == com.kbhatiya999.jarvis.core.memory.Lookahead.ItemKind.OVERDUE }
                                    .joinToString("; ") { it.title }
                                PrefRow(memory.dayName(d.day), lines, last = i == datedDays.lastIndex)
                            }
                        }
                    }
                }
            }
            "future" -> {
                Group("Future log (Someday / Maybe)") {
                    if (futureItems.isEmpty()) {
                        GroupNote("No Someday/Maybe items yet. Tell Jarvis “put X in my Future log” to park ideas without fake dates.")
                    } else {
                        futureItems.forEachIndexed { i, e ->
                            PrefRow(e.title, null, last = i == futureItems.lastIndex)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewDecideItem(
    vm: JarvisViewModel,
    card: Decide.Card,
    describe: (Long) -> String,
    onWeekly: (Reviews.Due) -> Unit,
    onDone: (String) -> Unit,
) {
    val memory = vm.jarvis.memory
    val scope = rememberCoroutineScope()
    when (card.kind) {
        Decide.Kind.MIGRATE -> card.migrating?.let { m ->
            Text(m.title, fontWeight = FontWeight.Bold)
            Hint(card.why)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Keep", ButtonKind.Secondary, compact = true) { onDone(memory.decideMigration(m, Decide.MigrationChoice.KEEP)) }
                AppButton("Future log", ButtonKind.Secondary, compact = true) { onDone(memory.decideMigration(m, Decide.MigrationChoice.FUTURE) { onDone(it) }) }
                AppButton("Let go", ButtonKind.Text, compact = true) { onDone(memory.decideMigration(m, Decide.MigrationChoice.DROP) { onDone(it) }) }
            }
        }
        Decide.Kind.NEEDS_YOU -> card.climbCard?.let { c ->
            Text(c.title, fontWeight = FontWeight.Bold)
            Hint(c.line(describe))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Done", ButtonKind.Done, compact = true) { scope.launch { onDone(memory.tick(Candidate(c.id, "deadline", c.title, c.dueMs, "normal")).text) } }
                AppButton("Later", ButtonKind.Text, compact = true) { memory.cardLater(c.id); onDone("Deferred for later.") }
            }
        }
        Decide.Kind.STUCK -> card.stuckCard?.let { c ->
            Text(c.title, fontWeight = FontWeight.Bold)
            Hint(c.line(describe))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(Stuck.Exit.DONE.label, ButtonKind.Done, compact = true) { scope.launch { onDone(memory.stuckExit(c, Stuck.Exit.DONE)) } }
                AppButton(Stuck.Exit.KEEP.label, ButtonKind.Text, compact = true) { scope.launch { onDone(memory.stuckExit(c, Stuck.Exit.KEEP)) } }
            }
        }
        Decide.Kind.REVIEW -> card.reviewDue?.let { r ->
            Text(r.title, fontWeight = FontWeight.Bold)
            Hint(r.why)
            card.skipNote?.let { Hint(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Start", ButtonKind.Done, compact = true) {
                    if (r.kind == Reviews.Kind.WEEK) onWeekly(r)
                    else { memory.startReview(r) { onDone(it) }; onDone("The review is queued.") }
                }
                AppButton("Not now", ButtonKind.Text, compact = true) { onDone(memory.reviewNotNow(r)) }
            }
        }
        Decide.Kind.SUGGESTION -> card.suggestion?.let { s ->
            SuggestionItem(vm, s, onDone)
        }
        Decide.Kind.KEPT -> card.digestItem?.let { d ->
            PrefRow(d.title, card.why, last = true)
        }
    }
}
