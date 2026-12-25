package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T31: Ensures [StalledProjects], [AreaHealth] and [Reviews] agree on the single stalled-project rule. */
class StalledProjectsTest {
    private val now = 1_765_000_000_000L
    private val dayMs = 86_400_000L

    private fun project(
        id: String,
        title: String,
        areaId: String = "a1",
        openTasks: Int? = 0,
        nextActions: Int? = 0,
        waitingOn: String? = null,
        dueMs: Long? = now + 10 * dayMs,
    ) = CatalogueEntry(
        id = id,
        kinds = listOf("Project"),
        title = title,
        home = "Health",
        status = "active",
        servesId = areaId,
        openTasks = openTasks,
        nextActions = nextActions,
        waitingOn = waitingOn,
        dueMs = dueMs,
    )

    @Test fun upcomingAppointmentClearsStalled() {
        val area = CatalogueEntry("a1", listOf("Area"), "Health", null, "active")
        val teeth = project("p-teeth", "Teeth checkup")
        val dentist = CatalogueEntry(
            id = "appt-1",
            kinds = listOf("Appointment"),
            title = "Dentist on Friday",
            home = "Teeth checkup",
            status = "active",
            homeId = "p-teeth",
            startsMs = now + 2 * dayMs,
        )
        val cat = listOf(area, teeth, dentist)

        assertFalse(StalledProjects.isStalled(teeth, cat, now))
        assertEquals(0, AreaHealth.scan(cat, null, now) { "2026-12-01" }.totalStalledProjects)
        assertEquals(0, AreaHealth.evaluateStatuses(cat, null, now, now).single().stalledProjects)
        val pack = Reviews.pack(
            Reviews.Due("week:test", Reviews.Kind.WEEK, "Weekly", "test"),
            Reviews.PackInput(now, { "later" }, cat, emptyList(), null, stuck = 0),
        )
        assertTrue(pack.none { "Projects with no next step" in it })
    }

    @Test fun pastAppointmentDoesNotClearStalled() {
        val area = CatalogueEntry("a1", listOf("Area"), "Health", null, "active")
        val teeth = project("p-teeth", "Teeth checkup")
        val oldAppt = CatalogueEntry(
            id = "appt-old",
            kinds = listOf("Appointment"),
            title = "Old dentist visit",
            home = "Teeth checkup",
            status = "active",
            homeId = "p-teeth",
            startsMs = now - dayMs,
        )
        val cat = listOf(area, teeth, oldAppt)

        assertTrue(StalledProjects.isStalled(teeth, cat, now))
        assertEquals(1, AreaHealth.scan(cat, null, now) { "2026-12-01" }.totalStalledProjects)
        assertEquals(1, AreaHealth.evaluateStatuses(cat, null, now, now).single().stalledProjects)
    }

    @Test fun waitingForClearsStalledButPausedDoesNot() {
        val waiting = project("p-wait", "Passport", waitingOn = "Embassy")
        val paused = project("p-pause", "Balcony", waitingOn = "paused")
        val cat = listOf(waiting, paused)

        assertFalse(StalledProjects.isStalled(waiting, cat, now))
        assertTrue(StalledProjects.isStalled(paused, cat, now))
    }

    @Test fun liveChildTaskOrRoutineClearsStalled() {
        val p = project("p-1", "Taxes", openTasks = 0, nextActions = 0)
        val task = CatalogueEntry("t-1", listOf("Task"), "Gather receipts", "Taxes", "active", homeId = "p-1")
        val cat = listOf(p, task)

        assertFalse(StalledProjects.isStalled(p, cat, now))
    }

    @Test fun upcomingAppointmentLinkedViaServesIdClearsStalled() {
        val p = project("p-car", "Car service")
        val appt = CatalogueEntry(
            id = "appt-car",
            kinds = listOf("Appointment"),
            title = "Service center drop-off",
            home = null,
            status = "active",
            servesId = "p-car",
            startsMs = now + dayMs,
        )
        val cat = listOf(p, appt)

        assertFalse(StalledProjects.isStalled(p, cat, now))
    }

    /** 145/40.115: An active project is stalled only when it has no next action, no waiting-for, and no upcoming appointment. */
    @Test fun stalledRule145_40_115_requiresNoneOfNextActionWaitingOrAppointment() {
        val bare = project("p-bare", "Empty project", openTasks = 0, nextActions = 0)
        assertTrue(StalledProjects.isStalled(bare, listOf(bare), now))

        val task = CatalogueEntry("t-next", listOf("Task"), "Call plumber", "Empty project", "active", homeId = "p-bare")
        assertFalse(StalledProjects.isStalled(bare, listOf(bare, task), now))

        val waiting = project("p-bare", "Empty project", openTasks = 0, nextActions = 0, waitingOn = "Supplier")
        assertFalse(StalledProjects.isStalled(waiting, listOf(waiting), now))

        val appt = CatalogueEntry(
            id = "a-next",
            kinds = listOf("Appointment"),
            title = "Site visit",
            home = "Empty project",
            status = "active",
            homeId = "p-bare",
            startsMs = now + dayMs,
        )
        assertFalse(StalledProjects.isStalled(bare, listOf(bare, appt), now))

        val spec = ContractCheck.specs.first { it.key == ContractCheck.PROJECT_NO_TASK }
        assertTrue("waiting_on" in spec.match, spec.match)
        assertTrue("Appointment" in spec.match, spec.match)
        assertTrue(spec.match.startsWith("MATCH (n:Project) WHERE "), spec.match)
        assertEquals("projects with no next step", spec.phrase)
    }
}
