package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Memory.Companion.DEEP_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.UNMETERED
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.MORNING_TAG
import com.kbhatiya999.jarvis.core.memory.Memory.WakeBurn
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.LIGHT_TIMEOUT_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.STALE_NOTIFICATION_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.ATTENTION_FORCE_MOVE
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.DIGEST_MAX_CHARS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.HEAVY_TIMEOUT_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.WAKE_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.DIGEST_DELAY_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.RETRY_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.ATTENTION_FRESH_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.CHARGING
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.BAND_END_TAG_PREFIX
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.ALREADY_QUEUED
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.SORT_REQUEST
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.RETRY_TALK_MAX_AGE_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.FOLLOW_UP_MS
import com.kbhatiya999.jarvis.core.memory.Memory.QuietFor
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.MAX_WAIT_TRIES
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.QUICK_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.WAKE_SOURCE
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
 * 76/5.12 The wake and talk lifecycle (wake, wakeNow, runWake, talkEnded, talkInterrupted, replying from a notification, the digest, sense changes, quiet) moved out of [Memory] as extensions; [Memory] keeps each public member as a one-line forwarder. wakeNow is pinned by the characterization tests at the end of WakeTest.
 */

/**
 * Jarvis woke on its own: it reads what it knows again, checks it may speak, makes sure a planned talk still stands (Gemini may have moved it),
 * and lets the quick side decide what, if anything, is worth raising. Speaking up becomes a voice talk; silence is logged. Always re-arms.
 */
internal suspend fun Memory.wakeImpl(plan: WakePlan): com.kbhatiya999.jarvis.core.agent.Outcome {
    val o = wakeNow(plan)
    // 30/6.2 the wake log's daily tally: a wake made, and whether it ended without a word
    settings.addWakeTally(jarvis.agent.clock.localDate(now), Weekly.Tally(woke = 1, silent = if (o is com.kbhatiya999.jarvis.core.agent.Outcome.Silent) 1 else 0))
    return o
}

