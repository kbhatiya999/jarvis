package com.kbhatiya999.jarvis.core.memory

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * The graph through Neo4j Aura's hosted MCP server instead of the Query API: JSON-RPC over MCP's Streamable HTTP, signed in with
 * [McpOAuth], calling the same tools the Gemini app's connector uses (`read-cypher`, `write-cypher`).
 *
 * What Aura's server does, seen by calling it (2026-11-28): a result is a JSON array of records keyed by column name (keys come back
 * alphabetical, so column order is lost); **there are no counters**, so a write is only proven by the rows it returns; a datetime
 * comes back as an error object (`{"Message":"utcDateTimeNamedZone"}`), so queries return `toString(datetime)`.
 */
class McpGraph(
    private val http: HttpClient,
    private val mcpUrl: () -> String,
    private val auth: McpOAuth,
) : GraphStore {
    private var sessionId: String? = null
    private var initialized = false
    private var nextId = 1

    override suspend fun run(statement: String, params: JsonObject, write: Boolean): QueryResult {
        val text = callTool(
            if (write) "write-cypher" else "read-cypher",
            buildJsonObject {
                put("query", statement)
                if (params.isNotEmpty()) put("params", params)
            },
        )
        return parseResult(text)
    }

    /** Calls one MCP tool and returns its text. A tool that reports an error throws [GraphException] with its message. */
    suspend fun callTool(name: String, arguments: JsonObject): String {
        val result = request("tools/call", buildJsonObject { put("name", name); put("arguments", arguments) })
        val text = (result["content"] as? JsonArray)
            ?.mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull }?.joinToString("\n").orEmpty()
        if ((result["isError"] as? JsonPrimitive)?.booleanOrNull == true) throw GraphException(text.ifBlank { "The memory tool reported an error." })
        return text
    }

    // ---- the protocol

    private suspend fun request(method: String, params: JsonObject, retried: Boolean = false): JsonObject {
        ensureInitialized()
        val id = nextId++
        val resp = post(rpc(id, method, params), withSession = true)
        // A server that forgot the session says 404: start a new one once.
        if (resp.status.value == 404 && sessionId != null && !retried) {
            reset()
            return request(method, params, retried = true)
        }
        return result(resp, id)
    }

    private suspend fun ensureInitialized() {
        if (initialized) return
        val id = nextId++
        val resp = post(
            rpc(id, "initialize", buildJsonObject {
                put("protocolVersion", PROTOCOL)
                put("capabilities", JsonObject(emptyMap()))
                put("clientInfo", buildJsonObject { put("name", "Jarvis"); put("version", "v3") })
            }),
            withSession = false,
        )
        result(resp, id)
        resp.headers[SESSION_HEADER]?.let { sessionId = it }
        initialized = true
        // The spec asks for this notification; a server that answers it with an error is not worth failing the call for.
        try {
            post(buildJsonObject { put("jsonrpc", "2.0"); put("method", "notifications/initialized") }.toString(), withSession = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: GraphException) {
            // ignored on purpose
        }
    }

    private fun reset() {
        sessionId = null
        initialized = false
    }

    private fun rpc(id: Int, method: String, params: JsonObject) = buildJsonObject {
        put("jsonrpc", "2.0"); put("id", id); put("method", method); put("params", params)
    }.toString()

    private suspend fun post(body: String, withSession: Boolean): HttpResponse {
        val url = mcpUrl().trim()
        val token = auth.accessToken(url)
            ?: throw GraphException("Not signed in to Aura. Open Settings, Memory login, and sign in.", signedOut = true)
        val resp = try {
            http.post(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                header(HttpHeaders.Accept, "application/json, text/event-stream")
                if (withSession) {
                    header("MCP-Protocol-Version", PROTOCOL)
                    sessionId?.let { header(SESSION_HEADER, it) }
                }
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw GraphException("Can't reach Aura's memory server at $url: ${e.message ?: e::class.simpleName}", unreachable = true)
        }
        if (resp.status.value == 401) {
            // A token the server will not take is revoked or for another address: signing in again is the only fix.
            auth.signOut()
            reset()
            throw GraphException("Aura did not accept the sign-in. Open Settings, Memory login, and sign in again.", signedOut = true)
        }
        return resp
    }

    /** The JSON-RPC result of [resp] for request [id]; the body is plain JSON or an event stream. */
    private suspend fun result(resp: HttpResponse, id: Int): JsonObject {
        val status = resp.status.value
        val text = resp.bodyAsText()
        if (status !in 200..299) {
            if (status == 404) throw GraphException("Aura's memory server was not found at that address (HTTP 404).")
            throw GraphException("Aura's memory server answered HTTP $status: ${text.take(200)}", unreachable = status in 502..504)
        }
        val messages = if (resp.headers[HttpHeaders.ContentType].orEmpty().startsWith("text/event-stream")) sseMessages(text) else listOfNotNull(parseObject(text))
        val msg = messages.firstOrNull { (it["id"] as? JsonPrimitive)?.contentOrNull == id.toString() }
            ?: messages.lastOrNull { it["result"] != null || it["error"] != null }
            ?: throw GraphException("Aura's memory server sent an answer the app can't read.")
        (msg["error"] as? JsonObject)?.let { throw GraphException((it["message"] as? JsonPrimitive)?.contentOrNull ?: "The memory server returned an error.") }
        return msg["result"] as? JsonObject ?: JsonObject(emptyMap())
    }

    companion object {
        /** The MCP version this client speaks; a server may answer with an older one, which is fine for tool calls. */
        const val PROTOCOL = "2025-06-18"
        private const val SESSION_HEADER = "Mcp-Session-Id"

        private fun parseObject(text: String): JsonObject? = try { Json.parseToJsonElement(text) as? JsonObject } catch (e: Exception) { null }

        /** The JSON of every `data:` event in an event stream. */
        internal fun sseMessages(text: String): List<JsonObject> = text.split("\n\n", "\r\n\r\n").mapNotNull { event ->
            val data = event.lineSequence().filter { it.startsWith("data:") }.joinToString("\n") { it.removePrefix("data:").trimStart() }
            if (data.isBlank()) null else parseObject(data)
        }

        /** A tool's text as a [QueryResult]: an array of records becomes rows; anything else is one row. No counters (the server has none). */
        internal fun parseResult(text: String): QueryResult {
            val el = try { Json.parseToJsonElement(text) } catch (e: Exception) { return QueryResult(listOf("result"), listOf(listOf(JsonPrimitive(text))), null) }
            return when (el) {
                is JsonArray -> {
                    val objs = el.mapNotNull { it as? JsonObject }
                    if (objs.size == el.size) {
                        val fields = LinkedHashSet<String>().apply { objs.forEach { addAll(it.keys) } }.toList()
                        QueryResult(fields, objs.map { o -> fields.map { o[it] ?: JsonNull } }, null)
                    } else {
                        QueryResult(listOf("result"), el.map { listOf(it) }, null)
                    }
                }
                is JsonObject -> QueryResult(el.keys.toList(), listOf(el.values.toList()), null)
                else -> QueryResult(listOf("result"), listOf(listOf(el)), null)
            }
        }
    }
}
