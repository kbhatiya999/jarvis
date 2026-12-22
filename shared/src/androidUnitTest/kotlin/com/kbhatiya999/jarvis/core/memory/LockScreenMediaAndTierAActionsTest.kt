package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.LockMediaGuard
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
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

/** Core lock-screen passive-media suppression and TieredWall allowlist safety. */
class LockScreenMediaAndTierAActionsTest {
    private fun setupMemory(): Pair<Memory, FakePlatform> {
        val platform = FakePlatform(1_000_000_000_000L)
        val jarvis = Jarvis.fresh(platform)
        val memory = Memory(jarvis, FakeGraph { _, _, _ -> qr(listOf("id", "sync_version"), listOf("row-1", 105L)) }, FakeChat()).also {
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
        return memory to platform
    }

    @Test fun passiveLockScreenMediaTalkWithoutCommandIntentIsSuppressedBeforeCapture() {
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

    @Test fun lockScreenMediaTalkWithCommandIntentOrToolStillCaptures() {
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
        assertTrue(memory.captureTalk(toolTalk))
    }

    @Test fun tieredWallAllowsFitScalarAndAreaReviewStatementsOnly() = runBlocking<Unit> {
        val inner = FakeGraph { _, _, _ -> qr(listOf("id", "sync_version"), listOf("a1", 106L)) }
        val walled = WalledGraph(inner) { true }

        val areaEntry = CatalogueEntry(id = "a1", kinds = listOf("Area"), title = "Money", home = null, status = "active", visibility = "normal", createdMs = 1L)
        val taskEntry = CatalogueEntry(id = "t1", kinds = listOf("Task", "Want"), title = "Call bank", home = "Money", status = "active", visibility = "normal", createdMs = 1L)

        assertTrue(TieredWall.canApplyDirectAreaReviewed("a1", areaEntry))
        assertFalse(TieredWall.canApplyDirectAreaReviewed("t1", taskEntry))
        assertTrue(TieredWall.canApplyDirectNode("t1", DirectKnob.Spec(summary = "context @desk", fit = "desk"), taskEntry))
        assertFalse(TieredWall.canApplyDirectNode("t1", DirectKnob.Spec(summary = "bad fit", fit = "kitchen"), taskEntry))

        val fitWrite = TieredWall.buildDirectNodeWrite(
            changeId = "tier-a:fit:t1:100", itemId = "t1", title = "Call bank", targetKind = "Task",
            visibility = "normal", source = "app", why = "context @desk",
            spec = DirectKnob.Spec(summary = "context @desk", fit = "desk"), nowMs = 100L,
        )
        assertEquals(true, fitWrite.params["set_fit"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("desk", fitWrite.params["fit"]?.jsonPrimitive?.contentOrNull)

        val areaWrite = TieredWall.buildDirectAreaReviewedWrite(
            changeId = "tier-a:area:a1:100", areaId = "a1", title = "Money",
            visibility = "normal", source = "review", why = "Area reviewed", nowMs = 100L,
        )
        walled.run(fitWrite.statement, fitWrite.params, write = true)
        walled.run(areaWrite.statement, areaWrite.params, write = true)
        assertEquals(2, inner.calls.size)
        assertFailsWith<GraphException> {
            walled.run("MATCH (a:Area {id: 'a1'}) DELETE a", JsonObject(emptyMap()), write = true)
        }
    }
}
