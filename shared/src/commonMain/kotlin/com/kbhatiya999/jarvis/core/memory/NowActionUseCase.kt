package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Memory.EditsMade
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.agent.Agent
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.Memory.EditNowResult
import com.kbhatiya999.jarvis.domain.HardRules
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.neo4j.toDomainPatch
import com.kbhatiya999.jarvis.domain.CommandResult
import com.kbhatiya999.jarvis.domain.ItemMatch
import com.kbhatiya999.jarvis.domain.MatchCandidate
import com.kbhatiya999.jarvis.domain.MatchResult
import com.kbhatiya999.jarvis.domain.PendingFinder
import com.kbhatiya999.jarvis.domain.PlanningCommandPort
import com.kbhatiya999.jarvis.domain.TierACommandPort
import dev.freellm.ToolCall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 133/1.1 The Now screen and unified voice/text action helpers (`nowState`, `blockItem`, rapid capture,
 * voice candidate resolution and GTD actions, `setHorizon`, planning candidates, `startPlanWeek`, `handOffPlan`).
 * Extracted from the first half of `NowActionOps.kt` with explicit dependencies (no reference back to [Memory]).
 */
internal class NowActionUseCase(
    private val settings: MemorySettings,
    private val agent: Agent,
    private val changes: PhoneChangeLog,
    private val captures: CaptureWriter,
    private val tierACommands: TierACommandPort,
    private val planningCommands: PlanningCommandPort,
    private val blockedNowIds: Watchable<Set<String>>,
    private val runLock: Mutex,
    private val scope: () -> CoroutineScope,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val wall: () -> Boolean,
    private val handOffHost: () -> HandOffHost?,
    private val currentWorkingSet: () -> WorkingSet?,
    private val catalogueItems: () -> List<CatalogueEntry>,
    private val projectedCatalogue: () -> List<CatalogueEntry>,
    private val effectiveAnchors: () -> List<Basics.Anchor>,
    private val dayStart: () -> Long?,
    private val dayInput: () -> LivingDay.Input?,
    private val dayPlan: () -> LivingDay.Plan?,
    private val resolvedBands: () -> List<LivingDay.BandWindow>,
    private val todaySlots: (WorkingSet?) -> List<RoutineSchedule.Slot>,
    private val hhmmOf: (Long) -> String,
    private val readyCards: () -> List<ReadyChecks.Source>,
    private val itemDepends: (String) -> String?,
    private val staleUndatedNudges: () -> List<CatalogueEntry>,
    private val futureLog: () -> List<CatalogueEntry>,
    private val lookaheadPlan: (Int) -> Lookahead.Plan?,
    private val reviewsVisible: () -> List<Reviews.Due>,
    private val reviewPack: (Reviews.Due) -> List<String>,
    private val startReview: (Reviews.Due, (String) -> Unit) -> Unit,
    private val paraTree: () -> ParaTree.Tree,
    private val weeklyReviewSteps: () -> List<WeeklyReviewPack.Step>,
    private val dayName: (RoutineSchedule.Day) -> String,
    private val recordActed: (String, String) -> Unit,
    private val capture: suspend (text: String, source: Source, idWhenQueued: Boolean) -> String?,
    private val recordCapture: (Talk, ChangeKind, String, ChangeTarget, String, Map<String, String>) -> Unit,
    private val addToTray: (text: String, source: Source, why: String, saved: List<String>, captured: String?) -> Unit,
    private val queueOnce: (String, String) -> Boolean,
    private val askGeminiNowAsync: (text: String, threadId: String?, open: Boolean, done: (String) -> Unit) -> Unit,
    private val handOffBacklog: suspend (target: GeminiTarget, interactive: Boolean, copyOnly: Boolean, autoReturn: Boolean) -> String,
    private val applyCalls: suspend (List<ToolCall>, List<Candidate>, String, Source, WorkingSet?) -> EditsMade,
    private val patchWs: ((WorkingSet) -> WorkingSet) -> Unit,
    private val patchCatalogue: ((List<CatalogueEntry>) -> List<CatalogueEntry>) -> Unit,
    private val recomputeView: () -> Unit,
    private val planNextWake: () -> Unit,
    private val schedulePhoneSend: () -> Unit,
    private val platformNowMillis: () -> Long,
    private val showChoices: (VoiceChoices) -> Unit = {},
    private val addToShoppingChecklist: suspend (String?, List<String>, Source) -> String = { _, _, _ -> "" },
    private val readShoppingChecklist: suspend (String?) -> String = { "" },
) {
    private fun toolCall(name: String, vararg args: Pair<String, String>): ToolCall =
        ToolCall("tap", name, JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v) }))

    /** Builds the 3-block `Now` state purely from the phone's cached WorkingSet + LivingDay + Readiness. */
    fun nowState(gtdFilter: GtdContext = GtdContext.ALL): NowPicker.State {
        val ws = currentWorkingSet()
        val c = clock()
        val t = now()
        val dayStr = c.localDate(t)
        val startOfDayMs = c.parseLocal("${dayStr}T00:00") ?: 0L
        val slots = ws?.let { RoutineSchedule.slots(it, dayStr, startOfDayMs, c::localDate, effectiveAnchors(), settings.freeFromHour, settings.sleepHours) }.orEmpty()
        val slotById = slots.associateBy { it.routineId }
        val sameDay = ws != null && c.localDate(ws.readAt) == dayStr
        val routines = ws?.let {
            (it.routines + it.ruleRoutines)
                .distinctBy { r -> r.id }
                .filter { r -> r.id in slotById.keys }
                .map { r -> if (sameDay) r else r.copy(reported = slotById[r.id]?.reported) }
        }.orEmpty()
        val input = dayInput()
        val plan = input?.let { LivingDay.build(it) }
        val nowMin = input?.nowMin ?: ((t - startOfDayMs) / 60_000L).toInt().coerceIn(0, 1439)
        val catById = projectedCatalogue().associateBy { it.id }
        val momentHiddenIds = ws?.deadlines.orEmpty()
            .filterNot { d -> com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate.checkDeadline(d, catById[d.id], c, t).showOnCard }
            .mapTo(HashSet()) { it.id }
        val built = NowPicker.build(plan, nowMin, readyCards(), ws, routines, gtdFilter, blockedNowIds.value + momentHiddenIds, itemDepends, t, c::describe)
        val totalOverdue = maxOf(built.overdueNudgesCount, staleUndatedNudges().size)
        return if (totalOverdue != built.overdueNudgesCount) built.copy(overdueNudgesCount = totalOverdue) else built
    }

    /** Logs an Obstacle + BLOCKS edge for [id] and hides it on `Now` so the next unblocked action appears immediately. */
    fun blockItem(id: String, title: String, blocker: String, done: (String) -> Unit = {}) {
        val what = blocker.trim().ifEmpty { "blocked" }
        blockedNowIds.value = blockedNowIds.value + id
        scope().launch {
            val msg = "Blocked on “$title” (id $id): create Obstacle \"$what\" and link (Obstacle)-[:BLOCKS]->(w)."
            if (!wall() && settings.neo4jConfigured && settings.graphReady) {
                val tz = currentWorkingSet()?.tz ?: clock().zoneName()
                if (planningCommands.recordBlocker(id, what, tz)) {
                    done("Noted blocker for “$title”: “$what”.")
                    return@launch
                }
            }
            val capId = capture(msg, Source.TEXT, true)
            changes.add(PhoneChange(SaidWords.newId(), now(), ChangeKind.NOTE, ChangeTarget(id, "obstacle", title), mapOf(PhoneChange.TEXT to what, PhoneChange.OP to "block"), "blocker: $what", "now"))
            addToTray(msg, Source.TEXT, "blocker: $what", listOf("captured as Obstacle + BLOCKS for Gemini"), capId)
            recomputeView()
            schedulePhoneSend()
            done("Marked “$title” as blocked (“$what”) on your phone, not filed yet.")
        }
    }

    /** 144/2.1, T20: A blocker said aloud: a missing or ambiguous name changes nothing and asks "which one?". */
    fun voiceBlock(itemQuery: String, blocker: String, failed: (String) -> Unit, done: (String) -> Unit) {
        when (val m = matchVoiceCandidates(itemQuery)) {
            is MatchResult.Exact -> blockItem(m.value.id, m.value.title, blocker, done)
            is MatchResult.Ambiguous -> failed(askWhichOne(itemQuery, m.options, m.totalMatches, "block \"$itemQuery\": $blocker"))
            MatchResult.None -> failed("I could not find “$itemQuery” in memory, so nothing was marked. Say the item's full title or capture it first.")
        }
    }

    /** <1s Rapid Capture directly into Capture / PhoneChange without waiting for consult_mind. */
    fun quickCaptureAsync(text: String, source: Source = Source.VOICE, failed: ((String) -> Unit)? = null, done: (String) -> Unit) {
        val clean = text.trim()
        if (clean.isEmpty()) return (failed ?: done)("I didn’t catch that, so nothing was saved.")
        // T55: Route spoken/typed shopping lists, readbacks, and family requests cleanly without new tool slots.
        ShoppingList.detect(clean)?.let { intent ->
            when (intent) {
                is ShoppingList.Intent.AddItems -> {
                    scope().launch {
                        val reply = addToShoppingChecklist(intent.listHint, intent.items, source)
                        if (reply.isNotBlank()) done(reply)
                        else {
                            val id = capture(clean, source, true)
                            addToTray(clean, source, "captured", listOf("quick capture"), id)
                            done("Kept on your phone, waiting to be filed: “${clean.take(80)}”.")
                        }
                    }
                    return
                }
                is ShoppingList.Intent.ReadList -> {
                    scope().launch { done(readShoppingChecklist(intent.listHint)) }
                    return
                }
                is ShoppingList.Intent.FamilyRequest -> {
                    voiceWaitingFor(intent.text, intent.person, null, done)
                    return
                }
            }
        }
        scope().launch {
            val id = capture(clean, source, true)
            addToTray(clean, source, "captured", listOf("quick capture"), id)
            done("Kept on your phone, waiting to be filed: “${clean.take(80)}”.")
        }
    }

    private fun voiceCandidates(): List<Candidate> {
        val ws = currentWorkingSet()
        return EditCandidates.build(ws, emptyList(), privateAllowed = true, justRaised = settings.wakeLog().raisedAbout)
    }

    private fun askWhichOne(query: String, options: List<MatchCandidate<Candidate>>, totalMatches: Int, keptWords: String): String {
        val capped = options.take(ItemMatch.MAX_CHOICES)
        val shown = capped.map { it.title }
        val values = capped.map { it.code?.takeIf { c -> c.isNotBlank() } ?: it.id }
        addToTray(keptWords, Source.VOICE, "waiting for which one", listOf("nothing changed; words kept"), null)
        showChoices(
            VoiceChoices(
                question = ItemMatch.question(query),
                options = shown,
                recommended = -1,
                why = "No change yet. Pick one, tap None, or type it.",
                allowNone = true,
                allowType = true,
                expiresAtMs = platformNowMillis() + ItemMatch.DEFAULT_EXPIRE_MS,
                keptWords = keptWords,
                optionValues = values,
            ),
        )
        return ItemMatch.errorReply(query, shown, totalMatches)
    }

    private fun Candidate.toMatchCandidate(): MatchCandidate<Candidate> =
        MatchCandidate(id = id, title = title, code = code, altCodes = altCodes, value = this)

    private fun matchVoiceCandidates(query: String): MatchResult<Candidate> {
        val q = query.trim()
        if (q.isEmpty()) return MatchResult.None
        val all = voiceCandidates()
        val parsedCode = WantCode.parse(q)
        val cat = projectedCatalogue().filter { !it.archived }
        val catCandidates = cat.map {
            Candidate(it.id, ParaTree.kindOf(it).lowercase(), it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = it.dueKind, nudgeMs = it.nudgeMs, code = it.code, altCodes = it.altCodes).toMatchCandidate()
        }
        val allMatch = all.map { it.toMatchCandidate() }
        if (parsedCode != null) {
            val ws = currentWorkingSet()
            val codePool = buildList {
                addAll(all)
                ws?.deadlines.orEmpty().forEach {
                    add(Candidate(it.id, "deadline", it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = if (it.hard) "hard" else if (it.dueMs != null) "soft" else null, nudgeMs = it.nextNudgeMs, code = it.code, altCodes = it.altCodes))
                }
                ws?.routines.orEmpty().forEach {
                    add(Candidate(it.id, "routine", it.title, null, it.visibility, code = it.code, altCodes = it.altCodes))
                }
                ws?.appointments.orEmpty().forEach {
                    it.id?.let { id ->
                        add(Candidate(id, "appointment", it.title, it.atMs, it.visibility, dueMs = it.atMs, dueKind = "hard", code = it.code, altCodes = it.altCodes))
                    }
                }
                ws?.waitingFor.orEmpty().forEach {
                    add(Candidate(it.id, "waiting", it.title, it.wakeMs, it.visibility, code = it.code, altCodes = it.altCodes))
                }
                addAll(catCandidates.map { it.value })
            }
            val codeMatch = ItemMatch.match(q, codePool.map { it.toMatchCandidate() }, parsedCode = parsedCode)
            if (codeMatch !is MatchResult.None) return codeMatch
        }
        // T20 review #52: match working set and catalogue together so a single working-set hit
        // never hides a same-named item in the catalogue.
        return ItemMatch.match(q, allMatch + catCandidates)
    }

    fun resolveVoiceCandidate(query: String): Candidate? =
        (matchVoiceCandidates(query) as? MatchResult.Exact)?.value

    /** Unified voice execution of mark / working_on_it through the exact same EditWrites/PhoneEdits sink as text chat. */
    fun voiceMark(itemQuery: String, outcome: String, what: String = "", failed: ((String) -> Unit)? = null, done: (String) -> Unit) {
        val fail = failed ?: done
        val norm = outcome.trim().lowercase()
        val c = when (val m = matchVoiceCandidates(itemQuery)) {
            is MatchResult.Exact -> m.value
            is MatchResult.Ambiguous -> return fail(askWhichOne(itemQuery, m.options, m.totalMatches, "mark \"$itemQuery\" $norm"))
            MatchResult.None -> return fail("I could not find “$itemQuery” in memory. Say the item's full title or capture it first.")
        }
        scope().launch {
            val res = if (norm == "working" || norm == "working_on_it") {
                val calls = listOf(toolCall(EditTools.WORKING, "id" to c.id, "note" to what.ifBlank { "working on it" }))
                val made = runLock.withLock { applyCalls(calls, listOf(c), "", Source.VOICE, currentWorkingSet()) }
                EditNowResult(made.wrote, made.lines.joinToString(" "))
            } else {
                val targetKind = if (what.trim().equals("reminder", ignoreCase = true)) "reminder" else "task"
                val calls = listOf(toolCall(EditTools.MARK, "id" to c.id, "outcome" to norm, "note" to "$norm by voice", "what" to targetKind))
                val made = runLock.withLock { applyCalls(calls, listOf(c), "", Source.VOICE, currentWorkingSet()) }
                EditNowResult(made.wrote, made.lines.joinToString(" "))
            }
            if (res.ok && norm == "done") recordActed(c.id, c.title)
            if (res.ok) done(res.text) else fail(res.text)
        }
    }

    /** Unified voice reminder backed by :Want.next_nudge_at / PhoneChange + exact OS alarm delivery. */
    fun voiceRemind(text: String, atLocal: String, aboutQuery: String? = null, dueKind: String? = null, failed: ((String) -> Unit)? = null, done: (String) -> Unit) {
        val fail = failed ?: done
        val clean = text.trim()
        if (clean.isEmpty()) return fail("What should I remind you about?")
        val about = if (aboutQuery.isNullOrBlank()) null else when (val m = matchVoiceCandidates(aboutQuery)) {
            is MatchResult.Exact -> m.value
            is MatchResult.Ambiguous -> return fail(askWhichOne(aboutQuery, m.options, m.totalMatches, "remind \"$clean\" about \"$aboutQuery\" at $atLocal"))
            MatchResult.None -> null
        }
        val args = buildList {
            add("text" to clean)
            add("at" to atLocal.trim())
            if (about != null) add("about" to about.id)
            if (!dueKind.isNullOrBlank()) add("due_kind" to dueKind.trim().lowercase())
            else if (ReminderFollowUp.isReadyByText(clean)) add("due_kind" to "hard")
        }.toTypedArray()
        scope().launch {
            val made = runLock.withLock {
                applyCalls(listOf(toolCall(EditTools.REMIND, *args)), listOfNotNull(about), clean, Source.VOICE, currentWorkingSet())
            }
            if (made.wrote) done(made.lines.joinToString(" ")) else fail(made.lines.joinToString(" "))
        }
    }

    /** Unified voice deferral / postpone on :Want.next_nudge_at / PhoneChange. */
    fun voicePostpone(itemQuery: String, untilLocal: String, reason: String? = null, failed: ((String) -> Unit)? = null, done: (String) -> Unit) {
        val fail = failed ?: done
        val c = when (val m = matchVoiceCandidates(itemQuery)) {
            is MatchResult.Exact -> m.value
            is MatchResult.Ambiguous -> return fail(askWhichOne(itemQuery, m.options, m.totalMatches, "postpone \"$itemQuery\" until $untilLocal"))
            MatchResult.None -> return fail("I could not find “$itemQuery” to move. Which item did you mean?")
        }
        scope().launch {
            val made = runLock.withLock {
                applyCalls(
                    listOf(toolCall(EditTools.POSTPONE, "id" to c.id, "until" to untilLocal.trim(), "reason" to (reason?.trim().orEmpty().ifEmpty { "moved by voice" }))),
                    listOf(c),
                    "",
                    Source.VOICE,
                    currentWorkingSet(),
                )
            }
            if (made.wrote) done(made.lines.joinToString(" ")) else fail(made.lines.joinToString(" "))
        }
    }

    /** Unified voice cancel reminder on :Want / PhoneChange. */
    fun voiceCancelReminder(itemQuery: String, failed: ((String) -> Unit)? = null, done: (String) -> Unit) {
        val fail = failed ?: done
        val c = when (val m = matchVoiceCandidates(itemQuery)) {
            is MatchResult.Exact -> m.value
            is MatchResult.Ambiguous -> return fail(askWhichOne(itemQuery, m.options, m.totalMatches, "cancel reminder for \"$itemQuery\""))
            MatchResult.None -> return fail("I could not find “$itemQuery” to cancel its reminder.")
        }
        scope().launch {
            val made = runLock.withLock {
                applyCalls(listOf(toolCall(EditTools.CANCEL_TALK, "id" to c.id)), listOf(c), "", Source.VOICE, currentWorkingSet())
            }
            if (made.wrote) done(made.lines.joinToString(" ")) else fail(made.lines.joinToString(" "))
        }
    }

    /** T29: "What's pending?" selector over [NowPicker] rules. */
    fun pendingResult(): PendingFinder.Result {
        val ws = currentWorkingSet()
        val c = clock()
        val t = now()
        val dayMode = ws?.activeDayMode(t) ?: DayMode.defaultForIsoDow(c.dayOfWeek(t))
        return PendingQuery.find(
            ws = ws,
            catalogue = projectedCatalogue(),
            hiddenIds = blockedNowIds.value,
            clock = c,
            nowMs = t,
            dayMode = dayMode,
        )
    }

    /** T29: Plain-word formatted pending answer (no counts; speech respects PrivacyPolicy). */
    fun pendingAnswer(
        showRest: Boolean = false,
        forSpeech: Boolean = false,
        headphones: Boolean = false,
    ): PendingFinder.FormattedAnswer = PendingFinder.format(
        result = pendingResult(),
        showRest = showRest,
        forSpeech = forSpeech,
        headphones = headphones,
    )

    /** Context-filtered GTD Next Actions text for Live Voice. */
    fun nextActionsText(context: String?): String {
        val key = context?.trim()?.lowercase()?.removePrefix("@")
        if (key == "pending") return pendingAnswer(showRest = false, forSpeech = true).text
        if (key == "pending_rest" || key == "rest") return pendingAnswer(showRest = true, forSpeech = true).text
        val ctx = when (key) {
            "desk" -> GtdContext.DESK
            "home" -> GtdContext.HOME
            "calls", "call" -> GtdContext.CALLS
            "errands", "errand" -> GtdContext.ERRANDS
            "anywhere" -> GtdContext.ANYWHERE
            else -> GtdContext.ALL
        }
        val state = nowState(ctx)
        val picks = listOfNotNull(state.primary) + state.alternates
        val shopLine = if (ctx == GtdContext.ERRANDS) {
            ShoppingList.findChecklist(projectedCatalogue(), "shopping")?.let { entry ->
                ChecklistLines.formatOpen(entry.title, entry.body)
            }
        } else null
        if (picks.isEmpty()) return shopLine ?: state.clearLine
        val header = if (ctx == GtdContext.ALL) "Top next actions:" else "Next actions for ${ctx.label}:"
        val base = header + " " + picks.joinToString("; ") { p -> p.title + (p.tip?.let { " ($it)" } ?: "") }
        return if (shopLine != null) "$base $shopLine" else base
    }

    /** Reads or records a GTD Waiting For / owed item by voice, reusing `WAIT_FOR` with optional `wake_at` follow-up. */
    fun voiceWaitingFor(addText: String?, person: String?, followUp: String? = null, done: (String) -> Unit) {
        val text = addText?.trim().orEmpty()
        val c = clock()
        if (text.isEmpty()) {
            val wf = currentWorkingSet()?.waitingFor.orEmpty()
            return done(
                if (wf.isEmpty()) "Nothing is in Waiting For right now."
                else "Waiting for: " + wf.take(8).joinToString("; ") { w ->
                    val on = w.person?.let { " (on $it)" } ?: w.waitingOn.takeIf { it.isNotBlank() }?.let { " (on $it)" }.orEmpty()
                    val wake = w.wakeMs?.let { ", follow up ${c.describe(it)}" }.orEmpty()
                    w.title + on + wake
                },
            )
        }
        val cleanPerson = person?.trim()?.takeIf { it.isNotEmpty() }
        val waitingOn = cleanPerson ?: "someone"
        val cleanFollowUp = followUp?.trim()?.takeIf { it.isNotEmpty() }
        val t0 = now()
        val wakeMs: Long? = cleanFollowUp?.let { raw ->
            val today = RoutineSchedule.Day.parse(c.localDate(t0)) ?: return@let null
            val said = DateWords.read(raw, today) ?: return@let null
            val date = said.day?.toString() ?: c.localDate(t0)
            val dayStart = c.parseLocal("${date}T00:00") ?: return@let null
            val minute = said.minute ?: (9 * 60)
            (dayStart + minute * 60_000L).takeIf { it > t0 }
        }
        val whoLabel = cleanPerson?.let { " (waiting on $it)" }.orEmpty()
        val whenLabel = wakeMs?.let { " · follow up ${c.describe(it)}" }.orEmpty()
        val msg = "Waiting for: $text$whoLabel$whenLabel"
        scope().launch {
            val capId = capture(msg, Source.VOICE, true)
            val targetId = "wait:${SaidWords.newId()}"
            val values = buildMap {
                put(PhoneChange.OP, ReorgRequest.Op.WAIT_FOR.wire)
                put(PhoneChange.TO, waitingOn)
                put(PhoneChange.TEXT, text.take(200))
                wakeMs?.let { put(PhoneChange.UNTIL, it.toString()) }
            }
            changes.add(
                PhoneChange(
                    id = SaidWords.newId(),
                    at = t0,
                    kind = ChangeKind.REORG,
                    target = ChangeTarget(targetId, "Task", text.take(120)),
                    values = values,
                    why = msg,
                    source = "voice",
                    capture = capId,
                    // 145/13.1 a made-up id: Gemini files it from the tray, so this row stays on the phone
                    transport = Transport.LOCAL,
                ),
            )
            addToTray(msg, Source.VOICE, "waiting for", listOfNotNull("queued for GTD waiting_for", wakeMs?.let { "follow up ${c.describe(it)}" }), capId)
            recomputeView()
            planNextWake()
            val wakeSpoken = wakeMs?.let { ", follow up ${c.describe(it)}" }.orEmpty()
            val dropped = if (cleanFollowUp != null && wakeMs == null) " I could not use '$cleanFollowUp' as a follow-up date, so it has none." else ""
            done("Added to Waiting For: $text$whoLabel$wakeSpoken.$dropped")
        }
    }

    /** Reads or queues a BuJo Future Log (Someday / Maybe) entry by voice. */
    fun voiceFutureLog(text: String?, done: (String) -> Unit) {
        val clean = text?.trim().orEmpty()
        if (clean.isEmpty()) {
            val items = futureLog()
            return done(if (items.isEmpty()) "Future log is empty." else "Future log: " + items.take(10).joinToString("; ") { it.title })
        }
        val msg = "Put in Future log (horizon 'future', no date): $clean"
        scope().launch {
            val id = capture(msg, Source.VOICE, true)
            changes.add(
                PhoneChange(
                    SaidWords.newId(),
                    now(),
                    ChangeKind.NOTE,
                    ChangeTarget(null, "future_log", clean.take(120)),
                    mapOf(PhoneChange.TEXT to msg),
                    msg,
                    "voice",
                    transport = Transport.LOCAL,
                ),
            )
            addToTray(msg, Source.VOICE, "future log", listOf("parked without fake dates"), id)
            recomputeView()
            done("Kept in Someday / Maybe on your phone: “${clean.take(80)}”.")
        }
    }

    /** Summarizes current anchor window and open prerequisites for Live Voice. */
    fun voiceReadiness(): String {
        val state = nowState()
        val p = state.anchors.prereq?.label?.let { " Open prerequisite: $it." }.orEmpty()
        val r = if (state.routines.openCount > 0) " ${state.routines.openCount} routine(s) left today." else ""
        return state.anchors.line + p + r
    }

    private fun matchPlanningCandidates(query: String): MatchResult<Candidate> {
        val q = query.trim()
        if (q.isEmpty()) return MatchResult.None
        val vc = voiceCandidates()
        val ws = currentWorkingSet()
        val cat = projectedCatalogue().filter { !it.archived }
        val dl = ws?.deadlines.orEmpty().map {
            Candidate(it.id, "deadline", it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = if (it.hard) "hard" else if (it.dueMs != null) "soft" else null, nudgeMs = it.nextNudgeMs, code = it.code, altCodes = it.altCodes)
        }
        val routines = ws?.routines.orEmpty().map {
            Candidate(it.id, "routine", it.title, null, it.visibility, code = it.code, altCodes = it.altCodes)
        }
        val catCands = cat.map {
            Candidate(it.id, ParaTree.kindOf(it).lowercase(), it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = it.dueKind, nudgeMs = it.nudgeMs, code = it.code, altCodes = it.altCodes)
        }
        val pool = (vc + dl + routines + catCands).map { it.toMatchCandidate() }
        return ItemMatch.match(q, pool, parsedCode = WantCode.parse(q))
    }

    fun resolvePlanningCandidate(query: String): Candidate? =
        (matchPlanningCandidates(query) as? MatchResult.Exact)?.value

    /**
     * 42/2.2 Moves [itemQueryOrId] to [horizon] (`today | week | month | future`) and optional approximate time [band] (`morning | afternoon | evening | night`).
     * Uses `ChangeKind.REORG` (`op = "set_horizon"`) on Skill v19+ (`Contract.F_DAY_PLAN`), and downgrades gracefully on Skill v18 to `ChangeKind.NOTE` + `Capture` so `Overlay` still updates immediately.
     */
    suspend fun setHorizon(itemQueryOrId: String, horizon: String, band: String? = null, source: Source = Source.TEXT): EditNowResult = runLock.withLock {
        val toHorizon = horizon.trim().lowercase()
        if (toHorizon !in setOf("today", "week", "month", "future")) {
            return@withLock EditNowResult(false, "Horizon must be today, week, month, or future.")
        }
        val rawBand = band?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val parsedBand = if (rawBand != null) {
            LivingDay.TimeBand.parse(rawBand) ?: return@withLock EditNowResult(false, "Time band must be morning, afternoon, evening, or night.")
        } else null
        val effectiveBand = if (toHorizon == "future") null else parsedBand
        val candidate = when (val m = matchPlanningCandidates(itemQueryOrId)) {
            is MatchResult.Exact -> m.value
            is MatchResult.Ambiguous -> return@withLock EditNowResult(false, askWhichOne(itemQueryOrId, m.options, m.totalMatches, "move \"$itemQueryOrId\" to $toHorizon"))
            MatchResult.None -> return@withLock EditNowResult(false, "I could not find “$itemQueryOrId” in memory.")
        }
        if (!wall() && (!settings.neo4jConfigured || !settings.graphReady)) {
            return@withLock EditNowResult(false, "Your memory is not connected, so nothing was changed.")
        }
        val c = clock()
        val t = now()
        val ws = currentWorkingSet()
        val catEntry = catalogueItems().firstOrNull { it.id == candidate.id }
        val dlEntry = ws?.deadlines.orEmpty().firstOrNull { it.id == candidate.id }
        val dayStartMs = dayStart()
        val isoDow = RoutineSchedule.Day.parse(c.localDate(t))?.isoDow ?: 1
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
            bandEndMs <= t -> bandStartMs
            else -> maxOf(bandStartMs, t + 60_000L).coerceAtMost(bandEndMs)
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
            c::describe,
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
        if (wall() && effectiveBand == null && writeHorizonDirect(candidate.id, candidate.title, catEntry, toHorizon, why, sourceLabel)) {
            val synth = PhoneChange(changeId, t, ChangeKind.REORG, target, values, why, sourceLabel)
            val snap = catalogueItems()
            patchWs { cur ->
                Overlay.apply(cur, listOf(synth), t, snap, c::localDate).view
            }
            patchCatalogue { cur -> Overlay.projectCatalogue(cur, listOf(synth), t) }
            if (toHorizon == "future") agent.timedReminders.cancelForAbout(candidate.id)
            recomputeView()
            planNextWake()
            return@withLock EditNowResult(true, "Moved “${candidate.title}” to $toHorizon.")
        }

        if (!wall()) {
            planningCommands.moveHorizonWithBand(
                itemId = candidate.id,
                toHorizon = toHorizon,
                band = effectiveBand?.wire,
                atMs = atMs,
                bandEndMs = bandEndMs,
                why = why,
                nowMs = t,
            )
            val synth = PhoneChange(changeId, t, ChangeKind.REORG, target, values, why, sourceLabel)
            val snap = catalogueItems()
            patchWs { cur ->
                Overlay.apply(cur, listOf(synth), t, snap, c::localDate).view
            }
            patchCatalogue { cur ->
                Overlay.projectCatalogue(cur, listOf(synth), t)
            }
        } else if (Contract.supports(ws?.handshake, Contract.F_DAY_PLAN)) {
            changes.add(PhoneChange(changeId, t, ChangeKind.REORG, target, values, why, sourceLabel))
        } else {
            val captureSentence = preview.request
            val talk = Talk(t).apply {
                where = sourceLabel
                proposals = listOf(preview.proposal)
                endTurn(t, captureSentence, "")
            }
            recordCapture(talk, ChangeKind.NOTE, sourceLabel, target, captureSentence, values)
            capture(captureSentence, source, true)
            val cap = Inbox.of(talk, t)
            if (cap != null) {
                if (settings.neo4jConfigured && settings.graphReady) captures.add(cap)
                addToTray(captureSentence, source, why, listOf("horizon change for Gemini v18"), cap.id)
            }
        }

        if (toHorizon == "future") {
            agent.timedReminders.cancelForAbout(candidate.id)
        } else if (atMs != null && atMs > t) {
            agent.timedReminders.armForStep("${candidate.title} (${effectiveBand?.wire ?: toHorizon})", atMs, "phone:$changeId", candidate.id)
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
    private suspend fun writeHorizonDirect(
        itemId: String,
        title: String,
        entry: CatalogueEntry?,
        horizon: String,
        why: String,
        source: String,
    ): Boolean {
        if (entry == null || !settings.neo4jConfigured || !settings.graphReady) return false
        if (changes.all().any { it.waiting && it.kind == ChangeKind.REORG && it.target.id == itemId }) return false
        val spec = DirectKnob.Spec(summary = why, newHorizon = horizon)
        if (!TieredWall.canApplyDirectNode(itemId, spec, entry)) return false
        val t0 = now()
        return when (
            val res = tierACommands.updateItemFields(
                changeId = "tier-a:horizon:$itemId:$t0",
                itemId = itemId,
                title = title,
                targetKind = ParaTree.kindOf(entry),
                visibility = entry.visibility,
                source = source,
                why = why,
                patch = spec.toDomainPatch(),
                nowMs = t0,
                sendNow = true,
                queueOnFailure = false,
            )
        ) {
            is CommandResult.Applied -> true
            is CommandResult.Failed -> {
                JarvisLog.w("TieredWall", "Tier A horizon write failed for $itemId; kept for Gemini (${res.errorMessage})")
                false
            }
            CommandResult.NotFound, CommandResult.Refused, is CommandResult.Queued -> false
        }
    }

    /** 42/2.3 Voice wrapper for [setHorizon] called by `Tools.SET_HORIZON`. */
    fun voiceSetHorizon(itemQueryOrId: String, horizon: String, band: String? = null, failed: ((String) -> Unit)? = null, done: (String) -> Unit) {
        scope().launch {
            val res = setHorizon(itemQueryOrId, horizon, band, Source.VOICE)
            if (res.ok) done(res.text) else (failed ?: done)(res.text)
        }
    }

    /** 47/2.1 Runs the idempotent `<KIND>-<num>` backfill across all existing `:Want` nodes when Neo4j is ready; returns total items newly assigned. */
    suspend fun backfillWantCodes(): Int {
        if (!settings.neo4jConfigured || !settings.graphReady) return 0
        val tz = currentWorkingSet()?.tz ?: clock().zoneName()
        return planningCommands.backfillItemCodes(tz)
    }

    /**
     * 42/2.3 Reads `dayPlan()` free slots, resolved `LivingDay.bands(...)`, open today routines (plus matching hurdles/ways),
     * current `today` focus picks, `week` candidates, active Projects' `nextTask`, and stalled Projects ([stalledProjects]).
     */
    fun planningCandidates(filter: String? = null): String {
        val f = filter?.trim()?.lowercase()?.ifEmpty { null } ?: "all"
        val ws = currentWorkingSet()
        val cat = catalogueItems().filter { !it.archived && (it.status == null || it.status == "active") }
        if (ws == null && cat.isEmpty()) return "Memory has not been read yet, so no planning candidates are cached."

        val c = clock()
        val t = now()
        val plan = dayPlan()
        val bands = resolvedBands()
        val slots = todaySlots(ws)
        val openRoutines = slots.filter { it.open }
        val hurdles = ws?.hurdles.orEmpty()
        val todayPicks = ws?.deadlines.orEmpty().filter { it.horizon == "today" && !NowPicker.isStaleUndatedNudge(it, t) }
        val otherDeadlines = ws?.deadlines.orEmpty().filter { it.horizon != "today" && it.horizon != "future" && !NowPicker.isStaleUndatedNudge(it, t) }
        val todayIds = todayPicks.map { it.id }.toSet()

        val weekItems = cat.filter { it.horizon == "week" && "Goal" !in it.kinds && it.id !in todayIds }
            .sortedWith(
                compareByDescending<CatalogueEntry> { it.criticality }
                    .thenByDescending { it.essential }
                    .thenBy { it.dueMs ?: Long.MAX_VALUE }
                    .thenBy { it.title.lowercase() },
            )
        val weekIds = weekItems.map { it.id }.toSet()
        val projectNextTasks = cat.filter { "Project" in it.kinds && it.status == "active" && !it.nextTask.isNullOrBlank() && it.id !in todayIds && it.id !in weekIds }
        val stalledProjects = stalledProjects()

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
                    val win = if (s.startMs != null && s.endMs != null) " ${hhmmOf(s.startMs!!)}–${hhmmOf(s.endMs!!)}" else ""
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
                    val due = d.dueMs?.let { ", due ${c.describe(it)}" }.orEmpty()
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
                val sText = stalledProjects.take(8).joinToString("; ") { p -> "${p.title} (id ${p.id}, ${HardRules.STALLED_REASON.lowercase()})" }
                parts += "Stalled projects: $sText."
            } else if (f == "stalled") {
                parts += "No stalled projects."
            }
        }
        return parts.joinToString(" ").ifBlank { "No planning candidates found." }
    }

    /** 42/3.2 + 56/1.2 + T31 Active Projects with no open next action, no waiting-for, and no upcoming linked calendar entry. */
    fun stalledProjects(): List<CatalogueEntry> {
        val all = projectedCatalogue()
        val t = platformNowMillis()
        val openChildIds = StalledProjects.openChildProjectIds(all, t)
        val datedIds = StalledProjects.upcomingAppointmentProjectIds(all, t)
        return all
            .filter { !it.archived && it.status == "active" && "Project" in it.kinds && StalledProjects.isStalled(it, openChildIds, datedIds) }
            .sortedWith(compareByDescending<CatalogueEntry> { it.criticality }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
    }

    /** 56/1.2 Non-archived items flagged with `audit_mark` in Neo4j for calm visibility on Review & Item Detail. */
    fun auditMarkedItems(privateAllowed: Boolean = true): List<CatalogueEntry> = projectedCatalogue()
        .filter { !it.archived && !it.auditMark.isNullOrBlank() && (privateAllowed || it.visibility == "normal") }
        .sortedBy { it.title.lowercase() }

    /** 42/3.1 Active `week`-horizon Tasks/Projects not already scheduled as `today`. */
    fun weekPlanCandidates(): List<CatalogueEntry> {
        val todayIds = currentWorkingSet()?.deadlines.orEmpty().filter { it.horizon == "today" }.map { it.id }.toSet()
        return projectedCatalogue()
            .filter { !it.archived && (it.status == null || it.status == "active") && it.horizon == "week" && "Goal" !in it.kinds && it.id !in todayIds }
            .sortedWith(compareByDescending<CatalogueEntry> { it.criticality }.thenByDescending { it.essential }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
    }

    /** 42/3.1 Active Projects whose `nextTask` is ready to pick for Today. */
    fun projectNextTaskCandidates(): List<CatalogueEntry> {
        val todayIds = currentWorkingSet()?.deadlines.orEmpty().filter { it.horizon == "today" }.map { it.id }.toSet()
        val weekIds = weekPlanCandidates().map { it.id }.toSet()
        return projectedCatalogue()
            .filter { !it.archived && "Project" in it.kinds && it.status == "active" && !it.nextTask.isNullOrBlank() && it.id !in todayIds && it.id !in weekIds }
            .sortedWith(compareByDescending<CatalogueEntry> { it.criticality }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
    }

    /** 42/3.1 + 42/3.2 Plain Lookahead warning rows over [days] (overload, squeeze, conflict, idle — no point bars). */
    fun lookaheadWarnings(days: Int = 14): List<Pair<RoutineSchedule.Day, Lookahead.Flag>> =
        lookaheadPlan(days)?.flags.orEmpty()

    /** 42/3.2 Anytime Weekly Review queueing (outside Sunday evening too), bundling steps, warnings, and stalled projects for Gemini. */
    fun startPlanWeek(done: (String) -> Unit = {}) {
        val due = reviewsVisible().firstOrNull { it.kind == Reviews.Kind.WEEK }
        if (due != null) {
            startReview(due, done)
            return
        }
        val recordable = Contract.supports(currentWorkingSet()?.handshake, Contract.F_REVIEWS)
        val synthetic = Reviews.Due(
            key = "week:manual:${clock().localDate(now())}",
            kind = Reviews.Kind.WEEK,
            title = "Plan the week",
            why = "Weekly review & week planning",
        )
        askGeminiNowAsync(Reviews.request(synthetic, reviewPack(synthetic), recordable), null, false, done)
    }

    /**
     * 42/3.4 + 56/1.2 1-tap Gemini planning/audit bridge from `"day-plan"` (`mode = "day"`) or `"review"` (`mode = "week"` | `"audit"`):
     * flushes pending `PhoneChange`s / `Capture`s, appends a concise live prompt bundle, and launches Gemini directly in foreground.
     */
    suspend fun handOffPlan(mode: String, target: GeminiTarget = GeminiTarget.DEFAULT): String {
        val normalized = when (mode.trim().lowercase()) {
            "week" -> "week"
            "audit" -> "audit"
            else -> "day"
        }
        if (handOffHost() == null) return "This device cannot open Gemini."
        val c = clock()
        val t = now()
        val summary = buildString {
            when (normalized) {
                "day" -> {
                    append("Help me plan my day (${c.localDate(t)}). ")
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
                            nowLocal = c.nowForPrompt(),
                        ),
                    )
                }
                else -> {
                    append("Help me plan my week (${c.localDate(t)}): ")
                    val steps = weeklyReviewSteps().joinToString("; ") { "${it.title}: ${it.summary}" }
                    append("Review snapshot: $steps. ")
                    val warnings = lookaheadWarnings(14).take(6).joinToString("; ") { "${dayName(it.first)}: ${it.second.text}" }
                    if (warnings.isNotEmpty()) append("Warnings: $warnings. ")
                    val stalled = stalledProjects().take(6).joinToString(", ") { it.title }
                    if (stalled.isNotEmpty()) append("Stalled projects (${HardRules.STALLED_REASON.lowercase()}): $stalled. ")
                    reviewsVisible().firstOrNull { it.kind == Reviews.Kind.WEEK }?.let { due ->
                        settings.markReviewHandled(due.key, t)
                    }
                }
            }
        }
        queueOnce(summary, if (normalized == "audit") "audit: full PARA + GTD graph audit & WOOP seeds" else "plan: $normalized planning session")
        return if (normalized == "audit") handOffBacklog(target, true, false, true) else handOffBacklog(target, true, false, false)
    }
}
