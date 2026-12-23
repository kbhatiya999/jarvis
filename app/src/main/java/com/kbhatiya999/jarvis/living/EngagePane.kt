package com.kbhatiya999.jarvis.living

import kotlinx.coroutines.launch

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

private enum class EngageView(val label: String) { NEXT("Next"), WAITING("Waiting"), CHECKLISTS("Checklists") }

/** What the Filter sheet narrows. An action with no value for a field still shows (GTD: untagged actions never vanish). */
private data class EngageFilter(val maxMinutes: Int? = null, val energy: String? = null, val highOnly: Boolean = false, val projectId: String? = null) {
    val any get() = maxMinutes != null || energy != null || highOnly || projectId != null
    fun keeps(r: EngageRow) =
        (maxMinutes == null || r.minutes == null || r.minutes <= maxMinutes) &&
            (energy == null || r.energy == null || r.energy == energy) &&
            (!highOnly || r.priority >= 2) &&
            (projectId == null || r.projectId == projectId)
}

/**
 * 87/2.2 Engage (GTD · execution): current commitments only, never Someday. Next by the owner's contexts with a Filter sheet, Waiting with
 * Follow up, Checklists with Reset. Rows are calm: a tick to finish, a tap to open; Not this lives on the Jarvis strip.
 */
@Composable
fun EngagePane(host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val names = EngageView.entries.map { it.label }
    val pages = rememberSwipePages(names)
    val view = EngageView.entries[pages.currentPage.coerceIn(0, EngageView.entries.lastIndex)]
    val pointed = LocalPointed.current
    var context by rememberSaveable { mutableStateOf<String?>(null) }
    val appContext = androidx.compose.ui.platform.LocalContext.current
    var nudged by remember { mutableStateOf(setOf<String>()) }
    var quick by rememberSaveable { mutableStateOf(false) }
    var filter by remember { mutableStateOf(EngageFilter()) }
    var filterOpen by remember { mutableStateOf(false) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var lastDone by remember { mutableStateOf<Pair<String, String>?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val rows = remember(stamp, tick) { LivingV2.reads.engageRows() }
    val contexts = remember(stamp) { LivingV2.reads.contexts() }
    val waiting = remember(stamp, tick) { LivingV2.reads.waitingItems() }
    val checklists = remember(stamp, tick) { host.reads.checklists() }
    var bodies by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(view, checklists, tick) {
        if (view == EngageView.CHECKLISTS && checklists.isNotEmpty()) { loaded = false; bodies = host.reads.fetchChecklistBodies(checklists.map { it.id }); loaded = true }
    }

    LaunchedEffect(pointed) { if (pointed != null && rows.any { it.id == pointed }) pages.animateScrollToPage(0) }
    var choosing by remember { mutableStateOf<EngageRow?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // 92/2.1 a context asked for from ring 3 ("Next:desk")
    val ask = LocalPageAsk.current
    LaunchedEffect(ask?.id) {
        val a = ask ?: return@LaunchedEffect
        if (a.name.startsWith("Next:")) { context = a.name.removePrefix("Next:").takeIf { it in contexts }; pages.animateScrollToPage(0); a.done() }
    }
    // 92/2.5 the orb's sideways walks the contexts on Next (All, then each), the pages elsewhere; back clears the context, then goes to Next
    val walk = listOf<String?>(null) + contexts
    OrbAnswers(
        along = { n, _ ->
            if (pages.currentPage == 0) {
                val i = (walk.indexOf(context) + n).coerceIn(0, walk.lastIndex)
                context = walk[i]
                context?.let { "@$it" } ?: "All"
            } else {
                val to = (pages.currentPage + n).coerceIn(0, names.lastIndex)
                if (to == pages.currentPage) null else { scope.launch { pages.animateScrollToPage(to) }; names[to] }
            }
        },
        back = {
            when {
                pages.currentPage == 0 && context != null -> { context = null; true }
                pages.currentPage != 0 -> { scope.launch { pages.animateScrollToPage(0) }; true }
                else -> false
            }
        },
    )

    SwipePages(names, pages, modifier, along = false) { name ->
        PageScroll {
        when (EngageView.entries.first { it.label == name }) {
            EngageView.NEXT -> {
                LayerTag(Layer.NEXT_ACTIONS)
                Text(
                    "What fits right now?",
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                    fontSize = androidx.compose.ui.unit.TextUnit(30f, androidx.compose.ui.unit.TextUnitType.Sp),
                    color = look.text,
                    modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
                )
                // T129 + ADR-038: four simple chips first; extra contexts and Filter stay accessible right beside them.
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LivingFilterChip("All", selected = context == null && !quick) { context = null; quick = false }
                        LivingFilterChip("5 minutes", selected = quick) { quick = !quick }
                        LivingFilterChip("At home", selected = context == "home") { context = if (context == "home") null else "home" }
                        LivingFilterChip("Out", selected = context == "errands") { context = if (context == "errands") null else "errands" }
                        contexts.filter { it != "anywhere" && it != "home" && it != "errands" }.forEach { c ->
                            LivingFilterChip("@$c", selected = context == c) { context = if (context == c) null else c }
                        }
                    }
                    LivingCompactButton(if (filter.any) "≡ Filter ·" else "≡ Filter", highlighted = filter.any) { filterOpen = true }
                }
                // ADR-038: inline Undo after ticking a task from the list
                lastDone?.let { (doneId, doneTitle) ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Done: $doneTitle", style = LivingType.small, color = look.muted, modifier = Modifier.weight(1f))
                        LivingCompactButton("Undo", highlighted = true) {
                            host.note(host.actions.bringBack(doneId))
                            lastDone = null
                            tick++
                        }
                    }
                }
                // T99 a chip narrows the list; something with no place or length still shows
                val shown = rows.filter {
                    (context == null || it.context == context || it.context == null || it.context == "anywhere") &&
                        (!quick || (it.minutes ?: 0) <= 5) && filter.keeps(it)
                }
                // ADR-038: keep a long list short behind "Show more"
                val visible = if (showAll || shown.size <= 6) shown else shown.take(6)
                if (shown.isEmpty()) LivingCard { Text(if (rows.isEmpty()) "No next actions. Sort your notes to make some." else "Nothing here for this context.", style = LivingType.body, color = look.muted) }
                visible.forEach { r ->
                    Row(
                        Modifier.fillMaxWidth().pointed(r.id)
                            // 92/2.5 thumb sideways on a row: right is done, left gives it a real place (never a snooze)
                            .thumbSwipe(
                                onRight = {
                                    host.done(TaskRow(r.id, r.title, dueMs = r.dueMs, projectId = r.projectId))
                                    lastDone = r.id to r.title
                                    tick++
                                },
                                onLeft = { choosing = r },
                            )
                            .clickable(role = Role.Button) { host.open(LivingRoute.Item(r.id)) }.hairline(look.line).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        LivingTickCircle("Mark ${r.title} done") {
                            host.done(TaskRow(r.id, r.title, dueMs = r.dueMs, projectId = r.projectId))
                            lastDone = r.id to r.title
                            tick++
                        }
                        Column(Modifier.weight(1f)) {
                            Text(r.title, style = LivingType.body, color = look.text)
                            val meta = listOfNotNull(r.project, r.minutes?.let { "$it min" }, r.energy?.let { "$it energy" }, if (r.priority >= 2) "high" else null).joinToString(" · ")
                            if (meta.isNotEmpty()) Text(meta, style = LivingType.small, color = look.muted)
                        }
                        // tapping the project tag shows that project only
                        if (r.project != null) LivingCompactButton("Project", highlighted = true) { filter = filter.copy(projectId = r.projectId) }
                    }
                }
                if (shown.size > 6) {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center) {
                        LivingCompactButton(if (showAll) "Show less" else "Show more (${shown.size - 6})") { showAll = !showAll }
                    }
                }
            }
            EngageView.WAITING -> {
                LayerTag(Layer.WAITING)
                if (waiting.isEmpty()) LivingCard { Text("Waiting on nobody.", style = LivingType.body, color = look.muted) }
                waiting.forEach { w ->
                    LivingCard(onClick = { host.open(LivingRoute.Item(w.id)) }) {
                        Text(w.title, style = LivingType.body, color = look.text)
                        val meta = listOfNotNull(w.who, w.sinceMs?.let { "since ${shortDay(it)}" }).joinToString(" · ")
                        if (meta.isNotEmpty()) Text(meta, style = LivingType.small, color = look.muted)
                        LivingButtons {
                            LivingButton("It arrived") { host.done(TaskRow(w.id, w.title)); tick++ }
                            // a reminder to you to ask; nothing is sent to anyone
                            if (w.id in nudged) Text("I will remind you tomorrow at 9.", style = LivingType.small, color = look.muted)
                            else LivingButton("Nudge") {
                                val at = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_MONTH, 1); set(java.util.Calendar.HOUR_OF_DAY, 9); set(java.util.Calendar.MINUTE, 0) }.timeInMillis
                                com.kbhatiya999.jarvis.AndroidPlatform.jarvis(appContext).agent.timedReminders.armForStep("Ask ${w.who ?: "about"}: ${w.title}", at, null, "waiting-nudge")
                                nudged = nudged + w.id
                            }
                        }
                    }
                }
            }
            EngageView.CHECKLISTS -> {
                LayerTag(Layer.CHECKLISTS)
                if (checklists.isEmpty()) LivingCard { Text("No checklists yet.", style = LivingType.body, color = look.muted) }
                checklists.forEach { c ->
                    ChecklistCard(
                        checklist = c, body = bodies[c.id] ?: c.body, loaded = loaded,
                        onToggle = { i -> host.note(host.actions.toggleChecklistLine(c.id, i)); tick++ },
                        onUncheckAll = { host.note(host.actions.uncheckAllChecklist(c.id)); tick++ },
                    )
                }
            }
        }
        }
    }
    if (filterOpen) FilterSheet(filter, rows, { filter = it }, { filterOpen = false })
    choosing?.let { r -> GtdChoicesSheet(r.id, r.title, host) { choosing = null; tick++ } }
}

