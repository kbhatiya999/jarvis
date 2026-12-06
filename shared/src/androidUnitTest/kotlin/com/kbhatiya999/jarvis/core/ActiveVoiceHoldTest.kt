package com.kbhatiya999.jarvis.core

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Fix 1 — Pixel mid-conversation cutoff tests:
 * verifies `SpeechHold` opened-talk expiry, multi-delta reply wait extension, `stay_silent` extension,
 * and `ActiveModeService` wiring.
 */
class ActiveVoiceHoldTest {
    private val maxWait = SpeakPolicy.OPENED_TALK_MAX_MS

    @Test
    fun openedTalkDoesNotExpireBeforeMicOpensEvenIfSessionStarted60sAgo() {
        val sessionStartedAt = 1_000_000L
        val now = sessionStartedAt + 60_000L
        assertFalse(
            SpeechHold.openedTalkExpired(
                nowMs = now,
                micOpenedAt = 0L,
                maxWaitMs = maxWait,
                userSpokeText = false,
                lastVoiceAt = 0L,
                voiceChunks = 0,
                toolsPending = 0,
            ),
            "opening speech / connect time must not expire the 45 s opened-talk timer before micOpenedAt > 0",
        )
    }

    @Test
    fun openedTalkStaysOpenPast45sWhenRawMicSpeechOccurredBeforeTranscript() {
        val micOpenedAt = 2_000_000L
        val after45s = micOpenedAt + maxWait + 5_000L

        assertFalse(
            SpeechHold.openedTalkExpired(
                nowMs = after45s,
                micOpenedAt = micOpenedAt,
                maxWaitMs = maxWait,
                userSpokeText = false,
                lastVoiceAt = micOpenedAt + 1_200L,
                voiceChunks = 0,
                toolsPending = 0,
            ),
            "raw lastVoiceAt >= micOpenedAt must disarm openedTalkExpired even with no transcript yet",
        )

        assertFalse(
            SpeechHold.openedTalkExpired(
                nowMs = after45s,
                micOpenedAt = micOpenedAt,
                maxWaitMs = maxWait,
                userSpokeText = false,
                lastVoiceAt = 0L,
                voiceChunks = 3,
                toolsPending = 0,
            ),
            "raw voiceChunks > 0 must disarm openedTalkExpired even before inputTranscription arrives",
        )
    }

    @Test
    fun openedTalkExpiresAt45sOnlyWhenZeroSpeechTextAndPendingToolsOccurred() {
        val micOpenedAt = 3_000_000L

        assertFalse(
            SpeechHold.openedTalkExpired(
                nowMs = micOpenedAt + maxWait - 1L,
                micOpenedAt = micOpenedAt,
                maxWaitMs = maxWait,
                userSpokeText = false,
                lastVoiceAt = 0L,
                voiceChunks = 0,
                toolsPending = 0,
            ),
            "must not expire before 45 s from micOpenedAt",
        )

        assertFalse(
            SpeechHold.openedTalkExpired(
                nowMs = micOpenedAt + maxWait + 10_000L,
                micOpenedAt = micOpenedAt,
                maxWaitMs = maxWait,
                userSpokeText = false,
                lastVoiceAt = 0L,
                voiceChunks = 0,
                toolsPending = 1,
            ),
            "pending tools must hold openedTalkExpired",
        )

        assertFalse(
            SpeechHold.openedTalkExpired(
                nowMs = micOpenedAt + maxWait + 10_000L,
                micOpenedAt = micOpenedAt,
                maxWaitMs = maxWait,
                userSpokeText = true,
                lastVoiceAt = 0L,
                voiceChunks = 0,
                toolsPending = 0,
            ),
            "transcribed user speech must keep openedTalkExpired false",
        )

        assertTrue(
            SpeechHold.openedTalkExpired(
                nowMs = micOpenedAt + maxWait,
                micOpenedAt = micOpenedAt,
                maxWaitMs = maxWait,
                userSpokeText = false,
                lastVoiceAt = 0L,
                voiceChunks = 0,
                toolsPending = 0,
            ),
            "expires at >= 45 s after micOpenedAt when zero speech, zero text, and zero pending tools",
        )
    }

    @Test
    fun hasUserSpeechHandlesTextVoiceTimestampsAndBaseChunks() {
        val micOpenedAt = 5_000_000L
        assertFalse(SpeechHold.hasUserSpeech(false, 0L, micOpenedAt, voiceChunks = 0))
        assertFalse(SpeechHold.hasUserSpeech(false, micOpenedAt - 1L, micOpenedAt, voiceChunks = 4, baseVoiceChunks = 4))
        assertTrue(SpeechHold.hasUserSpeech(true, 0L, micOpenedAt, voiceChunks = 0))
        assertTrue(SpeechHold.hasUserSpeech(false, micOpenedAt, micOpenedAt, voiceChunks = 0))
        assertTrue(SpeechHold.hasUserSpeech(false, 0L, micOpenedAt, voiceChunks = 5, baseVoiceChunks = 4))
    }