internal suspend fun Memory.wakeNow(plan: WakePlan): com.kbhatiya999.jarvis.core.agent.Outcome = runLock.withLock {
    val clock = jarvis.agent.clock
    val day = clock.localDate(now)
    var log = settings.wakeLog().let { if (it.day != day) it.copy(day = day, spokenToday = 0) else it }
    log = log.copy(
        eveningDay = if (plan.reason == WakeReason.EVENING) day else log.eveningDay,
        lastWakeAt = now,
        followUpAt = if (plan.reason == WakeReason.FOLLOW_UP) 0 else log.followUpAt,
        retryAt = if (plan.reason == WakeReason.RETRY) 0 else log.retryAt,
    )
    settings.saveWakeLog(log)
    if (plan.reason == WakeReason.MORNING && settings.morningPendingUntil > 0L) settings.morningPendingUntil = 0L
    JarvisLog.i("Wake", "woke: ${plan.reason.name.lowercase()}" + (plan.aboutId?.let { " about $it" } ?: ""))
    val forceAttention = plan.reason == WakeReason.FLOOR && (plan.moveId == ATTENTION_FORCE_MOVE || plan.moveId?.startsWith("$ATTENTION_FORCE_MOVE:") == true)
    val attentionKindFilter = plan.moveId?.takeIf { it.startsWith("$ATTENTION_FORCE_MOVE:") }?.removePrefix("$ATTENTION_FORCE_MOVE:")?.takeIf { it.isNotBlank() }
    try {
        proactiveHost?.snapshot()?.let { senseChanged(it) }
        flushQueue()
        val ws = if (forceAttention && attentionRefreshedAtMs > 0L && now - attentionRefreshedAtMs < ATTENTION_FRESH_MS) {
            attentionRefreshedAtMs = 0L
            currentWorkingSet() ?: refreshWorkingSet()
        } else {
            refreshWorkingSet() ?: currentWorkingSet()
        }
        val senses = proactiveHost?.senses()
        // 30/5.1 the first unlock of the day only requests legacy Basics when Person {id:'me'} anchors and local anchors are absent.
        if (plan.reason == WakeReason.MORNING && settings.geminiBasicsMorning && ws != null && legacyBasicsNeeded(ws) && !Basics.writtenToday(ws.basicsAtMs, now, clock)) askGeminiForBasics("the first unlock of the day")
        // 30/4.3 and 30/5.1 the sort time: the one quiet notification about what waits for Gemini (at most one a day); with the evening wrap off that is all this wake does
        if (plan.reason == WakeReason.EVENING) {
            val posted = dailyNotice()
            if (!jarvis.active.eveningLookBack) return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent(if (posted) "the sort time: told you what waits for Gemini" else "the sort time: nothing waits for Gemini")
        }
        if (plan.reason == WakeReason.NIGHT_SORT) {
            if (senses != null && !senses.notes.contains(CHARGING)) return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("night sorting waits for the charger")
            if (senses != null && !senses.notes.contains(UNMETERED)) return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("night sorting waits for Wi-Fi")
            runWake(WakeSituation.describe(plan, ws, now, clock, senses, settings.pendingHandOffs(), log), deep = true)?.let { if (it.wrote) refreshWorkingSet() }
            return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("sorted what was unsorted during the night")
        }
        // 30/3.1 the gate comes before any model: a refused wake costs nothing. The holds are the old "must stay quiet" (speaking up off, asked for quiet, quiet hours, the cap, the wait, the free-model pause).
        val ledger0 = settings.ledger()
        val state = speakState(senses, log)
        val budget = settings.budget()
        val wakeKind = when (plan.reason) {
            WakeReason.MORNING, WakeReason.BAND_END, WakeReason.EVENING, WakeReason.FOLLOW_UP -> SpeakPolicy.Kind.RHYTHM
            WakeReason.RETRY -> if (log.pendingTalkTag == MORNING_TAG) SpeakPolicy.Kind.RHYTHM else SpeakPolicy.Kind.RETRY
            WakeReason.FLOOR -> SpeakPolicy.Kind.LOOK
            WakeReason.PLANNED, WakeReason.NIGHT_SORT -> SpeakPolicy.Kind.ITEM
        }
        val hasFastLaneCutoff = (plan.reason == WakeReason.PLANNED || plan.reason == WakeReason.FLOOR) && (
            ws?.intentions.orEmpty().any { WakeCandidates.isFastLaneCutoff(it, ws, now) } ||
                ws?.deadlines.orEmpty().any { it.hard && it.dueMs != null && it.dueMs!! >= now && it.dueMs!! - now <= AttentionPacer.FAST_LANE_MS }
            )
        val holdLimits = if (forceAttention || hasFastLaneCutoff) state.limits.copy(lastSpokeAt = 0L) else state.limits
        SpeakPolicy.hold(holdLimits, now, wakeKind, clock::describe)?.let {
            return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("woke (${plan.reason.name.lowercase()}) but stayed quiet: $it")
        }
        // 42/1.1 In the morning band before 10:30 fallback, wait quietly if the phone is locked without burning morningDay.
        if (plan.reason == WakeReason.MORNING) {
            if (settings.morningDay == day) return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("morning check-in already delivered today")
            if (senses?.inUse == false && !Morning.pastFallback(state.hour, state.minute % 60)) {
                return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("waiting for unlock in morning band")
            }
        }
        // 42/3.3 Collapsed Band-End check-in fires only while open essentials or unclosed band picks remain.
        val bandCheck = if (plan.reason == WakeReason.BAND_END) {
            bandEndCheckIn(ws) ?: return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("band-end essentials and focus picks already closed")
        } else null
        // 30/3.4 a regular look never runs in the night window (the planner does not plan one there; a late timer or a restart can still deliver one).
        if (plan.reason == WakeReason.FLOOR && state.night) return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("woke (floor) but stayed quiet: night: no looks around")
        // 30/3.3 what is due within the window, or found by this one wake, is decided one by one and becomes one talk.
        val dm = currentDayMode()
        val dmConfirmed = isDayModeConfirmedToday()
        val allSlots = todaySlots(ws)
        val slots = if (dm == DayMode.OFFICE) allSlots else allSlots.filterNot { DayMode.shouldSuppress(it.title, dm) }
        val replay = log.pendingTalk?.takeIf { plan.reason == WakeReason.RETRY && now - log.pendingTalkAt < RETRY_TALK_MAX_AGE_MS }
        val talkStillWaiting = log.waitTries > 0 && (log.retryAt > 0 || plan.reason == WakeReason.RETRY) // 79/review: retryAt was already zeroed on a RETRY wake
        val steps = WakeCandidates.forDayMode(WakeCandidates.steps(ws, slots, now, settings.talkAbout(), jarvis.agent.timedReminders.exactMoveIds(), jarvis.agent.timedReminders.exactTimers(), ledger0, derivedRaises(ws)), dm)
        val rawEntries = WakeCandidates.entries(plan, ws, now, steps, slots, ledger0, gateRules(), budget.voiceFromUrgency, log.pendingTalkAbout, useFit = Contract.supports(ws?.handshake, Contract.F_PLAN_RECORD))
        val entries = if (plan.reason == WakeReason.RETRY && log.pendingTalkTag == MORNING_TAG) {
            rawEntries.map { it.copy(candidate = it.candidate.copy(origin = SpeakPolicy.Origin.RHYTHM)) }
        } else {
            rawEntries
        }
        val decided = entries.map { it to SpeakPolicy.decide(it.candidate, state, ledger0, budget, now, clock::describe) }
        val assembly = Batch.assemble(decided.map { it.first.candidate to it.second }, gateRules())
        val byId = entries.associateBy { it.candidate.key }
        fun entryOf(c: SpeakPolicy.Candidate) = byId.getValue(c.key)
        decided.forEach { (e, d) -> JarvisLog.i("Wake", "gate: ${e.candidate.title.ifBlank { e.candidate.id }} -> ${d::class.simpleName?.lowercase()} (${d.reason})") }
        // what the gate kept for the digest is written down (and is handled: it is not raised again)
        fun digestRows(why: String, extra: List<SpeakPolicy.Candidate> = emptyList()) {
            val rows = (assembly.digested + extra).distinctBy { it.key }.map { Ledger.row(it, now, now, SpeakPolicy.Channel.DIGEST, Reaction.NONE, why) }
            if (rows.isNotEmpty()) settings.saveLedger(settings.ledger().with(rows))
        }
        val morning = plan.reason == WakeReason.MORNING
        val isEvening = plan.reason == WakeReason.EVENING
        val hasRhythmOrReplay = replay != null || morning || bandCheck != null || isEvening
        val itemEntries = if (assembly.channel != null) {
            (assembly.spoken + assembly.offered).filter { it.origin.kind == SpeakPolicy.Kind.ITEM }
        } else emptyList()
        val attentionCandidate = if (!hasRhythmOrReplay) selectAttentionPick(ws, state, slots, kindFilter = attentionKindFilter, forced = forceAttention) else null
        val attentionOutranksLowUrgency = attentionCandidate != null &&
            (attentionCandidate.rescue ||
                attentionCandidate.kind == AttentionKind.TRANSITION ||
                attentionCandidate.kind == AttentionKind.POST_EVENT ||
                AttentionPacer.isImminentHard(attentionCandidate, now)) &&
            itemEntries.none { it.urgency > 2 }
        val attentionPick = when {
            forceAttention -> attentionCandidate
            hasRhythmOrReplay -> null
            itemEntries.isEmpty() -> attentionCandidate
            attentionOutranksLowUrgency -> attentionCandidate
            else -> null
        }
        if (assembly.channel == null && attentionPick == null) {
            digestRows("kept for the digest")
            val why = when {
                entries.isEmpty() && plan.reason == WakeReason.PLANNED && plan.moveId?.startsWith(RoutineSchedule.SLOT_PREFIX) == true -> "the routine slot about ${plan.aboutId} was reported or is not today's any more"
                entries.isEmpty() && plan.reason == WakeReason.PLANNED -> "the talk planned about ${plan.aboutId} was moved, done or cleared since"
                else -> "woke (${plan.reason.name.lowercase()}) but stayed quiet: " + assembly.summary()
            }
            return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent(why)
        }
        // 30/3.4 a regular look at a state that is the same as the last silent look can find nothing new: no request.
        val fingerprint = if (plan.reason == WakeReason.FLOOR && attentionPick == null) IdleLook.fingerprint(ws, assembly.spoken + assembly.offered + listOfNotNull(assembly.rhythm), IdleLook.sensesClass(state.canSpeak, state.headphones, state.asleep, state.inUse, state.meeting, state.car), IdleLook.dayPart(state.hour), ledger0, state.dayStartMs) else null
        if (fingerprint != null) settings.idleLook()?.takeIf { IdleLook.unchanged(it, fingerprint) }?.let { seen ->
            digestRows("kept for the digest")
            JarvisLog.i("Wake", "nothing changed since ${clock.describe(seen.at)}: no model asked")
            return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("nothing changed since ${clock.describe(seen.at)}")
        }
        // 30/5.1 on the morning the one passed hard deadline nobody answered is asked in the brief (30/4.2), once: it is not also one of the urgent items
        val passed = if (morning) Climb.passed(ws, ledger0, now, settings.overdueAsked()).take(1) else emptyList()
        // 14/2.4 a planned talk is a nudge, not a record: the graph says whether the item is still open and still has a step. One that is gone is not spoken, and the next item takes its place.
        val facts = HashMap<String, PlanFacts?>()
        val goneWhy = ArrayList<String>()
        val spokenEntries = ArrayList<WakeCandidates.Entry>()
        val offeredEntries = ArrayList<WakeCandidates.Entry>()
        if (attentionPick == null) {
            for (c in assembly.spoken + assembly.offered) {
                val e = entryOf(c)
                if (c.id in passed.map { it.id }) continue
                if (spokenEntries.size >= (gateRules().maxSpoken - passed.size).coerceAtLeast(1)) { offeredEntries += e; continue }
                val f = if (e.intention != null && e.slot == null && !ReadyChecks.isDerived(e.intention!!.moveId)) planFacts(c.id) else null
                if (f?.gone != null) { goneWhy += "the talk planned about ${c.id} is no longer true in your memory (${f.gone})"; continue }
                facts[c.id] = f
                spokenEntries += e
            }
        }
        // 40/4.3 a heavy item (marked only by the graph) is asked about first, alone: "Is today a good day to talk about X?" The words are fixed and no model is asked.
        val heavyIds = ws?.heavyIds.orEmpty()
        val heavyEntry = if (replay == null) spokenEntries.firstOrNull { HeavyAsk.isHeavy(it.candidate.id, heavyIds) } else null
        if (heavyEntry != null) { spokenEntries.retainAll { it === heavyEntry }; offeredEntries.clear() }
        // 40/6.2 and 40/6.3 a readiness check or a sentinel raise is also said alone, in its fixed words, with no model
        val readyEntry = if (replay == null && heavyEntry == null) spokenEntries.firstOrNull { ReadyChecks.isDerived(it.intention?.moveId) } else null
        if (readyEntry != null) { spokenEntries.retainAll { it === readyEntry }; offeredEntries.clear() }
        val rhythm = if (heavyEntry != null || readyEntry != null || attentionPick != null) null else assembly.rhythm?.let { entryOf(it) }
        if (spokenEntries.isEmpty() && rhythm == null && replay == null && attentionPick == null) {
            return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent(goneWhy.firstOrNull() ?: "nothing to raise")
        }
        // 30/5.1 + 42/1.2 the morning brief: routines + WOOP hurdles, passed deadline asked once, digest, or unplanned-morning picks. Never empty.
        val candidates = if (morning && spokenEntries.isEmpty()) morningCandidates(ws) else emptyList()
        val startOfDayMs = clock.parseLocal("${day}T00:00") ?: 0L
        val catalogueNow = projectedCatalogue()
        val morningBookend = if (morning) CoachingModes.morningBookend(ws, slots, now, clock::describe, catalogue = catalogueNow, startOfDayMs = startOfDayMs, dayMode = dm, dayModeConfirmed = dmConfirmed) else null
        val briefText = if (morning) listOfNotNull(
            MorningBrief.describe(
                slots, passed.firstOrNull(), Digest.items(ledger0, now, cardIds(ledger0, ws)), clock::describe, gateRules().maxSpoken,
                hurdles = ws?.hurdles.orEmpty(), candidates = candidates,
            ),
            morningBookend,
        ).joinToString("\n") else null
        val first = spokenEntries.firstOrNull()
        val started = now
        // A talk that could not be spoken is tried again with the words it already has: asking a model again costs a request every time (on a free plan, a share of the day's few)
        // and may say something else.
        val heavyText = heavyEntry?.let { HeavyAsk.question(it.candidate.title, it.visibility == "normal") }
        val fixedText = heavyText ?: readyEntry?.intention?.reason?.takeIf { it.isNotBlank() } ?: attentionPick?.openingLine
        // 40/4.2 an item at the neglect threshold is raised with its history in the phone's own words, and what they answer goes to Gemini through the queue: nothing is dropped or moved here
        val neglectStore = settings.neglect()
        val history = spokenEntries.mapNotNull { e -> Neglect.sentenceFor(neglectStore, e.candidate.id, settings.neglectThreshold, now, clock::localDate)?.let { e.candidate.id to it } }.toMap()
        val isMorning = morning || (replay != null && log.pendingTalkTag == MORNING_TAG)
        val eveningReview = if (isEvening) reviewWrapLine() else null
        val eveningClose = if (isEvening) dayClose() else null
        val eveningBookend = if (isEvening) CoachingModes.eveningBookend(ws, slots, now, clock::describe, catalogue = catalogueNow, startOfDayMs = startOfDayMs, dayMode = dm) else null
        val eveningPrompt = if (isEvening) listOfNotNull(DayClose.promptLine(eveningClose, eveningReview), eveningBookend).joinToString("\n").ifBlank { null } else null
        val bandPrompt = bandCheck?.let { BandEnd.promptLine(it, clock::describe) }
        val deterministicMorning = if (morning && replay == null && fixedText == null) {
            MorningBrief.fallbackText(
                slots = slots,
                passed = passed.firstOrNull(),
                urgent = spokenEntries.filter { it.visibility == "normal" }.map { it.candidate },
                digest = Digest.items(ledger0, now, cardIds(ledger0, ws)),
                describe = clock::describe,
                hurdles = ws?.hurdles.orEmpty(),
                candidates = candidates,
            )
        } else null
        val deterministicBand = if (bandCheck != null && replay == null && fixedText == null) BandEnd.fallbackText(bandCheck, clock::describe) else null
        val deterministicEvening = if (isEvening && replay == null && fixedText == null) DayClose.fallbackText(eveningClose, eveningReview) else null
        val deterministicFallback = deterministicMorning ?: deterministicBand ?: deterministicEvening
        val quotaPaused = now < state.limits.quotaUntilMs
        val result = if (deterministicFallback != null && quotaPaused) null else if (replay != null || fixedText != null) null else runWake(
            WakeSituation.describe(
                plan, ws, now, clock, senses, settings.pendingHandOffs(), log, first?.let { facts[it.candidate.id] }, first?.slot, spokenEntries, offeredEntries,
                ledger0.raisedToday(state.dayStartMs, clock::describe), gateRules().maxSpoken, briefText,
                // 31/6.4 the evening wrap says in one line that a review waits on Today
                eveningReview,
                history,
                dayCloseLine = eveningPrompt,
                bandEndLine = bandPrompt,
            ),
            deep = false,
        ) ?: if (deterministicFallback != null) null else return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("no model could think it through now")
        if (result?.wrote == true) refreshWorkingSet()
        // 14/6.2 something too big for a look around waits in the Gemini tray, silently.
        result?.offloaded?.forEach { (request, why) ->
            if (handOffHost != null && settings.waiting().none { it.text == request }) {
                addToTray(request, Source.WAKE, "wake: $why", emptyList(), null)
                jarvis.chats.note(Message.DECISION, "Put in the Gemini tray for later: “${request.take(80)}” ($why).")
            }
        }
        result?.quietUntil?.let { setQuietUntil(it) }
        val spoken = (replay ?: fixedText ?: result?.spoken ?: if (result?.quiet == null) deterministicFallback else null)?.trim()?.takeIf { it.isNotEmpty() }
        val heavyTalk = heavyText != null || (replay != null && log.pendingTalkAbout?.let { HeavyAsk.isHeavy(it, heavyIds) } == true)
        if (spoken == null) {
            JarvisLog.i("Wake", "stayed quiet: ${result?.quiet}")
            if (talkStillWaiting) releaseWaitingRaised() // 79/review: release marks when a waiting talk is discarded quietly
            settings.saveWakeLog(settings.wakeLog().copy(pendingTalk = null, pendingTalkAt = 0, waitTries = 0, pendingTalkTag = null))
            // the model looked and chose silence. A planned step it was shown is dealt with (else the planner would wake for it again in five minutes); a deadline is not: a regular look
            // remembers the state it found quiet (30/3.4) and asks again only when that state changes (a new part of the day, a new step, a deadline closer).
            if (result != null) {
                digestRows("the look stayed quiet", (spokenEntries + offeredEntries).map { it.candidate }.filter { it.origin == SpeakPolicy.Origin.STEP || it.origin == SpeakPolicy.Origin.SLOT })
                if (fingerprint != null) settings.saveIdleLook(IdleLook.Seen(fingerprint, now))
            }
            return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent(result?.quiet ?: "nothing worth raising")
        }
        val about = if (replay != null) log.pendingTalkAbout else first?.candidate?.id ?: attentionPick?.itemId ?: plan.aboutId
        // what was raised is written in the ledger: the items spoken (as a voice talk until it is known that it could not be), what was only offered, what the gate kept for the digest
        val rows = if (attentionPick != null) emptyList() else (if (spokenEntries.isEmpty()) listOfNotNull(rhythm ?: entries.firstOrNull()).map { it.candidate } else spokenEntries.map { it.candidate }).map {
            Ledger.row(it, now, now, SpeakPolicy.Channel.VOICE, Reaction.PENDING, "talk of ${clock.describe(now)}")
        } + offeredEntries.map { Ledger.row(it.candidate, now, now, SpeakPolicy.Channel.DIGEST, Reaction.NONE, "offered in the talk") }
        // 79/1.1 + 79/review: a coaching pitch is one of the day's interruptions; prefix key so it does not collide with a planned step
        val pitchRows = listOfNotNull(attentionPick).map { pick ->
            val c = SpeakPolicy.Candidate(pick.itemId, SpeakPolicy.Origin.LOOK, if (pick.rescue) Urgency.MAX else SpeakPolicy.DEFAULT_VOICE_FROM, pick.dueMs, if (pick.visibility == "normal") pick.title else "")
            Ledger.row(c, now, now, SpeakPolicy.Channel.VOICE, Reaction.PENDING, "coaching pitch").copy(key = "pitch:" + pick.key)
        }
        val passedRows = passed.map { Ledger.row(SpeakPolicy.Candidate(it.id, SpeakPolicy.Origin.DEADLINE, it.urgency(now), it.dueMs, it.title), now, now, SpeakPolicy.Channel.VOICE, Reaction.PENDING, "the passed deadline, asked once in the morning brief") }
        if (rows.isNotEmpty() || passedRows.isNotEmpty() || pitchRows.isNotEmpty()) settings.saveLedger(settings.ledger().with(rows + passedRows + pitchRows))
        settings.addOverdueAsked(passed.map { it.id })
        digestRows("kept for the digest")
        val prevLastSpokeAt = log.lastSpokeAt
        val prevMorningDay = settings.morningDay
        val prevBandEndKey = settings.bandEndKey
        val prevAttentionStore = if (attentionPick != null) settings.attentionPacer() else null
        if (attentionPick != null && prevAttentionStore != null) {
            settings.saveAttentionPacer(AttentionPacer.onShown(prevAttentionStore, attentionPick, now))
            JarvisLog.i("Attention", "pitching ${attentionPick.key} (weight=${attentionPick.weight}): ${attentionPick.openingLine}")
        }
        attentionActionTaken = false
        val addedTalkAbout = buildSet {
            spokenEntries.forEach { add(it.candidate.id) }
            if (replay != null) about?.let { add(it) }
        }
        spokenEntries.forEach { settings.addTalkAbout(it.candidate.id, now) }
        if (replay != null) about?.let { settings.addTalkAbout(it, now) }
        settings.saveWakeLog(settings.wakeLog().copy(
            day = day, spokenToday = log.spokenToday + 1, lastSpokeAt = now,
            pendingTalkMove = if (replay != null) null else lastTalkMove(started), pendingTalkAbout = about, raisedAbout = about ?: log.raisedAbout, raisedAt = if (about != null) now else log.raisedAt,
            // A retry is the same talk again: the count of tries goes on (and ends); a new talk starts it over.
            waitTries = if (plan.reason == WakeReason.RETRY) log.waitTries else 0,
            pendingTalk = spoken, pendingTalkAt = if (replay != null) log.pendingTalkAt else now,
            pendingTalkTag = if (isMorning) MORNING_TAG else null,
            pendingAttentionKey = attentionPick?.key,
            pendingAttentionKind = attentionPick?.kind?.name,
        ))
        activeAttentionItem = attentionPick
        if (attentionPick?.itemId == AttentionDetector.QUEUE_ITEM_ID) {
            settings.lastQueueVoiceNudgeMs = now
        }
        if (fingerprint != null) settings.saveIdleLook(null) // it spoke: the next regular look starts from what it finds then
        JarvisLog.i("Wake", "speaking up (${spoken.length} chars, ${spokenEntries.size} item(s), ${offeredEntries.size} offered)" + if (replay != null) ", the same talk again" else if (attentionPick != null) ", attention=${attentionPick.kind.name}" else "")
        // 21/3.5 behind the wall the step is raised once: it leaves the phone's view now (a local entry), so it is not raised again every few minutes, whether or not the talk's end is ever told.
        val raisedNowIds = buildSet {
            if (wall && replay == null) {
                spokenEntries.forEach { e ->
                    if (e.intention != null && !ReadyChecks.isDerived(e.intention!!.moveId)) {
                        add(recordRaised(e.candidate.id, PhoneChange.RAISED_NOW, e.intention!!.action))
                    }
                }
            }
        }
        // 79/2.1 + 79/review: the marks stay with the talk until it is shown; a new talk that overtakes one still waiting (including an expired RETRY) gives the old marks back.
        if (replay == null && talkStillWaiting) releaseWaitingRaised()
        settings.waitingRaised = settings.waitingRaised.takeIf { plan.reason == WakeReason.RETRY }.orEmpty() + raisedNowIds
        // A talk about a private thing may be kept off the speaker, and what a notification shows is then not the thing itself.
        val isPrivate = if (replay != null) ws?.intentions?.firstOrNull { it.aboutId == about }?.let { it.visibility != "normal" } == true
        else if (attentionPick != null) attentionPick.visibility != "normal"
        else spokenEntries.any { it.visibility != "normal" }
        val voiceOk = !isPrivate || when (jarvis.active.privateAloud) {
            com.kbhatiya999.jarvis.core.ActiveMode.PRIVATE_NEVER -> false
            com.kbhatiya999.jarvis.core.ActiveMode.PRIVATE_HEADPHONES -> senses?.headphones == true
            else -> true
        }
        val talkTag = when {
            isMorning -> MORNING_TAG
            bandCheck != null -> BAND_END_TAG_PREFIX + bandCheck.band.wire
            else -> null
        }
        val localCtx = if (attentionPick == null && first != null && !settings.stealthMode) {
            LocalGraphContext.forItem(
                itemId = first.candidate.id,
                title = first.candidate.title,
                catalogue = catalogueNow,
                ws = ws,
                describe = clock::describe,
                includePrivate = voiceOk,
            )
        } else null
        val extraRule = listOfNotNull(
            when {
                heavyTalk -> HeavyAsk.VOICE_RULE
                readyEntry != null -> ReadyChecks.voiceRule(readyEntry.intention?.moveId, readyEntry.candidate.title)
                attentionPick != null -> "${com.kbhatiya999.jarvis.core.Prompts.ATTENTION_PITCH_RULE} ${attentionPick.contextHint}"
                isMorning -> "${com.kbhatiya999.jarvis.core.Prompts.MORNING_TALK_RULE} ${com.kbhatiya999.jarvis.core.Prompts.DAY_PLAN_COACHING}"
                bandCheck != null || isEvening -> com.kbhatiya999.jarvis.core.Prompts.DAY_PLAN_COACHING
                else -> null
            },
            localCtx,
        ).joinToString(" ")
        val talk = com.kbhatiya999.jarvis.core.agent.Outcome.Speak(
            prompt = com.kbhatiya999.jarvis.core.Prompts.wakeTalk(spoken, clock.nowForPrompt(), extraRule),
            cue = "(You are starting this conversation: say it now.)",
            fallbackTitle = "Jarvis", fallbackText = spoken, source = WAKE_SOURCE,
            why = if (attentionPick != null) "attention: ${attentionPick.kind.name.lowercase()}" else "woke: ${plan.reason.name.lowercase()}", proactive = true,
            voiceOk = voiceOk, notifyText = if (isPrivate && !voiceOk) "Something private for you. Tap Talk to hear it." else null,
            aboutId = about ?: talkTag,
            tag = talkTag,
        )
        // 30/3.1 the gate chose a quiet notification (the phone cannot speak now, or the thing is below a voice): it goes the way an undelivered talk goes (the person's own setting says whether it waits, drops or notifies).
        if (assembly.channel == SpeakPolicy.Channel.NOTIFY && attentionPick == null) {
            pendingWakeBurn = null
            undelivered(talk)
            return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("raised quietly: ${decided.firstOrNull { it.second is SpeakPolicy.Decision.Notify }?.second?.reason ?: "the phone cannot speak now"}")
        }
        pendingWakeBurn = WakeBurn(
            spokeAt = now,
            prevLastSpokeAt = prevLastSpokeAt,
            prevMorningDay = prevMorningDay,
            prevBandEndKey = prevBandEndKey,
            talkAboutIds = addedTalkAbout,
            raisedNowIds = raisedNowIds,
            prevAttentionStore = prevAttentionStore,
        )
        talk
    } finally {
        planNextWake()
    }
}