private fun shortDay(ms: Long): String = java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(ms))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(filter: EngageFilter, rows: List<EngageRow>, onChange: (EngageFilter) -> Unit, onClose: () -> Unit) {
    val look = LocalLook.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = look.sheet, contentColor = look.text) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LayerTag(Layer.NEXT_ACTIONS)
            Text("Filter", style = LivingType.title, color = look.text)
            val hasTime = rows.any { it.minutes != null }
            val hasEnergy = rows.any { it.energy != null }
            if (hasTime) {
                Text("Time", style = LivingType.small, color = look.muted)
                LivingChips(listOf<Pair<Int?, String>>(null to "Any", 5 to "5 min", 15 to "15 min", 30 to "30 min", 60 to "1 h+"), { it == filter.maxMinutes }) { onChange(filter.copy(maxMinutes = it)) }
            }
            if (hasEnergy) {
                Text("Energy", style = LivingType.small, color = look.muted)
                LivingChips(listOf<Pair<String?, String>>(null to "Any", "low" to "Low", "high" to "High"), { it == filter.energy }) { onChange(filter.copy(energy = it)) }
            }
            Text("Priority", style = LivingType.small, color = look.muted)
            LivingChips(listOf(false to "Any", true to "High"), { it == filter.highOnly }) { onChange(filter.copy(highOnly = it)) }
            val projects = rows.mapNotNull { r -> r.projectId?.let { it to (r.project ?: it) } }.distinct()
            if (projects.isNotEmpty()) {
                Text("Project", style = LivingType.small, color = look.muted)
                LivingChips(listOf<Pair<String?, String>>(null to "Any") + projects.map { (id, t) -> id to t }, { it == filter.projectId }) { onChange(filter.copy(projectId = it)) }
            }
            Text("Actions without a value still show.", style = LivingType.small, color = look.muted)
            LivingButtons {
                LivingButton("Clear") { onChange(EngageFilter()) }
                LivingButton("Done", primary = true, tone = LivingTone.GO, onClick = onClose)
            }
        }
    }
}
