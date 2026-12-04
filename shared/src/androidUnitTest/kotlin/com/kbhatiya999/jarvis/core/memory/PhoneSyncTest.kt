package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 21/4.1 and 21/4.2: the phone's second write behind the wall: one statement that only creates PhoneChange nodes linked to nothing, safe to retry, queued when the graph is away. */
class PhoneSyncTest {
    private fun entry(id: String, at: Long = 5L) = PhoneChange(id, at, ChangeKind.LATER, ChangeTarget("w1", "planned", "Device purchase", "private"), mapOf(PhoneChange.UNTIL to "123"), "moved", "today")
    private fun fine(s: String, p: JsonObject, w: Boolean) = if (w) qr(listOf("id"), *(p["changes"] as JsonArray).map { listOf(it.jsonObject["id"]!!.jsonPrimitive.content) }.toTypedArray()) else qr(emptyList())

    @Test fun theStatementIsOneMergeThatOnlyCreatesPhoneChangesLinkedToNothing() {
        val s = PhoneSync.STATEMENT
        assertTrue(Cypher.writesData(s), "it is a write, so the wall must name it")
        assertEquals(1, Regex("MERGE \\(").findAll(s).count(), "one MERGE")
        assertTrue(s.startsWith("UNWIND \$changes AS ch MERGE (p:PhoneChange {id: ch.id}) ON CREATE SET "))
        assertFalse(Regex("-\\[|\\]->|<-|DELETE|REMOVE|CREATE \\(|MATCH |ON MATCH").containsMatchIn(s), "no relationship, no other node, nothing changed that is there: $s")
        assertEquals(1, Regex("\\bSET\\b").findAll(s).count(), "only ON CREATE SET")
        for (f in PhoneSync.FIELDS) assertTrue("p.$f = " in s || f == "id", f)
    }

    @Test fun theWallLetsExactlyTheCaptureAndThisOutAndNothingElse() = runBlocking<Unit> {
        assertTrue(WalledGraph.allowed(PhoneSync.STATEMENT) && WalledGraph.allowed(Inbox.STATEMENT))
        assertFalse(WalledGraph.allowed(PhoneSync.STATEMENT + " "))
        assertFalse(WalledGraph.allowed(PhoneSync.STATEMENT.replace("MERGE", "MERGE (x:Task) WITH x MERGE")))
        val inner = FakeGraph(::fine)
        val g = WalledGraph(inner) { true }
        val w = PhoneSync.write(listOf(entry("c1")))
        g.run(w.statement, w.params, write = true)
        assertEquals(1, inner.calls.size)
    }

    @Test fun anEntryIsOneRowWithItsValuesAsAJsonString() {
        val r = PhoneSync.row(entry("c1"))
        assertEquals("later", r["kind"]!!.jsonPrimitive.content)
        assertEquals("w1", r["target"]!!.jsonPrimitive.content)
        assertEquals("""{"until":"123"}""", r["values"]!!.jsonPrimitive.content)
        assertEquals("private", r["visibility"]!!.jsonPrimitive.content)
        assertEquals("5", r["at"]!!.jsonPrimitive.content)
    }

    @Test fun theWriterWritesAllInOneStatementOrQueuesEachEntryAndARetryChangesNothing() = runBlocking<Unit> {
        val platform = FakePlatform()
        val q = WriteQueue(platform)
        val ok = FakeGraph(::fine)
        assertEquals(PhoneChangesAdded.WRITTEN, PhoneChangeSender(ok, q).add(listOf(entry("c1"), entry("c2"))))
        assertEquals(1, ok.calls.size, "one write for the whole burst")
        assertTrue(q.items().isEmpty())
        val down = FakeGraph { _, _, _ -> throw GraphException("down", unreachable = true) }
        assertEquals(PhoneChangesAdded.QUEUED, PhoneChangeSender(down, q).add(listOf(entry("c1"), entry("c2"))))
        assertEquals(listOf("phone-changes:c1", "phone-changes:c2"), q.items().map { it.id })
        assertTrue(q.items().all { it.kind == PhoneSync.KIND && it.statement == PhoneSync.STATEMENT })
        PhoneChangeSender(down, q).add(listOf(entry("c1")))
        assertEquals(2, q.items().size, "queued twice is still once")
        val sent = FakeGraph(::fine)
        q.flush(sent, only = setOf(Inbox.KIND, PhoneSync.KIND))
        assertTrue(q.items().isEmpty()); assertEquals(2, sent.calls.size)
        // the same entry sent again is the same MERGE by id: nothing it changes is there already
        assertTrue("ON CREATE SET" in sent.calls[0].first)
    }

    @Test fun aGraphThatAnswersFewerIdsThanEntriesKeepsThemInTheQueue() = runBlocking<Unit> {
        val q = WriteQueue(FakePlatform())
        assertEquals(PhoneChangesAdded.QUEUED, PhoneChangeSender(FakeGraph { _, _, _ -> qr(emptyList()) }, q).add(listOf(entry("c1"))))
        assertEquals(1, q.items().size)
    }
}
