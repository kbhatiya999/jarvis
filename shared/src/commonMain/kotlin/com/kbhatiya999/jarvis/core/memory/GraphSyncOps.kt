package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Memory.VoiceAsk
import com.kbhatiya999.jarvis.core.memory.Memory.Attempt
import com.kbhatiya999.jarvis.core.memory.Memory.CopyReport
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.GRAPH_RETRY_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_REQUEST
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_WHY
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.VOICE_CONTEXT_MAX
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.QUICK_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.DEEP_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.WAKE_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.LIGHT_TIMEOUT_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.HEAVY_TIMEOUT_MS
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
 * 76/5.5 The working set and the phone copy (recompute, patch, phone-send and settle, withdraw and undo, refresh of working set, catalogue and horizon) moved out of [Memory] as extensions; [Memory] keeps each public member as a one-line forwarder.
 */

/** Which database the phone reads now: a working set read from another one is stale. */
internal fun Memory.connectionKey() = if (settings.connectionMode == ConnectionMode.OAUTH) "mcp:" + settings.mcpUrl else "api:" + settings.neo4jUrl + "/" + settings.neo4jDatabase

/** The working set (the view: the base and the phone's changes), if it was read from the database the phone uses now. */
internal fun Memory.currentWorkingSetImpl(): com.kbhatiya999.jarvis.core.memory.local.WorkingSet? = workingSet.value?.takeIf { it.connection == connectionKey() }

/** 21/2.2 The view again, after the base was replaced or the log changed. Nothing without a base (a test that set the view by hand keeps it). */
internal fun Memory.recomputeViewImpl() {
    val b = baseSet ?: return
    val allChanges = changes.all()
    val catalogue = catalogueItems()
    val r = com.kbhatiya999.jarvis.core.memory.local.Overlay.apply(b, allChanges, now, catalogue, jarvis.agent.clock::localDate)
    // 30/4.4 steps nobody raised in time lapse on the phone's copy and are shown nowhere; a hard deadline's step stays and goes to the climb (30/4.2)
    val (reducedView, reduced) = PlanReducer.apply(r.view, now)
    // 86/0.4 Build `talks` and `history` from the phone's own records (RAISED entries and ledger rows).
    val view = com.kbhatiya999.jarvis.core.memory.local.PhoneLog.apply(reducedView, allChanges, settings.ledger(), catalogue, now)
    lapsedHard = reduced.forClimb
    val fresh = reduced.lapsed.filter { lapseKey(it) !in settings.lapsedSeen() }
    if (fresh.isNotEmpty()) {
        settings.addLapsedSeen(fresh.map(::lapseKey))
        // 40/4.2 a planned step that passed without being done is one push back for its item (the BuJo migration)
        if (settings.neglectStart > 0) settings.saveNeglect(fresh.fold(settings.neglect()) { acc, l -> acc.postponed(l.aboutId, b.intentions.firstOrNull { it.aboutId == l.aboutId }?.about.orEmpty(), now, b.intentions.firstOrNull { it.aboutId == l.aboutId }?.visibility ?: "normal") }.prune(now))
        JarvisLog.i("Plan", "${fresh.size} step(s) lapsed on the phone's copy")
    }
    // 30/7.3 each lapsed step is told to Gemini once, as a `lapsed` change, but only when the skill that wrote the graph can apply it (the handshake says so)
    if (wall && Contract.supports(b.handshake, Contract.F_LAPSED)) {
        val sent = settings.lapsedSent()
        val toSend = Spoke.lapsedToSend(reduced.lapsed, settings.ledger(), sent, ::lapseKey)
        if (toSend.isNotEmpty()) { settings.addLapsedSent(toSend.map(::lapseKey)); lapseSink.lapsed(toSend) }
    }
    if (settings.skillPendingVerify && (b.handshake?.skillVersion ?: 0) >= Contract.EXPECTED_SKILL_VERSION) {
        settings.skillPendingVerify = false
    }
    workingSet.value = view
    copyReport.value = CopyReport(r.conflicts, r.orphans)
}

internal fun Memory.lapseKey(l: PlanReducer.Lapse) = l.moveId ?: "${l.aboutId}@${ReminderIdentity.minute(l.dueMs)}"

