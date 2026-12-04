package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.StructureTestKit.DAY
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.NOW
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 31/6.1 The goal ladder as a view of what exists: six rungs, top down, from the copy, with nothing stored. */
class LadderTest {
    private val kit = StructureTestKit
    private val k = LookaheadKit

    private fun project(id: String, inDays: Int?, open: Int? = 1, hard: Boolean = false) =
        CatalogueEntry(id, listOf("Project"), id, null, "active", servesId = "a-home", dueMs = inDays?.let { NOW + it * DAY }, dueKind = if (hard) "hard" else "soft", leadDays = 3, openTasks = open)

    private fun value(id: String, upd: Long = NOW - 2 * DAY) = CatalogueEntry(id, listOf("Principle"), id, null, null, updatedMs = upd, principleKind = "value")

    private fun rungs(cat: List<CatalogueEntry>, plan: Lookahead.Plan? = null, urgent: Int = 0) = Ladder.of(cat, plan, NOW, urgent, { it.toString() })

    @Test fun sixRungsTopDown() {
        val r = rungs(emptyList())
        assertEquals(listOf("direction", "year", "season", "month", "week", "today"), r.map { it.key })
        assertEquals(listOf("Direction", "Year", "Season", "Month", "Week", "Today"), r.map { it.title })
    }

    @Test fun projectsAreBucketedByTheirDateAndTheUndatedAreCountedUnderMonth() {
        val cat = listOf(project("soon", 10, hard = true), project("risky", 20, open = 0), project("fine", 30), project("autumn", 120), project("later", 400), project("nodate1", null), project("nodate2", null), project("past", -3))
        val r = rungs(cat).associateBy { it.key }
        assertEquals("3 projects due, 1 at risk · 1 overdue · 2 with no date", r.getValue("month").summary, "soon, risky and fine; risky has no open task; past is overdue")
        assertTrue(r.getValue("season").summary.startsWith("1 project due, the first "))
        assertTrue(r.getValue("year").summary.startsWith("1 project due, the first "))
        assertEquals(Ladder.Opens.PLAN, r.getValue("month").opens)
    }

    @Test fun aHardProjectInItsLeadTimeIsAtRisk() {
        val r = rungs(listOf(project("close", 2, hard = true), project("far", 40, hard = true))).first { it.key == "month" }
        assertEquals("2 projects due, 1 at risk", r.summary)
    }

    @Test fun theThirtyValuesAreTheDirectionAndOtherPrinciplesAreNot() {
        val cat = (1..30).map { value("v$it", NOW - it * DAY) } + CatalogueEntry("pref", listOf("Principle"), "pref", null, null, principleKind = "preference") + CatalogueEntry("gone", listOf("Principle"), "gone", null, null, archived = true, principleKind = "value")
        val d = rungs(cat).first { it.key == "direction" }
        assertEquals("30 values you wrote down, last changed ${Day0(NOW - DAY)}", d.summary)
        assertEquals("no values written down yet", rungs(emptyList()).first { it.key == "direction" }.summary)
        assertNull(d.opens)
    }

    private fun Day0(ms: Long) = RoutineSchedule.Day.ofEpochDay(ms.floorDiv(DAY))

    @Test fun theWeekAndTodayRungsComeFromThePlan() {
        val i = k.input((1..9).map { k.routine("c$it", setOf(3)) } + k.routine("w", setOf(3)), listOf(k.due("report", 2, lead = 0), k.due("soft", 4, hard = false)), listOf(k.step("s1", 1), k.step("s2", 1)))
        val plan = Lookahead.project(i, k.TODAY, 14)
        val r = rungs(emptyList(), plan, urgent = 2).associateBy { it.key }
        assertEquals("2 urgent · 10 slots · load 10 of 8", r.getValue("today").summary)
        assertEquals("2 deadlines · 2 steps · load ${plan.days.take(7).sumOf { it.load }} of ${plan.days.take(7).sumOf { it.cap }} · 1 overloaded day", r.getValue("week").summary)
        assertEquals(Ladder.Opens.TODAY, r.getValue("today").opens); assertEquals(Ladder.Opens.PLAN, r.getValue("week").opens)
        assertEquals("not read yet", rungs(emptyList(), null).first { it.key == "week" }.summary, "before the horizon is read it says so, no number")
    }

    @Test fun privateItemsAreLeftOutAndTheTreeCarriesTheRungs() {
        val cat = listOf(project("secret", 5).copy(visibility = "private"), project("open", 6))
        assertEquals("1 project due", Ladder.of(cat, null, NOW, 0, { it.toString() }, privateAllowed = false).first { it.key == "month" }.summary.substringBefore(" ·").substringBefore(", "))
        val goals = rungs(kit.graph())
        val tree = ParaTree.build(kit.graph(), null, NOW, goals = goals)
        assertEquals(6, tree.goals.size); assertEquals(goals, tree.goals)
        assertTrue(ParaTree.build(kit.graph(), null, NOW).goals.isEmpty(), "without the argument the slot stays empty")
        assertEquals("17 with no date", rungs(kit.graph()).first { it.key == "month" }.summary.substringAfter("no project due in two months · "))
    }
}
