package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Plan 74: capture and triage without growing the queue for Gemini. */
class CaptureAndTriagePlan74Test {
    private val conn = "api:neo4j+s://test.databases.neo4j.io/neo4j"

    private fun okGraph() = FakeGraph { _, _, _ -> qr(listOf("id", "sync_version"), listOf("row-1", 105L)) }

    private fun memory(graph: FakeGraph, ready: Boolean = true, kinds: List<String> = listOf("Task", "Want")): Memory {
        val jarvis = Jarvis.setUp(FakePlatform(1_000_000_000_000L))
        val now = jarvis.platform.nowMillis()
        jarvis.chats.clearAll()
        val memory = Memory(jarvis, graph, FakeChat()).also {
            it.scope = CoroutineScope(Dispatchers.Unconfined)
            it.settings.apply {
                inboxWall = true
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"
                neo4jDatabase = "neo4j"
                neo4jUser = "neo4j"
                neo4jPassword = "pw"
                graphReady = ready
            }
        }
        memory.changes.clear()
        memory.settings.clearWaiting()
        memory.settings.clearChangesReady()
        memory.workingSet.value = WorkingSet(
            readAt = now, connection = conn, tz = "UTC", ready = true, profile = emptyMap(), intentions = emptyList(),
            sections = JsonObject(emptyMap()),
            handshake = Contract.Handshake(Contract.EXPECTED_SKILL_VERSION, Contract.SCHEMA_VERSION, Contract.FEATURES.toSet(), now),
            unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = "gemini:24",
        )
        memory.catalogue.value = Catalogue.Saved(
            readAt = now, connection = conn,
            items = listOf(CatalogueEntry(id = "t1", kinds = kinds, title = "Pay broadband bill", home = null, status = "active", visibility = "normal", createdMs = now - 1_000L, horizon = "today")),
        )
        return memory
    }

    private fun FakeGraph.directWrites() = calls.count { it.first == TieredWall.DIRECT_NODE_STATEMENT }

    @Test
    fun aMoveWithNoBandIsWrittenDirectlyAndAddsNothingToTheQueue() = runBlocking<Unit> {
        val graph = okGraph()
        val m = memory(graph)
        val before = m.queueView().count
        assertTrue(m.setHorizon("t1", "week").ok)
        assertEquals(1, graph.directWrites())
        assertEquals(before, m.queueView().count)
        assertEquals("week", m.catalogue.value.items.single().horizon)
    }

    @Test
    fun aBandMoveStillWaitsForGeminiAndALaterMoveOfThatItemStaysInOrder() = runBlocking<Unit> {
        val graph = okGraph()
        val m = memory(graph)
        m.setHorizon("t1", "today", "evening")
        assertEquals(1, m.queueView().count)
        m.setHorizon("t1", "week")
        assertEquals(0, graph.directWrites(), "a waiting move would be applied after a direct write and undo it")
        assertEquals(2, m.queueView().count)
    }

    @Test
    fun anUnreadyGraphAndAnIneligibleItemKeepTheQueuedPath() = runBlocking<Unit> {
        for ((ready, kinds) in listOf(false to listOf("Task", "Want"), true to listOf("Checklist"))) {
            val graph = okGraph()
            val m = memory(graph, ready = ready, kinds = kinds)
            m.setHorizon("t1", "week")
            assertEquals(0, graph.directWrites())
            assertEquals(1, m.queueView().count, "ready=$ready kinds=$kinds")
        }
    }

    @Test
    fun futureLogOnADecideCardQueuesNothingAndTheItemIsNotAskedAboutAgain() = runBlocking<Unit> {
        val graph = okGraph()
        val m = memory(graph)
        val card = com.kbhatiya999.jarvis.core.memory.Basics.Migrating("t1", "Pay broadband bill", 3, null)
        var line = ""
        m.decideMigration(card, Decide.MigrationChoice.FUTURE) { line = it }
        kotlinx.coroutines.delay(200)
        assertEquals(1, graph.directWrites(), line)
        assertEquals(0, m.queueView().count)


        // The skill still lists it as pushed back; only its horizon differs between the two reads.
        m.settings.setStuckKept("t1", 0L, 0L)
        m.workingSet.value = m.workingSet.value!!.copy(basicsPayload = """{"migrate_check":[{"id":"t1","title":"Pay broadband bill","migration_count":3}]}""")
        val future = m.catalogue.value
        m.catalogue.value = future.copy(items = future.items.map { it.copy(horizon = "week") })
        assertTrue(m.decideCards().any { it.kind == Decide.Kind.MIGRATE }, "the card is built when the item is not in Future")
        m.catalogue.value = future
        assertTrue(m.decideCards().none { it.kind == Decide.Kind.MIGRATE && it.itemId == "t1" })
    }

    @Test
    fun aShareIsReportedAsQueuedOnlyWhenACaptureIsAndOtherwiseCanBeDropped() = runBlocking<Unit> {
        val offline = memory(okGraph(), ready = false)
        assertTrue("this phone only" in offline.keepShared("Call the bank about the card"))
        val entry = offline.queueView().entries.single()
        assertEquals(QueueView.Action.DROP, entry.action)
        assertTrue(offline.changes.all().isEmpty(), "no capture entry is left behind with nothing to send it")
        offline.dropWaiting(entry.id)
        assertEquals(0, offline.queueView().count)

        val graph = okGraph()
        val online = memory(graph)
        assertEquals("Kept in your inbox: Gemini files it.", online.keepShared("Call the bank about the card"))
        assertEquals(1, graph.calls.count { it.first == Inbox.STATEMENT })
        assertTrue(online.settings.waiting().isEmpty())
    }

    @Test
    fun aWaitingTalkShowsItsFirstWordsAndAgeAndTheCountIsUnchanged() {
        val now = 10 * 86_400_000L
        val ready = listOf(ChangesReady.Ready("c1", 2, 0, now - 3 * 3_600_000L), ChangesReady.Ready("c2", 0, 0, now - 2 * 86_400_000L))
        val view = QueueView.of(ready, emptyList(), emptyList(), nowMs = now, words = mapOf("c1" to "Call the bank\nabout the card"))
        assertEquals(2, view.count)
        val (old, fresh) = view.entries
        assertEquals("A talk to file" to "2d", old.text to old.age)
        assertEquals("“Call the bank about the card” · 2 changes drafted" to "3h", fresh.text to fresh.age)
    }

    @Test
    fun aPrivateTalkShowsNoWords() {
        val m = memory(okGraph())
        val at = m.jarvis.platform.nowMillis()
        for ((capture, visibility) in listOf("open" to "normal", "secret" to "private")) {
            val talk = com.kbhatiya999.jarvis.core.Talk(at).apply { captureId = capture }
            m.recordCapture(talk, com.kbhatiya999.jarvis.core.memory.local.ChangeKind.NOTE, "chat", com.kbhatiya999.jarvis.core.memory.local.ChangeTarget(null, "note", capture, visibility), "words of $capture")
            m.settings.addChangesReady(ChangesReady.Ready(capture, 0, 0, at))
        }
        val texts = m.queueView().entries.associate { it.id to it.text }
        assertEquals("“words of open”", texts["open"])
        assertEquals("A talk to file", texts["secret"])
    }
}
