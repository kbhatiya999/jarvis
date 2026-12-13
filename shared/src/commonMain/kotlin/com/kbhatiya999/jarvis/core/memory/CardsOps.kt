package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Memory.Companion.SUGGESTION_ROWS_PER_READ
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_REQUEST
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.GRAPH_RETRY_MS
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
 * 76/5.9 Cards, stuck, plan ahead, suggestions, reviews, the PARA views, decide cards, the weekly report and the queue view moved out of [Memory] as extensions; [Memory] keeps each public member as a one-line forwarder.
 */

// ---- 30/4 and 30/5: the cards, the Gemini backlog, the morning and the sort time

/** 30/4.2 The items that need the person, for the cards at the top of Today: raised three times with no answer, or a hard deadline whose step lapsed; not the ones put off with "later". */
internal fun Memory.todayCardsImpl(): List<Climb.Card> = currentWorkingSet().let { ws ->
    // 31/1.2 a stuck item is shown once, as a Stuck card, not here as well
    val stuck = Stuck.ids(ws, settings.ledger(), now)
    Climb.cards(settings.ledger(), ws, now, settings.climbLater(now), lapsedHard).filterNot { it.id in stuck }
}

// ---- 31: the Stuck card, the structure and reorganising by asking Gemini in exact words

/** 31/1.2 The stuck deadlines to show on Today now: a deadline that passed for a week, or was raised three times with no real answer, and was not kept. */
internal fun Memory.stuckCardsImpl(): List<Stuck.Card> = Stuck.cards(currentWorkingSet(), settings.ledger(), settings.stuckKept(now), now)

/**
 * 31/1.2 An exit of the Stuck card. Done is the usual tick (a `done` change Gemini's script applies); Keep silences the card for [Stuck.KEEP_MS] and writes nothing. 40/2.1 Move, Only a reminder and Drop are
 * no longer buttons: the phone does not choose a date or an end, the person says it ([Suggest.stuckPhrases]) and the Gemini Jarvis skill decides at Hand over. Returns what to tell the person.
 */
internal suspend fun Memory.stuckExitImpl(card: Stuck.Card, exit: Stuck.Exit): String = when (exit) {
    Stuck.Exit.DONE -> tick(Candidate(card.id, "deadline", card.title, card.dueMs, "normal")).text
    Stuck.Exit.KEEP -> { settings.setStuckKept(card.id, now + Stuck.KEEP_MS, now); "Kept. I will not bring “${card.title}” up here for ${Stuck.KEEP_MS / 86_400_000L} days." }
}

// ---- 31/3 plan ahead: the lookahead, the what-if and the suggestions

/** "Thu 5 Dec" for a local day: the screen's and the suggestions' day writer. */
internal fun Memory.dayNameImpl(d: RoutineSchedule.Day): String {
    val clock = jarvis.agent.clock
    val at = clock.parseLocal("$d" + "T12:00") ?: return d.toString()
    return clock.describe(at).substringBefore(',')
}

/**
 * 31/3.1 What the lookahead engine projects, from the phone's copies: the horizon read, the catalogue's dated wants and the working set (today's closed slots). Null before the horizon was read. Items waiting
 * to be ended by Gemini leave the plan as they leave the lists; private items are left out when [privateAllowed] is false.
 */
