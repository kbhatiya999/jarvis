package com.kbhatiya999.jarvis.living

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.core.Screens
import kotlinx.coroutines.launch

/** 92/3.1 One step of the weekly review: its GTD phase, its name and what it asks of you. */
private class ReviewStep(val phase: String, val name: String, val ask: String)

private val STEPS = listOf(
    ReviewStep("Get clear", "Mind sweep", "Anything on your mind that isn't written down? One per line; each goes to the In-Tray."),
    ReviewStep("Get clear", "Sort everything", "Sort every note: what is it, and what is the next action?"),
    ReviewStep("Get current", "Last two weeks' calendar", "Anything left over from these? Capture it."),
    ReviewStep("Get current", "Next four weeks", "Anything to prepare for these? Capture it."),
    ReviewStep("Get current", "Next actions", "Still true? Slide right if done, left to give it another place."),
    ReviewStep("Get current", "Waiting for", "Does anyone need a nudge? Tap to follow up."),
    ReviewStep("Get current", "Projects", "Every project needs a next action. Fix the stalled ones."),
    ReviewStep("Get current", "Areas of focus", "Is each area at its standard? Mark it reviewed."),
    ReviewStep("Get current", "Checklists", "Anything due from your checklists?"),
    ReviewStep("Get creative", "Maybe later", "Anything to start now? Open it to make it active."),
    ReviewStep("Get creative", "Be creative", "Any new ideas or projects? Capture them, then finish."),
)

private fun weekKey(): String {
    val d = java.time.LocalDate.now()
    return "review_step_${d.get(java.time.temporal.IsoFields.WEEK_BASED_YEAR)}_${d.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR)}"
}

/**
 * 92/3.1 The weekly review as a stepper: GTD's eleven steps one at a time, each showing the real list it reviews (live, so a change made
 * here or elsewhere shows at once). The step is kept for the week, so leaving to clarify the In-Tray and coming back resumes it. The
 * orb's sideways moves between steps; down leaves the review. Back and Next sit at the bottom, by the thumb.
 */
@Composable
fun ReviewStepper(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("orb", Context.MODE_PRIVATE) }
    val key = remember { weekKey() }
    var step by remember { mutableIntStateOf(prefs.getInt(key, 0).coerceIn(0, STEPS.lastIndex)) }
    var checks by remember { mutableStateOf(false) }
    fun go(to: Int) { step = to.coerceIn(0, STEPS.lastIndex); prefs.edit().putInt(key, step).apply() }
    OrbAnswers(
        along = { n, _ -> val to = (step + n).coerceIn(0, STEPS.lastIndex); if (to == step) null else { go(to); STEPS[to].name } },
        back = null,
    )
    if (checks) {
        Column(modifier) {
            LivingCompactButton("‹ Back to the review") { checks = false }
            ReviewPane(vm, host, Modifier.weight(1f))
        }
        return
    }
    val s = STEPS[step]
    CrumbAnswers(null, "${step + 1} of ${STEPS.size} · ${s.name}") // 92/3.19
    Column(modifier) {
        Text("${s.phase} · ${step + 1} of ${STEPS.size}", style = LivingType.small, color = look.muted)
        Text(s.name, style = LivingType.heading, color = look.text)
        Text(s.ask, style = LivingType.small, color = look.muted, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (step) {
                0 -> CaptureStep(host, "One thing per line", sweep = true)
                1 -> InTrayStep(host)
                2 -> CalendarStep(host, -14..-1)
                3 -> CalendarStep(host, 0..27)
                4 -> NextActionsStep(host)
                5 -> WaitingStep(host)
                6 -> ProjectsPane(host, Modifier.fillMaxSize(), embedded = true)
                7 -> AreasStep(vm, host)
                8 -> ChecklistsStep(vm, host)
                9 -> SomedayPane(host, Modifier.fillMaxSize(), embedded = true)
                else -> FinishStep(vm, host, onChecks = { checks = true }, onDone = { prefs.edit().remove(key).apply(); host.back() })
            }
        }
        // the dots and the two buttons sit by the thumb, left of the orb
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (step > 0) LivingCompactButton("‹ Back") { go(step - 1) }
            if (step < STEPS.lastIndex) LivingCompactButton("Next ›", highlighted = true) { go(step + 1) }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
                STEPS.indices.forEach { i ->
                    Box(Modifier.size(if (i == step) 8.dp else 6.dp).clip(CircleShape).background(if (i <= step) look.go else look.line)
                        .clickable(role = Role.Button, onClickLabel = STEPS[i].name) { go(i) })
                }
            }
        }
        Spacer(Modifier.height(PILL_ROOM))
    }
}

