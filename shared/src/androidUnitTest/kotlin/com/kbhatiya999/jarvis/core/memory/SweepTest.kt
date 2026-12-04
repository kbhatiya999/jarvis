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
import kotlin.test.assertTrue
import dev.freellm.ChatMessage
import dev.freellm.Provider

/** 16/4.4: before the talk becomes a Capture the mind sweeps its transcript part by part for what the list is missing; a failed check marks unsure, never deletes. */
class SweepTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform

    private fun p(action: Proposals.Action, what: String, quote: String?, sure: Boolean = true) = Proposals.Proposal(action, what, null, null, null, quote, sure, null)

    private fun longTalk(turns: Int = 30) = Talk(0).apply {
        for (i in 1..turns) endTurn(i.toLong(), "turn $i: " + "words ".repeat(60) + if (i == 7) "and call the plumber on Friday" else "", "ok $i")
    }

    @Test fun theTranscriptIsCutIntoPartsOfWholeTurnsUnderTheBudgetWithTheTurnBefore() {
        val t = longTalk()
        val parts = Mind.parts(t, 2_000)
        assertTrue(parts.size > 5, "${parts.size}")
        assertTrue(parts.all { it.length <= 2_000 }, parts.map { it.length }.toString())
        assertTrue(parts.drop(1).all { it.startsWith(Mind.CONTEXT_MARK) }, "each later part starts with the turn before")
        assertTrue(parts.joinToString().contains("call the plumber on Friday"))
        for (i in 1..30) assertTrue(parts.any { "User: turn $i:" in it }, "turn $i is in a part")
        val one = Talk(0).apply { endTurn(1, "y".repeat(5_000), "") }
        assertTrue(Mind.parts(one, 2_000).all { it.length <= 2_000 }, "a single long turn is cut")
        val list = (1..Proposals.MAX_PROPOSALS).map { p(Proposals.Action.NOTE, "x".repeat(400), "q".repeat(200)) }
        assertEquals(Mind.SWEEP_MIN_PART_CHARS, Mind.partChars(list), "a long list never squeezes the part to nothing")
        val request = Mind.sweepRequest(emptyList(), parts[0], 0, parts.size)
        assertTrue(Mind.SWEEP_SYSTEM.length + Mind.sweepRequest(emptyList(), "z".repeat(Mind.partChars(emptyList())), 0, 1).length <= Mind.SWEEP_CALL_CHARS, "a call stays under about 6K tokens")
        assertTrue("THE LIST (numbered from 1):\n(empty)" in request && "PART 1 OF ${parts.size}" in request, request)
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
        assertEquals(4, merged.size, "the doubted item stays; the repeat of item 1 is not added again")
        assertFalse(merged[0].sure); assertEquals("sweep: corrected to eight", merged[0].why)
        assertTrue(merged[1].sure)
        val plumber = merged[2]
        assertTrue(plumber.swept && plumber.sure && plumber.whenText == "Friday", plumber.toString())
        assertTrue(merged[3].swept && !merged[3].sure, "an invented quote is added but unsure")
        assertEquals(null, Proposals.mergeSweep(list, "nothing to add", t), "no JSON: the list stays")
        assertTrue("\"swept\":true" in Proposals.toJson(merged))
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

    @Test fun theTalksEndSweepsEveryPartAndTheCaptureCarriesWhatItFound() = runBlocking<Unit> {
        val t = longTalk(80)
        t.notedChars = Mind.ownerChars(t) // the notes are up to date: only the sweep runs
        val parts = Mind.parts(t, Mind.partChars(emptyList())).size
        val found = """{"missing": [{"action": "add", "what": "call the plumber", "when": "Friday", "quote": "call the plumber on Friday"}], "doubts": []}"""
        val replies = listOf<Any>(say(found)) + List(parts - 1) { say("""{"missing": [], "doubts": []}""") }
        val chat = FakeChat(*replies.toTypedArray())
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("c1")) else qr(emptyList()) }
        val m = walled(chat, graph)
        m.captureTalk(t)
        assertEquals(parts, chat.seen.size, "one call per part")
        assertTrue(chat.seen.all { (it[0] as ChatMessage.System).text == Mind.SWEEP_SYSTEM })
        assertEquals(parts, t.sweptParts)
        val write = graph.calls.single { it.third }
        val list = Json.parseToJsonElement(write.second["proposals"]!!.jsonPrimitive.content).jsonArray
        assertEquals("call the plumber", list.single().jsonObject["what"]!!.jsonPrimitive.content)
        assertEquals("true", list.single().jsonObject["swept"]!!.jsonPrimitive.content)
        assertEquals(0, m.sweepTalk(t), "a talk is swept once")
    }

    @Test fun aPartNoModelAnswersIsSkippedAndGeminiIsToldInTheNotes() = runBlocking<Unit> {
        val t = longTalk(80)
        val parts = Mind.parts(t, Mind.partChars(emptyList())).size
        val m = walled(FakeChat(), FakeGraph()) // the script is empty: every model fails
        assertEquals(0, m.sweepTalk(t))
        assertEquals(parts, t.sweepParts)
        assertTrue(t.notes!!.contains(Mind.sweepShort(0, parts)), t.notes)
        val short = Talk(0).apply { endTurn(1, "remind me to call mum", "") }
        assertEquals(0, m.sweepTalk(short)); assertEquals(0, short.sweepParts, "a short talk is not swept: the last notes update read all of it")
    }
}
