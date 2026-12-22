package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReminderFollowUpTest {
    private val now = 1_000_000L
    private val min = 60_000L
    private fun next(reply: ReminderFollowUp.Reply, left: Int, every: Long = 30 * min, shift: (Long) -> Long = { it }) =
        ReminderFollowUp.afterAnswer(reply, now, 45 * min, every, left, shift)

    @Test fun subjectlessAndRepeatRangeChecks() {
        for (bare in listOf("remind me in 5 minutes", "Reminder at 6", "remind me later", "at 6:30 pm", "remind me")) assertTrue(ReminderFollowUp.subjectless(bare), bare)
        for (ok in listOf("call Mom", "remind me to test in 2 minutes", "take the medicine at 8", "Remind me about the dentist")) assertFalse(ReminderFollowUp.subjectless(ok), ok)
        assertEquals(ReminderFollowUp.DEFAULT_REPEAT_GAP_MIN to ReminderFollowUp.DEFAULT_REPEATS, ReminderFollowUp.repeatOf(null, null))
        assertEquals(30 to 8, ReminderFollowUp.repeatOf("30", "20"))
        assertEquals(5 to 0, ReminderFollowUp.repeatOf("1", "0"))
    }

    @Test fun followUpTransitionsAndQuietHours() {
        assertEquals(ReminderFollowUp.Next(false, null, 0, false), next(ReminderFollowUp.Reply.DONE, 5))
        assertEquals(ReminderFollowUp.Next(true, now + 45 * min, 5, false), next(ReminderFollowUp.Reply.WORKING, 5))
        assertEquals(ReminderFollowUp.Next(true, now + 30 * min, 1, false), next(ReminderFollowUp.Reply.UNANSWERED, 2))
        assertEquals(ReminderFollowUp.Next(false, null, 0, true), next(ReminderFollowUp.Reply.UNANSWERED, 0))
        assertEquals(ReminderFollowUp.Next(false, null, 0, false), next(ReminderFollowUp.Reply.UNANSWERED, 0, every = 0L))
        val morning = 8 * 3_600_000L
        assertEquals(morning, next(ReminderFollowUp.Reply.WORKING, 0, shift = { morning }).atMs)
        assertEquals(morning, next(ReminderFollowUp.Reply.UNANSWERED, 1, shift = { morning }).atMs)
    }
}
