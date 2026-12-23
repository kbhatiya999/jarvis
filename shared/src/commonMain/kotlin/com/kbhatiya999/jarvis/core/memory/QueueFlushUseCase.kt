package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.memory.local.GraphWriteOutboxFlusher
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.domain.MemoryWritePort
import com.kbhatiya999.jarvis.domain.WriteOutboxFlusherPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * 126/1.1 Outbox flushing, keep-awake heartbeat and network-recovery orchestration extracted from [Memory] (`QueueOps.kt`).
 * Takes explicit ports and callbacks instead of the whole [Memory] object.
 * Behaviour matches the original extension functions, including threading and mutable state.
 */
internal class QueueFlushUseCase(
    private val graph: GraphStore,
    private val queue: WriteQueue,
    private val memoryWrites: MemoryWritePort,
    private val journalEntries: Watchable<List<JournalEntry>>,
    private val isGraphReady: () -> Boolean,
    private val isWall: () -> Boolean,
    private val now: () -> Long,
    private val scope: () -> CoroutineScope,
    private val lastHeartbeatMs: () -> Long,
    private val setLastHeartbeatMs: (Long) -> Unit,
    private val sendPhoneChanges: suspend () -> Int,
    private val markQueuedSent: () -> Unit,
    private val onGraphUnreachable: (atMs: Long) -> Unit,
    private val retryDeferred: suspend () -> Unit,
    private val readUnreadTalks: (suspend () -> Unit)? = null,
    private val syncRemarks: (suspend () -> Unit)? = null,
) {
    private val networkBackLock = Mutex()
    /** Sends the phone's queued writes when the memory is reachable and set up. Never throws. */
    suspend fun flushQueue(
        flusher: WriteOutboxFlusherPort = GraphWriteOutboxFlusher(queue, graph),
    ) {
        if (!isGraphReady()) return
        // T66: ensure phone talk-log lines (non-forgotten) and forget markers are queued before flushing.
        try {
            syncRemarks?.invoke()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "remark copy sync failed", e)
        }
        // 21/4.1: behind the wall the phone's change log goes out first (as one write), then what waited in the queue.
        if (isWall()) sendPhoneChanges()
        if (queue.pending.value == 0) return
        // 16/3.3: behind the wall only Captures, review status updates (140/1.1), phone changes (21/4.2), Tier A scalar updates, and Remark copies (T66) leave the queue; older writes wait (not lost).
        val r = flusher.flushPending(only = if (isWall()) setOf(Inbox.KIND, Inbox.STATUS_KIND, PhoneSync.KIND, TieredWall.KIND, RemarkDbCopy.KIND) else null)
        if (isWall()) markQueuedSent()
        if (r.stoppedBecause != null) onGraphUnreachable(now())
        // Journal entries that waited for the graph have now been sent: the Journal screen stops saying "waiting".
        val waiting = queue.items().map { it.id }.toSet()
        if (journalEntries.value.any { it.pending && it.id !in waiting }) {
            journalEntries.value = journalEntries.value.map { if (it.pending && it.id !in waiting) it.copy(pending = false) else it }
        }
    }

    /** 86/0.2 Sends the daily keep-awake write when it is due; a failure leaves it due for the next tick. */
    suspend fun heartbeat() {
        val at = now()
        if (!isGraphReady() || at - lastHeartbeatMs() < PhoneSync.HEARTBEAT_EVERY_MS) return
        if (memoryWrites.sendHeartbeat()) setLastHeartbeatMs(now())
    }

    /** The network came back: send what waited, run what was deferred, then read kept offline audio. */
    fun onNetworkBack() {
        if (!networkBackLock.tryLock()) return
        scope().launch {
            try {
                flushQueue()
                retryDeferred()
                readUnreadTalks?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "after the network came back", e)
            } finally {
                networkBackLock.unlock()
            }
        }
    }
}
