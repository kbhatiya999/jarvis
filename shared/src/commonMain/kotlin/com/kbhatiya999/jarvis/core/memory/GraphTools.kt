package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import dev.freellm.ToolCall
import dev.freellm.ToolDef

/** What a tool call gave back to the model. [unreachable]: the graph could not be reached at all. */
class ToolOutput(val text: String, val isError: Boolean = false, val wrote: Boolean = false, val unreachable: Boolean = false)

/**
 * Rules the client applies whatever the model does (03-android-thin-client.md 5): [thirdParty] marks a provider outside Google's
 * and Neo4j's trust boundary (Groq, OpenRouter); [allowPrivate] lets such a provider see `private` nodes (spec Q5). `vault` is
 * never shown to a third party. These are guards against a careless model, not a security boundary against a hostile one.
 */
data class GraphPolicy(val thirdParty: Boolean, val allowPrivate: Boolean = false, val maxResultChars: Int = DEFAULT_RESULT_CHARS) {
    companion object {
        /** One tool result, at most, for a model with room (19/5.2: a small model gets [ToolResults.SMALL_MODEL_RESULT_CHARS]). */
        const val DEFAULT_RESULT_CHARS = 12_000
    }
}

/** Looks at a Cypher statement without a parser: enough to keep reads read-only, writes single and bulk deletes confirmed. */
internal object Cypher {
    /** The statement with string literals, comments and `backtick` names blanked out, so words inside text do not count. */
    fun skeleton(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\'' || c == '"' || c == '`' -> {
                    i++
                    while (i < s.length && s[i] != c) { if (s[i] == '\\') i++; i++ }
                    i++
                    out.append(' ')
                }
                c == '/' && i + 1 < s.length && s[i + 1] == '/' -> { while (i < s.length && s[i] != '\n') i++ }
                c == '/' && i + 1 < s.length && s[i + 1] == '*' -> {
                    i += 2
                    while (i + 1 < s.length && !(s[i] == '*' && s[i + 1] == '/')) i++
                    i += 2
                    out.append(' ')
                }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }

    private val writeWords = Regex("\\b(CREATE|MERGE|DELETE|DETACH|SET|REMOVE|DROP|FOREACH|LOAD)\\b", RegexOption.IGNORE_CASE)
    fun writesData(s: String) = writeWords.containsMatchIn(skeleton(s))

    /** One statement: a `;` may only end it. */
    fun isSingle(s: String): Boolean = !skeleton(s).trim().trimEnd(';').contains(';')

    private val detach = Regex("\\bDETACH\\s+DELETE\\b", RegexOption.IGNORE_CASE)
    private val drop = Regex("\\bDROP\\b", RegexOption.IGNORE_CASE)
    private val bulkWords = Regex("\\b(DELETE|SET|REMOVE)\\b", RegexOption.IGNORE_CASE)
    private val where = Regex("\\bWHERE\\b", RegexOption.IGNORE_CASE)

    /**
     * DETACH DELETE and DROP always; DELETE, SET or REMOVE with nothing narrowing it (no WHERE, no `{id: ...}` map, no parameter),
     * which would touch every node of a label; and anything naming the vault.
     */
    fun isDestructive(s: String): Boolean {
        val k = skeleton(s)
        if (detach.containsMatchIn(k) || drop.containsMatchIn(k)) return true
        if (s.contains("vault", ignoreCase = true)) return true
        return bulkWords.containsMatchIn(k) && !where.containsMatchIn(k) && !k.contains('{') && !k.contains('$')
    }

    fun mentionsVault(s: String) = s.contains("vault", ignoreCase = true)

    private val meta = Regex("^\\s*(CALL\\s+db\\.|SHOW\\b)", RegexOption.IGNORE_CASE)
    fun mentionsVisibility(s: String) = s.contains("visibility", ignoreCase = true) || meta.containsMatchIn(s)
}

/**
 * The skill's three tools (`get-schema`, `read-cypher`, `write-cypher`, the names the Neo4j MCP server uses) on top of a
 * [GraphStore], with the client's own guardrails.
 */
