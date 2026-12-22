package com.kbhatiya999.jarvis.core.memory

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
import dev.freellm.Provider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Core voice hand-off safety: secret redaction, confirmation gate, deferred queueing, and flush-before-launch (wall ON). */
class TalkHandOffTest {
    @Test fun thePromptRedactsSecretsDeduplicatesAndCaps() {
        val one = TalkHandOff.prompt(listOf(TalkHandOff.Ask("plan my whole release", "needs the deep side")), "cap-1", "Release talk\npassword: hunter2", "Monday 18:00")
        assertTrue("capture=cap-1" in one && MemoryConvert.REDACTED in one)
        assertFalse("hunter2" in one)
        assertEquals("plan my whole release", HandOff.requestOf(one))
        var list = TalkHandOff.add(emptyList(), TalkHandOff.Ask("Plan it", "x"))
        list = TalkHandOff.add(list, TalkHandOff.Ask("plan it.", "y"))
        assertEquals(1, list.size)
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

    private fun memory(host: FakeHost, graph: FakeGraph = FakeGraph()): Pair<Jarvis, Memory> {
        val jarvis = Jarvis.fresh(FakePlatform())
        val m = Memory(jarvis, graph, FakeChat()).also { m ->
            m.handOffHost = host
            m.scope = CoroutineScope(Dispatchers.Unconfined)
            m.settings.apply {
                inboxWall = true; changesReadyNotice = true; clearChangesReady(); clearPendingHandOffs(); clearWaiting()
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
                powerful = false; geminiQuotaUntil = 0L
            }
            jarvis.saveApiKey("gemini-test-key")
        }
        return jarvis to m
    }

    @Test fun whenFreeApiIsShortQuestionWaitsOnTalkWithoutCopying() {
        val host = FakeHost()
        val (jarvis, m) = memory(host)
        m.settings.setKey(Provider.GROQ, ""); m.settings.setKey(Provider.OPENROUTER, ""); m.settings.geminiQuotaUntil = Long.MAX_VALUE / 2
        val talk = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = Audio()).talk
        talk.endTurn(1, "can you plan my whole release", "")
        var out: JsonObject? = null
        m.consultFromVoice("can you plan my whole release", Whisper.QUESTION, talk) { out = it }
        val r = assertNotNull(out)
        assertEquals("WHEN_IDLE", r["scheduling"]!!.jsonPrimitive.content)
        assertEquals(listOf("can you plan my whole release"), talk.forGemini.map { it.words })
        assertTrue(host.prompts.isEmpty() && m.settings.waiting().isEmpty())
    }

    @Test fun talkEndHandsOffWithNotesInsteadOfChangesReady() {
        val host = FakeHost()
        val (_, m) = memory(host)
        val t = Talk(0).apply {
            endTurn(1, "plan my whole release, and call the plumber on Friday", "ok")
            notes = "Release planning; plumber Friday"; notedChars = 1000
            forGemini = listOf(TalkHandOff.Ask("plan my whole release", "needs the deep side"))
        }
        m.captureTalk(t)
        assertTrue(host.prompts.isEmpty())
        assertEquals(listOf(1), host.tabOffers)
        m.copyWaiting(interactive = true)
        val (prompt, interactive) = host.prompts.single()
        assertTrue(interactive && prompt.startsWith("@jarvis plan my whole release") && "capture=" in prompt && "Release planning; plumber Friday" in prompt)
        assertEquals(emptyList(), m.settings.changesReady())
    }

    @Test fun handToGeminiRejectedUntilConfirmed() = runBlocking<Unit> {
        val host = FakeHost()
        val (jarvis, m) = memory(host)
        val talk = Talk(0)
        var missingOut: JsonObject? = null
        jarvis.tools.call(Tools.HAND_TO_GEMINI, JsonObject(mapOf("topic" to JsonPrimitive("deep research"))), talk) { missingOut = it }
        assertTrue(missingOut!!["error"]!!.jsonPrimitive.content.contains("ask the user aloud first", ignoreCase = true))
        assertTrue(host.prompts.isEmpty() && host.tabOffers.isEmpty() && m.settings.waiting().isEmpty())
    }

    @Test fun handToGeminiConfirmedWithAutoLaunchFlushesChangesFirst() = runBlocking<Unit> {
        var prepared = 0
        val host = object : HandOffHost {
            val prompts = mutableListOf<Pair<String, Boolean>>()
            val tabOffers = mutableListOf<Int>()
            override fun canAutoLaunch() = true
            override fun prepareForLaunch() { prepared++ }
            override fun handOff(prompt: String, interactive: Boolean, target: GeminiTarget): String { prompts += prompt to interactive; return "Copied (fake)." }
            override fun offerTab(waiting: Int): String { tabOffers += waiting; return "Queued (fake)." }
        }
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("pc-1")) else qr(emptyList()) }
        val m = Memory(Jarvis.fresh(FakePlatform()), graph, FakeChat()).also {
            it.handOffHost = host
            it.scope = CoroutineScope(Dispatchers.Unconfined)
            it.settings.apply {
                inboxWall = true; clearChangesReady(); clearPendingHandOffs(); clearWaiting()
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
            }
        }
        m.changes.add(PhoneChange("c1", 100L, ChangeKind.ACK_STEP, ChangeTarget("w1", "planned", "Device"), emptyMap(), "w1", "today", transport = Transport.PHONE_CHANGE))
        val t = Talk(0).apply { notes = "Comparison of heat pumps"; forGemini = listOf(TalkHandOff.Ask("heat pumps", "needs deep research")) }
        var hookFired = 0
        m.onPrepareGeminiLaunch = { hookFired++ }
        var out: JsonObject? = null
        m.handToGeminiFromVoice("deep research on heat pumps", t, confirmed = true) { out = it }
        assertTrue("Opened Gemini" in out!!["result"]!!.jsonPrimitive.content)
        assertTrue(m.changes.unsent().isEmpty())
        assertTrue(graph.calls.any { it.third && "PhoneChange" in it.first })
        assertEquals(1, hookFired); assertEquals(1, prepared)
        assertEquals(1, host.prompts.size); assertTrue(host.tabOffers.isEmpty()); assertTrue(t.forGemini.isEmpty())
    }
}