/** A test seam: the base the real records would give (the view follows). */
internal fun Memory.setBaseImpl(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet, syncVersion: Long? = null) {
    baseSet = ws
    base = com.kbhatiya999.jarvis.core.memory.local.PhoneCopy(emptyMap(), ws.readAt, ws.connection, ws.tz, syncVersion)
    recomputeView()
}

/** What the screens' old in-memory patches did, for the wall-off way: the view and the base change together (with no log they are the same). */
internal fun Memory.patchWsImpl(f: (com.kbhatiya999.jarvis.core.memory.local.WorkingSet) -> com.kbhatiya999.jarvis.core.memory.local.WorkingSet) {
    workingSet.value?.let { workingSet.value = f(it) }
    baseSet = baseSet?.let(f)
}

/** 47/3.2 Patches cached Catalogue entries in place (used after direct !wall mutations). */
internal fun Memory.patchCatalogueImpl(f: (List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry>) -> List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry>) {
    catalogue.value.takeIf { it.connection == connectionKey() }?.let { cur ->
        catalogue.value = cur.copy(items = f(cur.items))
    }
}

/** 21/4.1 The log changed: the entries go to Gemini about two minutes after the last change (a burst of taps is one write), or at the next [flushQueue]. */
internal fun Memory.schedulePhoneSendImpl() {
    if (!wall) return
    phoneSendJob?.cancel()
    phoneSendJob = launchQuietly {
        kotlinx.coroutines.delay(PhoneSync.SEND_DELAY_MS)
        sendPhoneChanges()
    }
}

/** 21/4.1 Sends the unsent entries as `PhoneChange` nodes (one write), or keeps them in the outbox when the graph cannot be reached. Returns how many were sent or queued. 86/0.4 RAISED and SPOKE stay local and are never sent. */
internal suspend fun Memory.sendPhoneChangesImpl(): Int {
    if (!wall || !settings.neo4jConfigured || !settings.graphReady) return 0
    val unsent = changes.unsent().filter { !it.queued && it.kind != ChangeKind.RAISED && it.kind != ChangeKind.SPOKE }
    if (unsent.isEmpty()) return 0
    when (phoneWriter.add(unsent)) {
        PhoneChangesAdded.WRITTEN -> {
            lastPhoneSendOkAt = now
            changes.markSent(unsent.map { it.id })
        }
        PhoneChangesAdded.QUEUED -> changes.markQueued(unsent.map { it.id })
    }
    return unsent.size
}

/** Entries whose queued write has left the queue were sent. */
internal fun Memory.markQueuedSent() {
    val waiting = queue.items().filter { it.kind == PhoneSync.KIND }.map { it.id }.toSet()
    val done = changes.all().filter { it.queued && "phone-changes:${it.id}" !in waiting }.map { it.id }
    if (done.isNotEmpty()) changes.markSent(done)
}

/**
 * 21/5.2 What the real records say about the phone's entries (read with the working set): the entries Gemini settled, and the Captures it filed. Applied and rejected leave the overlay (they
 * stay as history); needs-asking is flagged; a new `PhoneSync.version` says Gemini applied the log, so the catalogue and the journal are read again and the chat says what it did.
 */
