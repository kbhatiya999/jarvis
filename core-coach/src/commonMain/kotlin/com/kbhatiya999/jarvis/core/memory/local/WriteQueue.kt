package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.memory.GraphException
import com.kbhatiya999.jarvis.core.memory.GraphStore
import com.kbhatiya999.jarvis.domain.PendingWriteSummary
import com.kbhatiya999.jarvis.domain.WriteFlushSummary
import com.kbhatiya999.jarvis.domain.WriteOutboxFlusherPort
import com.kbhatiya999.jarvis.domain.WriteOutboxPort
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * A write the phone makes itself (raw words it captured, what it saw after speaking, sensed State, a conversation digest), waiting for the graph.
 * [id] is the id the statement MERGEs on, so sending it twice never makes a second copy.
 */
data class QueuedWrite(val id: String, val kind: String, val statement: String, val params: JsonObject, val at: Long, val attempts: Int = 0)

/** What one flush did. */
data class FlushResult(val sent: Int, val left: Int, val stoppedBecause: String? = null)

/**
 * The phone's outbox: app-owned writes that could not reach the graph yet, in order, in a file. An item leaves only when the graph returns its id;
 * an unreachable graph stops the flush (try again later); an item the graph keeps refusing is set aside after [MAX_ATTEMPTS] in a second file, so
 * it neither blocks the rest nor disappears.
 */
class WriteQueue(private val platform: Platform) : WriteOutboxPort {
    private val lock = Mutex()

    /** How many writes are waiting: the screens show it. */
    val pending = Watchable(load(FILE).size)

    /** How many writes were set aside after [MAX_ATTEMPTS] refusals: the screens show it. */
    val failed = Watchable(load(FAILED).size)

    override fun pendingCount(): Int = pending.value
    override fun failedCount(): Int = failed.value
    override fun pendingWrites(): List<PendingWriteSummary> = items().map { it.toPendingSummary() }
    override fun failedWrites(): List<PendingWriteSummary> = setAside().map { it.toPendingSummary() }
    override suspend fun retryFailed(): Int = retrySetAside()
    override suspend fun dismissFailed(): Int = dismissSetAside()

    fun items(): List<QueuedWrite> = load(FILE)

    /** Writes the graph refused [MAX_ATTEMPTS] times, kept for a person to look at. */
    fun setAside(): List<QueuedWrite> = load(FAILED)

    /** Moves set-aside writes back into the active outbox with reset attempt counts. Returns how many were moved. */
    suspend fun retrySetAside(): Int = lock.withLock {
        val setAsideList = load(FAILED)
        if (setAsideList.isEmpty()) {
            failed.value = 0
            return@withLock 0
        }
        val active = load(FILE)
        val activeIds = active.mapTo(HashSet()) { it.id }
        val toMove = setAsideList.filterNot { it.id in activeIds }.distinctBy { it.id }.map { it.copy(attempts = 0) }
        val merged = active + toMove
        save(FILE, merged)
        save(FAILED, emptyList())
        pending.value = merged.size
        failed.value = 0
        toMove.size
    }

    /** Discards all set-aside writes. Returns how many were discarded. */
    suspend fun dismissSetAside(): Int = lock.withLock {
        val n = load(FAILED).size
        if (n > 0) save(FAILED, emptyList())
        failed.value = 0
        n
    }

    /** Purges any queued or failed writes matching [kind] (e.g. legacy inbox-wall-blocked `knob` writes). */
    override suspend fun dropKind(kind: String): Int = lock.withLock {
        var removed = 0
        val cur = load(FILE)
        val keptCur = cur.filterNot { it.kind == kind }
        if (keptCur.size != cur.size) {
            removed += cur.size - keptCur.size
            save(FILE, keptCur)
            pending.value = keptCur.size
        }
        val setAside = load(FAILED)
        val keptFailed = setAside.filterNot { it.kind == kind }
        if (keptFailed.size != setAside.size) {
            removed += setAside.size - keptFailed.size
            save(FAILED, keptFailed)
            failed.value = keptFailed.size
        }
        removed
    }

    fun add(w: QueuedWrite) {
        val list = load(FILE).filterNot { it.id == w.id } + w
        save(FILE, list)
        pending.value = list.size
    }

    /** Takes a waiting write out (an entry deleted before it was ever sent). True when it was there. */
    override fun remove(id: String): Boolean {
        val before = load(FILE)
        val list = before.filterNot { it.id == id }
        if (list.size == before.size) return false
        save(FILE, list)
        pending.value = list.size
        return true
    }

