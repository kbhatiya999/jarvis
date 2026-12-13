package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WantCodeTest {
    @Test
    fun prefixFormatIsCodeAndCounterFieldSupportOnlyTheFourExecutionKinds() {
        assertEquals("PROJECT", WantCode.prefix("project"))
        assertEquals("TASK", WantCode.prefix("Task"))
        assertEquals("ROUTINE", WantCode.prefix(" ROUTINE "))
        assertEquals("APPOINTMENT", WantCode.prefix("Appointment"))
        for (nonWant in listOf("Area", "Resource", "Obstacle", "Note", "Person", "")) {
            assertNull(WantCode.prefix(nonWant), "non-Want kind must be null: $nonWant")
            assertNull(WantCode.format(nonWant, 1), "non-Want format must be null: $nonWant")
            assertNull(WantCode.counterField(nonWant), "non-Want counterField must be null: $nonWant")
        }

        assertEquals("project", WantCode.counterField("Project"))
        assertEquals("task", WantCode.counterField("TASK"))
        assertEquals("routine", WantCode.counterField("routine"))
        assertEquals("appointment", WantCode.counterField("Appointment"))

        assertEquals("TASK-12", WantCode.format("task", 12))
        assertEquals("PROJECT-1", WantCode.format("project", 1))
        assertNull(WantCode.format("task", 0))
        assertNull(WantCode.format("task", -3))

        assertTrue(WantCode.isCode("PROJECT-1"))
        assertTrue(WantCode.isCode("TASK-12"))
        assertTrue(WantCode.isCode("ROUTINE-23"))
        assertTrue(WantCode.isCode("APPOINTMENT-205"))
        assertFalse(WantCode.isCode("task-12"))
        assertFalse(WantCode.isCode("TASK-0"))
        assertFalse(WantCode.isCode("TASK-012"))
        assertFalse(WantCode.isCode("AREA-1"))
        assertFalse(WantCode.isCode("TASK"))
    }

    @Test
    fun parseNormalizesSpokenAndTypedCodeReferences() {
        val cases = listOf(
            "TASK-12" to "TASK-12",
            "task 12" to "TASK-12",
            "task-12" to "TASK-12",
            "Task #12" to "TASK-12",
            "task#12" to "TASK-12",
            "task dash 12" to "TASK-12",
            "task hyphen 12" to "TASK-12",
            "task number 12" to "TASK-12",
            "task no. 12" to "TASK-12",
            "task twelve" to "TASK-12",
            "project one" to "PROJECT-1",
            "routine twenty three" to "ROUTINE-23",
            "routine twenty-three" to "ROUTINE-23",
            "appointment two hundred five" to "APPOINTMENT-205",
            "appointment two hundred and five" to "APPOINTMENT-205",
            "appointment 105" to "APPOINTMENT-105",
            "appt 7" to "APPOINTMENT-7",
            "appts twelve" to "APPOINTMENT-12",
            "tasks 12" to "TASK-12",
            "projects three" to "PROJECT-3",
            "routines 9" to "ROUTINE-9",
            "appointments 4" to "APPOINTMENT-4",
            "  TASK-12? " to "TASK-12",
            "open TASK-12" to "TASK-12",
            "check task #12 please" to "TASK-12",
            "look up task dash twelve" to "TASK-12",
            "see task number 12" to "TASK-12",
        )
        for ((input, expected) in cases) {
            assertEquals(expected, WantCode.parse(input), "input: '$input'")
        }
    }

    @Test
    fun parseRejectsNonCodeProseAndInvalidNumbers() {
        val rejected = listOf(
            "",
            "   ",
            "task",
            "tasks",
            "project",
            "routine",
            "appointment",
            "appt",
            "TASK-0",
            "task 0",
            "task zero",
            "task 012",
            "task -5",
            "finish the task before noon",
            "the task 12 things I need to do",
            "area 1",
            "resource 2",
            "obstacle 3",
            "note 4",
            "task twenty twelve",
            "task one two",
            "task two and",
            "my-task-12",
            "open TASK-12 and TASK-13",
        )
        for (input in rejected) {
            assertNull(WantCode.parse(input), "expected null for '$input'")
        }
    }

    @Test
    fun backfillQueriesAreIdempotentAndCoverAllExecutionKinds() {
        val queries = WantCode.backfillQueries()
        assertEquals(5, queries.size)
        val merge = queries.first()
        assertTrue("MERGE (c:Counter {id: 'codes'})" in merge)
        for (field in listOf("project", "task", "routine", "appointment")) {
            assertTrue("c.$field = 0" in merge)
        }

        val specs = listOf(
            Triple("Project", "PROJECT-", "project"),
            Triple("Task", "TASK-", "task"),
            Triple("Routine", "ROUTINE-", "routine"),
            Triple("Appointment", "APPOINTMENT-", "appointment"),
        )
        for ((index, spec) in specs.withIndex()) {
            val (label, prefix, field) = spec
            val q = queries[index + 1]
            assertTrue("MATCH (c:Counter {id: 'codes'})" in q, label)
            assertTrue("existing.code STARTS WITH '$prefix'" in q, label)
            assertTrue("OPTIONAL MATCH (w:$label:Want)" in q, label)
            assertTrue("WHERE w.code IS NULL" in q, label)
            assertTrue("ORDER BY w.created_at, w.id" in q, label)
            assertTrue("UNWIND range(0, size(todo) - 1) AS i" in q, label)
            assertTrue("'$prefix' + toString(base + i + 1)" in q, label)
            assertTrue("SET c.$field = base + size(todo)" in q, label)
            assertTrue("RETURN size(todo) AS assigned" in q, label)
            assertFalse("Archive" in q || "status" in q, "$label backfill must not exclude archived/done items")
        }
    }

    @Test
    fun memorySchemaUpgrade8AndSeedsIncludeCounterAndWantCode() {
        assertEquals(10, MemorySchema.VERSION)
        val ddlText = MemorySchema.ddl.joinToString("\n")
        assertTrue("CREATE CONSTRAINT counter_id IF NOT EXISTS FOR (n:Counter) REQUIRE n.id IS UNIQUE" in ddlText)
        assertTrue("CREATE CONSTRAINT want_code IF NOT EXISTS FOR (n:Want) REQUIRE n.code IS UNIQUE" in ddlText)
        assertTrue("counter_id" in MemorySchema.NAMES && "want_code" in MemorySchema.NAMES)
        assertTrue(MemorySchema.seed.any { "MERGE (c:Counter {id: 'codes'})" in it && "c.project = 0" in it && "c.appointment = 0" in it })
        assertTrue("MERGE (c:Counter {id: 'codes'})" in MemorySchema.SEED_ONE)
        assertTrue(MemorySchema.SEED_ONE.endsWith("RETURN a.id AS archive, slots, p.id AS profile"))
    }
}
