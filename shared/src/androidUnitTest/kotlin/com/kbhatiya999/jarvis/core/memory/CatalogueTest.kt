package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CatalogueTest {
    @Test
    fun querySelectsAllNewDateTimeFieldsBeforeLimit() {
        val q = Catalogue.QUERY.substringBefore("LIMIT 5000")
        for (fragment in listOf(
            "n.starts_at.epochMillis END AS starts_ms",
            "n.ends_at.epochMillis END AS ends_ms",
            "n.win_start AS win_start",
            "n.win_end AS win_end",
            "n.time_anchor AS time_anchor",
            "n.outcome AS outcome",
            "n.waiting_on AS waiting_on",
            "n.wake_at.epochMillis END AS wake_at_ms",
            "coalesce(n.heavy, false) AS heavy",
            "n.code AS code",
            "coalesce(n.alt_codes, []) AS alt_codes",
        )) {
            assertTrue(fragment in q, "missing in Catalogue.QUERY before LIMIT 5000: $fragment")
        }
    }

    @Test
    fun saveAndLoadPreserveNewGtdFieldsAndDefaultMissingOnes() {
        val platform = FakePlatform()
        val entry = CatalogueEntry(
            id = "e1",
            kinds = listOf("Task"),
            title = "Follow up",
            home = "Work",
            status = "waiting",
            startsMs = 1_000L,
            endsMs = 2_000L,
            winStart = 540L,
            winEnd = 600L,
            timeAnchor = "morning",
            outcome = "Ship v1",
            waitingOn = "Alice",
            wakeAtMs = 3_000L,
            heavy = true,
            code = "TASK-12",
            altCodes = listOf("TASK-3", "TASK-7"),
        )
        Catalogue.save(platform, listOf(entry, CatalogueEntry("e2", listOf("Note"), "Plain", null, null)), 99L, "db")
        val loaded = Catalogue.load(platform).items
        assertEquals(2, loaded.size)
        val first = loaded[0]
        assertEquals(1_000L, first.startsMs)
        assertEquals(2_000L, first.endsMs)
        assertEquals(540L, first.winStart)
        assertEquals(600L, first.winEnd)
        assertEquals("morning", first.timeAnchor)
        assertEquals("Ship v1", first.outcome)
        assertEquals("Alice", first.waitingOn)
        assertEquals(3_000L, first.wakeAtMs)
        assertTrue(first.heavy)
        assertEquals("TASK-12", first.code)
        assertEquals(listOf("TASK-3", "TASK-7"), first.altCodes)

        val second = loaded[1]
        assertFalse(second.heavy)
        assertEquals(null, second.code)
        assertEquals(emptyList(), second.altCodes)
    }
}
