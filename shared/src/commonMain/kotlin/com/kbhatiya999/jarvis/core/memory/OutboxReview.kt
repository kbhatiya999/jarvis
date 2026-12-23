package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeDeps
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.domain.ParsedDate
import com.kbhatiya999.jarvis.domain.RemarkPolicy
import com.kbhatiya999.jarvis.domain.TypedChange
import com.kbhatiya999.jarvis.domain.TypedChangeOp
import com.kbhatiya999.jarvis.domain.TypedChangeOutcome
import com.kbhatiya999.jarvis.domain.TypedChangeValidator
import kotlinx.coroutines.CancellationException

/**
 * 140/1.1 O3 outbox review planner: decides whether a finished talk is held for the person on the phone
 * (`Capture.status = 'review'` + `ChangeStatus.PROPOSED` entries) or goes to Gemini unchanged (`'new'`).
 * Pure: reads nothing and writes nothing.
 */
object OutboxReview {
    const val TYPED_WHERE = "chat (typed)"
    private const val DEFAULT_MINUTE_OF_DAY = 9 * 60

    fun changeId(captureId: String, index: Int): String = "talk:$captureId:$index"

    /**
     * Returns the list of [PhoneChange] entries (status [ChangeStatus.PROPOSED]) when the talk can be held
     * exclusively for the person, or `null` when it must go to Gemini unchanged.
     */
    fun planHold(
        captureId: String,
        talk: Talk,
        endedAt: Long,
        isTypedThread: Boolean,
        catalogue: List<CatalogueEntry>,
        intentions: List<Intention>,
        handshake: Contract.Handshake?,
        existingChanges: List<PhoneChange>,
        clock: AgentClock,
    ): List<PhoneChange>? {
        if (talk.proposals.isEmpty()) return null
        if (talk.forGemini.isNotEmpty()) return null
        if (isTypedThread || talk.where == TYPED_WHERE) return null

        val directDuringTalk = existingChanges.filter {
            it.at in talk.startedAt..endedAt &&
                it.transport == Transport.PHONE_CHANGE &&
                !it.bookkeeping &&
                it.kind != ChangeKind.RAISED &&
                it.status != ChangeStatus.PROPOSED
        }

        // 143/1.1 Journal entries and shared text (Transport.CAPTURE) must never be held for on-phone review.
        val hasCaptureChange = existingChanges.any {
            it.transport == Transport.CAPTURE && (
                it.capture == captureId ||
                    (talk.captureId != null && it.capture == talk.captureId) ||
                    it.id == "capture:$captureId" ||
                    it.at in talk.startedAt..endedAt
                )
        }
        if (hasCaptureChange) return null

        val saidText = talk.turns.filter { it.user.isNotBlank() }.joinToString(" ") { it.user }.trim()
        val catById = catalogue.associateBy { it.id }
        val today = RoutineSchedule.Day.parse(clock.localDate(endedAt)) ?: return null

        val mapped = ArrayList<PhoneChange>(talk.proposals.size)
        for ((index, proposal) in talk.proposals.withIndex()) {
            val outcome = TypedChangeValidator.validate(
                OutboxShadow.candidateOf(proposal, today),
                catalogueIds = catById.keys,
                saidText = saidText,
            )
            if (outcome !is TypedChangeOutcome.Accepted) return null
            val entry = mapChange(
                id = changeId(captureId, index),
                captureId = captureId,
                change = outcome.change,
                talkAtMs = endedAt,
                today = today,
                catalogue = catalogue,
                catById = catById,
                intentions = intentions,
                handshake = handshake,
                clock = clock,
            ) ?: return null
            // 145/2.2 what the talk already did directly is not proposed again; the rest still waits for review
            if (directDuringTalk.none { alreadyDone(it, entry) }) mapped += entry
        }
        return mapped.takeUnless { it.isEmpty() }
    }

