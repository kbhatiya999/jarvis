package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.DAY
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.NOW
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.Horizon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 31/3.4 Suggestions by rule: the DKB-like fixture of [StructureTestKit] (a reminder written as a deadline that keeps coming back), a one-off routine, a project with no step, an overloaded day, a squeeze, an aim
 * with no rhythm; the cards (at most 3, 2 a rule, off and muted), every suggestion with 2 to 3 sentences to say (40/2.1), plain-words reasons (40/2.2), and the gate answer (always the digest).
 */
class SuggestTest {
    private val kit = StructureTestKit
    private val k = LookaheadKit

    private fun stuck() = Stuck.cards(kit.ws(listOf(kit.dkbDeadline()), kit.dkbHistory()), Ledger(), emptyMap(), NOW)
    private fun input(catalogue: List<CatalogueEntry> = kit.graph(), horizon: Horizon = Horizon(), plan: Lookahead.Plan? = null, stuck: List<Stuck.Card> = emptyList()) =
        Suggest.Input(catalogue, horizon, plan, stuck, NOW, { it.toString() }, { it.toString() })

    private fun oneOff() = Horizon(readAt = NOW, connection = "c", routines = listOf(k.routine("visa", emptySet(), nextDueMs = k.at(9, 9))))

    @Test fun theDkbLikeDeadlineIsAStuckSuggestionWithThreeSentencesToSay() {
        val all = Suggest.all(input(stuck = stuck()))
        val s = all.single { it.rule == Suggest.Rule.STUCK }
        assertEquals("dkb", s.itemId); assertEquals("suggest:s1_stuck:dkb", s.key)
        // 40/2.1 DKB is a Task: a small task should not carry a hard date, so it is offered to lose the date; migration words, no blame
        assertEquals(listOf("Take the date off Call DKB, keep it as a next step", "Shift the deadline of Call DKB to next Friday", "Keep Call DKB on my list"), s.sayPhrases)
        assertTrue("brought up 4 times" in s.evidence, s.evidence)
        assertEquals("“Call DKB” keeps coming back", s.title)
    }

    // 40/2.1 every suggestion the rules can make says 2 to 3 sentences, each built from the item, none a button the phone decides
    @Test fun everySuggestionHasTwoToThreeSentencesToSayBuiltFromTheItem() {
        val i = k.input((1..9).map { k.routine("c$it", setOf(3)) }, dues = listOf(k.due("report", 6, lead = 2)), steps = listOf(k.step("s1", 0, about = "t1")))
        val all = Suggest.all(input(horizon = oneOff(), plan = Lookahead.project(i, k.TODAY, 14), stuck = stuck()))
        assertEquals(Suggest.Rule.entries.toSet() - Suggest.Rule.FORMING, all.map { it.rule }.toSet())
        val forming = Suggest.all(input(kit.graph().map { if (it.id == "r1") it.copy(createdMs = NOW - 10 * DAY) else it })).single { it.rule == Suggest.Rule.FORMING }
        for (s in all + forming) {
            assertTrue(s.sayPhrases.size in Suggest.MIN_PHRASES..Suggest.MAX_PHRASES, "${s.rule}: ${s.sayPhrases}")
            assertEquals(s.sayPhrases.size, s.sayPhrases.toSet().size, "${s.rule}: no sentence twice")
            assertTrue(s.sayPhrases.all { it.length in 8..120 && !it.startsWith("“") }, "${s.rule}: plain sentences (the screen quotes them): ${s.sayPhrases}")
            if (!s.itemId.startsWith("day:")) assertTrue(s.sayPhrases.any { p -> p.contains(s.title.removePrefix("“").substringBefore("”")) || p.contains("report") }, "${s.rule}: built from the item: ${s.sayPhrases}")
        }
        assertTrue(Suggest.stuckPhrases("x".repeat(60)).all { "…" in it && it.length < 100 }, "a long title is cut to what can be said")
    }

