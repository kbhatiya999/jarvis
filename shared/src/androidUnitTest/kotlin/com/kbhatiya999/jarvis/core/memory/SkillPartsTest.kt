package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The skill is a set of named parts, each written once: a name is never used twice, and nothing is left out of the text the Gemini app reads. */
class SkillPartsTest {
    @Test fun everyPartHasItsOwnNameAndSaysWhatItIsFor() {
        val ids = SkillParts.ALL.map { it.id }
        assertEquals(ids.size, ids.toSet().size, "a name is used twice: ${ids.groupBy { it }.filter { it.value.size > 1 }.keys}")
        for (p in SkillParts.ALL) assertTrue(p.tags.isNotEmpty() && p.id.startsWith(p.tags.single()), "${p.id}: its tag is its family")
    }

    @Test fun noPartHoldsAParameterMarkerOrAnEmptyText() {
        for (p in SkillParts.ALL) {
            assertTrue(p.text.isNotBlank(), "${p.id} is empty")
            assertFalse('§' in p.text, "${p.id} still has a § (it stands for \$ and is swapped when the part is made)")
            assertEquals(p.text.trim(), p.text, "${p.id} has stray blank space at its ends")
        }
    }

    @Test fun theGeminiSkillHoldsEveryPartWordForWord() {
        val gemini = SkillText.gemini()
        // What the Gemini host fills in where a part leaves a marker.
        fun asGemini(s: String) = s.replace("{{BY}}", "'gemini:${SkillText.SKILL_VERSION}'").replace("{{TZ}}", "\$tz").replace("{{CALLS}}", "6")
        for (p in SkillParts.ALL) assertTrue(asGemini(p.text) in gemini, "${p.id} is missing from the Gemini skill")
    }

    @Test fun theBodyReadsInTheOrderThePartsAreListed() {
        val body = SkillParts.body()
        var at = 0
        for (p in SkillParts.ALL) {
            val i = body.indexOf(p.text, at)
            assertTrue(i >= at, "${p.id} is out of order or missing")
            at = i + p.text.length
        }
        assertTrue(SkillParts.SHAPE_APPLY_REORG_HORIZON in SkillParts.SHAPES)
        assertTrue(SkillParts.SHAPE_BATCH_SAID in SkillParts.SHAPES)
        assertTrue(SkillParts.SHAPE_BATCH_TASKS in SkillParts.SHAPES)
        assertTrue(SkillParts.SHAPE_BATCH_NOTES in SkillParts.SHAPES)
        assertTrue(SkillParts.SHAPE_SETTLE_CAPTURES in SkillParts.SHAPES)
    }
}
