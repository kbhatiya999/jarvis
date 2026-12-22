package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.DAY
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.NOW
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneSyncInfo
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.serialization.json.JsonObject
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

    // ---- Combined from ParaOutlineTest ----

    @Test fun paraOutlineFourBucketsHealthAndArchiveGroups() {
        val top = ParaOutline.top(tree)
        assertEquals(listOf("Projects", "Areas", "Resources", "Archive"), top.map { it.title })
        assertEquals(listOf(17, 7, 0, 26), top.map { it.count })
        assertEquals(ParaOutline.Heading(ParaOutline.ARCHIVE, "Archive", 26), top.last())
        assertTrue(ParaOutline.extras(tree).isEmpty() && ParaOutline.COMING in ParaOutline.extras(tree, coming = 3).map { it.key })

        val vision = kit.graph().first { it.id == "a-home" }.copy(id = "g1", kinds = listOf("Note"), title = "A calm home", homeId = "a-home", homeKind = "Area")
        val withVision = ParaTree.build(kit.graph() + vision, null, NOW)
        assertTrue(ParaOutline.areaRows(withVision.areas.first { it.id == "a-home" }, ParaOutline.AreaGroup.NOTES).any { it.title == "A calm home" })
        assertEquals(setOf(ParaOutline.AREAS, ParaOutline.areaKey("a-home"), ParaOutline.areaGroupKey("a-home", ParaOutline.AreaGroup.NOTES)), ParaOutline.reveal(withVision, "g1"))

        val h = tree.health
        assertEquals(17, h.activeProjects); assertTrue(h.overCap)
        assertFalse(ParaHealth.Report(activeProjects = 8).overCap)
        assertEquals(listOf("orphan1"), h.noHome.map { it.id })
        assertEquals(15, h.empty.size)
        val two = kit.graph().map { if (it.id == "t3") it.copy(homeCount = 2) else if (it.id == "t4") it.copy(homeCount = 1) else it }
        assertEquals(listOf("t3"), ParaTree.build(two, null, NOW).health.twoHomes.map { it.id })
        assertEquals(listOf(ParaOutline.NO_HOME, ParaOutline.EMPTY), ParaOutline.healthHeadings(h).map { it.key })
        assertEquals(listOf("Task"), ParaOutline.healthRows(h, ParaOutline.NO_HOME).map { it.kind })

        val paused = kit.graph().map { if (it.id == "p3") it.copy(status = "waiting") else if (it.id == "p4") it.copy(archived = true) else it }
        assertEquals(15, ParaTree.build(paused, null, NOW).health.activeProjects)

        val area = tree.areas.first { it.routines.isNotEmpty() && it.projects.isNotEmpty() }
        val groups = ParaOutline.areaGroups(area)
        assertEquals(ParaOutline.areaCount(area), area.items + area.projects.size)
        assertEquals(area.projects.size, groups.first { it.title == "Projects" }.count)
        assertEquals(area.routines.size, groups.first { it.title == "Routines" }.count)
        assertTrue(groups.none { it.title == "Goals" })
        assertEquals(listOf("Principle" to 12, "Obstacle" to 8, "Task" to 6), ParaOutline.archiveGroups(tree.archive).map { it.title to it.count })
    }

    @Test fun paraOutlineTogglePersistRevealAndLabels() {
        var open = emptySet<String>()
        open = ParaOutline.toggle(open, ParaOutline.AREAS)
        open = ParaOutline.toggle(open, ParaOutline.areaKey("a-home"))
        open = ParaOutline.toggle(open, ParaOutline.areaGroupKey("a-home", ParaOutline.AreaGroup.ROUTINES))
        assertTrue(ParaOutline.isOpen(open, ParaOutline.areaGroupKey("a-home", ParaOutline.AreaGroup.ROUTINES)))
        open = ParaOutline.toggle(open, ParaOutline.areaKey("a-home"))
        assertEquals(setOf(ParaOutline.AREAS), open)
        assertEquals(emptySet(), ParaOutline.toggle(open, ParaOutline.AREAS))

        val saved = setOf(ParaOutline.PROJECTS, ParaOutline.areaKey("a-home"), ParaOutline.archiveKey("Task"))
        assertEquals(saved, ParaOutline.parse(ParaOutline.format(saved)))
        assertEquals(emptySet(), ParaOutline.parse(""))

        val project = tree.areas.first { it.projects.isNotEmpty() }.let { it to it.projects.first() }
        assertEquals(
            setOf(ParaOutline.PROJECTS, ParaOutline.AREAS, ParaOutline.areaKey(project.first.id), ParaOutline.areaGroupKey(project.first.id, ParaOutline.AreaGroup.PROJECTS)),
            ParaOutline.reveal(tree, project.second.id),
        )
        assertEquals(setOf(ParaOutline.ARCHIVE, ParaOutline.archiveKey("Task")), ParaOutline.reveal(tree, "arch10"))
        assertEquals(emptySet(), ParaOutline.reveal(tree, "nothing"))

        assertEquals("paused", ParaOutline.statusLabel("waiting"))
        assertEquals("paused", ParaOutline.statusLabel("active", paused = true))
        assertNull(ParaOutline.statusLabel("active"))
        val log = listOf(PhoneChange("capture:c", NOW, ChangeKind.NOTE, ChangeTarget("p3", "Project", "Project 3"), mapOf(PhoneChange.OP to "rename"), "", "para", capture = "c", transport = Transport.CAPTURE))
        val withPending = ParaTree.build(kit.graph(), null, NOW, log = log)
        assertEquals("Rename waiting", ParaOutline.pendingLabel(withPending.pending["p3"]))
    }

    // ---- Combined from TrayContextTest ----

    @Test fun trayContextResolvesCodesConnectionsAndPromptFacts() {
        val project = CatalogueEntry("p1", listOf("Project"), "Release 21 UAT", "Work", "active")
        val task = CatalogueEntry("t32", listOf("Task"), "Test all stories before UAT", "Release 21 UAT", "active", homeId = "p1", code = "TASK-32", dueMs = 5L)
        val sub = CatalogueEntry("t33", listOf("Task"), "Write test plan", null, "active", homeId = "t32")
        val all = listOf(project, task, sub)

        assertEquals(listOf("TASK-32", "ROUTINE-25"), TrayContext.codes("about (TASK-32), then ROUTINE-25 and TASK-32 again; not a-1 or Foo-"))
        val r = TrayContext.build("Regarding TASK-32, remind later", all)
        assertEquals(listOf("Test all stories before UAT"), r.mentioned.map { it.title })
        assertEquals(listOf("Release 21 UAT" to "lives in", "Write test plan" to "part of it"), r.attached.map { it.title to it.why })

        val unknown = TrayContext.build("TASK-99 later", all)
        assertTrue(unknown.isEmpty)
        assertTrue("Nothing in memory is connected" in TrayContext.prompt("TASK-99 later", unknown, "2026-12-14"))

        val pDetail = TrayContext.detail("p1", all)!!
        assertEquals(listOf("Test all stories before UAT"), pDetail.connections.map { it.title })
        assertEquals(listOf("Release 21 UAT" to "lives in", "Write test plan" to "part of it"), TrayContext.detail("t32", all)!!.connections.map { it.title to it.why })
        assertNull(TrayContext.detail("nope", all))
        val p = TrayContext.prompt("x TASK-32", r, "2026-12-14")
        assertTrue("Test all stories before UAT" in p && "Release 21 UAT" in p && "do not guess" in p)
    }

    // ---- Combined from QueueStripGuardTest (pure behaviour test) ----

    @Test fun queueViewCountMatchesBacklogAndTracksHandOverAndWarnings() {
        val jarvis = Jarvis.fresh(FakePlatform())
        val platform = jarvis.platform as FakePlatform
        platform.files.clear()
        val m = Memory(jarvis, FakeGraph { _, _, _ -> qr(emptyList()) }, FakeChat())
        m.settings.apply {
            clearChangesReady(); clearPendingHandOffs(); clearWaiting()
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
        }
        val t0 = platform.now
        m.setBase(WorkingSet(
            readAt = t0, connection = "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}", tz = "UTC", ready = true, profile = emptyMap(), intentions = emptyList(), sections = JsonObject(emptyMap()), unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null,
            geminiBy = null, sync = PhoneSyncInfo(null, emptyList(), emptyMap(), capturesWaiting = 4, capturesOldestMs = t0 - 1000L),
        ))
        assertEquals(4, m.queueView().count)
        m.changesReady(ChangesReady.Ready("talk-1", 2, 0, t0 - 500L))
        m.changes.add(PhoneChange("a", t0, ChangeKind.ACK_STEP, ChangeTarget("w", "planned", "Device"), emptyMap(), "w", "today"))
        m.changes.add(PhoneChange("j", t0, ChangeKind.JOURNAL, ChangeTarget("w", "planned", "Device"), emptyMap(), "w", "today", transport = Transport.CAPTURE))
        m.settings.addWaiting(TrayItem("t1", "plan my week", t0, Source.TEXT, "deep", emptyList(), null))
        val b = m.backlog()
        val view = m.queueView()
        assertEquals(b.talks + m.phoneChangesWaiting() + b.requests, view.count)
        assertEquals(6, view.count)
        assertEquals(listOf(QueueView.Action.UNDO, QueueView.Action.DROP), view.entries.map { it.action }.filter { it != QueueView.Action.NONE })
        m.dropWaiting("t1")
        assertEquals(5, m.queueView().count)

        m.settings.addHandedOverReady(listOf(ChangesReady.Ready("talk-1", 2, 0, t0 - 500L)))
        m.settings.clearChangesReady()
        m.settings.lastSplitNotice = "Sent 50 of 51 — 1 still queued."
        val afterHandOver = m.queueView()
        assertEquals(5, afterHandOver.count)
        assertEquals("Sent 50 of 51 — 1 still queued.", afterHandOver.splitNotice)
        assertTrue(afterHandOver.entries.any { it.id == "talk-1" && it.text == "A talk, 2 changes drafted" })
        assertTrue(afterHandOver.entries.any { it.id == "graph" && it.n == 3 })
        assertTrue(afterHandOver.skillWarning != null && "v${SkillText.SKILL_VERSION}" in afterHandOver.skillWarning!!)
    }
}
