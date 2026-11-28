package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * "Not a single piece of information lost": the checks that compare what was converted with the copy of the old memory kept whole in the database
 * (the `Legacy` nodes). They run after the app's draft, after every batch the Gemini skill forms, and before the copy is allowed to be removed.
 * Each returns nothing when the conversion is whole. All read-only; the same Cypher is in the skill's `CONVERT CHECK` (so the model can see what is missing).
 *
 * What they prove: every old node is accounted for (became a node, or is kept as tags or in staging); every free-text value, name and key of an old
 * node appears in what it became; every old date and number is carried by what it became; every old Topic is a tag and every old sphere is a home or a
 * `spheres` entry on what it tagged or filed; every old link between two things is a link between what they became (or they became one node).
 */
object ConversionChecks {
    class Check(val name: String, val cypher: String, val params: JsonObject = JsonObject(emptyMap()), val blocking: Boolean = true)

    class Result(val name: String, val violations: List<String>, val blocking: Boolean) {
        val ok get() = violations.isEmpty()
    }

    /** Old properties that hold words, names or keys: their text must be found in what the item became. */
    val TEXT_KEYS = listOf(
        "old_text", "old_statement", "old_name", "old_reason", "old_context", "old_feeling", "old_stakes", "old_when_text", "old_relation",
        "old_category", "old_declined_reason", "old_pronoun_subject", "old_pronoun_object", "old_pronoun_possessive", "old_timezone", "old_language", "old_key",
    )
    val DATE_KEYS = listOf(
        "old_at", "old_created_at", "old_updated_at", "old_reviewed_at", "old_deadline", "old_time_anchor", "old_next_action_at",
        "old_when_from", "old_when_to", "old_declined_at",
    )
    val NUMBER_KEYS = listOf("old_price", "old_qty", "old_intensity", "old_confidence")

    /**
     * Old properties the draft re-expresses under another name or shape (and which the checks above or the unit tests cover). Every other old
     * property, one the draft did not know, must be on what the item became under the same `old_` name, with the same value.
     */
    val RE_EXPRESSED = TEXT_KEYS + DATE_KEYS + NUMBER_KEYS + listOf(
        "old_id", "old_status", "old_kind", "old_type", "old_origin", "old_action", "old_outcome", "old_cadence", "old_cadence_days", "old_cadence_time",
        "old_available", "old_unit", "old_private", "old_visibility", "old_level", "old_when_certainty", "old_trust_phase",
    )
    private val LINK_TYPES = listOf("ABOUT", "DERIVED_FROM", "BLOCKS", "ADDRESSES", "INVOLVES", "REVISES", "SUPERSEDES", "DEPENDS_ON", "BECAUSE", "OF", "AT")

    private fun params(vararg p: Pair<String, List<String>>) = JsonObject(p.associate { (k, v) -> k to JsonArray(v.map(::JsonPrimitive)) })

    /** One lower-cased text of every string (and list of strings) property of the nodes an old item became. */
    internal const val BLOB_EXPRESSION = "reduce(blob = '', x IN targets | blob + ' ' + reduce(s = '', p IN keys(x) | s + ' ' + CASE " +
        "WHEN valueType(x[p]) = 'STRING NOT NULL' THEN toLower(x[p]) " +
        "WHEN valueType(x[p]) STARTS WITH 'LIST<STRING' THEN toLower(reduce(t = '', e IN x[p] | t + ' ' + e)) ELSE '' END))"

