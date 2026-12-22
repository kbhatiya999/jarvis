package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Screens
import com.kbhatiya999.jarvis.core.Tools
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Core item-inspector pre-sync GTD edits, merged history, and voice deep-link resolution (wall ON). */
class Phase3ItemInspectorTest {
    private val conn = "api:neo4j+s://test.databases.neo4j.io/neo4j"

    private fun setup(graph: FakeGraph = FakeGraph()): Pair<Jarvis, Memory> {
        val platform = FakePlatform(1_000_000_000_000L)
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, graph, FakeChat()).also {
            it.scope = CoroutineScope(Dispatchers.Unconfined)
            it.settings.apply {
                inboxWall = true
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jDatabase = "neo4j"
                neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            }
        }
        m.workingSet.value = WorkingSet(
            readAt = platform.now, connection = conn, tz = "UTC", ready = true, profile = emptyMap(), intentions = emptyList(),
            sections = JsonObject(mapOf(
                "deadlines" to JsonArray(emptyList()), "appointments" to JsonArray(emptyList()),
                "routines" to JsonArray(emptyList()), "hurdles" to JsonArray(emptyList()), "waiting_for" to JsonArray(emptyList()),
            )),
            unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = "gemini:21",
            handshake = Contract.Handshake(21, 5, Contract.FEATURES.toSet(), platform.now),
        )
        m.catalogue.value = Catalogue.Saved(
            items = listOf(
                CatalogueEntry("p1", listOf("Project"), "Launch Portal", "Work", "active", outcome = "Portal live for customers", openTasks = 0, doneTasks = 0, code = "PROJECT-1", heavy = true),
                CatalogueEntry("t12", listOf("Task"), "File quarterly taxes", "Work", "active", horizon = "week", fit = "anywhere", dueMs = 1_000_005_000_000L, dueKind = "soft", code = "TASK-12"),
            ),
            readAt = platform.now, connection = conn,
        )
        return jarvis to m
    }

    @Test fun toolsShowScreenResolvesItemCodeViaShowItem() {
        val jarvis = Jarvis.setUp(FakePlatform(1_000_000_000_000L)) // Tools reads the shared Jarvis's own memory
        val m = jarvis.memory
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jDatabase = "neo4j"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
        }
        m.catalogue.value = Catalogue.Saved(items = listOf(CatalogueEntry("t12", listOf("Task"), "File quarterly taxes", "Work", "active", code = "TASK-12")), readAt = jarvis.platform.nowMillis(), connection = conn)
        val tools = Tools(jarvis)
        var out: JsonObject? = null
        tools.call(Tools.SHOW_SCREEN, buildJsonObject {
            put("screen", JsonPrimitive("item"))
            put("item", JsonPrimitive("task twelve"))
        }) { res -> out = res }
        assertNotNull(out)
        val req = assertNotNull(m.screenRequest.value)
        assertEquals(Screens.ITEM, req.screen)
        assertEquals("t12", req.itemId)

        m.screenRequestHandled(req)
        tools.call(Tools.SHOW_SCREEN, buildJsonObject { put("screen", JsonPrimitive("TASK-12")) }) {}
        assertEquals("t12", m.screenRequest.value?.itemId)
    }

    @Test fun preSyncGtdEditsUpdateItemDetailProjectTasksAndMergedHistoryBehindWall() = runBlocking {
        val graph = FakeGraph { s, _, _ ->
            if ("MATCH (x:Event)-[:ABOUT]->(n {id: \$id})" in s) {
                qr(
                    listOf("id", "type", "title", "reason", "action", "origin", "from_id", "to_id", "at_ms", "due_ms"),
                    listOf("ev-remote", "transition", "created task", null, null, null, null, null, 999_999_000_000L, null),
                )
            } else qr(emptyList())
        }
        val (_, m) = setup(graph = graph)
        assertTrue(m.setItemFit("t12", "desk").ok)
        assertTrue(m.setItemDue("t12", 1_000_010_000_000L, "hard").ok)
        val updated = assertNotNull(m.itemDetail("t12"))
        assertEquals("desk", updated.fit)
        assertEquals("hard", updated.dueKind)
        assertEquals(1_000_010_000_000L, updated.dueMs)
        assertTrue(updated.pendingSync)

        assertEquals(1, m.stalledProjects().size)
        assertTrue(m.addProjectNextAction("p1", "Publish staging docs", fit = "desk").ok)
        assertEquals(0, m.stalledProjects().size)
        assertEquals("Publish staging docs", m.itemDetail("p1")!!.childTasks.single().title)

        val hist = m.loadItemHistory("t12")
        assertEquals(3, hist.size)
        assertTrue(hist.take(2).all { it.pending })
        assertFalse(hist.last().pending)
        assertEquals("ev-remote", hist.last().id)

        assertTrue(m.pauseItem("t12", 1_000_500_000_000L).ok)
        assertTrue(m.itemDetail("t12")!!.paused)
        assertTrue(m.resumeItem("t12").ok)
        assertFalse(m.itemDetail("t12")!!.paused)
    }
}
