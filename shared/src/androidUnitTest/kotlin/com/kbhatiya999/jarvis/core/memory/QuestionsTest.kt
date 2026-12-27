package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AudioIO
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.LiveSession
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.memory.Proposals.Action
import com.kbhatiya999.jarvis.core.memory.Questions.Reason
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

/** Core ask-back safety rules, confirmation grounding, and voice whisper marking on Capture. */
class QuestionsTest {
    private fun p(action: Action, what: String, target: String? = null, runnerUp: String? = null, whenText: String? = null, why: String? = null, confirmed: String? = null) =
        Proposals.Proposal(action, what, target, runnerUp, whenText, "q", true, why, confirmed = confirmed)

    @Test fun eachRuleAndNothingElseAsks() {
        fun r(vararg list: Proposals.Proposal, i: Int = 0) = Questions.reasons(list.toList(), i)
        assertEquals(emptyList(), r(p(Action.ADD, "buy milk")))
        assertEquals(emptyList(), r(p(Action.RESCHEDULE, "gym to 7", "w1: Gym", whenText = "19:00")))
        assertEquals(listOf(Reason.UNCLEAR_TARGET), r(p(Action.COMPLETE, "the report")))
        assertEquals(listOf(Reason.UNCLEAR_TARGET), r(p(Action.EDIT, "gym note", "w1: Gym", "w2: Swim")))
        assertEquals(listOf(Reason.NO_TIME), r(p(Action.RESCHEDULE, "gym later", "w1: Gym")))
        assertEquals(listOf(Reason.DESTRUCTIVE), r(p(Action.DROP, "swimming", "w2: Swim")))
        assertEquals(emptyList(), r(p(Action.DROP, "swimming", "w2: Swim", confirmed = "yes drop it")))
        assertEquals(listOf(Reason.CONTRADICTION), r(p(Action.RESCHEDULE, "gym", "w1: Gym", whenText = "19:00", why = "sweep: corrected to eight")))
    }

    @Test fun whatIsStillOpenIsUnsureOnTheCaptureAndAConfirmationMustHaveBeenSaid() {
        val t = Talk(0).apply { endTurn(1, "drop swimming", "For good?"); endTurn(2, "yes, drop it", "") }
        val confirmed = Proposals.ground(p(Action.DROP, "swimming", "w2: Swim", confirmed = "Yes drop it"), t)
        assertEquals("Yes drop it", confirmed.confirmed)
        assertNull(Proposals.ground(p(Action.DROP, "swimming", "w2: Swim", confirmed = "sure, go ahead"), t).confirmed)
        val marked = Questions.mark(listOf(p(Action.DROP, "swimming", "w2: Swim"), p(Action.ADD, "milk")))
        assertFalse(marked[0].sure); assertEquals("needs asking: would remove something", marked[0].why)
        assertTrue(marked[1].sure)
    }

    private class Audio : AudioIO {
        override fun startCapture(onChunk: (ByteArray) -> Unit) {}
        override fun stopCapture() {}
        override fun play(pcm: ByteArray) {}
        override fun flush() {}
        override fun remainingMs() = 0L
        override fun shutdown() {}
    }

    private class Quiet : LiveSession.Listener {
        override fun onReady() {}
        override fun onUserText(delta: String) {}
        override fun onJarvisText(delta: String) {}
        override fun onTurnComplete() {}
        override fun onInterrupted() {}
        override fun onClosed(reason: String?) {}
        override fun onEndRequested() {}
    }

    @Test fun theMindsQuestionsReachTheVoiceDuringTheTalkAndOpenOnesAreMarkedOnTheCapture() = runBlocking<Unit> {
        val jarvis = Jarvis.fresh(FakePlatform())
        val json = """{"notes": "n", "proposals": [{"action": "drop", "what": "swimming", "target": "w2: Swim", "quote": "drop swimming"}]}"""
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("c1")) else qr(emptyList()) }
        val m = Memory(jarvis, graph, FakeChat(say(json))).also { m ->
            m.settings.inboxWall = true
            m.scope = CoroutineScope(Dispatchers.Unconfined)
            m.settings.apply {
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
                skillAdded = true; geminiQuotaUntil = 0L
                for (p in ModelPool.PROVIDERS) activeKey(p)?.let { wakeKey(p, it.id) }
                ModelPool.MIND.forEach { clearModelStats(it) }
            }
            jarvis.saveApiKey("gemini-test-key")
        }
        val session = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = Audio())
        val t = session.talk
        t.endTurn(1, "drop swimming, I never go", "")
        val given = mutableListOf<String>()
        val inner = t.whisper!!
        t.whisper = { given += it; inner(it) }
        assertTrue(m.followTalkNow(t, force = true))
        assertEquals(1, given.size); assertTrue("Drop \"w2: Swim\" for good?" in given.single())
        assertEquals(0, m.askBack(t))
        session.close()
        assertNull(t.whisper)
        m.captureTalk(t)
        assertTrue(graph.calls.filter { it.third }.all { it.first == Inbox.STATEMENT || it.first == RemarkDbCopy.STATEMENT })
        val list = Json.parseToJsonElement(graph.calls.single { it.third && it.first == Inbox.STATEMENT }.second["proposals"]!!.jsonPrimitive.content).jsonArray
        assertEquals("false", list.single().jsonObject["sure"]!!.jsonPrimitive.content)
        assertTrue("needs asking: would remove something" in list.single().jsonObject["unsure"]!!.jsonPrimitive.content)
    }
}