    @Test
    fun multiTurnActiveSpeechPast10sAnd45sExtendsReplyWaitAndStaysOpen() {
        val replyWaitMs = 10_000L
        val talkStartedAt = 10_000_000L
        var windowEndsAt = talkStartedAt + 20_000L

        // First transcript delta at +15s: 5s left in window < 10s -> pushes to +25s.
        val t1 = talkStartedAt + 15_000L
        val w1 = SpeechHold.extendedReplyWaitMs(t1, windowEndsAt, replyWaitMs)
        assertEquals(10_000L, w1)
        windowEndsAt = maxOf(windowEndsAt, t1 + w1)

        // Second transcript delta at +23s (> 10s after first? Wait: at +27s, 12s after first delta!):
        // Window is NOT one-shot locked, so it pushes forward again to +37s.
        val t2 = talkStartedAt + 24_000L
        val w2 = SpeechHold.extendedReplyWaitMs(t2, windowEndsAt, replyWaitMs)
        assertEquals(10_000L, w2)
        windowEndsAt = maxOf(windowEndsAt, t2 + w2)

        // Subsequent delta at +48s (> 45s into talk and > 10s after earlier deltas): keeps extending.
        val t3 = talkStartedAt + 48_000L
        val w3 = SpeechHold.extendedReplyWaitMs(t3, windowEndsAt, replyWaitMs)
        assertEquals(10_000L, w3)
        windowEndsAt = maxOf(windowEndsAt, t3 + w3)
        assertEquals(talkStartedAt + 58_000L, windowEndsAt)

        // Early delta while 18s remain in the listen window must not shorten the window.
        val early = talkStartedAt + 2_000L
        val longWindowEnd = talkStartedAt + 20_000L
        assertEquals(18_000L, SpeechHold.extendedReplyWaitMs(early, longWindowEnd, replyWaitMs))

        // mayEnd also keeps active multi-turn speech open past 45s while user pauses < 8s.
        val pauseCheck = t3 + 5_000L
        assertFalse(
            SpeechHold.mayEnd(
                nowMs = pauseCheck,
                lastVoiceAt = t3,
                lastUserTextAt = t3,
                talkStartedAt = talkStartedAt,
                voiceChunks = SpeechHold.STARTED_VOICE_CHUNKS + 20,
            ),
        )
    }

    @Test
    fun staySilentExtendMsKeepsAtLeastListenMsOpen() {
        val now = 20_000_000L
        val listenMs = 20_000L

        // Stale window with only 1.5s left -> extends to full listenMs (20s).
        assertEquals(listenMs, SpeechHold.staySilentExtendMs(now, now + 1_500L, listenMs))
        // Expired window in the past -> extends to full listenMs (20s).
        assertEquals(listenMs, SpeechHold.staySilentExtendMs(now, now - 2_000L, listenMs))
        // Longer remaining window (25s) -> preserves 25s.
        assertEquals(25_000L, SpeechHold.staySilentExtendMs(now, now + 25_000L, listenMs))
    }

    @Test
    fun activeModeServiceUsesSpeechHoldAndArmsOpenedTalkLimitAfterMicOpens() {
        val src = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis/ActiveModeService.kt").readText()
        val startSession = src.substringAfter("private fun startSession(").substringBefore("private fun allowedNow(")
        assertFalse("postDelayed(openedTalkLimit" in startSession, "startSession must not arm openedTalkLimit before mic opens")
        assertTrue("micOpenedInTalkAt = 0L" in startSession)

        val startListening = src.substringAfter("private val startListening: Runnable").substringBefore("private fun toolsChanged(")
        assertTrue("micOpenedInTalkAt = now" in startListening || "micOpenedInTalkAt = System.currentTimeMillis()" in startListening)
        assertTrue("postDelayed(openedTalkLimit" in startListening)
        assertTrue("SpeechHold.hasUserSpeech(" in startListening)

        val onUserText = src.substringAfter("override fun onUserText(").substringBefore("override fun onJarvisText(")
        assertTrue("removeCallbacks(openedTalkLimit)" in onUserText)
        assertTrue("SpeechHold.extendedReplyWaitMs(" in onUserText)
        assertFalse("replyWaitUsed" in src)

        val onTurnComplete = src.substringAfter("override fun onTurnComplete(").substringBefore("override fun onInterrupted(")
        assertTrue("SpeechHold.staySilentExtendMs(" in onTurnComplete)

        val openedRunnable = src.substringAfter("private val openedTalkLimit: Runnable = Runnable").substringBefore("private val otherAudio")
        assertTrue("SpeechHold.openedTalkExpired(" in openedRunnable)
    }
}
