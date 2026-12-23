package com.kbhatiya999.jarvis.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T31: Tests the single pure stalled-project rule in [HardRules.isProjectStalled]. */
class StalledProjectRuleTest {
    @Test fun stalledOnlyWhenAllThreeAreAbsent() {
        assertTrue(
            HardRules.isProjectStalled(
                hasOpenChildTaskOrRoutine = false,
                hasWaitingFor = false,
                hasUpcomingCalendarEntry = false,
            ),
        )
        assertTrue(HardRules.isProjectStalled(hasOpenChildTaskOrRoutine = false))
    }

    @Test fun notStalledWhenAnyOneIsPresent() {
        val cases = listOf(
            Triple(true, false, false),
            Triple(false, true, false),
            Triple(false, false, true),
            Triple(true, true, false),
            Triple(true, false, true),
            Triple(false, true, true),
            Triple(true, true, true),
        )
        for ((hasNext, hasWaiting, hasDate) in cases) {
            assertFalse(
                HardRules.isProjectStalled(
                    hasOpenChildTaskOrRoutine = hasNext,
                    hasWaitingFor = hasWaiting,
                    hasUpcomingCalendarEntry = hasDate,
                ),
                "expected not stalled for next=$hasNext waiting=$hasWaiting date=$hasDate",
            )
        }
    }

    @Test fun reasonMatchesRequirements() {
        assertEquals("No next action, waiting, or date", HardRules.STALLED_REASON)
    }
}