class GraphTools(
    private val graph: GraphStore,
    private val policy: GraphPolicy,
    /** Asked before a destructive statement runs; false (or no answer) refuses it. */
    private val confirm: suspend (String) -> Boolean = { false },
) {
    val definitions: List<ToolDef> = listOf(
        ToolDef("get-schema", "Lists the node labels, relationship types and property names in the memory graph."),
        ToolDef(
            "read-cypher",
            "Runs one read-only Cypher statement and returns its rows. Pass values as parameters.",
            toolSchema(
                Triple("query", "One read-only Cypher statement.", true),
                Triple("params", "The statement's parameters as JSON object text, e.g. {\"id\":\"x\"}. Leave out if none.", false),
            ),
        ),
        ToolDef(
            "write-cypher",
            "Runs one Cypher statement that changes the graph and returns its counters or rows. One statement per call.",
            toolSchema(
                Triple("query", "One Cypher statement.", true),
                Triple("params", "The statement's parameters as JSON object text, e.g. {\"id\":\"x\"}. Leave out if none.", false),
                Triple("reason", "One short sentence: why this write, shown to the user.", true),
            ),
        ),
    )

    suspend fun execute(call: ToolCall): ToolOutput = try {
        when (call.name) {
            "get-schema" -> ToolOutput(graph.run(SCHEMA_QUERY).toToolJson(policy.maxResultChars))
            "read-cypher" -> run(call, write = false)
            "write-cypher" -> run(call, write = true)
            else -> ToolOutput("Unknown tool ${call.name}. The tools are get-schema, read-cypher and write-cypher.", isError = true)
        }
    } catch (e: GraphException) {
        ToolOutput(e.message ?: "The graph returned an error.", isError = true, unreachable = e.unreachable)
    }

    private suspend fun run(call: ToolCall, write: Boolean): ToolOutput {
        val statement = (call.arguments["query"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (statement.isEmpty()) return ToolOutput("The query is empty.", isError = true)
        if (!Cypher.isSingle(statement)) return ToolOutput("One statement per call: remove the extra statement after the semicolon.", isError = true)
        if (!write && Cypher.writesData(statement)) {
            return ToolOutput("read-cypher is read-only. Use write-cypher for statements that create, set, delete or merge.", isError = true)
        }
        if (policy.thirdParty) {
            if (Cypher.mentionsVault(statement)) return ToolOutput("Vault content is never available to this model provider.", isError = true)
            if (!policy.allowPrivate && !Cypher.mentionsVisibility(statement)) {
                return ToolOutput("This model provider may only see visibility 'normal': add a visibility = 'normal' condition to the statement.", isError = true)
            }
        }
        val params = when (val p = call.arguments["params"]) {
            null, JsonNull -> JsonObject(emptyMap())
            is JsonObject -> p
            is JsonPrimitive -> {
                val text = p.contentOrNull?.trim().orEmpty()
                if (text.isEmpty()) JsonObject(emptyMap())
                else (try { Json.parseToJsonElement(text) as? JsonObject } catch (e: Exception) { null })
                    ?: return ToolOutput("params must be a JSON object, e.g. {\"id\":\"x\"}.", isError = true)
            }
            else -> return ToolOutput("params must be a JSON object.", isError = true)
        }
        if (write && Cypher.isDestructive(statement) && !confirm(statement)) {
            return ToolOutput("Not run: this statement deletes or changes many things, and the user has not confirmed it. Tell the user what you wanted to do and ask them to confirm in the app.", isError = true)
        }
        val result = graph.run(statement, params, write)
        val reason = (call.arguments["reason"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val shown = if (policy.thirdParty) withhold(result) else null
        val text = (shown ?: result).toToolJson(policy.maxResultChars)
        // The Query API reports counters. Aura's MCP has none: there, only the rows a write returns prove it did something.
        val changed = write && (
            if (result.counters != null) (result.counters["containsUpdates"] as? JsonPrimitive)?.contentOrNull == "true" else result.rows.isNotEmpty()
        )
        val note = buildString {
            if (shown != null && shown.rows.size < result.rows.size) append(" (some rows were withheld: private or vault)")
            if (write && result.counters == null && result.rows.isEmpty()) append(" (no rows came back: if you expected a change, none happened, or the statement has no RETURN)")
        }
        return ToolOutput(text + note, wrote = changed).also { lastReason = if (changed) reason.ifBlank { statement.take(80) } else null }
    }

    /** The reason given with the last successful write, for the chat's "decision" line. */
    var lastReason: String? = null
        private set

    /** Drops rows that carry a node more private than the provider may see. */
    private fun withhold(r: QueryResult): QueryResult {
        fun blocked(v: JsonElement): Boolean = when (v) {
            is JsonObject -> {
                val vis = ((v["properties"] as? JsonObject)?.get("visibility") as? JsonPrimitive)?.contentOrNull
                vis == "vault" || (vis == "private" && !policy.allowPrivate) || v.values.any { blocked(it) }
            }
            is JsonArray -> v.any { blocked(it) }
            else -> false
        }
        return QueryResult(r.fields, r.rows.filter { row -> row.none { blocked(it) } }, r.counters)
    }

    companion object {
        const val SCHEMA_QUERY = "CALL db.labels() YIELD label WITH collect(label) AS labels " +
            "CALL db.relationshipTypes() YIELD relationshipType WITH labels, collect(relationshipType) AS relationships " +
            "CALL db.propertyKeys() YIELD propertyKey RETURN labels, relationships, collect(propertyKey) AS properties"
    }
}