/** 79/2.1 Removes the local "raised" marks of a talk nobody was shown, so its steps are back in the phone's view. */
private fun Memory.releaseWaitingRaised() {
    val ids = settings.waitingRaised
    if (ids.isEmpty()) return
    settings.waitingRaised = emptySet()
    changes.remove { it.id in ids }
    recomputeView()
}

/** The wake turn on the quick side (or, for night sorting, the deep side), trying the next ticked model when one fails. Null if none could run. */
internal suspend fun Memory.runWake(situation: String, deep: Boolean): RunResult? {
    val taskClass = if (deep) TaskClass.HEAVY else TaskClass.LIGHT
    val usable = usableProviders()
    // Looking around is the phone's own idea, not the person's request: it leaves the free allowance's reserve alone.
    val order = fallbackOrder(taskClass, background = true).filter { it.provider in usable }
        .ifEmpty { listOfNotNull(ModelCatalog.first(if (deep) Role.HEAVY else Role.LIGHT, usable)?.ref?.takeIf { settings.freeBlockedUntil(it, now, true) == 0L }) }
    return try {
        tryEach(order, limit = 3, holdProvider = true, onFailed = { JarvisLog.w("Wake", "model failed: ${it.error.brief}") }) { model ->
            settings.addWakeTally(jarvis.agent.clock.localDate(now), Weekly.Tally(requests = 1)) // 30/6.2 one model run spent on looking around
            val r = runtime.run(
                request = if (deep) "(It is night: sort what is unsorted.)" else "(You woke on your own. Look at the situation and decide.)",
                model = model,
                nowLocal = jarvis.agent.clock.nowForPrompt(),
                maxCalls = if (deep) DEEP_CALLS else WAKE_CALLS,
                readOnly = wall,
                allowPrivate = settings.allowPrivate(model.provider),
                onDecision = { jarvis.chats.note(Message.DECISION, it) },
                modelTimeoutMs = if (deep) HEAVY_TIMEOUT_MS else LIGHT_TIMEOUT_MS,
                kind = if (deep) RunKind.DEEP else RunKind.WAKE,
                known = knownFor(model),
                profileOverride = profileFromWorkingSet(),
                wake = situation,
            )
            settings.setLastWorking(taskClass, model)
            r
        }
    } catch (e: GraphException) {
        noteGraphError(e)
        if (e.unreachable) graphDownAt = now
        null
    }
}

