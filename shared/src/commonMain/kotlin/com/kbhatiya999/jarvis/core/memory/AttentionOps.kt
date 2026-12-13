package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Memory.Companion.MORNING_PENDING_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.BAND_END_TAG_PREFIX
import com.kbhatiya999.jarvis.core.memory.Memory.RoutineOpening
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.ATTENTION_FORCE_MOVE
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.MORNING_TAG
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
 * 76/5.11 Attention and the proactive side (the daily notice, delivered marks, band-end and morning candidates, planNextWake, the attention pick, area health, weekly review stages, stale nudges, archive, dispatch) moved out of [Memory] as extensions; [Memory] keeps each public member as a one-line forwarder.
 */

/**
 * 30/4.3 The one quiet notification a day about what waits for Gemini, at the sort time (the evening wake). Not posted when nothing waits, when it was posted today already (or refused: the gate may keep
 * it for the digest), or when the person turned "N changes ready" off. Its tap is [handOffBacklog]. True when it was posted.
 */
internal fun Memory.dailyNoticeImpl(): Boolean {
    val day = jarvis.agent.clock.localDate(now)
    if (!settings.changesReadyNotice || settings.dailyNoticeDay == day) return false
    val b = backlog()
    if (!b.any) return false
    settings.dailyNoticeDay = day
    val title = b.title(now)
    jarvis.chats.note(Message.ROUTE, title)
    if (!admit(SpeakPolicy.Origin.DAILY_NOTICE, "daily-notice", title).interrupts) return false
    return handOffHost?.changesReady(title, GeminiBacklog.noticeText(b, digestItems().size)) == true
}

/**
 * 30/5.1 The phone was unlocked ([ACTION_USER_PRESENT] on Android). The first unlock after the quiet window, once a day, is the morning: it wakes Jarvis for the brief (the gate and the batch decide whether
 * and how it is said). A second unlock the same day, an unlock in the quiet window, or one with speaking up off does nothing. Returns true when it started the morning.
 */
/**
 * 30/5.1 + 42/1.1 The phone was unlocked (`ACTION_USER_PRESENT` / interactive check on Android). Inside the morning band and outside quiet hours, once a day, it schedules the Morning Check-in in +3 s
 * using a short [MORNING_PENDING_MS] debounce without burning [MemorySettings.morningDay] before actual delivery.
 */
internal fun Memory.onUnlockedImpl(): Boolean {
    if (!enabled || !settings.proactive || !settings.neo4jConfigured) return false
    val clock = jarvis.agent.clock
    val today = clock.localDate(now)
    val hour = clock.hour(now)
    if (!Morning.due(hour, wakeRules().isQuiet(hour), today, settings.morningDay, jarvis.active.morningPlan)) return false
    if (now < settings.morningPendingUntil) return false
    settings.morningPendingUntil = now + MORNING_PENDING_MS
    JarvisLog.i("Wake", "the first unlock of the day: scheduling morning check-in")
    val plan = WakePlan(now + 3_000, WakeReason.MORNING)
    jarvis.agent.schedule(WakeFeature.TIMER, plan.at, plan.payload())
    nextWake.value = plan
    return true
}

/** 42/1.1 + 42/3.3 Marks today's Morning Check-in as delivered once speech starts or its fallback notification is posted. */
internal fun Memory.markMorningDeliveredImpl() {
    val today = jarvis.agent.clock.localDate(now)
    if (settings.morningDay != today) settings.morningDay = today
    if (settings.morningPendingUntil != 0L) settings.morningPendingUntil = 0L
    planNextWake()
}

/** 42/3.3 Marks a Morning or Afternoon Band-End check-in as delivered for today. */
internal fun Memory.markBandEndDelivered(tag: String?) {
    val band = tag?.removePrefix(BAND_END_TAG_PREFIX)?.takeIf { it.isNotEmpty() } ?: return
    val key = "${jarvis.agent.clock.localDate(now)}:$band"
    if (settings.bandEndKey != key) settings.bandEndKey = key
}

internal fun Memory.isMorningTalk(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak): Boolean =
    o.tag == MORNING_TAG || o.why == "woke: ${WakeReason.MORNING.name.lowercase()}"

