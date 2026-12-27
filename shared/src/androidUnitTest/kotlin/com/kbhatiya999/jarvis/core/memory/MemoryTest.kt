package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.conversation
import dev.freellm.ChatMessage
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.PingKind
import dev.freellm.Provider
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core Memory orchestration: routing, failover, hand-off, offline/auth errors, deferred retry (wall ON). */
class MemoryTest {
    private fun memory(
        chat: FakeChat = FakeChat(),
        graph: FakeGraph = FakeGraph(),
        host: HandOffHost? = FakeHost(),
        configure: MemorySettings.() -> Unit = {},
    ): Pair<Jarvis, Memory> {
        val jarvis = Jarvis.fresh(FakePlatform())
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = true }
        m.settings.offloadFirst = false; m.settings.clearWaiting()
        m.handOffHost = host
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            powerful = false; skillAdded = false
            setKey(Provider.GROQ, ""); setKey(Provider.OPENROUTER, "")
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            Provider.entries.forEach { p -> custom(p).forEach { removeCustom(p, it) } }
            setDeferred(emptyList()); clearPendingHandOffs(); geminiQuotaUntil = 0L
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
            TaskClass.entries.forEach { setPinned(it, null) }; autoRanking = true
        }
        jarvis.saveApiKey("gemini-test-key")
        m.settings.configure()
        return jarvis to m
    }

    @Test fun aLightRequestRunsOnGeminiAndTheReplyLandsInTheChat() = runBlocking {
        val chat = FakeChat(say("Nothing on today, kb."))
        val (jarvis, m) = memory(chat)
        assertEquals(Answer.Replied("Nothing on today, kb.", false), m.ask("jarvis today", Source.TEXT))
        assertEquals(Provider.GEMINI, chat.models.single().provider)
        assertTrue(jarvis.conversation.messages.value.any { it.role == Message.JARVIS && it.text == "Nothing on today, kb." })
    }

    @Test fun aHeavyTypedRequestBecomesACardAndCopiesOnlyOnTap() = runBlocking {
        val host = FakeHost()
        val (jarvis, m) = memory(FakeChat(call("escalate", "reason" to "a new deadline needs a plan")), host = host)
        val a = m.ask("I have to pay rent by Friday", Source.TEXT)
        assertIs<Answer.HandOffCard>(a)
        assertTrue(a.prompt.startsWith("@jarvis I have to pay rent by Friday\n(context: now="))
        assertTrue("source=text" in a.prompt && "why handed off: deep: a new deadline needs a plan" in a.prompt)
        assertTrue(host.prompts.isEmpty())
        assertFalse("api" in a.prompt.lowercase() && "key" in a.prompt.lowercase())
        assertEquals("Copied (fake).", m.openGemini(a.prompt))
        assertEquals(listOf(a.prompt to true), host.prompts)
        assertEquals(listOf("I have to pay rent by Friday"), m.settings.pendingHandOffs().map { it.request })
        assertTrue(jarvis.conversation.messages.value.any { it.isRoute && "copied for Gemini" in it.text })
    }

    @Test fun aCardCanBeReadBack() {
        val p = HandOff.prompt("pay rent\nby Friday", "Sat 09:40 (Asia/Kolkata)", Source.TEXT, "deep: planning, history or reflection")
        assertEquals("pay rent\nby Friday", HandOff.requestOf(p))
        assertEquals("deep: planning, history or reflection", HandOff.whyOf(p))
        val withSaved = HandOff.prompt("pay rent", "now", Source.TEXT, "deep: a plan", listOf("filed the rent task"))
        assertEquals("deep: a plan", HandOff.whyOf(withSaved))
        assertTrue("already saved on the phone: filed the rent task" in withSaved)
        assertNull(HandOff.whyOf("no context line"))
        for (typed in listOf("jarvis brief", "Jarvis brief", "@jarvis brief", "brief")) {
            assertTrue(HandOff.prompt(typed, "now", Source.TEXT, "x").startsWith("@jarvis brief\n"), typed)
        }
    }

    @Test fun theMemoryStateFollowsTheChecksAndForgetsThemWhenTheLoginChanges() {
        val (_, m) = memory { neo4jUrl = ""; neo4jPassword = ""; graphReady = false }
        assertEquals(MemoryState.NO_LOGIN, m.settings.memoryState)
        m.settings.neo4jUrl = "neo4j+s://x.databases.neo4j.io"; m.settings.neo4jPassword = "pw"
        assertEquals(MemoryState.UNTESTED, m.settings.memoryState)
        m.settings.graphConnected = true
        assertEquals(MemoryState.NOT_SET_UP, m.settings.memoryState)
        m.settings.graphReady = true
        assertEquals(MemoryState.READY, m.settings.memoryState)
        m.settings.neo4jPassword = "other"
        assertEquals(MemoryState.UNTESTED, m.settings.memoryState)
        assertFalse(m.settings.graphReady)
    }

    @Test fun aSpokenHandOffOffersTabInsteadOfOpening() = runBlocking {
        val host = FakeHost()
        val (_, m) = memory(FakeChat(call("escalate", "reason" to "a release plan")), host = host)
        assertIs<Answer.HandedOff>(m.ask("plan my release", Source.VOICE))
        assertTrue(host.prompts.isEmpty())
        assertEquals(listOf(1), host.tabOffers)
        assertEquals(1, m.settings.waiting().size)
    }

    @Test fun escalatingWithGroqKeyRunsDeepSideLocallyWithoutHandOff() = runBlocking {
        val chat = FakeChat(call("escalate", "reason" to "a review of the whole week"), say("Brief done."))
        val (_, m) = memory(chat) { powerful = true; setKey(Provider.GROQ, "gk") }
        m.tokenLimit = { null }
        val host = m.handOffHost as FakeHost
        assertEquals(Answer.Replied("Brief done.", false), m.ask("how did my week go?", Source.TEXT))
        assertEquals(2, chat.models.size)
        assertTrue(chat.seen[1].first().let { it is ChatMessage.System && "you are the deep side" in it.text })
        assertTrue(host.prompts.isEmpty())
    }

    @Test fun geminiQuotaSwitchesToAHandOffAndRemembersForAWhile() = runBlocking {
        val chat = FakeChat(LlmException("Rate limit", status = 429, quota = true))
        val host = FakeHost()
        val (_, m) = memory(chat, host = host)
        assertIs<Answer.HandOffCard>(m.ask("jarvis today", Source.TEXT))
        assertTrue(m.settings.geminiQuotaUntil > 0)
        assertIs<Answer.HandOffCard>(m.ask("jarvis status", Source.TEXT))
        assertEquals(1, chat.models.size)
        assertTrue(host.prompts.isEmpty())
    }

    @Test fun aProviderWhosePlanCannotTakeTheRequestIsSkippedAndTheNextProviderAnswers() = runBlocking {
        val groqA = ModelRef(Provider.GROQ, "qwen/qwen3.8-27b")
        val groqB = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
        val gemini = ModelRef(Provider.GEMINI, "gemini-3.8-flash")
        val tooBig = LlmException("Groq: Request too large for model `qwen/qwen3.8-27b` in organization `org_abc` on tokens per minute", status = 413, tooLarge = true)
        val chat = FakeChat(tooBig, say("Done, kb."))
        // T60 (145/10.1, BEHAVIOR_SPEC §3): third-party Groq receives typed talk only when explicitly allowed.
        val (jarvis, m) = memory(chat) { setKey(Provider.GROQ, "gsk_test"); setAllowPrivate(Provider.GROQ, true); powerful = true }
        val now = (jarvis.platform as FakePlatform).now
        m.tokenLimit = { null }
        m.settings.noteModelOutcome(groqA, ModelOutcome(now, true, PingKind.OK, 400, test = true))
        m.settings.noteModelOutcome(groqB, ModelOutcome(now, true, PingKind.OK, 500, test = true))
        m.settings.noteModelOutcome(gemini, ModelOutcome(now, true, PingKind.OK, 1900, test = true))
        val a = m.ask("jarvis today", Source.TEXT)
        assertEquals(Answer.Replied("Done, kb.", false), a)
        assertEquals(2, chat.models.map { it.provider }.distinct().size, "the next provider answers, not another model on the same plan")
        assertEquals(2, chat.models.size)
        assertTrue(m.settings.modelStats(chat.models[0]).tooLarge(now + 6 * 86_400_000L))
        assertTrue(jarvis.conversation.messages.value.filter { it.isRoute }.none { "org_" in it.text })
    }

    @Test fun aRefusedDefaultModelTriesTheNextOneInTheCatalogue() = runBlocking {
        val chat = FakeChat(LlmException("models/gemini-3.8-flash is not found", status = 404, modelRejected = true), say("Hello kb."))
        val (_, m) = memory(chat)
        assertEquals(Answer.Replied("Hello kb.", false), m.ask("jarvis today", Source.TEXT))
        assertEquals(2, chat.models.size)
        assertTrue(chat.models[0] != chat.models[1] && chat.models.all { it.provider == Provider.GEMINI })
    }

    @Test fun whenEveryModelIsRefusedTheUserIsToldWhy() = runBlocking {
        val refuse = LlmException("not found", status = 404, modelRejected = true)
        val a = memory(FakeChat(refuse, refuse, refuse, refuse, refuse)).second.ask("jarvis today", Source.TEXT)
        assertIs<Answer.Failed>(a)
        assertTrue("No model answered" in a.message && "not available to this key" in a.message && "nothing was saved" in a.message, a.message)
    }

    @Test fun anUnreachableGraphFallsBackToAHandOffAndABadLoginIsReported() = runBlocking {
        val down = FakeGraph { _, _, _ -> throw GraphException("Can't reach Neo4j", unreachable = true) }
        val host = FakeHost()
        assertIs<Answer.HandOffCard>(memory(FakeChat(say("never")), down, host).second.ask("jarvis today", Source.TEXT))
        assertTrue(host.prompts.isEmpty())

        val badLogin = FakeGraph { _, _, _ -> throw GraphException("Neo4j refused the login (wrong user or password).") }
        val f = memory(FakeChat(), badLogin).second.ask("jarvis today", Source.TEXT)
        assertIs<Answer.Failed>(f); assertTrue("login" in f.message)
    }

    @Test fun withNothingUsableTheRequestWaitsAndRunsLater() = runBlocking {
        val chat = FakeChat(say("Done later."))
        val (jarvis, m) = memory(chat) { powerful = true }
        jarvis.saveApiKey("")
        assertIs<Answer.Deferred>(m.ask("jarvis today", Source.TEXT))
        assertEquals(1, m.settings.deferred().size)
        jarvis.saveApiKey("gemini-test-key")
        m.retryDeferred()
        assertTrue(m.settings.deferred().isEmpty())
        assertEquals(1, chat.models.size)
    }

    @Test fun checkHandOffsReportsNewEntryAndAsksAfterTimeout() = runBlocking {
        val g1 = FakeGraph { s, _, _ -> if (s.contains("epochMillis")) qr(listOf("type", "title"), listOf("said", "pay rent by Friday")) else qr(emptyList()) }
        val (j1, m1) = memory(graph = g1)
        m1.settings.addPendingHandOff(PendingHandOff("pay rent", j1.platform.nowMillis()))
        m1.checkHandOffs()
        assertTrue(m1.settings.pendingHandOffs().isEmpty())
        assertTrue(j1.conversation.messages.value.any { it.isDecision && "Since the hand-off" in it.text && "pay rent by Friday" in it.text })

        val (j2, m2) = memory(graph = FakeGraph { _, _, _ -> qr(listOf("type", "title")) })
        m2.settings.addPendingHandOff(PendingHandOff("pay rent", j2.platform.nowMillis() - 30 * 60_000L))
        m2.checkHandOffs()
        assertTrue(m2.settings.pendingHandOffs().isEmpty())
        assertTrue(j2.conversation.messages.value.any { it.isDecision && "Did you paste" in it.text })
    }
}

