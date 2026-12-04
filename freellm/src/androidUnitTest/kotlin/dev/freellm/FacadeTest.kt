package dev.freellm

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 25/6.1 to 6.5 and 25/6.9: the one interface. A request says what it needs, the library picks the model and key, fails over across models and keys, records usage and says who answered; when
 * every option is exhausted it throws one error. Fakes only: no network, no real provider.
 */
class FacadeTest {
    private var t = 12 * 3_600_000L
    private val g38 = ModelRef(Provider.GEMINI, "gemini-3.8-flash")
    private val g36 = ModelRef(Provider.GEMINI, "gemini-3.6-flash")
    private val gl35 = ModelRef(Provider.GEMINI, "gemini-3.5-flash-lite")
    private val g120 = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private val qwen = ModelRef(Provider.GROQ, "qwen/qwen3.8-27b")

    private val keyList = mutableMapOf(
        Provider.GEMINI to listOf(KeyOption("g", "Gemini", "key:g")),
        Provider.GROQ to listOf(KeyOption("a", "Groq A", "org:1"), KeyOption("b", "Groq B", "org:2")),
    )
    private val rests = HashMap<Pair<Provider, String>, Long>()
    private val active = HashMap<Provider, String>(mapOf(Provider.GEMINI to "g", Provider.GROQ to "a"))
    private val holds = HashMap<Provider, Long>()
    private val health = ArrayList<String>()
    private val slept = ArrayList<Long>()
    private val modelRests = HashMap<ModelRef, Long>()
    private var denied = emptySet<ModelRef>()
    private var allowed: Set<ModelRef>? = null
    private var pinned = emptyList<ModelRef>()
    private val events = ArrayList<LlmEvent>()

    private val config = FreeLlmConfig(
        now = { t },
        keys = { p -> keyList[p].orEmpty().map { it.copy(restUntil = rests[p to it.id]?.takeIf { u -> u > t } ?: 0L) } },
        activeKey = { active[it] }, useKey = { p, id -> active[p] = id },
        groupOf = { p, id -> keyList[p].orEmpty().first { it.id == id }.group },
        modelRestUntil = { modelRests[it] ?: 0L },
        providerHeldUntil = { holds[it]?.takeIf { u -> u > t } ?: 0L },
        restKey = { p, id, until -> rests[p to id] = until },
        rotateKey = { p ->
            val list = keyList[p].orEmpty()
            val cur = list.firstOrNull { it.id == active[p] }
            val next = list.firstOrNull { it.id != cur?.id && it.group != cur?.group && (rests[p to it.id] ?: 0L) <= t }
            next?.also { active[p] = it.id }
        },
        keyHealth = { p, id, ok, note -> health += "${p.name}/$id/$ok/$note" },
        holdProvider = { p, until -> holds[p] = until },
        sleep = { slept += it; t += it },
        deny = { denied }, allow = { allowed }, pins = { pinned },
    )

    private class Fake(val onCall: suspend (ModelRef) -> ChatReply) : ChatClient {
        val called = ArrayList<ModelRef>()
        override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply { called += model; return onCall(model) }
    }

    private fun reply(prompt: Int = 1_000, completion: Int = 50) = ChatReply("ok", emptyList(), TokenUse(prompt, completion, prompt + completion))
    private fun llm(fake: Fake) = FreeLlm(TestCatalogue.catalogue, config, { t }, client = fake)
    private val ask = listOf(ChatMessage.System("s"), ChatMessage.User("hello"))
    private fun heavy() = LlmRequest(ask, duty = Duty.HEAVY, needsTools = false)
    private val busy = LlmException("high demand", status = 503, unavailable = true)

    // ---- picking

    @Test fun `25-6-1 a request states a duty and the library picks the model, the key, and says who answered`() = runBlocking {
        val fake = Fake { reply() }
        val llm = llm(fake)
        val a = llm.chat(heavy())
        assertEquals(g38, a.model, "the best heavy model with a key and room: Gemini 3.8 Flash")
        assertEquals("Gemini", a.keyLabel)
        assertEquals("ok", a.text)
        assertEquals(listOf(g38), fake.called)
        val light = llm.chat(LlmRequest(ask, duty = Duty.LIGHT, needsTools = false))
        assertTrue(light.model in listOf(gl35, ModelRef(Provider.GEMINI, "gemini-3.1-flash-lite"), ModelRef(Provider.GROQ, "openai/gpt-oss-20b")), "a light job gets a light model: ${light.model}")
    }

