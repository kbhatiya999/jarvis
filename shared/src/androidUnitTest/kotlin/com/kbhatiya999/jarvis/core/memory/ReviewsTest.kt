package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.DAY
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 31/6.4 The review rituals, phone half: when each of the four is open (weekly on Sunday evening, monthly from the first Sunday, yearly in the last week of December, a Season goal at its midpoint and its end),
 * which one is shown (one a day), how "Not now" rolls them, and that the speak gate never gives one a voice. Pure tables; the record of a review on a real Neo4j is [GoalsLiveTest]'s.
 */
class ReviewsTest {
    private fun d(y: Int, m: Int, day: Int) = Day(y, m, day)
    private fun keys(day: Day, minute: Int, goals: List<Goals.Goal> = emptyList(), now: Long = day.epochDay * DAY + minute * 60_000L, config: Reviews.Config = Reviews.Config()) =
        Reviews.open(now, day, minute, goals, config).map { it.key }

    private fun season(id: String = "g1", created: Long, target: Long?, reviewed: Long? = null) =
        Goals.Goal(id, "Run", Goals.Level.SIX_MONTHS, Ladder.SEASON, "active", created, target, null, null, null, null, emptyList(), null, reviewed, null)

    @Test fun theFixtureDaysAreWhatTheTestsSay() {
        assertEquals(7, d(2026, 12, 6).isoDow, "6 Dec 2026 is a Sunday"); assertEquals(d(2026, 12, 6), Reviews.firstSunday(d(2026, 12, 20))); assertEquals(d(2027, 1, 3), Reviews.firstSunday(d(2027, 1, 20)))
        assertEquals(d(2026, 11, 1), Reviews.firstSunday(d(2026, 11, 9)), "the 1st of the month can itself be the first Sunday")
    }

    @Test fun theWeeklyReviewOpensOnSundayAtTheSlotAndWaitsUntilMondayNoon() {
        val sun = d(2026, 12, 6)
        assertEquals(emptyList(), keys(d(2026, 12, 5), 20 * 60), "Saturday: nothing")
        assertEquals(emptyList(), keys(sun, 1079).filter { it.startsWith("week") }, "just before the slot")
        assertEquals(listOf("week:2026-12-06"), keys(sun, 1080).filter { it.startsWith("week") })
        assertEquals(listOf("week:2026-12-06"), keys(sun, 23 * 60 + 59).filter { it.startsWith("week") })
        assertEquals(listOf("week:2026-12-06"), keys(d(2026, 12, 7), 700).filter { it.startsWith("week") }, "Monday morning: last evening's still waits, under last evening's key")
        assertEquals(emptyList(), keys(d(2026, 12, 7), 721).filter { it.startsWith("week") }, "after Monday noon it is gone")
        assertEquals(listOf("week:2026-12-13"), keys(d(2026, 12, 13), 1100).filter { it.startsWith("week") }, "the next Sunday is a new occurrence")
        assertEquals(listOf("week:2026-12-06"), keys(sun, 600, config = Reviews.Config(weeklyAtMin = 540)).filter { it.startsWith("week") }, "the slot is a setting")
    }

    @Test fun theMonthlyReviewIsOpenFromTheFirstSundayToTheEndOfTheMonth() {
        assertEquals(emptyList(), keys(d(2026, 12, 5), 20 * 60).filter { it.startsWith("month") }, "the Saturday before the first Sunday")
        assertEquals(emptyList(), keys(d(2026, 12, 6), 600).filter { it.startsWith("month") }, "the first Sunday, before the slot")
        assertEquals(listOf("month:2026-12"), keys(d(2026, 12, 6), 1080).filter { it.startsWith("month") })
        assertEquals(listOf("month:2026-12"), keys(d(2026, 12, 20), 600).filter { it.startsWith("month") }, "it stays a card until it is done")
        assertEquals(emptyList(), keys(d(2027, 1, 2), 1200).filter { it.startsWith("month") }, "January's first Sunday is the 3rd")
        assertEquals(listOf("month:2027-01"), keys(d(2027, 1, 3), 1200).filter { it.startsWith("month") })
    }

    @Test fun theYearlyReviewIsTheLastWeekOfDecember() {
        assertEquals(emptyList(), keys(d(2026, 12, 24), 600).filter { it.startsWith("year") })
        assertEquals(listOf("year:2026"), keys(d(2026, 12, 25), 600).filter { it.startsWith("year") })
        assertEquals(listOf("year:2026"), keys(d(2026, 12, 31), 600).filter { it.startsWith("year") })
        assertEquals(emptyList(), keys(d(2027, 1, 1), 600).filter { it.startsWith("year") })
        assertEquals(emptyList(), keys(d(2026, 11, 28), 600).filter { it.startsWith("year") })
    }

