package com.kbhatiya999.jarvis.living

import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.border
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import com.kbhatiya999.jarvis.KeptWordsBox
import com.kbhatiya999.jarvis.domain.KeptWords
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.kbhatiya999.jarvis.core.memory.TrayContext
import com.kbhatiya999.jarvis.domain.HardRules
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
    val stamp = LocalDataStamp.current
    var tick by remember { mutableIntStateOf(0) }
    val notes = remember(stamp, tick) { LivingV2.reads.horizonNotes() }
    val areas = remember(stamp, tick) { LivingV2.reads.areaReviews() }
    val projects = remember(stamp, tick) { LivingV2.reads.projectIndex() }
    val someday = remember(stamp, tick) { host.reads.somedayItems() }
    var open by remember { mutableStateOf(setOf<Int>()) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var draft by remember { mutableStateOf("") }
    var addTo by remember { mutableStateOf<ProjectIndexRow?>(null) }
    // 89/1.5 one list, top to bottom: the review, H5 to H1 as rows that open in place, then Someday
    val reviewDue = remember(stamp) { host.reads.calendarDay(java.time.LocalDate.now().toString()).reviewDue }
    var openAreas by rememberSaveable { mutableStateOf(true) }
    var openProjects by rememberSaveable { mutableStateOf(true) }
    var openSomeday by rememberSaveable { mutableStateOf(false) }
    // 92/2.1 a level asked for from ring 3 ("H5" … "H1"): that level opens and the others fold, so it is the one in view
    val ask = LocalPageAsk.current
    LaunchedEffect(ask?.id) {
        val a = ask ?: return@LaunchedEffect
        val n = a.name.removePrefix("H").toIntOrNull() ?: return@LaunchedEffect
        a.done()
        open = if (n >= 3) setOf(n) else emptySet(); openAreas = n == 2; openProjects = n == 1; openSomeday = false
    }
    @Composable fun section(name: String, on: Boolean, toggle: () -> Unit, body: @Composable () -> Unit) {
        Column(Modifier.fillMaxWidth().hairline(look.line)) {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (on) "Fold $name" else "Open $name", onClick = toggle).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = LivingType.body.copy(fontWeight = FontWeight.Medium), color = look.text, modifier = Modifier.weight(1f))
                Text(if (on) "⌄" else "+", style = LivingType.body, color = look.muted)
            }
            if (on) Column(Modifier.padding(start = 14.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { body() }
        }
    }
    Column(modifier.verticalScroll(rememberScrollState())) {
        LivingCard(onClick = { host.open(LivingRoute.Review) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Weekly Review", style = LivingType.body.copy(fontWeight = FontWeight.Medium), color = look.text)
                    Text(if (reviewDue != null) "Due" else "Keeps every list true", style = LivingType.small, color = if (reviewDue != null) look.amber else look.muted)
                }
                LivingButton("Start", primary = true, tone = LivingTone.GO) { host.open(LivingRoute.Review) }
            }
        }
        Spacer(Modifier.height(6.dp))
        notes.sortedByDescending { it.level }.forEach { n ->
            val name = when (n.level) { 5 -> "H5 · Purpose"; 4 -> "H4 · Vision (3–5y)"; else -> "H3 · Goals (1–2y)" }
            section(name, n.level in open, { open = if (n.level in open) open - n.level else open + n.level }) {
                if (editing == n.level) {
                    LivingField(draft, { draft = it }, "Write it in your words", lines = 3)
                    LivingButtons {
                        LivingButton("Save", primary = true, tone = LivingTone.GO) { host.note(LivingV2.actions.setHorizon(n.level, draft.trim())); editing = null; tick++ }
                        LivingButton("Cancel") { editing = null }
                    }
                } else {
                    Text(if (n.text.isBlank()) "Not written yet." else n.text, style = LivingType.body, color = look.muted)
                    LivingCompactButton("Edit") { draft = n.text; editing = n.level }
                }
            }
        }
        section("H2 · Areas of Focus", openAreas, { openAreas = !openAreas }) {
            areas.forEach { a ->
                val when_ = a.reviewedMs?.let { "reviewed " + java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(it)) } ?: "never reviewed"
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { host.open(LivingRoute.Area(a.id)) }) {
                    Text(a.title, style = LivingType.body, color = look.text)
                    Text("${a.stalled} stalled · $when_", style = LivingType.small, color = look.muted)
                }
            }
        }
        val focused = projects.count { it.focus }
        section("H1 · Projects · $focused of 8 Focused", openProjects, { openProjects = !openProjects }) {
            projects.forEach { p ->
                Row(Modifier.fillMaxWidth().pointed(p.id).clickable(role = Role.Button) { if (p.hasFolder) host.open(LivingRoute.Project(p.id)) else addTo = p },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (p.focus) "★" else "☆", color = if (p.focus) look.amber else look.muted, modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Focus") { host.note(LivingV2.actions.setFocus(p.id, !p.focus)); tick++ }.padding(4.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title, style = LivingType.body, color = look.text)
                        if (!p.stalled) p.next?.let { Text("Next: $it", style = LivingType.small, color = look.muted) }
                    }
                    if (p.stalled) Text("No next step · ${HardRules.STALLED_REASON}", style = LivingType.small, color = look.amber,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(look.amber.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp))
                }
            }
        }
        section("Maybe later", openSomeday, { openSomeday = !openSomeday }) {
            if (someday.isEmpty()) Text("Nothing incubating.", style = LivingType.small, color = look.muted)
            someday.forEach { s ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(s.title, style = LivingType.body, color = look.text, modifier = Modifier.weight(1f).clickable(role = Role.Button) { host.open(LivingRoute.Item(s.id)) })
                    LivingCompactButton("Drop") {
                        host.note(host.actions.drop(s.id))
                        tick++
                    }
                }
            }
            LivingCompactButton("Journal") { host.open(LivingRoute.Journal) }
        }
    }
    addTo?.let { p ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { addTo = null },
            title = { Text(p.title) },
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

private enum class TrayStep { ASK, YES, NO, CONTEXT, CALENDAR, WAITING, PROJECT, TICKLER, TRASH, REFERENCE }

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
    var skipped by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        LayerTag(Layer.IN_TRAY)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LivingFilterChip("Sort", selected = !syncView) { syncView = false }
            LivingFilterChip("Waiting to sync", selected = syncView) { syncView = true }
        }
        if (syncView) { com.kbhatiya999.jarvis.QueueSheet(vm) { syncView = false }; return@Column }
        val item = left.firstOrNull()
        if (item == null) {
            LaunchedEffect(Unit) { if (items.isNotEmpty()) host.react(Cue.CELEBRATION) }
            Text("All sorted", style = LivingType.heading, color = look.text)
            Text(if (skipped == 0) "Everything has a place." else "You skipped $skipped. They are still here next time.", style = LivingType.body, color = look.muted)
            return@Column
        }
        fun route(how: Clarified) {
            host.note(LivingV2.actions.clarify(item.id, item.title, how))
            done = done + item.id; step = TrayStep.ASK; a = ""; b = ""
        }
        // 148/1.1 a sentence kept from a coach talk: it is on this phone only, so it is not sent for context or a summary
        if (item.id.startsWith(KeptWords.ID_PREFIX)) {
            KeptWordCard(item, left.size, host, onSkip = { done = done + item.id; skipped++ }, onDecided = { done = done + item.id })
            return@Column
        }
        Text("${items.size - left.size + 1} of ${items.size}", style = LivingType.small, color = look.muted)
        LivingCard { Text(item.title, style = LivingType.title, color = look.text, modifier = Modifier.padding(vertical = 10.dp)); item.detail?.let { Text(it, style = LivingType.small, color = look.muted) } }
        TrayContextBlock(item)
        // 92/2.2 forward only: the orb's sideways does nothing here (no skipping, no going back to an earlier item); down steps out of a
        // sub-step (When?, Where?, Waiting for whom?) to the choices, and only from the choices leaves the In-Tray
        OrbAnswers(along = { _, _ -> null }, back = { when {
            step in setOf(TrayStep.ASK, TrayStep.YES, TrayStep.NO) -> false
            else -> { step = TrayStep.ASK; true }
        } })
        // 89/1.6 Monolith clarify: an Actionable / Not actionable switch, then every way out as an outlined button, two per row
        @Composable fun opt(icon: String, label: String, modifier: Modifier, go: Boolean = false, onClick: () -> Unit) {
            val shape = RoundedCornerShape(12.dp)
            Row(
                modifier.heightIn(min = 44.dp).clip(shape).background(if (go) look.go.copy(alpha = 0.16f) else look.card)
                    .livingOutline(if (go) look.go.copy(alpha = 0.7f) else look.line, shape)
                    .clickable(role = Role.Button, onClickLabel = label, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                val fg = if (go) look.go else look.text
                Text(icon, style = LivingType.body, color = if (go) fg else look.muted)
                Text(label, style = LivingType.body.copy(fontSize = 14.sp), color = fg, maxLines = 1)
            }
        }
        @Composable fun pair(l: @Composable (Modifier) -> Unit, r: @Composable (Modifier) -> Unit) =
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { l(Modifier.weight(1f)); r(Modifier.weight(1f)) }
        when (step) {
            TrayStep.ASK, TrayStep.YES, TrayStep.NO -> {
                // T89 one plain question; the marked choice is only a guess, nothing happens until a tap
                Text("What is this?", style = LivingType.title, color = look.text)
                val words = item.title.lowercase()
                val guess = when {
                    listOf("wait", "asked ", "owes").any { it in words } -> TrayStep.WAITING
                    listOf("tomorrow", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", " at ").any { it in words } -> TrayStep.CALENDAR
                    words.startsWith("maybe") || words.startsWith("someday") -> null
                    else -> TrayStep.CONTEXT
                }
                @Composable fun choice(icon: String, label: String, to: TrayStep, m: Modifier) = opt(icon, if (guess == to) "$label · my guess" else label, m, go = guess == to) {
                    if (to == TrayStep.PROJECT) a = item.title
                    step = to
                }
                opt("ϟ", "Do it now · under 2 minutes", Modifier.fillMaxWidth()) { route(Clarified(ClarifyRoute.DO_NOW)) }
                choice("→", "Do it later", TrayStep.CONTEXT, Modifier.fillMaxWidth())
                choice("▦", "On a date", TrayStep.CALENDAR, Modifier.fillMaxWidth())
                choice("⇆", "Waiting on someone", TrayStep.WAITING, Modifier.fillMaxWidth())
                choice("▢", "A bigger thing", TrayStep.PROJECT, Modifier.fillMaxWidth())
                choice("≣", "Keep it to read later", TrayStep.REFERENCE, Modifier.fillMaxWidth())
                choice("◷", "Bring back on a date", TrayStep.TICKLER, Modifier.fillMaxWidth())
                opt("☾", "Maybe later", Modifier.fillMaxWidth()) { route(Clarified(ClarifyRoute.SOMEDAY)) }
                pair({ m -> opt("✕", "Bin it", m) { step = TrayStep.TRASH } }, { m -> opt("›", "Skip", m) { done = done + item.id; skipped++; a = ""; b = "" } })
            }
            TrayStep.REFERENCE -> {
                Text("File it away", style = LivingType.title, color = look.text)
                Text("Choose a pillar. Queues for Gemini at hand-over.", style = LivingType.small, color = look.muted)
                // 92/3.24 + 92/3.31 compact pillar buttons; the write takes the pillar only (no folderId on V2Clarify), and the folder is chosen later with Move
                LivingButtons {
                    listOf(
                        Pillar.PROJECTS to "Project support",
                        Pillar.AREAS to "Area",
                        Pillar.RESOURCES to "Resource",
                        Pillar.ARCHIVE to "Archive",
                    ).forEach { (pillar, label) ->
                        LivingButton(label) {
                            route(Clarified(ClarifyRoute.REFERENCE, pillar = pillar))
                        }
                    }
                    LivingButton("Back") { step = TrayStep.ASK }
                }
            }
            TrayStep.CONTEXT -> {
                Text("Where can it be done?", style = LivingType.title, color = look.text)
                LivingButtons { contexts.forEach { c -> LivingButton(c, tone = LivingTone.MOVE) { route(Clarified(ClarifyRoute.NEXT_ACTION, context = c)) } } }
                LivingButtons { LivingButton("Back") { step = TrayStep.ASK } }
            }
            TrayStep.CALENDAR -> {
                Text("When?", style = LivingType.title, color = look.text)
                DateWordsField(System.currentTimeMillis(), 9 * 60) { ms -> route(Clarified(ClarifyRoute.CALENDAR, dateMs = ms)) }
                LivingButtons { LivingButton("Back") { step = TrayStep.ASK } }
            }
            TrayStep.TICKLER -> {
                Text("Bring it back on", style = LivingType.title, color = look.text)
                Text("It leaves every list until that morning, then returns here.", style = LivingType.small, color = look.muted)
                DateWordsField(System.currentTimeMillis(), 8 * 60) { ms -> route(Clarified(ClarifyRoute.TICKLER, dateMs = ms)) }
                LivingButtons { LivingButton("Back") { step = TrayStep.ASK } }
            }
            TrayStep.WAITING -> {
                var followUpMs by remember(item.id) { mutableStateOf<Long?>(null) }
                Text("Waiting for whom?", style = LivingType.title, color = look.text)
                LivingField(a, { a = it }, "Name")
                Text("Follow up on (optional)", style = LivingType.small, color = look.muted)
                followUpMs?.let { ms ->
                    val label = java.text.SimpleDateFormat("EEE d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))
                    LivingButtons {
                        Text("Follow up: $label", style = LivingType.small, color = look.text)
                        LivingButton("Clear date") { followUpMs = null }
                    }
                } ?: DateWordsField(System.currentTimeMillis(), 9 * 60) { ms -> followUpMs = ms }
                LivingButtons {
                    LivingButton("Save", primary = true, tone = LivingTone.GO) {
                        if (a.isNotBlank()) route(Clarified(ClarifyRoute.WAITING, who = a.trim(), dateMs = followUpMs))
                    }
                    LivingButton("Back") { step = TrayStep.ASK }
                }
            }
            TrayStep.PROJECT -> {
                LayerTag(Layer.PROJECT)
                Text("Desired outcome", style = LivingType.small, color = look.muted)
                LivingField(a, { a = it }, "Garage cleared and sold")
                Text("First next action", style = LivingType.small, color = look.muted)
                LivingField(b, { b = it }, "Photograph the bike")
                Text("A project needs a next action before it leaves To sort.", style = LivingType.small, color = look.muted)
                LivingButtons {
                    LivingButton("Save project", primary = true, tone = LivingTone.GO) { if (a.isNotBlank() && b.isNotBlank()) route(Clarified(ClarifyRoute.PROJECT, outcome = a.trim(), firstAction = b.trim())) }
                    LivingButton("Back") { step = TrayStep.ASK }
                }
            }
            TrayStep.TRASH -> {
                Text("Throw it away?", style = LivingType.title, color = look.text)
                LivingButtons {
                    LivingButton("Yes, trash", primary = true, tone = LivingTone.DESTRUCTIVE) { route(Clarified(ClarifyRoute.TRASH)) }
                    LivingButton("Keep it") { step = TrayStep.ASK }
                }
            }
        }
    }
}

/** 148/1.1 One kept sentence: play it, add it to the inbox to sort there, or bin it. Until then it stays. */
@Composable
private fun KeptWordCard(item: TrayItem, left: Int, host: LivingHost, onSkip: () -> Unit, onDecided: () -> Unit) {
    val look = LocalLook.current
    val context = LocalContext.current
    val word = remember(item.id, KeptWordsBox.revision) { KeptWordsBox.get(context, item.id) }
    var confirmBin by remember(item.id) { mutableStateOf(false) }
    Text("$left to sort", style = LivingType.small, color = look.muted)
    LivingCard {
        Text(item.title, style = LivingType.title, color = look.text, modifier = Modifier.padding(vertical = 10.dp))
        item.detail?.let { Text(it, style = LivingType.small, color = look.muted) }
        if (word?.recording != null && word.text.isNotBlank()) Text("The words may be misheard. Play it to check.", style = LivingType.small, color = look.muted)
    }
    if (confirmBin) {
        Text(if (word?.recording != null) "Bin it and its recording?" else "Bin it?", style = LivingType.title, color = look.text)
        LivingButtons {
            LivingButton("Yes, bin it", primary = true, tone = LivingTone.DESTRUCTIVE) { KeptWordsBox.remove(context, item.id); onDecided() }
            LivingButton("Keep it") { confirmBin = false }
        }
        return
    }
    LivingButtons {
        if (word?.recording != null) LivingButton("Play") { KeptWordsBox.play(context, item.id) }
        val text = word?.text.orEmpty()
        if (text.isNotBlank() && word?.sent != true) {
            LivingButton("Add to inbox", primary = true, tone = LivingTone.GO) {
                val outcome = host.actions.capture(text)
                host.note(outcome)
                if (outcome != Outcome.NOT_SAVED) {
                    if (word?.recording == null) KeptWordsBox.remove(context, item.id) else KeptWordsBox.markSent(context, item.id)
                    onDecided()
                }
            }
        }
        LivingButton("Bin it", tone = LivingTone.DESTRUCTIVE) { confirmBin = true }
        LivingButton("Skip") { onSkip() }
    }
}

/** 87/3.2, replaced by 92/3.1: the Weekly Review is the stepper ([ReviewStepper]); the old three stages are its "Jarvis's checks". */
@Composable
fun WeeklyReviewPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) = ReviewStepper(vm, host, modifier)

