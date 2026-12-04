package com.kbhatiya999.jarvis

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.kbhatiya999.jarvis.core.memory.ContractCheck
import com.kbhatiya999.jarvis.core.memory.Goals
import com.kbhatiya999.jarvis.core.memory.Ladder
import com.kbhatiya999.jarvis.core.memory.ParaTree
import com.kbhatiya999.jarvis.core.memory.ReorgRequest

/**
 * 31/2.2 Structure: Projects, Areas, Resources and the Archive, drawn from [ParaTree] (pure, built from the phone's catalogue and working set copies). A bottom-bar tab beside Today (31/2.4): Today is
 * what is tied to time, this is where things live. Every row has one menu (Rename, Move to, Pause, Convert to, Terminate or Retire); a choice builds the exact request ([ReorgRequest], shown as a preview) and
 * sends it to Gemini through the inbox (31/2.3), and the item leaves the lists here at once and waits under "Waiting for Gemini". The memory health line lives here, not on Today. Only the UI kit's pieces.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun ParaScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    memory.catalogue.observe()
    memory.workingSet.observe()
    memory.changes.entries.observe()
    memory.settings.live()
    memory.reorgSheet.observe()
    val tree = memory.paraTree()
    val ws = memory.currentWorkingSet()
    var draft by remember { mutableStateOf<Draft?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val anchors = remember { HashMap<String, BringIntoViewRequester>() }
    fun anchor(id: String) = anchors.getOrPut(id) { BringIntoViewRequester() }
    val focus = vm.paraFocus
    // 31/5.5 a voice or typed "terminate the garden project" opens the same sheet with the op chosen; nothing is sent until the person taps Send to Gemini
    memory.reorgSheet.value?.let { s ->
        ParaTree.Action.entries.firstOrNull { it.op == s.op }?.let { a -> draft = Draft(a, s.target, s.arg, s.arg.title ?: s.target.title) }
        memory.reorgSheetHandled(s)
    }
    LaunchedEffect(focus, tree.counts.rows, tree.projects.size) {
        if (focus != null && tree.counts.rows > 0) { kotlinx.coroutines.delay(150); anchors[focus]?.bringIntoView(); vm.paraFocus = null }
    }

    Page("Structure", null, action = {
        AppButton("Plan ahead", ButtonKind.Open) { vm.open("plan", "para") }
        AppButton("Read again", ButtonKind.Text) { note = "Reading…"; scope.launchQuiet { memory.refreshCatalogueIfStale(force = true); memory.refreshWorkingSet(); note = "Read just now." } }
    }) {
        draft?.let { d -> DraftSheet(vm, d, tree, { draft = it }, { note = it; draft = null }) }

        // 31/2.4 the memory health line moved here from Today (31/1.1: the kind checks are in it); 37/2.3 with what the last read said, in one block
        if (note != null || ws?.contract != null || tree.isEmpty) Block("Memory") {
            note?.let { Hint(it) }
            ws?.contract?.let { Hint(ContractCheck.line(it, ws.geminiBy)) }
            if (tree.isEmpty) Hint("Nothing read yet: the structure is built from your memory's titles. Tap Read again.")
        }
        if (tree.isEmpty) return@Page

        // 31/6.1 the goal ladder: six rungs, one line each, from what exists (Direction first, Today last)
        if (tree.goals.isEmpty()) Group("Goals ladder") { PrefRow("Today", "What is tied to time: the brief, what needs you, what is due, today's routines", onClick = { vm.go("today") }, last = true) }
        else Group("Goals ladder") {
            tree.goals.forEachIndexed { i, r ->
                PrefRow(r.title, listOfNotNull(r.summary, r.fraction?.let { textBar(it) }).joinToString("  "), onClick = when (r.opens) { Ladder.Opens.TODAY -> ({ vm.go("today") }); Ladder.Opens.PLAN -> ({ vm.open("plan", "para") }); else -> null }, last = i == tree.goals.lastIndex)
            }
        }

        if (tree.waiting.isNotEmpty()) {
            Group("Queued") { tree.waiting.forEachIndexed { i, w -> PrefRow(w.title, "${w.what} (${w.kind.lowercase()}): hidden here until it is applied", last = i == tree.waiting.lastIndex) } }
        }

        // 31/5.4 what was applied in the last 30 days, each once, with the way back
        val undo = memory.undoable()
        if (undo.isNotEmpty()) {
            Group("Recent changes you can undo") {
                undo.take(6).forEachIndexed { i, o ->
                    PrefRow(o.label, clock.describe(o.change.at), last = i == minOf(undo.size, 6) - 1) {
                        AppButton("Undo", ButtonKind.Text) { draft = Draft(ParaTree.Action.UNDO, ReorgRequest.Target(o.change.target.id.orEmpty(), o.change.target.title, o.change.target.kind), ReorgRequest.Arg(group = o.change.id)) }
                    }
                }
            }
        }

        // 31/6.2 and 6.3 the stored goals (Season, Year, Direction): progress, pace, what they advance; reorganised through the same sheet (a Goal is never a want)
        if (tree.goalRows.isNotEmpty()) {
            Group("Goals (${tree.goalRows.size})") {
                tree.goalRows.forEachIndexed { i, g ->
                    Box(Modifier.bringIntoViewRequester(anchor(g.id))) {
                        PrefRow(
                            g.title,
                            listOfNotNull(g.level, g.progress.ifBlank { null }, g.fraction?.let { textBar(it) }, g.pace.ifBlank { null }, g.targetMs?.let { "by ${clock.describe(it)}" }, g.parentTitle?.let { "advances $it" },
                                "paused".takeIf { g.paused }, "private".takeIf { g.visibility != "normal" }).joinToString(" · "),
                            last = i == tree.goalRows.lastIndex,
                        ) {
                            RowMenu(listOf(ParaTree.Action.RENAME, ParaTree.Action.MOVE, ParaTree.Action.REPARENT, ParaTree.Action.ACHIEVE, ParaTree.Action.TERMINATE), ReorgRequest.Target(g.id, g.title, "Goal")) { draft = it }
                        }
                    }
                }
                Goals.CAPS.forEach { (rung, _) -> Goals.capLine(rung, tree.goalRows.count { it.rung == rung })?.let { GroupNote(it) } }
            }
        }

        if (tree.projects.isEmpty()) Block("Projects (0)") { Hint("No projects.") }
        else Group("Projects (${tree.projects.size})") {
            tree.projects.forEachIndexed { i, p ->
                Box(Modifier.bringIntoViewRequester(anchor(p.id))) {
                    PrefRow(p.title, projectLine(p, clock::describe), last = i == tree.projects.lastIndex) {
                        RowMenu(listOf(ParaTree.Action.RENAME, ParaTree.Action.MOVE, if (p.paused) ParaTree.Action.RESUME else ParaTree.Action.PAUSE, ParaTree.Action.CONVERT, ParaTree.Action.TERMINATE), ReorgRequest.Target(p.id, p.title, "Project")) { draft = it }
                    }
                }
            }
        }

        Group("Areas (${tree.areas.size})") {
            tree.areas.forEachIndexed { i, a ->
                Box(Modifier.bringIntoViewRequester(anchor(a.id))) {
                    PrefRow(
                        a.title,
                        listOfNotNull("${a.items} items", "${a.projects.size} projects".takeIf { a.projects.isNotEmpty() }, "${a.routineCount} routines".takeIf { a.routineCount > 0 },
                            "today: ${a.todaySlots.size} slot${if (a.todaySlots.size == 1) "" else "s"}".takeIf { a.todaySlots.isNotEmpty() }).joinToString(" · "),
                        last = i == tree.areas.lastIndex,
                    ) {
                        // An area with anything alive in it is never ended without a place for what is in it (31 design): Rename and Merge into another area until it is empty (31/5.2).
                        RowMenu(if (a.items + a.projects.size == 0) listOf(ParaTree.Action.RENAME, ParaTree.Action.TERMINATE) else listOf(ParaTree.Action.RENAME, ParaTree.Action.MERGE_AREA), ReorgRequest.Target(a.id, a.title, "Area")) { draft = it }
                    }
                }
                a.routines.forEach { r ->
                    Box(Modifier.bringIntoViewRequester(anchor(r.row.id))) {
                        PrefRow(
                            "   ${r.row.title}",
                            listOfNotNull(r.slots.firstOrNull()?.let { s -> if (s.startMs != null) "today ${clock.describe(s.startMs!!)}" else "today, any time" }, r.row.badges.joinToString(", ") { it.label }.ifBlank { null }).joinToString(" · ").ifBlank { null },
                            last = i == tree.areas.lastIndex && r === a.routines.last(),
                        ) {
                            RowMenu(listOf(ParaTree.Action.RENAME, ParaTree.Action.MOVE, ParaTree.Action.PAUSE, ParaTree.Action.CONVERT, ParaTree.Action.RETIRE), ReorgRequest.Target(r.row.id, r.row.title, "Routine")) { draft = it }
                        }
                    }
                }
            }
        }

        // 31/2.4 the long list of deadlines that are not due today lives here, not on Today
        val endOfToday = clock.parseLocal("${clock.localDate(clock.now())}T23:59") ?: Long.MAX_VALUE
        val later = ws?.deadlines.orEmpty().filter { (it.dueMs ?: Long.MAX_VALUE) > endOfToday }
        if (later.isNotEmpty()) {
            Group("Coming up") { later.forEachIndexed { i, d -> PrefRow(d.title, listOfNotNull(d.dueMs?.let { "due ${clock.describe(it)}" }, "hard".takeIf { d.hard }).joinToString(" · "), last = i == later.lastIndex) } }
        }

        if (tree.flagged.isNotEmpty()) {
            Group("Needs a home or a look (${tree.flagged.size})") {
                tree.flagged.forEachIndexed { i, f ->
                    Box(Modifier.bringIntoViewRequester(anchor(f.row.id))) {
                        PrefRow(f.row.title, (listOf(f.row.kind) + f.row.badges.map { it.label }).joinToString(" · "), last = i == tree.flagged.lastIndex) {
                            RowMenu(listOf(ParaTree.Action.RENAME, ParaTree.Action.MOVE, ParaTree.Action.CONVERT, ParaTree.Action.TERMINATE), ReorgRequest.Target(f.row.id, f.row.title, f.row.kind)) { draft = it }
                        }
                    }
                }
            }
        }

        if (tree.resources.isEmpty()) Block("Resources (0)") { Hint("Nothing here: every interest is an Area.") }
        else Group("Resources (${tree.resources.size})") { tree.resources.forEachIndexed { i, r -> PrefRow(r.title, null, last = i == tree.resources.lastIndex) } }

        Box(Modifier.bringIntoViewRequester(anchor("archive"))) {
            Group {
                PrefRow(
                    "Archive (${tree.archive.total})",
                    tree.archive.byKind.entries.sortedByDescending { it.value }.joinToString(" · ") { "${it.value} ${it.key.lowercase()}" }.ifBlank { "Nothing archived" }, last = true,
                )
                GroupNote(tree.counts.line().substringBefore(", kinds"))
            }
        }
    }
}

/** Ten cells in text for a fraction of a goal (a full bar is 100%). */
private fun textBar(f: Double): String { val n = (f.coerceIn(0.0, 1.0) * 10).toInt(); return "▰".repeat(n) + "▱".repeat(10 - n) }