internal fun Memory.lookaheadInputImpl(privateAllowed: Boolean = true): Lookahead.Input? {
    val hz = horizon.value.takeIf { it.connection == connectionKey() && it.readAt > 0 } ?: return null
    val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty()
    val clock = jarvis.agent.clock
    val ws = currentWorkingSet()
    val hidden = ParaTree.waitingOps(changes.all()).filterValues { it in ParaTree.LEAVES }.keys
    val closed = (ws?.routines.orEmpty() + ws?.ruleRoutines.orEmpty()).filter { it.reported != null && it.reported in Contract.CLOSING_RESULTS }.map { it.id }.toSet()
    fun ok(vis: String) = privateAllowed || vis == "normal"
    val input = Lookahead.Input(
        routines = hz.routines.filter { ok(it.routine.visibility) && it.routine.id !in hidden }, dues = Lookahead.duesOf(cat, now, privateAllowed).filter { it.id !in hidden },
        steps = hz.steps.filter { ok(it.visibility) && it.aboutId !in hidden }, appointments = hz.appointments.filter { ok(it.visibility) }, nowMs = now,
        dayStartMs = { d -> clock.parseLocal("${d}T00:00") ?: (d.epochDay * 86_400_000L) }, dayOf = { ms -> RoutineSchedule.Day.parse(clock.localDate(ms)) },
        config = settings.loadConfig(), closedToday = closed,
    )
    // 31/5.1 what was sent and not yet applied already shows in the plan
    return ReorgDraft.pending(changes.all()).let { if (it.isEmpty()) input else Lookahead.apply(input, it) }
}

internal fun Memory.today(): RoutineSchedule.Day? = RoutineSchedule.Day.parse(jarvis.agent.clock.localDate(now))

/** 31/3.1 The plan of the next [days] days (null before the horizon was read). */
internal fun Memory.lookaheadPlanImpl(days: Int, privateAllowed: Boolean = true): Lookahead.Plan? {
    val input = lookaheadInput(privateAllowed) ?: return null
    return Lookahead.project(input, today() ?: return null, days)
}

/**
 * 40/2.2 The chip of an item ("Project · Work", "Task · Health", "Goal · No home yet"): its PARA kind and its home, from the phone's read-only catalogue copy ([ItemHome]). [fallbackKind] is said when the copy
 * does not hold the item (a copy older than the item). Read-only; the caller observes [catalogue] to redraw when the copy is read again.
 */
internal fun Memory.itemChipImpl(id: String, fallbackKind: String = "Item"): String = homeLookup().chip(id, fallbackKind)

/** 40/2.2 The plain line under a row for what the item needs first and what is in its way, from the catalogue copy (null when none is known). */
internal fun Memory.itemDependsImpl(id: String): String? = homeLookup().dependLine(id)

/** 40/2.1 The sentences to say about a deadline that keeps coming back: a small task (a Task) is also offered to lose its date. */
internal fun Memory.stuckPhrasesImpl(id: String, title: String): List<String> = Suggest.stuckPhrases(title, small = homeLookup().isSmallTask(id))

internal fun Memory.homeLookup(): ItemHome.Lookup {
    val cat = catalogue.value
    return homeCache?.takeIf { homeKey == cat.readAt } ?: ItemHome.lookup(cat.takeIf { it.connection == connectionKey() }?.items.orEmpty()).also { homeCache = it; homeKey = cat.readAt }
}

internal fun Memory.suggestionAll(privateAllowed: Boolean): List<Suggest.Suggestion> {
    val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty()
    val hz = horizon.value.takeIf { it.connection == connectionKey() } ?: com.kbhatiya999.jarvis.core.memory.local.Horizon()
    if (cat.isEmpty() && hz.readAt == 0L) return emptyList()
    return Suggest.all(Suggest.Input(cat, hz, lookaheadPlan(14, privateAllowed), stuckCards(), now, ::dayName, jarvis.agent.clock::describe, privateAllowed))
}

/** 31/3.4 Every suggestion the rules find that is not switched off or muted (the Plan ahead screen lists them). */
internal fun Memory.suggestionsAllImpl(privateAllowed: Boolean = true): List<Suggest.Suggestion> = Suggest.allowed(suggestionAll(privateAllowed), settings.suggestOff(), settings.suggestMuted(now), now)

/** 31/3.4 The suggestions that are cards on Today now: at most [Suggest.MAX_CARDS]. A stuck deadline is not repeated here: it is the Stuck card above. */
internal fun Memory.suggestionsImpl(privateAllowed: Boolean = true): List<Suggest.Suggestion> =
    Suggest.visible(suggestionAll(privateAllowed).filter { it.rule != Suggest.Rule.STUCK }, settings.suggestOff(), settings.suggestMuted(now), now)