class ConnectionModeTest {
    @Test fun oauthAndPasswordModesRequireValidConfigAndResetChecksOnChange() {
        val s = Memory(Jarvis.fresh(FakePlatform()), FakeGraph(), FakeChat()).settings
        s.connectionMode = ConnectionMode.OAUTH; s.mcpUrl = ""; s.oauthSignedIn = false
        assertFalse(s.neo4jConfigured)
        s.mcpUrl = "https://abc.mcp-instances.neo4j.io"
        assertFalse(s.neo4jConfigured)
        s.oauthSignedIn = true
        assertTrue(s.neo4jConfigured); assertEquals(MemoryState.UNTESTED, s.memoryState)
        s.graphConnected = true; s.graphReady = true
        s.mcpUrl = " https://abc.mcp-instances.neo4j.io/ "
        assertEquals("https://abc.mcp-instances.neo4j.io", s.mcpUrl)
        assertTrue(s.oauthSignedIn && s.graphConnected && s.graphReady)
        s.mcpUrl = "https://other.mcp-instances.neo4j.io"
        assertFalse(s.graphConnected || s.graphReady || s.oauthSignedIn)

        s.connectionMode = ConnectionMode.PASSWORD; s.neo4jUrl = ""; s.neo4jPassword = ""
        assertFalse(s.neo4jConfigured)
        s.neo4jUrl = "neo4j+s://x.databases.neo4j.io"; s.neo4jPassword = "pw"
        assertTrue(s.neo4jConfigured)
    }
}

class CatalogTest {
    @Test fun geminiIsFreeTierOnly() {
        val gemini = ModelCatalog.defaults.filter { it.provider == Provider.GEMINI }
        assertTrue(gemini.isNotEmpty() && gemini.all { it.tier == Tier.FREE })
        for (paidOnly in listOf("carbon", "neon", "argon", "3.1-pro")) {
            assertTrue(gemini.none { paidOnly in it.id }, "$paidOnly is paid-only")
        }
        for (role in listOf(Role.LIGHT, Role.HEAVY, Role.ROUTER)) {
            assertTrue(ModelCatalog.options(role, setOf(Provider.GEMINI)).all { it.tier == Tier.FREE })
            assertEquals(Tier.FREE, ModelCatalog.first(role, setOf(Provider.GEMINI))?.tier)
        }
    }
}