/** Quick Fix Patch: Marks that a real write/capture/dispatch tool ran during the active attention pitch. */
internal fun Memory.markAttentionActionImpl() {
    if (activeAttentionItem != null || settings.wakeLog().pendingAttentionKey != null) {
        attentionActionTaken = true
    }
}

internal fun Memory.onProactiveDelivered(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak) {
    val morning = isMorningTalk(o)
    val bandEnd = o.tag?.startsWith(BAND_END_TAG_PREFIX) == true
    pendingWakeBurn = pendingWakeBurn?.let { it.copy(morningBurned = it.morningBurned || morning, bandEndBurned = it.bandEndBurned || bandEnd) }
    if (morning) markMorningDelivered()
    markBandEndDelivered(o.tag)
}

/** 42/3.3 Upcoming or active Band-End check-in (null when open essentials and band focus picks are closed or already checked in). */
internal fun Memory.bandEndCheckIn(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): BandEnd.CheckIn? {
    val ws0 = ws ?: return null
    val clock = jarvis.agent.clock
    val day = clock.localDate(now)
    val start = clock.parseLocal("${day}T00:00") ?: return null
    val nowMin = ((now - start) / 60_000L).toInt().coerceIn(0, 1439)
    return BandEnd.detect(resolvedBands(), todaySlots(ws0), ws0.deadlines, start, nowMin, settings.bandEndKey, day)
}

/** 42/3.3 Schedules the next Band-End checkpoint only when open essential routines or open band picks remain. */
internal fun Memory.nextBandEndPlan(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?, rules: WakeRules, log: WakeLog): WakePlan? {
    if (!rules.enabled || ws == null) return null
    val clock = jarvis.agent.clock
    val day = clock.localDate(now)
    val start = clock.parseLocal("${day}T00:00") ?: return null
    val nowMin = ((now - start) / 60_000L).toInt().coerceIn(0, 1439)
    val scheduled = BandEnd.scheduledAt(resolvedBands(), todaySlots(ws), ws.deadlines, start, nowMin, settings.bandEndKey, day) ?: return null
    val at = maxOf(scheduled.second, now + 30_000L, log.lastWakeAt + WakePlanner.WAKE_LOOP_GUARD_MS)
    if (clock.localDate(at) != day) return null
    return WakePlan(at, WakeReason.BAND_END, aboutId = scheduled.first.wire)
}

