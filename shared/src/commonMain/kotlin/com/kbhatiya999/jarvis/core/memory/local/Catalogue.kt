package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.memory.GraphStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One item of memory by its title: what it is, where it lives, its status. Never its long text. */
data class CatalogueEntry(
    val id: String, val kinds: List<String>, val title: String, val home: String?, val status: String?,
    val visibility: String = "normal", val updatedMs: Long = 0, val archived: Boolean = false,
)

/**
 * The dictionary the phone searches before asking the graph: every filed item, person and thing by title (never the vault, never the earlier
 * layout's leftovers). Read whole in one statement (a personal graph is a few thousand items at most) and kept in a file; read again when older
 * than [MAX_AGE_MS], alongside the working set.
 */
object Catalogue {
    const val FILE = "catalogue.json"
    const val MAX_AGE_MS = 6 * 3_600_000L

    val QUERY = """
MATCH (n) WHERE (n:Note OR n:Project OR n:Area OR n:Resource OR n:Person OR n:Thing) AND NOT n:Legacy AND coalesce(n.visibility, 'normal') <> 'vault' AND coalesce(n.title, n.name) IS NOT NULL
OPTIONAL MATCH (n)-[:IN]->(h)
WITH n, head(collect(h)) AS h
RETURN n.id AS id, [l IN labels(n) WHERE NOT l IN ['Note', 'Want']] AS kinds, coalesce(n.title, n.name) AS title, CASE WHEN h:Archive THEN null ELSE h.title END AS home,
  n.status AS status, coalesce(n.visibility, 'normal') AS vis, CASE WHEN n.updated_at IS :: ZONED DATETIME THEN n.updated_at.epochMillis END AS updated_ms, coalesce(h:Archive, false) AS archived
LIMIT 5000
""".trim()

    /** Reads the catalogue. Read-only. Throws GraphException. */
    suspend fun read(graph: GraphStore): List<CatalogueEntry> {
        val r = graph.run(QUERY)
        return r.rows.mapNotNull { row -> entry(JsonObject(r.fields.zip(row).toMap())) }
    }

    private fun entry(o: JsonObject): CatalogueEntry? = CatalogueEntry(
        id = o.str("id") ?: return null,
        kinds = (o["kinds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
        title = o.str("title") ?: return null,
        home = o.str("home"), status = o.str("status"), visibility = o.str("vis") ?: "normal",
        updatedMs = o.long("updated_ms") ?: 0L, archived = o.bool("archived") == true,
    )

    fun save(platform: Platform, entries: List<CatalogueEntry>, readAt: Long, connection: String) {
        platform.writeFile(FILE, JsonObject(mapOf(
            "readAt" to JsonPrimitive(readAt),
            "connection" to JsonPrimitive(connection),
            "items" to JsonArray(entries.map { e ->
                JsonObject(mapOf(
                    "id" to JsonPrimitive(e.id), "kinds" to JsonArray(e.kinds.map(::JsonPrimitive)), "title" to JsonPrimitive(e.title),
                    "home" to JsonPrimitive(e.home), "status" to JsonPrimitive(e.status), "vis" to JsonPrimitive(e.visibility),
                    "updated_ms" to JsonPrimitive(e.updatedMs), "archived" to JsonPrimitive(e.archived),
                ))
            }),
        )).toString())
    }

    /** What was saved: the items, when they were read, and from which database. Empty when nothing was saved or the file is damaged. */
    fun load(platform: Platform): Saved = try {
        val o = Json.parseToJsonElement(platform.readFile(FILE) ?: return Saved()) as JsonObject
        Saved((o["items"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::entry) } ?: emptyList(), o.long("readAt") ?: 0L, o.str("connection").orEmpty())
    } catch (e: Exception) {
        Saved()
    }

    data class Saved(val items: List<CatalogueEntry> = emptyList(), val readAt: Long = 0, val connection: String = "")

    fun asDocs(entries: List<CatalogueEntry>): List<Doc> = entries.map { e ->
        Doc(
            kind = "memory", title = e.title, id = e.id, time = e.updatedMs, visibility = e.visibility,
            text = listOfNotNull(
                e.kinds.joinToString(" ").ifBlank { null }, e.home?.let { "in $it" }, e.status?.takeIf { it != "active" }, if (e.archived) "archived" else null,
            ).joinToString(", "),
        )
    }
}
