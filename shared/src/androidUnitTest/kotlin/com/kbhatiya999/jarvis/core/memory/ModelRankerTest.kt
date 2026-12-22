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

    @Test fun deepRequestsGoToTheCapableFirstThenFewerFailuresThenSpeed() {
        val seen = mapOf(flashLite to stats(ok(500)), flash to stats(ok(1900)), oss120 to stats(ok(2400)), hydrogen to stats(ok(3000)))
        val r = order(TaskClass.HEAVY, listOf(flashLite, flash, oss120, hydrogen), seen)
        assertEquals(listOf(flash, hydrogen, oss120, flashLite).first(), r.first().ref, "capable first, then the fastest of them: ${r.map { it.ref.id }}")
        assertEquals(flashLite, r.last().ref, "a model only suggested for quick requests comes after the capable ones")
        assertTrue(r.indexOf(r.first { it.ref == hydrogen }) < r.indexOf(r.first { it.ref == flashLite }), "Hydrogen is capable even though it is not ticked by default")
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

    @Test fun theRecordSurvivesStorageAndDamageIsIgnored() {
        val s = stats(ok(1200, test = true), fail(PingKind.QUOTA))
        val back = ModelStats.decode(s.encode())
        assertEquals(s, back)
        assertEquals(ModelStats(), ModelStats.decode("not json")); assertEquals(ModelStats(), ModelStats.decode(null))
        val many = (1..50).fold(ModelStats()) { x, i -> x.with(ok(i.toLong(), at = t0 + i)) }
        assertEquals(ModelStats.KEPT, many.outcomes.size)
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

}
