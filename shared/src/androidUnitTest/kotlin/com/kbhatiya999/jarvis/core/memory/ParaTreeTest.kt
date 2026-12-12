package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.StructureTestKit.DAY
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.NOW
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 31/2.1 and 31/2.4 `ParaTree`: the structure as a pure function over a fixture of this graph's shapes, its badges, its row counts, and the lookup from an item to its home. */
class ParaTreeTest {
    private val kit = StructureTestKit
    private val tree = ParaTree.build(kit.graph(), null, NOW)

    @Test fun theShapesOfTheGraphAreAllThere() {
        assertEquals(7, tree.areas.size)
        assertEquals(17, tree.projects.size)
        assertEquals(23, tree.counts.routines)
        assertEquals(0, tree.resources.size)
        assertEquals(26, tree.archive.total, "25 archived notes and the archived DKB duplicate")
        assertEquals(mapOf("Obstacle" to 8, "Task" to 6, "Principle" to 12), tree.archive.byKind)
        assertTrue(tree.counts.rows >= 130 && !tree.counts.capped)
        assertFalse(tree.isEmpty)
    }

    @Test fun anAreaHoldsItsItemsProjectsRoutinesAndTodaysSlots() {
        val slot = RoutineSchedule.Slot("r10", "Routine 10", "2026-12-02", null, null, false, false, null)
        val t = ParaTree.build(kit.graph(), null, NOW, slots = listOf(slot))
        val home = t.areas.first { it.routines.any { r -> r.row.id == "r10" } }
        assertEquals(listOf(slot), home.todaySlots)
        assertEquals(listOf(slot), home.routines.first { it.row.id == "r10" }.slots)
        assertTrue(home.items > 0 && home.projects.all { it.areaId == home.id })
        assertEquals(17, t.areas.sumOf { it.projects.size }, "every project serves exactly one area")
    }

    @Test fun aProjectCarriesDeadlineUrgencyNextStepAndProgress() {
        val due = NOW + 2 * DAY
        val cat = kit.graph().map { if (it.id == "p1") it.copy(dueMs = NOW + 2 * DAY, leadDays = 3, dueKind = "hard", doneTasks = 3, openTasks = 17) else it }
        val planned = Intention("pt3", "check the budget", NOW + 2 * 3_600_000L, "check-in")
        val p = ParaTree.build(cat, kit.ws(intentions = listOf(planned)), NOW).project("p1")!!
        assertEquals(due, p.dueMs); assertTrue(p.hard)
        assertEquals(2, p.urgency, "a hard deadline in its lead time")
        assertEquals(ParaTree.NextStep("check the budget", NOW + 2 * 3_600_000L), p.next, "a planned step of one of its tasks is the next step")
        assertEquals("3 of 20 steps", p.progress.text())
        assertEquals(0.15, p.progress.fraction!!, 1e-9)
        assertEquals("p1", ParaTree.build(cat, null, NOW).projects.first().id)
        val plain = tree.project("p1")!!
        assertEquals(ParaTree.NextStep("Task 1", null), plain.next, "without a plan the first open task")
        assertNull(tree.project("p5")!!.next); assertNull(tree.project("p5")!!.progress.text(), "no measure: no number")
    }

    @Test fun theKindChecksShowAsBadgesOnTheRowsTheyAreAbout() {
        assertEquals(15, tree.projects.count { ParaTree.Badge.PROJECT_NO_TASK in it.badges }, "15 of 17 have no open task")
        assertEquals(17, tree.projects.count { ParaTree.Badge.PROJECT_NO_DATE in it.badges })
        val formings = tree.areas.flatMap { it.routines }.count { ParaTree.Badge.FORMING_NO_SCHEDULE in it.row.badges }
        assertEquals(9, formings)
        val flagged = tree.flagged.associateBy { it.row.id }
        for (id in listOf("orphan1", "orphan2", "orphan3")) assertTrue(ParaTree.Badge.KIND_HOME_WRONG in flagged.getValue(id).row.badges, id)
        assertTrue(ParaTree.Badge.REMINDER_AS_DEADLINE in flagged.getValue("dkb").row.badges, "the DKB task is a reminder written as a deadline")
        assertTrue("dkb0" !in flagged, "an archived item is not flagged as live")
        val stuck = ParaTree.build(kit.graph(), null, NOW, stuck = setOf("dkb")).flagged.first { it.row.id == "dkb" }
        assertTrue(ParaTree.Badge.STUCK_HARD in stuck.row.badges)
        assertEquals(ContractCheck.KIND_KEYS.toSet(), ParaTree.Badge.entries.map { it.key }.toSet(), "one badge per kind check")
    }

    @Test fun anArchivedItemThatIsStillActiveIsBadged() {
        val archived = tree.archive.rows.first { it.id == "dkb0" }
        assertTrue(ParaTree.Badge.ARCHIVED_STILL_ACTIVE in archived.badges)
    }

