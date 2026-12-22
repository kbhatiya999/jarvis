package com.kbhatiya999.jarvis.core

/**
 * 108/1.4 The end-to-end wake test: Gemini is asked to run the routine, then the wake log is watched. Pure, so it is tested. A test passes only when the routine's notification
 * really reached Jarvis and woke it; the other answers say how far it got, so the person knows which part to fix.
 */
object WakeCheck {
    /** How long to wait for the routine to run, in milliseconds. */
    const val WAIT_MS = 45_000L

    enum class Verdict { WAITING, WOKE, ACTIVE_OFF, SKIPPED, NO_MATCH, NOTHING }

    /** What the log says about a test started at [startedAtMs], looked at at [nowMs]. Only attempts since the start count. */
    fun verdict(log: List<WakeAttempt>, startedAtMs: Long, nowMs: Long): Verdict {
        val since = log.filter { it.atMs >= startedAtMs }
        return when {
            since.any { it.outcome == WakeOutcome.WOKE } -> Verdict.WOKE
            since.any { it.outcome == WakeOutcome.ACTIVE_OFF } -> Verdict.ACTIVE_OFF
            since.any { it.outcome == WakeOutcome.SKIPPED } -> Verdict.SKIPPED
            nowMs - startedAtMs < WAIT_MS -> Verdict.WAITING
            since.any { it.outcome == WakeOutcome.NO_MATCH || it.outcome == WakeOutcome.NOT_GOOGLE } -> Verdict.NO_MATCH
            else -> Verdict.NOTHING
        }
    }

    /** One calm line for the page. */
    fun line(v: Verdict): String = when (v) {
        Verdict.WAITING -> "Waiting for the routine…"
        Verdict.WOKE -> "It woke Jarvis. Gemini and the routine work."
        Verdict.ACTIVE_OFF -> "The routine reached Jarvis, but Active mode was off. Turn it on and try again."
        Verdict.SKIPPED -> "The routine reached Jarvis, but Jarvis did not start listening."
        Verdict.NO_MATCH -> "Google sent a notification, but it did not say \"${RoutineTrigger.PHRASE}\"."
        Verdict.NOTHING -> "Nothing reached Jarvis. Gemini may not have run the routine."
    }
}
