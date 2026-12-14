package com.kbhatiya999.jarvis.living

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.kbhatiya999.jarvis.core.memory.TrayContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel

/**
 * 87/2.4 Horizons (GTD altitude and review): the review card, H5 to H3 folded, H2 areas review, H1 projects with Focus and live Stalled,
 * then Someday. Tapping a project opens it; one with no folder can get a first note or link.
 */
@Composable
fun HorizonsPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    val stamp = LocalDataStamp.current
    var tick by remember { mutableIntStateOf(0) }
    val notes = remember(stamp, tick) { LivingV2.reads.horizonNotes() }
    val areas = remember(stamp, tick) { LivingV2.reads.areaReviews() }
    val projects = remember(stamp, tick) { LivingV2.reads.projectIndex() }
    val someday = remember(stamp) { host.reads.somedayItems() }
    var open by remember { mutableStateOf(setOf<Int>()) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var draft by remember { mutableStateOf("") }
    var addTo by remember { mutableStateOf<ProjectIndexRow?>(null) }
    // 88/2.4 one gold thread from H5 to H1: purpose, vision and goals folded, areas and projects open; Someday after the thread
    val reviewDue = remember(stamp) { host.reads.calendarDay(java.time.LocalDate.now().toString()).reviewDue != null }
    var openAreas by rememberSaveable { mutableStateOf(true) }
    var openProjects by rememberSaveable { mutableStateOf(true) }
    @Composable fun level(tag: String, name: String, on: Boolean, toggle: () -> Unit, body: @Composable () -> Unit) {
        Column(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (on) "Fold $name" else "Open $name", onClick = toggle).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(if (on) look.accent else look.sky).border(1.5.dp, look.accent, CircleShape))
                Text(tag, style = LivingType.small, color = look.muted, modifier = Modifier.padding(start = 16.dp, end = 8.dp))
                Text(name, style = LivingType.body, color = look.text)
            }
            androidx.compose.animation.AnimatedVisibility(on) { Column(Modifier.padding(start = 28.dp)) { body() } }
        }
    }
    Column(modifier.verticalScroll(rememberScrollState())) {
        LayerTag(Layer.HORIZONS)
        if (reviewDue) Text("Weekly review due · Start", style = LivingType.body, color = look.amber,
            modifier = Modifier.clickable(role = Role.Button) { host.open(LivingRoute.Review) }.padding(vertical = 12.dp))
        else Text("Weekly review", style = LivingType.body, color = look.muted, modifier = Modifier.clickable(role = Role.Button) { host.open(LivingRoute.Review) }.padding(vertical = 12.dp))
        Column(Modifier.fillMaxWidth().padding(top = 8.dp).drawBehind {
            drawLine(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(look.accent, look.accent.copy(alpha = 0.15f))), Offset(6.dp.toPx(), 12.dp.toPx()), Offset(6.dp.toPx(), size.height), 1.5.dp.toPx())
        }) {
            notes.sortedByDescending { it.level }.forEach { n ->
                val name = when (n.level) { 5 -> "Purpose"; 4 -> "Vision, 3 to 5 years"; else -> "Goals, 1 to 2 years" }
                level("H${n.level}", name, n.level in open, { open = if (n.level in open) open - n.level else open + n.level }) {
                    if (editing == n.level) {
                        LivingField(draft, { draft = it }, "Write it in your words", lines = 3)
                        LivingButtons {
                            LivingButton("Save", primary = true, tone = LivingTone.GO) { host.note(LivingV2.actions.setHorizon(n.level, draft.trim())); editing = null; tick++ }
                            LivingButton("Cancel") { editing = null }
                        }
                    } else {
                        Text(if (n.text.isBlank()) "Not written yet." else if (stealth) "Task" else n.text, style = LivingType.body, color = look.text.copy(alpha = 0.78f))
                        LivingCompactButton("Edit") { draft = n.text; editing = n.level }
                    }
                }
            }
            level("H2", "Areas · ${areas.size}", openAreas, { openAreas = !openAreas }) {
                areas.forEach { a ->
                    val when_ = a.reviewedMs?.let { "reviewed " + java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(it)) } ?: "never reviewed"
                    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { host.open(LivingRoute.Area(a.id)) }.padding(vertical = 7.dp)) {
                        Text(safe(a.title), style = LivingType.body, color = look.text)
                        Text(listOfNotNull(a.standard?.takeIf { !stealth }, when_).joinToString(" · "), style = LivingType.small, color = look.muted)
                        if (a.stalled > 0) Text("${a.stalled} stalled", style = LivingType.small, color = look.amber)
                    }
                }
            }
            val focused = projects.count { it.focus }
            level("H1", "Projects · ${projects.size} · $focused of 8 in focus", openProjects, { openProjects = !openProjects }) {
                projects.forEach { p ->
                    Row(Modifier.fillMaxWidth().pointed(p.id).clickable(role = Role.Button) { if (p.hasFolder) host.open(LivingRoute.Project(p.id)) else addTo = p }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (p.focus) "★" else "☆", color = if (p.focus) look.accent else look.muted, modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Focus") { host.note(LivingV2.actions.setFocus(p.id, !p.focus)); tick++ }.padding(6.dp))
                        Column(Modifier.weight(1f)) {
                            Text(safe(p.title), style = LivingType.body, color = look.text)
                            if (p.stalled) Text("Stalled · no next action, waiting or date", style = LivingType.small, color = look.amber)
                            else if (!stealth) p.next?.let { Text("Next: $it", style = LivingType.small, color = look.muted) }
                        }
                    }
                }
            }
        }
        LayerTag(Layer.SOMEDAY, Modifier.padding(top = 18.dp))
        if (someday.isEmpty()) Text("Nothing incubating.", style = LivingType.small, color = look.muted)
        someday.forEach { LivingRow(it.title, it.detail) { host.open(LivingRoute.Item(it.id)) } }
        LivingButtons { LivingButton("Journal") { host.open(LivingRoute.Journal) } }
    }
    addTo?.let { p ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { addTo = null },
            title = { Text(safe(p.title)) },
            text = { Column { Text("This project has no folder yet. Adding a note or link creates it."); LivingField(draft, { draft = it }, "Note, or a link https://…") } },
            confirmButton = { LivingButton("Add", primary = true, tone = LivingTone.GO) {
                val t = draft.trim(); val link = t.startsWith("http")
                if (t.isNotEmpty()) host.note(LivingV2.actions.addToFolder(p.id, t.lineSequence().first().take(80), if (link) null else t, if (link) t else null))
                draft = ""; addTo = null; tick++
            } },
            dismissButton = { LivingButton("Open project") { addTo = null; host.open(LivingRoute.Project(p.id)) } },
        )
    }
}

