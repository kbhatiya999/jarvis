package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Core phone-copy persistence across refreshes, settlement, offline queue delivery, and walled edit-lane citation. */
class PhoneCopyFlowTest {
    private val jarvis = Jarvis.fresh(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform
    private val t0 get() = platform.now

    private var workingSetRow: List<Any?>? = null
    private val workingSetFields = listOf("ready", "routines", "moves", "timezone", "sync_version", "settled", "captures")

    private fun script(s: String, p: JsonObject, w: Boolean): QueryResult = when {
        w -> qr(listOf("id"), *(p["changes"] as? JsonArray)?.map { listOf(it.jsonObject["id"]!!.jsonPrimitive.content) }?.toTypedArray() ?: arrayOf(listOf("row-1")))
        "OPTIONAL MATCH (a:Archive {id: 'archive'})" in s -> workingSetRow?.let { qr(workingSetFields, it) } ?: qr(emptyList())
        PlanCheck.QUERY == s -> qr(listOf("title", "status", "archived", "pending", "nudge", "words", "talk", "every", "left", "vis"), listOf("Device purchase", "active", false, 1, true, null, null, 30, 2, "normal"))
        else -> qr(emptyList())
    }

    private fun memory(graph: FakeGraph = FakeGraph(::script)): Pair<Memory, FakeGraph> {
        platform.files.clear()
        val m = Memory(jarvis, graph, FakeChat())
        m.settings.inboxWall = true
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            graphReady = true; clearWaiting()
        }
        return m to graph
    }

    private fun row(vararg p: Pair<String, Any?>) = JsonObject(p.associate { (k, v) -> k to json(v) })
    private fun base(m: Memory, intentions: List<Intention> = emptyList()): WorkingSet {
        val ws = WorkingSet(
            readAt = t0, connection = "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}", tz = "Asia/Kolkata", ready = true, profile = mapOf("name" to "kb"), intentions = intentions,
            sections = JsonObject(mapOf("routines" to JsonArray(listOf(row("id" to "r1", "title" to "Gym", "reported" to null, "vis" to "normal"))), "deadlines" to JsonArray(emptyList()))),
            unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null,
        )
        m.setBase(ws)
        return ws
    }

    private val gym = Candidate("r1", "routine", "Gym", null)
    private val device = Candidate("w2", "planned", "Device purchase", null)
    private fun reported(m: Memory) = m.workingSet.value!!.list("routines").first { (it["id"] as JsonPrimitive).content == "r1" }["reported"].let { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content }
    private fun writes(g: FakeGraph) = g.calls.filter { it.third }.map { it.first }

    @Test fun aTapBehindTheWallIsRecordedNotWritten() = runBlocking<Unit> {
        val (m, graph) = memory()
        base(m)
        val r = m.tick(gym)
        assertTrue(r.ok && "Gemini" in r.text, r.text)
        assertTrue(writes(graph).isEmpty())
        val e = m.changes.all().single()
        assertEquals(ChangeKind.DONE, e.kind); assertEquals("r1", e.target.id); assertEquals(ChangeStatus.UNSENT, e.status)
        assertEquals("done", reported(m))
    }

    @Test fun laterAndCancelAndSkipNeedNoConnectionAndPastTimeIsRefused() = runBlocking<Unit> {
        val (m, graph) = memory()
        m.settings.graphReady = false
        base(m, listOf(Intention("w2", "Device purchase", t0 + 60_000L, "remind", "buy it", "m1")))
        assertFalse(m.later(device, t0 - 1_000L).ok)
        val at = t0 + 3 * 3_600_000L
        assertTrue(m.later(device, at).ok)
        assertEquals(at, m.workingSet.value!!.intentions.single().dueMs)
        assertTrue(m.cancelReminder(device).ok)
        assertTrue(m.workingSet.value!!.intentions.isEmpty())
        assertTrue(m.tick(gym, "skipped").ok)
        assertEquals("skipped", reported(m))
        assertTrue(graph.calls.isEmpty())
    }

