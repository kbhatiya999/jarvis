package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.ModelStats
import dev.freellm.OpenAiCompatClient
import dev.freellm.PingKind
import dev.freellm.Provider

/** 19/7.4: rests that match the limit. A limit per minute waits what the provider named, for that model only; busy waits seconds; a short wait is waited out. */
class RestsTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val clock get() = jarvis.platform as FakePlatform
    private val groqA = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private val groqB = ModelRef(Provider.GROQ, "qwen/qwen3.8-27b")
    private val gemini = ModelRef(Provider.GEMINI, "gemini-3.8-flash")

    private fun perMinute(model: ModelRef, wait: String = "31.568571428s") = OpenAiCompatClient.failure(
        model.provider, model.id, 429, "Rate limit reached for model `${model.id}` in organization `org_abc` on input tokens per minute (ITPM): Limit 7000, Used 4605, Requested 6078. Please try again in $wait.",
    )

    /** Every input of the shared singleton set, like `MemoryTest`'s helper; the wall off so the ticked lists are used. */
    private fun memory(chat: FakeChat, configure: MemorySettings.() -> Unit): Memory {
        val m = Memory(jarvis, FakeGraph(), chat).also { it.settings.inboxWall = false }
        m.settings.offloadFirst = false; m.settings.clearWaiting()
        m.handOffHost = FakeHost()
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            powerful = false; skillAdded = false
            setKey(Provider.GROQ, ""); setKey(Provider.OPENROUTER, "")
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            Provider.entries.forEach { p -> custom(p).forEach { removeCustom(p, it) } }
            setDeferred(emptyList()); clearPendingHandOffs(); geminiQuotaUntil = 0L
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
            TaskClass.entries.forEach { setPinned(it, null) }; autoRanking = true
            jarvis.chats.clearAll() // 22/4.4: a Talk record is per thread now, so chats other tests left in the shared Jarvis must go, not just be counted as written
        }
        jarvis.saveApiKey("gemini-test-key")
        m.settings.configure()
        m.tokenLimit = { null } // these tests are about rests, not sizes
        m.sleep = { clock.now += it }
        return m
    }

    @Test fun theWaitAProviderNamesIsRead() {
        assertEquals(31_568L, OpenAiCompatClient.retryAfterOf("Please try again in 31.568571428s. Need more tokens?"))
        assertEquals(62_500L, OpenAiCompatClient.retryAfterOf("Please retry in 1m2.5s."))
        assertEquals(450L, OpenAiCompatClient.retryAfterOf("try again in 450ms"))
        assertEquals(120_000L, OpenAiCompatClient.retryAfterOf("try again in 2m"))
        assertEquals(7_000L, OpenAiCompatClient.retryAfterOf("rate limited", header = "7"))
        assertNull(OpenAiCompatClient.retryAfterOf("Rate limit reached"))
        val e = perMinute(groqB)
        assertTrue(e.quota && e.perMinute && e.retryAfterMs == 31_568L, e.toString())
        val day = OpenAiCompatClient.failure(Provider.GROQ, groqA.id, 429, "Rate limit reached on tokens per day (TPD): Limit 200000. Please try again in 3h0m5s.")
        assertFalse(day.perMinute, "a long wait is a day's limit"); assertEquals(10_805_000L, day.retryAfterMs)
        assertNull(OpenAiCompatClient.failure(Provider.GROQ, groqA.id, 503, "busy, try again in 5s").retryAfterMs, "only a limit carries a wait")
    }

    @Test fun aModelRestsByTheKindOfLimit() {
        val at = 1_000_000L
        val named = ModelStats().with(ModelOutcome(at, false, PingKind.QUOTA, 10, restMs = 31_568))
        assertEquals(at + 31_568 + ModelStats.RETRY_MARGIN_MS, named.restUntil); assertEquals(0, named.restStep, "no step towards the long rests")
        val busy = ModelStats().with(ModelOutcome(at, false, PingKind.BUSY, 10))
        assertEquals(at + 30_000, busy.restUntil)
        assertEquals(at + 60_000, busy.with(ModelOutcome(at, false, PingKind.BUSY, 10)).restUntil, "busy again: a minute")
        assertEquals(at + 60_000, ModelStats().with(ModelOutcome(at, false, PingKind.QUOTA, 10)).restUntil, "a limit with no named wait: the minute")
        assertEquals(at + 5 * 60_000, ModelStats().with(ModelOutcome(at, false, PingKind.OTHER, 10)).restUntil, "anything else as before")
        assertEquals(0, named.with(ModelOutcome(at + 40_000, true, PingKind.OK, 10)).restUntil, "an answer ends the rest")
    }

    @Test fun aLimitPerMinuteOnOneGroqModelLeavesTheOtherModelsAndTheKey() = runBlocking {
        val chat = FakeChat(perMinute(groqA), say("Done, kb."))
        val m = memory(chat) { setKey(Provider.GROQ, "gsk_test"); powerful = true; setChosen(TaskClass.LIGHT, listOf(groqA, groqB, gemini)) }
        // seen working, fastest first, so the ranking keeps this order
        listOf(groqA to 400L, groqB to 500L, gemini to 1900L).forEach { (r, ms) -> m.settings.noteModelOutcome(r, ModelOutcome(clock.now, true, PingKind.OK, ms, test = true)) }
        assertEquals(Answer.Replied("Done, kb.", false), m.ask("jarvis today", Source.TEXT))
        assertEquals(listOf(groqA, groqB), chat.models, "the next Groq model has its own limit: it answers")
        val key = m.settings.activeKey(Provider.GROQ)!!
        assertEquals(0L, m.settings.keyRestUntil(Provider.GROQ, key.id, clock.now), "the key is not put aside")
        val rest = m.settings.modelStats(groqA).restUntil - clock.now
        assertTrue(rest in 31_000..33_000, "the model rests what Groq named: $rest ms")
    }

    @Test fun aLimitPerMinuteOnGeminiDoesNotPauseGeminiForHalfAnHour() = runBlocking {
        val other = ModelRef(Provider.GEMINI, "gemini-3.6-flash")
        val chat = FakeChat(perMinute(gemini, "20s"), say("ok"))
        val m = memory(chat) { setChosen(TaskClass.LIGHT, listOf(gemini, other)) }
        assertEquals(Answer.Replied("ok", false), m.ask("jarvis today", Source.TEXT))
        assertEquals(listOf(gemini, other), chat.models)
        assertEquals(0L, m.settings.geminiQuotaUntil, "only the model waits its 20 s")
    }

    @Test fun whenTheOnlyModelIsBackInSecondsTheRequestWaitsInsteadOfFailing() = runBlocking {
        val chat = FakeChat(perMinute(gemini, "4s"), say("ok"))
        val m = memory(chat) { setChosen(TaskClass.LIGHT, listOf(gemini)) }
        val before = clock.now
        assertEquals(Answer.Replied("ok", false), m.ask("jarvis today", Source.TEXT))
        assertEquals(listOf(gemini, gemini), chat.models, "asked again once its limit lifted")
        assertEquals(5_000L, clock.now - before, "waited the 4 s it named and the margin")
        // a wait longer than MAX_WAIT_MS is not waited: it fails as before
        val long = FakeChat(perMinute(gemini, "45s"), say("never"))
        val m2 = memory(long) { setChosen(TaskClass.LIGHT, listOf(gemini)) }
        assertTrue(m2.ask("jarvis today", Source.TEXT) is Answer.Failed)
        assertEquals(1, long.models.size)
    }
}
