package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.memory.Proposals.Action
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 16/6.2: "N changes ready" after a talk, and a tap hands off to Gemini already asked to file the talks. */
class ChangesReadyTest {
    private val jarvis = Jarvis.fresh(FakePlatform())

    private fun p(action: Action, sure: Boolean = true) = Proposals.Proposal(action, "x", if (action == Action.DROP) "w1: X" else null, null, "Friday", "q", sure, null)

    @Test fun theNoticeCountsTheChangesAndThoseThatNeedAYes() {
        val one = ChangesReady.Ready("c1", 3, 1, 10)
        val two = ChangesReady.Ready("c2", 0, 0, 20)
        assertEquals("3 changes ready", ChangesReady.title(listOf(one, two)))
        assertEquals("From 2 talks; 1 needs your yes. Tap to file them with Gemini.", ChangesReady.text(listOf(one, two)))
        assertEquals("A talk is ready to file", ChangesReady.title(listOf(two)), "a talk with no drafted change is still filed by Gemini")
        assertEquals("1 change ready", ChangesReady.title(listOf(one.copy(changes = 1))))
        val prompt = ChangesReady.prompt(listOf(two, one), "Monday 18:00")
        assertTrue(prompt.startsWith("@jarvis file my talks: 3 changes ready in the inbox (capture=c1, capture=c2)"), "the skill's ask.inbox words, oldest first: $prompt")
        assertTrue("source=notification" in prompt && "why handed off: ${ChangesReady.WHY}" in prompt, prompt)
        val c = Inbox.Capture("c9", 0, 1, "User: hi", "phone", null, "[]", null, 0, 0, 0)
        assertEquals(ChangesReady.Ready("c9", 3, 2, 5), ChangesReady.of(c, listOf(p(Action.ADD), p(Action.DROP), p(Action.ADD, sure = false)), 5), "a drop and an unsure one need a yes")
    }

    private fun memory(host: FakeHost): Memory {
        (jarvis.platform as FakePlatform).files.clear()
        return Memory(jarvis, FakeGraph(), FakeChat()).also { m ->
            jarvis.active.quietHours = false // another test class may leave quiet hours on in the shared singleton: the gate (30/3.1) holds a notice in them
            m.handOffHost = host
            m.scope = CoroutineScope(Dispatchers.Unconfined)
            m.settings.apply {
                inboxWall = true; changesReadyNotice = true; clearChangesReady(); clearHandedOverReady(); clearPendingHandOffs(); clearWaiting(); saveLedger(Ledger.EMPTY); saveWakeLog(WakeLog()); quietUntil = 0L
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
            }
        }
    }

    /** 30/4.3 A captured talk posts nothing by itself any more: the chat line and the list are kept, the card counts them and one tap hands them off (handOffReady still hands off the talks alone). */
    @Test fun aCapturedTalkSaysHowManyChangesWaitInTheChatAndTheTapHandsThemOff() {
        val host = FakeHost()
        val m = memory(host)
        m.changesReady(ChangesReady.Ready("c1", 2, 0, 1))
        m.changesReady(ChangesReady.Ready("c2", 1, 1, 2))
        assertEquals(emptyList(), host.ready, "30/4.3 no notification per talk")
        assertTrue(jarvis.conversation.messages.value.any { it.isRoute && it.text.startsWith("3 changes ready for Gemini") })
        val note = m.handOffReady()
        assertEquals("Copied (fake).", note)
        val (prompt, interactive) = host.prompts.single()
        assertTrue(interactive && prompt.startsWith("@jarvis file my talks: 3 changes ready in the inbox (capture=c1, capture=c2)"), prompt)
        assertEquals(GeminiTarget.DEFAULT, host.targets.single(), "app or web per the Gemini switch")
        assertEquals(emptyList(), m.settings.changesReady(), "copied: not offered again")
        assertEquals(1, host.readyCleared)
        assertTrue(m.settings.pendingHandOffs().any { it.request.startsWith("file my talks") }, "memory is read when the person is back")
        assertEquals("Nothing from your talks is waiting for Gemini.", m.handOffReady())
        assertEquals(1, host.prompts.size)
    }

    /** 30/4.3 The Waiting for Gemini card: the talks, the changes and the oldest age; one quiet notification a day at the sort time; the card's tap hands off the whole bundle. */
    @Test fun theCardCountsWhatWaitsTheSortTimePostsOneNoticeADayAndOneTapHandsOffEverything() = runBlocking<Unit> {
        val host = FakeHost()
        val m = memory(host)
        val t0 = (jarvis.platform as FakePlatform).now
        assertTrue(!m.backlog().any && !m.dailyNotice(), "nothing waits: no card and nothing to say")
        m.changesReady(ChangesReady.Ready("c1", 2, 0, t0 - 11 * 3_600_000L))
        m.changesReady(ChangesReady.Ready("c2", 1, 1, t0 - 2 * 3_600_000L))
        m.settings.addWaiting(TrayItem("t1", "refresh the basics", t0 - 3_600_000L, Source.WAKE, "basics refresh", emptyList(), null))
        val b = m.backlog()
        assertEquals(GeminiBacklog.Backlog(2, 3, 1, t0 - 11 * 3_600_000L), b)
        assertEquals("Waiting for Gemini: 2 talks, 3 changes, 1 request, oldest 11 h", b.title(t0))
        assertTrue(m.dailyNotice(), "the sort time posts it")
        assertEquals("Waiting for Gemini: 2 talks, 3 changes, 1 request, oldest 11 h", host.ready.single().first)
        assertTrue(!m.dailyNotice() && host.ready.size == 1, "at most one a day")
        val note = m.handOffBacklog()
        assertEquals("Copied (fake).", note)
        val (prompt, interactive) = host.prompts.single()
        assertTrue(interactive && "file my talks: 3 changes ready in the inbox (capture=c1, capture=c2)" in prompt && "refresh the basics" in prompt, "one bundle carries the talks and the tray: $prompt")
        assertEquals(emptyList(), m.settings.changesReady()); assertTrue(!m.backlog().any, "handed off: the card is gone")
    }

