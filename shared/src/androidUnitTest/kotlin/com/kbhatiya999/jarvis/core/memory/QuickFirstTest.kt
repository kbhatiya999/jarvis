package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.conversation
import dev.freellm.ChatClient
import dev.freellm.Provider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Core quick-first routing: async voice escalation, step-limit hand-off, quiet tool, and wake locality (wall ON). */
class QuickFirstTest {
    private fun memory(chat: ChatClient, configure: MemorySettings.() -> Unit = {}): Pair<Jarvis, Memory> {
        val jarvis = Jarvis.fresh(FakePlatform())
        val m = Memory(jarvis, FakeGraph(), chat).also { it.settings.inboxWall = true }
        m.settings.offloadFirst = false; m.settings.clearWaiting()
        m.handOffHost = FakeHost()
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            powerful = false; skillAdded = false
            setKey(Provider.GROQ, ""); setKey(Provider.OPENROUTER, "")
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            setDeferred(emptyList()); clearPendingHandOffs(); geminiQuotaUntil = 0L; quietUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        m.settings.configure()
        return jarvis to m
    }

    @Test fun aSpokenRequestNeverWaitsForTheDeepSideAndTheAnswerComesBackLater() = runBlocking {
        val (jarvis, m) = memory(FakeChat(call("escalate", "reason" to "a look at the whole month"), say("Your month went well: four of five goals moved."))) {
            powerful = true; setKey(Provider.GROQ, "gk")
        }
        val platform = jarvis.platform as FakePlatform
        val before = platform.notifications.size
        val a = m.ask("how did my month go?", Source.VOICE) as Answer.Replied
        assertTrue("come back" in a.text)
        assertTrue(jarvis.conversation.messages.value.any { it.role == Message.JARVIS && it.text.startsWith("Your month went well") })
        assertTrue(platform.notifications.drop(before).any { it.second.startsWith("Your month went well") })
    }

    @Test fun runningOutOfStepsWithoutWritingHandsTheRequestToTheDeepSide() = runBlocking {
        val steps = (1..Memory.QUICK_CALLS).map { call("get-schema", id = "s$it") }.toTypedArray()
        val (_, m) = memory(FakeChat(*steps, say("I only got halfway.")))
        val a = m.ask("what changed in all my projects since spring?", Source.TEXT)
        assertIs<Answer.HandOffCard>(a)
        assertTrue("why handed off: deep: the quick side ran out of steps" in a.prompt, a.prompt)
    }

    @Test fun askingForQuietSetsItOnThePhoneAtOnce() = runBlocking {
        val (jarvis, m) = memory(FakeChat(call("quiet_until", "until" to "2026-11-29T09:00", "reason" to "not today"), say("Understood, not today.")))
        assertEquals(Answer.Replied("Understood, not today.", false), m.ask("leave me alone today", Source.TEXT))
        assertEquals(jarvis.agent.clock.parseLocal("2026-11-29T09:00"), m.settings.quietUntil)
    }

    @Test fun aWakeNeverHandsOff() {
        val (_, m) = memory(FakeChat())
        assertIs<Route.Local>(m.routeFor(Source.WAKE, TaskClass.HEAVY))
    }
}
