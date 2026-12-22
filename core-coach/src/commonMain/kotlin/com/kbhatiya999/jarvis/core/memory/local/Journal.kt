package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.memory.GraphStore
import com.kbhatiya999.jarvis.core.memory.QueryResult
import com.kbhatiya999.jarvis.domain.JournalCachePort
import com.kbhatiya999.jarvis.domain.JournalRecord
import com.kbhatiya999.jarvis.domain.JournalRepositoryPort
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * One entry of the journal as the Journal screen shows it. [text] is the person's own words, [mood] the words they chose, [visibility] `private` or `vault`. [sorted] is true once Gemini
 * has sorted it (then [filedAs] says what it made from it and [reading] is its mood reading). [pending] is true while the entry waits in the outbox and has not reached the graph.
 */
data class JournalEntry(
    val id: String,
    val text: String,
    val atMs: Long,
    val mood: List<String> = emptyList(),
    val visibility: String = "private",
    val sorted: Boolean = false,
    val filedAs: List<String> = emptyList(),
    val reading: String? = null,
    val pending: Boolean = false,
)

/**
 * The one read the Journal screen makes (read-only, no model), and what turns the outbox's waiting writes into rows. The graph is the truth; this is a copy for the screen. Datetimes come
 * back as epoch milliseconds (the memory cannot return them directly).
 */
object JournalReader {
    const val LIMIT = 200

    /** [QueuedWrite.kind] of an entry waiting in the outbox. */
    const val KIND = "journal"

    /** [QueuedWrite.kind] of a deletion waiting in the outbox (it hides the entry from the screen until it is sent). */
    const val DELETE_KIND = "journal-delete"

    private fun ms(x: String) = "CASE WHEN $x IS :: ZONED DATETIME THEN $x.epochMillis END"

    val QUERY = """
MATCH (e:Event {type: 'journal'})
RETURN e.id AS id, e.title AS words, ${ms("e.at")} AS at_ms, e.mood AS mood, coalesce(e.visibility, 'private') AS vis,
  e.sorted_at IS NOT NULL OR EXISTS { MATCH (x)-[:FROM]->(e) } AS sorted,
  [(x)-[:FROM]->(e) | x.title][..3] AS filed_as,
  [(o:Event {kind: 'mood'})-[:ABOUT]->(e) | o.title][..1] AS reading
ORDER BY e.at DESC LIMIT ${'$'}limit
""".trim()

    /** Reads the latest entries. Throws GraphException. */
    suspend fun read(graph: GraphStore): List<JournalEntry> = parse(graph.run(QUERY, JsonObject(mapOf("limit" to JsonPrimitive(LIMIT)))))

