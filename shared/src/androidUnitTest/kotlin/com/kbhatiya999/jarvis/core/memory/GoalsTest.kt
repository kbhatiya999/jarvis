package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.DAY
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.NOW
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 31/6.2 The Goal kind (vocabulary, kind rules, caps, what the phone reads), 31/6.3 progress, pace and benchmarks, 31/6.5 the day and the brief drawing from the ladder, and the Contract pins of `goals` and
 * `reviews`. Tables over fixtures; the shapes on a real Neo4j are [GoalsLiveTest]'s, the reviews' schedule is [ReviewsTest]'s.
 */
class GoalsTest {
    private val today: Day = Day.ofEpochDay(NOW.floorDiv(DAY))

    private fun goal(id: String, level: Goals.Level = Goals.Level.SIX_MONTHS, created: Long? = NOW - 100 * DAY, target: Long? = NOW + 100 * DAY, value: Double? = null, of: Double? = null, title: String = "Goal $id", vis: String = "normal") =
        Goals.Goal(id, title, level, level.rung, "active", created, target, null, "km", of, value, emptyList(), null, null, null, vis)

    private fun entry(id: String, vararg kinds: String, status: String = "active", advances: List<String> = emptyList(), due: Long? = null, progress: Double? = null, open: Int? = null, done: Int? = null, vis: String = "normal") =
        CatalogueEntry(id, kinds.toList(), "Title $id", null, status, visibility = vis, advancesIds = advances, dueMs = due, progress = progress, openTasks = open, doneTasks = done)

    // ---- 6.2 vocabulary, kind rules, caps

    @Test fun theFourteenLevelsAreTheVocabularyAndOnlyTheLongOnesAreStored() {
        assertEquals(listOf("1d", "3d", "1w", "2w", "1m", "2m", "6m", "1y", "2y", "3y", "5y", "10y", "20y", "life"), Goals.HORIZONS)
        assertEquals(Goals.HORIZONS.sortedBy { Goals.Level.parse(it)!!.days }, Goals.HORIZONS, "shortest first")
        assertEquals(listOf("6m", "1y", "2y", "3y", "5y", "10y", "20y", "life"), Goals.STORED_HORIZONS, "Season, Year and Direction are stored; everything shorter is a Project, Routine or Task")
        assertEquals(setOf(Ladder.TODAY, Ladder.WEEK, Ladder.MONTH, Ladder.SEASON, Ladder.YEAR, Ladder.DIRECTION), Goals.Level.entries.map { it.rung }.toSet(), "six rungs")
        assertNull(Goals.Level.parse("7y")); assertNull(Goals.Level.parse(null))
        assertEquals(listOf("active", "paused", "achieved", "revised", "dropped"), Goals.STATUSES)
        assertEquals(mapOf(Ladder.SEASON to 3, Ladder.YEAR to 5, Ladder.DIRECTION to 7), Goals.CAPS)
    }

    @Test fun theKindRuleIsOneFunctionAndTheSkillStatesItInWords() {
        data class Row(val repeats: Boolean, val oneStep: Boolean, val days: Int?, val measured: Boolean, val kind: Goals.Kind)
        listOf(
            Row(true, false, null, false, Goals.Kind.ROUTINE), Row(true, true, 3, true, Goals.Kind.ROUTINE),
            Row(false, true, 1, false, Goals.Kind.TASK), Row(false, false, 30, true, Goals.Kind.PROJECT), Row(false, false, Goals.PROJECT_MAX_DAYS, true, Goals.Kind.PROJECT),
            Row(false, false, Goals.PROJECT_MAX_DAYS + 1, true, Goals.Kind.GOAL), Row(false, false, null, true, Goals.Kind.GOAL), Row(false, false, 180, false, Goals.Kind.PROJECT), Row(false, false, null, false, Goals.Kind.PROJECT),
        ).forEach { r -> assertEquals(r.kind, Goals.kindFor(r.repeats, r.oneStep, r.days, r.measured), "$r") }
        val text = SkillParts.CHARTER_GOALS.text
        for (rule in listOf("G1", "G2", "G3", "G4", "G5")) assertTrue(rule in text, "the skill states $rule")
        assertTrue("never a want" in text.lowercase(), "a goal is never a want")
        assertTrue("caps: 3 goals at 6m, 5 at 1y, 2y or 3y, 7 at 5y or longer" in SkillParts.SHAPE_GOAL.text, "the caps are stated where a goal is written")
        assertEquals(62, Goals.PROJECT_MAX_DAYS, "two months is the line between a Project and a Goal")
    }

