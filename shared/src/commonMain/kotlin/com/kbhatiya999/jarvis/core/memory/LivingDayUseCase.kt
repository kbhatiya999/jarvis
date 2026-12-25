package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.PhoneCopy
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.domain.MemoryReadPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * 131/1.1 Living-day backwards plan, readiness checks, deadline sentinel, ask windows, speak-gate admit, and `PhoneSync` polling.
 * Extracted from `LivingDayOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class LivingDayUseCase(
    private val settings: MemorySettings,
    private val memoryReads: MemoryReadPort,
    private val catalogue: Watchable<Catalogue.Saved>,
    private val connectionKey: () -> String,
    private val currentWorkingSet: () -> WorkingSet?,
    private val baseSyncVersion: () -> Long?,
    private val lastHandOffSyncVersion: () -> Long?,
    private val setLastHandOffSyncVersion: (Long?) -> Unit,
    private val isGraphReady: () -> Boolean,
    private val now: () -> Long,
    private val clock: () -> AgentClock,
    private val todaySlots: (WorkingSet?) -> List<RoutineSchedule.Slot>,
    private val effectiveAnchors: () -> List<Basics.Anchor>,
    private val lookaheadPlan: (Int) -> Lookahead.Plan?,
    private val wakeRules: () -> WakeRules,
    private val senses: () -> Senses?,
    private val refreshWorkingSet: suspend () -> WorkingSet?,
    private val refreshCatalogueForce: suspend () -> Unit,
) {
    fun dayStart(): Long? = clock().parseLocal("${clock().localDate(now())}T00:00")

    /** "20:00": the clock time of [ms] on its day (for the words of a readiness check and the day block). */
    fun hhmmOf(ms: Long): String = LivingDay.hhmm(((ms - (dayStart() ?: 0L)) / 60_000L).toInt())

    /** What an item or an anchor needs first and what is in its way, by id, else by its title (the catalogue copy, 40/2.2). */
    fun needsLookup(): (String?, String) -> LivingDay.Needs {
        val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty().filter { !it.archived }
        val byId = cat.associateBy { it.id }
        return { id, label ->
            val l = label.trim()
            val e = id?.let { byId[it] } ?: cat.firstOrNull { it.title.equals(l, ignoreCase = true) }
                ?: cat.firstOrNull { l.length >= 3 && it.title.length >= 3 && (it.title.contains(l, ignoreCase = true) || l.contains(it.title, ignoreCase = true)) && it.kinds.any { k -> k == "Routine" || k == "Task" || k == "Appointment" } }
            LivingDay.Needs(e?.needs.orEmpty(), e?.blockedBy.orEmpty())
        }
    }

    /** 40/6.1 The day's facts: the anchors of the working set, today's appointments, routine slots with a time and planned steps, the clock and the person's sleep length and free-from hour. Null before anything was read. */
    fun dayInput(): LivingDay.Input? {
        val ws = currentWorkingSet() ?: return null
        val start = dayStart() ?: return null
        val c = clock()
        val at = now()
        val day = RoutineSchedule.Day.parse(c.localDate(at)) ?: return null
        fun min(ms: Long) = ((ms - start) / 60_000L).toInt()
        val dayMs = 86_400_000L
        val blocks = ArrayList<LivingDay.Block>()
        ws.appointments.forEach { a -> val aAt = a.atMs ?: return@forEach; if (aAt in start until start + dayMs) blocks += LivingDay.Block(a.id, a.title, min(aAt), min(aAt + Lookahead.APPOINTMENT_DEFAULT_MS), LivingDay.BlockKind.APPOINTMENT, prepLeadMin = a.prepLeadMin) }
        todaySlots(ws).filter { it.open && it.startMs != null && it.startMs!! >= start }.forEach { s ->
            val from = min(s.startMs!!); val to = s.endMs?.let { min(it) } ?: from
            blocks += LivingDay.Block(s.routineId, s.title, from, maxOf(to, from), LivingDay.BlockKind.SLOT, flexible = to - from > LivingDay.SLOT_BLOCK_MAX_MIN, prepLeadMin = s.prepLeadMin)
        }
        ws.intentions.filter { it.dueMs in start until start + dayMs && it.action != "remind" && it.moveId?.startsWith(RoutineSchedule.SLOT_PREFIX) != true && !ReadyChecks.isDerived(it.moveId) }.forEach { i ->
            blocks += LivingDay.Block(i.aboutId, i.about, min(i.dueMs), min(i.dueMs) + LivingDay.STEP_BLOCK_MIN, LivingDay.BlockKind.STEP)
        }
        return LivingDay.Input(
            effectiveAnchors(), day.isoDow, blocks, min(at), settings.sleepHours.takeIf { it > 0 }, settings.freeFromHour.takeIf { it > 0 }?.let { it * 60 }, needsLookup(),
        )
    }

    /** 40/6.1 Today's plan worked out backwards from the anchors ([LivingDay.build]), or null before anything was read. */
    fun dayPlan(): LivingDay.Plan? = dayInput()?.let { LivingDay.build(it) }

    /** 40/6.1 The answer to "what if X runs late / starts at HH:MM?": one plain sentence, today only. Reads nothing, writes nothing, picks no date. [toText] is a 24-hour "HH:MM" or empty; [lateBy] minutes or null. */
    fun dayRipple(what: String, lateBy: Int?, toText: String?): String {
        val input = dayInput() ?: return "I have not read your memory yet, so I do not know your day."
        val to = toText?.trim()?.split(':')?.takeIf { it.size == 2 }?.let { q -> val h = q[0].toIntOrNull(); val m = q[1].toIntOrNull(); if (h != null && m != null && h in 0..23 && m in 0..59) h * 60 + m else null }
        // a time after midnight ("00:30") belongs to the end of today when it is early and the day is late
        val at = to?.let { if (it < 6 * 60 && input.nowMin > 12 * 60) it + LivingDay.DAY_MIN else it }
        return LivingDay.answer(LivingDay.build(input), input, LivingDay.Change(what, lateBy?.takeIf { it > 0 }, at))
    }

    fun slug(s: String) = s.lowercase().filter { it.isLetterOrDigit() }.take(40).ifEmpty { "anchor" }

    /** 40/6.2 What has a time today and open prerequisites or blockers: the anchors (ready-by, else their time) and the appointments and slots whose catalogue entry needs something. */
    fun readySources(): List<ReadyChecks.Source> {
        val input = dayInput() ?: return emptyList()
        val start = dayStart() ?: return emptyList()
        val needsOf = input.needsOf
        val vis = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty().associate { it.id to it.visibility }
        fun ms(min: Int) = start + min * 60_000L
        val fromAnchors = input.anchors.filter { it.on(input.isoDay) && it.kind != "wake" && it.kind != "sleep" }.map { a ->
            val n = needsOf(null, a.label)
            ReadyChecks.Source("anchor-" + slug(a.label.ifBlank { a.kind }), a.label.ifBlank { a.kind }.replaceFirstChar { it.uppercase() }, ms(a.atMin), a.readyByMin?.let(::ms), n.needs, n.blockedBy)
        }
        val fromBlocks = input.blocks.filter { it.kind != LivingDay.BlockKind.STEP && it.id != null }.map { b ->
            val n = needsOf(b.id, b.title)
            ReadyChecks.Source(b.id!!, b.title, ms(b.startMin), null, n.needs, n.blockedBy, vis[b.id] ?: "normal", prepLeadMin = b.prepLeadMin)
        }
        return fromAnchors + fromBlocks
    }

    /** 40/6.2 The readiness checks Today shows: the check's time has come (the lead before the prerequisites are due), it has not started and was not answered "ready". */
    fun readyCards(): List<ReadyChecks.Source> {
        val at = now()
        return ReadyChecks.dueCards(readySources(), at, settings.readyLeadMin * 60_000L, settings.readyAcks(at))
    }

    /** 40/6.2 "Ready": the person's own answer, kept on this phone for today. Changes nothing in the graph. */
    fun ackReady(s: ReadyChecks.Source) = settings.ackReady(ReadyChecks.ackKey(s.id, s.atMs), now())

    /** 40/6.3 The hard deadlines the sentinel looks at, with whether a step is planned for them and whether the lookahead says there is little room. */
    fun sentinelDeadlines(ws: WorkingSet): List<ReadyChecks.Deadline> {
        val at = now()
        val kinds = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty().associate { it.id to (if ("Project" in it.kinds) "Project" else "Task") }
        val squeezed = lookaheadPlan(Lookahead.SQUEEZE_DAYS)?.flags.orEmpty().filter { it.second.kind == Lookahead.FlagKind.SQUEEZE }.flatMap { it.second.ids }.toSet()
        return ws.deadlines.filter { it.hard && it.dueMs != null }.map { d ->
            val planned = (d.plan.nextNudgeMs ?: 0L) > at || d.steps.any { it.action != "hold" } || ws.intentions.any { it.aboutId == d.id }
            ReadyChecks.Deadline(d.id, d.title, d.dueMs!!, true, kinds[d.id] ?: "Task", d.visibility, planned, d.id in squeezed)
        }
    }

    /** 40/6.2 and 40/6.3 Everything the phone raises on its own about the day: readiness checks, a warning ahead of a hard deadline with no step, a renegotiation after a miss. The planner and the wake both read it. */
    fun derivedRaises(ws: WorkingSet?): List<Intention> {
        ws ?: return emptyList()
        val at = now()
        val ledger = settings.ledger()
        val ds = sentinelDeadlines(ws)
        return ReadyChecks.readiness(readySources(), at, settings.readyLeadMin * 60_000L, settings.readyAcks(at), ::hhmmOf) +
            ReadyChecks.before(ds, at, ledger, clock()::describe) + ReadyChecks.after(ds, at, ledger, Stuck.ids(ws, ledger, at), settings.overdueAsked())
    }

    /**
     * 30/3.1 What the gate needs to know about the person and the day right now: the clock, the holds (the rules in [wakeRules], a requested quiet, the cap, the wait, the free-model pause) and what the
     * phone senses. Step 4 fills more of [SpeakPolicy.State] from [Senses] here.
     */
    fun speakState(senses: Senses?, log: WakeLog): SpeakPolicy.State {
        val c = clock()
        val n = now()
        val today = c.localDate(n)
        val hour = c.hour(n)
        val rules = wakeRules()
        val dayStart = c.parseLocal("${today}T00:00") ?: (n - n.mod(86_400_000L))
        return SpeakPolicy.State(
            dayStartMs = dayStart, hour = hour,
            limits = SpeakPolicy.Limits(
                enabled = rules.enabled, quietUntilMs = maxOf(settings.quietUntil, settings.heavyPauseUntilMs), quietHoursNow = rules.isQuiet(hour), dailyCap = rules.dailyCap, spokenToday = if (log.day == today) log.spokenToday else 0,
                gapMs = WakePlanner.gap(rules, log), lastSpokeAt = log.lastSpokeAt, ignoredInARow = log.ignoredInARow, quotaUntilMs = settings.geminiQuotaUntil,
            ),
            canSpeak = senses?.canSpeak ?: true, whyNot = senses?.whyNot, headphones = senses?.headphones == true,
            // 30/4.1 the free signals about the person: not known (the defaults) when the platform does not say
            asleep = senses?.asleep == true, nextAlarmMs = senses?.nextAlarmMs, inUse = senses?.inUse, car = senses?.car == true, meeting = senses?.inMeeting == true, batteryLow = senses?.batteryLow == true,
            handOffUnderWay = handOffUnderWay(),
            // 30/6.3 what the person did lately, per kind and part of the day
            tuning = Tuning.from(settings.ledger(), c::hour),
            // 40/4.1 the ask windows (the graph's win over the local fallback) and the day and minute they are judged at; 40/4.3 the heavy items that said not today
            asks = effectiveAsks(), dayOfWeek = c.dayOfWeek(n), minute = ((n - dayStart) / 60_000L).toInt().coerceIn(0, 1439),
            notToday = settings.neglect().notTodayOn(today),
        )
    }

    /** 40/4.1 The ask windows in force: the graph's (read-only, written by Gemini from what the person said) when it has any, else the local fallback of the speak-up page, else none. */
    fun effectiveAsks(): AskWindows.Windows = AskWindows.effective(currentWorkingSet()?.askWindows ?: AskWindows.Windows.EMPTY, settings.askFallback())

    /** 65/1.2 Current AskWindow status (`Active` / `Quiet` / `None`) for the `Today` screen badge. */
    fun askWindowStatus(): AskWindows.Status {
        val c = clock()
        val at = now()
        val day = c.localDate(at)
        val dayStartMs = c.parseLocal("${day}T00:00") ?: 0L
        val minute = ((at - dayStartMs) / 60_000L).toInt().coerceIn(0, 1439)
        val rules = wakeRules()
        val quietNow = !rules.enabled || rules.isQuiet(c.hour(at)) || maxOf(settings.quietUntil, settings.heavyPauseUntilMs) > at
        return AskWindows.status(effectiveAsks(), c.dayOfWeek(at), minute, settings.ledger(), dayStartMs, quietNow)
    }

    /** 40/4.1 The batch rules with the ask windows' "how many in one go" applied: never more than the global window of today allows. */
    fun gateRules(): Batch.Rules {
        val r = settings.batchRules()
        val go = effectiveAsks().perGo(clock().dayOfWeek(now())) ?: return r
        return r.copy(maxSpoken = minOf(r.maxSpoken, go))
    }

    /** 30/4.3 The person started a hand-off to Gemini lately: its "Open Gemini" and helper notices are what they asked for. */
    fun handOffUnderWay(): Boolean = now() - settings.handOffStartedAt < MemorySettings.HAND_OFF_UNDER_WAY_MS

    /** Small Win #3: Reads current `PhoneSync.version` directly from Neo4j without pulling the full WorkingSet. */
    suspend fun readPhoneSyncVersion(): Long? = if (!isGraphReady()) null else try {
        memoryReads.readPhoneSyncVersion()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Small Win #3: Polls `PhoneSync.version` every [pollEveryMs] (up to [timeoutMs]); when bumped above baseline, refreshes memory & returns true. */
    suspend fun awaitSyncBumpAndRefresh(
        timeoutMs: Long = 120_000L,
        pollEveryMs: Long = 2_000L,
        baselineOverride: Long? = null,
        shouldStop: (() -> Boolean)? = null,
    ): Boolean {
        if (shouldStop?.invoke() == true) return false
        val baseline = baselineOverride ?: lastHandOffSyncVersion() ?: currentWorkingSet()?.sync?.version ?: baseSyncVersion() ?: return false
        val deadline = now() + timeoutMs
        while (now() < deadline) {
            delay(pollEveryMs)
            if (shouldStop?.invoke() == true) return false
            val latest = readPhoneSyncVersion() ?: continue
            if (shouldStop?.invoke() == true) return false
            if (latest > baseline) {
                JarvisLog.i("HandOff", "PhoneSync bumped $baseline -> $latest; refreshing memory for auto-return")
                refreshWorkingSet()
                refreshCatalogueForce()
                setLastHandOffSyncVersion(latest)
                return true
            }
        }
        JarvisLog.i("HandOff", "PhoneSync poll timed out after ${timeoutMs / 1_000}s (baseline=$baseline)")
        return false
    }

    /** 30/4.3 Marks that the person started a hand-off to Gemini now (their own tap or words): the notices it brings are posted, and what had joined the Gemini card is cleared by it. */
    fun handOffStarted() {
        setLastHandOffSyncVersion(currentWorkingSet()?.sync?.version ?: baseSyncVersion() ?: lastHandOffSyncVersion())
        settings.handOffStartedAt = now()
        settings.clearGeminiCardNotes()
    }

    /**
     * 30/3.1 Every unprompted notification that is not a talk asks here before it is posted ("N changes ready", "Open Gemini", a helper notice, an answer that arrived late, a deeper answer): the gate decides,
     * the ledger records what was done, and the caller posts only when the decision [SpeakPolicy.Decision.interrupts]. A [SpeakPolicy.Decision.Digest] is kept in the ledger for the digest (Step 4.3 shows it).
     * [title] is the words for the ledger and the log. Notices of the person's own doing ([SpeakPolicy.Kind.REPLY]) are always admitted: the gate only counts them.
     */
    fun admit(origin: SpeakPolicy.Origin, id: String = origin.name.lowercase().replace('_', '-'), title: String = id): SpeakPolicy.Decision {
        val c = clock()
        val at = now()
        val state = speakState(senses(), settings.wakeLog())
        val ledger = settings.ledger()
        val cand = SpeakPolicy.Candidate(id, origin, title = title)
        val d = SpeakPolicy.decide(cand, state, ledger, settings.budget(), at, c::describe)
        if (d.channel != null) settings.saveLedger(ledger.with(listOf(Ledger.row(cand, at, at, d.channel!!, Reaction.NONE, d.reason))))
        // 30/4.3 a helper notice that joins the Gemini card is kept there (the card shows the last few)
        if (d is SpeakPolicy.Decision.Digest && origin == SpeakPolicy.Origin.HELPER_NOTICE) settings.addGeminiCardNote(title)
        JarvisLog.i("Wake", "gate: $title -> ${d::class.simpleName?.lowercase()} (${d.reason})")
        return d
    }

    /** 30/3.2 The exact timer said its reminder: a ledger row, so the day's list of what was raised is complete and the same step is not raised again by the planner. A timer is the person's own: it is never refused or counted in the budget. */
    fun recordTimerSaid(aboutId: String?, text: String, atMs: Long, timerId: String) {
        val at = now()
        val item = aboutId ?: "timer:$timerId"
        val cand = SpeakPolicy.Candidate(item, SpeakPolicy.Origin.TIMER, dueMs = atMs, title = text.take(80))
        settings.saveLedger(settings.ledger().with(listOf(Ledger.row(cand, at, at, SpeakPolicy.Channel.VOICE, Reaction.NONE, "the timer the person set"))))
    }
}
