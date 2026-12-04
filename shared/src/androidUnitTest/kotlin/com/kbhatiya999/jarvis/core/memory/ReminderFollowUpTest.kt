package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 14/5: a reminder says what it is for; "working on it" marks the raised step done and plans one more; a reminder may repeat until it is answered or the repeats are spent. */
class ReminderFollowUpTest {
    @Test fun aReminderWithOnlyATimeHasNoSubject() {
        for (bare in listOf("remind me in 5 minutes", "Reminder at 6", "remind me later", "in half an hour", "remind me again tomorrow morning", "at 6:30 pm", "remind me")) assertTrue(ReminderFollowUp.subjectless(bare), bare)
        for (ok in listOf("call Mom", "remind me to test in 2 minutes", "take the medicine at 8", "the market", "submit the form", "Remind me about the dentist")) assertFalse(ReminderFollowUp.subjectless(ok), ok)
    }

    private val now = 1_000_000L
    private val min = 60_000L
    private fun next(reply: ReminderFollowUp.Reply, left: Int, every: Long = 30 * min, shift: (Long) -> Long = { it }) = ReminderFollowUp.afterAnswer(reply, now, 45 * min, every, left, shift)

    @Test fun doneStopsItAndWorkingOnItPlansOneMoreWithoutUsingARepeat() {
        assertEquals(ReminderFollowUp.Next(false, null, 0, false), next(ReminderFollowUp.Reply.DONE, 5))
        assertEquals(ReminderFollowUp.Next(true, now + 45 * min, 5, false), next(ReminderFollowUp.Reply.WORKING, 5), "the gap restarts, the repeats are untouched")
    }

    @Test fun anUnansweredRepeatingReminderComesBackUntilNoneIsLeftAndThenSaysItRests() {
        assertEquals(ReminderFollowUp.Next(true, now + 30 * min, 1, false), next(ReminderFollowUp.Reply.UNANSWERED, 2))
        assertEquals(ReminderFollowUp.Next(true, now + 30 * min, 0, false), next(ReminderFollowUp.Reply.UNANSWERED, 1))
        assertEquals(ReminderFollowUp.Next(false, null, 0, true), next(ReminderFollowUp.Reply.UNANSWERED, 0), "spent: it stays on Today, and that is said once")
        assertEquals(ReminderFollowUp.Next(false, null, 0, false), next(ReminderFollowUp.Reply.UNANSWERED, 0, every = 0L), "a reminder that never repeated says nothing")
    }

    @Test fun theNextRaiseNeverFallsInQuietHours() {
        val morning = 8 * 3_600_000L
        assertEquals(morning, next(ReminderFollowUp.Reply.WORKING, 0, shift = { morning }).atMs)
        assertEquals(morning, next(ReminderFollowUp.Reply.UNANSWERED, 1, shift = { morning }).atMs)
    }

    @Test fun theRepeatTheModelAsksForIsKeptInRangeAndDefaultsToOneMoreTime() {
        assertEquals(ReminderFollowUp.DEFAULT_REPEAT_GAP_MIN to ReminderFollowUp.DEFAULT_REPEATS, ReminderFollowUp.repeatOf(null, null))
        assertEquals(30 to 8, ReminderFollowUp.repeatOf("30", "20"), "at most 8 more")
        assertEquals(5 to 0, ReminderFollowUp.repeatOf("1", "0"), "at least every 5 minutes; 0 means it does not repeat")
        assertEquals(ReminderFollowUp.DEFAULT_REPEAT_GAP_MIN to 3, ReminderFollowUp.repeatOf("soon", "3"))
    }
}