    /** The same change (kind, operation, words, times) to the same item, or (a new reminder has no item) the same words at about the same time. */
    private fun alreadyDone(direct: PhoneChange, proposed: PhoneChange): Boolean {
        if (direct.kind != proposed.kind || direct.target.id != proposed.target.id) return false
        val review = setOf(PhoneChange.QUOTE, PhoneChange.OLD_VALUE, PhoneChange.APPROVED_AT, PhoneChange.TEXT, PhoneChange.AT)
        if (direct.values.filterKeys { it !in review } != proposed.values.filterKeys { it !in review }) return false
        val a = direct.long(PhoneChange.AT)
        val b = proposed.long(PhoneChange.AT)
        if (a != b && (a == null || b == null || kotlin.math.abs(a - b) > 5 * 60_000L)) return false
        fun words(c: PhoneChange, fallback: String?) = (c.values[PhoneChange.TEXT] ?: fallback)?.trim()?.lowercase()
        val named = direct.target.id == null
        return words(direct, direct.target.title.takeIf { named }) == words(proposed, proposed.target.title.takeIf { named })
    }

    /**
     * Translates one validated [TypedChange] strictly by its target's type (never using
     * `ReorgRequest.Op.RESCHEDULE` rhythm ops). Returns `null` when unmapped or unsupported by [handshake].
     */
    internal fun mapChange(
        id: String,
        captureId: String,
        change: TypedChange,
        talkAtMs: Long,
        today: RoutineSchedule.Day,
        catalogue: List<CatalogueEntry>,
        catById: Map<String, CatalogueEntry>,
        intentions: List<Intention>,
        handshake: Contract.Handshake?,
        clock: AgentClock,
    ): PhoneChange? {
        val targetEntry = change.targetId?.let { catById[it] }
        if (targetEntry?.archived == true) return null
        val targetKind = targetEntry?.let(ParaTree::kindOf) ?: "Item"
        val isAppointment = targetEntry != null && "Appointment" in targetEntry.kinds
        val isProject = targetEntry != null && "Project" in targetEntry.kinds
        val isTaskOnly = targetEntry != null &&
            "Task" in targetEntry.kinds &&
            "Routine" !in targetEntry.kinds &&
            "Project" !in targetEntry.kinds &&
            "Appointment" !in targetEntry.kinds
        val isDatedTask = isTaskOnly && (targetEntry?.dueMs != null || targetEntry?.dueKind in setOf("hard", "soft"))
        val plannedStep = change.targetId?.let { tid -> intentions.firstOrNull { it.aboutId == tid } }
        val hasPlannedStep = plannedStep != null || targetEntry?.nudgeMs != null

        val doubtful = RemarkPolicy.isDoubtful(
            text = "${change.what} ${change.quote}",
            unsure = change.unsure,
            unsureReason = change.unsureReason,
        )
        val reviewBase = buildMap<String, String> {
            put(PhoneChange.QUOTE, change.quote)
            if (doubtful) put(PhoneChange.UNSURE, "true")
            change.unsureReason?.trim()?.takeIf { it.isNotEmpty() }?.let { put(PhoneChange.UNSURE_REASON, it.take(200)) }
        }

        return when (change.op) {
            TypedChangeOp.COMPLETE -> {
                val e = targetEntry ?: return null
                val forDate = change.date?.let { d ->
                    val y = d.year
                    val m = d.month
                    val day = d.day
                    if (y != null && m != null && day != null) RoutineSchedule.Day(y, m, day).toString() else null
                }
                if (forDate != null && !Contract.supports(handshake, Contract.F_RESULT_FOR_DATE)) return null
                val values = buildMap<String, String> {
                    put(PhoneChange.OUTCOME, "done")
                    if (forDate != null) put(PhoneChange.FOR_DATE, forDate)
                    putAll(reviewBase)
                    put(PhoneChange.OLD_VALUE, e.status ?: "active")
                    put(PhoneChange.BASE_UPDATED, e.updatedMs.toString())
                    put(PhoneChange.BASE_STATUS, e.status.orEmpty())
                }
                PhoneChange(
                    id = id,
                    at = talkAtMs,
                    kind = ChangeKind.DONE,
                    target = ChangeTarget(e.id, targetKind, e.title, e.visibility),
                    values = values,
                    why = change.what.take(300),
                    source = "talk",
                    capture = captureId,
                    transport = Transport.PHONE_CHANGE,
                    status = ChangeStatus.PROPOSED,
                )
            }

            TypedChangeOp.DROP -> {
                val e = targetEntry ?: return null
                if (!isTaskOnly) return null
                if (!Contract.supports(handshake, ReorgRequest.Op.DROP.feature)) return null
                val preview = ReorgRequest.preview(
                    ReorgRequest.Op.DROP,
                    ReorgRequest.Target(e.id, e.title, targetKind),
                    catalogue,
                    describe = clock::describe,
                )
                val reorg = ReorgRequest.change(preview, talkAtMs, id, e.visibility)
                reorg.copy(
                    source = "talk",
                    capture = captureId,
                    status = ChangeStatus.PROPOSED,
                    values = reorg.values + reviewBase + mapOf(
                        PhoneChange.OLD_VALUE to (e.status ?: "active"),
                        PhoneChange.BASE_UPDATED to e.updatedMs.toString(),
                        PhoneChange.BASE_STATUS to e.status.orEmpty(),
                    ),
                )
            }

            TypedChangeOp.RESCHEDULE -> {
                val e = targetEntry ?: return null
                val toMs = resolveEpochMs(change.date, today, clock) ?: return null
                when {
                    isAppointment || isDatedTask -> {
                        if (!Contract.supports(handshake, ReorgRequest.Op.MOVE_DATE.feature)) return null
                        val start0 = e.startsMs
                        val end0 = e.endsMs
                        val endMs = if (isAppointment && start0 != null && end0 != null && end0 > start0) {
                            toMs + (end0 - start0)
                        } else {
                            null
                        }
                        val dueKind = if (isAppointment) null else e.dueKind?.takeIf { it in setOf("hard", "soft") }
                        val preview = ReorgRequest.preview(
                            ReorgRequest.Op.MOVE_DATE,
                            ReorgRequest.Target(e.id, e.title, targetKind),
                            catalogue,
                            ReorgRequest.Arg(atMs = toMs, dueKind = dueKind, endMs = endMs),
                            describe = clock::describe,
                        )
                        val oldDueMs = if (isAppointment) e.startsMs else e.dueMs
                        val reorg = ReorgRequest.change(preview, talkAtMs, id, e.visibility)
                        reorg.copy(
                            source = "talk",
                            capture = captureId,
                            status = ChangeStatus.PROPOSED,
                            values = reorg.values + reviewBase + mapOf(
                                PhoneChange.OLD_VALUE to (oldDueMs?.let(clock::describe) ?: "no date"),
                                PhoneChange.BASE_UPDATED to e.updatedMs.toString(),
                                PhoneChange.BASE_STATUS to e.status.orEmpty(),
                                PhoneChange.BASE_DUE to (oldDueMs?.toString().orEmpty()),
                            ),
                        )
                    }

                    hasPlannedStep -> {
                        val oldStepMs = plannedStep?.dueMs ?: e.nudgeMs
                        val values = buildMap<String, String> {
                            put(PhoneChange.UNTIL, toMs.toString())
                            plannedStep?.action?.let { put(PhoneChange.ACTION, it) }
                            putAll(reviewBase)
                            put(PhoneChange.OLD_VALUE, oldStepMs?.let(clock::describe) ?: "no reminder")
                            put(PhoneChange.BASE_UPDATED, e.updatedMs.toString())
                            put(PhoneChange.BASE_STEP, oldStepMs?.toString().orEmpty())
                        }
                        PhoneChange(
                            id = id,
                            at = talkAtMs,
                            kind = ChangeKind.LATER,
                            target = ChangeTarget(e.id, targetKind, e.title, e.visibility),
                            values = values,
                            why = change.what.take(300),
                            source = "talk",
                            capture = captureId,
                            transport = Transport.PHONE_CHANGE,
                            status = ChangeStatus.PROPOSED,
                        )
                    }

                    else -> null
                }
            }

            TypedChangeOp.CREATE -> {
                val title = change.what.trim().takeIf { it.isNotEmpty() } ?: return null
                when {
                    change.targetId == null -> {
                        val parsedAtMs = resolveEpochMs(change.date, today, clock)
                        val disposition = RemarkPolicy.classify(
                            text = "$title ${change.quote}",
                            hasAction = true,
                            hasDate = parsedAtMs != null,
                            unsure = change.unsure,
                            unsureReason = change.unsureReason,
                        )
                        val atMs = parsedAtMs
                            ?: if (disposition == RemarkPolicy.Disposition.REVIEW_AND_REMIND) {
                                talkAtMs + RemarkPolicy.URGENT_REMIND_DELAY_MS
                            } else {
                                null
                            }
                        val values = buildMap<String, String> {
                            put(PhoneChange.TEXT, title.take(200))
                            if (atMs != null) put(PhoneChange.AT, atMs.toString())
                            putAll(reviewBase)
                        }
                        PhoneChange(
                            id = id,
                            at = talkAtMs,
                            kind = ChangeKind.REMIND,
                            target = ChangeTarget(null, "reminder", title.take(120), RemarkPolicy.UNREVIEWED_REMINDER_VISIBILITY),
                            values = values,
                            why = title.take(300),
                            source = "talk",
                            capture = captureId,
                            transport = Transport.PHONE_CHANGE,
                            status = ChangeStatus.PROPOSED,
                        )
                    }

                    isProject -> {
                        val e = targetEntry ?: return null
                        if (!Contract.supports(handshake, ReorgRequest.Op.ADD_TASK.feature)) return null
                        val preview = ReorgRequest.preview(
                            ReorgRequest.Op.ADD_TASK,
                            ReorgRequest.Target(e.id, e.title, "Project"),
                            catalogue,
                            ReorgRequest.Arg(title = title),
                            describe = clock::describe,
                        )
                        val reorg = ReorgRequest.change(preview, talkAtMs, id, e.visibility)
                        reorg.copy(
                            source = "talk",
                            capture = captureId,
                            status = ChangeStatus.PROPOSED,
                            values = reorg.values + reviewBase + mapOf(
                                PhoneChange.BASE_UPDATED to e.updatedMs.toString(),
                                PhoneChange.BASE_STATUS to e.status.orEmpty(),
                            ),
                        )
                    }

                    else -> null
                }
            }

            else -> null
        }
    }

