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
                explicitAsk = true,
                answeredAtMs = null,
            ),
            ReminderAsk.Ask(
                id = "rask-2",
                words = "dentist Friday 5pm",
                dueMs = now + 6 * hour,
                createdMs = now,
                status = ReminderAsk.Status.REFUSED,
                explicitAsk = false,
                answeredAtMs = now + 5_000L,
            ),
        )
        assertEquals(asks, ReminderAsk.decode(ReminderAsk.encode(asks)))
        // Legacy 11-field line decodes with explicitAsk = true and answeredAtMs = null.
        val legacy = "rask-old\tgt-1\tf-1\tremind me milk\t\t\t1000\tpending\t\t\t0"
        val decodedLegacy = ReminderAsk.decode(legacy).single()
        assertTrue(decodedLegacy.explicitAsk)
        assertEquals(null, decodedLegacy.answeredAtMs)
    }

    @Test fun eligibleOffersExcludesAlreadySetRefusedAndTimedReminders() {
        val asks = listOf(
            ReminderAsk.Ask(id = "a1", keptItemId = "p1", words = "remind me dentist", dueMs = now + 2 * hour, createdMs = 100L),
            ReminderAsk.Ask(id = "a2", keptItemId = "p2", words = "remind me rent", dueMs = now + 3 * hour, createdMs = 200L),
            ReminderAsk.Ask(id = "a3", words = "remind me call mom", dueMs = now + 4 * hour, createdMs = 300L),
            ReminderAsk.Ask(id = "a4", words = "remind me buy milk", dueMs = now + 5 * hour, createdMs = 400L),
            ReminderAsk.Ask(id = "a5", words = "remind me pay water bill", dueMs = now + 6 * hour, createdMs = 500L),
            ReminderAsk.Ask(id = "a6", words = "dentist Friday 5pm", dueMs = now + 7 * hour, createdMs = 600L, explicitAsk = false),
        )
        val plans = listOf(
            ReminderAsk.ExistingPlanRef("p1", "remind me dentist", hasActiveOrScheduledReminder = true, refusedOrStopped = false, deletedOrNotDoing = false),
            ReminderAsk.ExistingPlanRef("p2", "remind me rent", hasActiveOrScheduledReminder = false, refusedOrStopped = true, deletedOrNotDoing = false, answeredAtMs = 250L),
        )
        val memory = listOf(
            ReminderAsk.ExistingMemoryRef("m1", "call mom", hasReminder = true, closedOrRefused = false),
        )
        val timed = listOf("buy milk")

        val offers = ReminderAsk.eligibleOffers(asks, plans, memory, timed, now, today)
        assertEquals(listOf("a5", "a6"), offers.ahead.map { it.id })
        assertTrue(offers.passed.isEmpty())
    }

    @Test fun blocker1ImplicitDatedAskIsStillOfferedAndNotClaimedExplicit() {
        val implicit = ReminderAsk.Ask(
            id = "imp-1",
            words = "dentist Friday 5pm",
            dueMs = now + 3 * hour,
            createdMs = now,
            explicitAsk = false,
        )
        assertFalse(implicit.explicitAsk)
        val offers = ReminderAsk.eligibleOffers(listOf(implicit), emptyList(), emptyList(), emptyList(), now, today)
        assertEquals(listOf("imp-1"), offers.ahead.map { it.id })
    }

    @Test fun blocker2CoversCoachOfferSuppressesAcrossAllStatuses() {
        val asks = listOf(
            ReminderAsk.Ask(id = "s", keptItemId = "k1", words = "dentist Friday 5pm", createdMs = 1_000L, status = ReminderAsk.Status.SET, answeredAtMs = 2_000L),
            ReminderAsk.Ask(id = "r", words = "pay water bill", createdMs = 1_000L, status = ReminderAsk.Status.REFUSED, answeredAtMs = 2_000L),
            ReminderAsk.Ask(id = "d", words = "call Sam tomorrow", createdMs = 1_000L, status = ReminderAsk.Status.DONE, answeredAtMs = 2_000L),
            ReminderAsk.Ask(id = "x", words = "renew passport", createdMs = 1_000L, status = ReminderAsk.Status.DROPPED, answeredAtMs = 2_000L),
        )
        assertTrue(ReminderAsk.coversCoachOffer(asks, "k1", null, "different title", 5_000L))
        assertTrue(ReminderAsk.coversCoachOffer(asks, "mem-1", "m1", "dentist Friday 5pm", 5_000L))
        assertTrue(ReminderAsk.coversCoachOffer(asks, "mem-2", "m2", "pay water bill", 1_500L))
        assertTrue(ReminderAsk.coversCoachOffer(asks, "mem-3", "m3", "call Sam tomorrow", 1_500L))
        assertTrue(ReminderAsk.coversCoachOffer(asks, "mem-4", "m4", "renew passport", 1_500L))
        // Unrelated memory item or much newer memory item after an old refusal is NOT suppressed.
        assertFalse(ReminderAsk.coversCoachOffer(asks, "mem-5", "m5", "book flight tickets", 1_500L))
        assertFalse(ReminderAsk.coversCoachOffer(asks, "mem-6", "m6", "pay water bill", 120_000L))
    }

    @Test fun blocker3OlderAnswerDoesNotSwallowNewAskWithSameWords() {
        val oldPlan = ReminderAsk.ExistingPlanRef(
            id = "p-old",
            words = "dentist Friday 5pm",
            hasActiveOrScheduledReminder = false,
            refusedOrStopped = true,
            deletedOrNotDoing = false,
            answeredAtMs = 200L,
        )
        val oldMem = ReminderAsk.ExistingMemoryRef(
            id = "m-old",
            title = "call mom",
            hasReminder = false,
            closedOrRefused = true,
            answeredAtMs = 200L,
        )
        val deletedPlan = ReminderAsk.ExistingPlanRef(
            id = "p-del",
            words = "buy glue",
            hasActiveOrScheduledReminder = false,
            refusedOrStopped = false,
            deletedOrNotDoing = true,
            answeredAtMs = 200L,
        )

        val newAskForPlan = ReminderAsk.Ask(id = "n1", keptItemId = "p-old", words = "dentist Friday 5pm", dueMs = now + 2 * hour, createdMs = 500L)
        val oldAskForPlan = ReminderAsk.Ask(id = "o1", keptItemId = "p-old", words = "dentist Friday 5pm", dueMs = now + 2 * hour, createdMs = 100L)
        val newAskForMem = ReminderAsk.Ask(id = "n2", words = "call mom", dueMs = now + 3 * hour, createdMs = 500L)
        val newAskForDeletedWords = ReminderAsk.Ask(id = "n3", keptItemId = "p-new", words = "buy glue", dueMs = now + 4 * hour, createdMs = 500L)
        val sameAskForDeleted = ReminderAsk.Ask(id = "o3", keptItemId = "p-del", words = "buy glue", dueMs = now + 4 * hour, createdMs = 500L)

        assertFalse(ReminderAsk.isSuppressedByExisting(newAskForPlan, listOf(oldPlan), emptyList()))
        assertTrue(ReminderAsk.isSuppressedByExisting(oldAskForPlan, listOf(oldPlan), emptyList()))
        assertFalse(ReminderAsk.isSuppressedByExisting(newAskForMem, emptyList(), listOf(oldMem)))
        assertFalse(ReminderAsk.isSuppressedByExisting(newAskForDeletedWords, listOf(deletedPlan), emptyList()))
        assertTrue(ReminderAsk.isSuppressedByExisting(sameAskForDeleted, listOf(deletedPlan), emptyList()))
    }

    @Test fun blocker4SplitsFutureArmErrorFromPassedReminders() {
        val futureErr = ReminderAsk.isFutureArmError(
            hasArmError = true,
            preNudgeAtMs = now + hour,
            dueMs = now + 2 * hour,
            preNudgeSent = false,
            preNudgeDismissed = false,
            remindersUndone = false,
            needsConfirm = false,
            answer = null,
            nowMs = now,
        )
        assertTrue(futureErr)
        assertFalse(
            ReminderAsk.isPassedCoachReminder(
                preNudgeAtMs = now + hour,
                preNudgeSent = false,
                preNudgeDismissed = false,
                remindersUndone = false,
                needsConfirm = false,
                answer = null,
                nowMs = now,
            ),
        )

        val pastErr = ReminderAsk.isFutureArmError(
            hasArmError = true,
            preNudgeAtMs = now - hour,
            dueMs = now - 30 * 60_000L,
            preNudgeSent = false,
            preNudgeDismissed = false,
            remindersUndone = false,
            needsConfirm = false,
            answer = null,
            nowMs = now,
        )
        assertFalse(pastErr)
        assertTrue(
            ReminderAsk.isPassedCoachReminder(
                preNudgeAtMs = now - hour,
                preNudgeSent = false,
                preNudgeDismissed = false,
                remindersUndone = false,
                needsConfirm = false,
                answer = null,
                nowMs = now,
            ),
        )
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

    @Test fun w72DisplayNameStripsLeadingRemindPrefixWithoutLosingWords() {
        assertEquals("the dentist Friday 5pm", ReminderAsk.displayName("remind me about the dentist Friday 5pm"))
        assertEquals("call mom", ReminderAsk.displayName("remind me to call mom"))
        assertEquals("rent", ReminderAsk.displayName("Please set a reminder for rent"))
        assertEquals("dentist Friday 5pm", ReminderAsk.displayName("dentist Friday 5pm"))
        assertEquals("remind me", ReminderAsk.displayName("remind me"))
        assertEquals(
            "Will ring: the dentist Friday 5pm, Sun 27 Dec, 5:00 PM (Once)",
            ReminderAsk.willRingLine("remind me about the dentist Friday 5pm", "Sun 27 Dec, 5:00 PM"),
        )
        val longMultiline = "remind me about booking the dentist appointment for next Friday afternoon\nbring the old scan and insurance card so the clinic can update the file"
        val strippedFull = ReminderAsk.stripRemindPrefix(longMultiline)
        assertTrue(strippedFull.startsWith("booking the dentist"))
        assertTrue(strippedFull.contains("\nbring the old scan"))
        assertTrue(strippedFull.length > 80)
        assertEquals("remind me", ReminderAsk.stripRemindPrefix("remind me"))
    }

    @Test fun w72HasActiveReminderExcludesArmErrorStoppedAndDone() {
        assertTrue(
            KeptPlan.hasActiveReminder(
                preNudgeAtMs = now + hour,
                preNudgeSent = false,
                remindersUndone = false,
                needsConfirm = false,
                answer = null,
                armError = null,
                nowMs = now,
            ),
        )
        assertFalse(
            KeptPlan.hasActiveReminder(
                preNudgeAtMs = now + hour,
                preNudgeSent = false,
                remindersUndone = false,
                needsConfirm = false,
                answer = null,
                armError = "Notifications are off.",
                nowMs = now,
            ),
        )
        assertFalse(
            KeptPlan.hasActiveReminder(
                preNudgeAtMs = now + hour,
                preNudgeSent = false,
                remindersUndone = true,
                needsConfirm = false,
                answer = null,
                armError = null,
                nowMs = now,
            ),
        )
        assertFalse(
            KeptPlan.hasActiveReminder(
                preNudgeAtMs = now + hour,
                preNudgeSent = false,
                remindersUndone = false,
                needsConfirm = false,
                answer = "yes",
                armError = null,
                nowMs = now,
            ),
        )
    }

    @Test fun w72MemorySaveNoticeAndNotNowRules() {
        assertEquals(
            "Your reminder is set. Jarvis can't tell if a note of it was saved to your memory.",
            ReminderAsk.memorySaveNotice(GeminiTalk.SaveStatus.CANNOT_CHECK, reminderSet = true),
        )
        assertEquals(
            "Jarvis can't tell if a note of this was saved to your memory.",
            ReminderAsk.memorySaveNotice(GeminiTalk.SaveStatus.CANNOT_CHECK, reminderSet = false),
        )
        assertEquals(
            "Your reminder is set. Jarvis couldn't save a note of this to your memory.",
            ReminderAsk.memorySaveNotice(GeminiTalk.SaveStatus.NOT_SAVED, reminderSet = true),
        )
        assertEquals(null, ReminderAsk.memorySaveNotice(GeminiTalk.SaveStatus.SAVED, reminderSet = true))

        // "Not now" returns once tomorrow, then stays quietly off home.
        assertTrue(ReminderAsk.showSaveNoticeToday("2026-12-25", null, 0, null))
        assertFalse(ReminderAsk.showSaveNoticeToday("2026-12-25", "2026-12-25", 1, null))
        assertTrue(ReminderAsk.showSaveNoticeToday("2026-12-26", "2026-12-25", 1, null))
        assertTrue(ReminderAsk.showSaveNoticeToday("2026-12-26", "2026-12-25", 1, "2026-12-26"))
        assertFalse(ReminderAsk.showSaveNoticeToday("2026-12-27", "2026-12-25", 1, "2026-12-26"))
        assertFalse(ReminderAsk.showSaveNoticeToday("2026-12-27", "2026-12-26", 2, null))
    }
}
