package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
import dev.freellm.Account
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.ChatReply
import dev.freellm.LlmException
import dev.freellm.ModelRef
import dev.freellm.OpenAiCompatClient
import dev.freellm.Provider
import dev.freellm.TokenBudget
import dev.freellm.TokenUse
import dev.freellm.ToolDef
import dev.freellm.UsageLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Core free-tier token budgeting, 429 per-minute rest, and provider failover (wall ON). */
class FreeTierMigrationTest {
    private val jarvis = Jarvis.fresh(FakePlatform())
    private val clock get() = jarvis.platform as FakePlatform

    private class Call(val model: ModelRef, val answer: String)

    private inner class SimProvider(var geminiBusy: Boolean = true, var consultTokens: Int? = null) : ChatClient {
        val calls = ArrayList<Call>()
        private val truth = UsageLedger({ clock.now }, null, JarvisCatalogue.catalogue)
        private val groq = Account(Provider.GROQ, "truth")
        val refusals get() = calls.count { it.answer != "ok" && it.answer != "busy" }
        override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply {
            val prompt = (consultTokens.also { consultTokens = null }) ?: (TokenBudget.estimate(model, messages, tools) - TokenBudget.ANSWER_TOKENS)
            if (model.provider == Provider.GEMINI && geminiBusy) {
                calls += Call(model, "busy")
                throw OpenAiCompatClient.failure(model.provider, model.id, 503, "The model is overloaded due to high demand. Please try again later.")
            }
            if (model.provider == Provider.GROQ) {
                val limits = FreeTiers.of(model)!!.limits
                val limit = limits.tpm ?: limits.itpm!!
                val used = truth.usage(groq, model).minuteTokens
                if (prompt > limit) {
                    val words = "Request too large for model `${model.id}` in organization `org_01test` service tier `on_demand` on tokens per minute (TPM): Limit $limit, Requested $prompt, please reduce your message size and try again."
                    calls += Call(model, words); throw OpenAiCompatClient.failure(model.provider, model.id, 413, words)
                }
                if (used + prompt > limit) {
                    val words = "Rate limit reached for model `${model.id}` in organization `org_01test` service tier `on_demand` on tokens per minute (TPM): Limit $limit, Used $used, Requested $prompt. Please try again in 31.5s."
                    calls += Call(model, words); throw OpenAiCompatClient.failure(model.provider, model.id, 429, words)
                }
                truth.record(groq, model, TokenUse(prompt, 50, prompt + 50))
            }
            calls += Call(model, "ok")
            val text = if (messages.firstOrNull().let { it is ChatMessage.System && it.text == Mind.SYSTEM }) """{"notes": "Talked about Sam.", "proposals": []}""" else "Sam is your friend."
            return ChatReply(text, emptyList(), TokenUse(prompt, 50, prompt + 50))
        }
    }