    /** 30/4.3 With "N changes ready" switched off there is no daily notice either. */
    @Test fun switchedOffThereIsNoDailyNotice() {
        val host = FakeHost()
        val m = memory(host)
        m.settings.changesReadyNotice = false
        m.changesReady(ChangesReady.Ready("c1", 2, 0, 1))
        assertTrue(!m.dailyNotice() && host.ready.isEmpty())
    }

    @Test fun switchedOffTheTalksAreStillKeptButNothingIsShown() {
        val host = FakeHost()
        val m = memory(host)
        m.settings.changesReadyNotice = false
        m.changesReady(ChangesReady.Ready("c1", 2, 0, 1))
        assertEquals(emptyList(), host.ready)
        assertEquals(listOf("c1"), m.settings.changesReady().map { it.capture }, "a later tap or card still hands them off")
        m.settings.changesReadyNotice = true
        assertEquals(200, ChangesReady.MAX_KEPT)
        repeat(ChangesReady.MAX_KEPT + 3) { m.settings.addChangesReady(ChangesReady.Ready("k$it", 1, 0, it.toLong())) }
        assertEquals(ChangesReady.MAX_KEPT, m.settings.changesReady().size)
        m.settings.clearChangesReady()
    }

    @Test fun captureTalkBehindTheWallAddsTheTalkAndWithTheWallOffDoesNot() {
        val host = FakeHost()
        val m = memory(host)
        val t = Talk(0).apply { endTurn(1, "call the plumber on Friday", "ok"); proposals = listOf(p(Action.ADD)); notedChars = 1000 }
        m.captureTalk(t)
        assertEquals(1, m.settings.changesReady().size)
        assertEquals(1, m.settings.changesReady().single().changes)
        m.settings.inboxWall = false
        m.captureTalk(Talk(0).apply { endTurn(1, "another", "") })
        assertEquals(1, m.settings.changesReady().size)
        m.settings.inboxWall = true; m.settings.clearChangesReady()
    }

    @Test fun handOffReadyAndBacklogPreserveHandedOverReadyUntilRefreshSettlesOrReportsZeroWaiting() = runBlocking<Unit> {
        val host = FakeHost()
        var capturesRow: List<Map<String, Any?>> = emptyList()
        var capturesWaiting = 0
        val trackedSeen = mutableListOf<List<String>>()
        val graph = FakeGraph { s, p, _ ->
            if ("captures_waiting" in s) {
                trackedSeen += (p["tracked"] as? kotlinx.serialization.json.JsonArray)?.map { it.toString().trim('"') }.orEmpty()
                qr(
                    listOf("ready", "timezone", "captures", "captures_waiting"),
                    listOf(1, "Asia/Kolkata", capturesRow, capturesWaiting),
                )
            } else {
                qr(emptyList())
            }
        }
        (jarvis.platform as FakePlatform).files.clear()
        val m = Memory(jarvis, graph, FakeChat()).also {
            jarvis.active.quietHours = false
            it.handOffHost = host
            it.scope = CoroutineScope(Dispatchers.Unconfined)
            it.settings.apply {
                inboxWall = true; changesReadyNotice = true
                clearChangesReady(); clearHandedOverReady(); clearPendingHandOffs(); clearWaiting()
                saveLedger(Ledger.EMPTY); saveWakeLog(WakeLog()); quietUntil = 0L
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
            }
        }

        // 1) handOffReady clears changesReady (backlog().any == false) while keeping handedOverReady until settled or capturesWaiting == 0
        val r1 = ChangesReady.Ready("c1", 2, 1, 100L)
        val r2 = ChangesReady.Ready("c2", 1, 0, 200L)
        m.changesReady(r1)
        m.changesReady(r2)
        m.handOffReady()
        assertTrue(m.settings.changesReady().isEmpty())
        assertFalse(m.backlog().any)
        assertEquals(listOf(r1, r2), m.settings.handedOverReady())

        capturesRow = listOf(mapOf("id" to "c1", "status" to "filed"), mapOf("id" to "c2", "status" to "new"))
        capturesWaiting = 1
        m.refreshWorkingSet()
        assertTrue("c1" in trackedSeen.last() && "c2" in trackedSeen.last())
        assertEquals(listOf(r2), m.settings.handedOverReady(), "c1 settled, c2 still waiting")

        capturesRow = listOf(mapOf("id" to "c2", "status" to "new"))
        capturesWaiting = 0
        m.refreshWorkingSet()
        assertTrue(m.settings.handedOverReady().isEmpty(), "capturesWaiting == 0 clears remaining handedOverReady")

        // 2) handOffBacklog clears changesReady (backlog().any == false) while keeping handedOverReady until settled
        val r3 = ChangesReady.Ready("c3", 3, 1, 300L)
        m.changesReady(r3)
        m.handOffBacklog()
        assertTrue(m.settings.changesReady().isEmpty())
        assertFalse(m.backlog().any)
        assertEquals(listOf(r3), m.settings.handedOverReady())

        capturesRow = listOf(mapOf("id" to "c3", "status" to "filed"))
        capturesWaiting = 0
        m.refreshWorkingSet()
        assertTrue(m.settings.handedOverReady().isEmpty())
    }
}
