package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** A finished export: the file's text and what is in it. */
data class ExportResult(
    val json: String,
    val nodes: Int,
    val relationships: Int,
    val byLabel: Map<String, Int>,
    /** Nodes that are in the database but not in the file: private ones (if asked) and the skill's own `JarvisConfig` and `Migration` nodes. */
    val leftOut: Int,
    val includesPrivate: Boolean,
    /** The skill's own `JarvisConfig` and `Migration` nodes are in the file too: a complete copy of the database. */
    val includesSystem: Boolean = false,
) {
    /** Every node in the database is in the file. */
    val complete get() = leftOut == 0
}

/**
 * Writes the whole graph to one JSON text, read-only, whatever layout it is in, so it can be kept as a backup or uploaded to the Gemini
 * app to be filed into the new layout. It reads through any [GraphStore] (the Query API or Aura's MCP).
 *
 * Shape: `nodes` grouped by label, each as `{ref, props}`; `relationships` as `[type, from ref, to ref, props?]`. A ref is `Label:N`.
 * Datetimes are written as text: Aura's MCP cannot return them as values. The skill's own text (`JarvisConfig`) and its migrations
 * (`Migration`) are not memory and are left out. Items marked private (`private: true`, or `visibility` other than `normal`) are left
 * out unless the caller asks for them, as the 2026-11-26 dump did. 145/10.2: your own talk (`Capture`, private since T60) is always included.
 */
object MemoryExport {
    private const val NODE_PAGE = 100
    private const val REL_PAGE = 400

    private fun visible(v: String, includePrivate: Boolean, includeSystem: Boolean) = buildString {
        append(if (includeSystem) "true" else "NOT $v:JarvisConfig AND NOT $v:Migration")
        if (!includePrivate) append(" AND coalesce($v.private, false) = false AND (coalesce($v.visibility, 'normal') = 'normal' OR (($v:Capture OR $v:Remark) AND $v.visibility = 'private'))")
    }

    /** Cypher that turns a property value into something JSON can carry: temporal values become text. */
    private fun plain(x: String) = "CASE WHEN valueType($x) STARTS WITH 'ZONED' OR valueType($x) STARTS WITH 'LOCAL' OR valueType($x) STARTS WITH 'DATE' " +
        "OR valueType($x) STARTS WITH 'DURATION' OR valueType($x) STARTS WITH 'POINT' THEN toString($x) " +
        "WHEN valueType($x) STARTS WITH 'LIST<' AND (valueType($x) CONTAINS 'DATE' OR valueType($x) CONTAINS 'TIME') THEN [e IN $x | toString(e)] " +
        "ELSE $x END"

    fun nodeQuery(includePrivate: Boolean, includeSystem: Boolean = false) =
        "MATCH (n) WHERE ${visible("n", includePrivate, includeSystem)} WITH n ORDER BY elementId(n) SKIP \$skip LIMIT \$limit " +
            "RETURN elementId(n) AS eid, labels(n) AS labels, [k IN keys(n) | {k: k, v: ${plain("n[k]")}}] AS props"

    fun relationshipQuery(includePrivate: Boolean, includeSystem: Boolean = false) =
        "MATCH (a)-[r]->(b) WHERE ${visible("a", includePrivate, includeSystem)} AND ${visible("b", includePrivate, includeSystem)} " +
            "WITH a, r, b ORDER BY elementId(r) SKIP \$skip LIMIT \$limit " +
            "RETURN type(r) AS type, elementId(a) AS src, elementId(b) AS dst, [k IN keys(r) | {k: k, v: ${plain("r[k]")}}] AS props"

    private const val TOTAL_QUERY = "MATCH (n) RETURN count(n) AS c"