    @Test fun `25-6-1 a model without a key is never picked, and a provider the request leaves out is not either`() = runBlocking {
        keyList.remove(Provider.GEMINI)
        val a = llm(Fake { reply() }).chat(heavy())
        assertEquals(Provider.GROQ, a.model.provider)
        keyList[Provider.GEMINI] = listOf(KeyOption("g", "Gemini", "key:g"))
        val b = llm(Fake { reply() }).chat(heavy().copy(providers = setOf(Provider.GROQ)))
        assertEquals(Provider.GROQ, b.model.provider, "the request's providers narrow the choice")
    }

    @Test fun `25-6-1 preferences go first and the owner's pins, allow and deny lists apply`() {
        val llm = llm(Fake { reply() })
        assertEquals(listOf(Provider.GROQ), llm.plan(heavy().copy(prefer = Preferences(providerFirst = Provider.GROQ))).models.take(2).map { it.provider }.distinct(), "Groq first")
        assertEquals(qwen, llm.plan(heavy().copy(prefer = Preferences(first = listOf(qwen)))).models.first(), "a preferred model that can serve goes first")
        assertTrue(g38 !in llm.plan(heavy().copy(prefer = Preferences(avoid = setOf(g38)))).models, "an avoided model is left out")
        pinned = listOf(g120)
        assertEquals(g120, llm.plan(heavy()).models.first(), "the owner's pin goes first in every request")
        assertEquals(qwen, llm.plan(heavy().copy(prefer = Preferences(first = listOf(qwen)))).models.first(), "a request's own preference goes before the pin")
        pinned = emptyList()
        denied = setOf(g38, g36)
        val p = llm.plan(heavy())
        assertTrue(g38 !in p.models && g36 !in p.models)
        assertTrue(p.why().any { "denied by the owner" in it })
        denied = emptySet(); allowed = setOf(g120)
        val only = llm.plan(heavy())
        assertEquals(listOf(g120), only.models, "an allow list limits the choice to its models")
    }

    @Test fun `25-6-1 the owner's own list is used as it is, in its order, and read again`() = runBlocking {
        var list = listOf(g120, g38)
        val fake = Fake { reply() }
        val a = llm(fake).chat(heavy().copy(order = { list }))
        assertEquals(g120, a.model, "not ranked: the list's first")
        list = listOf(qwen)
        assertEquals(qwen, llm(fake).chat(heavy().copy(order = { list })).model)
    }

    @Test fun `25-6-1 a request too big for a model's room goes to a model it fits`() {
        val llm = llm(Fake { reply() })
        val plan = llm.plan(heavy().copy(estimate = 40_000))
        assertTrue(plan.models.none { it.provider == Provider.GROQ }, "Groq's 8,000 tokens a minute cannot take 40,000: ${plan.models}")
        assertTrue(plan.why().any { it.startsWith("Groq") }, "and it says why")
    }

    // ---- usage

    @Test fun `25-6-2 a call is counted against the allowance it used`() = runBlocking {
        val llm = llm(Fake { reply(2_000, 100) })
        val a = llm.chat(heavy())
        val u = llm.ledger.usage(Account(Provider.GEMINI, "key:g"), a.model)
        assertEquals(1, u.minuteRequests); assertEquals(2_100, u.minuteTokens); assertEquals(0, u.leased)
    }

    // ---- fallback

    @Test fun `25-6-2 a failed model hands over to the next and the answer says which`() = runBlocking {
        val fake = Fake { m -> if (m == g38) throw busy else reply() }
        val llm = llm(fake)
        val a = llm.chat(heavy(), onEvent = { events += it })
        assertEquals(g38, fake.called.first())
        assertTrue(a.model != g38, "the next model answered: ${a.model}")
        assertTrue(events.any { it is LlmEvent.Failed && it.model == g38 }); assertTrue(events.any { it is LlmEvent.Trying })
    }

    @Test fun `25-6-2 a limit on one key puts it aside and the provider's next key takes the same model at once`() = runBlocking {
        keyList.remove(Provider.GEMINI)
        val used = ArrayList<String>()
        val fake = Fake { m -> used += active[Provider.GROQ]!!; if (active[Provider.GROQ] == "a") throw OpenAiCompatClient.failure(Provider.GROQ, m.id, 429, "Rate limit reached for model `${m.id}` in organization `org_01abc` on tokens per day (TPD): Limit 100000, Used 99000, Requested 5000. Please try again in 40m0s.") else reply() }
        val llm = llm(fake)
        val a = llm.chat(heavy(), onEvent = { events += it })
        assertEquals(listOf("a", "b"), used, "key A was refused, then key B took the same model")
        assertEquals(fake.called[0], fake.called[1], "the same model, at once")
        assertEquals("Groq B", a.keyLabel)
        assertTrue((rests[Provider.GROQ to "a"] ?: 0L) > t, "key A is put aside")
        assertTrue(events.any { it is LlmEvent.KeySwitched && "using \"Groq B\"" in it.note })
        assertTrue(health.any { it.startsWith("GROQ/a/false") } && health.any { it.startsWith("GROQ/b/true") }, health.toString())
    }

