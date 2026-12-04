package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.ModelStats
import dev.freellm.PingKind
import dev.freellm.Provider

/** The models rank themselves: what is remembered of each, who may run, the order for quick and deep requests, pins, rests. */
class ModelRankerTest {
    private val t0 = 1_800_000_000_000L
    private val flashLite = ModelRef(Provider.GEMINI, "gemini-3.5-flash-lite")
    private val flash = ModelRef(Provider.GEMINI, "gemini-3.8-flash")
    private val hydrogen = ModelRef(Provider.GEMINI, "gemini-4-hydrogen")
    private val oss20 = ModelRef(Provider.GROQ, "openai/gpt-oss-20b")
    private val oss120 = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private val nemo = ModelRef(Provider.OPENROUTER, "nvidia/nemotron-3.5-lightning:free")

    private fun ok(ms: Long, at: Long = t0, test: Boolean = false) = ModelOutcome(at, true, PingKind.OK, ms, test)
    private fun fail(kind: PingKind, at: Long = t0, test: Boolean = false) = ModelOutcome(at, false, kind, 0, test)
    private fun stats(vararg o: ModelOutcome) = o.fold(ModelStats()) { s, x -> s.with(x) }
    private val allKeys: (Provider) -> Boolean = { true }

    private fun order(c: TaskClass, allowed: List<ModelRef>, seen: Map<ModelRef, ModelStats>, keys: (Provider) -> Boolean = allKeys, pinned: ModelRef? = null, now: Long = t0 + 1000) =
        ModelRanker.order(c, allowed, { seen[it] ?: ModelStats() }, keys, pinned, now)

    @Test fun quickRequestsGoToTheFastestModelThatMayRun() {
        val r = order(TaskClass.LIGHT, listOf(flash, oss20, flashLite), mapOf(flash to stats(ok(1900)), oss20 to stats(ok(1100)), flashLite to stats(ok(800))))
        assertEquals(listOf(flashLite, oss20, flash), r.map { it.ref })
        assertEquals(listOf(1, 2, 3), r.map { it.position })
    }

    @Test fun aSlowModelThatNeverFailsDoesNotBeatAFastOneForQuickRequests() {
        val r = order(TaskClass.LIGHT, listOf(flash, oss20), mapOf(flash to stats(ok(900), ok(900)), oss20 to stats(ok(900), ModelOutcome(t0, false, PingKind.OTHER, 0), ok(900))))
        assertEquals(flash, r.first().ref, "equal speed: the one with fewer failures")
    }

    @Test fun deepRequestsGoToTheCapableFirstThenFewerFailuresThenSpeed() {
        val seen = mapOf(flashLite to stats(ok(500)), flash to stats(ok(1900)), oss120 to stats(ok(2400)), hydrogen to stats(ok(3000)))
        val r = order(TaskClass.HEAVY, listOf(flashLite, flash, oss120, hydrogen), seen)
        assertEquals(listOf(flash, hydrogen, oss120, flashLite).first(), r.first().ref, "capable first, then the fastest of them: ${r.map { it.ref.id }}")
        assertEquals(flashLite, r.last().ref, "a model only suggested for quick requests comes after the capable ones")
        assertTrue(r.indexOf(r.first { it.ref == hydrogen }) < r.indexOf(r.first { it.ref == flashLite }), "Hydrogen is capable even though it is not ticked by default")
    }

    @Test fun freeModelsComeBeforePaidOnesForQuickRequests() {
        val paid = ModelRef(Provider.OPENROUTER, "anthropic/claude-haiku-5.5")
        val r = order(TaskClass.LIGHT, listOf(paid, flash), mapOf(paid to stats(ok(300)), flash to stats(ok(1900))))
        assertEquals(flash, r.first().ref, "a paid model is never ahead of a free one, however fast")
    }

    @Test fun aPinnedModelThatMayRunComesFirstAndAPinnedOneThatMayNotDoesNot() {
        val seen = mapOf(flashLite to stats(ok(800)), flash to stats(ok(1900)))
        assertEquals(flash, order(TaskClass.LIGHT, listOf(flashLite, flash), seen, pinned = flash).first().ref)
        assertTrue(order(TaskClass.LIGHT, listOf(flashLite, flash), seen, pinned = flash).first().pinned)
        val resting = seen + (flash to stats(ok(1900), fail(PingKind.OTHER)))
        val r = order(TaskClass.LIGHT, listOf(flashLite, flash), resting, pinned = flash)
        assertEquals(flashLite, r.first().ref, "a pin does not override a rest")
        assertEquals(ModelState.RESTING, r.last().state); assertNull(r.last().position)
    }

