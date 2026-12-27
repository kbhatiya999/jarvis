package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Candidate
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ContainmentGate
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.domain.NudgePolicy

/**
 * 30/3.3 What a wake has to consider: everything due within the batch window (30/3.1 then decides each), found from the working set, today's routine slots and the ledger. Pure: the planner (when to wake) and
 * the wake (what to raise) use the same functions, so a step the planner waits for is the step the wake finds.
 */
object WakeCandidates {
    /** A routine slot that may be raised has no Move: it is urgent because the routine is essential or a hard deadline depends on it (2.3 only makes essential or tied slots raisable). */
    const val SLOT_URGENCY = 2

    /** A candidate with what the wake needs to talk about it: the planned step, or the slot, or neither (a deadline found by a look, a rhythm event). */
    data class Entry(val candidate: Candidate, val intention: Intention? = null, val slot: RoutineSchedule.Slot? = null, val visibility: String = "normal")

    /**
     * The planned steps that may still be raised: the working set's steps (the skill's per-day Moves about a routine with a slot left out) and the slots that may be raised, not too long past, not left to an
     * exact timer ([exactMoveIds], [exactTimers]: 30/2.4) and not already dealt with in the [ledger] (the same item at the same minute).
     */
    fun forDayMode(steps: List<Intention>, dayMode: DayMode): List<Intention> =
        if (dayMode == DayMode.OFFICE) steps
        else steps.filter { isOwn(it) || !DayMode.shouldSuppress(it.about, dayMode) }

    fun steps(
        ws: WorkingSet?, slots: List<RoutineSchedule.Slot>, now: Long, talkedAbout: List<Pair<String, Long>>, exactMoveIds: Set<String>, exactTimers: List<ReminderIdentity.Timer>, ledger: Ledger,
        /** 40/6.2 and 40/6.3 What the phone derived about the day: readiness checks and the deadline sentinel ([ReadyChecks]). They are steps of the phone's own, never in the graph. */
        derived: List<Intention> = emptyList(),
        dayMode: DayMode = DayMode.OFFICE,
        catById: Map<String, CatalogueEntry> = emptyMap(),
        clock: AgentClock? = null,
        /** 148/3.1 What the person put off ([com.kbhatiya999.jarvis.domain.TurnBook.holds]). Their own reminders are still raised. */
        holds: Map<String, com.kbhatiya999.jarvis.domain.ItemMoment.Hold> = emptyMap(),
    ): List<Intention> {
        val visibleSlots = (if (dayMode == DayMode.OFFICE) slots else slots.filterNot { DayMode.shouldSuppress(it.title, dayMode) })
            .filter { ContainmentGate.checkById(it.routineId, catById, now, it.title).show }
        val suppressedIds = if (dayMode == DayMode.OFFICE) emptySet() else slots.filter { DayMode.shouldSuppress(it.title, dayMode) }.map { it.routineId }.toSet()
        val deferredUntil = ws?.deadlines.orEmpty().mapNotNull { d ->
            val nudge = d.nextNudgeMs
            if (nudge != null && nudge > now && (d.dueMs == null || d.dueMs > now)) d.id to nudge else null
        }.toMap()
        val parkedIds = buildSet {
            ws?.deadlines.orEmpty().forEach { d ->
                val blockerCount = ws?.hurdles.orEmpty().count { it.matches(d.id, d.title) }
                if (CheckInScore.isParkedMilestone(null, d.waitingOn, d.parkedUntilMs, d.nextNudgeMs, d.dueMs, blockerCount, 1, now)) add(d.id)
            }
            ws?.waitingFor.orEmpty().forEach { wf ->
                val blockerCount = ws?.hurdles.orEmpty().count { it.matches(wf.id, wf.title) }
                if (CheckInScore.isParkedMilestone("waiting", wf.waitingOn, wf.parkedUntilMs, wf.wakeMs, null, blockerCount, 0, now)) add(wf.id)
            }
        }
        val staleUndatedIds = ws?.deadlines.orEmpty()
            .filter { NowPicker.isStaleUndatedNudge(it, now) }
            .mapTo(HashSet()) { it.id }
        return (RoutineSchedule.withoutCovered(ws?.intentions.orEmpty(), visibleSlots) + RoutineSchedule.candidates(visibleSlots, now, talkedAbout) + derived)
            .map { i ->
                val defer = deferredUntil[i.aboutId]
                val preDeadlineAction = i.action in setOf("remind", "check-in", "coach-toward") || i.moveId?.startsWith(ReadyChecks.SENTINEL_PREFIX) == true
                if (!isOwn(i) && defer != null && preDeadlineAction && i.dueMs < defer) i.copy(dueMs = defer) else i
            }
            .filter {
                it.dueMs >= now - WakePlanner.OVERDUE_GRACE_MS &&
                    it.moveId !in exactMoveIds &&
                    !WakePlanner.isCoveredByTimer(exactTimers, it) &&
                    !ledger.handled(ReminderIdentity.key(it.aboutId, it.dueMs).toString()) &&
                    (isOwn(it) || (it.aboutId !in parkedIds && it.aboutId !in staleUndatedIds && it.aboutId !in suppressedIds && !DayMode.shouldSuppress(it.about, dayMode))) &&
                    ContainmentGate.checkById(it.aboutId, catById, now, it.about).show &&
                    (clock == null || ItemMomentGate.allowsStep(
                        intention = it,
                        deadline = ws?.deadlines?.firstOrNull { d -> d.id == it.aboutId },
                        entry = catById[it.aboutId],
                        clock = clock,
                        nowMs = now,
                        isOwn = isOwn(it),
                        isSlot = it.moveId?.startsWith(RoutineSchedule.SLOT_PREFIX) == true,
                        hold = holds[it.aboutId],
                    ))
            }
    }

