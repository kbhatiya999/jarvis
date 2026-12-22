package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.JOURNAL_SORT_REQUEST
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.NEGLECT_REPEAT_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_REQUEST
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_WHY
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.SORT_REQUEST
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.domain.WriteOutboxPort
import kotlinx.coroutines.CancellationException

/**
 * 131/1.1 Queue hygiene, failed-write retry/dismiss, deadline-shift reconciliation, and the one-button Gemini backlog hand-over.
 * Extracted from `HandOverBacklogOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class HandOverBacklogUseCase(
    private val settings: MemorySettings,
    private val changes: PhoneChangeLog,
    private val defaultOutbox: WriteOutboxPort,
    private val currentWorkingSet: () -> WorkingSet?,
    private val backlog: () -> GeminiBacklog.Backlog,
    private val handOffHost: () -> HandOffHost?,
    private val now: () -> Long,
    private val clock: () -> AgentClock,
    private val cancelAlarmBefore: (itemId: String, cutoffMs: Long) -> Int,
    private val planNextWake: () -> Unit,
    private val recomputeView: () -> Unit,
    private val flushQueue: suspend () -> Unit,
    private val sendPhoneChanges: suspend () -> Int,
    private val copyWaiting: (interactive: Boolean, target: GeminiTarget, copyOnly: Boolean, autoReturn: Boolean) -> String,
) {
    /** 67/2 One-tap queue hygiene action on `QueueStrip` when local count > 0 while remote unsettled count is 0. */
    fun clearSyncedQueue() {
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
            // 140/1.1 PROPOSED review entries wait for the person on the phone, never Gemini.
            if (!c.settled && c.kind != ChangeKind.RAISED && c.status != ChangeStatus.PROPOSED) changes.settle(c.id, ChangeStatus.APPLIED, c.note)
        }
        changes.prune(now())
        recomputeView()
    }

    /** Small Win #9 / Quick Win Patch: Syncs `AttentionPacer` deadline fingerprints, cancels stale pre-nudge alarms, and refreshes wake timers on `PhoneSync` shifts. */
    fun reconcileDeadlineShifts(
        ws: WorkingSet,
        forcePlan: Boolean = false,
    ) {
        val at = now()
        val curPacer = settings.attentionPacer()
        val syncedPacer = AttentionPacer.syncDeadlines(curPacer, ws.deadlines, at)
        if (syncedPacer !== curPacer) settings.saveAttentionPacer(syncedPacer)
        var cancelledAny = 0
        ws.deadlines.forEach { d ->
            val nudge = d.nextNudgeMs
            if (nudge != null && nudge > at && (d.dueMs == null || d.dueMs!! > at)) {
                JarvisLog.i("Attention", "deferred deadline ${d.code ?: d.id} (${d.title.take(40)}) until ${clock().describe(nudge)}")
                cancelledAny += cancelAlarmBefore(d.id, nudge)
            }
        }
        if (forcePlan || cancelledAny > 0) {
            planNextWake()
        }
    }

    /** Retries local writes set aside in [WriteQueue.FAILED] by moving them back to the outbox and flushing. */
    suspend fun retryFailedWrites(outbox: WriteOutboxPort = defaultOutbox): Int =
        outbox.retryFailed().also { if (it > 0) flushQueue() }

    /** Discards local writes set aside in [WriteQueue.FAILED]. */
    suspend fun dismissFailedWrites(outbox: WriteOutboxPort = defaultOutbox): Int =
        outbox.dismissFailed()

    /** Small Win #9: Legacy `:Basics` is only consulted when neither `Person {id:'me'}.anchors` nor local phone anchors exist. */
    fun legacyBasicsNeeded(ws: WorkingSet): Boolean =
        ws.personAnchors.isEmpty() && settings.phoneAnchors().isEmpty()

    /** 38/2.2 The Basics are older than [Basics.STALE_MS] (or missing) in the copy the phone holds, and a refresh was not asked for within [Basics.REPEAT_GUARD_MS]. Unknown (memory not read yet): not due. */
    fun basicsDue(): Boolean {
        val ws = currentWorkingSet() ?: return false
        if (!legacyBasicsNeeded(ws)) return false
        val at = now()
        return Basics.state(ws.basicsAtMs, at) != Basics.State.FRESH && settings.pendingHandOffs().none { it.request == Basics.REQUEST && at - it.at < Basics.REPEAT_GUARD_MS }
    }

    /** 38/2.2 Something would go out with Hand over: what the card counts, the unsorted, the unsorted journal, or Basics that are due (the tab's button says "Open Gemini" when this is false). */
    fun toHandOver(): Boolean {
        val ws = currentWorkingSet()
        return backlog().any || (ws != null && (ws.unsortedRaw + ws.unsortedInbox > 0 || ws.unsortedJournal > 0)) || basicsDue()
    }

    /** 38/2.1 How many of the phone's changes Gemini must apply ([PhoneChange.forGemini]): the one number the card, the hand-over and its request use. */
    fun phoneChangesWaiting(): Int = changes.all().count { it.forGemini }

    /**
     * 38/2.2 The one button of the Gemini tab: **everything that needs sorting goes in one hand-off, with no Queue first.** In this order: (1) the phone's changes are written to the graph (awaited: when that fails
     * they are not claimed as waiting, and the line says so); (2) the requests the Queue buttons make, made here when they are not queued yet: the talks (the named Capture ids the phone knows, then the
     * graph's own count of Captures waiting), the phone's changes, the unsorted, the journal, and the Basics when they are older than [Basics.STALE_MS] and not asked for lately; (3) the person's own requests in the
     * tray come after. They go out as one bundle ([copyWaiting]); what does not fit ([Offload.BUNDLE_MAX_ITEMS]) stays in the tray and the line names it. Not interactive: only queued and the tab is offered
     * (36/3.1). The person started it, so what it brings (Open Gemini, the helper's notices) is posted. Returns one line to tell them.
     */
    suspend fun handOffBacklog(target: GeminiTarget = GeminiTarget.DEFAULT, interactive: Boolean = true, copyOnly: Boolean = false, autoReturn: Boolean = false): String {
        val host = handOffHost() ?: return "This device cannot open Gemini."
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
        val at = now()
        fun derive(text: String, why: String) { derived += TrayItem("t$at-${derived.size}", text, at, Source.SYNC, why, emptyList(), null) }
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
            settings.basicsRequestedAt = at
        }
        // 40/4.2 what is neglected (asked or pushed back at the threshold) goes with the hand-over, once per change of the list (and at most every three days), only when the skill that is pasted can handle it
        if (Contract.supports(ws?.handshake, Contract.F_NEGLECT)) {
            val store = settings.neglect()
            val th = settings.neglectThreshold
            val sig = Neglect.signature(store, th)
            if (sig.isNotEmpty() && (sig != settings.neglectSent || at - settings.neglectSentAt >= NEGLECT_REPEAT_MS)) {
                Neglect.handOver(store, th, at, clock()::localDate)?.let { derive(it, "neglect: items asked or pushed back $th or more times, ask the person") }
                settings.neglectSent = sig; settings.neglectSentAt = at
            }
        }
        val derivedTexts = derived.map { it.text }.toSet()
        val mine = settings.waiting().filter { t -> t.text !in derivedTexts && !t.text.startsWith(ChangesReady.REQUEST) && !t.text.startsWith(PHONE_REQUEST) && !t.text.startsWith(Neglect.REQUEST) }
        settings.clearWaiting()
        (derived + mine).forEach { settings.addWaiting(it) }
        if (ready.isNotEmpty()) settings.addHandedOverReady(ready)
        settings.clearChangesReady(); host.clearChangesReady()
        val note = copyWaiting(interactive, target, copyOnly, autoReturn)
        return listOfNotNull(note, unsentNote).joinToString(" ")
    }
}
