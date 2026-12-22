package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UrgencyTest {
    private val now = 1_800_000_000_000L
    private val h = 3_600_000L
    private val day = 24 * h
    private fun due(inMs: Long?, hard: Boolean = true, lead: Int? = null, crit: Int = 0, essential: Boolean = false) =
        Urgency.Due(inMs?.let { now + it }, hard, lead, crit, essential)

    @Test fun urgencyAndOrderingTable() {
        val rows = listOf(
            Triple("no time", due(null), 0),
            Triple("hard, beyond lead", due(10 * day, lead = 3), 0),
            Triple("hard, inside lead", due(2 * day, lead = 3), 2),
            Triple("hard, due within a day", due(5 * h), 3),
            Triple("hard, overdue", due(-2 * day), 3),
            Triple("soft, beyond lead", due(2 * day, hard = false, lead = 1), 0),
            Triple("soft, inside lead", due(day / 2, hard = false, lead = 1), 1),
            Triple("soft, overdue critical", due(-h, hard = false, crit = 2), 2),
            Triple("soft, overdue essential", due(-h, hard = false, essential = true), 2),
            Triple("critical beyond lead stays 0", due(30 * day, hard = false, lead = 2, crit = 3), 0),
            Triple("capped at 3", due(-day, crit = 3, essential = true), 3),
        )
        for ((name, d, want) in rows) assertEquals(want, Urgency.of(d, now), name)

        val items = listOf("far" to due(10 * day, lead = 3), "late" to due(-day), "soon" to due(2 * day, lead = 3), "also soon, b" to due(2 * day, lead = 3), "none" to due(null))
        assertEquals(listOf("late", "also soon, b", "soon", "far", "none"), Urgency.order(items, now, { it.second }, { it.first }).map { it.first })
    }

    @Test fun slippingTableAndWorkingSetOrdering() {
        val step = { action: String, dueIn: Long?, madeAgo: Long -> Slipping.Step(action, dueIn?.let { now + it }, now - madeAgo) }
        val hard = due(2 * day, lead = 3)
        val rows = listOf(
            Triple("in lead, nothing planned", Slipping.Plan(), true),
            Triple("future nudge", Slipping.Plan(nextNudgeMs = now + h), false),
            Triple("past nudge", Slipping.Plan(nextNudgeMs = now - h), true),
            Triple("recent step due now", Slipping.Plan(steps = listOf(step("check-in", -h, h))), false),
            Triple("hold never covers", Slipping.Plan(steps = listOf(step("hold", -h, h))), true),
            Triple("old step does not cover", Slipping.Plan(steps = listOf(step("check-in", -h, 2 * day))), true),
        )
        for ((name, plan, want) in rows) assertEquals(want, Slipping.isSlipping(hard, plan, now), name)
        assertFalse(Slipping.isSlipping(due(2 * day, hard = false, lead = 3), Slipping.Plan(), now))

        fun d(id: String, dueIn: Long, isHard: Boolean, lead: Int? = null, steps: List<Map<String, Any?>> = emptyList()) =
            mapOf("id" to id, "title" to id, "due_ms" to now + dueIn, "hard" to isHard, "crit" to 0, "lead_days" to lead, "steps" to steps, "vis" to "normal")
        val row = mapOf("ready" to json(1), "deadlines" to json(listOf(d("soft-far", 2 * day, false, 3), d("hard-late", -day, true), d("hard-lead", 2 * day, true, 3, listOf(mapOf("action" to "check-in", "due_ms" to now - h, "at_ms" to now - h))))))
        val ws = WorkingSetReader.fromRow(row, now, "c", "UTC")
        assertEquals(listOf("hard-late", "hard-lead", "soft-far"), ws.deadlines.map { it.id })
        assertTrue(ws.deadlines[0].slipping(now))
        assertFalse(ws.deadlines[1].slipping(now))
        assertEquals(listOf(3, 2, 1), ws.deadlines.map { it.urgency(now) })
    }
}
