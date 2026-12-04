package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 16/2.6: a talk that asked memory a question waits for the answer instead of ending for quiet; 16/2.7: quieter speech counts as voice.
 * From the phone, 2026-12-02 09:41: "what is my task today?" was asked, the answer took about 20 s (Groq had no room, Gemini answered), and the
 * talk ended 12 s after the question with "nobody spoke to Jarvis in time".
 */
class AnswerWaitTest {
    private val start = 1_000_000L

    @Test fun aTalkWaitingForItsAnswerIsNotEndedForQuiet() {
        val asked = start + 7_000
        // 12 s and 20 s after the question, still waiting: the talk stays.
        assertTrue(SpeechHold.waitingForAnswer(asked + 12_000, pending = 1, pendingSince = asked))
        assertTrue(SpeechHold.waitingForAnswer(asked + 20_000, pending = 1, pendingSince = asked))
    }

    @Test fun anAnswerThatNeverComesStillEndsTheTalk() {
        val asked = start + 7_000
        assertFalse(SpeechHold.waitingForAnswer(asked + SpeechHold.ANSWER_WAIT_MS, pending = 1, pendingSince = asked))
    }

    @Test fun nothingPendingMeansNoWait() {
        assertFalse(SpeechHold.waitingForAnswer(start + 5_000, pending = 0, pendingSince = start))
        assertFalse(SpeechHold.waitingForAnswer(start + 5_000, pending = 1, pendingSince = 0))
    }

    @Test fun theServiceAsksBeforeEndingForQuietAndKeepsTheTimerRunningWhileWaiting() {
        val src = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis/ActiveModeService.kt").readText()
        val timeout = src.substringAfter("private val listenTimeout: Runnable").substringBefore("private val startListening")
        assertTrue("SpeechHold.waitingForAnswer(" in timeout, "listenTimeout must not end a talk that waits for its answer")
        assertTrue(timeout.indexOf("waitingForAnswer") < timeout.indexOf("nobody spoke to Jarvis in time"))
        val tools = src.substringAfter("private fun toolsChanged(").substringBefore("private fun lateToolResult")
        assertTrue("postDelayed(listenTimeout" in tools, "while waiting the timer keeps running, so ANSWER_WAIT_MS can end a lost answer")
        assertTrue("postDelayed(startListening" in tools, "once the answer is in, a fresh answer window opens")
    }

    @Test fun theVoiceIsToldToSaySomethingWhileTheMindThinks() {
        val jarvis = Jarvis.setUp(FakePlatform())
        val consult = jarvis.tools.memoryFunctions(enabled = true).first { it.toString().contains(Tools.CONSULT_MIND) }.toString()
        assertTrue("let me check" in consult)
    }

    @Test fun aQuietQuestionCountsAsVoice() {
        // 16/2.7: the question peaked at 675 and the quiet after it at 61 to 67.
        assertTrue(VOICE_RMS < 675.0)
        assertTrue(VOICE_RMS > 67.0 * 3)
    }
}
