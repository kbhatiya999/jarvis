package com.kbhatiya999.jarvis.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 139/1.1 Unit tests for [TypedChangeOp], [ParsedDate], and [TypedChangeValidator]. */
class TypedChangeTest {
    private val catalogue = setOf("TASK-1", "PROJ-2", "AREA-3")
    private val said = "Please move dentist to tomorrow, mark TASK-1 done, and remind me about the bank."

    @Test
    fun acceptsValidCompleteWithTargetAndQuote() {
        val out = TypedChangeValidator.validate(
            TypedChangeCandidate(
                rawOp = "complete",
                what = "Mark TASK-1 done",
                targetId = "TASK-1",
                whenText = null,
                parsedDate = null,
                quote = "mark TASK-1 done",
            ),
            catalogueIds = catalogue,
            saidText = said,
        )
        assertTrue(out is TypedChangeOutcome.Accepted)
        assertEquals(TypedChangeOp.COMPLETE, out.change.op)
        assertEquals("TASK-1", out.change.targetId)
        assertNull(out.change.date)
    }

    @Test
    fun acceptsCreateWithoutTargetIdAndWithParsedDate() {
        val date = ParsedDate(year = 2026, month = 12, day = 24, minuteOfDay = 9 * 60)
        val out = TypedChangeValidator.validate(
            TypedChangeCandidate(
                rawOp = "create",
                what = "Remind about bank",
                targetId = null,
                whenText = "tomorrow",
                parsedDate = date,
                quote = "remind me about the bank",
            ),
            catalogueIds = catalogue,
            saidText = said,
        )
        assertTrue(out is TypedChangeOutcome.Accepted)
        assertEquals(TypedChangeOp.CREATE, out.change.op)
        assertNull(out.change.targetId)
        assertEquals("2026-12-24 09:00", out.change.date?.format())
    }

    @Test
    fun rejectsUnknownOperation() {
        for (op in listOf("edit", "note", "delete_all", "")) {
            val out = TypedChangeValidator.validate(
                TypedChangeCandidate(
                    rawOp = op,
                    what = "Change something",
                    targetId = "TASK-1",
                    whenText = null,
                    parsedDate = null,
                    quote = "mark TASK-1 done",
                ),
                catalogueIds = catalogue,
                saidText = said,
            )
            assertTrue(out is TypedChangeOutcome.Rejected, "Expected rejection for op='$op'")
            assertTrue(out.reasons.any { "allowed list" in it })
        }
    }

    @Test
    fun rejectsMissingTargetWhenRequired() {
        val out = TypedChangeValidator.validate(
            TypedChangeCandidate(
                rawOp = "drop",
                what = "Drop task",
                targetId = "  ",
                whenText = null,
                parsedDate = null,
                quote = "mark TASK-1 done",
            ),
            catalogueIds = catalogue,
            saidText = said,
        )
        assertTrue(out is TypedChangeOutcome.Rejected)
        assertTrue(TypedChangeValidator.MISSING_TARGET in out.reasons)
    }

    @Test
    fun rejectsTargetNotInCatalogue() {
        val out = TypedChangeValidator.validate(
            TypedChangeCandidate(
                rawOp = "reschedule",
                what = "Move dentist",
                targetId = "TASK-999",
                whenText = "tomorrow",
                parsedDate = ParsedDate(2026, 12, 24),
                quote = "move dentist to tomorrow",
            ),
            catalogueIds = catalogue,
            saidText = said,
        )
        assertTrue(out is TypedChangeOutcome.Rejected)
        assertTrue(out.reasons.any { "TASK-999" in it && "catalogue" in it })
    }

    @Test
    fun rejectsCreateWhenOptionalTargetNotInCatalogue() {
        val out = TypedChangeValidator.validate(
            TypedChangeCandidate(
                rawOp = "create",
                what = "New item",
                targetId = "PROJ-MISSING",
                whenText = null,
                parsedDate = null,
                quote = "remind me about the bank",
            ),
            catalogueIds = catalogue,
            saidText = said,
        )
        assertTrue(out is TypedChangeOutcome.Rejected)
        assertTrue(out.reasons.any { "PROJ-MISSING" in it })
    }

    @Test
    fun rejectsUnparsedDateWhenTextPresent() {
        val out = TypedChangeValidator.validate(
            TypedChangeCandidate(
                rawOp = "move_date",
                what = "Push task",
                targetId = "TASK-1",
                whenText = "sometime nextish",
                parsedDate = null,
                quote = "mark TASK-1 done",
            ),
            catalogueIds = catalogue,
            saidText = said,
        )
        assertTrue(out is TypedChangeOutcome.Rejected)
        assertTrue(out.reasons.any { "could not be parsed" in it })
    }

    @Test
    fun rejectsMissingAndUnsaidQuotes() {
        val missing = TypedChangeValidator.validate(
            TypedChangeCandidate("complete", "Done", "TASK-1", null, null, null),
            catalogue,
            said,
        )
        assertTrue(missing is TypedChangeOutcome.Rejected)
        assertTrue(TypedChangeValidator.NO_QUOTE in missing.reasons)

        val unsaid = TypedChangeValidator.validate(
            TypedChangeCandidate("complete", "Done", "TASK-1", null, null, "cancel the flight"),
            catalogue,
            said,
        )
        assertTrue(unsaid is TypedChangeOutcome.Rejected)
        assertTrue(TypedChangeValidator.QUOTE_NOT_SAID in unsaid.reasons)
    }

    @Test
    fun collectsMultipleFailureReasons() {
        val out = TypedChangeValidator.validate(
            TypedChangeCandidate("bogus", "Oops", "NOPE-1", "blurgh", null, "never said this"),
            catalogue,
            said,
        )
        assertTrue(out is TypedChangeOutcome.Rejected)
        assertEquals(4, out.reasons.size)
    }

    @Test
    fun normalizesCasePunctuationAndChecksMinLength() {
        assertTrue(TypedChangeValidator.wasSaid("MOVE dentist, to tomorrow!", said))
        assertFalse(TypedChangeValidator.wasSaid("to", said))
        assertFalse(TypedChangeValidator.wasSaid("dent", said))
        assertEquals("15:05", ParsedDate(null, null, null, minuteOfDay = 15 * 60 + 5).format())
        assertEquals("2026-12-24", ParsedDate(2026, 12, 24, null).format())
    }

    @Test
    fun allReorgRequestOpsPlusO2AdditionsPresent() {
        val expected = setOf(
            "terminate", "retire", "pause", "convert", "move", "rename",
            "drop", "only_reminder", "move_date", "reschedule", "move_step",
            "merge_area", "resume", "undo", "set_horizon", "set_fit",
            "wait_for", "add_task", "create", "complete", "remind",
        )
        assertEquals(expected, TypedChangeOp.entries.map { it.wire }.toSet())
    }
}