/** The ledger ids of the suggestions already on a card (the digest does not repeat them). */
internal fun Memory.suggestionCardKeys(): Set<String> = suggestions(false).map { it.key }.toSet() + suggestionAll(false).filter { it.rule == Suggest.Rule.STUCK }.map { it.key }

/**
 * 31/3.4 Every suggestion asks the gate: a [SpeakPolicy.Candidate] of [SpeakPolicy.Origin.SUGGESTION] with urgency 0, which the gate always answers with the digest, and the ledger keeps one row a day for
 * it so the digest and the morning brief can say it. Nothing here speaks, posts or asks a model. Private items are left out (the digest is spoken in a brief).
 */
internal fun Memory.admitSuggestionsImpl() {
    val clock = jarvis.agent.clock
    val state = speakState(proactiveHost?.senses(), settings.wakeLog())
    val ledger = settings.ledger()
    val rows = Suggest.allowed(suggestionAll(false), settings.suggestOff(), settings.suggestMuted(now), now)
        .filter { s -> ledger.rows.none { it.item == s.key && it.at >= state.dayStartMs } }.take(SUGGESTION_ROWS_PER_READ).mapNotNull { s ->
            val c = SpeakPolicy.Candidate(s.key, SpeakPolicy.Origin.SUGGESTION, urgency = 0, title = s.title)
            val d = SpeakPolicy.decide(c, state, ledger, settings.budget(), now, clock::describe)
            d.channel?.let { Ledger.row(c, now, now, it, Reaction.NONE, d.reason) }
        }
    if (rows.isNotEmpty()) { settings.saveLedger(ledger.with(rows)); JarvisLog.i("Memory", "suggestions kept for the digest: ${rows.size}") }
}

/** 31/3.4 "Not now" on a suggestion: it is muted for 30 days from the second time. Returns what to tell the person. */
internal fun Memory.suggestionNotNowImpl(s: Suggest.Suggestion): String =
    if (settings.noteSuggestNotNow(s.key, now)) "Muted for ${Suggest.MUTE_DAYS} days." else "Not now. I will ask once more."

// ---- 31/6.4 and 6.5 reviews and the day's goal link

internal fun Memory.catalogueItemsImpl() = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty()

/** 47/3.2 Cached Catalogue with unsettled local [PhoneChange] mutations projected on top when [wall] is on. */
internal fun Memory.projectedCatalogueImpl() =
    if (!wall) catalogueItems()
    else com.kbhatiya999.jarvis.core.memory.local.Overlay.projectCatalogue(catalogueItems(), changes.all(), now)

/** The minute of the local day, from the clock (the review's slot is a minute of Sunday). */
internal fun Memory.minuteOfDay(): Int = jarvis.agent.clock.let { c -> c.parseLocal("${c.localDate(now)}T00:00")?.let { ((now - it) / 60_000L).toInt().coerceIn(0, 1439) } ?: (c.hour(now) * 60) }

/** 31/6.4 The reviews open now and not yet handled or hidden today, heaviest first (pure [Reviews.open] and [Reviews.visible] over the copies). */
internal fun Memory.reviewsVisibleImpl(): List<Reviews.Due> {
    val day = today() ?: return emptyList()
    return Reviews.visible(Reviews.open(now, day, minuteOfDay(), settings.reviewConfig()), settings.reviewHandled().keys, settings.reviewNotNow(), day)
}

internal fun Memory.reviewStartedToday(): Boolean { val start = jarvis.agent.clock.let { c -> c.parseLocal("${c.localDate(now)}T00:00") } ?: return false; return settings.reviewHandled().values.any { it >= start } }

/** 31/6.4 The one review card Today shows (at most one a day), or null. */
internal fun Memory.reviewCardImpl(): Reviews.Due? = Reviews.card(reviewsVisible(), reviewStartedToday())

/** "skipped 3 times: move it or turn it off" for the card's kind, or null. */
internal fun Memory.reviewSkipNoteImpl(d: Reviews.Due): String? = Reviews.skipNote(d.kind, settings.reviewNotNow())

internal fun Memory.reviewKeys(): Set<String> = reviewCard()?.let { setOf(it.key) }.orEmpty()

