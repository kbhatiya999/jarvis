package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 21/4.1 How the phone's change log reaches Gemini: one statement, the second (with [Inbox.STATEMENT]) that the inbox wall lets out. It creates one `:PhoneChange` node per entry, linked to
 * nothing, found by id (`MERGE` with `ON CREATE` only, so a retry changes nothing that is there). Gemini reads the nodes (`status 'new'`), applies what is right to the real records with the
 * skill's own shapes and settles each one (applied, rejected, needs-asking); the phone never edits a node it wrote. The skill's `shape.settlePhoneChange` is the only thing that changes one.
 */
object PhoneSync {
    /** The queue's kind for a batch of entries. */
    const val KIND = "phone-change"

    /** How long after the last change the entries go out (a burst of taps is one write). */
    const val SEND_DELAY_MS = 2 * 60_000L

    /** The fields of a `PhoneChange` node the phone writes, in the order the statement sets them (the skill's `query.phoneChanges` returns the same). */
    val FIELDS = listOf("id", "status", "by", "kind", "target", "target_title", "target_kind", "values", "why", "source", "capture", "at", "visibility")

    /**
     * 86/0.2 The daily write that keeps a free Aura database from being paused. It touches its own property only: `at` and `version` say that Gemini
     * applied the log, and the hand-off watches them. It does nothing on a database that is not set up for Jarvis.
     */
    const val HEARTBEAT = "MATCH (a:Archive {id: 'archive'}) MERGE (p:PhoneSync {id: 'phone'}) SET p.heartbeat_at = datetime() RETURN p.id AS id"

    /** 86/0.2 How often it is sent: a little under a day, so a quarter-hour tick does not drift later each day. */
    const val HEARTBEAT_EVERY_MS = 20 * 3_600_000L

    const val STATEMENT = "UNWIND \$changes AS ch MERGE (p:PhoneChange {id: ch.id}) ON CREATE SET p.status = 'new', p.by = 'phone', p.kind = ch.kind, p.target = ch.target, " +
        "p.target_title = ch.title, p.target_kind = ch.targetKind, p.values = ch.values, p.why = ch.why, p.source = ch.source, p.capture = ch.capture, " +
        "p.at = datetime({epochMillis: ch.at}), p.visibility = ch.visibility RETURN p.id AS id"

    /** One entry as the statement's `ch` (`values` as a JSON string). */
    fun row(c: PhoneChange): JsonObject = JsonObject(mapOf(
        "id" to JsonPrimitive(c.id), "kind" to JsonPrimitive(c.kind.wire),
        "target" to (c.target.id?.let { JsonPrimitive(it) } ?: JsonNull), "title" to JsonPrimitive(c.target.title.take(200)), "targetKind" to JsonPrimitive(c.target.kind),
        "values" to JsonPrimitive(JsonObject(c.values.mapValues { JsonPrimitive(it.value) }).toString()), "why" to JsonPrimitive(c.why.take(300)), "source" to JsonPrimitive(c.source),
        "capture" to (c.capture?.let { JsonPrimitive(it) } ?: JsonNull), "at" to JsonPrimitive(c.at), "visibility" to JsonPrimitive(c.target.visibility),
    ))

    /** The write for [changes] (all in one statement); [id] is the queue id. */
    fun write(changes: List<PhoneChange>): QueuedWrite = QueuedWrite(
        "phone-changes:" + changes.joinToString("+") { it.id }, KIND, STATEMENT, JsonObject(mapOf("changes" to JsonArray(changes.map(::row)))), changes.maxOf { it.at },
    )
}

/** What the writer did with a batch: the graph took it now, or it waits in the outbox. */
enum class PhoneChangesAdded { WRITTEN, QUEUED }

/** The phone's second write behind the wall: adds `PhoneChange` nodes, now or from the queue. */
interface PhoneChangeWriter {
    suspend fun add(changes: List<PhoneChange>): PhoneChangesAdded
}

/** [PhoneChangeWriter] on a graph: written now, or one queued write per entry when the graph cannot be reached or does not answer with every id (the entries stay unsent until the queue sends them). */
class PhoneChangeSender(private val graph: GraphStore, private val queue: WriteQueue) : PhoneChangeWriter {
    override suspend fun add(changes: List<PhoneChange>): PhoneChangesAdded {
        if (changes.isEmpty()) return PhoneChangesAdded.WRITTEN
        return try {
            val w = PhoneSync.write(changes)
            if (graph.run(w.statement, w.params, write = true).rows.size >= changes.size) PhoneChangesAdded.WRITTEN else queueEach(changes)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            queueEach(changes)
        }
    }

    private fun queueEach(changes: List<PhoneChange>): PhoneChangesAdded {
        for (c in changes) queue.add(PhoneSync.write(listOf(c)))
        return PhoneChangesAdded.QUEUED
    }
}
