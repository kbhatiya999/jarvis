package com.kbhatiya999.jarvis

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kbhatiya999.jarvis.core.memory.Basics
import com.kbhatiya999.jarvis.core.memory.Candidate
import com.kbhatiya999.jarvis.core.memory.Contract
import com.kbhatiya999.jarvis.core.memory.LivingDay
import com.kbhatiya999.jarvis.core.memory.Lookahead
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.launch

private data class AnchorDraft(
    val editIndex: Int?,
    val label: String,
    val kind: String,
    val atText: String,
    val readyByText: String,
)

private val ANCHOR_KIND_ORDER = listOf("wake", "start", "meal", "fixed", "sleep")
private val PLAN_BANDS = listOf(LivingDay.TimeBand.MORNING, LivingDay.TimeBand.AFTERNOON, LivingDay.TimeBand.EVENING)

private fun parseHhmm(text: String): Int? {
    val parts = text.trim().split(':')
    if (parts.size != 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    return if (h in 0..23 && m in 0..59) h * 60 + m else null
}

private fun bandForMinute(min: Int, windows: List<LivingDay.BandWindow>): LivingDay.TimeBand {
    return when (LivingDay.bandForMinute(min, windows)) {
        LivingDay.TimeBand.MORNING -> LivingDay.TimeBand.MORNING
        LivingDay.TimeBand.AFTERNOON -> LivingDay.TimeBand.AFTERNOON
        LivingDay.TimeBand.EVENING, LivingDay.TimeBand.NIGHT -> LivingDay.TimeBand.EVENING
        null -> {
            val afternoonStart = windows.firstOrNull { it.band == LivingDay.TimeBand.AFTERNOON }?.startMin ?: (12 * 60 + 30)
            val eveningStart = windows.firstOrNull { it.band == LivingDay.TimeBand.EVENING }?.startMin ?: (17 * 60 + 30)
            when {
                min < afternoonStart -> LivingDay.TimeBand.MORNING
                min < eveningStart -> LivingDay.TimeBand.AFTERNOON
                else -> LivingDay.TimeBand.EVENING
            }
        }
    }
}

private fun bandForAnchor(anchor: String?, windows: List<LivingDay.BandWindow>): LivingDay.TimeBand? {
    val parsed = LivingDay.TimeBand.parse(anchor)
    if (parsed != null) {
        return if (parsed == LivingDay.TimeBand.NIGHT) LivingDay.TimeBand.EVENING else parsed
    }
    return RoutineSchedule.anchorMinute(anchor)?.let { bandForMinute(it, windows) }
}

private data class BandRoutineRow(
    val id: String,
    val title: String,
    val essential: Boolean,
    val reported: String?,
    val visibility: String,
    val timeText: String?,
    val band: LivingDay.TimeBand,
    val code: String? = null,
)

/** 47/2.4 Formats an execution code or pending-sync marker for subtle item metadata lines. */
internal fun codeTag(code: String?, id: String?): String? =
    code?.takeIf { it.isNotBlank() } ?: if (id?.startsWith("phone:") == true) "Pending sync" else null

/**
 * 42/3.1 Nested `"day-plan"` route for editing daily anchors, reviewing today's routines/appointments/focus picks
 * by approximate band, promoting `week`/project candidates into today, and launching voice or Gemini day planning.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DayPlanScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    val ws = memory.workingSet.observe()
    val catState = memory.catalogue.observe()
    memory.horizon.observe()
    memory.changes.entries.observe()
    val settings = memory.settings.live()
    val stealth = settings.stealthMode // 76/8.1
    val scrub = memory.stealthScrub()

    var note by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    var anchorDraft by remember { mutableStateOf<AnchorDraft?>(null) }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startDayPlanTalk()
    }

    val anchors = remember(tick, ws, settings) { memory.effectiveAnchors() }
    val resolvedBands = remember(tick, ws, settings) { memory.resolvedBands() }
    val dayPlan = remember(tick, ws, settings) { memory.dayPlan() }
    val nowState = remember(tick, ws, settings) { memory.nowState() }
    val todayWarnings = remember(tick, ws, catState) { memory.lookaheadWarnings(1) }
    val weekCandidates = remember(tick, ws, catState) { memory.weekPlanCandidates().take(8) }
    val projectCandidates = remember(tick, ws, catState) { memory.projectNextTaskCandidates().take(5) }
    val stalled = remember(tick, ws, catState) { memory.stalledProjects().take(4) }

    anchorDraft?.let { draft ->
        val atMin = parseHhmm(draft.atText)
        val readyTrim = draft.readyByText.trim()
        val readyByMin = if (readyTrim.isEmpty()) null else parseHhmm(readyTrim)
        val readyValid = readyTrim.isEmpty() || (readyByMin != null && atMin != null && readyByMin < atMin)
        val canSave = atMin != null && readyValid && (draft.label.isNotBlank() || draft.kind in setOf("wake", "sleep"))
        AlertDialog(
            onDismissRequest = { anchorDraft = null },
            title = { Text(if (draft.editIndex == null) "Add anchor" else "Edit anchor") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = draft.label,
                        onValueChange = { anchorDraft = draft.copy(label = it) },
                        label = { Text("Label") },
                        placeholder = { Text("e.g. Office, Lunch, Sleep") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Kind", fontSize = 13.sp, color = Ui.Muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ANCHOR_KIND_ORDER.forEach { k ->
                            ChoiceChip(k.replaceFirstChar { it.uppercase() }, draft.kind == k) {
                                anchorDraft = draft.copy(kind = k)
                            }
                        }
                    }
                    OutlinedTextField(
                        value = draft.atText,
                        onValueChange = { anchorDraft = draft.copy(atText = it) },
                        label = { Text("Time (HH:MM)") },
                        placeholder = { Text("08:30") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draft.readyByText,
                        onValueChange = { anchorDraft = draft.copy(readyByText = it) },
                        label = { Text("Ready by (optional HH:MM)") },
                        placeholder = { Text("e.g. 08:00") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (draft.atText.isNotBlank() && atMin == null) {
                        Hint("Enter time as 24-hour HH:MM (e.g. 08:30).", color = Ui.Bad)
                    }
                    if (readyTrim.isNotEmpty() && !readyValid) {
                        Hint("Ready-by must be HH:MM earlier than the anchor time.", color = Ui.Bad)
                    }
                    if (draft.editIndex != null) {
                        AppButton("Remove anchor", ButtonKind.Danger, compact = true) {
                            val idx = draft.editIndex
                            val updated = anchors.toMutableList().apply { if (idx in indices) removeAt(idx) }
                            note = memory.savePhoneAnchors(updated)
                            anchorDraft = null
                            tick++
                        }
                    }
                }
            },
            confirmButton = {
                AppButton("Save", ButtonKind.Done, enabled = canSave) {
                    val idx = draft.editIndex
                    val existingDays = if (idx != null) anchors.getOrNull(idx)?.days.orEmpty() else emptySet()
                    val item = Basics.Anchor(
                        label = draft.label.trim().ifEmpty { draft.kind },
                        atMin = atMin!!,
                        kind = draft.kind,
                        readyByMin = readyByMin,
                        days = existingDays,
                    )
                    val updated = anchors.toMutableList().apply {
                        if (idx != null && idx in indices) set(idx, item) else add(item)
                    }
                    note = memory.savePhoneAnchors(updated)
                    anchorDraft = null
                    tick++
                }
            },
            dismissButton = {
                AppButton("Cancel", ButtonKind.Text) { anchorDraft = null }
            },
        )
    }

    val nowMs = clock.now()
    val todayStr = clock.localDate(nowMs)
    val dayStartMs = clock.parseLocal("${todayStr}T00:00")
    val dayMs = 86_400_000L

    val routineLookup = remember(ws) {
        (ws?.routines.orEmpty() + ws?.ruleRoutines.orEmpty()).associateBy { it.id }
    }
    val todayRoutines = remember(tick, ws, anchors, settings, resolvedBands) {
        val slots = if (ws != null && dayStartMs != null) {
            RoutineSchedule.slots(ws, todayStr, dayStartMs, clock::localDate, anchors, settings.freeFromHour, settings.sleepHours)
        } else emptyList()
        if (slots.isNotEmpty()) {
            slots.map { s ->
                val raw = routineLookup[s.routineId]
                val sStart = s.startMs
                val sEnd = s.endMs
                val band = bandForAnchor(raw?.timeAnchor, resolvedBands)
                    ?: sStart?.let { if (dayStartMs != null) bandForMinute(((it - dayStartMs) / 60_000L).toInt(), resolvedBands) else null }
                    ?: LivingDay.TimeBand.MORNING
                val timeText = if (sStart != null && sEnd != null && sEnd > sStart) {
                    "${memory.hhmmOf(sStart)}–${memory.hhmmOf(sEnd)}"
                } else sStart?.let { memory.hhmmOf(it) }
                BandRoutineRow(s.routineId, s.title, s.essential, s.reported, s.visibility, timeText, band, raw?.code)
            }
        } else {
            nowState.routines.routines.map { r ->
                val wStart = r.winStart
                val wEnd = r.winEnd
                val band = bandForAnchor(r.timeAnchor, resolvedBands)
                    ?: wStart?.let { bandForMinute(it.toInt(), resolvedBands) }
                    ?: LivingDay.TimeBand.MORNING
                val timeText = if (wStart != null && wEnd != null && wEnd > wStart) {
                    "${LivingDay.hhmm(wStart.toInt())}–${LivingDay.hhmm(wEnd.toInt())}"
                } else wStart?.let { LivingDay.hhmm(it.toInt()) }
                BandRoutineRow(r.id, r.title, r.essential, r.reported, r.visibility, timeText, band, r.code)
            }
        }
    }

    val todayAppointments = remember(tick, ws, resolvedBands) {
        ws?.appointments.orEmpty().mapNotNull { a ->
            val at = a.atMs ?: return@mapNotNull null
            if (dayStartMs == null || at !in dayStartMs until (dayStartMs + dayMs)) return@mapNotNull null
            val band = bandForMinute(((at - dayStartMs) / 60_000L).toInt(), resolvedBands)
            a to band
        }
    }

    val todayFocusPicks = remember(tick, ws, resolvedBands) {
        ws?.deadlines.orEmpty().filter { d ->
            val due = d.dueMs
            val nudge = d.nextNudgeMs
            d.horizon == "today" ||
                (d.horizon != "future" && due != null && dayStartMs != null && due < dayStartMs + dayMs) ||
                (d.horizon != "future" && nudge != null && dayStartMs != null && nudge in dayStartMs until (dayStartMs + dayMs))
        }.map { d ->
            val due = d.dueMs
            val nudge = d.nextNudgeMs
            val band = bandForAnchor(d.timeAnchor, resolvedBands)
                ?: nudge?.takeIf { dayStartMs != null && it in dayStartMs until (dayStartMs + dayMs) }?.let { bandForMinute(((it - dayStartMs!!) / 60_000L).toInt(), resolvedBands) }
                ?: due?.takeIf { dayStartMs != null && it in dayStartMs until (dayStartMs + dayMs) }?.let { bandForMinute(((it - dayStartMs!!) / 60_000L).toInt(), resolvedBands) }
                ?: LivingDay.TimeBand.MORNING
            d to band
        }
    }

    val hurdles = ws?.hurdles.orEmpty()

    Page(
        "Day plan",
        onBack = { vm.closeScreen() },
        action = {
            AppButton("Read", ButtonKind.Text) {
                note = "Reading…"
                scope.launch {
                    val ok = memory.refreshWorkingSet() != null
                    memory.refreshCatalogueIfStale(force = true)
                    note = if (ok) "Updated." else "Could not read right now."
                    tick++
                }
            }
            SkillTopBarPill(vm)
            SettingsGearButton(settingsGearBadge(vm)) { vm.open("settings", "day-plan") }
        },
    ) {
        // ---- 1. Anchors & free windows
        Block("Anchors & free windows") {
            val bandsLine = resolvedBands
                .filter { it.band in PLAN_BANDS }
                .joinToString(" · ") { "${it.band.label} ${LivingDay.hhmm(it.startMin)}–${LivingDay.hhmm(it.endMin)}" }
            Text(bandsLine, fontSize = 13.sp, color = Ui.Muted)

            val freeText = when {
                dayPlan == null -> "Tap Read above to load free windows."
                dayPlan.free.isNotEmpty() -> "Free windows: " + dayPlan.free.joinToString(", ") { LivingDay.freeLine(it) }
                dayPlan.freeNote != null -> dayPlan.freeNote!!
                else -> "No open free windows left today."
            }
            Text(scrub(freeText), fontSize = 14.sp)

            if (anchors.isEmpty()) {
                Hint("No daily anchors set yet. Add wake, office, meals, or sleep.")
            } else {
                anchors.forEachIndexed { idx, a ->
                    if (idx > 0) BlockDivider()
                    val title = a.label.takeUnless { stealth }.orEmpty().ifBlank { a.kind.replaceFirstChar { it.uppercase() } }
                    val sub = buildString {
                        append(a.kind)
                        append(" · ")
                        append(LivingDay.hhmm(a.atMin))
                        a.readyByMin?.let { append(" · ready by ${LivingDay.hhmm(it)}") }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(sub, fontSize = 13.sp, color = Ui.Muted)
                        }
                        AppButton("Edit", ButtonKind.Secondary, compact = true) {
                            anchorDraft = AnchorDraft(
                                editIndex = idx,
                                label = a.label,
                                kind = a.kind,
                                atText = LivingDay.hhmm(a.atMin),
                                readyByText = a.readyByMin?.let(LivingDay::hhmm).orEmpty(),
                            )
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Add anchor", ButtonKind.Done, compact = true) {
                    anchorDraft = AnchorDraft(null, "", "fixed", "09:00", "")
                }
            }
        }

        // ---- 2. Today by Approximate Band (Morning / Afternoon / Evening)
        PLAN_BANDS.forEach { band ->
            val window = resolvedBands.firstOrNull { it.band == band }
            val blockTitle = if (window != null) "${band.label} (${LivingDay.hhmm(window.startMin)}–${LivingDay.hhmm(window.endMin)})" else band.label
            val bandRoutines = todayRoutines.filter { it.band == band }
            val bandAppts = todayAppointments.filter { it.second == band }.map { it.first }
            val bandPicks = todayFocusPicks.filter { it.second == band }.map { it.first }

            Block(blockTitle) {
                if (band == LivingDay.TimeBand.MORNING && todayWarnings.isNotEmpty()) {
                    todayWarnings.forEach { (_, flag) ->
                        val warningText = if (flag.kind == Lookahead.FlagKind.OVERLOAD) {
                            "${flag.kind.noun.replaceFirstChar { it.uppercase() }}: heavy stack planned for today"
                        } else {
                            "${flag.kind.noun.replaceFirstChar { it.uppercase() }}: ${flag.text}"
                        }
                        Hint(scrub(warningText), color = Ui.Warn)
                    }
                    if (bandRoutines.isNotEmpty() || bandAppts.isNotEmpty() || bandPicks.isNotEmpty()) {
                        BlockDivider()
                    }
                }

                if (bandRoutines.isEmpty() && bandAppts.isEmpty() && bandPicks.isEmpty()) {
                    Hint("Nothing scheduled in ${band.label.lowercase()}.")
                } else {
                    var renderedAny = false

                    bandAppts.forEach { appt ->
                        if (renderedAny) BlockDivider()
                        renderedAny = true
                        Column(
                            modifier = appt.id?.let { id -> Modifier.fillMaxWidth().clickable { vm.openItem(id, "day-plan") } } ?: Modifier,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(memory.maskedTitle(appt.title), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            val timePart = appt.atMs?.let { start ->
                                val end = appt.endMs?.takeIf { it > start }?.let { "–${memory.hhmmOf(it)}" }.orEmpty()
                                "${clock.describe(start)}$end"
                            }
                            val sub = listOfNotNull(codeTag(appt.code, appt.id), "Appointment", timePart).joinToString(" · ")
                            Text(sub, fontSize = 13.sp, color = Ui.Muted)
                            val h = hurdles.firstOrNull { it.matches(appt.id, appt.title) }
                            if (h != null && !stealth) HurdleHint(h)
                        }
                    }

                    bandRoutines.forEach { r ->
                        if (renderedAny) BlockDivider()
                        renderedAny = true
                        val done = r.reported == "done"
                        val closed = r.reported != null && r.reported in Contract.CLOSING_RESULTS
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TickBox(done, "Mark ${memory.maskedTitle(r.title)} done", enabled = !closed) {
                                    scope.launch {
                                        note = memory.tick(Candidate(r.id, "routine", r.title, null, r.visibility)).text
                                        tick++
                                    }
                                }
                                Column(Modifier.weight(1f).clickable { vm.openItem(r.id, "day-plan") }) {
                                    Text(memory.maskedTitle(r.title), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                    val meta = listOfNotNull(
                                        codeTag(r.code, r.id),
                                        "Routine",
                                        if (r.essential) "Essential" else null,
                                        r.timeText,
                                        r.reported?.takeIf { it != "done" },
                                    ).joinToString(" · ")
                                    Text(meta, fontSize = 13.sp, color = Ui.Muted)
                                }
                            }
                            val h = hurdles.firstOrNull { it.matches(r.id, r.title) }
                            if (h != null && !stealth) HurdleHint(h)
                        }
                    }

                    bandPicks.forEach { d ->
                        if (renderedAny) BlockDivider()
                        renderedAny = true
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TickBox(false, "Mark ${memory.maskedTitle(d.title)} done") {
                                    scope.launch {
                                        note = memory.tick(Candidate(d.id, "deadline", d.title, d.dueMs, d.visibility)).text
                                        tick++
                                    }
                                }
                                Column(Modifier.weight(1f).clickable { vm.openItem(d.id, "day-plan") }) {
                                    Text(memory.maskedTitle(d.title), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                    val sub = listOfNotNull(
                                        codeTag(d.code, d.id),
                                        d.fit?.takeIf { it.isNotBlank() }?.let { "@${it.lowercase()}" },
                                        d.dueMs?.let { if (d.hard) "Due ${clock.describe(it)} (firm)" else "Target ${clock.describe(it)}" },
                                        d.nextNudgeMs?.let { "Nudge: ${clock.describe(it)}" },
                                    ).joinToString(" · ")
                                    if (sub.isNotEmpty()) Text(sub, fontSize = 13.sp, color = Ui.Muted)
                                }
                            }
                            val h = hurdles.firstOrNull { it.matches(d.id, d.title) }
                            if (h != null && !stealth) HurdleHint(h)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                PLAN_BANDS.forEach { targetBand ->
                                    ChoiceChip(targetBand.label, targetBand == band) {
                                        scope.launch {
                                            note = memory.setHorizon(d.id, "today", targetBand.wire).text
                                            tick++
                                        }
                                    }
                                }
                                AppButton("→ Week", ButtonKind.Text, compact = true) {
                                    scope.launch {
                                        note = memory.setHorizon(d.id, "week").text
                                        tick++
                                    }
                                }
                                AppButton("→ Future", ButtonKind.Text, compact = true) {
                                    scope.launch {
                                        note = memory.setHorizon(d.id, "future").text
                                        tick++
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---- 3. Add active Next Actions
        Block("Add active Next Actions") {
            if (weekCandidates.isEmpty() && projectCandidates.isEmpty() && stalled.isEmpty()) {
                Hint("No week candidates or active project tasks waiting.")
            } else {
                var shown = 0
                weekCandidates.forEach { entry ->
                    if (shown > 0) BlockDivider()
                    shown++
                    CandidatePickRow(
                        title = memory.maskedTitle(entry.title),
                        subtitle = listOfNotNull(
                            codeTag(entry.code, entry.id),
                            "This week",
                            entry.fit?.takeIf { it.isNotBlank() }?.let { "@${it.lowercase()}" },
                            entry.dueMs?.let { if (entry.dueKind == "hard") "Due ${clock.describe(it)} (firm)" else "Target ${clock.describe(it)}" },
                            entry.nudgeMs?.let { "Nudge: ${clock.describe(it)}" },
                        ).joinToString(" · "),
                        onOpen = { vm.openItem(entry.id, "day-plan") },
                        onPickBand = { bandWire ->
                            scope.launch {
                                note = memory.setHorizon(entry.id, "today", bandWire).text
                                tick++
                            }
                        },
                    )
                }
                projectCandidates.forEach { entry ->
                    if (shown > 0) BlockDivider()
                    shown++
                    CandidatePickRow(
                        title = memory.maskedTitle(entry.title),
                        subtitle = listOfNotNull(
                            codeTag(entry.code, entry.id),
                            entry.nextTask?.let { "Next: ${memory.maskedTitle(it)}" },
                            entry.fit?.takeIf { it.isNotBlank() }?.let { "@${it.lowercase()}" },
                            entry.dueMs?.let { if (entry.dueKind == "hard") "Due ${clock.describe(it)} (firm)" else "Target ${clock.describe(it)}" },
                        ).joinToString(" · "),
                        onOpen = { vm.openItem(entry.id, "day-plan") },
                        onPickBand = { bandWire ->
                            scope.launch {
                                note = memory.setHorizon(entry.id, "today", bandWire).text
                                tick++
                            }
                        },
                    )
                }
                stalled.forEach { project ->
                    if (shown > 0) BlockDivider()
                    shown++
                    Column(
                        modifier = Modifier.fillMaxWidth().clickable { vm.openItem(project.id, "day-plan") },
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(memory.maskedTitle(project.title), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Hint(listOfNotNull(codeTag(project.code, project.id), "Stalled · 0 open tasks").joinToString(" · "))
                    }
                }
            }
        }

        // ---- 4. Coach & revise
        Block("Coach & revise") {
            note?.let { Hint(scrub(it)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppButton(
                    if (vm.listening) "Stop talk" else "Talk it through",
                    if (vm.listening) ButtonKind.Danger else ButtonKind.Primary,
                ) {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (granted || vm.listening) vm.startDayPlanTalk() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                }
                AppButton("Plan in Gemini", ButtonKind.Open) {
                    note = "Opening Gemini…"
                    scope.launch {
                        note = memory.handOffPlan("day")
                        tick++
                    }
                }
            }
        }
    }
}

@Composable
private fun HurdleHint(h: WorkingSet.Hurdle) {
    val way = h.ways.firstOrNull()?.takeIf { it.isNotBlank() }
    Hint(if (way != null) "Hurdle: ${h.title} — $way" else "Hurdle: ${h.title}")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CandidatePickRow(
    title: String,
    subtitle: String,
    onOpen: () -> Unit,
    onPickBand: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (subtitle.isNotBlank()) Text(subtitle, fontSize = 13.sp, color = Ui.Muted)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PLAN_BANDS.forEach { b ->
                AppButton("+ ${b.label}", ButtonKind.Secondary, compact = true) {
                    onPickBand(b.wire)
                }
            }
        }
    }
}