/** 31/6.4 The evening wrap's one line about the waiting review (null when none). */
internal fun Memory.reviewWrapLineImpl(): String? = Reviews.wrapLine(reviewCard())

/**
 * 31/6.4 Every open review asks the gate once a day: a [SpeakPolicy.Candidate] of [SpeakPolicy.Origin.REVIEW] with urgency 0, which the gate always answers with the digest (never a voice or a notification);
 * the ledger row is what the digest and the morning brief can say. Nothing here speaks, posts or asks a model.
 */
internal fun Memory.admitReviewsImpl() {
    val clock = jarvis.agent.clock
    val state = speakState(proactiveHost?.senses(), settings.wakeLog())
    val ledger = settings.ledger()
    val rows = reviewsVisible().filter { d -> ledger.rows.none { it.item == d.key && it.at >= state.dayStartMs } }.mapNotNull { d ->
        val c = SpeakPolicy.Candidate(d.key, SpeakPolicy.Origin.REVIEW, urgency = 0, title = d.title)
        val dec = SpeakPolicy.decide(c, state, ledger, settings.budget(), now, clock::describe)
        dec.channel?.let { Ledger.row(c, now, now, it, Reaction.NONE, dec.reason) }
    }
    if (rows.isNotEmpty()) { settings.saveLedger(ledger.with(rows)); JarvisLog.i("Memory", "reviews kept for the digest: ${rows.size}") }
}

/** 31/6.4 What the review of [d] is made from: counts and titles of the phone's copies. */
internal fun Memory.reviewPackImpl(d: Reviews.Due): List<String> {
    val cat = catalogueItems()
    return Reviews.pack(d, Reviews.PackInput(now, jarvis.agent.clock::describe, cat, adherenceLines(), lookaheadPlan(Reviews.WEEK_DAYS), stuckCards().size))
}

/** 31/6.4 "Start" on a review card: the pack goes to Gemini as one request through the usual hand-off (nothing new is asked of a phone model), and the occurrence is marked handed. */
internal fun Memory.startReviewImpl(d: Reviews.Due, done: (String) -> Unit = {}) {
    val recordable = Contract.supports(currentWorkingSet()?.handshake, Contract.F_REVIEWS)
    settings.markReviewHandled(d.key, now)
    askGeminiNowAsync(Reviews.request(d, reviewPack(d), recordable), null, open = false, done = done) // 36/1.3 queued only: the Gemini tab hands it over
}

/** 31/6.4 "Not now" on a review card. A weekly one rolls to the next Sunday at the second; the others stay and only hide for the day. */
internal fun Memory.reviewNotNowImpl(d: Reviews.Due): String {
    val n = settings.noteReviewNotNow(d.key, jarvis.agent.clock.localDate(now))
    return if (d.kind == Reviews.Kind.WEEK && n >= Reviews.NOT_NOW_ROLLS) "Skipped. The next one is next Sunday." else "Not now. It stays on Today tomorrow."
}

/** 31/2.1 The structure from the phone's copies (pure [ParaTree.build]); empty before the catalogue was read. Logs the row counts once per read of the catalogue. */
internal fun Memory.paraTreeImpl(privateAllowed: Boolean = true): ParaTree.Tree {
    val cat = catalogue.value.takeIf { it.connection == connectionKey() }
    val ws = currentWorkingSet()
    val clock = jarvis.agent.clock
    val today = clock.localDate(now)
    val slots = ws?.let { RoutineSchedule.slots(it, today, clock.parseLocal("${today}T00:00") ?: 0L, clock::localDate) }.orEmpty()
    val tree = ParaTree.build(projectedCatalogue(), ws, now, slots, changes.all(), Stuck.ids(ws, settings.ledger(), now), privateAllowed)
    if (cat != null && paraLoggedAt != cat.readAt) { paraLoggedAt = cat.readAt; JarvisLog.i("Para", tree.counts.line()) }
    return tree
}

/** 31/2.4 Where an item lives in the structure (Today links its rows there), or null when the catalogue copy does not know it. */
internal fun Memory.paraPathImpl(id: String): ParaTree.Path? = paraLookup().path(id)

