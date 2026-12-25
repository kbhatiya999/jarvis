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

    // 40/2.2 plain words, never the engine's names

    @Test fun aProjectWithNoOpenTaskAndNoStepHasNoStepAndTheDatedOnesSayWhen() {
        val all = Suggest.all(input()).filter { it.rule == Suggest.Rule.NO_STEP }
        assertEquals(15, all.size, "of the 17 projects of this graph only 2 have a task")
        assertTrue(all.none { it.itemId == "p1" || it.itemId == "p2" })
        assertEquals(listOf("Break Project 3 into steps", "Schedule Project 3 for next month", "Drop Project 3"), all.first { it.itemId == "p3" }.sayPhrases)
        assertEquals("Nothing to do next: no next action, nothing waited for, nothing on the calendar", all.first().evidence)
        val withStep = Horizon(steps = listOf(k.step("m", 1, about = "p3")))
        assertTrue(Suggest.all(input(horizon = withStep)).none { it.rule == Suggest.Rule.NO_STEP && it.itemId == "p3" }, "a planned step is a step")
    }

    private fun crowd(steps: Int = 2) = k.input((1..7).map { k.routine("c$it") }, steps = (1..steps).map { k.step("s$it", 0, about = "t$it") })

    @Test fun threeCardsAtMostTwoARuleMostImportantFirst() {
        val i = k.input((1..9).map { k.routine("c$it", setOf(3)) }, dues = listOf(k.due("report", 6, lead = 2)))
        val all = Suggest.all(input(horizon = oneOff(), plan = Lookahead.project(i, k.TODAY, 14), stuck = stuck()))
        val cards = Suggest.visible(all, emptySet(), emptyMap(), NOW)
        assertEquals(3, cards.size)
        assertEquals(listOf(Suggest.Rule.STUCK, Suggest.Rule.SQUEEZE), cards.take(2).map { it.rule })
        assertTrue(Suggest.visible(all.filter { it.rule == Suggest.Rule.NO_STEP }, emptySet(), emptyMap(), NOW).size == 2, "two of fifteen")
        assertTrue(all.size > cards.size && Suggest.allowed(all, emptySet(), emptyMap(), NOW).size == all.size, "the rest still go to the gate")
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

}
