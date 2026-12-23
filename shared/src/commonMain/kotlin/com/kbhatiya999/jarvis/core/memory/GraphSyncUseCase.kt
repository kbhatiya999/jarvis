package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_REQUEST
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_WHY
import com.kbhatiya999.jarvis.core.memory.Memory.CopyReport
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.GraphCatalogueRepository
import com.kbhatiya999.jarvis.core.memory.local.GraphHorizonRepository
import com.kbhatiya999.jarvis.core.memory.local.GraphWorkingSetRepository
import com.kbhatiya999.jarvis.core.memory.local.Horizon
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeDeps
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.PhoneCopy
import com.kbhatiya999.jarvis.core.memory.local.PhoneCopyStore
import com.kbhatiya999.jarvis.core.memory.local.PhoneLog
import com.kbhatiya999.jarvis.core.memory.local.PhoneSyncInfo
import com.kbhatiya999.jarvis.core.memory.local.ProfileWrites
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.domain.WriteOutboxPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 131/1.1 Working-set overlay, phone-copy sync, change log sending/settling/withdrawing/undoing,
 * and catalogue/horizon/working-set refresh orchestration.
 * Extracted from `GraphSyncOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class GraphSyncUseCase(
    private val settings: MemorySettings,
    private val graph: GraphStore,
    private val copyStore: PhoneCopyStore,
    private val changes: PhoneChangeLog,
    private val queue: WriteQueue,
    private val phoneWriter: () -> PhoneChangeWriter,
    private val chats: Chats,
    private val workingSet: Watchable<WorkingSet?>,
    private val copyReport: Watchable<CopyReport>,
    private val catalogue: Watchable<Catalogue.Saved>,
    private val horizon: Watchable<Horizon>,
    private val connectionKey: () -> String,
    private val base: () -> PhoneCopy?,
    private val setBase: (PhoneCopy?) -> Unit,
    private val baseSet: () -> WorkingSet?,
    private val setBaseSet: (WorkingSet?) -> Unit,
    private val setLapsedHard: (Set<String>) -> Unit,
    private val lapseSink: () -> PlanReducer.Sink,
    private val phoneSendJob: () -> Job?,
    private val setPhoneSendJob: (Job?) -> Unit,
    private val lastPhoneSendOkAt: () -> Long,
    private val setLastPhoneSendOkAt: (Long) -> Unit,
    private val setLastSettledAt: (Long) -> Unit,
    private val setGraphDownAt: (Long) -> Unit,
    private val noteGraphError: (GraphException) -> Unit,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val enabled: () -> Boolean,
    private val wall: () -> Boolean,
    private val isGraphReady: () -> Boolean,
    private val saveCatalogue: (List<CatalogueEntry>, Long, String) -> Unit,
    private val saveHorizon: (Horizon) -> Unit,
    private val launchQuietly: (suspend () -> Unit) -> Job?,
    private val catalogueItems: () -> List<CatalogueEntry>,
    private val handOffHost: () -> HandOffHost?,
    private val phoneChangesWaiting: () -> Int,
    private val addToTray: (text: String, source: Source, why: String, saved: List<String>, captured: String?) -> Unit,
    private val copyWaiting: (interactive: Boolean, target: GeminiTarget) -> String,
    private val flushQueue: suspend () -> Unit,
    private val refreshJournal: suspend () -> Boolean,
    private val cancelForAbout: (String) -> Unit,
    private val planNextWake: () -> Unit,
    private val reconcileDeadlineShifts: (WorkingSet, Boolean) -> Unit,
    private val confirmBasics: (WorkingSet) -> Unit,
    private val onWorkingSet: () -> ((WorkingSet) -> Unit)?,
    private val admitSuggestions: () -> Unit,
    private val admitReviews: () -> Unit,
    private val wakeRules: () -> WakeRules,
    private val offerOrNotifyPlanChange: (String) -> Unit,
    private val rejectReviewChange: suspend (String) -> Boolean = { false },
    private val releaseReviewCapture: suspend (String) -> Unit = {},
    private val fileReviewCapture: suspend (String) -> Unit = {},
    private val readReviewCaptureIds: suspend (Long) -> List<String> = { emptyList() },
) {
    /** 143/1.1 Rotating cursor for polling `SENT`/`NEEDS_ASKING` entries in chunks of [SENT_POLL_CHUNK]. */
    private var sentPollOffset = 0
    /** The working set (the view: the base and the phone's changes), if it was read from the database the phone uses now. */
    fun currentWorkingSet(): WorkingSet? = workingSet.value?.takeIf { it.connection == connectionKey() }

    /** 21/2.2 The view again, after the base was replaced or the log changed. Nothing without a base (a test that set the view by hand keeps it). */
    fun recomputeView() {
        val b = baseSet() ?: return
        val at = now()
        val allChanges = changes.all()
        val cat = catalogueItems()
        val r = Overlay.apply(b, changes.shown(), at, cat, clock()::localDate)
        // 30/4.4 steps nobody raised in time lapse on the phone's copy and are shown nowhere; a hard deadline's step stays and goes to the climb (30/4.2)
        val (reducedView, reduced) = PlanReducer.apply(r.view, at)
        // 86/0.4 Build `talks` and `history` from the phone's own records (RAISED entries and ledger rows).
        val view = PhoneLog.apply(reducedView, allChanges, settings.ledger(), cat, at)
        setLapsedHard(reduced.forClimb)
        val fresh = reduced.lapsed.filter { lapseKey(it) !in settings.lapsedSeen() }
        if (fresh.isNotEmpty()) {
            settings.addLapsedSeen(fresh.map(::lapseKey))
            // 40/4.2 a planned step that passed without being done is one push back for its item (the BuJo migration)
            if (settings.neglectStart > 0) settings.saveNeglect(fresh.fold(settings.neglect()) { acc, l -> acc.postponed(l.aboutId, b.intentions.firstOrNull { it.aboutId == l.aboutId }?.about.orEmpty(), at, b.intentions.firstOrNull { it.aboutId == l.aboutId }?.visibility ?: "normal") }.prune(at))
            JarvisLog.i("Plan", "${fresh.size} step(s) lapsed on the phone's copy")
        }
        // 30/7.3 each lapsed step is told to Gemini once, as a `lapsed` change, but only when the skill that wrote the graph can apply it (the handshake says so)
        if (wall() && Contract.supports(b.handshake, Contract.F_LAPSED)) {
            val sent = settings.lapsedSent()
            val toSend = Spoke.lapsedToSend(reduced.lapsed, settings.ledger(), sent, ::lapseKey)
            if (toSend.isNotEmpty()) { settings.addLapsedSent(toSend.map(::lapseKey)); lapseSink().lapsed(toSend) }
        }
        if (settings.skillPendingVerify && (b.handshake?.skillVersion ?: 0) >= Contract.EXPECTED_SKILL_VERSION) {
            settings.skillPendingVerify = false
        }
        workingSet.value = view
        copyReport.value = CopyReport(r.conflicts, r.orphans)
    }

    fun lapseKey(l: PlanReducer.Lapse) = l.moveId ?: "${l.aboutId}@${ReminderIdentity.minute(l.dueMs)}"

    /** A test seam: the base the real records would give (the view follows). */
    fun setBase(ws: WorkingSet, syncVersion: Long? = null) {
        setBaseSet(ws)
        setBase(PhoneCopy(emptyMap(), ws.readAt, ws.connection, ws.tz, syncVersion))
        recomputeView()
    }

    /** What the screens' old in-memory patches did, for the wall-off way: the view and the base change together (with no log they are the same). */
    fun patchWs(f: (WorkingSet) -> WorkingSet) {
        workingSet.value?.let { workingSet.value = f(it) }
        setBaseSet(baseSet()?.let(f))
    }

    /** 47/3.2 Patches cached Catalogue entries in place (used after direct !wall mutations). */
    fun patchCatalogue(f: (List<CatalogueEntry>) -> List<CatalogueEntry>) {
        catalogue.value.takeIf { it.connection == connectionKey() }?.let { cur ->
            catalogue.value = cur.copy(items = f(cur.items))
        }
    }

    /** 21/4.1 The log changed: the entries go to Gemini about two minutes after the last change (a burst of taps is one write), or at the next [flushQueue]. */
    fun schedulePhoneSend() {
        if (!wall()) return
        phoneSendJob()?.cancel()
        setPhoneSendJob(launchQuietly {
            delay(PhoneSync.SEND_DELAY_MS)
            sendPhoneChanges()
        })
    }

    /** 21/4.1 Sends the unsent entries as `PhoneChange` nodes (one write), or keeps them in the outbox when the graph cannot be reached. Returns how many were sent or queued. 86/0.4 RAISED and SPOKE stay local and are never sent. */
    suspend fun sendPhoneChanges(): Int {
        if (!wall() || !isGraphReady()) return 0
        // 143/1.1 Never send a change targeting an item created by a still-PROPOSED parent until that parent is approved.
        val blocked = PhoneChangeDeps.blockedByProposed(changes.all())
        val unsent = changes.unsent().filter { !it.queued && it.kind != ChangeKind.RAISED && it.kind != ChangeKind.SPOKE && it.id !in blocked }
        if (unsent.isEmpty()) return 0
        when (phoneWriter().add(unsent)) {
            PhoneChangesAdded.WRITTEN -> {
                setLastPhoneSendOkAt(now())
                changes.markSent(unsent.map { it.id })
            }
            PhoneChangesAdded.QUEUED -> changes.markQueued(unsent.map { it.id })
        }
        return unsent.size
    }

    /** Entries whose queued write has left the queue were sent. */
    fun markQueuedSent() {
        val waiting = queue.items().filter { it.kind == PhoneSync.KIND }.map { it.id }.toSet()
        val done = changes.all().filter { it.queued && "phone-changes:${it.id}" !in waiting }.map { it.id }
        if (done.isNotEmpty()) changes.markSent(done)
    }

    /**
     * 21/5.2 What the real records say about the phone's entries (read with the working set): the entries Gemini settled, and the Captures it filed. Applied and rejected leave the overlay (they
     * stay as history); needs-asking is flagged; a new `PhoneSync.version` says Gemini applied the log, so the catalogue and the journal are read again and the chat says what it did.
     */
    fun settleFromSync(info: PhoneSyncInfo?, before: Long?) {
        if (info == null) return
        val was = changes.all().associate { it.id to it.status }
        // 33/4.3 `sorted` is what older skills wrote for a filed Capture
        fun map(s: String) = when (s) { "applied", "filed", "sorted" -> ChangeStatus.APPLIED; "rejected", "discarded" -> ChangeStatus.REJECTED; "needs-asking" -> ChangeStatus.NEEDS_ASKING; else -> null }
        for (x in info.settled) {
            val existing = changes.get(x.id)
            if (existing?.kind == ChangeKind.RAISED || existing?.status == ChangeStatus.PROPOSED) continue // 86/0.4 RAISED stays unsettled; 140/1.1 PROPOSED waits for on-phone review
            map(x.status)?.let { changes.settle(x.id, it, x.note) }
        }
        for (c in changes.all()) {
            val st = c.capture?.let { info.captures[it] }?.let(::map) ?: continue
            if (c.transport == Transport.CAPTURE && c.status != ChangeStatus.PROPOSED) changes.settle(c.id, st, if (st == ChangeStatus.REJECTED) "Gemini found nothing to keep" else c.note)
        }
        val settledCaptures = info.captures.filterValues { map(it) in setOf(ChangeStatus.APPLIED, ChangeStatus.REJECTED) }.keys
        val hasSyncEvidence = info.version != null || info.captures.isNotEmpty()
        settings.settleHandedOverReady(settledCaptures, clearAll = info.capturesWaiting == 0)
        settings.settleChangesReady(settledCaptures, clearAll = info.capturesWaiting == 0 && hasSyncEvidence)
        val bumped = info.version != null && info.version != before
        // 138/1.1 Settle SENT entries only when info.settled explicitly reports applied/rejected/needs-asking for that entry's id.
        // An unknown id (e.g. a recreated database or missing write) stays SENT.
        if (info.capturesWaiting == 0 && info.unsettledChanges == 0 && hasSyncEvidence) {
            settings.clearResolvedWaiting(settledCaptures, clearAll = true, bumped = bumped)
        }
        if (info.capturesWaiting == 0 && info.unsettledChanges == 0 && settings.waiting().isEmpty()) {
            settings.clearHandedOverReady()
            settings.lastSplitNotice = null
            settings.clearPendingHandOffs()
        }
        val at = now()
        changes.prune(at)
        val newlySettled = changes.all().filter { was[it.id]?.let { w -> w != it.status } == true && (it.settled || it.status == ChangeStatus.NEEDS_ASKING) }
        if (newlySettled.isNotEmpty()) setLastSettledAt(at) // 33/4.4 an answer to a hand-off, even with no new Event
        // 33/5.1 a new settlement with no sync bump (an older skill) still means the records changed: the catalogue, the horizon and the journal are read again
        if (bumped || newlySettled.any { it.settled }) launchQuietly { refreshCatalogueIfStale(true); refreshHorizonIfStale(true); refreshJournal() }
        if (bumped) {
            val applied = newlySettled.count { it.status == ChangeStatus.APPLIED }
            val rejected = newlySettled.count { it.status == ChangeStatus.REJECTED }
            if (applied + rejected > 0) chats.note(Message.DECISION, "Gemini went through what this phone changed: $applied applied" + (if (rejected > 0) ", $rejected not applied" else "") + ". My copy now matches your memory.")
            else chats.note(Message.DECISION, "Gemini updated your memory: my copy now matches it.")
        }
    }

    /** 86/0.4 Jarvis raised the step about [about]: kept locally on the phone for 14 days so it is not raised again and feeds the phone log, never queued/sent to Neo4j. */
    fun recordRaised(about: String, answer: String, action: String? = null): String {
        val last = changes.all().lastOrNull { it.kind == ChangeKind.RAISED && it.target.id == about }
        val inView = currentWorkingSet()?.intentions?.firstOrNull { it.aboutId == about }
        val target = last?.target ?: ChangeTarget(about, "planned", inView?.about.orEmpty(), inView?.visibility ?: "normal")
        val spokeAt = settings.wakeLog().lastSpokeAt
        val values = buildMap {
            put(PhoneChange.ANSWER, answer)
            (inView?.moveId ?: last?.values?.get(PhoneChange.MOVE))?.let { put(PhoneChange.MOVE, it) }
            (action ?: inView?.action ?: last?.values?.get(PhoneChange.ACTION))?.let { put(PhoneChange.ACTION, it) }
        }
        val id = "raised:$about:$spokeAt" + if (answer == PhoneChange.RAISED_NOW) ":now" else ""
        changes.add(PhoneChange(
            id, now(), ChangeKind.RAISED, target, values, "Jarvis raised it", "wake",
            transport = Transport.LOCAL,
        ))
        recomputeView()
        return id
    }

    /**
     * 21/4.5 The words that ask Gemini to apply the phone's log: [ask.phone] in the skill listens for them. The prompt is the usual hand-off prompt with the count of what waits.
     */
    fun phoneChangesPrompt(): String {
        val n = phoneChangesWaiting()
        val request = "$PHONE_REQUEST: $n change${if (n == 1) "" else "s"} from the phone waiting"
        return HandOff.prompt(request, clock().nowForPrompt(), Source.TEXT, PHONE_WHY)
    }

    /** 21/4.5 "Check what the phone did": the changes are sent now, and the request goes to the Gemini tray with Gemini opened (the app or the web). Returns one line for the person. */
    suspend fun checkWhatThePhoneDid(target: GeminiTarget = GeminiTarget.DEFAULT): String {
        handOffHost() ?: return "This device cannot open Gemini."
        if (phoneChangesWaiting() == 0) return "Nothing changed on this phone is waiting for Gemini."
        try { sendPhoneChanges(); flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) { JarvisLog.w("Memory", "changes not sent before the check", e) }
        val n = phoneChangesWaiting()
        if (settings.waiting().none { it.text.startsWith(PHONE_REQUEST) }) addToTray("$PHONE_REQUEST: $n change${if (n == 1) "" else "s"} from the phone waiting", Source.TEXT, "phone changes: $PHONE_WHY", emptyList(), null)
        return copyWaiting(true, target)
    }

    /**
     * 21/3.6 Words that go to Gemini as a Capture (a journal entry, a note, shared text) also get an entry in the change log with the Capture's id and the transport CAPTURE: the Journal
     * screen and Today count them as waiting until the Capture's status says Gemini filed them (21/5.2). The Capture is named here, before it is written.
     */
    fun recordCapture(talk: Talk, kind: ChangeKind, source: String, target: ChangeTarget, words: String, values: Map<String, String> = emptyMap()) {
        val id = talk.captureId ?: SaidWords.newId().also { talk.captureId = it }
        // The words stay on the phone (a CAPTURE entry is never sent as a PhoneChange; the Capture carries them), so the screens can show what is waiting.
        changes.add(PhoneChange("capture:$id", now(), kind, target, mapOf(PhoneChange.TEXT to words.take(2000)) + values, "", source, capture = id, transport = Transport.CAPTURE))
        recomputeView()
    }

    /** 21/3.7 A reminder set by voice on an exact phone timer: recorded for Gemini (it may offer to file it as a Task). Only behind the wall; otherwise the old paths stand. */
    fun noteTimedReminder(text: String, atMs: Long) {
        if (!wall() || !enabled()) return
        changes.add(PhoneChange(
            SaidWords.newId(), now(), ChangeKind.TIMED_REMINDER, ChangeTarget(null, "reminder", text.take(120)),
            mapOf(PhoneChange.TEXT to text.take(200), PhoneChange.AT to atMs.toString()), text.take(200), "voice",
        ))
        recomputeView()
        schedulePhoneSend()
    }

    /** 21/3.6 Journal entries kept as Captures that Gemini has not filed yet, for the Journal screen. */
    fun pendingJournalFromLog(): List<JournalEntry> = changes.all().filter { it.kind == ChangeKind.JOURNAL && it.transport == Transport.CAPTURE && !it.settled }
        .sortedByDescending { it.at }.map { JournalEntry(it.id, it.values[PhoneChange.TEXT].orEmpty(), it.at, emptyList(), it.target.visibility, pending = true) }

    /**
     * 21/6.1 "Clean my phone copy": entries Gemini has not been sent (and local ones) are dropped, entries sent and not settled are withdrawn (Gemini is told not to apply them), the exact
     * alarms the phone entries set are cancelled, and the copy is read again from the real records (the base, the catalogue and the journal). Returns what was done in one line.
     */
    suspend fun cleanPhoneCopy(): String {
        val all = changes.all().filter { !it.settled }
        val sent = all.filter { it.status == ChangeStatus.SENT || it.status == ChangeStatus.NEEDS_ASKING || it.queued }.filter { it.transport == Transport.PHONE_CHANGE && it.kind != ChangeKind.WITHDRAW }
        // 140/1.1 + 143/1.1 Release unapproved held 'review' Captures back to 'new'; move partially approved ones to 'filed' so none stay in 'review'.
        val approvedCaptures = changes.all().filter { it.status != ChangeStatus.PROPOSED && it.values[PhoneChange.APPROVED_AT] != null }
            .mapNotNullTo(HashSet()) { it.capture }
        val heldCaptures = all.filter { it.status == ChangeStatus.PROPOSED }.mapNotNull { it.capture }.distinct()
        for (capId in heldCaptures) {
            if (capId in approvedCaptures) fileReviewCapture(capId) else releaseReviewCapture(capId)
        }
        for (c in all) {
            if (c.kind == ChangeKind.REMIND || c.kind == ChangeKind.FOLLOW_UP || c.kind == ChangeKind.LATER || c.kind == ChangeKind.WORKING_ON_IT) {
                val alarmId = c.target.id ?: if (c.kind == ChangeKind.REMIND) "${ChangeTarget.PHONE_PREFIX}${c.id}" else null
                alarmId?.let { cancelForAbout(it) }
            }
        }
        val dropped = all.filter { it.id !in sent.map { s -> s.id } && it.transport != Transport.CAPTURE }
        changes.remove { it.id in dropped.map { d -> d.id } }
        for (c in dropped) queue.remove("phone-changes:${c.id}")
        if (sent.isNotEmpty() && wall()) {
            val w = PhoneChange(SaidWords.newId(), now(), ChangeKind.WITHDRAW, ChangeTarget(null, "log", "withdrawn entries"), mapOf(PhoneChange.IDS to sent.joinToString(",") { it.id }), "cleaned on the phone", "today")
            changes.add(w)
            sendPhoneChanges()
        }
        recomputeView()
        refreshWorkingSet()
        launchQuietly { refreshCatalogueIfStale(true); refreshJournal() }
        planNextWake()
        return "Dropped ${dropped.size} change${if (dropped.size == 1) "" else "s"}" + (if (sent.isNotEmpty()) ", withdrew ${sent.size} that Gemini had not applied" else "") + ", and read your memory again."
    }

    /** 21/5.3 + 141/1.1 Withdraws one change Gemini has not applied together with every pending change that depends on an item it created (never silently dropping dependents). */
    suspend fun withdrawChange(id: String) {
        val c = changes.get(id) ?: return
        // 140/1.1 Withdrawing a PROPOSED entry rejects it locally and never sends WITHDRAW to Gemini.
        if (c.status == ChangeStatus.PROPOSED) { rejectReviewChange(id); return }
        if (c.settled) return
        val deps = PhoneChangeDeps.dependentsOf(id, changes.all())
        val toRemoveIds = HashSet<String>()
        val toWithdrawIds = ArrayList<String>()
        val toRejectProposedIds = ArrayList<String>()
        val toCancel = ArrayList<PhoneChange>()
        if (changes.undo(id)) {
            queue.remove("phone-changes:$id")
            toCancel += c
        } else {
            toWithdrawIds += id
        }
        for (d in deps) {
            when {
                d.status == ChangeStatus.PROPOSED -> toRejectProposedIds += d.id
                d.status == ChangeStatus.UNSENT && !d.queued && d.transport != Transport.CAPTURE -> {
                    toRemoveIds += d.id
                    toCancel += d
                }
                d.transport == Transport.PHONE_CHANGE -> {
                    toWithdrawIds += d.id
                }
            }
        }
        if (toRemoveIds.isNotEmpty()) {
            changes.remove { it.id in toRemoveIds }
            for (removedId in toRemoveIds) queue.remove("phone-changes:$removedId")
        }
        for (entry in toCancel) {
            val alarmId = when {
                entry.kind == ChangeKind.REMIND && entry.target.id == null -> ChangeTarget.phoneIdFor(entry.id)
                entry.kind == ChangeKind.REMIND || entry.kind == ChangeKind.LATER || entry.kind == ChangeKind.WORKING_ON_IT || entry.kind == ChangeKind.FOLLOW_UP -> entry.target.id
                else -> null
            }
            alarmId?.let(cancelForAbout)
        }
        for (propId in toRejectProposedIds) {
            rejectReviewChange(propId)
        }
        if (toWithdrawIds.isNotEmpty()) {
            changes.add(PhoneChange(SaidWords.newId(), now(), ChangeKind.WITHDRAW, ChangeTarget(null, "log", "withdrawn entry"), mapOf(PhoneChange.IDS to toWithdrawIds.joinToString(",")), "withdrawn on the phone", "today"))
        }
        recomputeView()
        if (toWithdrawIds.isNotEmpty()) sendPhoneChanges()
        planNextWake()
    }

    /** 21/3.1 + 141/1.1 Takes an unsent entry back (Undo on Today). Refuses if any dependent is already sent, queued, or proposed for review (use [withdrawChange]); otherwise removes unsent dependents together. */
    fun undoChange(id: String): Boolean {
        val c = changes.get(id) ?: return false
        val deps = PhoneChangeDeps.dependentsOf(id, changes.all())
        if (deps.any { it.status != ChangeStatus.UNSENT || it.queued || it.transport == Transport.CAPTURE }) return false
        val ok = changes.undo(id)
        if (ok) {
            queue.remove("phone-changes:$id")
            if (deps.isNotEmpty()) {
                val depIds = deps.mapTo(HashSet()) { it.id }
                changes.remove { it.id in depIds }
                for (depId in depIds) queue.remove("phone-changes:$depId")
            }
            for (entry in listOf(c) + deps) {
                val alarmId = when {
                    entry.kind == ChangeKind.REMIND && entry.target.id == null -> ChangeTarget.phoneIdFor(entry.id)
                    entry.kind == ChangeKind.REMIND || entry.kind == ChangeKind.LATER || entry.kind == ChangeKind.WORKING_ON_IT || entry.kind == ChangeKind.FOLLOW_UP -> entry.target.id
                    else -> null
                }
                alarmId?.let(cancelForAbout)
            }
            recomputeView()
            planNextWake()
        }
        return ok
    }

    /** Reads the working set again (one read). Keeps the last one when the read fails. Returns the new one, or null. */
    suspend fun refreshWorkingSet(): WorkingSet? {
        if (!isGraphReady()) return null
        val c = clock()
        val tz = currentWorkingSet()?.tz ?: c.zoneName()
        return try {
            val outbox: WriteOutboxPort = queue
            if (outbox.pendingWrites().any { it.kind == "knob" } || outbox.failedWrites().any { it.kind == "knob" }) {
                val dropped = outbox.dropKind("knob")
                if (dropped > 0) JarvisLog.i("Memory", "cleared $dropped stale inboxWall-blocked knob write(s)")
            }
            val tracked = (changes.all().mapNotNull { it.capture } + settings.changesReady().map { it.capture } + settings.handedOverReady().map { it.capture }).distinct().takeLast(200)
            // 33/4.1 + 143/1.1 Poll sent/needs-asking entries in rotating chunks so older entries are never starved past 100.
            val sentIds = nextSentPollChunk(changes.all())
            val wsRead = GraphWorkingSetRepository(graph)
                .readCopy(tz, tracked, sentIds, now(), connectionKey()) ?: return null
            // 21/2.2 the base is replaced whole by what the real records say; the phone's changes are laid over it again.
            val fresh = wsRead.workingSet
            val copy = wsRead.copy
            val before = base()?.syncVersion
            val planBefore = baseSet()
            val beforeMaxUpd = base()?.maxUpdatedMs ?: baseSet()?.maxUpdatedMs
            copyStore.save(copy)
            setBase(copy)
            setBaseSet(fresh)
            // 30/6.3 the ledger is rebuilt under what it has from the graph's outcome history, so a reinstall keeps what the person did
            if (fresh.history.isNotEmpty()) settings.ledger().let { l -> l.withHistory(fresh.history).let { m -> if (m !== l) settings.saveLedger(m) } }
            settleFromSync(fresh.sync, before)
            recomputeView()
            recoverOrphanedReviewCaptures()
            val syncBumped = fresh.sync?.version != null && fresh.sync!!.version != before
            val maxUpdChanged = fresh.maxUpdatedMs != null && fresh.maxUpdatedMs != beforeMaxUpd
            val forceGraph = syncBumped || maxUpdChanged
            refreshCatalogueIfStale(force = forceGraph)
            refreshHorizonIfStale(force = forceGraph)
            if (forceGraph) recomputeView()
            val ws = workingSet.value ?: fresh
            reconcileDeadlineShifts(ws, forceGraph)
            confirmBasics(ws)
            fillTimezone(ws)
            planBefore?.let { sayPlanChanges(it, ws) }
            onWorkingSet()?.invoke(ws)
            admitSuggestions()
            admitReviews()
            ws
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is GraphException) { noteGraphError(e); if (e.unreachable) setGraphDownAt(now()) }
            JarvisLog.w("Memory", "working set not read: ${e.message}")
            null
        }
    }

    /**
     * A profile with a name but no timezone gets the phone's: every date Jarvis writes (and the Gemini app's, which reads the profile) depends on it.
     * Written once through the outbox, only into the gap (never over a value that is there), and said in the chat. Without this runs would use the
     * phone's zone anyway (see [SkillRuntime.defaultZone]), but Gemini would not.
     */
    suspend fun fillTimezone(ws: WorkingSet) {
        if (wall() || !ws.ready || ws.profile.isEmpty() || ws.profile["timezone"] != null) return // 16/3.3: Gemini sets the profile
        val zone = clock().zoneName()
        if (zone == "UTC" || queue.items().any { it.id == "profile:timezone" }) return // no real zone known, or already on its way
        queue.add(ProfileWrites.timezone(zone, now()))
        chats.note(Message.DECISION, "Your profile had no timezone, so I set it to this phone's: $zone. Tell me if it is wrong.")
        try { flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) { JarvisLog.w("Memory", "timezone not sent", e) }
    }

    /** Reads the catalogue again when the copy is older than [Catalogue.MAX_AGE_MS] or from another database. Never throws. */
    suspend fun refreshCatalogueIfStale(force: Boolean = false) {
        val c = catalogue.value
        val key = connectionKey()
        val at = now()
        if (!force && c.connection == key && at - c.readAt < Catalogue.MAX_AGE_MS) return
        if (!isGraphReady()) return
        try {
            val items = GraphCatalogueRepository(graph).readAll()
            saveCatalogue(items, at, key)
            catalogue.value = Catalogue.Saved(items, at, key)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "catalogue not read: ${e.message}")
        }
    }

    /** 31/3.1 Reads the horizon again when it is older than [Horizon.MAX_AGE_MS] or from another database. Read-only, one statement. Never throws. */
    suspend fun refreshHorizonIfStale(force: Boolean = false) {
        val h = horizon.value
        val key = connectionKey()
        val at = now()
        if (!force && h.connection == key && at - h.readAt < Horizon.MAX_AGE_MS) return
        if (!isGraphReady()) return
        try {
            val fresh = GraphHorizonRepository(graph).readFull(at, key)
            saveHorizon(fresh)
            horizon.value = fresh
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "horizon not read: ${e.message}")
        }
    }

    /** 86/2.1 A change of plan made elsewhere: one bundled notice, at most [PlanChanges.PER_DAY] a day. The voice waits for a tap. */
    fun sayPlanChanges(before: WorkingSet, after: WorkingSet) {
        if (!settings.proactive || before.connection != after.connection) return
        val c = clock()
        val at = now()
        val day = c.localDate(at)
        val own = changes.all().filter { it.status != ChangeStatus.PROPOSED && at - it.ageAt < 86_400_000L }.mapNotNull { it.target.id }.toSet()
        val found = PlanChanges.between(before, after, { c.localDate(it) == day }, own)
        if (found.isEmpty() || settings.planChangeCount(day) >= PlanChanges.PER_DAY || wakeRules().isQuiet(c.hour(at))) return
        settings.countPlanChange(day)
        val text = "Your plan changed. " + found.take(3).joinToString("; ") { "${it.title}: ${it.words}" } + if (found.size > 3) "; and ${found.size - 3} more" else ""
        offerOrNotifyPlanChange(text)
    }

    /**
     * 142/1.1 O5 recovery: during the normal graph sync, find held `'review'` Captures (`by = 'phone'`)
     * older than [REVIEW_RECOVERY_MIN_AGE_MS] with no matching `PhoneChange` entry on this phone and no
     * pending/set-aside Capture, PhoneChange, or status write, and release each as `'new'` through the
     * existing `Inbox.setStatusWrite` path ([releaseReviewCapture]) so Gemini files it.
     */
    internal suspend fun recoverOrphanedReviewCaptures(): Int {
        if (!wall() || !isGraphReady()) return 0
        return try {
            val cutoff = now() - REVIEW_RECOVERY_MIN_AGE_MS
            val strandedIds = readReviewCaptureIds(cutoff)
            if (strandedIds.isEmpty()) return 0
            val knownOnPhone = knownReviewCaptureIds()
            var released = 0
            for (capId in strandedIds.distinct()) {
                if (capId.isBlank() || capId in knownOnPhone) continue
                releaseReviewCapture(capId)
                released++
            }
            if (released > 0) JarvisLog.i("OutboxReview", "recovered $released orphaned review capture(s) as 'new'")
            released
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("OutboxReview", "review capture recovery failed: ${e.message}")
            0
        }
    }

    private fun knownReviewCaptureIds(): Set<String> {
        val out = HashSet<String>()
        for (c in changes.all()) {
            c.capture?.takeIf { it.isNotBlank() }?.let(out::add)
            captureIdFromTalkChangeId(c.id)?.let(out::add)
        }
        val queued = queue.items() + queue.setAside()
        for (w in queued) {
            when (w.kind) {
                Inbox.STATUS_KIND -> {
                    val id = (w.params["id"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
                        ?: w.id.removePrefix("capture-status:")
                    if (id.isNotBlank()) out += id
                }
                Inbox.KIND -> {
                    val id = (w.params["id"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull ?: w.id
                    if (id.isNotBlank()) out += id
                }
                PhoneSync.KIND -> {
                    val arr = w.params["changes"] as? JsonArray
                    if (arr != null) {
                        for (el in arr) {
                            val obj = el as? JsonObject ?: continue
                            (obj["capture"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
                                ?.takeIf { it.isNotBlank() }?.let(out::add)
                            (obj["id"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
                                ?.let(::captureIdFromTalkChangeId)?.let(out::add)
                        }
                    }
                }
            }
            if (w.id.startsWith("capture-status:")) {
                val id = w.id.removePrefix("capture-status:")
                if (id.isNotBlank()) out += id
            }
        }
        return out
    }

    /** 143/1.1 Returns the next rotating chunk of `SENT`/`NEEDS_ASKING` phone-change ids so older entries are always polled. */
    internal fun nextSentPollChunk(all: List<PhoneChange>, chunkSize: Int = SENT_POLL_CHUNK): List<String> {
        val pending = all
            .filter { it.transport == Transport.PHONE_CHANGE && (it.status == ChangeStatus.SENT || it.status == ChangeStatus.NEEDS_ASKING) }
            .sortedWith(compareBy({ it.at }, { it.id }))
            .map { it.id }
        if (pending.isEmpty()) {
            sentPollOffset = 0
            return emptyList()
        }
        val size = pending.size
        if (size <= chunkSize) {
            sentPollOffset = 0
            return pending
        }
        val start = sentPollOffset % size
        val end = (start + chunkSize).coerceAtMost(size)
        val chunk = pending.subList(start, end).toList()
        sentPollOffset = if (end >= size) 0 else end
        return chunk
    }

    companion object {
        /** 142/1.1 Minimum age since a held `'review'` Capture ended before recovery may release it as `'new'`. */
        const val REVIEW_RECOVERY_MIN_AGE_MS = 10 * 60_000L

        /** 143/1.1 Maximum number of `SENT`/`NEEDS_ASKING` ids polled per working-set sync cycle. */
        const val SENT_POLL_CHUNK = 100

        /** Extracts `<captureId>` from a review proposal change id of shape `talk:<captureId>:<n>`. */
        internal fun captureIdFromTalkChangeId(id: String): String? {
            if (!id.startsWith("talk:")) return null
            val rest = id.removePrefix("talk:")
            val lastColon = rest.lastIndexOf(':')
            if (lastColon <= 0 || lastColon == rest.lastIndex) return null
            return rest.substring(0, lastColon).takeIf { it.isNotBlank() }
        }
    }
}
