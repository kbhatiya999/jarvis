package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.agent.Agent
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.GRAPH_RETRY_MS
import com.kbhatiya999.jarvis.core.memory.Memory.EditNowResult
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Horizon
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.neo4j.toDomainPatch
import com.kbhatiya999.jarvis.core.stage.CoachStageEvent
import com.kbhatiya999.jarvis.core.stage.StageEvents
import com.kbhatiya999.jarvis.domain.CommandResult
import com.kbhatiya999.jarvis.domain.ItemMatch
import com.kbhatiya999.jarvis.domain.MatchCandidate
import com.kbhatiya999.jarvis.domain.MatchResult
import com.kbhatiya999.jarvis.domain.MemoryReadPort
import com.kbhatiya999.jarvis.domain.TierACommandPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * 133/1.1 Living world UI phone-data bridges (direct Tier A item/appointment/checklist writes, quick capture,
 * drop, done fallback, and voice appointment moving). Extracted from the second half of `NowActionOps.kt` with
 * explicit dependencies (no reference back to [Memory]).
 */
internal class LivingWorldUseCase(
    private val settings: MemorySettings,
    private val agent: Agent,
    private val memoryReads: MemoryReadPort,
    private val captures: CaptureWriter,
    private val changes: PhoneChangeLog,
    private val horizon: Watchable<Horizon>,
    private val tierACommands: TierACommandPort,
    private val scope: () -> CoroutineScope,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val platformNowMillis: () -> Long,
    private val saveHorizon: (Horizon) -> Unit,
    private val enabled: () -> Boolean,
    private val wall: () -> Boolean,
    private val isMemorySignedOut: () -> Boolean,
    private val graphDownAt: () -> Long,
    private val setGraphDownAt: (Long) -> Unit,
    private val currentWorkingSet: () -> WorkingSet?,
    private val catalogueItems: () -> List<CatalogueEntry>,
    private val projectedCatalogue: () -> List<CatalogueEntry>,
    private val resolveVoiceCandidate: (String) -> Candidate?,
    private val tick: suspend (Candidate, String) -> EditNowResult,
    private val reorgPreview: (ReorgRequest.Op, ReorgRequest.Target) -> ReorgRequest.Preview,
    private val sendReorg: (ReorgRequest.Preview) -> String,
    private val askGeminiToReorganise: (ReorgRequest.Preview) -> String,
    private val capture: suspend (text: String, source: Source, idWhenQueued: Boolean) -> String?,
    private val recordCapture: (Talk, ChangeKind, String, ChangeTarget, String) -> Unit,
    private val changesReady: (ChangesReady.Ready) -> Unit,
    private val addToTray: (text: String, source: Source, why: String, saved: List<String>, captured: String?) -> Unit,
    private val recordActed: (String, String) -> Unit,
    private val patchWs: ((WorkingSet) -> WorkingSet) -> Unit,
    private val patchCatalogue: ((List<CatalogueEntry>) -> List<CatalogueEntry>) -> Unit,
    private val recomputeView: () -> Unit,
    private val planNextWake: () -> Unit,
    private val schedulePhoneSend: () -> Unit,
    private val onAppointmentsMoved: () -> Unit,
    private val showChoices: (VoiceChoices) -> Unit = {},
) {
    fun livingCatalogue(): List<CatalogueEntry> = projectedCatalogue()

    fun livingCanWriteDirect(): Boolean =
        enabled() && settings.neo4jConfigured && settings.graphReady && !isMemorySignedOut() &&
            (now() - graphDownAt() > GRAPH_RETRY_MS)

    fun livingApplyDirect(
        id: String,
        spec: DirectKnob.Spec,
        op: ReorgRequest.Op?,
        opTo: String? = null,
        untilMs: Long? = null,
        markDone: Boolean = false,
        cancelTimer: Boolean = false,
    ): Boolean {
        val cleanId = id.trim()
        if (cleanId.isEmpty() || !enabled()) return false
        val entry = projectedCatalogue().firstOrNull { it.id == cleanId }
        if (!TieredWall.canApplyDirectNode(cleanId, spec, entry)) return false
        if (changes.all().any { it.waiting && it.kind == ChangeKind.REORG && it.target.id == cleanId }) return false
        val e = entry ?: return false
        val t0 = platformNowMillis()
        val c = clock()
        val kind = ParaTree.kindOf(e)
        val changeId = "tier-a:living:$cleanId:$t0"
        val recordOnlyDoneAt = spec.markDoneAt && spec.status == null
        val synth = when {
            recordOnlyDoneAt -> null
            markDone -> PhoneChange(
                id = changeId,
                at = t0,
                kind = ChangeKind.DONE,
                target = ChangeTarget(cleanId, kind, e.title, e.visibility),
                values = mapOf(
                    PhoneChange.OUTCOME to "done",
                    PhoneChange.FOR_DATE to c.localDate(t0),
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
                Overlay.apply(cur, listOf(synth), t0, snap, c::localDate).view
            }
            patchCatalogue { cur ->
                Overlay.projectCatalogue(cur, listOf(synth), t0)
            }
        }
        if (recordOnlyDoneAt || markDone) {
            patchCatalogue { cur ->
                cur.map { if (it.id == cleanId) it.copy(doneAtMs = t0, updatedMs = t0) else it }
            }
            patchWs { cur ->
                val nextAppts = cur.list("appointments").map { o ->
                    if (apptIdOf(o) == cleanId) JsonObject(o + ("done_ms" to JsonPrimitive(t0))) else o
                }
                val nextDeadlines = cur.list("deadlines").map { o ->
                    if (apptIdOf(o) == cleanId) JsonObject(o + ("done_ms" to JsonPrimitive(t0))) else o
                }
                cur.copy(
                    sections = JsonObject(
                        cur.sections + ("appointments" to JsonArray(nextAppts)) + ("deadlines" to JsonArray(nextDeadlines)),
                    ),
                )
            }
            horizon.value.appointments.firstOrNull { it.id == cleanId }?.let { h ->
                updateHorizonAppointment(cleanId, h.copy(doneAtMs = t0))
            }
        }
        if (markDone) {
            recordActed(cleanId, e.title)
            StageEvents.emit(CoachStageEvent.TaskDone)
        }
        if (cancelTimer || markDone) {
            agent.timedReminders.cancelForAbout(cleanId)
        }
        recomputeView()
        planNextWake()
        scope().launch {
            val sendNow = settings.neo4jConfigured && settings.graphReady
            when (
                val res = tierACommands.updateItemFields(
                    changeId = changeId,
                    itemId = cleanId,
                    title = e.title,
                    targetKind = kind,
                    visibility = e.visibility,
                    source = "living",
                    why = spec.summary,
                    patch = spec.toDomainPatch(),
                    nowMs = t0,
                    sendNow = sendNow,
                    queueOnFailure = true,
                )
            ) {
                is CommandResult.Applied, is CommandResult.Failed -> Unit
                CommandResult.NotFound, CommandResult.Refused -> if (synth != null) {
                    changes.add(synth)
                    recomputeView()
                    schedulePhoneSend()
                }
                is CommandResult.Queued -> if (sendNow && res.unreachable) {
                    setGraphDownAt(t0)
                }
            }
        }
        return true
    }

    fun livingDoneFallback(id: String) {
        val cleanId = id.trim()
        if (cleanId.isEmpty() || !enabled()) return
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
        scope().launch {
            tick(cand, "done")
        }
    }

    fun livingDrop(id: String): Boolean {
        val cleanId = id.trim()
        if (cleanId.isEmpty() || !enabled()) return false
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
        agent.timedReminders.cancelForAbout(cleanId)
        recomputeView()
        return true
    }

    fun livingCapture(text: String, bypassHeavy: Boolean = false): Boolean {
        val clean = text.trim()
        if (clean.isEmpty() || !enabled()) return false
        // 145/40.116 Single capture gate: single-request bypass only (no global set).
        if (HeavyGate.isBlocked(clean, bypassHeavy)) return false
        val at = now()
        val target = ChangeTarget(null, "note", clean.take(120))
        if (wall()) {
            val talk = Talk(at).apply {
                where = "inbox"
                endTurn(at, clean, "")
            }
            recordCapture(talk, ChangeKind.NOTE, "inbox", target, clean)
            val c = Inbox.of(talk, at)
            if (settings.neo4jConfigured && settings.graphReady && c != null) {
                scope().launch {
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
        scope().launch {
            val capId = capture(clean, Source.TEXT, true)
            addToTray(clean, Source.TEXT, "kept: quick capture", listOf("kept on the phone as said; Gemini files it"), capId)
            recomputeView()
        }
        return livingCanWriteDirect()
    }

    fun livingCreateAppointment(
        title: String,
        startsMs: Long,
        endsMs: Long?,
        repeat: String?,
        prepLeadMin: Int?,
        leadDays: Int? = null,
        countFromDone: Boolean = false,
        isBill: Boolean = false,
        amount: Double? = null,
        amountOverrides: String? = null,
    ): String? {
        val cleanTitle = title.trim().take(200)
        if (cleanTitle.isEmpty() || !enabled()) return null
        val t0 = platformNowMillis()
        val apptId = SaidWords.newId()
        val cleanEnds = endsMs?.takeIf { it > startsMs }
        val cleanRepeat = CalendarSchedule.normalizeRepeat(repeat)
        val cleanPrep = prepLeadMin?.takeIf { it > 0 }
        val cleanLead = leadDays?.takeIf { it > 0 }
        val cleanCountFromDone = countFromDone && cleanRepeat != null
        val cleanAmount = amount?.takeIf { it.isFinite() && it >= 0.0 }
        val cleanOverrides = amountOverrides?.trim()?.takeIf { it.isNotEmpty() }?.take(4000)
        val effectiveBill = isBill || cleanAmount != null || cleanOverrides != null
        val vis = if (effectiveBill) "private" else "normal"
        val changeId = "tier-a:appt:create:$apptId:$t0"
        val rowObj = appointmentJsonObj(apptId, cleanTitle, startsMs, cleanEnds, cleanPrep, cleanRepeat, vis, null, cleanLead, cleanCountFromDone, null, effectiveBill, cleanAmount, cleanOverrides)
        patchWs { cur ->
            val existing = cur.list("appointments").filterNot { apptIdOf(it) == apptId }
            cur.copy(sections = JsonObject(cur.sections + ("appointments" to JsonArray(existing + rowObj))))
        }
        patchCatalogue { cur ->
            cur.filterNot { it.id == apptId } + CatalogueEntry(
                id = apptId,
                kinds = listOf("Appointment"),
                title = cleanTitle,
                home = null,
                status = "active",
                visibility = vis,
                updatedMs = t0,
                createdMs = t0,
                startsMs = startsMs,
                endsMs = cleanEnds,
                prepLeadMin = cleanPrep,
                leadDays = cleanLead,
                repeat = cleanRepeat,
                countFromDone = cleanCountFromDone,
                isBill = effectiveBill,
                amount = cleanAmount,
                amountOverrides = cleanOverrides,
            )
        }
        updateHorizonAppointment(
            apptId,
            Horizon.HAppointment(
                id = apptId,
                title = cleanTitle,
                atMs = startsMs,
                endMs = cleanEnds,
                visibility = vis,
                repeat = cleanRepeat,
                prepLeadMin = cleanPrep,
                leadDays = cleanLead,
                countFromDone = cleanCountFromDone,
                isBill = effectiveBill,
                amount = cleanAmount,
                amountOverrides = cleanOverrides,
            ),
        )
        recomputeView()
        planNextWake()
        launchDirectTierACommand(t0) { sendNow ->
            tierACommands.createAppointment(
                changeId = changeId,
                appointmentId = apptId,
                title = cleanTitle,
                startsMs = startsMs,
                endsMs = cleanEnds,
                repeat = cleanRepeat,
                prepLeadMin = cleanPrep,
                visibility = vis,
                source = "calendar",
                nowMs = t0,
                sendNow = sendNow,
                leadDays = cleanLead,
                countFromDone = cleanCountFromDone,
                isBill = effectiveBill,
                amount = cleanAmount,
                amountOverrides = cleanOverrides,
            )
        }
        return apptId
    }

    fun livingMoveAppointment(
        id: String,
        startsMs: Long,
        endsMs: Long?,
        repeat: String?,
        prepLeadMin: Int?,
        leadDays: Int? = null,
        countFromDone: Boolean = false,
        isBill: Boolean = false,
        amount: Double? = null,
        amountOverrides: String? = null,
    ): Boolean {
        val cleanId = id.trim()
        if (cleanId.isEmpty() || !enabled()) return false
        val cat = projectedCatalogue().firstOrNull { it.id == cleanId }
        val wsAppt = currentWorkingSet()?.appointments.orEmpty().firstOrNull { it.id == cleanId }
        val hAppt = horizon.value.appointments.firstOrNull { it.id == cleanId }
        val title = cat?.title ?: wsAppt?.title ?: hAppt?.title ?: return false
        val rawVis = cat?.visibility ?: wsAppt?.visibility ?: hAppt?.visibility ?: "normal"
        val cleanAmount = amount?.takeIf { it.isFinite() && it >= 0.0 }
        val cleanOverrides = amountOverrides?.trim()?.takeIf { it.isNotEmpty() }?.take(4000)
        val effectiveBill = isBill || cleanAmount != null || cleanOverrides != null
        val vis = if (effectiveBill && rawVis.trim().lowercase() == "normal") "private" else rawVis
        val t0 = platformNowMillis()
        val cleanEnds = endsMs?.takeIf { it > startsMs }
        val cleanRepeat = CalendarSchedule.normalizeRepeat(repeat)
        val cleanPrep = prepLeadMin?.takeIf { it > 0 }
        val cleanLead = leadDays?.takeIf { it > 0 }
        val cleanCountFromDone = countFromDone && cleanRepeat != null
        val doneAtMs = wsAppt?.doneAtMs ?: cat?.doneAtMs ?: hAppt?.doneAtMs
        val changeId = "tier-a:appt:move:$cleanId:$t0"
        val rowObj = appointmentJsonObj(cleanId, title, startsMs, cleanEnds, cleanPrep, cleanRepeat, vis, wsAppt?.code, cleanLead, cleanCountFromDone, doneAtMs, effectiveBill, cleanAmount, cleanOverrides)
        patchWs { cur ->
            val existing = cur.list("appointments").filterNot { apptIdOf(it) == cleanId }
            cur.copy(sections = JsonObject(cur.sections + ("appointments" to JsonArray(existing + rowObj))))
        }
        patchCatalogue { cur ->
            cur.map { e ->
                if (e.id != cleanId) e
                else e.copy(startsMs = startsMs, endsMs = cleanEnds, repeat = cleanRepeat, prepLeadMin = cleanPrep, leadDays = cleanLead, countFromDone = cleanCountFromDone, isBill = effectiveBill, amount = cleanAmount, amountOverrides = cleanOverrides, visibility = vis, updatedMs = t0)
            }
        }
        updateHorizonAppointment(
            cleanId,
            Horizon.HAppointment(
                id = cleanId,
                title = title,
                atMs = startsMs,
                endMs = cleanEnds,
                visibility = vis,
                repeat = cleanRepeat,
                prepLeadMin = cleanPrep,
                leadDays = cleanLead,
                countFromDone = cleanCountFromDone,
                doneAtMs = doneAtMs,
                isBill = effectiveBill,
                amount = cleanAmount,
                amountOverrides = cleanOverrides,
            ),
        )
        recomputeView()
        planNextWake()
        launchDirectTierACommand(t0) { sendNow ->
            tierACommands.moveAppointment(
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
                sendNow = sendNow,
                leadDays = cleanLead,
                countFromDone = cleanCountFromDone,
                isBill = effectiveBill,
                amount = cleanAmount,
                amountOverrides = cleanOverrides,
            )
        }
        return true
    }

    /** T26 One-step change of a single occurrence's bill amount without altering the recurring default. */
    fun livingSetBillAmountForDay(id: String, dayIso: String, amount: Double?): Boolean {
        val cleanId = id.trim()
        val day = RoutineSchedule.Day.parse(dayIso) ?: return false
        if (cleanId.isEmpty() || !enabled()) return false
        val wsAppt = currentWorkingSet()?.appointments.orEmpty().firstOrNull { it.id == cleanId }
        val hAppt = horizon.value.appointments.firstOrNull { it.id == cleanId }
        val cat = projectedCatalogue().firstOrNull { it.id == cleanId }
        val startsMs = wsAppt?.atMs ?: hAppt?.atMs ?: cat?.startsMs ?: return false
        val endsMs = wsAppt?.endMs ?: hAppt?.endMs ?: cat?.endsMs
        val repeat = wsAppt?.repeat ?: hAppt?.repeat ?: cat?.repeat
        val prepLeadMin = wsAppt?.prepLeadMin ?: hAppt?.prepLeadMin ?: cat?.prepLeadMin
        val leadDays = wsAppt?.leadDays ?: hAppt?.leadDays ?: cat?.leadDays
        val countFromDone = (wsAppt?.countFromDone ?: hAppt?.countFromDone ?: cat?.countFromDone) == true
        val defaultAmount = wsAppt?.amount ?: hAppt?.amount ?: cat?.amount
        val oldOverrides = wsAppt?.amountOverrides ?: hAppt?.amountOverrides ?: cat?.amountOverrides
        val newOverrides = CalendarSchedule.withAmountOverride(oldOverrides, day, amount)
        return livingMoveAppointment(
            id = cleanId,
            startsMs = startsMs,
            endsMs = endsMs,
            repeat = repeat,
            prepLeadMin = prepLeadMin,
            leadDays = leadDays,
            countFromDone = countFromDone,
            isBill = true,
            amount = defaultAmount,
            amountOverrides = newOverrides,
        )
    }

    fun livingCancelAppointment(id: String): Boolean {
        val cleanId = id.trim()
        if (cleanId.isEmpty() || !enabled()) return false
        val cat = projectedCatalogue().firstOrNull { it.id == cleanId }
        val wsAppt = currentWorkingSet()?.appointments.orEmpty().firstOrNull { it.id == cleanId }
        val hAppt = horizon.value.appointments.firstOrNull { it.id == cleanId }
        val title = cat?.title ?: wsAppt?.title ?: hAppt?.title ?: return false
        val vis = cat?.visibility ?: wsAppt?.visibility ?: hAppt?.visibility ?: "normal"
        val t0 = platformNowMillis()
        val changeId = "tier-a:appt:cancel:$cleanId:$t0"
        patchWs { cur ->
            val kept = cur.list("appointments").filterNot { apptIdOf(it) == cleanId }
            cur.copy(sections = JsonObject(cur.sections + ("appointments" to JsonArray(kept))))
        }
        patchCatalogue { cur ->
            cur.map { e ->
                if (e.id != cleanId) e
                else e.copy(status = "dropped", updatedMs = t0)
            }
        }
        updateHorizonAppointment(cleanId, null)
        agent.timedReminders.cancelForAbout(cleanId)
        recomputeView()
        planNextWake()
        launchDirectTierACommand(t0) { sendNow ->
            tierACommands.cancelAppointment(
                changeId = changeId,
                appointmentId = cleanId,
                title = title,
                visibility = vis,
                source = "calendar",
                nowMs = t0,
                sendNow = sendNow,
            )
        }
        return true
    }

    private fun updateHorizonAppointment(id: String, replacement: Horizon.HAppointment?) {
        val filtered = horizon.value.appointments.filterNot { it.id == id }
        val nextHorizon = horizon.value.copy(appointments = if (replacement != null) filtered + replacement else filtered)
        horizon.value = nextHorizon
        saveHorizon(nextHorizon)
    }

    private fun launchDirectTierACommand(
        t0: Long,
        send: suspend (sendNow: Boolean) -> CommandResult,
    ) {
        scope().launch {
            val sendNow = settings.neo4jConfigured && settings.graphReady
            val res = send(sendNow)
            if (sendNow && res is CommandResult.Queued && res.unreachable) {
                setGraphDownAt(t0)
            }
        }
    }

    suspend fun livingFetchChecklistBodies(ids: List<String>): Map<String, String> {
        val cleanIds = ids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanIds.isEmpty() || !enabled() || !settings.neo4jConfigured || !settings.graphReady) return emptyMap()
        return try {
            memoryReads.readChecklistBodies(cleanIds)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun livingUpdateChecklistBody(id: String, body: String, why: String): Boolean {
        val cleanId = id.trim()
        if (cleanId.isEmpty() || !enabled()) return false
        val entry = projectedCatalogue().firstOrNull { it.id == cleanId } ?: return false
        if (!TieredWall.canApplyDirectChecklist(cleanId, entry)) return false
        val t0 = platformNowMillis()
        patchCatalogue { cur ->
            cur.map { c -> if (c.id == cleanId) c.copy(body = body, updatedMs = t0) else c }
        }
        recomputeView()
        launchDirectTierACommand(t0) { sendNow ->
            tierACommands.updateChecklistBody(
                changeId = "tier-a:checklist:$cleanId:$t0",
                noteId = cleanId,
                title = entry.title,
                body = body,
                visibility = entry.visibility,
                source = "lists",
                why = why,
                nowMs = t0,
                sendNow = sendNow,
            )
        }
        return true
    }

    /** T55: Returns cached checklist body, or fetches it from Neo4j when online and caches locally. */
    suspend fun resolveChecklistBody(id: String): String? {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return null
        val cached = projectedCatalogue().firstOrNull { it.id == cleanId }?.body
        // 145/29.1 the catalogue reads only the first 500 characters: exactly that long means cut off
        if (!cached.isNullOrBlank() && cached.length != 500) return cached
        val fetched = livingFetchChecklistBodies(listOf(cleanId))[cleanId]
        if (fetched != null) {
            patchCatalogue { cur ->
                cur.map { c -> if (c.id == cleanId) c.copy(body = fetched) else c }
            }
        }
        return fetched ?: cached?.takeIf { it.length != 500 }
    }

    /**
     * T55: Appends one or more items onto an existing `:Note {kind: 'checklist'}` (via Tier A direct update,
     * queued offline if needed). If no matching checklist exists yet, keeps the `- [ ]` lines as a phone
     * capture truthfully without claiming a checklist was updated.
     */
    suspend fun addToShoppingChecklist(listHint: String?, items: List<String>, source: Source): String {
        val cleanItems = items.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanItems.isEmpty()) return "Nothing to add to the list."
        val entry = ShoppingList.findChecklist(projectedCatalogue(), listHint)
        if (entry == null) {
            val formatted = cleanItems.joinToString("\n") { "- [ ] $it" }
            val note = "Shopping checklist (${listHint ?: "shopping"}):\n$formatted"
            val id = capture(note, source, true)
            addToTray(note, source, "shopping list (no checklist yet)", listOf("kept as checklist note"), id)
            return "Kept on your phone to be filed as a checklist (no shopping checklist found yet): ${cleanItems.joinToString(", ")}."
        }
        val curBody = resolveChecklistBody(entry.id)
        // never save over a list that could not be read in full
        if (curBody == null) {
            val note = "Shopping checklist (${entry.title}):\n" + cleanItems.joinToString("\n") { "- [ ] $it" }
            val id = capture(note, source, true)
            addToTray(note, source, "shopping list fallback", listOf("kept as note"), id)
            return "I couldn't read all of ${entry.title}, so I kept these as a note: ${cleanItems.joinToString(", ")}."
        }
        val (nextBody, added) = ChecklistLines.addItems(curBody, cleanItems)
        if (added.isEmpty()) {
            return "Already on ${entry.title}: ${cleanItems.joinToString(", ")}."
        }
        val ok = livingUpdateChecklistBody(entry.id, nextBody, "Added ${added.size} item(s) to ${entry.title}")
        return if (ok) {
            val status = if (livingCanWriteDirect() && !wall()) "Added to" else "Saved locally on"
            "$status ${entry.title}: ${added.joinToString(", ")}."
        } else {
            val note = "Shopping checklist (${entry.title}):\n" + added.joinToString("\n") { "- [ ] $it" }
            val id = capture(note, source, true)
            addToTray(note, source, "shopping list fallback", listOf("kept as note"), id)
            "Kept on your phone for ${entry.title}: ${added.joinToString(", ")}."
        }
    }

    /** T55: Reads back open (unchecked) items from the matching shopping checklist. */
    suspend fun readShoppingChecklist(listHint: String? = "shopping"): String {
        val entry = ShoppingList.findChecklist(projectedCatalogue(), listHint)
            ?: return "No shopping checklist yet. Say or type something like \"milk, bread, glue\" to start one."
        val body = resolveChecklistBody(entry.id)
        if (body == null) return "I can't read ${entry.title} right now."
        return ChecklistLines.formatOpen(entry.title, body)
    }

    fun voiceMoveAppointment(title: String, whenSaid: String): Pair<Boolean, String> {
        val c = clock()
        val t = now()
        val wanted = title.trim()
        if (wanted.isEmpty()) return false to "Which appointment?"
        val pool = (currentWorkingSet()?.appointments.orEmpty().mapNotNull { a -> a.id?.let { id -> Triple(id, a.title, a.atMs) } } +
            horizon.value.appointments.map { Triple(it.id, it.title, it.atMs as Long?) })
            .filter { it.third != null }
            .distinctBy { it.first }
            .map { MatchCandidate(it.first, it.second, value = it) }
        val one = when (val m = ItemMatch.match(wanted, pool)) {
            is MatchResult.Exact -> m.value
            is MatchResult.Ambiguous -> {
                val shown = m.options.map { it.title }
                val values = m.options.map { it.code?.takeIf { c -> c.isNotBlank() } ?: it.id }
                val kept = "move appointment \"$wanted\" to $whenSaid"
                addToTray(kept, Source.VOICE, "waiting for which one", listOf("nothing changed; words kept"), null)
                showChoices(
                    VoiceChoices(
                        question = ItemMatch.question(wanted),
                        options = shown,
                        recommended = -1,
                        why = "No change yet. Pick one, tap None, or type it.",
                        allowNone = true,
                        allowType = true,
                        expiresAtMs = platformNowMillis() + ItemMatch.DEFAULT_EXPIRE_MS,
                        keptWords = kept,
                        optionValues = values,
                    ),
                )
                return false to ItemMatch.errorReply(wanted, shown, m.totalMatches)
            }
            MatchResult.None -> return false to "I found no appointment called \"$wanted\", so nothing changed."
        }
        val at = one.third!!
        val today = RoutineSchedule.Day.parse(c.localDate(t)) ?: return false to "I cannot read today's date."
        val said = DateWords.read(whenSaid, today) ?: return false to "I did not get a date from \"$whenSaid\"."
        val date = said.day?.toString() ?: c.localDate(at)
        val dayStart = c.parseLocal("${date}T00:00") ?: return false to "I cannot read that date."
        val minute = said.minute ?: ((at - (c.parseLocal("${c.localDate(at)}T00:00") ?: at)) / 60_000L).toInt()
        val starts = dayStart + minute * 60_000L
        if (starts <= t) return false to "That time has passed."
        val oldWs = currentWorkingSet()?.appointments.orEmpty().firstOrNull { it.id == one.first }
        val oldH = horizon.value.appointments.firstOrNull { it.id == one.first }
        val oldCat = projectedCatalogue().firstOrNull { it.id == one.first }
        val oldStart = oldWs?.atMs ?: oldH?.atMs ?: oldCat?.startsMs
        val oldEnd = oldWs?.endMs ?: oldH?.endMs ?: oldCat?.endsMs
        val ends = oldEnd?.let { end -> oldStart?.let { starts + (end - it) } }
        val repeat = oldWs?.repeat ?: oldH?.repeat ?: oldCat?.repeat
        val prepLeadMin = oldWs?.prepLeadMin ?: oldH?.prepLeadMin ?: oldCat?.prepLeadMin
        val leadDays = oldWs?.leadDays ?: oldH?.leadDays ?: oldCat?.leadDays
        val countFromDone = (oldWs?.countFromDone ?: oldH?.countFromDone ?: oldCat?.countFromDone) == true
        val isBill = (oldWs?.isBill ?: oldH?.isBill ?: oldCat?.isBill) == true
        val amount = oldWs?.amount ?: oldH?.amount ?: oldCat?.amount
        val amountOverrides = oldWs?.amountOverrides ?: oldH?.amountOverrides ?: oldCat?.amountOverrides
        if (!livingMoveAppointment(one.first, starts, ends, repeat, prepLeadMin, leadDays, countFromDone, isBill, amount, amountOverrides)) return false to "It was not moved."
        onAppointmentsMoved()
        return true to "Moved ${one.second} to ${c.describe(starts)}."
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
        leadDays: Int? = null,
        countFromDone: Boolean = false,
        doneAtMs: Long? = null,
        isBill: Boolean = false,
        amount: Double? = null,
        amountOverrides: String? = null,
    ): JsonObject = JsonObject(
        buildMap {
            put("id", JsonPrimitive(id))
            put("title", JsonPrimitive(title))
            put("at_ms", JsonPrimitive(startsMs))
            put("end_ms", endsMs?.let(::JsonPrimitive) ?: JsonNull)
            put("prep_lead_min", prepLeadMin?.let(::JsonPrimitive) ?: JsonNull)
            put("lead_days", leadDays?.let(::JsonPrimitive) ?: JsonNull)
            put("repeat", repeat?.let(::JsonPrimitive) ?: JsonNull)
            put("count_from_done", JsonPrimitive(countFromDone))
            doneAtMs?.let { put("done_ms", JsonPrimitive(it)) }
            put("is_bill", JsonPrimitive(isBill))
            put("amount", amount?.let(::JsonPrimitive) ?: JsonNull)
            put("amount_overrides", amountOverrides?.let(::JsonPrimitive) ?: JsonNull)
            put("vis", JsonPrimitive(vis))
            code?.let { put("code", JsonPrimitive(it)) }
        },
    )
}
