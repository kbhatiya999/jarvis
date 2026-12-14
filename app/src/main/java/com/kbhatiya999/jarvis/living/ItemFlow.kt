package com.kbhatiya999.jarvis.living

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.core.memory.Candidate
import com.kbhatiya999.jarvis.core.memory.ItemHistory
import com.kbhatiya999.jarvis.core.memory.LivingDay
import com.kbhatiya999.jarvis.live
import com.kbhatiya999.jarvis.maskedTitle
import com.kbhatiya999.jarvis.observe
import com.kbhatiya999.jarvis.stealthScrub
import kotlinx.coroutines.launch

private val HORIZONS = listOf("today" to "Today", "week" to "Week", "month" to "Month", "future" to "Someday")
private val FITS = listOf("desk" to "@desk", "home" to "@home", "calls" to "@calls", "anywhere" to "@anywhere")

/** 84/9.5 One item: what it is, its dates, waiting and pause, what blocks it, its next actions and its history. */
@Composable
fun ItemPane(id: String, vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val platform = vm.jarvis.platform
    val scope = rememberCoroutineScope()
    val ws = memory.workingSet.observe()
    val catalogue = memory.catalogue.observe()
    val changes = memory.changes.entries.observe()
    val scrub = memory.stealthScrub()
    memory.settings.live()
    var note by remember(id) { mutableStateOf<String?>(null) }
    var tick by remember(id) { mutableIntStateOf(0) }
    var history by remember(id) { mutableStateOf<kotlin.collections.List<ItemHistory.Entry>>(emptyList()) }
    var panel by remember(id) { mutableStateOf("") } // "", "wait", "pause", "due", "block"
    var who by remember(id) { mutableStateOf("") }
    var why by remember(id) { mutableStateOf("") }
    var followDays by remember(id) { mutableStateOf<Int?>(3) }
    var date by remember(id) { mutableStateOf("") }
    var time by remember(id) { mutableStateOf("18:00") }
    var end by remember(id) { mutableStateOf("10:00") }
    var kind by remember(id) { mutableStateOf("soft") }
    var next by remember(id) { mutableStateOf("") }
    val detail = remember(id, tick, ws, catalogue, changes) { memory.itemDetail(id) }
    LaunchedEffect(id, tick, ws, catalogue, changes) { history = memory.loadItemHistory(id) }

    fun run(action: suspend () -> String) { scope.launch { note = action(); tick++ } }
    @Composable fun small(text: String, warn: Boolean = false) = Text(text, style = LivingType.small, color = if (warn) look.warn else look.muted)
    @Composable fun kicker(text: String) = Text(text, style = LivingType.small, color = look.accent)

    if (detail == null) {
        LivingPage("Item", host, modifier) { small("This item is not in the copy on this phone.") }
        return
    }
    val isWant = detail.kind in setOf("Task", "Project", "Routine", "Appointment")
    val isAppt = detail.kind == "Appointment"
    val status = if (detail.archived) "Archived" else if (detail.paused) "Paused" else detail.status?.replaceFirstChar { it.uppercase() } ?: "Active"

    LivingPage(memory.maskedTitle(detail.title), host, modifier, listOfNotNull(detail.code, detail.kind, status).joinToString(" · ")) {
        LayerTag(
            when (detail.kind) {
                "Project" -> Layer.PROJECT
                "Area" -> Layer.AREA
                "Appointment" -> Layer.HARD_LANDSCAPE
                "Task" -> Layer.ACTION
                else -> Layer.REFERENCE
            },
        )
        note?.let { small(scrub(it)) }
        LivingCard {
            detail.homeTitle?.takeIf { it.isNotBlank() }?.let { small("In ${memory.maskedTitle(it)}") }
            if (!stealth) {
                detail.outcome?.takeIf { it.isNotBlank() }?.let { Text("Outcome: $it", style = LivingType.body, color = look.text) }
                detail.body?.takeIf { it.isNotBlank() }?.let { Text(it, style = LivingType.body, color = look.text) }
                detail.hurdles.forEach { small("Hurdle: $it", true) }
                detail.protocols.forEach { small("If-then: $it") }
                detail.auditReason?.takeIf { it.isNotBlank() }?.let { small("Audit note: $it", true) }
            }
            if (detail.dependsOn.isNotEmpty()) small("Needs first: " + detail.dependsOn.joinToString(", ") { memory.maskedTitle(it) })
            small(
                when {
                    isAppt -> "Time: " + (detail.startsMs?.let { s -> clock.describe(s) + detail.endsMs?.takeIf { it > s }?.let { "–${memory.hhmmOf(it)}" }.orEmpty() } ?: "not set")
                    detail.kind == "Routine" -> detail.winStart?.let { "Window ${LivingDay.hhmm(it.toInt())}" + detail.winEnd?.let { e -> "–${LivingDay.hhmm(e.toInt())}" }.orEmpty() } ?: "Band: ${detail.band ?: "any"}"
                    else -> detail.dueMs?.let { (if (detail.dueKind == "hard") "Due (firm) " else "Target ") + clock.describe(it) } ?: "No deadline"
                },
            )
            detail.nudgeMs?.let { small("Nudge: ${clock.describe(it)}") }
            val wake = detail.wakeAtMs
            if (detail.waitingOn != null && !detail.paused) small("Waiting on ${if (stealth) "someone" else detail.waitingOn}" + wake?.let { " · follow up ${clock.describe(it)}" }.orEmpty(), true)
            else if (detail.paused && wake != null) small("Paused until ${clock.describe(wake)}", true)
            if (isWant && !detail.archived) LivingButtons {
                if (detail.status != "done") LivingButton("Done", primary = true) {
                    val candidate = Candidate(detail.id, if (detail.kind == "Routine") "routine" else "deadline", detail.title, detail.dueMs, detail.visibility, code = detail.code, altCodes = detail.altCodes)
                    run { memory.tick(candidate).text }
                }
                if (detail.status == "waiting") LivingButton("Resume") { run { memory.resumeItem(detail.id).text } }
                else {
                    LivingButton("Wait for") { who = detail.waitingOn?.takeIf { it != "paused" }.orEmpty(); panel = "wait" }
                    LivingButton("Pause") { panel = "pause" }
                }
                LivingButton("Blocked") { panel = "block" }
            }
        }

        if (panel == "wait") LivingCard(highlight = true) {
            kicker("Waiting on who or what")
            LivingField(who, { who = it }, "A person or a thing")
            LivingChips(listOf<Pair<Int?, String>>(null to "No follow-up", 2 to "2 days", 7 to "1 week", 14 to "2 weeks"), { it == followDays }) { followDays = it }
            LivingButtons {
                LivingButton("Save", primary = true) {
                    if (who.isNotBlank()) {
                        val name = who.trim()
                        val wake = followDays?.let { platform.nowMillis() + it * 86_400_000L }
                        panel = ""
                        run { memory.waitForItem(detail.id, name, wake).text }
                    }
                }
                LivingButton("Cancel") { panel = "" }
            }
        }
        if (panel == "pause") LivingCard(highlight = true) {
            kicker("Pause and hide for")
            LivingButtons {
                listOf(3 to "3 days", 7 to "1 week", 14 to "2 weeks", 30 to "1 month").forEach { (days, label) ->
                    LivingButton(label) { panel = ""; run { memory.pauseItem(detail.id, platform.nowMillis() + days * 86_400_000L).text } }
                }
                LivingButton("Cancel") { panel = "" }
            }
        }
        if (panel == "block") LivingCard(highlight = true) {
            kicker("What's blocking it?")
            LivingField(why, { why = it }, "Waiting on the key, too tired...", lines = 2)
            LivingButtons {
                LivingButton("Save blocker", primary = true) {
                    if (why.isNotBlank()) {
                        val reason = why.trim()
                        why = ""
                        panel = ""
                        memory.blockItem(detail.id, detail.title, reason) { note = it; tick++ }
                    }
                }
                LivingButton("Cancel") { panel = "" }
            }
        }

        if (isWant && !detail.archived) LivingCard {
            if (detail.kind == "Task" || detail.kind == "Project") {
                kicker("Horizon")
                LivingChips(HORIZONS, { detail.horizon?.lowercase() == it }) { h -> run { memory.setItemHorizon(detail.id, h, if (h == "future") null else detail.band).text } }
                if (detail.horizon?.lowercase() != "future") {
                    kicker("Time of day")
                    LivingChips(LivingDay.TimeBand.entries.map { it.wire to it.label }, { detail.band?.lowercase() == it }) { band -> run { memory.setItemHorizon(detail.id, detail.horizon ?: "today", band).text } }
                }
            }
            kicker("Context")
            LivingChips(FITS, { (detail.fit ?: "anywhere").lowercase() == it }) { f -> run { memory.setItemFit(detail.id, f).text } }
            kicker(if (isAppt) "Appointment time" else "Dates")
            LivingButtons {
                if (detail.kind == "Task" || detail.kind == "Project") {
                    LivingButton("Set date") {
                        date = clock.localDate(detail.dueMs ?: platform.nowMillis())
                        time = detail.dueMs?.let(memory::hhmmOf) ?: "18:00"
                        kind = detail.dueKind?.takeIf { it == "hard" || it == "soft" } ?: "soft"
                        panel = "due"
                    }
                    if (detail.dueMs != null) LivingButton("No deadline") { run { memory.setItemDue(detail.id, null, "none").text } }
                }
                if (isAppt) LivingButton("Edit start & end") {
                    date = clock.localDate(detail.startsMs ?: platform.nowMillis())
                    time = detail.startsMs?.let(memory::hhmmOf) ?: "09:00"
                    end = detail.endsMs?.let(memory::hhmmOf) ?: "10:00"
                    panel = "due"
                }
            }
            if (panel == "due") {
                if (!isAppt) LivingChips(listOf("hard" to "Due (firm)", "soft" to "Target (soft)"), { it == kind }) { kind = it }
                LivingField(date, { date = it }, "Date (YYYY-MM-DD)")
                LivingField(time, { time = it }, if (isAppt) "Start (HH:MM)" else "Time (HH:MM)")
                if (isAppt) LivingField(end, { end = it }, "End (HH:MM)")
                val startMs = clock.parseLocal("${date.trim()}T${time.trim().ifEmpty { "09:00" }}")
                val endMs = if (isAppt) clock.parseLocal("${date.trim()}T${end.trim()}") else null
                val valid = startMs != null && (endMs == null || endMs > startMs)
                if (!valid) small("Check the date and time.", true)
                LivingButtons {
                    LivingButton("Save date", primary = true) {
                        if (valid && startMs != null) { panel = ""; run { memory.setItemDue(detail.id, startMs, if (isAppt) "hard" else kind, endMs).text } }
                    }
                    LivingButton("Cancel") { panel = "" }
                }
            }
            kicker("Nudge")
            LivingButtons {
                val today = clock.localDate(platform.nowMillis())
                val tomorrow = clock.localDate(platform.nowMillis() + 86_400_000L)
                LivingButton("In 1h") { run { memory.setItemNudge(detail.id, platform.nowMillis() + 3_600_000L).text } }
                LivingButton("18:00 today") { clock.parseLocal("${today}T18:00")?.let { at -> run { memory.setItemNudge(detail.id, at).text } } }
                LivingButton("Tomorrow 09:00") { clock.parseLocal("${tomorrow}T09:00")?.let { at -> run { memory.setItemNudge(detail.id, at).text } } }
                if (detail.nudgeMs != null) LivingButton("Clear nudge") { run { memory.setItemNudge(detail.id, null).text } }
            }
        }

        if (detail.kind == "Project" && !detail.archived) LivingCard {
            kicker("Next actions")
            if (detail.childTasks.isEmpty()) small("Stalled: needs a next action.", true)
            detail.childTasks.forEach { child ->
                LivingRow(memory.maskedTitle(child.title), child.status?.takeIf { it != "active" }, null) { host.open(LivingRoute.Item(child.id)) }
            }
            LivingField(next, { next = it }, "Next physical step")
            LivingButtons {
                LivingButton("Add", primary = true) {
                    if (next.isNotBlank()) {
                        val title = next.trim()
                        next = ""
                        run { memory.addProjectNextAction(detail.id, title, band = detail.band, fit = detail.fit).text }
                    }
                }
            }
        }

        if (history.isNotEmpty()) LivingCard {
            kicker("History")
            history.forEach { entry ->
                Text(scrub(entry.title), style = LivingType.body, color = look.text)
                small(listOfNotNull(
                    entry.atMs.takeIf { it > 0L }?.let(clock::describe),
                    entry.detail.takeUnless { stealth },
                    if (entry.conflicting) "conflict" else if (entry.pending) "waiting to sync" else null,
                ).joinToString(" · "))
            }
        }
    }
}
