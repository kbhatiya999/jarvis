package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 30/2.1 Urgency and slipping as code: a table for each, the skill's SLIPPING line compared with the code, the working-set read (every `[..N]` ordered, each deadline's own lead, a lower bound) and the
 * deadlines coming out most urgent first.
 */
class UrgencyTest {
    private val now = 1_800_000_000_000L
    private val h = 3_600_000L
    private val day = 24 * h

    private fun due(inMs: Long?, hard: Boolean = true, lead: Int? = null, crit: Int = 0, essential: Boolean = false) = Urgency.Due(inMs?.let { now + it }, hard, lead, crit, essential)

    @Test fun urgencyTable() {
        val rows = listOf(
            Triple("no time", due(null), 0),
            Triple("hard, far beyond its lead", due(10 * day, lead = 3), 0),
            Triple("hard, inside its lead", due(2 * day, lead = 3), 2),
            Triple("hard, due within a day whatever its lead", due(5 * h), 3),
            Triple("hard, overdue", due(-2 * day), 3),
            Triple("soft, beyond its lead", due(2 * day, hard = false, lead = 1), 0),
            Triple("soft, inside its lead", due(day / 2, hard = false, lead = 1), 1),
            Triple("soft, overdue", due(-h, hard = false), 1),
            Triple("soft overdue and critical", due(-h, hard = false, crit = 2), 2),
            Triple("soft overdue and essential", due(-h, hard = false, essential = true), 2),
            Triple("hard in lead and critical", due(2 * day, lead = 3, crit = 3), 3),
            Triple("critical with no time stays 0", due(null, crit = 3), 0),
            Triple("critical but beyond the lead stays 0", due(30 * day, hard = false, lead = 2, crit = 3), 0),
            Triple("never above 3", due(-day, crit = 3, essential = true), 3),
        )
        for ((name, d, want) in rows) assertEquals(want, Urgency.of(d, now), name)
    }

    @Test fun mostUrgentFirstThenNearestThenTitle() {
        val items = listOf("far" to due(10 * day, lead = 3), "late" to due(-day), "soon" to due(2 * day, lead = 3), "also soon, b" to due(2 * day, lead = 3), "none" to due(null))
        val ordered = Urgency.order(items, now, { it.second }, { it.first }).map { it.first }
        assertEquals(listOf("late", "also soon, b", "soon", "far", "none"), ordered)
    }

    @Test fun slippingTable() {
        val step = { action: String, dueIn: Long?, madeAgo: Long -> Slipping.Step(action, dueIn?.let { now + it }, now - madeAgo) }
        val hard = due(2 * day, lead = 3)
        val rows = listOf(
            Triple("in lead, nothing planned", Slipping.Plan(), true),
            Triple("a nudge still ahead is a plan", Slipping.Plan(nextNudgeMs = now + h), false),
            Triple("a nudge already past is not", Slipping.Plan(nextNudgeMs = now - h), true),
            Triple("a recent step due now covers it", Slipping.Plan(steps = listOf(step("check-in", -h, h))), false),
            Triple("a recent step with no time covers it", Slipping.Plan(steps = listOf(step("remind", null, h))), false),
            Triple("a hold never covers it", Slipping.Plan(steps = listOf(step("hold", -h, h))), true),
            Triple("a step older than a day does not", Slipping.Plan(steps = listOf(step("check-in", -h, 2 * day))), true),
            Triple("a step still in the future is not yet made good", Slipping.Plan(steps = listOf(step("check-in", h, h))), true),
        )
        for ((name, plan, want) in rows) {
            assertEquals(want, Slipping.isSlipping(hard, plan, now), name)
            assertEquals(want, Slipping.`is`(hard, plan, now), "$name (the plan's name)")
        }
        assertFalse(Slipping.isSlipping(due(2 * day, hard = false, lead = 3), Slipping.Plan(), now), "a soft deadline never slips")
        assertFalse(Slipping.isSlipping(due(10 * day, lead = 3), Slipping.Plan(), now), "beyond its lead")
        assertFalse(Slipping.isSlipping(due(null), Slipping.Plan(), now), "no time")
    }