    @Test fun aFailureRestsFiveMinutesThenFifteenThenAnHourThenSixHoursAndAnAnswerEndsIt() {
        var s = ModelStats()
        val minutes = ArrayList<Long>()
        repeat(5) { i -> s = s.with(fail(PingKind.OTHER, at = t0 + i)); minutes += (s.restUntil - (t0 + i)) / 60_000 }
        assertEquals(listOf(5L, 15L, 60L, 360L, 360L), minutes)
        assertTrue(s.resting(t0 + 1))
        s = s.with(ok(1000, at = t0 + 100))
        assertFalse(s.resting(t0 + 101)); assertEquals(0, s.restStep, "one answer starts it over")
    }

    @Test fun aRefusedKeyIsTheKeysProblemNotTheModels() {
        val s = stats(ok(1000), fail(PingKind.KEY))
        assertFalse(s.resting(t0 + 1), "the model does not rest")
        assertEquals(0, s.failures, "and a refused key does not count against it")
        val r = order(TaskClass.LIGHT, listOf(flash), mapOf(flash to s), keys = { false })
        assertEquals(ModelState.NO_KEY, r.single().state, "but with no working key the model is held back")
    }

    @Test fun aModelThatFailedItsTestForItsOwnReasonIsHeldBackUntilItPasses() {
        val failed = stats(fail(PingKind.MODEL, test = true))
        assertEquals(ModelState.FAILED, order(TaskClass.LIGHT, listOf(hydrogen), mapOf(hydrogen to failed.copy(restUntil = 0))).single().state)
        val recovered = failed.with(ok(2000, at = t0 + 10, test = true))
        assertEquals(ModelState.OK, order(TaskClass.LIGHT, listOf(hydrogen), mapOf(hydrogen to recovered)).single().state)
        val busy = stats(ModelOutcome(t0, false, PingKind.BUSY, 0, true))
        assertFalse(busy.failedTest, "a busy or quota answer is not a verdict on the model")
    }

    @Test fun neverTestedMayRunButComesAfterTheOnesThatAnswered() {
        val r = order(TaskClass.LIGHT, listOf(oss20, flash), mapOf(flash to stats(ok(1900))))
        assertEquals(listOf(flash, oss20), r.map { it.ref })
        assertEquals(ModelState.UNTESTED, r.last().state)
    }

    @Test fun modelsHeldBackListAfterTheOnesThatMayRunInTheListsOrder() {
        val seen = mapOf(flash to stats(ok(1900), fail(PingKind.OTHER)), oss20 to stats(ok(1100)), nemo to stats(fail(PingKind.MODEL, test = true)).copy(restUntil = 0))
        val r = order(TaskClass.LIGHT, listOf(flash, nemo, oss20), seen)
        assertEquals(oss20, r.first().ref)
        assertEquals(listOf(ModelState.OK, ModelState.RESTING, ModelState.FAILED), r.map { it.state })
        assertEquals(listOf(1, null, null), r.map { it.position })
    }

    @Test fun byHandKeepsTheListsOrderAndIgnoresWhatWasSeen() {
        val seen = mapOf(flash to stats(fail(PingKind.OTHER)), oss20 to stats(ok(100)))
        val r = ModelRanker.manual(listOf(flash, oss20, nemo), { seen[it] ?: ModelStats() }, { it != Provider.OPENROUTER }, t0)
        assertEquals(listOf(flash, oss20, nemo), r.map { it.ref })
        assertEquals(listOf(1, 2, null), r.map { it.position }, "a resting model is still tried in manual mode; one with no key is held back")
    }

    @Test fun typicalTimeIsTheMiddleOfTheLastTenAnswers() {
        val s = stats(ok(9000), ok(1000), ok(3000), ok(2000), ok(1500))
        assertEquals(2000L, s.typicalMs)
        assertNull(ModelStats().typicalMs)
        assertEquals(3, stats(ok(1), fail(PingKind.OTHER), ok(2), ok(3)).answered)
    }

