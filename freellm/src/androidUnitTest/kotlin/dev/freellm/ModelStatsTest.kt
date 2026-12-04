package dev.freellm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 25/5.1: what is remembered about one model (outcomes, rests, a request too large) and how the failure kinds are told apart. */
class ModelStatsTest {
    private val t0 = 1_000_000L
    private fun fail(kind: PingKind, at: Long = t0, restMs: Long? = null) = ModelOutcome(at, false, kind, 100, restMs = restMs)

    @Test fun `25-3-4 a limit with a named wait rests exactly that long and no step is taken`() {
        val s = ModelStats().with(fail(PingKind.QUOTA, restMs = 31_500))
        assertEquals(t0 + 31_500 + ModelStats.RETRY_MARGIN_MS, s.restUntil); assertEquals(0, s.restStep)
    }

    @Test fun `25-3-4 a limit with no named wait climbs the ladder and an answer ends the rest`() {
        var s = ModelStats()
        val waits = ArrayList<Long>()
        repeat(5) { s = s.with(fail(PingKind.QUOTA, t0)); waits += s.restUntil - t0 }
        assertEquals(ModelStats.QUOTA_REST_MS + ModelStats.QUOTA_REST_MS.last(), waits, "a minute, 5, 15, 60, then it stays at 60")
        assertTrue(s.resting(t0 + 1))
        s = s.with(ModelOutcome(t0 + 10, true, PingKind.OK, 50))
        assertFalse(s.resting(t0 + 11)); assertEquals(0, s.restStep)
    }

    @Test fun `25-3-4 busy rests in seconds and a refused key is the key's problem not the model's`() {
        val busy = ModelStats().with(fail(PingKind.BUSY))
        assertEquals(t0 + ModelStats.BUSY_REST_MS.first(), busy.restUntil)
        val key = ModelStats().with(fail(PingKind.KEY))
        assertEquals(0, key.restUntil); assertEquals(0, key.failures, "it does not count against the model")
    }

    @Test fun `25-3-4 a request too large holds the model for a week and only a real answer lifts it`() {
        var s = ModelStats().with(fail(PingKind.TOO_LARGE))
        assertTrue(s.tooLarge(t0 + 86_400_000L))
        s = s.with(ModelOutcome(t0 + 5, true, PingKind.OK, 10, test = true))
        assertTrue(s.tooLarge(t0 + 10), "a passing test is tiny: it says nothing about a big request")
        s = s.with(ModelOutcome(t0 + 6, true, PingKind.OK, 10))
        assertFalse(s.tooLarge(t0 + 10))
    }

    @Test fun `25-3-4 a record survives encode and decode and a damaged one is empty`() {
        val s = ModelStats().with(ModelOutcome(t0, true, PingKind.OK, 120)).with(fail(PingKind.BUSY, t0 + 1))
        val back = ModelStats.decode(s.encode())
        assertEquals(s.outcomes.map { it.kind to it.ok }, back.outcomes.map { it.kind to it.ok }); assertEquals(s.restUntil, back.restUntil)
        assertEquals(ModelStats(), ModelStats.decode("not json")); assertEquals(ModelStats(), ModelStats.decode(null))
    }

    @Test fun `25-3-4 failures are told apart by what they mean`() {
        fun kind(status: Int, msg: String) = PingKind.of(OpenAiCompatClient.failure(Provider.GROQ, "m", status, msg))
        assertEquals(PingKind.QUOTA, kind(429, "Rate limit")); assertEquals(PingKind.KEY, kind(401, "Invalid API Key")); assertEquals(PingKind.MODEL, kind(404, "model not found"))
        assertEquals(PingKind.BUSY, kind(503, "high demand")); assertEquals(PingKind.TOO_LARGE, kind(413, "Request too large")); assertEquals(PingKind.OTHER, kind(400, "weird"))
    }

    @Test fun `25-3-4 reliability is 1 with nothing seen and never below one half`() {
        assertEquals(1.0, FreeRouter.reliability(ModelStats(), t0), 0.0)
        var s = ModelStats()
        repeat(10) { s = s.with(fail(PingKind.OTHER, t0 + it)) }
        assertEquals(0.5, FreeRouter.reliability(s, t0 + 100), 0.0001)
        s = s.with(ModelOutcome(t0 + 200, true, PingKind.OK, 10))
        assertTrue(FreeRouter.reliability(s, t0 + 300) > 0.5)
        assertEquals(1.0, FreeRouter.reliability(s, t0 + 2 * 86_400_000L), 0.0, "what is over a day old does not count")
    }
}
