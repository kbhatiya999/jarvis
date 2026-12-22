package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.conversation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Core changes-ready hand-off, daily backlog notice limit, and handedOverReady preservation until settled. */
class ChangesReadyTest {
    private fun memory(host: FakeHost, graph: FakeGraph = FakeGraph()): Pair<Jarvis, Memory> {
        val jarvis = Jarvis.fresh(FakePlatform())
        val m = Memory(jarvis, graph, FakeChat()).also { m ->
            jarvis.active.quietHours = false
            m.handOffHost = host
            m.scope = CoroutineScope(Dispatchers.Unconfined)
            m.settings.apply {
                inboxWall = true; changesReadyNotice = true
                clearChangesReady(); clearHandedOverReady(); clearPendingHandOffs(); clearWaiting()
                saveLedger(Ledger.EMPTY); saveWakeLog(WakeLog()); quietUntil = 0L
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
            }
        }
        return jarvis to m
    }

    @Test fun capturedTalksQueueChangesAndHandOffClearsThem() {
        val host = FakeHost()
        val (jarvis, m) = memory(host)
        m.changesReady(ChangesReady.Ready("c1", 2, 0, 1))
        m.changesReady(ChangesReady.Ready("c2", 1, 1, 2))
        assertEquals(emptyList(), host.ready)
        assertTrue(jarvis.conversation.messages.value.any { it.isRoute && it.text.startsWith("3 changes ready for Gemini") })
        assertEquals("Copied (fake).", m.handOffReady())
        val (prompt, interactive) = host.prompts.single()
        assertTrue(interactive && prompt.startsWith("@jarvis file my talks: 3 changes ready in the inbox (capture=c1, capture=c2)"), prompt)
        assertEquals(emptyList(), m.settings.changesReady())
        assertEquals(1, host.readyCleared)
        assertTrue(m.settings.pendingHandOffs().any { it.request.startsWith("file my talks") })
        assertEquals("Nothing from your talks is waiting for Gemini.", m.handOffReady())
    }

    @Test fun dailyNoticeFiresOnceADayAndHandOffBacklogBundlesTalksAndTray() = runBlocking<Unit> {
        val host = FakeHost()
        val (jarvis, m) = memory(host)
        val t0 = (jarvis.platform as FakePlatform).now
        assertFalse(m.backlog().any || m.dailyNotice())
        m.changesReady(ChangesReady.Ready("c1", 2, 0, t0 - 11 * 3_600_000L))
        m.changesReady(ChangesReady.Ready("c2", 1, 1, t0 - 2 * 3_600_000L))
        m.settings.addWaiting(TrayItem("t1", "refresh the basics", t0 - 3_600_000L, Source.WAKE, "basics refresh", emptyList(), null))
        assertEquals(GeminiBacklog.Backlog(2, 3, 1, t0 - 11 * 3_600_000L), m.backlog())
        assertTrue(m.dailyNotice())
        assertEquals(1, host.ready.size)
        assertFalse(m.dailyNotice())
        assertEquals("Copied (fake).", m.handOffBacklog())
        val (prompt, interactive) = host.prompts.single()
        assertTrue(interactive && "file my talks: 3 changes ready in the inbox (capture=c1, capture=c2)" in prompt && "refresh the basics" in prompt)
        assertFalse(m.backlog().any)
    }

    @Test fun handedOverReadyPersistsUntilRefreshSettlesOrReportsZeroWaiting() = runBlocking<Unit> {
        val host = FakeHost()
        var capturesRow: List<Map<String, Any?>> = emptyList()
        var capturesWaiting = 0
        val trackedSeen = mutableListOf<List<String>>()
        val graph = FakeGraph { s, p, _ ->
            if ("captures_waiting" in s) {
                trackedSeen += (p["tracked"] as? JsonArray)?.map { it.toString().trim('"') }.orEmpty()
                qr(listOf("ready", "timezone", "captures", "captures_waiting"), listOf(1, "Asia/Kolkata", capturesRow, capturesWaiting))
            } else qr(emptyList())
        }
        val (_, m) = memory(host, graph)

        val r1 = ChangesReady.Ready("c1", 2, 1, 100L)
        val r2 = ChangesReady.Ready("c2", 1, 0, 200L)
        m.changesReady(r1); m.changesReady(r2)
        m.handOffReady()
        assertTrue(m.settings.changesReady().isEmpty())
        assertEquals(listOf(r1, r2), m.settings.handedOverReady())

        capturesRow = listOf(mapOf("id" to "c1", "status" to "filed"), mapOf("id" to "c2", "status" to "new"))
        capturesWaiting = 1
        m.refreshWorkingSet()
        assertTrue("c1" in trackedSeen.last() && "c2" in trackedSeen.last())
        assertEquals(listOf(r2), m.settings.handedOverReady())

        capturesRow = listOf(mapOf("id" to "c2", "status" to "new"))
        capturesWaiting = 0
        m.refreshWorkingSet()
        assertTrue(m.settings.handedOverReady().isEmpty())

        val r3 = ChangesReady.Ready("c3", 3, 1, 300L)
        m.changesReady(r3)
        m.handOffBacklog()
        assertEquals(listOf(r3), m.settings.handedOverReady())
        capturesRow = listOf(mapOf("id" to "c3", "status" to "filed"))
        capturesWaiting = 0
        m.refreshWorkingSet()
        assertTrue(m.settings.handedOverReady().isEmpty())
    }
}
