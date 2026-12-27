package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
import dev.freellm.LlmException
import dev.freellm.Provider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core proposal quote-grounding (code decides sure, never model), untrusted JSON parsing, and secret redaction. */
class ProposalsTest {
    private fun talk() = Talk(0).apply {
        endTurn(1, "So the gym, I think I'll move it to seven. Mondays only.", "Seven on Mondays, got it?")
        endTurn(2, "Yes. And the dentist thing is done!", "Nice.")
    }

    @Test fun aQuoteIsMatchedOnTheOwnersWordsWhateverThePunctuation() {
        val t = talk()
        assertTrue(Proposals.said("move it to SEVEN, mondays only", t))
        assertTrue(Proposals.said("mondays only yes and the dentist", t))
        assertFalse(Proposals.said("Seven on Mondays got it", t))
        assertFalse(Proposals.said("move it to eight", t))
        assertFalse(Proposals.said("ym", t))
        assertFalse(Proposals.said("even", t))
    }

    @Test fun theCodeNotTheModelDecidesWhatIsSure() {
        val reply = """
            ```json
            {"notes": "Gym moving to 7 on Mondays.",
             "proposals": [
               {"action": "reschedule", "what": "gym to 7 pm Mondays", "target": "w1: Gym", "when": "Mondays 19:00", "quote": "I'll move it to seven. Mondays only"},
               {"action": "add", "what": "buy shoes", "quote": "buy new running shoes"},
               {"action": "drop", "what": "swimming"},
               {"action": "archive", "what": "old plan", "quote": "the gym"},
               {"action": "add"}
             ]}
            ```
        """.trimIndent()
        val d = Proposals.read(reply, talk())!!
        val (moved, shoes, drop, odd) = d.proposals
        assertTrue(moved.sure)
        assertFalse(shoes.sure); assertEquals(Proposals.QUOTE_NOT_SAID, shoes.why)
        assertFalse(drop.sure); assertEquals(Proposals.NO_QUOTE, drop.why)
        assertFalse(odd.sure); assertEquals(Proposals.Action.NOTE, odd.action)
        assertEquals(4, d.proposals.size)
        assertNull(Proposals.read("I could not do it.", talk()))
    }

    @Test fun theMindsListFailsOverRedactsSecretsAndGoesIntoTheCapture() = runBlocking<Unit> {
        val jarvis = Jarvis.fresh(FakePlatform())
        val json = """{"notes": "Gym to 7 on Mondays.", "proposals": [{"action": "reschedule", "what": "gym to 7", "target": "w1: Gym", "when": "Mondays 19:00", "quote": "move it to seven"}, {"action": "add", "what": "my password is hunter2", "quote": "made up"}]}"""
        val chat = FakeChat(LlmException("high demand", status = 503, unavailable = true), say(json))
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("c1")) else qr(emptyList()) }
        val m = Memory(jarvis, graph, chat).also { m ->
            m.settings.inboxWall = true
            m.scope = CoroutineScope(Dispatchers.Unconfined)
            m.settings.apply {
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
                skillAdded = true; setKey(Provider.GROQ, "gk"); geminiQuotaUntil = 0L
                for (p in ModelPool.PROVIDERS) activeKey(p)?.let { wakeKey(p, it.id) }
                ModelPool.MIND.forEach { clearModelStats(it) }
            }
            jarvis.saveApiKey("gemini-test-key")
        }
        val t = talk()
        val order = m.poolOrder(ModelPool.Role.MIND).take(2)
        assertTrue(m.followTalkNow(t, force = true))
        assertEquals(order, chat.models)
        assertEquals(listOf(true, false), t.proposals.map { it.sure })

        m.captureTalk(t)
        assertTrue(graph.calls.filter { it.third }.all { it.first == Inbox.STATEMENT || it.first == RemarkDbCopy.STATEMENT })
        val write = graph.calls.single { it.third && it.first == Inbox.STATEMENT }
        val proposals = Json.parseToJsonElement(write.second["proposals"]!!.jsonPrimitive.content).jsonArray
        assertEquals("true", proposals[0].jsonObject["sure"]!!.jsonPrimitive.content)
        assertEquals(MemoryConvert.REDACTED, proposals[1].jsonObject["what"]!!.jsonPrimitive.content)
    }
}
