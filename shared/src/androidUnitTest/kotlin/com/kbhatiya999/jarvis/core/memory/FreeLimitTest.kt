package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.DailyLimit
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.OpenAiCompatClient
import dev.freellm.PingKind
import dev.freellm.Provider

/** OpenRouter's free models are one small allowance a day for the whole account: seen in its refusal, held for every free model, counted, and kept from background work. */
class FreeLimitTest {
    private val free = ModelRef(Provider.OPENROUTER, "nvidia/nemotron-3-ultra-550b-a55b:free")
    private val free2 = ModelRef(Provider.OPENROUTER, "google/gemma-4-31b-it:free")
    private val paid = ModelRef(Provider.OPENROUTER, "anthropic/claude-haiku-5.5")
    private val gemini = ModelRef(Provider.GEMINI, ModelCatalog.first(Role.LIGHT, setOf(Provider.GEMINI))!!.id)
    private val t0 = 1_000_000_000_000L
    private val midnight = (t0 / 86_400_000L + 1) * 86_400_000L

    private fun settings(): MemorySettings {
        var key: String? = "AIza-test"
        val s = MemorySettings(FakePlatform(t0), { key }) { key = it }
        s.addKey(Provider.OPENROUTER, "OpenRouter key", "sk-or-v1-test")
        s.setChosen(TaskClass.LIGHT, listOf(gemini, free, free2, paid))
        s.autoRanking = true
        return s
    }

    private fun states(s: MemorySettings, now: Long = t0, background: Boolean = false) = s.ranked(TaskClass.LIGHT, now, background).associate { it.ref to it.state }

    private val refusal = """{"error":{"message":"Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day","code":429,"metadata":{"headers":{"X-RateLimit-Limit":"50","X-RateLimit-Remaining":"0","X-RateLimit-Reset":"1795910400000"},"limit_source":"openrouter_free_tier_daily"}}}"""

    @Test fun theDailyLimitIsReadFromOpenRoutersRefusalWithItsResetTimeAndCap() {
        val e = assertFailsWith<LlmException> { OpenAiCompatClient.parseReply(free, 429, refusal) }
        assertTrue(e.quota)
        assertEquals(DailyLimit(1795910400000L, 50), e.daily)
        assertTrue("free requests for today" in e.brief, e.brief)
        // An ordinary 429 is not the daily limit.
        val other = assertFailsWith<LlmException> { OpenAiCompatClient.parseReply(free, 429, """{"error":{"message":"Provider returned error: rate-limited upstream","code":429}}""") }
        assertTrue(other.quota); assertNull(other.daily)
        // Without the headers the limit is still known, only not when it lifts.
        val bare = assertFailsWith<LlmException> { OpenAiCompatClient.parseReply(free, 429, """{"error":{"message":"Rate limit exceeded: free-models-per-day","code":429}}""") }
        assertEquals(DailyLimit(0, 0), bare.daily)
    }

    @Test fun onlyFreeOpenRouterModelsCountAsFreeLimited() {
        assertTrue(ModelCatalog.isFreeLimited(free) && ModelCatalog.isFreeLimited(ModelRef(Provider.OPENROUTER, "openrouter/free")))
        assertFalse(ModelCatalog.isFreeLimited(paid)); assertFalse(ModelCatalog.isFreeLimited(gemini))
        assertFalse(ModelCatalog.isFreeLimited(ModelRef(Provider.GROQ, "something:free")))
    }

    @Test fun aRefusalHoldsEveryFreeModelOfTheAccountUntilItLiftsAndNothingElse() {
        val s = settings()
        assertEquals(setOf(ModelState.UNTESTED), states(s).values.toSet(), "nothing is held at first")
        s.noteFreeLimit(t0, DailyLimit(midnight, 50))
        val held = states(s)
        assertEquals(ModelState.LIMIT, held.getValue(free)); assertEquals(ModelState.LIMIT, held.getValue(free2))
        assertEquals(ModelState.UNTESTED, held.getValue(paid), "its paid models are not affected"); assertEquals(ModelState.UNTESTED, held.getValue(gemini))
        assertEquals(midnight, s.ranked(TaskClass.LIGHT, t0).first { it.ref == free }.restUntil, "the screen can say when it is back")
        assertEquals(listOf(gemini, paid), s.ranked(TaskClass.LIGHT, t0).filter { it.position != null }.map { it.ref }, "held models are out of the order")
        assertEquals(0, s.freeRemaining(t0))
        // It lifts by itself at the reset time.
        assertEquals(setOf(ModelState.UNTESTED), states(s, midnight + 1).values.toSet())
        assertEquals(0L, s.freeHeldUntil(midnight + 1))
        // And a new key (or added credit) clears it at once.
        s.clearFreeLimit(); assertEquals(0L, s.freeHeldUntil(t0))
        // By hand the hold applies too: it is a fact, not a ranking.
        s.noteFreeLimit(t0, DailyLimit(midnight, 50)); s.autoRanking = false
        assertEquals(ModelState.LIMIT, states(s).getValue(free))
    }

