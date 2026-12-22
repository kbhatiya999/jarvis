package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Memory.Companion.NEGLECT_REPEAT_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_WHY
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_REQUEST
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.JOURNAL_SORT_REQUEST
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.SORT_REQUEST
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
 * 76/5.10 Queue hygiene and the hand-over backlog (clear synced, deadline shifts, failed writes, basics due, the backlog) moved out of [Memory] as extensions; [Memory] keeps each public member as a one-line forwarder.
 */

/** 67/2 One-tap queue hygiene action on `QueueStrip` when local count > 0 while remote unsettled count is 0. */
internal fun Memory.clearSyncedQueueImpl() {
    val ws = currentWorkingSet()
    val sync = ws?.sync
    if ((sync?.capturesWaiting ?: 0) > 0 || (sync?.unsettledChanges ?: 0) > 0) return
    settings.clearChangesReady()
    settings.clearHandedOverReady()
    settings.clearWaiting()
    settings.clearPendingHandOffs()
    settings.lastSplitNotice = null
    for (c in changes.all()) {
        // 86/0.4 RAISED stays unsettled on the phone for 14 days and never waits on Gemini.
        if (!c.settled && c.kind != ChangeKind.RAISED) changes.settle(c.id, ChangeStatus.APPLIED, c.note)
    }
    changes.prune(now)
    recomputeView()
}

/** Small Win #9 / Quick Win Patch: Syncs `AttentionPacer` deadline fingerprints, cancels stale pre-nudge alarms, and refreshes wake timers on `PhoneSync` shifts. */
internal fun Memory.reconcileDeadlineShiftsImpl(
    ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet,
    forcePlan: Boolean = false,
) {
    val curPacer = settings.attentionPacer()
    val syncedPacer = AttentionPacer.syncDeadlines(curPacer, ws.deadlines, now)
    if (syncedPacer !== curPacer) settings.saveAttentionPacer(syncedPacer)
    var cancelledAny = 0
    ws.deadlines.forEach { d ->
        val nudge = d.nextNudgeMs
        if (nudge != null && nudge > now && (d.dueMs == null || d.dueMs!! > now)) {
            JarvisLog.i("Attention", "deferred deadline ${d.code ?: d.id} (${d.title.take(40)}) until ${jarvis.agent.clock.describe(nudge)}")
            cancelledAny += jarvis.agent.timedReminders.cancelBefore(d.id, nudge)
        }
    }
    if (forcePlan || cancelledAny > 0) {
        planNextWake()
    }
}

/** Retries local writes set aside in [WriteQueue.FAILED] by moving them back to the outbox and flushing. */
internal suspend fun Memory.retryFailedWritesImpl(outbox: com.kbhatiya999.jarvis.domain.WriteOutboxPort = queue): Int =
    outbox.retryFailed().also { if (it > 0) flushQueue() }

/** Discards local writes set aside in [WriteQueue.FAILED]. */
internal suspend fun Memory.dismissFailedWritesImpl(outbox: com.kbhatiya999.jarvis.domain.WriteOutboxPort = queue): Int =
    outbox.dismissFailed()

/** Small Win #9: Legacy `:Basics` is only consulted when neither `Person {id:'me'}.anchors` nor local phone anchors exist. */
internal fun Memory.legacyBasicsNeeded(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet): Boolean =
    ws.personAnchors.isEmpty() && settings.phoneAnchors().isEmpty()

/** 38/2.2 The Basics are older than [Basics.STALE_MS] (or missing) in the copy the phone holds, and a refresh was not asked for within [Basics.REPEAT_GUARD_MS]. Unknown (memory not read yet): not due. */
internal fun Memory.basicsDue(): Boolean {
    val ws = currentWorkingSet() ?: return false
    if (!legacyBasicsNeeded(ws)) return false
    return Basics.state(ws.basicsAtMs, now) != Basics.State.FRESH && settings.pendingHandOffs().none { it.request == Basics.REQUEST && now - it.at < Basics.REPEAT_GUARD_MS }
}

/** 38/2.2 Something would go out with Hand over: what the card counts, the unsorted, the unsorted journal, or Basics that are due (the tab's button says "Open Gemini" when this is false). */
internal fun Memory.toHandOverImpl(): Boolean {
    val ws = currentWorkingSet()
    return backlog().any || (ws != null && (ws.unsortedRaw + ws.unsortedInbox > 0 || ws.unsortedJournal > 0)) || basicsDue()
}

/** 38/2.1 How many of the phone's changes Gemini must apply ([PhoneChange.forGemini]): the one number the card, the hand-over and its request use. */
internal fun Memory.phoneChangesWaitingImpl(): Int = changes.all().count { it.forGemini }

