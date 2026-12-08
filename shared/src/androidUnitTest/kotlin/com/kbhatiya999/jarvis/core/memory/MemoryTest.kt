package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Message
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.ChatMessage
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.PingKind
import dev.freellm.Provider

/** The orchestration: router, runtime, hand-off, queue and the settings that feed them, with a fake graph and a fake model. */
class MemoryTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    private fun memory(
        chat: FakeChat = FakeChat(),
        graph: FakeGraph = FakeGraph(),
        host: HandOffHost? = FakeHost(),
        configure: MemorySettings.() -> Unit = {},
    ): Memory {
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = false }
        m.settings.offloadFirst = false; m.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        m.handOffHost = host
        m.settings.apply {
            // The Jarvis singleton is shared across tests: set every input.
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            powerful = false; skillAdded = false
            setKey(Provider.GROQ, ""); setKey(Provider.OPENROUTER, "")
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            Provider.entries.forEach { p -> custom(p).forEach { removeCustom(p, it) } } // the Jarvis singleton keeps names other tests added
            setDeferred(emptyList()); clearPendingHandOffs(); geminiQuotaUntil = 0L
            // Chat lines other tests left in the shared conversation count as written, so a hand-off here records no talk from them (talk= in its context line).
            jarvis.chats.clearAll() // 22/4.4: a Talk record is per thread now, so chats other tests left in the shared Jarvis must go, not just be counted as written
            // What was seen of each model, and the pins, live in the shared singleton too: start every test from nothing seen, ranked automatically.
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
            TaskClass.entries.forEach { setPinned(it, null) }; autoRanking = true
        }
        jarvis.saveApiKey("gemini-test-key")
        m.settings.configure()
        return m
    }

    private fun decisions() = jarvis.conversation.messages.value.filter { it.isDecision }.map { it.text }
    private fun cards() = jarvis.conversation.messages.value.filter { it.isHandOff }.map { it.text }
    private fun captions() = jarvis.conversation.messages.value.filter { it.isRoute }.map { it.text }

    @Test fun aLightRequestRunsOnGeminiAndTheReplyLandsInTheChat() = runBlocking {
        val chat = FakeChat(say("Nothing on today, kb."))
        val m = memory(chat)
        val a = m.ask("jarvis today", Source.TEXT)
        assertEquals(Answer.Replied("Nothing on today, kb.", false), a)
        assertEquals(Provider.GEMINI, chat.models.single().provider)
        val last2 = jarvis.conversation.messages.value.takeLast(2)
        assertTrue(last2[0].let { it.role == Message.JARVIS && it.text == "Nothing on today, kb." }, "the reply comes first")
        assertTrue(last2[1].isRoute && "ran here on Gemini ${ModelCatalog.first(Role.LIGHT, setOf(Provider.GEMINI))!!.id} · free · quick" in last2[1].text, "then its caption: ${last2[1].text}")
    }

    @Test fun aRealRunLeavesItsCallWithTheSectionsOfItsPromptAndTheirSizes() = runBlocking {
        val m = memory(FakeChat(say("Nothing on today, kb.")))
        m.callLog.clear()
        m.ask("jarvis today", Source.TEXT)
        val r = m.callLog.calls.value.single()
        assertEquals(CallPurpose.QUICK, r.purpose); assertTrue(r.ok)
        assertEquals("jarvis today", r.messages.last { it.role == "user" }.text)
        assertTrue(r.messages.first().parts.size > 8, "the system prompt is cut into its sections: ${r.messages.first().parts.map { it.label }}")
        assertTrue(r.tools.any { it.name == "read-cypher" } && r.tools.any { it.name == "escalate" })
        assertEquals(r.promptChars, r.slices().sumOf { it.chars })
    }

    @Test fun aHeavyTypedRequestBecomesACardAndNothingIsCopiedYet() = runBlocking {
        val host = FakeHost()
        val m = memory(FakeChat(call("escalate", "reason" to "a new deadline needs a plan")), host = host)
        val before = cards().size
        val a = m.ask("I have to pay rent by Friday", Source.TEXT)
        assertIs<Answer.HandOffCard>(a)
        val prompt = a.prompt
        assertTrue(prompt.startsWith("@jarvis I have to pay rent by Friday\n(context: now="), prompt)
        assertTrue("source=text" in prompt && "why handed off: deep: a new deadline needs a plan" in prompt, prompt)
        assertEquals(before + 1, cards().size); assertEquals(prompt, cards().last())
        assertTrue(host.prompts.isEmpty(), "the chat shows a card; copying and opening Gemini wait for the tap")
        assertTrue(m.settings.pendingHandOffs().isEmpty())
        assertFalse("api" in prompt.lowercase() && "key" in prompt.lowercase(), "no secrets in the prompt")
        // The tap:
        val note = m.openGemini(prompt)
        assertEquals(listOf(prompt to true), host.prompts)
        assertEquals("Copied (fake).", note)
        assertEquals(listOf("I have to pay rent by Friday"), m.settings.pendingHandOffs().map { it.request })
        assertTrue(captions().any { "copied for Gemini" in it })
    }

    @Test fun aCardCanBeReadBack() {
        val p = HandOff.prompt("pay rent\nby Friday", "Sat 09:40 (Asia/Kolkata)", Source.TEXT, "deep: planning, history or reflection")
        assertEquals("pay rent\nby Friday", HandOff.requestOf(p))
        assertEquals("deep: planning, history or reflection", HandOff.whyOf(p))
        val withSaved = HandOff.prompt("pay rent", "now", Source.TEXT, "deep: a plan", listOf("filed the rent task", "planned a check"))
        assertEquals("deep: a plan", HandOff.whyOf(withSaved), "what the phone already saved is not part of the reason")
        assertTrue("already saved on the phone: filed the rent task; planned a check" in withSaved, "but Gemini is told, so it does not write it twice")
        assertNull(HandOff.whyOf("no context line"))
        // The tag is added once: "jarvis brief" is "@jarvis brief", not "@jarvis jarvis brief".
        for (typed in listOf("jarvis brief", "Jarvis brief", "@jarvis brief", "brief")) {
            assertTrue(HandOff.prompt(typed, "now", Source.TEXT, "x").startsWith("@jarvis brief\n"), typed)
        }
        assertEquals("brief", HandOff.requestOf(HandOff.prompt("jarvis brief", "now", Source.TEXT, "x")))
    }

    @Test fun routeCaptionsAndCardsStayOutOfTheVoiceModelsMemory() {
        jarvis.conversation.addRoute("ran here on Gemini x")
        jarvis.conversation.addHandOff("@jarvis secret-card-text\n(context: now=x, source=text, why handed off: heavy)")
        val memory = jarvis.conversation.memoryText()
        assertFalse("ran here on Gemini x" in memory); assertFalse("secret-card-text" in memory)
    }

    @Test fun theMemoryStateFollowsTheChecksAndForgetsThemWhenTheLoginChanges() {
        val m = memory { neo4jUrl = ""; neo4jPassword = "" }
        assertEquals(MemoryState.NO_LOGIN, m.settings.memoryState)
        m.settings.neo4jUrl = "neo4j+s://x.databases.neo4j.io"; m.settings.neo4jPassword = "pw"
        assertEquals(MemoryState.UNTESTED, m.settings.memoryState)
        m.settings.graphConnected = true
        assertEquals(MemoryState.NOT_SET_UP, m.settings.memoryState)
        m.settings.graphReady = true
        assertEquals(MemoryState.READY, m.settings.memoryState)
        m.settings.neo4jPassword = "other"
        assertEquals(MemoryState.UNTESTED, m.settings.memoryState, "a new login has not been tested")
        assertFalse(m.settings.graphReady)
    }

    @Test fun aSpokenHandOffOffersInsteadOfOpening() = runBlocking {
        val host = FakeHost()
        val before = cards().size
        val m = memory(FakeChat(call("escalate", "reason" to "a release plan")), host = host)
        val a = m.ask("plan my release", Source.VOICE)
        assertIs<Answer.HandedOff>(a)
        assertTrue(host.prompts.isEmpty(), "36/3.1 nothing is copied or opened by a spoken request")
        assertEquals(listOf(1), host.tabOffers, "the Gemini tab is offered, with the one request waiting")
        assertEquals(1, m.settings.waiting().size)
        assertEquals(before + 1, cards().size, "the chat also notes it")
    }

    @Test fun theToggleRunsTheDeepSideHereOnTheChosenModel() = runBlocking {
        // The quick side decides the job is deep; with powerful models on, the ticked heavy model runs it on this phone.
        val chat = FakeChat(call("escalate", "reason" to "a review of the whole week"), say("Brief done."))
        val m = memory(chat) {
            powerful = true; setKey(Provider.GROQ, "gk")
            addCustom(Provider.GROQ, "my-own-model"); setChosen(TaskClass.HEAVY, listOf(ModelRef(Provider.GROQ, "my-own-model")))
        }
        m.tokenLimit = { null } // a model with room: the free Groq limit would send the whole deep lane elsewhere (19/4.1)
        val host = m.handOffHost as FakeHost
        assertEquals(Answer.Replied("Brief done.", false), m.ask("how did my week go?", Source.TEXT))
        assertEquals(2, chat.models.size)
        assertEquals(Provider.GEMINI, chat.models[0].provider, "the quick side runs first")
        assertEquals(ModelRef(Provider.GROQ, "my-own-model"), chat.models[1], "then the ticked heavy model")
        assertTrue(chat.seen[1].first().let { it is ChatMessage.System && "you are the deep side" in it.text }, "and it is told it is the deep side")
        assertTrue(host.prompts.isEmpty(), "toggle ON never hands off")
        assertTrue(captions().any { "needs the deep side: a review of the whole week" in it }, captions().toString())
    }

    @Test fun withTheToggleOffGroqIsNeverCalled() = runBlocking {
        val chat = FakeChat(say("ok"))
        val m = memory(chat) { setKey(Provider.GROQ, "gk"); setChosen(TaskClass.LIGHT, listOf(ModelRef(Provider.GROQ, "openai/gpt-oss-120b"))) }
        m.ask("jarvis today", Source.TEXT)
        assertEquals(Provider.GEMINI, chat.models.single().provider)
    }

    @Test fun noPhoneLoginMeansAHandOffNotAPretendWrite() = runBlocking {
        val host = FakeHost()
        val a = memory(host = host) { neo4jUrl = ""; neo4jPassword = ""; skillAdded = true }.ask("jarvis today", Source.TEXT)
        assertIs<Answer.HandOffCard>(a); assertTrue(host.prompts.isEmpty())
    }

    @Test fun theToggleWithNoLoginExplainsWhyNothingWasHandedOff() = runBlocking {
        // The case seen on the phone: everything-on-this-phone is on, there is no login, and the user wants the Gemini skill.
        val a = memory { powerful = true; neo4jUrl = ""; neo4jPassword = ""; skillAdded = true }.ask("I have to pay rent by Friday", Source.TEXT)
        assertIs<Answer.UseVoice>(a)
        assertTrue("not set up" in a.reason && "Run everything on this phone" in a.reason && "Gemini app" in a.reason, a.reason)
    }

    @Test fun smallTalkIsAnsweredByTheQuickSideWithoutTouchingMemory() = runBlocking {
        // No keyword rule decides that "thanks" needs nothing: the model understands it, answers, and reads nothing.
        val chat = FakeChat(say("You're welcome."))
        val graph = FakeGraph()
        assertEquals(Answer.Replied("You're welcome.", false), memory(chat, graph).ask("thanks", Source.TEXT))
        assertEquals(1, chat.models.size)
        assertTrue(graph.calls.none { it.third }, "nothing was written")
    }

    @Test fun withoutAHostTheAnswerIsVoiceOnly() = runBlocking {
        val a = memory(FakeChat(call("escalate", "reason" to "a release plan")), host = null).ask("plan my release", Source.TEXT)
        assertIs<Answer.UseVoice>(a)
        Unit
    }

    @Test fun geminiQuotaSwitchesToAHandOffAndRemembersForAWhile() = runBlocking {
        val chat = FakeChat(LlmException("Rate limit", status = 429, quota = true))
        val host = FakeHost()
        val m = memory(chat, host = host)
        assertIs<Answer.HandOffCard>(m.ask("jarvis today", Source.TEXT))
        assertTrue(m.settings.geminiQuotaUntil > 0)
        // The next light request does not even try Gemini.
        assertIs<Answer.HandOffCard>(m.ask("jarvis status", Source.TEXT))
        assertEquals(1, chat.models.size)
        assertTrue(host.prompts.isEmpty())
    }

    @Test fun aRefusedModelFallsBackToTheNextTickedOneAndPrefersTheOneThatLastWorked() = runBlocking {
        val gemini = ModelCatalog.defaults.filter { it.provider == Provider.GEMINI }.map { it.ref }
        val (first, middle, last) = Triple(gemini[0], gemini[2], gemini[1])
        val chat = FakeChat(LlmException("model not found", status = 404, modelRejected = true), say("second"))
        val m = memory(chat)
        m.settings.autoRanking = false                                       // by hand: the order of the lists, and the one that last worked goes first
        m.settings.setChosen(TaskClass.LIGHT, listOf(first, last, middle))   // list order is the order of use: first, last, middle
        m.settings.setLastWorking(TaskClass.LIGHT, middle)
        val a = m.ask("jarvis today", Source.TEXT)
        assertEquals(Answer.Replied("second", false), a)
        assertEquals(listOf(first, middle), chat.models, "after a refusal the model that worked last time goes first, not just the next in the list")
        assertTrue(captions().any { it.startsWith("✗") && first.id in it && "not available to this key" in it }, captions().toString())
        assertTrue(captions().any { it.startsWith("trying ") }, "and the chat says which model it fell back to")
    }

    @Test fun automaticRankingTriesTheFastestFirstAndAFailureRestsTheModelForTheNextRequest() = runBlocking {
        val gemini = ModelCatalog.defaults.filter { it.provider == Provider.GEMINI && Role.LIGHT in it.roles }.map { it.ref }
        val (slow, fast) = gemini[0] to gemini[1]
        val now = (jarvis.platform as FakePlatform).now
        val chat = FakeChat(say("one"), LlmException("overloaded", status = 503, unavailable = true), say("two"))
        val m = memory(chat)
        m.settings.setChosen(TaskClass.LIGHT, listOf(slow, fast))
        m.settings.noteModelOutcome(slow, ModelOutcome(now, true, PingKind.OK, 3000))
        m.settings.noteModelOutcome(fast, ModelOutcome(now, true, PingKind.OK, 600))
        assertEquals(fast, m.settings.ranked(TaskClass.LIGHT, now).first().ref, "the quicker one leads, though the other is first in the list")
        m.ask("jarvis today", Source.TEXT)
        m.ask("jarvis today", Source.TEXT) // the quicker one is overloaded: the slower one answers
        assertEquals(listOf(fast, fast, slow), chat.models)
        assertTrue(m.settings.modelStats(fast).resting(now), "it rests after failing")
        assertEquals(slow, m.settings.ranked(TaskClass.LIGHT, now).first().ref, "so the next request starts with the one that answered")
    }

    @Test fun aProviderWhosePlanCannotTakeTheRequestIsSkippedAndTheNextProviderAnswers() = runBlocking {
        val now = (jarvis.platform as FakePlatform).now
        val groqA = ModelRef(Provider.GROQ, "qwen/qwen3.8-27b"); val groqB = ModelRef(Provider.GROQ, "openai/gpt-oss-120b"); val gemini = ModelRef(Provider.GEMINI, "gemini-3.8-flash")
        val tooBig = LlmException("Groq: Request too large for model `qwen/qwen3.8-27b` in organization `org_abc` on tokens per minute", status = 413, tooLarge = true)
        val chat = FakeChat(tooBig, say("Done, kb."))
        val m = memory(chat) { setKey(Provider.GROQ, "gsk_test"); powerful = true }
        m.tokenLimit = { null } // the provider's own 413 (the app's estimate let it through): 19/4.1's check is lifted to reach it
        m.settings.setChosen(TaskClass.LIGHT, listOf(groqA, groqB, gemini))
        m.settings.noteModelOutcome(groqA, ModelOutcome(now, true, PingKind.OK, 400, test = true)); m.settings.noteModelOutcome(groqB, ModelOutcome(now, true, PingKind.OK, 500, test = true))
        m.settings.noteModelOutcome(gemini, ModelOutcome(now, true, PingKind.OK, 1900, test = true))
        val a = m.ask("jarvis today", Source.TEXT)
        assertEquals(Answer.Replied("Done, kb.", false), a)
        assertEquals(listOf(groqA, gemini), chat.models, "the second Groq model is not tried: the same plan, the same limit")
        assertTrue(m.settings.modelStats(groqA).tooLarge(now + 6 * 86_400_000L), "and the first is held back for a week")
        assertTrue(m.settings.modelStats(groqB).tooLarge(now) && !m.settings.modelStats(groqB).tooLarge(now + 2 * 86_400_000L), "the other Groq model for a day")
        assertEquals(gemini, m.settings.ranked(TaskClass.LIGHT, now).first().ref, "so the next request goes straight to Gemini")
        assertTrue(captions().none { "org_" in it }, "no organisation id in the chat: ${captions()}")
    }

    @Test fun aRefusedModelNeverFallsBackToOneThatIsNotTicked() = runBlocking {
        val only = ModelCatalog.first(Role.LIGHT, setOf(Provider.GEMINI))!!.ref
        val chat = FakeChat(LlmException("model not found", status = 404, modelRejected = true), say("never asked"))
        val m = memory(chat)
        m.settings.setChosen(TaskClass.LIGHT, listOf(only))
        val a = m.ask("jarvis today", Source.TEXT)
        assertIs<Answer.Failed>(a)
        assertEquals(listOf(only), chat.models, "the person's ticks are the limit: nothing else is tried behind their back")
        assertTrue("No model answered" in a.message && only.id in a.message, a.message)
    }

    @Test fun aRefusedDefaultModelTriesTheNextOneInTheCatalogue() = runBlocking {
        // First use: nothing has worked yet, and the catalogue's first Gemini id may not exist on the provider.
        val chat = FakeChat(LlmException("models/gemini-3.8-flash is not found", status = 404, modelRejected = true), say("Hello kb."))
        val m = memory(chat)
        val a = m.ask("jarvis today", Source.TEXT)
        assertEquals(Answer.Replied("Hello kb.", false), a)
        val tried = chat.models
        assertEquals(2, tried.size)
        assertTrue(tried[0] != tried[1] && tried.all { it.provider == Provider.GEMINI })
        assertEquals(tried[1], m.settings.lastWorking(TaskClass.LIGHT))
    }

    @Test fun whenEveryModelIsRefusedTheUserIsToldWhy() = runBlocking {
        val refuse = LlmException("not found", status = 404, modelRejected = true)
        val a = memory(FakeChat(refuse, refuse, refuse, refuse, refuse)).ask("jarvis today", Source.TEXT)
        assertIs<Answer.Failed>(a)
        assertTrue("No model answered" in a.message && "not available to this key" in a.message && "nothing was saved" in a.message, a.message)
    }

    @Test fun anUnreachableGraphFallsBackToAHandOffAndSaysNothingWasSaved() = runBlocking {
        val graph = FakeGraph { _, _, _ -> throw GraphException("Can't reach Neo4j", unreachable = true) }
        val host = FakeHost()
        val a = memory(FakeChat(say("never")), graph, host).ask("jarvis today", Source.TEXT)
        assertIs<Answer.HandOffCard>(a)
        assertTrue(host.prompts.isEmpty())
    }

    @Test fun aBadLoginIsReportedNotHidden() = runBlocking {
        val graph = FakeGraph { _, _, _ -> throw GraphException("Neo4j refused the login (wrong user or password).") }
        val a = memory(FakeChat(), graph).ask("jarvis today", Source.TEXT)
        assertIs<Answer.Failed>(a); assertTrue("login" in a.message)
    }

    @Test fun withNothingUsableTheRequestWaitsAndRunsLater() = runBlocking {
        val chat = FakeChat(say("Done later."))
        val m = memory(chat) { powerful = true }          // toggle ON and no Groq or OpenRouter key; Gemini is the only key
        // Take the only key away: nothing is usable.
        jarvis.saveApiKey("")
        val a = m.ask("jarvis today", Source.TEXT)
        assertIs<Answer.Deferred>(a)
        assertEquals(1, m.settings.deferred().size)
        assertTrue(decisions().any { "Waiting" in it && "nothing was saved" in it })
        // A key arrives; the app opens again.
        jarvis.saveApiKey("gemini-test-key")
        m.retryDeferred()
        assertTrue(m.settings.deferred().isEmpty())
        assertEquals(1, chat.models.size)
    }

    private val wipe = "MATCH (n:Task) WHERE n.visibility = 'normal' DETACH DELETE n"
    private fun groqHeavy(chat: FakeChat, graph: FakeGraph) = memory(chat, graph) {
        powerful = true; setKey(Provider.GROQ, "gk"); addCustom(Provider.GROQ, "x"); setChosen(TaskClass.HEAVY, listOf(ModelRef(Provider.GROQ, "x")))
    }

    @Test fun aDestructiveStatementFromAVoiceRequestIsNeverRun() = runBlocking {
        val chat = FakeChat(call("write-cypher", "query" to wipe, "reason" to "wipe"), say("I could not do that."))
        val graph = FakeGraph()
        groqHeavy(chat, graph).ask("jarvis nuke", Source.VOICE)
        assertTrue(graph.calls.none { it.first.contains("DETACH DELETE") }, "voice has no way to confirm: the delete never reaches the graph")
    }

    @Test fun theUserCanConfirmAWideChangeInTheApp() = runBlocking {
        val chat = FakeChat(call("write-cypher", "query" to wipe, "reason" to "clear tasks"), say("Cleared."))
        val graph = FakeGraph { s, _, _ -> if (s.contains("Person {id:'me'}")) profileRow() else qr(emptyList(), counters = updates(0)) }
        val m = groqHeavy(chat, graph)
        val asked = mutableListOf<String>()
        m.confirmer = { asked += it; true }
        assertEquals(Answer.Replied("Cleared.", true), m.ask("jarvis nuke", Source.TEXT))
        assertEquals(listOf(wipe), asked)
    }

    // ---- after a hand-off

    @Test fun anEntryAfterTheHandOffIsReported() = runBlocking {
        val graph = FakeGraph { s, _, _ -> if (s.contains("epochMillis")) qr(listOf("type", "title"), listOf("said", "pay rent by Friday")) else qr(emptyList()) }
        val m = memory(graph = graph)
        m.settings.addPendingHandOff(PendingHandOff("pay rent", jarvis.platform.nowMillis()))
        m.checkHandOffs()
        assertTrue(m.settings.pendingHandOffs().isEmpty())
        assertTrue(decisions().any { "Since the hand-off" in it && "pay rent by Friday" in it })
    }

    @Test fun nothingAfterAWhileAsksIfYouPasted() = runBlocking {
        val m = memory(graph = FakeGraph { _, _, _ -> qr(listOf("type", "title")) })
        m.settings.addPendingHandOff(PendingHandOff("pay rent", jarvis.platform.nowMillis() - 30 * 60_000L))
        m.checkHandOffs()
        assertTrue(m.settings.pendingHandOffs().isEmpty())
        assertTrue(decisions().any { "Did you paste" in it })
    }

    @Test fun aFreshHandOffWithNothingYetIsLeftAlone() = runBlocking {
        val m = memory(graph = FakeGraph { _, _, _ -> qr(listOf("type", "title")) })
        m.settings.addPendingHandOff(PendingHandOff("pay rent", jarvis.platform.nowMillis() - 60_000L))
        m.checkHandOffs()
        assertEquals(1, m.settings.pendingHandOffs().size)
    }

    // ---- settings

    @Test fun theFeatureIsOffUntilThereIsALoginOrHandOffIsWanted() {
        val m = memory { neo4jUrl = ""; neo4jPassword = ""; skillAdded = false }
        assertFalse(m.enabled)
        m.settings.skillAdded = true
        assertTrue(m.enabled)
    }

    @Test fun customModelsAreKeptPerProviderAndRemoved() {
        val m = memory()
        m.settings.addCustom(Provider.GROQ, " my/model "); m.settings.addCustom(Provider.GROQ, "my/model")
        assertEquals(listOf("my/model"), m.settings.custom(Provider.GROQ))
        val opts = ModelCatalog.options(Role.HEAVY, setOf(Provider.GROQ), m.settings.customModels)
        assertTrue(opts.any { it.id == "my/model" }, "a custom name is offered in every role")
        m.settings.setChecked(TaskClass.HEAVY, ModelRef(Provider.GROQ, "my/model"), true)
        assertTrue(ModelRef(Provider.GROQ, "my/model") in m.settings.chosen(TaskClass.HEAVY))
        m.settings.removeCustom(Provider.GROQ, "my/model")
        assertTrue(m.settings.chosen(TaskClass.HEAVY).none { it.id == "my/model" }, "a name that was removed is no longer ticked")
    }

    @Test fun dropdownsOnlyShowAllowedProviders() {
        val gemini = ModelCatalog.options(Role.LIGHT, setOf(Provider.GEMINI))
        assertTrue(gemini.isNotEmpty() && gemini.all { it.provider == Provider.GEMINI })
        assertTrue(ModelCatalog.options(Role.HEAVY, emptySet()).isEmpty())
    }

    @Test fun routeForIsAPureLookup() {
        val m = memory()
        assertIs<Route.Local>(m.routeFor(Source.TEXT), "every request starts on the quick side, here")
        assertEquals(Route.HandOff, m.routeFor(Source.TEXT, TaskClass.HEAVY), "the deep side, with powerful models off, is the Gemini app")
    }

    // ---- what the person can see while a request runs

    @Test fun everyToolCallIsALineInTheChatWithItsResult() = runBlocking {
        val chat = FakeChat(call("read-cypher", "query" to "MATCH (n:Obstacle) RETURN n.title"), say("Two hurdles."))
        val graph = FakeGraph { s, _, _ -> if (s.contains("Person {id:'me'}")) profileRow() else qr(listOf("n.title"), listOf("a"), listOf("b")) }
        val m = memory(chat, graph)
        m.ask("jarvis today", Source.TEXT)
        val line = captions().lastOrNull { it.startsWith("Tool read-cypher") } // the conversation is shared by the tests: the last line is this one's
        assertTrue(line != null && "✓ 2 rows" in line && "MATCH (n:Obstacle)" in line, "$line")
    }

    @Test fun aFailedToolCallShowsWhyInTheChat() = runBlocking {
        val chat = FakeChat(call("read-cypher", "query" to "CREATE (n:Nope)"), say("I could not do that."))
        val m = memory(chat)
        m.ask("jarvis today", Source.TEXT)
        val line = captions().lastOrNull { it.startsWith("Tool read-cypher") }
        assertTrue(line != null && "✗" in line && "read-only" in line, "$line")
    }

    @Test fun aModelThatDoesNotAnswerIsReplacedByTheNextOneAndTheChatSaysSo() = runBlocking {
        val chat = FakeChat(LlmException("Gemini gemini-3.8-flash: This model is currently experiencing high demand.", status = 503, unavailable = true), say("Nothing today."))
        val m = memory(chat)
        val a = m.ask("jarvis today", Source.TEXT)
        assertEquals(Answer.Replied("Nothing today.", false), a)
        assertEquals(2, chat.models.size); assertTrue(chat.models[0] != chat.models[1], "a different model was asked: ${chat.models}")
        assertTrue(captions().any { it.startsWith("✗") && chat.models[0].id in it && "overloaded or down (HTTP 503)" in it } && captions().any { it.startsWith("trying ") }, captions().toString())
    }

    @Test fun aLightRequestWaitsLessThanAHeavyOneForAModel() = runBlocking {
        val chat = FakeChat(say("Nothing today."))
        memory(chat).ask("jarvis today", Source.TEXT)
        assertEquals(45_000L, chat.timeouts.single(), "a light request: 45 s, then the next model")
    }

    @Test fun stoppingARequestSaysSoAndClearsTheHeader() = runBlocking {
        val m = memory()
        m.working.value = "Asking Gemini gemini-3.8-flash…"
        m.cancelAsk()
        assertNull(m.working.value)
        assertTrue(captions().last().startsWith("stopped by you"))
    }

    @Test fun catalogueAuditFieldsStalledParityAndAuditHandOffWork() = runBlocking {
        val host = FakeHost()
        val m = memory(host = host) { neo4jUrl = "neo4j+s://test.databases.neo4j.io"; graphConnected = true; graphReady = true }
        val entries = listOf(
            com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry("a1", listOf("Area"), "Work", null, "active"),
            com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry("p1", listOf("Project"), "Ops", null, "active", servesId = "a1", openTasks = 0, nextActions = 1),
            com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry("p2", listOf("Project"), "Stalled", null, "active", servesId = "a1", openTasks = 0, nextActions = 0, auditMark = "expand", auditReason = "Needs next action"),
            com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry("n1", listOf("Note"), "Old note", "Work", "active", homeId = "a1", archived = true, auditMark = "collapse", auditReason = "Archived should stay hidden"),
        )
        val conn = "api:neo4j+s://test.databases.neo4j.io/" + m.settings.neo4jDatabase
        com.kbhatiya999.jarvis.core.memory.local.Catalogue.save(jarvis.platform, entries, jarvis.platform.nowMillis(), conn)
        val reloaded = com.kbhatiya999.jarvis.core.memory.local.Catalogue.load(jarvis.platform).items
        assertEquals("expand", reloaded.first { it.id == "p2" }.auditMark)
        assertEquals("Needs next action", reloaded.first { it.id == "p2" }.auditReason)
        assertEquals(1, reloaded.first { it.id == "p1" }.nextActions)

        m.catalogue.value = com.kbhatiya999.jarvis.core.memory.local.Catalogue.Saved(entries, jarvis.platform.nowMillis(), conn)
        assertEquals(listOf("p2"), m.auditMarkedItems().map { it.id })
        assertEquals(listOf("p2"), m.stalledProjects().map { it.id })
        assertEquals("expand", m.itemDetail("p2")?.auditMark)
        assertEquals("Needs next action", m.itemDetail("p2")?.auditReason)

        m.handOffPlan("audit")
        val prompt = host.prompts.single().first
        assertTrue("Run a full PARA + GTD audit (audit) on my graph" in prompt && "1 marked for audit" in prompt && "1 stalled projects" in prompt, prompt)
    }
}

class ConnectionModeTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    @Test fun oauthIsTheDefaultAndNeedsTheAddressAndASignIn() {
        val s = Memory(jarvis, FakeGraph(), FakeChat()).settings
        s.connectionMode = ConnectionMode.OAUTH; s.mcpUrl = ""; s.oauthSignedIn = false
        assertFalse(s.neo4jConfigured)
        s.mcpUrl = "https://abc.mcp-instances.neo4j.io"
        assertFalse(s.neo4jConfigured, "an address without a sign-in is not a connection")
        s.oauthSignedIn = true
        assertTrue(s.neo4jConfigured); assertEquals(MemoryState.UNTESTED, s.memoryState)
        // Switching to the password route uses the password fields, not the sign-in.
        s.connectionMode = ConnectionMode.PASSWORD; s.neo4jUrl = ""; s.neo4jPassword = ""
        assertFalse(s.neo4jConfigured)
        s.neo4jUrl = "neo4j+s://x.databases.neo4j.io"; s.neo4jPassword = "pw"
        assertTrue(s.neo4jConfigured)
        s.connectionMode = ConnectionMode.OAUTH
    }

    @Test fun signingOutOrChangingTheAddressForgetsWhatWasChecked() {
        val s = Memory(jarvis, FakeGraph(), FakeChat()).settings
        s.connectionMode = ConnectionMode.OAUTH; s.mcpUrl = "https://abc.mcp-instances.neo4j.io"; s.oauthSignedIn = true
        s.graphConnected = true; s.graphReady = true
        // Re-saving the same URL with a trailing slash or whitespace normalizes without wiping sign-in or checks.
        s.mcpUrl = " https://abc.mcp-instances.neo4j.io/ "
        assertEquals("https://abc.mcp-instances.neo4j.io", s.mcpUrl)
        assertTrue(s.oauthSignedIn && s.graphConnected && s.graphReady)
        s.mcpUrl = "https://other.mcp-instances.neo4j.io"
        assertFalse(s.graphConnected || s.graphReady || s.oauthSignedIn)
        s.graphConnected = true; s.oauthSignedIn = false
        assertFalse(s.graphConnected)
    }
}

