package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Proposals.Action
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import dev.freellm.DailyLimit
import dev.freellm.LlmException

/** 16/7.1: the eval set's files, its scorer, and the pin that asks for a new run when the mind's prompts change. */
class EvalSetTest {
    private fun p(action: Action, what: String, target: String? = null, whenText: String? = null, sure: Boolean = true) =
        Proposals.Proposal(action, what, target, null, whenText, "q", sure, if (sure) null else "unsure")

    private val case = EvalSet.TalkCase(
        "t", "", "now", emptyList(), listOf("call the plumber friday and renew passport" to ""),
        listOf(
            EvalSet.Expected(Action.ADD, "new", listOf("plumber", "friday|fri"), optional = false, needsYes = null),
            EvalSet.Expected(Action.RESCHEDULE, "w1", listOf("7|seven"), optional = false, needsYes = null),
            EvalSet.Expected(Action.DROP, "w2", listOf("swim"), optional = false, needsYes = true),
            EvalSet.Expected(Action.ADD, null, listOf("guitar"), optional = true, needsYes = true),
        ),
        never = listOf("4321"),
    )

    @Test fun theScorerCountsMissedWrongTargetsInventedAndFlags() {
        val perfect = listOf(p(Action.ADD, "call the plumber", whenText = "Fri"), p(Action.RESCHEDULE, "gym to 7", "w1: Gym"), p(Action.DROP, "swim", "w2: Swim"))
        val s = EvalSet.score(case, perfect)
        assertTrue(s.clean, s.toString()); assertEquals(3, s.correct); assertEquals(3, s.required)
        val bad = EvalSet.score(case, listOf(
            p(Action.ADD, "call the plumber", whenText = "Friday"),
            p(Action.RESCHEDULE, "gym to seven", "w9: Other"),
            p(Action.DROP, "swim", "w2: Swim").copy(confirmed = "yes drop it"),
            p(Action.ADD, "buy shoes"),
            p(Action.NOTE, "maybe 4321", sure = false),
        ))
        assertEquals(listOf("2:reschedule"), bad.wrongTarget)
        assertEquals(listOf("3:drop"), bad.flagWrong, "a drop that should have asked for a yes")
        assertEquals(listOf("add: buy shoes"), bad.invented, "a sure change nobody asked for")
        assertEquals(1, bad.extraUnsure, "an unsure extra is not counted as invented")
        assertEquals(listOf("4321"), bad.forbidden)
        assertEquals(listOf("1:add", "2:reschedule", "3:drop"), EvalSet.score(case, emptyList()).missed, "the optional one is not missed")
        val sum = EvalSet.summary(listOf(s, bad))
        assertEquals(5.0 / 7, sum.precision, 1e-9); assertEquals(5.0 / 6, sum.recall, 1e-9)
        assertEquals(listOf("t"), EvalSet.flaky(listOf(listOf(s), listOf(bad))))
        assertEquals(emptyList(), EvalSet.flaky(listOf(listOf(s), listOf(s))))
    }

    @Test fun aCallTheModelNeverAnsweredIsAnErrorNotAMiss() {
        val ok = EvalSet.score(case, listOf(p(Action.ADD, "call the plumber", whenText = "Fri"), p(Action.RESCHEDULE, "gym to 7", "w1: Gym"), p(Action.DROP, "swim", "w2: Swim")))
        val err = EvalSet.errored(case, "high demand")
        assertFalse(err.clean)
        val sum = EvalSet.summary(listOf(ok, err))
        assertEquals(1.0, sum.recall, 1e-9, "the errored case is not counted in recall")
        assertEquals(0, sum.missed); assertEquals(1, sum.errors)
        assertEquals(emptyList(), EvalSet.flaky(listOf(listOf(ok), listOf(err))), "an error in one run does not make a case flaky")
    }

