package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 30/2.2 The contract object against the skill's text, the conformance checks (pure findings, one line, the live checks and the counts read share one `MATCH`), and the conflict flag that no longer fires for
 * every step Gemini applies.
 */
class ContractTest {
    private val skill = SkillParts.ALL.joinToString("\n") { it.text }
    private val t0 = 1_800_000_000_000L

    private fun inSkill(list: List<String>) = list.joinToString("|") in skill

    @Test fun everyListIsWrittenInTheSkillInTheSameWords() {
        assertTrue(inSkill(Contract.WANT_STATUSES), "Want.status")
        assertTrue(inSkill(Contract.DUE_KINDS), "due_kind")
        assertTrue(inSkill(Contract.EVENT_TYPES), "Event.type")
        assertTrue(inSkill(Contract.MOVE_ACTIONS), "Move.action")
        assertTrue(inSkill(Contract.MOVE_ORIGINS), "Move.origin")
        assertTrue(inSkill(Contract.MOVE_OUTCOMES), "Move.outcome")
        assertTrue(inSkill(Contract.CAPTURE_STATUSES), "Capture.status")
        assertTrue(inSkill(Contract.PHONE_CHANGE_STATUSES), "PhoneChange.status")
        assertTrue(inSkill(Contract.PHONE_CHANGE_KINDS), "PhoneChange.kind")
        assertTrue("criticality 0-3" in skill && Contract.CRITICALITY == 0..3, "criticality")
        assertTrue("by: {{BY}}" in skill && "gemini:" in SkillText.gemini(), "the stamp is written by the skill")
        assertTrue("'${Contract.PHONE_BY}'" in skill, "the phone's own `by`")
        assertTrue(Contract.CLOSING_RESULTS.all { it in Contract.EVENT_TYPES } && "NOT e.type IN ['done','skipped','missed']" in skill, "a report closes a routine day: done, skipped, missed")
    }

    @Test fun theStampFormat() {
        assertEquals("gemini:${SkillText.SKILL_VERSION}", Contract.geminiBy(SkillText.SKILL_VERSION))
        assertTrue(Contract.isGeminiBy("gemini:11") && Contract.isGeminiBy("gemini:8"))
        assertFalse(Contract.isGeminiBy("gemini:") || Contract.isGeminiBy("phone") || Contract.isGeminiBy(null) || Contract.isGeminiBy("phone-skill"))
        assertEquals(11, Contract.geminiVersion("gemini:11")); assertNull(Contract.geminiVersion("phone"))
    }

    @Test fun findingsAreInTheOrderOfTheRulesAndNameTheSkillWhenItIsNotIdentified() {
        val c = ContractCounts(stepsPastWindow = 36, staleNudges = 26, pendingHolds = 45, unknownCaptureStatus = 16, unstampedRecent = 21, hardNoStep = 2, routinesNoWindow = 18)
        assertEquals(
            "Memory health: 36 steps past their time, 26 stale nudges, 45 pending holds, 16 captures with a status the skill does not know, 21 recent writes with no stamp, 2 hard deadlines in lead with no step, 18 routines with no window, Gemini skill not identified",
            ContractCheck.line(c, null),
        )
        assertEquals("Memory health: 2 hard deadlines in lead with no step", ContractCheck.line(ContractCounts(hardNoStep = 2), "gemini:11"))
        assertEquals("Memory health: all clear", ContractCheck.line(ContractCounts(), "gemini:11"))
        assertEquals(ContractCheck.specs.map { it.key }, ContractCheck.specs.map { it.key }.distinct(), "one spec per key")
    }

    @Test fun theCountsComeFromTheRowAndAnOldRowSaysNothing() {
        val row = mapOf("ready" to json(1), "c_steps_past_window" to json(36), "c_stale_nudges" to json(26), "c_hard_no_step" to json(2))
        val ws = WorkingSetReader.fromRow(row, t0, "c", "UTC")
        assertEquals(ContractCounts(stepsPastWindow = 36, staleNudges = 26, hardNoStep = 2), ws.contract)
        assertNull(WorkingSetReader.fromRow(mapOf("ready" to json(1)), t0, "c", "UTC").contract, "a copy saved before the counts existed is not 'all clear'")
    }

