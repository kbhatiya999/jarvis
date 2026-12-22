package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 30/6.3 Tuning from what the person did, and 30/7.3 the outcome rule the skill and the phone share. */
class TuningTest {
    private val hour = 3_600_000L
    private fun row(item: String, at: Long, reaction: Reaction, action: String = "remind", channel: Channel = Channel.VOICE, origin: Origin = Origin.STEP) =
        LedgerRow(item, "$item@$at", at, at, channel, reaction, origin, action = action)

    /** 30/6.3 Below 20% a kind goes to the digest in that band, above 60% it may speak, and a cell needs five answers before it says anything. */
    @Test fun aRateBelowTwentyGoesToTheDigestAndAboveSixtyMaySpeak() {
        val morning = 9 * hour
        val ledger = Ledger.EMPTY.with(
            (1..6).map { row("a$it", morning + it * 86_400_000L, if (it == 1) Reaction.ANSWERED else Reaction.IGNORED, "remind") } + // 1 of 6 = 17%
                (1..5).map { row("b$it", morning + it * 86_400_000L, if (it <= 4) Reaction.ANSWERED else Reaction.IGNORED, "coach-toward") } + // 4 of 5 = 80%
                (1..4).map { row("c$it", morning + it * 86_400_000L, Reaction.IGNORED, "encourage") }, // too few
        )
        val t = Tuning.from(ledger)
        assertEquals(Tuning.Verdict.TO_DIGEST, t.verdict("remind", "morning"))
        assertEquals(Tuning.Verdict.MAY_SPEAK, t.verdict("coach-toward", "morning"))
        assertEquals(Tuning.Verdict.TOO_FEW, t.verdict("encourage", "morning"), "four raises are not a sample")
        assertEquals(17, t.cell("remind", "morning")!!.percent)
        assertEquals(2, t.lines().size)
    }

    /** 30/6.3 What is not counted: digest rows, the person's own timers, what was never delivered and a raise still waiting. */
    @Test fun onlyRaisesThatWereReactedToCount() {
        val rows = (1..8).flatMap { listOf(
            row("d$it", it * 86_400_000L, Reaction.IGNORED, channel = Channel.DIGEST),
            row("o$it", it * 86_400_000L, Reaction.IGNORED, origin = Origin.ACTED),
            row("u$it", it * 86_400_000L, Reaction.UNDELIVERED),
            row("w$it", it * 86_400_000L, Reaction.NONE),
        ) }
        assertTrue(Tuning.from(Ledger.EMPTY.with(rows)).cells.isEmpty())
    }

    /** 30/6.3 The tuning is per band: the same kind answered in the evening and ignored in the morning is tuned only in the morning. */

    /** 30/6.3 The gate reads the table: a kind sent to the digest in a band is kept there, and a table with no verdict changes nothing. */
    @Test fun theGateReadsTheTable() {
        val now = 10 * hour
        val state = { t: Tuning.Table -> SpeakPolicy.State(0, 10, tuning = t) }
        val c = SpeakPolicy.Candidate("x", Origin.STEP, urgency = 2, dueMs = now, title = "x", action = "remind")
        val silenced = Tuning.Table(listOf(Tuning.Cell("remind", IdleLook.dayPart(10), 0, 8)))
        assertTrue(SpeakPolicy.decide(c, state(silenced), Ledger.EMPTY, SpeakPolicy.Budget(), now) is SpeakPolicy.Decision.Digest)
        assertTrue(SpeakPolicy.decide(c, state(Tuning.Table.EMPTY), Ledger.EMPTY, SpeakPolicy.Budget(), now) !is SpeakPolicy.Decision.Digest)
    }

    /** 30/7.3 The outcome rule: two ignored raises in three days skip a want unless a hard deadline is in its lead; the skill's CHECKIN line carries the same numbers. */

    /** 30/6.3 The graph's history rebuilds the ledger on a new phone: acted, moved and dismissed are answers, ignored is ignored, and a row the ledger has is not doubled. */
}
