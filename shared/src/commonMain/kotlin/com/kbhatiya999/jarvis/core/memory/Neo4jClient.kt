package com.kbhatiya999.jarvis.core.memory

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

/** A statement failed, the database could not be reached ([unreachable]), or the Aura sign-in is gone ([signedOut]). The message is fit to show the user. */
class GraphException(message: String, val unreachable: Boolean = false, val signedOut: Boolean = false) : Exception(message)

/** Rows of one statement. Values are plain JSON: a node is `{elementId, labels, properties}`, a datetime a string. */
class QueryResult(val fields: List<String>, val rows: List<List<JsonElement>>, val counters: JsonObject?) {
    /** Column [name] of every row, as strings (null values dropped). */
    fun strings(name: String): List<String> {
        val i = fields.indexOf(name)
        if (i < 0) return emptyList()
        return rows.mapNotNull { (it.getOrNull(i) as? JsonPrimitive)?.contentOrNull }
    }

    fun first(name: String): JsonElement? = fields.indexOf(name).takeIf { it >= 0 }?.let { rows.firstOrNull()?.getOrNull(it) }
}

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

/**
 * The Neo4j Query API (`POST /db/{db}/query/v2`, basic auth, JSON). Verified against Neo4j 5.26; Aura serves the same API on
 * `https://<id>.databases.neo4j.io` (checked on a real Aura instance only when the user tests the connection in the app).
 */
class Neo4jClient(private val http: HttpClient, private val connection: () -> Neo4jConnection) : GraphStore {
    override suspend fun run(statement: String, params: JsonObject, write: Boolean): QueryResult {
        val c = connection()
        if (!c.configured) throw GraphException("Memory is not set up: add the Neo4j address, user and password under Memory and models.")
        val body = buildJsonObject {
            put("statement", statement)
            put("parameters", params)
            put("includeCounters", true)
            if (!write) put("accessMode", "Read")
        }
        val text: String
        val status: Int
        try {
            val auth = Base64.Default.encode("${c.user}:${c.password}".encodeToByteArray())
            val resp = http.post(c.endpoint()) {
                header(HttpHeaders.Authorization, "Basic $auth")
                header(HttpHeaders.Accept, "application/json")
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
            status = resp.status.value
            text = resp.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw GraphException("Can't reach Neo4j at ${c.baseUrl()}: ${e.message ?: e::class.simpleName}", unreachable = true)
        }
        return parse(status, text)
    }

    companion object {
        internal fun parse(status: Int, text: String): QueryResult {
            val json = try { Json.parseToJsonElement(text) as? JsonObject } catch (e: Exception) { null }
            if (status !in 200..299) {
                val message = (json?.get("errors") as? JsonArray)?.firstOrNull()?.jsonObject?.get("message")?.let { (it as? JsonPrimitive)?.contentOrNull }
                throw GraphException(
                    when {
                        status == 401 -> "Neo4j refused the login (wrong user or password)."
                        status == 404 -> "Neo4j has no such database or Query API at that address (HTTP 404). ${message.orEmpty()}".trim()
                        message != null -> message
                        else -> "Neo4j answered HTTP $status."
                    },
                    unreachable = status in 502..504,
                )
            }
            // The Query API answers a statement that fails while it runs with 202 and an `errors` array, not with an error status: that is a failure, not an empty result.
            ((json?.get("errors") as? JsonArray)?.firstOrNull() as? JsonObject)?.let { e ->
                throw GraphException((e["message"] as? JsonPrimitive)?.contentOrNull ?: "Neo4j reported an error while running the statement.")
            }
            val data = json?.get("data") as? JsonObject ?: throw GraphException("Neo4j sent an answer the app can't read.")
            val fields = (data["fields"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull ?: "" } ?: emptyList()
            val rows = (data["values"] as? JsonArray)?.map { row -> (row as? JsonArray)?.toList() ?: listOf(row) } ?: emptyList()
            return QueryResult(fields, rows, json["counters"] as? JsonObject)
        }
    }
}

internal fun JsonObject.nonZeroCounters(): JsonObject = JsonObject(filterValues { v ->
    val p = v as? JsonPrimitive
    p != null && p.contentOrNull != "0" && p.contentOrNull != "false" && p !is JsonNull
})

internal fun QueryResult.toToolJson(maxChars: Int): String {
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
