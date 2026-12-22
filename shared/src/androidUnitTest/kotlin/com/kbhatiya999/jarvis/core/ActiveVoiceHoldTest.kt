package com.kbhatiya999.jarvis.core

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Core voice-hold, answer-wait, asleep-wake, and quiet-inbox behaviour
 * (combined from ActiveVoiceHoldTest, AnswerWaitTest, AsleepWakeTest, QuietJarvisTest).
 */
class ActiveVoiceHoldTest {
    private val maxWait = SpeakPolicy.OPENED_TALK_MAX_MS
    private val start = 1_000_000L

    @Test fun openedTalkDoesNotExpireBeforeMicOpensEvenIfSessionStarted60sAgo() {
        assertFalse(
            SpeechHold.openedTalkExpired(
                nowMs = start + 60_000L,
                micOpenedAt = 0L,
                maxWaitMs = maxWait,
                userSpokeText = false,
                lastVoiceAt = 0L,
                voiceChunks = 0,
                toolsPending = 0,
            ),
        )
    }

    @Test fun openedTalkStaysOpenPast45sWhenRawMicSpeechOccurredBeforeTranscript() {
        val micOpenedAt = 2_000_000L
        val after45s = micOpenedAt + maxWait + 5_000L
        assertFalse(SpeechHold.openedTalkExpired(after45s, micOpenedAt, maxWait, false, micOpenedAt + 1_200L, 0, 0))
        assertFalse(SpeechHold.openedTalkExpired(after45s, micOpenedAt, maxWait, false, 0L, 3, 0))
    }

    @Test fun openedTalkExpiresAt45sOnlyWhenZeroSpeechTextAndPendingToolsOccurred() {
        val micOpenedAt = 3_000_000L
        assertFalse(SpeechHold.openedTalkExpired(micOpenedAt + maxWait - 1L, micOpenedAt, maxWait, false, 0L, 0, 0))
        assertFalse(SpeechHold.openedTalkExpired(micOpenedAt + maxWait + 10_000L, micOpenedAt, maxWait, false, 0L, 0, 1))
        assertFalse(SpeechHold.openedTalkExpired(micOpenedAt + maxWait + 10_000L, micOpenedAt, maxWait, true, 0L, 0, 0))
        assertTrue(SpeechHold.openedTalkExpired(micOpenedAt + maxWait, micOpenedAt, maxWait, false, 0L, 0, 0))
    }

    @Test fun hasUserSpeechHandlesTextVoiceTimestampsAndBaseChunks() {
        val micOpenedAt = 5_000_000L
        assertFalse(SpeechHold.hasUserSpeech(false, 0L, micOpenedAt, voiceChunks = 0))
        assertFalse(SpeechHold.hasUserSpeech(false, micOpenedAt - 1L, micOpenedAt, voiceChunks = 4, baseVoiceChunks = 4))
        assertTrue(SpeechHold.hasUserSpeech(true, 0L, micOpenedAt, voiceChunks = 0))
        assertTrue(SpeechHold.hasUserSpeech(false, micOpenedAt, micOpenedAt, voiceChunks = 0))
        assertTrue(SpeechHold.hasUserSpeech(false, 0L, micOpenedAt, voiceChunks = 5, baseVoiceChunks = 4))
    }

    @Test fun multiTurnActiveSpeechPast10sAnd45sExtendsReplyWaitAndStaysOpen() {
        val replyWaitMs = 10_000L
        val talkStartedAt = 10_000_000L
        var windowEndsAt = talkStartedAt + 20_000L

        val t1 = talkStartedAt + 15_000L
        val w1 = SpeechHold.extendedReplyWaitMs(t1, windowEndsAt, replyWaitMs)
        assertEquals(10_000L, w1)
        windowEndsAt = maxOf(windowEndsAt, t1 + w1)

        val t2 = talkStartedAt + 24_000L
        val w2 = SpeechHold.extendedReplyWaitMs(t2, windowEndsAt, replyWaitMs)
        assertEquals(10_000L, w2)
        windowEndsAt = maxOf(windowEndsAt, t2 + w2)

        val t3 = talkStartedAt + 48_000L
        val w3 = SpeechHold.extendedReplyWaitMs(t3, windowEndsAt, replyWaitMs)
        assertEquals(10_000L, w3)
        windowEndsAt = maxOf(windowEndsAt, t3 + w3)
        assertEquals(talkStartedAt + 58_000L, windowEndsAt)

        val early = talkStartedAt + 2_000L
        assertEquals(18_000L, SpeechHold.extendedReplyWaitMs(early, talkStartedAt + 20_000L, replyWaitMs))
        assertFalse(SpeechHold.mayEnd(t3 + 5_000L, t3, t3, talkStartedAt, SpeechHold.STARTED_VOICE_CHUNKS + 20))
    }

