package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 30/7.2 The plan record, 30/7.3 outcomes in the skill and 30/7.4 routines as schedules: what the skill text says and what the shapes write. */
class SkillPlanRecordTest {
    private val gemini get() = SkillText.gemini()

    /** 30/7.2 A planned step carries window_end, fit and by, in the shape the phone binds too. */
    @Test fun aPlannedStepCarriesTheRecord() {
        for (s in listOf(SkillParts.SHAPE_PLAN_STEP, SkillParts.SHAPE_POSTPONE)) {
            val q = Templates.cypher(s)
            for (f in listOf("window_end =", "fit =")) assertTrue(f in q, "${s.id} writes $f")
            assertTrue("by = {{BY}}" in q || "by: {{BY}}" in q, "${s.id} writes by")
        }
        assertEquals(setOf("want", "action", "what", "fit"), Templates.parameters(SkillParts.SHAPE_PLAN_STEP))
        val b = Templates.bind(SkillParts.SHAPE_PLAN_STEP, "UTC", "phone-skill", mapOf("want" to "w", "action" to "remind", "what" to "x", "fit" to "calls"), atMs = 5)
        assertEquals("calls", b.params["fit"]!!.toString().trim('"'))
    }

    /** 30/7.2 The plan record's words: the step-time table, at most three an hour, no step in the quiet window, a want's close clears its nudge properties, a hold is an Event. */
    @Test fun thePlanRecordIsInTheSkillInWords() {
        val t = SkillParts.CHARTER_PLAN.text
        for (w in listOf("window_end", "fit", "09:00", "18:00", "three are already planned in its hour", "quiet window", "clears next_nudge_at and window_end in the same write", "Write no nudge_* Event")) assertTrue(w in t, w)
        assertTrue("STEP LOAD" in t && SkillParts.Q_STEP_LOAD.text.contains(">= 3"))
        assertTrue(SkillParts.CHARTER_PLAN.geminiOnly)
    }

    /** 30/7.2 Closing a want clears its nudge properties: result done does it in the same write, as end a want already does; a hold logs a nudge_hold Event. */
    @Test fun closingAWantClosesItsMoves() {
        val r = Templates.cypher(SkillParts.SHAPE_RESULT)
        assertTrue("w.next_nudge_at = null, w.window_end = null" in r)
        assertTrue("w.next_nudge_at = null, w.window_end = null" in SkillParts.SHAPE_END_WANT.text)
        assertFalse("'nudge_" in r)
        assertFalse("'nudge_" in Templates.cypher(SkillParts.SHAPE_PLAN_STEP))
        assertFalse(":Event" in Templates.cypher(SkillParts.SHAPE_PLAN_STEP))
    }

    /** 30/7.4 Routines: the skill writes the routine's own fields, never plans a separate nudge node per day, and `essential` and `time_anchor` are the names both sides use; `anchor` and `offset_min` are gone. */
    @Test fun routinesAreSchedulesNotMoves() {
        val q = Templates.cypher(SkillParts.SHAPE_ROUTINE)
        for (f in listOf("r.days", "r.rrule", "r.win_start", "r.win_end", "r.time_anchor", "r.essential")) assertTrue(f in q, f)
        assertEquals(setOf("routine", "days", "rrule", "win_start", "win_end", "prep_lead_min", "time_anchor", "essential", "target", "period", "days_allowed", "every_days", "every_from", "on_miss", "pause_until", "ends_on"), Templates.parameters(SkillParts.SHAPE_ROUTINE))
        assertTrue("An existing routine holds its schedule" in SkillParts.CHARTER_ROUTINES.text && "Never plan a separate nudge node for a routine-day" in SkillParts.CHARTER_ROUTINES.text)
        assertFalse(Regex("\\banchor\\b").containsMatchIn(gemini.replace("time_anchor", "")), "anchor is gone")
        assertFalse("offset_min" in gemini)
        assertTrue("n.time_anchor" in SkillParts.Q_TODAY_2.text)
        // the app reads the same names
        val ws = com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.QUERY
        assertTrue("time_anchor" in ws && "essential" in ws)
    }

    /** 30/7.1 and 30/7.2 The new parts are for Gemini and the handshake is read first; no phone lane carries them. */
    @Test fun theNewPartsAreGeminiOnlyAndTheVersionIsThirteen() {
        val ids = listOf("graph.contract", "shape.contract", "shape.routine", "charter.plan", "charter.routines", "ask.contract", "query.contractAge", "query.stepLoad") + SkillParts.SHAPES.map { it.id }.filter { it.startsWith("shape.apply") }
        for (id in ids) assertTrue(SkillParts.ALL.single { it.id == id }.geminiOnly, id)
        for (lane in Lane.entries) { val t = SkillKit.compose(lane, "UTC", "", "now", 8, false); assertFalse("THE PLAN RECORD" in t || "Contract {id" in t, "$lane") }
        assertEquals("25", SkillText.SKILL_VERSION)
    }
}
