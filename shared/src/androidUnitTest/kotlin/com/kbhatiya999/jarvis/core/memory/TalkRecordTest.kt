package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core talk-grouping and third-party privacy rules for Talk records (wall-off direct Talk writes removed). */
class TalkRecordTest {
    private val min = 60_000L

    @Test fun linesAreGroupedIntoTalksByTheSilenceBetweenThem() {
        val l = { u: Boolean, at: Long -> Talks.Line(u, "x", at) }
        val groups = Talks.group(listOf(l(true, 0), l(false, 1 * min), l(true, 20 * min), l(true, 100 * min), l(false, 101 * min)))
        assertEquals(listOf(3, 2), groups.map { it.size })
        assertEquals(emptyList(), Talks.group(emptyList()))
    }

    @Test fun theWorkingSetReadsTheRecentTalksAndWithholdsPrivateOnesFromAThirdParty() {
        val talks = listOf(
            mapOf("id" to "t1", "summary" to "mark it done (+1 line)", "at_ms" to 1_000L, "source" to "wake", "vis" to "private"),
            mapOf("id" to "t2", "summary" to "plan the week", "at_ms" to 2_000L, "source" to "gemini", "vis" to "normal"),
        )
        val ws = WorkingSetReader.fromRow(mapOf("ready" to json(1), "recent_talks" to json(talks)), 5_000L, "api:x", "UTC")
        assertTrue("\"mark it done (+1 line)\" (wake)" in WorkingSetReader.render(ws, { "t$it" }, privateAllowed = true))
        val third = WorkingSetReader.render(ws, { "t$it" }, privateAllowed = false)
        assertTrue("plan the week" in third && "mark it done" !in third)
        assertFalse("Talks lately" in WorkingSetReader.render(ws, { "t$it" }, true, planOnly = true))
    }

    @Test fun theWakeIsToldTheLastTalkAboutTheItemUnlessPrivate() {
        val fields = listOf("title", "status", "archived", "pending", "nudge", "words", "talk", "every", "left", "vis")
        val f = PlanCheck.facts(fields, listOf("Go to the market", "active", false, 1, true, "remind me", "mark it done (+1 line)", 30, 1, "normal").map { json(it) })!!
        assertEquals("mark it done (+1 line)", f.talk)
        val p = PlanCheck.facts(fields, listOf("Secret", "active", false, 1, true, "w", "private talk", 30, 1, "private").map { json(it) })!!
        assertNull(p.talk)
    }
}
