package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 16/2.3: turn-taking for someone thinking aloud: the voice prompt, no hand-off for a long talk, and cut-ins kept to tune the silence setting. */
class ThinkingAloudTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    // Jarvis is set up once per test run: the clock is the platform it was set up with.
    private val platform = jarvis.platform as FakePlatform

    @Test fun theVoicePromptWelcomesALongTalkAndDoesNotRushIn() {
        val p = jarvis.systemPrompt()
        assertTrue(Prompts.thinkingAloud in p, "every talk's prompt carries it")
        val t = Prompts.thinkingAloud.lowercase()
        assertTrue("long talk is welcome" in t && "do not jump in" in t && "very short acknowledgement" in t && "all of it" in t, t)
    }

    @Test fun aLongTalkIsNotAReasonToHandOverToGemini() {
        assertFalse("long discussion" in jarvis.systemPrompt(), "it sent long talks away to Gemini")
        val hand = jarvis.tools.memoryFunctions(enabled = true).toString()
        assertFalse("long discussion" in hand)
        assertTrue("A long talk by itself is not a reason" in hand, hand)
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

    private fun session() = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = Audio())
    private fun LiveSession.user(t: String) = handle("""{"serverContent":{"inputTranscription":{"text":"$t"}}}""")
    private fun LiveSession.replyBegins() = handle("""{"serverContent":{"modelTurn":{"parts":[]}}}""")
    private fun LiveSession.talkedOver() = handle("""{"serverContent":{"interrupted":true}}""")

    @Test fun aReplyTalkedOverRightAfterItBeganIsACutIn() {
        val s = session()
        s.user("so I was thinking ")
        platform.now += 2100
        s.replyBegins()
        platform.now += 800
        s.talkedOver()
        assertEquals(listOf(Talk.CutIn(platform.now, 2100, 800)), s.talk.cutIns)
    }

    @Test fun aReplyTalkedOverLaterOrWithoutTheUsersWordsIsNot() {
        val s = session()
        s.user("tell me about my week")
        platform.now += 2000
        s.replyBegins()
        platform.now += LiveSession.CUT_IN_WINDOW_MS + 1
        s.talkedOver()
        assertTrue(s.talk.cutIns.isEmpty(), "well into its answer: the user chose to interrupt")
        val t = session()
        t.replyBegins()
        platform.now += 500
        t.talkedOver()
        assertTrue(t.talk.cutIns.isEmpty(), "Jarvis spoke first: nothing of the user's was cut")
    }
}
