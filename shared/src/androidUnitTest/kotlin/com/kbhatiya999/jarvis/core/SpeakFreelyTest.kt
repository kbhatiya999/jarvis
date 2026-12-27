package com.kbhatiya999.jarvis.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core voice tools & speech-hold rules: unfinished turn capture, listen mode, journal privacy/gating, screen requests, and go_quiet. */
class SpeakFreelyTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    private fun voiceCall(name: String, vararg args: Pair<String, String>): JsonObject {
        var out: JsonObject? = null
        jarvis.tools.call(name, JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v) })) { out = it }
        return assertNotNull(out, "the call answered at once")
    }

    private fun JsonObject.text() = ((this["result"] ?: this["error"]) as JsonPrimitive).contentOrNull.orEmpty()
    private fun memoryOn() { jarvis.memory.settings.skillAdded = true; jarvis.memory.settings.quietUntil = 0L }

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

    private class Host(var refuse: String? = null) : ListenModeHost {
        val asked = mutableListOf<ListenMode>()
        override fun set(mode: ListenMode): String? { asked.add(mode); return refuse }
    }

    @Test fun speechHoldAndActivityDetection() {
        val now = 1_000_000L
        assertTrue(SpeechHold.speaking(now, lastVoiceAt = now - 500, lastUserTextAt = 0))
        assertTrue(SpeechHold.speaking(now, lastVoiceAt = 0, lastUserTextAt = now - 3_000))
        assertFalse(SpeechHold.speaking(now, lastVoiceAt = now - 5_000, lastUserTextAt = now - 9_000))
        assertFalse(SpeechHold.speaking(now, 0, 0))
        val d = LiveSession.activityDetection().toString()
        assertTrue("END_SENSITIVITY_LOW" in d && "START_SENSITIVITY_LOW" in d && LiveSession.SILENCE_MS >= 2000)
    }

    @Test fun unfinishedTurnKeptOnceCompletedTurnNotKept() {
        val kept = mutableListOf<String>()
        val s = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = Audio()).also { it.onSpeechKept = { w -> kept.add(w) } }
        s.handle("""{"serverContent":{"inputTranscription":{"text":"first "}}}""")
        s.handle("""{"serverContent":{"inputTranscription":{"text":"second"}}}""")
        s.close(); s.close()
        assertEquals(listOf("first second"), kept)

        val done = mutableListOf<String>()
        val s2 = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = Audio()).also { it.onSpeechKept = { w -> done.add(w) } }
        s2.handle("""{"serverContent":{"inputTranscription":{"text":"call mom"}}}""")
        s2.handle("""{"serverContent":{"turnComplete":true}}""")
        s2.close()
        assertTrue(done.isEmpty())
    }

    @Test fun setListenModeSuccessRefusalAndMissingHost() {
        assertEquals(ListenMode.ACTIVE, ListenMode.parse("on"))
        assertNull(ListenMode.parse("turbo"))
        val host = Host()
        jarvis.listenModeHost = host
        for (m in listOf("hyper", "active", "off")) assertTrue(voiceCall("set_listen_mode", "mode" to m).text().startsWith("Done"), m)
        assertEquals(listOf(ListenMode.HYPER, ListenMode.ACTIVE, ListenMode.OFF), host.asked)

        host.asked.clear()
        assertNotNull(voiceCall("set_listen_mode", "mode" to "turbo")["error"])
        assertTrue(host.asked.isEmpty())
        host.refuse = "The microphone permission is not given."
        assertTrue("Nothing changed" in voiceCall("set_listen_mode", "mode" to "hyper").text())
        jarvis.listenModeHost = null
        assertTrue("cannot change it by voice" in voiceCall("set_listen_mode", "mode" to "active").text())
    }

    @Test fun voiceJournalNeverClaimsSavedOfflineAndDefaultsToPrivate() {
        memoryOn()
        jarvis.memory.settings.graphReady = false
        val tools = jarvis.tools.declarations.toString().lowercase()
        assertTrue(
            "save_journal" in tools &&
                "show_screen" in tools &&
                "private (default)" in tools &&
                "private unless the user explicitly asks for normal" in tools,
        )

        val r = voiceCall("save_journal", "text" to "a long day", "mood" to "tired")
        assertNull(r["result"])
        val error = r.text()
        assertTrue("not saved" in error || "not connected" in error, error)
        assertTrue("visibility" !in error.lowercase())
    }

    @Test fun showScreenValidPageAndUnknownRefused() {
        memoryOn()
        assertTrue(voiceCall("show_screen", "screen" to "week").text().startsWith("Asked the app to open Week"))
        val req = assertNotNull(jarvis.memory.screenRequest.value)
        assertEquals("calendar" to "Week", req.screen to req.page)
        jarvis.memory.screenRequestHandled(req)

        assertNotNull(voiceCall("show_screen", "screen" to "the moon")["error"])
        assertNull(jarvis.memory.screenRequest.value)
    }

    @Test fun goQuietSetsTimeAndRejectsBadOrPastTime() {
        memoryOn()
        assertTrue("go_quiet" in jarvis.tools.declarations.toString())
        val ok = voiceCall("go_quiet", "until" to "2099-01-01T10:00", "reason" to "focus")
        assertTrue(ok.text().startsWith("Quiet until "))
        assertEquals(jarvis.agent.clock.parseLocal("2099-01-01T10:00"), jarvis.memory.settings.quietUntil)
        jarvis.memory.clearQuiet()

        for (bad in listOf("", "later", "5pm", "1990-01-01T10:00")) {
            assertNotNull(voiceCall("go_quiet", "until" to bad, "reason" to "x")["error"], bad)
            assertEquals(0L, jarvis.memory.settings.quietUntil, bad)
        }
    }
}