    /** One text per rule: the count the working set reads, the ids the live check lists and Today's phrase all come from the same spec, and the read carries each. */
    @Test fun theLiveChecksAndTheCountsShareOneMatch() {
        assertEquals(ContractCheck.specs.size, IntegrityChecks.contract.size)
        for ((spec, check) in ContractCheck.specs.zip(IntegrityChecks.contract)) {
            assertEquals("${spec.match} RETURN n.id AS id", check.cypher, spec.key)
            assertTrue("CALL { ${spec.match} RETURN count(n) AS ${spec.column} }" in WorkingSetReader.QUERY, "the read counts ${spec.key}")
            assertTrue(", ${spec.column}" in WorkingSetReader.QUERY.substringAfterLast("RETURN ready"), "and returns it")
            assertTrue("RETURN" !in spec.match && spec.match.startsWith("MATCH"), spec.key)
        }
        assertTrue(IntegrityChecks.contract.none { it in IntegrityChecks.all }, "drift is measured, not part of the importer's checks")
        val counts = ContractCheck.countCalls() + ContractCheck.columns()
        assertTrue("n.text" !in counts && "n.title" !in counts && "n.body" !in counts && "transcript" !in counts, "counts only: no text is selected")
    }

    @Test fun theUnknownCaptureStatusRuleIsTheSkillsList() {
        val rule = ContractCheck.specs.first { it.key == ContractCheck.UNKNOWN_CAPTURE_STATUS }.match
        for (s in Contract.CAPTURE_STATUSES) assertTrue("'$s'" in rule)
        assertFalse("'sorted'" in rule, "`sorted` (16 in the graph) is outside the contract")
    }

    // ---- the conflict flag

    private fun base(step: Intention) = WorkingSet(
        readAt = t0, connection = "c", tz = "UTC", ready = true, profile = emptyMap(), intentions = listOf(step), sections = JsonObject(emptyMap()),
        unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null,
    )

    private fun later(id: String, untilMs: Long, at: Long) =
        PhoneChange("c1", at, ChangeKind.LATER, ChangeTarget(id, "x", "T"), mapOf(PhoneChange.UNTIL to untilMs.toString()), "why", "today")

    /** The graph's steps carry no `by`: a step Gemini wrote after the entry, at the minute the entry asked for, is the entry applied, not a conflict. */
    @Test fun anUnstampedStepAtTheAskedMinuteIsNotAConflict() {
        val asked = t0 + 3_600_000L
        val unstamped = base(Intention("w1", "Call", asked + 5_000, "remind", "r", "m9", "normal", null, createdMs = t0 + 1_000))
        assertTrue(Overlay.apply(unstamped, listOf(later("w1", asked, t0)), t0).conflicts.isEmpty(), "30/2.2 same minute, no stamp: not a conflict")
        val elsewhere = base(Intention("w1", "Call", asked + 2 * 60_000L, "remind", "r", "m9", "normal", null, createdMs = t0 + 1_000))
        assertEquals(setOf("c1"), Overlay.apply(elsewhere, listOf(later("w1", asked, t0)), t0).conflicts, "a different minute is Gemini's newer word")
        val stamped = base(Intention("w1", "Call", asked, "remind", "r", "m9", "normal", "gemini:11", createdMs = t0 + 1_000))
        assertTrue(Overlay.apply(stamped, listOf(later("w1", asked, t0)), t0).conflicts.isEmpty())
    }

    /** 30/7.1 The stamp of the skill that wrote the graph comes from the Contract node (the scan of Events and Moves for `by` is gone). */
    @Test fun theGeminiStampComesFromTheContractNode() {
        val q = WorkingSetReader.QUERY
        val line = q.lines().first { "gemini_by" in it }
        assertTrue("c.skill_version" in line && "'gemini:'" in line, "30/7.1 the stamp is the contract's: $line")
        assertTrue("(c:Contract {id: 'contract'})" in q && "e:Event OR e:Move" !in q, "30/7.1 no scan of by")
        assertNotNull(Contract.GEMINI_BY_PREFIX)
    }

