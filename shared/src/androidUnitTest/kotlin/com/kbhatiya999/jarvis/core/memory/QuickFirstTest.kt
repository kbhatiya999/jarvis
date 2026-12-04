package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Message
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import dev.freellm.ChatClient
import dev.freellm.Provider

/** No classifier: the quick side runs every request and decides itself when the deep side is needed. */
class QuickFirstTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform

    private fun memory(chat: ChatClient, graph: FakeGraph = FakeGraph(), configure: MemorySettings.() -> Unit = {}): Memory {
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = false }
        m.settings.offloadFirst = false; m.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        m.handOffHost = FakeHost()
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            powerful = false; skillAdded = false
            setKey(Provider.GROQ, ""); setKey(Provider.OPENROUTER, "")
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            setDeferred(emptyList()); clearPendingHandOffs(); geminiQuotaUntil = 0L; quietUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        m.settings.configure()
        return m
    }

    private val writes = FakeGraph { s, _, write -> if (s.contains("Person {id:'me'}")) profileRow() else if (write) qr(listOf("id"), listOf("x1"), counters = updates()) else qr(emptyList()) }

    @Test fun aSpokenRequestNeverWaitsForTheDeepSideAndTheAnswerComesBackLater() = runBlocking {
        val chat = FakeChat(call("escalate", "reason" to "a look at the whole month"), say("Your month went well: four of five goals moved."))
        val m = memory(chat) { powerful = true; setKey(Provider.GROQ, "gk") }
        val before = platform.notifications.size
        val a = m.ask("how did my month go?", Source.VOICE)
        assertIs<Answer.Replied>(a)
        assertTrue("come back" in a.text, "the voice is told at once: ${a.text}")
        // The deep run finished in the background: the answer is in the chat and, with nobody to speak to here, a notification.
        assertEquals(2, chat.models.size)
        assertTrue(jarvis.conversation.messages.value.any { it.role == Message.JARVIS && it.text.startsWith("Your month went well") })
        assertTrue(platform.notifications.drop(before).any { it.second.startsWith("Your month went well") }, "${platform.notifications}")
    }

    @Test fun runningOutOfStepsWithoutWritingHandsTheRequestToTheDeepSide() = runBlocking {
        val steps = (1..Memory.QUICK_CALLS).map { call("get-schema", id = "s$it") }.toTypedArray()
        val m = memory(FakeChat(*steps, say("I only got halfway.")))
        val a = m.ask("what changed in all my projects since spring?", Source.TEXT)
        assertIs<Answer.HandOffCard>(a)
        assertTrue("why handed off: deep: the quick side ran out of steps" in a.prompt, a.prompt)
    }

    @Test fun runningOutOfStepsAfterAWriteAnswersWithWhatItHas() = runBlocking {
        val steps = listOf(call("write-cypher", "query" to "MATCH (w:Want {id:'w'}) SET w.updated_at = datetime() RETURN w.id AS id", "reason" to "moved the gym to 7", id = "w0")) +
            (2..Memory.QUICK_CALLS).map { call("get-schema", id = "s$it") }
        val m = memory(FakeChat(*steps.toTypedArray(), say("I moved the gym to 7; the rest needs a deeper look.")), writes)
        val a = m.ask("move the gym to 7 and tidy everything else", Source.TEXT)
        assertEquals(Answer.Replied("I moved the gym to 7; the rest needs a deeper look.", true), a, "a write happened, so it is not redone elsewhere")
    }

    @Test fun whatTheQuickSideSavedTravelsWithTheHandOff() = runBlocking {
        val m = memory(
            FakeChat(
                call("write-cypher", "query" to "CREATE (e:Event {id: 'e1'}) RETURN e.id AS id", "reason" to "noted the new deadline", id = "w"),
                call("escalate", "reason" to "a plan across several projects", id = "x"),
            ),
            writes,
        )
        val a = m.ask("the release moved to Friday, replan everything", Source.TEXT)
        assertIs<Answer.HandOffCard>(a)
        assertTrue("already saved on the phone: noted the new deadline" in a.prompt, a.prompt)
    }

    @Test fun askingForQuietSetsItOnThePhoneAtOnce() = runBlocking {
        val m = memory(FakeChat(call("quiet_until", "until" to "2026-11-29T09:00", "reason" to "not today"), say("Understood, not today.")))
        assertEquals(Answer.Replied("Understood, not today.", false), m.ask("leave me alone today", Source.TEXT))
        assertEquals(jarvis.agent.clock.parseLocal("2026-11-29T09:00"), m.settings.quietUntil)
    }

    @Test fun aWakeNeverHandsOff() {
        val m = memory(FakeChat())
        assertIs<Route.Local>(m.routeFor(Source.WAKE, TaskClass.HEAVY), "with powerful models off a wake's deep work still stays on the phone (Gemini)")
    }
}
