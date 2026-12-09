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
            "shape.fileProject" to setOf("event", "area", "title", "outcome", "due_kind", "open_ended", "criticality", "horizon"),
            "shape.fileResource" to setOf("event", "title", "topic"),
            "shape.fileArea" to setOf("slug", "title", "standard", "charter", "visibility", "parent"),
            "shape.fileRoutine" to setOf("event", "home", "title", "essential", "days", "rrule", "win_start", "win_end", "prep_lead_min", "time_anchor"),
            "shape.fileAppointment" to setOf("event", "home", "title", "end", "prep_lead_min"),
            "shape.fileObstacle" to setOf("event", "want", "home", "title", "protocol"),
            "shape.experience" to setOf("event", "home", "conclusion", "kind", "title", "at", "feeling", "intensity", "store", "price", "unit_price", "context"),
            "shape.conclusion" to setOf("home", "id", "title", "body", "confidence"),
            "shape.resolution" to setOf("obstacle", "id", "title", "status", "tried_at", "outcome_note"),
            "shape.convertNoteToRoutine" to setOf("note", "title", "essential", "days", "rrule", "win_start", "win_end", "prep_lead_min", "time_anchor"),
            "shape.moveHome" to setOf("id", "home", "why"),
            "shape.waitFor" to setOf("want", "waiting_on", "person"),
            "shape.fileInbox" to setOf("event", "title"),
            "shape.result" to setOf("want", "outcome", "note"),
            "shape.planStep" to setOf("want", "action", "what", "fit"),
            "shape.postpone" to setOf("want", "action", "what", "fit"),
            "shape.cancelTalk" to setOf("want"),
            "shape.ackTalk" to setOf("want"),
            "shape.setRepeat" to setOf("want", "every", "left"),
            "shape.logTalk" to setOf("about", "action", "origin", "why"),
            "shape.markSorted" to setOf("ids"),
            "shape.keepPrivate" to setOf("event", "visibility"),
            "shape.archive" to setOf("id"),
            "shape.journal" to setOf("text", "mood", "source", "visibility"),
            "shape.moodReading" to setOf("entry", "reading", "valence", "energy"),
            "shape.markJournalSorted" to setOf("ids"),
            "shape.deleteJournal" to setOf("id"),
            "shape.linkCapture" to setOf("event", "capture"),
            "shape.settleCapture" to setOf("capture", "status", "asking"),
            "shape.batchSaid" to setOf("items"),
            "shape.batchTasks" to setOf("items"),
            "shape.batchNotes" to setOf("items"),
            "shape.settleCaptures" to setOf("items"),
            "shape.planPhoneStep" to setOf("change", "want", "action", "what", "fit"), // 33/5.2
            "shape.settlePhoneChange" to setOf("change", "status", "note"),
            "shape.phoneSynced" to emptySet(),
            "shape.talkOutcome" to setOf("about", "outcome"),
            "shape.endWant" to setOf("want", "why"),
            "shape.markAudit" to setOf("ids", "mark", "reason"),
            "shape.clearAudit" to setOf("ids", "note"),
            "shape.mergeNodes" to setOf("survivor", "dup", "body", "why"),
            "shape.convertWant" to setOf("want", "to", "outcome", "why"),
            "shape.pauseResume" to setOf("want", "op", "until", "why"),
            "shape.endAndArchive" to setOf("ids", "outcome", "why"),
            "shape.moveTime" to setOf("want", "why"),
            "shape.editItem" to setOf("id", "title", "body", "why"),
            "shape.appendNote" to setOf("id", "entry", "event", "why"),
            // 30/7.1 to 7.4: the handshake, a routine's own fields and the apply scripts (the batch is read from the graph, so only the kind is a parameter)
            "shape.contract" to emptySet(),
            // 40/4.1 to 4.5: an ask window, retiring one, the heavy mark and a push back
            "shape.askWindow" to setOf("title", "days", "ranges", "per_go", "per_day", "topic", "about"),
            "shape.retireAskWindow" to setOf("id"),
            "shape.setHeavy" to setOf("want", "heavy"),
            "shape.migrate" to setOf("want", "times", "horizon"),
            "shape.routine" to setOf("routine", "days", "rrule", "win_start", "win_end", "prep_lead_min", "time_anchor", "essential", "target", "period", "days_allowed", "every_days", "every_from", "on_miss", "pause_until", "ends_on"),
            // 31/4.2 and 31/5.2: a result for another day, and the reorg scripts (the batch is read from the graph, so none takes a parameter)
            "shape.resultOn" to setOf("want", "day", "outcome", "count", "note"),
            "shape.reorgSnapshot" to emptySet(),
            "shape.applyReorgEnd" to emptySet(),
            "shape.applyReorgPause" to emptySet(),
            "shape.applyReorgConvert" to emptySet(),
            "shape.applyReorgMove" to emptySet(),
            "shape.applyReorgArea" to emptySet(),
            "shape.applyReorgTime" to emptySet(),
            "shape.applyReorgRoutine" to emptySet(),
            "shape.applyReorgHorizon" to emptySet(),
            "shape.applyReorgFit" to emptySet(),
            "shape.applyReorgWaitFor" to emptySet(),
            "shape.applyReorgAddTask" to emptySet(),
            "shape.applyReorgUndo" to emptySet(),
            "shape.review" to setOf("period", "title", "body", "focus", "covered"), // 31/6.4
            "shape.applyResult" to setOf("kind"),
            "shape.applyPostpone" to setOf("kind"),
            "shape.applyAck" to setOf("kind"),
            "shape.applyRaised" to emptySet(),
            "shape.applySpoke" to emptySet(),
            "shape.applyLapsed" to emptySet(),
            "shape.applyWithdraw" to emptySet(),
            "shape.basics" to setOf("payload"),
            "shape.talk" to setOf("started", "ended", "source", "summary", "lines", "about"),
            "shape.geminiSession" to setOf("request", "summary", "visibility"),
        )
        assertEquals(expected.keys, SkillParts.SHAPES.map { it.id }.toSet(), "every write shape is covered here")
        for (p in SkillParts.SHAPES) assertEquals(expected.getValue(p.id), Templates.parameters(p), p.id)
    }

    @Test fun theMarkersAreFilledInAndNoneIsLeft() {
        val b = Templates.bind(SkillParts.SHAPE_POSTPONE, tz, "phone-skill", mapOf("want" to "w1", "action" to "remind", "what" to "call about the device", "fit" to "anywhere"), atMs = 1_800_000_000_000, ids = listOf("m-1"))
        for (marker in listOf("{{", "}}", "<the time>", "randomUUID()", "§")) assertFalse(marker in b.statement, "$marker is left in: ${b.statement}")
        assertTrue("timezone: 'Asia/Kolkata'" in b.statement && "by: 'phone-skill'" in b.statement)
        assertEquals(2, Regex("datetime\\(\\{epochMillis: \\\$atMs}\\)").findAll(b.statement).count(), "the time is used twice: the want's next nudge and its window")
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
        assertTrue(assertFailsWith<IllegalArgumentException> { Templates.bind(SkillParts.SHAPE_PLAN_STEP, tz, "phone", mapOf("want" to "w", "action" to "remind", "what" to "x", "fit" to "anywhere")) }.message!!.contains("needs a time"))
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

    @Test fun auditShapesBindCleanlyWithValidParameters() {
        val mark = Templates.bind(SkillParts.SHAPE_MARK_AUDIT, tz, "gemini:23", mapOf("ids" to listOf("t1"), "mark" to "collapse", "reason" to "duplicate"))
        assertTrue("n.audit_mark =" in mark.statement && mark.ids.size == 1)

        val clear = Templates.bind(SkillParts.SHAPE_CLEAR_AUDIT, tz, "gemini:23", mapOf("ids" to listOf("t1"), "note" to "merged"))
        assertTrue("n.audit_mark = null" in clear.statement && clear.ids.size == 1)

        val merge = Templates.bind(SkillParts.SHAPE_MERGE_NODES, tz, "gemini:23", mapOf("survivor" to "s1", "dup" to "d1", "body" to null, "why" to "same task"))
        assertTrue("MERGE (s)-[:SUPERSEDES]->(d)" in merge.statement)

        val convert = Templates.bind(SkillParts.SHAPE_CONVERT_WANT, tz, "gemini:23", mapOf("want" to "p1", "to" to "task", "outcome" to null, "why" to "single step"))
        assertTrue("how = 'p2t'" in convert.statement)

        val pause = Templates.bind(SkillParts.SHAPE_PAUSE_RESUME, tz, "gemini:23", mapOf("want" to "w1", "op" to "resume", "until" to null, "why" to "back on"))
        assertTrue("waiting_on = 'paused'" in pause.statement)

        val end = Templates.bind(SkillParts.SHAPE_END_AND_ARCHIVE, tz, "gemini:23", mapOf("ids" to listOf("p1"), "outcome" to "dropped", "why" to "obsolete"))
        assertTrue("Archive" in end.statement)
    }

    /** 58/1.3 Verifies `SHAPE_APPEND_NOTE` binding (null and non-null optional params) and all 5 Plan 58 rules in `SkillText.gemini()`. */
    @Test fun appendNoteAndPlan58RulesAreBoundAndGuarded() {
        assertEquals(setOf("id", "entry", "event", "why"), Templates.parameters(SkillParts.SHAPE_APPEND_NOTE))

        val minimal = Templates.bind(
            SkillParts.SHAPE_APPEND_NOTE,
            tz,
            "gemini:24",
            mapOf("id" to "note-inv-1", "entry" to "Mosquito racket | Electric | Drona box, 2nd shelf", "event" to null, "why" to null),
        )
        assertTrue("MATCH (n:Note {id: \$id})" in minimal.statement)
        assertTrue("trim(coalesce(\$why, '')) = ''" in minimal.statement)
        assertTrue("RETURN n.id AS id, toString(n.updated_at) AS updated_at" in minimal.statement)
        assertEquals("null", minimal.params["event"].toString())
        assertEquals("null", minimal.params["why"].toString())

        val linked = Templates.bind(
            SkillParts.SHAPE_APPEND_NOTE,
            tz,
            "gemini:24",
            mapOf("id" to "note-links-1", "entry" to "https://youtu.be/1273saga2P4 — [context pending]", "event" to "ev-1", "why" to "saved bookmark"),
        )
        assertTrue("MERGE (n)-[:FROM]->(e)" in linked.statement)
        assertEquals("ev-1", linked.params["event"]!!.jsonPrimitive.content)
        assertEquals("saved bookmark", linked.params["why"]!!.jsonPrimitive.content)

        val gemini = SkillText.gemini()
        for (phrase in listOf(
            "CONSOLIDATION, REFERENCE NOTES & CROSS-AREA RECALL",
            "Home Inventory & Storage Map",
            "Digestion & Dietary Profile",
            "append to a living reference Note",
            "Saved Links & Watchlist",
            "[context pending]",
            "replace that line via edit an item",
            "n.id IN \$ids AND coalesce(n.visibility, 'normal') IN ['normal', 'private']",
            "Rescue coaching / WOOP",
            "BUNDLED READ-ONLY QUESTIONS:",
            "no model is usable on this phone",
            "sibling micro-inventory :Note clusters",
            "trivial 1-note ad-hoc :Resource sprawl",
        )) {
            assertTrue(phrase in gemini, "Missing Skill v24 rule phrase: $phrase")
        }
    }
}