    /** 42/2.3 Skill v19 adds `F_DAY_PLAN`, `SHAPE_APPLY_REORG_HORIZON`, `:Want.time_anchor`, and durable `Person.anchors` preservation without bumping `SCHEMA_VERSION`. */
    @Test fun dayPlanContractAndSkill19Shapes() {
        assertEquals(6, Contract.SCHEMA_VERSION)
        assertEquals(24, Contract.EXPECTED_SKILL_VERSION)
        assertEquals("day_plan", Contract.F_DAY_PLAN)
        assertTrue(Contract.F_DAY_PLAN in Contract.FEATURES)
        assertEquals(19, Contract.FEATURE_SINCE[Contract.F_DAY_PLAN])
        assertFalse(Contract.supports(Contract.Handshake(18, 5, Contract.FEATURES.toSet(), null), Contract.F_DAY_PLAN))
        assertFalse(Contract.supports(Contract.Handshake(19, 5, Contract.FEATURES.toSet() - Contract.F_DAY_PLAN, null), Contract.F_DAY_PLAN))
        assertTrue(Contract.supports(Contract.Handshake(19, 5, Contract.FEATURES.toSet(), null), Contract.F_DAY_PLAN))

        assertTrue(SkillParts.SHAPE_APPLY_REORG_HORIZON in SkillParts.SHAPES)
        assertTrue(SkillParts.SHAPE_APPLY_REORG_HORIZON.geminiOnly)
        val horizonCypher = SkillParts.SHAPE_APPLY_REORG_HORIZON.text
        assertTrue("v.op IN ['set_horizon']" in horizonCypher && "w.horizon = v.to" in horizonCypher && "w.time_anchor" in horizonCypher && "w.phone_applied_at = now" in horizonCypher)
        assertTrue(".horizon" in SkillParts.SHAPE_REORG_SNAPSHOT.text && ".time_anchor" in SkillParts.SHAPE_REORG_SNAPSHOT.text)
        assertTrue("apply reorg horizon" in SkillParts.FILING_PHONE_CHANGES.text)
        assertTrue("p.anchors AS anchors" in SkillText.PROFILE_QUERY)
        assertTrue("p.anchors" in SkillParts.SHAPE_BASICS.text && "Person {id:'me'}.anchors" in SkillParts.ASK_BASICS.text)
    }

    /** Skill v20 adds `F_BATCH_UNWIND`, 100-item phone change / 50-item reorg & capture batching, and 4 `UNWIND` filing shapes without bumping `SCHEMA_VERSION`. */
    @Test fun batchUnwindContractAndSkill20Shapes() {
        assertEquals(6, Contract.SCHEMA_VERSION)
        assertEquals(24, Contract.EXPECTED_SKILL_VERSION)
        assertEquals("batch_unwind", Contract.F_BATCH_UNWIND)
        assertTrue(Contract.F_BATCH_UNWIND in Contract.FEATURES)
        assertEquals(20, Contract.FEATURE_SINCE[Contract.F_BATCH_UNWIND])
        assertFalse(Contract.supports(Contract.Handshake(19, 5, Contract.FEATURES.toSet(), null), Contract.F_BATCH_UNWIND))
        assertFalse(Contract.supports(Contract.Handshake(20, 5, Contract.FEATURES.toSet() - Contract.F_BATCH_UNWIND, null), Contract.F_BATCH_UNWIND))
        assertTrue(Contract.supports(Contract.Handshake(20, 5, Contract.FEATURES.toSet(), null), Contract.F_BATCH_UNWIND))

        val batchShapes = listOf(SkillParts.SHAPE_BATCH_SAID, SkillParts.SHAPE_BATCH_TASKS, SkillParts.SHAPE_BATCH_NOTES, SkillParts.SHAPE_SETTLE_CAPTURES)
        for (shape in batchShapes) {
            assertTrue(shape in SkillParts.SHAPES, shape.id)
            assertTrue(shape.geminiOnly, shape.id)
            assertEquals(setOf("items"), Templates.parameters(shape), shape.id)
        }
        assertTrue("LIMIT 50" in SkillParts.Q_CAPTURES.text && "left(coalesce(c.transcript, ''), 1200) AS transcript" in SkillParts.Q_CAPTURES.text)
        assertTrue("LIMIT 100" in SkillParts.Q_PHONE_CHANGES.text)
        assertTrue("at most 15 tool calls" in SkillParts.TOOLS_GEMINI)
    }