    fun parse(r: QueryResult): List<JournalEntry> {
        val at = r.fields.withIndex().associate { it.value to it.index }
        return r.rows.mapNotNull { row ->
            fun cell(name: String): JsonElement? = at[name]?.let { row.getOrNull(it) }
            fun text(name: String) = (cell(name) as? JsonPrimitive)?.contentOrNull
            fun words(name: String) = (cell(name) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val id = text("id") ?: return@mapNotNull null
            val body = text("words") ?: return@mapNotNull null
            JournalEntry(
                id = id, text = body, atMs = (cell("at_ms") as? JsonPrimitive)?.longOrNull ?: 0L, mood = words("mood"),
                visibility = text("vis") ?: "private", sorted = (cell("sorted") as? JsonPrimitive)?.booleanOrNull == true,
                filedAs = words("filed_as"), reading = words("reading").firstOrNull(),
            )
        }
    }

    /** The entries waiting in the outbox, newest first, as rows the screen can show. */
    fun pending(queued: List<QueuedWrite>): List<JournalEntry> = queued.filter { it.kind == KIND }.mapNotNull { w ->
        val body = (w.params["text"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        JournalEntry(
            id = w.id, text = body, atMs = w.params.long("atMs") ?: w.at,
            mood = (w.params["mood"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
            visibility = w.params.str("visibility") ?: "private", pending = true,
        )
    }.sortedByDescending { it.atMs }

    /** What the screen shows: the waiting entries first, then what was read, without any entry whose deletion is waiting to be sent. */
    fun merge(read: List<JournalEntry>, queued: List<QueuedWrite>): List<JournalEntry> {
        val deleted = queued.filter { it.kind == DELETE_KIND }.mapNotNull { it.params.str("id") }.toSet()
        val waiting = pending(queued).filter { p -> read.none { it.id == p.id } }
        return (waiting + read).filter { it.id !in deleted }
    }
}

/** The last read of the journal, kept in a file so the Journal screen opens at once, offline too. Only for the database it was read from. */
class JournalStore(private val platform: Platform) : JournalCachePort {
    override fun loadEntries(sourceKey: String): List<JournalRecord> = entries(sourceKey).map { it.toDomainRecord() }

    override fun saveEntries(entries: List<JournalRecord>, readAt: Long, sourceKey: String) =
        save(entries.map { it.toJournalEntry() }, readAt, sourceKey)

    private fun load(): JsonObject? = try {
        Json.parseToJsonElement(platform.readFile(FILE) ?: return null) as? JsonObject
    } catch (e: Exception) {
        null
    }

    /** The entries read from [connection] (empty for another database or when nothing was saved). */
    fun entries(connection: String): List<JournalEntry> {
        val o = load() ?: return emptyList()
        if (o.str("connection") != connection) return emptyList()
        return (o["entries"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::entry) }.orEmpty()
    }

    /** When it was read (0 when never), so the screen can tell when to read again. */
    override fun readAt(): Long = load()?.long("readAt") ?: 0L

    fun save(entries: List<JournalEntry>, readAt: Long, connection: String) {
        fun strings(l: List<String>) = JsonArray(l.map { JsonPrimitive(it) })
        platform.writeFile(
            FILE,
            JsonObject(mapOf(
                "readAt" to JsonPrimitive(readAt), "connection" to JsonPrimitive(connection),
                "entries" to JsonArray(entries.filterNot { it.pending }.take(JournalReader.LIMIT).map { e ->
                    JsonObject(mapOf(
                        "id" to JsonPrimitive(e.id), "text" to JsonPrimitive(e.text), "atMs" to JsonPrimitive(e.atMs), "mood" to strings(e.mood),
                        "vis" to JsonPrimitive(e.visibility), "sorted" to JsonPrimitive(e.sorted), "filedAs" to strings(e.filedAs),
                        "reading" to (e.reading?.let { JsonPrimitive(it) } ?: JsonNull),
                    ))
                }),
            )).toString(),
        )
    }

    override fun clear() = platform.deleteFile(FILE)

    private fun entry(o: JsonObject): JournalEntry? {
        fun list(k: String) = (o[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        return JournalEntry(
            id = o.str("id") ?: return null, text = o.str("text") ?: return null, atMs = o.long("atMs") ?: 0L, mood = list("mood"),
            visibility = o.str("vis") ?: "private", sorted = o.bool("sorted") == true, filedAs = list("filedAs"), reading = o.str("reading"),
        )
    }

    companion object {
        const val FILE = "journal.json"
    }
}

fun JournalEntry.toDomainRecord(): JournalRecord = JournalRecord(
    id = id, text = text, atMs = atMs, mood = mood, visibility = visibility,
    sorted = sorted, filedAs = filedAs, reading = reading, pending = pending,
)

fun JournalRecord.toJournalEntry(): JournalEntry = JournalEntry(
    id = id, text = text, atMs = atMs, mood = mood, visibility = visibility,
    sorted = sorted, filedAs = filedAs, reading = reading, pending = pending,
)

/** [JournalRepositoryPort] backed by [JournalReader.read] on [graph]. */
class GraphJournalRepository(private val graph: GraphStore) : JournalRepositoryPort {
    override suspend fun readRecent(): List<JournalRecord> =
        JournalReader.read(graph).map { it.toDomainRecord() }
}
