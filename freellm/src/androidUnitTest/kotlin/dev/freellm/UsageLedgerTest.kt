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

/** 25/5.1 (moved from the app: 20/3.1) usage per allowance, 20/3.2 leases, 20/3.3 limits learned and only tightened. */
class UsageLedgerTest {
    private var t = 12 * 3_600_000L // noon UTC: 04:00 Pacific
    private val store = MapStore()
    private val ledger = UsageLedger({ t }, store, TestCatalogue.catalogue)
    private val acct = Account(Provider.GROQ, "org:a")
    private val g120 = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private val qwen = ModelRef(Provider.GROQ, "qwen/qwen3.8-27b")
    private val gem = Account(Provider.GEMINI, "key:1")
    private val g36 = ModelRef(Provider.GEMINI, "gemini-3.6-flash")
    private fun use(prompt: Int, completion: Int = 100, cached: Int = 0) = TokenUse(prompt, completion, prompt + completion, cached)

    @Test fun `20-3-1 the minute slides`() {
        ledger.record(acct, g120, use(1_900)); t += 10_000
        ledger.record(acct, g120, use(1_900)); t += 10_000
        ledger.record(acct, g120, use(1_900)); t += 10_000
        val room = ledger.room(acct, g120, 2_000)
        assertEquals(2_000, room.tokens, "8,000 a minute, 6,000 spent")
        assertTrue(room.fits); assertEquals(0.25, room.headroom, 0.001)
        assertFalse(ledger.room(acct, g120, 2_500).fits)
        t += 31_000 // 61 s after the first: it has aged out
        assertEquals(4_000, ledger.room(acct, g120, 2_000).tokens)
        t += 60_000
        assertEquals(8_000, ledger.room(acct, g120, 2_000).tokens, "all aged out")
        assertEquals(0.97, ledger.room(acct, g120, 2_000).headroom, 0.001, "the minute is clear; what is left to count is the day: 6,000 of 200,000 tokens")
    }

    @Test fun `20-3-1 a full minute says when it lifts`() {
        val start = t
        repeat(10) { ledger.record(gem, g36, use(100)); t += 1_000 }
        val room = ledger.room(gem, g36, 500)
        assertFalse(room.fits); assertEquals("minute full", room.blockedBy); assertEquals(Window.RPM, room.limiting)
        assertEquals(start + 60_000, room.blockedUntil, "when the oldest request leaves the minute")
        t = start + 61_000
        assertTrue(ledger.room(gem, g36, 500).fits)
    }

    @Test fun `20-3-1 the day resets at the provider's boundary not 24 hours later`() {
        val start = t
        repeat(20) { ledger.record(gem, g36, use(100)); t += 61_000 }
        val full = ledger.room(gem, g36, 500)
        assertFalse(full.fits); assertEquals("day full", full.blockedBy)
        val boundary = DayBoundary.PACIFIC.nextStart(start)
        assertEquals(boundary, full.blockedUntil, "midnight Pacific")
        assertEquals(0.0, full.dayFraction, 0.001)
        t = boundary - 1
        assertFalse(ledger.room(gem, g36, 500).fits)
        t = boundary
        assertTrue(ledger.room(gem, g36, 500).fits, "a new day")
        assertEquals(0, ledger.usage(gem, g36).dayRequests)
        // a provider on UTC resets at UTC midnight
        t = 12 * 3_600_000L
        ledger.record(acct, g120, use(100))
        assertEquals(1, ledger.usage(acct, g120).dayRequests)
        t = DayBoundary.UTC.nextStart(t)
        assertEquals(0, ledger.usage(acct, g120).dayRequests)
    }

    @Test fun `20-3-1 cached tokens are kept apart and free of Groq's limits`() {
        ledger.record(acct, g120, use(5_000, 40, cached = 4_096))
        assertEquals(904 + 40, ledger.usage(acct, g120).minuteTokens, "Groq does not count what its cache served")
        ledger.record(gem, g36, use(5_000, 40, cached = 4_096))
        assertEquals(5_040, ledger.usage(gem, g36).minuteTokens, "Gemini counts them")
    }

    @Test fun `20-3-1 the provider's headers override the local count`() {
        ledger.record(acct, g120, use(1_900)) // 2,000 by our count
        ledger.headers(acct, g120, RateHeaders(1_000, 8_000, 991, 1_000, 179_000L, 7_660L)) // Groq says 1,000 left
        assertEquals(1_000, ledger.tokenRoom(acct, g120), "the header, not 8,000 - 2,000")
        assertEquals(9, ledger.usage(acct, g120).dayRequests, "the day's requests are the header's: 1000 - 991")
        t += 3_000
        ledger.record(acct, g120, use(400, 100))
        assertEquals(500, ledger.tokenRoom(acct, g120), "what was spent since the header comes off it")
        t += 8_000 // the header's reset has passed: the local sliding minute is the count again
        assertEquals(8_000 - 2_000 - 500, ledger.tokenRoom(acct, g120))
        assertEquals(8_000, ledger.limits(acct, g120).tpm)
    }

    @Test fun `20-3-1 the day and what was learned are kept across a restart`() {
        ledger.record(acct, g120, use(900)); ledger.learn(acct, qwen, listOf(LearnedLimit(Window.ITPM, 6_500)))
        val again = UsageLedger({ t }, store, TestCatalogue.catalogue)
        assertEquals(1, again.usage(acct, g120).dayRequests)
        assertEquals(1_000, again.usage(acct, g120).dayTokens)
        assertEquals(6_500, again.limits(acct, qwen).itpm)
        assertEquals(0, again.usage(acct, g120).minuteRequests, "the minute is in memory only")
    }

