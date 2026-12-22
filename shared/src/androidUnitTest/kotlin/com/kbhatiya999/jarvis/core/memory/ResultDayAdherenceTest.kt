package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 31/4.2 Which day a result is FOR ("I did it yesterday", "on Saturday", a date), as a table with the refusals; 31/4.3 adherence: a count against what was expected, "not enough data yet" with few
 * reports, a day nobody reported never called missed.
 */
class ResultDayAdherenceTest {
    private val wed = Day.parse("2026-12-02")!!
    private fun day(offset: Long) = Day.ofEpochDay(wed.epochDay + offset)

    @Test fun theWordsResolveToTheDayTheyMean() {
        val rows = listOf(
            null to "2026-12-02", "" to "2026-12-02", "today" to "2026-12-02", "yesterday" to "2026-12-01", "Yesterday " to "2026-12-01",
            "tuesday" to "2026-12-01", "monday" to "2026-11-30", "sunday" to "2026-11-29", "saturday" to "2026-11-28", "wednesday" to "2026-11-25", "2026-11-30" to "2026-11-30",
        )
        for ((words, want) in rows) assertEquals(want, ResultDay.resolve(words, wed).toString(), "“$words”")
        assertEquals("yesterday", ResultDay.label(day(-1), wed)); assertEquals("today", ResultDay.label(wed, wed)); assertEquals("2026-11-28", ResultDay.label(day(-4), wed))
    }

    @Test fun aFutureDayAnOldDayAndNonsenseAreRefusedWithTheReason() {
        for (words in listOf("2026-12-03", "2026-11-24", "the day after", "2026-13-40")) assertFailsWith<IllegalArgumentException>(words) { ResultDay.resolve(words, wed) }
        assertTrue(runCatching { ResultDay.resolve("2026-12-03", wed) }.exceptionOrNull()!!.message!!.contains("future"))
        assertTrue(runCatching { ResultDay.resolve("2026-11-24", wed) }.exceptionOrNull()!!.message!!.contains("${ResultDay.MAX_DAYS_BACK} days back"))
    }

    private fun routine(days: Set<Int> = emptySet(), rhythm: RoutineRhythm = RoutineRhythm(), reports: List<DayReport> = emptyList(), reported: String? = null) =
        WorkingSet.Routine("r1", "Gym", false, null, null, reported, "normal", days, null, null, null, false, rhythm, reports)

    @Test fun theReviewListsEachRoutineAndNeverCallsASilentDayMissed() {
        val ok = routine(days = (1..7).toSet(), reports = (1..5).map { DayReport(day(-it.toLong()).toString(), "done") })
        val few = WorkingSet.Routine("r2", "Floss", false, null, null, null, "normal", setOf(1), null, null, null, false, RoutineRhythm.NONE, emptyList())
        val lines = Adherence.reviewLines(listOf(ok, few), wed)
        assertTrue(lines.any { it.startsWith("Gym: ") }, lines.toString())
        assertTrue(lines.any { "1 routine has ${Adherence.NOT_ENOUGH}" in it }, lines.toString())
        assertTrue(lines.any { "no report (not counted as missed)" in it } || ok.reports.size == 5, lines.toString())
        assertFalse(lines.any { "missed" in it && "not counted" !in it })
        assertEquals(emptyList(), Adherence.reviewLines(listOf(routine()), wed))
    }
}