    // 40/2.2 plain words, never the engine's names
    @Test fun theReasonsAreInPlainWordsNotSlippingStuckOrSqueeze() {
        val plan = Lookahead.project(k.input(dues = listOf(k.due("report", 6, lead = 2))), k.TODAY, 14)
        val all = Suggest.all(input(horizon = oneOff(), plan = plan, stuck = stuck())) + Suggest.all(input()).filter { it.rule == Suggest.Rule.NO_STEP }.take(1)
        val words = all.flatMap { listOf(it.title, it.evidence) } + Suggest.Rule.entries.map { it.label } + plan.flags.map { it.second.text + it.second.kind.label + it.second.kind.noun }
        for (w in words) for (bad in listOf("slipping", "squeeze", "squeezed", "stuck", "Stuck", "raised ")) assertFalse(bad in w, "\"$w\" says \"$bad\"")
        assertEquals("Due Sun 6 Dec, and nothing is planned to move it forward before then", Plain.due(1L, true) { "Sun 6 Dec" })
        assertEquals("Due Sun 6 Dec", Plain.due(1L, false) { "Sun 6 Dec" })
        assertEquals("Has no date", Plain.due(null, false) { "x" })
        assertEquals("Due Sun 6 Dec (firm)", Plain.dueRow(1L, true, false) { "Sun 6 Dec" })
        assertEquals("Due Sun 6 Dec (firm), and nothing is planned to move it forward before then", Plain.dueRow(1L, true, true) { "Sun 6 Dec" })
        assertEquals("Target Sun 6 Dec", Plain.dueRow(1L, false, false) { "Sun 6 Dec" })
        assertEquals("Target Sun 6 Dec, and nothing is planned to move it forward before then", Plain.dueRow(1L, false, true) { "Sun 6 Dec" })
        assertEquals("Has no date", Plain.dueRow(null, true, false) { "x" })
        assertEquals("Has no date, and nothing is planned to move it forward", Plain.dueRow(null, false, true) { "x" })
        assertEquals("Nothing to do next: no open task and no step planned, due Fri 6 Dec", Plain.noStepProject(1L) { "Fri 6 Dec" })
        assertEquals("Nothing to do next: no open task and no step planned, and no date", Plain.noStepProject(null) { "x" })
        assertEquals("12 points planned in a day that usually holds 8; Fri has only 3", Plain.overload(12, 8, "Fri", 3))
        assertTrue("nothing is planned to move it forward" in Plain.dueNoStepFlag("report") && "little room" in Plain.dueBusyFlag("report"))
    }

    @Test fun aRoutineWhoseOnlyScheduleIsOneDateLooksLikeAOneOff() {
        val s = Suggest.all(input(horizon = oneOff())).single { it.rule == Suggest.Rule.ONE_OFF }
        assertEquals("visa", s.itemId); assertTrue("looks like a one-off, not a routine" in s.title)
        assertEquals(listOf("Make Routine visa a task", "Make Routine visa repeat every week", "Retire Routine visa"), s.sayPhrases)
        assertEquals("it has one date (${k.at(9, 9)}) and nothing that repeats", s.evidence)
        val repeating = Horizon(routines = listOf(k.routine("ok", setOf(1, 2)), k.routine("rule", emptySet(), rrule = "FREQ=DAILY", nextDueMs = k.at(1, 9)), k.routine("empty", emptySet())))
        assertTrue(Suggest.all(input(horizon = repeating)).none { it.rule == Suggest.Rule.ONE_OFF }, "a day list, a rule or no date at all is not a one-off")
    }

    @Test fun aProjectWithNoOpenTaskAndNoStepHasNoStepAndTheDatedOnesSayWhen() {
        val all = Suggest.all(input()).filter { it.rule == Suggest.Rule.NO_STEP }
        assertEquals(15, all.size, "of the 17 projects of this graph only 2 have a task")
        assertTrue(all.none { it.itemId == "p1" || it.itemId == "p2" })
        assertEquals(listOf("Break Project 3 into steps", "Schedule Project 3 for next month", "Drop Project 3"), all.first { it.itemId == "p3" }.sayPhrases)
        assertEquals("Nothing to do next: no open task and no step planned, and no date", all.first().evidence)
        val withStep = Horizon(steps = listOf(k.step("m", 1, about = "p3")))
        assertTrue(Suggest.all(input(horizon = withStep)).none { it.rule == Suggest.Rule.NO_STEP && it.itemId == "p3" }, "a planned step is a step")
    }

    @Test fun anAimWithNoRhythmForAWeekIsOfferedAConversionOrADrop() {
        val cat = kit.graph().map { if (it.id == "r1") it.copy(createdMs = NOW - 10 * DAY) else if (it.id == "r2") it.copy(createdMs = NOW - 2 * DAY) else it }
        val s = Suggest.all(input(cat)).filter { it.rule == Suggest.Rule.FORMING }
        assertEquals(listOf("r1"), s.map { it.itemId }, "r2 is only 2 days old and the others have no creation time")
        assertTrue("10 days" in s[0].evidence)
    }

