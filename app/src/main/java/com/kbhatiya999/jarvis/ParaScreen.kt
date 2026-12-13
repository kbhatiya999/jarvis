package com.kbhatiya999.jarvis

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.kbhatiya999.jarvis.core.memory.LivingDay
import com.kbhatiya999.jarvis.core.memory.ParaHealth
import com.kbhatiya999.jarvis.core.memory.ParaOutline
import com.kbhatiya999.jarvis.core.memory.ParaTree

/**
 * 31/2.2 Structure: Projects, Areas, Resources and the Archive, drawn from [ParaTree] (pure, built from the phone's catalogue and working set copies). A bottom-bar tab beside Today (31/2.4): Today is
 * what is tied to time, this is where things live. The memory health line lives here, not on Today. Only the UI kit's pieces.
 *
 * 40/1.1 It is a view and nothing else: no menus, no sheet, no queue, no undo. A change is asked of Jarvis in words and waits for Hand over on the Gemini tab (the shared `ReorgRequest` stays for voice and chat).
 * 40/1.2 The tree starts collapsed ([ParaOutline]): a heading with a count opens its rows, an Area opens to its projects, routines, goals and notes, each group opening in turn; what is open is kept with
 * `rememberSaveable`. Every item row shows its kind as a chip and, when it has one, its status (paused, forming, dropped) and a change waiting for it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ParaScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    memory.catalogue.observe()
    memory.workingSet.observe()
    memory.changes.entries.observe()
    memory.settings.live()
    val tree = memory.paraTree()
    val ws = memory.currentWorkingSet()
    val activePlugin = memory.settings.activePersonaPlugin()
    val stealth = memory.settings.stealthMode // 76/8.1
    val scrub = memory.stealthScrub()
    val uiCopy = activePlugin.uiCopy?.takeUnless { stealth }
    val areaHealth = remember(tree, ws) { memory.areaHealth() }
    var note by remember { mutableStateOf<String?>(null) }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    var openKeys by rememberSaveable { mutableStateOf("") }
    val open = ParaOutline.parse(openKeys)
    fun toggle(key: String) { openKeys = ParaOutline.format(ParaOutline.toggle(ParaOutline.parse(openKeys), key)) }
    val anchors = remember { HashMap<String, BringIntoViewRequester>() }
    fun anchor(id: String) = anchors.getOrPut(id) { BringIntoViewRequester() }
    val focus = vm.paraFocus
    // 40/1.2 a link from Today opens what hides the row first, then scrolls to it
    LaunchedEffect(focus, tree.counts.rows, tree.projects.size) {
        if (focus != null && tree.counts.rows > 0) {
            openKeys = ParaOutline.format(ParaOutline.parse(openKeys) + ParaOutline.reveal(tree, focus))
            kotlinx.coroutines.delay(250); anchors[focus]?.bringIntoView(); vm.paraFocus = null
        }
    }

    Page("Structure", null, action = {
        AppButton("Read", ButtonKind.Text) { note = "Reading…"; scope.launchQuiet { memory.refreshCatalogueIfStale(force = true); memory.refreshWorkingSet(); note = "Updated." } }
        PersonaTopBarBadge(vm, "para")
        SkillTopBarPill(vm)
        SettingsGearButton(settingsGearBadge(vm)) { vm.open("settings", "para") }
    }) {
        if (uiCopy != null && activePlugin.id != com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.DEFAULT_ID) {
            Block("${activePlugin.badgeLabel ?: activePlugin.displayName} · Structure") {
                Hint("${uiCopy.projectsHeader ?: "Projects"} · ${uiCopy.areasHeader ?: "Areas"} · ${uiCopy.resourcesHeader ?: "Resources"}")
            }
        }
        // 41/5.2 Keep PARA folders right at the top; only show Memory card at top for read status or empty state.
        if (note != null || tree.isEmpty) Block("Structure") {
            note?.let { Hint(scrub(it)) }
            if (tree.isEmpty) Hint("Nothing read yet: tap Read above.")
        }
        if (tree.isEmpty) return@Page

        // Plan 66 (66/1.2): Horizon 2 Areas of Focus (strictly official PARA/GTD facts, read-only).
        if (areaHealth.areas.isNotEmpty()) {
            Block(uiCopy?.areasHeader ?: "Horizon 2 · Areas of Focus") {
                Hint("${tree.health.activeProjects}/${ParaHealth.ACTIVE_PROJECT_CAP} Active Projects · ${areaHealth.areas.size} Areas (${areaHealth.areasWithoutProjectsOrChecklists} with 0 Projects & 0 Checklists · ${areaHealth.totalStalledProjects} Stalled Projects)")
                areaHealth.areas.forEachIndexed { idx, area ->
                    val title = if (area.visibility == "normal") memory.maskedTitle(area.title) else "Private Area"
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
                        title = title,
                        subtitle = sub,
                        onClick = if (area.visibility == "normal") ({ vm.openItem(area.id, "para") }) else null,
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
                                    scope.launchQuiet {
                                        note = memory.markAreaReviewed(area.id, "para").text
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }

        // Step 8.4 Pure 4 PARA buckets only (Projects, Areas, Resources, Archive).
        for (h in ParaOutline.top(tree)) {
            val rows = mutableListOf<RowFn>()
            fun head(x: ParaOutline.Heading, level: Int, anchorId: String? = null) {
                rows += { last -> HeadingRow(x, ParaOutline.isOpen(open, x.key), level, last, anchorId?.let { anchor(it) }) { toggle(x.key) } }
            }
            fun item(title: String, line: String?, kind: String?, status: String?, id: String?, level: Int, itemId: String? = id) {
                rows += { last ->
                    ItemRow(
                        memory.maskedTitle(title),
                        line?.let(scrub),
                        kind,
                        status,
                        null,
                        level,
                        last,
                        id?.let { anchor(it) },
                        onClick = itemId?.takeIf { it.isNotBlank() }?.let { target -> { vm.openItem(target, "para") } },
                    )
                }
            }
            fun none(text: String, level: Int) { rows += { _ -> IndentedNote(text, level) } }
            val titled = when (h.key) {
                ParaOutline.PROJECTS -> uiCopy?.projectsHeader?.let { h.copy(title = "$it (${h.title})") } ?: h
                ParaOutline.AREAS -> uiCopy?.areasHeader?.let { h.copy(title = "$it (${h.title})") } ?: h
                ParaOutline.RESOURCES -> uiCopy?.resourcesHeader?.let { h.copy(title = "$it (${h.title})") } ?: h
                else -> h
            }
            head(titled, 0, if (h.key == ParaOutline.ARCHIVE) ParaOutline.ARCHIVE else null)
            if (h.key == ParaOutline.ARCHIVE) none(ParaOutline.ARCHIVE_NOTE, 0)
            if (ParaOutline.isOpen(open, h.key)) when (h.key) {
                ParaOutline.PROJECTS -> {
                    if (tree.projects.isEmpty()) none("No projects.", 1)
                    tree.projects.forEach { p -> item(p.title, projectLine(p, clock::describe, stealth), "Project", ParaOutline.statusLabel(p.status, p.paused), p.id, 1) }
                }
                ParaOutline.AREAS -> tree.areas.forEach { a ->
                    head(ParaOutline.Heading(ParaOutline.areaKey(a.id), memory.maskedTitle(a.title), ParaOutline.areaCount(a)), 1, a.id)
                    if (ParaOutline.isOpen(open, ParaOutline.areaKey(a.id))) {
                        val groups = ParaOutline.areaGroups(a)
                        if (groups.isEmpty()) none("Nothing in it yet.", 2)
                        for (g in ParaOutline.AreaGroup.entries) {
                            val gh = groups.firstOrNull { it.key == ParaOutline.areaGroupKey(a.id, g) } ?: continue
                            head(gh, 2)
                            if (!ParaOutline.isOpen(open, gh.key)) continue
                            when (g) {
                                ParaOutline.AreaGroup.PROJECTS -> a.projects.forEach { p -> item(p.title, projectLine(p, clock::describe, stealth), "Project", ParaOutline.statusLabel(p.status, p.paused), p.id, 3) }
                                ParaOutline.AreaGroup.ROUTINES -> a.routines.forEach { r ->
                                    val slotLine = r.slots.firstOrNull()?.let { s ->
                                        val start = s.startMs
                                        if (start != null) {
                                            "today ${clock.describe(start)}" + (s.endMs?.takeIf { e -> e > start }?.let { "–${memory.hhmmOf(it)}" } ?: "")
                                        } else {
                                            "today, any time"
                                        }
                                    }
                                    val line = if (slotLine != null) {
                                        listOfNotNull(codeTag(r.row.code, r.row.id), slotLine).joinToString(" · ")
                                    } else {
                                        rowLine(r.row, clock::describe, memory::hhmmOf)
                                    }
                                    item(
                                        r.row.title,
                                        line,
                                        r.row.kind, ParaOutline.statusLabel(r.row.status), r.row.id, 3,
                                    )
                                }
                                else -> ParaOutline.areaRows(a, g).forEach { r -> item(r.title, rowLine(r, clock::describe, memory::hhmmOf), r.kind, ParaOutline.statusLabel(r.status), r.id, 3) }
                            }
                        }
                    }
                }
                ParaOutline.RESOURCES -> {
                    if (tree.resources.isEmpty()) none("Nothing here: every interest is an Area.", 1)
                    tree.resources.forEach { r -> item(r.title, rowLine(r, clock::describe, memory::hhmmOf), r.kind, ParaOutline.statusLabel(r.status), r.id, 1) }
                }
                ParaOutline.ARCHIVE -> {
                    if (tree.archive.total == 0) none("Nothing archived.", 1)
                    ParaOutline.archiveGroups(tree.archive).forEach { g ->
                        head(g, 1)
                        if (ParaOutline.isOpen(open, g.key)) {
                            val all = ParaOutline.archiveRows(tree.archive, g.title)
                            all.take(ARCHIVE_ROWS).forEach { r -> item(r.title, rowLine(r, clock::describe, memory::hhmmOf), r.kind, ParaOutline.statusLabel(r.status), null, 2, itemId = r.id) }
                            if (all.size > ARCHIVE_ROWS) none("and ${all.size - ARCHIVE_ROWS} more", 2)
                        }
                    }
                }
            }
            Group { rows.forEachIndexed { i, r -> r(i == rows.lastIndex) } }
        }
    }
}

private const val ARCHIVE_ROWS = 50

private typealias RowFn = @Composable (Boolean) -> Unit

/** 40/1.2 A heading: ▸ or ▾, its title and its count, indented by level; a tap opens or closes it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HeadingRow(h: ParaOutline.Heading, open: Boolean, level: Int, last: Boolean, anchor: BringIntoViewRequester?, onToggle: () -> Unit) {
    Box(Modifier.padding(start = (level * 16).dp).let { if (anchor != null) it.bringIntoViewRequester(anchor) else it }.clickable(onClick = onToggle)) {
        PrefRow("${ParaOutline.marker(open)} ${h.title}", null, last = last, trailing = { Chip("${h.count}", ChipKind.Neutral) })
    }
}

/** 40/1.2 An item: its title and line, its kind as a chip, and its status (paused, forming, dropped). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(title: String, line: String?, kind: String?, status: String?, pendingOp: String?, level: Int, last: Boolean, anchor: BringIntoViewRequester?, onClick: (() -> Unit)? = null) {
    Box(Modifier.padding(start = (level * 16).dp).let { if (anchor != null) it.bringIntoViewRequester(anchor) else it }) {
        PrefRow(title, line, onClick = onClick, last = last, trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                kind?.let { Chip(it, ChipKind.Neutral) }
                status?.let { Chip(it, ChipKind.Warn) }
            }
        })
    }
}

@Composable
private fun IndentedNote(text: String, level: Int, color: Color = Ui.Muted) = Box(Modifier.padding(start = (level * 16).dp)) { GroupNote(text, color) }

private fun projectLine(p: ParaTree.Project, describe: (Long) -> String, stealth: Boolean): String? = listOfNotNull(
    codeTag(p.code, p.id),
    p.areaTitle?.takeUnless { stealth },
    p.dueMs?.let { if (p.hard) "Due ${describe(it)} (firm)" else "Target ${describe(it)}" },
    p.nudgeMs?.let { "Nudge: ${describe(it)}" },
    p.next?.title?.let { "next: ${com.kbhatiya999.jarvis.core.memory.StealthMask.title(it, stealth)}" },
    "paused".takeIf { p.paused },
).joinToString(" · ").ifBlank { null }

private fun rowLine(
    r: ParaTree.Row,
    describe: (Long) -> String,
    hhmm: (Long) -> String,
): String? {
    val code = codeTag(r.code, r.id)
    return when (r.kind) {
        "Appointment" -> listOfNotNull(
            code,
            r.startsMs?.let { s ->
                describe(s) + (r.endsMs?.takeIf { e -> e > s }?.let { e -> "–${hhmm(e)}" } ?: "")
            },
        ).joinToString(" · ").ifBlank { null }
        "Routine" -> listOfNotNull(
            code,
            r.winStart?.let { ws ->
                r.winEnd?.takeIf { we -> we > ws }?.let { we ->
                    "${LivingDay.hhmm(ws.toInt())}–${LivingDay.hhmm(we.toInt())}"
                } ?: LivingDay.hhmm(ws.toInt())
            } ?: r.timeAnchor,
            r.nudgeMs?.let { "Nudge: ${describe(it)}" },
        ).joinToString(" · ").ifBlank { null }
        else -> listOfNotNull(
            code,
            r.dueMs?.let { if (r.hard) "Due ${describe(it)} (firm)" else "Target ${describe(it)}" },
            r.nudgeMs?.let { "Nudge: ${describe(it)}" },
        ).joinToString(" · ").ifBlank { null }
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchQuiet(block: suspend () -> Unit) {
    launch { try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* the screen shows what it has */ } }
}
