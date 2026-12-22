package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AudioIO
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.LiveSession
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.Tools
import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.memory.Proposals.Action
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Core read-back confirmation grounding and voice redraft flow (wall ON). */
class ReadBackTest {
    private fun p(action: Action, what: String, confirmed: String? = null) =
        Proposals.Proposal(action, what, null, null, null, "q", true, null, confirmed = confirmed)

    @Test fun aYesTheOwnerSaidMakesAnUnsureItemSure() {
        val t = Talk(0).apply { endTurn(1, "and buy shoes I guess", "Shall I keep buy shoes?"); endTurn(2, "yes keep it", "") }
        val g = Proposals.ground(p(Action.ADD, "buy shoes", confirmed = "yes keep it").copy(quote = "buy new shoes"), t)
        assertTrue(g.sure)
        assertEquals(Proposals.QUOTE_NOT_SAID, g.why)
        assertFalse(Proposals.ground(p(Action.ADD, "buy shoes", confirmed = "yes please do").copy(quote = "buy new shoes"), t).sure)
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

    @Test fun readBackByVoiceRedraftsAndUpdatesChatScreen() {
        val jarvis = Jarvis.fresh(FakePlatform())
        val first = """{"notes": "n", "proposals": [{"action": "add", "what": "call the plumber", "when": "Friday", "quote": "call the plumber on Friday"}]}"""
        val second = """{"notes": "n", "proposals": [{"action": "add", "what": "call the plumber", "when": "Thursday", "quote": "no Thursday"}]}"""
        val m = Memory(jarvis, FakeGraph(), FakeChat(say(first), say(second))).also { m ->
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
        jarvis.conversation.clear()
        val t = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = Audio()).talk
        t.endTurn(1, "call the plumber on Friday. ok bye", "")
        var out: JsonObject? = null
        m.readBackFromVoice(t) { out = it }
        val r = assertNotNull(out)
        assertEquals("WHEN_IDLE", r["scheduling"]!!.jsonPrimitive.content)
        assertTrue("1 change: 1 new." in r["result"]!!.jsonPrimitive.content)
        assertTrue(jarvis.conversation.messages.value.any { it.role == Message.JARVIS && it.text.startsWith("From this talk") })

        t.endTurn(2, "no Thursday", "")
        m.readBackFromVoice(t) { out = it }
        assertTrue(out!!["result"]!!.jsonPrimitive.content.startsWith(Whisper.HEADER + "Read back again"))
        assertTrue(jarvis.tools.memoryFunctions(enabled = true).any { (it["name"] as JsonPrimitive).content == Tools.READ_BACK })
    }
}