internal fun Memory.settleFromSync(info: com.kbhatiya999.jarvis.core.memory.local.PhoneSyncInfo?, before: Long?) {
    if (info == null) return
    val was = changes.all().associate { it.id to it.status }
    // 33/4.3 `sorted` is what older skills wrote for a filed Capture
    fun map(s: String) = when (s) { "applied", "filed", "sorted" -> ChangeStatus.APPLIED; "rejected", "discarded" -> ChangeStatus.REJECTED; "needs-asking" -> ChangeStatus.NEEDS_ASKING; else -> null }
    for (x in info.settled) {
        if (changes.get(x.id)?.kind == ChangeKind.RAISED) continue // 86/0.4 RAISED stays unsettled on the phone for 14 days
        map(x.status)?.let { changes.settle(x.id, it, x.note) }
    }
    for (c in changes.all()) {
        val st = c.capture?.let { info.captures[it] }?.let(::map) ?: continue
        if (c.transport == Transport.CAPTURE) changes.settle(c.id, st, if (st == ChangeStatus.REJECTED) "Gemini found nothing to keep" else c.note)
    }
    val settledCaptures = info.captures.filterValues { map(it) in setOf(ChangeStatus.APPLIED, ChangeStatus.REJECTED) }.keys
    val hasSyncEvidence = info.version != null || info.captures.isNotEmpty()
    settings.settleHandedOverReady(settledCaptures, clearAll = info.capturesWaiting == 0)
    settings.settleChangesReady(settledCaptures, clearAll = info.capturesWaiting == 0 && hasSyncEvidence)
    val bumped = info.version != null && info.version != before
    // 46/1.3 + 67/2 If Neo4j reports zero unsettled :PhoneChange nodes, settle any local SENT changes (and sent-era UNSENT LAPSED) no longer waiting in the graph.
    // 86/0.4 RAISED and SPOKE are never marked settled because of the graph; RAISED stays on the phone for 14 days.
    if (info.unsettledChanges == 0) {
        for (c in changes.all()) {
            if (c.kind == ChangeKind.RAISED || c.kind == ChangeKind.SPOKE) continue
            if (c.status == ChangeStatus.SENT || (c.kind == ChangeKind.LAPSED && c.status == ChangeStatus.UNSENT && lastPhoneSendOkAt > 0L && c.at <= lastPhoneSendOkAt)) {
                changes.settle(c.id, ChangeStatus.APPLIED, c.note)
            }
        }
    }
    if (info.capturesWaiting == 0 && info.unsettledChanges == 0 && hasSyncEvidence) {
        settings.clearResolvedWaiting(settledCaptures, clearAll = true, bumped = bumped)
    }
    if (info.capturesWaiting == 0 && info.unsettledChanges == 0 && settings.waiting().isEmpty()) {
        settings.clearHandedOverReady()
        settings.lastSplitNotice = null
        settings.clearPendingHandOffs()
    }
    changes.prune(now)
    val newlySettled = changes.all().filter { was[it.id]?.let { w -> w != it.status } == true && (it.settled || it.status == ChangeStatus.NEEDS_ASKING) }
    if (newlySettled.isNotEmpty()) lastSettledAt = now // 33/4.4 an answer to a hand-off, even with no new Event
    // 33/5.1 a new settlement with no sync bump (an older skill) still means the records changed: the catalogue, the horizon and the journal are read again
    if (bumped || newlySettled.any { it.settled }) launchQuietly { refreshCatalogueIfStale(force = true); refreshHorizonIfStale(force = true); refreshJournal() }
    if (bumped) {
        val applied = newlySettled.count { it.status == ChangeStatus.APPLIED }
        val rejected = newlySettled.count { it.status == ChangeStatus.REJECTED }
        if (applied + rejected > 0) jarvis.chats.note(Message.DECISION, "Gemini went through what this phone changed: $applied applied" + (if (rejected > 0) ", $rejected not applied" else "") + ". My copy now matches your memory.")
        else jarvis.chats.note(Message.DECISION, "Gemini updated your memory: my copy now matches it.")
    }
}

/** 86/0.4 Jarvis raised the step about [about]: kept locally on the phone for 14 days so it is not raised again and feeds the phone log, never queued/sent to Neo4j. */
internal fun Memory.recordRaised(about: String, answer: String, action: String? = null): String {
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
        id, now, ChangeKind.RAISED, target, values, "Jarvis raised it", "wake",
        transport = Transport.LOCAL,
    ))
    recomputeView()
    return id
}

/**
 * 21/4.5 The words that ask Gemini to apply the phone's log: [ask.phone] in the skill listens for them. The prompt is the usual hand-off prompt with the count of what waits.
 */
internal fun Memory.phoneChangesPromptImpl(): String {
    val n = phoneChangesWaiting()
    val request = "$PHONE_REQUEST: $n change${if (n == 1) "" else "s"} from the phone waiting"
    return HandOff.prompt(request, jarvis.agent.clock.nowForPrompt(), Source.TEXT, PHONE_WHY)
}

/** 21/4.5 "Check what the phone did": the changes are sent now, and the request goes to the Gemini tray with Gemini opened (the app or the web). Returns one line for the person. */
internal suspend fun Memory.checkWhatThePhoneDidImpl(target: GeminiTarget = GeminiTarget.DEFAULT): String {
    val host = handOffHost ?: return "This device cannot open Gemini."
    if (phoneChangesWaiting() == 0) return "Nothing changed on this phone is waiting for Gemini."
    try { sendPhoneChanges(); flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) { JarvisLog.w("Memory", "changes not sent before the check", e) }
    val n = phoneChangesWaiting()
    if (settings.waiting().none { it.text.startsWith(PHONE_REQUEST) }) addToTray("$PHONE_REQUEST: $n change${if (n == 1) "" else "s"} from the phone waiting", Source.TEXT, "phone changes: $PHONE_WHY", emptyList(), null)
    return copyWaiting(interactive = true, target = target)
}