/**
 * 38/2.2 The one button of the Gemini tab: **everything that needs sorting goes in one hand-off, with no Queue first.** In this order: (1) the phone's changes are written to the graph (awaited: when that fails
 * they are not claimed as waiting, and the line says so); (2) the requests the Queue buttons make, made here when they are not queued yet: the talks (the named Capture ids the phone knows, then the
 * graph's own count of Captures waiting), the phone's changes, the unsorted, the journal, and the Basics when they are older than [Basics.STALE_MS] and not asked for lately; (3) the person's own requests in the
 * tray come after. They go out as one bundle ([copyWaiting]); what does not fit ([Offload.BUNDLE_MAX_ITEMS]) stays in the tray and the line names it. Not interactive: only queued and the tab is offered
 * (36/3.1). The person started it, so what it brings (Open Gemini, the helper's notices) is posted. Returns one line to tell them.
 */
internal suspend fun Memory.handOffBacklogImpl(target: GeminiTarget = GeminiTarget.DEFAULT, interactive: Boolean = true, copyOnly: Boolean = false, autoReturn: Boolean = false): String {
    val host = handOffHost ?: return "This device cannot open Gemini."
    // 1. the phone's changes reach the graph first: Gemini reads the graph the moment it starts
    var unsentNote: String? = null
    if (phoneChangesWaiting() > 0) {
        try { sendPhoneChanges(); flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) { JarvisLog.w("Memory", "changes not sent before the hand-off", e) }
        val notIn = changes.all().count { it.forGemini && it.status == ChangeStatus.UNSENT }
        if (notIn > 0) unsentNote = "$notIn change${if (notIn == 1) "" else "s"} from the phone could not be written to your memory yet (no connection), so they stay on the phone and are not part of this hand-over."
    }
    val inGraph = changes.all().count { it.forGemini && it.status == ChangeStatus.SENT }
    // 2. everything that waits, as the requests the skill listens for. They are rebuilt now (counts and ids move) and go first; the person's own requests follow.
    val derived = ArrayList<TrayItem>()
    fun derive(text: String, why: String) { derived += TrayItem("t$now-${derived.size}", text, now, Source.SYNC, why, emptyList(), null) }
    val ready = settings.changesReady()
    val ws = currentWorkingSet()
    val graphTalks = ws?.sync?.capturesWaiting ?: 0
    // a journal entry or a note is a Capture too: its id is known on the phone while it waits
    val extraIds = changes.all().filter { it.transport == Transport.CAPTURE && it.waiting }.sortedBy { it.at }.mapNotNull { it.capture }
    if (ready.isNotEmpty() || extraIds.isNotEmpty() || graphTalks > 0) {
        derive(if (ready.isEmpty() && extraIds.isEmpty()) ChangesReady.waitingRequest(graphTalks) else ChangesReady.request(ready, extraIds, graphTalks), "talks waiting: ${ChangesReady.WHY}")
    }
    if (inGraph > 0) derive("$PHONE_REQUEST: $inGraph change${if (inGraph == 1) "" else "s"} from the phone waiting", "phone changes: $PHONE_WHY")
    if (ws != null && ws.unsortedRaw + ws.unsortedInbox > 0) derive(SORT_REQUEST, "deep: sorting what was captured")
    if (ws != null && ws.unsortedJournal > 0) derive(JOURNAL_SORT_REQUEST, "deep: sorting the journal")
    if (basicsDue()) {
        derive(Basics.REQUEST, "basics refresh: older than ${Basics.STALE_MS / 3_600_000L} hours or missing")
        settings.basicsRequestedAt = now
    }
    // 40/4.2 what is neglected (asked or pushed back at the threshold) goes with the hand-over, once per change of the list (and at most every three days), only when the skill that is pasted can handle it
    if (Contract.supports(ws?.handshake, Contract.F_NEGLECT)) {
        val store = settings.neglect()
        val th = settings.neglectThreshold
        val sig = Neglect.signature(store, th)
        if (sig.isNotEmpty() && (sig != settings.neglectSent || now - settings.neglectSentAt >= NEGLECT_REPEAT_MS)) {
            Neglect.handOver(store, th, now, jarvis.agent.clock::localDate)?.let { derive(it, "neglect: items asked or pushed back $th or more times, ask the person") }
            settings.neglectSent = sig; settings.neglectSentAt = now
        }
    }
    val derivedTexts = derived.map { it.text }.toSet()
    val mine = settings.waiting().filter { t -> t.text !in derivedTexts && !t.text.startsWith(ChangesReady.REQUEST) && !t.text.startsWith(PHONE_REQUEST) && !t.text.startsWith(Neglect.REQUEST) }
    settings.clearWaiting()
    (derived + mine).forEach { settings.addWaiting(it) }
    if (ready.isNotEmpty()) settings.addHandedOverReady(ready)
    settings.clearChangesReady(); host.clearChangesReady()
    val note = copyWaiting(interactive, target, copyOnly = copyOnly, autoReturn = autoReturn)
    return listOfNotNull(note, unsentNote).joinToString(" ")
}
