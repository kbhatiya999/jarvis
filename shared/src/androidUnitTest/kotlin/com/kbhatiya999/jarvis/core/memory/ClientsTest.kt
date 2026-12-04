package com.kbhatiya999.jarvis.core.memory

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import dev.freellm.ChatMessage
import dev.freellm.LlmException
import dev.freellm.ModelRef
import dev.freellm.OpenAiCompatClient
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.ToolCall
import dev.freellm.ToolDef

private val JSON_HEADERS = headersOf(HttpHeaders.ContentType, "application/json")

class Neo4jClientTest {
    @Test fun endpointFromAnAuraBoltAddress() {
        assertEquals("https://abc123.databases.neo4j.io/db/neo4j/query/v2", Neo4jConnection("neo4j+s://abc123.databases.neo4j.io", "u", "p").endpoint())
        assertEquals("https://abc123.databases.neo4j.io/db/neo4j/query/v2", Neo4jConnection("bolt+s://abc123.databases.neo4j.io:7687/", "u", "p").endpoint())
        assertEquals("https://abc123.databases.neo4j.io/db/mine/query/v2", Neo4jConnection("https://abc123.databases.neo4j.io", "u", "p", "mine").endpoint())
        assertEquals("https://abc123.databases.neo4j.io/db/neo4j/query/v2", Neo4jConnection("abc123.databases.neo4j.io", "u", "p").endpoint())
        assertEquals("http://127.0.0.1:17474/db/neo4j/query/v2", Neo4jConnection("http://127.0.0.1:17474", "u", "p").endpoint())
    }

    @Test fun readsGoWithReadModeAndBasicAuth() = runBlocking {
        var seenBody = ""
        var seenAuth = ""
        var seenUrl = ""
        val engine = MockEngine { req ->
            seenBody = req.body.toByteArray().decodeToString(); seenAuth = req.headers[HttpHeaders.Authorization].orEmpty(); seenUrl = req.url.toString()
            respond("""{"data":{"fields":["n","t"],"values":[[1,"a"],[2,"b"]]},"counters":{"containsUpdates":false,"nodesCreated":0}}""", HttpStatusCode.OK, JSON_HEADERS)
        }
        val client = Neo4jClient(HttpClient(engine)) { Neo4jConnection("neo4j+s://x.databases.neo4j.io", "neo4j", "secret") }
        val r = client.run("RETURN 1", JsonObject(mapOf("id" to JsonPrimitive("x"))), write = false)
        assertEquals("https://x.databases.neo4j.io/db/neo4j/query/v2", seenUrl)
        assertEquals("Basic bmVvNGo6c2VjcmV0", seenAuth)
        val body = Json.parseToJsonElement(seenBody).jsonObject
        assertEquals("Read", (body["accessMode"] as JsonPrimitive).content)
        assertEquals("x", ((body["parameters"] as JsonObject)["id"] as JsonPrimitive).content)
        assertEquals(listOf("n", "t"), r.fields)
        assertEquals(2, r.rows.size)
        assertEquals(listOf("a", "b"), r.strings("t"))
    }

    @Test fun writesOmitReadMode() = runBlocking {
        var body = ""
        val engine = MockEngine { req -> body = req.body.toByteArray().decodeToString(); respond("""{"data":{"fields":[],"values":[]},"counters":{"containsUpdates":true,"nodesCreated":1}}""", HttpStatusCode.OK, JSON_HEADERS) }
        val r = Neo4jClient(HttpClient(engine)) { Neo4jConnection("http://h", "u", "p") }.run("CREATE (n)", write = true)
        assertTrue("accessMode" !in Json.parseToJsonElement(body).jsonObject)
        assertEquals("true", (r.counters?.get("containsUpdates") as JsonPrimitive).content)
    }

    @Test fun errorsAreReadable() = runBlocking {
        fun client(status: HttpStatusCode, body: String) =
            Neo4jClient(HttpClient(MockEngine { respond(body, status, JSON_HEADERS) })) { Neo4jConnection("http://h", "u", "p") }
        assertEquals("Neo4j refused the login (wrong user or password).", assertFailsWith<GraphException> { client(HttpStatusCode.Unauthorized, """{"errors":[{"message":"Invalid credential."}]}""").run("RETURN 1") }.message)
        assertTrue(assertFailsWith<GraphException> { client(HttpStatusCode.BadRequest, """{"errors":[{"code":"x","message":"Invalid input 'RETRN'"}]}""").run("RETRN 1") }.message!!.contains("RETRN"))
        assertTrue(assertFailsWith<GraphException> { client(HttpStatusCode.NotFound, "{}").run("RETURN 1") }.message!!.contains("404"))
        assertTrue(assertFailsWith<GraphException> { client(HttpStatusCode.OK, "not json").run("RETURN 1") }.message!!.contains("can't read"))
    }

    @Test fun anUnreachableServerIsMarkedUnreachable() = runBlocking {
        val client = Neo4jClient(HttpClient(MockEngine { throw java.io.IOException("connection refused") })) { Neo4jConnection("http://h", "u", "p") }
        assertTrue(assertFailsWith<GraphException> { client.run("RETURN 1") }.unreachable)
    }

    @Test fun missingCredentialsSayWhatToDo() = runBlocking {
        val client = Neo4jClient(HttpClient(MockEngine { respond("{}") })) { Neo4jConnection("", "", "") }
        assertTrue(assertFailsWith<GraphException> { client.run("RETURN 1") }.message!!.contains("Memory is not set up"))
    }

    @Test fun toolJsonIsCappedAndKeepsCounters() {
        val big = QueryResult(listOf("t"), List(500) { listOf(JsonPrimitive("x".repeat(100))) }, null)
        val text = big.toToolJson(2_000)
        assertTrue(text.length < 2_300)
        assertTrue("\"truncated\":true" in text)
        assertTrue("\"rowCount\":500" in text)
        val withCounters = qr(listOf("a"), listOf(1), counters = updates(2)).toToolJson(1_000)
        assertTrue("\"nodesCreated\":2" in withCounters && "containsUpdates" in withCounters)
    }

    @Test fun aStatementThatFailsWhileItRunsIsAnErrorEvenThoughTheStatusIs202() {
        val body = """{"data":{"fields":["c"],"values":[]},"errors":[{"code":"Neo.ClientError.Statement.TypeError","message":"Property values can only be of primitive types or arrays thereof."}]}"""
        val e = kotlin.test.assertFailsWith<GraphException> { Neo4jClient.parse(202, body) }
        assertTrue("primitive types" in e.message!!, e.message)
        assertEquals(listOf("c"), Neo4jClient.parse(200, """{"data":{"fields":["c"],"values":[[1]]}}""").fields, "an answer without errors still reads")
    }
}
