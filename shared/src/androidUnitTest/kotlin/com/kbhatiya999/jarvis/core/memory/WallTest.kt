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

    /** The graph without the wall: only the owner's own actions in Settings may use it, and nothing outside Memory can reach it. */
    @Test fun theUnwalledGraphIsUsedOnlyByTheOwnersSettingsActions() {
        val dir = java.io.File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory")
        // 76/5.3: the Settings actions moved out of Memory.kt into SetupOps.kt (extensions of Memory), so rawGraph is internal and these two files are the only ones that may name it.
        val owners = listOf("Memory.kt", "SetupOps.kt")
        val memory = owners.flatMap { java.io.File(dir, it).readLines() }
        val allowed = Regex("""(private|internal) val rawGraph: GraphStore|WalledGraph\(rawGraph\)|(MemoryExport|BackupCheck|MemoryErase|ConversionChecks|MemoryConvert|MemorySchema)\.\w+\(rawGraph""")
        val uses = memory.withIndex().filter { "rawGraph" in it.value && !it.value.trimStart().startsWith("*") && !it.value.trimStart().startsWith("//") }
        val bad = uses.filterNot { allowed.containsMatchIn(it.value) }.map { "Memory.kt:${it.index + 1}: ${it.value.trim()}" }
        assertTrue(bad.isEmpty(), "the unwalled graph is used outside the Settings actions:\n" + bad.joinToString("\n"))
        assertTrue(uses.size >= 3, "the guard is reading the right file")
        val raw = memory.withIndex().filter { ("apiGraph" in it.value || "mcpGraph" in it.value) && "private val" !in it.value && "internal val" !in it.value }
        assertEquals(1, raw.size, "the connections are reached only through rawGraph: " + raw.joinToString { it.value.trim() })
        val elsewhere = java.io.File("src/commonMain").walkTopDown().filter { it.isFile && it.extension == "kt" && it.name !in owners && "rawGraph" in it.readText() }.toList()
        assertTrue(elsewhere.isEmpty(), elsewhere.toString())
    }

    /** 21/4.2: exactly two writes get out: the Capture and the phone's change log. */
    @Test fun exactlyTheCaptureAndThePhoneChangesGetThrough() {
        val statements = listOf(Inbox.STATEMENT, PhoneSync.STATEMENT, WalledGraph.REFUSAL, "MERGE (p:PhoneChange {id: 'x'}) RETURN p.id AS id", "MATCH (n) DETACH DELETE n", "MERGE (s:PhoneSync {id: 'phone'}) SET s.version = 9 RETURN s.version")
        assertEquals(listOf(Inbox.STATEMENT, PhoneSync.STATEMENT), statements.filter { WalledGraph.allowed(it) })
        assertTrue(Cypher.writesData(PhoneSync.STATEMENT) && Cypher.writesData(Inbox.STATEMENT))
        assertEquals(setOf(Inbox.KIND, PhoneSync.KIND), setOf("capture", "phone-change"))
    }
}