@Composable
private fun StepScroll(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp), content = content)

@Composable
private fun StepRow(title: String, detail: String?, warn: Boolean = false, onClick: (() -> Unit)?) {
    val look = LocalLook.current
    Column(Modifier.fillMaxWidth().hairline(look.line).let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }.padding(vertical = 10.dp)) {
        Text(title, style = LivingType.body, color = look.text)
        detail?.let { Text(it, style = LivingType.small, color = if (warn) look.amber else look.muted) }
    }
}

/** Steps 1 and 11: lines typed here go to the In-Tray. The mind sweep shows GTD's usual prompts. */
@Composable
private fun CaptureStep(host: LivingHost, hint: String, sweep: Boolean) {
    val look = LocalLook.current
    val stepContext = androidx.compose.ui.platform.LocalContext.current
    var text by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var added by remember { mutableIntStateOf(0) }
    StepScroll {
        if (sweep) Text("Promises · calls · emails · home · money · health · errands · people · things you're waiting on",
            style = LivingType.small, color = look.muted, modifier = Modifier.padding(bottom = 8.dp))
        LivingField(text, { text = it }, hint, lines = 4)
        LivingButtons {
            LivingButton("Add to To sort", tone = LivingTone.GO) {
                val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                val heavyIdx = lines.indexOfFirst { com.kbhatiya999.jarvis.HeavyMomentStore.shouldIntercept(it) }
                if (heavyIdx >= 0) {
                    val heavyLine = lines[heavyIdx]
                    com.kbhatiya999.jarvis.HeavyMomentStore.triggerIfHeavy(
                        context = stepContext,
                        rawWords = heavyLine,
                        onContinue = { continued ->
                            // 145/40.116 Capture only this bypassed line; leave any remaining lines (incl. a second heavy line) in the box.
                            val out = host.actions.capture(continued, bypassHeavy = true)
                            host.note(out)
                            if (out != Outcome.NOT_SAVED) {
                                added += 1
                                val remaining = lines.toMutableList().apply { removeAt(heavyIdx) }
                                text = remaining.joinToString("\n")
                            }
                        },
                    )
                    return@LivingButton
                }
                var savedCount = 0
                val failedLines = mutableListOf<String>()
                lines.forEach { line ->
                    val out = host.actions.capture(line)
                    host.note(out)
                    if (out != Outcome.NOT_SAVED) savedCount++ else failedLines += line
                }
                added += savedCount
                text = failedLines.joinToString("\n")
            }
        }
        if (added > 0) Text("$added added to To sort.", style = LivingType.small, color = look.muted)
    }
}

@Composable
private fun InTrayStep(host: LivingHost) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val count = remember(stamp) { host.reads.inboxCount() }
    StepScroll {
        Text(if (count == 0) "Nothing left to sort" else "$count to sort", style = LivingType.title, color = if (count == 0) look.go else look.text)
        if (count > 0) LivingButtons { LivingButton("Sort now", primary = true, tone = LivingTone.GO) { host.open(LivingRoute.InTray) } }
        Text("The review keeps your place: come back and it opens on this step.", style = LivingType.small, color = look.muted, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun CalendarStep(host: LivingHost, days: IntRange) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val today = java.time.LocalDate.now()
    val snaps = remember(stamp, days) { days.map { today.plusDays(it.toLong()) }.map { it to host.reads.calendarDay(it.toString()) } }
    val fmt = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM")
    var capture by remember { mutableStateOf(false) }
    StepScroll {
        // 148/8.2 the look back is where last week is named and old things are offered
        if (days.last < 0) {
            TurnNotice()
            LookBackCards()
        }
        var any = false
        snaps.forEach { (day, s) ->
            val rows = s.appointments.map { it.title to "%02d:%02d".format(it.startMin / 60, it.startMin % 60) } +
                s.hardDeadlines.map { it.title to "due (firm)" } + s.missedHardDeadlines.map { it.title to "missed" }
            if (rows.isNotEmpty()) {
                any = true
                Text(day.format(fmt), style = LivingType.small, color = look.muted, modifier = Modifier.padding(top = 8.dp))
                rows.forEach { (t, d) -> StepRow(t, d, warn = d == "missed", onClick = null) }
            }
        }
        if (!any) Text("Nothing on the calendar.", style = LivingType.body, color = look.muted)
        if (capture) CaptureStep(host, "Follow-ups or preparation, one per line", sweep = false)
        else LivingButtons { LivingButton("Capture something") { capture = true } }
    }
}

@Composable
private fun NextActionsStep(host: LivingHost) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    var tick by remember { mutableIntStateOf(0) }
    val rows = remember(stamp, tick) { LivingV2.reads.engageRows() }
    var choosing by remember { mutableStateOf<EngageRow?>(null) }
    StepScroll {
        if (rows.isEmpty()) Text("No next actions.", style = LivingType.body, color = look.muted)
        rows.groupBy { it.context }.forEach { (ctx, list) ->
            Text(ctx?.let { "@$it" } ?: "No context", style = LivingType.small, color = look.muted, modifier = Modifier.padding(top = 8.dp))
            list.forEach { r ->
                Column(Modifier.fillMaxWidth()
                    .thumbSwipe(onRight = { host.done(TaskRow(r.id, r.title, dueMs = r.dueMs, projectId = r.projectId)); tick++ }, onLeft = { choosing = r })) {
                    StepRow(r.title, r.project) { host.open(LivingRoute.Item(r.id)) }
                }
            }
        }
    }
    choosing?.let { r -> GtdChoicesSheet(r.id, r.title, host) { choosing = null; tick++ } }
}

