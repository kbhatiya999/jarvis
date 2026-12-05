package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 14/2.5: the planned talks and reminders are a filtered nudge list Gemini chose, not the truth. The rule is in the skill, in the words every reader gets (the Gemini app and the phone's lanes),
 * and no prompt may call the planned window "what you know" or tell a model to use it instead of reading the graph.
 */
class PlanVsTruthGuardTest {
    private val tz = "Asia/Kolkata"
    private val now = "Mon 2026-11-30 09:40 (Asia/Kolkata)"
    private val known = "(read Mon 09:30; ${com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.WINDOW_NOTE})\nTalks you planned: Mon 6 pm remind about \"device purchase\" (id w1)"

    private fun lane(l: Lane) = SkillKit.compose(l, tz, "name kb", now, 8, thirdParty = false, known = known, eventId = "ev1")

    @Test fun everyLaneThatReadsTheCharterIsToldThePlanIsNotTheTruth() {
        for (l in listOf(Lane.ANSWER, Lane.READ, Lane.DEEP, Lane.WAKE)) {
            val text = lane(l)
            assertTrue("TRUTH vs PLAN" in text && "never from what was planned" in text, "$l reads the rule")
            assertTrue("PLANNED (a filtered window, not the truth)" in text, "$l names the window for what it is")
        }
        assertTrue("TRUTH vs PLAN" in SkillText.gemini(), "the Gemini app reads the same rule")
        assertTrue("PLANNED, the plan and not the truth" in SkillText.gemini(), "and has the query that lists the plan")
    }

    @Test fun theEditLaneRoutesByMeaningInsteadOfAnsweringFromCandidates() {
        val text = lane(Lane.EDIT)
        assertTrue("call truth" in text && "is plan" in text, text)
        assertTrue("CANDIDATES (only to find an id, not the truth" in text)
    }

    @Test fun noPromptCallsThePlannedWindowWhatYouKnow() {
        val all = listOf(Lane.ANSWER, Lane.READ, Lane.DEEP, Lane.WAKE, Lane.EDIT).map { lane(it) } + SkillText.gemini()
        for (text in all) {
            assertFalse("WHAT YOU ALREADY KNOW" in text, "the window is named PLANNED, a filtered window")
            assertFalse("use it before reading the graph" in text, "the plan is never a reason to skip the graph")
        }
        for (part in SkillParts.ALL) assertFalse("WHAT YOU ALREADY KNOW" in part.text, part.id)
    }

    @Test fun thePlannedAskAndQueryAreInTheSkill() {
        val ids = SkillParts.ALL.map { it.id }
        assertTrue("charter.truth" in ids && "ask.planned" in ids && "query.planned" in ids, ids.toString())
        assertTrue(SkillParts.Q_PLANNED.text.contains("n.next_nudge_at IS NOT NULL") && SkillParts.Q_PLANNED.text.contains("LIMIT 20"))
    }
}
