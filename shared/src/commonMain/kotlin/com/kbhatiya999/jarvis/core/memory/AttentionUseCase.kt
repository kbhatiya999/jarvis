package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.agent.Agent
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.agent.Trigger
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.ATTENTION_FORCE_MOVE
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.BAND_END_TAG_PREFIX
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.MORNING_TAG
import com.kbhatiya999.jarvis.core.memory.Memory.RoutineOpening
import com.kbhatiya999.jarvis.core.memory.Memory.WakeBurn
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 131/1.1 Proactive wake planning, attention picking, readiness/area-health/weekly-review queries,
 * stale-item archiving, and Gemini quick-fix dispatch.
 * Extracted from `AttentionOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class AttentionUseCase(
    private val settings: MemorySettings,
    private val chats: Chats,
    private val agent: Agent,
    private val catalogue: Watchable<Catalogue.Saved>,
    private val nextWake: Watchable<WakePlan?>,
    private val connectionKey: () -> String,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val scope: () -> CoroutineScope,
    private val morningPlanEnabled: () -> Boolean,
    private val handOffHost: () -> HandOffHost?,
    private val pendingWakeBurn: () -> WakeBurn?,
    private val setPendingWakeBurn: (WakeBurn?) -> Unit,
    private val activeAttentionItem: () -> AttentionItem?,
    private val setAttentionActionTaken: (Boolean) -> Unit,
    private val setAttentionRefreshedAtMs: (Long) -> Unit,
    private val setLastHandOffSyncVersion: (Long) -> Unit,
    private val currentWorkingSet: () -> WorkingSet?,
    private val projectedCatalogue: () -> List<CatalogueEntry>,
    private val backlog: () -> GeminiBacklog.Backlog,
    private val digestItems: () -> List<Digest.Item>,
    private val admit: (SpeakPolicy.Origin, String, String) -> SpeakPolicy.Decision,
    private val resolvedBands: () -> List<LivingDay.BandWindow>,
    private val todaySlots: (WorkingSet?) -> List<RoutineSchedule.Slot>,
    private val settleRaised: (Reaction) -> Unit,
    private val currentDayMode: () -> DayMode,
    private val cardIds: (Ledger, WorkingSet?) -> Set<String>,
    private val housekeepNeglect: () -> Unit,
    private val wakeRules: () -> WakeRules,
    private val derivedRaises: (WorkingSet?) -> List<Intention>,
    private val nightSortAt: (WorkingSet?) -> Long?,
    private val queueView: () -> QueueView.View,
    private val refreshWorkingSet: suspend () -> WorkingSet?,
    private val refreshCatalogueForce: suspend () -> Unit,
    private val decideCards: () -> List<Decide.Card>,
    private val stalledProjects: () -> List<CatalogueEntry>,
    private val paraTree: () -> ParaTree.Tree,
    private val futureLog: () -> List<CatalogueEntry>,
    private val handOffStarted: () -> Unit,
    private val scheduleFollowUp: () -> Unit,
    private val readPhoneSyncVersion: suspend () -> Long?,
    private val applyDirectKnobUpdate: suspend (
        itemId: String,
        title: String,
        code: String?,
        kind: String,
        pacerKey: String?,
        spec: DirectKnob.Spec,
        fromVoice: Boolean,
    ) -> String,
    /** 148/3.1 What the person put off, from the phone's book of turns. */
    private val holds: () -> Map<String, com.kbhatiya999.jarvis.domain.ItemMoment.Hold> = { emptyMap() },
) {
    /**
     * 30/4.3 The one quiet notification a day about what waits for Gemini, at the sort time (the evening wake). Not posted when nothing waits, when it was posted today already (or refused: the gate may keep
     * it for the digest), or when the person turned "N changes ready" off. Its tap is [handOffBacklog]. True when it was posted.
     */
    fun dailyNotice(): Boolean {
        val at = now()
        val day = clock().localDate(at)
        if (!settings.changesReadyNotice || settings.dailyNoticeDay == day) return false
        val b = backlog()
        if (!b.any) return false
        settings.dailyNoticeDay = day
        val title = b.title(at)
        chats.note(Message.ROUTE, title)
        if (!admit(SpeakPolicy.Origin.DAILY_NOTICE, "daily-notice", title).interrupts) return false
        return handOffHost()?.changesReady(title, GeminiBacklog.noticeText(b, digestItems().size)) == true
    }

    /** 86/2.2 no unprompted morning talk: the strip says the day's line instead */
    fun onUnlocked(): Boolean = false

    /** 42/1.1 + 42/3.3 Marks today's Morning Check-in as delivered once speech starts or its fallback notification is posted. */
    fun markMorningDelivered() {
        val today = clock().localDate(now())
        if (settings.morningDay != today) settings.morningDay = today
        if (settings.morningPendingUntil != 0L) settings.morningPendingUntil = 0L
        planNextWake()
    }

    /** 42/3.3 Marks a Morning or Afternoon Band-End check-in as delivered for today. */
    fun markBandEndDelivered(tag: String?) {
        val band = tag?.removePrefix(BAND_END_TAG_PREFIX)?.takeIf { it.isNotEmpty() } ?: return
        val key = "${clock().localDate(now())}:$band"
        if (settings.bandEndKey != key) settings.bandEndKey = key
    }

    fun isMorningTalk(o: Outcome.Speak): Boolean =
        o.tag == MORNING_TAG || o.why == "woke: ${WakeReason.MORNING.name.lowercase()}"

    /** Quick Fix Patch: Marks that a real write/capture/dispatch tool ran during the active attention pitch. */
    fun markAttentionAction() {
        if (activeAttentionItem() != null || settings.wakeLog().pendingAttentionKey != null) {
            setAttentionActionTaken(true)
        }
    }

    fun onProactiveDelivered(o: Outcome.Speak) {
        val morning = isMorningTalk(o)
        val bandEnd = o.tag?.startsWith(BAND_END_TAG_PREFIX) == true
        setPendingWakeBurn(pendingWakeBurn()?.let { it.copy(morningBurned = it.morningBurned || morning, bandEndBurned = it.bandEndBurned || bandEnd) })
        if (morning) markMorningDelivered()
        markBandEndDelivered(o.tag)
    }

    /** 42/3.3 Upcoming or active Band-End check-in (null when open essentials and band focus picks are closed or already checked in). */
    fun bandEndCheckIn(ws: WorkingSet?): BandEnd.CheckIn? = null // 86/2.2

    /** 42/3.3 Schedules the next Band-End checkpoint only when open essential routines or open band picks remain. */
    fun nextBandEndPlan(ws: WorkingSet?, rules: WakeRules, log: WakeLog): WakePlan? {
        if (!rules.enabled || ws == null) return null
        val c = clock()
        val atNow = now()
        val day = c.localDate(atNow)
        val start = c.parseLocal("${day}T00:00") ?: return null
        val nowMin = ((atNow - start) / 60_000L).toInt().coerceIn(0, 1439)
        val scheduled = BandEnd.scheduledAt(resolvedBands(), todaySlots(ws), ws.deadlines, start, nowMin, settings.bandEndKey, day) ?: return null
        val at = maxOf(scheduled.second, atNow + 30_000L, log.lastWakeAt + WakePlanner.WAKE_LOOP_GUARD_MS)
        if (c.localDate(at) != day) return null
        return WakePlan(at, WakeReason.BAND_END, aboutId = scheduled.first.wire)
    }

    fun morningCandidates(ws: WorkingSet?): List<CatalogueEntry> {
        val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty()
        val deadlineIds = ws?.deadlines.orEmpty().map { it.id }.toSet()
        return MorningBrief.candidates(cat, excludingIds = deadlineIds)
    }

    /**
     * 30/5.2 A "Hey Jarvis" from a Home routine is the person starting a talk: an addressed turn. What Jarvis had just raised (the latest talk or notification nobody had answered) counts as answered, and the first
     * one of the day opens with the morning brief (at most [Batch.Rules.maxSpoken] things: the urgent steps, the passed deadline asked once, the day's routine slots, the digest, or an unplanned-morning prompt).
     * Every item the opening mentions is marked answered in the ledger, so none of them is raised again. Nothing here asks a model.
     */
    fun routineOpening(): RoutineOpening? {
        val c = clock()
        val at = now()
        val day = c.localDate(at)
        settleRaised(Reaction.ANSWERED)
        if (settings.morningDay == day || !morningPlanEnabled()) return null
        settings.morningDay = day
        settings.morningPendingUntil = 0L
        val ws = currentWorkingSet()
        val ledger = settings.ledger()
        val budget = settings.budget()
        val maxItems = settings.batchRules().maxSpoken
        val passed = Climb.passed(ws, ledger, at, settings.overdueAsked()).take(1)
        val dm = currentDayMode()
        val slots = todaySlots(ws)
        val catById = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty().associateBy { it.id }
        val steps = WakeCandidates.forDayMode(WakeCandidates.steps(ws, slots, at, settings.talkAbout(), agent.timedReminders.exactMoveIds(), agent.timedReminders.exactTimers(), ledger, dayMode = dm, catById = catById, clock = c, holds = holds()), dm)
        val urgent = Batch.order(
            WakeCandidates.entries(WakePlan(at, WakeReason.MORNING), ws, at, steps, slots.filterNot { DayMode.shouldSuppress(it.title, dm) }, ledger, settings.batchRules(), budget.voiceFromUrgency, null, catById = catById, clock = c, holds = holds())
                .map { it.candidate }.filter { it.origin.kind == SpeakPolicy.Kind.ITEM && it.urgency >= budget.voiceFromUrgency },
        ).take((maxItems - passed.size).coerceAtLeast(1))
        val openNormalRoutines = slots.any { it.open && it.visibility == "normal" }
        val candidates = if (urgent.isEmpty() && !openNormalRoutines && passed.isEmpty()) morningCandidates(ws) else emptyList()
        val text = MorningBrief.describe(
            slots, passed.firstOrNull(), Digest.items(ledger, at, cardIds(ledger, ws)), c::describe, maxItems,
            hurdles = ws?.hurdles.orEmpty(), candidates = candidates,
        )
        val items = urgent.joinToString(" ") { cand -> "- \"${cand.title}\" (id ${cand.id})" + (cand.dueMs?.let { ", due ${c.describe(it)}" } ?: "") + " [urgency ${cand.urgency} of ${Urgency.MAX}]." }
        // everything it mentions is answered by this very turn
        val said = urgent + passed.map { SpeakPolicy.Candidate(it.id, SpeakPolicy.Origin.DEADLINE, it.urgency(at), it.dueMs, it.title) }
        settings.saveLedger(ledger.with(said.map { Ledger.answeredRow(it, at, "opened the Home routine talk with it") }))
        settings.addOverdueAsked(passed.map { it.id })
        val instructions = "They woke you from a Home routine, and this is the first time today: open with the morning brief, in one short talk of at most $maxItems things, then listen. " +
            (if (urgent.isNotEmpty()) "Urgent, in this order: $items " else "") + text
        JarvisLog.i("Wake", "a Home routine opened the talk with the morning brief (${said.size} item(s))")
        return RoutineOpening(instructions, "(They woke you from a routine: give the morning brief now.)")
    }

    /** Arms the one wake timer for the next look around (or cancels it when speaking up is off). Cheap: no reads. */
    fun planNextWake() {
        housekeepNeglect()
        val existing = agent.pending().firstOrNull { it.id == WakeFeature.TIMER }
        val ws = currentWorkingSet()
        // 86/2.1 + 86/2.2 Jarvis starts only for what is listed there: no regular look, no attention pitch, no morning, evening or
        // band-end talk, no ask windows. Planned steps count only for a hard deadline; follow-ups and retries of those stay.
        val rules = wakeRules().copy(floor = false, morning = false, eveningHour = null)
        val log = settings.wakeLog()
        val hard = ws?.deadlines.orEmpty().filter { it.hard }.map { it.id }.toSet()
        val catById = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty().associateBy { it.id }
        var plan = WakePlanner.next(
            now(), ws?.copy(intentions = ws.intentions.filter { it.aboutId in hard }), rules, log, settings.quietUntil, settings.geminiQuotaUntil, clock(),
            agent.timedReminders.exactMoveIds(), exactTimers = agent.timedReminders.exactTimers(), talkedAbout = settings.talkAbout(),
            ledger = settings.ledger(), derived = derivedRaises(ws),
            catById = catById,
            holds = holds(),
        )
        nightSortAt(ws)?.let { night -> if (plan == null || night < plan!!.at) plan = WakePlan(night, WakeReason.NIGHT_SORT) }
        val next = plan
        if (next == null) {
            if (existing != null) agent.cancel(WakeFeature.TIMER)
        } else if (existing == null || existing.at != next.at || existing.payload != next.payload()) {
            agent.schedule(WakeFeature.TIMER, next.at, next.payload())
        }
        nextWake.value = next
    }

    /** Plan 59 + Small Win #3/#4: Picks 1 eligible [AttentionItem] (filtered by optional [kindFilter]) while respecting sleep/meeting/[AskWindows]. */
    fun selectAttentionPick(
        ws: WorkingSet?,
        state: SpeakPolicy.State,
        slots: List<RoutineSchedule.Slot> = todaySlots(ws),
        kindFilter: String? = null,
        /** A manual "pitch now": the day's limits do not hold it. */
        forced: Boolean = false,
    ): AttentionItem? {
        if (state.asleep || state.meeting || !state.canSpeak) return null
        val store = settings.attentionPacer()
        val c = clock()
        val at = now()
        val todayStr = c.localDate(at)
        val startOfDayMs = c.parseLocal("${todayStr}T00:00") ?: 0L
        val items = AttentionDetector.scan(
            projectedCatalogue(), ws, at, c::describe,
            slots = slots, day = todayStr, pacer = store, neglect = settings.neglect(), startOfDayMs = startOfDayMs, dayMode = currentDayMode(),
        )
        val queueCandidate = if (state.inUse == true && kindFilter == null) {
            AttentionDetector.queuePromptItem(queueView(), at, settings.lastQueueVoiceNudgeMs)
        } else null
        val allItems = if (queueCandidate != null) items + queueCandidate else items
        if (allItems.isEmpty()) return null
        val base = if (!kindFilter.isNullOrBlank()) allItems.filter { it.kind.name.equals(kindFilter, ignoreCase = true) } else allItems
        // 79/1.1 + 79/1.2 + 79/review: filter budget, not-today, and voice block before pick so a blocked top item does not hide an unblocked rescue item
        val canPitch: (AttentionItem) -> Boolean = { forced || (pitchAllowed(it, state) && pitchVoiceBlock(it, state) == null) }
        val eligible = AttentionPacer.eligible(base, store, at).filter { pick ->
            if (pick.itemId == AttentionDetector.QUEUE_ITEM_ID) {
                state.asks.isEmpty || AskWindows.closed(
                    SpeakPolicy.Candidate(pick.itemId, SpeakPolicy.Origin.LOOK, Urgency.MAX, null, pick.title),
                    state.asks, state.dayOfWeek, state.minute, settings.ledger(), state.dayStartMs,
                ) == null
            } else if (AttentionPacer.isImminentHard(pick, at) || pick.kind == AttentionKind.TRANSITION || pick.kind == AttentionKind.POST_EVENT || pick.kind == AttentionKind.ALIGNMENT_DRIFT || pick.kind == AttentionKind.NUANCE_FOLLOWUP || pick.rescue || state.asks.isEmpty) true
            else AskWindows.closed(
                SpeakPolicy.Candidate(
                    pick.itemId,
                    SpeakPolicy.Origin.LOOK,
                    Urgency.MAX,
                    pick.dueMs,
                    if (pick.visibility == "normal") pick.title else "",
                ),
                state.asks, state.dayOfWeek, state.minute, settings.ledger(), state.dayStartMs,
            ) == null
        }.filter(canPitch)
            .ifEmpty { if (!kindFilter.isNullOrBlank()) base.filter(canPitch) else emptyList() }
        return AttentionPacer.pick(eligible, store, at)
    }

    /** 79/1.1 A coaching pitch is held by the day's budget like any other interruption; a rescue may use the urgent reserve. */
    fun pitchAllowed(item: AttentionItem, state: SpeakPolicy.State): Boolean {
        // 79/1.2 "not today" holds a pitch as it holds a planned step.
        if (item.itemId in state.notToday) return false
        val budget = settings.budget()
        if (budget.perDay <= 0) return true
        val limit = budget.perDay + if (item.rescue) budget.urgentReserve else 0
        return settings.ledger().spent(state.dayStartMs) < limit
    }

    private fun pitchVoiceBlock(item: AttentionItem, state: SpeakPolicy.State): String? = SpeakPolicy.voiceBlock(
        SpeakPolicy.Candidate(item.itemId, SpeakPolicy.Origin.LOOK, if (item.rescue) Urgency.MAX else SpeakPolicy.DEFAULT_VOICE_FROM), state, now(),
    )

    /** Plan 59: Triggers an immediate `FLOOR` wake through [Agent.fire] for ADB/manual verification of live attention pitches. */
    fun triggerAttentionNow(kindFilter: String? = null) {
        val at = now()
        val filter = kindFilter?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
        val c = clock()
        scope().launch {
            val ws = refreshWorkingSet() ?: currentWorkingSet()
            refreshCatalogueForce()
            val refreshed = now()
            setAttentionRefreshedAtMs(refreshed)
            val todayStr = c.localDate(at)
            val startOfDayMs = c.parseLocal("${todayStr}T00:00") ?: 0L
            val items = AttentionDetector.scan(
                projectedCatalogue(), ws, at, c::describe,
                slots = todaySlots(ws), day = todayStr, pacer = settings.attentionPacer(), neglect = settings.neglect(), startOfDayMs = startOfDayMs, dayMode = currentDayMode(),
            )
            val driftCount = items.count { it.kind == AttentionKind.ALIGNMENT_DRIFT }
            val filtered = if (filter != null) items.filter { it.kind.name == filter } else items
            val pick = AttentionPacer.pick(filtered, settings.attentionPacer(), at) ?: if (filter != null) filtered.maxByOrNull { it.weight } else null
            JarvisLog.i("Attention", "manual trigger: ${items.size} candidate(s) (alignment=$driftCount${filter?.let { ", filter=$it" }.orEmpty()}), top=${pick?.key ?: "none"} in ${refreshed - at} ms")
            val moveMarker = if (filter != null) "$ATTENTION_FORCE_MOVE:$filter" else ATTENTION_FORCE_MOVE
            agent.fire(
                Trigger.Timer(
                    key = "attention:manual:$at",
                    id = WakeFeature.TIMER,
                    payload = WakePlan(at, WakeReason.FLOOR, moveId = moveMarker).payload(),
                    scheduledAt = at,
                ),
            )
        }
    }

    /** Small Win #5: Returns all non-converted [AttentionItem]s sorted by weight DESC, dueMs ASC, and title ASC for `ReviewScreen`. */
    fun readinessItems(): List<AttentionItem> {
        val ws = currentWorkingSet()
        val pacer = settings.attentionPacer()
        val c = clock()
        val at = now()
        val todayStr = c.localDate(at)
        val startOfDayMs = c.parseLocal("${todayStr}T00:00") ?: 0L
        return AttentionDetector.scan(
            projectedCatalogue(), ws, at, c::describe,
            slots = todaySlots(ws), day = todayStr, pacer = pacer, neglect = settings.neglect(), startOfDayMs = startOfDayMs, dayMode = currentDayMode(),
        )
            .filter { (pacer.get(it.key)?.convertedAtMs ?: 0L) == 0L }
            .sortedWith(
                compareByDescending<AttentionItem> { it.weight }
                    .thenBy { it.dueMs ?: Long.MAX_VALUE }
                    .thenBy { it.title.lowercase() },
            )
    }

    /** Quick Win: Returns >7d unlinked `audit_mark: 'review'|'ungrounded'` clarify items suppressed from voice wakes. */
    fun staleClarifyItems(): List<CatalogueEntry> =
        AttentionDetector.staleClarifyItems(projectedCatalogue(), currentWorkingSet(), now())

    /** Plan 66 (`66/1.2`): Official PARA + Horizon 2 Areas of Focus diagnostic (pure facts, zero synthetic status labels). */
    fun areaHealth(): AreaHealth.Report =
        AreaHealth.scan(projectedCatalogue(), currentWorkingSet(), now(), clock()::localDate)

    /** Plan 66 (`66/1.3`): 3-stage GTD Weekly Review summary (Get Clear -> Get Current -> Get Creative). */
    fun weeklyReviewStages(): WeeklyReviewStages.Report {
        val ws = currentWorkingSet()
        val cards = decideCards()
        val stalled = stalledProjects()
        val tree = paraTree()
        val areas = areaHealth()
        return WeeklyReviewStages.build(
            capturesWaiting = ws?.sync?.capturesWaiting ?: 0,
            unsortedRaw = ws?.unsortedRaw ?: 0,
            unsortedInbox = ws?.unsortedInbox ?: 0,
            unsortedJournal = ws?.unsortedJournal ?: 0,
            staleUngroundedCount = staleClarifyItems().size,
            overdueNudgesCount = staleUndatedNudges().size,
            stuckCount = cards.count { it.kind == Decide.Kind.STUCK },
            waitingForCount = ws?.waitingFor?.size ?: 0,
            activeProjects = tree.health.activeProjects,
            projectCap = ParaHealth.ACTIVE_PROJECT_CAP,
            stalledProjectsCount = stalled.size,
            migrateCount = cards.count { it.kind == Decide.Kind.MIGRATE },
            somedayMaybeCount = futureLog().size,
            areaHealth = areas,
        )
    }

    /** 65/1.1 Returns active undated (`due_kind = 'none'`) tasks whose `next_nudge_at` is >48h overdue, kept out of `Now`/`Today` and surfaced in `Review`. */
    fun staleUndatedNudges(): List<CatalogueEntry> {
        val ws = currentWorkingSet()
        val at = now()
        val out = ArrayList<CatalogueEntry>()
        val seen = HashSet<String>()
        projectedCatalogue().forEach { c ->
            val active = c.status == null || c.status == "active"
            val isTask = "Task" in c.kinds
            if (!c.archived && c.visibility != "vault" && active && isTask && c.horizon != "future" && !Pause.paused(c.status, c.wakeAtMs, at)) {
                val parked = CheckInScore.isParkedMilestone(
                    status = c.status,
                    waitingOn = c.waitingOn,
                    parkedUntilMs = c.parkedUntilMs,
                    wakeAtMs = c.wakeAtMs,
                    dueMs = c.dueMs,
                    blockerCount = c.blockedBy.size,
                    actionableCount = c.nextActions ?: 1,
                    now = at,
                )
                if (!parked && NowPicker.isStaleUndatedNudge(c.dueMs, c.dueKind == "hard", c.dueKind, c.nudgeMs, at)) {
                    seen += c.id
                    out += c
                }
            }
        }
        ws?.deadlines.orEmpty().forEach { d ->
            if (d.id !in seen && d.visibility != "vault" && d.horizon != "future" && NowPicker.isStaleUndatedNudge(d, at)) {
                seen += d.id
                out += CatalogueEntry(
                    id = d.id,
                    kinds = listOf("Task"),
                    title = d.title,
                    home = null,
                    status = "active",
                    visibility = d.visibility,
                    dueMs = d.dueMs,
                    dueKind = d.dueKind ?: if (d.hard) "hard" else "none",
                    leadDays = d.leadDays,
                    criticality = d.criticality,
                    essential = d.essential,
                    nudgeMs = d.nextNudgeMs,
                    fit = d.fit,
                    horizon = d.horizon,
                    timeAnchor = d.timeAnchor,
                    waitingOn = d.waitingOn,
                    code = d.code,
                    altCodes = d.altCodes,
                    nudgeAction = d.nudgeAction,
                    nudgeReason = d.nudgeReason,
                    parkedUntilMs = d.parkedUntilMs,
                )
            }
        }
        return out.sortedBy { it.nudgeMs ?: Long.MAX_VALUE }
    }

    /** Quick Win: Dispatches an atomic `@jarvis` archive pass for stale ungrounded items with `autoReturn = true`. */
    fun archiveStaleItems(items: List<CatalogueEntry>): String {
        if (items.isEmpty()) return "No stale ungrounded items to archive."
        val host = handOffHost() ?: return "This device cannot open Gemini."
        val targets = items.map { c ->
            buildString {
                if (!c.code.isNullOrBlank()) append("${c.code} ")
                append("id=${c.id}")
                if (c.visibility == "normal" && c.title.isNotBlank()) append(" (“${c.title}”)")
            }
        }
        val composed = GeminiPromptComposer.composeArchiveStale(targets, clock().nowForPrompt())
        val at = now()
        handOffStarted()
        settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(composed), at))
        chats.note(Message.ROUTE, "archive stale dispatched · ${items.joinToString(", ") { it.code ?: it.id }}")
        scheduleFollowUp()
        scope().launch {
            val liveSync = withTimeoutOrNull(1_500L) { readPhoneSyncVersion() }
            if (liveSync != null) setLastHandOffSyncVersion(liveSync)
        }
        host.prepareForLaunch()
        return host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)
    }

    /** Small Win #5 + #7: Composes a `@jarvis` update for complex/nuanced [item], marks converted, and launches Chrome with `autoReturn = true`. */
    fun dispatchAttentionFix(item: AttentionItem, decision: String): String {
        val host = handOffHost() ?: return "This device cannot open Gemini."
        val clean = decision.trim().ifEmpty { item.openingLine }
        val composed = GeminiPromptComposer.compose(
            GeminiPromptComposer.Intent(
                itemId = item.itemId,
                code = item.code,
                title = item.title,
                kind = item.kind.name,
                userDecision = clean,
                rescue = item.rescue,
            ),
            clock().nowForPrompt(),
        )
        val at = now()
        settings.saveAttentionPacer(AttentionPacer.onConverted(settings.attentionPacer(), item.key, at))
        handOffStarted()
        settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(composed), at))
        chats.note(Message.ROUTE, "quick-fix dispatched · ${item.code ?: item.title.ifBlank { item.itemId }} · $clean")
        scheduleFollowUp()
        JarvisLog.i("Attention", "quick-fix dispatch ${item.key} (${composed.length} chars)")
        return host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)
    }

    /** Small Win #7 + Quick Win Patch: Dispatches deterministic `essential` button taps in `ReviewScreen` safely through Gemini (`autoReturn = true`, respecting `inboxWall`). */
    suspend fun dispatchDirectEssential(item: AttentionItem, essential: Boolean): String {
        val spec = DirectKnob.Spec(essential = essential, summary = "essential=$essential")
        return applyDirectKnobUpdate(
            item.itemId,
            item.title,
            item.code,
            item.kind.name,
            item.key,
            spec,
            false,
        )
    }
}