    /** 70/3 True when [i] is a hard deadline or own reminder with 0 to 45 min remaining before its cutoff. */
    fun isFastLaneCutoff(i: Intention, ws: WorkingSet?, now: Long): Boolean {
        if (now <= 0L) return false
        val hardDl = ws?.deadlines?.firstOrNull { it.id == i.aboutId && it.hard }
        if (!isOwn(i) && hardDl == null) return false
        val cutoff = hardDl?.dueMs ?: i.windowEndMs ?: i.dueMs
        return cutoff >= now && cutoff - now <= AttentionPacer.FAST_LANE_MS
    }

    /** T16: Dated reminder, bill, parent's medicine, or item marked important: never backs off. */
    fun isProtected(i: Intention, ws: WorkingSet?): Boolean {
        val dl = ws?.deadlines?.firstOrNull { it.id == i.aboutId }
        return NudgePolicy.neverBacksOff(
            own = isOwn(i),
            hasDate = dl?.dueMs != null,
            important = dl?.hard == true || (dl?.criticality ?: 0) >= NudgePolicy.IMPORTANT_CRITICALITY,
            title = dl?.title ?: i.about,
        )
    }

    /** When a step may be raised: its time, or the end of its item's back-off when it was raised and ignored (30/3.2), bypassed in the 45m hard-cutoff fast-lane or for T16 protected items. */
    fun effectiveMs(i: Intention, ledger: Ledger, ws: WorkingSet? = null, now: Long = 0L): Long =
        if (isFastLaneCutoff(i, ws, now) || isProtected(i, ws)) i.dueMs else maxOf(i.dueMs, ledger.cooldownEnd(i.aboutId) ?: 0L)

    /** 30/4.1 A step the person set themselves: a reminder they asked for (made on the phone), not a routine slot and not Gemini's plan. Even asleep it may reach them, quietly. */
    fun isOwn(i: Intention): Boolean = i.action == "remind" && i.by?.startsWith(Contract.PHONE_BY) == true && i.moveId?.startsWith(RoutineSchedule.SLOT_PREFIX) != true

    /** The level of [Urgency] of a step: its item's deadline (a step is urgent when what it serves is), or [SLOT_URGENCY] for a routine slot; 0 when the item has no deadline in the working set. */
    fun urgencyOf(i: Intention, ws: WorkingSet?, now: Long): Int = when {
        i.moveId?.startsWith(RoutineSchedule.SLOT_PREFIX) == true -> SLOT_URGENCY
        // 40/6.2 and 40/6.3 a readiness check and a renegotiation are a talk that earns a voice; a warning ahead of a deadline is one too, and a deadline due within a day keeps its own level
        i.moveId?.startsWith(ReadyChecks.AFTER_PREFIX) == true || i.moveId?.startsWith(ReadyChecks.READY_PREFIX) == true -> ReadyChecks.URGENCY
        i.moveId?.startsWith(ReadyChecks.SENTINEL_PREFIX) == true -> maxOf(ReadyChecks.URGENCY, ws?.deadlines?.firstOrNull { it.id == i.aboutId }?.urgency(now) ?: 0)
        else -> ws?.deadlines?.firstOrNull { it.id == i.aboutId }?.urgency(now) ?: 0
    }

    /** The look or rhythm event a reason stands for, as a candidate with no item (null for a planned step, a retry, the night sort). */
    private fun rhythmOf(reason: WakeReason): Candidate? = when (reason) {
        WakeReason.MORNING -> Candidate(SpeakPolicy.LOOK_PREFIX + "morning", Origin.RHYTHM, title = "the first look of the day")
        WakeReason.BAND_END -> Candidate(SpeakPolicy.LOOK_PREFIX + "band-end", Origin.RHYTHM, title = "the end-of-band check-in")
        WakeReason.EVENING -> Candidate(SpeakPolicy.LOOK_PREFIX + "evening", Origin.RHYTHM, title = "the evening look back")
        WakeReason.FOLLOW_UP -> Candidate(SpeakPolicy.LOOK_PREFIX + "follow-up", Origin.RHYTHM, title = "the follow-up on what went to Gemini")
        else -> null
    }

