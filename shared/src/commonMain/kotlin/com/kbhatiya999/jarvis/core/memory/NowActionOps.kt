package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.ThreadIds
import com.kbhatiya999.jarvis.core.ThreadKind
import com.kbhatiya999.jarvis.core.agent.UtcClock
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.kbhatiya999.jarvis.core.Screens
import com.kbhatiya999.jarvis.core.ScreenRequest
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.memory.local.JournalReader
import com.kbhatiya999.jarvis.core.memory.local.JournalStore
import com.kbhatiya999.jarvis.core.memory.local.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import dev.freellm.Account
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.FreeRouter
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.Connection
import dev.freellm.LlmEvent
import dev.freellm.LlmExhausted
import dev.freellm.LlmRequest
import dev.freellm.RunPolicy
import dev.freellm.RunState
import dev.freellm.FreeLlm
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.ToolCall
import com.kbhatiya999.jarvis.core.memory.Memory.EditNowResult

/**
 * 76/5.16 The Now screen and the unified voice/text action helpers (nowState, blockItem, quick capture, voice commands, planning candidates, setHorizon, hand-off plan) moved out of [Memory] as extensions; [Memory] keeps each public member as a one-line forwarder.
 */

// ---- Now screen & Unified Voice/Text action helpers (Step 8.2 & 8.3)

/** Builds the 3-block `Now` state purely from the phone's cached WorkingSet + LivingDay + Readiness. */
internal fun Memory.nowStateImpl(gtdFilter: GtdContext = GtdContext.ALL): NowPicker.State {
    val ws = currentWorkingSet()
    val clock = jarvis.agent.clock
    val dayStr = clock.localDate(now)
    val startOfDayMs = clock.parseLocal("${dayStr}T00:00") ?: 0L
    val slots = ws?.let { RoutineSchedule.slots(it, dayStr, startOfDayMs, clock::localDate, effectiveAnchors(), settings.freeFromHour, settings.sleepHours) }.orEmpty()
    val slotById = slots.associateBy { it.routineId }
    val sameDay = ws != null && clock.localDate(ws.readAt) == dayStr
    val routines = ws?.let {
        (it.routines + it.ruleRoutines)
            .distinctBy { r -> r.id }
            .filter { r -> r.id in slotById.keys }
            .map { r -> if (sameDay) r else r.copy(reported = slotById[r.id]?.reported) }
    }.orEmpty()
    val input = dayInput()
    val plan = input?.let { LivingDay.build(it) }
    val nowMin = input?.nowMin ?: ((now - startOfDayMs) / 60_000L).toInt().coerceIn(0, 1439)
    val built = NowPicker.build(plan, nowMin, readyCards(), ws, routines, gtdFilter, blockedNowIds.value, ::itemDepends, now, clock::describe)
    val totalOverdue = maxOf(built.overdueNudgesCount, staleUndatedNudges().size)
    return if (totalOverdue != built.overdueNudgesCount) built.copy(overdueNudgesCount = totalOverdue) else built
}

/** Logs an Obstacle + BLOCKS edge for [id] and hides it on `Now` so the next unblocked action appears immediately. */
internal fun Memory.blockItemImpl(id: String, title: String, blocker: String, done: (String) -> Unit = {}) {
    val what = blocker.trim().ifEmpty { "blocked" }
    blockedNowIds.value = blockedNowIds.value + id
    scope.launch {
        val msg = "Blocked on “$title” (id $id): create Obstacle \"$what\" and link (Obstacle)-[:BLOCKS]->(w)."
        if (!wall && settings.neo4jConfigured && settings.graphReady) {
            try {
                graph.run(
                    "MATCH (w:Want {id: \$id}) CREATE (o:Obstacle:Note {id: randomUUID(), title: \$what, status: 'active', created_at: datetime({timezone: \$tz}), updated_at: datetime({timezone: \$tz}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) CREATE (o)-[:BLOCKS]->(w) CREATE (ev:Event {id: randomUUID(), type: 'transition', title: 'blocked by: ' + \$what, at: datetime({timezone: \$tz}), created_at: datetime({timezone: \$tz}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) CREATE (ev)-[:ABOUT]->(w) RETURN o.id AS id",
                    kotlinx.serialization.json.buildJsonObject {
                        put("id", JsonPrimitive(id))
                        put("what", JsonPrimitive(what))
                        put("tz", JsonPrimitive(currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName()))
                    },
                )
                done("Noted blocker for “$title”: “$what”.")
                return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Fall back cleanly to queuing a Note if Neo4j is unreachable.
            }
        }
        val capId = capture(msg, Source.TEXT, idWhenQueued = true)
        changes.add(PhoneChange(SaidWords.newId(), now, ChangeKind.NOTE, ChangeTarget(id, "obstacle", title), mapOf(PhoneChange.TEXT to what, PhoneChange.OP to "block"), "blocker: $what", "now"))
        addToTray(msg, Source.TEXT, "blocker: $what", listOf("captured as Obstacle + BLOCKS for Gemini"), capId)
        recomputeView()
        schedulePhoneSend()
        done("Blocked “$title” (“$what”).")
    }
}

/** <1s Rapid Capture directly into Capture / PhoneChange without waiting for consult_mind. */
internal fun Memory.quickCaptureAsyncImpl(text: String, source: Source = Source.VOICE, done: (String) -> Unit) {
    val clean = text.trim()
    if (clean.isEmpty()) return done("Nothing to capture.")
    scope.launch {
        val id = capture(clean, source, idWhenQueued = true)
        addToTray(clean, source, "captured", listOf("quick capture"), id)
        done("Captured: “${clean.take(80)}”.")
    }
}

internal fun Memory.voiceCandidates(): List<Candidate> {
    val ws = currentWorkingSet()
    return EditCandidates.build(ws, emptyList(), privateAllowed = true, justRaised = settings.wakeLog().raisedAbout)
}

internal fun Memory.resolveVoiceCandidateImpl(query: String): Candidate? {
    val q = query.trim()
    if (q.isEmpty()) return null
    val all = voiceCandidates()
    val parsedCode = WantCode.parse(q)
    val cat = projectedCatalogue().filter { !it.archived }
    if (parsedCode != null) {
        fun matchesCode(code: String?, alts: List<String>) =
            code.equals(parsedCode, ignoreCase = true) || alts.any { it.equals(parsedCode, ignoreCase = true) }
        all.firstOrNull { matchesCode(it.code, it.altCodes) }?.let { return it }
        val ws = currentWorkingSet()
        ws?.deadlines.orEmpty().firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
            return Candidate(it.id, "deadline", it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = if (it.hard) "hard" else if (it.dueMs != null) "soft" else null, nudgeMs = it.nextNudgeMs, code = it.code, altCodes = it.altCodes)
        }
        ws?.routines.orEmpty().firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
            return Candidate(it.id, "routine", it.title, null, it.visibility, code = it.code, altCodes = it.altCodes)
        }
        ws?.appointments.orEmpty().firstOrNull { it.id != null && matchesCode(it.code, it.altCodes) }?.let {
            return Candidate(it.id!!, "appointment", it.title, it.atMs, it.visibility, dueMs = it.atMs, dueKind = "hard", code = it.code, altCodes = it.altCodes)
        }
        ws?.waitingFor.orEmpty().firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
            return Candidate(it.id, "waiting", it.title, it.wakeMs, it.visibility, code = it.code, altCodes = it.altCodes)
        }
        cat.firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
            return Candidate(it.id, ParaTree.kindOf(it).lowercase(), it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = it.dueKind, nudgeMs = it.nudgeMs, code = it.code, altCodes = it.altCodes)
        }
    }
    return all.firstOrNull { it.id == q }
        ?: all.firstOrNull { it.title.equals(q, ignoreCase = true) }
        ?: all.firstOrNull { it.title.contains(q, ignoreCase = true) }
        ?: run {
            val entry = cat.firstOrNull { it.id == q }
                ?: cat.firstOrNull { it.title.equals(q, ignoreCase = true) }
                ?: cat.firstOrNull { it.title.contains(q, ignoreCase = true) }
                ?: return null
            Candidate(entry.id, ParaTree.kindOf(entry).lowercase(), entry.title, entry.dueMs, entry.visibility, dueMs = entry.dueMs, dueKind = entry.dueKind, nudgeMs = entry.nudgeMs, code = entry.code, altCodes = entry.altCodes)
        }
}