    /** Sends what is waiting, oldest first. Never throws. */
    /** [only]: send just the writes of these kinds and keep the rest waiting, in order (16/3.3: behind the inbox wall only Captures go). */
    suspend fun flush(graph: GraphStore, only: Set<String>? = null): FlushResult = lock.withLock {
        val snapshot = load(FILE)
        val snapshotById = snapshot.associateBy { it.id }
        val sentIds = HashSet<String>()
        val updatedById = LinkedHashMap<String, QueuedWrite>()
        var sent = 0
        var stopped: String? = null
        for (w in snapshot) {
            if (stopped != null || (only != null && w.kind !in only)) continue
            try {
                val r = graph.run(w.statement, w.params, write = true)
                if (r.rows.isNotEmpty()) {
                    sent++
                    sentIds += w.id
                } else {
                    updatedById[w.id] = retry(w, "nothing matched")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // 143/1.1 Merge against the live file so writes added/replaced/removed while graph.run was in flight are never lost or resurrected.
                mergeAndSaveFlush(snapshotById, sentIds, updatedById, moveDead = false)
                throw e
            } catch (e: GraphException) {
                if (e.unreachable) {
                    stopped = "the memory is unreachable"
                } else if (e.message?.contains("already exists with label") == true) {
                    // The same write, with the same ids, had already landed (the answer was lost): the unique id refused the copy, so it is done.
                    sent++
                    sentIds += w.id
                } else {
                    updatedById[w.id] = retry(w, e.message ?: "refused")
                }
            } catch (e: Exception) {
                updatedById[w.id] = retry(w, e.message ?: e::class.simpleName ?: "error")
            }
        }
        val alive = mergeAndSaveFlush(snapshotById, sentIds, updatedById, moveDead = true)
        if (sent > 0) JarvisLog.i(TAG, "sent $sent queued write(s), ${alive.size} left")
        FlushResult(sent, alive.size, stopped)
    }

    /** 143/1.1 Re-reads [FILE] and applies only the outcomes for unchanged snapshot entries, preserving concurrent adds, replacements, and removals. */
    private fun mergeAndSaveFlush(
        snapshotById: Map<String, QueuedWrite>,
        sentIds: Set<String>,
        updatedById: Map<String, QueuedWrite>,
        moveDead: Boolean,
    ): List<QueuedWrite> {
        val disk = load(FILE)
        val alive = ArrayList<QueuedWrite>(disk.size)
        val dead = ArrayList<QueuedWrite>()
        for (d in disk) {
            val snap = snapshotById[d.id]
            when {
                snap == null || d != snap -> alive += d
                d.id in sentIds -> Unit
                d.id in updatedById -> {
                    val next = updatedById.getValue(d.id)
                    if (moveDead && next.attempts >= MAX_ATTEMPTS) dead += next else alive += next
                }
                else -> alive += d
            }
        }
        if (dead.isNotEmpty()) {
            val failedList = load(FAILED).filterNot { f -> dead.any { d -> d.id == f.id } } + dead
            save(FAILED, failedList)
            failed.value = failedList.size
            JarvisLog.w(TAG, "${dead.size} write(s) set aside after $MAX_ATTEMPTS refusals: ${dead.joinToString { it.kind }}")
        }
        save(FILE, alive)
        pending.value = alive.size
        return alive
    }

    private fun retry(w: QueuedWrite, why: String): QueuedWrite {
        JarvisLog.w(TAG, "queued ${w.kind} not taken (${why.take(120)})")
        return w.copy(attempts = w.attempts + 1)
    }

    private fun load(name: String): List<QueuedWrite> = try {
        (platform.readFile(name)?.let { Json.parseToJsonElement(it) } as? JsonArray)?.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            QueuedWrite(
                id = (o["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                kind = (o["kind"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                statement = (o["statement"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                params = o["params"] as? JsonObject ?: JsonObject(emptyMap()),
                at = (o["at"] as? JsonPrimitive)?.longOrNull ?: 0L,
                attempts = (o["attempts"] as? JsonPrimitive)?.intOrNull ?: 0,
            )
        } ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    private fun save(name: String, list: List<QueuedWrite>) {
        if (list.isEmpty()) { platform.deleteFile(name); return }
        platform.writeFile(name, JsonArray(list.map { w ->
            JsonObject(mapOf(
                "id" to JsonPrimitive(w.id), "kind" to JsonPrimitive(w.kind), "statement" to JsonPrimitive(w.statement),
                "params" to w.params, "at" to JsonPrimitive(w.at), "attempts" to JsonPrimitive(w.attempts),
            ))
        }).toString())
    }

    companion object {
        private const val TAG = "Queue"
        const val FILE = "write_queue.json"
        const val FAILED = "write_queue_failed.json"
        const val MAX_ATTEMPTS = 8
    }
}

fun QueuedWrite.toPendingSummary(): PendingWriteSummary =
    PendingWriteSummary(id = id, kind = kind, atMs = at, attempts = attempts)

fun FlushResult.toDomainSummary(): WriteFlushSummary =
    WriteFlushSummary(sent = sent, left = left, stoppedBecause = stoppedBecause)

/** [WriteOutboxFlusherPort] backed by [WriteQueue.flush] over [graph]. */
class GraphWriteOutboxFlusher(
    private val queue: WriteQueue,
    private val graph: GraphStore,
) : WriteOutboxFlusherPort {
    override suspend fun flushPending(only: Set<String>?): WriteFlushSummary =
        queue.flush(graph, only = only).toDomainSummary()
}
