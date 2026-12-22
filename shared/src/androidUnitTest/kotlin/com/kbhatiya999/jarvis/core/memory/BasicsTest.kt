package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 14/3: the Basics record is a snapshot with a time. These are the rules about when it is stale, who wrote it and how it is said. */
class BasicsTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val clock get() = jarvis.agent.clock
    private val h = 3_600_000L
    private val now = 1_800_000_000_000L

    @Test fun itIsMissingFreshOrStaleByItsAge() {
        assertEquals(Basics.State.MISSING, Basics.state(null, now))
        assertEquals(Basics.State.FRESH, Basics.state(now - 11 * h, now))
        assertEquals(Basics.State.STALE, Basics.state(now - 13 * h, now))
    }

    @Test fun thePayloadIsSummarisedWithItsNextStepsAndPrivateOnesOnlyCounted() {
        val payload = """{"essentials":["Take medicine"],"overdue":[{"id":"w1","title":"Finalize plan","due":"2026-11-27","next_step":true},{"id":"w2","title":"Call DKB","next_step":false}],
            "hard_deadlines":[{"id":"w3","title":"Release","due":"2026-11-30","next_step":false}],"top":[{"id":"w1","title":"Finalize plan","why":"blocks Dev Done"}],"private":2,"unsorted":4}"""
        val text = Basics.summary(payload)!!
        for (part in listOf("essential: Take medicine", "overdue: Finalize plan (next step planned), Call DKB (no next step)", "hard deadlines: Release (no next step)", "top: Finalize plan", "2 private not named", "4 unsorted"))
            assertTrue(part in text, "$part in $text")
        assertNull(Basics.summary(null)); assertNull(Basics.summary("not json")); assertNull(Basics.summary("{}"))
        assertTrue(Basics.summary(payload, maxChars = 30)!!.length <= 30)
    }

    @Test fun anchorsRoundTripJsonAndMergeWithPhoneFirstPrecedence() {
        val list = listOf(
            Basics.Anchor("Wake", 7 * 60 + 30, "wake"),
            Basics.Anchor("Cooking", 20 * 60, "meal", readyByMin = 19 * 60 + 15, days = setOf(1, 3, 5)),
            Basics.Anchor("Sleep by", 0 * 60 + 30, "sleep"),
        )
        val encoded = Basics.anchorsToJson(list)
        assertEquals(list, Basics.parseAnchorsJson(encoded))
        assertEquals(emptyList(), Basics.parseAnchorsJson(null))
        assertEquals(emptyList(), Basics.parseAnchorsJson("not json"))

        val graph = listOf(
            Basics.Anchor("wake", 8 * 60 + 30, "wake"),
            Basics.Anchor("Office", 10 * 60 + 30, "start"),
            Basics.Anchor("Sleep", 23 * 60 + 30, "sleep"),
        )
        val remote = listOf(
            Basics.Anchor("Wake", 8 * 60, "wake"),
            Basics.Anchor("Lunch", 13 * 60, "meal"),
        )
        val phone = listOf(
            Basics.Anchor("wake", 7 * 60 + 15, "wake"),
        )
        val merged = Basics.mergeAnchors(phone, remote, graph)
        assertEquals(4, merged.size)
        assertEquals(7 * 60 + 15, merged.first { it.kind == "wake" }.atMin, "phone overrides remote and graph")
        assertEquals(10 * 60 + 30, merged.first { it.kind == "start" }.atMin, "graph anchor not overridden stays")
        assertEquals(13 * 60, merged.first { it.kind == "meal" }.atMin, "remote anchor unioned")
        assertEquals(23 * 60 + 30, merged.first { it.kind == "sleep" }.atMin)
    }

    @Test fun memorySettingsPersistsPhoneAnchorsAcrossReads() {
        val settings = MemorySettings(FakePlatform(), { null })
        assertTrue(settings.phoneAnchors().isEmpty())
        val anchors = listOf(Basics.Anchor("Wake", 7 * 60, "wake"), Basics.Anchor("Sleep", 23 * 60, "sleep"))
        settings.savePhoneAnchors(anchors)
        assertEquals(anchors, settings.phoneAnchors())
        assertTrue(!settings.phoneAnchorsJson.isNullOrBlank())
        settings.savePhoneAnchors(emptyList())
        assertNull(settings.phoneAnchorsJson)
        assertTrue(settings.phoneAnchors().isEmpty())
    }
}
