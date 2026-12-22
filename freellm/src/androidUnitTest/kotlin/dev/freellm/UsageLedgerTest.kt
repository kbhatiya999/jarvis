package dev.freellm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MapStore : LedgerStore {
    val map = HashMap<String, String>()
    override fun get(key: String) = map[key]
    override fun set(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
}

/** Core UsageLedger rules: sliding minute, provider day boundary, cached tokens/headers, persistence, leases, and monotonic learning. */
class UsageLedgerTest {
    private var t = 12 * 3_600_000L
    private val store = MapStore()
    private val ledger = UsageLedger({ t }, store, TestCatalogue.catalogue)
    private val acct = Account(Provider.GROQ, "org:a")
    private val g120 = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private val qwen = ModelRef(Provider.GROQ, "qwen/qwen3.8-27b")
    private val gem = Account(Provider.GEMINI, "key:1")
    private val g36 = ModelRef(Provider.GEMINI, "gemini-3.6-flash")
    private fun use(prompt: Int, completion: Int = 100, cached: Int = 0) = TokenUse(prompt, completion, prompt + completion, cached)

    @Test fun slidingMinuteAndFullMinuteLiftTime() {
        ledger.record(acct, g120, use(1_900)); t += 10_000
        ledger.record(acct, g120, use(1_900)); t += 10_000
        ledger.record(acct, g120, use(1_900)); t += 10_000
        assertEquals(2_000, ledger.room(acct, g120, 2_000).tokens)
        assertFalse(ledger.room(acct, g120, 2_500).fits)
        t += 31_000
        assertEquals(4_000, ledger.room(acct, g120, 2_000).tokens)

        val start = t
        repeat(10) { ledger.record(gem, g36, use(100)); t += 1_000 }
        val room = ledger.room(gem, g36, 500)
        assertFalse(room.fits)
        assertEquals(Window.RPM, room.limiting)
        assertEquals(start + 60_000, room.blockedUntil)
        t = start + 61_000
        assertTrue(ledger.room(gem, g36, 500).fits)
    }

    @Test fun dayResetsAtProviderBoundary() {
        val start = t
        repeat(20) { ledger.record(gem, g36, use(100)); t += 61_000 }
        val boundary = DayBoundary.PACIFIC.nextStart(start)
        assertEquals(boundary, ledger.room(gem, g36, 500).blockedUntil)
        t = boundary - 1
        assertFalse(ledger.room(gem, g36, 500).fits)
        t = boundary
        assertEquals(0, ledger.usage(gem, g36).dayRequests)

        t = 12 * 3_600_000L
        ledger.record(acct, g120, use(100))
        t = DayBoundary.UTC.nextStart(t)
        assertEquals(0, ledger.usage(acct, g120).dayRequests)
    }

    @Test fun cachedTokensFreeForGroqAndHeadersOverrideLocalCount() {
        ledger.record(acct, g120, use(5_000, 40, cached = 4_096))
        assertEquals(944, ledger.usage(acct, g120).minuteTokens)
        ledger.record(gem, g36, use(5_000, 40, cached = 4_096))
        assertEquals(5_040, ledger.usage(gem, g36).minuteTokens)

        ledger.headers(acct, g120, RateHeaders(1_000, 8_000, 991, 1_000, 179_000L, 7_660L))
        assertEquals(1_000, ledger.tokenRoom(acct, g120))
        assertEquals(9, ledger.usage(acct, g120).dayRequests)
        t += 3_000
        ledger.record(acct, g120, use(400, 100))
        assertEquals(500, ledger.tokenRoom(acct, g120))
        t += 8_000
        assertEquals(8_000 - 944 - 500, ledger.tokenRoom(acct, g120))
    }

    @Test fun dayAndLearnedLimitsPersistAcrossRestart() {
        ledger.record(acct, g120, use(900))
        ledger.learn(acct, qwen, listOf(LearnedLimit(Window.ITPM, 6_500)))
        val again = UsageLedger({ t }, store, TestCatalogue.catalogue)
        assertEquals(1, again.usage(acct, g120).dayRequests)
        assertEquals(1_000, again.usage(acct, g120).dayTokens)
        assertEquals(6_500, again.limits(acct, qwen).itpm)
        assertEquals(0, again.usage(acct, g120).minuteRequests)
    }

    @Test fun leasesMonotonicLearningAndSharedAccountPool() {
        val lease = ledger.lease(acct, g120, 5_000)
        assertFalse(ledger.room(acct, g120, 5_000).fits)
        assertTrue(ledger.room(Account(Provider.GROQ, "org:b"), g120, 5_000).fits)
        ledger.release(lease)
        assertTrue(ledger.room(acct, g120, 5_000).fits)

        repeat(10) { ledger.lease(gem, g36, 100) }
        assertFalse(ledger.room(gem, g36, 100).fits)
        t += UsageLedger.LEASE_MAX_MS
        assertTrue(ledger.room(gem, g36, 100).fits)

        ledger.learn(acct, qwen, listOf(LearnedLimit(Window.ITPM, 7_000)))
        ledger.learn(acct, qwen, listOf(LearnedLimit(Window.ITPM, 70_000)))
        assertEquals(7_000, ledger.limits(acct, qwen).itpm, "never raised while fresh")
        ledger.learn(acct, qwen, listOf(LearnedLimit(Window.ITPM, 5_000)))
        assertEquals(5_000, ledger.limits(acct, qwen).itpm)
        t += UsageLedger.STALE_MS + 1
        ledger.learn(acct, qwen, listOf(LearnedLimit(Window.ITPM, 6_000)))
        assertEquals(6_000, ledger.limits(acct, qwen).itpm, "replaced once stale")

        val nv = Account(Provider.NVIDIA, "key:1")
        val nv1 = ModelRef(Provider.NVIDIA, "nvidia/nemotron-3-super-120b-a12b")
        val nv2 = ModelRef(Provider.NVIDIA, "nvidia/nemotron-3-ultra-550b-a55b")
        ledger.learn(nv, nv1, listOf(LearnedLimit(Window.RPM, 30)))
        assertEquals(30, ledger.poolLimits(nv, nv1)!!.rpm)
        repeat(30) { ledger.record(nv, nv1, use(100)) }
        assertFalse(ledger.room(nv, nv2, 500).fits)
    }
}