    /** Converts a [ParsedDate] to local epoch millis (09:00 when only a calendar day was said). */
    internal fun resolveEpochMs(date: ParsedDate?, today: RoutineSchedule.Day, clock: AgentClock): Long? {
        if (date == null || (!date.hasDay && !date.hasTime)) return null
        val y = date.year
        val m = date.month
        val d = date.day
        val day = if (y != null && m != null && d != null) RoutineSchedule.Day(y, m, d) else today
        val minute = date.minuteOfDay ?: DEFAULT_MINUTE_OF_DAY
        val hh = (minute / 60).toString().padStart(2, '0')
        val mm = (minute % 60).toString().padStart(2, '0')
        return clock.parseLocal("${day}T$hh:$mm")
    }

    /**
     * 144/3.1 The held [change] with the person's own [text] or time [atMs] in place of the guess. A field the change does not have is ignored.
     * Null when there is nothing to edit (done, drop).
     */
    fun edited(change: PhoneChange, text: String?, atMs: Long?): PhoneChange? {
        val words = text?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
        val at = atMs?.toString()
        val op = change.values[PhoneChange.OP]?.let { ReorgRequest.Op.parse(it) }
        val values = LinkedHashMap(change.values)
        var target = change.target
        var why = change.why
        when {
            change.kind == ChangeKind.REMIND -> {
                if (words != null) {
                    values[PhoneChange.TEXT] = words
                    target = target.copy(title = words.take(120))
                    why = words
                }
                if (at != null) values[PhoneChange.AT] = at
            }
            change.kind == ChangeKind.LATER -> if (at != null) values[PhoneChange.UNTIL] = at
            change.kind == ChangeKind.REORG && op == ReorgRequest.Op.ADD_TASK -> if (words != null) {
                values[PhoneChange.TEXT] = words
                values[PhoneChange.TO] = words
            }
            change.kind == ChangeKind.REORG && op == ReorgRequest.Op.MOVE_DATE -> if (at != null) {
                // an appointment keeps its length
                val from = change.long(PhoneChange.TO)
                val end = change.long(PhoneChange.END)
                if (from != null && end != null) values[PhoneChange.END] = (atMs + (end - from)).toString()
                values[PhoneChange.TO] = at
            }
            else -> return null
        }
        return change.copy(values = values, target = target, why = why)
    }

