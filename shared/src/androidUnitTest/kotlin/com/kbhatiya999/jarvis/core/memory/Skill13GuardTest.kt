package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 31/1.3, 4.1, 4.2, 5.2, 5.3, 5.4 Skill 13 as text: R1 to R5, the five rhythms, the result for another day, the reorg apply scripts (source guards: what each may touch, that none deletes a node, that each is
 * checked, bounded and settles its entries), the pause rule in the queries, and the handshake that keeps the new features off until the skill is pasted. The scripts themselves run in [ReorgLiveTest].
 */
class Skill13GuardTest {
    private val gemini = SkillText.gemini()
    private val applies = listOf(
        SkillParts.SHAPE_APPLY_REORG_END, SkillParts.SHAPE_APPLY_REORG_PAUSE, SkillParts.SHAPE_APPLY_REORG_CONVERT, SkillParts.SHAPE_APPLY_REORG_MOVE,
        SkillParts.SHAPE_APPLY_REORG_AREA, SkillParts.SHAPE_APPLY_REORG_TIME, SkillParts.SHAPE_APPLY_REORG_ROUTINE, SkillParts.SHAPE_APPLY_REORG_HORIZON,
        SkillParts.SHAPE_APPLY_REORG_FIT, SkillParts.SHAPE_APPLY_REORG_WAIT_FOR, SkillParts.SHAPE_APPLY_REORG_ADD_TASK, SkillParts.SHAPE_APPLY_REORG_UNDO,
    )
    private fun statement(p: SkillPart) = p.text.substring(p.text.indexOf("MATCH (p:PhoneChange")).substringBefore("   (ids applied")

    @Test fun everyReorgScriptIsOneCheckedBoundedStatementThatSettlesItsEntries() {
        for (p in applies) {
            val q = statement(p)
            assertTrue(p.geminiOnly && p.text.take(40) in gemini, "${p.id} is for Gemini alone")
            assertTrue(q.startsWith("MATCH (p:PhoneChange {status: 'new', kind: 'reorg'})"), "${p.id} reads only waiting reorg entries")
            assertTrue("ORDER BY p.at LIMIT 50" in q, "${p.id}: the oldest 50")
            assertTrue("<= p.at" in q || "g IS NOT NULL" in q, "${p.id}: unchanged since the entry's at (or an applied group)")
            assertTrue("p.status = 'applied'" in q && "p.settled_by = {{BY}}" in q, "${p.id} settles")
            assertTrue(q.trimEnd().endsWith("AS applied, collect(CASE WHEN ok THEN null ELSE p.id END) AS left"), "${p.id} returns the ids applied and left")
            assertTrue(Cypher.writesData(q), p.id)
            assertFalse(Regex("DETACH DELETE|DELETE (n|w|a|c|x|m|p|e)\\b|DELETE \\w+\\)? *(MATCH|RETURN)").containsMatchIn(q.replace("FOREACH (r IN", "")) && Regex("DETACH").containsMatchIn(q), "${p.id} deletes no node")
            assertFalse("DETACH" in q, "${p.id}: no node is ever deleted")
            assertTrue("'status': 'new'" !in q && "{{TZ}}" in q, p.id)
        }
        // every DELETE is of a relationship held in a variable r or s
        for (p in applies) for (m in Regex("DELETE (\\w+)").findAll(statement(p))) assertTrue(m.groupValues[1] in setOf("r", "s"), "${p.id} deletes ${m.groupValues[1]}")
    }

    @Test fun eachScriptNamesTheOpsItAppliesAndTheSnapshotRunsFirstAndSkipsUndo() {
        val ops = mapOf(
            SkillParts.SHAPE_APPLY_REORG_END to listOf("terminate", "retire", "drop"), SkillParts.SHAPE_APPLY_REORG_PAUSE to listOf("pause", "resume"),
            SkillParts.SHAPE_APPLY_REORG_CONVERT to listOf("convert", "only_reminder"), SkillParts.SHAPE_APPLY_REORG_MOVE to listOf("move"), SkillParts.SHAPE_APPLY_REORG_AREA to listOf("merge_area"),
            SkillParts.SHAPE_APPLY_REORG_TIME to listOf("move_date", "move_step"), SkillParts.SHAPE_APPLY_REORG_ROUTINE to listOf("reschedule"), SkillParts.SHAPE_APPLY_REORG_HORIZON to listOf("set_horizon"),
            SkillParts.SHAPE_APPLY_REORG_FIT to listOf("set_fit"), SkillParts.SHAPE_APPLY_REORG_WAIT_FOR to listOf("wait_for"), SkillParts.SHAPE_APPLY_REORG_ADD_TASK to listOf("add_task"),
            SkillParts.SHAPE_APPLY_REORG_UNDO to listOf("undo"),
        )
        for ((p, list) in ops) assertTrue(list.all { "'$it'" in statement(p) }, p.id)
        val all = ReorgRequest.Op.entries.filter { it.scripted && it.feature != Contract.F_GOALS }.map { it.wire }.toSet()
        assertEquals(all, ops.values.flatten().toSet(), "every scripted non-goal op of the phone has a script, and no other")
        val snap = statement(SkillParts.SHAPE_REORG_SNAPSHOT)
        assertTrue("v.op <> 'undo'" in snap && "group: p.id" in snap && "was: apoc.convert.toJson" in snap && "NOT EXISTS" in snap, "a snapshot per group, once, never of an undo")
        val filing = SkillParts.FILING_PHONE_CHANGES.text
        assertTrue("reorg snapshot once" in filing && "apply reorg end, pause, convert, move, area, time, reschedule, undo" in filing)
    }