/** Unified voice execution of mark / working_on_it through the exact same EditWrites/PhoneEdits sink as text chat. */
internal fun Memory.voiceMarkImpl(itemQuery: String, outcome: String, what: String = "", done: (String) -> Unit) {
    val norm = outcome.trim().lowercase()
    val c = resolveVoiceCandidate(itemQuery)
    if (c == null) return done("I could not find “$itemQuery” in memory. Say the item's full title or capture it first.")
    scope.launch {
        val res = if (norm == "working" || norm == "working_on_it") {
            val calls = listOf(tool(EditTools.WORKING, "id" to c.id, "note" to what.ifBlank { "working on it" }))
            val made = runLock.withLock { applyCalls(calls, listOf(c), "", Source.VOICE, currentWorkingSet()) }
            EditNowResult(made.wrote, made.lines.joinToString(" "))
        } else {
            val targetKind = if (what.trim().equals("reminder", ignoreCase = true)) "reminder" else "task"
            val calls = listOf(tool(EditTools.MARK, "id" to c.id, "outcome" to norm, "note" to "$norm by voice", "what" to targetKind))
            val made = runLock.withLock { applyCalls(calls, listOf(c), "", Source.VOICE, currentWorkingSet()) }
            EditNowResult(made.wrote, made.lines.joinToString(" "))
        }
        if (res.ok && norm == "done") recordActed(c.id, c.title)
        done(res.text)
    }
}

/** Unified voice reminder backed by :Want.next_nudge_at / PhoneChange + exact OS alarm delivery. */
internal fun Memory.voiceRemindImpl(text: String, atLocal: String, aboutQuery: String? = null, dueKind: String? = null, done: (String) -> Unit) {
    val clean = text.trim()
    if (clean.isEmpty()) return done("What should I remind you about?")
    val about = aboutQuery?.let(::resolveVoiceCandidate)
    val args = buildList {
        add("text" to clean)
        add("at" to atLocal.trim())
        if (about != null) add("about" to about.id)
        if (!dueKind.isNullOrBlank()) add("due_kind" to dueKind.trim().lowercase())
        else if (ReminderFollowUp.isReadyByText(clean)) add("due_kind" to "hard")
    }.toTypedArray()
    scope.launch {
        val made = runLock.withLock {
            applyCalls(listOf(tool(EditTools.REMIND, *args)), listOfNotNull(about), clean, Source.VOICE, currentWorkingSet())
        }
        done(made.lines.joinToString(" "))
    }
}

/** Unified voice deferral / postpone on :Want.next_nudge_at / PhoneChange. */
internal fun Memory.voicePostponeImpl(itemQuery: String, untilLocal: String, reason: String? = null, done: (String) -> Unit) {
    val c = resolveVoiceCandidate(itemQuery)
        ?: return done("I could not find “$itemQuery” to move. Which item did you mean?")
    scope.launch {
        val made = runLock.withLock {
            applyCalls(listOf(tool(EditTools.POSTPONE, "id" to c.id, "until" to untilLocal.trim(), "reason" to (reason?.trim().orEmpty().ifEmpty { "moved by voice" }))), listOf(c), "", Source.VOICE, currentWorkingSet())
        }
        done(made.lines.joinToString(" "))
    }
}

/** Unified voice cancel reminder on :Want / PhoneChange. */
internal fun Memory.voiceCancelReminderImpl(itemQuery: String, done: (String) -> Unit) {
    val c = resolveVoiceCandidate(itemQuery)
        ?: return done("I could not find “$itemQuery” to cancel its reminder.")
    scope.launch {
        val made = runLock.withLock {
            applyCalls(listOf(tool(EditTools.CANCEL_TALK, "id" to c.id)), listOf(c), "", Source.VOICE, currentWorkingSet())
        }
        done(made.lines.joinToString(" "))
    }
}

/** Context-filtered GTD Next Actions text for Live Voice. */
internal fun Memory.nextActionsTextImpl(context: String?): String {
    val ctx = when (context?.trim()?.lowercase()?.removePrefix("@")) {
        "desk" -> GtdContext.DESK
        "home" -> GtdContext.HOME
        "calls", "call" -> GtdContext.CALLS
        "anywhere" -> GtdContext.ANYWHERE
        else -> GtdContext.ALL
    }
    val state = nowState(ctx)
    val picks = listOfNotNull(state.primary) + state.alternates
    if (picks.isEmpty()) return state.clearLine
    val header = if (ctx == GtdContext.ALL) "Top next actions:" else "Next actions for ${ctx.label}:"
    return header + " " + picks.joinToString("; ") { p -> p.title + (p.tip?.let { " ($it)" } ?: "") }
}

/** Reads or queues a GTD Waiting For item by voice. */
internal fun Memory.voiceWaitingForImpl(addText: String?, person: String?, done: (String) -> Unit) {
    val text = addText?.trim().orEmpty()
    if (text.isEmpty()) {
        val wf = currentWorkingSet()?.waitingFor.orEmpty()
        return done(if (wf.isEmpty()) "Nothing is in Waiting For right now." else "Waiting for: " + wf.take(8).joinToString("; ") { w -> w.title + (w.person?.let { " (on $it)" } ?: "") })
    }
    val who = person?.trim()?.takeIf { it.isNotEmpty() }?.let { " (waiting on $it)" }.orEmpty()
    val msg = "Waiting for: $text$who"
    scope.launch {
        val id = capture(msg, Source.VOICE, idWhenQueued = true)
        changes.add(PhoneChange(SaidWords.newId(), now, ChangeKind.NOTE, ChangeTarget(null, "waiting_for", text.take(120)), mapOf(PhoneChange.TEXT to msg), msg, "voice"))
        addToTray(msg, Source.VOICE, "waiting for", listOf("queued for GTD waiting_for"), id)
        recomputeView()
        done("Added to Waiting For: $text$who.")
    }
}

/** Reads or queues a BuJo Future Log (Someday / Maybe) entry by voice. */
internal fun Memory.voiceFutureLogImpl(text: String?, done: (String) -> Unit) {
    val clean = text?.trim().orEmpty()
    if (clean.isEmpty()) {
        val items = futureLog()
        return done(if (items.isEmpty()) "Future log is empty." else "Future log: " + items.take(10).joinToString("; ") { it.title })
    }
    val msg = "Put in Future log (horizon 'future', no date): $clean"
    scope.launch {
        val id = capture(msg, Source.VOICE, idWhenQueued = true)
        addToTray(msg, Source.VOICE, "future log", listOf("parked without fake dates"), id)
        done("Parked in Future log: “${clean.take(80)}”.")
    }
}

/** Summarizes current anchor window and open prerequisites for Live Voice. */
internal fun Memory.voiceReadinessImpl(): String {
    val state = nowState()
    val p = state.anchors.prereq?.label?.let { " Open prerequisite: $it." }.orEmpty()
    val r = if (state.routines.openCount > 0) " ${state.routines.openCount} routine(s) left today." else ""
    return state.anchors.line + p + r
}

