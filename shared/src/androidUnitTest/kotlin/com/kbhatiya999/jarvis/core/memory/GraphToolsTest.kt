package com.kbhatiya999.jarvis.core.memory

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import dev.freellm.ToolCall

class CypherTest {
    @Test fun wordsInsideTextDoNotCount() {
        assertFalse(Cypher.writesData("MATCH (n {title: 'create a set of merge rules'}) RETURN n"))
        assertFalse(Cypher.writesData("MATCH (n) // delete everything later\nRETURN n"))
        assertTrue(Cypher.writesData("MATCH (n) SET n.x = 1"))
        assertTrue(Cypher.writesData("create (n)"))
        assertTrue(Cypher.writesData("MATCH (n) FOREACH (x IN [1] | DELETE n)"))
    }

    @Test fun oneStatementOnly() {
        assertTrue(Cypher.isSingle("MATCH (n) RETURN n;"))
        assertTrue(Cypher.isSingle("MATCH (n {title: 'a; b'}) RETURN n"))
        assertFalse(Cypher.isSingle("MATCH (n) RETURN n; MATCH (m) DETACH DELETE m"))
    }

    @Test fun destructiveMeansWideDeletesAndTheVault() {
        assertTrue(Cypher.isDestructive("MATCH (n) DETACH DELETE n"))
        assertTrue(Cypher.isDestructive("MATCH (n) WHERE n.id = \$id DETACH DELETE n"), "DETACH DELETE always asks")
        assertTrue(Cypher.isDestructive("DROP CONSTRAINT x"))
        assertTrue(Cypher.isDestructive("MATCH (n:Task) SET n.status = 'dropped'"), "a SET over every Task")
        assertTrue(Cypher.isDestructive("MATCH (n {id: 'a'}) SET n.visibility = 'vault'"), "anything naming the vault")
        // Archiving a node deletes one IN edge: targeted, so no question.
        assertFalse(Cypher.isDestructive("MATCH (n {id: \$id})-[r:IN]->(c) DELETE r"))
        assertFalse(Cypher.isDestructive("MATCH (n:Task) WHERE n.id = \$id SET n.status = 'done'"))
        assertFalse(Cypher.isDestructive("CREATE (e:Event {id: randomUUID(), type: 'said'})"))
        assertFalse(Cypher.isDestructive("MERGE (p:Person {id: 'me'}) SET p.name = \$name"))
    }
}

class GraphToolsTest {
    private fun tools(graph: FakeGraph, thirdParty: Boolean = false, allowPrivate: Boolean = false, confirm: suspend (String) -> Boolean = { false }) =
        GraphTools(graph, GraphPolicy(thirdParty, allowPrivate), confirm)

    private fun callOf(name: String, query: String? = null, params: Any? = null, reason: String? = null): ToolCall {
        val m = mutableMapOf<String, kotlinx.serialization.json.JsonElement>()
        if (query != null) m["query"] = JsonPrimitive(query)
        if (params != null) m["params"] = json(params)
        if (reason != null) m["reason"] = JsonPrimitive(reason)
        return ToolCall("c", name, JsonObject(m))
    }

    @Test fun readRunsInReadMode_andRefusesWrites() = runBlocking {
        val g = FakeGraph { _, _, _ -> qr(listOf("n"), listOf(1)) }
        val t = tools(g)
        val ok = t.execute(callOf("read-cypher", "MATCH (n) RETURN count(n) AS n"))
        assertFalse(ok.isError); assertTrue("\"rowCount\":1" in ok.text)
        assertEquals(false, g.calls.single().third, "reads ask the server for read access")
        val bad = t.execute(callOf("read-cypher", "CREATE (n:X)"))
        assertTrue(bad.isError && "read-only" in bad.text)
        assertEquals(1, g.calls.size, "the refused statement never reached the graph")
    }

    @Test fun oneStatementPerCall() = runBlocking {
        val g = FakeGraph()
        val r = tools(g).execute(callOf("write-cypher", "CREATE (a:Event); CREATE (b:Event)", reason = "x"))
        assertTrue(r.isError && "One statement" in r.text); assertTrue(g.calls.isEmpty())
    }

    @Test fun aWriteReportsItsReasonAndCounters() = runBlocking {
        val g = FakeGraph { _, _, _ -> qr(emptyList(), counters = updates(1)) }
        val t = tools(g)
        val r = t.execute(callOf("write-cypher", "CREATE (e:Event {id: randomUUID()})", reason = "Record what you said"))
        assertTrue(r.wrote && !r.isError); assertEquals("Record what you said", t.lastReason)
        assertTrue("nodesCreated" in r.text)
        assertEquals(true, g.calls.single().third)
    }