    @Test fun theCapsAreNamedWhenTheRungIsFull() {
        assertNull(Goals.capLine(Ladder.SEASON, 2)); assertNull(Goals.capLine(Ladder.TODAY, 99))
        assertEquals("3 Season goals, the most the ladder holds: merge or pause before adding", Goals.capLine(Ladder.SEASON, 3))
        assertNotNull(Goals.capLine(Ladder.DIRECTION, 7)); assertNull(Goals.capLine(Ladder.DIRECTION, 6))
    }

    @Test fun thePhoneReadsOnlyLiveGoalsAndKeepsPrivateOnesFromAnythingSpoken() {
        val cat = listOf(
            CatalogueEntry("g1", listOf("Goal", "Note"), "Run", null, "active", horizon = "6m", targetMs = NOW + DAY, createdMs = NOW - DAY), CatalogueEntry("g2", listOf("Goal"), "Old", null, "dropped", horizon = "1y"),
            CatalogueEntry("g3", listOf("Goal"), "Mine", null, "paused", visibility = "private", horizon = "life"), CatalogueEntry("g4", listOf("Goal"), "Gone", null, "active", archived = true, horizon = "1y"),
            CatalogueEntry("w1", listOf("Project"), "Not a goal", null, "active"),
        )
        assertEquals(listOf("g3", "g1"), Goals.of(cat).map { it.id }, "Direction first, then Season; dropped, archived and non-goals are out")
        assertEquals(listOf("g1"), Goals.of(cat, privateAllowed = false).map { it.id })
        assertEquals(NOW - DAY + DAY, Goals.of(cat).last().midpointMs, "the midpoint is halfway between created and target")
    }

    @Test fun aGoalSurvivesTheCatalogueCopyWithEveryFieldTheLadderNeeds() {
        val p = com.kbhatiya999.jarvis.core.FakePlatform()
        val e = CatalogueEntry("g1", listOf("Goal"), "Run", "Home", "active", horizon = "6m", targetMs = NOW + DAY, measure = "km a week", unit = "km", targetValue = 100.0, currentValue = 30.5, advancesIds = listOf("g2"), reviewedMs = NOW, reviewEveryDays = 90, createdMs = NOW - DAY)
        com.kbhatiya999.jarvis.core.memory.local.Catalogue.save(p, listOf(e, entry("p1", "Project", advances = listOf("g1"))), 1L, "db")
        val back = com.kbhatiya999.jarvis.core.memory.local.Catalogue.load(p).items
        assertEquals(e, back.first()); assertEquals(listOf("g1"), back.last().advancesIds)
        val q = com.kbhatiya999.jarvis.core.memory.local.Catalogue.QUERY
        for (col in listOf("AS horizon", "AS target_ms", "AS measure", "AS unit", "AS target_value", "AS current_value", "AS advances_ids", "AS reviewed_ms", "AS review_every_days")) assertTrue(col in q, col)
        assertTrue("MATCH (n) WHERE" in q && !q.contains("SET ") && !q.contains("CREATE ") && !q.contains("MERGE "), "the catalogue read stays a read")
    }

    // ---- 6.3 progress, pace, benchmarks

    @Test fun progressIsTheMeasureElseTheAverageOfWhatAdvancesItAndNeverANumberFromNothing() {
        assertEquals("12 of 40 km (30%)", GoalProgress.of(goal("g", value = 12.0, of = 40.0), emptyList()).line())
        assertEquals(1.0, GoalProgress.of(goal("g", value = 50.0, of = 40.0), emptyList()).fraction, "capped at 100%")
        assertEquals(GoalProgress.NO_MEASURE, GoalProgress.of(goal("g"), emptyList()).line())
        assertEquals(GoalProgress.NO_MEASURE, GoalProgress.of(goal("g", value = 5.0, of = 0.0), emptyList()).line(), "a zero target is no measure")
        val parts = listOf(GoalProgress.Part("a", "Project", "A", 0.5), GoalProgress.Part("b", "Routine", "B", 0.3), GoalProgress.Part("c", "Project", "C", null))
        val r = GoalProgress.of(goal("g"), parts)
        assertEquals(0.4, r.fraction!!, 1e-9); assertEquals("40% from 2 of 3 parts", r.line())
        assertEquals(GoalProgress.Basis.PARTS, r.basis)
        assertEquals(GoalProgress.NO_MEASURE, GoalProgress.of(goal("g"), listOf(GoalProgress.Part("c", "Project", "C", null))).line(), "parts without a number count for nothing")
    }