    @Test fun aSeasonGoalIsReviewedAtItsMidpointAndAtItsEndAndNotAgainOnceReviewed() {
        val created = 0L; val target = 200 * DAY; val mid = 100 * DAY
        val g = season(created = created, target = target)
        val day = Day.ofEpochDay(0)
        fun at(ms: Long, goal: Goals.Goal = g) = Reviews.open(ms, day, 600, listOf(goal)).filter { it.kind == Reviews.Kind.SEASON }.map { it.key }
        assertEquals(emptyList(), at(mid - 1)); assertEquals(listOf("season:g1:mid"), at(mid)); assertEquals(listOf("season:g1:mid"), at(mid + 13 * DAY))
        assertEquals(emptyList(), at(mid + 15 * DAY), "the midpoint review is open for two weeks")
        assertEquals(emptyList(), at(mid, season(created = created, target = target, reviewed = mid + 1)), "reviewed since the midpoint")
        assertEquals(listOf("season:g1:end"), at(target + 3 * DAY)); assertEquals(emptyList(), at(target + 31 * DAY))
        assertEquals(emptyList(), at(target, season(created = created, target = target, reviewed = target)), "reviewed at its end")
        assertEquals(emptyList(), at(mid, season(created = created, target = null)), "no date, no milestones")
        val year = Goals.Goal("y", "Fit", Goals.Level.YEARLY, Ladder.YEAR, "active", created, target, null, null, null, null, emptyList(), null, null, null)
        assertEquals(emptyList(), at(mid, year), "only Season goals have their own review")
        assertEquals("Run", Reviews.open(mid, day, 600, listOf(g)).single().goalTitle)
    }

    @Test fun eachKindCanBeSwitchedOff() {
        val all = Reviews.Kind.entries.map { it.wire }.toSet()
        assertEquals(emptyList(), keys(d(2026, 12, 27), 1200, config = Reviews.Config(off = all)))
        assertEquals(listOf("month:2026-12", "year:2026"), keys(d(2026, 12, 27), 600, config = Reviews.Config(off = setOf("week"))).sorted())
        assertEquals(listOf("week:2026-12-27"), keys(d(2026, 12, 27), 1200, config = Reviews.Config(off = setOf("month", "year"))))
    }

    @Test fun notNowAndHandledHideAReviewAndTheWeeklyOneRollsAfterTwo() {
        val today = d(2026, 12, 6)
        val week = Reviews.Due(Reviews.Kind.WEEK, "week:2026-12-06", "Weekly review", "")
        val month = Reviews.Due(Reviews.Kind.MONTH, "month:2026-12", "Monthly review", "")
        val open = listOf(week, month)
        assertEquals(open, Reviews.visible(open, emptySet(), emptyMap(), today))
        assertEquals(listOf(month), Reviews.visible(open, setOf(week.key), emptyMap(), today), "handed to Gemini once")
        assertEquals(listOf(month), Reviews.visible(open, emptySet(), mapOf(week.key to Reviews.Mark(1, "2026-12-06")), today), "Not now hides it for today")
        assertEquals(open, Reviews.visible(open, emptySet(), mapOf(week.key to Reviews.Mark(1, "2026-12-06")), d(2026, 12, 7)), "and it is back tomorrow")
        assertEquals(listOf(month), Reviews.visible(open, emptySet(), mapOf(week.key to Reviews.Mark(2, "2026-12-05")), d(2026, 12, 7)), "twice and the weekly one is skipped: it rolls to the next Sunday")
        assertEquals(open, Reviews.visible(open, emptySet(), mapOf(month.key to Reviews.Mark(5, "2026-12-05")), d(2026, 12, 7)), "a monthly one never rolls away, however often it was put off")
        assertEquals(listOf(week, month), Reviews.visible(open, emptySet(), mapOf(month.key to Reviews.Mark(5, "2026-12-05")), today), "only hidden for the day it was said")
    }

    @Test fun atMostOneCardADayTheHeaviestKindAndNoneOnceOneWasStarted() {
        val w = Reviews.Due(Reviews.Kind.WEEK, "week:x", "Weekly review", ""); val m = Reviews.Due(Reviews.Kind.MONTH, "month:x", "Monthly review", ""); val y = Reviews.Due(Reviews.Kind.YEAR, "year:x", "Yearly review", "")
        val s = Reviews.Due(Reviews.Kind.SEASON, "season:g:mid", "Season review", "", "g", "Run")
        assertEquals(y, Reviews.card(listOf(w, m, s, y), false)); assertEquals(s, Reviews.card(listOf(w, m, s), false)); assertEquals(m, Reviews.card(listOf(w, m), false))
        assertNull(Reviews.card(listOf(w, m, s, y), true), "one prompt a day: a review started today is the day's"); assertNull(Reviews.card(emptyList(), false))
    }

