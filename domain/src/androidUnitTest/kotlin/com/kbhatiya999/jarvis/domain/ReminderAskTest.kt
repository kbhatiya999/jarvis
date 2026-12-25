package com.kbhatiya999.jarvis.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** W60/W57/W65 (145/40.109–40.111): Pure rules for [ReminderAsk]. */
class ReminderAskTest {
    private val hour = ReminderAsk.ONE_HOUR_MS
    private val now = 1_000_000_000L
    private val today = "2026-12-25"

    @Test fun encodeDecodeRoundTripsAllFields() {
        val asks = listOf(
            ReminderAsk.Ask(
                id = "rask-1",
                attemptId = "gt-abc",
                keptItemId = "faint-1",
                words = "remind me about\tthe dentist",
                dueMs = now + 4 * hour,
                dateLabel = "Fri 25 Dec, 5:00 PM",
                createdMs = now - 10_000L,
                status = ReminderAsk.Status.PENDING,
                snoozedDayIso = today,
                snoozeReturnAtMs = now + 3 * hour,
                snoozeReturned = false,
            ),
            ReminderAsk.Ask(
                id = "rask-2",
                words = "remind me to call Sam",
                dueMs = null,
                createdMs = now,
                status = ReminderAsk.Status.REFUSED,
            ),
        )
        assertEquals(asks, ReminderAsk.decode(ReminderAsk.encode(asks)))
    }

    @Test fun eligibleOffersExcludesAlreadySetRefusedAndTimedReminders() {
        val asks = listOf(
            ReminderAsk.Ask(id = "a1", keptItemId = "p1", words = "remind me dentist", dueMs = now + 2 * hour, createdMs = 1L),
            ReminderAsk.Ask(id = "a2", keptItemId = "p2", words = "remind me rent", dueMs = now + 3 * hour, createdMs = 2L),
            ReminderAsk.Ask(id = "a3", words = "remind me call mom", dueMs = now + 4 * hour, createdMs = 3L),
            ReminderAsk.Ask(id = "a4", words = "remind me buy milk", dueMs = now + 5 * hour, createdMs = 4L),
            ReminderAsk.Ask(id = "a5", words = "remind me pay water bill", dueMs = now + 6 * hour, createdMs = 5L),
        )
        val plans = listOf(
            ReminderAsk.ExistingPlanRef("p1", "remind me dentist", hasActiveOrScheduledReminder = true, refusedOrStopped = false, deletedOrNotDoing = false),
            ReminderAsk.ExistingPlanRef("p2", "remind me rent", hasActiveOrScheduledReminder = false, refusedOrStopped = true, deletedOrNotDoing = false),
        )
        val memory = listOf(
            ReminderAsk.ExistingMemoryRef("m1", "call mom", hasReminder = true, closedOrRefused = false),
        )
        val timed = listOf("buy milk")

        val offers = ReminderAsk.eligibleOffers(asks, plans, memory, timed, now, today)
        assertEquals(listOf("a5"), offers.ahead.map { it.id })
        assertTrue(offers.passed.isEmpty())
    }

    @Test fun eligibleOffersOrdersSoonestFirstAndKeepsUndatedAndPassed() {
        val asks = listOf(
            ReminderAsk.Ask(id = "later", words = "later ask", dueMs = now + 5 * hour, createdMs = 1L),
            ReminderAsk.Ask(id = "undated", words = "no time ask", dueMs = null, createdMs = 2L),
            ReminderAsk.Ask(id = "soon", words = "soon ask", dueMs = now + 2 * hour, createdMs = 3L),
            ReminderAsk.Ask(id = "past2", words = "past later", dueMs = now - hour, createdMs = 4L),
            ReminderAsk.Ask(id = "past1", words = "past earlier", dueMs = now - 2 * hour, createdMs = 5L),
        )
        val offers = ReminderAsk.eligibleOffers(asks, emptyList(), emptyList(), emptyList(), now, today)
        assertEquals(listOf("soon", "later", "undated"), offers.ahead.map { it.id })
        assertEquals(listOf("past1", "past2"), offers.passed.map { it.id })
    }

    @Test fun notNowNeverHidesPastTimeAndReturnsOnceAnHourBefore() {
        val past = ReminderAsk.Ask(id = "p", words = "dentist", dueMs = now - 1_000L, createdMs = 1L)
        assertFalse(ReminderAsk.canSnoozeNow(past, now))
        assertFalse(ReminderAsk.isSnoozedNow(past.copy(snoozedDayIso = today, snoozeReturnAtMs = now + hour), now, today))

        val underHour = ReminderAsk.Ask(id = "u", words = "dentist", dueMs = now + 30 * 60_000L, createdMs = 1L)
        assertFalse(ReminderAsk.canSnoozeNow(underHour, now))

        val ahead = ReminderAsk.Ask(id = "a", words = "dentist", dueMs = now + 4 * hour, createdMs = 1L)
        assertTrue(ReminderAsk.canSnoozeNow(ahead, now))
        val snoozed = ReminderAsk.snooze(ahead, now, today)
        assertEquals(ahead.dueMs!! - hour, snoozed.snoozeReturnAtMs)
        assertTrue(ReminderAsk.isSnoozedNow(snoozed, now + hour, today))
        assertFalse(ReminderAsk.isSnoozedNow(snoozed, ahead.dueMs!! - hour, today))

        val (settled, dirty) = ReminderAsk.settleReturns(listOf(snoozed), ahead.dueMs!! - hour)
        assertTrue(dirty)
        assertTrue(settled.single().snoozeReturned)
        assertFalse(ReminderAsk.canSnoozeNow(settled.single(), ahead.dueMs!! - hour))
    }
}