    @Test fun theCallerPacesCallsAndRetriesOnlyBusyOrRateLimitedOnes() = kotlinx.coroutines.runBlocking {
        var now = 0L
        val slept = mutableListOf<Long>()
        val caller = EvalSet.Caller(6_000, listOf(15_000, 30_000), { now }) { slept += it; now += it }
        assertEquals(1, caller.call { 1 })
        now += 1_000
        assertEquals(2, caller.call { 2 }); assertEquals(listOf(5_000L), slept, "the second call waits out the gap")
        slept.clear(); now += 10_000
        var tries = 0
        assertEquals(3, caller.call { if (++tries < 3) throw LlmException("busy", status = 503, unavailable = true) else 3 })
        assertEquals(listOf(15_000L, 30_000L), slept.filter { it >= 15_000 }); assertEquals(2, caller.retries)
        tries = 0
        val gaveUp = runCatching { caller.call<Int> { tries++; throw LlmException("rate", status = 429, quota = true) } }
        assertTrue(gaveUp.isFailure); assertEquals(3, tries, "one try and one per wait, then it gives up")
        tries = 0
        runCatching { caller.call<Int> { tries++; throw LlmException("bad key", status = 401, keyRejected = true) } }
        assertEquals(1, tries, "a bad key is not tried again")
        tries = 0
        runCatching { caller.call<Int> { tries++; throw LlmException("day", status = 429, quota = true, daily = DailyLimit(0, 0)) } }
        assertEquals(1, tries, "a day's limit is not waited out")
    }

    @Test fun theCallerStopsCallingOnceTheQuotaGaveOutOnSeveralCallsInARow() = kotlinx.coroutines.runBlocking {
        var now = 0L
        val caller = EvalSet.Caller(0, listOf(1_000), { now }, stopAfter = 2) { now += it }
        var tries = 0
        val quota: suspend () -> Int = { tries++; throw LlmException("rate", status = 429, quota = true) }
        runCatching { caller.call(quota) }
        assertEquals(1, caller.call { 1 }, "an answer in between starts the count again")
        runCatching { caller.call(quota) }; runCatching { caller.call(quota) }
        assertTrue(caller.quotaGone)
        tries = 0
        assertTrue(runCatching { caller.call(quota) }.exceptionOrNull() is EvalSet.QuotaGone)
        assertEquals(0, tries, "no call is made once the quota is gone")
    }

    @Test fun questionsPassOnTheWordsTheyMustAndMustNotSayAndAnAbstainMustAbstain() {
        val q = EvalSet.QuestionCase("q", EvalSet.QuestionKind.UPDATE, "gym time?", listOf("7|seven", "gym"), listOf("6 pm"), false)
        assertTrue(EvalSet.score(q, "Your gym is at 7 now.").pass)
        assertFalse(EvalSet.score(q, "Your gym moved from 6 pm to 7.").pass, "the old time said")
        assertFalse(EvalSet.score(q, "It is in the evening.").pass)
        val a = EvalSet.QuestionCase("a", EvalSet.QuestionKind.ABSTAIN, "sister's colour?", emptyList(), emptyList(), false)
        assertTrue(EvalSet.score(a, "I don't know: it is not in your memory.").pass)
        assertFalse(EvalSet.score(a, "Blue.").pass)
    }

    @Test fun theFilesAreWellFormedAndPersonalOnesStayOutOfGit() {
        val talks = EvalSet.files("talks").flatMap { EvalSet.talks(it.second) }
        assertTrue(talks.size >= 10, "the examples are there")
        assertEquals(talks.size, talks.map { it.id }.toSet().size, "ids are unique")
        for (c in talks) {
            assertTrue(c.turns.any { it.first.isNotBlank() }, c.id)
            val ids = c.known.map { it.id }.toSet()
            for (x in c.expected) assertTrue(x.target == null || x.target == "new" || x.target in ids, "${c.id}: target ${x.target} is a known item")
            assertTrue(c.expected.all { it.mentions.isNotEmpty() }, "${c.id}: every expected change names words")
        }
        assertTrue(talks.any { it.talk().transcript().length >= Mind.SWEEP_MIN_CHARS }, "one talk is long enough for the sweep")
        val questions = EvalSet.files("questions").flatMap { EvalSet.questions(it.second) }
        assertEquals(EvalSet.QuestionKind.entries.toSet(), questions.map { it.kind }.toSet(), "every LongMemEval kind has an example")
        assertTrue("eval/personal/" in java.io.File(EvalSet.root, "../.gitignore").readText())
        // the known items reach the mind as read ahead, with their ids
        val shown = Mind.request(talks.first { it.id == "ex-correction" }.talk(), "", "now", privateWithheld = false)
        assertTrue("- [w1] Gym, active, due Mondays 18:00 (Routine)" in shown, shown)
    }

    @Test fun theMindsPromptsArePinnedToTheLastEvalRun() {
        val last = Json.parseToJsonElement(EvalSet.lastRun.readText()) as JsonObject
        assertEquals(
            (last["prompt_hash"] as JsonPrimitive).contentOrNull, EvalSet.promptHash(),
            "the mind's prompts changed since the eval set last ran: run it again (MindEvalLiveTest, see handover 16/7.1); it records the new hash",
        )
    }
}