    /** The code and the skill's SLIPPING line say the same: every condition of the line is in the Cypher the checks run, with the constants the code uses. */
    @Test fun slippingIsTheSkillsLine() {
        val line = SkillParts.Q_SLIPPING.text
        val match = Slipping.cypherMatch()
        assertTrue(match.startsWith("MATCH (n:Want) WHERE") && "RETURN" !in match && "{{TZ}}" !in match)
        for (condition in listOf(
            "n.status = 'active'", "n.due_kind = 'hard'", ">= n.due_at - duration({days: coalesce(n.lead_days, 0)})",
            "(n.next_nudge_at IS NULL OR n.next_nudge_at <= datetime(", "m.action <> 'hold'", "(m.due_at IS NULL OR m.due_at <= datetime(", "duration('P1D')",
        )) {
            assertTrue(condition in line.replace("{{TZ}}", "'UTC'"), "the skill's line has: $condition")
            assertTrue(condition in match, "the checks run: $condition")
        }
    }

    @Test fun everyCappedCollectIsOrderedFirst() {
        val blocks = WorkingSetReader.QUERY.split("\nCALL {").drop(1)
        var capped = 0
        for (b in blocks) {
            if (Regex("""\)\[\.\.\d+]\s+AS""").containsMatchIn(b)) {
                capped++
                assertTrue("ORDER BY" in b.substringBefore("RETURN collect"), "30/2.1 a block with [..N] orders first: ${b.take(90)}")
            }
        }
        assertTrue(capped >= 9, "the read still caps its lists ($capped)")
    }

    @Test fun deadlinesUseTheirOwnLeadAndAreBoundedBelow() {
        val block = WorkingSetReader.QUERY.substringAfter("MATCH (n:Want) WHERE (n:Project OR n:Task) AND n.status = 'active'").substringBefore("AS deadlines")
        assertTrue("P3D" !in block, "the constant 3-day window is gone")
        assertTrue("coalesce(n.lead_days, ${WorkingSetReader.DEADLINE_DEFAULT_LEAD_DAYS})" in block, "each deadline's own lead")
        assertTrue("datetime() - duration({days: ${WorkingSetReader.DEADLINE_OVERDUE_DAYS}})" in block, "old overdue tasks are bounded")
        for (field in listOf("lead_days:", "crit:", "essential:", "nudge_ms:", "steps:")) assertTrue(field in block, "the read carries $field")
        assertTrue("window_ms:" in WorkingSetReader.QUERY, "the pending Move's window is read")
    }

    @Test fun theWorkingSetOrdersDeadlinesMostUrgentFirstAndCarriesWhatSlippingNeeds() {
        fun d(id: String, dueIn: Long, hard: Boolean, lead: Int? = null, steps: List<Map<String, Any?>> = emptyList()) =
            mapOf("id" to id, "title" to id, "due_ms" to now + dueIn, "hard" to hard, "crit" to 0, "lead_days" to lead, "steps" to steps, "vis" to "normal")
        val row = mapOf("ready" to json(1), "deadlines" to json(listOf(d("soft-far", 2 * day, false, 3), d("hard-late", -day, true), d("hard-lead", 2 * day, true, 3, listOf(mapOf("action" to "check-in", "due_ms" to now - h, "at_ms" to now - h))))))
        val ws = WorkingSetReader.fromRow(row, now, "c", "UTC")
        assertEquals(listOf("hard-late", "hard-lead", "soft-far"), ws.deadlines.map { it.id })
        assertTrue(ws.deadlines[0].slipping(now), "overdue, hard, no step")
        assertFalse(ws.deadlines[1].slipping(now), "a step from the last hour covers it")
        assertEquals(listOf(3, 2, 1), ws.deadlines.map { it.urgency(now) })
    }
}