internal fun Memory.paraLookupImpl(): ParaTree.Lookup {
    val cat = catalogue.value
    val items = projectedCatalogue()
    val key = cat.readAt to (if (wall) changes.all().hashCode() else items.size)
    return lookupCache?.takeIf { lookupKey == key } ?: ParaTree.lookup(items).also { lookupCache = it; lookupKey = key }
}

/** 31/2.3 The preview of a menu action on [target] from the phone's copy: what it would touch, and the exact words it sends. */
internal fun Memory.reorgPreviewImpl(op: ReorgRequest.Op, target: ReorgRequest.Target, arg: ReorgRequest.Arg = ReorgRequest.Arg()): ReorgRequest.Preview =
    ReorgRequest.preview(op, target, catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty(), arg, jarvis.agent.clock::describe)

/**
 * 31/2.3 Sends a previewed request: a Capture whose User line is the request and whose proposal carries the exact ids with `confirmed` set to those words ([ReorgRequest.Preview.proposal]), and a `note` entry
 * (op and ids) so the phone's view changes at once. It joins "N changes ready"; the person hands it to Gemini with the Waiting for Gemini card ([handOffBacklog]). Returns what to tell them.
 */
internal fun Memory.askGeminiToReorganiseImpl(p: ReorgRequest.Preview): String {
    if (!wall || !enabled || !settings.neo4jConfigured || !settings.graphReady) return "Your memory is not connected yet, so nothing was sent."
    // 31/5.1 with a skill that has the script (the handshake lists the feature) the request is one `reorg` change; otherwise it is the exact words below
    if (p.op.scripted && Contract.supports(currentWorkingSet()?.handshake, p.feature)) return sendReorg(p)
    val talk = com.kbhatiya999.jarvis.core.Talk(now).apply {
        where = "structure screen"
        proposals = listOf(p.proposal)
        endTurn(now, p.request, "")
    }
    recordCapture(talk, ChangeKind.NOTE, "para", ChangeTarget(p.target.id, p.target.kind, p.target.title), p.request, p.values)
    // Not captureTalk: that runs the talk's mind (a model request); this request is already exact, so the Capture is written as it is.
    val endedAt = now
    scope.launch {
        val c = Inbox.of(talk, endedAt) ?: return@launch
        captures.add(c)
        JarvisLog.i("Memory", "structure request captured into the inbox: ${p.op.wire}")
        changesReady(ChangesReady.of(c, Questions.mark(talk.proposals), endedAt))
    }
    return "${p.title}: queued. This phone shows it done; it goes out with the next hand-off." // 36/1.3
}

/**
 * 31/5.1 Sends a previewed request as one `reorg` change: appended to the phone's change log (the existing wall statement writes it as a `PhoneChange`, nothing else is added to the wall), applied to the
 * phone's view at once by the overlay and to Gemini's records by the apply script of the skill. It joins "N changes ready" like any phone change. Returns what to tell the person.
 */
internal fun Memory.sendReorgImpl(p: ReorgRequest.Preview): String {
    val vis = catalogue.value.takeIf { it.connection == connectionKey() }?.items?.firstOrNull { it.id == p.target.id }?.visibility ?: "normal"
    changes.add(ReorgRequest.change(p, now, "reorg:${SaidWords.newId()}", vis))
    recomputeView()
    schedulePhoneSend()
    return "${p.title}: queued. This phone shows it done; it goes out with the next hand-off." // 36/1.3
}

/** 31/5.4 The reorganisations Gemini applied in the last 30 days that can still be undone, newest first. */
internal fun Memory.undoableImpl(): List<ReorgUndo.Offer> = ReorgUndo.offered(changes.all(), now)

/** 31/5.4 The preview of undoing [offer] (what it puts back), from the phone's copy. */
internal fun Memory.undoPreviewImpl(offer: ReorgUndo.Offer): ReorgRequest.Preview = ReorgUndo.preview(offer, catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty(), jarvis.agent.clock::describe)