class CatalogTest {
    @Test fun geminiIsFreeTierOnly() {
        val gemini = ModelCatalog.defaults.filter { it.provider == Provider.GEMINI }
        assertTrue(gemini.isNotEmpty() && gemini.all { it.tier == Tier.FREE }, "every Gemini model offered must be free of charge")
        // Google lists these as paid-only (pricing page, 2026-11-28): they must never be offered or tried as a fallback.
        for (paidOnly in listOf("carbon", "neon", "argon", "3.1-pro")) {
            assertTrue(gemini.none { paidOnly in it.id }, "$paidOnly is paid-only")
        }
        // The automatic choice and the whole fallback chain for every role stay inside the free list.
        for (role in listOf(Role.LIGHT, Role.HEAVY, Role.ROUTER)) {
            assertTrue(ModelCatalog.options(role, setOf(Provider.GEMINI)).all { it.tier == Tier.FREE }, "$role")
            assertEquals(Tier.FREE, ModelCatalog.first(role, setOf(Provider.GEMINI))?.tier)
        }
    }

    @Test fun aUserAddedNameIsMarkedUnchecked() {
        val own = ModelCatalog.options(Role.LIGHT, setOf(Provider.GEMINI), mapOf(Provider.GEMINI to listOf("gemini-x"))).single { it.id == "gemini-x" }
        assertEquals(Tier.UNKNOWN, own.tier)
    }
}
