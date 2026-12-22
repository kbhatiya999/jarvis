package com.kbhatiya999.jarvis.core.memory

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MemoryExportTest {
    private fun kv(vararg p: Pair<String, Any>) = p.map { (k, v) -> mapOf("k" to k, "v" to v) }

    /** A graph of 3 nodes and 2 relationships, served in pages the way the real queries ask for them. */
    private fun graph(nodePages: Int = 1) = FakeGraph { statement, params, _ ->
        val skip = (params["skip"] as? JsonPrimitive)?.content?.toInt() ?: 0
        when {
            statement.startsWith("MATCH (n) RETURN count(n)") -> qr(listOf("c"), listOf(5))
            statement.contains("RETURN elementId(n) AS eid") -> if (skip > 0 && nodePages == 1) qr(listOf("eid", "labels", "props")) else qr(
                listOf("eid", "labels", "props"),
                listOf("4:x:1", listOf("Intention"), kv("id" to "i1", "text" to "Drink water", "deadline" to "2026-12-01T09:00:00+05:30")),
                listOf("4:x:2", listOf("Event"), kv("id" to "e1", "text" to "said it")),
                listOf("4:x:3", listOf("Topic"), kv("name" to "health")),
            )
            statement.contains("RETURN type(r) AS type") -> if (skip > 0) qr(listOf("type", "src", "dst", "props")) else qr(
                listOf("type", "src", "dst", "props"),
                listOf("ABOUT", "4:x:2", "4:x:1", kv("reason" to "r")),
                listOf("TAGGED", "4:x:1", "4:x:3", emptyList<Any>()),
                listOf("TAGGED", "4:x:1", "4:x:99", emptyList<Any>()), // an end that was left out: dropped
            )
            else -> qr(emptyList())
        }
    }

    private fun parse(r: ExportResult) = Json.parseToJsonElement(r.json).jsonObject

    @Test fun privateItemsAreLeftOutUnlessAsked() = runBlocking {
        val g1 = graph(); MemoryExport.run(g1, includePrivate = false, exportedAt = "now")
        val queries = g1.calls.map { it.first }
        assertTrue(queries.filter { "elementId" in it }.all { "coalesce(n.private, false) = false" in it || "coalesce(a.private, false) = false" in it })
        assertTrue(queries.all { "NOT n:JarvisConfig" in it || "NOT a:JarvisConfig" in it || "count(n)" in it }, "the skill's own text is never exported")
        val g2 = graph(); val r = MemoryExport.run(g2, includePrivate = true, exportedAt = "now")
        assertTrue(g2.calls.none { "private" in it.first }, "asked for everything: no privacy filter")
        assertTrue(r.includesPrivate)
    }

    @Test fun aFullPageAsksForTheNextOne() = runBlocking {
        val seen = mutableListOf<Int>()
        val g = FakeGraph { statement, params, _ ->
            val skip = (params["skip"] as? JsonPrimitive)?.content?.toInt() ?: 0
            when {
                statement.startsWith("MATCH (n) RETURN count(n)") -> qr(listOf("c"), listOf(150))
                statement.contains("RETURN elementId(n) AS eid") -> {
                    seen += skip
                    val n = if (skip == 0) 100 else 50
                    QueryResult(listOf("eid", "labels", "props"), List(n) { i -> listOf(JsonPrimitive("e${skip + i}"), JsonArray(listOf(JsonPrimitive("Event"))), JsonArray(emptyList())) }, null)
                }
                else -> qr(listOf("type", "src", "dst", "props"))
            }
        }
        val r = MemoryExport.run(g, includePrivate = true, exportedAt = "now")
        assertEquals(listOf(0, 100), seen)
        assertEquals(150, r.nodes)
        assertEquals("Event:150", (parse(r)["nodes"]!!.jsonObject["Event"]!!.jsonArray.last().jsonObject["ref"] as JsonPrimitive).content)
    }

    @Test fun theFileIsValidJsonOneRecordPerLine() = runBlocking {
        val r = MemoryExport.run(graph(), includePrivate = false, exportedAt = "Saturday, \"quoted\"")
        Json.parseToJsonElement(r.json) // parses
        assertTrue(r.json.lines().count { it.startsWith("{\"ref\"") } == 3)
        assertEquals("Saturday, \"quoted\"", (parse(r)["exported_at"] as JsonPrimitive).content)
    }
}