/**
 * 21/3.6 Words that go to Gemini as a Capture (a journal entry, a note, shared text) also get an entry in the change log with the Capture's id and the transport CAPTURE: the Journal
 * screen and Today count them as waiting until the Capture's status says Gemini filed them (21/5.2). The Capture is named here, before it is written.
 */
internal fun Memory.recordCaptureImpl(talk: com.kbhatiya999.jarvis.core.Talk, kind: ChangeKind, source: String, target: ChangeTarget, words: String, values: Map<String, String> = emptyMap()) {
    val id = talk.captureId ?: SaidWords.newId().also { talk.captureId = it }
    // The words stay on the phone (a CAPTURE entry is never sent as a PhoneChange; the Capture carries them), so the screens can show what is waiting.
    changes.add(PhoneChange("capture:$id", now, kind, target, mapOf(PhoneChange.TEXT to words.take(2000)) + values, "", source, capture = id, transport = Transport.CAPTURE))
    recomputeView()
}

/** 21/3.7 A reminder set by voice on an exact phone timer: recorded for Gemini (it may offer to file it as a Task). Only behind the wall; otherwise the old paths stand. */
internal fun Memory.noteTimedReminderImpl(text: String, atMs: Long) {
    if (!wall || !enabled) return
    changes.add(PhoneChange(
        SaidWords.newId(), now, ChangeKind.TIMED_REMINDER, ChangeTarget(null, "reminder", text.take(120)),
        mapOf(PhoneChange.TEXT to text.take(200), PhoneChange.AT to atMs.toString()), text.take(200), "voice",
    ))
    recomputeView()
    schedulePhoneSend()
}

/** 21/3.6 Journal entries kept as Captures that Gemini has not filed yet, for the Journal screen. */
internal fun Memory.pendingJournalFromLog(): List<JournalEntry> = changes.all().filter { it.kind == ChangeKind.JOURNAL && it.transport == Transport.CAPTURE && !it.settled }
    .sortedByDescending { it.at }.map { JournalEntry(it.id, it.values[PhoneChange.TEXT].orEmpty(), it.at, emptyList(), it.target.visibility, pending = true) }

/**
 * 21/6.1 "Clean my phone copy": entries Gemini has not been sent (and local ones) are dropped, entries sent and not settled are withdrawn (Gemini is told not to apply them), the exact
 * alarms the phone entries set are cancelled, and the copy is read again from the real records (the base, the catalogue and the journal). Returns what was done in one line.
 */
internal suspend fun Memory.cleanPhoneCopyImpl(): String {
    val all = changes.all().filter { !it.settled }
    val sent = all.filter { it.status == ChangeStatus.SENT || it.status == ChangeStatus.NEEDS_ASKING || it.queued }.filter { it.transport == Transport.PHONE_CHANGE && it.kind != ChangeKind.WITHDRAW }
    for (c in all) if (c.kind == ChangeKind.REMIND || c.kind == ChangeKind.FOLLOW_UP || c.kind == ChangeKind.LATER || c.kind == ChangeKind.WORKING_ON_IT) c.target.id?.let { jarvis.agent.timedReminders.cancelForAbout(it) }
    val dropped = all.filter { it.id !in sent.map { s -> s.id } && it.transport != Transport.CAPTURE }
    changes.remove { it.id in dropped.map { d -> d.id } }
    for (c in dropped) queue.remove("phone-changes:${c.id}")
    if (sent.isNotEmpty() && wall) {
        val w = PhoneChange(SaidWords.newId(), now, ChangeKind.WITHDRAW, ChangeTarget(null, "log", "withdrawn entries"), mapOf(PhoneChange.IDS to sent.joinToString(",") { it.id }), "cleaned on the phone", "today")
        changes.add(w)
        sendPhoneChanges()
    }
    recomputeView()
    refreshWorkingSet()
    launchQuietly { refreshCatalogueIfStale(force = true); refreshJournal() }
    planNextWake()
    return "Dropped ${dropped.size} change${if (dropped.size == 1) "" else "s"}" + (if (sent.isNotEmpty()) ", withdrew ${sent.size} that Gemini had not applied" else "") + ", and read your memory again."
}

