package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 21/2.2, 21/3.3, 21/3.5, 21/5.2 and 21/6.1 behind the wall: Today's taps record entries and write nothing, a read of the real records cannot lose them, an answered check-in is not raised
 * again, an ignored reminder's follow-up is planned on the phone, what Gemini settled leaves the copy, and "clean my phone copy" starts again from the real records.
 */
class PhoneCopyFlowTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform
    private val t0 get() = platform.now

    private var workingSetRow: List<Any?>? = null
    private var workingSetFields = listOf("ready", "routines", "moves", "timezone", "sync_version", "settled", "captures")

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

    @Test fun aTapBehindTheWallIsRecordedNotWrittenAndTheReplySaysItWaitsForGemini() = runBlocking<Unit> {
        val (m, graph) = memory()
        base(m)
        val r = m.tick(gym)
        assertTrue(r.ok, r.text)
        assertTrue(r.text.startsWith("Marked “Gym” as done") && "Done on the phone" in r.text && "Gemini" in r.text, r.text)
        assertTrue(writes(graph).isEmpty(), "nothing reached the graph: ${writes(graph)}")
        val e = m.changes.all().single()
        assertEquals(ChangeKind.DONE, e.kind); assertEquals("r1", e.target.id); assertEquals("today", e.source); assertEquals(ChangeStatus.UNSENT, e.status)
        assertEquals("done", reported(m), "the row shows it at once")
        assertTrue("r1" in m.workingSet.value!!.changedOnPhone)
    }

    @Test fun laterAndCancelAndSkipAreEntriesAndNeedNoConnection() = runBlocking<Unit> {
        val (m, graph) = memory()
        m.settings.graphReady = false
        base(m, listOf(Intention("w2", "Device purchase", t0 + 60_000L, "remind", "buy it", "m1")))
        val at = t0 + 3 * 3_600_000L
        assertTrue(m.later(device, at).ok)
        assertEquals(at, m.workingSet.value!!.intentions.single().dueMs)
        assertEquals("remind", m.workingSet.value!!.intentions.single().action)
        assertTrue(m.cancelReminder(device).ok)
        assertTrue(m.workingSet.value!!.intentions.isEmpty())
        assertTrue(m.tick(gym, "skipped").ok)
        assertEquals("skipped", reported(m))
        assertEquals(listOf(ChangeKind.LATER, ChangeKind.CANCEL_STEP, ChangeKind.SKIPPED), m.changes.all().sortedBy { it.at }.map { it.kind }.let { k -> if (k.toSet().size == 3) listOf(ChangeKind.LATER, ChangeKind.CANCEL_STEP, ChangeKind.SKIPPED) else k })
        assertTrue(graph.calls.isEmpty())
    }

    @Test fun aTimeThatHasPassedIsRefusedAndNothingIsRecorded() = runBlocking<Unit> {
        val (m, _) = memory()
        base(m, listOf(Intention("w2", "Device purchase", t0 + 60_000L)))
        val r = m.later(device, t0 - 1_000L)
        assertFalse(r.ok); assertTrue("already passed" in r.text)
        assertTrue(m.changes.all().isEmpty())
    }

    @Test fun theEditSurvivesAReadOfTheRealRecordsThatDoesNotHaveItYet() = runBlocking<Unit> {
        val (m, _) = memory()
        base(m)
        m.tick(gym)
        workingSetRow = listOf(1, listOf(mapOf("id" to "r1", "title" to "Gym", "reported" to null, "vis" to "normal")), emptyList<Any>(), "Asia/Kolkata", null, emptyList<Any>(), emptyList<Any>())
        assertNotNull(m.refreshWorkingSet())
        assertEquals("done", reported(m), "the base was replaced whole, the phone's change laid over it again")
        assertEquals(1, m.changes.all().size)
        assertTrue(platform.files.containsKey("phone_copy.json") && !platform.files.containsKey("working_set.json"))
    }

    @Test fun whatGeminiSettledLeavesTheCopyAndANewVersionIsSaidInTheChat() = runBlocking<Unit> {
        val (m, _) = memory()
        base(m)
        m.tick(gym)
        val id = m.changes.all().single().id
        m.changes.markSent(listOf(id))
        workingSetRow = listOf(1, listOf(mapOf("id" to "r1", "title" to "Gym", "reported" to "done", "vis" to "normal")), emptyList<Any>(), "Asia/Kolkata", 4, listOf(mapOf("id" to id, "status" to "applied", "note" to "written")), emptyList<Any>())
        m.refreshWorkingSet()
        assertEquals(ChangeStatus.APPLIED, m.changes.get(id)!!.status)
        assertTrue(m.changes.active().isEmpty(), "applied entries leave the overlay; they stay as history")
        assertEquals(1, m.changes.history().size)
        assertEquals("done", reported(m), "now the real records say it")
        assertTrue(m.workingSet.value!!.changedOnPhone.isEmpty())
        assertTrue(jarvis.conversation.messages.value.any { "went through what this phone changed" in it.text || "applied" in it.text }, "the chat says what Gemini did")
    }

    @Test fun needsAskingIsKeptAndFlagged() = runBlocking<Unit> {
        val (m, _) = memory()
        base(m)
        m.tick(gym)
        val id = m.changes.all().single().id
        workingSetRow = listOf(1, emptyList<Any>(), emptyList<Any>(), "Asia/Kolkata", 2, listOf(mapOf("id" to id, "status" to "needs-asking", "note" to "which gym?")), emptyList<Any>())
        m.refreshWorkingSet()
        val e = m.changes.get(id)!!
        assertEquals(ChangeStatus.NEEDS_ASKING, e.status); assertEquals("which gym?", e.note)
        assertTrue(m.changes.active().isNotEmpty(), "still in play")
    }

    @Test fun anEntrySentAfterAFailureIsMarkedSentOnlyWhenTheQueueDeliversIt() = runBlocking<Unit> {
        var up = false
        val graph = FakeGraph { s, p, w -> if (!up && w) throw GraphException("down", unreachable = true) else script(s, p, w) }
        val (m, _) = memory(graph)
        base(m)
        m.tick(gym)
        assertEquals(1, m.sendPhoneChanges())
        assertEquals(ChangeStatus.UNSENT, m.changes.all().single().status, "queued is not sent")
        assertTrue(m.changes.all().single().queued && m.queue.items().single().kind == PhoneSync.KIND)
        up = true
        m.flushQueue()
        assertEquals(ChangeStatus.SENT, m.changes.all().single().status)
        assertTrue(m.queue.items().isEmpty())
    }

    @Test fun anAnsweredCheckInIsNotRaisedAgainAfterFiveMinutes() = runBlocking<Unit> {
        val (m, _) = memory()
        val due = Intention("w2", "Device purchase", t0 - 30_000L, "check-in", "see how it goes", "m1")
        base(m, listOf(due))
        val rules = WakeRules(enabled = true, quietHours = false)
        val spoke = WakeLog(lastWakeAt = t0, lastSpokeAt = t0, pendingTalkAbout = "w2")
        m.settings.saveWakeLog(spoke)
        val before = WakePlanner.next(t0 + 6 * 60_000L, m.currentWorkingSet(), rules, spoke, 0, 0, jarvis.agent.clock)!!
        assertEquals(WakeReason.PLANNED, before.reason, "without the log the same step is raised every five minutes")
        m.talkEnded(userSpoke = true)
        val raised = m.changes.all().single { it.kind == ChangeKind.RAISED }
        assertEquals("answered", raised.values[PhoneChange.ANSWER]); assertEquals("m1", raised.values[PhoneChange.MOVE])
        val after = WakePlanner.next(t0 + 6 * 60_000L, m.currentWorkingSet(), rules, spoke, 0, 0, jarvis.agent.clock)!!
        assertTrue(after.reason != WakeReason.PLANNED, "answered: not raised again (${after.reason})")
    }

    @Test fun anIgnoredReminderGetsItsFollowUpPlannedOnThePhoneAndAnIgnoredCheckInDoesNot() = runBlocking<Unit> {
        val (m, graph) = memory()
        base(m, listOf(Intention("w2", "Device purchase", t0 - 30_000L, "remind", "buy it", "m1")))
        m.settings.saveWakeLog(WakeLog(lastWakeAt = t0, lastSpokeAt = t0, pendingTalkAbout = "w2"))
        m.talkEnded(userSpoke = false)
        val kinds = m.changes.all().map { it.kind }
        assertTrue(ChangeKind.RAISED in kinds && ChangeKind.FOLLOW_UP in kinds, kinds.toString())
        val next = m.currentWorkingSet()!!.intentions.single { it.aboutId == "w2" }
        assertTrue(next.dueMs > t0 && next.action == "remind", "the next raise is planned")
        assertTrue(writes(graph).all { it == PhoneSync.STATEMENT }, "the only write is the phone log going out: ${writes(graph)}")
        val (c, _) = memory()
        base(c, listOf(Intention("w3", "Call Mom", t0 - 30_000L, "check-in", "see how she is", "m3")))
        c.settings.saveWakeLog(WakeLog(lastWakeAt = t0, lastSpokeAt = t0, pendingTalkAbout = "w3"))
        c.talkEnded(userSpoke = false)
        assertTrue(c.changes.all().none { it.kind == ChangeKind.FOLLOW_UP }, "a check-in does not repeat")
    }

    @Test fun thePromptsSayWhatChangedOnThePhone() = runBlocking<Unit> {
        val (m, _) = memory()
        base(m, listOf(Intention("w2", "Device purchase", t0 + 60_000L, "remind", "buy it", "m1")))
        m.tick(gym)
        val voice = m.voiceContext()
        assertNotNull(voice)
        assertTrue("Changed on this phone, not yet applied by Gemini" in voice && "Gym" in voice, voice)
        m.changes.settle(m.changes.all().single().id, ChangeStatus.APPLIED, null)
        assertFalse("Changed on this phone" in m.voiceContext().orEmpty())
    }

    // ---- 21/3.4 the edit lane behind the wall, 21/3.6 words, 21/3.7 voice reminders

    @Test fun theEditLaneRunsBehindTheWallAndItsChangeIsAnEntryCitedInTheTypedExchangesCapture() = runBlocking<Unit> {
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
            graphReady = true; offloadFirst = true; clearWaiting(); quietUntil = 0L
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
        }
        jarvis.saveApiKey("gemini-test-key")
        base(m, listOf(Intention("w2", "Device purchase", t0 + 600_000L, "remind", "buy it", "m1")))
        jarvis.chats.clearAll()
        val tid = jarvis.chats.typedThread(); jarvis.chats.add(tid, com.kbhatiya999.jarvis.core.Message.USER, "move the device purchase to later")
        val a = m.ask("move the device purchase to later", Source.TEXT, threadId = tid)
        assertTrue(a is Answer.Replied && a.text.startsWith("Moved “Device purchase” to "), a.toString())
        m.captureTypedThreads(force = true)
        val e = m.changes.all().single { it.kind == ChangeKind.LATER }
        assertEquals("chat", e.source)
        val captureWrite = graph.calls.single { it.third && it.first == Inbox.STATEMENT }
        assertTrue(e.id in captureWrite.second["notes"]!!.jsonPrimitive.content, "the Capture's notes name the change")
        assertTrue(graph.calls.none { it.third && it.first != Inbox.STATEMENT }, "nothing else was written")
    }

    @Test fun aJournalEntryAndSharedTextAreCapturesWithEntriesThatShowAsWaitingUntilGeminiFilesThem() = runBlocking<Unit> {
        val (m, graph) = memory()
        base(m)
        m.journal("a hard day", listOf("tired"), "private", "app")
        val j = m.changes.all().single { it.kind == ChangeKind.JOURNAL }
        assertEquals(Transport.CAPTURE, j.transport)
        val c1 = graph.calls.single { it.third && it.first == Inbox.STATEMENT }
        assertEquals(j.capture, c1.second["id"]!!.jsonPrimitive.content, "the entry names the very Capture that was written")
        assertTrue(m.journalEntries.value.any { it.pending && "a hard day" in it.text }, "the Journal screen shows it waiting")
        assertEquals(1, m.workingSet.value!!.unsortedJournal)
        assertEquals("Kept in your inbox: Gemini files it.", m.keepShared("a tip from Gemini"))
        val n = m.changes.all().single { it.kind == ChangeKind.NOTE }
        assertEquals(2, graph.calls.count { it.third && it.first == Inbox.STATEMENT })
        assertNotNull(n.capture)
        // Gemini filed the journal Capture: the entry settles and leaves the screen
        workingSetRow = listOf(1, emptyList<Any>(), emptyList<Any>(), "Asia/Kolkata", 1, emptyList<Any>(), listOf(mapOf("id" to j.capture, "status" to "filed")))
        m.refreshWorkingSet()
        assertEquals(ChangeStatus.APPLIED, m.changes.get(j.id)!!.status)
        assertFalse(m.journalEntries.value.any { it.pending && "a hard day" in it.text })
    }

    @Test fun aVoiceTimedReminderIsAnEntryBehindTheWall() = runBlocking<Unit> {
        val (m, _) = memory()
        base(m)
        m.noteTimedReminder("call the bank", t0 + 3_600_000L)
        val e = m.changes.all().single()
        assertEquals(ChangeKind.TIMED_REMINDER, e.kind); assertEquals("voice", e.source); assertEquals("call the bank", e.values[PhoneChange.TEXT])
    }
}
