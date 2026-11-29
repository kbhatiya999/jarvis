package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The phone runs the statements the skill text teaches: taken off the same line, filled in, and refused when a parameter is missing or left over. */
class TemplatesTest {
    private val tz = "Asia/Kolkata"

    @Test fun everyShapeHasAStatementAndTheNamesItTakes() {
        val expected = mapOf(
            "shape.capture" to setOf("text"),
            "shape.fileTask" to setOf("home", "event", "title"),
            "shape.fileInbox" to setOf("event", "title"),
            "shape.result" to setOf("want", "outcome", "note"),
            "shape.planStep" to setOf("want", "action", "what"),
            "shape.postpone" to setOf("want", "action", "what"),
            "shape.cancelTalk" to setOf("want"),
            "shape.logTalk" to setOf("about", "action", "origin", "why"),
            "shape.markSorted" to setOf("ids"),
            "shape.keepPrivate" to setOf("event", "visibility"),
            "shape.archive" to setOf("id"),
            "shape.journal" to setOf("text", "mood", "source", "visibility"),
            "shape.moodReading" to setOf("entry", "reading", "valence", "energy"),
            "shape.markJournalSorted" to setOf("ids"),
            "shape.deleteJournal" to setOf("id"),
        )
        assertEquals(expected.keys, SkillParts.SHAPES.map { it.id }.toSet(), "every write shape is covered here")
        for (p in SkillParts.SHAPES) assertEquals(expected.getValue(p.id), Templates.parameters(p), p.id)
    }

    @Test fun theMarkersAreFilledInAndNoneIsLeft() {
        val b = Templates.bind(SkillParts.SHAPE_POSTPONE, tz, "phone-skill", mapOf("want" to "w1", "action" to "remind", "what" to "call about the device"), atMs = 1_800_000_000_000, ids = listOf("m-1"))
        for (marker in listOf("{{", "}}", "<the time>", "randomUUID()", "§")) assertFalse(marker in b.statement, "$marker is left in: ${b.statement}")
        assertTrue("timezone: 'Asia/Kolkata'" in b.statement && "by: 'phone-skill'" in b.statement)
        assertEquals(2, Regex("datetime\\(\\{epochMillis: \\\$atMs}\\)").findAll(b.statement).count(), "the time is used twice: the want's next nudge and the new step")
        assertEquals(listOf("m-1"), b.ids)
        assertEquals("m-1", b.params["id0"]!!.jsonPrimitive.content)
        assertEquals("1800000000000", b.params["atMs"]!!.jsonPrimitive.content)
        assertEquals("call about the device", b.params["what"]!!.jsonPrimitive.content)
    }

    /** 09/1.3: the journal entry is written by the phone with the phone's clock (so a queued entry keeps the time it was written), and a delete takes the entry's readings with it. */
    @Test fun aJournalEntryTakesTheTimeTheWordsTheMoodAndWhoCanSeeIt() {
        val b = Templates.bind(
            SkillParts.SHAPE_JOURNAL, tz, "phone", mapOf("text" to "a hard day", "mood" to listOf("tired", "calm"), "source" to "app", "visibility" to "private"),
            atMs = 1_800_000_000_000, ids = listOf("j-1"),
        )
        for (marker in listOf("{{", "}}", "<the time>", "randomUUID()", "§")) assertFalse(marker in b.statement, "$marker is left in: ${b.statement}")
        assertEquals(2, Regex("datetime\\(\\{epochMillis: \\\$atMs}\\)").findAll(b.statement).count(), "the time is used for at and created_at")
        assertEquals("[\"tired\",\"calm\"]", b.params["mood"].toString())
        assertEquals("j-1", b.params["id0"]!!.jsonPrimitive.content)
        assertTrue("type: 'journal'" in b.statement && "by: 'phone'" in b.statement)
        assertTrue(assertFailsWith<IllegalArgumentException> { Templates.bind(SkillParts.SHAPE_JOURNAL, tz, "phone", mapOf("text" to "x", "mood" to emptyList<String>(), "source" to "app", "visibility" to "private")) }.message!!.contains("needs a time"))
    }

    @Test fun idsAreMadeWhenNotGivenAndAreDistinct() {
        val a = Templates.bind(SkillParts.SHAPE_FILE_INBOX, tz, "phone-skill", mapOf("event" to "e1", "title" to "Call Mom"))
        val b = Templates.bind(SkillParts.SHAPE_FILE_INBOX, tz, "phone-skill", mapOf("event" to "e1", "title" to "Call Mom"))
        assertEquals(1, a.ids.size); assertTrue(a.ids != b.ids, "a new write has a new id")
        assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(a.ids.single()))
    }

    @Test fun aMissingOrLeftOverParameterOrTimeIsRefused() {
        assertTrue(assertFailsWith<IllegalArgumentException> { Templates.bind(SkillParts.SHAPE_RESULT, tz, "phone", mapOf("want" to "w", "outcome" to "done")) }.message!!.contains("note"))
        assertTrue(assertFailsWith<IllegalArgumentException> { Templates.bind(SkillParts.SHAPE_ARCHIVE, tz, "phone", mapOf("id" to "x", "oops" to "y")) }.message!!.contains("oops"))
        assertTrue(assertFailsWith<IllegalArgumentException> { Templates.bind(SkillParts.SHAPE_PLAN_STEP, tz, "phone", mapOf("want" to "w", "action" to "remind", "what" to "x")) }.message!!.contains("needs a time"))
        assertTrue(assertFailsWith<IllegalArgumentException> { Templates.bind(SkillParts.SHAPE_ARCHIVE, tz, "phone", mapOf("id" to "x"), atMs = 5) }.message!!.contains("takes no time"))
    }

    @Test fun aListIsAnArrayAndANullStaysNull() {
        val b = Templates.bind(SkillParts.SHAPE_MARK_SORTED, tz, "phone", mapOf("ids" to listOf("a", "b")))
        assertEquals("[\"a\",\"b\"]", b.params["ids"].toString())
        assertEquals(JsonPrimitive("a").content, b.params["ids"]!!.let { (it as kotlinx.serialization.json.JsonArray)[0].jsonPrimitive.content })
    }

    @Test fun theStatementIsTheLineGeminiReads() {
        val gemini = SkillText.gemini()
        for (p in SkillParts.SHAPES) {
            val statement = Templates.cypher(p).replace("{{TZ}}", "\$tz").replace("{{BY}}", "'gemini:${SkillText.SKILL_VERSION}'")
            assertTrue(statement in gemini, "${p.id}: the Gemini skill must hold the exact statement the phone runs")
        }
    }
}