    @Test fun aRitualSkippedThreeTimesSaysSoAndTheWrapLineOnlyPointsAtToday() {
        val marks = (1..3).associate { "week:2026-11-$it" to Reviews.Mark(2, "2026-11-0$it") } + ("month:2026-11" to Reviews.Mark(2, null))
        assertEquals("skipped 3 times: move it or turn it off", Reviews.skipNote(Reviews.Kind.WEEK, marks)); assertNull(Reviews.skipNote(Reviews.Kind.MONTH, marks))
        assertNull(Reviews.skipNote(Reviews.Kind.WEEK, marks.mapValues { Reviews.Mark(1, null) }))
        assertNull(Reviews.wrapLine(null))
        val line = Reviews.wrapLine(Reviews.Due(Reviews.Kind.SEASON, "season:g:end", "Season review", "", "g", "Run"))!!
        assertTrue("season review of “run”" in line.lowercase(), line)
        assertTrue("do not start it" in line && "ask nothing" in line, "the wrap never runs the review")
    }

    @Test fun theGateAnswersEveryReviewWithTheDigestWhateverTheStateAndNeverAVoice() {
        assertEquals(SpeakPolicy.Kind.SUGGESTION, SpeakPolicy.Origin.REVIEW.kind); assertTrue(!SpeakPolicy.Origin.REVIEW.voice)
        val c = SpeakPolicy.Candidate("week:2026-12-06", SpeakPolicy.Origin.REVIEW, urgency = 0, title = "Weekly review")
        val now = 1_800_000_000_000L
        val budgets = listOf(SpeakPolicy.Budget(), SpeakPolicy.Budget(perDay = 0, voiceFromUrgency = 0), SpeakPolicy.Budget(perDay = 100, urgentReserve = 100, voiceFromUrgency = 0))
        for (b in budgets) for (hour in listOf(3, 10, 22)) for (asleep in listOf(false, true)) {
            val dec = SpeakPolicy.decide(c, SpeakPolicy.State(now - 10 * 3_600_000L, hour, canSpeak = true, asleep = asleep, inUse = true), Ledger(), b, now)
            assertTrue(dec is SpeakPolicy.Decision.Digest, "$b $hour $asleep -> $dec")
        }
    }

    @Test fun theRequestToGeminiCarriesTheCountsAndSaysHowToRecordItOnlyWhenTheNodeListsReviews() {
        val due = Reviews.Due(Reviews.Kind.WEEK, "week:2026-12-06", "Weekly review", "Sunday evening")
        val pack = listOf("Routine: Walk 3 of 4", "Stuck deadlines: 1")
        val with = Reviews.request(due, pack, recordable = true)
        val without = Reviews.request(due, pack, recordable = false)
        for (r in listOf(with, without)) assertTrue("Walk 3 of 4" in r && "weekly review" in r, r)
        assertNotNull(with); assertTrue(with != without, "the way to record it differs")
        assertTrue("write the review record" in with && "write the review record" !in without && "write nothing about the review" in without, "only a node that lists reviews is asked to record one")
    }

    private val core = java.io.File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory")
    private fun src(name: String) = java.io.File(core, name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n")

    /** The memory's side of a review: it asks the gate only (urgency 0), posts and speaks nothing, asks no model of its own, and is offered after the working set is read. */
    @Test fun aReviewAsksTheGateAndIsNeverSpokenPostedOrPutToAModel() {
        val memory = src("Memory.kt")
        val admit = memory.substringAfter("fun admitReviews(").substringBefore("\n    }\n")
        assertTrue("SpeakPolicy.decide(" in admit && "SpeakPolicy.Origin.REVIEW" in admit && "urgency = 0" in admit, "a candidate of its own origin, urgency 0")
        for (bad in listOf("notify(", "handOffHost", "runWake(", "speak(", "chat.", "askModel", "FreeLlm")) assertTrue(bad !in admit, "admitReviews does not use $bad")
        assertTrue("admitReviews()" in memory.substringAfter("admitSuggestions()").take(200), "offered right after the suggestions")
        val start = memory.substringAfter("fun startReview(").substringBefore("\n    }\n")
        assertTrue("askGeminiNowAsync(" in start && "runWake(" !in start && "chat." !in start, "Start is the usual hand-off to Gemini, not a phone model")
        for (name in listOf("Reviews.kt", "GoalProgress.kt", "Goals.kt", "GoalDay.kt")) for (bad in listOf("FreeLlm", "Router", "askModel", "GeminiLive", "notify(", "Platform", "graph.run", "settings.", "HttpClient")) assertTrue(bad !in src(name), "$name names $bad")
        assertEquals(2, Regex("""MorningBrief\.describe\([^\n]*goalFocus\(privateAllowed = false\)""").findAll(memory).count(), "both briefs take the one goal item, and never a private one")
    }
}
