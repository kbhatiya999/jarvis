package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeDeps
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 141/1.1 O4 outbox tree projection: unified reorg decisions, script-matching `task:` ids + `phone:` aliasing, and dependent rejection/withdrawal. */
class OutboxTreeTest {
    private val now = 1_800_000_000_000L

    private fun baseWs(intentions: List<Intention> = emptyList()): WorkingSet = WorkingSet(
        readAt = now,
        connection = "api:test",
        tz = "UTC",
        ready = true,
        profile = emptyMap(),
        intentions = intentions,
        sections = JsonObject(
            mapOf(
                "deadlines" to JsonArray(
                    listOf(
                        buildJsonObject {
                            put("id", JsonPrimitive("t1"))
                            put("title", JsonPrimitive("Write spec"))
                            put("due_ms", JsonPrimitive(now + 86_400_000L))
                            put("hard", JsonPrimitive(true))
                            put("horizon", JsonPrimitive("today"))
                            put("upd_ms", JsonPrimitive(now - 5_000L))
                        },
                        buildJsonObject {
                            put("id", JsonPrimitive("t2"))
                            put("title", JsonPrimitive("Review PR"))
                            put("due_ms", JsonPrimitive(now + 86_400_000L))
                            put("hard", JsonPrimitive(false))
                            put("horizon", JsonPrimitive("today"))
                            put("upd_ms", JsonPrimitive(now - 5_000L))
                        },
                    ),
                ),
                "routines" to JsonArray(
                    listOf(
                        buildJsonObject {
                            put("id", JsonPrimitive("r1"))
                            put("title", JsonPrimitive("Stretch"))
                            put("days", JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(3))))
                            put("win_start", JsonPrimitive(420))
                            put("win_end", JsonPrimitive(450))
                            put("upd_ms", JsonPrimitive(now - 5_000L))
                        },
                    ),
                ),
                "appointments" to JsonArray(emptyList()),
                "hurdles" to JsonArray(emptyList()),
                "waiting_for" to JsonArray(emptyList()),
            ),
        ),
        unsortedRaw = 0,
        unsortedInbox = 0,
        oldestUnsortedMs = null,
        geminiBy = null,
    )

    private fun baseCatalogue(): List<CatalogueEntry> = listOf(
        CatalogueEntry("a1", listOf("Area"), "Work", null, "active", updatedMs = now - 5_000L),
        CatalogueEntry("a2", listOf("Area"), "Life", null, "active", updatedMs = now - 5_000L),
        CatalogueEntry("p1", listOf("Project"), "Launch", "Work", "active", servesId = "a1", openTasks = 1, doneTasks = 0, nextActions = 1, nextTask = "Write spec", code = "PROJECT-1", updatedMs = now - 5_000L),
        CatalogueEntry("p2", listOf("Project"), "Home Move", "Life", "active", servesId = "a2", openTasks = 0, doneTasks = 0, nextActions = 0, code = "PROJECT-2", updatedMs = now - 5_000L),
        CatalogueEntry("p3", listOf("Project"), "Empty Project", "Work", "active", servesId = "a1", openTasks = 0, doneTasks = 0, nextActions = 0, code = "PROJECT-3", updatedMs = now - 5_000L),
        CatalogueEntry("t1", listOf("Task"), "Write spec", "Launch", "active", homeId = "p1", homeKind = "Project", horizon = "today", dueKind = "hard", dueMs = now + 86_400_000L, code = "TASK-1", updatedMs = now - 5_000L),
        CatalogueEntry("t2", listOf("Task"), "Review PR", "Work", "active", homeId = "a1", homeKind = "Area", horizon = "today", dueKind = "soft", dueMs = now + 86_400_000L, code = "TASK-2", updatedMs = now - 5_000L),
        CatalogueEntry("n1", listOf("Note"), "Runbook", "Work", "active", homeId = "a1", homeKind = "Area", updatedMs = now - 5_000L),
        CatalogueEntry("r1", listOf("Routine"), "Stretch", "Work", "active", homeId = "a1", homeKind = "Area", winStart = 420L, winEnd = 450L, hasSchedule = true, hasQuota = true, essential = true, code = "ROUTINE-1", updatedMs = now - 5_000L),
    )

    private fun reorg(id: String, op: String, targetId: String, kind: String = "Item", at: Long = now, vararg values: Pair<String, String>) =
        PhoneChange(id, at, ChangeKind.REORG, ChangeTarget(targetId, kind, targetId), mapOf(PhoneChange.OP to op) + values, op, "para")

    @Test fun moveRenameConvertAndRescheduleUpdateCatalogueAndWorkingSet() {
        val cat = baseCatalogue()
        val ws = baseWs()
        val log = listOf(
            // Move t1 from p1 to p2
            reorg("m1", "move", "t1", "Task", at = now + 1, PhoneChange.TO to "p2"),
            // Rename p2
            reorg("rn1", "rename", "p2", "Project", at = now + 2, PhoneChange.TO to "House Move"),
            // Convert empty project p3 -> task
            reorg("c1", "convert", "p3", "Project", at = now + 3, PhoneChange.TO to "task"),
            // Convert area task t2 -> project
            reorg("c2", "convert", "t2", "Task", at = now + 4, PhoneChange.TO to "project"),
            // Convert routine r1 -> task? Test reschedule first on r1
            reorg("rs1", "reschedule", "r1", "Routine", at = now + 5, PhoneChange.TO to "2,4", "win_start" to "540", "win_end" to "600"),
        )
        val projected = Overlay.projectCatalogue(cat, log, now, ws)
        val t1 = projected.first { it.id == "t1" }
        assertEquals("p2", t1.homeId)
        assertEquals("Project", t1.homeKind)
        assertEquals("House Move", t1.home)
        assertEquals(0, projected.first { it.id == "p1" }.openTasks)
        assertEquals(1, projected.first { it.id == "p2" }.openTasks)
        assertEquals("House Move", projected.first { it.id == "p2" }.title)

        val p3 = projected.first { it.id == "p3" }
        assertTrue("Task" in p3.kinds && "Project" !in p3.kinds)
        assertEquals("a1", p3.homeId)
        assertNull(p3.servesId)
        assertNull(p3.code)
        assertTrue("PROJECT-3" in p3.altCodes)

        val t2 = projected.first { it.id == "t2" }
        assertTrue("Project" in t2.kinds && "Task" !in t2.kinds)
        assertEquals("a1", t2.servesId)
        assertNull(t2.homeId)
        assertNull(t2.code)
        assertTrue("TASK-2" in t2.altCodes)

        val r1 = projected.first { it.id == "r1" }
        assertEquals(540L, r1.winStart)
        assertEquals(600L, r1.winEnd)
        assertEquals(false, r1.hasQuota)

        val res = Overlay.apply(ws, log, now, cat)
        assertTrue(res.conflicts.isEmpty())
        val wsR1 = res.view.list("routines").first { it["id"] == JsonPrimitive("r1") }
        assertEquals(JsonPrimitive(540L), wsR1["win_start"])
        assertEquals(JsonPrimitive(600L), wsR1["win_end"])

        // Routine -> Task conversion clears schedule fields and drops from working-set routines
        val r2t = listOf(reorg("rt1", "convert", "r1", "Routine", at = now + 6, PhoneChange.TO to "task"))
        val catR2t = Overlay.projectCatalogue(cat, r2t, now, ws).first { it.id == "r1" }
        assertTrue("Task" in catR2t.kinds && "Routine" !in catR2t.kinds)
        assertNull(catR2t.winStart)
        assertEquals(false, catR2t.hasSchedule)
        val wsR2t = Overlay.apply(ws, r2t, now, cat)
        assertTrue(wsR2t.view.list("routines").none { it["id"] == JsonPrimitive("r1") })
    }

    @Test fun mergeAreaRehomesChildrenAndChecksCountConflict() {
        val cat = baseCatalogue()
        val ws = baseWs()
        // a1 has n1, t2, r1 (IN = 3) and p1, p3 (SERVES = 2) -> total 5
        val tooLow = reorg("maBad", "merge_area", "a1", "Area", at = now + 1, PhoneChange.TO to "a2", PhoneChange.COUNT to "3")
        val badWs = Overlay.apply(ws, listOf(tooLow), now, cat)
        assertTrue(tooLow.id in badWs.conflicts)
        val badCat = Overlay.projectCatalogue(cat, listOf(tooLow), now, ws)
        assertFalse(badCat.first { it.id == "a1" }.archived)
        assertEquals("a1", badCat.first { it.id == "n1" }.homeId)

        val good = reorg("maOk", "merge_area", "a1", "Area", at = now + 2, PhoneChange.TO to "a2", PhoneChange.COUNT to "5")
        val okWs = Overlay.apply(ws, listOf(good), now, cat)
        assertTrue(okWs.conflicts.isEmpty())
        val okCat = Overlay.projectCatalogue(cat, listOf(good), now, ws)
        assertTrue(okCat.first { it.id == "a1" }.archived)
        assertEquals("archived", okCat.first { it.id == "a1" }.status)
        assertEquals("a2", okCat.first { it.id == "n1" }.homeId)
        assertEquals("Life", okCat.first { it.id == "n1" }.home)
        assertEquals("a2", okCat.first { it.id == "t2" }.homeId)
        assertEquals("a2", okCat.first { it.id == "r1" }.homeId)
        assertEquals("a2", okCat.first { it.id == "p1" }.servesId)
        assertEquals("a2", okCat.first { it.id == "p3" }.servesId)
    }

    @Test fun terminateCascadeClosesChildrenInBothViewsAndRejectsMissingIds() {
        val cat = baseCatalogue()
        val ws = baseWs(intentions = listOf(Intention("t1", "Write spec", now + 10_000L, "remind", "r", "m1")))

        // Missing child id t1 -> conflict in both apply and projectCatalogue
        val missing = reorg("termBad", "terminate", "p1", "Project", at = now + 1, PhoneChange.CASCADE to "close", PhoneChange.IDS to "")
        assertTrue(missing.id in Overlay.apply(ws, listOf(missing), now, cat).conflicts)
        assertFalse(Overlay.projectCatalogue(cat, listOf(missing), now, ws).first { it.id == "t1" }.archived)

        // Matching cascade closes and archives both p1 and t1
        val close = reorg("termOk", "terminate", "p1", "Project", at = now + 2, PhoneChange.CASCADE to "close", PhoneChange.IDS to "t1")
        val wsAfter = Overlay.apply(ws, listOf(close), now, cat)
        assertTrue(wsAfter.conflicts.isEmpty())
        assertTrue(wsAfter.view.deadlines.none { it.id == "t1" })
        assertTrue(wsAfter.view.intentions.none { it.aboutId == "t1" })
        val catAfter = Overlay.projectCatalogue(cat, listOf(close), now, ws)
        assertTrue(catAfter.first { it.id == "p1" }.archived)
        assertEquals("dropped", catAfter.first { it.id == "p1" }.status)
        assertTrue(catAfter.first { it.id == "t1" }.archived)
        assertEquals("dropped", catAfter.first { it.id == "t1" }.status)

        // retire with cascade=keep leaves child intact
        val keep = reorg("ret1", "retire", "p1", "Project", at = now + 3, PhoneChange.CASCADE to "keep")
        val catKeep = Overlay.projectCatalogue(cat, listOf(keep), now, ws)
        assertTrue(catKeep.first { it.id == "p1" }.archived)
        assertFalse(catKeep.first { it.id == "t1" }.archived)
    }

    @Test fun projectCatalogueEnforcesStalenessConflictCheck() {
        val freshCat = baseCatalogue().map { if (it.id == "t1") it.copy(updatedMs = now + 10_000L, fit = "home") else it }
        val stale = reorg("f1", "set_fit", "t1", "Task", at = now, PhoneChange.TO to "desk")
        val projected = Overlay.projectCatalogue(freshCat, listOf(stale), now)
        assertEquals("home", projected.first { it.id == "t1" }.fit, "stale reorg skipped in projectCatalogue just like apply")
    }

    @Test fun addTaskUsesTaskPrefixAliasesPhonePrefixShowsNonTodayHorizonAndAllowsDone() {
        val cat = baseCatalogue()
        val ws = baseWs()
        val addWeek = reorg("addW", "add_task", "p1", "Project", at = now + 1, PhoneChange.TEXT to "Draft slides", "horizon" to "week", PhoneChange.FIT to "desk")
        val addFuture = reorg("addF", "add_task", "p1", "Project", at = now + 2, PhoneChange.TEXT to "Maybe video", "horizon" to "future")
        // Legacy phone: alias targets addW
        val doneAlias = PhoneChange("d1", now + 3, ChangeKind.DONE, ChangeTarget("phone:addW", "Task", "Draft slides"), mapOf(PhoneChange.OUTCOME to "done"), "done", "today")

        val wsCreated = Overlay.apply(ws, listOf(addWeek, addFuture), now, cat)
        assertTrue(wsCreated.view.deadlines.any { it.id == "task:addW" && it.horizon == "week" && it.fit == "desk" })
        assertTrue(wsCreated.view.deadlines.none { it.id == "task:addF" }, "future task stays out of deadlines")
        val catCreated = Overlay.projectCatalogue(cat, listOf(addWeek, addFuture), now, ws)
        assertNotNull(catCreated.firstOrNull { it.id == "task:addW" && it.horizon == "week" })
        assertNotNull(catCreated.firstOrNull { it.id == "task:addF" && it.horizon == "future" })

        val wsDone = Overlay.apply(ws, listOf(addWeek, addFuture, doneAlias), now, cat)
        assertTrue(wsDone.orphans.isEmpty(), "DONE targeting pending child via phone: alias must not orphan")
        assertTrue(wsDone.view.deadlines.none { it.id == "task:addW" })
        val catDone = Overlay.projectCatalogue(cat, listOf(addWeek, addFuture, doneAlias), now, ws)
        assertEquals("done", catDone.first { it.id == "task:addW" }.status)
        assertEquals(2, catDone.first { it.id == "p1" }.openTasks)
        assertEquals(1, catDone.first { it.id == "p1" }.doneTasks)

        // Post-sync alias: task:addW already in base catalogue while pending DONE still names phone:addW
        val syncedCat = cat + CatalogueEntry("task:addW", listOf("Task"), "Draft slides", "Launch", "active", homeId = "p1", homeKind = "Project")
        val postSyncDone = Overlay.projectCatalogue(syncedCat, listOf(doneAlias), now, ws)
        assertEquals("done", postSyncDone.first { it.id == "task:addW" }.status)
    }

    @Test fun rejectingOrWithdrawingRemovesOrWithdrawsDependentsAndListsThemInQueueView() = runBlocking {
        val addTask = PhoneChange(
            "talk:c1:0", now - 2_000L, ChangeKind.REORG, ChangeTarget("p1", "Project", "Launch"),
            mapOf(PhoneChange.OP to "add_task", PhoneChange.TEXT to "Draft slides", PhoneChange.TO to "Draft slides"),
            "Draft slides", "talk", capture = "c1", status = ChangeStatus.PROPOSED,
        )
        val depProposed = PhoneChange(
            "talk:c2:0", now - 1_000L, ChangeKind.DONE, ChangeTarget("task:talk:c1:0", "Task", "Draft slides"),
            mapOf(PhoneChange.OUTCOME to "done"),
            "done", "talk", capture = "c2", status = ChangeStatus.PROPOSED,
        )
        val depAlias = PhoneChange(
            "sentDep", now - 500L, ChangeKind.LATER, ChangeTarget("phone:talk:c1:0", "Task", "Draft slides"),
            mapOf(PhoneChange.UNTIL to (now + 3_600_000L).toString()),
            "later", "today", status = ChangeStatus.SENT,
        )
        val all = listOf(addTask, depProposed, depAlias)
        assertEquals(listOf("talk:c2:0", "sentDep"), PhoneChangeDeps.dependentsOf(addTask.id, all).map { it.id })

        val qv = QueueView.of(emptyList(), all, emptyList(), nowMs = now)
        val reviewEntry = qv.reviewTalks.first { it.captureId == "c1" }.entries.single()
        assertEquals(listOf("talk:c2:0", "sentDep"), reviewEntry.dependentIds)
        assertEquals(2, reviewEntry.dependentLabels.size)

        val platform = FakePlatform(now = now)
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("ok")) else qr(emptyList()) }
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, graph, FakeChat()).also {
            it.settings.inboxWall = true
            it.settings.connectionMode = ConnectionMode.PASSWORD
            it.settings.neo4jUrl = "neo4j+s://test.databases.neo4j.io"
            it.settings.neo4jUser = "neo4j"
            it.settings.neo4jPassword = "pw"
            it.settings.graphReady = true
            it.scope = CoroutineScope(Dispatchers.Unconfined)
        }
        m.catalogue.value = Catalogue.Saved(baseCatalogue(), now, m.connectionKey())
        m.setBase(baseWs())
        m.changes.add(addTask)
        m.changes.add(depProposed)
        m.changes.add(depAlias)

        assertTrue(m.rejectReviewChange(addTask.id))
        assertNull(m.changes.get(addTask.id))
        assertNull(m.changes.get(depProposed.id))
        val withdraw = m.changes.all().single { it.kind == ChangeKind.WITHDRAW }
        assertEquals("sentDep", withdraw.values[PhoneChange.IDS])

        // Undo refuses when a dependent is already SENT; withdrawChange withdraws both together
        val rootUnsent = PhoneChange("uRoot", now, ChangeKind.REORG, ChangeTarget("p1", "Project", "Launch"), mapOf(PhoneChange.OP to "add_task", PhoneChange.TEXT to "Call venue", PhoneChange.TO to "Call venue"), "add", "para")
        val childSent = PhoneChange("uChild", now + 1, ChangeKind.DONE, ChangeTarget("task:uRoot", "Task", "Call venue"), mapOf(PhoneChange.OUTCOME to "done"), "done", "today", status = ChangeStatus.SENT)
        m.changes.add(rootUnsent)
        m.changes.add(childSent)
        assertFalse(m.undoChange("uRoot"), "undo must refuse when a dependent is already SENT")
        m.withdrawChange("uRoot")
        assertNull(m.changes.get("uRoot"))
        assertTrue(m.changes.all().any { it.kind == ChangeKind.WITHDRAW && "uChild" in it.values[PhoneChange.IDS].orEmpty() })
    }

    @Test fun nonAdditiveProposedStillLeavesExistingItemsAndRemindersUntouched() {
        val cat = baseCatalogue()
        val ws = baseWs(intentions = listOf(Intention("t1", "Write spec", now + 3_600_000L, "remind", "r", "m1")))
        val pDrop = PhoneChange("talk:p:0", now, ChangeKind.REORG, ChangeTarget("p1", "Project", "Launch"), mapOf(PhoneChange.OP to "terminate", PhoneChange.CASCADE to "close", PhoneChange.IDS to "t1"), "terminate", "talk", capture = "p", status = ChangeStatus.PROPOSED)
        val pMerge = PhoneChange("talk:p:1", now, ChangeKind.REORG, ChangeTarget("a1", "Area", "Work"), mapOf(PhoneChange.OP to "merge_area", PhoneChange.TO to "a2", PhoneChange.COUNT to "5"), "merge", "talk", capture = "p", status = ChangeStatus.PROPOSED)
        val pRemindExisting = PhoneChange("talk:p:2", now, ChangeKind.REMIND, ChangeTarget("t1", "Task", "Write spec"), mapOf(PhoneChange.TEXT to "later", PhoneChange.AT to (now + 9_000_000L).toString()), "later", "talk", capture = "p", status = ChangeStatus.PROPOSED)

        val wsRes = Overlay.apply(ws, listOf(pDrop, pMerge, pRemindExisting), now, cat)
        assertEquals(1, wsRes.view.deadlines.count { it.id == "t1" })
        assertEquals(now + 3_600_000L, wsRes.view.intentions.single { it.aboutId == "t1" }.dueMs)
        val catRes = Overlay.projectCatalogue(cat, listOf(pDrop, pMerge, pRemindExisting), now, ws)
        assertFalse(catRes.first { it.id == "p1" }.archived)
        assertFalse(catRes.first { it.id == "t1" }.archived)
        assertFalse(catRes.first { it.id == "a1" }.archived)
    }

    @Test fun childTargetingProposedParentIsWithheldUntilParentIsApproved() = runBlocking {
        val platform = FakePlatform(now = now)
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("ok")) else qr(emptyList()) }
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, graph, FakeChat()).also {
            it.settings.inboxWall = true
            it.settings.connectionMode = ConnectionMode.PASSWORD
            it.settings.neo4jUrl = "neo4j+s://test.databases.neo4j.io"
            it.settings.neo4jUser = "neo4j"
            it.settings.neo4jPassword = "pw"
            it.settings.graphReady = true
            it.scope = CoroutineScope(Dispatchers.Unconfined)
        }
        m.catalogue.value = Catalogue.Saved(baseCatalogue(), now, m.connectionKey())
        m.setBase(
            baseWs().copy(
                handshake = Contract.Handshake(Contract.EXPECTED_SKILL_VERSION, Contract.SCHEMA_VERSION, Contract.FEATURES.toSet(), now),
            ),
        )
        val parent = PhoneChange(
            "talk:p:0", now - 2_000L, ChangeKind.REORG, ChangeTarget("p1", "Project", "Launch"),
            mapOf(
                PhoneChange.OP to "add_task",
                PhoneChange.TEXT to "Draft slides",
                PhoneChange.TO to "Draft slides",
                PhoneChange.BASE_UPDATED to (now - 5_000L).toString(),
                PhoneChange.BASE_STATUS to "active",
            ),
            "Draft slides", "talk", capture = "p", status = ChangeStatus.PROPOSED,
        )
        val childAlias = PhoneChange(
            "child-done", now - 1_000L, ChangeKind.DONE, ChangeTarget("phone:talk:p:0", "Task", "Draft slides"),
            mapOf(PhoneChange.OUTCOME to "done"), "done", "today", status = ChangeStatus.UNSENT,
        )
        m.changes.add(parent)
        m.changes.add(childAlias)

        assertEquals(setOf("child-done"), PhoneChangeDeps.blockedByProposed(m.changes.all()))
        assertEquals(0, m.sendPhoneChanges(), "change targeting item created by PROPOSED parent must not be sent")
        assertEquals(ChangeStatus.UNSENT, m.changes.get("child-done")?.status)

        assertNull(m.approveReviewChange(parent.id))
        assertTrue(PhoneChangeDeps.blockedByProposed(m.changes.all()).isEmpty())
        assertEquals(2, m.sendPhoneChanges(), "parent and dependent send together once parent is approved")
    }
}
