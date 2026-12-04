package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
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
import dev.freellm.ChatMessage
import dev.freellm.LlmException
import dev.freellm.Provider

/** 16/4.3: the mind keeps notes and a list of proposed changes during a talk; each change is sure only when its quote is in what the owner said. */
class ProposalsTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform

    private fun talk() = Talk(0).apply {
        endTurn(1, "So the gym, I think I'll move it to seven. Mondays only.", "Seven on Mondays, got it?")
        endTurn(2, "Yes. And the dentist thing is done!", "Nice.")
    }

    @Test fun aQuoteIsMatchedOnTheOwnersWordsWhateverThePunctuation() {
        val t = talk()
        assertTrue(Proposals.said("move it to SEVEN, mondays only", t))
        assertTrue(Proposals.said("mondays only yes and the dentist", t), "a quote may run over the end of a turn")
        assertFalse(Proposals.said("Seven on Mondays got it", t), "Jarvis's words are never the owner's quote")
        assertFalse(Proposals.said("move it to eight", t))
        assertFalse(Proposals.said("ym", t), "too short to mean anything")
        assertFalse(Proposals.said("even", t), "whole words only")
    }

    @Test fun theCodeNotTheModelDecidesWhatIsSure() {
        val reply = """
            Here you go:
            ```json
            {"notes": "Gym moving to 7 on Mondays.\nDentist done.",
             "proposals": [
               {"action": "reschedule", "what": "gym to 7 pm Mondays", "target": "w1: Gym", "runner_up": "w2: Swim", "when": "Mondays 19:00", "quote": "I'll move it to seven. Mondays only", "unsure": ""},
               {"action": "complete", "what": "dentist", "target": "t9: Dentist", "quote": "the dentist thing is done"},
               {"action": "add", "what": "buy shoes", "quote": "buy new running shoes"},
               {"action": "drop", "what": "swimming"},
               {"action": "archive", "what": "old plan", "quote": "the gym"},
               {"action": "edit", "what": "gym note", "quote": "So the gym", "unsure": "they only wondered"},
               {"action": "add"}
             ]}
            ```
        """.trimIndent()
        val d = Proposals.read(reply, talk())!!
        assertEquals("Gym moving to 7 on Mondays.\nDentist done.", d.notes)
        val (moved, done, shoes, drop, odd, wondered) = d.proposals
        assertTrue(moved.sure && done.sure, "quoted words that were said")
        assertEquals(Proposals.Action.RESCHEDULE, moved.action); assertEquals("w1: Gym", moved.target); assertEquals("w2: Swim", moved.runnerUp); assertEquals("Mondays 19:00", moved.whenText)
        assertFalse(shoes.sure); assertEquals(Proposals.QUOTE_NOT_SAID, shoes.why)
        assertFalse(drop.sure); assertEquals(Proposals.NO_QUOTE, drop.why)
        assertFalse(odd.sure); assertEquals(Proposals.Action.NOTE, odd.action); assertTrue("unknown action" in odd.why!!)
        assertFalse(wondered.sure); assertEquals("they only wondered", wondered.why)
        assertEquals(6, d.proposals.size, "one without what it changes is dropped")
        assertNull(Proposals.read("I could not do it.", talk()), "no JSON: the notes and list stay as they were")
    }

    @Test fun theNotesAreDueAfterEnoughNewWordsAndNotTooOften() {
        val t = Talk(0)
        assertFalse(Mind.due(t, 1_000_000), "nothing said")
        t.endTurn(1, "x".repeat(Mind.NOTE_EVERY_CHARS - 1), "")
        assertFalse(Mind.due(t, 1_000_000))
        assertTrue(Mind.due(t, 1_000_000, force = true), "a note or the talk's end needs only new words")
        t.endTurn(2, "xx", "")
        assertTrue(Mind.due(t, 1_000_000))
        t.notedChars = Mind.ownerChars(t); t.notedAt = 1_000_000
        t.endTurn(3, "y".repeat(Mind.NOTE_EVERY_CHARS), "")
        assertFalse(Mind.due(t, 1_000_000 + Mind.MIN_GAP_MS - 1), "too soon after the last")
        assertTrue(Mind.due(t, 1_000_000 + Mind.MIN_GAP_MS))
    }

    private fun walled(chat: FakeChat, graph: FakeGraph): Memory {
        platform.files.remove("write_queue.json"); platform.files.remove("phone_changes.json"); platform.files.remove("phone_copy.json")
        return Memory(jarvis, graph, chat).also { m ->
            m.settings.inboxWall = true
            m.scope = CoroutineScope(Dispatchers.Unconfined)
            m.settings.apply {
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
                skillAdded = true; setKey(Provider.GROQ, "gk"); geminiQuotaUntil = 0L
                for (p in ModelPool.PROVIDERS) activeKey(p)?.let { wakeKey(p, it.id) }
                ModelPool.MIND.forEach { clearModelStats(it) } // the settings are shared across tests: no model left resting by another
            }
            jarvis.saveApiKey("gemini-test-key")
        }
    }

    @Test fun theMindsListFailsOverAndGoesIntoTheCapture() = runBlocking<Unit> {
        val json = """{"notes": "Gym to 7 on Mondays.", "proposals": [{"action": "reschedule", "what": "gym to 7", "target": "w1: Gym", "when": "Mondays 19:00", "quote": "move it to seven"}, {"action": "add", "what": "my password is hunter2", "quote": "made up"}]}"""
        val chat = FakeChat(LlmException("high demand", status = 503, unavailable = true), say(json))
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("c1")) else qr(emptyList()) }
        val m = walled(chat, graph)
        val t = talk()
        t.notes = "Earlier: talked about the week."
        val order = m.poolOrder(ModelPool.Role.MIND).take(2)
        assertTrue(m.followTalkNow(t, force = true))
        assertEquals(order, chat.models, "the first mind model failed; the next answered")
        val shown = (chat.seen.last()[1] as ChatMessage.User).text
        assertTrue("YOUR NOTES SO FAR:\nEarlier: talked about the week." in shown && "User: Yes. And the dentist thing is done!" in shown && "KNOWN" in shown, shown)
        assertEquals("Gym to 7 on Mondays.", t.notes)
        assertEquals(listOf(true, false), t.proposals.map { it.sure })
        assertEquals(Mind.ownerChars(t), t.notedChars)
        assertFalse(m.followTalkNow(t, force = true), "nothing new said: no request")

        m.captureTalk(t)
        val write = graph.calls.single { it.third }
        val proposals = Json.parseToJsonElement(write.second["proposals"]!!.jsonPrimitive.content).jsonArray
        assertEquals("reschedule", proposals[0].jsonObject["action"]!!.jsonPrimitive.content)
        assertEquals("true", proposals[0].jsonObject["sure"]!!.jsonPrimitive.content)
        assertEquals(MemoryConvert.REDACTED, proposals[1].jsonObject["what"]!!.jsonPrimitive.content, "a secret-looking text is withheld")
        assertEquals("Gym to 7 on Mondays.", write.second["notes"]!!.jsonPrimitive.content)
    }

    @Test fun theMindOnlyFollowsBehindTheWall() = runBlocking<Unit> {
        val chat = FakeChat()
        val m = walled(chat, FakeGraph()).also { it.settings.inboxWall = false }
        m.followTalk(Talk(0).apply { endTurn(1, "z".repeat(Mind.NOTE_EVERY_CHARS + 1), "") })
        assertTrue(chat.models.isEmpty(), "with the wall off the old paths write memory and the mind keeps no list")
    }

    private operator fun <T> List<T>.component6() = this[5]
}
