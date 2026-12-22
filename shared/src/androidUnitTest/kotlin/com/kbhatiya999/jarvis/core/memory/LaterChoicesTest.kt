package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LaterChoicesTest {
    private fun at(local: String): Long = UtcClock { 0L }.parseLocal(local)!!
    private fun choices(now: String) = LaterChoices.choices(UtcClock { at(now) })

    @Test fun choicesTableAlwaysFutureAndOrdered() {
        val morning = choices("2026-11-29T09:40")
        assertEquals(listOf("In 1 hour", "This evening", "Tomorrow morning"), morning.map { it.label })
        assertEquals(listOf(at("2026-11-29T10:40"), at("2026-11-29T18:00"), at("2026-11-30T09:00")), morning.map { it.atMs })
        assertEquals(listOf("In 1 hour", "Tomorrow morning"), choices("2026-11-29T17:00").map { it.label })
        assertEquals(listOf("In 1 hour", "Tomorrow morning"), choices("2026-11-29T23:30").map { it.label })
        assertEquals(at("2026-12-01T09:00"), choices("2026-11-30T00:10").first { it.label == "Tomorrow morning" }.atMs)
        for (now in listOf("2026-11-29T00:05", "2026-11-29T08:59", "2026-11-29T16:29", "2026-11-29T16:31", "2026-11-29T22:00", "2026-12-31T23:59")) {
            val t = at(now); val c = choices(now)
            assertTrue(c.all { it.atMs - t >= 3_600_000L }, now)
            assertEquals(c.sortedBy { it.atMs }, c, now)
        }
    }
}
