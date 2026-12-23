package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.GRAPH_RETRY_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_REQUEST
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.SUGGESTION_ROWS_PER_READ
import com.kbhatiya999.jarvis.core.memory.Memory.EditNowResult
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Horizon
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.core.setup.ExpiredStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 133/1.1 Cards, lookahead/plan ahead, suggestions, reviews, PARA views, decide cards, weekly report, backlog,
 * and queue view. Extracted from `CardsOps.kt` with explicit dependencies (no reference back to [Memory]).
 */
internal class CardsUseCase(
    private val settings: MemorySettings,
    private val catalogue: Watchable<Catalogue.Saved>,
    private val horizon: Watchable<Horizon>,
    private val changes: PhoneChangeLog,
    private val queue: WriteQueue,
    private val captures: CaptureWriter,
    private val chats: Chats,
    private val scope: () -> CoroutineScope,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val enabled: () -> Boolean,
    private val wall: () -> Boolean,
    private val connectionKey: () -> String,
    private val graphDownAt: () -> Long,
    private val lapsedHard: () -> Set<String>,
    private val senses: () -> Senses?,
    private val currentWorkingSet: () -> WorkingSet?,
    private val speakState: (Senses?, WakeLog) -> SpeakPolicy.State,
    private val effectiveAnchors: () -> List<Basics.Anchor>,
    private val todayCards: () -> List<Climb.Card>,
    private val stuckCards: () -> List<Stuck.Card>,
    private val askGeminiNowAsync: (text: String, threadId: String?, open: Boolean, done: (String) -> Unit) -> Unit,
    private val setHorizon: suspend (itemQueryOrId: String, horizon: String) -> EditNowResult,
    private val recordCapture: (Talk, ChangeKind, String, ChangeTarget, String, Map<String, String>) -> Unit,
    private val changesReady: (ChangesReady.Ready) -> Unit,
    private val recomputeView: () -> Unit,
    private val schedulePhoneSend: () -> Unit,
    private val setupExpired: () -> List<ExpiredStep>,
) {
    private var homeKey: Long = -1L
    private var homeCache: ItemHome.Lookup? = null
    private var paraLoggedAt: Long = -1L
    private var lookupKey: Pair<Long, Int> = -1L to 0
    private var lookupCache: ParaTree.Lookup? = null

    // ---- 31/3 plan ahead: the lookahead, the what-if and the suggestions

    /** "Thu 5 Dec" for a local day: the screen's and the suggestions' day writer. */
    fun dayName(d: RoutineSchedule.Day): String {
        val c = clock()
        val at = c.parseLocal("$d" + "T12:00") ?: return d.toString()
        return c.describe(at).substringBefore(',')
    }

    /**
     * 31/3.1 What the lookahead engine projects, from the phone's copies: the horizon read, the catalogue's dated wants and the working set (today's closed slots). Null before the horizon was read. Items waiting
     * to be ended by Gemini leave the plan as they leave the lists; private items are left out when [privateAllowed] is false.
     */
    fun lookaheadInput(privateAllowed: Boolean = true): Lookahead.Input? {
        val key = connectionKey()
        val hz = horizon.value.takeIf { it.connection == key && it.readAt > 0 } ?: return null
        val cat = catalogue.value.takeIf { it.connection == key }?.items.orEmpty()
        val c = clock()
        val ws = currentWorkingSet()
        val hidden = ParaTree.waitingOps(changes.all()).filterValues { it in ParaTree.LEAVES }.keys
        val closed = (ws?.routines.orEmpty() + ws?.ruleRoutines.orEmpty()).filter { it.reported != null && it.reported in Contract.CLOSING_RESULTS }.map { it.id }.toSet()
        fun ok(vis: String) = privateAllowed || vis == "normal"
        val t = now()
        val input = Lookahead.Input(
            routines = hz.routines.filter { ok(it.routine.visibility) && it.routine.id !in hidden },
            dues = Lookahead.duesOf(cat, t, privateAllowed).filter { it.id !in hidden },
            steps = hz.steps.filter { ok(it.visibility) && it.aboutId !in hidden },
            appointments = hz.appointments.filter { ok(it.visibility) },
            nowMs = t,
            dayStartMs = { d -> c.parseLocal("${d}T00:00") ?: (d.epochDay * 86_400_000L) },
            dayOf = { ms -> RoutineSchedule.Day.parse(c.localDate(ms)) },
            config = settings.loadConfig(),
            closedToday = closed,
        )
        // 31/5.1 what was sent and not yet applied already shows in the plan
        return ReorgDraft.pending(changes.all()).let { if (it.isEmpty()) input else Lookahead.apply(input, it) }
    }

    private fun today(): RoutineSchedule.Day? = RoutineSchedule.Day.parse(clock().localDate(now()))

    /** 31/3.1 The plan of the next [days] days (null before the horizon was read). */
    fun lookaheadPlan(days: Int, privateAllowed: Boolean = true): Lookahead.Plan? {
        val input = lookaheadInput(privateAllowed) ?: return null
        return Lookahead.project(input, today() ?: return null, days)
    }

    /**
     * 40/2.2 The chip of an item ("Project · Work", "Task · Health", "Goal · No home yet"): its PARA kind and its home, from the phone's read-only catalogue copy ([ItemHome]). [fallbackKind] is said when the copy
     * does not hold the item (a copy older than the item). Read-only; the caller observes [catalogue] to redraw when the copy is read again.
     */
    fun itemChip(id: String, fallbackKind: String = "Item"): String = homeLookup().chip(id, fallbackKind)

    /** 40/2.2 The plain line under a row for what the item needs first and what is in its way, from the catalogue copy (null when none is known). */
    fun itemDepends(id: String): String? = homeLookup().dependLine(id)

    /** 40/2.1 The sentences to say about a deadline that keeps coming back: a small task (a Task) is also offered to lose its date. */
    fun stuckPhrases(id: String, title: String): List<String> = Suggest.stuckPhrases(title, small = homeLookup().isSmallTask(id))

    private fun homeLookup(): ItemHome.Lookup {
        val cat = catalogue.value
        val key = connectionKey()
        return homeCache?.takeIf { homeKey == cat.readAt } ?: ItemHome.lookup(cat.takeIf { it.connection == key }?.items.orEmpty()).also { homeCache = it; homeKey = cat.readAt }
    }

    private fun suggestionAll(privateAllowed: Boolean): List<Suggest.Suggestion> {
        val key = connectionKey()
        val cat = catalogue.value.takeIf { it.connection == key }?.items.orEmpty()
        val hz = horizon.value.takeIf { it.connection == key } ?: Horizon()
        if (cat.isEmpty() && hz.readAt == 0L) return emptyList()
        return Suggest.all(Suggest.Input(cat, hz, lookaheadPlan(14, privateAllowed), stuckCards(), now(), ::dayName, clock()::describe, privateAllowed))
    }

    /** 31/3.4 Every suggestion the rules find that is not switched off or muted (the Plan ahead screen lists them). */
    fun suggestionsAll(privateAllowed: Boolean = true): List<Suggest.Suggestion> {
        val t = now()
        return Suggest.allowed(suggestionAll(privateAllowed), settings.suggestOff(), settings.suggestMuted(t), t)
    }

    /** 31/3.4 The suggestions that are cards on Today now: at most [Suggest.MAX_CARDS]. A stuck deadline is not repeated here: it is the Stuck card above. */
    fun suggestions(privateAllowed: Boolean = true): List<Suggest.Suggestion> {
        val t = now()
        return Suggest.visible(suggestionAll(privateAllowed).filter { it.rule != Suggest.Rule.STUCK }, settings.suggestOff(), settings.suggestMuted(t), t)
    }

    /** The ledger ids of the suggestions already on a card (the digest does not repeat them). */
    private fun suggestionCardKeys(): Set<String> = suggestions(false).map { it.key }.toSet() + suggestionAll(false).filter { it.rule == Suggest.Rule.STUCK }.map { it.key }

    /**
     * 31/3.4 Every suggestion asks the gate: a [SpeakPolicy.Candidate] of [SpeakPolicy.Origin.SUGGESTION] with urgency 0, which the gate always answers with the digest, and the ledger keeps one row a day for
     * it so the digest and the morning brief can say it. Nothing here speaks, posts or asks a model. Private items are left out (the digest is spoken in a brief).
     */
    fun admitSuggestions() {
        val c = clock()
        val t = now()
        val state = speakState(senses(), settings.wakeLog())
        val ledger = settings.ledger()
        val rows = Suggest.allowed(suggestionAll(false), settings.suggestOff(), settings.suggestMuted(t), t)
            .filter { s -> ledger.rows.none { it.item == s.key && it.at >= state.dayStartMs } }.take(SUGGESTION_ROWS_PER_READ).mapNotNull { s ->
                val cand = SpeakPolicy.Candidate(s.key, SpeakPolicy.Origin.SUGGESTION, urgency = 0, title = s.title)
                val d = SpeakPolicy.decide(cand, state, ledger, settings.budget(), t, c::describe)
                d.channel?.let { Ledger.row(cand, t, t, it, Reaction.NONE, d.reason) }
            }
        if (rows.isNotEmpty()) {
            settings.saveLedger(ledger.with(rows))
            JarvisLog.i("Memory", "suggestions kept for the digest: ${rows.size}")
        }
    }

    /** 31/3.4 "Not now" on a suggestion: it is muted for 30 days from the second time. Returns what to tell the person. */
    fun suggestionNotNow(s: Suggest.Suggestion): String =
        if (settings.noteSuggestNotNow(s.key, now())) "Muted for ${Suggest.MUTE_DAYS} days." else "Not now. I will ask once more."

    // ---- 31/6.4 and 6.5 reviews and the day's goal link

    fun catalogueItems(): List<CatalogueEntry> = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty()

    /** 47/3.2 Cached Catalogue with unsettled local [PhoneChange] mutations projected on top when [wall] is on. */
    fun projectedCatalogue(): List<CatalogueEntry> =
        if (!wall()) catalogueItems()
        else Overlay.projectCatalogue(catalogueItems(), changes.shown(), now())

    /** The minute of the local day, from the clock (the review's slot is a minute of Sunday). */
    private fun minuteOfDay(): Int {
        val c = clock()
        val t = now()
        return c.parseLocal("${c.localDate(t)}T00:00")?.let { ((t - it) / 60_000L).toInt().coerceIn(0, 1439) } ?: (c.hour(t) * 60)
    }

    /** 31/6.4 The reviews open now and not yet handled or hidden today, heaviest first (pure [Reviews.open] and [Reviews.visible] over the copies). */
    fun reviewsVisible(): List<Reviews.Due> {
        val day = today() ?: return emptyList()
        return Reviews.visible(Reviews.open(now(), day, minuteOfDay(), settings.reviewConfig()), settings.reviewHandled().keys, settings.reviewNotNow(), day)
    }

    private fun reviewStartedToday(): Boolean {
        val c = clock()
        val start = c.parseLocal("${c.localDate(now())}T00:00") ?: return false
        return settings.reviewHandled().values.any { it >= start }
    }

    /** 31/6.4 The one review card Today shows (at most one a day), or null. */
    fun reviewCard(): Reviews.Due? = Reviews.card(reviewsVisible(), reviewStartedToday())

    /** "skipped 3 times: move it or turn it off" for the card's kind, or null. */
    fun reviewSkipNote(d: Reviews.Due): String? = Reviews.skipNote(d.kind, settings.reviewNotNow())

    private fun reviewKeys(): Set<String> = reviewCard()?.let { setOf(it.key) }.orEmpty()

    /** 31/6.4 The evening wrap's one line about the waiting review (null when none). */
    fun reviewWrapLine(): String? = Reviews.wrapLine(reviewCard())

    /**
     * 31/6.4 Every open review asks the gate once a day: a [SpeakPolicy.Candidate] of [SpeakPolicy.Origin.REVIEW] with urgency 0, which the gate always answers with the digest (never a voice or a notification);
     * the ledger row is what the digest and the morning brief can say. Nothing here speaks, posts or asks a model.
     */
    fun admitReviews() {
        val c = clock()
        val t = now()
        val state = speakState(senses(), settings.wakeLog())
        val ledger = settings.ledger()
        val rows = reviewsVisible().filter { d -> ledger.rows.none { it.item == d.key && it.at >= state.dayStartMs } }.mapNotNull { d ->
            val cand = SpeakPolicy.Candidate(d.key, SpeakPolicy.Origin.REVIEW, urgency = 0, title = d.title)
            val dec = SpeakPolicy.decide(cand, state, ledger, settings.budget(), t, c::describe)
            dec.channel?.let { Ledger.row(cand, t, t, it, Reaction.NONE, dec.reason) }
        }
        if (rows.isNotEmpty()) {
            settings.saveLedger(ledger.with(rows))
            JarvisLog.i("Memory", "reviews kept for the digest: ${rows.size}")
        }
    }

    /** 31/6.4 What the review of [d] is made from: counts and titles of the phone's copies. */
    fun reviewPack(d: Reviews.Due): List<String> {
        val cat = catalogueItems()
        return Reviews.pack(d, Reviews.PackInput(now(), clock()::describe, cat, adherenceLines(), lookaheadPlan(Reviews.WEEK_DAYS), stuckCards().size))
    }

    /** 31/6.4 "Start" on a review card: the pack goes to Gemini as one request through the usual hand-off (nothing new is asked of a phone model), and the occurrence is marked handed. */
    fun startReview(d: Reviews.Due, done: (String) -> Unit = {}) {
        val recordable = Contract.supports(currentWorkingSet()?.handshake, Contract.F_REVIEWS)
        settings.markReviewHandled(d.key, now())
        askGeminiNowAsync(Reviews.request(d, reviewPack(d), recordable), null, false, done) // 36/1.3 queued only: the Gemini tab hands it over
    }

    /** 31/6.4 "Not now" on a review card. A weekly one rolls to the next Sunday at the second; the others stay and only hide for the day. */
    fun reviewNotNow(d: Reviews.Due): String {
        val n = settings.noteReviewNotNow(d.key, clock().localDate(now()))
        return if (d.kind == Reviews.Kind.WEEK && n >= Reviews.NOT_NOW_ROLLS) "Skipped. The next one is next Sunday." else "Not now. It stays on Today tomorrow."
    }

    /** 31/2.1 The structure from the phone's copies (pure [ParaTree.build]); empty before the catalogue was read. Logs the row counts once per read of the catalogue. */
    fun paraTree(privateAllowed: Boolean = true): ParaTree.Tree {
        val key = connectionKey()
        val cat = catalogue.value.takeIf { it.connection == key }
        val ws = currentWorkingSet()
        val c = clock()
        val t = now()
        val todayStr = c.localDate(t)
        val slots = ws?.let { RoutineSchedule.slots(it, todayStr, c.parseLocal("${todayStr}T00:00") ?: 0L, c::localDate) }.orEmpty()
        val tree = ParaTree.build(projectedCatalogue(), ws, t, slots, changes.all(), Stuck.ids(ws, settings.ledger(), t), privateAllowed)
        if (cat != null && paraLoggedAt != cat.readAt) {
            paraLoggedAt = cat.readAt
            JarvisLog.i("Para", tree.counts.line())
        }
        return tree
    }

    /** 31/2.4 Where an item lives in the structure (Today links its rows there), or null when the catalogue copy does not know it. */
    fun paraPath(id: String): ParaTree.Path? = paraLookup().path(id)

    fun paraLookup(): ParaTree.Lookup {
        val cat = catalogue.value
        val items = projectedCatalogue()
        val key = cat.readAt to (if (wall()) changes.all().hashCode() else items.size)
        return lookupCache?.takeIf { lookupKey == key } ?: ParaTree.lookup(items).also { lookupCache = it; lookupKey = key }
    }

    /** 31/2.3 The preview of a menu action on [target] from the phone's copy: what it would touch, and the exact words it sends. */
    fun reorgPreview(op: ReorgRequest.Op, target: ReorgRequest.Target, arg: ReorgRequest.Arg = ReorgRequest.Arg()): ReorgRequest.Preview =
        ReorgRequest.preview(op, target, catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty(), arg, clock()::describe)

    /**
     * 31/2.3 Sends a previewed request: a Capture whose User line is the request and whose proposal carries the exact ids with `confirmed` set to those words ([ReorgRequest.Preview.proposal]), and a `note` entry
     * (op and ids) so the phone's view changes at once. It joins "N changes ready"; the person hands it to Gemini with the Waiting for Gemini card ([handOffBacklog]). Returns what to tell them.
     */
    fun askGeminiToReorganise(p: ReorgRequest.Preview): String {
        if (!wall() || !enabled() || !settings.neo4jConfigured || !settings.graphReady) return "Your memory is not connected yet, so nothing was sent."
        // 31/5.1 with a skill that has the script (the handshake lists the feature) the request is one `reorg` change; otherwise it is the exact words below
        if (p.op.scripted && Contract.supports(currentWorkingSet()?.handshake, p.feature)) return sendReorg(p)
        val t = now()
        val talk = Talk(t).apply {
            where = "structure screen"
            proposals = listOf(p.proposal)
            endTurn(t, p.request, "")
        }
        recordCapture(talk, ChangeKind.NOTE, "para", ChangeTarget(p.target.id, p.target.kind, p.target.title), p.request, p.values)
        // Not captureTalk: that runs the talk's mind (a model request); this request is already exact, so the Capture is written as it is.
        scope().launch {
            val c = Inbox.of(talk, t) ?: return@launch
            captures.add(c)
            JarvisLog.i("Memory", "structure request captured into the inbox: ${p.op.wire}")
            changesReady(ChangesReady.of(c, Questions.mark(talk.proposals), t))
        }
        return "${p.title}: queued. This phone shows it done; it goes out with the next hand-off." // 36/1.3
    }

    /**
     * 31/5.1 Sends a previewed request as one `reorg` change: appended to the phone's change log (the existing wall statement writes it as a `PhoneChange`, nothing else is added to the wall), applied to the
     * phone's view at once by the overlay and to Gemini's records by the apply script of the skill. It joins "N changes ready" like any phone change. Returns what to tell the person.
     */
    fun sendReorg(p: ReorgRequest.Preview): String {
        val vis = catalogue.value.takeIf { it.connection == connectionKey() }?.items?.firstOrNull { it.id == p.target.id }?.visibility ?: "normal"
        changes.add(ReorgRequest.change(p, now(), "reorg:${SaidWords.newId()}", vis))
        recomputeView()
        schedulePhoneSend()
        return "${p.title}: queued. This phone shows it done; it goes out with the next hand-off." // 36/1.3
    }

    /** 31/5.4 The reorganisations Gemini applied in the last 30 days that can still be undone, newest first. */
    fun undoable(): List<ReorgUndo.Offer> = ReorgUndo.offered(changes.all(), now())

    /** 31/5.4 The preview of undoing [offer] (what it puts back), from the phone's copy. */
    fun undoPreview(offer: ReorgUndo.Offer): ReorgRequest.Preview =
        ReorgUndo.preview(offer, catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty(), clock()::describe)

    fun cardIds(ledger: Ledger, ws: WorkingSet?): Set<String> =
        Climb.cards(ledger, ws, now(), emptyMap(), lapsedHard()).map { it.id }.toSet() + suggestionCardKeys() + reviewKeys()

    /** 30/4.3 What was kept aside by the gate, for the digest card on Today (the cards' items are not repeated there). */
    fun digestItems(): List<Digest.Item> = settings.ledger().let { Digest.items(it, now(), cardIds(it, currentWorkingSet())) }

    /** 41/2.1 & 41/6.1 Unified Decide stack on Today (Needs you, Keeps coming back, BuJo migration, Review, Suggestions, Waiting for a good moment). */
    fun decideCards(privateAllowed: Boolean = true): List<Decide.Card> {
        val ws = currentWorkingSet()
        val th = settings.neglectThreshold
        val t = now()
        val keptIds = settings.stuckKept(t).keys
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
            describe = clock()::describe,
            migrating = byId.values.toList(),
        )
    }

    /** 41/6.1 Act on a BuJo migration card on Today: keep (suppress local re-ask), queue Future log horizon, or queue drop. */
    fun decideMigration(m: Basics.Migrating, choice: Decide.MigrationChoice, done: (String) -> Unit = {}): String {
        val t = now()
        settings.saveNeglect(settings.neglect().answered(listOf(m.id)))
        settings.setStuckKept(m.id, t + Stuck.KEEP_MS, t)
        return when (choice) {
            Decide.MigrationChoice.KEEP -> "Kept “${m.title}”."
            Decide.MigrationChoice.FUTURE -> {
                // 74/1.2 the move is the phone's own write (74/1.1); Gemini is asked only when the item cannot be found here.
                scope().launch {
                    val moved = setHorizon(m.id, "future")
                    if (moved.ok) done(moved.text)
                    else askGeminiNowAsync("BuJo migration: move \"${m.title}\" (id=${m.id}) to my Future log (horizon 'future', increment migration_count by ${m.count}).", null, false, done)
                }
                "Moving “${m.title}” to Future log."
            }
            Decide.MigrationChoice.DROP -> {
                askGeminiNowAsync("BuJo migration: drop \"${m.title}\" (id=${m.id}) — end or archive it, I no longer want it.", null, false, done)
                "Queued to drop “${m.title}”."
            }
        }
    }

    /** 41/6.2 Non-dated active/waiting wants parked in BuJo Future Log / Someday-Maybe horizons (`future` or `month`). */
    fun futureLog(): List<CatalogueEntry> = projectedCatalogue()
        .filter { !it.archived && it.status in listOf("active", "waiting") && "Goal" !in it.kinds && it.horizon in listOf("future", "month") && it.dueMs == null }
        .sortedBy { it.title.lowercase() }

    /** 41/2.2 BuJo Day Close summary for Today (routines done, tasks finished today, slipped hard deadlines, due follow-ups). */
    fun dayClose(): DayClose.Summary? {
        val ws = currentWorkingSet() ?: return null
        val c = clock()
        val t = now()
        val day = c.localDate(t)
        val start = c.parseLocal("${day}T00:00") ?: (t - 86_400_000L)
        val todaySlotIds = RoutineSchedule.slots(ws, day, start, c::localDate, effectiveAnchors(), settings.freeFromHour, settings.sleepHours).map { it.routineId }.toSet()
        val routinesToday = ws.routines + ws.ruleRoutines.filter { it.id in todaySlotIds && ws.routines.none { r -> r.id == it.id } }
        return DayClose.build(ws, routinesToday, t, start)
    }

    /** 41/2.2 Live counts for the 5-step Guided Weekly Review sheet. */
    fun weeklyReviewSteps(): List<WeeklyReviewPack.Step> {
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

    /** 31/4.3 How the routines went, one line each ("3 of 5 this week"), "not enough data yet" with few reports; from the phone's copy, no request. Empty when no routine has a schedule. */
    fun adherenceLines(): List<String> {
        val ws = currentWorkingSet() ?: return emptyList()
        val today = RoutineSchedule.Day.parse(clock().localDate(now())) ?: return emptyList()
        return Adherence.reviewLines((ws.routines + ws.ruleRoutines).distinctBy { it.id }, today)
    }

    /** 31/4.3 The line a routine's row on Today adds, or null (a routine nobody scheduled, or no clock day). */
    fun adherenceLine(r: WorkingSet.Routine): String? =
        RoutineSchedule.Day.parse(clock().localDate(now()))?.let { Adherence.rowLine(r, it) }

    /** 30/6.2 The last 7 days of talks, notifications, digests, answers, silent looks and model runs, and what the tuning did about them (the page When Jarvis speaks up shows it). */
    fun weeklyReport(): Weekly.Report = clock().let { c -> Weekly.of(settings.ledger(), settings.wakeTally(), now(), c::localDate, c::hour) }

    /** 30/4.2 "Later" on a card: it hides for [Climb.LATER_MS] and comes back if the deadline still stands. The person answered, so the ledger notes it too. */
    fun cardLater(id: String) {
        val t = now()
        settings.setClimbLater(id, t + Climb.LATER_MS, t)
    }

    /** 30/4.2 The person acted on an item (done, skipped, moved): its back-off and climb end, and nothing about it is raised again for the step they moved. */
    fun recordActed(item: String, title: String) {
        settings.saveLedger(settings.ledger().with(listOf(Ledger.acted(item, title, now()))))
    }

    /** 30/4.3 What waits for Gemini: the captured talks, the changes they drafted and the phone made, and the requests in the tray (the talk and phone-change requests are counted as talks and changes, not twice). */
    fun backlog(): GeminiBacklog.Backlog {
        val phone = changes.all().filter { it.forGemini }.map { it.at } // 38/2.1
        val tray = settings.waiting().filterNot { it.text.startsWith(ChangesReady.REQUEST) || it.text.startsWith(PHONE_REQUEST) }.map { it.at }
        // 33/4.3 the talks come from the graph's own count of Captures waiting, so a copied hand-off that Gemini never filed still shows
        val sync = currentWorkingSet()?.sync
        return GeminiBacklog.of(settings.changesReady(), phone, tray, sync?.capturesWaiting ?: 0, sync?.capturesOldestMs)
    }

    /** 69/2 True when Jarvis Memory / Neo4j auth is signed out, expired, or disconnected. */
    fun isMemorySignedOut(): Boolean {
        val down = graphDownAt()
        return (enabled() || settings.hasSavedMemoryConfig) && (
            settings.memoryState == MemoryState.NO_LOGIN ||
                settings.memoryState == MemoryState.NOT_SET_UP ||
                !settings.neo4jConfigured ||
                !settings.graphConnected ||
                (down > 0L && now() - down <= GRAPH_RETRY_MS)
            )
    }

    /** 74/3.1 A waiting talk's first words: from the phone's capture entries, else its chat thread. A talk that touched anything private shows none. */
    private fun queueWords(): Map<String, String> {
        val entries = changes.all().filter { it.capture != null }
        val hidden = entries.filter { it.target.visibility != "normal" }.mapNotNullTo(HashSet()) { it.capture }
        val waiting = (settings.changesReady() + settings.handedOverReady()).map { it.capture }.toSet()
        val fromChats = chats.threads.value.filter { it.captureId in waiting }.mapNotNull { t ->
            val said = chats.linesOf(t.id).firstOrNull { it.fromUser && it.text.isNotBlank() }?.text
            said?.let { t.captureId!! to it }
        }
        val fromEntries = entries.filter { it.transport == Transport.CAPTURE }.mapNotNull { c -> c.values[PhoneChange.TEXT]?.let { c.capture!! to it } }
        return (fromChats + fromEntries).toMap().filterKeys { it !in hidden }
    }

    /**
     * T75 Every waiting question, one line each: changes Gemini (or a take-back) marked as needing an answer, then talks with a question. The phone holds a talk's first words but not Gemini's
     * question, so those say what it is about. A private item is not named.
     */
    private fun questions(captures: Map<String, String>, words: Map<String, String>): List<QueueView.Question> {
        val asking = changes.all().filter { it.status == ChangeStatus.NEEDS_ASKING }
        val aboutItems = asking.filter { it.transport != Transport.CAPTURE }.map { c ->
            val hidden = c.target.visibility != "normal"
            val name = if (hidden) "a private item" else "“${c.target.title}”"
            val note = c.note?.takeUnless { hidden || it.isBlank() }
            QueueView.Question(
                c.id, "Gemini has a question about $name",
                if (note?.startsWith("User retracted") == true) "You asked to take this back." else note,
                c.id.takeIf { QueueView.withdrawable(c) },
            )
        }
        val talks = LinkedHashSet<String>()
        asking.filter { it.transport == Transport.CAPTURE }.forEach { c -> c.capture?.let(talks::add) }
        settings.changesReady().filter { it.needYes > 0 }.forEach { talks.add(it.capture) }
        captures.filterValues { it == "needs-asking" }.keys.forEach { talks.add(it) }
        return aboutItems + talks.map { id ->
            QueueView.Question(id, words[id]?.let { "Gemini has a question about what you said: “${it.take(80)}”" } ?: "Gemini has a question about one of your talks")
        }
    }

    /** 40/3.1 What waits for Gemini, line by line: the same sources as [backlog] (so its count matches the card and what Hand over sends). The queue strip draws it. */
    fun queueView(): QueueView.View {
        val ws = currentWorkingSet()
        val sync = ws?.sync
        val skillDisplay = SkillUpdate.describe(ws?.handshake, known = ws != null && ws.ready, skillAdded = settings.skillAdded, tested = settings.geminiTested)
        val canClearSynced = (sync?.capturesWaiting ?: 0) == 0 && (sync?.unsettledChanges ?: 0) == 0 && ws?.ready == true &&
            (settings.changesReady().isNotEmpty() || settings.waiting().isNotEmpty() || changes.all().any { it.forGemini })
        val words = queueWords()
        val questions = questions(sync?.captures.orEmpty(), words)
        val hardIds = ws?.deadlines.orEmpty().filter { it.hard }.mapTo(HashSet()) { it.id }
        val hasHardDeadline = hardIds.isNotEmpty() && changes.all().any { (it.forGemini || it.transport == Transport.CAPTURE) && it.waiting && it.target.id in hardIds }
        val view = QueueView.of(
            settings.changesReady(),
            changes.all(),
            settings.waiting(),
            sync?.capturesWaiting ?: 0,
            sync?.capturesOldestMs,
            clock()::describe,
            handedOverReady = settings.handedOverReady(),
            splitNotice = settings.lastSplitNotice,
            failedWrites = queue.failed.value,
            skillWarning = skillDisplay.queueWarning,
            memoryWarning = null,
            canClearSynced = canClearSynced,
            nowMs = now(),
            needsAskingCount = questions.size,
            hasHardDeadline = hasHardDeadline,
            words = words,
        ).copy(questions = questions)
        val issues = setupExpired().map { QueueView.AuthIssue(it.step.id, it.cause, it.route) }
        return if (issues.isEmpty()) view else view.copy(authIssues = issues, attentionLevel = QueueView.AttentionLevel.URGENT)
    }
}
