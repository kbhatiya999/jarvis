package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NowPickerTest {
    private val ws = WorkingSet(
        readAt = 1000L,
        connection = "c",
        tz = "UTC",
        ready = true,
        profile = emptyMap(),
        intentions = emptyList(),
        sections = kotlinx.serialization.json.buildJsonObject {
            put(
                "deadlines",
                kotlinx.serialization.json.JsonArray(
                    listOf(
                        kotlinx.serialization.json.buildJsonObject {
                            put("id", kotlinx.serialization.json.JsonPrimitive("t1"))
                            put("title", kotlinx.serialization.json.JsonPrimitive("Call dentist"))
                            put("fit", kotlinx.serialization.json.JsonPrimitive("calls"))
                            put("hard", kotlinx.serialization.json.JsonPrimitive(true))
                            put("criticality", kotlinx.serialization.json.JsonPrimitive(2))
                        },
                        kotlinx.serialization.json.buildJsonObject {
                            put("id", kotlinx.serialization.json.JsonPrimitive("t2"))
                            put("title", kotlinx.serialization.json.JsonPrimitive("Pay electricity bill"))
                            put("fit", kotlinx.serialization.json.JsonPrimitive("desk"))
                            put("hard", kotlinx.serialization.json.JsonPrimitive(false))
                            put("criticality", kotlinx.serialization.json.JsonPrimitive(1))
                        },
                        kotlinx.serialization.json.buildJsonObject {
                            put("id", kotlinx.serialization.json.JsonPrimitive("t3"))
                            put("title", kotlinx.serialization.json.JsonPrimitive("Read travel blog"))
                            put("fit", kotlinx.serialization.json.JsonPrimitive("home"))
                            put("horizon", kotlinx.serialization.json.JsonPrimitive("future"))
                        },
                    ),
                ),
            )
            put(
                "hurdles",
                kotlinx.serialization.json.JsonArray(
                    listOf(
                        kotlinx.serialization.json.buildJsonObject {
                            put("id", kotlinx.serialization.json.JsonPrimitive("o1"))
                            put("hurdle", kotlinx.serialization.json.JsonPrimitive("Phone clinic opens after 10"))
                            put("want", kotlinx.serialization.json.JsonPrimitive("Call dentist"))
                            put(
                                "ways",
                                kotlinx.serialization.json.JsonArray(
                                    listOf(kotlinx.serialization.json.JsonPrimitive("Check number first")),
                                ),
                            )
                        },
                    ),
                ),
            )
        },
        unsortedRaw = 0,
        unsortedInbox = 0,
        oldestUnsortedMs = null,
        geminiBy = null,
    )

    @Test
    fun picksPrimaryActionWithObstacleTipAndExcludesFutureLog() {
        val state = NowPicker.build(
            dayPlan = null,
            nowMin = 600,
            readySources = emptyList(),
            ws = ws,
            routinesToday = emptyList(),
            gtdFilter = GtdContext.ALL,
            hiddenIds = emptySet(),
            dependLine = { null },
            nowMs = 1000L,
            describe = { "today" },
        )
        assertNotNull(state.primary)
        assertEquals("t1", state.primary.id)
        assertTrue("Check number first" in (state.primary.tip ?: ""))
        assertEquals(listOf("t2"), state.alternates.map { it.id }, "t3 in future horizon is excluded from Now")
    }

    @Test
    fun blockingPrimaryAdvancesToNextAndAllDoneShowsCalmClearState() {
        val afterBlock = NowPicker.build(
            dayPlan = null,
            nowMin = 600,
            readySources = emptyList(),
            ws = ws,
            routinesToday = emptyList(),
            gtdFilter = GtdContext.ALL,
            hiddenIds = setOf("t1"),
            dependLine = { null },
            nowMs = 1000L,
            describe = { "today" },
        )
        assertEquals("t2", afterBlock.primary?.id)

        val anchorPlan = LivingDay.Plan(
            marks = listOf(LivingDay.Mark(20 * 60, "Cooking", "meal")),
            wakeByMin = null,
            sleepByMin = null,
            sleepMinutes = null,
            needs = emptyList(),
            free = listOf(LivingDay.Free(18 * 60, 20 * 60)),
            freeNote = null,
            anchors = listOf(LivingDay.Mark(20 * 60, "Cooking", "meal")),
        )
        val clear = NowPicker.build(
            dayPlan = anchorPlan,
            nowMin = 18 * 60,
            readySources = emptyList(),
            ws = ws,
            routinesToday = emptyList(),
            gtdFilter = GtdContext.ALL,
            hiddenIds = setOf("t1", "t2"),
            dependLine = { null },
            nowMs = 1000L,
            describe = { "today" },
        )
        assertNull(clear.primary)
        assertEquals("Clear until 20:00 Cooking.", clear.clearLine)
        assertTrue("Free 2h until 20:00 Cooking" in clear.anchors.line)
    }
}
