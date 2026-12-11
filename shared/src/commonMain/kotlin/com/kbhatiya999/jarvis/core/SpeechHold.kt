package com.kbhatiya999.jarvis.core

/**
 * 15/2.1: nothing may end a talk while the person is still speaking. The talk's timers (the answer window, the session cap) ask here before ending it: someone who is
 * still talking, heard on the microphone or in the transcript, keeps the talk open. A hard ceiling stops a noisy room (a TV, a nearby chat) from holding a talk open for ever.
 */
object SpeechHold {
    /** The microphone heard speech this recently: still talking. */
    const val VOICE_RECENT_MS = 1_500L

    /** The transcript grew this recently: still talking (the transcript lags the voice by up to a second). */
    const val TEXT_RECENT_MS = 4_000L

    /** How often a held timer looks again. */
    const val RECHECK_MS = 500L

    /** 16/2.5: however much is heard, a talk is never held open longer than this (the owner rants 10 to 20 minutes). */
    const val CEILING_MS = 30 * 60_000L

    /** 16/2.5: once the person has started talking, a timer may end the talk only after this much quiet (a breath or a pause to think is 1 to 5 s). */
    const val TALK_QUIET_MS = 8_000L

    /** Large Win #2 (TASK-13): quiet patience during explicit Rant Mode (breaths, pacing, structured brain-dumps) up to [CEILING_MS]. */
    const val RANT_QUIET_MS = 10 * 60_000L

    /** 16/2.5: this many loud microphone chunks (about a second of speech) in the window mean the person has started talking, with or without a transcript. */
    const val STARTED_VOICE_CHUNKS = 16

    /** 16/2.5: the microphone heard at least this much speech in a talk: its audio is kept and a Capture is written even with no transcript. */
    const val HEARD_KEEP_SECONDS = 3

    /** 67/2: passive lock-screen captures outside Rant Mode cap at 45 seconds. */
    const val MAX_LOCK_SCREEN_CAPTURE_SECONDS = 45

    /** Times are platform-clock milliseconds; 0 means never heard. */
    fun speaking(nowMs: Long, lastVoiceAt: Long, lastUserTextAt: Long): Boolean =
        (lastVoiceAt > 0 && nowMs - lastVoiceAt < VOICE_RECENT_MS) || (lastUserTextAt > 0 && nowMs - lastUserTextAt < TEXT_RECENT_MS)

    /** 16/2.5: the person has started talking: any transcript, or [STARTED_VOICE_CHUNKS] loud chunks. */
    fun started(lastUserTextAt: Long, voiceChunks: Int): Boolean = lastUserTextAt > 0 || voiceChunks >= STARTED_VOICE_CHUNKS

    /** 16/2.5: the talk has run past [CEILING_MS]. */
    fun ceilingReached(nowMs: Long, talkStartedAt: Long): Boolean = talkStartedAt > 0 && nowMs - talkStartedAt > CEILING_MS

    /**
     * True when a timer may end the talk now. Before the person has started talking ([started]) it is today's rule: nobody is [speaking].
     * After, only [TALK_QUIET_MS] of quiet on the microphone and the transcript lets it end. The ceiling ends it whatever is heard.
     * [voiceChunks] counts the loud chunks since the window opened (0 when the caller has no count).
     */
    fun mayEnd(nowMs: Long, lastVoiceAt: Long, lastUserTextAt: Long, talkStartedAt: Long, voiceChunks: Int = 0, rantMode: Boolean = false): Boolean {
        if (ceilingReached(nowMs, talkStartedAt)) return true
        if (rantMode) {
            val last = maxOf(lastVoiceAt, lastUserTextAt, talkStartedAt)
            return nowMs - last >= RANT_QUIET_MS
        }
        if (!started(lastUserTextAt, voiceChunks)) return !speaking(nowMs, lastVoiceAt, lastUserTextAt)
        val last = maxOf(lastVoiceAt, lastUserTextAt)
        return nowMs - last >= TALK_QUIET_MS
    }

    /** 16/2.6: the longest a talk waits, in silence, for answers it asked for (a `consult_mind` that falls back across models can take 20 s or more). */
    const val ANSWER_WAIT_MS = 60_000L

    /**
     * 16/2.6: the talk is waiting for [pending] tool answers it asked for since [pendingSince], and has not waited [ANSWER_WAIT_MS] yet: no timer may end it for quiet,
     * because the person is quiet only because they are waiting for that answer. The ceiling still applies (the caller checks [mayEnd] after this).
     */
    fun waitingForAnswer(nowMs: Long, pending: Int, pendingSince: Long): Boolean =
        pending > 0 && pendingSince > 0 && nowMs - pendingSince < ANSWER_WAIT_MS

    /** 16/2.5: the first transcript of a window gives at least [replyWaitMs], but never shortens what is left of a longer window. */
    fun waitAfterFirstText(replyWaitMs: Long, windowLeftMs: Long): Long = maxOf(replyWaitMs, windowLeftMs)

    /**
     * True when user speech has been observed: either transcribed text ([userSpokeText]),
     * raw mic speech recorded after the mic opened (`lastVoiceAt > 0 && lastVoiceAt >= micOpenedAt`),
     * or more than [baseVoiceChunks] loud chunks.
     */
    fun hasUserSpeech(
        userSpokeText: Boolean,
        lastVoiceAt: Long,
        micOpenedAt: Long,
        voiceChunks: Int,
        baseVoiceChunks: Int = 0,
    ): Boolean =
        userSpokeText || (lastVoiceAt > 0 && lastVoiceAt >= micOpenedAt) || voiceChunks > baseVoiceChunks

    /**
     * True when a Jarvis-opened talk should expire after [maxWaitMs] with no user response since
     * [micOpenedAt]. Returns false while opening speech is still playing (`micOpenedAt <= 0L`),
     * while tools are pending, or whenever [hasUserSpeech] is true.
     */
    fun openedTalkExpired(
        nowMs: Long,
        micOpenedAt: Long,
        maxWaitMs: Long,
        userSpokeText: Boolean,
        lastVoiceAt: Long,
        voiceChunks: Int,
        toolsPending: Int,
    ): Boolean {
        if (micOpenedAt <= 0L) return false
        if (toolsPending > 0) return false
        if (hasUserSpeech(userSpokeText, lastVoiceAt, micOpenedAt, voiceChunks)) return false
        return nowMs - micOpenedAt >= maxWaitMs
    }

    /**
     * Extends the active reply wait on every user speech/text event without shortening a longer
     * window that already runs until [windowEndsAt].
     */
    fun extendedReplyWaitMs(nowMs: Long, windowEndsAt: Long, replyWaitMs: Long, rantMode: Boolean = false): Long =
        maxOf(if (rantMode) RANT_QUIET_MS else replyWaitMs, windowEndsAt - nowMs)

    /**
     * Keeps at least [listenMs] open when Gemini calls `stay_silent` (`heardUser && !addressed`)
     * so an older listen timeout does not cut off the talk mid-thought right after `turnComplete`.
     */
    fun staySilentExtendMs(nowMs: Long, windowEndsAt: Long, listenMs: Long): Long =
        maxOf(listenMs, windowEndsAt - nowMs)
}
