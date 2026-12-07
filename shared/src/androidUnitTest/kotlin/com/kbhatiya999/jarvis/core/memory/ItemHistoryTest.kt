package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 47/3.1 Unit tests for [ItemHistory] Cypher filtering (`was IS NULL`) and merged graph + local pending timeline. */
class ItemHistoryTest {
    @Test
    fun timelineStatementsFilterOutRawSnapshotBlobs() {
        val hist = ItemHistory.timelineStatement("t1", privateAllowed = true)
        assertTrue("x.was IS NULL" in hist.text, "ItemHistory excludes raw was rollback snapshots")
        assertTrue("coalesce(x.visibility, 'normal') <> 'vault'" in hist.text)

        val fast = FastReads.timeline("t1", privateAllowed = false)
        assertTrue("x.was IS NULL" in fast.text, "FastReads.timeline excludes raw was rollback snapshots")
        assertTrue("coalesce(x.visibility, 'normal') = 'normal'" in fast.text)
    }

    @Test
    fun parsesGraphRowsAndMergesPendingLocalChangesNewestFirst() {
        val graph = qr(
            listOf("id", "type", "title", "reason", "action", "origin", "from_id", "to_id", "at_ms", "due_ms"),
            listOf("ev-1", "refiled", "moved on the phone", null, null, null, "area-1", "proj-2", 1_000L, null),
            listOf("ev-2", "nudge_planned", "evening", "plan day", "check-in", "noticed", null, null, 2_000L, 4_000L),
            listOf(null, null, null, null, null, null, null, null, null, null),
        )
        val graphEntries = ItemHistory.fromGraphRows(graph)
        assertEquals(2, graphEntries.size)
        assertEquals("area-1 -> proj-2", graphEntries[0].detail)
        assertTrue(graphEntries[1].detail?.contains("check-in") == true)
        assertTrue(graphEntries.none { it.pending })

        val changes = listOf(
            PhoneChange("pc-fit", 3_000L, ChangeKind.REORG, ChangeTarget("t1", "Task", "Taxes"), mapOf(PhoneChange.OP to "set_fit", PhoneChange.TO to "desk"), "fit desk", "now"),
            PhoneChange("pc-done", 2_500L, ChangeKind.DONE, ChangeTarget("t1", "Task", "Taxes"), emptyMap(), "", "now"),
            PhoneChange("pc-settled", 5_000L, ChangeKind.REORG, ChangeTarget("t1", "Task", "Taxes"), mapOf(PhoneChange.OP to "resume"), "", "now", status = ChangeStatus.APPLIED),
            PhoneChange("pc-other", 6_000L, ChangeKind.DONE, ChangeTarget("other", "Task", "Other"), emptyMap(), "", "now"),
        )
        val queued = listOf(
            QueuedWrite("w1", "horizon", "MATCH ...", JsonObject(mapOf("id" to JsonPrimitive("t1"), "to" to JsonPrimitive("today"))), 3_500L),
            QueuedWrite("w2", "horizon", "MATCH ...", JsonObject(mapOf("id" to JsonPrimitive("other"))), 7_000L),
        )
        val local = ItemHistory.fromLocalChanges("t1", changes, queued, setOf("pc-fit"), nowMs = 9_000L)
        assertEquals(3, local.size)
        assertTrue(local.all { it.pending })
        assertTrue(local.first { it.id == "pc-fit" }.conflicting)
        assertFalse(local.any { it.id == "pc-settled" || it.id == "pc-other" || it.id == "w2" })

        val merged = ItemHistory.merge(graphEntries, local)
        assertEquals(listOf("w1", "pc-fit", "pc-done", "ev-2", "ev-1"), merged.map { it.id })
    }
}
