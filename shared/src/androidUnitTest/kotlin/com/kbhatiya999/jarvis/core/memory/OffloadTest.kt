package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.conversation
import dev.freellm.LlmException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core offload-first routing, bundle capping, zero-eviction tray, split notice persistence, and fallback (wall ON). */
class OffloadTest {
    private val now = "Sat 09:40 (Asia/Kolkata)"

    private fun memory(chat: FakeChat = FakeChat(), host: FakeHost? = FakeHost()): Triple<Jarvis, Memory, FakeHost?> {
        val jarvis = Jarvis.fresh(FakePlatform())
        val m = Memory(jarvis, FakeGraph(), chat).also { it.settings.inboxWall = true }
        m.handOffHost = host
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            powerful = false; skillAdded = false; offloadFirst = true
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            clearWaiting(); clearPendingHandOffs(); clearHandedOverReady(); setDeferred(emptyList()); geminiQuotaUntil = 0L
            handoverBatchSize = Offload.BATCH_100; lastSplitNotice = null
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
        }
        jarvis.saveApiKey("gemini-test-key")
        return Triple(jarvis, m, host)
    }

    private fun deep() = call("offload", "reason" to "needs the deep side")
    private fun item(n: Int, text: String = "request $n", saved: List<String> = emptyList()) = TrayItem("t$n", text, n.toLong(), Source.TEXT, "why $n", saved, "ev$n")

    @Test fun offloadAppliesExceptWakeSwitchedOffOrNoHost() {
        for (s in listOf(Source.TEXT, Source.VOICE, Source.NOTIFICATION, Source.SYNC)) assertTrue(Offload.applies(true, s, true), "$s")
        assertFalse(Offload.applies(true, Source.WAKE, true))
        assertFalse(Offload.applies(false, Source.TEXT, true))
        assertFalse(Offload.applies(true, Source.TEXT, false))
    }

    @Test fun oneItemAndMultiItemBundleFormatAndCaps() {
        val one = item(1, "pay rent by Friday")
        assertEquals(HandOff.prompt("pay rent by Friday", now, Source.TEXT, "why 1", emptyList(), "ev1"), HandOff.bundle(listOf(one), now))
        val b = HandOff.bundle(listOf(item(1), item(2, saved = listOf("a task"))), now)
        assertTrue(b.startsWith("@jarvis sync my Jarvis Memory (Neo4j)"))
        assertTrue("\n1. request 1\n" in b && "\n2. request 2\n" in b && "capture=ev2" in b && "saved=a task" in b)
        assertEquals(1, b.split("@jarvis").size - 1)

        val many = (1..110).map { item(it) }
        assertEquals((1..Offload.BUNDLE_MAX_ITEMS).map { "t$it" }, HandOff.bundled(many, now).map { it.id })
        val long = (1..5).map { item(it, "x".repeat(25_000)) }
        val taken = HandOff.bundled(long, now)
        assertTrue(taken.size in 1..3 && HandOff.bundle(taken, now).length <= Offload.BUNDLE_MAX_CHARS + 600)
        assertEquals(1, HandOff.bundled(listOf(item(1, "y".repeat(90_000))), now).size)
    }

    @Test fun writeWaitingRetainsMoreThan120ItemsWithZeroSilentEviction() {
        val (_, m, _) = memory()
        repeat(135) { i -> m.settings.addWaiting(item(i + 1, "waiting item ${i + 1}")) }
        val stored = m.settings.waiting()
        assertEquals(135, stored.size)
        assertEquals("t1", stored.first().id)
        assertEquals("t135", stored.last().id)
    }

    @Test fun copyWaitingPersistsSplitNoticePreservesBasicsAndClearsWhenDoneOrCleared() = runBlocking<Unit> {
        val (_, m, _) = memory()
        m.settings.handoverBatchSize = Offload.BATCH_100
        m.settings.addWaiting(TrayItem("b0", Basics.REQUEST, 0L, Source.NOTIFICATION, "basics refresh"))
        repeat(104) { i -> m.settings.addWaiting(item(i + 1, "queued item ${i + 1}")) }
        val firstNote = m.copyWaiting(interactive = true)
        val expectedSplit = "Sent 100 of 105 — 5 still queued (queued item 100; queued item 101; queued item 102...)."
        assertEquals(expectedSplit, m.settings.lastSplitNotice)
        assertTrue(expectedSplit in firstNote)
        val pending = m.settings.pendingHandOffs()
        assertTrue(pending.any { it.request == Basics.REQUEST })

        m.copyWaiting(interactive = true)
        assertTrue(m.settings.waiting().isEmpty())
        assertNull(m.settings.lastSplitNotice)

        repeat(105) { i -> m.settings.addWaiting(item(i + 1, "queued item ${i + 1}")) }
        m.copyWaiting(interactive = true)
        assertTrue(m.settings.lastSplitNotice != null)
        m.settings.clearWaiting()
        assertNull(m.settings.lastSplitNotice)
    }

    @Test fun requestsWaitInTrayAndTapSendsOneBundleRememberingPendingHandOff() = runBlocking<Unit> {
        val (jarvis, m, host) = memory(FakeChat(deep(), deep()))
        val a = m.ask("what is on today", Source.TEXT) as Answer.HandOffCard
        val b = m.ask("and plan my week", Source.TEXT) as Answer.HandOffCard
        assertEquals(2, m.settings.waiting().size)
        assertTrue(host!!.prompts.isEmpty())
        assertTrue("\n1. what is on today\n" in b.prompt && "\n2. and plan my week\n" in b.prompt)
        assertEquals(b.prompt, jarvis.conversation.messages.value.last { it.isHandOff }.text)
        assertEquals("Copied (fake).", m.openGemini(b.prompt))
        assertEquals(1, host.prompts.size)
        assertTrue(m.settings.waiting().isEmpty())
        assertTrue(m.settings.pendingHandOffs().single().request.contains("2 requests"))
        assertTrue(a.prompt.isNotEmpty())
    }

    @Test fun whenNoModelCanReadTheMessageItIsOffloaded() = runBlocking<Unit> {
        val (_, m, _) = memory(FakeChat(LlmException("down", status = 503, unavailable = true)))
        assertIs<Answer.HandOffCard>(m.ask("what is on today", Source.TEXT))
        val (_, m2, _) = memory(FakeChat())
        assertIs<Answer.HandOffCard>(m2.ask("plan my week", Source.TEXT))
    }

    @Test fun aSpokenRequestQueuesAndOffersTabWithoutAutoOpening() = runBlocking<Unit> {
        val (_, m, host) = memory(FakeChat(deep()))
        assertIs<Answer.HandedOff>(m.ask("remind me to call the plumber", Source.VOICE))
        assertTrue(host!!.prompts.isEmpty())
        assertEquals(listOf(1), host.tabOffers)
        assertTrue(m.settings.waiting().single().text.startsWith("remind me to call the plumber"))
        m.copyWaiting(interactive = true)
        assertTrue(host.prompts.single().first.startsWith("@jarvis remind me to call the plumber") && host.prompts.single().second)
        assertTrue(m.settings.waiting().isEmpty())
        assertEquals(1, m.settings.pendingHandOffs().size)
    }

    @Test fun aSpokenHandOverBehindWallQueuesAndOffersTab() = runBlocking<Unit> {
        val host = FakeHost()
        val (_, m, _) = memory(host = host)
        val note = m.handToGeminiNow("let's talk through my savings plan properly")
        assertTrue(note != null && "Queued" in note, note)
        assertTrue(host.prompts.isEmpty())
        assertEquals(listOf(1), host.tabOffers)
        assertTrue("savings plan" in m.settings.waiting().single().text)
        assertEquals(0, m.settings.pendingHandOffs().size)
    }
}
