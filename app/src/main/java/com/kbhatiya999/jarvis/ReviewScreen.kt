package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.AttentionItem
import com.kbhatiya999.jarvis.core.memory.AttentionKind
import com.kbhatiya999.jarvis.core.memory.Candidate
import com.kbhatiya999.jarvis.core.memory.DayMode
import com.kbhatiya999.jarvis.core.memory.Decide
import com.kbhatiya999.jarvis.core.memory.Lookahead
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.Reviews
import com.kbhatiya999.jarvis.core.memory.Stuck
import kotlinx.coroutines.launch

/**
 * Step 8.3 + 42/3.2 Dedicated `Review` surface (Daily/Weekly Triage, Waiting For, Chronological Agenda, Future Log):
 * keeps BuJo migration, GTD Waiting For, weekly review checklists, Lookahead flags, Stalled Projects, and Someday/Maybe
 * out of `NowScreen`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReviewScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    val ws = memory.workingSet.observe()
    val cat = memory.catalogue.observe()
    val hz = memory.horizon.observe()
    val ch = memory.changes.entries.observe()
    memory.settings.live()
    val activePlugin = memory.settings.activePersonaPlugin()
    val stealth = memory.settings.stealthMode // 76/8.1
    val scrub = memory.stealthScrub()
    val dayMode = memory.currentDayMode()

    var section by rememberSaveable { mutableStateOf("triage") }
    var readinessExpanded by rememberSaveable { mutableStateOf(true) }
    var readinessShowAll by rememberSaveable { mutableStateOf(false) }
    var overdueShowAll by rememberSaveable { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    var showPlanWeek by remember { mutableStateOf(false) }
    var weeklyReviewDialog by remember { mutableStateOf<Reviews.Due?>(null) }

    val decideCards = remember(tick, ws, cat, ch) { memory.decideCards() }
    val readinessItems = remember(tick, ws, cat, ch, dayMode) { memory.readinessItems() }
    val staleClarify = remember(tick, ws, cat, ch) { memory.staleClarifyItems() }
    val overdueNudges = remember(tick, ws, cat, ch) { memory.staleUndatedNudges() }
    val areaHealth = remember(tick, ws, cat, ch) { memory.areaHealth() }
    val weeklyStages = remember(tick, ws, cat, hz, ch) { memory.weeklyReviewStages() }
    val waitingFor = ws?.waitingFor.orEmpty()
    val futureItems = remember(tick, cat, ch) { memory.futureLog() }
    val plan = remember(tick, ws, cat, hz, ch) { memory.lookaheadPlan(14) }
    val warnings = remember(tick, ws, cat, hz, ch) { memory.lookaheadWarnings(14) }
    val stalledProjects = remember(tick, cat, ch) { memory.stalledProjects() }
    val markedForAudit = remember(tick, cat, ch) { memory.auditMarkedItems() }
    val essentialRoutineIds = remember(hz, ws) {
        buildSet {
            hz.routines.filter { it.routine.essential }.forEach { add(it.routine.id) }
            ws?.routines.orEmpty().filter { it.essential }.forEach { add(it.id) }
            ws?.ruleRoutines.orEmpty().filter { it.essential }.forEach { add(it.id) }
        }
    }

    if (showPlanWeek || weeklyReviewDialog != null) {
        val review = weeklyReviewDialog
        val topWarnings = warnings.take(6)
        AlertDialog(
            onDismissRequest = {
                showPlanWeek = false
                weeklyReviewDialog = null
            },
            title = { Text("GTD Weekly Review (3 Stages)") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    weeklyStages.stages.forEach { stage ->
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(stage.title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(scrub(stage.summary), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            stage.details.forEach { line ->
                                Text("• ${scrub(line)}", fontSize = 12.sp, color = Ui.Muted)
                            }
                        }
                    }
                    if (topWarnings.isNotEmpty()) {
                        BlockDivider()
                        Text("Calendar lookahead warnings", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        topWarnings.forEach { (d, f) ->
                            Text("${memory.dayName(d)}: ${f.kind.noun} — ${scrub(f.text)}", fontSize = 12.sp, color = Ui.Muted)
                        }
                    }
                    if (stalledProjects.isNotEmpty()) {
                        BlockDivider()
                        Text("Stalled Projects (${stalledProjects.size})", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        stalledProjects.take(6).forEach { p ->
                            val sub = listOfNotNull(
                                codeTag(p.code, p.id),
                                p.dueMs?.let { if (p.dueKind == "hard") "Due ${clock.describe(it)} (firm)" else "Target ${clock.describe(it)}" },
                                "0 Next Actions",
                            ).joinToString(" · ")
                            Text("${memory.maskedTitle(p.title)} — $sub", fontSize = 12.sp, color = Ui.Muted)
                        }
                    }
                }
            },
            confirmButton = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppButton("Weekly Review in Gemini", ButtonKind.Open, compact = true) {
                        showPlanWeek = false
                        weeklyReviewDialog = null
                        note = "Opening Gemini…"
                        scope.launch {
                            note = memory.handOffPlan("week")
                            tick++
                        }
                    }
                    AppButton("Start review", ButtonKind.Done, compact = true) {
                        if (review != null) {
                            memory.startReview(review) { note = it }
                        } else {
                            memory.startPlanWeek { note = it }
                        }
                        tick++
                        showPlanWeek = false
                        weeklyReviewDialog = null
                        note = "Review queued for Gemini."
                    }
                }
            },
            dismissButton = {
                AppButton("Close", ButtonKind.Text, compact = true) {
                    showPlanWeek = false
                    weeklyReviewDialog = null
                }
            },
        )
    }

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
            PersonaTopBarBadge(vm, "review")
            SkillTopBarPill(vm)
            SettingsGearButton(settingsGearBadge(vm)) { vm.open("settings", "review") }
        },
    ) {
        if (!stealth && activePlugin.id != com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.DEFAULT_ID) {
            var reviewGifTick by remember { mutableStateOf(0) }
            val triageDone = decideCards.isEmpty()
            val progress = if (triageDone) 1f else 1f / (decideCards.size + 1f)
            Block(activePlugin.uiCopy?.reviewHeader ?: "${activePlugin.displayName} Review") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PersonaGifView(
                        plugin = activePlugin,
                        purpose = if (triageDone) com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose.CELEBRATION_DONE else com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose.FOCUS_REHEARSAL,
                        shuffleTick = reviewGifTick,
                        localGifFolderUri = memory.settings.personaGifFolder(activePlugin.id),
                        localPhotoFolderUri = memory.settings.personaPhotoFolder(activePlugin.id),
                        modifier = Modifier.weight(0.45f).height(76.dp).clip(RoundedCornerShape(8.dp)),
                    ) { reviewGifTick++ }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (triageDone) "All triage decisions clear — Magic!" else "${decideCards.size} item(s) waiting in the mirror",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (triageDone) Ui.Ok else Ui.Text,
                        )
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        Block {
            PrefChoice(
                listOf(
                    "triage" to if (decideCards.isEmpty()) "Triage" else "Triage (${decideCards.size})",
                    "waiting" to if (waitingFor.isEmpty()) "Waiting" else "Waiting (${waitingFor.size})",
                    "agenda" to "Calendar",
                    "future" to "Someday",
                ),
                section,
            ) { section = it }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Day Mode", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Ui.Muted)
                Box(Modifier.weight(1f)) {
                    PrefChoice(DayMode.entries.map { it to it.label }, dayMode) { chosen ->
                        note = memory.setDayMode(chosen)
                        tick++
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val statusParts = buildList {
                    if (warnings.isNotEmpty()) add("${warnings.size} warning${if (warnings.size == 1) "" else "s"}")
                    if (stalledProjects.isNotEmpty()) add("${stalledProjects.size} stalled")
                }
                Box(Modifier.weight(1f)) {
                    Hint(
                        if (statusParts.isEmpty()) "GTD Weekly Review & 14-day Calendar"
                        else statusParts.joinToString(" · "),
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppButton("Run Graph Audit", ButtonKind.Open, compact = true) {
                        note = "Opening Gemini…"
                        scope.launch {
                            note = memory.handOffPlan("audit")
                            tick++
                        }
                    }
                    AppButton("Weekly Review", ButtonKind.Primary, compact = true) { showPlanWeek = true }
                }
            }
            note?.let { Hint(scrub(it)) }
        }

        when (section) {
            "triage" -> {
                Block("GTD Weekly Review") {
                    weeklyStages.stages.forEachIndexed { idx, stage ->
                        if (idx > 0) BlockDivider()
                        PrefRow(stage.title, scrub(stage.summary), last = idx == weeklyStages.stages.lastIndex)
                    }
                }
                if (readinessItems.isNotEmpty()) {
                    Block {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BlockTitle("Routine & Alignment Readiness (${readinessItems.size})", Modifier.weight(1f))
                            AppButton(if (readinessExpanded) "Collapse" else "Show", ButtonKind.Text, compact = true) {
                                readinessExpanded = !readinessExpanded
                            }
                        }
                        if (readinessExpanded) {
                            val shown = if (readinessShowAll) readinessItems else readinessItems.take(8)
                            shown.forEachIndexed { idx, item ->
                                if (idx > 0) BlockDivider()
                                ReadinessGapRow(
                                    item = item,
                                    stealth = stealth,
                                    onOpen = if (item.visibility == "normal") ({ vm.openItem(item.itemId, "review") }) else null,
                                    onDirectEssential = { essential ->
                                        note = "Saving…"
                                        scope.launch {
                                            note = memory.dispatchDirectEssential(item, essential)
                                            tick++
                                        }
                                    },
                                    onFix = { decision ->
                                        note = memory.dispatchAttentionFix(item, decision)
                                        tick++
                                    },
                                    onVoice = {
                                        note = memory.pitchAttentionByVoice(item)
                                        tick++
                                    },
                                )
                            }
                            if (readinessItems.size > 8) {
                                BlockDivider()
                                AppButton(
                                    if (readinessShowAll) "Show fewer" else "Show all ${readinessItems.size} gaps",
                                    ButtonKind.Text,
                                    compact = true,
                                ) { readinessShowAll = !readinessShowAll }
                            }
                        } else {
                            Hint("${readinessItems.size} open routine/alignment gap(s) — tap Show to quick-fix.")
                        }
                    }
                }
                if (staleClarify.isNotEmpty()) {
                    Block("Stale ungrounded items (${staleClarify.size})") {
                        Hint("Older than 7 days with no Project or link — kept quiet in voice wakes.")
                        staleClarify.take(5).forEachIndexed { idx, entry ->
                            if (idx > 0) BlockDivider()
                            val sub = listOfNotNull(
                                codeTag(entry.code, entry.id),
                                entry.originQuote?.trim()?.takeIf { it.isNotEmpty() && !stealth }?.let { "From: \"$it\"" },
                                entry.auditReason?.takeIf { it.isNotBlank() && !stealth },
                            ).joinToString(" · ").ifBlank { null }
                            PrefRow(
                                title = if (entry.visibility == "normal") memory.maskedTitle(entry.title.ifBlank { entry.id }) else "Private item",
                                subtitle = sub,
                                onClick = if (entry.visibility == "normal") ({ vm.openItem(entry.id, "review") }) else null,
                                last = true,
                                trailing = { Chip(entry.auditMark ?: "stale", ChipKind.Warn) },
                            )
                        }
                        AppButton("Archive stale", ButtonKind.Open, compact = true) {
                            note = memory.archiveStaleItems(staleClarify)
                            tick++
                        }
                    }
                }
                if (overdueNudges.isNotEmpty()) {
                    Block("Overdue nudges (${overdueNudges.size})") {
                        Hint("Undated tasks with nudges >48h overdue — hidden from Now.")
                        val shownOverdue = if (overdueShowAll) overdueNudges else overdueNudges.take(6)
                        shownOverdue.forEachIndexed { idx, entry ->
                            if (idx > 0) BlockDivider()
                            val nudgeSub = entry.nudgeMs?.let { "Nudge: ${clock.describe(it)}" }
                            val sub = listOfNotNull(
                                codeTag(entry.code, entry.id),
                                nudgeSub,
                                entry.home?.takeIf { it.isNotBlank() && !stealth },
                            ).joinToString(" · ").ifBlank { null }
                            PrefRow(
                                title = if (entry.visibility == "normal") memory.maskedTitle(entry.title.ifBlank { entry.id }) else "Private item",
                                subtitle = sub,
                                onClick = if (entry.visibility == "normal") ({ vm.openItem(entry.id, "review") }) else null,
                                last = true,
                                trailing = { Chip("Overdue nudge", ChipKind.Warn) },
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                AppButton("→ Week", ButtonKind.Secondary, compact = true) {
                                    scope.launch {
                                        note = memory.setHorizon(entry.id, "week").text
                                        tick++
                                    }
                                }
                                AppButton("→ Future", ButtonKind.Text, compact = true) {
                                    scope.launch {
                                        note = memory.setHorizon(entry.id, "future").text
                                        tick++
                                    }
                                }
                            }
                        }
                        if (overdueNudges.size > 6) {
                            BlockDivider()
                            AppButton(
                                if (overdueShowAll) "Show fewer" else "Show all ${overdueNudges.size} overdue nudges",
                                ButtonKind.Text,
                                compact = true,
                            ) { overdueShowAll = !overdueShowAll }
                        }
                    }
                }
                val raw = (ws?.unsortedRaw ?: 0) + (ws?.unsortedInbox ?: 0)
                val journal = ws?.unsortedJournal ?: 0
                if (raw > 0 || journal > 0) {
                    Block("Inbox & Journal") {
                        Hint("$raw captures and $journal journal entries waiting to be sorted by Gemini.")
                        AppButton("Open sync & hand over", ButtonKind.Open, compact = true) { vm.open("gemini", "review") }
                    }
                }
                if (markedForAudit.isNotEmpty()) {
                    Group("Marked for audit (${markedForAudit.size})") {
                        markedForAudit.forEachIndexed { i, m ->
                            val sub = listOfNotNull(codeTag(m.code, m.id), m.auditReason?.takeIf { it.isNotBlank() && !stealth }).joinToString(" · ").ifBlank { null }
                            PrefRow(
                                memory.maskedTitle(m.title),
                                sub,
                                onClick = { vm.openItem(m.id, "review") },
                                last = i == markedForAudit.lastIndex,
                                trailing = { m.auditMark?.let { Chip(it, ChipKind.Warn) } },
                            )
                        }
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
                if (areaHealth.areas.isNotEmpty()) {
                    Block("3. Get Creative · Horizon 2 Areas of Focus") {
                        areaHealth.areas.forEachIndexed { idx, area ->
                            val counts = "${area.activeProjects} Active Projects · ${area.activeChecklists} Checklists · ${area.activeNextActions} Next Actions"
                            val reviewText = area.reviewedMs?.let { "Last reviewed ${clock.describe(it)}" } ?: "Never reviewed"
                            val sub = listOfNotNull(
                                area.standard?.takeIf { area.visibility == "normal" && !stealth },
                                counts,
                                "${area.stalledProjects} Stalled".takeIf { area.stalledProjects > 0 },
                                "${area.checklistMisses14d} Checklist misses (14d)".takeIf { area.checklistMisses14d > 0 },
                                "${area.overdueHardDeadlines} overdue hard".takeIf { area.overdueHardDeadlines > 0 },
                                reviewText,
                            ).joinToString(" · ")
                            PrefRow(
                                title = if (area.visibility == "normal") memory.maskedTitle(area.title) else "Private Area",
                                subtitle = sub,
                                onClick = if (area.visibility == "normal") ({ vm.openItem(area.id, "review") }) else null,
                                last = idx == areaHealth.areas.lastIndex,
                                trailing = {
                                    Column(
                                        horizontalAlignment = Alignment.End,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        when {
                                            area.noActiveProjectsOrChecklists -> Chip("0 Projects · 0 Checklists", ChipKind.Warn)
                                            area.stalledProjects > 0 -> Chip("${area.stalledProjects} Stalled", ChipKind.Warn)
                                            area.reviewDue -> Chip("Review due", ChipKind.Neutral)
                                        }
                                        Chip("Mark reviewed", if (area.reviewDue) ChipKind.Ok else ChipKind.Neutral) {
                                            scope.launch {
                                                note = memory.markAreaReviewed(area.id, "review").text
                                                tick++
                                            }
                                        }
                                    }
                                },
                            )
                        }
                        BlockDivider()
                        AppButton("Open Structure", ButtonKind.Open, compact = true) { vm.open("para", "review") }
                    }
                }
            }
            "waiting" -> {
                Group("Waiting For") {
                    if (waitingFor.isEmpty()) {
                        GroupNote("Nothing waiting on anyone else.")
                    } else {
                        waitingFor.forEachIndexed { i, w ->
                            val who = (w.person?.let { "waiting on $it" } ?: w.waitingOn.takeIf { it.isNotBlank() }).takeUnless { stealth }
                            val wake = w.wakeMs?.let { "follow up ${clock.describe(it)}" }
                            val sub = listOfNotNull(codeTag(w.code, w.id), who, wake).joinToString(" · ").ifBlank { "Waiting for reply" }
                            PrefRow(
                                memory.maskedTitle(w.title),
                                sub,
                                onClick = { vm.openItem(w.id, "review") },
                                last = i == waitingFor.lastIndex,
                                leading = {
                                    TickBox(false, "Mark ${memory.maskedTitle(w.title)} received") {
                                        scope.launch { note = memory.tick(Candidate(w.id, "deadline", w.title, w.wakeMs, w.visibility)).text; tick++ }
                                    }
                                },
                            )
                        }
                    }
                }
            }
            "agenda" -> {
                val appts = ws?.appointments.orEmpty()
                if (appts.isNotEmpty()) {
                    Group("Upcoming Appointments") {
                        appts.forEachIndexed { i, a ->
                            val whenText = a.atMs?.let {
                                clock.describe(it) + (a.endMs?.takeIf { e -> e > it }?.let { e -> "–${memory.hhmmOf(e)}" } ?: "")
                            }
                            val sub = listOfNotNull(codeTag(a.code, a.id), whenText).joinToString(" · ").ifBlank { null }
                            PrefRow(memory.maskedTitle(a.title), sub, onClick = a.id?.let { id -> { vm.openItem(id, "review") } }, last = i == appts.lastIndex)
                        }
                    }
                }
                if (plan == null) {
                    Block("Agenda") { Hint("Tap Read above to load upcoming dates.") }
                } else {
                    Group("Next 14 Days") {
                        val dayRows = plan.days.mapNotNull { d ->
                            val items = agendaItemsForDay(d, essentialRoutineIds)
                            if (items.isEmpty()) null else d.day to items
                        }
                        if (dayRows.isEmpty()) {
                            GroupNote("No upcoming appointments, deadlines, steps, or key routines in the next 14 days.")
                        } else {
                            dayRows.forEachIndexed { i, (day, items) ->
                                val lines = items.joinToString("\n") { formatAgendaItem(it.copy(title = memory.maskedTitle(it.title)), memory, clock::describe) }
                                PrefRow(memory.dayName(day), lines, last = i == dayRows.lastIndex)
                            }
                        }
                    }
                    Group("Horizon warnings") {
                        if (warnings.isEmpty()) {
                            GroupNote("No overload, overlap, tight deadline, or idle stretch in the next 14 days.")
                        } else {
                            warnings.forEachIndexed { i, (day, flag) ->
                                PrefRow(
                                    "${memory.dayName(day)} · ${flag.kind.noun}",
                                    scrub(flag.text),
                                    last = i == warnings.lastIndex,
                                )
                            }
                        }
                    }
                }
                Group("Stalled projects") {
                    if (stalledProjects.isEmpty()) {
                        GroupNote("Every active project has at least one open task.")
                    } else {
                        stalledProjects.forEachIndexed { i, p ->
                            val stalledSub = listOfNotNull(
                                codeTag(p.code, p.id),
                                p.dueMs?.let { if (p.dueKind == "hard") "Due ${clock.describe(it)} (firm)" else "Target ${clock.describe(it)}" },
                                "0 open tasks — needs next step",
                            ).joinToString(" · ")
                            PrefRow(
                                memory.maskedTitle(p.title),
                                stalledSub,
                                onClick = { vm.openItem(p.id, "review") },
                                last = i == stalledProjects.lastIndex,
                                under = {
                                    AppButton("In Structure", ButtonKind.Open, compact = true) {
                                        vm.openPara(p.id)
                                    }
                                    AppButton("+ Active", ButtonKind.Secondary, compact = true) {
                                        scope.launch {
                                            note = memory.setHorizon(p.id, "today").text
                                            tick++
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
            "future" -> {
                Group("Someday / Maybe") {
                    if (futureItems.isEmpty()) {
                        GroupNote("No Someday/Maybe items yet. Tell Jarvis “put X in Someday/Maybe” to park ideas without fake dates.")
                    } else {
                        futureItems.forEachIndexed { i, e ->
                            PrefRow(
                                memory.maskedTitle(e.title),
                                listOfNotNull(codeTag(e.code, e.id), e.home?.takeIf { it.isNotBlank() && !stealth }).joinToString(" · ").ifBlank { null },
                                onClick = { vm.openItem(e.id, "review") },
                                last = i == futureItems.lastIndex,
                                under = {
                                    AppButton("+ Active", ButtonKind.Secondary, compact = true) {
                                        scope.launch {
                                            note = memory.setHorizon(e.id, "today").text
                                            tick++
                                        }
                                    }
                                    AppButton("→ Week", ButtonKind.Secondary, compact = true) {
                                        scope.launch {
                                            note = memory.setHorizon(e.id, "week").text
                                            tick++
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun agendaRank(kind: Lookahead.ItemKind): Int = when (kind) {
    Lookahead.ItemKind.OVERDUE -> 0
    Lookahead.ItemKind.APPOINTMENT -> 1
    Lookahead.ItemKind.DEADLINE -> 2
    Lookahead.ItemKind.STEP -> 3
    Lookahead.ItemKind.SLOT -> 4
    else -> 5
}

private fun agendaItemsForDay(d: Lookahead.DayPlan, essentialIds: Set<String>): List<Lookahead.Item> {
    val primary = d.items.filter {
        it.kind == Lookahead.ItemKind.APPOINTMENT ||
            it.kind == Lookahead.ItemKind.DEADLINE ||
            it.kind == Lookahead.ItemKind.OVERDUE ||
            it.kind == Lookahead.ItemKind.STEP
    }
    val allSlots = d.items.filter { it.kind == Lookahead.ItemKind.SLOT }
    val keySlots = allSlots.filter { it.aboutId in essentialIds }.ifEmpty { allSlots.take(2) }
    return (primary + keySlots).sortedWith(
        compareBy({ agendaRank(it.kind) }, { it.startMs ?: Long.MAX_VALUE }, { it.title.lowercase() }),
    )
}

private fun formatAgendaItem(item: Lookahead.Item, memory: Memory, describe: (Long) -> String): String = when (item.kind) {
    Lookahead.ItemKind.OVERDUE -> "Overdue: ${item.title}" + (item.startMs?.let { " (${describe(it)}${if (item.hard) ", firm" else ""})" } ?: "")
    Lookahead.ItemKind.APPOINTMENT -> "Appt: ${item.title}" + (item.startMs?.let { s -> " (${memory.hhmmOf(s)}${item.endMs?.takeIf { e -> e > s }?.let { e -> "–${memory.hhmmOf(e)}" } ?: ""})" } ?: "")
    Lookahead.ItemKind.DEADLINE -> "${if (item.hard) "Due (firm)" else "Target"}: ${item.title}" + (item.startMs?.let { " (${describe(it)})" } ?: "")
    Lookahead.ItemKind.STEP -> "Nudge: ${item.title}" + (item.startMs?.let { " (${memory.hhmmOf(it)})" } ?: "")
    Lookahead.ItemKind.SLOT -> "Routine: ${item.title}" + (item.startMs?.let { s -> " (${memory.hhmmOf(s)}${item.endMs?.takeIf { e -> e > s }?.let { e -> "–${memory.hhmmOf(e)}" } ?: ""})" } ?: "")
    else -> item.title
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
    val scrub = memory.stealthScrub()
    when (card.kind) {
        Decide.Kind.MIGRATE -> card.migrating?.let { m ->
            Text(memory.maskedTitle(m.title), fontWeight = FontWeight.Bold)
            Hint(scrub(card.why))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Keep", ButtonKind.Secondary, compact = true) { onDone(memory.decideMigration(m, Decide.MigrationChoice.KEEP)) }
                AppButton("Future log", ButtonKind.Secondary, compact = true) { onDone(memory.decideMigration(m, Decide.MigrationChoice.FUTURE) { onDone(it) }) }
                AppButton("Let go", ButtonKind.Text, compact = true) { onDone(memory.decideMigration(m, Decide.MigrationChoice.DROP) { onDone(it) }) }
            }
        }
        Decide.Kind.NEEDS_YOU -> card.climbCard?.let { c ->
            Text(memory.maskedTitle(c.title), fontWeight = FontWeight.Bold)
            Hint(scrub(c.line(describe)))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Done", ButtonKind.Done, compact = true) { scope.launch { onDone(memory.tick(Candidate(c.id, "deadline", c.title, c.dueMs, "normal")).text) } }
                AppButton("Later", ButtonKind.Text, compact = true) { memory.cardLater(c.id); onDone("Deferred for later.") }
            }
        }
        Decide.Kind.STUCK -> card.stuckCard?.let { c ->
            Text(memory.maskedTitle(c.title), fontWeight = FontWeight.Bold)
            Hint(scrub(c.line(describe)))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(Stuck.Exit.DONE.label, ButtonKind.Done, compact = true) { scope.launch { onDone(memory.stuckExit(c, Stuck.Exit.DONE)) } }
                AppButton(Stuck.Exit.KEEP.label, ButtonKind.Text, compact = true) { scope.launch { onDone(memory.stuckExit(c, Stuck.Exit.KEEP)) } }
            }
        }
        Decide.Kind.REVIEW -> card.reviewDue?.let { r ->
            Text(scrub(r.title), fontWeight = FontWeight.Bold)
            Hint(scrub(r.why))
            card.skipNote?.let { Hint(scrub(it)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Start", ButtonKind.Done, compact = true) {
                    if (r.kind == Reviews.Kind.WEEK) onWeekly(r)
                    else { memory.startReview(r) { onDone(it) }; onDone("The review is queued.") }
                }
                AppButton("Not now", ButtonKind.Text, compact = true) { onDone(memory.reviewNotNow(r)) }
            }
        }
        Decide.Kind.SUGGESTION -> card.suggestion?.let { s ->
            // 76/8.1 a suggestion is made of titles: it is not drawn in Stealth Mode
            if (memory.settings.stealthMode) PrefRow("Task", "A suggestion is waiting.", last = true) else SuggestionItem(vm, s, onDone)
        }
        Decide.Kind.KEPT -> card.digestItem?.let { d ->
            PrefRow(memory.maskedTitle(d.title), scrub(card.why), last = true)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadinessGapRow(
    item: AttentionItem,
    stealth: Boolean,
    onOpen: (() -> Unit)?,
    onDirectEssential: (Boolean) -> Unit,
    onFix: (String) -> Unit,
    onVoice: () -> Unit,
) {
    val (pillLabel, pillKind) = when (item.kind) {
        AttentionKind.NUANCE_FOLLOWUP -> "Clarify" to ChipKind.Warn
        AttentionKind.ESSENTIAL_UNSET -> "Essential unset" to ChipKind.Warn
        AttentionKind.WINDOW_BROKEN -> "Broken window" to ChipKind.Bad
        AttentionKind.WINDOW_MISSING -> "No window" to ChipKind.Neutral
        AttentionKind.ALIGNMENT_DRIFT -> "Drift" to ChipKind.Warn
        AttentionKind.FORMING_STALLED -> "Stalled forming" to ChipKind.Neutral
        AttentionKind.HARD_DEADLINE_SLIPPING -> (if (item.rescue) "Rescue" else "Slipping") to ChipKind.Bad
        AttentionKind.POST_EVENT -> (if (item.rescue) "Rescue" else "Post-event") to ChipKind.Warn
        AttentionKind.TRANSITION -> "Transition" to ChipKind.Ok
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PrefRow(
            title = if (item.visibility == "normal") com.kbhatiya999.jarvis.core.memory.StealthMask.title(item.title.ifBlank { item.itemId }, stealth) else "Private item",
            subtitle = listOfNotNull(codeTag(item.code, item.itemId), item.openingLine.takeUnless { stealth }).joinToString(" · "),
            onClick = onOpen,
            last = true,
            trailing = { Chip(pillLabel, pillKind) },
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (item.kind == AttentionKind.ESSENTIAL_UNSET) {
                AppButton("Essential", ButtonKind.Primary, compact = true) {
                    onDirectEssential(true)
                }
                AppButton("Flexible", ButtonKind.Secondary, compact = true) {
                    onDirectEssential(false)
                }
            } else {
                AppButton("Coach by voice", ButtonKind.Secondary, compact = true) { onVoice() }
                AppButton("Fix in Gemini", ButtonKind.Open, compact = true) {
                    onFix("Resolve this ${pillLabel.lowercase()} item cleanly: ${item.openingLine}")
                }
            }
        }
    }
}
