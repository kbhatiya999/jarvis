package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 41/1.1–41/2.2 Tests for methodology schema checks, contracts, Decide stack, Eisenhower, GTD Contexts, Day Close, Guided Weekly Review, and Waiting For parsing. */
class MethodologyTest {
    @Test fun decideOrdersByPriorityDeduplicatesItemsAndCapsVisible() {
        assertEquals(3, Decide.VISIBLE)
        val need = Climb.Card("t1", "Finish brief", dueMs = 10_000L, urgency = 3, strikes = 3)
        val stuck = Stuck.Card("t2", "Call bank", dueMs = 5_000L, urgency = 2, why = Stuck.Why.PASSED_LONG, raises = 4, daysPassed = 5)
        val review = Reviews.Due(Reviews.Kind.WEEK, "week:2026-11-29", "Weekly review", "Sunday evening")
        val sugDup = Suggest.Suggestion(Suggest.Rule.NO_STEP, "t1", "No step", "No step planned", emptyList())
        val sugKeep = Suggest.Suggestion(Suggest.Rule.OVERLOAD, "day:2026-12-01", "Heavy Tuesday", "Overloaded by 3", listOf("Move non-urgent tasks"))
        val keptDup = Digest.Item("suggest:no_step:t1", "Dup", "because", 1_000L, 1, null)
        val keptKeep = Digest.Item("t3", "Read docs", "aside", 2_000L, 1, 20_000L)

        val cards = Decide.build(
            needsYou = listOf(need),
            stuck = listOf(stuck),
            review = review,
            suggestions = listOf(sugDup, sugKeep),
            kept = listOf(keptDup, keptKeep),
            stuckPhrases = { _, title -> listOf("Drop $title") },
            reviewSkipNote = { null },
            describe = { "at $it" },
        )
        assertEquals(listOf(Decide.Kind.NEEDS_YOU, Decide.Kind.STUCK, Decide.Kind.REVIEW, Decide.Kind.SUGGESTION, Decide.Kind.KEPT), cards.map { it.kind })
        assertEquals(listOf("need:t1", "stuck:t2", "review:week:2026-11-29", "suggest:${sugKeep.key}", "kept:t3"), cards.map { it.key })
        assertEquals(listOf("Drop Call bank"), cards[1].sayPhrases)
    }

    @Test fun eisenhowerClassifiesAndBadgesQuadrantsCorrectly() {
        assertEquals(Eisenhower.Quadrant.Q1, Eisenhower.of(criticality = 2, urgency = 2))
        assertEquals(Eisenhower.Quadrant.Q2, Eisenhower.of(criticality = 2, urgency = 1))
        assertEquals(Eisenhower.Quadrant.Q3, Eisenhower.of(criticality = 1, urgency = 3))
        assertEquals(Eisenhower.Quadrant.Q4, Eisenhower.of(criticality = 0, urgency = 1))
        assertEquals("Q1 · Do now", Eisenhower.badge(3, 2))
        assertEquals("Q2 · Important", Eisenhower.badge(2, 0))
        assertNull(Eisenhower.badge(1, 3))
        assertNull(Eisenhower.badge(0, 0))
    }

    @Test fun gtdContextsFilterExpectedFits() {
        assertTrue(GtdContext.ALL.matches("desk"))
        assertTrue(GtdContext.DESK.matches("desk"))
        assertTrue(GtdContext.DESK.matches("anywhere"))
        assertTrue(GtdContext.DESK.matches(null))
        assertFalse(GtdContext.DESK.matches("calls"))
        assertTrue(GtdContext.CALLS.matches("calls"))
    }

