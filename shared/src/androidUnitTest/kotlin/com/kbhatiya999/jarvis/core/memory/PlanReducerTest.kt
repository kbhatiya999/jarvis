package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PlanReducerTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L
    private fun step(about: String, due: Long, window: Long? = null, move: String? = "m-$about") = Intention(about, "About $about", due, moveId = move, windowEndMs = window)
    private fun deadline(id: String, hard: Boolean) = WorkingSet.Deadline(id, id, now + hour, hard, "normal")

    @Test fun windowOverridesGraceAndHardDeadlineRoutesToClimb() {
        val grace = PlanReducer.GRACE_MS
        assertTrue(!PlanReducer.isLapsed(step("w", now - 5 * grace, window = now + 1), now))
        assertTrue(PlanReducer.isLapsed(step("w", now, window = now - 1), now))
        assertTrue(PlanReducer.isLapsed(step("x", now - grace - 1), now))
        assertTrue(!PlanReducer.isLapsed(step("x", now - grace), now))

        val r = PlanReducer.reduce(
            listOf(step("tax", now - 3 * hour, window = now - hour), step("soft", now - 3 * hour, window = now - hour), step("p", now - 2 * grace, move = null)),
            listOf(deadline("tax", hard = true), deadline("soft", hard = false)),
            now,
        )
        assertEquals(setOf("tax"), r.forClimb)
        assertEquals(setOf("soft", "p"), r.lapsed.map { it.aboutId }.toSet())
        assertTrue(r.live.any { it.aboutId == "tax" })
    }

    @Test fun applyRemovesLapsedStepsAndLeavesUntouchedWorkingSetAlone() {
        val ws = WorkingSetReader.fromRow(mapOf("ready" to json(1)), now, "c", "UTC")
        val (view, r) = PlanReducer.apply(ws.copy(intentions = listOf(step("a", now - 3 * hour, window = now - hour), step("b", now + hour))), now)
        assertEquals(listOf("b"), view.intentions.map { it.aboutId })
        assertEquals(1, r.lapsed.size)
        val fine = ws.copy(intentions = listOf(step("b", now + hour)))
        assertSame(fine, PlanReducer.apply(fine, now).first)
    }
}