    @Test fun `20-3-1 only what the cache serves is free for Groq and an unknown model has no limits`() {
        val custom = ModelRef(Provider.GROQ, "some/new-model")
        assertNull(ledger.room(acct, custom, 5_000).tokens)
        assertTrue(ledger.room(acct, custom, 5_000).fits)
        assertEquals(1.0, ledger.room(acct, custom, 5_000).headroom, 0.001)
    }

    @Test fun `20-3-2 a call in flight holds its room and the second call sees it`() {
        val lease = ledger.lease(acct, g120, 5_000)
        val room = ledger.room(acct, g120, 5_000)
        assertFalse(room.fits, "8,000 a minute: 5,000 are out already")
        assertEquals(3_000, room.tokens)
        assertTrue(ledger.room(acct, g120, 3_000).fits)
        ledger.lease(acct, g120, 3_000)
        assertFalse(ledger.room(acct, g120, 500).fits, "both together fill the minute")
        ledger.release(lease)
        assertTrue(ledger.room(acct, g120, 5_000).fits, "the first came back")
        assertEquals(5_000, ledger.room(acct, g120, 500).tokens)
        // another account is another allowance
        assertTrue(ledger.room(Account(Provider.GROQ, "org:b"), g120, 5_000).fits)
    }

    @Test fun `20-3-2 a lease counts as a request and a call that never came back stops counting`() {
        repeat(10) { ledger.lease(gem, g36, 100) }
        assertFalse(ledger.room(gem, g36, 100).fits, "10 a minute, ten out")
        t += UsageLedger.LEASE_MAX_MS
        assertTrue(ledger.room(gem, g36, 100).fits, "a lease older than the longest timeout is dropped")
    }

    @Test fun `20-3-3 limits are only ever tightened`() {
        // the phone's refusals
        ledger.learn(acct, qwen, LimitText.parse(Provider.GROQ, "on input tokens per minute (ITPM): Limit 7000, Used 4605, Requested 6078"))
        assertEquals(7_000, ledger.limits(acct, qwen).itpm)
        ledger.learn(acct, qwen, listOf(LearnedLimit(Window.ITPM, 70_000)))
        assertEquals(7_000, ledger.limits(acct, qwen).itpm, "a higher number later does not raise it")
        ledger.learn(acct, qwen, listOf(LearnedLimit(Window.ITPM, 5_000)))
        assertEquals(5_000, ledger.limits(acct, qwen).itpm, "a lower one lowers it")
        ledger.learn(acct, g120, LimitText.parse(Provider.GROQ, "on tokens per minute (TPM): Limit 8000, Used 0, Requested 10657"))
        ledger.learn(acct, g120, listOf(LearnedLimit(Window.TPM, 80_000)))
        assertEquals(8_000, ledger.limits(acct, g120).tpm)
        // an unknown limit is filled
        val g38 = ModelRef(Provider.GEMINI, "gemini-3.8-flash")
        assertNull(ledger.limits(gem, g38).rpd)
        ledger.learn(gem, g38, listOf(LearnedLimit(Window.RPD, 20)))
        assertEquals(20, ledger.limits(gem, g38).rpd)
        ledger.learn(gem, g38, listOf(LearnedLimit(Window.RPD, 250)))
        assertEquals(20, ledger.limits(gem, g38).rpd)
        // the learned limit blocks: 5,000 input tokens a minute on qwen
        assertFalse(ledger.room(acct, qwen, 6_500).fits, "estimate 6,500 less the answer's 1,000 is 5,500 input tokens")
        assertTrue(ledger.room(acct, qwen, 5_500).fits)
        // learned per allowance: another organisation has its own
        assertEquals(7_000, ledger.limits(Account(Provider.GROQ, "org:b"), qwen).itpm)
    }

    @Test fun `20-3-3 a limit learned long ago is looked at again at the next refusal`() {
        ledger.learn(acct, qwen, listOf(LearnedLimit(Window.ITPM, 5_000)))
        t += UsageLedger.STALE_MS + 1
        ledger.learn(acct, qwen, listOf(LearnedLimit(Window.ITPM, 6_000)))
        assertEquals(6_000, ledger.limits(acct, qwen).itpm, "replaced, not lowered: the plan may have changed")
    }

    @Test fun `20-3-3 the account's pool is learned for providers that count per account`() {
        val or = Account(Provider.OPENROUTER, "key:1")
        val orModel = ModelRef(Provider.OPENROUTER, "nvidia/nemotron-3.5-lightning:free")
        assertEquals(50, ledger.poolLimits(or, orModel)!!.rpd)
        ledger.learn(or, orModel, listOf(LearnedLimit(Window.RPD, 1_000)))
        assertEquals(50, ledger.poolLimits(or, orModel)!!.rpd, "never raised, even by a refusal that says 1,000")
        val nv = Account(Provider.NVIDIA, "key:1")
        val nvModel = ModelRef(Provider.NVIDIA, "nvidia/nemotron-3-super-120b-a12b")
        assertEquals(40, ledger.poolLimits(nv, nvModel)!!.rpm)
        ledger.learn(nv, nvModel, listOf(LearnedLimit(Window.RPM, 30)))
        assertEquals(30, ledger.poolLimits(nv, nvModel)!!.rpm)
        // the pool is shared by the provider's models
        val other = ModelRef(Provider.NVIDIA, "nvidia/nemotron-3-ultra-550b-a55b")
        repeat(30) { ledger.record(nv, nvModel, use(100)) }
        assertFalse(ledger.room(nv, other, 500).fits, "another model of the same account finds the 30 a minute used")
    }
}
