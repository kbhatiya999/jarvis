package dev.freellm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Core ModelStats rules: rest ladder, key exclusion, too-large hold, persistence, failure kinds, and reliability floor. */
class ModelStatsTest {
    private val t0 = 1_000_000L
    private fun fail(kind: PingKind, at: Long = t0, restMs: Long? = null) = ModelOutcome(at, false, kind, 100, restMs = restMs)

    @Test fun restLadderNamedWaitBusyAndKeyIgnored() {
        val named = ModelStats().with(fail(PingKind.QUOTA, restMs = 31_500))
        assertEquals(t0 + 31_500 + ModelStats.RETRY_MARGIN_MS, named.restUntil)
        assertEquals(0, named.restStep)

        var s = ModelStats()
        val waits = (1..5).map { s = s.with(fail(PingKind.QUOTA, t0)); s.restUntil - t0 }
        assertEquals(ModelStats.QUOTA_REST_MS + ModelStats.QUOTA_REST_MS.last(), waits)
        s = s.with(ModelOutcome(t0 + 10, true, PingKind.OK, 50))
        assertFalse(s.resting(t0 + 11))
        assertEquals(0, s.restStep)

        assertEquals(t0 + ModelStats.BUSY_REST_MS.first(), ModelStats().with(fail(PingKind.BUSY)).restUntil)
        val key = ModelStats().with(fail(PingKind.KEY))
        assertEquals(0, key.restUntil)
        assertEquals(0, key.failures)
    }

    @Test fun tooLargeHeldUntilRealAnswerAndEncodeDecode() {
        var s = ModelStats().with(fail(PingKind.TOO_LARGE))
        assertTrue(s.tooLarge(t0 + 86_400_000L))
        s = s.with(ModelOutcome(t0 + 5, true, PingKind.OK, 10, test = true))
        assertTrue(s.tooLarge(t0 + 10), "a tiny test does not clear too-large")
        s = s.with(ModelOutcome(t0 + 6, true, PingKind.OK, 10))
        assertFalse(s.tooLarge(t0 + 10))

        val rec = ModelStats().with(ModelOutcome(t0, true, PingKind.OK, 120)).with(fail(PingKind.BUSY, t0 + 1))
        val back = ModelStats.decode(rec.encode())
        assertEquals(rec.outcomes.map { it.kind to it.ok }, back.outcomes.map { it.kind to it.ok })
        assertEquals(rec.restUntil, back.restUntil)
        assertEquals(ModelStats(), ModelStats.decode("not json"))
        assertEquals(ModelStats(), ModelStats.decode(null))
    }

    @Test fun failureKindClassificationAndReliabilityFloor() {
        fun kind(status: Int, msg: String) = PingKind.of(OpenAiCompatClient.failure(Provider.GROQ, "m", status, msg))
        val cases = listOf(
            Triple(429, "Rate limit", PingKind.QUOTA),
            Triple(401, "Invalid API Key", PingKind.KEY),
            Triple(404, "model not found", PingKind.MODEL),
            Triple(503, "high demand", PingKind.BUSY),
            Triple(413, "Request too large", PingKind.TOO_LARGE),
            Triple(400, "weird", PingKind.OTHER),
        )
        for ((status, msg, expected) in cases) assertEquals(expected, kind(status, msg), "$status/$msg")

        assertEquals(1.0, FreeRouter.reliability(ModelStats(), t0), 0.0)
        var s = ModelStats()
        repeat(10) { s = s.with(fail(PingKind.OTHER, t0 + it)) }
        assertEquals(0.5, FreeRouter.reliability(s, t0 + 100), 0.0001)
        assertEquals(1.0, FreeRouter.reliability(s, t0 + 2 * 86_400_000L), 0.0)
    }
}