@Composable
private fun rememberSaveableBool() = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

/**
 * 87/6.1 (issue 001) What the capture names and is attached to, folded under the card, and the AI button that summarises it from that
 * context. Navigable: tap any row to open that item (its facts and its own connections), tap again to go deeper, Back to climb out;
 * there is no depth limit. The AI button summarises whatever is open.
 */
@Composable
private fun TrayContextBlock(item: TrayItem) {
    val look = LocalLook.current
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
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open ${r.title}") { go(trail + r) }) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(r.title, style = LivingType.body, color = look.text, modifier = Modifier.weight(1f)); Text("›", style = LivingType.body, color = look.muted) }
            Text(rowLine(r), style = LivingType.small, color = look.muted)
        }
    }
    LivingCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (count == 0) "Nothing attached yet" else if (open) "ATTACHED · $count" else "ATTACHED · $count  ›",
                style = LivingType.small, color = look.muted,
                modifier = Modifier.weight(1f).clickable(enabled = count > 0, role = Role.Button, onClickLabel = if (open) "Hide attached" else "Show attached") { open = !open; go(emptyList()) },
            )
            LivingCompactButton(if (busy) "Thinking..." else "AI summary") {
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
                    Text(trail.joinToString("  ›  ") { it.title }, style = LivingType.small, color = look.muted, modifier = Modifier.weight(1f))
                }
                Text(here.title, style = LivingType.title, color = look.text)
                Text(listOfNotNull(here.kind, here.where?.let { "in $it" }, here.status).joinToString(" · "), style = LivingType.small, color = look.muted)
                detail?.facts?.forEach { f -> Text(f, style = LivingType.small, color = look.text) }
                val more = detail?.connections.orEmpty()
                if (more.isEmpty()) Text("Nothing further is connected.", style = LivingType.small, color = look.muted) else { Text("CONNECTED", style = LivingType.small, color = look.muted); rows(more) }
            }
        }
        summary?.takeIf { it.first == here?.id }?.let { Text(it.second, style = LivingType.body, color = look.text); Text("AI summary from what is attached. Check it before you decide.", style = LivingType.small, color = look.muted) }
        failed?.let { Text(it, style = LivingType.small, color = look.muted) }
    }
}