    /** 143/1.1 Returns the handshake feature required to apply [change], or `null` when no gated feature is needed. */
    fun requiredFeature(change: PhoneChange): String? = when (change.kind) {
        ChangeKind.DONE -> if (change.values[PhoneChange.FOR_DATE] != null) Contract.F_RESULT_FOR_DATE else null
        ChangeKind.REORG -> change.values[PhoneChange.OP]?.let { ReorgRequest.Op.parse(it) }?.feature
        else -> null
    }

    /**
     * Rechecks that [change]'s target still exists and has not changed since the talk was held.
     * Returns `null` when safe to approve, or a plain human reason when approval must be refused.
     */
    fun verifyTargetUnchanged(
        change: PhoneChange,
        catalogue: List<CatalogueEntry>,
        baseIntentions: List<Intention>,
    ): String? {
        val targetId = change.target.id ?: return null // New reminder has no existing target.
        val entry = catalogue.firstOrNull { it.id == targetId }
            ?: return "This item is no longer in your memory. Reject this change or give the talk to Gemini."
        if (entry.archived) {
            return "This item was archived since the talk. Reject this change or give the talk to Gemini."
        }
        val op = change.values[PhoneChange.OP]?.let { ReorgRequest.Op.parse(it) }
        if (change.kind == ChangeKind.REORG && op == ReorgRequest.Op.ADD_TASK) {
            if ("Project" !in entry.kinds) {
                return "This item is no longer a project. Reject this change or give the talk to Gemini."
            }
            if (entry.status in setOf("done", "dropped")) {
                return "This project is no longer open. Reject this change or give the talk to Gemini."
            }
            // Fall through to verify BASE_UPDATED and BASE_STATUS too.
        }
        val baseUpdated = change.long(PhoneChange.BASE_UPDATED)
        if (baseUpdated != null && entry.updatedMs > baseUpdated) {
            return "This item changed since the talk. Reject this change or give the talk to Gemini."
        }
        val baseStatus = change.values[PhoneChange.BASE_STATUS]
        if (baseStatus != null && entry.status.orEmpty() != baseStatus) {
            return "This item's status changed since the talk. Reject this change or give the talk to Gemini."
        }
        val baseDue = change.values[PhoneChange.BASE_DUE]
        if (baseDue != null) {
            val isAppt = "Appointment" in entry.kinds
            val currentDue = (if (isAppt) entry.startsMs else entry.dueMs)?.toString().orEmpty()
            if (currentDue != baseDue) {
                return "This item's date changed since the talk. Reject this change or give the talk to Gemini."
            }
        }
        val baseStep = change.values[PhoneChange.BASE_STEP]
        if (baseStep != null) {
            val currentStep = (baseIntentions.firstOrNull { it.aboutId == targetId }?.dueMs ?: entry.nudgeMs)?.toString().orEmpty()
            if (currentStep != baseStep) {
                return "This item's reminder changed since the talk. Reject this change or give the talk to Gemini."
            }
        }
        return null
    }
}

