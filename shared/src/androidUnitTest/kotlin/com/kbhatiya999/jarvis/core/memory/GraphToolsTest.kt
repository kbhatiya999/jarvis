package com.kbhatiya999.jarvis.core.memory

import dev.freellm.ToolCall
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CypherTest {
    @Test fun writeAndDestructiveDetectionTable() {
        assertFalse(Cypher.writesData("MATCH (n {title: 'create a set of merge rules'}) RETURN n"))
        assertFalse(Cypher.writesData("MATCH (n) // delete everything later\nRETURN n"))
        assertTrue(Cypher.writesData("MATCH (n) SET n.x = 1"))
        assertTrue(Cypher.writesData("create (n)"))
        assertTrue(Cypher.writesData("MATCH (n) FOREACH (x IN [1] | DELETE n)"))

        assertTrue(Cypher.isSingle("MATCH (n) RETURN n;"))
        assertTrue(Cypher.isSingle("MATCH (n {title: 'a; b'}) RETURN n"))
        assertFalse(Cypher.isSingle("MATCH (n) RETURN n; MATCH (m) DETACH DELETE m"))

        assertTrue(Cypher.isDestructive("MATCH (n) DETACH DELETE n"))
        assertTrue(Cypher.isDestructive("MATCH (n) WHERE n.id = \$id DETACH DELETE n"))
        assertTrue(Cypher.isDestructive("DROP CONSTRAINT x"))
        assertTrue(Cypher.isDestructive("MATCH (n:Task) SET n.status = 'dropped'"))
        assertTrue(Cypher.isDestructive("MATCH (n {id: 'a'}) SET n.visibility = 'vault'"))
        assertFalse(Cypher.isDestructive("MATCH (n {id: \$id})-[r:IN]->(c) DELETE r"))
        assertFalse(Cypher.isDestructive("MATCH (n:Task) WHERE n.id = \$id SET n.status = 'done'"))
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

    @Test fun readRunsInReadModeAndRefusesWritesAndMultiStatements() = runBlocking {
        val g = FakeGraph { _, _, _ -> qr(listOf("n"), listOf(1)) }
        val t = tools(g)
        val ok = t.execute(callOf("read-cypher", "MATCH (n) RETURN count(n) AS n"))
        assertFalse(ok.isError)
        assertEquals(false, g.calls.single().third)
        val bad = t.execute(callOf("read-cypher", "CREATE (n:X)"))
        assertTrue(bad.isError && "read-only" in bad.text)
        val multi = t.execute(callOf("write-cypher", "CREATE (a:Event); CREATE (b:Event)", reason = "x"))
        assertTrue(multi.isError && "One statement" in multi.text)
        assertEquals(1, g.calls.size)
        assertTrue(t.execute(callOf("drop-database")).isError)
    }

    @Test fun wideDeleteRequiresConfirmation() = runBlocking {
        val g = FakeGraph { _, _, _ -> qr(emptyList(), counters = updates(0)) }
        val refused = tools(g) { false }.execute(callOf("write-cypher", "MATCH (n:Task) DETACH DELETE n", reason = "clean up"))
        assertTrue(refused.isError && "confirmed" in refused.text)
        assertTrue(g.calls.isEmpty())
        assertTrue(tools(g).execute(callOf("write-cypher", "MATCH (n) DETACH DELETE n", reason = "x")).isError)
        val allowed = tools(g) { true }.execute(callOf("write-cypher", "MATCH (n:Task) DETACH DELETE n", reason = "clean up"))
        assertFalse(allowed.isError)
        assertEquals(1, g.calls.size)
    }

    @Test fun thirdPartyMustFilterVisibilityAndNeverSeesVault() = runBlocking {
        val g = FakeGraph()
        val t = tools(g, thirdParty = true)
        assertTrue(t.execute(callOf("read-cypher", "MATCH (n) WHERE n.visibility = 'vault' RETURN n")).isError)
        assertTrue(t.execute(callOf("read-cypher", "MATCH (n:Task) RETURN n.title")).isError)
        assertTrue(g.calls.isEmpty())
        assertFalse(t.execute(callOf("read-cypher", "MATCH (n:Task) WHERE n.visibility = 'normal' RETURN n.title")).isError)
        assertFalse(t.execute(callOf("read-cypher", "CALL db.labels() YIELD label RETURN label")).isError)

        val g2 = FakeGraph()
        assertFalse(tools(g2, thirdParty = true, allowPrivate = true).execute(callOf("read-cypher", "MATCH (n:Task) RETURN n.title")).isError)
        assertTrue(tools(g2, thirdParty = true, allowPrivate = true).execute(callOf("read-cypher", "MATCH (n) WHERE n.visibility = 'vault' RETURN n")).isError)
    }

    @Test fun privateAndVaultRowsAreWithheldFromThirdParties() = runBlocking {
        fun node(vis: String) = mapOf("elementId" to "1", "labels" to listOf("Note"), "properties" to mapOf("title" to "t-$vis", "visibility" to vis))
        val g = FakeGraph { _, _, _ -> qr(listOf("n"), listOf(node("normal")), listOf(node("private")), listOf(node("vault"))) }
        val r = tools(g, thirdParty = true).execute(callOf("read-cypher", "MATCH (n) WHERE n.visibility IN ['normal','private'] RETURN n"))
        assertTrue("t-normal" in r.text && "withheld" in r.text)
        assertFalse("t-private" in r.text || "t-vault" in r.text)

        val allowed = tools(g, thirdParty = true, allowPrivate = true).execute(callOf("read-cypher", "MATCH (n) RETURN n"))
        assertTrue("t-private" in allowed.text)
        assertFalse("t-vault" in allowed.text)

        val own = tools(g, thirdParty = false).execute(callOf("read-cypher", "MATCH (n) RETURN n"))
        assertTrue("t-vault" in own.text)
    }
}