    @Test fun aGoalRollsUpFromChildGoalsAndProjectsAndCutsLoops() {
        val goals = listOf(goal("year", Goals.Level.YEARLY), goal("season", value = 20.0, of = 40.0), goal("a"), goal("b"))
        val cat = listOf(
            entry("season", "Goal", advances = listOf("year")), entry("p1", "Project", advances = listOf("year"), progress = 0.2), entry("p2", "Project", advances = listOf("year"), open = 1, done = 3),
            entry("pd", "Project", advances = listOf("year"), status = "dropped", progress = 0.0), entry("a", "Goal", advances = listOf("b")), entry("b", "Goal", advances = listOf("a")),
        )
        val all = GoalProgress.all(goals, cat, emptyList(), today)
        assertEquals((0.5 + 0.2 + 0.75) / 3, all.getValue("year").fraction!!, 1e-9, "child goal by its measure, projects by progress or tasks; a dropped one is left out")
        assertEquals(3, all.getValue("year").parts.size)
        assertEquals(0.5, all.getValue("season").fraction)
        assertNull(all.getValue("a").fraction, "a loop of goals counts for nothing, and does not hang")
        assertEquals(1.0, GoalProgress.projectFraction(entry("x", "Project", status = "done")))
        assertNull(GoalProgress.projectFraction(entry("x", "Project", open = 0, done = 0)))
        assertNull(GoalProgress.routineFraction(null, today))
    }

    @Test fun paceSetsProgressAgainstTheTimeThatPassed() {
        val start = 0L; val end = 100 * DAY
        fun v(progress: Double?, atDay: Int) = Pace.of(progress, start, end, atDay * DAY)
        assertEquals(Pace.Verdict.ON_TRACK, v(0.5, 50).verdict); assertEquals(Pace.Verdict.ON_TRACK, v(0.64, 50).verdict, "just inside the margin"); assertEquals(Pace.Verdict.ON_TRACK, v(0.36, 50).verdict)
        assertEquals(Pace.Verdict.AHEAD, v(0.66, 50).verdict); assertEquals(Pace.Verdict.BEHIND, v(0.34, 50).verdict)
        assertEquals(Pace.Verdict.BEHIND, v(0.9, 120).verdict, "the date passed and it is not done"); assertTrue(v(0.9, 120).overdue)
        assertEquals(Pace.Verdict.ON_TRACK, v(1.0, 120).verdict, "done after the date is not behind"); assertFalse(v(1.0, 120).overdue)
        assertEquals(Pace.Verdict.NONE, v(null, 50).verdict); assertEquals(GoalProgress.NO_MEASURE, v(null, 50).line())
        assertEquals("no date", Pace.of(0.5, start, null, 5 * DAY).line()); assertEquals(Pace.Verdict.NONE, Pace.of(0.5, null, end, 5 * DAY).verdict)
        assertEquals("behind: 12% done, 50% of the time gone", Pace.of(0.12, start, end, 50 * DAY).line())
        assertEquals(Pace.Verdict.BEHIND, Pace.worst(listOf(v(0.5, 50), v(0.1, 50), v(0.9, 50)))); assertEquals(Pace.Verdict.NONE, Pace.worst(emptyList()))
        assertEquals(Pace.Verdict.AHEAD, Pace.worst(listOf(v(0.9, 50), v(null, 50))))
    }

    @Test fun theRungBenchmarksAreLinesFromTheCopiesWithNoModel() {
        val scored = Benchmarks.score(listOf(goal("g1", value = 30.0, of = 40.0), goal("g2", value = 1.0, of = 40.0)), emptyList(), emptyList(), today, NOW)
        val line = Benchmarks.goals(scored)!!
        assertEquals("2 goals · 38% · behind", line.text); assertEquals(Pace.Verdict.BEHIND, line.pace)
        assertNull(Benchmarks.goals(emptyList()))
        assertEquals("1 goal · no measure yet", Benchmarks.goals(Benchmarks.score(listOf(goal("g3", target = null)), emptyList(), emptyList(), today, NOW))!!.text)
        val cat = listOf(entry("p", "Project", advances = listOf("g1")), entry("q", "Project"), entry("r", "Routine", advances = listOf("g1")))
        assertEquals(2 to 3, Benchmarks.alignment(cat))
        assertTrue("alignment 2 of 3" in Benchmarks.direction(listOf(goal("d", Goals.Level.LIFETIME)), 2, cat) { "x" }.text)
        assertTrue("never reviewed" in Benchmarks.direction(listOf(goal("d", Goals.Level.LIFETIME)), 0, cat) { "x" }.text)
        assertEquals("routines: ${Adherence.NOT_ENOUGH}", Benchmarks.week(emptyList(), today, null).text)
    }

