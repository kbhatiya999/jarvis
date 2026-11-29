package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlinx.coroutines.runBlocking
import com.kbhatiya999.jarvis.core.memory.GeminiDrive as D
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 11/3: the order of the steps in the Gemini app, the words about what was done, the fill setting and text shared into Jarvis. */
class GeminiDriveTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    @Test fun theStepsFollowTheModeAndAlwaysEndWithTheAccountCheck() {
        assertEquals(listOf(D.Step.CHECK_ACCOUNT), D.plan(D.Mode.OFF, hasPrompt = true, live = false, checkAccount = true), "off: only the check")
        assertEquals(emptyList(), D.plan(D.Mode.OFF, true, false, false))
        assertEquals(listOf(D.Step.SWITCH_TASK, D.Step.FILL, D.Step.CHECK_ACCOUNT), D.plan(D.Mode.TYPE, true, false, true))
        assertEquals(listOf(D.Step.SWITCH_TASK, D.Step.FILL, D.Step.SEND), D.plan(D.Mode.SEND, true, false, false))
        assertEquals(emptyList(), D.plan(D.Mode.SEND, hasPrompt = false, live = false, checkAccount = false), "nothing to type: nothing to do")
        assertEquals(listOf(D.Step.LIVE), D.plan(D.Mode.SEND, true, live = true, checkAccount = false), "talk: no typing")
    }

    @Test fun theSummaryNeverSaysSentUnlessSendWasPressed() {
        val typed = D.summary(listOf(D.Result(D.Step.SWITCH_TASK, true), D.Result(D.Step.FILL, true)), null)
        assertTrue("tap send" in typed && "pressed send" !in typed, typed)
        val sent = D.summary(listOf(D.Result(D.Step.FILL, true), D.Result(D.Step.SEND, true)), null)
        assertTrue("pressed send" in sent, sent)
        val noSend = D.summary(listOf(D.Result(D.Step.FILL, true), D.Result(D.Step.SEND, false, "no Send button found")), null)
        assertTrue("could not press send" in noSend && "pressed send" !in noSend.replace("could not press send", ""), noSend)
        val noFill = D.summary(listOf(D.Result(D.Step.FILL, false, "no text field")), null)
        assertTrue("could not type" in noFill && "paste it yourself" in noFill && "Typed it" !in noFill, noFill)
        val noTask = D.summary(listOf(D.Result(D.Step.SWITCH_TASK, false, "not found"), D.Result(D.Step.FILL, true)), "The Gemini app is on a@b.com, as you set.")
        assertTrue("could not switch to Task" in noTask && noTask.endsWith("as you set."), noTask)
        assertTrue("could not start Gemini Live" in D.summary(listOf(D.Result(D.Step.LIVE, false)), null))
    }

    @Test fun theFillSettingDefaultsToOffAndIgnoresAnythingElse() {
        assertEquals("off", jarvis.memory.settings.geminiFillMode)
        jarvis.memory.settings.geminiFillMode = "send"; assertEquals("send", jarvis.memory.settings.geminiFillMode)
        assertEquals(D.Mode.SEND, D.Mode.of("send")); assertEquals(D.Mode.OFF, D.Mode.of("nonsense")); assertEquals(D.Mode.TYPE, D.Mode.of("TYPE"))
        jarvis.memory.settings.geminiFillMode = "off"
    }

    @Test fun textSharedIntoJarvisIsKeptAsSaidAndQueuedForGemini() = runBlocking<Unit> {
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("row-1")) else qr(emptyList()) }
        val m = Memory(jarvis, graph, FakeChat()); m.settings.clearWaiting(); m.settings.graphReady = true; m.settings.skillAdded = true
        assertEquals("There was nothing to keep.", m.keepShared("   "))
        val line = m.keepShared("Gemini said: try the 20-minute plan. " + "x".repeat(8_000))
        assertTrue(line.startsWith("Kept, and queued for Gemini"), line)
        assertEquals(1, graph.calls.count { it.third && "type = 'said'" in it.first }, "saved as said")
        val item = m.settings.waiting().single()
        assertTrue(item.text.length <= D.SHARED_MAX_CHARS, "cut to the limit: ${item.text.length}")
        assertTrue("shared from another app" in item.why, item.why)
        assertFalse(m.settings.waiting().isEmpty())
    }
}
