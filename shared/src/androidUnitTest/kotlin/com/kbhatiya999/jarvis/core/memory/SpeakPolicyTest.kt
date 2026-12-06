package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Candidate
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Decision
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 30/3.1 The speak policy gate as a table: candidates against states, the ledger and the budget. Nothing here touches a model, a store or a clock: the gate is a pure function, which is what lets
 * a refused wake cost nothing.
 */
class SpeakPolicyTest {
    private val day = 1_800_000_000_000L / 86_400_000L * 86_400_000L // a UTC midnight
    private val now = day + 10 * 3_600_000L
    private val budget = SpeakPolicy.Budget()
    private val state = SpeakPolicy.State(dayStartMs = day, hour = 10)

    private fun step(id: String, urgency: Int, due: Long = now - 60_000, origin: Origin = Origin.STEP) = Candidate(id, origin, urgency, due, id)
    private fun decide(c: Candidate, s: SpeakPolicy.State = state, ledger: Ledger = Ledger.EMPTY, b: SpeakPolicy.Budget = budget) = SpeakPolicy.decide(c, s, ledger, b, now)
    private fun raised(c: Candidate, at: Long = now - 30 * 60_000, reaction: Reaction = Reaction.PENDING, channel: Channel = Channel.VOICE) = Ledger.row(c, at, at, channel, reaction)

    /** One row of the table: what comes in, in which state, and what the gate says. */
    private class Case(val name: String, val c: Candidate, val expect: Class<out Decision>, val s: SpeakPolicy.State? = null, val ledger: Ledger = Ledger.EMPTY, val b: SpeakPolicy.Budget? = null)

