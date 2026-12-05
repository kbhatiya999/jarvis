package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.StructureTestKit.NOW
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 40/1.2 `ParaOutline`: the headings of the collapsed Structure tree, what each opens to, the open keys and the chips of a row. 40/1.1 the pending changes a row shows as information. */
class ParaOutlineTest {
    private val tree = ParaTree.build(StructureTestKit.graph(), null, NOW)

    @Test fun theTreeIsTheFourOfficialPARABucketsWithCountsAndTheArchiveLast() {
        val top = ParaOutline.top(tree)
        assertEquals(listOf("Projects", "Areas", "Resources", "Archive"), top.map { it.title }, "40/1.3 four buckets in this order, nothing else")
        assertEquals(listOf(17, 7, 0, 26), top.map { it.count })
        assertEquals(ParaOutline.Heading(ParaOutline.ARCHIVE, "Archive", 26), top.last(), "the Archive is last and shows only its count")
        assertTrue(ParaOutline.extras(tree).isEmpty() && ParaOutline.COMING in ParaOutline.extras(tree, coming = 3).map { it.key }, "Coming up is not a bucket, and only when something is coming")
    }

    @Test fun aVisionNoteShowsInsideItsAreaNotesNotInAGoalsGroup() {
        val vision = StructureTestKit.graph().first { it.id == "a-home" }.copy(id = "g1", kinds = listOf("Note"), title = "A calm home", homeId = "a-home", homeKind = "Area")
        val t = ParaTree.build(StructureTestKit.graph() + vision, null, NOW)
        val home = t.areas.first { it.id == "a-home" }
        assertTrue(ParaOutline.areaRows(home, ParaOutline.AreaGroup.NOTES).any { it.title == "A calm home" })
        assertEquals(setOf(ParaOutline.AREAS, ParaOutline.areaKey("a-home"), ParaOutline.areaGroupKey("a-home", ParaOutline.AreaGroup.NOTES)), ParaOutline.reveal(t, "g1"))
    }

    @Test fun theHealthSignalsAreTheCapNoHomeTwoHomesAndEmptyProjects() {
        val h = tree.health
        assertEquals(17, h.activeProjects); assertTrue(h.overCap)
        assertEquals("17 active projects: PARA suggests at most 8", h.capLine())
        assertEquals("3 active projects (PARA suggests at most 8)", ParaHealth.Report(activeProjects = 3).capLine())
        assertFalse(ParaHealth.Report(activeProjects = 8).overCap)
        assertEquals(listOf("orphan1"), h.noHome.map { it.id }, "the task with no home; archived, Areas, people and appointments are not counted")
        assertEquals(15, h.empty.size, "15 of the 17 projects hold nothing")
        assertTrue(h.empty.none { it.id == "p1" || it.id == "p2" })
        assertTrue(h.twoHomes.isEmpty(), "a copy read before home_count has none")
        val two = StructureTestKit.graph().map { if (it.id == "t3") it.copy(homeCount = 2) else if (it.id == "t4") it.copy(homeCount = 1) else it }
        assertEquals(listOf("t3"), ParaTree.build(two, null, NOW).health.twoHomes.map { it.id })
        assertEquals(listOf(ParaOutline.NO_HOME, ParaOutline.EMPTY), ParaOutline.healthHeadings(h).map { it.key })
        assertEquals(listOf("Task"), ParaOutline.healthRows(h, ParaOutline.NO_HOME).map { it.kind }, "real graph labels")
    }

    @Test fun anArchivedOrPausedProjectIsNotActive() {
        val g = StructureTestKit.graph().map { if (it.id == "p3") it.copy(status = "waiting") else if (it.id == "p4") it.copy(archived = true) else it }
        assertEquals(15, ParaTree.build(g, null, NOW).health.activeProjects)
    }

    @Test fun anAreaOpensToProjectsRoutinesGoalsAndNotesEachWithACount() {
        val area = tree.areas.first { it.routines.isNotEmpty() && it.projects.isNotEmpty() }
        val groups = ParaOutline.areaGroups(area)
        assertEquals(ParaOutline.areaCount(area), area.items + area.projects.size)
        assertEquals(area.projects.size, groups.first { it.title == "Projects" }.count)
        assertEquals(area.routines.size, groups.first { it.title == "Routines" }.count)
        assertEquals(ParaOutline.areaRows(area, ParaOutline.AreaGroup.NOTES).size, groups.first { it.title == "Notes and resources" }.count)
        assertTrue(groups.none { it.title == "Goals" }, "a group with nothing in it is left out")
        assertTrue(groups.all { it.key.startsWith("area:${area.id}:") })
        assertEquals(area.items, area.members.size, "members are everything in the Area that is not a Project")
    }

