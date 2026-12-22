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