/** The talk the wake turn just logged (the Move it wrote), so what happened after speaking can be recorded on it. */
internal suspend fun Memory.lastTalkMove(since: Long): String? = if (wall) null else try { // 21/3.5 behind the wall the phone logs no Move
    graph.run(
        "MATCH (m:Move) WHERE m.by = 'phone-skill' AND m.action <> 'hold' AND m.at >= datetime({epochMillis: \$ms}) RETURN m.id AS id ORDER BY m.at DESC LIMIT 1",
        buildJsonObject { put("ms", since - 5_000) },
    ).strings("id").firstOrNull()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}

/** Records, on the talk's Move, what the phone saw after speaking (only while the skill has not recorded an outcome itself). */
internal fun Memory.recordTalkOutcome(move: String, outcome: String) {
    if (wall) return // 21/3.5 the outcome is a RAISED entry in the change log behind the wall
    queue.add(com.kbhatiya999.jarvis.core.memory.local.QueuedWrite(
        "outcome:$move:$outcome", "outcome",
        "MATCH (m:Move {id: \$id}) SET m.outcome = CASE WHEN m.outcome = 'pending' THEN \$outcome ELSE m.outcome END, m.seen_by = 'phone' RETURN m.id AS id",
        buildJsonObject { put("id", move); put("outcome", outcome) }, now,
    ))
}

