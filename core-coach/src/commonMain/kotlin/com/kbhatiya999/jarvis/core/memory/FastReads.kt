package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import dev.freellm.ToolCall
import dev.freellm.ToolDef

/**
 * 16/4.7: fast reads for the mind. Ready-made, read-only statements for the questions a talk asks most ([find], [due], [timeline], [said]),
 * offered as tools next to `read-cypher` so the mind does not write raw Cypher for them, run through the [MemoryReader] (which refuses a
 * write). And reading ahead: when the owner says the name of something memory holds, its neighbours are read at once ([neighbours]) and
 * shown to the mind with the talk ([Ahead]). Private items are left out for a third-party model; the vault never shows.
 */
object FastReads {
    const val FIND = "find"
    const val DUE = "what_is_due"
    const val TIMELINE = "timeline"
    const val SAID = "what_was_said"
    val NAMES = setOf(FIND, DUE, TIMELINE, SAID)

    const val MAX_RESULT_CHARS = 6_000

    val definitions = listOf(
        ToolDef(FIND, "Finds items in memory by words in their title or text (forgives small typos): their id, kind, title, status and dates. Use it before reading an item.",
            toolSchema(Triple("words", "A few words to look for.", true))),
        ToolDef(DUE, "What is due: active tasks and projects due within the days given (and overdue ones), and appointments in that time, soonest first.",
            toolSchema(Triple("days", "How many days ahead, e.g. 1 for today and tomorrow, 7 for the week.", true))),
        ToolDef(TIMELINE, "The history of one item: what happened to it (done, missed, said about it) and what was planned for it, newest first.",
            toolSchema(Triple("id", "The item's id (from find or what you know).", true))),
        ToolDef(SAID, "What the owner said about something before: their kept words, recent talks and the inbox's captures that mention it, newest first.",
            toolSchema(Triple("words", "A few words about the thing.", true))),
    )

    /** Shown to a run that has these tools. */
    const val PREFER = "Fast reads: for finding an item, what is due, an item's history or what was said about something, use find, what_is_due, timeline and what_was_said; use read-cypher only for what they cannot answer."

    private fun vis(a: String, privateAllowed: Boolean, default: String = "normal") =
        if (privateAllowed) "coalesce($a.visibility, '$default') <> 'vault'" else "coalesce($a.visibility, '$default') = 'normal'"

    private const val KINDS = "[l IN labels(n) WHERE NOT l IN ['Note', 'Want']]"

    /** Words as a forgiving full-text query: each word escaped and fuzzy. */
    fun lucene(words: String): String = words.split(Regex("\\s+")).map { w -> w.filter { it.isLetterOrDigit() } }.filter { it.length >= 2 }.take(8)
        .joinToString(" ") { "$it~" }

    fun find(words: String, privateAllowed: Boolean) = Statement(
        "CALL db.index.fulltext.queryNodes('content_text', \$q) YIELD node AS n, score WHERE ${vis("n", privateAllowed)} AND NOT n:Legacy " +
            "OPTIONAL MATCH (n)-[:IN]->(h) WITH n, score, head(collect(h)) AS h " +
            "RETURN n.id AS id, n.code AS code, $KINDS AS kinds, coalesce(n.title, n.name) AS title, n.status AS status, toString(n.due_at) AS due, toString(n.starts_at) AS starts, " +
            "CASE WHEN h:Archive THEN 'archived' ELSE h.title END AS home ORDER BY score DESC LIMIT 10",
        mapOf("q" to lucene(words)),
    )

    fun due(days: Int, privateAllowed: Boolean) = Statement(
        "MATCH (n) WHERE (n:Task OR n:Project) AND n.status = 'active' AND n.due_at <= datetime() + duration({days: \$days}) AND NOT (n)-[:IN]->(:Archive) AND ${vis("n", privateAllowed)} " +
            "RETURN n.id AS id, n.code AS code, $KINDS AS kinds, n.title AS title, toString(n.due_at) AS at, n.due_kind AS due_kind ORDER BY n.due_at LIMIT 25 " +
            "UNION ALL MATCH (n:Appointment) WHERE n.status = 'active' AND n.starts_at >= datetime() - duration('PT2H') AND n.starts_at <= datetime() + duration({days: \$days}) AND ${vis("n", privateAllowed)} " +
            "RETURN n.id AS id, n.code AS code, $KINDS AS kinds, n.title AS title, toString(n.starts_at) AS at, 'appointment' AS due_kind ORDER BY n.starts_at LIMIT 15",
        mapOf("days" to days.coerceIn(0, 60)),
    )