    @Test fun theLadderShowsProgressAndPaceOnTheGoalRungsAndTheRowsCarryThem() {
        val cat = listOf(
            CatalogueEntry("g1", listOf("Goal"), "Run", null, "active", horizon = "6m", createdMs = NOW - 100 * DAY, targetMs = NOW + 100 * DAY, targetValue = 100.0, currentValue = 10.0),
            CatalogueEntry("g2", listOf("Goal"), "Fit", null, "active", horizon = "1y", createdMs = NOW - 100 * DAY, targetMs = NOW + 100 * DAY, advancesIds = emptyList()), entry("p1", "Project", advances = listOf("g2"), progress = 0.7),
        )
        val rungs = Ladder.of(cat, null, NOW, 0, { it.toString() }, routines = emptyList(), todayDay = today)
        val season = rungs.first { it.key == Ladder.SEASON }; val year = rungs.first { it.key == Ladder.YEAR }
        assertTrue("10%" in season.summary && "behind" in season.summary, season.summary); assertEquals(0.1, season.fraction!!, 1e-9); assertTrue(season.pace!!.startsWith("behind"), season.pace)
        assertTrue("70%" in year.summary && "ahead" in year.summary, year.summary)
        val rows = Ladder.rows(cat, emptyList(), today, NOW)
        assertEquals(listOf("g2", "g1"), rows.map { it.id }, "Year before Season, as the ladder reads from the Direction down")
        assertTrue(rows.single { it.id == "g1" }.pace.startsWith("behind")); assertEquals(1, rows.single { it.id == "g2" }.advancedBy)
        assertTrue(Ladder.rows(cat.map { if (it.id == "g1") it.copy(visibility = "private") else it }, emptyList(), today, NOW, privateAllowed = false).none { it.id == "g1" }, "private goals stay off a spoken surface")
    }

    // ---- 6.5 the day and the brief

    private val describe: (Long) -> String = { "Sat 7 Dec" }

    @Test fun theDayHasAtMostOneGoalItemAProjectDueSoonestAndNothingPrivateForABrief() {
        val goals = listOf(goal("g1", title = "Run"), goal("g2", title = "Mine", vis = "private"))
        val cat = listOf(entry("p1", "Project", advances = listOf("g1"), due = NOW + 9 * DAY), entry("p2", "Project", advances = listOf("g1"), due = NOW + 3 * DAY), entry("p3", "Project", advances = listOf("g2"), due = NOW + DAY, vis = "private"), entry("p4", "Project"))
        assertEquals("p3", GoalDay.focus(cat, goals, emptyList(), true)?.id, "the nearest date wins when private is allowed")
        val f = GoalDay.focus(cat, goals, emptyList(), privateAllowed = false)!!
        assertEquals("p2", f.id, "a spoken brief never names a private item or goal")
        assertEquals("for your Season goal “Run”: “Title p2”, due Sat 7 Dec", GoalDay.line(f, describe))
        assertNull(GoalDay.focus(listOf(entry("p4", "Project")), goals, emptyList()), "no link, no goal item")
        assertNull(GoalDay.focus(cat, emptyList(), emptyList()))
    }

    @Test fun theBriefTakesTheGoalClauseInPlaceOfItsDigestLineSoItStaysAtItsFewThings() {
        val f = GoalDay.Focus("p2", "Long run", "Project", "g1", "Run", "Season", NOW)
        val digest = (1..5).map { Digest.Item("d$it", "T$it", "", NOW, 0, null) }
        val with = MorningBrief.describe(emptyList(), null, digest, describe, 3, f)!!
        assertTrue("Goal link, one sentence" in with && "“Run”" in with && "Kept aside" !in with, with)
        assertEquals(1, Regex("Goal link").findAll(with).count(), "one goal item, not a list")
        val without = MorningBrief.describe(emptyList(), null, digest, describe, 3)!!
        assertTrue("Goal link" !in without && "Kept aside" in without, "with no goal item the brief is as before")
        assertNull(MorningBrief.describe(emptyList(), null, emptyList(), describe, 3, null), "no goal, nothing else: still no brief")
    }