    @Test fun theTableOfCandidatesAndStates() {
        val urgent = step("w-urgent", 3)
        val hard = step("w-hard", 2)
        val soft = step("w-soft", 1)
        val none = step("w-none", 0)
        val talked = Ledger(listOf(raised(hard, at = now - 30 * 60_000)))
        val answered = Ledger(listOf(raised(hard, at = now - 3 * 3_600_000, reaction = Reaction.ANSWERED)))
        val spentSix = Ledger((1..6).map { n -> raised(step("other$n", 2, due = now - n * 60_000L), at = now - n * 600_000L).copy(batch = now - n * 600_000L) })
        val cannotSpeak = state.copy(canSpeak = false, whyNot = "the phone is locked")
        val quiet = state.copy(limits = SpeakPolicy.Limits(quietHoursNow = true))
        val cases = listOf(
            Case("a hard deadline in its lead is spoken", hard, Decision.Speak::class.java),
            Case("a hard deadline due today is spoken", urgent, Decision.Speak::class.java),
            Case("a soft deadline waits for the digest", soft, Decision.Digest::class.java),
            Case("an item with no deadline waits for the digest", none, Decision.Digest::class.java),
            Case("the same, when everything may speak (the old behaviour)", none, Decision.Speak::class.java, b = budget.copy(voiceFromUrgency = 0)),
            Case("a soft deadline may speak when the threshold is 1", soft, Decision.Speak::class.java, b = budget.copy(voiceFromUrgency = 1)),
            Case("only a deadline due today speaks when the threshold is 3", hard, Decision.Digest::class.java, b = budget.copy(voiceFromUrgency = 3)),
            Case("an urgent thing the phone cannot speak is a quiet notification", hard, Decision.Notify::class.java, cannotSpeak),
            Case("an item with no deadline the phone cannot speak is still only a digest", none, Decision.Digest::class.java, cannotSpeak),
            Case("quiet hours: a talk is not raised now (the planner brings it back)", hard, Decision.Drop::class.java, quiet),
            Case("a request for quiet holds it", hard, Decision.Drop::class.java, state.copy(limits = SpeakPolicy.Limits(quietUntilMs = now + 1))),
            Case("speaking up off holds it", hard, Decision.Drop::class.java, state.copy(limits = SpeakPolicy.Limits(enabled = false))),
            Case("the daily cap of talks holds it", hard, Decision.Drop::class.java, state.copy(limits = SpeakPolicy.Limits(dailyCap = 4, spokenToday = 4))),
            Case("the wait between talks holds it", hard, Decision.Drop::class.java, state.copy(limits = SpeakPolicy.Limits(gapMs = 3_600_000, lastSpokeAt = now - 60_000))),
            Case("the free model pause holds it", hard, Decision.Drop::class.java, state.copy(limits = SpeakPolicy.Limits(quotaUntilMs = now + 1))),
            Case("raised and not answered: not again inside the cooldown", hard, Decision.Drop::class.java, ledger = talked),
            Case("raised and answered long ago, a step at a new time is raised", step("w-hard", 2, due = now + 300_000), Decision.Speak::class.java, ledger = answered),
            Case("the very same step (item and minute) is never raised twice", hard.copy(dueMs = hard.dueMs), Decision.Drop::class.java, ledger = Ledger(listOf(raised(hard, reaction = Reaction.ANSWERED)))),
            Case("the day's budget is spent: the next goes to the digest", hard, Decision.Digest::class.java, ledger = spentSix),
            Case("a deadline due today may use the reserve", urgent, Decision.Speak::class.java, ledger = spentSix),
            Case("a look around does not run in the night window", Candidate("look:floor", Origin.LOOK), Decision.Drop::class.java, state.copy(hour = 3, night = true), b = budget.copy(voiceFromUrgency = 0)),
            Case("a plain look with nothing urgent has nothing to say", Candidate("look:floor", Origin.LOOK), Decision.Drop::class.java),
            Case("the first look of the day is a rhythm the person switched on: it speaks", Candidate("look:morning", Origin.RHYTHM), Decision.Speak::class.java),
            Case("the same talk again is only checked against the holds", Candidate("w-hard", Origin.RETRY), Decision.Speak::class.java, ledger = talked),
            Case("a retry in quiet hours waits", Candidate("w-hard", Origin.RETRY), Decision.Drop::class.java, quiet),
            Case("changes ready is a quiet notice", Candidate("changes-ready", Origin.CHANGES_READY), Decision.Notify::class.java),
            Case("changes ready in quiet hours goes to the digest", Candidate("changes-ready", Origin.CHANGES_READY), Decision.Digest::class.java, quiet),
            Case("changes ready twice in an hour: the second is kept", Candidate("changes-ready", Origin.CHANGES_READY), Decision.Digest::class.java, ledger = Ledger(listOf(raised(Candidate("changes-ready", Origin.CHANGES_READY), at = now - 600_000, channel = Channel.NOTIFY, reaction = Reaction.NONE)))),
            Case("changes ready with the budget spent goes to the digest", Candidate("changes-ready", Origin.CHANGES_READY), Decision.Digest::class.java, ledger = spentSix),
            Case("the person's own timer is never refused", Candidate("t", Origin.TIMER), Decision.Speak::class.java, quiet, spentSix),
            Case("a late answer is a notification, whatever the budget", Candidate("late-result", Origin.LATE_RESULT), Decision.Notify::class.java, ledger = spentSix),
            Case("a deeper answer promised to the person is spoken when it can be", Candidate("answer-ready", Origin.ANSWER_READY), Decision.Speak::class.java, quiet),
            Case("and notified when it cannot", Candidate("answer-ready", Origin.ANSWER_READY), Decision.Notify::class.java, cannotSpeak),
            Case("Open Gemini is a consequence of the person's hand-off: posted while it is under way", Candidate("open-gemini", Origin.OPEN_GEMINI), Decision.Notify::class.java, quiet.copy(handOffUnderWay = true), spentSix),
            Case("30/4.3 Open Gemini with no hand-off of the person's under way joins the Gemini card", Candidate("open-gemini", Origin.OPEN_GEMINI), Decision.Digest::class.java),
            Case("30/4.3 a helper notice with none under way joins the card too", Candidate("helper-notice", Origin.HELPER_NOTICE), Decision.Digest::class.java),
            Case("30/4.3 and is posted while one is", Candidate("helper-notice", Origin.HELPER_NOTICE), Decision.Notify::class.java, state.copy(handOffUnderWay = true)),
        )
        for (k in cases) {
            val d = decide(k.c, k.s ?: state, k.ledger, k.b ?: budget)
            assertIs<Decision>(d)
            assertEquals(k.expect, d::class.java, "${k.name}: got ${d::class.simpleName} (${d.reason})")
            assertTrue(d.reason.isNotBlank(), "${k.name}: every decision says why")
        }
    }