/** 21/5.3 Withdraws one change Gemini has not applied (a conflict or an orphan, or one the person no longer wants). */
internal suspend fun Memory.withdrawChangeImpl(id: String) {
    val c = changes.get(id) ?: return
    if (changes.undo(id)) { queue.remove("phone-changes:$id"); recomputeView(); return }
    if (c.settled) return
    changes.add(PhoneChange(SaidWords.newId(), now, ChangeKind.WITHDRAW, ChangeTarget(null, "log", "withdrawn entry"), mapOf(PhoneChange.IDS to id), "withdrawn on the phone", "today"))
    recomputeView()
    sendPhoneChanges()
}

/** 21/3.1 Takes an unsent entry back (Undo on Today). True when it was still unsent. */
internal fun Memory.undoChangeImpl(id: String): Boolean {
    val c = changes.get(id)
    val ok = changes.undo(id)
    if (ok) {
        queue.remove("phone-changes:$id")
        c?.target?.id?.takeIf { c.kind == ChangeKind.REMIND || c.kind == ChangeKind.LATER || c.kind == ChangeKind.WORKING_ON_IT || c.kind == ChangeKind.FOLLOW_UP }?.let { jarvis.agent.timedReminders.cancelForAbout(it) }
        recomputeView()
        planNextWake()
    }
    return ok
}

/** Reads the working set again (one read). Keeps the last one when the read fails. Returns the new one, or null. */
internal suspend fun Memory.refreshWorkingSetImpl(): com.kbhatiya999.jarvis.core.memory.local.WorkingSet? {
    if (!settings.neo4jConfigured || !settings.graphReady) return null
    val tz = currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName()
    return try {
        val outbox: com.kbhatiya999.jarvis.domain.WriteOutboxPort = queue
        if (outbox.pendingWrites().any { it.kind == "knob" } || outbox.failedWrites().any { it.kind == "knob" }) {
            val dropped = outbox.dropKind("knob")
            if (dropped > 0) JarvisLog.i("Memory", "cleared $dropped stale inboxWall-blocked knob write(s)")
        }
        val tracked = (changes.all().mapNotNull { it.capture } + settings.changesReady().map { it.capture } + settings.handedOverReady().map { it.capture }).distinct().takeLast(200)
        // 33/4.1 the entries sent and not seen settled are asked for by id, whatever their age
        val sentIds = changes.all().filter { it.transport == Transport.PHONE_CHANGE && (it.status == ChangeStatus.SENT || it.status == ChangeStatus.NEEDS_ASKING) }.sortedBy { it.at }.map { it.id }.takeLast(100)
        val row = com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.readRow(graph, tz, tracked, sentIds) ?: return null
        // 21/2.2 the base is replaced whole by what the real records say; the phone's changes are laid over it again.
        val fresh = com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.fromRow(row, now, connectionKey(), tz)
        val copy = com.kbhatiya999.jarvis.core.memory.local.PhoneCopy(row, fresh.readAt, fresh.connection, fresh.tz, fresh.sync?.version, fresh.maxUpdatedMs)
        val before = base?.syncVersion
        val planBefore = baseSet
        val beforeMaxUpd = base?.maxUpdatedMs ?: baseSet?.maxUpdatedMs
        copyStore.save(copy)
        base = copy
        baseSet = fresh
        // 30/6.3 the ledger is rebuilt under what it has from the graph's outcome history, so a reinstall keeps what the person did
        if (fresh.history.isNotEmpty()) settings.ledger().let { l -> l.withHistory(fresh.history).let { m -> if (m !== l) settings.saveLedger(m) } }
        settleFromSync(fresh.sync, before)
        recomputeView()
        val syncBumped = fresh.sync?.version != null && fresh.sync!!.version != before
        val maxUpdChanged = fresh.maxUpdatedMs != null && fresh.maxUpdatedMs != beforeMaxUpd
        val forceGraph = syncBumped || maxUpdChanged
        refreshCatalogueIfStale(force = forceGraph)
        refreshHorizonIfStale(force = forceGraph)
        if (forceGraph) recomputeView()
        val ws = workingSet.value ?: fresh
        reconcileDeadlineShifts(ws, forcePlan = forceGraph)
        confirmBasics(ws)
        fillTimezone(ws)
        planBefore?.let { sayPlanChanges(it, ws) }
        onWorkingSet?.invoke(ws)
        admitSuggestions()
        admitReviews()
        ws
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is GraphException) { noteGraphError(e); if (e.unreachable) graphDownAt = now }
        JarvisLog.w("Memory", "working set not read: ${e.message}")
        null
    }
}