    /** 47/2.x Skill v21 adds `F_ITEM_CODES`, `nudge_planned`, `:Counter` allocation, PARA `t2p`/`p2t`/`MOVE` fixes, and `set_fit`/`wait_for`/`add_task`. */
    @Test fun itemCodesContractAndSkill21Shapes() {
        assertEquals(6, Contract.SCHEMA_VERSION)
        assertEquals(24, Contract.EXPECTED_SKILL_VERSION)
        assertEquals("item_codes", Contract.F_ITEM_CODES)
        assertTrue(Contract.F_ITEM_CODES in Contract.FEATURES)
        assertEquals(21, Contract.FEATURE_SINCE[Contract.F_ITEM_CODES])
        assertTrue("nudge_planned" in Contract.EVENT_TYPES)
        assertFalse(Contract.supports(Contract.Handshake(20, 5, Contract.FEATURES.toSet(), null), Contract.F_ITEM_CODES))
        assertTrue(Contract.supports(Contract.Handshake(21, 5, Contract.FEATURES.toSet(), null), Contract.F_ITEM_CODES))
        for (shape in listOf(SkillParts.SHAPE_APPLY_REORG_FIT, SkillParts.SHAPE_APPLY_REORG_WAIT_FOR, SkillParts.SHAPE_APPLY_REORG_ADD_TASK)) {
            assertTrue(shape in SkillParts.SHAPES && shape.geminiOnly, shape.id)
            assertEquals(emptySet(), Templates.parameters(shape), shape.id)
        }
        assertTrue("REMOVE w:Task:Note SET w:Project" in SkillParts.SHAPE_APPLY_REORG_CONVERT.text)
        assertTrue("REMOVE w:Project SET w:Task:Note" in SkillParts.SHAPE_APPLY_REORG_CONVERT.text)
        assertTrue("SERVES" in SkillParts.SHAPE_APPLY_REORG_MOVE.text)
    }

    /** 52/1.1 + 52/3.x Skill v22 adds `F_PREP_LEAD`, holistic PARA read/audit queries, Routine/Appointment/Obstacle creation shapes, Note-to-Routine conversion, and direct moveHome. */
    @Test fun prepLeadContractAndSkill22Shapes() {
        assertEquals(6, Contract.SCHEMA_VERSION)
        assertEquals(24, Contract.EXPECTED_SKILL_VERSION)
        assertEquals("prep_lead", Contract.F_PREP_LEAD)
        assertTrue(Contract.F_PREP_LEAD in Contract.FEATURES)
        assertEquals(22, Contract.FEATURE_SINCE[Contract.F_PREP_LEAD])
        assertFalse(Contract.supports(Contract.Handshake(21, 5, Contract.FEATURES.toSet(), null), Contract.F_PREP_LEAD))
        assertTrue(Contract.supports(Contract.Handshake(22, 5, Contract.FEATURES.toSet(), null), Contract.F_PREP_LEAD))

        for (p in listOf(
            SkillParts.SHAPE_FILE_ROUTINE,
            SkillParts.SHAPE_FILE_APPOINTMENT,
            SkillParts.SHAPE_FILE_OBSTACLE,
            SkillParts.SHAPE_CONVERT_NOTE_TO_ROUTINE,
            SkillParts.SHAPE_MOVE_HOME,
        )) {
            assertTrue(p in SkillParts.SHAPES && p.geminiOnly, p.id)
        }
        for (q in listOf(SkillParts.Q_PARA_ALL, SkillParts.Q_AUDIT)) {
            assertTrue(q in SkillParts.QUERIES && q.geminiOnly, q.id)
        }
        assertTrue("n.rrule IS NOT NULL" in SkillParts.Q_TODAY_2.text && "n.prep_lead_min AS prep_lead_min" in SkillParts.Q_TODAY_2.text)
        assertTrue("r.prep_lead_min = \$prep_lead_min" in SkillParts.SHAPE_ROUTINE.text)
        assertTrue("EVERY Neo4j write session" in SkillParts.SHAPE_PHONE_SYNCED.text)
        assertTrue("Q_PARA_ALL" in SkillParts.CHARTER_CLEANSE.text && "Q_AUDIT" in SkillParts.CHARTER_CLEANSE.text)
        assertTrue(":Routine:Want:Note" in SkillParts.CHARTER_KINDS.text && "GOVERNS" in SkillParts.CHARTER_KINDS.text)
    }

