package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 87/6.1 (issue 001) */
class TrayContextTest {
    private val project = CatalogueEntry("p1", listOf("Project"), "Release 21 UAT", "Work", "active")
    private val task = CatalogueEntry("t32", listOf("Task"), "Test all stories before UAT", "Release 21 UAT", "active", homeId = "p1", code = "TASK-32", dueMs = 5L)
    private val sub = CatalogueEntry("t33", listOf("Task"), "Write test plan", null, "active", homeId = "t32")
    private val all = listOf(project, task, sub)

    @Test fun codesAreFoundOnceInOrder() {
        assertEquals(listOf("TASK-32", "ROUTINE-25"), TrayContext.codes("about (TASK-32), then ROUTINE-25 and TASK-32 again; not a-1 or Foo-"))
    }

    @Test fun aCodeResolvesToItsTitleAndWhatIsAttached() {
        val r = TrayContext.build("Regarding the overdue release testing task (TASK-32), remind later", all)
        assertEquals(listOf("Test all stories before UAT"), r.mentioned.map { it.title })
        assertEquals(listOf("Release 21 UAT" to "lives in", "Write test plan" to "part of it"), r.attached.map { it.title to it.why })
    }

    @Test fun anUnknownCodeResolvesToNothingAndPromptSaysSo() {
        val r = TrayContext.build("TASK-99 later", all)
        assertTrue(r.isEmpty)
        assertTrue("Nothing in memory is connected" in TrayContext.prompt("TASK-99 later", r, "2026-12-14"))
    }

    @Test fun anOpenedItemHasItsOwnConnectionsSoTheOwnerCanKeepGoing() {
        val d = TrayContext.detail("p1", all)!!
        assertEquals(listOf("Test all stories before UAT"), d.connections.map { it.title })
        val deeper = TrayContext.detail("t32", all)!!
        assertEquals(listOf("Release 21 UAT" to "lives in", "Write test plan" to "part of it"), deeper.connections.map { it.title to it.why })
        assertEquals(null, TrayContext.detail("nope", all))
    }

    @Test fun promptCarriesOnlyTheFacts() {
        val p = TrayContext.prompt("x TASK-32", TrayContext.build("x TASK-32", all), "2026-12-14")
        assertTrue("Test all stories before UAT" in p && "Release 21 UAT" in p && "do not guess" in p)
    }
}

/** 87/6.1 The In-Tray card never stands alone: the attached block is drawn under it, and the AI button is hidden in Stealth. */
class TrayContextGuardTest {
    @Test fun inTrayCardIsFollowedByTheAttachedBlock() {
        val src = com.kbhatiya999.jarvis.core.AppSources.main.walkTopDown().first { it.name == "HorizonsPane.kt" }.readText()
        assertTrue("TrayContextBlock(item)" in src, "the In-Tray draws the attached block under the card")
        assertTrue("if (!stealth) LivingCompactButton(" in src, "the AI summary is not offered in Stealth")
    }
}
