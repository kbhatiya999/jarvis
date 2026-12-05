package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.Horizon
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 31/3.1 The horizon read: one read-only statement, the rows it returns and the file it is kept in. */
class HorizonTest {
    @Test fun theStatementOnlyReadsAndHasThreeBlocks() {
        val q = Horizon.QUERY
        for (w in listOf("CREATE", "MERGE", "SET ", "DELETE", "REMOVE", "DROP", "LOAD CSV", "CALL db.", "apoc")) assertFalse(w in q, "no $w")
        assertEquals(3, Regex("""CALL \{""").findAll(q).count())
        assertTrue(q.trim().endsWith("RETURN routines, steps, appointments"))
        assertTrue("P14D" in q && "'vault'" in q && "NOT (n)-[:IN]->(:Archive)" in q, "14 days, never the vault, never the archive")
        assertTrue("IS :: ZONED DATETIME" in q && q.count { it == '[' } > 0)
        assertTrue(Regex("""\[\.\.\d+]""").findAll(q).count() == 4, "every collect is capped (the routines' last 35 days of reports is a fourth, 31/4.2)")
    }

    private fun obj(vararg p: Pair<String, Any?>) = JsonObject(p.associate { (k, v) -> k to (when (v) { null -> kotlinx.serialization.json.JsonNull; is Boolean -> JsonPrimitive(v); is Number -> JsonPrimitive(v); is List<*> -> JsonArray(v.map { JsonPrimitive(it as Number) }); else -> JsonPrimitive(v.toString()) }) })

    private val row = mapOf(
        "routines" to JsonArray(listOf(
            obj("id" to "r1", "title" to "Water", "essential" to true, "days" to listOf(1, 2, 3), "win_start" to 570, "win_end" to 600, "done_60" to 4, "last_done_ms" to 1_000L, "vis" to "normal"),
            obj("id" to "r2", "title" to "Rule", "days" to listOf<Int>(), "rrule" to "FREQ=DAILY", "next_due_ms" to 5_000L, "time_anchor" to "2026-11-26T09:30:00+05:30", "done_60" to 0),
        )),
        "steps" to JsonArray(listOf(obj("id" to "m1", "action" to "remind", "about_id" to "t1", "about" to "Call", "due_ms" to 7_000L, "vis" to "private"))),
        "appointments" to JsonArray(listOf(obj("id" to "a1", "title" to "Dentist", "at_ms" to 9_000L, "end_ms" to 12_000L))),
    )

    @Test fun aRowBecomesTheHorizonAndSurvivesTheFile() {
        val h = Horizon.fromRow(row, 123L, "db")
        assertEquals(2, h.routines.size)
        val r1 = h.routines[0]
        assertEquals(setOf(1, 2, 3), r1.routine.days); assertTrue(r1.routine.essential); assertEquals(570L, r1.routine.winStart); assertEquals(4, r1.done60); assertEquals(1_000L, r1.lastDoneMs)
        assertEquals("FREQ=DAILY", h.routines[1].routine.rrule); assertEquals(5_000L, h.routines[1].routine.nextDueMs); assertNull(h.routines[1].lastDoneMs)
        assertTrue(h.steps.single().isReminder); assertEquals("private", h.steps.single().visibility)
        assertEquals(12_000L, h.appointments.single().endMs)
        val p = FakePlatform()
        Horizon.saveHorizon(p, h)
        assertEquals(h, Horizon.load(p))
        assertEquals(Horizon(), Horizon.load(FakePlatform()), "no file, nothing read")
        p.files[Horizon.FILE] = "not json"
        assertEquals(Horizon(), Horizon.load(p))
    }

    @Test fun anEmptyRowIsAnEmptyHorizonAndTheCatalogueCarriesTheValuesKind() {
        val h = Horizon.fromRow(emptyMap(), 5L, "db")
        assertTrue(h.routines.isEmpty() && h.steps.isEmpty() && h.appointments.isEmpty()); assertEquals(5L, h.readAt)
        assertTrue("n:Note AND n.kind = 'principle' THEN coalesce(n.principle_kind, 'value') END AS principle_kind" in Catalogue.QUERY)
        val p = FakePlatform()
        Catalogue.save(p, listOf(com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry("v", listOf("Principle"), "V", null, null, principleKind = "value")), 1L, "db")
        assertEquals("value", Catalogue.load(p).items.single().principleKind)
    }
}