    @Test fun staySilentExtendMsKeepsAtLeastListenMsOpen() {
        val now = 20_000_000L
        val listenMs = 20_000L
        assertEquals(listenMs, SpeechHold.staySilentExtendMs(now, now + 1_500L, listenMs))
        assertEquals(listenMs, SpeechHold.staySilentExtendMs(now, now - 2_000L, listenMs))
        assertEquals(25_000L, SpeechHold.staySilentExtendMs(now, now + 25_000L, listenMs))
    }

    @Test fun waitingForAnswerHoldsUntilTimeoutAndStopsWhenNothingPending() {
        val asked = start + 7_000
        assertTrue(SpeechHold.waitingForAnswer(asked + 12_000, pending = 1, pendingSince = asked))
        assertTrue(SpeechHold.waitingForAnswer(asked + 20_000, pending = 1, pendingSince = asked))
        assertFalse(SpeechHold.waitingForAnswer(asked + SpeechHold.ANSWER_WAIT_MS, pending = 1, pendingSince = asked))
        assertFalse(SpeechHold.waitingForAnswer(start + 5_000, pending = 0, pendingSince = start))
        assertFalse(SpeechHold.waitingForAnswer(start + 5_000, pending = 1, pendingSince = 0))
        assertTrue(VOICE_RMS < 675.0 && VOICE_RMS > 67.0 * 3)
    }

    @Test fun asleepWakeDecisionsAndNotificationText() {
        assertEquals(TalkOpen.TALK, AsleepWake.talkOpen(running = true, activeEnabled = true, micGranted = true))
        assertEquals(TalkOpen.TALK, AsleepWake.talkOpen(running = true, activeEnabled = false, micGranted = false))
        assertEquals(TalkOpen.START_THEN_TALK, AsleepWake.talkOpen(running = false, activeEnabled = true, micGranted = true))
        assertEquals(TalkOpen.OPEN_APP, AsleepWake.talkOpen(running = false, activeEnabled = false, micGranted = true))
        assertEquals(TalkOpen.OPEN_APP, AsleepWake.talkOpen(running = false, activeEnabled = true, micGranted = false))

        val (t1, x1) = AsleepWake.note(activeEnabled = true)
        assertEquals("Jarvis was asleep", t1)
        assertTrue("Tap to wake" in x1)
        val (t2, x2) = AsleepWake.note(activeEnabled = false)
        assertEquals("Jarvis is not listening", t2)
        assertTrue("Tap to open Jarvis" in x2)
        assertEquals(WakeOutcome.ACTIVE_OFF, RoutineWake.classify("com.google.android.apps.chromecast.app", "hey jarvis", running = false))
    }

    @Test fun inboxPeeksWithoutTakingAndToolsAndProactiveStayQuiet() {
        val jarvis = Jarvis.setUp(FakePlatform())
        val offTools = jarvis.tools.declarations.toString()
        assertFalse("add_reminder" in offTools || "remove_reminder" in offTools || "set_timed_reminder" in offTools)
        jarvis.memory.settings.skillAdded = true
        val tools = jarvis.tools.declarations.toString()
        assertFalse("add_reminder" in tools || "remove_reminder" in tools || "set_timed_reminder" in tools)
        assertTrue("remind" in tools && "quick_capture" in tools)
        assertTrue(jarvis.tools.memoryFunctions(enabled = true).any { it.toString().contains(Tools.CONSULT_MIND) })

        val quiet = Prompts.proactive("Maps", "10:00", emptyList())
        assertTrue(Tools.STAY_SILENT in quiet, quiet)
        val relay = Prompts.proactive("Maps", "10:00", listOf("Asha: running late"))
        assertTrue("Asha: running late" in relay && Tools.STAY_SILENT !in relay)

        jarvis.inbox.takePending()
        assertFalse(jarvis.inbox.hasPending())
        jarvis.inbox.receive("Asha", "running late")
        assertTrue(jarvis.inbox.hasPending())
        assertTrue(jarvis.inbox.hasPending(), "asking does not take it")
        assertEquals(1, jarvis.inbox.takePending().size)
        assertFalse(jarvis.inbox.hasPending())
    }
}