private fun projectLine(p: ParaTree.Project, describe: (Long) -> String): String = listOfNotNull(
    p.dueMs?.let { "due ${describe(it)}" + if (p.hard) ", hard" else "" } ?: "no date",
    "urgency ${p.urgency}".takeIf { p.urgency > 0 },
    p.next?.let { n -> "next: " + listOfNotNull(n.title, n.atMs?.let(describe)).joinToString(", ").ifBlank { "planned" } } ?: "no next step",
    p.progress.text(),
    "paused".takeIf { p.paused },
    p.badges.map { it.label }.filter { it != ParaTree.Badge.PROJECT_NO_DATE.label && it != ParaTree.Badge.PROJECT_NO_TASK.label }.joinToString(", ").ifBlank { null },
).joinToString(" · ")

/** What the sheet is collecting for one request: the op, the item, and the arguments the op needs so far. */
internal data class Draft(val action: ParaTree.Action, val target: ReorgRequest.Target, val arg: ReorgRequest.Arg = ReorgRequest.Arg(), val askedTitle: String = target.title)

@Composable
private fun RowMenu(actions: List<ParaTree.Action>, target: ReorgRequest.Target, open: (Draft) -> Unit) {
    OverflowMenu { close -> actions.forEach { a -> MenuItem(a.label + if (a == ParaTree.Action.TERMINATE || a == ParaTree.Action.RETIRE || a == ParaTree.Action.MERGE_AREA || a == ParaTree.Action.ACHIEVE) "…" else "") { close(); open(Draft(a, target)) } } }
}