internal fun Memory.resolvePlanningCandidate(query: String): Candidate? {
    val q = query.trim()
    if (q.isEmpty()) return null
    val vc = voiceCandidates()
    val ws = currentWorkingSet()
    val cat = projectedCatalogue().filter { !it.archived }
    val parsedCode = WantCode.parse(q)
    if (parsedCode != null) {
        fun matchesCode(code: String?, alts: List<String>) =
            code.equals(parsedCode, ignoreCase = true) || alts.any { it.equals(parsedCode, ignoreCase = true) }
        vc.firstOrNull { matchesCode(it.code, it.altCodes) }?.let { return it }
        ws?.deadlines.orEmpty().firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
            return Candidate(it.id, "deadline", it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = if (it.hard) "hard" else if (it.dueMs != null) "soft" else null, nudgeMs = it.nextNudgeMs, code = it.code, altCodes = it.altCodes)
        }
        ws?.routines.orEmpty().firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
            return Candidate(it.id, "routine", it.title, null, it.visibility, code = it.code, altCodes = it.altCodes)
        }
        cat.firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
            return Candidate(it.id, ParaTree.kindOf(it).lowercase(), it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = it.dueKind, nudgeMs = it.nudgeMs, code = it.code, altCodes = it.altCodes)
        }
    }
    vc.firstOrNull { it.id == q }?.let { return it }
    vc.firstOrNull { it.title.equals(q, ignoreCase = true) }?.let { return it }
    ws?.deadlines.orEmpty().firstOrNull { it.id == q }?.let { return Candidate(it.id, "deadline", it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = if (it.hard) "hard" else if (it.dueMs != null) "soft" else null, nudgeMs = it.nextNudgeMs, code = it.code, altCodes = it.altCodes) }
    ws?.deadlines.orEmpty().firstOrNull { it.title.equals(q, ignoreCase = true) }?.let { return Candidate(it.id, "deadline", it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = if (it.hard) "hard" else if (it.dueMs != null) "soft" else null, nudgeMs = it.nextNudgeMs, code = it.code, altCodes = it.altCodes) }
    cat.firstOrNull { it.id == q }?.let { return Candidate(it.id, ParaTree.kindOf(it).lowercase(), it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = it.dueKind, nudgeMs = it.nudgeMs, code = it.code, altCodes = it.altCodes) }
    cat.firstOrNull { it.title.equals(q, ignoreCase = true) }?.let { return Candidate(it.id, ParaTree.kindOf(it).lowercase(), it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = it.dueKind, nudgeMs = it.nudgeMs, code = it.code, altCodes = it.altCodes) }
    vc.firstOrNull { it.title.contains(q, ignoreCase = true) }?.let { return it }
    ws?.deadlines.orEmpty().firstOrNull { it.title.contains(q, ignoreCase = true) }?.let { return Candidate(it.id, "deadline", it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = if (it.hard) "hard" else if (it.dueMs != null) "soft" else null, nudgeMs = it.nextNudgeMs, code = it.code, altCodes = it.altCodes) }
    cat.firstOrNull { it.title.contains(q, ignoreCase = true) }?.let { return Candidate(it.id, ParaTree.kindOf(it).lowercase(), it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = it.dueKind, nudgeMs = it.nudgeMs, code = it.code, altCodes = it.altCodes) }
    return null
}

/**
 * 42/2.2 Moves [itemQueryOrId] to [horizon] (`today | week | month | future`) and optional approximate time [band] (`morning | afternoon | evening | night`).
 * Uses `ChangeKind.REORG` (`op = "set_horizon"`) on Skill v19+ (`Contract.F_DAY_PLAN`), and downgrades gracefully on Skill v18 to `ChangeKind.NOTE` + `Capture` so `Overlay` still updates immediately.
 */
