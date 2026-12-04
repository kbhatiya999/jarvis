package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.local.ProfileWrites
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.ChatMessage

/** The date and time Jarvis works in: the phone's zone until the profile names one, and the profile gets the phone's zone once, only into the gap. */
class TimezoneTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform

    private class KolkataClock : AgentClock by UtcClock({ 0 }) {
        override fun zoneName() = "Asia/Kolkata"
        override fun nowForPrompt() = "Saturday 28 November 2026, 5:40 pm (Asia/Kolkata)"
    }

    private fun memory(profile: Map<String, Any?>, chat: FakeChat = FakeChat(say("ok"))): Pair<Memory, FakeGraph> {
        platform.files.remove(WorkingSetStore.FILE); platform.files.remove(com.kbhatiya999.jarvis.core.memory.local.WriteQueue.FILE)
        jarvis.agent.clock = KolkataClock()
        var row = mapOf<String, Any?>("ready" to 1) + profile
        val graph = FakeGraph { s, _, _ ->
            when (s) {
                WorkingSetReader.QUERY -> qr(row.keys.toList(), row.values.toList())
                ProfileWrites.TIMEZONE_STATEMENT -> { row = row + ("timezone" to "Asia/Kolkata"); qr(listOf("id"), listOf("me")) }
                else -> qr(emptyList())
            }
        }
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = false }
        m.settings.offloadFirst = false; m.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://one.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true
            powerful = false; resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY); geminiQuotaUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        return m to graph
    }

    @Test fun aProfileWithoutATimezoneGetsThePhonesOnce() = runBlocking {
        val (m, graph) = memory(mapOf("name" to "kb"))
        m.refreshWorkingSet()
        val writes = graph.calls.filter { it.first == ProfileWrites.TIMEZONE_STATEMENT }
        assertEquals(1, writes.size, "written once: ${graph.calls.map { it.first.take(30) }}")
        assertEquals("Asia/Kolkata", (writes.single().second["tz"] as JsonPrimitive).contentOrNull)
        assertTrue(writes.single().third, "it is a write")
        assertTrue(m.queue.items().isEmpty(), "the graph returned the profile's id, so it left the outbox")
        assertTrue(jarvis.conversation.messages.value.any { it.role == Message.DECISION && "set it to this phone's: Asia/Kolkata" in it.text }, "and it is said in the chat")
        m.refreshWorkingSet()
        assertEquals(1, graph.calls.count { it.first == ProfileWrites.TIMEZONE_STATEMENT }, "the next read sees the timezone: no second write")
        assertEquals("Asia/Kolkata", m.currentWorkingSet()?.profile?.get("timezone"))
    }

    @Test fun aTimezoneThatIsThereIsNeverTouched() = runBlocking {
        val (m, graph) = memory(mapOf("name" to "kb", "timezone" to "Europe/Berlin"))
        m.refreshWorkingSet()
        assertTrue(graph.calls.none { it.first == ProfileWrites.TIMEZONE_STATEMENT })
        assertEquals("Europe/Berlin", m.currentWorkingSet()?.tz)
    }

    @Test fun anEmptyProfileIsLeftForTheSkillToAskAbout() = runBlocking {
        val (m, graph) = memory(emptyMap())
        m.refreshWorkingSet()
        assertTrue(graph.calls.none { it.first == ProfileWrites.TIMEZONE_STATEMENT }, "nothing to attach it to yet")
    }

    @Test fun whileTheProfileHasNoneRunsUseThePhonesZoneNotUtc() = runBlocking {
        val chat = FakeChat(say("ok"))
        val (m, _) = memory(mapOf("name" to "kb"), chat)
        // The working set was read before the timezone was written, so the profile it holds has none: the model must not be told "UTC".
        m.refreshWorkingSet()
        assertNull(m.currentWorkingSet()?.profile?.get("timezone"))
        m.ask("what time is it?", Source.TEXT)
        val system = (chat.seen.first().first() as ChatMessage.System).text
        assertTrue("Their timezone is Asia/Kolkata." in system, system.substringAfter("THE USER AND THE CLOCK").take(300))
        assertTrue("(Asia/Kolkata)" in system)
    }

    @Test fun theWriteOnlyFillsAGapOnARealStatementShape() {
        val w = ProfileWrites.timezone("Asia/Kolkata", 1_800_000_000_000)
        assertEquals("profile:timezone", w.id)
        assertTrue("p.timezone IS NULL" in w.statement && "RETURN p.id AS id" in w.statement)
    }
}