/** The visibility of an item as the phone's copy has it (a private item's title stays out of what is said to Gemini), `normal` when unknown. */
internal fun Memory.visibilityOf(id: String): String {
    val ws = currentWorkingSet() ?: return "normal"
    return ws.intentions.firstOrNull { it.aboutId == id }?.visibility ?: ws.list("deadlines").firstOrNull { it.str("id") == id }?.str("vis") ?: "normal"
}

/**
 * 30/3.2 and 40/4.2 The latest raise got [reaction]: the ledger learns it, and each item in it is counted ([Neglect]): an answer ends the item's count; no answer or a "not now" is one more miss. A heavy item's
 * "not now" is the person's "not today" (40/4.3): it is settled as [Reaction.NOT_TODAY], counted apart (never a miss), and its step is tried again in the next ask window.
 */
internal fun Memory.settleRaisedImpl(reaction: Reaction) {
    val ledger = settings.ledger()
    val items = ledger.latestPendingItems()
    val heavy = currentWorkingSet()?.heavyIds.orEmpty()
    val notToday = reaction == Reaction.DECLINED && items.any { HeavyAsk.isHeavy(it.item, heavy) }
    settings.saveLedger(if (notToday) ledger.settleLatestNotToday() else ledger.settleLatest(reaction))
    if (items.isEmpty()) return
    val day = jarvis.agent.clock.localDate(now)
    var n = settings.neglect()
    for (r in items.distinctBy { it.item }) {
        val vis = visibilityOf(r.item)
        n = when {
            reaction == Reaction.ANSWERED -> n.answered(listOf(r.item))
            notToday && HeavyAsk.isHeavy(r.item, heavy) -> n.notToday(r.item, r.title, now, day, vis)
            reaction == Reaction.IGNORED || reaction == Reaction.DECLINED -> n.miss(r.item, r.title, now, vis)
            else -> n
        }
    }
    settings.saveNeglect(n.prune(now))
    if (notToday) items.filter { HeavyAsk.isHeavy(it.item, heavy) }.distinctBy { it.item }.forEach { retryHeavy(it.item, it.title) }
}

