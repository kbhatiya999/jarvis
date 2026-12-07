package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 47/3.2 Unit tests for pre-sync [Overlay.apply] and [Overlay.projectCatalogue] on GTD controls. */
class OverlayPhase3Test {
    private val now = 10_000L

    private fun baseWs(): WorkingSet = WorkingSet(
        readAt = now,
        connection = "conn",
        tz = "UTC",
        ready = true,
        profile = emptyMap(),
        intentions = emptyList(),
        sections = JsonObject(
            mapOf(
                "deadlines" to JsonArray(
                    listOf(
                        buildJsonObject {
                            put("id", JsonPrimitive("t1"))
                            put("title", JsonPrimitive("Taxes"))
                            put("due_ms", JsonPrimitive(50_000L))
                            put("hard", JsonPrimitive(false))
                            put("horizon", JsonPrimitive("today"))
                            put("fit", JsonPrimitive("anywhere"))
                        },
                    ),
                ),
                "appointments" to JsonArray(
                    listOf(
                        buildJsonObject {
                            put("id", JsonPrimitive("a1"))
                            put("title", JsonPrimitive("Dentist"))
                            put("at_ms", JsonPrimitive(60_000L))
                            put("end_ms", JsonPrimitive(90_000L))
                        },
                    ),
                ),
                "routines" to JsonArray(emptyList()),
                "hurdles" to JsonArray(emptyList()),
                "waiting_for" to JsonArray(emptyList()),
            ),
        ),
        unsortedRaw = 0,
        unsortedInbox = 0,
        oldestUnsortedMs = null,
        geminiBy = null,
        unsortedJournal = 0,
        lastJournalMs = null,
    )

    private fun baseCat(): List<CatalogueEntry> = listOf(
        CatalogueEntry("p1", listOf("Project"), "Launch Portal", "Work", "active", openTasks = 0, doneTasks = 0, nextTask = null, code = "PROJECT-1"),
        CatalogueEntry("t1", listOf("Task"), "Taxes", "Work", "active", dueMs = 50_000L, dueKind = "soft", horizon = "today", fit = "anywhere", homeId = "p1", homeKind = "Project", code = "TASK-1"),
        CatalogueEntry("a1", listOf("Appointment"), "Dentist", "Health", "active", startsMs = 60_000L, endsMs = 90_000L, code = "APPOINTMENT-1"),
    )

    @Test
    fun overlayAndProjectCatalogueReflectFitMoveDateWaitForPauseResumeAndAddTask() {
        val log = listOf(
            PhoneChange("c1", 10_100L, ChangeKind.REORG, ChangeTarget("t1", "Task", "Taxes"), mapOf(PhoneChange.OP to "set_fit", PhoneChange.TO to "desk"), "fit desk", "item"),
            PhoneChange("c2", 10_200L, ChangeKind.REORG, ChangeTarget("t1", "Task", "Taxes"), mapOf(PhoneChange.OP to "move_date", PhoneChange.TO to "80000", PhoneChange.DUE_KIND to "hard"), "due hard", "item"),
            PhoneChange("c3", 10_300L, ChangeKind.REORG, ChangeTarget("a1", "Appointment", "Dentist"), mapOf(PhoneChange.OP to "move_date", PhoneChange.TO to "70000", PhoneChange.END to "110000"), "appt", "item"),
            PhoneChange("c4", 10_400L, ChangeKind.REORG, ChangeTarget("p1", "Project", "Launch Portal"), mapOf(PhoneChange.OP to "add_task", PhoneChange.TEXT to "Draft copy", "horizon" to "today", PhoneChange.FIT to "calls", "band" to "morning"), "add", "item"),
        )

        val ws = Overlay.view(baseWs(), log, now, baseCat())
        val t1Row = ws.deadlines.firstOrNull { it.id == "t1" }
        assertNotNull(t1Row)
        assertEquals("desk", t1Row.fit)
        assertEquals(80_000L, t1Row.dueMs)
        assertTrue(t1Row.hard)

        val a1Row = ws.appointments.firstOrNull { it.id == "a1" }
        assertNotNull(a1Row)
        assertEquals(70_000L, a1Row.atMs)
        assertEquals(110_000L, a1Row.endMs)

        assertTrue(ws.deadlines.any { it.id == "phone:c4" && it.title == "Draft copy" && it.fit == "calls" && it.timeAnchor == "morning" })

        val catAfter = Overlay.projectCatalogue(baseCat(), log, now)
        val p1After = catAfter.first { it.id == "p1" }
        assertEquals(1, p1After.openTasks)
        assertEquals("Draft copy", p1After.nextTask)
        val child = catAfter.first { it.id == "phone:c4" }
        assertEquals("p1", child.homeId)
        assertEquals("calls", child.fit)

        // WaitFor moves item out of deadlines into waiting_for
        val waitLog = listOf(
            PhoneChange("c5", 10_500L, ChangeKind.REORG, ChangeTarget("t1", "Task", "Taxes"), mapOf(PhoneChange.OP to "wait_for", PhoneChange.TO to "Accountant", PhoneChange.UNTIL to "200000"), "wait", "item"),
        )
        val wsWait = Overlay.view(baseWs(), waitLog, now, baseCat())
        assertTrue(wsWait.deadlines.none { it.id == "t1" })
        assertEquals("Accountant", wsWait.waitingFor.single { it.id == "t1" }.waitingOn)
        assertEquals(200_000L, wsWait.waitingFor.single { it.id == "t1" }.wakeMs)

        val catWait = Overlay.projectCatalogue(baseCat(), waitLog, now).first { it.id == "t1" }
        assertEquals("waiting", catWait.status)
        assertEquals("Accountant", catWait.waitingOn)
        assertEquals(200_000L, catWait.wakeAtMs)

        // Pause -> Resume restores active status in projected Catalogue
        val pauseResume = listOf(
            PhoneChange("c6", 10_600L, ChangeKind.REORG, ChangeTarget("t1", "Task", "Taxes"), mapOf(PhoneChange.OP to "pause", PhoneChange.TO to "300000"), "pause", "item"),
            PhoneChange("c7", 10_700L, ChangeKind.REORG, ChangeTarget("t1", "Task", "Taxes"), mapOf(PhoneChange.OP to "resume"), "resume", "item"),
        )
        val catResumed = Overlay.projectCatalogue(baseCat(), pauseResume, now).first { it.id == "t1" }
        assertEquals("active", catResumed.status)
        assertNull(catResumed.waitingOn)
    }
}