    private fun crowd(steps: Int = 2) = k.input((1..7).map { k.routine("c$it") }, steps = (1..steps).map { k.step("s$it", 0, about = "t$it") })
    @Test fun anOverloadedDaySaysWhichStepsCouldMoveToALighterDayAndWhatToAsk() {
        val i = k.input((1..9).map { k.routine("c$it", setOf(3)) }, steps = listOf(k.step("s1", 0, about = "t1"), k.step("s2", 0, about = "t2"), k.step("s3", 0, about = "t3")))
        val plan = Lookahead.project(i, k.TODAY, 14)
        val s = Suggest.all(input(emptyList(), Horizon(), plan)).single { it.rule == Suggest.Rule.OVERLOAD }
        assertEquals("day:${k.TODAY}", s.itemId); assertTrue(s.opensPlan)
        assertTrue("12 points planned in a day that usually holds 8" in s.evidence, s.evidence)
        assertEquals(listOf("Move Step s1 to ${k.day(1)}", "Move Step s2 to ${k.day(1)}", "What can wait on ${k.TODAY}?"), s.sayPhrases, "at most two steps, then the question")
        assertTrue(plan.days.take(7).drop(1).all { it.load <= it.cap }, "the other days of the week have room")
    }

    @Test fun anOverloadedDayWithNoStepToMoveStillSaysWhatToAskAndOpensThePlan() {
        val plan = Lookahead.project(k.input((1..9).map { k.routine("c$it", setOf(3)) }), k.TODAY, 14)
        val s = Suggest.all(input(emptyList(), Horizon(), plan)).single { it.rule == Suggest.Rule.OVERLOAD }
        assertEquals(listOf("What can wait on ${k.TODAY}?", "Move something from ${k.TODAY} to a lighter day"), s.sayPhrases)
        assertTrue(s.opensPlan)
    }

    @Test fun aHardDeadlineWithNoStepIsASqueezeThatSaysHowToMoveItBreakItDownOrCallItAReminder() {
        val plan = Lookahead.project(k.input(dues = listOf(k.due("report", 6, lead = 2))), k.TODAY, 14)
        val s = Suggest.all(input(emptyList(), Horizon(), plan)).single { it.rule == Suggest.Rule.SQUEEZE }
        assertEquals("report", s.itemId); assertTrue("nothing is planned to move it forward" in s.title, s.title)
        assertEquals(listOf("Shift the deadline of report to next Friday", "Break report into steps", "Do a bit more of report each day"), s.sayPhrases)
    }

    @Test fun threeCardsAtMostTwoARuleMostImportantFirst() {
        val i = k.input((1..9).map { k.routine("c$it", setOf(3)) }, dues = listOf(k.due("report", 6, lead = 2)))
        val all = Suggest.all(input(horizon = oneOff(), plan = Lookahead.project(i, k.TODAY, 14), stuck = stuck()))
        val cards = Suggest.visible(all, emptySet(), emptyMap(), NOW)
        assertEquals(3, cards.size)
        assertEquals(listOf(Suggest.Rule.STUCK, Suggest.Rule.SQUEEZE), cards.take(2).map { it.rule })
        assertTrue(Suggest.visible(all.filter { it.rule == Suggest.Rule.NO_STEP }, emptySet(), emptyMap(), NOW).size == 2, "two of fifteen")
        assertTrue(all.size > cards.size && Suggest.allowed(all, emptySet(), emptyMap(), NOW).size == all.size, "the rest still go to the gate")
    }

    @Test fun aRuleSwitchedOffAndAnItemMutedAreLeftOut() {
        val all = Suggest.all(input(horizon = oneOff(), stuck = stuck()))
        val off = Suggest.visible(all, setOf(Suggest.Rule.NO_STEP.key), emptyMap(), NOW)
        assertTrue(off.none { it.rule == Suggest.Rule.NO_STEP })
        val dkb = all.first { it.rule == Suggest.Rule.STUCK }
        assertTrue(Suggest.visible(all, emptySet(), mapOf(dkb.key to NOW + DAY), NOW).none { it.key == dkb.key })
        assertTrue(Suggest.visible(all, emptySet(), mapOf(dkb.key to NOW - 1), NOW).any { it.key == dkb.key }, "a mute that ended is over")
    }