/**
 * 140/1.1 Orchestrates holding talks for on-phone review, approving/rejecting proposed entries,
 * releasing talks back to Gemini, and transitioning held `'review'` Captures through the walled
 * queueable [Inbox.SET_STATUS_STATEMENT]. Never calls `patchWs` or `patchCatalogue`.
 */
internal class OutboxReviewUseCase(
    private val changes: PhoneChangeLog,
    private val graph: GraphStore,
    private val queue: WriteQueue,
    private val catalogueItems: () -> List<CatalogueEntry>,
    private val baseSet: () -> WorkingSet?,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val cancelForAbout: (String) -> Unit,
    private val armReminder: (text: String, atMs: Long, moveId: String, aboutId: String) -> Unit,
    private val recomputeView: () -> Unit,
    private val schedulePhoneSend: () -> Unit,
    private val planNextWake: () -> Unit,
    private val notifyDoubtfulIfDue: (Boolean) -> Unit = {},
) {
    /**
     * Evaluates [talk] for holding. When eligible, returns the planned `PROPOSED` entries so the caller
     * commits them first before writing the `'review'` Capture (143/1.1: a killed process cannot lose the talk).
     */
    fun planHold(captureId: String, talk: Talk, endedAt: Long, isTypedThread: Boolean): List<PhoneChange>? =
        OutboxReview.planHold(
            captureId = captureId,
            talk = talk,
            endedAt = endedAt,
            isTypedThread = isTypedThread,
            catalogue = catalogueItems(),
            intentions = baseSet()?.intentions.orEmpty(),
            handshake = baseSet()?.handshake,
            existingChanges = changes.all(),
            clock = clock(),
        )

    /** Stores held [entries] before the `'review'` Capture is written or queued, then refreshes view and wake alarms. */
    fun commitHeld(entries: List<PhoneChange>) {
        for (entry in entries) changes.add(entry)
        for (entry in entries) if (appliesBeforeApproval(entry)) armProposal(entry)
        if (entries.any { it.values[PhoneChange.UNSURE] == "true" }) notifyDoubtfulIfDue(true)
        recomputeView()
        planNextWake()
    }

    /**
     * Approves one [ChangeStatus.PROPOSED] entry. Returns `null` on success (or if already decided so a
     * double tap never sends twice), or a plain error message when handshake support is missing or the target disappeared or changed.
     */
    suspend fun approve(id: String): String? {
        val c = changes.get(id) ?: return "This proposed change is no longer here."
        if (c.status != ChangeStatus.PROPOSED) return null
        val neededFeature = OutboxReview.requiredFeature(c)
        if (neededFeature != null && !Contract.supports(baseSet()?.handshake, neededFeature)) {
            return "Your Gemini skill does not support this change right now. Update the skill, reject this change, or give the talk to Gemini."
        }
        val conflict = OutboxReview.verifyTargetUnchanged(c, catalogueItems(), baseSet()?.intentions.orEmpty())
        if (conflict != null) return conflict
        val approvedAt = now()
        val capId = c.capture
        val alreadyApproved = capId != null && changes.all().any {
            it.capture == capId && it.id != c.id && it.status != ChangeStatus.PROPOSED && it.values[PhoneChange.APPROVED_AT] != null
        }
        val approved = c.copy(
            status = ChangeStatus.UNSENT,
            // 145/39.3 (row 73): once approved, the old doubt no longer silences it
            values = c.values - PhoneChange.UNSURE + (PhoneChange.APPROVED_AT to approvedAt.toString()),
        )
        changes.add(approved)
        armProposal(approved)
        // 143/1.1 Move the Capture out of 'review' to 'filed' immediately on the first approval so recovery, reinstall, or clean copy can never re-release it to Gemini.
        if (capId != null && !alreadyApproved) writeCaptureStatus(capId, Inbox.FILED, approvedAt)
        recomputeView()
        schedulePhoneSend()
        planNextWake()
        return null
    }

    /** 144/3.1 Changes a held entry before it is approved. Null on success, else why not. Nothing is sent: it still waits for Approve. */
    fun edit(id: String, text: String?, atMs: Long?): String? {
        val c = changes.get(id)?.takeIf { it.status == ChangeStatus.PROPOSED } ?: return "This proposed change is no longer here."
        if (atMs != null && atMs <= now()) return "That time has already passed."
        val next = OutboxReview.edited(c, text, atMs) ?: return "There is nothing to edit here. Approve or reject it."
        if (next == c) return null
        changes.held = changes.held - id // 144/3.3 edited from another list: no longer held
        cancelProposalAlarm(c)
        changes.add(next)
        if (appliesBeforeApproval(next)) armProposal(next)
        recomputeView()
        planNextWake()
        return null
    }

    /** 144/3.1 A rejection held on screen must not ring meanwhile; Undo sets the reminder again. */
    fun holdReject(id: String, held: Boolean) {
        val c = changes.get(id)?.takeIf { it.status == ChangeStatus.PROPOSED } ?: return
        // 144/3.2 it also leaves the view, so no re-plan raises it while the rejection waits
        changes.held = if (held) changes.held + id else changes.held - id
        if (held) cancelProposalAlarm(c) else if (appliesBeforeApproval(c)) armProposal(c)
        recomputeView()
        planNextWake()
    }

    /**
     * Rejects one [ChangeStatus.PROPOSED] entry together with every pending change that depends on
     * an item it creates (`PROPOSED` / undoable `UNSENT` dependents are removed locally; any
     * already-sent / `NEEDS_ASKING` / queued dependents are withdrawn via `WITHDRAW`, never dropped
     * silently). Transitions all touched held Captures and replans.
     */
    suspend fun reject(id: String): Boolean {
        val c = changes.get(id) ?: return false
        if (c.status != ChangeStatus.PROPOSED) return false
        val deps = PhoneChangeDeps.dependentsOf(id, changes.all())
        val at = now()
        val touchedCaptures = LinkedHashSet<String>()
        c.capture?.let { touchedCaptures += it }
        val toRemoveIds = HashSet<String>()
        val toWithdrawIds = ArrayList<String>()
        val toCancel = ArrayList<PhoneChange>()
        toRemoveIds += c.id
        toCancel += c
        for (d in deps) {
            when {
                d.status == ChangeStatus.PROPOSED -> {
                    toRemoveIds += d.id
                    toCancel += d
                    d.capture?.let { touchedCaptures += it }
                }
                d.status == ChangeStatus.UNSENT && !d.queued && d.transport != Transport.CAPTURE -> {
                    toRemoveIds += d.id
                    toCancel += d
                }
                d.transport == Transport.PHONE_CHANGE -> {
                    toWithdrawIds += d.id
                }
            }
        }
        changes.remove { it.id in toRemoveIds }
        for (removedId in toRemoveIds) queue.remove("phone-changes:$removedId")
        for (entry in toCancel) cancelProposalAlarm(entry)
        if (toWithdrawIds.isNotEmpty()) {
            changes.add(
                PhoneChange(
                    SaidWords.newId(),
                    at,
                    ChangeKind.WITHDRAW,
                    ChangeTarget(null, "log", "withdrawn dependent entries"),
                    mapOf(PhoneChange.IDS to toWithdrawIds.joinToString(",")),
                    "dependent on rejected $id",
                    "review",
                ),
            )
        }
        for (capId in touchedCaptures) finishCaptureIfDecided(capId, at)
        recomputeView()
        if (toWithdrawIds.isNotEmpty()) schedulePhoneSend()
        planNextWake()
        return true
    }

    /** T70: restores a retracted draft on Undo and re-arms its alarm if it applies before approval. */
    fun restore(c: PhoneChange) {
        changes.add(c)
        changes.held = changes.held - c.id
        if (appliesBeforeApproval(c)) armProposal(c)
        recomputeView()
        planNextWake()
    }

    /**
     * Hands a held talk back to Gemini before its first approval: releases the Capture as `'new'`,
     * cancels any alarm created by proposed reminders, and deletes its `PROPOSED` entries together
     * with any pending dependents targeting items those proposals created.
     */
    suspend fun giveToGemini(captureId: String): Boolean {
        val allNow = changes.all()
        val entries = allNow.filter { it.capture == captureId }
        val proposed = entries.filter { it.status == ChangeStatus.PROPOSED }
        if (proposed.isEmpty()) return false
        if (entries.any { it.status != ChangeStatus.PROPOSED && it.values[PhoneChange.APPROVED_AT] != null }) return false
        val at = now()
        val ids = proposed.mapTo(HashSet()) { it.id }
        val touchedCaptures = LinkedHashSet<String>()
        val toWithdrawIds = LinkedHashSet<String>()
        val toCancel = ArrayList<PhoneChange>(proposed)
        for (p in proposed) {
            for (d in PhoneChangeDeps.dependentsOf(p.id, allNow)) {
                if (d.id in ids) continue
                when {
                    d.status == ChangeStatus.PROPOSED -> {
                        ids += d.id
                        toCancel += d
                        d.capture?.let { if (it != captureId) touchedCaptures += it }
                    }
                    d.status == ChangeStatus.UNSENT && !d.queued && d.transport != Transport.CAPTURE -> {
                        ids += d.id
                        toCancel += d
                    }
                    d.transport == Transport.PHONE_CHANGE -> {
                        toWithdrawIds += d.id
                    }
                }
            }
        }
        releaseCaptureAsNew(captureId, at)
        for (entry in toCancel) cancelProposalAlarm(entry)
        changes.remove { it.id in ids }
        for (removedId in ids) queue.remove("phone-changes:$removedId")
        if (toWithdrawIds.isNotEmpty()) {
            changes.add(
                PhoneChange(
                    SaidWords.newId(),
                    at,
                    ChangeKind.WITHDRAW,
                    ChangeTarget(null, "log", "withdrawn dependent entries"),
                    mapOf(PhoneChange.IDS to toWithdrawIds.joinToString(",")),
                    "dependent on released talk $captureId",
                    "review",
                ),
            )
        }
        for (capId in touchedCaptures) finishCaptureIfDecided(capId, at)
        recomputeView()
        if (toWithdrawIds.isNotEmpty()) schedulePhoneSend()
        planNextWake()
        return true
    }

    /** Releases a held `'review'` Capture back to `'new'` (or queues the transition when unreachable). */
    suspend fun releaseCaptureAsNew(captureId: String, atMs: Long = now()) {
        writeCaptureStatus(captureId, Inbox.NEW, atMs)
    }

    /** 143/1.1 Moves a held `'review'` Capture to `'filed'` (idempotent if already `'filed'`, or queued when unreachable). */
    suspend fun markCaptureFiled(captureId: String, atMs: Long = now()) {
        writeCaptureStatus(captureId, Inbox.FILED, atMs)
    }

    private suspend fun finishCaptureIfDecided(captureId: String, atMs: Long) {
        val remaining = changes.all().filter { it.capture == captureId }
        if (remaining.any { it.status == ChangeStatus.PROPOSED }) return
        val anyApproved = remaining.any { it.values[PhoneChange.APPROVED_AT] != null }
        writeCaptureStatus(captureId, if (anyApproved) Inbox.FILED else Inbox.DISCARDED, atMs)
    }

    private suspend fun writeCaptureStatus(captureId: String, status: String, atMs: Long) {
        val w = Inbox.setStatusWrite(captureId, status, atMs)
        try {
            val res = graph.run(w.statement, w.params, write = true)
            if (res.rows.isEmpty()) queue.add(w)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("OutboxReview", "capture status $status queued for $captureId: ${e.message}")
            queue.add(w)
        }
    }

    /** T59 + T69: Only a non-doubtful new dated or urgent reminder with no target rings while waiting for review (`Overlay.isAdditiveProposal`). */
    private fun appliesBeforeApproval(c: PhoneChange) =
        c.values[PhoneChange.UNSURE] != "true" &&
            c.kind == ChangeKind.REMIND && c.target.id == null && (c.long(PhoneChange.AT) ?: c.untilMs) != null

    /** 144/3.1 The exact phone timer of a suggested reminder or a moved one; arming again replaces the earlier time. T69: never arm a past time. */
    private fun armProposal(c: PhoneChange) {
        if (c.kind != ChangeKind.REMIND && c.kind != ChangeKind.LATER) return
        val atMs = c.long(PhoneChange.AT) ?: c.untilMs ?: return
        if (atMs <= now()) return
        val about = c.target.id ?: if (c.kind == ChangeKind.REMIND) ChangeTarget.phoneIdFor(c.id) else return
        armReminder(c.values[PhoneChange.TEXT] ?: c.target.title, atMs, "phone:${c.id}", about)
    }

    private fun cancelProposalAlarm(c: PhoneChange) {
        // T59: an unapproved change to an existing item armed nothing, so the item's own reminder stays
        if (RemarkPolicy.keepExistingReminder(hasTargetId = c.target.id != null, isProposed = c.status == ChangeStatus.PROPOSED)) return
        if (c.kind == ChangeKind.REMIND && c.target.id == null) {
            cancelForAbout(ChangeTarget.phoneIdFor(c.id))
        } else if (c.kind in setOf(ChangeKind.REMIND, ChangeKind.FOLLOW_UP, ChangeKind.LATER, ChangeKind.WORKING_ON_IT)) {
            c.target.id?.let(cancelForAbout)
        }
    }
}
