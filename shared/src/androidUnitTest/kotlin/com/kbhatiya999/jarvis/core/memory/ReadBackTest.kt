package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.AudioIO
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.LiveSession
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.Tools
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

/** 16/4.6: the read-back: counts plus new, changed and unsure spoken; the full list on screen; a yes only where needed; a correction redrafts it in the same talk. */
class ReadBackTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform

    private fun p(action: Action, what: String, target: String? = null, whenText: String? = null, sure: Boolean = true, why: String? = null, confirmed: String? = null) =
        Proposals.Proposal(action, what, target, null, whenText, "q", sure, why, confirmed = confirmed)

    private val list = listOf(
        p(Action.ADD, "call the plumber", whenText = "Friday"),
        p(Action.RESCHEDULE, "to 7 pm", "w1: Gym", "Mondays 19:00"),
        p(Action.COMPLETE, "dentist", "t9: Dentist"),
        p(Action.NOTE, "likes green tea"),
        p(Action.DROP, "swimming", "w2: Swim", sure = false, why = "needs asking: would remove something"),
        p(Action.ADD, "buy shoes", sure = false, why = Proposals.QUOTE_NOT_SAID),
    )

    @Test fun theCountsAndTheNewChangedAndUnsureAreSpokenAndOnlyThoseNeedAYes() {
        assertEquals("6 changes: 2 new, 1 moved, 1 done, 1 dropped, 1 noted; 2 need a yes.", ReadBack.counts(list))
        val s = ReadBack.spoken(list)
        assertTrue("New: call the plumber (Friday)." in s, s)
        assertTrue("Changed: Gym: to 7 pm (Mondays 19:00)." in s, s)
        assertTrue("Need a yes: dropped Swim (needs asking: would remove something); new buy shoes (${Proposals.QUOTE_NOT_SAID})." in s, s)
        assertFalse("Dentist" in s || "green tea" in s, "done and noted items are counted, not read out")
        assertTrue("on the screen" in s && "Ask for a yes on the ones that need it, nothing else." in s && "consult_mind" in s && "read_back again" in s, s)
        assertEquals("No changes from this talk.", ReadBack.counts(emptyList()))
        val many = (1..12).map { p(Action.ADD, "thing $it") }
        assertTrue("And 4 more." in ReadBack.spoken(many), "at most ${ReadBack.MAX_SPOKEN} items spoken")
        assertTrue(ReadBack.needsYes(p(Action.DROP, "x", "a: X")), "a drop always needs a yes")
        assertFalse(ReadBack.needsYes(p(Action.DROP, "x", "a: X", confirmed = "yes drop it")))
    }

    @Test fun theScreenHasEveryChangeAndASecondReadBackSaysOnlyWhatChanged() {
        val screen = ReadBack.screen(list)
        assertEquals(1 + list.size, screen.lines().size)
        assertTrue("✓ Done: Dentist" in screen && "? Dropped: Swim — needs a yes (needs asking: would remove something)" in screen, screen)
        val corrected = listOf(
            p(Action.ADD, "call the plumber", whenText = "Thursday"),
            p(Action.RESCHEDULE, "to 7 pm", "w1: Gym", "Mondays 19:00"),
            p(Action.COMPLETE, "dentist", "t9: Dentist"),
            p(Action.NOTE, "likes green tea"),
            p(Action.DROP, "swimming", "w2: Swim", confirmed = "yes drop it"),
            p(Action.ADD, "renew passport"),
        )
        val again = ReadBack.since(list, corrected)
        assertTrue("Now also: new renew passport." in again, again)
        assertTrue("Now: new call the plumber (Thursday); dropped Swim." in again, again)
        assertTrue("Taken off: buy shoes." in again, again)
        assertFalse("Gym" in again, "what did not change is not said again")
        assertTrue("nothing changed since the last read-back" in ReadBack.since(list, list))
    }

    @Test fun aYesTheOwnerSaidMakesAnUnsureItemSure() {
        val t = Talk(0).apply { endTurn(1, "and buy shoes I guess", "Shall I keep buy shoes?"); endTurn(2, "yes keep it", "") }
        val g = Proposals.ground(p(Action.ADD, "buy shoes", confirmed = "yes keep it").copy(quote = "buy new shoes"), t)
        assertTrue(g.sure, "confirmed by the owner's own words")
        assertEquals(Proposals.QUOTE_NOT_SAID, g.why, "the reason stays for Gemini")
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

    @Test fun readBackByVoiceBringsTheListUpToDateSaysItAndPutsItOnTheChatScreen() {
        platform.files.remove("write_queue.json"); platform.files.remove("phone_changes.json"); platform.files.remove("phone_copy.json")
        val first = """{"notes": "n", "proposals": [{"action": "add", "what": "call the plumber", "when": "Friday", "quote": "call the plumber on Friday"}]}"""
        val second = """{"notes": "n", "proposals": [{"action": "add", "what": "call the plumber", "when": "Thursday", "quote": "no Thursday"}]}"""
        val chat = FakeChat(say(first), say(second))
        val m = Memory(jarvis, FakeGraph(), chat).also { m ->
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
        assertTrue("1 change: 1 new." in r["result"]!!.jsonPrimitive.content && "call the plumber (Friday)" in r["result"]!!.jsonPrimitive.content, r.toString())
        assertTrue(jarvis.conversation.messages.value.any { it.role == Message.JARVIS && it.text.startsWith("From this talk") && "✓ New: call the plumber (Friday)" in it.text })
        // "no, Thursday": the mind redrafts and the second read-back says only that
        t.endTurn(2, "no Thursday", "")
        m.readBackFromVoice(t) { out = it }
        val again = out!!["result"]!!.jsonPrimitive.content
        assertTrue(again.startsWith(Whisper.HEADER + "Read back again") && "Now: new call the plumber (Thursday)." in again, again)
        var off: JsonObject? = null
        m.settings.inboxWall = false
        m.readBackFromVoice(t) { off = it }
        assertTrue("error" in off!!, "with the wall off there is nothing to read back")
        m.settings.inboxWall = true
        assertTrue(jarvis.tools.memoryFunctions(enabled = true).any { (it["name"] as JsonPrimitive).content == Tools.READ_BACK })
    }
}
