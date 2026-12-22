package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import dev.freellm.ChatMessage
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Core brief cooldown gating, routing, force override, and offline hand-off (wall ON). */
class BriefsTest {
    private val min = 60_000L

    private fun memory(chat: FakeChat): Pair<Memory, FakeHost> {
        val jarvis = Jarvis.fresh(FakePlatform())
        val host = FakeHost()
        val m = Memory(jarvis, FakeGraph(), chat).also { it.settings.inboxWall = true }
        m.handOffHost = host
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            powerful = false; skillAdded = false; offloadFirst = true; quietUntil = 0L
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            clearWaiting(); clearPendingHandOffs(); setDeferred(emptyList()); geminiQuotaUntil = 0L
            clearBriefRuns()
            Briefs.Kind.entries.forEach { setBriefCooldownMinutes(it, it.defaultCooldownMin); saveBriefLast(it, Briefs.Last(0, "")) }
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
        }
        jarvis.saveApiKey("gemini-test-key")
        return m to host
    }

    @Test fun cooldownBlocksUntilElapsedAndZeroNeverBlocks() {
        val now = 10_000_000L
        assertTrue(Briefs.canRun(0, now, 60 * min))
        assertFalse(Briefs.canRun(now - 59 * min, now, 60 * min))
        assertTrue(Briefs.canRun(now - 60 * min, now, 60 * min))
        assertTrue(Briefs.canRun(now - 1, now, 0))
    }

    @Test fun briefRoutingEnforcesPerKindCooldownAndForceOverride() = runBlocking<Unit> {
        val chat = FakeChat(
            call("brief", "kind" to "today"), say("Today A."),
            call("brief", "kind" to "today"),
            call("brief", "kind" to "checkin"), say("Check-in A."),
            call("brief", "kind" to "today", "force" to "true"), say("Today B."),
        )
        val (m, _) = memory(chat)
        val first = m.ask("what is on today", Source.TEXT) as Answer.Replied
        assertEquals("Today A.", first.text)
        assertTrue("you are running a brief" in (chat.seen[1].first() as ChatMessage.System).text)

        val cached = m.ask("what is on today", Source.TEXT) as Answer.Replied
        assertTrue("Here is the today brief from" in cached.text && "Today A." in cached.text, cached.text)
        assertEquals(1, m.settings.briefRuns().size)

        val checkin = m.ask("check in on me", Source.TEXT) as Answer.Replied
        assertEquals("Check-in A.", checkin.text)

        val forced = m.ask("run it again now", Source.TEXT) as Answer.Replied
        assertEquals("Today B.", forced.text)
        assertEquals(listOf("today", "checkin", "today"), m.settings.briefRuns().reversed().map { it.kind })
    }

    @Test fun withoutMemoryToReadTheBriefGoesToTheGeminiTrayInstead() = runBlocking<Unit> {
        val (m, _) = memory(FakeChat(call("brief", "kind" to "brief")))
        m.settings.graphReady = false
        val a = m.ask("brief me", Source.TEXT)
        assertIs<Answer.HandOffCard>(a)
        assertTrue(m.settings.waiting().single().why.startsWith("brief: this phone cannot run the full brief now"))
    }
}
