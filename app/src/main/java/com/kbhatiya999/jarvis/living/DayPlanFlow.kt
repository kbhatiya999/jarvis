package com.kbhatiya999.jarvis.living

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import com.kbhatiya999.jarvis.ANCHOR_KIND_ORDER
import com.kbhatiya999.jarvis.AnchorDraft
import com.kbhatiya999.jarvis.BandRoutineRow
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.PLAN_BANDS
import com.kbhatiya999.jarvis.bandForAnchor
import com.kbhatiya999.jarvis.bandForMinute
import com.kbhatiya999.jarvis.core.memory.Basics
import com.kbhatiya999.jarvis.core.memory.Candidate
import com.kbhatiya999.jarvis.core.memory.LivingDay
import com.kbhatiya999.jarvis.core.memory.Lookahead
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.granted
import com.kbhatiya999.jarvis.live
import com.kbhatiya999.jarvis.maskedTitle
import com.kbhatiya999.jarvis.observe
import com.kbhatiya999.jarvis.parseHhmm
import com.kbhatiya999.jarvis.stealthScrub
import kotlinx.coroutines.launch

/** 84/9.3 Day planning: anchors and free windows, today by time of day, picking next actions, talking it through and planning with Gemini. */
@Composable
fun DayPlanPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val look = LocalLook.current
    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    val ws = memory.workingSet.observe()
    val catalogue = memory.catalogue.observe()
    memory.horizon.observe()
    memory.changes.entries.observe()
    val settings = memory.settings.live()
    val stealth = settings.stealthMode
    val scrub = memory.stealthScrub()
    var note by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var draft by remember { mutableStateOf<AnchorDraft?>(null) }
    var showOverlaps by remember { mutableStateOf(false) } // 92/3.25
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.startDayPlanTalk() }

    val anchors = remember(tick, ws, settings) { memory.effectiveAnchors() }
    val bands = remember(tick, ws, settings) { memory.resolvedBands() }
    val dayPlan = remember(tick, ws, settings) { memory.dayPlan() }
    val nowState = remember(tick, ws, settings) { memory.nowState() }
    val warnings = remember(tick, ws, catalogue) { memory.lookaheadWarnings(1) }
    val week = remember(tick, ws, catalogue) { memory.weekPlanCandidates().take(8) }
    val projects = remember(tick, ws, catalogue) { memory.projectNextTaskCandidates().take(5) }
    val stalled = remember(tick, ws, catalogue) { memory.stalledProjects().take(4) }

    val today = clock.localDate(clock.now())
    val dayStart = clock.parseLocal("${today}T00:00")
    val dayMs = 86_400_000L
    val inDay = { at: Long? -> at != null && dayStart != null && at >= dayStart && at < dayStart + dayMs }
    val bandAt = { at: Long -> bandForMinute(((at - (dayStart ?: 0L)) / 60_000L).toInt(), bands) }

    val routines = remember(tick, ws, anchors, settings, bands) {
        val lookup = (ws?.routines.orEmpty() + ws?.ruleRoutines.orEmpty()).associateBy { it.id }
        val slots = if (ws != null && dayStart != null) RoutineSchedule.slots(ws, today, dayStart, clock::localDate, anchors, settings.freeFromHour, settings.sleepHours) else emptyList()
        if (slots.isNotEmpty()) slots.map { s ->
            val raw = lookup[s.routineId]
            val start = s.startMs
            val end = s.endMs
            val band = bandForAnchor(raw?.timeAnchor, bands) ?: start?.takeIf { dayStart != null }?.let(bandAt) ?: LivingDay.TimeBand.MORNING
            val time = if (start != null && end != null && end > start) "${memory.hhmmOf(start)}–${memory.hhmmOf(end)}" else start?.let { memory.hhmmOf(it) }
            BandRoutineRow(s.routineId, s.title, s.essential, s.reported, s.visibility, time, band, raw?.code)
        } else nowState.routines.routines.map { r ->
            val start = r.winStart
            val end = r.winEnd
            val band = bandForAnchor(r.timeAnchor, bands) ?: start?.let { bandForMinute(it.toInt(), bands) } ?: LivingDay.TimeBand.MORNING
            val time = if (start != null && end != null && end > start) "${LivingDay.hhmm(start.toInt())}–${LivingDay.hhmm(end.toInt())}" else start?.let { LivingDay.hhmm(it.toInt()) }
            BandRoutineRow(r.id, r.title, r.essential, r.reported, r.visibility, time, band, r.code)
        }
    }
    val appointments = remember(tick, ws, bands) { ws?.appointments.orEmpty().mapNotNull { a -> a.atMs?.takeIf { inDay(it) }?.let { a to bandAt(it) } } }
    val picks = remember(tick, ws, bands) {
        ws?.deadlines.orEmpty().filter { d ->
            val due = d.dueMs
            d.horizon == "today" || (d.horizon != "future" && due != null && dayStart != null && due < dayStart + dayMs) || (d.horizon != "future" && inDay(d.nextNudgeMs))
        }.map { d ->
            d to (bandForAnchor(d.timeAnchor, bands) ?: d.nextNudgeMs?.takeIf { inDay(it) }?.let(bandAt) ?: d.dueMs?.takeIf { inDay(it) }?.let(bandAt) ?: LivingDay.TimeBand.MORNING)
        }
    }
    val hurdles = ws?.hurdles.orEmpty()

    fun run(action: suspend () -> String) { scope.launch { note = action(); tick++ } }
    // 92/3.25 hide raw internal codes (like ROUTINE-22); keep only a pending-sync note for unsynced local items
    fun pendingTag(id: String?): String? = if (id?.startsWith("phone:") == true) "Pending sync" else null
    @Composable fun small(text: String, warn: Boolean = false) = Text(text, style = LivingType.small, color = if (warn) look.warn else look.muted)
    @Composable fun kicker(text: String) = Text(text, style = LivingType.small, color = look.accent)
    @Composable fun hurdle(h: WorkingSet.Hurdle?) {
        if (h == null || stealth) return
        val way = h.ways.firstOrNull()?.takeIf { it.isNotBlank() }
        small(if (way != null) "Hurdle: ${h.title} — $way" else "Hurdle: ${h.title}", true)
    }
    @Composable fun pick(id: String, title: String, detail: String) {
        LivingRow(memory.maskedTitle(title), detail.ifBlank { null }, null) { host.open(LivingRoute.Item(id)) }
        LivingButtons { PLAN_BANDS.forEach { b -> LivingButton("+ ${b.label}") { run { memory.setHorizon(id, "today", b.wire).text } } } }
    }

    LivingPage("Plan the day", host, modifier) {
        note?.let { small(scrub(it)) }
        LivingCard {
            kicker("Anchors and free windows")
            small(bands.filter { it.band in PLAN_BANDS }.joinToString(" · ") { "${it.band.label} ${LivingDay.hhmm(it.startMin)}–${LivingDay.hhmm(it.endMin)}" })
            Text(
                scrub(
                    when {
                        dayPlan == null -> "Tap Read to load free windows."
                        dayPlan.free.isNotEmpty() -> "Free: " + dayPlan.free.joinToString(", ") { LivingDay.freeLine(it) }
                        else -> dayPlan.freeNote ?: "No open free windows left today."
                    },
                ),
                style = LivingType.body, color = look.text,
            )
            if (anchors.isEmpty()) small("No daily anchors yet. Add wake, office, meals or sleep.")
            anchors.forEachIndexed { index, a ->
                val title = a.label.takeUnless { stealth }.orEmpty().ifBlank { a.kind.replaceFirstChar { it.uppercase() } }
                LivingRow(title, "${a.kind} · ${LivingDay.hhmm(a.atMin)}" + a.readyByMin?.let { " · ready by ${LivingDay.hhmm(it)}" }.orEmpty(), "Edit") {
                    draft = AnchorDraft(index, a.label, a.kind, LivingDay.hhmm(a.atMin), a.readyByMin?.let(LivingDay::hhmm).orEmpty())
                }
            }
            LivingButtons {
                LivingButton("Add anchor") { draft = AnchorDraft(null, "", "fixed", "09:00", "") }
                LivingButton("Read") {
                    note = "Reading…"
                    scope.launch {
                        val ok = memory.refreshWorkingSet() != null
                        memory.refreshCatalogueIfStale(force = true)
                        note = if (ok) "Updated." else "Could not read right now."
                        tick++
                    }
                }
            }
        }
        draft?.let { d ->
            val at = parseHhmm(d.atText)
            val ready = d.readyByText.trim()
            val readyMin = if (ready.isEmpty()) null else parseHhmm(ready)
            val readyValid = ready.isEmpty() || (readyMin != null && at != null && readyMin < at)
            val canSave = at != null && readyValid && (d.label.isNotBlank() || d.kind == "wake" || d.kind == "sleep")
            LivingCard(highlight = true) {
                kicker(if (d.editIndex == null) "Add anchor" else "Edit anchor")
                LivingField(d.label, { draft = d.copy(label = it) }, "Label, e.g. Office, Lunch")
                LivingChips(ANCHOR_KIND_ORDER.map { it to it.replaceFirstChar { c -> c.uppercase() } }, { it == d.kind }) { draft = d.copy(kind = it) }
                LivingField(d.atText, { draft = d.copy(atText = it) }, "Time (HH:MM)")
                LivingField(d.readyByText, { draft = d.copy(readyByText = it) }, "Ready by (optional HH:MM)")
                if (d.atText.isNotBlank() && at == null) small("Enter the time as HH:MM, like 08:30.", true)
                if (!readyValid) small("Ready-by must be earlier than the anchor time.", true)
                LivingButtons {
                    LivingButton("Save anchor", primary = true) {
                        if (canSave && at != null) {
                            val index = d.editIndex
                            val item = Basics.Anchor(label = d.label.trim().ifEmpty { d.kind }, atMin = at, kind = d.kind, readyByMin = readyMin, days = index?.let { anchors.getOrNull(it)?.days }.orEmpty())
                            note = memory.savePhoneAnchors(anchors.toMutableList().apply { if (index != null && index in indices) set(index, item) else add(item) })
                            draft = null
                            tick++
                        }
                    }
                    if (d.editIndex != null) LivingButton("Remove anchor") {
                        note = memory.savePhoneAnchors(anchors.toMutableList().apply { if (d.editIndex in indices) removeAt(d.editIndex) })
                        draft = null
                        tick++
                    }
                    LivingButton("Cancel") { draft = null }
                }
            }
        }
        PLAN_BANDS.forEach { band ->
            val window = bands.firstOrNull { it.band == band }
            val rs = routines.filter { it.band == band }
            val appts = appointments.filter { it.second == band }.map { it.first }
            val ds = picks.filter { it.second == band }.map { it.first }
            LivingCard {
                kicker(band.label + window?.let { " (${LivingDay.hhmm(it.startMin)}–${LivingDay.hhmm(it.endMin)})" }.orEmpty())
                if (band == LivingDay.TimeBand.MORNING) {
                    // 92/3.25 collapse overlap warnings into one expandable summary line
                    val (overlaps, otherWarnings) = warnings.partition { it.second.kind == Lookahead.FlagKind.CONFLICT }
                    otherWarnings.forEach { (_, flag) ->
                        val kind = flag.kind.noun.replaceFirstChar { it.uppercase() }
                        small(scrub(if (flag.kind == Lookahead.FlagKind.OVERLOAD) "$kind: heavy stack planned for today" else "$kind: ${flag.text}"), true)
                    }
                    if (overlaps.isNotEmpty()) {
                        val n = overlaps.size
                        Text(
                            "$n ${if (n == 1) "overlap" else "overlaps"} in today's plan" + if (showOverlaps) " ▾" else " · Tap to show",
                            style = LivingType.small,
                            color = look.warn,
                            modifier = Modifier.clickable(role = Role.Button) { showOverlaps = !showOverlaps }.padding(vertical = 2.dp),
                        )
                        if (showOverlaps) overlaps.forEach { (_, flag) -> small(scrub(flag.text), true) }
                    }
                }
                if (rs.isEmpty() && appts.isEmpty() && ds.isEmpty()) small("Nothing scheduled in the ${band.label.lowercase()}.")
                appts.forEach { a ->
                    val time = a.atMs?.let { s -> clock.describe(s) + a.endMs?.takeIf { it > s }?.let { "–${memory.hhmmOf(it)}" }.orEmpty() }
                    LivingRow(memory.maskedTitle(a.title), listOfNotNull(pendingTag(a.id), "Appointment", time).joinToString(" · "), null, a.id?.let { id -> { host.open(LivingRoute.Item(id)) } })
                    hurdle(hurdles.firstOrNull { it.matches(a.id, a.title) })
                }
                rs.forEach { r ->
                    // 92/3.25 hide internal ids and remove Done buttons for routines (checklists belong in Engage › Checklists)
                    val meta = listOfNotNull(pendingTag(r.id), "Routine", if (r.essential) "Essential" else null, r.timeText, r.reported).joinToString(" · ")
                    LivingRow(memory.maskedTitle(r.title), meta, null) { host.open(LivingRoute.Item(r.id)) }
                    hurdle(hurdles.firstOrNull { it.matches(r.id, r.title) })
                }
                ds.forEach { d ->
                    val sub = listOfNotNull(
                        pendingTag(d.id),
                        d.fit?.takeIf { it.isNotBlank() }?.let { "@${it.lowercase()}" },
                        d.dueMs?.let { if (d.hard) "Due ${clock.describe(it)} (firm)" else "Target ${clock.describe(it)}" },
                        d.nextNudgeMs?.let { "Nudge: ${clock.describe(it)}" },
                    ).joinToString(" · ")
                    LivingRow(memory.maskedTitle(d.title), sub.ifBlank { null }, null) { host.open(LivingRoute.Item(d.id)) }
                    hurdle(hurdles.firstOrNull { it.matches(d.id, d.title) })
                    LivingButtons {
                        LivingButton("Done", primary = true) { run { memory.tick(Candidate(d.id, "deadline", d.title, d.dueMs, d.visibility)).text } }
                        PLAN_BANDS.filter { it != band }.forEach { target -> LivingButton(target.label) { run { memory.setHorizon(d.id, "today", target.wire).text } } }
                        LivingButton("→ Week") { run { memory.setHorizon(d.id, "week").text } }
                        LivingButton("→ Future") { run { memory.setHorizon(d.id, "future").text } }
                    }
                }
            }
        }
        LivingCard {
            kicker("Add next actions to today")
            if (week.isEmpty() && projects.isEmpty() && stalled.isEmpty()) small("No week candidates or project tasks waiting.")
            week.forEach { e ->
                pick(e.id, e.title, listOfNotNull(pendingTag(e.id), "This week", e.fit?.takeIf { it.isNotBlank() }?.let { "@${it.lowercase()}" }, e.dueMs?.let { "Due ${clock.describe(it)}" }).joinToString(" · "))
            }
            projects.forEach { e ->
                pick(e.id, e.title, listOfNotNull(pendingTag(e.id), e.nextTask?.let { "Next: ${memory.maskedTitle(it)}" }, e.dueMs?.let { "Due ${clock.describe(it)}" }).joinToString(" · "))
            }
            stalled.forEach { p -> LivingRow(memory.maskedTitle(p.title), "Stalled · 0 open tasks", null) { host.open(LivingRoute.Item(p.id)) } }
        }
        LivingCard {
            kicker("Coach and revise")
            LivingButtons {
                LivingButton(if (vm.listening) "Stop talk" else "Talk it through", primary = true) {
                    if (granted(context, Manifest.permission.RECORD_AUDIO) || vm.listening) vm.startDayPlanTalk() else mic.launch(Manifest.permission.RECORD_AUDIO)
                }
                LivingButton("Plan in Gemini") {
                    note = "Opening Gemini…"
                    run { memory.handOffPlan("day") }
                }
            }
        }
    }
}
