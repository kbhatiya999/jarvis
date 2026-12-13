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
}