private enum class TrayStep { ASK, YES, NO, CONTEXT, CALENDAR, WAITING, PROJECT, TICKLER, TRASH }

/**
 * 87/3.1 In-Tray (GTD · capture and clarify), full screen: one item at a time. Actionable? switches between the Yes and No routes at any
 * time. A project needs its outcome and a first action before it leaves. The sync queue sits behind the second switch.
 */
@Composable
fun InTrayPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    var syncView by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(setOf<String>()) }
    val items = remember(stamp) { LivingV2.reads.trayItems() }
    val left = items.filter { it.id !in done }
    val contexts = remember(stamp) { LivingV2.reads.contexts() }
    var step by remember { mutableStateOf(TrayStep.ASK) }
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        LayerTag(Layer.IN_TRAY)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LivingFilterChip("Clarify", selected = !syncView) { syncView = false }
            LivingFilterChip("Waiting to sync", selected = syncView) { syncView = true }
        }
        if (syncView) { com.kbhatiya999.jarvis.QueueSheet(vm) { syncView = false }; return@Column }
        val item = left.firstOrNull()
        if (item == null) {
            LaunchedEffect(Unit) { if (items.isNotEmpty()) host.react(Cue.CELEBRATION) }
            Text("In-Tray is clear", style = LivingType.heading, color = look.text)
            Text("Everything has a place.", style = LivingType.body, color = look.muted)
            return@Column
        }
        fun route(how: Clarified) {
            host.note(LivingV2.actions.clarify(item.id, item.title, how))
            done = done + item.id; step = TrayStep.ASK; a = ""; b = ""
        }
        // 88/2.6 a thin gold line fills as the In-Tray empties; the capture floats in the dimmed stage
        val at = items.size - left.size + 1
        Text("$at of ${items.size}", style = LivingType.small, color = look.muted)
        Box(Modifier.fillMaxWidth().height(2.dp).background(look.line)) { Box(Modifier.fillMaxWidth(at / items.size.toFloat()).height(2.dp).background(look.accent)) }
        Column(Modifier.padding(top = 28.dp, bottom = 8.dp)) {
            Text(safe(item.title), style = LivingType.hero.copy(fontSize = 28.sp, lineHeight = 34.sp), color = look.text)
            item.detail?.let { Text(it, style = LivingType.small, color = look.muted, modifier = Modifier.padding(top = 8.dp)) }
        }
        TrayContextBlock(item)
        when (step) {
            TrayStep.ASK -> {
                Text("Is it actionable?", style = LivingType.title, color = look.text)
                LivingButtons { LivingButton("Yes", primary = true, tone = LivingTone.GO) { step = TrayStep.YES }; LivingButton("No") { step = TrayStep.NO } }
            }
            TrayStep.YES -> {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("YES · WHAT IS THE NEXT STEP", style = LivingType.small, color = look.accent, modifier = Modifier.weight(1f)); LivingCompactButton("Not actionable") { step = TrayStep.NO } }
                LivingButtons {
                    LivingButton("Do now · 2 min", primary = true, tone = LivingTone.GO) { route(Clarified(ClarifyRoute.DO_NOW)) }
                    LivingButton("Next action", tone = LivingTone.MOVE) { step = TrayStep.CONTEXT }
                    LivingButton("Calendar", tone = LivingTone.MOVE) { step = TrayStep.CALENDAR }
                    LivingButton("Waiting for", tone = LivingTone.MOVE) { step = TrayStep.WAITING }
                    LivingButton("Project", tone = LivingTone.MOVE) { a = item.title; step = TrayStep.PROJECT }
                }
            }
            TrayStep.NO -> {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("NO · WHERE DOES IT GO", style = LivingType.small, color = look.accent, modifier = Modifier.weight(1f)); LivingCompactButton("Actionable") { step = TrayStep.YES } }
                LivingButtons {
                    LivingButton("Someday") { route(Clarified(ClarifyRoute.SOMEDAY)) }
                    LivingButton("Defer to date", tone = LivingTone.MOVE) { step = TrayStep.TICKLER }
                    LivingButton("Trash", tone = LivingTone.DESTRUCTIVE) { step = TrayStep.TRASH }
                }
                Text("REFERENCE · FILE TO PARA", style = LivingType.small, color = look.accent)
                LivingButtons {
                    LivingButton("Project support") { route(Clarified(ClarifyRoute.REFERENCE, pillar = Pillar.PROJECTS)) }
                    LivingButton("Area") { route(Clarified(ClarifyRoute.REFERENCE, pillar = Pillar.AREAS)) }
                    LivingButton("Resource") { route(Clarified(ClarifyRoute.REFERENCE, pillar = Pillar.RESOURCES)) }
                    LivingButton("Archive") { route(Clarified(ClarifyRoute.REFERENCE, pillar = Pillar.ARCHIVE)) }
                }
            }
            TrayStep.CONTEXT -> {
                Text("Where can it be done?", style = LivingType.title, color = look.text)
                LivingButtons { contexts.forEach { c -> LivingButton(c, tone = LivingTone.MOVE) { route(Clarified(ClarifyRoute.NEXT_ACTION, context = c)) } } }
                LivingButtons { LivingButton("Back") { step = TrayStep.YES } }
            }
            TrayStep.CALENDAR -> {
                Text("When?", style = LivingType.title, color = look.text)
                DateWordsField(System.currentTimeMillis(), 9 * 60) { ms -> route(Clarified(ClarifyRoute.CALENDAR, dateMs = ms)) }
                LivingButtons { LivingButton("Back") { step = TrayStep.YES } }
            }
            TrayStep.TICKLER -> {
                Text("Bring it back on", style = LivingType.title, color = look.text)
                Text("It leaves every list until that morning, then returns here.", style = LivingType.small, color = look.muted)
                DateWordsField(System.currentTimeMillis(), 8 * 60) { ms -> route(Clarified(ClarifyRoute.TICKLER, dateMs = ms)) }
                LivingButtons { LivingButton("Back") { step = TrayStep.NO } }
            }
            TrayStep.WAITING -> {
                Text("Waiting for whom?", style = LivingType.title, color = look.text)
                LivingField(a, { a = it }, "Name")
                LivingButtons {
                    LivingButton("Save", primary = true, tone = LivingTone.GO) { if (a.isNotBlank()) route(Clarified(ClarifyRoute.WAITING, who = a.trim())) }
                    LivingButton("Back") { step = TrayStep.YES }
                }
            }
            TrayStep.PROJECT -> {
                LayerTag(Layer.PROJECT)
                Text("Desired outcome", style = LivingType.small, color = look.muted)
                LivingField(a, { a = it }, "Garage cleared and sold")
                Text("First next action", style = LivingType.small, color = look.muted)
                LivingField(b, { b = it }, "Photograph the bike")
                Text("A project needs a next action before it leaves the In-Tray.", style = LivingType.small, color = look.muted)
                LivingButtons {
                    LivingButton("Save project", primary = true, tone = LivingTone.GO) { if (a.isNotBlank() && b.isNotBlank()) route(Clarified(ClarifyRoute.PROJECT, outcome = a.trim(), firstAction = b.trim())) }
                    LivingButton("Back") { step = TrayStep.YES }
                }
            }
            TrayStep.TRASH -> {
                Text("Throw it away?", style = LivingType.title, color = look.text)
                LivingButtons {
                    LivingButton("Yes, trash", primary = true, tone = LivingTone.DESTRUCTIVE) { route(Clarified(ClarifyRoute.TRASH)) }
                    LivingButton("Keep it") { step = TrayStep.NO }
                }
            }
        }
    }
}