    @Test fun notNowTwiceMutesForThirtyDaysAndTheRuleSwitchesAreStored() {
        val settings = MemorySettings(FakePlatform(), { null }) {}
        val key = "suggest:s5_no_step:p3"
        assertFalse(settings.noteSuggestNotNow(key, NOW), "the first time it is asked again")
        assertTrue(settings.suggestMuted(NOW).isEmpty())
        assertTrue(settings.noteSuggestNotNow(key, NOW))
        assertEquals(NOW + 30 * DAY, settings.suggestMuted(NOW)[key])
        assertTrue(settings.suggestMuted(NOW + 31 * DAY).isEmpty())
        assertTrue(settings.suggestOff().isEmpty())
        settings.setSuggestOff(Suggest.Rule.OVERLOAD.key, true); settings.setSuggestOff(Suggest.Rule.STUCK.key, true); settings.setSuggestOff(Suggest.Rule.OVERLOAD.key, false)
        assertEquals(setOf(Suggest.Rule.STUCK.key), settings.suggestOff())
        assertEquals(Lookahead.Config(8, 6), settings.loadConfig()); settings.loadCapWeekday = 10; settings.loadCapWeekend = 4
        assertEquals(Lookahead.Config(10, 4), settings.loadConfig())
    }

    @Test fun privateItemsAreLeftOutWhenNotAllowed() {
        val cat = kit.graph().map { if (it.id == "p3") it.copy(visibility = "private") else it }
        val hidden = Suggest.all(input(cat).copy(privateAllowed = false)).filter { it.rule == Suggest.Rule.NO_STEP }
        assertEquals(14, hidden.size); assertTrue(hidden.none { it.itemId == "p3" })
    }

    // ---- the gate

    private fun state(hour: Int = 10, asleep: Boolean = false, inUse: Boolean? = true) = SpeakPolicy.State(NOW - 10 * 3_600_000L, hour, canSpeak = true, asleep = asleep, inUse = inUse)

    @Test fun theGateAnswersEverySuggestionWithTheDigestWhateverTheBudgetTheHourOrTheState() {
        val c = SpeakPolicy.Candidate("suggest:s1_stuck:dkb", SpeakPolicy.Origin.SUGGESTION, urgency = 0, title = "x")
        val budgets = listOf(SpeakPolicy.Budget(), SpeakPolicy.Budget(perDay = 0, voiceFromUrgency = 0), SpeakPolicy.Budget(perDay = 100, urgentReserve = 100, voiceFromUrgency = 0))
        val states = listOf(state(), state(3), state(asleep = true), state(inUse = null), state(23, inUse = false))
        for (b in budgets) for (s in states) {
            val d = SpeakPolicy.decide(c, s, Ledger(), b, NOW)
            assertTrue(d is SpeakPolicy.Decision.Digest, "$b $s -> $d")
        }
        assertEquals(listOf(SpeakPolicy.Channel.DIGEST), SpeakPolicy.ladder(c, state(), SpeakPolicy.Budget(voiceFromUrgency = 0)))
        assertFalse(SpeakPolicy.Origin.SUGGESTION.voice); assertFalse(SpeakPolicy.Origin.SUGGESTION.spends, "a suggestion costs nothing of the day's budget")
        assertFalse(SpeakPolicy.Origin.SUGGESTION.strikes, "ignoring one is not a strike against the item")
        assertFalse(SpeakPolicy.earnsVoice(c, SpeakPolicy.Budget(voiceFromUrgency = 0)))
    }

    @Test fun aSuggestionKeptByTheGateIsALineOfTheDigestUnlessItIsAlreadyACard() {
        val c = SpeakPolicy.Candidate("suggest:s5_no_step:p3", SpeakPolicy.Origin.SUGGESTION, title = "“Project 3” has no step")
        val ledger = Ledger().with(listOf(Ledger.row(c, NOW - 3_600_000L, NOW, SpeakPolicy.Channel.DIGEST, Reaction.NONE, "a suggestion")))
        assertEquals(listOf("“Project 3” has no step"), Digest.items(ledger, NOW).map { it.title })
        assertTrue(Digest.items(ledger, NOW, excluding = setOf(c.id)).isEmpty())
        assertEquals(0, ledger.spent(NOW - DAY), "and it spends nothing")
        assertEquals(0, ledger.strikes(c.id))
        assertNotNull(Ledger.decode(ledger.encode()).rows.single().takeIf { it.origin == SpeakPolicy.Origin.SUGGESTION }, "the ledger stores it")
    }
}
