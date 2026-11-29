package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 09/2.7: the times "Later" offers on Today: made from the clock, in the future, never close to each other. */
class LaterChoicesTest {
    private fun at(local: String): Long = UtcClock { 0L }.parseLocal(local)!!

    private fun choices(now: String) = LaterChoices.choices(UtcClock { at(now) })

    @Test fun inTheMorningItOffersAnHourTheEveningAndTomorrow() {
        val c = choices("2026-11-29T09:40")
        assertEquals(listOf("In 1 hour", "This evening", "Tomorrow morning"), c.map { it.label })
        assertEquals(at("2026-11-29T10:40"), c[0].atMs)
        assertEquals(at("2026-11-29T18:00"), c[1].atMs)
        assertEquals(at("2026-11-30T09:00"), c[2].atMs)
    }

    @Test fun lateInTheAfternoonTheEveningIsNotADifferentTime() {
        assertEquals(listOf("In 1 hour", "Tomorrow morning"), choices("2026-11-29T17:00").map { it.label })
    }

    @Test fun afterTheEveningOnlyTomorrowRemains() {
        val c = choices("2026-11-29T23:30")
        assertEquals(listOf("In 1 hour", "Tomorrow morning"), c.map { it.label })
        assertEquals(at("2026-11-30T09:00"), c[1].atMs)
    }

    @Test fun inTheSmallHoursTomorrowIsStillTheNextDay() {
        val c = choices("2026-11-30T00:10")
        assertEquals(at("2026-11-30T18:00"), c.first { it.label == "This evening" }.atMs)
        assertEquals(at("2026-12-01T09:00"), c.first { it.label == "Tomorrow morning" }.atMs, "the 9 am after tonight, not the one that already passed or is today's")
    }

    @Test fun everyChoiceIsInTheFutureAndTheyGoUp() {
        for (now in listOf("2026-11-29T00:05", "2026-11-29T08:59", "2026-11-29T16:29", "2026-11-29T16:31", "2026-11-29T22:00", "2026-12-31T23:59")) {
            val t = at(now)
            val c = choices(now)
            assertTrue(c.all { it.atMs - t >= 3_600_000L }, "$now: ${c.map { it.label }}")
            assertEquals(c.sortedBy { it.atMs }, c, now)
        }
    }
}
