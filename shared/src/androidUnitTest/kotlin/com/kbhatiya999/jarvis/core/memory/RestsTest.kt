package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.ModelStats
import dev.freellm.OpenAiCompatClient
import dev.freellm.PingKind
import dev.freellm.Provider
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core Retry-After parsing, rest backoff policy, per-minute model isolation, and short-wait retry (wall ON). */
class RestsTest {
    private val groqA = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private val groqB = ModelRef(Provider.GROQ, "qwen/qwen3.8-27b")
    private val gemini = ModelRef(Provider.GEMINI, "gemini-3.8-flash")

    private fun perMinute(model: ModelRef, wait: String = "31.568571428s") = OpenAiCompatClient.failure(
        model.provider, model.id, 429, "Rate limit reached for model `${model.id}` in organization `org_abc` on input tokens per minute (ITPM): Limit 7000, Used 4605, Requested 6078. Please try again in $wait.",
    )

    private fun memory(chat: FakeChat, configure: MemorySettings.() -> Unit = {}): Pair<FakePlatform, Memory> {
        val clock = FakePlatform()
        val jarvis = Jarvis.fresh(clock)
        val m = Memory(jarvis, FakeGraph(), chat).also { it.settings.inboxWall = true }
        m.settings.offloadFirst = false; m.settings.clearWaiting()
        m.handOffHost = FakeHost()
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            powerful = false; skillAdded = false
            setKey(Provider.GROQ, ""); setKey(Provider.OPENROUTER, "")
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            setDeferred(emptyList()); clearPendingHandOffs(); geminiQuotaUntil = 0L
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
        }
        jarvis.saveApiKey("gemini-test-key")
        m.settings.configure()
        m.tokenLimit = { null }
        m.sleep = { clock.now += it }
        return clock to m
    }

    @Test fun theWaitAProviderNamesIsRead() {
        assertEquals(31_568L, OpenAiCompatClient.retryAfterOf("Please try again in 31.568571428s. Need more tokens?"))
        assertEquals(62_500L, OpenAiCompatClient.retryAfterOf("Please retry in 1m2.5s."))
        assertEquals(450L, OpenAiCompatClient.retryAfterOf("try again in 450ms"))
        assertEquals(120_000L, OpenAiCompatClient.retryAfterOf("try again in 2m"))
        assertEquals(7_000L, OpenAiCompatClient.retryAfterOf("rate limited", header = "7"))
        assertNull(OpenAiCompatClient.retryAfterOf("Rate limit reached"))
        val e = perMinute(groqB)
        assertTrue(e.quota && e.perMinute && e.retryAfterMs == 31_568L)
        val day = OpenAiCompatClient.failure(Provider.GROQ, groqA.id, 429, "Rate limit reached on tokens per day (TPD): Limit 200000. Please try again in 3h0m5s.")
        assertFalse(day.perMinute); assertEquals(10_805_000L, day.retryAfterMs)
        assertNull(OpenAiCompatClient.failure(Provider.GROQ, groqA.id, 503, "busy, try again in 5s").retryAfterMs)
    }

    @Test fun aModelRestsByTheKindOfLimit() {
        val at = 1_000_000L
        val named = ModelStats().with(ModelOutcome(at, false, PingKind.QUOTA, 10, restMs = 31_568))
        assertEquals(at + 31_568 + ModelStats.RETRY_MARGIN_MS, named.restUntil); assertEquals(0, named.restStep)
        val busy = ModelStats().with(ModelOutcome(at, false, PingKind.BUSY, 10))
        assertEquals(at + 30_000, busy.restUntil)
        assertEquals(at + 60_000, busy.with(ModelOutcome(at, false, PingKind.BUSY, 10)).restUntil)
        assertEquals(at + 60_000, ModelStats().with(ModelOutcome(at, false, PingKind.QUOTA, 10)).restUntil)
        assertEquals(at + 5 * 60_000, ModelStats().with(ModelOutcome(at, false, PingKind.OTHER, 10)).restUntil)
        assertEquals(0, named.with(ModelOutcome(at + 40_000, true, PingKind.OK, 10)).restUntil)
    }

    @Test fun aLimitPerMinuteOnOneGroqModelLeavesTheOtherModelsAndTheKey() = runBlocking {
        val chat = FakeChat(perMinute(groqA), say("Done, kb."))
        // T60 (145/10.1, BEHAVIOR_SPEC §3): third-party Groq receives typed talk only when explicitly allowed.
        val (clock, m) = memory(chat) { setKey(Provider.GROQ, "gsk_test"); setAllowPrivate(Provider.GROQ, true); geminiQuotaUntil = Long.MAX_VALUE / 2 }
        assertEquals(Answer.Replied("Done, kb.", false), m.ask("jarvis today", Source.TEXT))
        assertEquals(2, chat.models.size)
        assertTrue(chat.models.all { it.provider == Provider.GROQ } && chat.models[0] != chat.models[1])
        val key = m.settings.activeKey(Provider.GROQ)!!
        assertEquals(0L, m.settings.keyRestUntil(Provider.GROQ, key.id, clock.now))
        val rest = m.settings.modelStats(chat.models[0]).restUntil - clock.now
        assertTrue(rest in 31_000..33_000, "rest=$rest")
    }

    @Test fun whenTheOnlyModelIsBackInSecondsTheRequestWaitsInsteadOfFailing() = runBlocking {
        val chat = FakeChat(perMinute(gemini, "4s"), say("ok"))
        val (clock, m) = memory(chat)
        ModelPool.MIND.drop(1).forEach { m.settings.noteModelOutcome(it, ModelOutcome(clock.now, false, PingKind.OTHER, 10)) }
        val before = clock.now
        assertEquals(Answer.Replied("ok", false), m.ask("jarvis today", Source.TEXT))
        assertEquals(listOf(ModelPool.MIND.first(), ModelPool.MIND.first()), chat.models)
        assertEquals(5_000L, clock.now - before)

        val long = FakeChat(perMinute(gemini, "45s"), say("never"))
        val (clock2, m2) = memory(long)
        ModelPool.MIND.drop(1).forEach { m2.settings.noteModelOutcome(it, ModelOutcome(clock2.now, false, PingKind.OTHER, 10)) }
        assertTrue(m2.ask("jarvis today", Source.TEXT) is Answer.Failed)
        assertEquals(1, long.models.size)
    }
}