    @Test fun `25-6-2 a day's limit holds the whole provider and the next provider answers`() = runBlocking {
        val fake = Fake { m -> if (m.provider == Provider.GEMINI) throw LlmException("quota", status = 429, quota = true, retryAfterMs = 3_600_000L) else reply() }
        val llm = llm(fake)
        val a = llm.chat(heavy(), onEvent = { events += it })
        assertEquals(Provider.GROQ, a.model.provider)
        assertEquals(t + 3_600_000L, holds[Provider.GEMINI], "Gemini is held for the wait it named")
        assertTrue(events.any { it is LlmEvent.ProviderHeld })
        assertEquals(1, fake.called.count { it.provider == Provider.GEMINI }, "no second Gemini model was tried")
        assertTrue(llm.status().held.containsKey(Provider.GEMINI))
    }

    @Test fun `25-6-2 with reroute the caller decides again after a provider is held`() {
        val fake = Fake { m -> if (m.provider == Provider.GEMINI) throw LlmException("quota", status = 429, quota = true, retryAfterMs = 3_600_000L) else reply() }
        val state = RunState()
        val e = assertFailsWith<LlmExhausted> { runBlocking { llm(fake).run(heavy(), state, RunPolicy(reroute = true)) { c -> fake.chat(c.model, ask, emptyList(), 1) } } }
        assertEquals(Provider.GEMINI, e.held)
        assertEquals(1, state.failures.size, "what the run saw is kept for the next decision")
    }

    @Test fun `25-6-2 a refused key condemns the provider for the request`() = runBlocking {
        val fake = Fake { m -> if (m.provider == Provider.GEMINI) throw LlmException("bad key", status = 401, keyRejected = true) else reply() }
        keyList[Provider.GEMINI] = listOf(KeyOption("g", "Gemini", "key:g"))
        val a = llm(fake).chat(heavy())
        assertEquals(Provider.GROQ, a.model.provider)
        assertEquals(1, fake.called.count { it.provider == Provider.GEMINI }, "the other Gemini models were skipped")
        assertTrue((rests[Provider.GEMINI to "g"] ?: 0L) >= t + LlmFacadeConstants.DAY - 1, "a refused key rests a day")
    }

    @Test fun `25-6-2 a model that is back within seconds is waited for once`() = runBlocking {
        keyList.remove(Provider.GEMINI)
        keyList[Provider.GROQ] = listOf(KeyOption("a", "Groq A", "org:1"))
        var calls = 0
        val fake = Fake { m ->
            calls++
            if (calls <= 2) { modelRests[m] = t + 5_000L; throw LlmException("per minute", status = 429, quota = true, retryAfterMs = 5_000L) } else reply()
        }
        val llm = llm(fake)
        // two Groq models fail in turn, each resting five seconds; only then is the wait taken, and once
        val a = llm.chat(heavy().copy(order = { listOf(g120, qwen) }), onEvent = { events += it })
        assertEquals(1, slept.size, "one wait: $slept")
        assertTrue(slept.single() in 1..FreeLlm.MAX_WAIT_MS)
        assertNotNull(a.text)
        assertTrue(events.any { it is LlmEvent.Waiting })
    }

    // ---- the one error

    @Test fun `25-6-4 when every option is exhausted the caller gets one error with the failures and the wait`() {
        keyList.remove(Provider.GEMINI)
        val fake = Fake { m -> throw OpenAiCompatClient.failure(Provider.GROQ, m.id, 429, "Rate limit reached for model `${m.id}` in organization `org_01abc` on tokens per minute (TPM): Limit 8000, Used 7000, Requested 3000. Please try again in 30s.") }
        val e = assertFailsWith<LlmExhausted> { runBlocking { llm(fake).chat(heavy()) } }
        assertTrue(e.failures.isNotEmpty() && e.failures.all { "Groq" in it }, e.failures.toString())
        assertNotNull(e.retryAfterMs); assertTrue(e.retryAfterMs!! in 1..120_000L, "the wait the provider named: ${e.retryAfterMs}")
        assertTrue("org_01abc" !in e.message.orEmpty(), "no organisation id in the message")
    }

    @Test fun `25-6-4 with no key at all the error says why each model could not even be tried`() {
        keyList.clear()
        val e = assertFailsWith<LlmExhausted> { runBlocking { llm(Fake { reply() }).chat(heavy()) } }
        assertTrue(e.failures.isEmpty())
        assertTrue(e.why.any { it.startsWith("Gemini gemini-3.8-flash: no Gemini key") }, e.why.toString())
    }