/**
 * 87/3.2 Weekly Review, full screen. Get Clear opens with a mind sweep (each line goes to the In-Tray) and asks for the In-Tray at zero,
 * with Continue anyway; then the review's own stages (Get Clear, Get Current, Get Creative, conclusions with evidence) follow.
 */
@Composable
fun WeeklyReviewPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    var swept by rememberSaveableBool()
    var sweep by remember { mutableStateOf("") }
    if (swept) { ReviewPane(vm, host, modifier); return }
    val tray = remember(stamp) { host.reads.inboxCount() }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LayerTag(Layer.WEEKLY_REVIEW)
        Text("1 Get Clear · mind sweep", style = LivingType.small, color = look.accent)
        Text("What else is on your mind?", style = LivingType.title, color = look.text)
        LivingField(sweep, { sweep = it }, "One thing per line. Each goes to the In-Tray.", lines = 4)
        LivingButtons {
            LivingButton("Add to In-Tray", tone = LivingTone.GO) {
                sweep.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { host.note(host.actions.capture(it)) }
                sweep = ""
            }
        }
        LivingCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (tray == 0) "In-Tray is at 0" else "In-Tray · $tray to clarify", style = LivingType.body, color = look.text, modifier = Modifier.weight(1f))
                if (tray > 0) LivingButton("Clarify") { host.open(LivingRoute.InTray) }
            }
        }
        if (tray > 0) Text("In-Tray is not at 0 yet. Clarify first, or continue anyway.", style = LivingType.small, color = look.amber)
        LivingButtons { LivingButton(if (tray > 0) "Continue anyway" else "Next step", primary = tray == 0, tone = if (tray == 0) LivingTone.GO else LivingTone.NEUTRAL) { swept = true } }
    }
}

