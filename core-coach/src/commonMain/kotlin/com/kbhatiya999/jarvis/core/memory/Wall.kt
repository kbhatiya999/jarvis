package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/**
 * 16/3.4: the inbox wall in the types. What the app may do with memory is read it ([MemoryReader]) and add a Capture ([CaptureWriter]);
 * everything else that uses the graph goes through [WalledGraph], which refuses any other write while the wall is up. Only the owner's own
 * actions in Settings (set up, back up, export, erase, convert) get the graph without the wall.
 */

/** Read-only queries: a statement that would write is refused before it is sent. */
interface MemoryReader {
    suspend fun read(statement: String, params: JsonObject = JsonObject(emptyMap())): QueryResult
}

/** The one write the app makes: adding a Capture to the inbox. */
interface CaptureWriter {
    enum class Added { WRITTEN, QUEUED }

    suspend fun add(c: Inbox.Capture, status: String = Inbox.NEW): Added
}

/** [MemoryReader] on a graph. */
class GraphReader(private val graph: GraphStore) : MemoryReader {
    override suspend fun read(statement: String, params: JsonObject): QueryResult {
        if (Cypher.writesData(statement)) throw GraphException("A memory read cannot write (the inbox wall).")
        return graph.run(statement, params, write = false)
    }
}

/** [CaptureWriter] on a graph: written now, or kept in [queue] when the graph cannot be reached or does not answer with its id. */
class InboxWriter(private val graph: GraphStore, private val queue: WriteQueue) : CaptureWriter {
    override suspend fun add(c: Inbox.Capture, status: String): CaptureWriter.Added {
        val w = Inbox.write(c, status)
        return try {
            if (graph.run(w.statement, w.params, write = true).rows.isNotEmpty()) CaptureWriter.Added.WRITTEN
            else { queue.add(w); CaptureWriter.Added.QUEUED }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            queue.add(w)
            CaptureWriter.Added.QUEUED
        }
    }
}

/**
 * The graph the app's features use: while [wallUp] says so, a write ([write] true, or a statement that writes) is refused unless it is the
 * Capture statement. Reads pass. The refusal is a [GraphException] that is not "unreachable", so nothing retries it as a network fault.
 */
class WalledGraph(private val inner: GraphStore, private val wallUp: () -> Boolean) : GraphStore {
    override suspend fun run(statement: String, params: JsonObject, write: Boolean): QueryResult {
        if (wallUp() && (write || Cypher.writesData(statement)) && !allowed(statement)) {
            throw GraphException(REFUSAL)
        }
        return inner.run(statement, params, write)
    }

    companion object {
        const val REFUSAL = "Refused by the inbox wall: only Gemini writes memory; this phone only adds Captures and its change log."

        /** The writes the wall lets through: Capture, held-review Capture status transition, Remark log copy, PhoneChange log, and allowlisted Tier A scalar updates ([TieredWall]). */
        fun allowed(statement: String) =
            statement == Inbox.STATEMENT ||
                statement == Inbox.SET_STATUS_STATEMENT ||
                statement == RemarkDbCopy.STATEMENT ||
                statement == RemarkDbCopy.FORGET_STATEMENT ||
                statement == RemarkDbCopy.ERASE_STATEMENT ||
                statement == RemarkDbCopy.SUPERSEDE_STATEMENT ||
                statement == PhoneSync.STATEMENT ||
                statement == PhoneSync.HEARTBEAT ||
                TieredWall.allowed(statement)
    }
}