    @Test fun theEditSurvivesAReadWithoutItAndLeavesOnceSettled() = runBlocking<Unit> {
        val (m, _) = memory()
        base(m)
        m.tick(gym)
        workingSetRow = listOf(1, listOf(mapOf("id" to "r1", "title" to "Gym", "reported" to null, "vis" to "normal")), emptyList<Any>(), "Asia/Kolkata", null, emptyList<Any>(), emptyList<Any>())
        assertNotNull(m.refreshWorkingSet())
        assertEquals("done", reported(m))
        assertEquals(1, m.changes.all().size)

        val id = m.changes.all().single().id
        m.changes.markSent(listOf(id))
        workingSetRow = listOf(1, listOf(mapOf("id" to "r1", "title" to "Gym", "reported" to "done", "vis" to "normal")), emptyList<Any>(), "Asia/Kolkata", 4, listOf(mapOf("id" to id, "status" to "applied", "note" to "written")), emptyList<Any>())
        m.refreshWorkingSet()
        assertEquals(ChangeStatus.APPLIED, m.changes.get(id)!!.status)
        assertTrue(m.changes.active().isEmpty())
        assertTrue(m.workingSet.value!!.changedOnPhone.isEmpty())
    }

    @Test fun anEntrySentAfterAFailureIsMarkedSentOnlyWhenTheQueueDeliversIt() = runBlocking<Unit> {
        var up = false
        val graph = FakeGraph { s, p, w -> if (!up && w) throw GraphException("down", unreachable = true) else script(s, p, w) }
        val (m, _) = memory(graph)
        base(m)
        m.tick(gym)
        assertEquals(1, m.sendPhoneChanges())
        assertEquals(ChangeStatus.UNSENT, m.changes.all().single().status)
        assertTrue(m.changes.all().single().queued && m.queue.items().single().kind == PhoneSync.KIND)
        up = true
        m.flushQueue()
        assertEquals(ChangeStatus.SENT, m.changes.all().single().status)
        assertTrue(m.queue.items().isEmpty())
    }

    @Test fun anIgnoredReminderGetsAFollowUpAndAnIgnoredCheckInDoesNot() = runBlocking<Unit> {
        val (m, graph) = memory()
        base(m, listOf(Intention("w2", "Device purchase", t0 - 30_000L, "remind", "buy it", "m1")))
        m.settings.saveWakeLog(WakeLog(lastWakeAt = t0, lastSpokeAt = t0, pendingTalkAbout = "w2"))
        m.talkEnded(userSpoke = false)
        assertTrue(ChangeKind.FOLLOW_UP in m.changes.all().map { it.kind })
        assertTrue(writes(graph).all { it == PhoneSync.STATEMENT })

        val (c, _) = memory()
        base(c, listOf(Intention("w3", "Call Mom", t0 - 30_000L, "check-in", "see how she is", "m3")))
        c.settings.saveWakeLog(WakeLog(lastWakeAt = t0, lastSpokeAt = t0, pendingTalkAbout = "w3"))
        c.talkEnded(userSpoke = false)
        assertTrue(c.changes.all().none { it.kind == ChangeKind.FOLLOW_UP })
    }

    @Test fun editLaneChangeIsCitedInTypedExchangeCapture() = runBlocking<Unit> {
        val chat = FakeChat(call("postpone", "id" to "w2", "until" to "2099-01-01T18:00", "reason" to "later"))
        val graph = FakeGraph(::script)
        platform.files.clear()
        val m = Memory(jarvis, graph, chat)
        m.settings.inboxWall = true
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.handOffHost = FakeHost()
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            graphReady = true; offloadFirst = true; clearWaiting(); quietUntil = 0L; geminiQuotaUntil = 0L
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
        }
        jarvis.saveApiKey("gemini-test-key")
        base(m, listOf(Intention("w2", "Device purchase", t0 + 600_000L, "remind", "buy it", "m1")))
        jarvis.chats.clearAll()
        val tid = jarvis.chats.typedThread(); jarvis.chats.add(tid, Message.USER, "move the device purchase to later")
        val a = m.ask("move the device purchase to later", Source.TEXT, threadId = tid)
        assertTrue(a is Answer.Replied && a.text.startsWith("Moved “Device purchase” to "))
        m.captureTypedThreads(force = true)
        val e = m.changes.all().single { it.kind == ChangeKind.LATER }
        val captureWrite = graph.calls.single { it.third && it.first == Inbox.STATEMENT }
        assertTrue(e.id in captureWrite.second["notes"]!!.jsonPrimitive.content)
        assertTrue(graph.calls.none { it.third && it.first != Inbox.STATEMENT && it.first != RemarkDbCopy.STATEMENT })
    }
}