    suspend fun run(
        graph: GraphStore,
        includePrivate: Boolean,
        exportedAt: String,
        includeSystem: Boolean = false,
        progress: (String) -> Unit = {},
    ): ExportResult {
        val total = (graph.run(TOTAL_QUERY).first("c") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0

        // Nodes, a page at a time.
        val refs = HashMap<String, String>()
        val byLabel = LinkedHashMap<String, MutableList<JsonObject>>()
        val counters = HashMap<String, Int>()
        var skip = 0
        while (true) {
            val page = graph.run(nodeQuery(includePrivate, includeSystem), pageParams(skip, NODE_PAGE))
            for (row in 0 until page.rows.size) {
                val eid = cell(page, row, "eid") ?: continue
                val label = (cell(page, row, "labels", asList = true) ?: "Node")
                val n = (counters[label] ?: 0) + 1
                counters[label] = n
                val ref = "$label:$n"
                refs[eid] = ref
                byLabel.getOrPut(label) { ArrayList() }.add(buildJsonObject {
                    put("ref", ref)
                    put("props", props(page, row))
                })
            }
            skip += page.rows.size
            progress("Reading nodes: $skip${if (total > 0) " of $total" else ""}")
            if (page.rows.size < NODE_PAGE) break
        }

        // Relationships between the nodes that were kept.
        val rels = ArrayList<JsonArray>()
        val typeCounts = LinkedHashMap<String, Int>()
        skip = 0
        while (true) {
            val page = graph.run(relationshipQuery(includePrivate, includeSystem), pageParams(skip, REL_PAGE))
            for (row in 0 until page.rows.size) {
                val from = refs[cell(page, row, "src")] ?: continue
                val to = refs[cell(page, row, "dst")] ?: continue
                val type = cell(page, row, "type") ?: continue
                typeCounts[type] = (typeCounts[type] ?: 0) + 1
                val p = props(page, row)
                rels += JsonArray(listOf(JsonPrimitive(type), JsonPrimitive(from), JsonPrimitive(to)) + if (p.isEmpty()) emptyList() else listOf(p))
            }
            skip += page.rows.size
            progress("Reading relationships: $skip")
            if (page.rows.size < REL_PAGE) break
        }

        val nodeCount = refs.size
        val leftOut = (total - nodeCount).coerceAtLeast(0)
        val counts = byLabel.mapValues { it.value.size }
        return ExportResult(write(exportedAt, includePrivate, includeSystem, nodeCount, rels.size, counts, typeCounts, leftOut, byLabel, rels), nodeCount, rels.size, counts, leftOut, includePrivate, includeSystem)
    }

    private fun pageParams(skip: Int, limit: Int) = JsonObject(mapOf("skip" to JsonPrimitive(skip), "limit" to JsonPrimitive(limit)))

    /** A text cell of [row]; with [asList] a list cell joined with `+` (a node with several labels). */
    private fun cell(r: QueryResult, row: Int, name: String, asList: Boolean = false): String? {
        val i = r.fields.indexOf(name)
        if (i < 0) return null
        val v = r.rows[row].getOrNull(i) ?: return null
        return if (asList) (v as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.sorted()?.joinToString("+")?.ifEmpty { null }
        else (v as? JsonPrimitive)?.contentOrNull
    }

    /** `[{k, v}, ...]` as an object. */
    private fun props(r: QueryResult, row: Int): JsonObject {
        val i = r.fields.indexOf("props")
        val list = (if (i >= 0) r.rows[row].getOrNull(i) else null) as? JsonArray ?: return JsonObject(emptyMap())
        val out = LinkedHashMap<String, JsonElement>()
        for (e in list) {
            val o = e as? JsonObject ?: continue
            val k = (o["k"] as? JsonPrimitive)?.contentOrNull ?: continue
            out[k] = o["v"] ?: JsonNull
        }
        return JsonObject(out)
    }

    /** One record per line, so the file reads well and a model can take it in pieces. */
    private fun write(
        exportedAt: String,
        includePrivate: Boolean,
        includeSystem: Boolean,
        nodes: Int,
        relationships: Int,
        counts: Map<String, Int>,
        types: Map<String, Int>,
        leftOut: Int,
        byLabel: Map<String, List<JsonObject>>,
        rels: List<JsonArray>,
    ): String = buildString {
        fun s(x: String) = JsonPrimitive(x).toString()
        append("{\n")
        append("\"format\": \"jarvis-memory-export\",\n\"version\": 1,\n\"exported_at\": ${s(exportedAt)},\n")
        append("\"about\": ${s(ABOUT)},\n")
        append("\"private_items_included\": $includePrivate,\n\"system_nodes_included\": $includeSystem,\n")
        append("\"left_out\": $leftOut,\n")
        append("\"counts\": ${JsonObject(mapOf("nodes" to JsonPrimitive(nodes), "relationships" to JsonPrimitive(relationships),
            "by_label" to JsonObject(counts.mapValues { JsonPrimitive(it.value) }), "by_relationship_type" to JsonObject(types.mapValues { JsonPrimitive(it.value) })))},\n")
        append("\"nodes\": {\n")
        append(byLabel.entries.joinToString(",\n") { (label, list) -> "${s(label)}: [\n" + list.joinToString(",\n") + "\n]" })
        append("\n},\n\"relationships\": [\n")
        append(rels.joinToString(",\n"))
        append("\n]\n}\n")
    }

    const val ABOUT = "A read-only copy of a Jarvis memory graph, written by the Jarvis app. `nodes` are grouped by label; each has a `ref` " +
        "(Label:N) and its `props`. `relationships` are [type, from ref, to ref, props]. Datetimes are text. The skill's own text and " +
        "migrations are not included."
}