    val all: List<Check> = listOf(
        Check("every old item is accounted for", "MATCH (l:Legacy) WHERE NOT (l)-[:BECAME]->() AND l.handled_as IS NULL RETURN l.ref AS id"),
        Check(
            "every old text, name and key is carried",
            "MATCH (l:Legacy)-[:BECAME]->(n) WITH l, collect(n) AS targets WHERE NOT any(x IN targets WHERE coalesce(x.convert_review, '') = 'secret' OR coalesce(x.secret_reviewed, false)) " +
                "WITH l, $BLOB_EXPRESSION AS blob " +
                "UNWIND [k IN keys(l) WHERE k IN \$keys AND valueType(l[k]) = 'STRING NOT NULL' AND trim(l[k]) <> ''] AS k " +
                "WITH l, k, blob WHERE NOT blob CONTAINS toLower(trim(l[k])) RETURN l.ref + ' ' + k AS id",
            params("keys" to TEXT_KEYS),
        ),
        Check(
            "every old date is carried",
            "MATCH (l:Legacy)-[:BECAME]->(n) WITH l, collect(n) AS targets " +
                "UNWIND [k IN keys(l) WHERE k IN \$keys AND valueType(l[k]) = 'STRING NOT NULL' AND l[k] =~ '^\\\\d{4}-\\\\d{2}-\\\\d{2}(T.*)?$'] AS k " +
                "WITH l, k, targets WHERE NOT any(x IN targets WHERE any(p IN keys(x) WHERE valueType(x[p]) STARTS WITH 'ZONED DATETIME' AND x[p].epochMillis = datetime(l[k]).epochMillis)) " +
                "RETURN l.ref + ' ' + k AS id",
            params("keys" to DATE_KEYS),
        ),
        Check(
            "every old number is carried",
            "MATCH (l:Legacy)-[:BECAME]->(n) WITH l, collect(n) AS targets " +
                "UNWIND [k IN keys(l) WHERE k IN \$keys AND valueType(l[k]) IN ['INTEGER NOT NULL', 'FLOAT NOT NULL']] AS k " +
                "WITH l, k, targets WHERE NOT any(x IN targets WHERE any(p IN keys(x) WHERE valueType(x[p]) IN ['INTEGER NOT NULL', 'FLOAT NOT NULL'] AND x[p] = l[k])) " +
                "RETURN l.ref + ' ' + k AS id",
            params("keys" to NUMBER_KEYS),
        ),
        Check(
            "every other old property is carried as itself",
            "MATCH (l:Legacy)-[:BECAME]->(n) WITH l, collect(n) AS targets " +
                "UNWIND [k IN keys(l) WHERE k STARTS WITH 'old_' AND NOT k IN \$handled] AS k " +
                "WITH l, k, targets WHERE NOT any(x IN targets WHERE coalesce(x[k] = l[k], false)) RETURN l.ref + ' ' + k AS id",
            params("handled" to RE_EXPRESSED),
        ),
        Check(
            "every old topic is a tag",
            "MATCH (a:Legacy)-[k:LEGACY_LINK {type: 'TAGGED'}]->(t:Legacy) WHERE NOT EXISTS { MATCH (a)-[:BECAME]->(x) WHERE t.old_name IN coalesce(x.tags, []) } " +
                "RETURN a.ref + ' ' + t.old_name AS id",
        ),
        Check(
            "every old sphere is a home or a spheres entry",
            "MATCH (a:Legacy)-[k:LEGACY_LINK {type: 'IN_SPHERE'}]->(s:Legacy) WHERE NOT EXISTS { MATCH (a)-[:BECAME]->(x) " +
                "WHERE s.old_name IN coalesce(x.spheres, []) OR (x)-[:IN]->(:Area {slug: s.old_name}) } RETURN a.ref + ' ' + s.old_name AS id",
        ),
        Check(
            "every old link between two things is a link between what they became",
            "MATCH (a:Legacy)-[k:LEGACY_LINK]->(b:Legacy) WHERE k.type IN \$types AND NOT EXISTS { MATCH (a)-[:BECAME]->(x), (b)-[:BECAME]->(y) WHERE x = y OR (x)--(y) } " +
                "RETURN a.ref + ' ' + k.type + ' ' + b.ref AS id",
            params("types" to LINK_TYPES),
        ),
        // Not a loss of the file (the staged copy still holds the text), so it does not block: but it is a loss in the new graph until the text is restated or restored.
        Check(
            "text withheld because it looked like a secret",
            "MATCH (n) WHERE n.convert_review = 'secret' RETURN n.id AS id",
            blocking = false,
        ),
    )

    suspend fun run(graph: GraphStore, only: List<Check> = all): List<Result> = only.map { c ->
        val rows = try {
            val r = graph.run(c.cypher, c.params)
            r.strings("id").ifEmpty { if (r.rows.isEmpty()) emptyList() else listOf("(${r.rows.size} rows)") }
        } catch (e: GraphException) {
            listOf("the check could not run: ${e.message}")
        }
        Result(c.name, rows, c.blocking)
    }

    /**
     * Puts back, as `was_<name>`, every old date and number that no longer appears on what its item became (an edit overwrote `updated_at`, a retype removed a nudge time).
     * Mechanical, adds a property and changes nothing else. Returns how many it restored.
     */
    suspend fun restoreCarried(graph: GraphStore): Int {
        var restored = 0
        for (key in DATE_KEYS) {
            val name = key.removePrefix("old_")
            val r = graph.run(
                "MATCH (l:Legacy)-[:BECAME]->(n) WHERE l.`$key` IS NOT NULL AND valueType(l.`$key`) = 'STRING NOT NULL' AND l.`$key` =~ '^\\\\d{4}-\\\\d{2}-\\\\d{2}(T.*)?$' " +
                    "WITH l, collect(n) AS targets WHERE NOT any(x IN targets WHERE any(p IN keys(x) WHERE valueType(x[p]) STARTS WITH 'ZONED DATETIME' AND x[p].epochMillis = datetime(l.`$key`).epochMillis)) " +
                    "WITH l, targets[0] AS n SET n.was_$name = datetime(l.`$key`) RETURN count(n) AS c",
                write = true,
            )
            restored += (r.first("c") as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        }
        for (key in NUMBER_KEYS) {
            val name = key.removePrefix("old_")
            val r = graph.run(
                "MATCH (l:Legacy)-[:BECAME]->(n) WHERE valueType(l.`$key`) IN ['INTEGER NOT NULL', 'FLOAT NOT NULL'] " +
                    "WITH l, collect(n) AS targets WHERE NOT any(x IN targets WHERE any(p IN keys(x) WHERE valueType(x[p]) IN ['INTEGER NOT NULL', 'FLOAT NOT NULL'] AND x[p] = l.`$key`)) " +
                    "WITH l, targets[0] AS n SET n.was_$name = l.`$key` RETURN count(n) AS c",
                write = true,
            )
            restored += (r.first("c") as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        }
        return restored
    }
}