    @Test fun endingSetsTheStatusForRealAndPausingUsesWaitingWithAWakeTime() {
        val end = statement(SkillParts.SHAPE_APPLY_REORG_END)
        assertTrue("w.status = 'dropped'" in end && "SET c.status = CASE" in end && "w.next_nudge_at = null" in end && "o.status = 'resolved'" in end && "all(c IN kids WHERE c.id IN split(coalesce(v.ids, ''), ','))" in end, "status really set, nudges cleared, only the ids the person saw")
        assertTrue("NOT EXISTS { MATCH (o)-[:BLOCKS]->(x) WHERE x <> w }" in end, "an Obstacle that blocks something else is left")
        val pause = statement(SkillParts.SHAPE_APPLY_REORG_PAUSE)
        assertTrue("waiting_on = CASE v.op WHEN 'pause' THEN 'paused'" in pause && "x.next_nudge_at = null" in pause && "x.window_end = null" in pause)
        for (q in listOf(SkillParts.Q_TODAY_3, SkillParts.Q_SLIPPING, SkillParts.Q_CHECKIN, SkillParts.Q_TODAY_2)) assertTrue("n.status = 'waiting' AND n.wake_at <= datetime()" in q.text, "${q.id}: a pause that has ended is active again")
        assertTrue("n.pause_until" in SkillParts.Q_TODAY_2.text && "n.ends_on" in SkillParts.Q_TODAY_2.text)
    }

    @Test fun theRulesRemindersAndRhythmsAreInTheSkill() {
        val kinds = SkillParts.CHARTER_KINDS.text
        for (r in listOf("R1", "R2", "R3", "R4", "R5")) assertTrue(r in kinds, r)
        assertTrue("never the want's due_at" in kinds && "'hard' only when the person says something is due" in kinds.replace("due_kind is ", ""), "R1 and R2")
        assertTrue("due_kind 'none'" in SkillParts.SHAPE_FILE_TASK.text, "a reminder is filed with due_kind none (the phone lanes too)")
        assertFalse("forming Routine" in SkillParts.CHARTER_A2_A4.text, "A4 no longer makes a forming Routine")
        val routines = SkillParts.CHARTER_ROUTINES.text
        for (w in listOf("FIVE RHYTHMS", "target_per_period", "every_days", "never missed", "pause_until", "ends_on", "count 2")) assertTrue(w in routines, w)
        for (f in listOf("target_per_period", "every_days", "every_from", "on_miss", "pause_until", "ends_on", "days_allowed")) assertTrue(f in SkillParts.SHAPE_ROUTINE.text && f in SkillParts.GRAPH_RHYTHM.text, f)
        val on = SkillParts.SHAPE_RESULT_ON.text
        assertTrue("date(§day)".replace('§', '$') in on && "e.count" in on && "never written as missed" in on)
        assertTrue("v.for_date" in SkillParts.SHAPE_APPLY_RESULT.text && "toInteger(v.count)" in SkillParts.SHAPE_APPLY_RESULT.text)
        assertTrue("for_date" in SkillParts.GRAPH_PHONE_CHANGE.text && "reorg" in SkillParts.GRAPH_PHONE_CHANGE.text)
    }

    /** The "call DKB" case under R1: a reminder is a Task with no deadline, so nothing climbs and the Stuck card never shows. */
    @Test fun callDkbUnderR1HasNoDeadlineAndNothingToClimb() {
        val reminder = Urgency.Due(dueMs = null, hard = false)
        assertEquals(0, Urgency.of(reminder, StructureTestKit.NOW + 30 * StructureTestKit.DAY), "no deadline: urgency 0 for ever")
        assertEquals(3, Urgency.of(Urgency.Due(StructureTestKit.DKB_DUE, true), StructureTestKit.NOW), "the old write: a hard deadline in the past is 3 for ever (what R1 prevents)")
        val ws = StructureTestKit.ws(deadlines = emptyList())
        assertTrue(Climb.cards(Ledger(), ws, StructureTestKit.NOW).none { it.id == "dkb" })
        assertTrue("one remind step with a window_end" in SkillParts.CHARTER_KINDS.text)
    }

    @Test fun theNewFeaturesStayOffUntilTheSkillIs13AndTheNodeListsThem() {
        val new = listOf(Contract.F_ROUTINE_RHYTHMS, Contract.F_RESULT_FOR_DATE, Contract.F_REORG, Contract.F_PAUSE, Contract.F_UNDO)
        for (f in new) {
            assertEquals(13, Contract.FEATURE_SINCE[f], f)
            assertFalse(Contract.supports(Contract.Handshake(12, 2, Contract.FEATURES.toSet(), null), f), "a skill 12 handshake does not turn $f on")
            assertFalse(Contract.supports(Contract.Handshake(13, 3, Contract.FEATURES.toSet() - f, null), f), "not listed: $f")
            assertTrue(Contract.supports(Contract.Handshake(13, 3, Contract.FEATURES.toSet(), null), f), f)
        }
        assertTrue("c.features = [" in SkillParts.SHAPE_CONTRACT.text && new.all { "'$it'" in SkillParts.SHAPE_CONTRACT.text }, "the handshake statement lists them")
        assertEquals(5, Contract.SCHEMA_VERSION)
    }
}
