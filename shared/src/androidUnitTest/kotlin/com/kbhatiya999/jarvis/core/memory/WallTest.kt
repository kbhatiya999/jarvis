package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 16/3.4: the wall in the types (a reader, a Capture writer, a walled graph) and a guard on the one graph that has no wall. */
class WallTest {
    private fun fine(s: String, p: JsonObject, w: Boolean) = if (w) qr(listOf("id"), listOf("row-1")) else qr(listOf("n"), listOf(1))
    private val capture = Inbox.Capture("c1", 1, 2, "User: hi", "chat screen", null, "[]", null, 0, 0)

    @Test fun behindTheWallOnlyTheCaptureIsWrittenAndReadsPass() = runBlocking<Unit> {
        val inner = FakeGraph(::fine)
        var up = true
        val g = WalledGraph(inner) { up }
        for (s in listOf("CREATE (t:Task {id:'x'}) RETURN t.id AS id", "MATCH (t:Task) SET t.status = 'done' RETURN t.id AS id", "MERGE (e:Event {id:'e'}) RETURN e.id AS id", "MATCH (n) DETACH DELETE n")) {
            val e = assertFailsWith<GraphException>(s) { g.run(s, JsonObject(emptyMap()), write = true) }
            assertEquals(WalledGraph.REFUSAL, e.message)
            assertTrue(!e.unreachable, "not retried as a network fault")
        }
        assertFailsWith<GraphException>("a write sent as a read") { g.run("CREATE (t:Task {id:'y'})", JsonObject(emptyMap()), write = false) }
        g.run(Inbox.STATEMENT, Inbox.write(capture).params, write = true)
        g.run("MATCH (t:Task) RETURN t.id AS id")
        assertEquals(listOf(Inbox.STATEMENT, "MATCH (t:Task) RETURN t.id AS id"), inner.calls.map { it.first }, "only these reached the graph")
        up = false
        g.run("CREATE (t:Task {id:'z'}) RETURN t.id AS id", JsonObject(emptyMap()), write = true)
        assertEquals(3, inner.calls.size, "with the wall off the old way works")
    }

    @Test fun aReaderNeverWrites() = runBlocking<Unit> {
        val inner = FakeGraph(::fine)
        val r = GraphReader(inner)
        assertFailsWith<GraphException> { r.read("MATCH (t:Task) SET t.x = 1") }
        r.read("MATCH (t:Task) RETURN t")
        assertEquals(listOf(false), inner.calls.map { it.third }, "sent as a read, so the server refuses a write too")
    }

    @Test fun theCaptureWriterWritesOrKeepsTheCaptureInTheQueue() = runBlocking<Unit> {
        val platform = FakePlatform()
        val q = WriteQueue(platform)
        assertEquals(CaptureWriter.Added.WRITTEN, InboxWriter(FakeGraph(::fine), q).add(capture))
        assertTrue(q.items().isEmpty())
        assertEquals(CaptureWriter.Added.QUEUED, InboxWriter(FakeGraph { _, _, _ -> throw GraphException("down", unreachable = true) }, q).add(capture))
        assertEquals(CaptureWriter.Added.QUEUED, InboxWriter(FakeGraph { _, _, _ -> qr(emptyList()) }, q).add(capture.copy(id = "c2")))
        assertEquals(listOf("c1", "c2"), q.items().map { it.id })
        assertTrue(q.items().all { it.kind == Inbox.KIND })
    }

    /** 132/1.1: Memory's shared graph is walled behind the inbox wall while the owner's Settings action door reaches the raw graph directly. */
    @Test fun memoryGraphIsWalledWhileSettingsActionDoorReachesTheRawGraph() = runBlocking<Unit> {
        val inner = FakeGraph(::fine)
        val jarvis = com.kbhatiya999.jarvis.core.Jarvis.setUp(FakePlatform())
        val m = Memory(jarvis, inner, FakeChat())
        m.settings.inboxWall = true

        val e = assertFailsWith<GraphException> {
            m.graph.run("CREATE (t:Task {id:'x'}) RETURN t.id AS id", JsonObject(emptyMap()), write = true)
        }
        assertEquals(WalledGraph.REFUSAL, e.message)
        assertTrue(inner.calls.isEmpty(), "a blocked write through Memory.graph must not reach the underlying graph")

        m.graph.run(Inbox.STATEMENT, Inbox.write(capture).params, write = true)
        assertEquals(1, inner.calls.size, "captures pass through Memory.graph")

        m.settingsActionGraph().run("CREATE (t:Task {id:'s'}) RETURN t.id AS id", JsonObject(emptyMap()), write = true)
        assertEquals(2, inner.calls.size, "settingsActionGraph reaches the underlying graph without the wall")
    }

    /** 21/4.2 + 140/1.1: Capture, held-review Capture status transition, and the phone's change log get through. */
    @Test fun exactlyTheCaptureAndThePhoneChangesGetThrough() {
        val statements = listOf(Inbox.STATEMENT, Inbox.SET_STATUS_STATEMENT, PhoneSync.STATEMENT, WalledGraph.REFUSAL, "MERGE (p:PhoneChange {id: 'x'}) RETURN p.id AS id", "MATCH (n) DETACH DELETE n", "MERGE (s:PhoneSync {id: 'phone'}) SET s.version = 9 RETURN s.version")
        assertEquals(listOf(Inbox.STATEMENT, Inbox.SET_STATUS_STATEMENT, PhoneSync.STATEMENT), statements.filter { WalledGraph.allowed(it) })
        assertTrue(Cypher.writesData(PhoneSync.STATEMENT) && Cypher.writesData(Inbox.STATEMENT) && Cypher.writesData(Inbox.SET_STATUS_STATEMENT))
        assertEquals(setOf(Inbox.KIND, PhoneSync.KIND), setOf("capture", "phone-change"))
    }
}