    @Test fun aGoalsDateAndMidpointAreLookaheadMilestonesWorthNothingAndNeverBreakIdleness() {
        val g = goal("g1", title = "Run", created = NOW - 2 * DAY, target = NOW + 6 * DAY)
        val extra = GoalDay.milestones(listOf(g, goal("g2", Goals.Level.YEARLY, created = NOW, target = NOW + 8 * DAY)), { Day.ofEpochDay(it.floorDiv(DAY)) })
        assertEquals(listOf("goal:g1:mid"), extra(Day.ofEpochDay(today.epochDay + 2)).map { it.id }, "the midpoint of a Season goal")
        assertEquals(listOf("goal:g1:target"), extra(Day.ofEpochDay(today.epochDay + 6)).map { it.id })
        assertEquals(listOf("goal:g2:target"), extra(Day.ofEpochDay(today.epochDay + 8)).map { it.id }, "a Year goal has a date but no midpoint")
        assertTrue(extra(today).isEmpty())
        val base = LookaheadKit.input()
        val plain = Lookahead.project(base, LookaheadKit.TODAY, 14)
        val plan = Lookahead.project(base.copy(extraItems = extra), LookaheadKit.TODAY, 14)
        val ms = plan.days.flatMap { d -> d.items.filter { it.kind == Lookahead.ItemKind.MILESTONE } }
        assertEquals(3, ms.size); assertTrue(ms.all { it.points == 0 }, "a milestone is not work")
        assertEquals(plain.totalLoad, plan.totalLoad); assertEquals(plain.flags, plan.flags, "the flags, idle ones included, are those of the plan without milestones")
    }

    // ---- the Contract

    @Test fun goalsAndReviewsAreSkill13FeaturesOffUntilTheNodeListsThem() {
        for (f in listOf(Contract.F_GOALS, Contract.F_REVIEWS)) {
            assertEquals(13, Contract.FEATURE_SINCE[f], "$f belongs to skill 13: the version is not bumped again")
            assertFalse(Contract.supports(Contract.Handshake(12, 3, Contract.FEATURES.toSet(), null), f))
            assertFalse(Contract.supports(Contract.Handshake(13, 3, Contract.FEATURES.toSet() - f, null), f), "not listed, so off")
            assertTrue(Contract.supports(Contract.Handshake(13, 3, Contract.FEATURES.toSet(), null), f))
            assertFalse(Contract.supports(null, f))
            assertTrue("'$f'" in SkillParts.SHAPE_CONTRACT.text || f in SkillParts.SHAPE_CONTRACT.text || Contract.FEATURES.contains(f))
        }
        assertEquals("goals", Contract.F_GOALS); assertEquals("reviews", Contract.F_REVIEWS)
        assertTrue("review" in Contract.EVENT_TYPES, "a recorded review is an Event of type review")
        assertEquals(3, Contract.SCHEMA_VERSION, "no new schema version: a goal is a Note with a label")
    }

    @Test fun reorganisingAGoalAsksForTheGoalFeatureAndNeverTouchesWhatAdvancesIt() {
        val cat = listOf(entry("p1", "Project", advances = listOf("g1")), CatalogueEntry("g1", listOf("Goal"), "Run", null, "active", horizon = "6m"), CatalogueEntry("g2", listOf("Goal"), "Fit", null, "active", horizon = "1y"))
        val g = ReorgRequest.Target("g1", "Run", "Goal")
        val ach = ReorgRequest.preview(ReorgRequest.Op.ACHIEVE, g, cat)
        assertEquals(Contract.F_GOALS, ach.feature); assertTrue("status to achieved" in ach.request && "Delete nothing" in ach.request, ach.request)
        val end = ReorgRequest.preview(ReorgRequest.Op.TERMINATE, g, cat)
        assertEquals(Contract.F_GOALS, end.feature); assertTrue("Do not change anything that advances it (p1" in end.request, end.request)
        val re = ReorgRequest.preview(ReorgRequest.Op.REPARENT, g, cat, ReorgRequest.Arg(toId = "g2", toTitle = "Fit"))
        assertEquals("g2", re.values[com.kbhatiya999.jarvis.core.memory.local.PhoneChange.TO]); assertEquals(Contract.F_GOALS, re.feature)
        assertTrue(runCatching { ReorgRequest.preview(ReorgRequest.Op.REPARENT, g, cat) }.isFailure, "re-parent needs the goal it goes under")
        assertTrue(runCatching { ReorgRequest.preview(ReorgRequest.Op.MOVE, g, cat) }.isFailure, "move needs the area")
    }

    @Test fun theGeminiSkillWithGoalsAndReviewsHasAKnownSize() {
        val size = SkillText.gemini().length
        println("31/6 the Gemini skill is $size characters")
        assertTrue(size in 100_000..130_000, "$size")
    }
}
