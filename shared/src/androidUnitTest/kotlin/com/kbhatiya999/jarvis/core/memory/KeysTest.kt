package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.ChatReply
import dev.freellm.DailyLimit
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.ToolCall

/** What the person is told about a key: by its name in the chat, on its card, and by the per-model test. */
class KeysTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    private fun memory(chat: ChatClient, graph: FakeGraph = FakeGraph()): Memory {
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = false }
        m.settings.offloadFirst = false; m.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        m.handOffHost = FakeHost()
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            powerful = false; skillAdded = false
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            setDeferred(emptyList()); clearPendingHandOffs(); geminiQuotaUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        return m
    }

    private fun captions() = jarvis.conversation.messages.value.filter { it.isRoute }.map { it.text }

    @Test fun aFailureInTheChatNamesTheKeyAndTheModel() = runBlocking {
        val chat = FakeChat(LlmException("Gemini gemini-3.8-flash: not found", status = 404, modelRejected = true), say("Fine."))
        val m = memory(chat)
        val key = m.settings.activeKey(Provider.GEMINI)!!
        m.settings.renameKey(Provider.GEMINI, key.id, "Work")
        m.ask("jarvis today", Source.TEXT)
        assertTrue(captions().any { it.startsWith("✗ Gemini key \"Work\" · ${chat.models[0].id}: this model is not available to this key") }, captions().toString())
    }

    @Test fun aRejectedKeyIsHeldAgainstItAndNoOtherModelOfThatProviderIsTried() = runBlocking {
        val chat = FakeChat(LlmException("Gemini gemini-3.8-flash: API key not valid", status = 400, keyRejected = true), say("never asked"))
        val m = memory(chat)
        val key = m.settings.activeKey(Provider.GEMINI)!!
        val a = m.ask("jarvis today", Source.TEXT)
        assertIs<Answer.Failed>(a)
        assertEquals(1, chat.models.size, "the same key would fail the same way on every Gemini model")
        assertTrue("the key was rejected" in a.message && "\"${key.label}\"" in a.message, a.message)
        val h = m.settings.keyHealth(Provider.GEMINI, key.id)!!
        assertFalse(h.ok); assertEquals("the key was rejected (HTTP 400)", h.note)
    }

    @Test fun anAnswerMarksTheKeyAsWorking() = runBlocking {
        val m = memory(FakeChat(say("Fine.")))
        val key = m.settings.activeKey(Provider.GEMINI)!!
        m.settings.noteKeyHealth(Provider.GEMINI, key.id, false, "the key was rejected")
        m.ask("jarvis today", Source.TEXT)
        assertTrue(m.settings.keyHealth(Provider.GEMINI, key.id)!!.ok, "the failure was old news: the key answered now")
    }

    @Test fun aModelThatIsGoneIsNotHeldAgainstTheKey() = runBlocking {
        val m = memory(FakeChat(LlmException("gone", status = 404, modelRejected = true), say("Fine.")))
        val key = m.settings.activeKey(Provider.GEMINI)!!
        m.ask("jarvis today", Source.TEXT)
        assertTrue(m.settings.keyHealth(Provider.GEMINI, key.id)?.ok != false, "one retired model does not make the key bad")
    }

    @Test fun theSignatureOfAToolCallSurvivesTheRunLoop() = runBlocking {
        val sig = JsonObject(mapOf("google" to JsonObject(mapOf("thought_signature" to JsonPrimitive("SIG")))))
        val first = ChatReply(null, listOf(ToolCall("c1", "read-cypher", JsonObject(mapOf("query" to JsonPrimitive("MATCH (n:Obstacle) RETURN n.title"))), sig)))
        val chat = FakeChat(first, say("Done."))
        memory(chat).ask("jarvis today", Source.TEXT)
        val sentBack = chat.seen[1].filterIsInstance<ChatMessage.Assistant>().flatMap { it.toolCalls }.single()
        assertEquals(sig, sentBack.extra, "what the model attached is what it gets back")
    }

    // ---- free requests are few: a test spends them carefully

    private val freeRefs get() = ModelCatalog.defaults.filter { ModelCatalog.isFreeLimited(it.ref) && it.ref.id.endsWith(":free") }.map { it.ref }

    @Test fun aKeyTestChecksTwoFreeOpenRouterModelsAndABackgroundTestNone() = runBlocking {
        val chat = FakeChat(say("OK"), say("OK"), say("OK"), say("OK"), say("OK"))
        val m = memory(chat)
        val key = m.settings.addKey(Provider.OPENROUTER, "Spare", "sk-or-v1-test")
        try {
            m.settings.clearFreeLimit(); m.settings.clearFreeUse()
            assertTrue(freeRefs.size > 3)
            m.settings.setChosen(TaskClass.LIGHT, freeRefs)
            assertEquals(freeRefs.size, m.modelsToTest(Provider.OPENROUTER).size, "all of them are ticked")
            m.testKey(Provider.OPENROUTER, key.id)
            assertEquals(2, chat.models.size, "a test the person asked for checks the first two free models: each costs two of the day's 50")
            m.testKey(Provider.OPENROUTER, key.id, background = true)
            assertEquals(2, chat.models.size, "a background test spends none")
            assertEquals(2, m.settings.pingResults(Provider.OPENROUTER, key.id).size, "what the last real test learned stays")
            val before = chat.models.size
            m.testAllKeys(background = true)
            assertTrue(chat.models.drop(before).none { it.provider == Provider.OPENROUTER }, "the nightly test leaves free OpenRouter models alone: ${chat.models.drop(before)}")
        } finally {
            m.settings.removeKey(Provider.OPENROUTER, key.id); m.settings.clearFreeUse(); m.settings.resetChosen(TaskClass.LIGHT)
        }
    }

    @Test fun aFreeModelWhoseRestIsOverIsNotRetestedInTheBackgroundButAPaidOneIs() = runBlocking {
        val chat = FakeChat(say("OK"), say("OK"))
        val m = memory(chat)
        val key = m.settings.addKey(Provider.OPENROUTER, "Spare", "sk-or-v1-test")
        val free = freeRefs.first(); val paid = ModelRef(Provider.OPENROUTER, "anthropic/claude-haiku-5.5")
        try {
            m.settings.clearFreeLimit(); m.settings.clearFreeUse()
            m.settings.setChosen(TaskClass.LIGHT, listOf(free, paid))
            val failedAt = (jarvis.platform as FakePlatform).now - 3_600_000L // its 5-minute rest ended long ago
            listOf(free, paid).forEach { m.settings.clearModelStats(it); m.settings.noteModelOutcome(it, ModelOutcome(failedAt, false, PingKind.OTHER, 100)) }
            m.retestResting()
            assertEquals(listOf(paid), chat.models, "only the paid model was tested")
        } finally {
            m.settings.removeKey(Provider.OPENROUTER, key.id); m.settings.clearFreeUse(); m.settings.resetChosen(TaskClass.LIGHT)
            listOf(free, paid).forEach { m.settings.clearModelStats(it) }
        }
    }

    @Test fun aNewOpenRouterKeyForgetsTheHoldAndTodaysCount() = runBlocking {
        val m = memory(FakeChat())
        val key = m.settings.addKey(Provider.OPENROUTER, "Spare", "sk-or-v1-test")
        try {
            val now = (jarvis.platform as FakePlatform).now
            m.settings.noteFreeLimit(now, DailyLimit(now + 3_600_000L, 50))
            assertTrue(m.settings.freeHeldUntil(now) > 0)
            m.settings.noteFreeUse(now, 12)
            m.forgetWhatWasSeen(Provider.OPENROUTER)
            assertEquals(0L, m.settings.freeHeldUntil(now), "a new key may be another account, or one that added credit")
            assertEquals(0, m.settings.freeUsed(now))
        } finally {
            m.settings.removeKey(Provider.OPENROUTER, key.id); m.settings.clearFreeLimit(); m.settings.clearFreeUse(); m.settings.resetChosen(TaskClass.LIGHT)
        }
    }

    // ---- the per-model test

    private fun groqMemory(chat: ChatClient): Pair<Memory, MemorySettings.KeyEntry> {
        val m = memory(chat)
        // The settings are shared between the tests and a provider keeps at most MAX_KEYS keys: start with none of Groq's.
        m.settings.keyEntries(Provider.GROQ).forEach { m.settings.removeKey(Provider.GROQ, it.id) }
        // All three of Groq's free models, as in the lists (only the two stable ones are ticked by default).
        m.settings.setChosen(TaskClass.LIGHT, ModelCatalog.defaults.filter { it.provider == Provider.GROQ }.map { it.ref })
        return m to m.settings.addKey(Provider.GROQ, "Work", "gsk-work")
    }

    @Test fun theTestAsksEveryModelWithAToolCallAndSaysWhichFail() = runBlocking {
        val tools = Provider.GROQ // three free models in the catalogue: 120b, 20b, llama
        val chat = FakeChat(
            call("ping", id = "p1"), say("OK"),                                              // 1st: tool call, then the answer
            LlmException("Groq: gone", status = 404, modelRejected = true),                  // 2nd: gone
            say("OK"),                                                                       // 3rd: answers, never calls the tool
        )
        val (m, key) = groqMemory(chat)
        val expected = m.modelsToTest(tools)
        assertEquals(3, expected.size, expected.toString())
        val shown = mutableListOf<String>()
        m.testKey(Provider.GROQ, key.id) { shown += it }
        val r = m.settings.pingResults(Provider.GROQ, key.id)
        assertEquals(expected, r.map { it.model })
        assertEquals(listOf(true, false, true), r.map { it.ok })
        assertEquals(PingKind.MODEL, r[1].kind); assertEquals("this model is not available to this key (HTTP 404)", r[1].note)
        assertTrue("did not call" in r[2].note, "an answer without the tool is a pass that says what it did not prove")
        assertEquals(2 + 1 + 1, chat.models.size, "the tool call needs its second request; the others one each")
        val h = m.settings.keyHealth(Provider.GROQ, key.id)!!
        assertTrue(h.ok && h.partial && "2 of 3" in h.note && expected[1] in h.note, h.note)
        assertTrue(shown.any { "Testing ${expected[0]}" in it } && shown.last().isEmpty(), "progress names each model, then clears: $shown")
        // the ping really carried the tool result back
        val second = chat.seen[1]
        assertTrue(second.any { it is ChatMessage.ToolResult && it.text == "pong" } && second.any { it is ChatMessage.Assistant && it.toolCalls.isNotEmpty() })
        assertTrue(chat.toolsOffered.all { it == 1 }, "the same shape as a real run: the tool is offered each time")
    }

    @Test fun aRejectedKeyIsSaidOnceAndNoRequestIsSpentOnTheRest() = runBlocking {
        val chat = FakeChat(LlmException("Groq: Invalid API Key", status = 401, keyRejected = true), say("never"))
        val (m, key) = groqMemory(chat)
        m.testKey(Provider.GROQ, key.id)
        val r = m.settings.pingResults(Provider.GROQ, key.id)
        assertTrue(r.size == 3 && r.none { it.ok } && r.all { it.kind == PingKind.KEY }, r.toString())
        assertEquals(1, chat.models.size, "the key is refused: the other two would fail the same way")
        val h = m.settings.keyHealth(Provider.GROQ, key.id)!!
        assertFalse(h.ok); assertEquals("the key was rejected", h.note)
    }

    @Test fun theTestUsesTheKeyUnderTestAndLeavesTheKeyInUseAlone() = runBlocking {
        val (m, work) = groqMemory(FakeChat(say("OK"), say("OK"), say("OK")))
        val other = m.settings.addKey(Provider.GROQ, "Other", "gsk-other", activate = false)
        assertEquals(work.id, m.settings.activeKey(Provider.GROQ)!!.id)
        m.testKey(Provider.GROQ, other.id)
        assertEquals(work.id, m.settings.activeKey(Provider.GROQ)!!.id, "testing a key does not switch to it")
        assertEquals(3, m.settings.pingResults(Provider.GROQ, other.id).size)
        assertTrue(m.settings.pingResults(Provider.GROQ, work.id).isEmpty(), "and does not write results on the other key")
    }

    @Test fun theTestCoversTheTickedModelsAndNeverSpendsOnPaidOnesUnasked() {
        val m = memory(FakeChat())
        val ticked = m.modelsToTest(Provider.OPENROUTER)
        assertEquals(ModelCatalog.defaults.filter { it.provider == Provider.OPENROUTER && it.roles.isNotEmpty() }.map { it.id }, ticked, "the suggested ones, until something is ticked")
        val free = ModelCatalog.defaults.filter { it.provider == Provider.OPENROUTER && it.tier == Tier.FREE }.map { it.id }
        assertEquals(free, m.modelsToTest(Provider.OPENROUTER, everyFree = true), "every free model, on request: free ones only")
        m.settings.addCustom(Provider.OPENROUTER, "my/model")
        m.settings.setChecked(TaskClass.HEAVY, ModelRef(Provider.OPENROUTER, "my/model"), true)
        m.settings.setChecked(TaskClass.HEAVY, ModelRef(Provider.OPENROUTER, "anthropic/claude-sonnet-5.5"), true)
        val tested = m.modelsToTest(Provider.OPENROUTER)
        assertTrue("my/model" in tested && "anthropic/claude-sonnet-5.5" in tested, "the person's own names and ticks are tested: $tested")
        assertEquals(tested.size, tested.toSet().size)
        m.settings.resetChosen(TaskClass.HEAVY)
    }

    @Test fun theKeyTestOfAKeyWithNoSecretSaysSo() = runBlocking {
        val m = memory(FakeChat())
        val empty = m.settings.addKey(Provider.GROQ, "Empty", null)
        m.testKey(Provider.GROQ, empty.id)
        assertEquals("no key saved", m.settings.keyHealth(Provider.GROQ, empty.id)!!.note)
    }

    @Test fun theCatalogueNoLongerOffersAModelTheProviderRetired() {
        assertTrue(ModelCatalog.defaults.none { it.id == "gemini-2.5-pro" }, "deprecated: the API refuses it for keys made since")
        assertTrue(ModelCatalog.defaults.any { it.provider == Provider.GEMINI && it.id == "gemini-3.8-flash" })
    }

    @Test fun theSummaryOfAKeyTestSaysWhatIsWrong() {
        fun r(ok: Boolean, kind: PingKind, model: String = "m") = PingResult(model, ok, kind, "n", 1, 9)
        assertEquals("all 2 models answered", KeyPing.summary(listOf(r(true, PingKind.OK), r(true, PingKind.OK)))!!.note)
        assertEquals("the key was rejected", KeyPing.summary(listOf(r(false, PingKind.KEY), r(false, PingKind.KEY)))!!.note)
        assertFalse(KeyPing.summary(listOf(r(false, PingKind.MODEL, "a"), r(false, PingKind.MODEL, "b")))!!.ok)
        val partial = KeyPing.summary(listOf(r(true, PingKind.OK, "a"), r(false, PingKind.QUOTA, "b")))!!
        assertTrue(partial.ok && partial.partial && "1 of 2" in partial.note && "b" in partial.note)
        assertEquals(null, KeyPing.summary(emptyList()))
    }
}
