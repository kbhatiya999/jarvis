package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 21/6.1: "Clean my phone copy": unsent and local entries are dropped, sent ones not yet settled are withdrawn, the records are read again, and Undo and Withdraw work. */
class CleanCopyTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform
    private val t0 get() = platform.now

    private fun script(s: String, p: JsonObject, w: Boolean) = if (w) qr(listOf("id"), *(p["changes"] as? JsonArray)?.map { listOf(it.jsonObject["id"]!!.jsonPrimitive.content) }?.toTypedArray() ?: arrayOf(listOf("x"))) else qr(emptyList())

    private fun memory(): Pair<Memory, FakeGraph> {
        platform.files.clear()
        val g = FakeGraph(::script)
        val m = Memory(jarvis, g, FakeChat())
        m.settings.inboxWall = true
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            graphReady = true; clearWaiting()
        }
        m.setBase(WorkingSet(
            readAt = t0, connection = "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}", tz = "UTC", ready = true, profile = emptyMap(),
            intentions = listOf(Intention("w2", "Device purchase", t0 + 60_000L, "remind", "buy it", "m1")), sections = JsonObject(emptyMap()),
            unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null,
        ))
        return m to g
    }

    private fun entry(id: String, kind: ChangeKind = ChangeKind.ACK_STEP, transport: Transport = Transport.PHONE_CHANGE) =
        PhoneChange(id, t0, kind, ChangeTarget("w2", "planned", "Device purchase"), emptyMap(), "w", "today", transport = transport)

    @Test fun cleaningDropsUnsentAndLocalWithdrawsSentAndReadsTheRecordsAgain() = runBlocking<Unit> {
        val (m, graph) = memory()
        m.changes.add(entry("unsent")); m.changes.add(entry("sent", ChangeKind.CANCEL_STEP)); m.changes.markSent(listOf("sent"))
        m.changes.add(entry("local", ChangeKind.RAISED, Transport.LOCAL)); m.changes.add(entry("done", ChangeKind.DONE)); m.changes.settle("done", ChangeStatus.APPLIED, "ok")
        val line = m.cleanPhoneCopy()
        val ids = m.changes.all().map { it.id }
        assertTrue("unsent" !in ids && "local" !in ids, ids.toString())
        assertTrue("sent" in ids && "done" in ids, "sent stays until Gemini settles it; history stays")
        val withdraw = m.changes.all().single { it.kind == ChangeKind.WITHDRAW }
        assertEquals("sent", withdraw.values[PhoneChange.IDS])
        val written = graph.calls.filter { it.third }
        assertEquals(1, written.size, "only the withdraw went out")
        assertEquals(PhoneSync.STATEMENT, written.single().first)
        assertEquals("withdraw", (written.single().second["changes"] as JsonArray)[0].jsonObject["kind"]!!.jsonPrimitive.content)
        assertTrue(graph.calls.any { !it.third && "PhoneSync {id: 'phone'}" in it.first }, "the base was read again")
        assertTrue("Dropped 2" in line && "withdrew 1" in line, line)
        assertEquals(t0 + 60_000L, m.currentWorkingSet()!!.intentions.single().dueMs, "the sent-but-withdrawn entry no longer changes the view")
    }

    @Test fun undoTakesAnUnsentEntryBackAndAnEntryAlreadySentCanOnlyBeWithdrawn() = runBlocking<Unit> {
        val (m, graph) = memory()
        m.changes.add(entry("a")); m.changes.add(entry("b", ChangeKind.CANCEL_STEP))
        m.recomputeView()
        assertTrue(m.workingSet.value!!.intentions.isEmpty())
        assertTrue(m.undoChange("a"))
        m.changes.markSent(listOf("b"))
        assertTrue(!m.undoChange("b"))
        m.withdrawChange("b")
        assertTrue(m.changes.all().any { it.kind == ChangeKind.WITHDRAW })
        assertEquals(1, m.workingSet.value!!.intentions.size, "both are off the view now")
        assertEquals(1, graph.calls.count { it.third })
    }

    @Test fun nothingWaitingMeansNothingToAskGeminiAbout() = runBlocking<Unit> {
        val (m, _) = memory()
        assertTrue(m.checkWhatThePhoneDid().isNotEmpty())
    }
}
