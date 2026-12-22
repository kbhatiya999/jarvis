package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.SenseMark
import com.kbhatiya999.jarvis.core.memory.local.SenseSnapshot
import com.kbhatiya999.jarvis.core.memory.local.SenseWriter
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SenseWriterTest {
    private val t = 1_800_000_000_000L
    private var n = 0
    private fun id() = "obs-${++n}"

    @Test fun coarseStatesDebounceAndProvenance() {
        val d = SenseWriter.desired(SenseSnapshot(call = true, doNotDisturb = true, screenOffSince = t - 2 * 3_600_000L, hour = 2), t)
        assertEquals("on a call", d["activity"]!!.first)
        assertEquals(t + 30 * 60_000L, d["activity"]!!.second)
        assertEquals("do not disturb", d["focus"]!!.first)
        assertEquals("asleep", d["day_mode"]!!.first)
        assertEquals(null, SenseWriter.desired(SenseSnapshot(screenOffSince = t - 2 * 3_600_000L, hour = 15), t)["day_mode"]!!.first)

        assertEquals(listOf("activity"), SenseWriter.plan(SenseSnapshot(call = true), emptyMap(), t, ::id).map { it.first })
        assertTrue(SenseWriter.plan(SenseSnapshot(call = true), mapOf("activity" to SenseMark("on a call", t)), t + 60_000, ::id).isEmpty())
        val ended = SenseWriter.plan(SenseSnapshot(), mapOf("activity" to SenseMark("on a call", t)), t + 60_000, ::id)
        assertEquals(listOf("activity"), ended.map { it.first })
        assertEquals(JsonNull, ended.single().second.params["value"])
        assertTrue(SenseWriter.plan(SenseSnapshot(call = true), mapOf("activity" to SenseMark(null, t + 60_000)), t + 2 * 60_000, ::id).isEmpty())

        val w = SenseWriter.write("focus", "do not disturb", t + 3_600_000, t, "obs-x")
        assertTrue("type: 'observation'" in w.statement && "by: 'phone'" in w.statement && "s.by = 'phone'" in w.statement)
        assertEquals(JsonPrimitive("focus"), w.params["slot"])
    }
}