/** 40/4.3 "Not today": the item's planned step moves to the next ask window on a later day (a `later` change, the phone's local scheduling; Gemini applies it or overrules it at Hand over). */
internal fun Memory.retryHeavy(id: String, title: String) {
    if (!wall) return
    val clock = jarvis.agent.clock
    val today = clock.localDate(now)
    val tomorrow = (clock.parseLocal("${today}T00:00") ?: now) + 86_400_000L
    val rules = wakeRules()
    val at = HeavyAsk.nextTry(
        AskWindows.nextOpen(tomorrow, effectiveAsks(), clock, settings.ledger(), id, title) { !rules.isQuiet(clock.hour(it)) },
        WakePlanner.nextDayAwake(now, rules, clock),
    )
    changes.add(PhoneChange(
        "heavy-later:$id:$today", now, ChangeKind.LATER, ChangeTarget(id, "planned", title, visibilityOf(id)),
        mapOf(PhoneChange.UNTIL to at.toString(), PhoneChange.ACTION to "check-in"), "they said today is not a good day to talk about it: asked again in the next ask window", "wake",
    ))
    recomputeView()
    schedulePhoneSend()
}

/**
 * 40/4.2 What counts for the neglect store without a talk ending: a quiet notification nobody answered for a day is one miss; a `later` the person gave an item, and a planned step that lapsed unraised
 * (counted where it is noticed, [recomputeView]), are one push back each. A `later` is counted once (its id is remembered) and only from the day this started, so the old log is not counted at once.
 */
internal fun Memory.housekeepNeglectImpl() {
    var n = settings.neglect()
    val (ledger, stale) = settings.ledger().settleStaleNotifications(now, STALE_NOTIFICATION_MS)
    if (stale.isNotEmpty()) {
        settings.saveLedger(ledger)
        stale.filter { it.origin.kind == SpeakPolicy.Kind.ITEM && it.origin.strikes }.distinctBy { it.item }.forEach { n = n.miss(it.item, it.title, it.at, visibilityOf(it.item)) }
    }
    val start = settings.neglectStart.takeIf { it > 0 } ?: now.also { settings.neglectStart = it }
    val seen = settings.postponedSeen()
    val fresh = changes.all().filter { it.kind == ChangeKind.LATER && it.id !in seen && it.at >= start && !it.id.startsWith("heavy-later:") && it.target.id != null && !it.target.isPhoneItem }
    if (fresh.isNotEmpty()) {
        settings.addPostponedSeen(fresh.map { it.id })
        fresh.forEach { n = n.postponed(it.target.id!!, it.target.title, it.at, it.target.visibility) }
    }
    if (stale.isNotEmpty() || fresh.isNotEmpty()) settings.saveNeglect(n.prune(now))
}

/**
 * A talk Jarvis started has ended. [userSpoke]: the person answered, which since 30/3.2 means an addressed turn (`LiveSession.lastTurnReplied`: a TV or a nearby voice does not count);
 * otherwise it was ignored, and the phone backs off. [declined]: they said "not now" (the voice ended the talk with that reason) and the item's cooldown grows.
 * The outcome goes on the talk's Move, what Jarvis knows is read again, and the next wake is re-planned from it.
 */
internal fun Memory.talkEndedImpl(userSpoke: Boolean, declined: Boolean = false) {
    settings.waitingRaised = emptySet()
    pendingWakeBurn = null
    activeAttentionItem = null
    val actionTaken = attentionActionTaken
    attentionActionTaken = false
    val log = settings.wakeLog()
    val attKey = log.pendingAttentionKey
    val attKindName = log.pendingAttentionKind
    settings.saveWakeLog(log.copy(ignoredInARow = if (userSpoke) 0 else log.ignoredInARow + 1, pendingTalkMove = null, waitTries = 0, pendingTalk = null, pendingTalkAt = 0, pendingTalkTag = null, pendingAttentionKey = null, pendingAttentionKind = null))
    if (attKey != null) {
        val kind = AttentionKind.entries.firstOrNull { it.name == attKindName } ?: AttentionKind.WINDOW_MISSING
        val cur = settings.attentionPacer()
        val updated = when {
            declined -> AttentionPacer.onIgnored(cur, attKey, kind, now)
            actionTaken -> AttentionPacer.onConverted(cur, attKey, now)
            userSpoke -> AttentionPacer.onEngagedWithoutAction(cur, attKey, kind, now)
            else -> AttentionPacer.onIgnored(cur, attKey, kind, now)
        }
        settings.saveAttentionPacer(updated)
        // 79/1.1 the pitch's ledger row is settled too. It is a `LOOK` row, so no item is counted as neglected: the pacer above owns its back-off.
        settleRaised(if (declined) Reaction.DECLINED else if (userSpoke) Reaction.ANSWERED else Reaction.IGNORED)
        JarvisLog.i("Attention", "talk ended for $attKey: converted=${!declined && actionTaken}, engagedNoWrite=${userSpoke && !declined && !actionTaken}")
    } else {
        // 30/3.2 the ledger learns how it went: an addressed answer ends the item's back-off; no answer lengthens it; "not now" ([declined]) lengthens it by two steps and the talk ended at their word.
        settleRaised(if (declined) Reaction.DECLINED else if (userSpoke) Reaction.ANSWERED else Reaction.IGNORED)
        log.pendingTalkMove?.let { recordTalkOutcome(it, if (userSpoke) "acted" else "ignored") }
        // 86/0.4 Record the raise on the phone (stays local for 14 days, never queued/sent to Neo4j).
        if (wall) log.pendingTalkAbout?.let { recordRaised(it, if (userSpoke) PhoneChange.ANSWERED else PhoneChange.IGNORED) }
    }
    JarvisLog.i("Wake", "talk ended: " + if (userSpoke) "answered" else "no answer")
    if (!userSpoke && attKey == null) log.pendingTalkAbout?.let { about ->
        scope.launch {
            try {
                followUpUnanswered(about)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Wake", "the follow-up of an unanswered reminder failed", e)
            }
        }
    }
    scope.launch {
        try {
            flushQueue()
            if (refreshWorkingSet() == null) planNextWake()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Wake", "after the talk", e)
        }
    }
}

