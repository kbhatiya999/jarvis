package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.AudioIO
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.LiveSession
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.Tools
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.Transport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import dev.freellm.Provider

/** 16/6.3: the Gemini app as the heavy fallback: a talk's question that needs Gemini goes there with the talk and the mind's notes. */
class TalkHandOffTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    @Test fun thePromptCarriesTheWordsWhyTheCaptureAndTheNotesOnOneLine() {
        val one = TalkHandOff.prompt(listOf(TalkHandOff.Ask("plan my whole release", "needs the deep side")), "cap-1", "Release talk\nOpen: the date\npassword: hunter2", "Monday 18:00")
        assertTrue(one.startsWith("@jarvis plan my whole release\n(context: now=Monday 18:00, source=voice, why handed off: needs the deep side"), one)
        assertTrue("capture=cap-1" in one && "the mind's notes on the talk: Release talk / Open: the date / ${MemoryConvert.REDACTED}" in one, one)
        assertFalse("hunter2" in one, "a secret-shaped line of the notes is withheld")
        assertEquals("plan my whole release", HandOff.requestOf(one))
        val two = TalkHandOff.prompt(listOf(TalkHandOff.Ask("a", "x"), TalkHandOff.Ask("b", "y")), null, null, "now")
        assertTrue(two.startsWith("@jarvis a few things from my talk with Jarvis: 1. a 2. b") && "why handed off: x; y)" in two, two)
        var list = TalkHandOff.add(emptyList(), TalkHandOff.Ask("Plan it", "x"))
        list = TalkHandOff.add(list, TalkHandOff.Ask("plan it.", "y"))
        assertEquals(1, list.size, "once per words")
        assertEquals(20, TalkHandOff.MAX_ASKS)
        repeat(TalkHandOff.MAX_ASKS + 5) { list = TalkHandOff.add(list, TalkHandOff.Ask("q$it", "x")) }
        assertEquals(TalkHandOff.MAX_ASKS, list.size)
    }

    private class Audio : AudioIO {
        override fun startCapture(onChunk: (ByteArray) -> Unit) {}
        override fun stopCapture() {}
        override fun play(pcm: ByteArray) {}
        override fun flush() {}
        override fun remainingMs() = 0L
        override fun shutdown() {}
    }

    private class Quiet : LiveSession.Listener {
        override fun onReady() {}
        override fun onUserText(delta: String) {}
        override fun onJarvisText(delta: String) {}
        override fun onTurnComplete() {}
        override fun onInterrupted() {}
        override fun onClosed(reason: String?) {}
        override fun onEndRequested() {}
    }

    private fun memory(chat: FakeChat, host: FakeHost) = Memory(jarvis, FakeGraph(), chat).also { m ->
        m.handOffHost = host
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            inboxWall = true; changesReadyNotice = true; clearChangesReady(); clearPendingHandOffs(); clearWaiting()
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
            powerful = false; geminiQuotaUntil = 0L
            for (p in ModelPool.PROVIDERS) activeKey(p)?.let { wakeKey(p, it.id) }
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
        }
        jarvis.saveApiKey("gemini-test-key")
    }

    @Test fun whenTheFreeApiIsShortAQuestionIsKeptOnTheTalkAndNothingIsCopiedDuringIt() {
        val host = FakeHost()
        val m = memory(FakeChat(), host)
        // the free API is short: Gemini's key is out of quota and no other provider has one
        val groq = m.settings.key(Provider.GROQ); val openRouter = m.settings.key(Provider.OPENROUTER)
        m.settings.setKey(Provider.GROQ, ""); m.settings.setKey(Provider.OPENROUTER, ""); m.settings.geminiQuotaUntil = Long.MAX_VALUE / 2
        try {
        val talk = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = Audio()).talk
        talk.endTurn(1, "can you plan my whole release", "")
        var out: JsonObject? = null
        m.consultFromVoice("can you plan my whole release", Whisper.QUESTION, talk) { out = it }
        val r = assertNotNull(out)
        assertEquals("WHEN_IDLE", r["scheduling"]!!.jsonPrimitive.content)
        assertTrue("goes to Gemini" in r["result"]!!.jsonPrimitive.content || "go to Gemini" in r["result"]!!.jsonPrimitive.content, r.toString())
        assertEquals(listOf("can you plan my whole release"), talk.forGemini.map { it.words }, "the owner's words, not the framed request")
        assertTrue(host.prompts.isEmpty() && m.settings.waiting().isEmpty(), "nothing copied or put in the tray during the talk")
        } finally {
            m.settings.geminiQuotaUntil = 0L; m.settings.setKey(Provider.GROQ, groq.orEmpty()); m.settings.setKey(Provider.OPENROUTER, openRouter.orEmpty())
        }
    }

    @Test fun whenTheTalkEndsItIsHandedOffWithItsNotesInsteadOfWaitingAsChangesReady() {
        val host = FakeHost()
        val m = memory(FakeChat(), host)
        val t = Talk(0).apply {
            endTurn(1, "plan my whole release, and call the plumber on Friday", "ok"); notes = "Release planning; plumber Friday"; notedChars = 1000
            forGemini = listOf(TalkHandOff.Ask("plan my whole release", "needs the deep side"))
        }
        m.captureTalk(t)
        // 36/3.1 after a talk the app is not in front: the talk waits in the tray and the Gemini tab is offered; the tab's hand-over copies it
        assertTrue(host.prompts.isEmpty(), "nothing is copied or opened by itself")
        assertEquals(listOf(1), host.tabOffers)
        m.copyWaiting(interactive = true) // what the tab's hand-over ends in
        val (prompt, interactive) = host.prompts.single()
        assertTrue(interactive)
        assertTrue(prompt.startsWith("@jarvis plan my whole release") && "capture=" in prompt && "Release planning; plumber Friday" in prompt, prompt)
        assertEquals(emptyList(), m.settings.changesReady(), "it went to Gemini now: not also \"changes ready\"")
        assertTrue(host.ready.isEmpty())
        assertTrue(m.settings.pendingHandOffs().any { it.request == "plan my whole release" })
    }

    @Test fun handToGeminiRejectedUntilConfirmed() = runBlocking<Unit> {
        val host = FakeHost()
        val j = Jarvis.setUp(FakePlatform())
        j.memory.handOffHost = host
        j.memory.settings.apply {
            clearWaiting()
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
        }
        val talk = Talk(0)
        var missingOut: JsonObject? = null
        j.tools.call(Tools.HAND_TO_GEMINI, JsonObject(mapOf("topic" to JsonPrimitive("deep research"))), talk) { missingOut = it }
        assertTrue(missingOut!!["error"]!!.jsonPrimitive.content.contains("ask the user aloud first", ignoreCase = true))

        var falseOut: JsonObject? = null
        j.tools.call(Tools.HAND_TO_GEMINI, JsonObject(mapOf("topic" to JsonPrimitive("deep research"), "confirmed" to JsonPrimitive("false"))), talk) { falseOut = it }
        assertTrue(falseOut!!["error"]!!.jsonPrimitive.content.contains("ask the user aloud first", ignoreCase = true))
        assertTrue(host.prompts.isEmpty())
        assertTrue(host.tabOffers.isEmpty())
        assertTrue(j.memory.settings.waiting().isEmpty())
    }

    @Test fun handToGeminiConfirmedWithAutoLaunchFlushesAndOpensDirectlyWithoutNotification() = runBlocking<Unit> {
        var prepared = 0
        val host = object : HandOffHost {
            val prompts = mutableListOf<Pair<String, Boolean>>()
            val tabOffers = mutableListOf<Int>()
            override fun canAutoLaunch() = true
            override fun prepareForLaunch() { prepared++ }
            override fun handOff(prompt: String, interactive: Boolean, target: GeminiTarget): String {
                prompts += prompt to interactive
                return "Copied (fake)."
            }
            override fun offerTab(waiting: Int): String {
                tabOffers += waiting
                return "Queued (fake)."
            }
        }
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("pc-1")) else qr(emptyList()) }
        val m = Memory(jarvis, graph, FakeChat()).also {
            it.handOffHost = host
            it.scope = CoroutineScope(Dispatchers.Unconfined)
            it.settings.apply {
                inboxWall = true; clearChangesReady(); clearPendingHandOffs(); clearWaiting()
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
            }
        }
        m.changes.add(PhoneChange("c1", 100L, ChangeKind.ACK_STEP, ChangeTarget("w1", "planned", "Device"), emptyMap(), "w1", "today", transport = Transport.PHONE_CHANGE))
        val t = Talk(0).apply {
            notes = "User wants a thorough comparison of heat pumps"
            forGemini = listOf(TalkHandOff.Ask("heat pumps", "needs deep research"))
        }
        var hookFired = 0
        m.onPrepareGeminiLaunch = { hookFired++ }

        var out: JsonObject? = null
        m.handToGeminiFromVoice("deep research on heat pumps", t, confirmed = true) { out = it }
        val res = out!!["result"]!!.jsonPrimitive.content
        assertTrue("Opened Gemini" in res && "end_conversation" in res, res)
        assertTrue(m.changes.unsent().isEmpty(), "PhoneChanges were flushed before launch")
        assertTrue(graph.calls.any { it.third && "PhoneChange" in it.first }, "flush wrote PhoneChange to graph")
        assertEquals(1, hookFired, "onPrepareGeminiLaunch ran before auto-launch")
        assertEquals(1, prepared, "host.prepareForLaunch ran before auto-launch")
        assertEquals(1, host.prompts.size)
        assertTrue(host.prompts.single().second, "launched interactively")
        assertTrue("deep research on heat pumps" in host.prompts.single().first)
        assertTrue("User wants a thorough comparison of heat pumps" in host.prompts.single().first)
        assertTrue(host.tabOffers.isEmpty(), "zero notifications posted on auto-launch")
        assertTrue(t.forGemini.isEmpty(), "cleared talk.forGemini so talk end does not duplicate notification")
    }

    @Test fun handToGeminiConfirmedWhenLockedOrBlockedFallsBackToOfferTab() = runBlocking<Unit> {
        val host = FakeHost() // default canAutoLaunch() == false
        val m = memory(FakeChat(), host)
        val t = Talk(0).apply { notes = "Drafting weekly plan" }
        var out: JsonObject? = null
        m.handToGeminiFromVoice("deep research on heat pumps", t, confirmed = true) { out = it }
        val res = out!!["result"]!!.jsonPrimitive.content
        assertTrue("notification" in res && "end_conversation" in res, res)
        assertTrue(host.prompts.isEmpty(), "did not launch Gemini directly")
        assertEquals(listOf(1), host.tabOffers, "fell back to offerTab notification")
        assertEquals(1, m.settings.waiting().size, "item stays queued in tray")
    }
}