    @Test fun aDeadlineFoundByALookIsNotRaisedAgainTodayUnlessSomethingChanged() {
        val d = Candidate("w-d", Origin.DEADLINE, 2, now + 2 * 86_400_000L, "the milestone")
        assertIs<Decision.Speak>(decide(d))
        val answered = Ledger(listOf(raised(d, at = now - 3_600_000, reaction = Reaction.ANSWERED)))
        assertIs<Decision.Drop>(decide(d, ledger = answered), "raised and answered this morning, nothing changed")
        assertIs<Decision.Speak>(decide(d.copy(urgency = 3), ledger = answered), "it became more urgent")
        assertIs<Decision.Speak>(decide(d.copy(dueMs = d.dueMs!! - 86_400_000L), ledger = answered), "its time moved")
        val yesterday = Ledger(listOf(raised(d, at = day - 3_600_000, reaction = Reaction.ANSWERED)))
        assertIs<Decision.Speak>(decide(d, ledger = yesterday), "a new day")
        val digested = Ledger(listOf(raised(d, at = now - 7_200_000, reaction = Reaction.NONE, channel = Channel.DIGEST)))
        assertIs<Decision.Drop>(decide(d, ledger = digested), "kept for the digest already, nothing changed")
        val ignored = Ledger(listOf(raised(d, at = now - 2 * 3_600_000, reaction = Reaction.IGNORED)))
        assertIs<Decision.Speak>(decide(d, ledger = ignored), "an ignored one is the back-off's business, and an hour was enough")
    }

    @Test fun theHoldsAreTheOldMustStayQuietWithTheSameWords() {
        fun hold(l: SpeakPolicy.Limits, kind: SpeakPolicy.Kind = SpeakPolicy.Kind.ITEM) = SpeakPolicy.hold(l, now, kind) { "at $it" }
        assertEquals(null, hold(SpeakPolicy.Limits()))
        assertEquals("speaking up on its own is off", hold(SpeakPolicy.Limits(enabled = false)))
        assertTrue(hold(SpeakPolicy.Limits(quietUntilMs = now + 5))!!.startsWith("you asked for quiet until"))
        assertEquals("quiet hours", hold(SpeakPolicy.Limits(quietHoursNow = true)))
        assertEquals("today's 8 talks are done", hold(SpeakPolicy.Limits(dailyCap = 8, spokenToday = 8)))
        assertEquals("it spoke up 10 min ago and the last talks were ignored", hold(SpeakPolicy.Limits(gapMs = 3_600_000, lastSpokeAt = now - 600_000, ignoredInARow = 2)))
        assertEquals("the free model limit is used up for now", hold(SpeakPolicy.Limits(quotaUntilMs = now + 1)))
        // a notice is not a talk: only the person's quiet holds it; the person's own timer and what they asked for are never held
        assertEquals(null, hold(SpeakPolicy.Limits(enabled = false, dailyCap = 1, spokenToday = 1, quotaUntilMs = now + 1), SpeakPolicy.Kind.NOTICE))
        assertEquals("quiet hours", hold(SpeakPolicy.Limits(quietHoursNow = true), SpeakPolicy.Kind.NOTICE))
        assertEquals(null, hold(SpeakPolicy.Limits(quietHoursNow = true, quietUntilMs = now + 5), SpeakPolicy.Kind.PERSON))
        assertEquals(null, hold(SpeakPolicy.Limits(quietHoursNow = true), SpeakPolicy.Kind.REPLY))
    }