    fun timeline(id: String, privateAllowed: Boolean) = Statement(
        "MATCH (n {id: \$id}) WHERE ${vis("n", privateAllowed)} OPTIONAL MATCH (x)-[:ABOUT]->(n) WHERE (x:Event OR x:Move) AND ${vis("x", privateAllowed)} AND x.was IS NULL " +
            "WITH n, x ORDER BY coalesce(x.at, x.due_at) DESC LIMIT 20 " +
            "RETURN coalesce(n.title, n.name) AS item, n.status AS status, labels(x)[0] AS kind, coalesce(x.type, x.action) AS what, left(coalesce(x.title, x.reason), 200) AS words, " +
            "toString(coalesce(x.at, x.due_at)) AS at, x.outcome AS outcome",
        mapOf("id" to id.trim()),
    )

    fun said(words: String, privateAllowed: Boolean) = Statement(
        "CALL db.index.fulltext.queryNodes('event_text', \$q) YIELD node AS e, score WHERE ${vis("e", privateAllowed)} " +
            "RETURN 'kept words' AS source, e.type AS kind, left(e.title, 300) AS words, toString(e.at) AS at ORDER BY score DESC LIMIT 8 " +
            "UNION ALL CALL db.index.fulltext.queryNodes('talk_text', \$q) YIELD node AS t, score WHERE ${vis("t", privateAllowed, "private")} " +
            "RETURN 'talk' AS source, t.source AS kind, left(t.summary, 300) AS words, toString(t.ended_at) AS at ORDER BY score DESC LIMIT 5 " +
            "UNION ALL CALL db.index.fulltext.queryNodes('capture_text', \$q) YIELD node AS c, score WHERE c.status <> 'discarded' AND ${vis("c", privateAllowed)} " +
            "WITH c, score, size(split(toLower(c.transcript), \$lower)[0]) AS pos WITH c, score, CASE WHEN pos > 100 AND pos < size(c.transcript) THEN pos - 100 ELSE 0 END AS i " +
            "RETURN 'inbox capture' AS source, c.status AS kind, substring(c.transcript, i, 300) AS words, toString(c.started_at) AS at ORDER BY coalesce(c.forgotten, c.status = 'discarded'), score DESC LIMIT 5",
        mapOf("q" to lucene(words), "lower" to words.trim().lowercase()),
    )