    @Test fun withoutAResetTimeTheHoldLastsToTheNextUtcMidnightAndTheCapIsLearned() {
        val s = settings()
        assertEquals(50, s.freeCap)
        s.noteFreeLimit(t0 + 5_000, DailyLimit(0, 1000))
        assertEquals(midnight, s.freeHeldUntil(t0 + 5_000)); assertEquals(1000, s.freeCap)
    }

    @Test fun freeRequestsAreCountedPerUtcDayAndARefusedOneIsNot() {
        val s = settings()
        fun ok(at: Long, test: Boolean = false) = ModelOutcome(at, true, PingKind.OK, 900, test)
        s.noteModelOutcome(free, ok(t0)); assertEquals(1, s.freeUsed(t0))
        s.noteModelOutcome(free2, ok(t0 + 10, test = true)); assertEquals(3, s.freeUsed(t0), "a passing test is two requests: the call and its answer to the tool result")
        s.noteModelOutcome(free, ModelOutcome(t0 + 20, false, PingKind.QUOTA, 300)); assertEquals(3, s.freeUsed(t0), "a refused request does not count")
        s.noteModelOutcome(free, ModelOutcome(t0 + 25, false, PingKind.BUSY, 45_000)); assertEquals(4, s.freeUsed(t0), "a timeout may have been counted by the provider")
        s.noteModelOutcome(gemini, ok(t0 + 30)); s.noteModelOutcome(paid, ok(t0 + 40)); assertEquals(4, s.freeUsed(t0), "only the free models count")
        assertEquals(46, s.freeRemaining(t0))
        assertEquals(0, s.freeUsed(midnight + 10), "a new UTC day starts again")
        assertEquals(50, s.freeRemaining(midnight + 10))
    }

    @Test fun backgroundWorkLeavesHalfTheDaysFreeRequestsToThePerson() {
        val s = settings()
        assertEquals(25, s.freeReserve)
        s.noteFreeUse(t0, 25)
        assertEquals(ModelState.UNTESTED, states(s, background = true).getValue(free), "25 left: background work may still use them")
        s.noteFreeUse(t0, 1)
        assertEquals(ModelState.LIMIT, states(s, background = true).getValue(free), "24 left: they are kept for the person's own requests")
        assertEquals(ModelState.UNTESTED, states(s).getValue(free), "the person's own request may use them")
        assertEquals(midnight, s.freeBlockedUntil(free, t0, background = true)); assertEquals(0L, s.freeBlockedUntil(free, t0, background = false))
        assertEquals(0L, s.freeBlockedUntil(paid, t0, background = true), "paid models are not limited")
    }

    @Test fun aRealRequestRefusedForTheLimitHoldsTheFreeModelsThroughTheRecordingClient() = runBlocking {
        val s = settings()
        val refused = LlmException("OpenRouter x: Rate limit exceeded: free-models-per-day", status = 429, quota = true, daily = DailyLimit(midnight, 50))
        val chat = RecordingChat(FakeChat(refused), { t0 }, null, onLimit = { m, d -> if (ModelCatalog.isFreeLimited(m)) s.noteFreeLimit(t0, d) }) { m, o -> s.noteModelOutcome(m, o) }
        runCatching { chat.chat(free, emptyList(), emptyList(), 1000) }
        assertEquals(midnight, s.freeHeldUntil(t0)); assertEquals(ModelState.LIMIT, states(s).getValue(free2))
        assertEquals(0, s.freeUsed(t0), "the refused request was not counted")
    }
}
