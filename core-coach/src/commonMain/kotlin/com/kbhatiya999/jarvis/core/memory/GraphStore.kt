package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What the skill's three tools run on. One implementation talks to Neo4j over HTTPS; tests use a fake. */
interface GraphStore {
    /** Runs one statement. [write] false means the server itself refuses any write. */
    suspend fun run(statement: String, params: JsonObject = JsonObject(emptyMap()), write: Boolean = false): QueryResult
}

/** Where and how to reach the graph. [url] may be an Aura `neo4j+s://` address; see [endpoint]. */
data class Neo4jConnection(val url: String, val user: String, val password: String, val database: String = "neo4j") {
    val configured get() = url.isNotBlank() && user.isNotBlank() && password.isNotEmpty()

    /** The Query API URL: `neo4j+s://abc.databases.neo4j.io` and `https://abc.databases.neo4j.io` both give `https://abc.databases.neo4j.io/db/neo4j/query/v2`. */
    fun endpoint(): String = baseUrl() + "/db/" + database.ifBlank { "neo4j" } + "/query/v2"

    fun baseUrl(): String {
        var u = url.trim().trimEnd('/')
        val scheme = u.substringBefore("://", "")
        val rest = if (scheme.isEmpty()) u else u.substringAfter("://")
        val host = rest.substringBefore('/')
        return when (scheme.lowercase()) {
            "http", "https" -> "$scheme://$host"
            "" -> "https://$host"
            // neo4j, neo4j+s, neo4j+ssc, bolt, bolt+s, bolt+ssc: the Bolt address; the Query API is on the HTTPS port of the same host.
            else -> "https://" + host.substringBefore(':')
        }
    }
}

fun JsonObject.nonZeroCounters(): JsonObject = JsonObject(filterValues { v ->
    val p = v as? JsonPrimitive
    p != null && p.contentOrNull != "0" && p.contentOrNull != "false" && p !is JsonNull
})

fun QueryResult.toToolJson(maxChars: Int): String {
    val out = StringBuilder()
    var kept = 0
    val rowsJson = ArrayList<String>()
    var size = 0
    for (r in rows) {
        val s = JsonArray(r).toString()
        if (size + s.length > maxChars) break
        rowsJson.add(s); size += s.length + 1; kept++
    }
    out.append("{\"fields\":").append(JsonArray(fields.map { JsonPrimitive(it) })).append(",\"rows\":[")
    out.append(rowsJson.joinToString(",")).append("],\"rowCount\":").append(rows.size)
    if (kept < rows.size) out.append(",\"truncated\":true,\"shown\":").append(kept)
    counters?.nonZeroCounters()?.takeIf { it.isNotEmpty() }?.let { out.append(",\"counters\":").append(it) }
    out.append('}')
    return out.toString()
}
