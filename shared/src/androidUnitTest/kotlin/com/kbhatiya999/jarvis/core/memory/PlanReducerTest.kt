package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** 30/4.4 Plans nobody raised lapse on the phone: a step past its window, or past its time plus a grace with no window, is shown nowhere; a hard deadline's step is not lapsed quietly but goes to the climb. */
class PlanReducerTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L

    private fun step(about: String, due: Long, window: Long? = null, move: String? = "m-$about") = Intention(about, "About $about", due, moveId = move, windowEndMs = window)
    private fun deadline(id: String, hard: Boolean) = WorkingSet.Deadline(id, id, now + hour, hard, "normal")

    @Test fun aStepPastItsWindowLapsesWhateverItsTime() {
        val r = PlanReducer.reduce(listOf(step("a", now - 3 * hour, window = now - hour), step("b", now - 3 * hour, window = now + hour)), emptyList(), now)
        assertEquals(listOf("a"), r.lapsed.map { it.aboutId }); assertEquals(listOf("b"), r.live.map { it.aboutId })
        assertEquals("m-a", r.lapsed.single().moveId); assertEquals(now - hour, r.lapsed.single().windowEndMs)
    }

    @Test fun aStepWithNoWindowLapsesOneGraceAfterItsTime() {
        val grace = PlanReducer.GRACE_MS
        val r = PlanReducer.reduce(listOf(step("old", now - grace - 1), step("recent", now - grace + 60_000), step("future", now + hour)), emptyList(), now)
        assertEquals(listOf("old"), r.lapsed.map { it.aboutId }); assertEquals(setOf("recent", "future"), r.live.map { it.aboutId }.toSet())
        assertTrue(PlanReducer.isLapsed(step("x", now - grace - 1), now)); assertTrue(!PlanReducer.isLapsed(step("x", now - grace), now), "exactly the grace: not yet")
    }

    @Test fun aWindowOverridesTheGraceBothWays() {
        assertTrue(!PlanReducer.isLapsed(step("w", now - 5 * PlanReducer.GRACE_MS, window = now + 1), now), "still inside its window, however old")
        assertTrue(PlanReducer.isLapsed(step("w", now, window = now - 1), now), "past its window, however recent")
    }

    @Test fun aHardDeadlinesLapsedStepGoesToTheClimbInsteadOfBeingHidden() {
        val lapsed = step("tax", now - 3 * hour, window = now - hour); val soft = step("soft", now - 3 * hour, window = now - hour)
        val r = PlanReducer.reduce(listOf(lapsed, soft), listOf(deadline("tax", hard = true), deadline("soft", hard = false)), now)
        assertEquals(setOf("tax"), r.forClimb); assertEquals(listOf("soft"), r.lapsed.map { it.aboutId }, "only the soft one is hidden")
        assertTrue(r.live.any { it.aboutId == "tax" }, "the hard one stays in the plan")
    }

    @Test fun aStepTheEntryMadeUpHasNoMoveIdButStillLapses() {
        val r = PlanReducer.reduce(listOf(step("p", now - 2 * PlanReducer.GRACE_MS, move = null)), emptyList(), now)
        assertEquals(null, r.lapsed.single().moveId); assertEquals("p", r.lapsed.single().aboutId)
    }

    @Test fun applyTakesLapsedStepsOutOfTheWorkingSetAndLeavesAnUntouchedOneAlone() {
        val ws = WorkingSetReader.fromRow(mapOf("ready" to json(1)), now, "c", "UTC")
        val withSteps = ws.copy(intentions = listOf(step("a", now - 3 * hour, window = now - hour), step("b", now + hour)))
        val (view, r) = PlanReducer.apply(withSteps, now)
        assertEquals(listOf("b"), view.intentions.map { it.aboutId }); assertEquals(1, r.lapsed.size)
        val fine = ws.copy(intentions = listOf(step("b", now + hour)))
        assertSame(fine, PlanReducer.apply(fine, now).first, "nothing lapsed: the same object")
    }
}
