package com.kbhatiya999.jarvis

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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.Candidate
import com.kbhatiya999.jarvis.core.memory.ItemHistory
import com.kbhatiya999.jarvis.core.memory.LivingDay
import kotlinx.coroutines.launch

private val ITEM_HORIZONS = listOf("today" to "Today", "week" to "Week", "month" to "Month", "future" to "Future")
private val ITEM_FITS = listOf("desk" to "@desk", "home" to "@home", "calls" to "@calls", "anywhere" to "@anywhere")

/**
 * 47/3.2 Nested `"item"` inspector screen strictly built from `UiKit` blocks/chips/buttons:
 * displays `<KIND>-<num>` code, parent home, due/target/appointment range, hurdles, merged Neo4j/local
 * history timeline, Project Next Actions + `+ Add Next Action`, and everyday GTD controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ItemDetailScreen(vm: JarvisViewModel) {
    val itemId = vm.inspectedItemId
    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val platform = vm.jarvis.platform
    val scope = rememberCoroutineScope()

    val ws = memory.workingSet.observe()
    val catState = memory.catalogue.observe()
    val changes = memory.changes.entries.observe()
    val stealth = memory.settings.live().stealthMode // 76/8.1
    val scrub = memory.stealthScrub()

    var note by remember(itemId) { mutableStateOf<String?>(null) }
    var tick by remember(itemId) { mutableStateOf(0) }
    var reloadHistory by remember(itemId) { mutableStateOf(0) }
    var history by remember(itemId) { mutableStateOf<List<ItemHistory.Entry>>(emptyList()) }
    var historyLoading by remember(itemId) { mutableStateOf(false) }

    var showWaitDialog by remember(itemId) { mutableStateOf(false) }
    var waitWhoText by remember(itemId) { mutableStateOf("") }
    var waitFollowDays by remember(itemId) { mutableStateOf<Int?>(3) }

    var showPauseDialog by remember(itemId) { mutableStateOf(false) }
    var pauseDays by remember(itemId) { mutableStateOf(7) }

    var showDueDialog by remember(itemId) { mutableStateOf(false) }
    var dueDateText by remember(itemId) { mutableStateOf("") }
    var dueTimeText by remember(itemId) { mutableStateOf("18:00") }
    var dueKindDraft by remember(itemId) { mutableStateOf("hard") }
    var apptEndTimeText by remember(itemId) { mutableStateOf("10:00") }

    var nextTaskTitle by remember(itemId) { mutableStateOf("") }

    val detail = remember(itemId, tick, ws, catState, changes) {
        itemId?.let { memory.itemDetail(it) }
    }

    LaunchedEffect(itemId, tick, ws, catState, changes, reloadHistory) {
        val targetId = itemId ?: return@LaunchedEffect
        historyLoading = true
        history = memory.loadItemHistory(targetId)
        historyLoading = false
    }

    // ---- Modals (Wait for, Pause, Due/Appointment custom time) ----
    if (showWaitDialog && detail != null) {
        AlertDialog(
            onDismissRequest = { showWaitDialog = false },
            title = { Text("Wait for") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = waitWhoText,
                        onValueChange = { waitWhoText = it },
                        label = { Text("Waiting on who or what") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Follow-up check:", fontSize = 13.sp, color = Ui.Muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(null to "None", 2 to "2 days", 7 to "1 week", 14 to "2 weeks").forEach { (d, lbl) ->
                            ChoiceChip(lbl, waitFollowDays == d) { waitFollowDays = d }
                        }
                    }
                }
            },
            confirmButton = {
                AppButton("Save", ButtonKind.Done, compact = true, enabled = waitWhoText.isNotBlank()) {
                    val who = waitWhoText.trim()
                    val wakeMs = waitFollowDays?.let { d -> platform.nowMillis() + d * 86_400_000L }
                    showWaitDialog = false
                    scope.launch {
                        note = memory.waitForItem(detail.id, who, wakeMs).text
                        tick++
                    }
                }
            },
            dismissButton = {
                AppButton("Cancel", ButtonKind.Text, compact = true) { showWaitDialog = false }
            },
        )
    }

    if (showPauseDialog && detail != null) {
        AlertDialog(
            onDismissRequest = { showPauseDialog = false },
            title = { Text("Pause item") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Hide until a future wake date:", fontSize = 13.sp, color = Ui.Muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(3 to "3 days", 7 to "1 week", 14 to "2 weeks", 30 to "1 month").forEach { (d, lbl) ->
                            ChoiceChip(lbl, pauseDays == d) { pauseDays = d }
                        }
                    }
                }
            },
            confirmButton = {
                AppButton("Save", ButtonKind.Done, compact = true) {
                    val wakeMs = platform.nowMillis() + pauseDays * 86_400_000L
                    showPauseDialog = false
                    scope.launch {
                        note = memory.pauseItem(detail.id, wakeMs).text
                        tick++
                    }
                }
            },
            dismissButton = {
                AppButton("Cancel", ButtonKind.Text, compact = true) { showPauseDialog = false }
            },
        )
    }

    if (showDueDialog && detail != null) {
        val isAppt = detail.kind == "Appointment"
        val startMs = clock.parseLocal("${dueDateText.trim()}T${dueTimeText.trim().ifEmpty { "09:00" }}")
        val endMs = if (isAppt) clock.parseLocal("${dueDateText.trim()}T${apptEndTimeText.trim()}") else null
        val valid = startMs != null && (!isAppt || endMs == null || endMs > startMs)
        AlertDialog(
            onDismissRequest = { showDueDialog = false },
            title = { Text(if (isAppt) "Appointment time" else "Deadline") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!isAppt) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("hard" to "Due (firm)", "soft" to "Target (soft)").forEach { (k, lbl) ->
                                ChoiceChip(lbl, dueKindDraft == k) { dueKindDraft = k }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = dueDateText,
                        onValueChange = { dueDateText = it },
                        label = { Text("Date (YYYY-MM-DD)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = dueTimeText,
                        onValueChange = { dueTimeText = it },
                        label = { Text(if (isAppt) "Start (HH:MM)" else "Time (HH:MM)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (isAppt) {
                        OutlinedTextField(
                            value = apptEndTimeText,
                            onValueChange = { apptEndTimeText = it },
                            label = { Text("End (HH:MM)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                AppButton("Save", ButtonKind.Done, compact = true, enabled = valid) {
                    val pickedStart = startMs ?: return@AppButton
                    val kindArg = if (isAppt) "hard" else dueKindDraft
                    showDueDialog = false
                    scope.launch {
                        note = memory.setItemDue(detail.id, pickedStart, kindArg, endMs).text
                        tick++
                    }
                }
            },
            dismissButton = {
                AppButton("Cancel", ButtonKind.Text, compact = true) { showDueDialog = false }
            },
        )
    }

    Page(detail?.title?.let(memory::maskedTitle) ?: "Item", onBack = { vm.closeScreen() }) {
        if (detail == null) {
            Block("Item unavailable") {
                Hint("This item is not in the current local cache. Refresh memory or return to the previous screen.")
            }
        } else {
            // ---- Overview & Metadata ----
            Block {
                note?.let { Hint(scrub(it), color = Ui.Accent) }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val badge = codeTag(detail.code, detail.id)
                    if (badge != null) {
                        Chip(badge, if (detail.pendingSync) ChipKind.Warn else ChipKind.Ok)
                    }
                    Chip(detail.kind, ChipKind.Neutral)
                    val statusLabel = when {
                        detail.archived -> "Archived"
                        detail.paused -> "Paused"
                        else -> detail.status?.replaceFirstChar { it.uppercase() } ?: "Active"
                    }
                    Chip(statusLabel, if (detail.paused || detail.status == "waiting") ChipKind.Warn else ChipKind.Neutral)
                    if (detail.heavy) Chip("Heavy", ChipKind.Warn)
                    detail.auditMark?.takeIf { it.isNotBlank() }?.let { Chip("Audit: $it", ChipKind.Warn) }
                }
                if (detail.altCodes.isNotEmpty()) {
                    Hint("Previously: ${detail.altCodes.joinToString(", ")}")
                }
                detail.homeTitle?.takeIf { it.isNotBlank() }?.let {
                    Text("In ${memory.maskedTitle(it)}", fontSize = 14.sp, color = Ui.Muted)
                }
                detail.outcome?.takeIf { it.isNotBlank() && !stealth }?.let {
                    Text("Outcome: $it", fontSize = 14.sp, color = Ui.Text)
                }
                when (detail.kind) {
                    "Appointment" -> {
                        val range = detail.startsMs?.let { s ->
                            val e = detail.endsMs?.takeIf { it > s }?.let { "–${memory.hhmmOf(it)}" }.orEmpty()
                            "${clock.describe(s)}$e"
                        } ?: "No time set"
                        Text("Time: $range", fontSize = 14.sp)
                    }
                    "Routine" -> {
                        val win = detail.winStart?.let { wsMin ->
                            val we = detail.winEnd?.takeIf { it > wsMin }?.let { "–${LivingDay.hhmm(it.toInt())}" }.orEmpty()
                            "Window ${LivingDay.hhmm(wsMin.toInt())}$we"
                        } ?: detail.band?.let { "Band: $it" }
                        win?.let { Text(it, fontSize = 14.sp) }
                    }
                    else -> {
                        val dueAt = detail.dueMs
                        val dueLine = when {
                            dueAt != null && detail.dueKind == "hard" -> "Due ${clock.describe(dueAt)} (firm)"
                            dueAt != null -> "Target ${clock.describe(dueAt)}"
                            else -> "No deadline (scheduled by horizon/band)"
                        }
                        Text(dueLine, fontSize = 14.sp)
                    }
                }
                detail.prepLeadMin?.takeIf { it > 0 }?.let { lead ->
                    Text("Prep lead: ${lead}m before", fontSize = 14.sp, color = Ui.Muted)
                }
                detail.nudgeMs?.let {
                    Text("Nudge: ${clock.describe(it)}", fontSize = 14.sp, color = Ui.Accent)
                }
                val wakeAt = detail.wakeAtMs
                if (detail.waitingOn != null && !detail.paused) {
                    val follow = wakeAt?.let { " · follow up ${clock.describe(it)}" }.orEmpty()
                    Text("Waiting on: ${if (stealth) "someone" else detail.waitingOn}$follow", fontSize = 14.sp, color = Ui.Warn)
                } else if (detail.paused && wakeAt != null) {
                    Text("Paused until: ${clock.describe(wakeAt)}", fontSize = 14.sp, color = Ui.Warn)
                }
                detail.hurdles.takeUnless { stealth }.orEmpty().forEach { h ->
                    Text("Hurdle: $h", fontSize = 13.sp, color = Ui.Warn)
                }
                detail.protocols.takeUnless { stealth }.orEmpty().forEach { p ->
                    Text("If-then: $p", fontSize = 13.sp, color = Ui.Ok)
                }
                if (detail.dependsOn.isNotEmpty()) {
                    Text("Needs first: ${detail.dependsOn.joinToString(", ") { memory.maskedTitle(it) }}", fontSize = 13.sp, color = Ui.Muted)
                }
                detail.auditReason?.takeIf { it.isNotBlank() && !stealth }?.let { reason ->
                    Text("Audit note: $reason", fontSize = 13.sp, color = Ui.Warn)
                }

                if (!detail.archived) {
                    BlockDivider()
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val isWant = detail.kind in setOf("Task", "Project", "Routine", "Appointment")
                        if (isWant && detail.status != "done") {
                            AppButton("Done", ButtonKind.Done, compact = true) {
                                val cand = Candidate(detail.id, if (detail.kind == "Routine") "routine" else "deadline", detail.title, detail.dueMs, detail.visibility, code = detail.code, altCodes = detail.altCodes)
                                scope.launch {
                                    note = memory.tick(cand).text
                                    tick++
                                }
                            }
                        }
                        if (isWant) {
                            if (detail.status == "waiting") {
                                AppButton("Resume", ButtonKind.Secondary, compact = true) {
                                    scope.launch {
                                        note = memory.resumeItem(detail.id).text
                                        tick++
                                    }
                                }
                            } else {
                                AppButton("Wait for", ButtonKind.Secondary, compact = true) {
                                    waitWhoText = detail.waitingOn?.takeIf { it != "paused" }.orEmpty()
                                    showWaitDialog = true
                                }
                                AppButton("Pause", ButtonKind.Secondary, compact = true) {
                                    showPauseDialog = true
                                }
                            }
                        }
                        detail.paraAnchor?.let { anchor ->
                            AppButton("In Structure", ButtonKind.Open, compact = true) {
                                vm.openPara(anchor)
                            }
                        }
                    }
                }
            }

            // ---- Everyday GTD Controls (Tasks, Projects, Routines, Appointments) ----
            if (!detail.archived && detail.kind in setOf("Task", "Project", "Routine", "Appointment")) {
                Block("Schedule & Context") {
                    if (detail.kind in setOf("Task", "Project")) {
                        Text("Horizon", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ui.Muted)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ITEM_HORIZONS.forEach { (h, lbl) ->
                                ChoiceChip(lbl, detail.horizon?.lowercase() == h) {
                                    scope.launch {
                                        note = memory.setItemHorizon(detail.id, h, if (h == "future") null else detail.band).text
                                        tick++
                                    }
                                }
                            }
                        }
                        if (detail.horizon?.lowercase() != "future") {
                            Text("Band", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ui.Muted)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                LivingDay.TimeBand.entries.forEach { band ->
                                    ChoiceChip(band.label, detail.band?.lowercase() == band.wire) {
                                        scope.launch {
                                            note = memory.setItemHorizon(detail.id, detail.horizon ?: "today", band.wire).text
                                            tick++
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Text("Context", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ui.Muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ITEM_FITS.forEach { (f, lbl) ->
                            ChoiceChip(lbl, (detail.fit ?: "anywhere").lowercase() == f) {
                                scope.launch {
                                    note = memory.setItemFit(detail.id, f).text
                                    tick++
                                }
                            }
                        }
                    }

                    if (detail.kind in setOf("Task", "Project")) {
                        val curDue = detail.dueMs
                        Text("Deadline", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ui.Muted)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ChoiceChip("Due (firm)", curDue != null && detail.dueKind == "hard") {
                                if (curDue != null) {
                                    scope.launch { note = memory.setItemDue(detail.id, curDue, "hard").text; tick++ }
                                } else {
                                    dueDateText = clock.localDate(platform.nowMillis())
                                    dueTimeText = "18:00"
                                    dueKindDraft = "hard"
                                    showDueDialog = true
                                }
                            }
                            ChoiceChip("Target (soft)", curDue != null && detail.dueKind == "soft") {
                                if (curDue != null) {
                                    scope.launch { note = memory.setItemDue(detail.id, curDue, "soft").text; tick++ }
                                } else {
                                    dueDateText = clock.localDate(platform.nowMillis())
                                    dueTimeText = "18:00"
                                    dueKindDraft = "soft"
                                    showDueDialog = true
                                }
                            }
                            ChoiceChip("None", curDue == null && (detail.dueKind == null || detail.dueKind == "none")) {
                                scope.launch { note = memory.setItemDue(detail.id, null, "none").text; tick++ }
                            }
                            AppButton("Set date", ButtonKind.Secondary, compact = true) {
                                dueDateText = clock.localDate(curDue ?: platform.nowMillis())
                                dueTimeText = curDue?.let(memory::hhmmOf) ?: "18:00"
                                dueKindDraft = detail.dueKind?.takeIf { it in setOf("hard", "soft") } ?: "soft"
                                showDueDialog = true
                            }
                        }
                    } else if (detail.kind == "Appointment") {
                        Text("Appointment time", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ui.Muted)
                        AppButton("Edit start & end", ButtonKind.Secondary, compact = true) {
                            dueDateText = clock.localDate(detail.startsMs ?: platform.nowMillis())
                            dueTimeText = detail.startsMs?.let(memory::hhmmOf) ?: "09:00"
                            apptEndTimeText = detail.endsMs?.let(memory::hhmmOf) ?: "10:00"
                            showDueDialog = true
                        }
                    }

                    Text("Nudge (next step)", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ui.Muted)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val nowMs = platform.nowMillis()
                        val todayStr = clock.localDate(nowMs)
                        val tomorrowStr = clock.localDate(nowMs + 86_400_000L)
                        AppButton("In 1h", ButtonKind.Secondary, compact = true) {
                            scope.launch { note = memory.setItemNudge(detail.id, platform.nowMillis() + 3_600_000L).text; tick++ }
                        }
                        AppButton("18:00 today", ButtonKind.Secondary, compact = true) {
                            val at = clock.parseLocal("${todayStr}T18:00")
                            if (at != null) scope.launch { note = memory.setItemNudge(detail.id, at).text; tick++ }
                        }
                        AppButton("Tomorrow 09:00", ButtonKind.Secondary, compact = true) {
                            val at = clock.parseLocal("${tomorrowStr}T09:00")
                            if (at != null) scope.launch { note = memory.setItemNudge(detail.id, at).text; tick++ }
                        }
                        if (detail.nudgeMs != null) {
                            AppButton("Clear", ButtonKind.Text, compact = true) {
                                scope.launch { note = memory.setItemNudge(detail.id, null).text; tick++ }
                            }
                        }
                    }
                }
            }

            // ---- Project Next Actions + Add Next Action ----
            if (detail.kind == "Project" && !detail.archived) {
                Group("Next Actions (${detail.childTasks.size})") {
                    if (detail.childTasks.isEmpty()) {
                        GroupNote("Stalled: needs a Next Action.", Ui.Warn)
                    } else {
                        detail.childTasks.forEachIndexed { idx, child ->
                            val sub = listOfNotNull(
                                codeTag(child.code, if (child.pendingSync) "phone:${child.id}" else child.id),
                                child.status?.takeIf { it != "active" },
                                child.horizon,
                                child.fit?.takeIf { it.isNotBlank() }?.let { "@${it.lowercase()}" },
                                child.dueMs?.let { if (child.dueKind == "hard") "Due ${clock.describe(it)} (firm)" else "Target ${clock.describe(it)}" },
                            ).joinToString(" · ").ifBlank { null }
                            PrefRow(
                                memory.maskedTitle(child.title),
                                sub,
                                onClick = { vm.openItem(child.id, "item") },
                                last = idx == detail.childTasks.lastIndex,
                            )
                        }
                    }
                }

                Block("Add Next Action") {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = nextTaskTitle,
                            onValueChange = { nextTaskTitle = it },
                            placeholder = { Text("Next physical step…") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        AppButton("Add", ButtonKind.Done, compact = true, enabled = nextTaskTitle.isNotBlank()) {
                            val title = nextTaskTitle.trim()
                            nextTaskTitle = ""
                            scope.launch {
                                note = memory.addProjectNextAction(detail.id, title, band = detail.band, fit = detail.fit).text
                                tick++
                            }
                        }
                    }
                }
            }

            // ---- History & Activity Timeline ----
            Block("History & Activity") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (historyLoading) "Loading history…" else "${history.size} event${if (history.size == 1) "" else "s"}",
                        fontSize = 13.sp,
                        color = Ui.Muted,
                    )
                    AppButton("Refresh", ButtonKind.Secondary, compact = true) { reloadHistory++ }
                }
                if (history.isEmpty() && !historyLoading) {
                    Hint("No recorded transitions or pending local changes yet.")
                } else {
                    history.forEachIndexed { idx, entry ->
                        if (idx > 0) BlockDivider()
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(scrub(entry.title), fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                if (entry.conflicting) {
                                    Chip("Conflict", ChipKind.Bad)
                                } else if (entry.pending) {
                                    Chip("Pending sync", ChipKind.Warn)
                                }
                            }
                            val sub = listOfNotNull(
                                if (entry.atMs > 0L) clock.describe(entry.atMs) else null,
                                entry.detail.takeUnless { stealth },
                            ).joinToString(" · ")
                            if (sub.isNotBlank()) Hint(sub)
                        }
                    }
                }
            }
        }
    }
}
