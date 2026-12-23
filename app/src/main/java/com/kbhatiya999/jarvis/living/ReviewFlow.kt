package com.kbhatiya999.jarvis.living

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.codeTag
import com.kbhatiya999.jarvis.core.memory.AttentionKind
import com.kbhatiya999.jarvis.core.memory.Candidate
import com.kbhatiya999.jarvis.core.memory.DayMode
import com.kbhatiya999.jarvis.core.memory.Decide
import com.kbhatiya999.jarvis.core.memory.Lookahead
import com.kbhatiya999.jarvis.core.memory.Reviews
import com.kbhatiya999.jarvis.core.memory.Stuck
import com.kbhatiya999.jarvis.live
import com.kbhatiya999.jarvis.observe
import kotlinx.coroutines.launch

private val STAGES = listOf("Get clear", "Get current", "Get creative")

/** 84/9.2 The guided weekly review, one stage at a time: get clear (decide, sort, archive), get current (gaps, nudges, waiting, calendar), get creative (someday, areas). */
@Composable
fun ReviewPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val review = vm.jarvis.app.review
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    val ws = review.workingSet.observe()
    val cat = review.catalogue.observe()
    val hz = review.horizon.observe()
    val ch = review.changes.observe()
    vm.jarvis.app.choices.live()
    val dayMode = review.currentDayMode()
    var stage by rememberSaveable { mutableIntStateOf(0) }
    var showAll by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var weekly by remember { mutableStateOf<Reviews.Due?>(null) }
    var planning by remember { mutableStateOf(false) }

    val cards = remember(tick, ws, cat, ch) { review.decideCards() }
    val gaps = remember(tick, ws, cat, ch, dayMode) { review.readinessItems() }
    val stale = remember(tick, ws, cat, ch) { review.staleClarifyItems() }
    val overdue = remember(tick, ws, cat, ch) { review.staleUndatedNudges() }
    val areas = remember(tick, ws, cat, ch) { review.areaHealth() }
    val stages = remember(tick, ws, cat, hz, ch) { review.weeklyReviewStages() }
    val waiting = ws?.waitingFor.orEmpty()
    val someday = remember(tick, cat, ch) { review.futureLog() }
    val plan = remember(tick, ws, cat, hz, ch) { review.lookaheadPlan(14) }
    val warnings = remember(tick, ws, cat, hz, ch) { review.lookaheadWarnings(14) }
    val stalled = remember(tick, cat, ch) { review.stalledProjects() }
    val audit = remember(tick, cat, ch) { review.auditMarkedItems() }

    fun say(text: String) { note = text; tick++ }
    fun run(action: suspend () -> String) { scope.launch { say(action()) } }
    @Composable fun small(text: String, warn: Boolean = false) = Text(text, style = LivingType.small, color = if (warn) look.warn else look.muted)
    @Composable fun kicker(text: String) = Text(text, style = LivingType.small, color = look.accent)
    @Composable fun item(id: String, title: String, detail: String?, visible: Boolean = true) =
        LivingRow(if (visible) title.ifBlank { id } else "Private item", detail?.ifBlank { null }, null, if (visible) ({ host.open(LivingRoute.Item(id)) }) else null)

    LivingPage("Weekly review", host, modifier, "Stage ${stage + 1} of 3 · ${STAGES[stage]}") {
        LivingChips(STAGES.mapIndexed { i, name -> i to name }, { it == stage }) { stage = it; showAll = false }
        note?.let { small(it) }
        stages.stages.getOrNull(stage)?.let { s ->
            LivingCard(highlight = true) {
                Text(s.title, style = LivingType.title, color = look.text)
                small(s.summary)
                s.details.forEach { small(it) }
            }
        }
        when (stage) {
            0 -> {
                LivingCard {
                    kicker("Decisions (${cards.size})")
                    if (cards.isEmpty()) small("Nothing needs a decision right now.")
                    cards.forEach { card -> DecideRow(vm, host, card, onWeekly = { weekly = it; planning = true }, say = { say(it) }) }
                }
                val raw = (ws?.unsortedRaw ?: 0) + (ws?.unsortedInbox ?: 0)
                val journal = ws?.unsortedJournal ?: 0
                if (raw > 0 || journal > 0) LivingCard {
                    kicker("Inbox and journal")
                    small("$raw captures and $journal journal entries are waiting to be sorted.")
                    LivingButtons { LivingButton("Hand over") { host.open(LivingRoute.Handover) } }
                }
                if (stale.isNotEmpty()) LivingCard {
                    kicker("Stale, unfiled items (${stale.size})")
                    stale.take(5).forEach { e -> item(e.id, e.title, listOfNotNull(codeTag(e.code, e.id), e.originQuote, e.auditReason).joinToString(" · "), e.visibility == "normal") }
                    LivingButtons { LivingButton("Archive stale") { say(review.archiveStaleItems(stale)) } }
                }
                if (audit.isNotEmpty()) LivingCard {
                    kicker("Marked for audit (${audit.size})")
                    audit.forEach { m -> item(m.id, m.title, listOfNotNull(codeTag(m.code, m.id), m.auditReason).joinToString(" · ")) }
                }
            }
            1 -> {
                LivingCard {
                    kicker("Day mode")
                    LivingChips(DayMode.entries.map { it to it.label }, { it == dayMode }) { say(review.setDayMode(it)) }
                }
                if (gaps.isNotEmpty()) LivingCard {
                    kicker("Routine and alignment gaps (${gaps.size})")
                    (if (showAll) gaps else gaps.take(8)).forEach { gap ->
                        val label = when (gap.kind) {
                            AttentionKind.NUANCE_FOLLOWUP -> "Clarify"
                            AttentionKind.ESSENTIAL_UNSET -> "Essential unset"
                            AttentionKind.WINDOW_BROKEN -> "Broken window"
                            AttentionKind.WINDOW_MISSING -> "No window"
                            AttentionKind.ALIGNMENT_DRIFT -> "Drift"
                            AttentionKind.FORMING_STALLED -> "Stalled forming"
                            AttentionKind.HARD_DEADLINE_SLIPPING -> if (gap.rescue) "Rescue" else "Slipping"
                            AttentionKind.POST_EVENT -> if (gap.rescue) "Rescue" else "Post-event"
                            AttentionKind.TRANSITION -> "Transition"
                        }
                        item(gap.itemId, gap.title, listOfNotNull(label, codeTag(gap.code, gap.itemId), gap.openingLine).joinToString(" · "), gap.visibility == "normal")
                        LivingButtons {
                            if (gap.kind == AttentionKind.ESSENTIAL_UNSET) {
                                LivingButton("Essential") { run { review.dispatchDirectEssential(gap, true) } }
                                LivingButton("Flexible") { run { review.dispatchDirectEssential(gap, false) } }
                            } else {
                                LivingButton("Coach by voice") { say(review.pitchAttentionByVoice(gap)) }
                                LivingButton("Fix in Gemini") { say(review.dispatchAttentionFix(gap, "Resolve this ${label.lowercase()} item cleanly: ${gap.openingLine}")) }
                            }
                        }
                    }
                    if (gaps.size > 8) LivingButtons { LivingButton(if (showAll) "Show fewer" else "Show all ${gaps.size}") { showAll = !showAll } }
                }
                if (overdue.isNotEmpty()) LivingCard {
                    kicker("Overdue nudges (${overdue.size})")
                    overdue.forEach { e ->
                        item(e.id, e.title, listOfNotNull(codeTag(e.code, e.id), e.nudgeMs?.let { "Nudge: ${clock.describe(it)}" }, e.home).joinToString(" · "), e.visibility == "normal")
                        LivingButtons {
                            LivingButton("→ Week") { run { review.setHorizon(e.id, "week").text } }
                            LivingButton("→ Future") { run { review.setHorizon(e.id, "future").text } }
                        }
                    }
                }
                LivingCard {
                    kicker("Waiting for (${waiting.size})")
                    if (waiting.isEmpty()) small("Nothing waiting on anyone else.")
                    waiting.forEach { w ->
                        val who = w.person?.let { "waiting on $it" } ?: w.waitingOn.takeIf { it.isNotBlank() }
                        item(w.id, w.title, listOfNotNull(codeTag(w.code, w.id), who, w.wakeMs?.let { "follow up ${clock.describe(it)}" }).joinToString(" · "))
                        LivingButtons { LivingButton("Received") { run { review.tick(Candidate(w.id, "deadline", w.title, w.wakeMs, w.visibility)).text } } }
                    }
                }
                LivingCard {
                    kicker("Next 14 days")
                    ws?.appointments.orEmpty().forEach { a ->
                        val time = a.atMs?.let { clock.describe(it) + (a.endMs?.takeIf { e -> e > it }?.let { e -> "–${review.hhmmOf(e)}" } ?: "") }
                        LivingRow(a.title, listOfNotNull(codeTag(a.code, a.id), time).joinToString(" · ").ifBlank { null }, null, a.id?.let { id -> { host.open(LivingRoute.Item(id)) } })
                    }
                    if (plan == null) small("Tap Read to load upcoming dates.")
                    else plan.days.forEach { d ->
                        val dated = d.items.filter { it.kind == Lookahead.ItemKind.DEADLINE || it.kind == Lookahead.ItemKind.OVERDUE || it.kind == Lookahead.ItemKind.STEP }
                        if (dated.isNotEmpty()) {
                            Text(review.dayName(d.day), style = LivingType.body, color = look.text)
                            dated.forEach { small("${if (it.kind == Lookahead.ItemKind.STEP) "Nudge" else if (it.hard) "Due (firm)" else "Target"}: ${it.title}") }
                        }
                    }
                    warnings.forEach { (day, flag) -> small("${review.dayName(day)} · ${flag.kind.noun}: ${flag.text}", true) }
                }
                if (stalled.isNotEmpty()) LivingCard {
                    kicker("Stalled projects (${stalled.size})")
                    stalled.forEach { p ->
                        item(p.id, p.title, listOfNotNull(codeTag(p.code, p.id), p.dueMs?.let { "Due ${clock.describe(it)}" }, "needs a next step").joinToString(" · "))
                        LivingButtons { LivingButton("+ Active") { run { review.setHorizon(p.id, "today").text } } }
                    }
                }
            }
            else -> {
                LivingCard {
                    kicker("Someday and maybe (${someday.size})")
                    if (someday.isEmpty()) small("Nothing parked yet.")
                    someday.forEach { e ->
                        item(e.id, e.title, listOfNotNull(codeTag(e.code, e.id), e.home).joinToString(" · "))
                        LivingButtons {
                            LivingButton("+ Active") { run { review.setHorizon(e.id, "today").text } }
                            LivingButton("→ Week") { run { review.setHorizon(e.id, "week").text } }
                            LivingButton("Drop") {
                                host.note(host.actions.drop(e.id))
                                tick++
                            }
                        }
                    }
                }
                if (areas.areas.isNotEmpty()) LivingCard {
                    kicker("Areas of focus")
                    areas.areas.forEach { a ->
                        val detail = listOfNotNull(
                            a.standard?.takeIf { a.visibility == "normal" },
                            "${a.activeProjects} projects · ${a.activeChecklists} checklists · ${a.activeNextActions} next actions",
                            "${a.stalledProjects} stalled".takeIf { a.stalledProjects > 0 },
                            "${a.checklistMisses14d} checklist misses".takeIf { a.checklistMisses14d > 0 },
                            "${a.overdueHardDeadlines} overdue".takeIf { a.overdueHardDeadlines > 0 },
                            a.reviewedMs?.let { "reviewed ${clock.describe(it)}" } ?: "never reviewed",
                        ).joinToString(" · ")
                        item(a.id, a.title, detail, a.visibility == "normal")
                        LivingButtons { LivingButton("Mark reviewed") { run { review.markAreaReviewed(a.id, "review").text } } }
                    }
                    LivingButtons { LivingButton("All lists") { host.open(LivingRoute.Engage) } }
                }
            }
        }
        if (planning) LivingCard(highlight = true) {
            kicker("Start the weekly review")
            LivingButtons {
                LivingButton("Start review", primary = true) {
                    val due = weekly
                    if (due != null) review.startReview(due) { note = it } else review.startPlanWeek { note = it }
                    planning = false
                    say("Review queued for Gemini.")
                }
                LivingButton("Weekly Review in Gemini") { planning = false; note = "Opening Gemini…"; run { review.handOffPlan("week") } }
                LivingButton("Close") { planning = false }
            }
        }
        LivingButtons {
            if (stage > 0) LivingButton("Previous") { stage -= 1 }
            if (stage < 2) LivingButton("Next stage", primary = true) { stage += 1 } else LivingButton("Finish", primary = true) { planning = true }
            LivingButton("Run Graph Audit") { note = "Opening Gemini…"; run { review.handOffPlan("audit") } }
            LivingButton("Read") {
                note = "Reading…"
                scope.launch {
                    review.refreshWorkingSet()
                    review.refreshCatalogueIfStale(force = true)
                    review.refreshHorizonIfStale(force = true)
                    say("Updated.")
                }
            }
        }
    }
}

