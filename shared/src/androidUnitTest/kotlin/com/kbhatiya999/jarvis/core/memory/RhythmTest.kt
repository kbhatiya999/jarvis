package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Candidate
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 30/4.3 and 30/5.1 What Today and the briefs show that is not an interruption, and when the day's rhythm happens: the digest, the Gemini card's words, the morning event, the brief and the sort time. */
class RhythmTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L
    private val clock = UtcClock { 0 }
    private fun kept(id: String, at: Long, reason: String = "kept for the digest", origin: Origin = Origin.STEP, channel: Channel = Channel.DIGEST, title: String = "Item $id") =
        Ledger.row(Candidate(id, origin, 1, at, title), at, at, channel, Reaction.NONE, reason)

    // ---- the digest

    @Test fun theDigestIsWhatWasKeptAsideAndNotRaisedSince() {
        val ledger = Ledger(listOf(
            kept("a", now - 2 * hour), kept("b", now - hour),
            kept("c", now - 3 * hour), Ledger.row(Candidate("c", Origin.STEP, 2, now, "Item c"), now - hour, now - hour, Channel.VOICE, Reaction.ANSWERED), // raised and answered after it was kept
            kept("old", now - 30 * hour),
            kept("notice", now - hour, origin = Origin.OPEN_GEMINI), kept("blank", now - hour, title = ""),
        ))
        val items = Digest.items(ledger, now)
        assertEquals(listOf("b", "a"), items.map { it.id }, "newest first; raised since, too old, a notice and a blank title are not in it")
        assertEquals(listOf("a"), Digest.items(ledger, now, excluding = setOf("b")).map { it.id }, "the cards' items are not repeated")
        assertEquals("2 things kept for later", Digest.title(2)); assertEquals("1 thing kept for later", Digest.title(1))
        assertEquals(Digest.MAX_SHOWN, Digest.items(Ledger((1..20).map { kept("i$it", now - it * 60_000L) }), now).size)
    }

    // ---- the Gemini backlog

    // ---- the morning

    @Test fun theMorningIsTheFirstUnlockInsideTheMorningBandOnceADay() {
        assertEquals(6, Morning.START_HOUR); assertEquals(12, Morning.END_HOUR)
        assertEquals(10, Morning.FALLBACK_HOUR); assertEquals(30, Morning.FALLBACK_MINUTE)
        assertTrue(Morning.inBand(6)); assertTrue(Morning.inBand(11)); assertFalse(Morning.inBand(5)); assertFalse(Morning.inBand(12))
        assertFalse(Morning.pastFallback(10, 29)); assertTrue(Morning.pastFallback(10, 30)); assertTrue(Morning.pastFallback(11, 0))
        assertTrue(Morning.due(hour = 8, quietNow = false, today = "2026-12-03", lastDay = "2026-12-02", on = true))
        assertFalse(Morning.due(8, false, "2026-12-03", "2026-12-03", true), "a second unlock the same day gets no second brief")
        assertFalse(Morning.due(5, true, "2026-12-03", "2026-12-02", true), "an unlock inside the quiet window is not the morning")
        assertFalse(Morning.due(8, false, "2026-12-03", "2026-12-02", false), "the brief is switched off")
        assertFalse(Morning.due(12, false, "2026-12-03", "2026-12-02", true), "at or after ${Morning.END_HOUR}:00 the morning band is closed")
        assertTrue(Morning.due(11, false, "2026-12-03", null, true), "an unlock at 11:00 inside the morning band still counts")
    }

    @Test fun aWeekOfUnlocksGivesOneMorningADayAndNoneInTheNight() {
        var last: String? = null
        val mornings = ArrayList<Long>()
        val start = clock.parseLocal("2026-12-02T00:00")!!
        // an unlock every 40 minutes for seven days, with quiet hours on (23:00 to 07:00)
        var t = start
        while (t < start + 7 * 24 * hour) {
            val h = clock.hour(t)
            if (Morning.due(h, com.kbhatiya999.jarvis.core.HourRange.NIGHT.contains(h), clock.localDate(t), last, true)) { last = clock.localDate(t); mornings += t }
            t += 40 * 60_000L
        }
        assertEquals(7, mornings.size, "one a day: " + mornings.map { clock.describe(it) })
        assertTrue(mornings.all { clock.hour(it) == 7 }, "each is the first unlock after 07:00: " + mornings.map { clock.describe(it) })
    }

    // ---- the sort time

}
