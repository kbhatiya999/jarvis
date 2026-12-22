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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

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
        fun parse(status: Int, text: String): QueryResult {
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