internal fun Memory.cardIds(ledger: Ledger, ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): Set<String> = Climb.cards(ledger, ws, now, emptyMap(), lapsedHard).map { it.id }.toSet() + suggestionCardKeys() + reviewKeys()

/** 30/4.3 What was kept aside by the gate, for the digest card on Today (the cards' items are not repeated there). */
internal fun Memory.digestItemsImpl(): List<Digest.Item> = settings.ledger().let { Digest.items(it, now, cardIds(it, currentWorkingSet())) }

/** 41/2.1 & 41/6.1 Unified Decide stack on Today (Needs you, Keeps coming back, BuJo migration, Review, Suggestions, Waiting for a good moment). */
internal fun Memory.decideCardsImpl(privateAllowed: Boolean = true): List<Decide.Card> {
    val ws = currentWorkingSet()
    val th = settings.neglectThreshold
    val keptIds = settings.stuckKept(now).keys
    val byId = LinkedHashMap<String, Basics.Migrating>()
    ws?.migrateCheck.orEmpty().forEach { if (it.id !in keptIds) byId[it.id] = it }
    settings.neglect().neglected(th).forEach { e ->
        if (e.id !in keptIds && (privateAllowed || e.visibility == "normal")) {
            val n = maxOf(e.count, e.postponed)
            val existing = byId[e.id]
            if (existing == null || n > existing.count) byId[e.id] = Basics.Migrating(e.id, e.title, n, existing?.lastMigratedAt)
        }
    }
    // 74/1.2 an item already parked in the Future log is not asked about again (its migration_count is not raised by the direct write).
    catalogueItems().forEach { if (it.horizon == "future") byId.remove(it.id) }
    return Decide.build(
        needsYou = todayCards(),
        stuck = stuckCards(),
        review = reviewCard(),
        suggestions = suggestions(privateAllowed),
        kept = digestItems(),
        stuckPhrases = ::stuckPhrases,
        reviewSkipNote = ::reviewSkipNote,
        describe = jarvis.agent.clock::describe,
        migrating = byId.values.toList(),
    )
}

/** 41/6.1 Act on a BuJo migration card on Today: keep (suppress local re-ask), queue Future log horizon, or queue drop. */
internal fun Memory.decideMigrationImpl(m: Basics.Migrating, choice: Decide.MigrationChoice, done: (String) -> Unit = {}): String {
    settings.saveNeglect(settings.neglect().answered(listOf(m.id)))
    settings.setStuckKept(m.id, now + Stuck.KEEP_MS, now)
    return when (choice) {
        Decide.MigrationChoice.KEEP -> "Kept “${m.title}”."
        Decide.MigrationChoice.FUTURE -> {
            // 74/1.2 the move is the phone's own write (74/1.1); Gemini is asked only when the item cannot be found here.
            scope.launch {
                val moved = setHorizon(m.id, "future")
                if (moved.ok) done(moved.text)
                else askGeminiNowAsync("BuJo migration: move \"${m.title}\" (id=${m.id}) to my Future log (horizon 'future', increment migration_count by ${m.count}).", null, open = false, done = done)
            }
            "Moving “${m.title}” to Future log."
        }
        Decide.MigrationChoice.DROP -> {
            askGeminiNowAsync("BuJo migration: drop \"${m.title}\" (id=${m.id}) — end or archive it, I no longer want it.", null, open = false, done = done)
            "Queued to drop “${m.title}”."
        }
    }
}

