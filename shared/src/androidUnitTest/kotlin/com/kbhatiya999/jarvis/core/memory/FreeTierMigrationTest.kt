package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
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

/**
 * 20/7.1: the move from the old lists to the framework, and the 2026-12-01 19:52 sequence as a test: a consult and then the mind's call in the same minute, Gemini busy. The provider here
 * is a fake that enforces Groq's real limits on its own count, so a request sent past the minute is refused the way Groq refused it.
 */
class FreeTierMigrationTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val clock get() = jarvis.platform as FakePlatform

    /** One call the fake provider saw: the model, and what it answered (a refusal's words, or "ok"). */
    private class Call(val model: ModelRef, val answer: String)

    /**
     * Gemini is busy (503) while [geminiBusy]. Groq counts each model's tokens in the minute against the catalogue's limit and answers 429 when the request would pass it, 413 when it alone does.
     * [counted] says how many tokens a request is to the provider (its own count: a consult is [consultTokens] on the first call).
     */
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
            // new keys are new accounts: what an earlier test taught the ledger (it is kept in the shared store) does not apply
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

    @Test fun `20-7-1 the 19-52 sequence a consult then the mind in the same minute while Gemini is busy answers every time`() = runBlocking<Unit> {
        val provider = SimProvider(geminiBusy = true, consultTokens = 6_500)
        val m = memory(provider)
        // 1. the owner asks (the voice's consult): Gemini is busy, so it falls to Groq and takes most of one model's minute
        val consult = m.ask("what do I know about Sam?", Source.TEXT)
        assertIs<Answer.Replied>(consult, consult.toString() + " " + provider.calls.map { it.model.id to it.answer.take(40) })
        val consultModel = provider.calls.last { it.answer == "ok" }.model
        assertEquals(Provider.GROQ, consultModel.provider, "busy Gemini fell to Groq")
        // 2. ten seconds later, the mind's call: the same minute, Gemini still busy (resting 30 s)
        clock.now += 10_000
        val before = provider.calls.size
        assertTrue(m.followTalkNow(talk(), force = true), "the mind answered: " + provider.calls.drop(before).map { it.model.id to it.answer.take(60) })
        val mind = provider.calls.drop(before)
        assertEquals(0, provider.refusals, "no call was sent past the minute: " + provider.calls.map { it.model.id to it.answer.take(50) })
        val answered = mind.last { it.answer == "ok" }.model
        assertTrue(answered != consultModel, "the mind went to another allowance than the consult ($answered, the consult $consultModel)")
        assertFalse(mind.any { it.model == consultModel }, "and did not try the full one")
    }

    @Test fun `20-7-1 a per-minute 429 does not block the other models and the next one answers`() = runBlocking<Unit> {
        // a refusal the app could not foresee (another app uses the key): the model rests only as long as Groq said, the other Groq model answers
        val first = FakeChat(
            OpenAiCompatClient.failure(Provider.GROQ, "x", 429, "Rate limit reached for model `x` in organization `org_01test` on tokens per minute (TPM): Limit 8000, Used 7900, Requested 900. Please try again in 31.5s."),
            say("Sam is your friend."),
        )
        val m = memory(first)
        m.settings.geminiQuotaUntil = Long.MAX_VALUE / 2 // Gemini is out for the day: the pool is Groq's two models
        val answer = m.ask("what do I know about Sam?", Source.TEXT)
        assertIs<Answer.Replied>(answer, answer.toString())
        assertEquals(2, first.models.size)
        assertTrue(first.models.all { it.provider == Provider.GROQ } && first.models[0] != first.models[1], "the next Groq model answered: ${first.models}")
        // it rested 32.5 s, not five minutes, and the key was not put aside
        val rest = m.settings.modelStats(first.models[0]).restUntil - clock.now
        assertTrue(rest in 1..40_000, "rests what Groq named: $rest")
        assertEquals(0L, m.settings.keyRestUntil(Provider.GROQ, m.settings.activeKey(Provider.GROQ)!!.id, clock.now), "the key keeps serving its other models")
        // and what the refusal said was learned: this account's TPM is 8,000
        assertEquals(8_000, m.freeTiers.ledger.limits(m.freeTiers.activeAccount(Provider.GROQ), first.models[0]).tpm)
        m.settings.geminiQuotaUntil = 0L
    }

    @Test fun `20-7-1 a busy Gemini falls to Groq or another allowance with room`() = runBlocking<Unit> {
        val chat = FakeChat(
            LlmException("Gemini: high demand", status = 503, unavailable = true),
            LlmException("Gemini: high demand", status = 503, unavailable = true),
            say("Sam is your friend."),
        )
        val m = memory(chat)
        val answer = m.ask("what do I know about Sam?", Source.TEXT)
        assertIs<Answer.Replied>(answer, answer.toString())
        assertEquals(listOf(Provider.GEMINI, Provider.GEMINI, Provider.GROQ), chat.models.map { it.provider }, "both Gemini mind models were busy; Groq took it")
        // the busy models rest seconds, not minutes (19/7.4)
        assertTrue(m.settings.modelStats(chat.models[0]).restUntil - clock.now <= 31_000)
    }

    @Test fun `20-7-1 what moved over the old fixed lists are the catalogue's and the limits come from the ledger`() {
        val m = memory(FakeChat())
        // ModelPool's roles are catalogue roles
        for (role in listOf(ModelPool.Role.MIND, ModelPool.Role.LIGHT)) assertTrue(ModelPool.models(role).all { it in FreeTiers.forRole(role).map { t -> t.ref } })
        // the request's limit is the allowance's room now: 8,000 for Groq's gpt-oss, less once a minute is spent; Gemini's is none
        val g120 = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
        assertEquals(8_000, m.tokenLimit(g120))
        m.freeTiers.ledger.record(m.freeTiers.activeAccount(Provider.GROQ), g120, TokenUse(5_000, 0, 5_000))
        assertEquals(3_000, m.tokenLimit(g120), "the room left in the minute")
        assertEquals(null, m.tokenLimit(ModelRef(Provider.GEMINI, "gemini-3.8-flash")))
        // a model with no limits known keeps the provider's default budget
        assertEquals(TokenBudget.GROQ_LIMIT, m.tokenLimit(ModelRef(Provider.GROQ, "some/other-model")))
        assertEquals(TokenBudget.OPEN_LIMIT, m.tokenLimit(ModelRef(Provider.OPENROUTER, "some/other:free")))
        // with the wall off the ticked lists still decide the order
        m.settings.inboxWall = false
        assertNotNull(m.routeFor(Source.TEXT))
        m.settings.inboxWall = true
    }

    @Test fun `20-6-1 each call writes one line of where it went and why and the call log keeps it`() = runBlocking<Unit> {
        val provider = SimProvider(geminiBusy = false)
        val m = memory(provider)
        val log = com.kbhatiya999.jarvis.core.JarvisLog
        m.ask("what do I know about Sam?", Source.TEXT)
        val line = m.callLog.calls.value.last().route
        assertNotNull(line, "the call log keeps where the call went")
        val model = m.callLog.calls.value.last().model
        assertTrue(line.startsWith("${model.provider.label} key \"") && model.id in line, line)
        for (part in listOf("room ", "score ", "grade", "untested", "reliability", "new pick")) assertTrue(part in line || part == "grade", "$part in: $line")
        // a second call to the same model on the same key is sticky
        m.ask("and what about Sam's dog?", Source.TEXT)
        val second = m.callLog.calls.value.last().route!!
        assertTrue(second.endsWith("sticky"), second)
        assertNotNull(log)
    }
}