    @Test fun theRecordSurvivesStorageAndDamageIsIgnored() {
        val s = stats(ok(1200, test = true), fail(PingKind.QUOTA))
        val back = ModelStats.decode(s.encode())
        assertEquals(s, back)
        assertEquals(ModelStats(), ModelStats.decode("not json")); assertEquals(ModelStats(), ModelStats.decode(null))
        val many = (1..50).fold(ModelStats()) { x, i -> x.with(ok(i.toLong(), at = t0 + i)) }
        assertEquals(ModelStats.KEPT, many.outcomes.size)
    }

    @Test fun settingsKeepStatsPinsAndTheSwitch() {
        val s = MemorySettings(FakePlatform(), { "AIza-key" }) { }
        assertTrue(s.autoRanking, "automatic by default")
        s.noteModelOutcome(flash, ok(1900, test = true)); s.noteModelOutcome(flash, fail(PingKind.OTHER))
        assertEquals(1, s.modelStats(flash).answered); assertTrue(s.modelStats(flash).resting(t0 + 1000))
        s.setPinned(TaskClass.HEAVY, flash); assertEquals(flash, s.pinned(TaskClass.HEAVY)); s.setPinned(TaskClass.HEAVY, null); assertNull(s.pinned(TaskClass.HEAVY))
        s.clearModelStats(flash); assertEquals(0, s.modelStats(flash).outOf)
        s.autoRanking = false
        val manual = s.ranked(TaskClass.LIGHT, t0)
        assertEquals(ModelCatalog.suggested(TaskClass.LIGHT).filter { it.provider == Provider.GEMINI }.map { it.id }, manual.filter { it.state != ModelState.NO_KEY }.map { it.ref.id })
    }

    @Test fun everyCallLeavesARecordThroughTheRecordingClient() = runBlocking {
        val seen = ArrayList<Pair<ModelRef, ModelOutcome>>()
        var clock = t0
        val chat = RecordingChat(FakeChat(say("hi"), LlmException("quota", quota = true)), { clock }) { m, o -> seen += m to o }
        chat.chat(flash, emptyList(), emptyList(), 1000)
        clock += 5
        runCatching { chat.chat(flash, emptyList(), emptyList(), 1000) }
        assertEquals(listOf(true, false), seen.map { it.second.ok })
        assertEquals(PingKind.QUOTA, seen.last().second.kind)
        assertEquals(listOf(flash, flash), seen.map { it.first })
    }

    private fun tooLarge(at: Long = t0) = ModelOutcome(at, false, PingKind.TOO_LARGE, 0, false)

    @Test fun aModelThatRefusedARequestAsTooLargeIsHeldBackForAWeekAndATinyTestDoesNotLiftIt() {
        val groq = stats(ok(500, test = true), tooLarge())
        assertTrue(groq.tooLarge(t0 + 1000)); assertFalse(groq.resting(t0 + 1000), "it does not rest: the next request is as big")
        val r = order(TaskClass.LIGHT, listOf(oss20, flash), mapOf(oss20 to groq, flash to stats(ok(1900))))
        assertEquals(listOf(flash, oss20), r.map { it.ref }); assertEquals(ModelState.TOO_SMALL, r.last().state); assertNull(r.last().position)
        // A passing test is small: it proves nothing about a big request.
        val tested = groq.with(ok(400, at = t0 + 10, test = true))
        assertTrue(tested.tooLarge(t0 + 1000), "a passing test does not lift it")
        assertFalse(tested.copy(tooLargeUntil = 0).tooLarge(t0 + 1000))
        // A real answer does, and so does a week passing.
        assertFalse(groq.with(ok(900, at = t0 + 20)).tooLarge(t0 + 1000), "a real answer lifts it")
        assertFalse(groq.tooLarge(t0 + 8 * 86_400_000L), "after a week it is tried again")
        assertEquals(groq, ModelStats.decode(groq.encode()), "kept across a restart")
    }

    @Test fun tooLargeIsNotAVerdictOnTheModelOrTheKey() {
        val s = stats(tooLarge(), tooLarge(at = t0 + 5))
        assertFalse(s.failedTest); assertEquals(0, s.restStep)
        assertFalse(ModelStats().tooLarge(t0))
    }
}