    @Test fun aWaitingActionHidesItsItemAtOnceAndListsItAsWaiting() {
        val log = listOf(PhoneChange("capture:c", NOW, ChangeKind.NOTE, ChangeTarget("p3", "Project", "Project 3"), mapOf(PhoneChange.OP to "terminate"), "", "para", capture = "c", transport = Transport.CAPTURE))
        val t = ParaTree.build(kit.graph(), null, NOW, log = log)
        assertEquals(16, t.projects.size)
        assertEquals(listOf(ParaTree.Waiting("p3", "Project 3", "Project", "Terminate")), t.waiting)
        val rename = log.map { it.copy(values = mapOf(PhoneChange.OP to "rename")) }
        assertEquals(17, ParaTree.build(kit.graph(), null, NOW, log = rename).projects.size, "a rename does not hide")
    }

    @Test fun theFirstBuildLogsTheRowCountsAndSaysWhenTheCopyHitTheCap() {
        val line = tree.counts.line()
        assertTrue(line.startsWith("structure: ${tree.counts.rows} rows of at most 5000") && "7 areas" in line && "17 projects" in line && "23 routines" in line, line)
        val capped = ParaTree.Counts(5000, true, emptyMap(), 0, 0, 0, 0, 0, 0, 0).line()
        assertTrue("the cap of 5000 was reached" in capped)
    }

    @Test fun privateItemsAreLeftOutWhenNotAllowed() {
        val cat = kit.graph().map { if (it.id == "p1") it.copy(visibility = "private") else it }
        assertEquals(16, ParaTree.build(cat, null, NOW, privateAllowed = false).projects.size)
    }

    // ---- 31/2.4 where an item lives

    @Test fun theLookupGivesTheHomeOfAnyItemAndTheRowToScrollTo() {
        val look = ParaTree.lookup(kit.graph())
        val task = look.path("pt3")!!
        assertEquals(listOf("Area", "Project", "Task"), task.steps.map { it.kind })
        assertEquals("p1", task.anchor, "a task is not a row of its own: the screen scrolls to its project")
        assertEquals("p1", task.project!!.id)
        assertEquals(task.area!!.id, tree.project("p1")!!.areaId)
        assertTrue(task.home.contains("Project 1"))
        val routine = look.path("r12")!!
        assertEquals("r12", routine.anchor); assertEquals("Area", routine.steps.first().kind)
        val project = look.path("p4")!!
        assertEquals("p4", project.anchor); assertEquals(listOf("Area", "Project"), project.steps.map { it.kind })
        val area = look.path("a-home")!!
        assertEquals("a-home", area.anchor); assertEquals("", area.home)
        val note = look.path("pr1")!!
        assertEquals("a-life", note.anchor, "a note in an area: the area's row")
        assertEquals("archive", look.path("arch3")!!.anchor)
        assertTrue(look.path("arch3")!!.archived)
        assertNull(look.path("nope"))
    }

    @Test fun aHomeLoopOrAMissingHomeStopsInsteadOfLooping() {
        val a = CatalogueEntry("a", listOf("Task"), "A", null, "active", homeId = "b", homeKind = "Task")
        val b = CatalogueEntry("b", listOf("Task"), "B", null, "active", homeId = "a", homeKind = "Task")
        assertEquals(2, ParaTree.lookup(listOf(a, b)).path("a")!!.steps.size)
        assertEquals(1, ParaTree.lookup(listOf(a.copy(homeId = "gone"))).path("a")!!.steps.size)
    }

