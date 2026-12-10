package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.LockMediaGuard
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 67/1.1–67/1.3 Tests for LockMediaGuard passive lock-screen suppression and Tier A mark_area_reviewed + set_fit. */
class LockScreenMediaAndTierAActionsTest {
    private val conn = "api:neo4j+s://test.databases.neo4j.io/neo4j"

    private fun setupMemory(
        graph: FakeGraph = FakeGraph { _, _, _ -> qr(listOf("id", "sync_version"), listOf("row-1", 105L)) },
    ): Pair<Memory, FakePlatform> {
        val platform = FakePlatform(1_000_000_000_000L)
        val jarvis = Jarvis.setUp(platform)
        val nowMs = jarvis.platform.nowMillis()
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
                graphReady = true
            }
        }
        memory.workingSet.value = WorkingSet(
            readAt = nowMs,
            connection = conn,
            tz = "UTC",
            ready = true,
            profile = emptyMap(),
            intentions = emptyList(),
            sections = JsonObject(
                mapOf(
                    "deadlines" to JsonArray(emptyList()),
                    "appointments" to JsonArray(emptyList()),
                    "routines" to JsonArray(emptyList()),
                    "hurdles" to JsonArray(emptyList()),
                    "waiting_for" to JsonArray(emptyList()),
                ),
            ),
            handshake = Contract.Handshake(Contract.EXPECTED_SKILL_VERSION, Contract.SCHEMA_VERSION, Contract.FEATURES.toSet(), nowMs),
            unsortedRaw = 0,
            unsortedInbox = 0,
            oldestUnsortedMs = null,
            geminiBy = "gemini:24",
        )
        memory.catalogue.value = Catalogue.Saved(
            readAt = nowMs,
            connection = conn,
            items = listOf(
                CatalogueEntry(
                    id = "a1",
                    kinds = listOf("Area"),
                    title = "Money",
                    home = null,
                    status = "active",
                    visibility = "normal",
                    createdMs = nowMs - 86_400_000L,
                    reviewedMs = null,
                    reviewEveryDays = 7,
                ),
                CatalogueEntry(
                    id = "t1",
                    kinds = listOf("Task", "Want"),
                    title = "Pay broadband bill",
                    home = "Money",
                    homeId = "a1",
                    homeKind = "Area",
                    status = "active",
                    visibility = "normal",
                    createdMs = nowMs - 3_600_000L,
                    horizon = "today",
                    fit = null,
                ),
            ),
        )
        return memory to platform
    }

    @Test
    fun passiveLockScreenMediaTalkWithoutCommandIntentIsSuppressedBeforeCapture() {
        val (memory, platform) = setupMemory()
        val storyTalk = Talk(platform.now).apply {
            where = "lock screen, wake phrase"
            passiveLockScreenMedia = true
            endTurn(platform.now + 5_000L, "Then the captain walked down the long hallway while the storm raged outside the cabin windows.", "")
        }
        assertTrue(LockMediaGuard.shouldSuppressCapture(storyTalk))
        assertNull(Inbox.of(storyTalk, platform.now + 10_000L))
        assertFalse(memory.captureTalk(storyTalk))
    }

    @Test
    fun lockScreenMediaTalkWithCommandIntentOrToolOrRantStillCaptures() {
        val (memory, platform) = setupMemory()
        val commandTalk = Talk(platform.now).apply {
            where = "lock screen, wake phrase"
            passiveLockScreenMedia = true
            endTurn(platform.now + 2_000L, "Hey Jarvis, remind me to pay broadband bill at 6 PM", "")
        }
        assertFalse(LockMediaGuard.shouldSuppressCapture(commandTalk))
        assertNotNull(Inbox.of(commandTalk, platform.now + 5_000L))

        val toolTalk = Talk(platform.now).apply {
            where = "lock screen, wake phrase"
            passiveLockScreenMedia = true
            toolCommandUsed = true
            endTurn(platform.now + 2_000L, "mark broadband bill done", "Done.")
        }
        assertFalse(LockMediaGuard.shouldSuppressCapture(toolTalk))
        assertNotNull(Inbox.of(toolTalk, platform.now + 5_000L))
        assertTrue(memory.captureTalk(toolTalk))
    }

    @Test
    fun tieredWallAllowsFitScalarAndAreaReviewStatementsOnly() = runBlocking<Unit> {
        val inner = FakeGraph { _, _, _ -> qr(listOf("id", "sync_version"), listOf("a1", 106L)) }
        val walled = WalledGraph(inner) { true }

        val areaEntry = CatalogueEntry(id = "a1", kinds = listOf("Area"), title = "Money", home = null, status = "active", visibility = "normal", createdMs = 1L)
        val taskEntry = CatalogueEntry(id = "t1", kinds = listOf("Task", "Want"), title = "Call bank", home = "Money", status = "active", visibility = "normal", createdMs = 1L)

        assertTrue(TieredWall.canApplyDirectAreaReviewed("a1", areaEntry))
        assertFalse(TieredWall.canApplyDirectAreaReviewed("t1", taskEntry))
        assertTrue(TieredWall.canApplyDirectNode("t1", DirectKnob.Spec(summary = "context @desk", fit = "desk"), taskEntry))
        assertFalse(TieredWall.canApplyDirectNode("t1", DirectKnob.Spec(summary = "bad fit", fit = "kitchen"), taskEntry))

        assertTrue(TieredWall.allowed(TieredWall.DIRECT_NODE_STATEMENT))
        assertTrue(TieredWall.allowed(TieredWall.DIRECT_AREA_REVIEWED_STATEMENT))

        val fitWrite = TieredWall.buildDirectNodeWrite(
            changeId = "tier-a:fit:t1:100",
            itemId = "t1",
            title = "Call bank",
            targetKind = "Task",
            visibility = "normal",
            source = "app",
            why = "context @desk",
            spec = DirectKnob.Spec(summary = "context @desk", fit = "desk"),
            nowMs = 100L,
        )
        assertEquals(true, fitWrite.params["set_fit"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("desk", fitWrite.params["fit"]?.jsonPrimitive?.contentOrNull)

        val areaWrite = TieredWall.buildDirectAreaReviewedWrite(
            changeId = "tier-a:area:a1:100",
            areaId = "a1",
            title = "Money",
            visibility = "normal",
            source = "review",
            why = "Area reviewed",
            nowMs = 100L,
        )
        walled.run(fitWrite.statement, fitWrite.params, write = true)
        walled.run(areaWrite.statement, areaWrite.params, write = true)
        assertEquals(2, inner.calls.size)
        assertFailsWith<GraphException> {
            walled.run("MATCH (a:Area {id: 'a1'}) DELETE a", JsonObject(emptyMap()), write = true)
        }
    }

    @Test
    fun tierAMarkAreaReviewedAndSetFitUpdateGraphAndLocalStateAtomically() = runBlocking<Unit> {
        val graph = FakeGraph { s, _, _ ->
            when {
                s == TieredWall.DIRECT_AREA_REVIEWED_STATEMENT -> qr(listOf("id", "sync_version"), listOf("a1", 107L))
                s == TieredWall.DIRECT_NODE_STATEMENT -> qr(listOf("id", "sync_version"), listOf("t1", 108L))
                else -> qr(emptyList())
            }
        }
        val (memory, _) = setupMemory(graph = graph)
        val beforeChanges = memory.changes.all().size

        val beforeHealth = memory.areaHealth().areas.single()
        assertNull(beforeHealth.reviewedMs)
        assertTrue(beforeHealth.reviewDue)

        val areaRes = memory.markAreaReviewed("a1", "review")
        assertTrue(areaRes.ok)
        val afterHealth = memory.areaHealth().areas.single()
        assertNotNull(afterHealth.reviewedMs)
        assertFalse(afterHealth.reviewDue)
        assertEquals(beforeChanges, memory.changes.all().size)

        val fitRes = memory.setItemFit("t1", "calls")
        assertTrue(fitRes.ok)
        assertEquals("calls", memory.itemDetail("t1")?.fit)
        assertEquals(beforeChanges, memory.changes.all().size)
        assertEquals(listOf(TieredWall.DIRECT_AREA_REVIEWED_STATEMENT, TieredWall.DIRECT_NODE_STATEMENT), graph.calls.map { it.first })
    }
}