@Composable
private fun WaitingStep(host: LivingHost) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val items = remember(stamp) { LivingV2.reads.waitingItems() }
    val fmt = java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault())
    StepScroll {
        if (items.isEmpty()) Text("Waiting on nobody.", style = LivingType.body, color = look.muted)
        items.forEach { w ->
            StepRow(w.title, listOfNotNull(w.who, w.sinceMs?.let { "since ${fmt.format(java.util.Date(it))}" }).joinToString(" · ").ifBlank { null }) { host.open(LivingRoute.Item(w.id)) }
        }
    }
}

@Composable
private fun AreasStep(vm: JarvisViewModel, host: LivingHost) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    var marked by remember { mutableStateOf(setOf<String>()) }
    val areas = remember(stamp, tick) { LivingV2.reads.areaReviews() }
    val fmt = java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault())
    StepScroll {
        if (areas.isEmpty()) Text("No areas yet.", style = LivingType.body, color = look.muted)
        areas.forEach { a ->
            Row(Modifier.fillMaxWidth().hairline(look.line).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f).clickable(role = Role.Button) { host.open(LivingRoute.Area(a.id)) }) {
                    Text(a.title, style = LivingType.body, color = look.text)
                    val line = listOfNotNull(a.standard, "${a.stalled} stalled".takeIf { a.stalled > 0 },
                        if (a.id in marked) "reviewed now" else a.reviewedMs?.let { "reviewed ${fmt.format(java.util.Date(it))}" } ?: "never reviewed").joinToString(" · ")
                    Text(line, style = LivingType.small, color = if (a.stalled > 0) look.amber else look.muted)
                }
                if (a.id !in marked) LivingCompactButton("Reviewed") {
                    marked = marked + a.id
                    scope.launch { vm.jarvis.app.review.markAreaReviewed(a.id, "review"); tick++ }
                }
            }
        }
    }
}

@Composable
private fun ChecklistsStep(vm: JarvisViewModel, host: LivingHost) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val lists = remember(stamp) { host.reads.checklists() }
    StepScroll {
        if (lists.isEmpty()) Text("No checklists yet.", style = LivingType.body, color = look.muted)
        lists.forEach { c -> StepRow(c.title, c.home) { vm.showPage(Screens.LISTS, "Checklists") } }
    }
}

@Composable
private fun FinishStep(vm: JarvisViewModel, host: LivingHost, onChecks: () -> Unit, onDone: () -> Unit) {
    val look = LocalLook.current
    var note by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) { CaptureStep(host, "New ideas or projects, one per line", sweep = false) }
        note?.let { Text(it, style = LivingType.small, color = look.muted) }
        LivingButtons {
            LivingButton("Finish · Gemini records it", primary = true, tone = LivingTone.GO) { vm.jarvis.app.review.startPlanWeek { note = it }; onDone() }
            LivingButton("Jarvis's checks") { onChecks() }
        }
    }
}