/**
 * 57/1.2 Opening speech for a proactive wake ([WAKE_SOURCE]) or a timed reminder ([com.kbhatiya999.jarvis.core.agent.TimedReminders.SOURCE])
 * was interrupted mid-speech by Android audio focus (`AUDIOFOCUS_LOSS` / `AUDIOFOCUS_LOSS_TRANSIENT`) before the user addressed it.
 * Avoids recording `Reaction.IGNORED` / incrementing `ignoredInARow`, reverts prematurely burned delivery state, and routes through
 * [undelivered] / `offerTalk` fallback.
 */
internal fun Memory.talkInterruptedImpl(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak) {
    if (o.source == com.kbhatiya999.jarvis.core.agent.TimedReminders.SOURCE) {
        val timerId = o.tag?.removePrefix(com.kbhatiya999.jarvis.core.agent.TimedReminders.TAG_PREFIX)
        val reverted = timerId?.let { jarvis.agent.timedReminders.revertInterrupted(it) }
        if (reverted != null) {
            val item = reverted.aboutId ?: "timer:${reverted.id}"
            val key = ReminderIdentity.key(item, reverted.at).toString()
            val curLedger = settings.ledger()
            val kept = curLedger.rows.filterNot { it.origin == SpeakPolicy.Origin.TIMER && it.item == item && it.key == key }
            if (kept.size != curLedger.rows.size) settings.saveLedger(Ledger(kept))
        }
        when (cannotSpeakRule()) {
            com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_WAIT -> if (reverted != null) {
                jarvis.agent.schedule(com.kbhatiya999.jarvis.core.agent.TimedReminders.timerId(reverted.id), now + RETRY_MS)
            }
            com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_DROP -> {}
            else -> {
                jarvis.chats.note(Message.JARVIS, o.fallbackText)
                proactiveHost?.offerTalk(o.fallbackText, o.notifyText ?: o.fallbackText)
                    ?: jarvis.platform.notify(o.fallbackTitle, o.notifyText ?: o.fallbackText)
            }
        }
        JarvisLog.i("Wake", "timed reminder interrupted by audio focus: reverted SAID and fell back (${jarvis.active.ifCannotSpeak})")
        return
    }
    val burn = pendingWakeBurn
    pendingWakeBurn = null
    activeAttentionItem = null
    attentionActionTaken = false
    if (burn != null) {
        if (burn.morningBurned) {
            settings.morningDay = burn.prevMorningDay
            settings.morningPendingUntil = 0L
        }
        if (burn.bandEndBurned) settings.bandEndKey = burn.prevBandEndKey
        if (burn.talkAboutIds.isNotEmpty()) settings.removeTalkAbout(burn.talkAboutIds, burn.spokeAt)
        if (burn.raisedNowIds.isNotEmpty()) {
            changes.remove { it.id in burn.raisedNowIds }
            recomputeView()
        }
        if (burn.prevAttentionStore != null) {
            settings.saveAttentionPacer(burn.prevAttentionStore)
        }
        val curLog = settings.wakeLog()
        val updatedLog = curLog.copy(
            lastSpokeAt = if (curLog.lastSpokeAt == burn.spokeAt) burn.prevLastSpokeAt else curLog.lastSpokeAt,
            pendingAttentionKey = null,
            pendingAttentionKind = null,
        )
        if (updatedLog != curLog) settings.saveWakeLog(updatedLog)
    }
    JarvisLog.i("Wake", "wake speech interrupted by audio focus: routing via undelivered (${jarvis.active.ifCannotSpeak})")
    undelivered(o)
}

/** 76/8.1 What to do with a talk that cannot be spoken. In Stealth Mode "wait for a good moment" would never end, so it is a notification. */
private fun Memory.cannotSpeakRule() = jarvis.active.ifCannotSpeak.let {
    if (settings.stealthMode && it == com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_WAIT) com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_NOTIFY else it
}

/** Jarvis wanted to talk but could not (busy, locked, active mode off): offered as a notification it can be answered from, and tried once more later. */
internal fun Memory.undelivered(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak) {
    val log = settings.wakeLog()
    log.pendingTalkMove?.let { recordTalkOutcome(it, "unknown") }
    // 30/3.2 the ledger: a notification stays a raise (no answer yet), a talk that waits or is dropped was never raised (it counts for nothing).
    settings.saveLedger(settings.ledger().undelivered(notified = cannotSpeakRule() == com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_NOTIFY))
    // 86/2.1 ask first: an unprompted talk is always offered as a notification, so "wait for a good moment" would hide it
    val rule = cannotSpeakRule().let { if (proactiveHost?.asksFirst == true && it == com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_WAIT) com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_NOTIFY else it }
    when (rule) {
        // Wait for a good moment: nothing is shown, the talk is tried again every quarter hour, up to eight times (with the same words: no model is asked again).
        com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_WAIT -> {
            settings.saveWakeLog(log.copy(
                spokenToday = (log.spokenToday - 1).coerceAtLeast(0), pendingTalkMove = null,
                retryAt = if (log.waitTries < MAX_WAIT_TRIES) now + RETRY_MS else 0L, waitTries = log.waitTries + 1,
            ))
            // 79/2.1 the tries are over and nothing was shown: the step may be raised again.
            if (log.waitTries >= MAX_WAIT_TRIES) releaseWaitingRaised()
        }
        // Drop it: it is not shown and not tried again.
        com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_DROP -> {
            settings.waitingRaised = emptySet() // dropping is what they chose: the mark stays
            if (isMorningTalk(o)) { settings.morningDay = jarvis.agent.clock.localDate(now); settings.morningPendingUntil = 0L }
            markBandEndDelivered(o.tag)
            settings.saveWakeLog(log.copy(spokenToday = (log.spokenToday - 1).coerceAtLeast(0), pendingTalkMove = null, retryAt = 0, pendingTalkTag = null))
        }
        // A notification it can be answered from, and one more try later.
        else -> {
            settings.waitingRaised = emptySet() // shown as a notification: the mark stays
            jarvis.chats.note(Message.JARVIS, o.fallbackText)
            val openScreen = if (isMorningTalk(o)) com.kbhatiya999.jarvis.core.Screens.DAY_PLAN else null
            proactiveHost?.offerTalk(o.fallbackText, o.notifyText ?: o.fallbackText, openScreen) ?: jarvis.platform.notify(o.fallbackTitle, o.notifyText ?: o.fallbackText)
            if (isMorningTalk(o)) { settings.morningDay = jarvis.agent.clock.localDate(now); settings.morningPendingUntil = 0L }
            markBandEndDelivered(o.tag)
            // One more try later, with the same words; a retry that cannot speak either does not ask for another (the notification stays).
            settings.saveWakeLog(log.copy(
                spokenToday = (log.spokenToday - 1).coerceAtLeast(0),
                retryAt = if (log.waitTries == 0) now + RETRY_MS else 0L, waitTries = log.waitTries + 1,
                pendingTalkMove = null,
                pendingTalkTag = if (log.waitTries == 0) log.pendingTalkTag else null,
            ))
        }
    }
    planNextWake()
}