/** 41/6.2 Non-dated active/waiting wants parked in BuJo Future Log / Someday-Maybe horizons (`future` or `month`). */
internal fun Memory.futureLogImpl(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = catalogueItems()
    .filter { !it.archived && it.status in listOf("active", "waiting") && "Goal" !in it.kinds && it.horizon in listOf("future", "month") && it.dueMs == null }
    .sortedBy { it.title.lowercase() }

/** 41/2.2 BuJo Day Close summary for Today (routines done, tasks finished today, slipped hard deadlines, due follow-ups). */
internal fun Memory.dayCloseImpl(): DayClose.Summary? {
    val ws = currentWorkingSet() ?: return null
    val clock = jarvis.agent.clock
    val day = clock.localDate(now)
    val start = clock.parseLocal("${day}T00:00") ?: (now - 86_400_000L)
    val todaySlotIds = RoutineSchedule.slots(ws, day, start, clock::localDate, effectiveAnchors(), settings.freeFromHour, settings.sleepHours).map { it.routineId }.toSet()
    val routinesToday = ws.routines + ws.ruleRoutines.filter { it.id in todaySlotIds && ws.routines.none { r -> r.id == it.id } }
    return DayClose.build(ws, routinesToday, now, start)
}

/** 41/2.2 Live counts for the 5-step Guided Weekly Review sheet. */
internal fun Memory.weeklyReviewStepsImpl(): List<WeeklyReviewPack.Step> {
    val ws = currentWorkingSet()
    val tree = paraTree()
    val plan = lookaheadPlan(14)
    val overloaded = plan?.days?.count { it.overloaded } ?: 0
    val h = tree.health
    return WeeklyReviewPack.steps(
        WeeklyReviewPack.Input(
            capturesWaiting = ws?.sync?.capturesWaiting ?: 0,
            unsortedRaw = ws?.unsortedRaw ?: 0,
            unsortedInbox = ws?.unsortedInbox ?: 0,
            decideOpen = decideCards().size,
            activeProjects = h.activeProjects,
            healthIssues = h.noHome.size + h.twoHomes.size + h.empty.size,
            waitingForCount = ws?.waitingFor?.size ?: 0,
            overloadedDays = overloaded,
            migratingCount = ws?.migrateCheck?.size ?: 0,
        ),
    )
}

/** 30/6.2 The last 7 days of talks, notifications, digests, answers, silent looks and model runs, and what the tuning did about them (the page When Jarvis speaks up shows it). */
/** 31/4.3 How the routines went, one line each ("3 of 5 this week"), "not enough data yet" with few reports; from the phone's copy, no request. Empty when no routine has a schedule. */
internal fun Memory.adherenceLinesImpl(): List<String> {
    val ws = currentWorkingSet() ?: return emptyList()
    val today = RoutineSchedule.Day.parse(jarvis.agent.clock.localDate(now)) ?: return emptyList()
    return Adherence.reviewLines((ws.routines + ws.ruleRoutines).distinctBy { it.id }, today)
}

/** 31/4.3 The line a routine's row on Today adds, or null (a routine nobody scheduled, or no clock day). */
internal fun Memory.adherenceLineImpl(r: com.kbhatiya999.jarvis.core.memory.local.WorkingSet.Routine): String? =
    RoutineSchedule.Day.parse(jarvis.agent.clock.localDate(now))?.let { Adherence.rowLine(r, it) }

internal fun Memory.weeklyReportImpl(): Weekly.Report = jarvis.agent.clock.let { c -> Weekly.of(settings.ledger(), settings.wakeTally(), now, c::localDate, c::hour) }

/** 30/4.2 "Later" on a card: it hides for [Climb.LATER_MS] and comes back if the deadline still stands. The person answered, so the ledger notes it too. */
internal fun Memory.cardLaterImpl(id: String) { settings.setClimbLater(id, now + Climb.LATER_MS, now) }

/** 30/4.2 The person acted on an item (done, skipped, moved): its back-off and climb end, and nothing about it is raised again for the step they moved. */
internal fun Memory.recordActedImpl(item: String, title: String) {
    settings.saveLedger(settings.ledger().with(listOf(Ledger.acted(item, title, now))))
}

/** 30/4.3 What waits for Gemini: the captured talks, the changes they drafted and the phone made, and the requests in the tray (the talk and phone-change requests are counted as talks and changes, not twice). */
internal fun Memory.backlogImpl(): GeminiBacklog.Backlog {
    val phone = changes.all().filter { it.forGemini }.map { it.at } // 38/2.1
    val tray = settings.waiting().filterNot { it.text.startsWith(ChangesReady.REQUEST) || it.text.startsWith(PHONE_REQUEST) }.map { it.at }
    // 33/4.3 the talks come from the graph's own count of Captures waiting, so a copied hand-off that Gemini never filed still shows
    val sync = currentWorkingSet()?.sync
    return GeminiBacklog.of(settings.changesReady(), phone, tray, sync?.capturesWaiting ?: 0, sync?.capturesOldestMs)
}

/** 69/2 True when Jarvis Memory / Neo4j auth is signed out, expired, or disconnected. */
internal fun Memory.isMemorySignedOutImpl(): Boolean =
    (enabled || settings.hasSavedMemoryConfig) && (
        settings.memoryState == MemoryState.NO_LOGIN ||
            settings.memoryState == MemoryState.NOT_SET_UP ||
            !settings.neo4jConfigured ||
            !settings.graphConnected ||
            (graphDownAt > 0L && now - graphDownAt <= GRAPH_RETRY_MS)
        )

/** 40/3.1 What waits for Gemini, line by line: the same sources as [backlog] (so its count matches the card and what Hand over sends). The queue strip draws it. */
/** 74/3.1 A waiting talk's first words: from the phone's capture entries, else its chat thread. A talk that touched anything private shows none. */
private fun Memory.queueWords(): Map<String, String> {
    val entries = changes.all().filter { it.capture != null }
    val hidden = entries.filter { it.target.visibility != "normal" }.mapNotNullTo(HashSet()) { it.capture }
    val waiting = (settings.changesReady() + settings.handedOverReady()).map { it.capture }.toSet()
    val fromChats = jarvis.chats.threads.value.filter { it.captureId in waiting }.mapNotNull { t ->
        val said = jarvis.chats.linesOf(t.id).firstOrNull { it.fromUser && it.text.isNotBlank() }?.text
        said?.let { t.captureId!! to it }
    }
    val fromEntries = entries.filter { it.transport == Transport.CAPTURE }.mapNotNull { c -> c.values[PhoneChange.TEXT]?.let { c.capture!! to it } }
    return (fromChats + fromEntries).toMap().filterKeys { it !in hidden }
}

internal fun Memory.queueViewImpl(): QueueView.View {
    val ws = currentWorkingSet()
    val sync = ws?.sync
    val skillDisplay = SkillUpdate.describe(ws?.handshake, known = ws != null && ws.ready, skillAdded = settings.skillAdded, tested = settings.geminiTested)
    val canClearSynced = (sync?.capturesWaiting ?: 0) == 0 && (sync?.unsettledChanges ?: 0) == 0 && ws?.ready == true &&
        (settings.changesReady().isNotEmpty() || settings.waiting().isNotEmpty() || changes.all().any { it.forGemini })
    val needsAskingCount = changes.all().count { it.status == ChangeStatus.NEEDS_ASKING } +
        settings.changesReady().count { it.needYes > 0 } +
        (sync?.captures?.values?.count { it == "needs-asking" } ?: 0)
    val hardIds = ws?.deadlines.orEmpty().filter { it.hard }.mapTo(HashSet()) { it.id }
    val hasHardDeadline = hardIds.isNotEmpty() && changes.all().any { (it.forGemini || it.transport == Transport.CAPTURE) && it.waiting && it.target.id in hardIds }
    val view = QueueView.of(
        settings.changesReady(), changes.all(), settings.waiting(),
        sync?.capturesWaiting ?: 0, sync?.capturesOldestMs, jarvis.agent.clock::describe,
        handedOverReady = settings.handedOverReady(),
        splitNotice = settings.lastSplitNotice,
        failedWrites = queue.failed.value,
        skillWarning = skillDisplay.queueWarning,
        memoryWarning = null,
        canClearSynced = canClearSynced,
        nowMs = now,
        needsAskingCount = needsAskingCount,
        hasHardDeadline = hasHardDeadline,
        words = queueWords(),
    )
    val issues = setupExpiredImpl().map { QueueView.AuthIssue(it.step.id, it.cause, it.route) }
    return if (issues.isEmpty()) view else view.copy(authIssues = issues, attentionLevel = QueueView.AttentionLevel.URGENT)
}