    @Test fun theArchiveOpensToItsKindsBiggestFirst() {
        val kinds = ParaOutline.archiveGroups(tree.archive)
        assertEquals(listOf("Principle" to 12, "Obstacle" to 8, "Task" to 6), kinds.map { it.title to it.count })
        assertEquals(6, ParaOutline.archiveRows(tree.archive, "Task").size)
    }

    @Test fun openingAndClosingAHeadingKeepsTheRestAndForgetsItsChildren() {
        var open = emptySet<String>()
        open = ParaOutline.toggle(open, ParaOutline.AREAS)
        open = ParaOutline.toggle(open, ParaOutline.areaKey("a-home"))
        open = ParaOutline.toggle(open, ParaOutline.areaGroupKey("a-home", ParaOutline.AreaGroup.ROUTINES))
        assertTrue(ParaOutline.isOpen(open, ParaOutline.areaGroupKey("a-home", ParaOutline.AreaGroup.ROUTINES)))
        open = ParaOutline.toggle(open, ParaOutline.areaKey("a-home"))
        assertEquals(setOf(ParaOutline.AREAS), open, "closing an Area closes what was open under it")
        assertEquals(emptySet(), ParaOutline.toggle(open, ParaOutline.AREAS))
    }

    @Test fun theOpenKeysSurviveAsOneString() {
        val open = setOf(ParaOutline.PROJECTS, ParaOutline.areaKey("a-home"), ParaOutline.archiveKey("Task"))
        assertEquals(open, ParaOutline.parse(ParaOutline.format(open)))
        assertEquals(emptySet(), ParaOutline.parse(""), "a tab that was never opened starts collapsed")
        assertEquals("▸", ParaOutline.marker(false)); assertEquals("▾", ParaOutline.marker(true))
    }

    @Test fun aLinkFromTodayOpensWhateverHidesTheRow() {
        val project = tree.areas.first { it.projects.isNotEmpty() }.let { it to it.projects.first() }
        assertEquals(
            setOf(ParaOutline.PROJECTS, ParaOutline.AREAS, ParaOutline.areaKey(project.first.id), ParaOutline.areaGroupKey(project.first.id, ParaOutline.AreaGroup.PROJECTS)),
            ParaOutline.reveal(tree, project.second.id),
        )
        val routineArea = tree.areas.first { it.routines.isNotEmpty() }
        assertEquals(
            setOf(ParaOutline.AREAS, ParaOutline.areaKey(routineArea.id), ParaOutline.areaGroupKey(routineArea.id, ParaOutline.AreaGroup.ROUTINES)),
            ParaOutline.reveal(tree, routineArea.routines.first().row.id),
        )
        assertEquals(setOf(ParaOutline.AREAS), ParaOutline.reveal(tree, "a-home"))
        assertEquals(setOf(ParaOutline.ARCHIVE), ParaOutline.reveal(tree, "archive"))
        assertEquals(setOf(ParaOutline.ARCHIVE, ParaOutline.archiveKey("Task")), ParaOutline.reveal(tree, "arch10"))
        assertEquals(emptySet(), ParaOutline.reveal(tree, "nothing"))
    }

    @Test fun aRowShowsPausedFormingOrDroppedAndAChangeWaitingForIt() {
        assertEquals("paused", ParaOutline.statusLabel("waiting")); assertEquals("paused", ParaOutline.statusLabel("active", paused = true))
        assertEquals("forming", ParaOutline.statusLabel("forming")); assertEquals("dropped", ParaOutline.statusLabel("dropped"))
        assertNull(ParaOutline.statusLabel("active")); assertNull(ParaOutline.statusLabel(null))
        assertEquals("Retire waiting", ParaOutline.pendingLabel("retire")); assertNull(ParaOutline.pendingLabel(null))
        val log = listOf(PhoneChange("capture:c", NOW, ChangeKind.NOTE, ChangeTarget("p3", "Project", "Project 3"), mapOf(PhoneChange.OP to "rename"), "", "para", capture = "c", transport = Transport.CAPTURE))
        val t = ParaTree.build(StructureTestKit.graph(), null, NOW, log = log)
        assertEquals(mapOf("p3" to "rename"), t.pending, "40/1.1 the tree carries what waits, as information")
        assertEquals("Rename waiting", ParaOutline.pendingLabel(t.pending["p3"]))
    }

    @Test fun theOutlineIsPureAndKnowsNoUi() {
        val src = java.io.File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/ParaOutline.kt").readText()
        assertTrue("androidx" !in src && "android." !in src, "commonMain, no Android API")
    }
}