    @Test fun dayCloseAndWeeklyReviewSummarizeStateCleanly() {
        val now = 10_000L
        val ws = WorkingSet(
            readAt = now,
            connection = "c",
            tz = "UTC",
            ready = true,
            profile = emptyMap(),
            intentions = emptyList(),
            sections = JsonObject(mapOf(
                "deadlines" to JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("d1"), "title" to JsonPrimitive("Tax return"), "due_ms" to JsonPrimitive(5_000L), "hard" to JsonPrimitive(true))))),
                "waiting_for" to JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("w1"), "title" to JsonPrimitive("Passport"), "waiting_on" to JsonPrimitive("office"), "wake_ms" to JsonPrimitive(8_000L))))),
                "outcomes" to JsonArray(listOf(JsonObject(mapOf("type" to JsonPrimitive("done"), "about" to JsonPrimitive("Email Alex"), "at_ms" to JsonPrimitive(9_000L))))),
            )),
            unsortedRaw = 0,
            unsortedInbox = 0,
            oldestUnsortedMs = null,
            geminiBy = null,
        )
        val routine = WorkingSet.Routine("r1", "Water", essential = true, winStart = null, winEnd = null, reported = "done", visibility = "normal")
        val summary = DayClose.build(ws, listOf(routine), now, startOfDayMs = 1_000L)
        assertTrue(summary.hasContent)
        assertEquals(1, summary.routinesDone)
        assertEquals(listOf("Email Alex"), summary.doneToday)
        assertEquals(listOf("Tax return"), summary.slipped.map { it.title })
        assertEquals(listOf("Passport"), summary.dueFollowUps.map { it.title })
        assertTrue("1 of 1 done" in summary.headline() && "1 completed today" in summary.headline() && "1 slipped" in summary.headline())

        val steps = WeeklyReviewPack.steps(WeeklyReviewPack.Input(2, 1, 0, 4, 5, 1, 2, 1, 1))
        assertEquals(5, steps.size)
        assertEquals(listOf("capture", "clarify", "organise", "reflect", "engage"), steps.map { it.key })
        assertTrue("2 talks, 1 unsorted" in steps[0].summary)
        assertTrue("5 of 8 projects" in steps[2].summary)
    }

    @Test fun workingSetParsesWaitingForHurdleWaysAndDeadlineFit() {
        val row = mapOf(
            "ready" to JsonPrimitive("1"),
            "waiting_for" to JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("wf1"), "title" to JsonPrimitive("Signed contract"), "waiting_on" to JsonPrimitive("legal team"), "person" to JsonPrimitive("Alex"), "wake_ms" to JsonPrimitive(50_000L))))),
            "hurdles" to JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("h1"), "hurdle" to JsonPrimitive("Distraction"), "want" to JsonPrimitive("Deep work"), "ways" to JsonArray(listOf(JsonPrimitive("Phone in other room"))))))),
            "deadlines" to JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("d1"), "title" to JsonPrimitive("Draft proposal"), "due_ms" to JsonPrimitive(60_000L), "hard" to JsonPrimitive(false), "fit" to JsonPrimitive("desk"), "horizon" to JsonPrimitive("week"))))),
        )
        val ws = WorkingSetReader.fromRow(row, now = 1_000L, connection = "conn", tz = "UTC")
        assertEquals(1, ws.waitingFor.size)
        assertEquals("Alex", ws.waitingFor.single().person)
        assertEquals(listOf("Phone in other room"), ws.hurdles.single().ways)
        assertEquals("desk", ws.deadlines.single().fit)
        assertEquals("week", ws.deadlines.single().horizon)
    }

    @Test fun schemaIntegrityChecksAndSkill18ContractsArePresent() {
        assertEquals(7, Contract.SCHEMA_VERSION)
        assertEquals(25, Contract.EXPECTED_SKILL_VERSION)
        assertTrue("MERGE (a:Area {id:" in SkillParts.SHAPE_FILE_AREA.text)
        assertTrue("has_phone" in SkillParts.Q_BASICS_AGE.text && "has_phone is true" in SkillParts.ASK_BASICS.text)
        assertTrue("Standalone Mode" in SkillParts.HOST_GEMINI && "Starter Areas" !in SkillParts.ASK_JOURNAL.text)
        assertTrue("default visibility to 'private'" in SkillParts.ASK_JOURNAL.text.lowercase())
        assertEquals(16, Contract.FEATURE_SINCE[Contract.F_PARA_SHAPES])
        assertEquals(16, Contract.FEATURE_SINCE[Contract.F_GTD_WAITING])
        assertEquals(10, MemorySchema.VERSION)
        assertTrue("note_kind" in MemorySchema.ddl.joinToString("\n"))
        val checkNames = IntegrityChecks.all.map { it.name }.toSet()
        for (req in listOf("Project is not a Note", "AskWindow has valid status and is not a Note")) {
            assertTrue(req in checkNames, "Missing integrity check: $req")
        }
        val gemini = SkillText.gemini()
        for (part in listOf(SkillParts.SHAPE_FILE_PROJECT, SkillParts.SHAPE_FILE_RESOURCE, SkillParts.SHAPE_WAIT_FOR)) {
            assertTrue(part.geminiOnly, part.id)
            assertTrue(part.text.take(30) in gemini, "${part.id} missing from Gemini skill")
        }
    }

    @Test fun decideSurfacesBuJoMigrationCardsAndCatalogueReadsWantHorizon() {
        assertTrue("n:Want THEN n.horizon" in com.kbhatiya999.jarvis.core.memory.local.Catalogue.QUERY)
        assertTrue("n.kind IN ['principle', 'protocol', 'lesson', 'dynamic', 'price', 'checklist']" in com.kbhatiya999.jarvis.core.memory.local.Catalogue.QUERY)
        val stuck = Stuck.Card("s1", "Call dentist", dueMs = 5_000L, urgency = 2, why = Stuck.Why.PASSED_LONG, raises = 3, daysPassed = 4)
        val dupMig = Basics.Migrating("s1", "Call dentist", 4, "2026-12-03")
        val keepMig = Basics.Migrating("m1", "Organize tax receipts", 3, "2026-12-04")
        val cards = Decide.build(
            needsYou = emptyList(),
            stuck = listOf(stuck),
            review = null,
            suggestions = emptyList(),
            kept = emptyList(),
            stuckPhrases = { _, _ -> emptyList() },
            reviewSkipNote = { null },
            describe = { "at $it" },
            migrating = listOf(dupMig, keepMig),
        )
        assertEquals(listOf(Decide.Kind.STUCK, Decide.Kind.MIGRATE), cards.map { it.kind })
        assertEquals("m1", cards[1].itemId)
        assertTrue("Pushed back 3 times" in cards[1].why)
    }
}