    @Test fun `25-6-4 a failure that is not a refusal passes through unchanged`() {
        val fake = Fake { throw IllegalStateException("graph down") }
        assertFailsWith<IllegalStateException> { runBlocking { llm(fake).chat(heavy()) } }
    }

    // ---- the plain walk

    @Test fun `25-6-2 the plain walk tries the models in order and the first that works is the result`() = runBlocking {
        val tried = ArrayList<ModelRef>()
        val r = llm(Fake { reply() }).walk(heavy(), limit = 3) { c -> tried += c.model; if (tried.size < 2) throw busy else c.model }
        assertEquals(2, tried.size); assertEquals(tried.last(), r)
    }

    @Test fun `25-6-2 the plain walk throws the one error after its models`() {
        val tried = ArrayList<ModelRef>()
        assertFailsWith<LlmExhausted> { runBlocking { llm(Fake { reply() }).walk<Unit>(heavy(), limit = 2) { c -> tried += c.model; throw busy } } }
        assertEquals(2, tried.size, "only the best two were tried")
    }

    // ---- observability

    @Test fun `25-6-5 status reads usage, limits, rests, keys, holds and the recent choices`() = runBlocking {
        val llm = llm(Fake { m -> if (m == g38) throw busy else reply(1_000, 10) })
        llm.chat(heavy())
        modelRests[g38] = t + 60_000L
        val s = llm.status()
        val row = s.allowances.first { it.model.ref == g38 }
        assertEquals(t + 60_000L, row.restingUntil, "a rest shows")
        assertNotNull(row.lastRefusal, "the last refusal's words")
        assertTrue(s.keys.any { it.provider == Provider.GROQ && it.id == "a" && it.active })
        val groq = s.allowances.first { it.model.ref == g120 && it.account.group == "org:1" }
        assertTrue(groq.left.any { it.window == Window.TPM }, "the windows with their room left")
        assertEquals(2, s.recent.size, "the failed call and the one that answered, in order")
        assertTrue(!s.recent[0].ok && s.recent[1].ok)
        assertTrue(s.sharedAccounts.isEmpty())
    }

    @Test fun `25-6-5 two keys of one account are reported as sharing an allowance`() {
        keyList[Provider.GROQ] = listOf(KeyOption("a", "Groq A", "org:1"), KeyOption("b", "Groq B", "org:1"))
        val s = llm(Fake { reply() }).status()
        assertTrue(s.sharedAccounts.single().contains("share one allowance"))
        assertEquals(listOf("Groq A", "Groq B"), s.allowances.first { it.provider == Provider.GROQ }.keys)
    }

    // ---- 25/6.6 a provider is data

    @Test fun `25-6-6 the specs are read from the provider entries, so a new provider is one entry`() {
        for (p in Provider.entries) {
            val spec = ProviderSpecs.of(p)
            assertEquals(p.baseUrl, spec.baseUrl)
            assertEquals(if (p.perModelLimit) Counting.PER_MODEL else Counting.PER_ACCOUNT, spec.counting)
            assertEquals(p.day, spec.day)
            assertEquals(p.requestBudget, TokenBudget.limit(ModelRef(p, "any")))
        }
        assertEquals(Provider.entries.toList(), ProviderSpecs.all.map { it.provider })
        assertNull(TokenBudget.limit(ModelRef(Provider.GEMINI, "x")))
    }

    // ---- the fit

    @Test fun `25-6-2 chat shortens earlier tool results to fit a small model before sending`() = runBlocking {
        keyList.remove(Provider.GEMINI)
        val big = "x".repeat(60_000)
        val messages = listOf(
            ChatMessage.System("s"), ChatMessage.User("q"),
            ChatMessage.Assistant(null, listOf(ToolCall("1", "read", kotlinx.serialization.json.JsonObject(emptyMap())))), ChatMessage.ToolResult("1", "read", big),
            ChatMessage.Assistant(null, listOf(ToolCall("2", "read", kotlinx.serialization.json.JsonObject(emptyMap())))), ChatMessage.ToolResult("2", "read", "small"),
        )
        var sent: List<ChatMessage> = emptyList()
        val client = object : ChatClient { override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply { sent = messages; return reply() } }
        val llm = FreeLlm(TestCatalogue.catalogue, config, { t }, client = client)
        llm.chat(LlmRequest(messages, duty = Duty.HEAVY, needsTools = false, estimate = 1_000))
        val first = sent.filterIsInstance<ChatMessage.ToolResult>().first()
        assertTrue(first.text.length < 1_000, "the earlier result was shortened for Groq's small room: ${first.text.length}")
    }
}

private object LlmFacadeConstants { const val DAY = 24 * 3_600_000L }