    @Test fun aWideDeleteNeedsTheUsersYes() = runBlocking {
        val g = FakeGraph { _, _, _ -> qr(emptyList(), counters = updates(0)) }
        val asked = mutableListOf<String>()
        val refused = tools(g) { asked += it; false }.execute(callOf("write-cypher", "MATCH (n:Task) DETACH DELETE n", reason = "clean up"))
        assertTrue(refused.isError && "confirmed" in refused.text); assertEquals(1, asked.size); assertTrue(g.calls.isEmpty())
        val allowed = tools(g) { true }.execute(callOf("write-cypher", "MATCH (n:Task) DETACH DELETE n", reason = "clean up"))
        assertFalse(allowed.isError); assertEquals(1, g.calls.size)
        // No confirmer at all (voice, alarm): refused.
        assertTrue(tools(g).execute(callOf("write-cypher", "MATCH (n) DETACH DELETE n", reason = "x")).isError)
    }

    @Test fun paramsAcceptAnObjectOrJsonText() = runBlocking {
        val g = FakeGraph()
        val t = tools(g)
        t.execute(callOf("read-cypher", "MATCH (n {id: \$id}) RETURN n", params = mapOf("id" to "a")))
        t.execute(callOf("read-cypher", "MATCH (n {id: \$id}) RETURN n", params = "{\"id\":\"b\"}"))
        assertEquals(listOf("a", "b"), g.calls.map { (it.second["id"] as JsonPrimitive).content })
        val bad = t.execute(callOf("read-cypher", "RETURN 1", params = "not json"))
        assertTrue(bad.isError && "JSON object" in bad.text)
    }

    @Test fun anUnreachableGraphIsMarked() = runBlocking {
        val g = FakeGraph { _, _, _ -> throw GraphException("Can't reach Neo4j", unreachable = true) }
        val r = tools(g).execute(callOf("read-cypher", "RETURN 1"))
        assertTrue(r.isError && r.unreachable)
    }

    @Test fun unknownToolsAreSaid() = runBlocking {
        assertTrue(tools(FakeGraph()).execute(callOf("drop-database")).isError)
    }

    @Test fun getSchemaListsLabelsEdgesAndProperties() = runBlocking {
        val g = FakeGraph { _, _, _ -> qr(listOf("labels", "relationships", "properties"), listOf(listOf("Area"), listOf("IN"), listOf("title"))) }
        val r = tools(g).execute(callOf("get-schema"))
        assertFalse(r.isError); assertTrue("Area" in r.text && "IN" in r.text)
    }

    // ---- third-party providers (spec Q5)

    @Test fun aThirdPartyNeverSeesTheVault() = runBlocking {
        val g = FakeGraph()
        val r = tools(g, thirdParty = true).execute(callOf("read-cypher", "MATCH (n) WHERE n.visibility = 'vault' RETURN n"))
        assertTrue(r.isError && "Vault" in r.text); assertTrue(g.calls.isEmpty())
    }

    @Test fun aThirdPartyMustFilterOnVisibility() = runBlocking {
        val g = FakeGraph()
        val t = tools(g, thirdParty = true)
        val no = t.execute(callOf("read-cypher", "MATCH (n:Task) RETURN n.title"))
        assertTrue(no.isError && "visibility" in no.text); assertTrue(g.calls.isEmpty())
        assertFalse(t.execute(callOf("read-cypher", "MATCH (n:Task) WHERE n.visibility = 'normal' RETURN n.title")).isError)
        assertFalse(t.execute(callOf("read-cypher", "CALL db.labels() YIELD label RETURN label")).isError, "schema calls are fine")
        // With the opt-in, the visibility filter is not demanded (private is allowed), but the vault stays shut.
        val g2 = FakeGraph()
        assertFalse(tools(g2, thirdParty = true, allowPrivate = true).execute(callOf("read-cypher", "MATCH (n:Task) RETURN n.title")).isError)
        assertTrue(tools(g2, thirdParty = true, allowPrivate = true).execute(callOf("read-cypher", "MATCH (n) WHERE n.visibility = 'vault' RETURN n")).isError)
    }

    @Test fun rowsWithPrivateNodesAreWithheldFromAThirdParty() = runBlocking {
        fun node(vis: String) = mapOf("elementId" to "1", "labels" to listOf("Note"), "properties" to mapOf("title" to "t-$vis", "visibility" to vis))
        val g = FakeGraph { _, _, _ -> qr(listOf("n"), listOf(node("normal")), listOf(node("private")), listOf(node("vault"))) }
        val r = tools(g, thirdParty = true).execute(callOf("read-cypher", "MATCH (n) WHERE n.visibility IN ['normal','private'] RETURN n"))
        assertTrue("t-normal" in r.text); assertFalse("t-private" in r.text); assertFalse("t-vault" in r.text)
        assertTrue("withheld" in r.text)
        val allowed = tools(g, thirdParty = true, allowPrivate = true).execute(callOf("read-cypher", "MATCH (n) RETURN n"))
        assertTrue("t-private" in allowed.text); assertFalse("t-vault" in allowed.text, "vault is withheld even with the opt-in")
        // Google's own model sees everything the user's own queries return.
        val own = tools(g, thirdParty = false).execute(callOf("read-cypher", "MATCH (n) RETURN n"))
        assertTrue("t-vault" in own.text)
    }
}