    /** 56/1.1 + 56/3.x Skill v23 adds `F_AUDIT`, `@jarvis audit`, GTD+PARA `Q_AUDIT`, enriched `Q_PARA_ALL`, and direct Collapse/Expand/Mark shapes. */
    @Test fun auditContractAndSkill23Shapes() {
        assertEquals(6, Contract.SCHEMA_VERSION)
        assertEquals(24, Contract.EXPECTED_SKILL_VERSION)
        assertEquals("audit_toolkit", Contract.F_AUDIT)
        assertTrue(Contract.F_AUDIT in Contract.FEATURES)
        assertEquals(23, Contract.FEATURE_SINCE[Contract.F_AUDIT])
        assertFalse(Contract.supports(Contract.Handshake(22, 5, Contract.FEATURES.toSet(), null), Contract.F_AUDIT))
        assertTrue(Contract.supports(Contract.Handshake(23, 5, Contract.FEATURES.toSet(), null), Contract.F_AUDIT))

        assertTrue(SkillParts.ASK_AUDIT in SkillParts.ASK && SkillParts.ASK_AUDIT.geminiOnly)
        for (p in listOf(
            SkillParts.SHAPE_MARK_AUDIT,
            SkillParts.SHAPE_CLEAR_AUDIT,
            SkillParts.SHAPE_MERGE_NODES,
            SkillParts.SHAPE_CONVERT_WANT,
            SkillParts.SHAPE_PAUSE_RESUME,
            SkillParts.SHAPE_END_AND_ARCHIVE,
        )) {
            assertTrue(p in SkillParts.SHAPES && p.geminiOnly, p.id)
        }
        for (field in listOf("last_event_at:", "audit_mark:", "audit_reason:", "audit_at:", "open_ended:")) {
            assertTrue(field in SkillParts.Q_PARA_ALL.text, "Q_PARA_ALL missing $field")
        }
        for (bucket in listOf("stale_inbox_notes", "project_no_serves", "stalled_projects", "project_no_date", "zombie_deadlines", "dead_routines", "stale_waiting", "obstacles_without_protocol", "marked_for_audit")) {
            assertTrue(bucket in SkillParts.Q_AUDIT.text, "Q_AUDIT missing $bucket")
        }
        assertTrue("(t:Task OR t:Routine) AND t.status IN ['active', 'waiting']" in ContractCheck.specs.first { it.key == ContractCheck.PROJECT_NO_TASK }.match)
        assertTrue("n.target_per_period IS NULL AND n.every_days IS NULL" in ContractCheck.specs.first { it.key == ContractCheck.FORMING_NO_SCHEDULE }.match)
        assertTrue("n.target_per_period IS NULL AND n.every_days IS NULL" in ContractCheck.specs.first { it.key == ContractCheck.ROUTINES_NO_WINDOW }.match)
    }
}
