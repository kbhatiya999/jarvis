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
 * with no rhythm; the cards (at most 3, 2 a rule, off and muted), every offer a [ReorgRequest], and the gate's answer (always the digest).
 */
class SuggestTest {
    private val kit = StructureTestKit
    private val k = LookaheadKit

    private fun stuck() = Stuck.cards(kit.ws(listOf(kit.dkbDeadline()), kit.dkbHistory()), Ledger(), emptyMap(), NOW)
    private fun input(catalogue: List<CatalogueEntry> = kit.graph(), horizon: Horizon = Horizon(), plan: Lookahead.Plan? = null, stuck: List<Stuck.Card> = emptyList()) =
        Suggest.Input(catalogue, horizon, plan, stuck, NOW, { it.toString() }, { it.toString() })

    private fun oneOff() = Horizon(readAt = NOW, connection = "c", routines = listOf(k.routine("visa", emptySet(), nextDueMs = k.at(9, 9))))

    @Test fun theDkbLikeDeadlineIsAStuckSuggestionWithThreeRequestsAsOffers() {
        val all = Suggest.all(input(stuck = stuck()))
        val s = all.single { it.rule == Suggest.Rule.STUCK }
        assertEquals("dkb", s.itemId); assertEquals("suggest:s1_stuck:dkb", s.key)
        assertEquals(listOf(ReorgRequest.Op.MOVE_DATE, ReorgRequest.Op.ONLY_REMINDER, ReorgRequest.Op.DROP), s.offers.map { it.op })
        assertTrue("raised 4 times" in s.evidence, s.evidence)
        assertEquals("Task", s.target?.kind, "its kind is read from the copy")
    }

    @Test fun aRoutineWhoseOnlyScheduleIsOneDateLooksLikeAOneOff() {
        val s = Suggest.all(input(horizon = oneOff())).single { it.rule == Suggest.Rule.ONE_OFF }
        assertEquals("visa", s.itemId); assertTrue("looks like a one-off, not a routine" in s.title)
        assertEquals(listOf(ReorgRequest.Op.CONVERT, ReorgRequest.Op.RETIRE), s.offers.map { it.op })
        assertEquals("Task", s.offers[0].arg.toKind)
        val repeating = Horizon(routines = listOf(k.routine("ok", setOf(1, 2)), k.routine("rule", emptySet(), rrule = "FREQ=DAILY", nextDueMs = k.at(1, 9)), k.routine("empty", emptySet())))
        assertTrue(Suggest.all(input(horizon = repeating)).none { it.rule == Suggest.Rule.ONE_OFF }, "a day list, a rule or no date at all is not a one-off")
    }

    @Test fun aProjectWithNoOpenTaskAndNoStepHasNoStepAndTheDatedOnesSayWhen() {
        val all = Suggest.all(input()).filter { it.rule == Suggest.Rule.NO_STEP }
        assertEquals(15, all.size, "of the 17 projects of this graph only 2 have a task")
        assertTrue(all.none { it.itemId == "p1" || it.itemId == "p2" })
        assertEquals(listOf(ReorgRequest.Op.PAUSE, ReorgRequest.Op.TERMINATE), all.first().offers.map { it.op })
        assertEquals(30, all.first().offers[0].plusDays)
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

    @Test fun anOverloadedDayOffersTheStepsThatCouldMoveToALighterDay() {
        val i = k.input((1..9).map { k.routine("c$it", setOf(3)) }, steps = listOf(k.step("s1", 0, about = "t1"), k.step("s2", 0, about = "t2"), k.step("s3", 0, about = "t3")))
        val plan = Lookahead.project(i, k.TODAY, 14)
        val s = Suggest.all(input(emptyList(), Horizon(), plan)).single { it.rule == Suggest.Rule.OVERLOAD }
        assertEquals("day:${k.TODAY}", s.itemId); assertTrue(s.opensPlan)
        assertTrue("12 points against 8" in s.evidence, s.evidence)
        assertEquals(2, s.offers.size, "at most two")
        assertTrue(s.offers.all { it.op == ReorgRequest.Op.MOVE_STEP && it.arg.stepId != null && it.arg.atMs == k.day(1).epochDay * DAY + 9 * StructureTestKit.HOUR })
        assertEquals("t1", s.offers[0].target?.id)
        assertTrue(plan.days.take(7).drop(1).all { it.load <= it.cap }, "the other days of the week have room")
    }

    @Test fun anOverloadedDayWithNoStepToMoveStillSaysSoAndOpensThePlan() {
        val plan = Lookahead.project(k.input((1..9).map { k.routine("c$it", setOf(3)) }), k.TODAY, 14)
        val s = Suggest.all(input(emptyList(), Horizon(), plan)).single { it.rule == Suggest.Rule.OVERLOAD }
        assertTrue(s.offers.isEmpty() && s.opensPlan)
    }

    @Test fun aHardDeadlineWithNoStepIsASqueezeThatOffersToMoveItOrCallItAReminder() {
        val plan = Lookahead.project(k.input(dues = listOf(k.due("report", 6, lead = 2))), k.TODAY, 14)
        val s = Suggest.all(input(emptyList(), Horizon(), plan)).single { it.rule == Suggest.Rule.SQUEEZE }
        assertEquals("report", s.itemId); assertTrue("no step planned" in s.title)
        assertEquals(listOf(ReorgRequest.Op.MOVE_DATE, ReorgRequest.Op.ONLY_REMINDER), s.offers.map { it.op })
    }

    @Test fun everyOfferIsARequestTheReorgPreviewCanBuild() {
        val i = k.input((1..9).map { k.routine("c$it", setOf(3)) }, dues = listOf(k.due("report", 6, lead = 2)), steps = listOf(k.step("s1", 0, about = "t1")))
        val all = Suggest.all(input(horizon = oneOff(), plan = Lookahead.project(i, k.TODAY, 14), stuck = stuck()))
        assertEquals(Suggest.Rule.entries.toSet() - Suggest.Rule.FORMING, all.map { it.rule }.toSet())
        var built = 0
        for (s in all) for (o in s.offers) {
            val arg = o.plusDays?.let { o.arg.copy(atMs = NOW + it * DAY) } ?: o.arg
            val p = ReorgRequest.preview(o.op, o.target ?: s.target!!, kit.graph(), arg)
            assertTrue(p.request.isNotBlank() && p.proposal.confirmed != null && p.ids.isNotEmpty(), "${s.rule} ${o.label}")
            assertEquals(o.op.wire, p.values[com.kbhatiya999.jarvis.core.memory.local.PhoneChange.OP]); built++
        }
        assertTrue(built >= 10, "built $built")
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
