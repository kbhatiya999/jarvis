package com.kbhatiya999.jarvis.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 145/40.117 Unit tests for [QuietHoursRule]. */
class QuietHoursRuleTest {
    @Test fun pickedTimeNoteOnlyShowsInsideQuietHoursAndAddsDndWhenOn() {
        assertNull(QuietHoursRule.pickedTimeNote(inQuietHours = false, dndOn = false))
        assertNull(QuietHoursRule.pickedTimeNote(inQuietHours = false, dndOn = true))
        assertEquals(
            "That's in your quiet hours. It will still ring.",
            QuietHoursRule.pickedTimeNote(inQuietHours = true, dndOn = false),
        )
        assertEquals(
            "That's in your quiet hours. It will still ring. Do Not Disturb may silence it.",
            QuietHoursRule.pickedTimeNote(inQuietHours = true, dndOn = true),
        )
    }

    @Test fun approvalKeyChangesWhenTimeChanges() {
        val k1 = QuietHoursRule.approvalKey("cal:apt-1", 1_700_000_000_000L)
        val k2 = QuietHoursRule.approvalKey("cal:apt-1", 1_700_003_600_000L)
        assertNotEquals(k1, k2)
        assertEquals(k1, QuietHoursRule.approvalKey("cal:apt-1", 1_700_000_000_000L))
    }

    @Test fun askPromptTitleAndRingItActionMatchSpec() {
        assertEquals(
            "Dentist is in your quiet hours. Should it ring?",
            QuietHoursRule.askPromptTitle("Dentist"),
        )
        assertEquals("Ring it", QuietHoursRule.RING_IT_ACTION)
    }

    @Test fun shouldWarnNowHandlesLateAndAlreadyHandledCases() {
        val now = 1_000L
        assertTrue(QuietHoursRule.shouldWarnNow(now, itemAtMs = 5_000L, warnAtMs = 1_000L, alreadyWarned = false, alreadyApproved = false))
        assertTrue(QuietHoursRule.shouldWarnNow(now, itemAtMs = 5_000L, warnAtMs = 500L, alreadyWarned = false, alreadyApproved = false))
        assertFalse(QuietHoursRule.shouldWarnNow(now, itemAtMs = 5_000L, warnAtMs = 2_000L, alreadyWarned = false, alreadyApproved = false))
        assertFalse(QuietHoursRule.shouldWarnNow(now, itemAtMs = 5_000L, warnAtMs = 500L, alreadyWarned = true, alreadyApproved = false))
        assertFalse(QuietHoursRule.shouldWarnNow(now, itemAtMs = 5_000L, warnAtMs = 500L, alreadyWarned = false, alreadyApproved = true))
        assertFalse(QuietHoursRule.shouldWarnNow(now, itemAtMs = 900L, warnAtMs = 500L, alreadyWarned = false, alreadyApproved = false))
    }

    @Test fun memoryAlarmDeliveryIsSilentInQuietHoursWithoutApproval() {
        assertEquals(QuietHoursRule.MemoryAlarmDelivery.NORMAL, QuietHoursRule.memoryAlarmDelivery(false, false))
        assertEquals(QuietHoursRule.MemoryAlarmDelivery.NORMAL, QuietHoursRule.memoryAlarmDelivery(false, true))
        assertEquals(QuietHoursRule.MemoryAlarmDelivery.SILENT_ONLY, QuietHoursRule.memoryAlarmDelivery(true, false))
        assertEquals(QuietHoursRule.MemoryAlarmDelivery.NORMAL, QuietHoursRule.memoryAlarmDelivery(true, true))
    }
}