@Composable
private fun rememberSaveableBool() = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

/**
 * 87/6.1 (issue 001) What the capture names and is attached to, folded under the card, and the AI button that summarises it from that
 * context. Navigable: tap any row to open that item (its facts and its own connections), tap again to go deeper, Back to climb out;
 * there is no depth limit. The AI button summarises whatever is open. Stealth: titles are masked and the AI button is hidden.
 */
@Composable
private fun TrayContextBlock(item: TrayItem) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    val ctx = remember(item.id, item.title) { LivingV2.reads.trayContext(item.title) }
    var open by remember(item.id) { mutableStateOf(false) }
    var trail by remember(item.id) { mutableStateOf(listOf<TrayContext.Row>()) }
    var busy by remember(item.id) { mutableStateOf(false) }
    var summary by remember(item.id) { mutableStateOf<Pair<String?, String>?>(null) }
    var failed by remember(item.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val count = ctx.mentioned.size + ctx.attached.size
    val here = trail.lastOrNull()
    val detail = remember(here?.id) { here?.let { LivingV2.reads.trayDetail(it.id) } }
    fun rowLine(r: TrayContext.Row) = buildString {
        append(r.kind).append(" · ").append(r.why)
        r.where?.let { append(" · in ").append(it) }
        r.status?.let { append(" · ").append(it) }
    }
    fun go(to: List<TrayContext.Row>) { trail = to; summary = null; failed = null }
    @Composable fun rows(list: List<TrayContext.Row>) = list.forEach { r ->
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open ${if (stealth) "item" else r.title}") { go(trail + r) }) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(safe(r.title), style = LivingType.body, color = look.text, modifier = Modifier.weight(1f)); Text("›", style = LivingType.body, color = look.accent) }
            Text(rowLine(r), style = LivingType.small, color = look.muted)
        }
    }
    LivingCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (count == 0) "Nothing attached yet" else if (open) "ATTACHED · $count" else "ATTACHED · $count  ›",
                style = LivingType.small, color = look.accent,
                modifier = Modifier.weight(1f).clickable(enabled = count > 0, role = Role.Button, onClickLabel = if (open) "Hide attached" else "Show attached") { open = !open; go(emptyList()) },
            )
            if (!stealth) LivingCompactButton(if (busy) "Thinking..." else "AI summary") {
                if (!busy) {
                    busy = true; failed = null
                    val at = here
                    scope.launch {
                        (if (at == null) LivingV2.reads.summariseTray(item.title) else LivingV2.reads.summariseItem(at.id))
                            .onSuccess { summary = at?.id to it }.onFailure { failed = it.message }
                        busy = false
                    }
                }
            }
        }
        if (open) {
            if (here == null) rows(ctx.mentioned + ctx.attached)
            else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LivingCompactButton("‹ Back") { go(trail.dropLast(1)) }
                    Text(trail.joinToString("  ›  ") { if (stealth) "Task" else it.title }, style = LivingType.small, color = look.muted, modifier = Modifier.weight(1f))
                }
                Text(safe(here.title), style = LivingType.title, color = look.text)
                Text(listOfNotNull(here.kind, here.where?.let { "in $it" }, here.status).joinToString(" · "), style = LivingType.small, color = look.muted)
                detail?.facts?.forEach { f -> Text(if (stealth) "…" else f, style = LivingType.small, color = look.text) }
                val more = detail?.connections.orEmpty()
                if (more.isEmpty()) Text("Nothing further is connected.", style = LivingType.small, color = look.muted) else { Text("CONNECTED", style = LivingType.small, color = look.accent); rows(more) }
            }
        }
        summary?.takeIf { it.first == here?.id }?.let { Text(it.second, style = LivingType.body, color = look.text); Text("AI summary from what is attached. Check it before you decide.", style = LivingType.small, color = look.muted) }
        failed?.let { Text(it, style = LivingType.small, color = look.muted) }
    }
}