internal fun Memory.morningCandidates(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> {
    val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty()
    val deadlineIds = ws?.deadlines.orEmpty().map { it.id }.toSet()
    return MorningBrief.candidates(cat, excludingIds = deadlineIds)
}

/**
 * 30/5.2 A "Hey Jarvis" from a Home routine is the person starting a talk: an addressed turn. What Jarvis had just raised (the latest talk or notification nobody had answered) counts as answered, and the first
 * one of the day opens with the morning brief (at most [Batch.Rules.maxSpoken] things: the urgent steps, the passed deadline asked once, the day's routine slots, the digest, or an unplanned-morning prompt).
 * Every item the opening mentions is marked answered in the ledger, so none of them is raised again. Nothing here asks a model.
 */
internal fun Memory.routineOpeningImpl(): RoutineOpening? {
    val clock = jarvis.agent.clock
    val day = clock.localDate(now)
    settleRaised(Reaction.ANSWERED)
    if (settings.morningDay == day || !jarvis.active.morningPlan) return null
    settings.morningDay = day
    settings.morningPendingUntil = 0L
    val ws = currentWorkingSet()
    val ledger = settings.ledger()
    val budget = settings.budget()
    val maxItems = settings.batchRules().maxSpoken
    val passed = Climb.passed(ws, ledger, now, settings.overdueAsked()).take(1)
    val dm = currentDayMode()
    val slots = todaySlots(ws)
    val steps = WakeCandidates.forDayMode(WakeCandidates.steps(ws, slots, now, settings.talkAbout(), jarvis.agent.timedReminders.exactMoveIds(), jarvis.agent.timedReminders.exactTimers(), ledger, dayMode = dm), dm)
    val urgent = Batch.order(
        WakeCandidates.entries(WakePlan(now, WakeReason.MORNING), ws, now, steps, slots.filterNot { DayMode.shouldSuppress(it.title, dm) }, ledger, settings.batchRules(), budget.voiceFromUrgency, null)
            .map { it.candidate }.filter { it.origin.kind == SpeakPolicy.Kind.ITEM && it.urgency >= budget.voiceFromUrgency },
    ).take((maxItems - passed.size).coerceAtLeast(1))
    val openNormalRoutines = todaySlots(ws).any { it.open && it.visibility == "normal" }
    val candidates = if (urgent.isEmpty() && !openNormalRoutines && passed.isEmpty()) morningCandidates(ws) else emptyList()
    val text = MorningBrief.describe(
        todaySlots(ws), passed.firstOrNull(), Digest.items(ledger, now, cardIds(ledger, ws)), clock::describe, maxItems,
        hurdles = ws?.hurdles.orEmpty(), candidates = candidates,
    )
    val items = urgent.joinToString(" ") { c -> "- \"${c.title}\" (id ${c.id})" + (c.dueMs?.let { ", due ${clock.describe(it)}" } ?: "") + " [urgency ${c.urgency} of ${Urgency.MAX}]." }
    // everything it mentions is answered by this very turn
    val said = urgent + passed.map { SpeakPolicy.Candidate(it.id, SpeakPolicy.Origin.DEADLINE, it.urgency(now), it.dueMs, it.title) }
    settings.saveLedger(ledger.with(said.map { Ledger.answeredRow(it, now, "opened the Home routine talk with it") }))
    settings.addOverdueAsked(passed.map { it.id })
    val instructions = "They woke you from a Home routine, and this is the first time today: open with the morning brief, in one short talk of at most $maxItems things, then listen. " +
        (if (urgent.isNotEmpty()) "Urgent, in this order: $items " else "") + text
    JarvisLog.i("Wake", "a Home routine opened the talk with the morning brief (${said.size} item(s))")
    return RoutineOpening(instructions, "(They woke you from a routine: give the morning brief now.)")
}

/** Arms the one wake timer for the next look around (or cancels it when speaking up is off). Cheap: no reads. */
internal fun Memory.planNextWakeImpl() {
    housekeepNeglect()
    val existing = jarvis.agent.pending().firstOrNull { it.id == WakeFeature.TIMER }
    val pendingUntil = settings.morningPendingUntil
    if (pendingUntil > now && existing != null && existing.payload.startsWith(WakeReason.MORNING.name) && existing.at in (now - 10_000L)..pendingUntil) {
        nextWake.value = WakePlan.parse(existing.at, existing.payload)
        return
    }
    val ws = currentWorkingSet()
    val rules = wakeRules()
    val log = settings.wakeLog()
    val pacer = settings.attentionPacer()
    val slots = todaySlots(ws)
    val todayStr = jarvis.agent.clock.localDate(now)
    val startOfDayMs = jarvis.agent.clock.parseLocal("${todayStr}T00:00") ?: 0L
    val dm = currentDayMode()
    val attentionItems = if (rules.enabled) {
        AttentionDetector.scan(
            projectedCatalogue(), ws, now, jarvis.agent.clock::describe,
            slots = slots, day = todayStr, pacer = pacer, neglect = settings.neglect(), startOfDayMs = startOfDayMs, dayMode = dm,
        )
    } else emptyList()
    val attentionAt = if (rules.enabled) {
        val state = speakState(proactiveHost?.senses(), log)
        // 79/1.1 + 79/1.2 + 79/review: only pitchable items arm a wake on their own. A voice block passes, so those are looked at again after SHORT_RETRY_MS;
        // an item held for the day (budget, "not today") arms nothing.
        val allowed = attentionItems.filter { pitchAllowed(it, state) }
        val pitchable = allowed.filter { pitchVoiceBlock(it, state) == null }
        val minAt = listOfNotNull(
            AttentionPacer.nextEligibleAt(pitchable, pacer, now),
            CoachingModes.nextWakeAt(slots, todayStr, now, pacer, dayMode = dm),
            if (pitchable.size < allowed.size) now + AttentionPacer.SHORT_RETRY_MS else null,
        ).minOrNull()
        if (attentionItems.isNotEmpty() && pitchable.isEmpty()) minAt?.let { maxOf(it, now + AttentionPacer.SHORT_RETRY_MS) } else minAt
    } else null
    val attentionImminentHard = attentionItems.any { AttentionPacer.isFastLaneCutoff(it, now) }
    var plan = WakePlanner.next(
        now, ws, rules, log, settings.quietUntil, settings.geminiQuotaUntil, jarvis.agent.clock, jarvis.agent.timedReminders.exactMoveIds(),
        exactTimers = jarvis.agent.timedReminders.exactTimers(), slots = slots, talkedAbout = settings.talkAbout(), ledger = settings.ledger(), asks = effectiveAsks(), derived = derivedRaises(ws),
        morningDay = settings.morningDay, morningPendingUntil = pendingUntil,
        bandEnd = nextBandEndPlan(ws, rules, log),
        attentionAt = attentionAt,
        attentionImminentHard = attentionImminentHard,
    )
    nightSortAt(ws)?.let { night -> if (plan != null && night < plan.at) plan = WakePlan(night, WakeReason.NIGHT_SORT) }
    if (plan == null) {
        if (existing != null) jarvis.agent.cancel(WakeFeature.TIMER)
    } else if (existing == null || existing.at != plan.at || existing.payload != plan.payload()) {
        jarvis.agent.schedule(WakeFeature.TIMER, plan.at, plan.payload())
    }
    nextWake.value = plan
}

/** Plan 59 + Small Win #3/#4: Picks 1 eligible [AttentionItem] (filtered by optional [kindFilter]) while respecting sleep/meeting/[AskWindows]. */
internal fun Memory.selectAttentionPick(
    ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?,
    state: SpeakPolicy.State,
    slots: List<RoutineSchedule.Slot> = todaySlots(ws),
    kindFilter: String? = null,
    /** A manual "pitch now": the day's limits do not hold it. */
    forced: Boolean = false,
): AttentionItem? {
    if (state.asleep || state.meeting || !state.canSpeak) return null
    val store = settings.attentionPacer()
    val todayStr = jarvis.agent.clock.localDate(now)
    val startOfDayMs = jarvis.agent.clock.parseLocal("${todayStr}T00:00") ?: 0L
    val items = AttentionDetector.scan(
        projectedCatalogue(), ws, now, jarvis.agent.clock::describe,
        slots = slots, day = todayStr, pacer = store, neglect = settings.neglect(), startOfDayMs = startOfDayMs, dayMode = currentDayMode(),
    )
    val queueCandidate = if (state.inUse == true && kindFilter == null) {
        AttentionDetector.queuePromptItem(queueView(), now, settings.lastQueueVoiceNudgeMs)
    } else null
    val allItems = if (queueCandidate != null) items + queueCandidate else items
    if (allItems.isEmpty()) return null
    val base = if (!kindFilter.isNullOrBlank()) allItems.filter { it.kind.name.equals(kindFilter, ignoreCase = true) } else allItems
    // 79/1.1 + 79/1.2 + 79/review: filter budget, not-today, and voice block before pick so a blocked top item does not hide an unblocked rescue item
    val canPitch: (AttentionItem) -> Boolean = { forced || (pitchAllowed(it, state) && pitchVoiceBlock(it, state) == null) }
    val eligible = AttentionPacer.eligible(base, store, now).filter { pick ->
        if (pick.itemId == AttentionDetector.QUEUE_ITEM_ID) {
            state.asks.isEmpty || AskWindows.closed(
                SpeakPolicy.Candidate(pick.itemId, SpeakPolicy.Origin.LOOK, Urgency.MAX, null, pick.title),
                state.asks, state.dayOfWeek, state.minute, settings.ledger(), state.dayStartMs,
            ) == null
        } else if (AttentionPacer.isImminentHard(pick, now) || pick.kind == AttentionKind.TRANSITION || pick.kind == AttentionKind.POST_EVENT || pick.kind == AttentionKind.ALIGNMENT_DRIFT || pick.kind == AttentionKind.NUANCE_FOLLOWUP || pick.rescue || state.asks.isEmpty) true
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
    return AttentionPacer.pick(eligible, store, now)
}

/** 79/1.1 A coaching pitch is held by the day's budget like any other interruption; a rescue may use the urgent reserve. */
internal fun Memory.pitchAllowed(item: AttentionItem, state: SpeakPolicy.State): Boolean {
    // 79/1.2 "not today" holds a pitch as it holds a planned step.
    if (item.itemId in state.notToday) return false
    val budget = settings.budget()
    if (budget.perDay <= 0) return true
    val limit = budget.perDay + if (item.rescue) budget.urgentReserve else 0
    return settings.ledger().spent(state.dayStartMs) < limit
}

private fun Memory.pitchVoiceBlock(item: AttentionItem, state: SpeakPolicy.State): String? = SpeakPolicy.voiceBlock(
    SpeakPolicy.Candidate(item.itemId, SpeakPolicy.Origin.LOOK, if (item.rescue) Urgency.MAX else SpeakPolicy.DEFAULT_VOICE_FROM), state, now,
)

/** Plan 59: Triggers an immediate `FLOOR` wake through [Agent.fire] for ADB/manual verification of live attention pitches. */
internal fun Memory.triggerAttentionNowImpl(kindFilter: String? = null) {
    val at = now
    val filter = kindFilter?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
    scope.launch {
        val ws = refreshWorkingSet() ?: currentWorkingSet()
        refreshCatalogueIfStale(force = true)
        attentionRefreshedAtMs = now
        val todayStr = jarvis.agent.clock.localDate(at)
        val startOfDayMs = jarvis.agent.clock.parseLocal("${todayStr}T00:00") ?: 0L
        val items = AttentionDetector.scan(
            projectedCatalogue(), ws, at, jarvis.agent.clock::describe,
            slots = todaySlots(ws), day = todayStr, pacer = settings.attentionPacer(), neglect = settings.neglect(), startOfDayMs = startOfDayMs, dayMode = currentDayMode(),
        )
        val driftCount = items.count { it.kind == AttentionKind.ALIGNMENT_DRIFT }
        val filtered = if (filter != null) items.filter { it.kind.name == filter } else items
        val pick = AttentionPacer.pick(filtered, settings.attentionPacer(), at) ?: if (filter != null) filtered.maxByOrNull { it.weight } else null
        JarvisLog.i("Attention", "manual trigger: ${items.size} candidate(s) (alignment=$driftCount${filter?.let { ", filter=$it" }.orEmpty()}), top=${pick?.key ?: "none"} in ${attentionRefreshedAtMs - at} ms")
        val moveMarker = if (filter != null) "$ATTENTION_FORCE_MOVE:$filter" else ATTENTION_FORCE_MOVE
        jarvis.agent.fire(
            com.kbhatiya999.jarvis.core.agent.Trigger.Timer(
                key = "attention:manual:$at",
                id = WakeFeature.TIMER,
                payload = WakePlan(at, WakeReason.FLOOR, moveId = moveMarker).payload(),
                scheduledAt = at,
            ),
        )
    }
}

/** Small Win #5: Returns all non-converted [AttentionItem]s sorted by weight DESC, dueMs ASC, and title ASC for `ReviewScreen`. */
internal fun Memory.readinessItemsImpl(): List<AttentionItem> {
    val ws = currentWorkingSet()
    val pacer = settings.attentionPacer()
    val todayStr = jarvis.agent.clock.localDate(now)
    val startOfDayMs = jarvis.agent.clock.parseLocal("${todayStr}T00:00") ?: 0L
    return AttentionDetector.scan(
        projectedCatalogue(), ws, now, jarvis.agent.clock::describe,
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
internal fun Memory.staleClarifyItemsImpl(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> =
    AttentionDetector.staleClarifyItems(projectedCatalogue(), currentWorkingSet(), now)

/** Plan 66 (`66/1.2`): Official PARA + Horizon 2 Areas of Focus diagnostic (pure facts, zero synthetic status labels). */
internal fun Memory.areaHealthImpl(): AreaHealth.Report =
    AreaHealth.scan(projectedCatalogue(), currentWorkingSet(), now, jarvis.agent.clock::localDate)

/** Plan 66 (`66/1.3`): 3-stage GTD Weekly Review summary (Get Clear -> Get Current -> Get Creative). */
internal fun Memory.weeklyReviewStagesImpl(): WeeklyReviewStages.Report {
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
internal fun Memory.staleUndatedNudgesImpl(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> {
    val ws = currentWorkingSet()
    val out = ArrayList<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry>()
    val seen = HashSet<String>()
    projectedCatalogue().forEach { c ->
        val active = c.status == null || c.status == "active"
        val isTask = "Task" in c.kinds
        if (!c.archived && c.visibility != "vault" && active && isTask && c.horizon != "future" && !Pause.paused(c.status, c.wakeAtMs, now)) {
            val parked = CheckInScore.isParkedMilestone(
                status = c.status,
                waitingOn = c.waitingOn,
                parkedUntilMs = c.parkedUntilMs,
                wakeAtMs = c.wakeAtMs,
                dueMs = c.dueMs,
                blockerCount = c.blockedBy.size,
                actionableCount = c.nextActions ?: 1,
                now = now,
            )
            if (!parked && NowPicker.isStaleUndatedNudge(c.dueMs, c.dueKind == "hard", c.dueKind, c.nudgeMs, now)) {
                seen += c.id
                out += c
            }
        }
    }
    ws?.deadlines.orEmpty().forEach { d ->
        if (d.id !in seen && d.visibility != "vault" && d.horizon != "future" && NowPicker.isStaleUndatedNudge(d, now)) {
            seen += d.id
            out += com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry(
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
internal fun Memory.archiveStaleItemsImpl(items: List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry>): String {
    if (items.isEmpty()) return "No stale ungrounded items to archive."
    val host = handOffHost ?: return "This device cannot open Gemini."
    val targets = items.map { c ->
        buildString {
            if (!c.code.isNullOrBlank()) append("${c.code} ")
            append("id=${c.id}")
            if (c.visibility == "normal" && c.title.isNotBlank()) append(" (“${c.title}”)")
        }
    }
    val composed = GeminiPromptComposer.composeArchiveStale(targets, jarvis.agent.clock.nowForPrompt())
    handOffStarted()
    settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(composed), now))
    jarvis.chats.note(Message.ROUTE, "archive stale dispatched · ${items.joinToString(", ") { it.code ?: it.id }}")
    scheduleFollowUp()
    scope.launch {
        val liveSync = kotlinx.coroutines.withTimeoutOrNull(1_500L) { readPhoneSyncVersion() }
        if (liveSync != null) lastHandOffSyncVersion = liveSync
    }
    host.prepareForLaunch()
    return if (settings.handOffInBrowser) host.dispatchOnWeb(composed, autoReturn = true) else host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)
}

/** Small Win #5 + #7: Composes a `@jarvis` update for complex/nuanced [item], marks converted, and launches Chrome with `autoReturn = true`. */
internal fun Memory.dispatchAttentionFixImpl(item: AttentionItem, decision: String): String {
    val host = handOffHost ?: return "This device cannot open Gemini."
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
        jarvis.agent.clock.nowForPrompt(),
    )
    settings.saveAttentionPacer(AttentionPacer.onConverted(settings.attentionPacer(), item.key, now))
    handOffStarted()
    settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(composed), now))
    jarvis.chats.note(Message.ROUTE, "quick-fix dispatched · ${item.code ?: item.title.ifBlank { item.itemId }} · $clean")
    scheduleFollowUp()
    JarvisLog.i("Attention", "quick-fix dispatch ${item.key} (${composed.length} chars)")
    return if (settings.handOffInBrowser) host.dispatchOnWeb(composed, autoReturn = true) else host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)
}

/** Small Win #7 + Quick Win Patch: Dispatches deterministic `essential` button taps in `ReviewScreen` safely through Gemini (`autoReturn = true`, respecting `inboxWall`). */
internal suspend fun Memory.dispatchDirectEssentialImpl(item: AttentionItem, essential: Boolean): String {
    val spec = DirectKnob.Spec(essential = essential, summary = "essential=$essential")
    return applyDirectKnobUpdate(
        itemId = item.itemId,
        title = item.title,
        code = item.code,
        kind = item.kind.name,
        pacerKey = item.key,
        spec = spec,
        fromVoice = false,
    )
}
