package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 145/40.120 Checks that every [SkillParts] expression switched to [com.kbhatiya999.jarvis.domain.HardRules]
 * still renders its exact pre-change literal substring. Does not pin whole-document SHA-256 hashes because
 * the archived `gemini-skill.md` is v26 while [SkillText.SKILL_VERSION] is 28 and no tests were run here.
 */
class SkillTextHashTest {
    @Test fun hardRulesInterpolationsRenderExactPreChangeLiterals() {
        val compact = "['daily','weekdays','weekly','monthly']"
        assertTrue("repeat ('daily|weekdays|weekly|monthly'," in SkillParts.GRAPH_WANT.text)
        assertTrue("check 8 active Projects cap first" in SkillParts.SHAPE_FILE_PROJECT.text)
        assertTrue("\$repeat IN ['daily', 'weekdays', 'weekly', 'monthly'])" in SkillParts.SHAPE_REPEAT.text)
        assertEquals(2, SkillParts.SHAPE_RESULT.text.split(compact).size - 1, "SHAPE_RESULT compact repeat list count")
        assertTrue("w.repeat IN $compact" in SkillParts.SHAPE_RESULT.text)
        assertTrue("coalesce(w.repeat, '') IN $compact)" in SkillParts.SHAPE_RESULT.text)
        assertEquals(2, SkillParts.SHAPE_APPLY_RESULT.text.split(compact).size - 1, "SHAPE_APPLY_RESULT compact repeat list count")
        assertTrue("w.repeat IN $compact" in SkillParts.SHAPE_APPLY_RESULT.text)
        assertTrue("coalesce(w.repeat, '') IN $compact)" in SkillParts.SHAPE_APPLY_RESULT.text)
        assertTrue("repeat is daily|weekdays|weekly|monthly;" in SkillParts.CHARTER_KINDS.text)
        assertTrue("more than 8 active Projects" in SkillParts.CHARTER_CLEANSE.text)
        assertTrue("and the 8-active-Project trim" in SkillParts.CHARTER_CLEANSE.text)
        assertTrue("active Project trims to <= 8" in SkillParts.ASK_AUDIT.text)
        assertTrue("active_projects > 8 AS over_project_cap" in SkillParts.Q_AUDIT.text)
    }
}
