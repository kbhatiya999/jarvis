package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 30/6.2 The weekly behaviour page: the numbers of the last 7 days from the ledger and the wake log. */
class WeeklyTest {
    private val day = 86_400_000L
    private val now = 20 * day
    private val dayOf = { t: Long -> (t / day).toString() }
    private fun row(item: String, at: Long, channel: Channel, reaction: Reaction, batch: Long = at, origin: Origin = Origin.STEP) =
        LedgerRow(item, "$item@$at", at, batch, channel, reaction, origin, action = "remind")

    @Test fun theLastSevenDaysAreCounted() {
        val rows = listOf(
            row("a", now - day, Channel.VOICE, Reaction.ANSWERED), row("b", now - 2 * day, Channel.VOICE, Reaction.IGNORED), row("c", now - 2 * day + 1, Channel.VOICE, Reaction.IGNORED, batch = now - 2 * day), // one talk about two items
            row("d", now - 3 * day, Channel.NOTIFY, Reaction.IGNORED), row("e", now - 4 * day, Channel.DIGEST, Reaction.NONE), row("f", now - 5 * day, Channel.VOICE, Reaction.UNDELIVERED),
            row("old", now - 10 * day, Channel.VOICE, Reaction.ANSWERED), row("own", now - day, Channel.VOICE, Reaction.ANSWERED, origin = Origin.ACTED),
        )
        val tally = mapOf(dayOf(now - day) to Weekly.Tally(10, 7, 3), dayOf(now - 30 * day) to Weekly.Tally(50, 50, 50))
        val r = Weekly.of(Ledger.EMPTY.with(rows), tally, now, dayOf) { 9 }
        assertEquals(2, r.talks, "a talk about two items is one; undelivered and old are not counted"); assertEquals(1, r.notifications); assertEquals(1, r.digests)
        assertEquals(1, r.answered); assertEquals(2, r.ignored); assertEquals(33, r.answeredPercent)
        assertEquals(7, r.silentLooks); assertEquals(3, r.requests); assertEquals(10, r.wakes)
        assertTrue(Weekly.lines(r).size >= 4 && Weekly.lines(r)[0].startsWith("Talks 2, notifications 1"))
    }

    @Test fun anEmptyWeekSaysSoAndTheTallyRoundTrips() {
        val r = Weekly.of(Ledger.EMPTY, emptyMap(), now, dayOf) { 9 }
        assertNull(r.answeredPercent); assertTrue(Weekly.lines(r).last().contains("nothing is tuned"))
        val t = mapOf("2026-12-01" to Weekly.Tally(3, 2, 1), "2026-12-02" to Weekly.Tally(4, 1, 0))
        assertEquals(t, Weekly.decode(Weekly.encode(t)))
    }

    @Test fun theTuningShowsOnThePage() {
        val rows = (1..6).map { row("x$it", now - it * 3_600_000L * 24 / 4, Channel.VOICE, Reaction.IGNORED) }
        val r = Weekly.of(Ledger.EMPTY.with(rows), emptyMap(), now, dayOf) { 9 }
        assertTrue(r.tunedCells >= 1 && Weekly.lines(r).any { it.startsWith("Tuning: remind in the") && "kept for the digest" in it }, Weekly.lines(r).toString())
    }
}
