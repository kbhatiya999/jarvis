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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private val JSON_HEADERS = headersOf(HttpHeaders.ContentType, "application/json")

class Neo4jClientTest {
    @Test fun readsUseReadModeWritesOmitItAndEndpointNormalizes() = runBlocking {
        assertEquals("https://abc123.databases.neo4j.io/db/neo4j/query/v2", Neo4jConnection("neo4j+s://abc123.databases.neo4j.io", "u", "p").endpoint())
        assertEquals("https://abc123.databases.neo4j.io/db/mine/query/v2", Neo4jConnection("https://abc123.databases.neo4j.io", "u", "p", "mine").endpoint())

        var seenBody = ""
        val readEngine = MockEngine { req ->
            seenBody = req.body.toByteArray().decodeToString()
            respond("""{"data":{"fields":["n","t"],"values":[[1,"a"],[2,"b"]]},"counters":{"containsUpdates":false,"nodesCreated":0}}""", HttpStatusCode.OK, JSON_HEADERS)
        }
        val r = Neo4jClient(HttpClient(readEngine)) { Neo4jConnection("neo4j+s://x.databases.neo4j.io", "neo4j", "secret") }
            .run("RETURN 1", JsonObject(mapOf("id" to JsonPrimitive("x"))), write = false)
        assertEquals("Read", (Json.parseToJsonElement(seenBody).jsonObject["accessMode"] as JsonPrimitive).content)
        assertEquals(listOf("a", "b"), r.strings("t"))

        var writeBody = ""
        val writeEngine = MockEngine { req ->
            writeBody = req.body.toByteArray().decodeToString()
            respond("""{"data":{"fields":[],"values":[]},"counters":{"containsUpdates":true,"nodesCreated":1}}""", HttpStatusCode.OK, JSON_HEADERS)
        }
        val w = Neo4jClient(HttpClient(writeEngine)) { Neo4jConnection("http://h", "u", "p") }.run("CREATE (n)", write = true)
        assertTrue("accessMode" !in Json.parseToJsonElement(writeBody).jsonObject)
        assertEquals("true", (w.counters?.get("containsUpdates") as JsonPrimitive).content)
    }

    @Test fun errorsAndUnreachableAnd202StatementFailureAreReported() = runBlocking {
        fun client(status: HttpStatusCode, body: String) =
            Neo4jClient(HttpClient(MockEngine { respond(body, status, JSON_HEADERS) })) { Neo4jConnection("http://h", "u", "p") }
        assertFailsWith<GraphException> { client(HttpStatusCode.Unauthorized, """{"errors":[{"message":"Invalid credential."}]}""").run("RETURN 1") }
        assertTrue(assertFailsWith<GraphException> { client(HttpStatusCode.OK, "not json").run("RETURN 1") }.message!!.contains("can't read"))

        val unreachable = Neo4jClient(HttpClient(MockEngine { throw java.io.IOException("connection refused") })) { Neo4jConnection("http://h", "u", "p") }
        assertTrue(assertFailsWith<GraphException> { unreachable.run("RETURN 1") }.unreachable)

        val body202 = """{"data":{"fields":["c"],"values":[]},"errors":[{"code":"Neo.ClientError.Statement.TypeError","message":"Property values can only be of primitive types or arrays thereof."}]}"""
        assertTrue("primitive types" in assertFailsWith<GraphException> { Neo4jClient.parse(202, body202) }.message!!)
    }

    @Test fun toolJsonIsCappedAndKeepsCounters() {
        val big = QueryResult(listOf("t"), List(500) { listOf(JsonPrimitive("x".repeat(100))) }, null)
        val text = big.toToolJson(2_000)
        assertTrue(text.length < 2_300 && "\"truncated\":true" in text && "\"rowCount\":500" in text)
        val withCounters = qr(listOf("a"), listOf(1), counters = updates(2)).toToolJson(1_000)
        assertTrue("\"nodesCreated\":2" in withCounters && "containsUpdates" in withCounters)
    }
}