/** The sheet at the top of the screen: asks for what the op needs (a title, a home, a kind, a date), then shows the exact request and what it would touch, and sends it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DraftSheet(vm: JarvisViewModel, d: Draft, tree: ParaTree.Tree, update: (Draft?) -> Unit, done: (String) -> Unit) {
    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val op = d.action.op
    Block("${d.action.label} “${d.target.title}”", tone = CardTone.Highlight) {
        var ready = true
        when (op) {
            ReorgRequest.Op.RENAME -> {
                OutlinedTextField(d.askedTitle, { update(d.copy(askedTitle = it, arg = ReorgRequest.Arg(title = it))) }, label = { Text("New name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                ready = d.arg.title?.isNotBlank() == true && d.arg.title != d.target.title
            }
            ReorgRequest.Op.MOVE -> {
                Hint("Move to which area?")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    tree.areas.filter { it.id != d.target.id }.forEach { a -> ChoiceChip(a.title, d.arg.toId == a.id) { update(d.copy(arg = ReorgRequest.Arg(toId = a.id, toTitle = a.title))) } }
                }
                ready = d.arg.toId != null
            }
            ReorgRequest.Op.MERGE_AREA -> {
                Hint("Merge into which area? Everything in it moves there, then it is archived (kept).")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    tree.areas.filter { it.id != d.target.id }.forEach { a -> ChoiceChip(a.title, d.arg.toId == a.id) { update(d.copy(arg = ReorgRequest.Arg(toId = a.id, toTitle = a.title))) } }
                }
                ready = d.arg.toId != null
            }
            ReorgRequest.Op.REPARENT -> {
                Hint("Advances which goal? (a goal advances at most one; a loop is refused)")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    tree.goalRows.filter { it.id != d.target.id }.forEach { g -> ChoiceChip(g.title, d.arg.toId == g.id) { update(d.copy(arg = ReorgRequest.Arg(toId = g.id, toTitle = g.title))) } }
                }
                ready = d.arg.toId != null
            }
            ReorgRequest.Op.PAUSE -> {
                Hint("Pause until:")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReorgRequest.dateChoices(clock, ReorgRequest.PAUSE_DAYS).forEach { c -> ChoiceChip(c.label, d.arg.atMs == c.atMs) { update(d.copy(arg = ReorgRequest.Arg(atMs = c.atMs))) } }
                }
                ready = d.arg.atMs != null
            }
            ReorgRequest.Op.CONVERT -> {
                Hint("Convert to:")
                val kinds = when (d.target.kind) { "Routine" -> listOf("Task"); "Project" -> listOf("Task"); "Task" -> listOf("Project"); else -> emptyList() }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { kinds.forEach { k -> ChoiceChip(k, d.arg.toKind == k) { update(d.copy(arg = ReorgRequest.Arg(toKind = k))) } } }
                if (kinds.isEmpty()) Hint("A ${d.target.kind.lowercase()} cannot be converted from here.")
                ready = d.arg.toKind != null
            }
            else -> {}
        }
        if (ready && op != null) {
            val p = runCatching { memory.reorgPreview(op, d.target, d.arg) }.getOrNull()
            if (p != null) {
                p.touches.forEach { Hint("• $it", Ui.Text) }
                p.notChanged.forEach { Hint("Not changed: $it") }
                Hint(p.limits)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("Queue", if (op == ReorgRequest.Op.TERMINATE || op == ReorgRequest.Op.RETIRE || op == ReorgRequest.Op.MERGE_AREA) ButtonKind.Danger else ButtonKind.Done) { done(memory.askGeminiToReorganise(p)) }
                    AppButton("Cancel", ButtonKind.Text) { update(null) }
                }
                return@Block
            }
        }
        AppButton("Cancel", ButtonKind.Text) { update(null) }
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchQuiet(block: suspend () -> Unit) {
    launch { try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* the screen shows what it has */ } }
}
