package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Candidate
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 40/4.2 the neglect count and 40/4.3 the heavy ask, and 40/4.5 what the Basics payload carries. */
class NeglectTest {
    private val clock = UtcClock { 0 }
    private fun at(day: String, hhmm: String = "10:00") = clock.parseLocal("${day}T$hhmm")!!
    private val dateOf: (Long) -> String = clock::localDate

    @Test fun missesCountFromTheFirstAskedTime() {
        var s = Neglect.Store()
        s = s.miss("w1", "Evaluate marriage prospect", at("2026-11-14"))
        s = s.miss("w1", "Evaluate marriage prospect", at("2026-11-20"))
        s = s.miss("w1", "Evaluate marriage prospect", at("2026-12-01"))
        val e = s.get("w1")!!
        assertEquals(3, e.count); assertEquals(at("2026-11-14"), e.firstAt); assertEquals(at("2026-12-01"), e.lastAt)
        assertEquals(listOf("w1"), s.neglected(3).map { it.id }); assertTrue(s.neglected(4).isEmpty())
        assertTrue(s.answered(listOf("w1")).entries.isEmpty(), "an answer ends the count")
        assertTrue(Neglect.Store().miss("phone:x", "t", 1L).entries.isEmpty() && Neglect.Store().miss("look:floor", "t", 1L).entries.isEmpty(), "only real items")
    }

    @Test fun pushingBackIsCountedApartAndAlsoReachesTheThreshold() {
        var s = Neglect.Store()
        repeat(3) { s = s.postponed("w2", "Call the bank", at("2026-11-20") + it) }
        assertEquals(0, s.get("w2")!!.count); assertEquals(3, s.get("w2")!!.postponed)
        assertEquals(listOf("w2"), s.neglected(3).map { it.id }, "three push backs reach it, as three unanswered asks do")
        assertEquals(
            "Call the bank has been pushed back 3 times since 20 November (2 weeks). Keep it, schedule it for later, or drop it?",
            Neglect.sentence(s.get("w2")!!, at("2026-12-05"), dateOf),
        )
        val both = s.miss("w2", "Call the bank", at("2026-12-02")).get("w2")!!
        assertTrue("asked about Call the bank once since 20 November" in Neglect.sentence(both, at("2026-12-05"), dateOf) && "pushed back 3 times" in Neglect.sentence(both, at("2026-12-05"), dateOf))
    }

    @Test fun theStoreSurvivesItsTextAndForgetsTheVeryOld() {
        val s = Neglect.Store().miss("w1", "A", at("2026-11-14"), "private").notToday("w1", "A", at("2026-11-15"), "2026-11-15").postponed("w1", "A", at("2026-11-16"))
        val back = Neglect.Store.decode(s.encode())
        assertEquals(s.entries, back.entries)
        assertTrue(Neglect.Store.decode("not json").entries.isEmpty() && Neglect.Store.decode(null).entries.isEmpty())
        assertTrue(s.prune(at("2026-11-16") + Neglect.KEEP_MS + 1).entries.isEmpty())
        assertEquals(1, s.prune(at("2026-11-17")).entries.size)
    }

    @Test fun aNotTodayIsNeitherAStrikeNorAHandledStep() {
        val c = Candidate("w-h", Origin.STEP, 2, at("2026-12-05"), "heavy")
        val l = Ledger(listOf(Ledger.row(c, 1_000L, 1_000L, Channel.VOICE, Reaction.PENDING)))
        val settled = l.settleLatestNotToday()
        assertEquals(Reaction.NOT_TODAY, settled.rows.single().reaction)
        assertEquals(0, settled.strikes("w-h"), "no strike, so no back-off")
        assertEquals(null, settled.cooldownEnd("w-h"))
        assertTrue(!settled.handled(c.key), "the step is tried again in the next window")
        assertEquals(1, settled.spent(0), "it still counts as the day's interruption")
        assertEquals(listOf("w-h"), l.latestPendingItems().map { it.item })
    }

    // ---- 40/4.3

    private fun Prompts_wakeTalkWith() = com.kbhatiya999.jarvis.core.Prompts.wakeTalk("x", "now", HeavyAsk.VOICE_RULE)
    private fun Prompts_wakeTalkWithout() = com.kbhatiya999.jarvis.core.Prompts.wakeTalk("x", "now")

    // ---- 40/4.5

}
