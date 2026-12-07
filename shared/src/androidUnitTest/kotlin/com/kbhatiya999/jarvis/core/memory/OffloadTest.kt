package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.LlmException

/**
 * Offload first: requests go to Gemini by default, wait together in one tray and leave as one bundle; small talk stays on the phone; "you handle it yourself" runs the request
 * here for a while; Jarvis stays on top of what it handed over.
 */
class OffloadTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val now = "Sat 09:40 (Asia/Kolkata)"

    private fun memory(chat: FakeChat, host: FakeHost? = FakeHost()): Pair<Memory, FakeHost?> {
        val m = Memory(jarvis, FakeGraph(), chat).also { it.settings.inboxWall = false }
        m.handOffHost = host
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            powerful = false; skillAdded = false; offloadFirst = true
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            clearWaiting(); clearPendingHandOffs(); clearHandedOverReady(); setDeferred(emptyList()); geminiQuotaUntil = 0L
            handoverBatchSize = Offload.BATCH_100; lastSplitNotice = null
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
        }
        jarvis.saveApiKey("gemini-test-key")
        return m to host
    }

    /** The edit lane's one request ends in "this needs the deep side": the request goes to the Gemini tray. */
    private fun deep() = call("offload", "reason" to "needs the deep side")

    private fun cards() = jarvis.conversation.messages.value.filter { it.isHandOff }.map { it.text }
    private fun captions() = jarvis.conversation.messages.value.filter { it.isRoute }.map { it.text }

    // ---- the pure parts

    @Test fun onlyAWakeOrASwitchedOffOrAHostlessPhoneKeepsARequestOutOfTheEditLane() {
        for (s in listOf(Source.TEXT, Source.VOICE, Source.NOTIFICATION, Source.SYNC)) assertTrue(Offload.applies(true, s, true), "$s")
        assertFalse(Offload.applies(true, Source.WAKE, true), "a wake: nobody is there to paste, and looking around is the phone's job")
        assertFalse(Offload.applies(false, Source.TEXT, true), "the switch is off")
        assertFalse(Offload.applies(true, Source.TEXT, false), "nothing can open Gemini here")
    }

    private fun item(n: Int, text: String = "request $n", saved: List<String> = emptyList()) = TrayItem("t$n", text, n.toLong(), Source.TEXT, "why $n", saved, "ev$n")

    @Test fun oneItemIsExactlyTheOldPromptAndSeveralAreANumberedList() {
        val one = item(1, "pay rent by Friday")
        assertEquals(HandOff.prompt("pay rent by Friday", now, Source.TEXT, "why 1", emptyList(), "ev1"), HandOff.bundle(listOf(one), now))
        assertEquals("", HandOff.bundle(emptyList(), now))
        val b = HandOff.bundle(listOf(item(1), item(2, saved = listOf("a task"))), now)
        assertTrue(b.startsWith("@jarvis sync my Jarvis Memory (Neo4j)"), b)
        assertTrue("\n1. request 1\n" in b && "\n2. request 2\n" in b && "capture=ev2" in b && "src=text" in b && "why=why 2" in b && "saved=a task" in b, b)
        assertTrue(b.trimEnd().endsWith("(context: now=$now, source=bundle, items=2)"), b)
        assertEquals(1, b.split("@jarvis").size - 1, "one tag for all of them")
    }

    @Test fun aBundleIsCappedAndTheRestWaitForTheNextCopy() {
        val many = (1..110).map { item(it) }
        assertEquals(Offload.BUNDLE_MAX_ITEMS, HandOff.bundled(many, now).size)
        assertEquals((1..Offload.BUNDLE_MAX_ITEMS).map { "t$it" }, HandOff.bundled(many, now).map { it.id }, "the oldest first")
        val long = (1..5).map { item(it, "x".repeat(25_000)) }
        val taken = HandOff.bundled(long, now)
        assertTrue(taken.size in 1..3 && HandOff.bundle(taken, now).length <= Offload.BUNDLE_MAX_CHARS + 600, "${taken.size} ${HandOff.bundle(taken, now).length}")
        assertEquals(1, HandOff.bundled(listOf(item(1, "y".repeat(90_000))), now).size, "one huge request still goes, alone")
    }

    @Test fun oneHundredCompactItemsFitUnderLimitAndSplitNoticeReportsExactCounts() = runBlocking<Unit> {
        val many = (1..100).map { item(it, "follow up on project item $it and review notes") }
        val taken = HandOff.bundled(many, now)
        assertEquals(100, taken.size)
        val prompt = HandOff.bundle(taken, now)
        assertTrue(prompt.length < Offload.BUNDLE_MAX_CHARS, "100 compact items fit comfortably (${prompt.length} chars)")

        val (m, host) = memory(FakeChat())
        repeat(105) { i ->
            m.settings.addWaiting(TrayItem("t$i", "queued item $i", i.toLong(), Source.TEXT, "deep reason $i", emptyList(), "cap-$i"))
        }
        assertEquals(105, m.settings.waiting().size, "MemorySettings retains at least 120 waiting items")
        val note = m.copyWaiting(interactive = true)
        assertEquals(1, host!!.prompts.size)
        assertEquals(5, m.settings.waiting().size)
        assertTrue("Sent 100 of 105 — 5 still queued (queued item 100; queued item 101; queued item 102...)." in note, note)
        assertTrue(captions().any { "Sent 100 of 105 — 5 still queued" in it }, captions().toString())
    }

    @Test fun writeWaitingRetainsMoreThan120ItemsWithZeroSilentEviction() {
        val (m, _) = memory(FakeChat())
        repeat(135) { i ->
            m.settings.addWaiting(item(i + 1, "waiting item ${i + 1}"))
        }
        val stored = m.settings.waiting()
        assertEquals(135, stored.size)
        assertEquals("t1", stored.first().id)
        assertEquals("t135", stored.last().id)
    }

    @Test fun handoverBatchSizeSupports50_100DefaultAndAllWhileEnforcingCharLimit() = runBlocking<Unit> {
        val (m, host) = memory(FakeChat())
        assertEquals(Offload.BATCH_100, m.settings.handoverBatchSize)

        // BATCH_50 sends 50 of 110 and leaves 60
        m.settings.handoverBatchSize = Offload.BATCH_50
        assertEquals(Offload.BATCH_50, m.settings.handoverBatchSize)
        repeat(110) { i -> m.settings.addWaiting(item(i + 1, "compact item $i")) }
        m.copyWaiting(interactive = true)
        assertEquals(60, m.settings.waiting().size)

        // BATCH_100 (default) sends 100 of 110 and leaves 10
        m.settings.clearWaiting()
        m.settings.handoverBatchSize = Offload.BATCH_100
        assertEquals(Offload.BATCH_100, m.settings.handoverBatchSize)
        repeat(110) { i -> m.settings.addWaiting(item(i + 1, "compact item $i")) }
        m.copyWaiting(interactive = true)
        assertEquals(10, m.settings.waiting().size)

        // BATCH_ALL (0) sends all 135 compact items in one go
        m.settings.clearWaiting()
        m.settings.handoverBatchSize = Offload.BATCH_ALL
        assertEquals(Offload.BATCH_ALL, m.settings.handoverBatchSize)
        repeat(135) { i -> m.settings.addWaiting(item(i + 1, "compact item $i")) }
        m.copyWaiting(interactive = true)
        assertTrue(m.settings.waiting().isEmpty())

        // Even under BATCH_ALL (0), a huge bundle still enforces Offload.BUNDLE_MAX_CHARS (80_000) cleanly
        val long = (1..5).map { item(it, "x".repeat(25_000)) }
        val taken = HandOff.bundled(long, now, Offload.maxItemsFor(Offload.BATCH_ALL))
        assertTrue(taken.size in 1..3, "expected 1..3 items under 80k limit, got ${taken.size}")
        assertTrue(HandOff.bundle(taken, now, maxItems = Offload.maxItemsFor(Offload.BATCH_ALL)).length <= Offload.BUNDLE_MAX_CHARS + 600)

        long.forEach { m.settings.addWaiting(it) }
        val beforePrompts = host!!.prompts.size
        m.copyWaiting(interactive = true)
        assertEquals(beforePrompts + 1, host.prompts.size)
        assertTrue(host.prompts.last().first.length <= Offload.BUNDLE_MAX_CHARS + 600)
        assertTrue(m.settings.waiting().isNotEmpty(), "remaining huge items wait in the tray")
        assertTrue(m.settings.lastSplitNotice != null)
    }

    @Test fun copyWaitingPersistsSplitNoticePreservesBasicsPendingHandOffAndClearsWhenDoneOrCleared() = runBlocking<Unit> {
        val (m, _) = memory(FakeChat())
        m.settings.handoverBatchSize = Offload.BATCH_100
        m.settings.addWaiting(TrayItem("b0", Basics.REQUEST, 0L, Source.NOTIFICATION, "basics refresh"))
        repeat(104) { i ->
            m.settings.addWaiting(item(i + 1, "queued item ${i + 1}"))
        }
        val firstNote = m.copyWaiting(interactive = true)
        val expectedSplit = "Sent 100 of 105 — 5 still queued (queued item 100; queued item 101; queued item 102...)."
        assertEquals(expectedSplit, m.settings.lastSplitNotice)
        assertTrue(expectedSplit in firstNote, firstNote)
        val pending = m.settings.pendingHandOffs()
        assertTrue(pending.size in 1..2, "records at most 1-2 batch PendingHandOff entries: $pending")
        assertTrue(pending.any { it.request == Basics.REQUEST }, "preserves Basics.REQUEST alongside 100+ items: $pending")

        // Remaining items finish sending -> clears lastSplitNotice
        m.copyWaiting(interactive = true)
        assertTrue(m.settings.waiting().isEmpty())
        assertNull(m.settings.lastSplitNotice)

        // Clearing the tray while splitNotice is persisted -> also clears lastSplitNotice
        repeat(105) { i -> m.settings.addWaiting(item(i + 1, "queued item ${i + 1}")) }
        m.copyWaiting(interactive = true)
        assertTrue(m.settings.lastSplitNotice != null)
        m.settings.clearWaiting()
        assertNull(m.settings.lastSplitNotice)
    }

    // ---- the whole way through

    @Test fun aRequestWaitsInTheTrayAndTheChatGetsACardWithNothingCopiedYet() = runBlocking<Unit> {
        val (m, host) = memory(FakeChat(deep(), deep()))
        val a = m.ask("what is on today", Source.TEXT)
        assertIs<Answer.HandOffCard>(a)
        assertTrue(a.prompt.startsWith("@jarvis what is on today\n(context: now="), a.prompt)
        assertEquals(listOf("what is on today"), m.settings.waiting().map { it.text })
        assertEquals(a.prompt, cards().last()); assertTrue(host!!.prompts.isEmpty(), "nothing is copied until the tap")
        // keep trying to offload: the next request is on the same card, and one tap sends both
        val b = m.ask("and plan my week", Source.TEXT)
        assertIs<Answer.HandOffCard>(b)
        assertEquals(2, m.settings.waiting().size)
        assertTrue("\n1. what is on today\n" in b.prompt && "\n2. and plan my week\n" in b.prompt, b.prompt)
        assertEquals(b.prompt, cards().last())
    }

    @Test fun theTapSendsEverythingAsOneBundleAndThePhoneRemembersToLookAfterwards() = runBlocking<Unit> {
        val (m, host) = memory(FakeChat(deep(), deep()))
        m.ask("one", Source.TEXT); val last = m.ask("two", Source.TEXT) as Answer.HandOffCard
        val note = m.openGemini(last.prompt)
        assertEquals("Copied (fake).", note)
        assertEquals(1, host!!.prompts.size); assertEquals(last.prompt to true, host.prompts.single())
        assertTrue(m.settings.waiting().isEmpty(), "what was copied no longer waits")
        val pending = m.settings.pendingHandOffs().map { it.request }
        assertEquals(1, pending.size, "one batch pending record per handover: $pending")
        assertTrue("2 requests" in pending.single() && "one" in pending.single(), "it is sent, and Jarvis looks at memory when the person is back: $pending")
        assertTrue(captions().any { it.startsWith("copied for Gemini · 2 requests · carry on there") }, captions().toString())
        // a card whose request already left copies its own prompt again
        m.openGemini(last.prompt)
        assertEquals(2, host.prompts.size)
    }

    @Test fun smallTalkIsAnsweredOnThePhoneInOneRequestAndNeverOffloaded() = runBlocking<Unit> {
        val chat = FakeChat(say("You are welcome."))
        val (m, host) = memory(chat)
        val a = m.ask("thanks, that was great", Source.TEXT)
        assertEquals(Answer.Replied("You are welcome.", false), a)
        assertEquals(1, chat.models.size, "one request, no separate classifier")
        assertTrue(m.settings.waiting().isEmpty() && host!!.prompts.isEmpty())
    }

    @Test fun aRequestForQuietIsNeverOffloadedAndTheModelSetsIt() = runBlocking<Unit> {
        val chat = FakeChat(call("quiet_until", "until" to "2099-01-01T10:00", "reason" to "leave me alone till ten"))
        val (m, host) = memory(chat)
        m.settings.quietUntil = 0L
        val a = m.ask("leave me alone till ten", Source.TEXT)
        assertIs<Answer.Replied>(a); assertTrue(a.text.startsWith("Quiet until "), a.text)
        assertEquals(1, chat.models.size, "one request")
        assertEquals(jarvis.agent.clock.parseLocal("2099-01-01T10:00"), m.settings.quietUntil)
        assertTrue(m.settings.waiting().isEmpty() && host!!.prompts.isEmpty(), "nothing goes to the Gemini tray")
        m.clearQuiet()
    }



    @Test fun whenNoModelCanReadTheMessageItIsOffloaded() = runBlocking<Unit> {
        val (m, _) = memory(FakeChat(LlmException("down", status = 503, unavailable = true)))
        assertIs<Answer.HandOffCard>(m.ask("what is on today", Source.TEXT))
        val (m2, _) = memory(FakeChat(), host = FakeHost()) // an empty script: the classifier call fails
        assertIs<Answer.HandOffCard>(m2.ask("plan my week", Source.TEXT))
    }

    @Test fun aSpokenRequestIsCopiedAtOnceWithANotificationAndTheRawWordsWereCaptured() = runBlocking<Unit> {
        val (m, host) = memory(FakeChat(deep()))
        val a = m.ask("remind me to call the plumber", Source.VOICE)
        assertIs<Answer.HandedOff>(a)
        // 36/3.1 a spoken request is queued and the Gemini tab is offered: nothing is copied or opened until the tab's button is tapped
        assertTrue(host!!.prompts.isEmpty()); assertEquals(listOf(1), host.tabOffers)
        assertTrue(m.settings.waiting().single().text.startsWith("remind me to call the plumber")); assertTrue(m.settings.pendingHandOffs().isEmpty())
        m.copyWaiting(interactive = true) // what the tab's hand-over ends in: it copies it, interactive
        assertTrue(host.prompts.single().first.startsWith("@jarvis remind me to call the plumber") && host.prompts.single().second)
        assertTrue(m.settings.waiting().isEmpty()); assertEquals(1, m.settings.pendingHandOffs().size)
    }

    @Test fun withTheSwitchOffTheOldRoutingIsBack() = runBlocking<Unit> {
        val chat = FakeChat(say("Nothing today."))
        val (m, host) = memory(chat)
        m.settings.offloadFirst = false
        assertIs<Answer.Replied>(m.ask("jarvis today", Source.TEXT))
        assertEquals(1, chat.models.size); assertTrue(host!!.prompts.isEmpty() && m.settings.waiting().isEmpty())
    }

    @Test fun aRequestCanBeDroppedAndTheOrganiseRequestJoinsTheTray() = runBlocking<Unit> {
        val (m, host) = memory(FakeChat(deep()))
        m.ask("pay rent", Source.TEXT)
        val id = m.settings.waiting().single().id
        m.dropWaiting(id); assertTrue(m.settings.waiting().isEmpty())
        assertTrue(captions().any { it.startsWith("dropped from the Gemini tray") })
        m.ask("plan the week", Source.TEXT) // waits
        val note = m.sortInGemini()
        assertEquals("Copied (fake).", note)
        val sent = host!!.prompts.last().first
        assertTrue("plan the week" in sent && Memory.SORT_REQUEST in sent, "the sort request goes with what waited: $sent")
        assertTrue(m.settings.waiting().isEmpty())
    }

    // ---- 10/4: handing a discussion to Gemini by voice

    @Test fun aSpokenHandOverSavesTheWordsQueuesThemAndOnlyOffersTheNotification() = runBlocking<Unit> {
        val host = FakeHost()
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("row-1")) else qr(emptyList()) }
        val m = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = false }; m.handOffHost = host; m.settings.clearWaiting(); m.settings.graphReady = true
        val note = m.handToGeminiNow("let's talk through my savings plan properly")
        assertTrue(note != null && "Queued" in note, note)
        assertEquals(1, graph.calls.count { it.third && "type = 'said'" in it.first }, "the words were saved as said")
        assertTrue(host.prompts.isEmpty(), "36/3.1 nothing is copied or opened from a talk")
        assertEquals(listOf(1), host.tabOffers, "the Gemini tab is offered")
        assertTrue("savings plan" in m.settings.waiting().single().text, "it waits in the tray")
        assertEquals(0, m.settings.pendingHandOffs().size, "and is remembered as handed over only when the tab hands it over")
    }

    @Test fun aPhoneThatCannotOpenGeminiNeverClaimsAHandOver() = runBlocking<Unit> {
        val m = Memory(jarvis, FakeGraph(), FakeChat()).also { it.settings.inboxWall = false }; m.handOffHost = null
        assertEquals(null, m.handToGeminiNow("anything"))
        var out: kotlinx.serialization.json.JsonObject? = null
        m.handToGeminiFromVoice(" ") { out = it }
        assertTrue(out!!.containsKey("error"), "an empty topic is refused")
    }

    // ---- 10/3: the bar's two buttons choose the target

    @Test fun theWebAndAppButtonsEachCarryTheirTargetAndTheDefaultIsUnchanged() = runBlocking<Unit> {
        val host = FakeHost()
        val m = Memory(jarvis, FakeGraph(), FakeChat()).also { it.settings.inboxWall = false }; m.handOffHost = host; m.settings.clearWaiting()
        m.copyWaiting(interactive = true, target = GeminiTarget.WEB)
        m.copyWaiting(interactive = true, target = GeminiTarget.APP)
        m.openGeminiEmpty()
        assertEquals(listOf(GeminiTarget.WEB, GeminiTarget.APP, GeminiTarget.DEFAULT), host.targets)
        m.settings.addWaiting(TrayItem("t1", "remember to ask about the plan", 1L, Source.TEXT, "deep: x", emptyList(), null))
        m.copyWaiting(interactive = true, target = GeminiTarget.APP)
        assertEquals(GeminiTarget.APP, host.targets.last(), "a bundle goes to the chosen target too")
        assertEquals(1, host.prompts.size)
    }

    @Test fun withNothingWaitingTheBarJustOpensGemini() = runBlocking<Unit> {
        val host = object : HandOffHost {
            var opened = 0
            override fun handOff(prompt: String, interactive: Boolean, target: GeminiTarget) = "copied"
            override fun openGemini(interactive: Boolean, target: GeminiTarget): String { opened++; return "opened" }
        }
        val m = Memory(jarvis, FakeGraph(), FakeChat()).also { it.settings.inboxWall = false }; m.handOffHost = host; m.settings.clearWaiting()
        assertEquals("opened", m.openGeminiEmpty()); assertEquals(1, host.opened)
        assertEquals("This device cannot open Gemini.", object : HandOffHost { override fun handOff(prompt: String, interactive: Boolean, target: GeminiTarget) = "" }.openGemini(true))
        assertNull(Memory(jarvis, FakeGraph(), FakeChat()).also { it.settings.inboxWall = false }.also { it.handOffHost = null }.handOffHost)
    }

    @Test fun whatStillWaitsIsPutInFrontOfThePersonAgainWhenTheAppOpensButNotTwice() = runBlocking<Unit> {
        val (m, _) = memory(FakeChat(deep()))
        m.ask("pay rent", Source.TEXT)
        val cardsBefore = cards().size
        m.remindTray()
        jarvis.conversation.addHandOff("@jarvis something older\n(context: now=x)")
        m.remindTray()
        assertEquals(cardsBefore + 1, cards().size, "36/3.1 opening the app puts nothing in the chat: what waits is on the Gemini tab")
        assertTrue(captions().none { it == "1 still waiting for Gemini" })
        assertEquals(1, m.settings.waiting().size, "and it is still waiting")
    }
}