/** One decision card with its exits. */
@Composable
private fun DecideRow(vm: JarvisViewModel, host: LivingHost, card: Decide.Card, onWeekly: (Reviews.Due) -> Unit, say: (String) -> Unit) {
    val look = LocalLook.current
    val review = vm.jarvis.app.review
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    @Composable fun title(text: String) = Text(text, style = LivingType.body, color = look.text)
    @Composable fun why(text: String) = Text(text, style = LivingType.small, color = look.muted)
    when (card.kind) {
        Decide.Kind.MIGRATE -> card.migrating?.let { m ->
            title(m.title); why(card.why)
            LivingButtons {
                LivingButton("Keep") { say(review.decideMigration(m, Decide.MigrationChoice.KEEP)) }
                LivingButton("Future log") { say(review.decideMigration(m, Decide.MigrationChoice.FUTURE) { say(it) }) }
                LivingButton("Let go") { say(review.decideMigration(m, Decide.MigrationChoice.DROP) { say(it) }) }
            }
        }
        Decide.Kind.NEEDS_YOU -> card.climbCard?.let { c ->
            title(c.title); why(c.line(clock::describe))
            LivingButtons {
                LivingButton("Done") { scope.launch { say(review.tick(Candidate(c.id, "deadline", c.title, c.dueMs, "normal")).text) } }
                LivingButton("Later") { review.cardLater(c.id); say("Deferred for later.") }
            }
        }
        Decide.Kind.STUCK -> card.stuckCard?.let { c ->
            title(c.title); why(c.line(clock::describe))
            LivingButtons {
                LivingButton(Stuck.Exit.DONE.label) { scope.launch { say(review.stuckExit(c, Stuck.Exit.DONE)) } }
                LivingButton(Stuck.Exit.KEEP.label) { scope.launch { say(review.stuckExit(c, Stuck.Exit.KEEP)) } }
            }
        }
        Decide.Kind.REVIEW -> card.reviewDue?.let { r ->
            title(r.title); why(r.why); card.skipNote?.let { why(it) }
            LivingButtons {
                LivingButton("Start") {
                    if (r.kind == Reviews.Kind.WEEK) onWeekly(r) else { review.startReview(r) { say(it) }; say("The review is queued.") }
                }
                LivingButton("Not now") { say(review.reviewNotNow(r)) }
            }
        }
        Decide.Kind.SUGGESTION -> card.suggestion?.let { s ->
            title(s.title); why(s.evidence)
            s.sayPhrases.forEach { why("You can say: “$it”") }
            LivingButtons { LivingButton("Not now") { say(review.suggestionNotNow(s)) } }
        }
        Decide.Kind.KEPT -> card.digestItem?.let { d -> title(d.title); why(card.why) }
    }
}