    /** One ready-made statement and its parameters. */
    data class Statement(val text: String, val params: Map<String, Any>) {
        val json: JsonObject get() = JsonObject(params.mapValues { (_, v) -> if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString()) })
    }

    /** The statement a fast-read tool call stands for, or an error for the model. */
    fun statementFor(call: ToolCall, privateAllowed: Boolean): Statement? {
        fun arg(k: String) = (call.arguments[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        return when (call.name) {
            FIND -> arg("words").takeIf { lucene(it).isNotEmpty() }?.let { find(it, privateAllowed) }
            DUE -> due(arg("days").toIntOrNull() ?: 1, privateAllowed)
            TIMELINE -> arg("id").takeIf { it.isNotEmpty() }?.let { timeline(it, privateAllowed) }
            SAID -> arg("words").takeIf { it.length >= 2 }?.let { said(it, privateAllowed) }
            else -> null
        }
    }

    /** Runs a fast-read call through [reader]: the rows as the model reads them, or an error. Never writes. */
    suspend fun execute(call: ToolCall, reader: MemoryReader, privateAllowed: Boolean, maxChars: Int = MAX_RESULT_CHARS): ToolOutput {
        val s = statementFor(call, privateAllowed) ?: return ToolOutput("${call.name} needs ${if (call.name == TIMELINE) "an item's id" else "a few words"}.", isError = true)
        return try {
            val found = reader.read(s.text, s.json).toToolJson(maxChars)
            // 86/1.7: an empty search is said as such, so it is never answered from a guess.
            ToolOutput(if (call.name == SAID && "\"rows\":[]" in found) "Nothing was found for those words." else found)
        } catch (e: GraphException) {
            ToolOutput(e.message ?: "The graph returned an error.", isError = true, unreachable = e.unreachable)
        }
    }

    // ---- reading ahead

    /** What memory holds about one item named in a talk: its line and its neighbours' lines; [private] when any of it is not 'normal'. */
    data class Ahead(val id: String, val title: String, val lines: List<String>, val private: Boolean)

    /** At most this many items are read ahead per turn, and per talk. */
    const val AHEAD_PER_TURN = 3
    const val AHEAD_PER_TALK = 12

    /**
     * The catalogue's items whose title the owner just said ([said]), as whole words, longest first; titles under four letters and items
     * already read ([known]) are skipped.
     */
    fun named(said: String, catalogue: List<CatalogueEntry>, known: Set<String>, limit: Int = AHEAD_PER_TURN): List<CatalogueEntry> {
        val heard = " " + Proposals.normalize(said) + " "
        return catalogue.asSequence()
            .filter { it.id !in known && !it.archived && it.visibility != "vault" }
            .map { it to Proposals.normalize(it.title) }
            .filter { (_, t) -> t.replace(" ", "").length >= 4 && " $t " in heard }
            .sortedByDescending { it.second.length }
            .map { it.first }.take(limit).toList()
    }

    fun neighbours(id: String) = Statement(
        "MATCH (n {id: \$id}) WHERE coalesce(n.visibility, 'normal') <> 'vault' " +
            "OPTIONAL MATCH (n)-[r]-(m) WHERE coalesce(m.visibility, 'normal') <> 'vault' AND NOT m:State " +
            "WITH n, r, m ORDER BY coalesce(m.updated_at, m.at, m.created_at) DESC LIMIT 15 " +
            "RETURN coalesce(n.title, n.name) AS item, coalesce(n.visibility, 'normal') AS item_vis, n.status AS status, toString(coalesce(n.due_at, n.starts_at)) AS due, " +
            "type(r) AS rel, [l IN labels(m) WHERE NOT l IN ['Note', 'Want']][0] AS kind, coalesce(m.title, m.name, m.type) AS other, m.status AS other_status, " +
            "toString(coalesce(m.due_at, m.starts_at, m.at)) AS other_at, coalesce(m.visibility, 'normal') AS other_vis",
        mapOf("id" to id),
    )

    /** The rows of [neighbours] as an [Ahead]. */
    fun ahead(id: String, title: String, r: QueryResult): Ahead {
        val rows = r.rows.map { row -> r.fields.zip(row.map { (it as? JsonPrimitive)?.contentOrNull }).toMap() }
        val first = rows.firstOrNull()
        val head = listOfNotNull(first?.get("item") ?: title, first?.get("status"), first?.get("due")?.let { "due $it" }).joinToString(", ")
        val lines = rows.filter { it["rel"] != null }.map { m ->
            listOfNotNull("${m["rel"]} ${m["kind"] ?: "?"} \"${m["other"] ?: "?"}\"", m["other_status"], m["other_at"]).joinToString(", ")
        }
        val private = rows.any { it["item_vis"] != "normal" || (it["rel"] != null && it["other_vis"] != "normal") }
        return Ahead(id, title, listOf(head) + lines, private)
    }

    /** The read-ahead as the mind is shown it; private items left out when [privateAllowed] is false. */
    fun render(ahead: Collection<Ahead>, privateAllowed: Boolean): String = ahead.filter { privateAllowed || !it.private }
        .joinToString("\n") { a -> "- [${a.id}] " + a.lines.first() + a.lines.drop(1).joinToString("") { "\n    $it" } }
}