    /**
     * Everything the wake [plan] may raise, before the gate decides each: the [steps] whose time (or end of back-off) is within [rules]'s window of [now]; for a look around, the morning, the evening and the
     * follow-up also the deadlines that are urgent (level 1 or more) and not already a step here; and the rhythm event itself. [useFit] is false while the skill that wrote the plan is too old to have a `fit` (30/7.1). With [voiceFrom] 0 (everything may speak) a plain look with nothing else is a
     * candidate of its own, as the model alone decided before the gate. A retry is the one talk again ([retryAbout] is what it was about).
     */
    fun entries(plan: WakePlan, ws: WorkingSet?, now: Long, steps: List<Intention>, slots: List<RoutineSchedule.Slot>, ledger: Ledger, rules: Batch.Rules, voiceFrom: Int, retryAbout: String?, useFit: Boolean = true, catById: Map<String, CatalogueEntry> = emptyMap(), clock: com.kbhatiya999.jarvis.core.agent.AgentClock? = null, holds: Map<String, com.kbhatiya999.jarvis.domain.ItemMoment.Hold> = emptyMap()): List<Entry> {
        if (plan.reason == WakeReason.NIGHT_SORT) return emptyList()
        if (plan.reason == WakeReason.RETRY) return listOf(Entry(Candidate(retryAbout ?: "look:retry", Origin.RETRY, title = "the talk that could not be spoken")))
        val out = ArrayList<Entry>()
        val horizon = now + rules.windowMs
        steps.filter { effectiveMs(it, ledger, ws, now) <= horizon }.forEach { i ->
            val slot = RoutineSchedule.slotFor(i.moveId, slots)
            val origin = ReadyChecks.originOf(i.moveId) ?: if (slot != null) Origin.SLOT else Origin.STEP
            out += Entry(Candidate(i.aboutId, origin, urgencyOf(i, ws, now), i.dueMs, i.about, own = isOwn(i), action = i.action, fit = if (useFit) i.fit else "", fastLane = isFastLaneCutoff(i, ws, now), neverBacksOff = isProtected(i, ws)), i, slot, i.visibility)
        }
        if (plan.reason != WakeReason.PLANNED) {
            ws?.deadlines.orEmpty().filter { d ->
                val u = d.urgency(now)
                val deferredHard = u >= Urgency.MAX && d.nextNudgeMs != null && d.nextNudgeMs > now && (d.dueMs == null || d.dueMs > now)
                val blockerCount = ws?.hurdles.orEmpty().count { it.matches(d.id, d.title) }
                val parked = CheckInScore.isParkedMilestone(null, d.waitingOn, d.parkedUntilMs, d.nextNudgeMs, d.dueMs, blockerCount, 1, now)
                !deferredHard && !parked && !NowPicker.isStaleUndatedNudge(d, now) && u >= 1 && out.none { it.candidate.id == d.id } &&
                    ContainmentGate.checkById(d.id, catById, now, d.title).show &&
                    (clock == null || com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate.checkDeadline(d, catById[d.id], clock, now, hold = holds[d.id]).allowSpeechAndContext)
            }.forEach { d ->
                val fast = d.hard && d.dueMs != null && d.dueMs >= now && d.dueMs - now <= AttentionPacer.FAST_LANE_MS
                val neverBackOff = NudgePolicy.neverBacksOff(hasDate = d.dueMs != null, important = d.hard || d.criticality >= NudgePolicy.IMPORTANT_CRITICALITY, title = d.title)
                out += Entry(Candidate(d.id, Origin.DEADLINE, d.urgency(now), d.dueMs, d.title, fastLane = fast, neverBacksOff = neverBackOff), visibility = d.visibility)
            }
            rhythmOf(plan.reason)?.let { out += Entry(it) }
            if (plan.reason == WakeReason.FLOOR && voiceFrom <= 0 && out.isEmpty()) out += Entry(Candidate(SpeakPolicy.LOOK_PREFIX + "floor", Origin.LOOK, title = "a look around"))
        }
        return out
    }

    /** Schema v6 (`PROJECT-10`): deterministic check-in score for candidate ranking without breaking urgent priority ordering. */
    fun score(entry: Entry, ws: WorkingSet?, ledger: Ledger, now: Long): Int {
        val dl = ws?.deadlines?.firstOrNull { it.id == entry.candidate.id }
        val blockerCount = ws?.hurdles.orEmpty().count { it.matches(entry.candidate.id, entry.candidate.title) }
        val parked = dl != null && CheckInScore.isParkedMilestone(null, dl.waitingOn, dl.parkedUntilMs, dl.nextNudgeMs, dl.dueMs, blockerCount, 1, now)
        if (parked) return 0
        val cooldownPenalty = if ((ledger.cooldownEnd(entry.candidate.id) ?: 0L) > now) 20 else 0
        return CheckInScore.score(
            CheckInScore.Factors(
                basePriority = entry.candidate.urgency * 20 + if (entry.candidate.own) 15 else 0,
                criticality = dl?.criticality ?: 0,
                deadlineProximity = CheckInScore.deadlineProximity(dl?.dueMs ?: entry.candidate.dueMs, now),
                openBlockers = blockerCount,
                actionableRemaining = if (entry.slot != null || dl != null) 1 else 0,
                cooldownPenalty = cooldownPenalty,
            ),
        )
    }
}