/**
 * A profile with a name but no timezone gets the phone's: every date Jarvis writes (and the Gemini app's, which reads the profile) depends on it.
 * Written once through the outbox, only into the gap (never over a value that is there), and said in the chat. Without this runs would use the
 * phone's zone anyway (see [SkillRuntime.defaultZone]), but Gemini would not.
 */
internal suspend fun Memory.fillTimezone(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet) {
    if (wall || !ws.ready || ws.profile.isEmpty() || ws.profile["timezone"] != null) return // 16/3.3: Gemini sets the profile
    val zone = jarvis.agent.clock.zoneName()
    if (zone == "UTC" || queue.items().any { it.id == "profile:timezone" }) return // no real zone known, or already on its way
    queue.add(com.kbhatiya999.jarvis.core.memory.local.ProfileWrites.timezone(zone, now))
    jarvis.chats.note(Message.DECISION, "Your profile had no timezone, so I set it to this phone's: $zone. Tell me if it is wrong.")
    try { flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) { JarvisLog.w("Memory", "timezone not sent", e) }
}

/** Reads the catalogue again when the copy is older than [Catalogue.MAX_AGE_MS] or from another database. Never throws. */
internal suspend fun Memory.refreshCatalogueIfStaleImpl(force: Boolean = false) {
    val c = catalogue.value
    if (!force && c.connection == connectionKey() && now - c.readAt < com.kbhatiya999.jarvis.core.memory.local.Catalogue.MAX_AGE_MS) return
    if (!settings.neo4jConfigured || !settings.graphReady) return
    try {
        val items = com.kbhatiya999.jarvis.core.memory.local.Catalogue.read(graph)
        com.kbhatiya999.jarvis.core.memory.local.Catalogue.save(jarvis.platform, items, now, connectionKey())
        catalogue.value = com.kbhatiya999.jarvis.core.memory.local.Catalogue.Saved(items, now, connectionKey())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        JarvisLog.w("Memory", "catalogue not read: ${e.message}")
    }
}

/** 31/3.1 Reads the horizon again when it is older than [Horizon.MAX_AGE_MS] or from another database. Read-only, one statement. Never throws. */
internal suspend fun Memory.refreshHorizonIfStaleImpl(force: Boolean = false) {
    val h = horizon.value
    if (!force && h.connection == connectionKey() && now - h.readAt < com.kbhatiya999.jarvis.core.memory.local.Horizon.MAX_AGE_MS) return
    if (!settings.neo4jConfigured || !settings.graphReady) return
    try {
        val fresh = com.kbhatiya999.jarvis.core.memory.local.Horizon.read(graph, now, connectionKey())
        com.kbhatiya999.jarvis.core.memory.local.Horizon.saveHorizon(jarvis.platform, fresh)
        horizon.value = fresh
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        JarvisLog.w("Memory", "horizon not read: ${e.message}")
    }
}

/** 86/2.1 A change of plan made elsewhere: one bundled notice, at most [PlanChanges.PER_DAY] a day. The voice waits for a tap. */
internal fun Memory.sayPlanChanges(before: com.kbhatiya999.jarvis.core.memory.local.WorkingSet, after: com.kbhatiya999.jarvis.core.memory.local.WorkingSet) {
    if (!settings.proactive || before.connection != after.connection) return
    val clock = jarvis.agent.clock
    val day = clock.localDate(now)
    val own = changes.all().filter { now - it.at < 86_400_000L }.mapNotNull { it.target.id }.toSet()
    val found = PlanChanges.between(before, after, { clock.localDate(it) == day }, own)
    if (found.isEmpty() || settings.planChangeCount(day) >= PlanChanges.PER_DAY || wakeRules().isQuiet(clock.hour(now))) return
    settings.countPlanChange(day)
    val text = "Your plan changed. " + found.take(3).joinToString("; ") { "${it.title}: ${it.words}" } + if (found.size > 3) "; and ${found.size - 3} more" else ""
    proactiveHost?.offerTalk(text, text) ?: jarvis.platform.notify("Jarvis", text)
}