/** A reply typed into a notification: it runs like any request, and the answer comes back as a notification (or a hand-off to copy for Gemini). */
internal suspend fun Memory.replyFromNotificationImpl(text: String) {
    val words = text.trim()
    if (words.isEmpty()) return
    val tid = jarvis.chats.typedThread() // 22/3.2: a reply typed into a notification is a line of the typed chat
    jarvis.chats.add(tid, Message.USER, words)
    val log = settings.wakeLog()
    if (log.pendingTalkMove != null || log.retryAt > 0) settings.saveWakeLog(log.copy(ignoredInARow = 0, retryAt = 0))
    // 30/3.2 a reply typed into the notification is an answer to what it raised
    settleRaised(Reaction.ANSWERED)
    when (val a = ask(words, Source.NOTIFICATION, threadId = tid)) {
        is Answer.Replied -> proactiveHost?.answer(a.text)
        is Answer.HandOffCard -> proactiveHost?.offerHandOff(a.prompt)
        is Answer.Failed -> proactiveHost?.answer(a.message)
        is Answer.Deferred -> proactiveHost?.answer("Saved for when I can: ${a.reason}.")
        else -> {}
    }
}

/** A voice conversation ended: a minute later (unless another starts) the quick side keeps what memory should have from it. */
internal fun Memory.conversationEndedImpl() {
    digestJob?.cancel()
    digestJob = scope.launch {
        kotlinx.coroutines.delay(DIGEST_DELAY_MS)
        try {
            digest()
            recordTalks(force = true, hint = "voice")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "digest failed", e)
        }
    }
}

/**
 * What was said in Jarvis's chat that memory has not had yet (the voice model answered it alone): the quick side reads the transcript and
 * keeps what memory should hold. The lines are then marked as had, and old ones trimmed. Returns true when it ran.
 */
internal suspend fun Memory.digestImpl(): Boolean = runLock.withLock {
    val threads = jarvis.chats.undigestedThreads() // 22/4.4: per thread
    val talk = threads.flatMap { it.second }
    // 16/3.3: behind the wall a digest (a model writing memory from the chat) is off; the talk's Capture carries it to Gemini.
    if (wall || talk.none { it.fromUser } || !settings.neo4jConfigured || !settings.graphReady) return@withLock false
    val usable = usableProviders()
    val model = fallbackOrder(TaskClass.LIGHT, background = true).firstOrNull { it.provider in usable } ?: return@withLock false
    val transcript = threads.joinToString("\n\n") { (_, lines) -> lines.joinToString("\n") { (if (it.fromUser) "User: " else "Jarvis: ") + it.text.trim().take(600) } }.takeLast(DIGEST_MAX_CHARS)
    val r = try {
        runtime.run(
            request = SkillText.digest(transcript), model = model, nowLocal = jarvis.agent.clock.nowForPrompt(), maxCalls = QUICK_CALLS,
            allowPrivate = settings.allowPrivate(model.provider), onDecision = { jarvis.chats.note(Message.DECISION, it) },
            modelTimeoutMs = LIGHT_TIMEOUT_MS, kind = RunKind.QUICK, known = knownFor(model), profileOverride = profileFromWorkingSet(),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        noteFailed(model, e)
        JarvisLog.w("Memory", "digest not run: ${(e as? LlmException)?.brief ?: e.message}")
        return@withLock false
    }
    // Done either way (a digest that wanted the deep side leaves the raw words for it): it is never run twice on the same lines.
    for ((t, lines) in threads) jarvis.chats.markDigested(t.id, lines.map { it.uid }.toSet())
    jarvis.chats.prune(now)
    if (r.wrote) refreshWorkingSet()
    JarvisLog.i("Memory", "digested ${talk.size} line(s): " + if (r.wrote) "kept something" else "nothing to keep")
    true
}

/**
 * The phone noticed something (the screen, a call, Do Not Disturb): the graph's State slots follow, coarse and rate-limited, through the
 * queue. Both Jarvises read them; the raw signal never leaves the phone.
 */
internal fun Memory.senseChangedImpl(s: com.kbhatiya999.jarvis.core.memory.local.SenseSnapshot) {
    if (wall || !settings.neo4jConfigured || !settings.graphReady) return // 16/3.3
    val writes = com.kbhatiya999.jarvis.core.memory.local.SenseWriter.plan(s, settings.senseMarks(), now) { com.kbhatiya999.jarvis.core.memory.local.SaidWords.newId() }
    if (writes.isEmpty()) return
    writes.forEach { (slot, w) ->
        queue.add(w)
        settings.saveSenseMark(slot, com.kbhatiya999.jarvis.core.memory.local.SenseMark((w.params["value"] as? JsonPrimitive)?.contentOrNull, now))
    }
    JarvisLog.i("Memory", "sensed: ${writes.joinToString { it.first }}")
    scope.launch {
        try { flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) { JarvisLog.w("Memory", "sense not sent", e) }
    }
}

/** "Look around now" (to try it, or when the person wants Jarvis's take): the wake runs through the real alarm in a few seconds. */
internal fun Memory.lookAroundNowImpl() {
    jarvis.agent.schedule(WakeFeature.TIMER, now + 5_000, WakePlan(now + 5_000, WakeReason.FLOOR).payload())
    nextWake.value = WakePlan(now + 5_000, WakeReason.FLOOR)
}

/**
 * Pauses Jarvis's speaking up on its own: for an hour, until 6 pm (tomorrow's if it is past), or until 7 am tomorrow. The same "quiet until" the model can set when
 * you ask for quiet; "Speak up again" lifts it. Returns when it ends.
 */
internal fun Memory.quietForImpl(q: QuietFor): Long {
    val clock = jarvis.agent.clock
    fun at(hour: Int, dayOffset: Int): Long? =
        clock.parseLocal("${clock.localDate(now + dayOffset * 86_400_000L)}T${hour.toString().padStart(2, '0')}:00")
    val until = when (q) {
        QuietFor.HOUR -> now + 3_600_000L
        QuietFor.EVENING -> at(18, 0)?.takeIf { it > now + 60_000L } ?: at(18, 1) ?: (now + 3_600_000L)
        QuietFor.TOMORROW -> at(7, 1) ?: (now + 12 * 3_600_000L)
    }
    settings.quietUntil = until
    planNextWake()
    return until
}

/** The person lifted a quiet they asked for. */
internal fun Memory.clearQuietImpl() {
    settings.quietUntil = 0L
    planNextWake()
}

/** "Hand the unsorted to Gemini": copies a plain request for the deep side to sort what was captured, and opens Gemini. */
internal fun Memory.sortInGeminiImpl(open: Boolean = true): String {
    val added = queueOnce(SORT_REQUEST, "deep: sorting what was captured") // 38/4.1 a second tap does not add it again
    return if (open) copyWaiting(interactive = true) else if (added) "Queued." else ALREADY_QUEUED // 36/1.3
}

/** After a spoken request went to the Gemini app: look again in a while, and tell the person what changed. */
internal fun Memory.scheduleFollowUpImpl() {
    settings.saveWakeLog(settings.wakeLog().copy(followUpAt = now + FOLLOW_UP_MS))
    planNextWake()
}
