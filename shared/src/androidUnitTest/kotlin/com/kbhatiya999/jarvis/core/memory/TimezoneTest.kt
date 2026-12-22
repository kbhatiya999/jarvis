package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.local.ProfileWrites
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import dev.freellm.ChatMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core timezone resolution rules (wall ON: never writes Person timezone directly). */
class TimezoneTest {
    private class KolkataClock : AgentClock by UtcClock({ 0 }) {
        override fun zoneName() = "Asia/Kolkata"
        override fun nowForPrompt() = "Saturday 28 November 2026, 5:40 pm (Asia/Kolkata)"
    }

    private fun memory(profile: Map<String, Any?>, chat: FakeChat = FakeChat(say("ok"))): Pair<Memory, FakeGraph> {
        val jarvis = Jarvis.fresh(FakePlatform())
        jarvis.agent.clock = KolkataClock()
        val row = mapOf<String, Any?>("ready" to 1) + profile
        val graph = FakeGraph { s, _, _ ->
            if (s == WorkingSetReader.QUERY) qr(row.keys.toList(), row.values.toList()) else qr(emptyList())
        }
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = true }
        m.settings.offloadFirst = false; m.settings.clearWaiting()
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://one.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true
            powerful = false; resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY); geminiQuotaUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        return m to graph
    }

    @Test fun aTimezoneThatIsThereIsNeverTouched() = runBlocking {
        val (m, graph) = memory(mapOf("name" to "kb", "timezone" to "Europe/Berlin"))
        m.refreshWorkingSet()
        assertTrue(graph.calls.none { it.first == ProfileWrites.TIMEZONE_STATEMENT })
        assertEquals("Europe/Berlin", m.currentWorkingSet()?.tz)
    }

    @Test fun anEmptyProfileIsNeverWrittenDirectly() = runBlocking {
        val (m, graph) = memory(emptyMap())
        m.refreshWorkingSet()
        assertTrue(graph.calls.none { it.third })
    }

    @Test fun whileTheProfileHasNoneRunsUseThePhonesZoneNotUtc() = runBlocking {
        val chat = FakeChat(say("ok"))
        val (m, graph) = memory(mapOf("name" to "kb"), chat)
        m.refreshWorkingSet()
        assertNull(m.currentWorkingSet()?.profile?.get("timezone"))
        assertTrue(graph.calls.none { it.first == ProfileWrites.TIMEZONE_STATEMENT })
        m.ask("what time is it?", Source.TEXT)
        val system = (chat.seen.first().first() as ChatMessage.System).text
        assertTrue("Their timezone is Asia/Kolkata." in system && "(Asia/Kolkata)" in system)
    }
}
