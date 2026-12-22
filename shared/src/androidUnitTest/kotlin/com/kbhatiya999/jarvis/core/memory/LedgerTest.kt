package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Candidate
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 30/3.2 The ledger: what was raised, how it went, and the back-off (1 h, 2 h, 4 h ... a day) that does not look at `cooldownSeconds`. */
class LedgerTest {
    private val hour = 3_600_000L
    private val t0 = 1_800_000_000_000L
    private val item = Candidate("w-form", Origin.STEP, 2, t0, "Submit the form")
    private fun row(at: Long, reaction: Reaction, channel: Channel = Channel.VOICE, c: Candidate = item, batch: Long = at) = Ledger.row(c, at, batch, channel, reaction)

    @Test fun theCooldownDoublesEachTimeItIsIgnoredUpToADay() {
        assertEquals(listOf(0L, 1L, 2L, 4L, 8L, 16L, 24L, 24L, 24L), (0..8).map { Ledger.cooldownMs(it) / hour })
        var ledger = Ledger.EMPTY
        assertNull(ledger.cooldownEnd(item.id), "never raised: no cooldown")
        var at = t0
        for (n in 1..7) {
            ledger = ledger.with(listOf(row(at, Reaction.IGNORED, c = item.copy(dueMs = at))))
            assertEquals(n, ledger.strikes(item.id))
            assertEquals(at + Ledger.cooldownMs(n), ledger.cooldownEnd(item.id), "after $n ignored")
            at += Ledger.cooldownMs(n)
        }
    }

    @Test fun notNowCostsTwoStepsAndWhatWasNeverDeliveredCostsNothing() {
        val declined = Ledger(listOf(row(t0, Reaction.DECLINED)))
        assertEquals(2, declined.strikes(item.id)); assertEquals(t0 + 2 * hour, declined.cooldownEnd(item.id))
        val undelivered = Ledger(listOf(row(t0, Reaction.UNDELIVERED)))
        assertEquals(0, undelivered.strikes(item.id)); assertEquals(0, undelivered.spent(t0 - hour), "it was never raised: not in the budget")
    }

    @Test fun oneTalkAboutThreeItemsIsOneInterruption() {
        val a = item; val b = item.copy(id = "w-b"); val c = item.copy(id = "w-c")
        val ledger = Ledger(listOf(row(t0, Reaction.PENDING, c = a, batch = t0), row(t0, Reaction.PENDING, c = b, batch = t0), row(t0, Reaction.PENDING, c = c, batch = t0), row(t0 + hour, Reaction.PENDING, c = a, batch = t0 + hour)))
        assertEquals(2, ledger.spent(t0 - hour))
        assertEquals(0, ledger.spent(t0 + 2 * hour), "the day starts again at its midnight")
    }

    @Test fun theTextFormRoundTripsAndABrokenOneIsEmpty() {
        val ledger = Ledger(listOf(row(t0, Reaction.PENDING), row(t0 + 1, Reaction.NONE, Channel.DIGEST, c = Candidate("changes-ready", Origin.CHANGES_READY, title = "3 changes"))))
        assertEquals(ledger.rows, Ledger.decode(ledger.encode()).rows)
        assertTrue(Ledger.decode("not json").isEmpty() && Ledger.decode(null).isEmpty() && Ledger.decode("").isEmpty() && Ledger.decode("[1,{\"i\":\"x\"}]").isEmpty())
    }

    @Test fun rowsAreKeptFourteenDaysAndAtMostFourHundred() {
        val old = row(t0 - 15 * 24 * hour, Reaction.ANSWERED, c = item.copy(id = "old"))
        val kept = Ledger(listOf(old)).with(listOf(row(t0, Reaction.PENDING)))
        assertEquals(listOf("w-form"), kept.rows.map { it.item }, "a row older than 14 days before the newest is forgotten")
        val many = Ledger.EMPTY.with((1..450).map { row(t0 + it, Reaction.NONE, Channel.DIGEST, c = item.copy(id = "i$it")) })
        assertEquals(Ledger.MAX_ROWS, many.rows.size); assertEquals("i450", many.rows.last().item)
        assertFalse(Ledger.EMPTY.with(emptyList()).rows.isNotEmpty())
    }

}