    @Test fun theTreeNamesNoModelRuntime() {
        val src = com.kbhatiya999.jarvis.core.CoachSources.of("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ParaTree.kt").readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("/*") || it.trim().startsWith("//") }.joinToString("\n")
        for (w in listOf("freellm", "FreeLlm", "Router", "LlmProvider", "GraphStore", "Gemini", "HandOff", "kotlinx.coroutines")) assertFalse(w in src, "ParaTree is pure: no `$w`")
    }

    @Test fun rowsAndProjectsCarryGtdDateTimeFieldsFromCatalogue() {
        val cat = listOf(
            CatalogueEntry("a-1", listOf("Area"), "Work", null, "active"),
            CatalogueEntry(
                "p-1", listOf("Project"), "Launch", null, "active", servesId = "a-1",
                dueMs = NOW + DAY, dueKind = "hard", nudgeMs = NOW + 1000L, stepMs = NOW + 2000L,
            ),
            CatalogueEntry(
                "p-2", listOf("Project"), "FallbackStep", null, "active", servesId = "a-1",
                nudgeMs = null, stepMs = NOW + 3000L,
            ),
            CatalogueEntry(
                "r-1", listOf("Routine"), "Standup", "Work", "active", homeId = "a-1", homeKind = "Area",
                winStart = 540L, winEnd = 570L, timeAnchor = "morning", nudgeMs = NOW + 500L,
            ),
            CatalogueEntry(
                "ap-1", listOf("Appointment"), "Dentist", "Work", "active", homeId = "a-1", homeKind = "Area",
                startsMs = NOW + 4000L, endsMs = NOW + 7600L,
            ),
            CatalogueEntry(
                "t-1", listOf("Task"), "Send email", "Work", "active", homeId = "a-1", homeKind = "Area",
                dueMs = NOW + 2 * DAY, dueKind = "hard", nudgeMs = NOW + 900L, timeAnchor = "afternoon",
            ),
        )
        val t = ParaTree.build(cat, null, NOW)
        assertEquals(NOW + 1000L, t.project("p-1")!!.nudgeMs)
        assertEquals(NOW + 3000L, t.project("p-2")!!.nudgeMs)
        val area = t.area("a-1")!!
        val routineRow = area.routines.single().row
        assertEquals(540L, routineRow.winStart)
        assertEquals(570L, routineRow.winEnd)
        assertEquals("morning", routineRow.timeAnchor)
        assertEquals(NOW + 500L, routineRow.nudgeMs)
        val apptRow = area.members.first { it.id == "ap-1" }
        assertEquals(NOW + 4000L, apptRow.startsMs)
        assertEquals(NOW + 7600L, apptRow.endsMs)
        val taskRow = area.members.first { it.id == "t-1" }
        assertEquals(NOW + 2 * DAY, taskRow.dueMs)
        assertTrue(taskRow.hard)
        assertEquals(NOW + 900L, taskRow.nudgeMs)
        assertEquals("afternoon", taskRow.timeAnchor)
    }

    @Test fun rowsAndProjectsCarryCodesOnlyForTheFourWantKinds() {
        val cat = listOf(
            CatalogueEntry("a-1", listOf("Area"), "Work", null, "active", code = "AREA-1", altCodes = listOf("AREA-0")),
            CatalogueEntry("res-1", listOf("Resource"), "Docs", null, "active", code = "RES-1"),
            CatalogueEntry("obs-1", listOf("Obstacle"), "Blocker", "Work", "active", homeId = "a-1", homeKind = "Area", code = "OBS-1"),
            CatalogueEntry("n-1", listOf("Note"), "Scratch", "Work", "active", homeId = "a-1", homeKind = "Area", code = "NOTE-1"),
            CatalogueEntry("p-1", listOf("Project"), "Launch", null, "active", servesId = "a-1", code = "PROJECT-4", altCodes = listOf("PROJECT-1")),
            CatalogueEntry("r-1", listOf("Routine"), "Standup", "Work", "active", homeId = "a-1", homeKind = "Area", code = "ROUTINE-9", altCodes = listOf("ROUTINE-2")),
            CatalogueEntry("ap-1", listOf("Appointment"), "Dentist", "Work", "active", homeId = "a-1", homeKind = "Area", code = "APPOINTMENT-3"),
            CatalogueEntry("t-1", listOf("Task"), "Send email", "Work", "active", homeId = "a-1", homeKind = "Area", code = "TASK-12", altCodes = listOf("TASK-5")),
        )
        val t = ParaTree.build(cat, null, NOW)
        assertEquals("PROJECT-4", t.project("p-1")!!.code)
        val area = t.area("a-1")!!
        assertEquals("ROUTINE-9", area.routines.single().row.code)
        assertEquals(listOf("ROUTINE-2"), area.routines.single().row.altCodes)
        assertEquals("APPOINTMENT-3", area.members.first { it.id == "ap-1" }.code)
        val task = area.members.first { it.id == "t-1" }
        assertEquals("TASK-12", task.code)
        assertEquals(listOf("TASK-5"), task.altCodes)
        for (uncodedId in listOf("obs-1", "n-1")) {
            val row = area.members.first { it.id == uncodedId }
            assertNull(row.code, uncodedId)
            assertEquals(emptyList(), row.altCodes, uncodedId)
        }
        val resRow = t.resources.single()
        assertNull(resRow.code)
        assertEquals(emptyList(), resRow.altCodes)
    }

    @Test fun projectBadgesRespectOpenEndedAndNextActionsParity() {
        val cat = listOf(
            CatalogueEntry("a-1", listOf("Area"), "Work", null, "active"),
            CatalogueEntry("p-open", listOf("Project"), "Ongoing Ops", null, "active", servesId = "a-1", openEnded = true, openTasks = 0, nextActions = 1),
            CatalogueEntry("p-stalled", listOf("Project"), "Launch", null, "active", servesId = "a-1", openEnded = false, openTasks = 0, nextActions = 0),
        )
        val t = ParaTree.build(cat, null, NOW)
        assertTrue(t.project("p-open")!!.badges.isEmpty(), "open_ended + Routine nextAction clears both PROJECT_NO_DATE and PROJECT_NO_TASK")
        val stalled = t.project("p-stalled")!!.badges
        assertTrue(ParaTree.Badge.PROJECT_NO_TASK in stalled && ParaTree.Badge.PROJECT_NO_DATE in stalled)
    }
}
