package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Candidate
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Decision
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 30/4.2 Ignored does not mean dropped: an urgent item climbs by code. The sequences below run the real gate and ledger one raise at a time, each ignored: voice at the next waking slot after the cooldown, then a
 * quiet notification, then a card on Today; an answer ends it; below urgency 2 the digest after one ignored raise; and a passed hard deadline is asked about once.
 */
class ClimbTest {
    private val hour = 3_600_000L
    private val day = 1_800_000_000_000L / 86_400_000L * 86_400_000L
    private val t0 = day + 9 * hour
    private val inUse = SpeakPolicy.State(dayStartMs = day, hour = 9, inUse = true)
    private val budget = SpeakPolicy.Budget(perDay = 0)
    // T16 (145/12.1, BEHAVIOR_SPEC §3): use a non-protected title ("tax" is a bill word and never backs off or hits the budget).
    private fun item(urgency: Int = 2, id: String = "slides") = Candidate(id, Origin.DEADLINE, urgency, day + 18 * hour, "Finish the slides")

    private var ledger = Ledger.EMPTY
    private fun decide(c: Candidate, at: Long, s: SpeakPolicy.State = inUse, b: SpeakPolicy.Budget = budget): Decision = SpeakPolicy.decide(c, s.copy(dayStartMs = day), ledger, b, at)

    /** The gate admitted it and the person ignored it: a row with the channel the decision chose. */
    private fun ignored(c: Candidate, at: Long, d: Decision) { ledger = ledger.with(listOf(Ledger.row(c, at, at, d.channel!!, Reaction.IGNORED))) }

    @Test fun anIgnoredUrgentItemClimbsFromVoiceToAQuietNotificationToACard() {
        val c = item()
        // 1. the first raise is the best channel there is: a voice
        val first = decide(c, t0); assertIs<Decision.Speak>(first); ignored(c, t0, first)
        assertEquals(Climb.Rung.NEXT_SLOT, Climb.rung(ledger.strikes("slides"), 2))
        // inside the cooldown (1 h) nothing happens, and the planner is told when it ends
        assertIs<Decision.Drop>(decide(c, t0 + 30 * 60_000L)); assertEquals(t0 + hour, ledger.cooldownEnd("slides"))
        // 2. the next waking slot after the cooldown: a voice again
        val second = decide(c, t0 + hour + 60_000L); assertIs<Decision.Speak>(second); ignored(c, t0 + hour + 60_000L, second)
        assertEquals(Climb.Rung.QUIET_NOTE, Climb.rung(ledger.strikes("slides"), 2))
        assertIs<Decision.Drop>(decide(c, t0 + 2 * hour)); // the cooldown is 2 h now
        // 3. then a quiet notification, even though the phone is in use and could be spoken to
        val third = decide(c, t0 + 3 * hour + 120_000L); assertIs<Decision.Notify>(third); assertTrue("quiet notification" in third.reason, third.reason); ignored(c, t0 + 3 * hour + 120_000L, third)
        assertEquals(3, ledger.strikes("slides"))
        // 4. then a card: no more interruptions
        val later = t0 + 3 * hour + 120_000L + 4 * hour + 60_000L
        val fourth = decide(c, later); assertIs<Decision.Digest>(fourth); assertTrue("card" in fourth.reason, fourth.reason)
        assertEquals(Channel.DIGEST, fourth.channel)
        val cards = Climb.cards(ledger, null, later)
        assertEquals(listOf("slides"), cards.map { it.id }); assertEquals(3, cards.single().strikes)
        assertEquals("raised 3 times with no answer", cards.single().line { "x" }.substringAfter(" · ", cards.single().line { "x" }))
    }

    @Test fun theClimbStaysInsideTheBudget() {
        val c = item()
        val first = decide(c, t0); ignored(c, t0, first)
        // the day's budget is spent by other things: the second raise is not made, it waits in the digest
        val spent = (1..2).map { n -> Ledger.row(Candidate("other$n", Origin.STEP, 2, t0 - n, "o$n"), t0 + n, t0 + n, Channel.VOICE, Reaction.ANSWERED) }
        ledger = ledger.with(spent)
        val d = decide(c, t0 + hour + 60_000L, b = SpeakPolicy.Budget(perDay = 3, urgentReserve = 0))
        assertIs<Decision.Digest>(d); assertTrue("budget" in d.reason, d.reason)
    }

    @Test fun theRungsAreTheStrikeCountAndTheUrgencyAndNothingElse() {
        assertEquals(Climb.Rung.FRESH, Climb.rung(0, 3)); assertEquals(Climb.Rung.NEXT_SLOT, Climb.rung(1, 2)); assertEquals(Climb.Rung.QUIET_NOTE, Climb.rung(2, 3))
        assertEquals(Climb.Rung.CARD, Climb.rung(3, 2)); assertEquals(Climb.Rung.CARD, Climb.rung(9, 3)); assertEquals(Climb.Rung.DIGEST, Climb.rung(1, 1)); assertEquals(Climb.Rung.FRESH, Climb.rung(0, 1))
        assertEquals(2, ledgerWithDecline().strikes("slides"), "a 'not now' weighs two")
        assertEquals(Climb.Rung.QUIET_NOTE, Climb.rung(ledgerWithDecline().strikes("slides"), 2))
    }

    private fun ledgerWithDecline() = Ledger(listOf(Ledger.row(item(), t0, t0, Channel.VOICE, Reaction.DECLINED)))

    // ---- the passed deadline and the hard deadline whose step lapsed

    private fun wsWith(vararg d: Map<String, Any?>): WorkingSet = WorkingSetReader.fromRow(mapOf("ready" to json(1), "deadlines" to json(d.toList())), t0, "c", "UTC")
    private fun deadline(id: String, due: Long, hard: Boolean, lead: Int = 3) = mapOf("id" to id, "title" to id, "due_ms" to due, "hard" to hard, "crit" to 0, "lead_days" to lead, "steps" to emptyList<Any>(), "vis" to "normal")

    @Test fun aHardDeadlineWhoseStepLapsedIsACardEvenBeforeAnythingWasRaised() {
        val ws = wsWith(deadline("tax", t0 + 4 * hour, hard = true))
        val cards = Climb.cards(Ledger.EMPTY, ws, t0, lapsedHard = setOf("tax", "not-a-deadline"))
        assertEquals(listOf("tax"), cards.map { it.id }); assertTrue(cards.single().lapsed); assertTrue("its step has passed" in cards.single().line { "later" })
    }

}
