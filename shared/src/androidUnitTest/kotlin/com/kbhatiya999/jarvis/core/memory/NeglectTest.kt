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

    @Test fun theSentenceSaysTheHistoryInPlainWords() {
        val e = Neglect.Entry("w1", "the marriage evaluation", at("2026-11-14"), at("2026-12-04"), 5)
        assertEquals(
            "I have asked about the marriage evaluation 5 times since 14 November (3 weeks) without an answer. Keep it, schedule it for later, or drop it?",
            Neglect.sentence(e, at("2026-12-05"), dateOf),
        )
        val old = e.copy(firstAt = at("2026-09-01"))
        assertEquals(
            "I have asked about the marriage evaluation 5 times since 1 September (3 months) without an answer. It may not be needed any more. Keep it, schedule it for later, or drop it?",
            Neglect.sentence(old, at("2026-12-05"), dateOf),
        )
        assertTrue("twice" in Neglect.sentence(e.copy(count = 2), at("2026-12-05"), dateOf) && "once" in Neglect.sentence(e.copy(count = 1), at("2026-12-05"), dateOf))
        assertTrue("that private item" in Neglect.sentence(e.copy(visibility = "private"), at("2026-12-05"), dateOf))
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

    @Test fun theHandOverCarriesTheCountsAndNeverActs() {
        val s = Neglect.Store().miss("w1", "Evaluate marriage prospect", at("2026-11-14")).miss("w1", "Evaluate marriage prospect", at("2026-11-20")).miss("w1", "Evaluate marriage prospect", at("2026-12-01"))
            .miss("w3", "Secret thing", at("2026-11-01"), "private").miss("w3", "", at("2026-11-02"), "private").miss("w3", "", at("2026-11-03"), "private").postponed("w3", "", at("2026-11-04"), "private")
            .miss("w4", "Rare", at("2026-12-01"))
        val text = Neglect.handOver(s, 3, at("2026-12-05"), dateOf)!!
        assertTrue(text.startsWith(Neglect.REQUEST) && "keep it, schedule it for later, or drop it" in text && "never act without my yes" in text, text)
        assertTrue("w1 “Evaluate marriage prospect” asked 3 times, since 14 November (3 weeks)" in text, text)
        assertTrue("w3 a private item asked 3 times, pushed back once, since 1 November" in text && "Secret thing" !in text && "w4" !in text, "a private title never travels; below the threshold is not sent: $text")
        assertNull(Neglect.handOver(Neglect.Store(), 3, 0L, dateOf))
        assertEquals("w3=3/1,w1=3/0", Neglect.signature(s, 3))
    }

    @Test fun notTodayIsNotAMissAndKeepsTheDay() {
        val s = Neglect.Store().notToday("w5", "Evaluate marriage prospect", at("2026-12-05"), "2026-12-05")
        assertEquals(0, s.get("w5")!!.count); assertEquals(1, s.get("w5")!!.notToday)
        assertEquals(setOf("w5"), s.notTodayOn("2026-12-05")); assertTrue(s.notTodayOn("2026-12-06").isEmpty())
        assertTrue(s.neglected(1).isEmpty(), "a not-today alone never reaches the neglect threshold")
        val text = Neglect.handOver(s.miss("w5", "x", 10).miss("w5", "x", 11).miss("w5", "x", 12), 3, at("2026-12-05"), dateOf)!!
        assertTrue(", not today 1" in text, text)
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

    @Test fun aNotificationNobodyAnsweredForADayIsOneMiss() {
        val c = Candidate("w-n", Origin.STEP, 2, 0L, "n")
        val l = Ledger(listOf(Ledger.row(c, 1_000L, 1_000L, Channel.NOTIFY, Reaction.PENDING)))
        val (after, stale) = l.settleStaleNotifications(1_000L + 25 * 3_600_000L, 24 * 3_600_000L)
        assertEquals(listOf("w-n"), stale.map { it.item }); assertEquals(Reaction.IGNORED, after.rows.single().reaction)
        assertTrue(l.settleStaleNotifications(2_000L, 24 * 3_600_000L).second.isEmpty())
    }

    // ---- 40/4.3

    @Test fun aHeavyItemAsksFirstAndOnlyTheGraphMarksIt() {
        assertEquals("Is today a good day to talk about the marriage evaluation?", HeavyAsk.question("the marriage evaluation"))
        assertEquals("Is today a good day to talk about that private matter?", HeavyAsk.question("secret", readable = false))
        assertTrue(HeavyAsk.isHeavy("w1", setOf("w1")) && !HeavyAsk.isHeavy("w2", setOf("w1")), "no guess from words or ignores")
        assertTrue("not_now" in HeavyAsk.VOICE_RULE && "consult_mind" in HeavyAsk.VOICE_RULE)
        assertEquals(5L, HeavyAsk.nextTry(5L, 9L)); assertEquals(9L, HeavyAsk.nextTry(null, 9L))
        val row = mapOf("ready" to JsonPrimitive(1), "heavy_ids" to JsonArray(listOf(JsonPrimitive("w1"), JsonPrimitive("w9"))))
        assertEquals(setOf("w1", "w9"), WorkingSetReader.fromRow(row, 0L, "c", "UTC").heavyIds)
        assertTrue(WorkingSetReader.fromRow(mapOf("ready" to JsonPrimitive(1)), 0L, "c", "UTC").heavyIds.isEmpty())
        assertTrue(Prompts_wakeTalkWith().contains("HEAVY SUBJECT") && !Prompts_wakeTalkWithout().contains("HEAVY SUBJECT"))
    }

    private fun Prompts_wakeTalkWith() = com.kbhatiya999.jarvis.core.Prompts.wakeTalk("x", "now", HeavyAsk.VOICE_RULE)
    private fun Prompts_wakeTalkWithout() = com.kbhatiya999.jarvis.core.Prompts.wakeTalk("x", "now")

    // ---- 40/4.5

    @Test fun theBasicsAnchorsAndMigrateCheckAreReadOnly() {
        val payload = """{"essentials":["a"],"anchors":[
            {"label":"office","at":"10:30","kind":"start"},
            {"label":"wake","at":"08:30","kind":"wake","days":[1,2,3,4,5]},
            {"label":"sleep by","at":"00:30","kind":"sleep"},
            {"label":"cooking","at":"20:00","kind":"meal","ready_by":"19:30"},
            {"label":"odd","at":"later"},{"label":"odd2","at":"25:00"},{"label":"x","at":"07:00","kind":"mystery"}],
            "migrate_check":[{"id":"w1","title":"Evaluate","migration_count":4,"last_migrated_at":"2026-12-01"},{"title":"no id","migration_count":3},{"id":"w2","title":"no count"}]}"""
        val a = Basics.anchors(payload)
        assertEquals(listOf("office", "wake", "sleep by", "cooking", "x"), a.map { it.label }, "an unreadable time is dropped, never guessed")
        assertEquals(10 * 60 + 30, a[0].atMin); assertEquals("start", a[0].kind); assertEquals(setOf(1, 2, 3, 4, 5), a[1].days)
        assertEquals(30, a[2].atMin); assertEquals("sleep", a[2].kind)
        assertEquals(19 * 60 + 30, a[3].readyByMin); assertEquals("fixed", a[4].kind, "an unknown kind reads as fixed")
        assertTrue(a[1].on(3) && !a[1].on(6) && a[0].on(7))
        assertEquals(listOf(Basics.Migrating("w1", "Evaluate", 4, "2026-12-01")), Basics.migrateCheck(payload))
        assertTrue(Basics.anchors(null).isEmpty() && Basics.anchors("not json").isEmpty() && Basics.migrateCheck("{}").isEmpty())
        val row = mapOf("ready" to JsonPrimitive(1), "basics_payload" to JsonPrimitive(payload))
        val ws = WorkingSetReader.fromRow(row, 0L, "c", "UTC")
        assertEquals(5, ws.anchors.size); assertEquals(1, ws.migrateCheck.size)
    }

    @Test fun theSkillSaysWhatToDoWithTheCountsAndTheCleanse() {
        val t = SkillParts.CHARTER_CLEANSE.text
        for (w in listOf("CLEANSE", "SERVES edge, never IN", "more than 8 active Projects", "nothing is ever deleted", "NEGLECT", "Neglected on my phone", "keep it (migrate), schedule it for later", "drop it", "never drop or move one silently", "REVIEWS, no guilt", "Note inside its Area"))
            assertTrue(w in t, "the skill says: $w")
        assertEquals(Neglect.REQUEST, "Neglected on my phone")
        assertTrue(Neglect.REQUEST in t, "the skill listens for the very words the phone sends")
        assertEquals(setOf("want", "times", "horizon"), Templates.parameters(SkillParts.SHAPE_MIGRATE))
        assertEquals(setOf("want", "heavy"), Templates.parameters(SkillParts.SHAPE_SET_HEAVY))
        assertTrue("anchors" in SkillParts.GRAPH_ASK.text && "migrate_check" in SkillParts.GRAPH_ASK.text && "heavy" in SkillParts.GRAPH_ASK.text)
    }
}
