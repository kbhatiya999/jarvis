package dev.freellm

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Core facade rules: picking, key/model fallback, provider hold, exhausted error hygiene, walk, and compaction. */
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
        override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply {
            called += model
            return onCall(model)
        }
    }

    private fun reply(prompt: Int = 1_000, completion: Int = 50) = ChatReply("ok", emptyList(), TokenUse(prompt, completion, prompt + completion))
    private fun llm(fake: Fake) = FreeLlm(TestCatalogue.catalogue, config, { t }, client = fake)
    private val ask = listOf(ChatMessage.System("s"), ChatMessage.User("hello"))
    private fun heavy() = LlmRequest(ask, duty = Duty.HEAVY, needsTools = false)
    private val busy = LlmException("high demand", status = 503, unavailable = true)

    @Test fun picksByDutyAndRespectsKeysProvidersPinsAllowDeny(): Unit = runBlocking {
        val fake = Fake { reply() }
        val llm = llm(fake)
        assertEquals(g38, llm.chat(heavy()).model)
        val light = llm.chat(LlmRequest(ask, duty = Duty.LIGHT, needsTools = false))
        assertTrue(light.model in listOf(gl35, ModelRef(Provider.GEMINI, "gemini-3.1-flash-lite"), ModelRef(Provider.GROQ, "openai/gpt-oss-20b")))

        keyList.remove(Provider.GEMINI)
        assertEquals(Provider.GROQ, llm(Fake { reply() }).chat(heavy()).model.provider)
        keyList[Provider.GEMINI] = listOf(KeyOption("g", "Gemini", "key:g"))
        assertEquals(Provider.GROQ, llm(Fake { reply() }).chat(heavy().copy(providers = setOf(Provider.GROQ))).model.provider)

        assertEquals(qwen, llm.plan(heavy().copy(prefer = Preferences(first = listOf(qwen)))).models.first())
        assertTrue(g38 !in llm.plan(heavy().copy(prefer = Preferences(avoid = setOf(g38)))).models)
        pinned = listOf(g120)
        assertEquals(g120, llm.plan(heavy()).models.first())
        assertEquals(qwen, llm.plan(heavy().copy(prefer = Preferences(first = listOf(qwen)))).models.first())
        pinned = emptyList()
        denied = setOf(g38, g36)
        assertTrue(llm.plan(heavy()).models.none { it == g38 || it == g36 })
        denied = emptySet()
        allowed = setOf(g120)
        assertEquals(listOf(g120), llm.plan(heavy()).models)
    }

    @Test fun ownerOrderAndRequestSizeFiltering(): Unit = runBlocking {
        var list = listOf(g120, g38)
        val fake = Fake { reply() }
        assertEquals(g120, llm(fake).chat(heavy().copy(order = { list })).model)
        list = listOf(qwen)
        assertEquals(qwen, llm(fake).chat(heavy().copy(order = { list })).model)

        val bigPlan = llm(fake).plan(heavy().copy(estimate = 40_000))
        assertTrue(bigPlan.models.none { it.provider == Provider.GROQ })
    }

    @Test fun failedModelFallsOverAndRecordsUsage(): Unit = runBlocking {
        val fake = Fake { m -> if (m == g38) throw busy else reply(2_000, 100) }
        val llm = llm(fake)
        val a = llm.chat(heavy(), onEvent = { events += it })
        assertEquals(g38, fake.called.first())
        assertTrue(a.model != g38)
        assertTrue(events.any { it is LlmEvent.Failed && it.model == g38 })
        val u = llm.ledger.usage(Account(a.model.provider, if (a.model.provider == Provider.GEMINI) "key:g" else "org:1"), a.model)
        assertEquals(1, u.minuteRequests)
        assertEquals(2_100, u.minuteTokens)
        assertEquals(0, u.leased)
    }

    @Test fun keyLimitRotatesToNextKeyOnSameModelAtOnce(): Unit = runBlocking {
        keyList.remove(Provider.GEMINI)
        val used = ArrayList<String>()
        val fake = Fake { m ->
            used += active[Provider.GROQ]!!
            if (active[Provider.GROQ] == "a") {
                throw OpenAiCompatClient.failure(Provider.GROQ, m.id, 429, "Rate limit reached for model `${m.id}` in organization `org_01abc` on tokens per day (TPD): Limit 100000, Used 99000, Requested 5000. Please try again in 40m0s.")
            } else {
                reply()
            }
        }
        val a = llm(fake).chat(heavy(), onEvent = { events += it })
        assertEquals(listOf("a", "b"), used)
        assertEquals(fake.called[0], fake.called[1])
        assertEquals("Groq B", a.keyLabel)
        assertTrue((rests[Provider.GROQ to "a"] ?: 0L) > t)
        assertTrue(health.any { it.startsWith("GROQ/a/false") } && health.any { it.startsWith("GROQ/b/true") })
    }

    @Test fun quotaHoldsProviderAndRerouteThrowsWithState(): Unit = runBlocking {
        val fake = Fake { m -> if (m.provider == Provider.GEMINI) throw LlmException("quota", status = 429, quota = true, retryAfterMs = 3_600_000L) else reply() }
        val a = llm(fake).chat(heavy(), onEvent = { events += it })
        assertEquals(Provider.GROQ, a.model.provider)
        assertEquals(t + 3_600_000L, holds[Provider.GEMINI])
        assertEquals(1, fake.called.count { it.provider == Provider.GEMINI })
    }

    @Test fun withRerouteTheCallerDecidesAgainAfterAProviderIsHeld(): Unit = runBlocking {
        val fake = Fake { m -> if (m.provider == Provider.GEMINI) throw LlmException("quota", status = 429, quota = true, retryAfterMs = 3_600_000L) else reply() }
        val state = RunState()
        val e = assertFailsWith<LlmExhausted> {
            runBlocking { llm(fake).run(heavy(), state, RunPolicy(reroute = true)) { c -> fake.chat(c.model, ask, emptyList(), 1) } }
        }
        assertEquals(Provider.GEMINI, e.held)
        assertEquals(1, state.failures.size)
    }

    @Test fun refusedKeyCondemnsProviderAndRestsADay(): Unit = runBlocking {
        val fake = Fake { m -> if (m.provider == Provider.GEMINI) throw LlmException("bad key", status = 401, keyRejected = true) else reply() }
        val a = llm(fake).chat(heavy())
        assertEquals(Provider.GROQ, a.model.provider)
        assertEquals(1, fake.called.count { it.provider == Provider.GEMINI })
        assertTrue((rests[Provider.GEMINI to "g"] ?: 0L) >= t + LlmFacadeConstants.DAY - 1)
    }

    @Test fun shortRestWaitsOnceAndExhaustedErrorOmitsOrgId(): Unit = runBlocking {
        keyList.remove(Provider.GEMINI)
        keyList[Provider.GROQ] = listOf(KeyOption("a", "Groq A", "org:1"))
        var calls = 0
        val fake = Fake { m ->
            calls++
            if (calls <= 2) { modelRests[m] = t + 5_000L; throw LlmException("per minute", status = 429, quota = true, retryAfterMs = 5_000L) } else reply()
        }
        assertNotNull(llm(fake).chat(heavy().copy(order = { listOf(g120, qwen) })).text)
        assertEquals(1, slept.size)
        assertTrue(slept.single() in 1..FreeLlm.MAX_WAIT_MS)

        val alwaysFull = Fake { m -> throw OpenAiCompatClient.failure(Provider.GROQ, m.id, 429, "Rate limit reached for model `${m.id}` in organization `org_01abc` on tokens per minute (TPM): Limit 8000, Used 7000, Requested 3000. Please try again in 30s.") }
        val e = assertFailsWith<LlmExhausted> { runBlocking { llm(alwaysFull).chat(heavy()) } }
        assertTrue(e.retryAfterMs != null && "org_01abc" !in e.message.orEmpty())

        keyList.clear()
        val noKeys = assertFailsWith<LlmExhausted> { runBlocking { llm(Fake { reply() }).chat(heavy()) } }
        assertTrue(noKeys.failures.isEmpty() && noKeys.why.any { "no Gemini key" in it })

        keyList[Provider.GEMINI] = listOf(KeyOption("g", "Gemini", "key:g"))
        assertFailsWith<IllegalStateException> { runBlocking { llm(Fake { throw IllegalStateException("graph down") }).chat(heavy()) } }
    }

    @Test fun walkTriesInOrderAndChatCompactsEarlierToolResults(): Unit = runBlocking {
        val tried = ArrayList<ModelRef>()
        val r = llm(Fake { reply() }).walk(heavy(), limit = 3) { c -> tried += c.model; if (tried.size < 2) throw busy else c.model }
        assertEquals(2, tried.size)
        assertEquals(tried.last(), r)

        val exhausted = ArrayList<ModelRef>()
        assertFailsWith<LlmExhausted> { runBlocking { llm(Fake { reply() }).walk<Unit>(heavy(), limit = 2) { c -> exhausted += c.model; throw busy } } }
        assertEquals(2, exhausted.size)

        keyList.remove(Provider.GEMINI)
        val messages = listOf(
            ChatMessage.System("s"), ChatMessage.User("q"),
            ChatMessage.Assistant(null, listOf(ToolCall("1", "read", JsonObject(emptyMap())))), ChatMessage.ToolResult("1", "read", "x".repeat(60_000)),
            ChatMessage.Assistant(null, listOf(ToolCall("2", "read", JsonObject(emptyMap())))), ChatMessage.ToolResult("2", "read", "small"),
        )
        var sent: List<ChatMessage> = emptyList()
        val client = object : ChatClient {
            override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply {
                sent = messages
                return reply()
            }
        }
        FreeLlm(TestCatalogue.catalogue, config, { t }, client = client).chat(LlmRequest(messages, duty = Duty.HEAVY, needsTools = false, estimate = 1_000))
        assertTrue(sent.filterIsInstance<ChatMessage.ToolResult>().first().text.length < 1_000)
    }
}

private object LlmFacadeConstants { const val DAY = 24 * 3_600_000L }