internal suspend fun Memory.setHorizonImpl(itemQueryOrId: String, horizon: String, band: String? = null, source: Source = Source.TEXT): EditNowResult = runLock.withLock {
    val toHorizon = horizon.trim().lowercase()
    if (toHorizon !in setOf("today", "week", "month", "future")) {
        return@withLock EditNowResult(false, "Horizon must be today, week, month, or future.")
    }
    val rawBand = band?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    val parsedBand = if (rawBand != null) {
        LivingDay.TimeBand.parse(rawBand) ?: return@withLock EditNowResult(false, "Time band must be morning, afternoon, evening, or night.")
    } else null
    val effectiveBand = if (toHorizon == "future") null else parsedBand
    val candidate = resolvePlanningCandidate(itemQueryOrId)
        ?: return@withLock EditNowResult(false, "I could not find “$itemQueryOrId” in memory.")
    if (!wall && (!settings.neo4jConfigured || !settings.graphReady)) {
        return@withLock EditNowResult(false, "Your memory is not connected, so nothing was changed.")
    }
    val ws = currentWorkingSet()
    val catEntry = catalogueItems().firstOrNull { it.id == candidate.id }
    val dlEntry = ws?.deadlines.orEmpty().firstOrNull { it.id == candidate.id }
    val dayStartMs = dayStart()
    val isoDow = RoutineSchedule.Day.parse(jarvis.agent.clock.localDate(now))?.isoDow ?: 1
    val bandWindow = if (effectiveBand != null && dayStartMs != null) {
        LivingDay.band(
            effectiveBand,
            effectiveAnchors(),
            isoDow,
            settings.sleepHours.takeIf { it > 0 },
            settings.freeFromHour.takeIf { it > 0 },
        )
    } else null
    val bandStartMs = if (bandWindow != null && dayStartMs != null) dayStartMs + bandWindow.startMin * 60_000L else null
    val bandEndMs = if (bandWindow != null && dayStartMs != null) dayStartMs + bandWindow.endMin * 60_000L else null
    val atMs = when {
        bandStartMs == null || bandEndMs == null -> null
        bandEndMs <= now -> bandStartMs
        else -> maxOf(bandStartMs, now + 60_000L).coerceAtMost(bandEndMs)
    }
    val kindLabel = catEntry?.let { ParaTree.kindOf(it) } ?: candidate.kind.replaceFirstChar { it.uppercase() }
    val vis = catEntry?.visibility ?: dlEntry?.visibility ?: candidate.visibility
    val target = ChangeTarget(candidate.id, kindLabel, candidate.title, vis)
    val reorgTarget = ReorgRequest.Target(candidate.id, candidate.title, kindLabel)
    val preview = ReorgRequest.horizonPreview(
        reorgTarget,
        toHorizon,
        effectiveBand?.wire,
        atMs,
        bandEndMs,
        catalogueItems(),
        jarvis.agent.clock::describe,
    )
    val values = LinkedHashMap(preview.values).apply {
        put(PhoneChange.TEXT, candidate.title)
        (catEntry?.fit ?: dlEntry?.fit)?.takeIf { it.isNotBlank() }?.let { put("fit", it) }
        val crit = catEntry?.criticality ?: dlEntry?.criticality ?: 0
        if (crit > 0) put("crit", crit.toString())
        val hard = (catEntry?.dueKind == "hard") || (dlEntry?.hard == true)
        if (hard) put("hard", "true")
        (catEntry?.dueMs ?: dlEntry?.dueMs ?: candidate.whenMs)?.let { put("due_ms", it.toString()) }
    }
    val sourceLabel = when (source) {
        Source.VOICE -> "voice"
        Source.WAKE -> "wake"
        Source.NOTIFICATION -> "notification"
        Source.SYNC -> "sync"
        Source.TEXT -> "day_plan"
    }
    val changeId = "reorg:${SaidWords.newId()}"
    val why = "horizon -> $toHorizon" + (effectiveBand?.let { " (${it.wire})" } ?: "")

    // 74/1.1 a move with no time band is one allowlisted scalar: the phone writes it itself and nothing waits for Gemini.
    if (wall && effectiveBand == null && writeHorizonDirect(candidate.id, candidate.title, catEntry, toHorizon, why, sourceLabel)) {
        val synth = PhoneChange(changeId, now, ChangeKind.REORG, target, values, why, sourceLabel)
        patchWs { cur ->
            com.kbhatiya999.jarvis.core.memory.local.Overlay.apply(cur, listOf(synth), now, catalogueItems(), jarvis.agent.clock::localDate).view
        }
        patchCatalogue { cur -> com.kbhatiya999.jarvis.core.memory.local.Overlay.projectCatalogue(cur, listOf(synth), now) }
        if (toHorizon == "future") jarvis.agent.timedReminders.cancelForAbout(candidate.id)
        recomputeView()
        planNextWake()
        return@withLock EditNowResult(true, "Moved “${candidate.title}” to $toHorizon.")
    }

    if (!wall) {
        val sets = buildList {
            add("w.horizon = \$to")
            if (effectiveBand != null) add("w.time_anchor = \$band")
            if (atMs != null && atMs > now) {
                add("w.next_nudge_at = datetime({epochMillis: \$atMs})")
                if (bandEndMs != null) add("w.window_end = datetime({epochMillis: \$winEnd})")
            }
            add("w.updated_at = datetime({epochMillis: \$now})")
        }.joinToString(", ")
        val nudgeClause = if (atMs != null && atMs > now) {
            " CREATE (ne:Event {id: randomUUID(), type: 'nudge_planned', action: coalesce(w.nudge_action, 'check-in'), title: coalesce(\$band, \$to), due_at: datetime({epochMillis: \$atMs}), at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) CREATE (ne)-[:ABOUT]->(w)"
        } else ""
        val cypher = "MATCH (w:Want {id: \$id}) SET $sets CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) CREATE (ev)-[:ABOUT]->(w)$nudgeClause RETURN w.id AS id"
        val params = kotlinx.serialization.json.buildJsonObject {
            put("id", JsonPrimitive(candidate.id))
            put("to", JsonPrimitive(toHorizon))
            put("why", JsonPrimitive(why))
            effectiveBand?.let { put("band", JsonPrimitive(it.wire)) }
            if (atMs != null && atMs > now) {
                put("atMs", JsonPrimitive(atMs))
                bandEndMs?.let { put("winEnd", JsonPrimitive(it)) }
            }
            put("now", JsonPrimitive(now))
        }
        try {
            graph.run(cypher, params, write = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            queue.add(com.kbhatiya999.jarvis.core.memory.local.QueuedWrite("horizon:${candidate.id}", "horizon", cypher, params, now))
        }
        val synth = PhoneChange(changeId, now, ChangeKind.REORG, target, values, why, sourceLabel)
        patchWs { cur ->
            com.kbhatiya999.jarvis.core.memory.local.Overlay.apply(cur, listOf(synth), now, catalogueItems(), jarvis.agent.clock::localDate).view
        }
        patchCatalogue { cur ->
            com.kbhatiya999.jarvis.core.memory.local.Overlay.projectCatalogue(cur, listOf(synth), now)
        }
    } else if (Contract.supports(ws?.handshake, Contract.F_DAY_PLAN)) {
        changes.add(PhoneChange(changeId, now, ChangeKind.REORG, target, values, why, sourceLabel))
    } else {
        val captureSentence = preview.request
        val talk = com.kbhatiya999.jarvis.core.Talk(now).apply {
            where = sourceLabel
            proposals = listOf(preview.proposal)
            endTurn(now, captureSentence, "")
        }
        recordCapture(talk, ChangeKind.NOTE, sourceLabel, target, captureSentence, values)
        capture(captureSentence, source, idWhenQueued = true)
        val c = Inbox.of(talk, now)
        if (c != null) {
            if (settings.neo4jConfigured && settings.graphReady) captures.add(c)
            addToTray(captureSentence, source, why, listOf("horizon change for Gemini v18"), c.id)
        }
    }

    if (toHorizon == "future") {
        jarvis.agent.timedReminders.cancelForAbout(candidate.id)
    } else if (atMs != null && atMs > now) {
        jarvis.agent.timedReminders.armForStep("${candidate.title} (${effectiveBand?.wire ?: toHorizon})", atMs, "phone:$changeId", candidate.id)
    }
    recomputeView()
    planNextWake()
    schedulePhoneSend()
    val bandNote = effectiveBand?.let { " (${it.label})" } ?: ""
    return@withLock EditNowResult(true, "Moved “${candidate.title}” to $toHorizon$bandNote.")
}

/**
 * 74/1.1 The Tier A horizon write. False (nothing written, the caller takes the `PhoneChange` path) when the item is not eligible, the graph is not ready or
 * the write does not land, or when an earlier move of this item still waits for Gemini: it would be applied after this one and undo it.
 */
private suspend fun Memory.writeHorizonDirect(
    itemId: String,
    title: String,
    entry: com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry?,
    horizon: String,
    why: String,
    source: String,
): Boolean {
    if (entry == null || !settings.neo4jConfigured || !settings.graphReady) return false
    if (changes.all().any { it.waiting && it.kind == ChangeKind.REORG && it.target.id == itemId }) return false
    val spec = DirectKnob.Spec(summary = why, newHorizon = horizon)
    if (!TieredWall.canApplyDirectNode(itemId, spec, entry)) return false
    val t0 = now
    val w = TieredWall.buildDirectNodeWrite(
        changeId = "tier-a:horizon:$itemId:$t0",
        itemId = itemId,
        title = title,
        targetKind = ParaTree.kindOf(entry),
        visibility = entry.visibility,
        source = source,
        why = why,
        spec = spec,
        nowMs = t0,
    )
    return try {
        graph.run(w.statement, w.params, write = true).rows.isNotEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        JarvisLog.w("TieredWall", "Tier A horizon write failed for $itemId; kept for Gemini", e)
        false
    }
}

/** 42/2.3 Voice wrapper for [setHorizon] called by `Tools.SET_HORIZON`. */
internal fun Memory.voiceSetHorizonImpl(itemQueryOrId: String, horizon: String, band: String? = null, done: (String) -> Unit) {
    scope.launch {
        val res = setHorizon(itemQueryOrId, horizon, band, Source.VOICE)
        done(res.text)
    }
}

/** 47/2.1 Runs the idempotent `<KIND>-<num>` backfill across all existing `:Want` nodes when Neo4j is ready; returns total items newly assigned. */
internal suspend fun Memory.backfillWantCodesImpl(): Int {
    if (!settings.neo4jConfigured || !settings.graphReady) return 0
    val tz = currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName()
    var total = 0
    val params = buildJsonObject { put("tz", JsonPrimitive(tz)) }
    for (q in WantCode.backfillQueries()) {
        val r = graph.run(q, params, write = true)
        val n = r.rows.firstOrNull()?.let { row -> r.fields.zip(row).toMap()["assigned"] as? JsonPrimitive }?.contentOrNull?.toIntOrNull() ?: 0
        total += n
    }
    return total
}

/**
 * 42/2.3 Reads `dayPlan()` free slots, resolved `LivingDay.bands(...)`, open today routines (plus matching hurdles/ways),
 * current `today` focus picks, `week` candidates, active Projects' `nextTask`, and stalled Projects (`openTasks == 0`).
 */
internal fun Memory.planningCandidatesImpl(filter: String? = null): String {
    val f = filter?.trim()?.lowercase()?.ifEmpty { null } ?: "all"
    val ws = currentWorkingSet()
    val cat = catalogueItems().filter { !it.archived && (it.status == null || it.status == "active") }
    if (ws == null && cat.isEmpty()) return "Memory has not been read yet, so no planning candidates are cached."

    val plan = dayPlan()
    val bands = resolvedBands()
    val slots = todaySlots(ws)
    val openRoutines = slots.filter { it.open }
    val hurdles = ws?.hurdles.orEmpty()
    val todayPicks = ws?.deadlines.orEmpty().filter { it.horizon == "today" && !NowPicker.isStaleUndatedNudge(it, now) }
    val otherDeadlines = ws?.deadlines.orEmpty().filter { it.horizon != "today" && it.horizon != "future" && !NowPicker.isStaleUndatedNudge(it, now) }
    val todayIds = todayPicks.map { it.id }.toSet()

    val weekItems = cat.filter { it.horizon == "week" && "Goal" !in it.kinds && it.id !in todayIds }
        .sortedWith(
            compareByDescending<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> { it.criticality }
                .thenByDescending { it.essential }
                .thenBy { it.dueMs ?: Long.MAX_VALUE }
                .thenBy { it.title.lowercase() },
        )
    val weekIds = weekItems.map { it.id }.toSet()
    val projectNextTasks = cat.filter { "Project" in it.kinds && it.status == "active" && !it.nextTask.isNullOrBlank() && it.id !in todayIds && it.id !in weekIds }
    val stalledProjects = cat.filter { "Project" in it.kinds && it.status == "active" && it.openTasks == 0 }

    val parts = ArrayList<String>()
    if (f == "all" || f == "today") {
        val bandsLine = "Bands: " + bands.joinToString(", ") { "${it.band.label} ${LivingDay.hhmm(it.startMin)}–${LivingDay.hhmm(it.endMin)}" }
        val freeLine = when {
            plan != null && plan.free.isNotEmpty() -> "Free slots: " + plan.free.joinToString(", ") { LivingDay.freeLine(it) }
            plan?.freeNote != null -> "Free slots: ${plan.freeNote}"
            else -> "Free slots: none open"
        }
        parts += "$bandsLine. $freeLine."
        if (openRoutines.isNotEmpty()) {
            val rText = openRoutines.take(6).joinToString("; ") { s ->
                val ess = if (s.essential) " (essential)" else ""
                val win = if (s.startMs != null && s.endMs!! != null) " ${hhmmOf(s.startMs!!)}–${hhmmOf(s.endMs!!)}" else ""
                val h = hurdles.firstOrNull { it.matches(s.routineId, s.title) }?.let { hurdle ->
                    val way = hurdle.ways.firstOrNull()?.takeIf { it.isNotBlank() }?.let { "; way: $it" } ?: ""
                    " [hurdle: ${hurdle.title}$way]"
                }.orEmpty()
                "${s.title}$ess$win$h"
            }
            parts += "Open today routines: $rText."
        }
        if (todayPicks.isNotEmpty()) {
            val tText = todayPicks.take(6).joinToString("; ") { d ->
                val meta = listOfNotNull(d.timeAnchor?.let { "band $it" }, d.fit?.let { "@$it" }).joinToString(", ")
                val h = hurdles.firstOrNull { it.matches(d.id, d.title) }?.let { hurdle ->
                    val way = hurdle.ways.firstOrNull()?.takeIf { it.isNotBlank() }?.let { "; way: $it" } ?: ""
                    " [hurdle: ${hurdle.title}$way]"
                }.orEmpty()
                "${d.title} (id ${d.id}${if (meta.isNotEmpty()) ", $meta" else ""})$h"
            }
            parts += "Today focus picks: $tText."
        }
        if (otherDeadlines.isNotEmpty()) {
            val dText = otherDeadlines.take(4).joinToString("; ") { d ->
                val due = d.dueMs?.let { ", due ${jarvis.agent.clock.describe(it)}" }.orEmpty()
                "${d.title} (id ${d.id}$due)"
            }
            parts += "Due soon: $dText."
        }
    }
    if (f == "all" || f == "week") {
        if (weekItems.isNotEmpty()) {
            val wText = weekItems.take(8).joinToString("; ") { e ->
                val meta = listOfNotNull(e.fit?.let { "@$it" }, e.nextTask?.let { "next: $it" }).joinToString(", ")
                "${e.title} (id ${e.id}${if (meta.isNotEmpty()) ", $meta" else ""})"
            }
            parts += "Week candidates: $wText."
        }
        if (projectNextTasks.isNotEmpty()) {
            val pText = projectNextTasks.take(6).joinToString("; ") { p -> "${p.title} (id ${p.id}, next task: ${p.nextTask})" }
            parts += "Active projects' next tasks: $pText."
        }
    }
    if (f == "all" || f == "stalled") {
        if (stalledProjects.isNotEmpty()) {
            val sText = stalledProjects.take(8).joinToString("; ") { p -> "${p.title} (id ${p.id}, 0 open tasks)" }
            parts += "Stalled projects: $sText."
        } else if (f == "stalled") {
            parts += "No stalled projects."
        }
    }
    return parts.joinToString(" ").ifBlank { "No planning candidates found." }
}

/** 42/3.2 + 56/1.2 Active Projects with zero active/waiting Task or Routine next actions from cached Catalogue. */
internal fun Memory.stalledProjectsImpl(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> {
    val all = projectedCatalogue()
    val now = jarvis.platform.nowMillis()
    // 96/2.7 the one stalled rule: no open next action, no open waiting-for, no upcoming linked calendar event
    val dated = all.filter { "Appointment" in it.kinds && (it.startsMs ?: 0) > now }.mapNotNull { it.homeId }.toSet()
    return all
        .filter { !it.archived && it.status == "active" && "Project" in it.kinds && (it.nextActions ?: it.openTasks) == 0 && it.waitingOn == null && it.id !in dated }
        .sortedWith(compareByDescending<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> { it.criticality }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
}

/** 56/1.2 Non-archived items flagged with `audit_mark` in Neo4j for calm visibility on Review & Item Detail. */
internal fun Memory.auditMarkedItemsImpl(privateAllowed: Boolean = true): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = projectedCatalogue()
    .filter { !it.archived && !it.auditMark.isNullOrBlank() && (privateAllowed || it.visibility == "normal") }
    .sortedBy { it.title.lowercase() }

/** 42/3.1 Active `week`-horizon Tasks/Projects not already scheduled as `today`. */
internal fun Memory.weekPlanCandidatesImpl(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> {
    val todayIds = currentWorkingSet()?.deadlines.orEmpty().filter { it.horizon == "today" }.map { it.id }.toSet()
    return projectedCatalogue()
        .filter { !it.archived && (it.status == null || it.status == "active") && it.horizon == "week" && "Goal" !in it.kinds && it.id !in todayIds }
        .sortedWith(compareByDescending<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> { it.criticality }.thenByDescending { it.essential }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
}

/** 42/3.1 Active Projects whose `nextTask` is ready to pick for Today. */
internal fun Memory.projectNextTaskCandidatesImpl(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> {
    val todayIds = currentWorkingSet()?.deadlines.orEmpty().filter { it.horizon == "today" }.map { it.id }.toSet()
    val weekIds = weekPlanCandidates().map { it.id }.toSet()
    return projectedCatalogue()
        .filter { !it.archived && "Project" in it.kinds && it.status == "active" && !it.nextTask.isNullOrBlank() && it.id !in todayIds && it.id !in weekIds }
        .sortedWith(compareByDescending<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> { it.criticality }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
}

/** 42/3.1 + 42/3.2 Plain Lookahead warning rows over [days] (overload, squeeze, conflict, idle — no point bars). */
internal fun Memory.lookaheadWarningsImpl(days: Int = 14): List<Pair<RoutineSchedule.Day, Lookahead.Flag>> =
    lookaheadPlan(days)?.flags.orEmpty()

/** 42/3.2 Anytime Weekly Review queueing (outside Sunday evening too), bundling steps, warnings, and stalled projects for Gemini. */
internal fun Memory.startPlanWeekImpl(done: (String) -> Unit = {}) {
    val due = reviewsVisible().firstOrNull { it.kind == Reviews.Kind.WEEK }
    if (due != null) { startReview(due, done); return }
    val recordable = Contract.supports(currentWorkingSet()?.handshake, Contract.F_REVIEWS)
    val synthetic = Reviews.Due(
        key = "week:manual:${jarvis.agent.clock.localDate(now)}",
        kind = Reviews.Kind.WEEK,
        title = "Plan the week",
        why = "Weekly review & week planning",
    )
    askGeminiNowAsync(Reviews.request(synthetic, reviewPack(synthetic), recordable), null, open = false, done = done)
}

/**
 * 42/3.4 + 56/1.2 1-tap Gemini planning/audit bridge from `"day-plan"` (`mode = "day"`) or `"review"` (`mode = "week"` | `"audit"`):
 * flushes pending `PhoneChange`s / `Capture`s, appends a concise live prompt bundle, and launches Gemini directly in foreground.
 */
internal suspend fun Memory.handOffPlanImpl(mode: String, target: GeminiTarget = GeminiTarget.DEFAULT): String {
    val normalized = when (mode.trim().lowercase()) {
        "week" -> "week"
        "audit" -> "audit"
        else -> "day"
    }
    if (handOffHost == null) return "This device cannot open Gemini."
    val summary = buildString {
        when (normalized) {
            "day" -> {
                append("Help me plan my day (${jarvis.agent.clock.localDate(now)}). ")
                val bands = resolvedBands().joinToString(", ") { "${it.band.label} ${LivingDay.hhmm(it.startMin)}-${LivingDay.hhmm(it.endMin)}" }
                append("Time bands: $bands. ")
                append(planningCandidates("all"))
            }
            "audit" -> {
                val marked = auditMarkedItems()
                val stalled = stalledProjects()
                val health = paraTree().health
                val pacer = settings.attentionPacer()
                val neglect = settings.neglect()
                val slipped = buildList {
                    pacer.records.filter { it.consecutiveIgnores >= CoachingModes.RESCUE_IGNORE_THRESHOLD }.forEach { rec ->
                        val id = rec.key.substringBefore(':').substringBefore('|')
                        if (id.isNotBlank()) add(id)
                    }
                    neglect.entries.filter { maxOf(it.count, it.postponed) >= CoachingModes.RESCUE_IGNORE_THRESHOLD && it.visibility == "normal" }.forEach {
                        add(if (it.title.isNotBlank()) "${it.title} (${it.id})" else it.id)
                    }
                    stalled.take(4).forEach { add("${it.title} (${it.id})") }
                }.distinct()
                append(
                    GeminiPromptComposer.composeGraphAudit(
                        markedCount = marked.size,
                        activeProjects = health.activeProjects,
                        projectCap = ParaHealth.ACTIVE_PROJECT_CAP,
                        stalledCount = stalled.size,
                        unhomedCount = health.noHome.size,
                        twoHomesCount = health.twoHomes.size,
                        slippedItems = slipped,
                        nowLocal = jarvis.agent.clock.nowForPrompt(),
                    ),
                )
            }
            else -> {
                append("Help me plan my week (${jarvis.agent.clock.localDate(now)}): ")
                val steps = weeklyReviewSteps().joinToString("; ") { "${it.title}: ${it.summary}" }
                append("Review snapshot: $steps. ")
                val warnings = lookaheadWarnings(14).take(6).joinToString("; ") { "${dayName(it.first)}: ${it.second.text}" }
                if (warnings.isNotEmpty()) append("Warnings: $warnings. ")
                val stalled = stalledProjects().take(6).joinToString(", ") { it.title }
                if (stalled.isNotEmpty()) append("Stalled projects (0 open tasks): $stalled. ")
                reviewsVisible().firstOrNull { it.kind == Reviews.Kind.WEEK }?.let { due ->
                    settings.markReviewHandled(due.key, now)
                }
            }
        }
    }
    queueOnce(summary, if (normalized == "audit") "audit: full PARA + GTD graph audit & WOOP seeds" else "plan: $normalized planning session")
    return if (normalized == "audit") handOffBacklog(target, interactive = true, autoReturn = true) else handOffBacklog(target, interactive = true)
}

internal fun Memory.result(text: String) = JsonObject(mapOf("result" to JsonPrimitive(text)))

internal fun Memory.error(text: String) = JsonObject(mapOf("error" to JsonPrimitive(text)))

// ---- 84/6.1 Living world UI phone-data bridges ----

internal fun Memory.livingCatalogueImpl(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> =
    projectedCatalogue()

internal fun Memory.livingCanWriteDirectImpl(): Boolean =
    enabled && settings.neo4jConfigured && settings.graphReady && !isMemorySignedOut() &&
        (now - graphDownAt > Memory.GRAPH_RETRY_MS)

internal fun Memory.livingApplyDirectImpl(
    id: String,
    spec: DirectKnob.Spec,
    op: ReorgRequest.Op?,
    opTo: String? = null,
    untilMs: Long? = null,
    markDone: Boolean = false,
    cancelTimer: Boolean = false,
): Boolean {
    val cleanId = id.trim()
    if (cleanId.isEmpty() || !enabled) return false
    val entry = projectedCatalogue().firstOrNull { it.id == cleanId }
    if (!TieredWall.canApplyDirectNode(cleanId, spec, entry)) return false
    if (changes.all().any { it.waiting && it.kind == ChangeKind.REORG && it.target.id == cleanId }) return false
    val e = entry ?: return false
    val t0 = jarvis.platform.nowMillis()
    val kind = ParaTree.kindOf(e)
    val changeId = "tier-a:living:$cleanId:$t0"
    val synth = when {
        markDone -> PhoneChange(
            id = changeId,
            at = t0,
            kind = ChangeKind.DONE,
            target = ChangeTarget(cleanId, kind, e.title, e.visibility),
            values = mapOf(
                PhoneChange.OUTCOME to "done",
                PhoneChange.FOR_DATE to jarvis.agent.clock.localDate(t0),
            ),
            why = spec.summary.ifBlank { "done" },
            source = "living",
        )
        op != null -> PhoneChange(
            id = changeId,
            at = t0,
            kind = ChangeKind.REORG,
            target = ChangeTarget(cleanId, kind, e.title, e.visibility),
            values = buildMap {
                put(PhoneChange.OP, op.wire)
                if (opTo != null) put(PhoneChange.TO, opTo)
                if (untilMs != null) put(PhoneChange.UNTIL, untilMs.toString())
                if (spec.dueAtMs != null) {
                    put(PhoneChange.DUE_KIND, if (e.dueKind == "hard") "hard" else "soft")
                }
            },
            why = spec.summary,
            source = "living",
        )
        else -> null
    }
    if (synth != null) {
        val snap = catalogueItems()
        patchWs { cur ->
            com.kbhatiya999.jarvis.core.memory.local.Overlay.apply(cur, listOf(synth), t0, snap, jarvis.agent.clock::localDate).view
        }
        patchCatalogue { cur ->
            com.kbhatiya999.jarvis.core.memory.local.Overlay.projectCatalogue(cur, listOf(synth), t0)
        }
    }
    if (markDone) {
        recordActed(cleanId, e.title)
        com.kbhatiya999.jarvis.core.stage.StageEvents.emit(com.kbhatiya999.jarvis.core.stage.CoachStageEvent.TaskDone)
    }
    if (cancelTimer || markDone) {
        jarvis.agent.timedReminders.cancelForAbout(cleanId)
    }
    val w = TieredWall.buildDirectNodeWrite(
        changeId = changeId,
        itemId = cleanId,
        title = e.title,
        targetKind = kind,
        visibility = e.visibility,
        source = "living",
        why = spec.summary,
        spec = spec,
        nowMs = t0,
    )
    recomputeView()
    planNextWake()
    scope.launch {
        if (!settings.neo4jConfigured || !settings.graphReady) {
            queue.add(w)
            return@launch
        }
        try {
            val res = graph.run(w.statement, w.params, write = true)
            if (res.rows.isEmpty() && synth != null) {
                changes.add(synth)
                recomputeView()
                schedulePhoneSend()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            if (ex is GraphException && !ex.unreachable && ex.message == WalledGraph.REFUSAL) {
                if (synth != null) {
                    changes.add(synth)
                    recomputeView()
                    schedulePhoneSend()
                }
            } else {
                if (ex is GraphException && ex.unreachable) graphDownAt = t0
                queue.add(w)
            }
        }
    }
    return true
}

internal fun Memory.livingDoneFallbackImpl(id: String) {
    val cleanId = id.trim()
    if (cleanId.isEmpty() || !enabled) return
    val ws = currentWorkingSet()
    val cand = resolveVoiceCandidate(cleanId)
        ?: ws?.routines.orEmpty().firstOrNull { it.id == cleanId }?.let {
            Candidate(it.id, "routine", it.title, null, it.visibility, code = it.code, altCodes = it.altCodes)
        }
        ?: ws?.ruleRoutines.orEmpty().firstOrNull { it.id == cleanId }?.let {
            Candidate(it.id, "routine", it.title, null, it.visibility, code = it.code, altCodes = it.altCodes)
        }
        ?: ws?.deadlines.orEmpty().firstOrNull { it.id == cleanId }?.let {
            Candidate(
                it.id,
                "deadline",
                it.title,
                it.dueMs,
                it.visibility,
                dueMs = it.dueMs,
                dueKind = if (it.hard) "hard" else if (it.dueMs != null) "soft" else null,
                nudgeMs = it.nextNudgeMs,
                code = it.code,
                altCodes = it.altCodes,
            )
        }
        ?: return
    scope.launch {
        tick(cand, "done")
    }
}

internal fun Memory.livingDropImpl(id: String): Boolean {
    val cleanId = id.trim()
    if (cleanId.isEmpty() || !enabled) return false
    val entry = projectedCatalogue().firstOrNull { it.id == cleanId }
    val ws = currentWorkingSet()
    val title = entry?.title
        ?: ws?.deadlines.orEmpty().firstOrNull { it.id == cleanId }?.title
        ?: ws?.routines.orEmpty().firstOrNull { it.id == cleanId }?.title
        ?: ws?.waitingFor.orEmpty().firstOrNull { it.id == cleanId }?.title
        ?: ws?.appointments.orEmpty().firstOrNull { it.id == cleanId }?.title
        ?: ws?.inbox.orEmpty().firstOrNull { it.id == cleanId }?.title
        ?: cleanId
    val kind = entry?.let { ParaTree.kindOf(it) } ?: "Task"
    val preview = reorgPreview(ReorgRequest.Op.DROP, ReorgRequest.Target(cleanId, title, kind))
    if (Contract.supports(ws?.handshake, Contract.F_REORG)) {
        sendReorg(preview)
    } else {
        askGeminiToReorganise(preview)
    }
    jarvis.agent.timedReminders.cancelForAbout(cleanId)
    recomputeView()
    return true
}

internal fun Memory.livingCaptureImpl(text: String): Boolean {
    val clean = text.trim()
    if (clean.isEmpty() || !enabled) return false
    val at = now
    val target = ChangeTarget(null, "note", clean.take(120))
    if (wall) {
        val talk = com.kbhatiya999.jarvis.core.Talk(at).apply {
            where = "inbox"
            endTurn(at, clean, "")
        }
        recordCapture(talk, ChangeKind.NOTE, "inbox", target, clean)
        val c = Inbox.of(talk, at)
        if (settings.neo4jConfigured && settings.graphReady && c != null) {
            scope.launch {
                captures.add(c)
                changesReady(ChangesReady.of(c, emptyList(), at))
                recomputeView()
            }
            return livingCanWriteDirect()
        }
        addToTray(clean, Source.TEXT, "captured", listOf("quick capture"), null)
        recomputeView()
        return false
    }
    scope.launch {
        val capId = capture(clean, Source.TEXT, idWhenQueued = true)
        addToTray(clean, Source.TEXT, "kept: quick capture", listOf("kept on the phone as said; Gemini files it"), capId)
        recomputeView()
    }
    return livingCanWriteDirect()
}

internal fun Memory.livingCreateAppointmentImpl(
    title: String,
    startsMs: Long,
    endsMs: Long?,
    repeat: String?,
    prepLeadMin: Int?,
): String? {
    val cleanTitle = title.trim().take(200)
    if (cleanTitle.isEmpty() || !enabled) return null
    val t0 = jarvis.platform.nowMillis()
    val apptId = com.kbhatiya999.jarvis.core.memory.local.SaidWords.newId()
    val cleanEnds = endsMs?.takeIf { it > startsMs }
    val cleanRepeat = CalendarSchedule.normalizeRepeat(repeat)
    val cleanPrep = prepLeadMin?.takeIf { it > 0 }
    val changeId = "tier-a:appt:create:$apptId:$t0"
    val w = TieredWall.buildCreateAppointmentWrite(
        changeId = changeId,
        appointmentId = apptId,
        title = cleanTitle,
        startsMs = startsMs,
        endsMs = cleanEnds,
        repeat = cleanRepeat,
        prepLeadMin = cleanPrep,
        visibility = "normal",
        source = "calendar",
        nowMs = t0,
    )
    val rowObj = appointmentJsonObj(apptId, cleanTitle, startsMs, cleanEnds, cleanPrep, cleanRepeat, "normal", null)
    patchWs { cur ->
        val existing = cur.list("appointments").filterNot { apptIdOf(it) == apptId }
        cur.copy(sections = JsonObject(cur.sections + ("appointments" to kotlinx.serialization.json.JsonArray(existing + rowObj))))
    }
    patchCatalogue { cur ->
        cur.filterNot { it.id == apptId } + com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry(
            id = apptId,
            kinds = listOf("Appointment"),
            title = cleanTitle,
            home = null,
            status = "active",
            visibility = "normal",
            updatedMs = t0,
            createdMs = t0,
            startsMs = startsMs,
            endsMs = cleanEnds,
            prepLeadMin = cleanPrep,
            repeat = cleanRepeat,
        )
    }
    updateHorizonAppointment(apptId, com.kbhatiya999.jarvis.core.memory.local.Horizon.HAppointment(
        id = apptId,
        title = cleanTitle,
        atMs = startsMs,
        endMs = cleanEnds,
        visibility = "normal",
        repeat = cleanRepeat,
        prepLeadMin = cleanPrep,
    ))
    recomputeView()
    planNextWake()
    launchDirectAppointmentWrite(w, t0)
    return apptId
}

internal fun Memory.livingMoveAppointmentImpl(
    id: String,
    startsMs: Long,
    endsMs: Long?,
    repeat: String?,
    prepLeadMin: Int?,
): Boolean {
    val cleanId = id.trim()
    if (cleanId.isEmpty() || !enabled) return false
    val cat = projectedCatalogue().firstOrNull { it.id == cleanId }
    val wsAppt = currentWorkingSet()?.appointments.orEmpty().firstOrNull { it.id == cleanId }
    val hAppt = horizon.value.appointments.firstOrNull { it.id == cleanId }
    val title = cat?.title ?: wsAppt?.title ?: hAppt?.title ?: return false
    val vis = cat?.visibility ?: wsAppt?.visibility ?: hAppt?.visibility ?: "normal"
    val t0 = jarvis.platform.nowMillis()
    val cleanEnds = endsMs?.takeIf { it > startsMs }
    val cleanRepeat = CalendarSchedule.normalizeRepeat(repeat)
    val cleanPrep = prepLeadMin?.takeIf { it > 0 }
    val changeId = "tier-a:appt:move:$cleanId:$t0"
    val w = TieredWall.buildMoveAppointmentWrite(
        changeId = changeId,
        appointmentId = cleanId,
        title = title,
        startsMs = startsMs,
        endsMs = cleanEnds,
        repeat = cleanRepeat,
        prepLeadMin = cleanPrep,
        visibility = vis,
        source = "calendar",
        nowMs = t0,
    )
    val rowObj = appointmentJsonObj(cleanId, title, startsMs, cleanEnds, cleanPrep, cleanRepeat, vis, wsAppt?.code)
    patchWs { cur ->
        val existing = cur.list("appointments").filterNot { apptIdOf(it) == cleanId }
        cur.copy(sections = JsonObject(cur.sections + ("appointments" to kotlinx.serialization.json.JsonArray(existing + rowObj))))
    }
    patchCatalogue { cur ->
        cur.map { e ->
            if (e.id != cleanId) e
            else e.copy(startsMs = startsMs, endsMs = cleanEnds, repeat = cleanRepeat, prepLeadMin = cleanPrep, updatedMs = t0)
        }
    }
    updateHorizonAppointment(cleanId, com.kbhatiya999.jarvis.core.memory.local.Horizon.HAppointment(
        id = cleanId,
        title = title,
        atMs = startsMs,
        endMs = cleanEnds,
        visibility = vis,
        repeat = cleanRepeat,
        prepLeadMin = cleanPrep,
    ))
    recomputeView()
    planNextWake()
    launchDirectAppointmentWrite(w, t0)
    return true
}

internal fun Memory.livingCancelAppointmentImpl(id: String): Boolean {
    val cleanId = id.trim()
    if (cleanId.isEmpty() || !enabled) return false
    val cat = projectedCatalogue().firstOrNull { it.id == cleanId }
    val wsAppt = currentWorkingSet()?.appointments.orEmpty().firstOrNull { it.id == cleanId }
    val hAppt = horizon.value.appointments.firstOrNull { it.id == cleanId }
    val title = cat?.title ?: wsAppt?.title ?: hAppt?.title ?: return false
    val vis = cat?.visibility ?: wsAppt?.visibility ?: hAppt?.visibility ?: "normal"
    val t0 = jarvis.platform.nowMillis()
    val changeId = "tier-a:appt:cancel:$cleanId:$t0"
    val w = TieredWall.buildCancelAppointmentWrite(
        changeId = changeId,
        appointmentId = cleanId,
        title = title,
        visibility = vis,
        source = "calendar",
        nowMs = t0,
    )
    patchWs { cur ->
        val kept = cur.list("appointments").filterNot { apptIdOf(it) == cleanId }
        cur.copy(sections = JsonObject(cur.sections + ("appointments" to kotlinx.serialization.json.JsonArray(kept))))
    }
    patchCatalogue { cur ->
        cur.map { e ->
            if (e.id != cleanId) e
            else e.copy(status = "dropped", updatedMs = t0)
        }
    }
    updateHorizonAppointment(cleanId, null)
    jarvis.agent.timedReminders.cancelForAbout(cleanId)
    recomputeView()
    planNextWake()
    launchDirectAppointmentWrite(w, t0)
    return true
}

private fun apptIdOf(o: JsonObject): String? =
    (o["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun appointmentJsonObj(
    id: String,
    title: String,
    startsMs: Long,
    endsMs: Long?,
    prepLeadMin: Int?,
    repeat: String?,
    vis: String,
    code: String?,
): JsonObject = JsonObject(
    buildMap {
        put("id", JsonPrimitive(id))
        put("title", JsonPrimitive(title))
        put("at_ms", JsonPrimitive(startsMs))
        put("end_ms", endsMs?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
        put("prep_lead_min", prepLeadMin?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
        put("repeat", repeat?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
        put("vis", JsonPrimitive(vis))
        code?.let { put("code", JsonPrimitive(it)) }
    },
)

private fun Memory.updateHorizonAppointment(
    id: String,
    replacement: com.kbhatiya999.jarvis.core.memory.local.Horizon.HAppointment?,
) {
    val filtered = horizon.value.appointments.filterNot { it.id == id }
    val nextHorizon = horizon.value.copy(appointments = if (replacement != null) filtered + replacement else filtered)
    horizon.value = nextHorizon
    com.kbhatiya999.jarvis.core.memory.local.Horizon.saveHorizon(jarvis.platform, nextHorizon)
}

private fun Memory.launchDirectAppointmentWrite(
    w: com.kbhatiya999.jarvis.core.memory.local.QueuedWrite,
    t0: Long,
) {
    scope.launch {
        if (!settings.neo4jConfigured || !settings.graphReady) {
            queue.add(w)
            return@launch
        }
        try {
            graph.run(w.statement, w.params, write = true)
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            if (ex is GraphException && ex.unreachable) graphDownAt = t0
            if (!(ex is GraphException && !ex.unreachable && ex.message == WalledGraph.REFUSAL)) {
                queue.add(w)
            }
        }
    }
}

internal suspend fun Memory.livingFetchChecklistBodiesImpl(ids: List<String>): Map<String, String> {
    val cleanIds = ids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (cleanIds.isEmpty() || !enabled || !settings.neo4jConfigured || !settings.graphReady) return emptyMap()
    return try {
        val stmt = "MATCH (n:Note {kind: 'checklist'}) " +
            "WHERE n.id IN \$ids AND coalesce(n.visibility, 'normal') <> 'vault' AND NOT (n)-[:IN]->(:Archive) " +
            "RETURN n.id AS id, coalesce(n.body, '') AS body"
        val params = buildJsonObject {
            put("ids", JsonArray(cleanIds.map(::JsonPrimitive)))
        }
        val res = reader.read(stmt, params)
        val out = LinkedHashMap<String, String>()
        res.rows.forEach { row ->
            val m = res.fields.zip(row).toMap()
            val id = (m["id"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
            val body = (m["body"] as? JsonPrimitive)?.contentOrNull ?: ""
            out[id] = body
        }
        out
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Exception) {
        emptyMap()
    }
}

internal fun Memory.livingUpdateChecklistBodyImpl(id: String, body: String, why: String): Boolean {
    val cleanId = id.trim()
    if (cleanId.isEmpty() || !enabled) return false
    val entry = projectedCatalogue().firstOrNull { it.id == cleanId } ?: return false
    if (!TieredWall.canApplyDirectChecklist(cleanId, entry)) return false
    val t0 = jarvis.platform.nowMillis()
    val w = TieredWall.buildDirectChecklistBodyWrite(
        changeId = "tier-a:checklist:$cleanId:$t0",
        noteId = cleanId,
        title = entry.title,
        body = body,
        visibility = entry.visibility,
        source = "lists",
        why = why,
        nowMs = t0,
    )
    patchCatalogue { cur ->
        cur.map { c -> if (c.id == cleanId) c.copy(body = body.take(500), updatedMs = t0) else c }
    }
    recomputeView()
    launchDirectAppointmentWrite(w, t0)
    return true
}

internal fun Memory.voiceMoveAppointmentImpl(title: String, whenSaid: String): Pair<Boolean, String> {
    val clock = jarvis.agent.clock
    val wanted = title.trim()
    if (wanted.isEmpty()) return false to "Which appointment?"
    val found = (currentWorkingSet()?.appointments.orEmpty().mapNotNull { a -> a.id?.let { id -> Triple(id, a.title, a.atMs) } } +
        horizon.value.appointments.map { Triple(it.id, it.title, it.atMs as Long?) })
        .filter { it.third != null && it.second.contains(wanted, ignoreCase = true) }
        .distinctBy { it.first }
    val one = found.singleOrNull()
        ?: return false to if (found.isEmpty()) "I found no appointment called \"$wanted\"." else "Several match: ${found.joinToString(", ") { it.second }}. Ask which one."
    val at = one.third!!
    val today = com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day.parse(clock.localDate(now)) ?: return false to "I cannot read today's date."
    val said = com.kbhatiya999.jarvis.core.memory.DateWords.read(whenSaid, today) ?: return false to "I did not get a date from \"$whenSaid\"."
    val date = said.day?.toString() ?: clock.localDate(at)
    val dayStart = clock.parseLocal("${date}T00:00") ?: return false to "I cannot read that date."
    val minute = said.minute ?: ((at - (clock.parseLocal("${clock.localDate(at)}T00:00") ?: at)) / 60_000L).toInt()
    val starts = dayStart + minute * 60_000L
    if (starts <= now) return false to "That time has passed."
    val old = currentWorkingSet()?.appointments.orEmpty().firstOrNull { it.id == one.first }
    val ends = old?.endMs?.let { end -> old.atMs?.let { starts + (end - it) } }
    if (!livingMoveAppointment(one.first, starts, ends, old?.repeat, old?.prepLeadMin)) return false to "It was not moved."
    onAppointmentsMoved?.invoke()
    return true to "Moved ${one.second} to ${clock.describe(starts)}."
}
