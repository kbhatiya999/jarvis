package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 108/1.4 The end-to-end wake test's verdicts. */
class WakeCheckTest {
    private val start = 1_000_000L
    private fun at(offset: Long, o: WakeOutcome) = WakeAttempt(start + offset, "com.google.android.apps.chromecast.app", o)

    @Test fun aWakeAfterTheStartPasses() {
        assertEquals(WakeCheck.Verdict.WOKE, WakeCheck.verdict(listOf(at(5_000, WakeOutcome.WOKE)), start, start + 6_000))
    }

    @Test fun anOlderWakeDoesNotCount() {
        assertEquals(WakeCheck.Verdict.WAITING, WakeCheck.verdict(listOf(WakeAttempt(start - 1, "x", WakeOutcome.WOKE)), start, start + 1_000))
    }

    @Test fun waitsUntilTheTimeoutBeforeSayingNothingCame() {
        assertEquals(WakeCheck.Verdict.WAITING, WakeCheck.verdict(emptyList(), start, start + WakeCheck.WAIT_MS - 1))
        assertEquals(WakeCheck.Verdict.NOTHING, WakeCheck.verdict(emptyList(), start, start + WakeCheck.WAIT_MS))
    }

    @Test fun aNotificationThatDidNotMatchIsSaidSoOnlyAtTheEnd() {
        val log = listOf(at(2_000, WakeOutcome.NO_MATCH))
        assertEquals(WakeCheck.Verdict.WAITING, WakeCheck.verdict(log, start, start + 10_000))
        assertEquals(WakeCheck.Verdict.NO_MATCH, WakeCheck.verdict(log, start, start + WakeCheck.WAIT_MS))
    }

    @Test fun reachedButNotWokenSaysWhy() {
        assertEquals(WakeCheck.Verdict.ACTIVE_OFF, WakeCheck.verdict(listOf(at(1_000, WakeOutcome.ACTIVE_OFF)), start, start + 2_000))
        assertEquals(WakeCheck.Verdict.SKIPPED, WakeCheck.verdict(listOf(at(1_000, WakeOutcome.SKIPPED)), start, start + 2_000))
    }

    @Test fun aWakeBeatsAnEarlierMismatch() {
        assertEquals(WakeCheck.Verdict.WOKE, WakeCheck.verdict(listOf(at(1_000, WakeOutcome.NO_MATCH), at(9_000, WakeOutcome.WOKE)), start, start + 10_000))
    }

    @Test fun everyVerdictHasACalmLine() {
        for (v in WakeCheck.Verdict.entries) assertTrue(WakeCheck.line(v).isNotBlank() && "fail" !in WakeCheck.line(v).lowercase(), v.name)
    }
}