    private fun memory(chat: ChatClient): Memory {
        val m = Memory(jarvis, FakeGraph(), chat)
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            inboxWall = true
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
            powerful = false; geminiQuotaUntil = 0L; offloadFirst = false; clearWaiting()
            for (k in keyEntries(Provider.GROQ)) removeKey(Provider.GROQ, k.id)
            addKey(Provider.GROQ, "Work", "gsk_test")
            // T60 (145/10.1, BEHAVIOR_SPEC §3): third-party providers receive talk only when explicitly allowed.
            setAllowPrivate(Provider.GROQ, true)
            for (k in keyEntries(Provider.GEMINI)) removeKey(Provider.GEMINI, k.id)
            addKey(Provider.GEMINI, "Gemini key", "gemini-test-key")
            for (p in ModelPool.PROVIDERS) activeKey(p)?.let { wakeKey(p, it.id) }
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
            FreeTiers.models.forEach { clearModelStats(it.ref) }
        }
        jarvis.saveApiKey("gemini-test-key")
        m.sleep = { clock.now += it }
        return m
    }

    private fun talk() = Talk(0).apply { endTurn(1, "Sam is coming to dinner on Friday. Remind me to buy wine.", "Noted.") }

    @Test fun `20-7-1 consult then mind in same minute while Gemini is busy avoids full allowance`() = runBlocking<Unit> {
        val provider = SimProvider(geminiBusy = true, consultTokens = 6_500)
        val m = memory(provider)
        val consult = m.ask("what do I know about Sam?", Source.TEXT)
        assertIs<Answer.Replied>(consult, consult.toString())
        val consultModel = provider.calls.last { it.answer == "ok" }.model
        assertEquals(Provider.GROQ, consultModel.provider)
        clock.now += 10_000
        val before = provider.calls.size
        assertTrue(m.followTalkNow(talk(), force = true))
        val mind = provider.calls.drop(before)
        assertEquals(0, provider.refusals)
        val answered = mind.last { it.answer == "ok" }.model
        assertTrue(answered != consultModel)
        assertFalse(mind.any { it.model == consultModel })
    }

    @Test fun `20-7-1 a per-minute 429 rests only that model and learns its TPM`() = runBlocking<Unit> {
        val first = FakeChat(
            OpenAiCompatClient.failure(Provider.GROQ, "x", 429, "Rate limit reached for model `x` in organization `org_01test` on tokens per minute (TPM): Limit 8000, Used 7900, Requested 900. Please try again in 31.5s."),
            say("Sam is your friend."),
        )
        val m = memory(first)
        m.settings.geminiQuotaUntil = Long.MAX_VALUE / 2
        try {
            val answer = m.ask("what do I know about Sam?", Source.TEXT)
            assertIs<Answer.Replied>(answer, answer.toString())
            assertEquals(2, first.models.size)
            assertTrue(first.models.all { it.provider == Provider.GROQ } && first.models[0] != first.models[1])
            val rest = m.settings.modelStats(first.models[0]).restUntil - clock.now
            assertTrue(rest in 1..40_000, "rests what Groq named: $rest")
            assertEquals(0L, m.settings.keyRestUntil(Provider.GROQ, m.settings.activeKey(Provider.GROQ)!!.id, clock.now))
            assertEquals(8_000, m.freeTiers.ledger.limits(m.freeTiers.activeAccount(Provider.GROQ), first.models[0]).tpm)
        } finally {
            m.settings.geminiQuotaUntil = 0L
        }
    }

    @Test fun `20-7-1 a busy Gemini falls to Groq and rests seconds`() = runBlocking<Unit> {
        val chat = FakeChat(
            LlmException("Gemini: high demand", status = 503, unavailable = true),
            LlmException("Gemini: high demand", status = 503, unavailable = true),
            say("Sam is your friend."),
        )
        val m = memory(chat)
        assertIs<Answer.Replied>(m.ask("what do I know about Sam?", Source.TEXT))
        assertEquals(listOf(Provider.GEMINI, Provider.GEMINI, Provider.GROQ), chat.models.map { it.provider })
        assertTrue(m.settings.modelStats(chat.models[0]).restUntil - clock.now <= 31_000)
    }

    @Test fun `20-7-1 token limits come from ledger room and fall back to defaults`() {
        val m = memory(FakeChat())
        for (role in listOf(ModelPool.Role.MIND, ModelPool.Role.LIGHT)) {
            assertTrue(ModelPool.models(role).all { it in FreeTiers.forRole(role).map { t -> t.ref } })
        }
        val g120 = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
        assertEquals(8_000, m.tokenLimit(g120))
        m.freeTiers.ledger.record(m.freeTiers.activeAccount(Provider.GROQ), g120, TokenUse(5_000, 0, 5_000))
        assertEquals(3_000, m.tokenLimit(g120))
        assertEquals(null, m.tokenLimit(ModelRef(Provider.GEMINI, "gemini-3.8-flash")))
        assertEquals(TokenBudget.GROQ_LIMIT, m.tokenLimit(ModelRef(Provider.GROQ, "some/other-model")))
        assertEquals(TokenBudget.OPEN_LIMIT, m.tokenLimit(ModelRef(Provider.OPENROUTER, "some/other:free")))
    }
}
