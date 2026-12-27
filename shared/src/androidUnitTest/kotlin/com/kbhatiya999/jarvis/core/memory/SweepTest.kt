package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
import dev.freellm.ChatMessage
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
import kotlin.test.assertTrue

/** Core transcript sweep partitioning, doubt/missing merge safety, and Capture inclusion (wall ON). */
class SweepTest {
    private fun p(action: Proposals.Action, what: String, quote: String?, sure: Boolean = true) =
        Proposals.Proposal(action, what, null, null, null, quote, sure, null)

    private fun longTalk(turns: Int = 30) = Talk(0).apply {
        for (i in 1..turns) endTurn(i.toLong(), "turn $i: " + "words ".repeat(60) + if (i == 7) "and call the plumber on Friday" else "", "ok $i")
    }

    @Test fun theTranscriptIsCutIntoPartsUnderTheBudgetWithContext() {
        val t = longTalk()
        val parts = Mind.parts(t, 2_000)
        assertTrue(parts.size > 5)
        assertTrue(parts.all { it.length <= 2_000 })
        assertTrue(parts.drop(1).all { it.startsWith(Mind.CONTEXT_MARK) })
        for (i in 1..30) assertTrue(parts.any { "User: turn $i:" in it })
        val one = Talk(0).apply { endTurn(1, "y".repeat(5_000), "") }
        assertTrue(Mind.parts(one, 2_000).all { it.length <= 2_000 })
        val list = (1..Proposals.MAX_PROPOSALS).map { p(Proposals.Action.NOTE, "x".repeat(400), "q".repeat(200)) }
        assertEquals(Mind.SWEEP_MIN_PART_CHARS, Mind.partChars(list))
        assertTrue(Mind.SWEEP_SYSTEM.length + Mind.sweepRequest(emptyList(), "z".repeat(Mind.partChars(emptyList())), 0, 1).length <= Mind.SWEEP_CALL_CHARS)
    }

    @Test fun whatIsMissingIsAddedAndADoubtMarksUnsureWithoutRemoving() {
        val t = Talk(0).apply { endTurn(1, "move the gym to seven, no wait, eight. And call the plumber on Friday.", "") }
        val list = listOf(p(Proposals.Action.RESCHEDULE, "gym to 7", "move the gym to seven"), p(Proposals.Action.NOTE, "x", "call the plumber", sure = true))
        val reply = """{"missing": [
            {"action": "add", "what": "call the plumber Friday", "when": "Friday", "quote": "call the plumber on Friday"},
            {"action": "add", "what": "buy milk", "quote": "buy milk"},
            {"action": "reschedule", "what": "gym to 7", "quote": "the gym"}
          ],
          "doubts": [{"item": 1, "why": "corrected to eight"}, {"item": 9, "why": "no such item"}]}"""
        val merged = Proposals.mergeSweep(list, reply, t)!!
        assertEquals(4, merged.size)
        assertFalse(merged[0].sure); assertEquals("sweep: corrected to eight", merged[0].why)
        assertTrue(merged[2].swept && merged[2].sure)
        assertTrue(merged[3].swept && !merged[3].sure)
        assertEquals(null, Proposals.mergeSweep(list, "nothing to add", t))
    }

    @Test fun theTalksEndSweepsEveryPartAndTheCaptureCarriesWhatItFound() = runBlocking<Unit> {
        val jarvis = Jarvis.fresh(FakePlatform())
        val t = longTalk(80)
        t.notedChars = Mind.ownerChars(t)
        val parts = Mind.parts(t, Mind.partChars(emptyList())).size
        val found = """{"missing": [{"action": "add", "what": "call the plumber", "when": "Friday", "quote": "call the plumber on Friday"}], "doubts": []}"""
        val chat = FakeChat(*(listOf<Any>(say(found)) + List(parts - 1) { say("""{"missing": [], "doubts": []}""") }).toTypedArray())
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
        m.captureTalk(t)
        assertEquals(parts, chat.seen.size)
        assertTrue(chat.seen.all { (it[0] as ChatMessage.System).text == Mind.SWEEP_SYSTEM })
        assertTrue(graph.calls.filter { it.third }.all { it.first == Inbox.STATEMENT || it.first == RemarkDbCopy.STATEMENT })
        val write = graph.calls.single { it.third && it.first == Inbox.STATEMENT }
        val list = Json.parseToJsonElement(write.second["proposals"]!!.jsonPrimitive.content).jsonArray
        assertEquals("call the plumber", list.single().jsonObject["what"]!!.jsonPrimitive.content)
        assertEquals(0, m.sweepTalk(t))
    }
}