    @Test fun theLadderIsTheOnePlaceTheStateChoosesAChannel() {
        val hard = step("w", 2)
        assertEquals(listOf(Channel.VOICE, Channel.NOTIFY, Channel.DIGEST), SpeakPolicy.ladder(hard, state, budget))
        assertEquals(listOf(Channel.NOTIFY, Channel.DIGEST), SpeakPolicy.ladder(hard, state.copy(canSpeak = false), budget))
        assertEquals(listOf(Channel.DIGEST), SpeakPolicy.ladder(step("w", 0), state, budget))
        assertEquals(listOf(Channel.NOTIFY, Channel.DIGEST), SpeakPolicy.ladder(Candidate("changes-ready", Origin.CHANGES_READY), state, budget), "a notice never speaks")
    }

    @Test fun noBudgetMeansNoCountingButTheOtherRulesStay() {
        val spent = Ledger((1..30).map { n -> raised(step("o$n", 2, due = now - n * 60_000L), at = now - n * 60_000L) })
        assertIs<Decision.Speak>(decide(step("w", 2), ledger = spent, b = budget.copy(perDay = 0)))
        assertIs<Decision.Digest>(decide(step("w", 1), ledger = spent, b = budget.copy(perDay = 0)))
    }

    @Test fun refusedThingsKeepTheirReasonForTheLog() {
        val d = decide(step("w-x", 2), ledger = Ledger(listOf(raised(step("w-x", 2)))))
        assertTrue("not again for" in d.reason && "min" in d.reason, d.reason)
        val b = decide(step("w-y", 2), ledger = Ledger((1..6).map { n -> raised(step("o$n", 2, due = now - n * 60_000L), at = now - n * 600_000L).copy(batch = n.toLong()) }))
        assertTrue("budget of 6" in b.reason, b.reason)
    }

    /** 42/1.2 Rhythm beats (morning/evening) are exempt from gapMs cooldown, quotaUntilMs, and item budget, while still obeying quietUntil, quietHours, enabled, and dailyCap. */
    @Test fun rhythmBeatsAreExemptFromCooldownQuotaAndBudgetButObeyQuietAndCap() {
        val morning = Candidate("look:morning", Origin.RHYTHM, title = "the first look of the day")
        val spentSix = Ledger((1..6).map { n -> raised(step("other$n", 2, due = now - n * 60_000L), at = now - n * 600_000L).copy(batch = n.toLong()) })
        val cooldownAndQuota = state.copy(limits = SpeakPolicy.Limits(gapMs = 3_600_000L, lastSpokeAt = now - 60_000L, quotaUntilMs = now + 3_600_000L))
        assertIs<Decision.Speak>(decide(morning, cooldownAndQuota, spentSix), "exempt from gapMs, quotaUntilMs, and budget.perDay")
        assertEquals(null, SpeakPolicy.hold(cooldownAndQuota.limits, now, SpeakPolicy.Kind.RHYTHM) { "at $it" })
        assertIs<Decision.Drop>(decide(morning, state.copy(limits = SpeakPolicy.Limits(quietHoursNow = true))))
        assertIs<Decision.Drop>(decide(morning, state.copy(limits = SpeakPolicy.Limits(quietUntilMs = now + 1))))
        assertIs<Decision.Drop>(decide(morning, state.copy(limits = SpeakPolicy.Limits(enabled = false))))
        assertIs<Decision.Drop>(decide(morning, state.copy(limits = SpeakPolicy.Limits(dailyCap = 4, spokenToday = 4))))
    }
}
