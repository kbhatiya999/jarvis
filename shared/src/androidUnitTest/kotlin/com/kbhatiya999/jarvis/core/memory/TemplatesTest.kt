package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Every write shape fills in its parameters with no leftover markers, refuses bad inputs, and matches the Gemini skill text. */
class TemplatesTest {
    private val tz = "Asia/Kolkata"

    @Test fun missingOrLeftOverParameterOrTimeIsRefused() {
        assertFailsWith<IllegalArgumentException> { Templates.bind(SkillParts.SHAPE_FILE_TASK, tz, "phone", mapOf("home" to "a", "title" to "t")) }
        assertFailsWith<IllegalArgumentException> { Templates.bind(SkillParts.SHAPE_ARCHIVE, tz, "phone", mapOf("id" to "x", "extra" to "y")) }
        assertTrue(assertFailsWith<IllegalArgumentException> { Templates.bind(SkillParts.SHAPE_PLAN_STEP, tz, "phone", mapOf("want" to "w", "action" to "remind", "what" to "x", "fit" to "anywhere")) }.message!!.contains("needs a time"))
        assertTrue(assertFailsWith<IllegalArgumentException> { Templates.bind(SkillParts.SHAPE_ARCHIVE, tz, "phone", mapOf("id" to "x"), atMs = 5) }.message!!.contains("takes no time"))
    }

    @Test fun markersAreFilledAndGeminiSkillHoldsExactShapeStatements() {
        val gemini = SkillText.gemini()
        for (p in SkillParts.SHAPES) {
            val statement = Templates.cypher(p).replace("{{TZ}}", "\$tz").replace("{{BY}}", "'gemini:${SkillText.SKILL_VERSION}'")
            assertTrue(statement in gemini, "${p.id}: Gemini skill must hold exact statement")
        }
        val b = Templates.bind(SkillParts.SHAPE_MARK_SORTED, tz, "phone", mapOf("ids" to listOf("a", "b")))
        assertEquals("[\"a\",\"b\"]", b.params["ids"].toString())
        assertFalse("{{" in b.statement)
    }
}
