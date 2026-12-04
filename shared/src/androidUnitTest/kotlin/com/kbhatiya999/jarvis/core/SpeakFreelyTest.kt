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

/**
 * 15/2 and 15/3: a talk that waits for the person to finish, the words of a cut talk kept, and the listening mode and the Gemini target changed by voice.
 */
class SpeakFreelyTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    private fun voiceCall(name: String, vararg args: Pair<String, String>): JsonObject {
        var out: JsonObject? = null
        jarvis.tools.call(name, JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v) })) { out = it }
        return assertNotNull(out, "the call answered at once")
    }

    private fun JsonObject.text() = ((this["result"] ?: this["error"]) as JsonPrimitive).contentOrNull.orEmpty()

    // ---- 15/2.1 nothing ends a talk while the person speaks

    @Test fun aTalkStaysOpenWhileTheMicHearsSpeechOrTheTranscriptGrows() {
        val now = 1_000_000L
        assertTrue(SpeechHold.speaking(now, lastVoiceAt = now - 500, lastUserTextAt = 0))
        assertTrue(SpeechHold.speaking(now, lastVoiceAt = 0, lastUserTextAt = now - 3_000), "the transcript lags the voice")
        assertFalse(SpeechHold.speaking(now, lastVoiceAt = now - 5_000, lastUserTextAt = now - 9_000))
        assertFalse(SpeechHold.speaking(now, 0, 0), "never heard is not speaking")
    }

    @Test fun aTimerMayEndATalkOnlyWhenNobodyIsSpeakingOrItRanPastTheCeiling() {
        val start = 1_000_000L
        val now = start + 5 * 60_000
        assertFalse(SpeechHold.mayEnd(now, lastVoiceAt = now - 200, lastUserTextAt = now - 200, talkStartedAt = start), "still speaking after five minutes: the cap waits")
        assertTrue(SpeechHold.mayEnd(now, lastVoiceAt = now - 9_000, lastUserTextAt = now - 9_000, talkStartedAt = start))
        val late = start + SpeechHold.CEILING_MS + 1
        assertTrue(SpeechHold.mayEnd(late, lastVoiceAt = late - 200, lastUserTextAt = late - 200, talkStartedAt = start), "a noisy room cannot hold a talk open for ever")
    }

    // ---- 15/2.2 a longer pause is not the end of a turn

    @Test fun theLiveSessionWaitsForARealSilenceBeforeCallingATurnOver() {
        val d = LiveSession.activityDetection().toString()
        assertTrue("END_SENSITIVITY_LOW" in d && "START_SENSITIVITY_LOW" in d, d)
        assertTrue(LiveSession.SILENCE_MS >= 2000, "it was 900 ms: a breath in a long speech ended the turn")
        assertTrue("\"silenceDurationMs\":${LiveSession.SILENCE_MS}" in d, d)
    }

    // ---- 15/2.3 words said are kept when a talk is cut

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

    private fun session(kept: MutableList<String>) = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = Audio()).also { it.onSpeechKept = { w -> kept.add(w) } }

    private fun said(s: LiveSession, text: String) = s.handle("""{"serverContent":{"inputTranscription":{"text":"$text"}}}""")

    @Test fun whatWasSaidInATurnThatNeverCompletedIsKeptOnceWhenTheSessionCloses() {
        val kept = mutableListOf<String>()
        val s = session(kept)
        said(s, "first I said this ")
        said(s, "and then a lot more")
        assertTrue(s.lastUserTextAt > 0, "the transcript time is tracked for the talk's timers")
        s.close()
        assertEquals(listOf("first I said this and then a lot more"), kept)
        s.close()
        assertEquals(1, kept.size, "kept once")
    }

    @Test fun aTurnThatCompletedHasNothingLeftToKeep() {
        val kept = mutableListOf<String>()
        val s = session(kept)
        said(s, "remind me to call mom")
        s.handle("""{"serverContent":{"turnComplete":true}}""")
        s.close()
        assertTrue(kept.isEmpty(), "a completed turn was handled by the turn itself")
    }

    @Test fun aSessionWithNoSpeechKeepsNothing() {
        val kept = mutableListOf<String>()
        session(kept).close()
        assertTrue(kept.isEmpty())
    }

    // ---- 15/3.1 off, active or hyper by voice

    private class Host(var refuse: String? = null) : ListenModeHost {
        val asked = mutableListOf<ListenMode>()
        override fun set(mode: ListenMode): String? { asked.add(mode); return refuse }
    }

    @Test fun modesAreReadFromTheWordsTheVoiceModelUses() {
        assertEquals(ListenMode.OFF, ListenMode.parse("Off"))
        assertEquals(ListenMode.ACTIVE, ListenMode.parse(" active "))
        assertEquals(ListenMode.ACTIVE, ListenMode.parse("on"))
        assertEquals(ListenMode.HYPER, ListenMode.parse("HYPER"))
        assertNull(ListenMode.parse("turbo"))
        assertNull(ListenMode.parse(""))
    }

    @Test fun theModeAndTargetToolsAreOfferedWithoutMemoryAndTheirDescriptionsKeepThemApart() {
        jarvis.memory.settings.skillAdded = false
        val tools = jarvis.tools.declarations.toString()
        assertTrue("set_listen_mode" in tools && "set_gemini_target" in tools, "they have nothing to do with memory")
        assertTrue("it does not open Gemini or hand anything over" in tools, "not the same as hand_to_gemini")
    }

    @Test fun setListenModeAsksThePhoneAndOnlyClaimsWhatItDid() {
        val host = Host()
        jarvis.listenModeHost = host
        for (m in listOf("hyper", "active", "off")) assertTrue(voiceCall("set_listen_mode", "mode" to m).text().startsWith("Done"), m)
        assertEquals(listOf(ListenMode.HYPER, ListenMode.ACTIVE, ListenMode.OFF), host.asked)
        assertTrue("once this talk ends" in voiceCall("set_listen_mode", "mode" to "off").text(), "off waits for the goodbye")
    }

    @Test fun anUnknownModeTheMissingPhoneSupportOrARefusalChangesNothingAndSaysSo() {
        val host = Host()
        jarvis.listenModeHost = host
        val bad = voiceCall("set_listen_mode", "mode" to "turbo")
        assertNotNull(bad["error"]); assertTrue(host.asked.isEmpty())
        host.refuse = "The microphone permission is not given."
        val no = voiceCall("set_listen_mode", "mode" to "hyper")
        assertTrue("microphone permission" in no.text() && "Nothing changed" in no.text(), no.toString())
        jarvis.listenModeHost = null
        assertTrue("cannot change it by voice" in voiceCall("set_listen_mode", "mode" to "active").text())
    }

    // ---- 15/3.2 the Gemini app or the Gemini web by voice

    @Test fun theGeminiTargetFollowsTheWordsAndMatchesTheButtonsSetting() {
        val s = jarvis.memory.settings
        assertTrue(voiceCall("set_gemini_target", "target" to "app").text().startsWith("Done"))
        assertFalse(s.handOffInBrowser, "the app")
        assertTrue(voiceCall("set_gemini_target", "target" to "Gemini web").text().startsWith("Done"))
        assertTrue(s.handOffInBrowser, "the web")
        voiceCall("set_gemini_target", "target" to "gemini app"); assertFalse(s.handOffInBrowser)
        voiceCall("set_gemini_target", "target" to "gemini.google.com"); assertTrue(s.handOffInBrowser)
    }

    @Test fun anUnknownGeminiTargetChangesNothing() {
        val s = jarvis.memory.settings
        s.handOffInBrowser = true
        val r = voiceCall("set_gemini_target", "target" to "the moon")
        assertNotNull(r["error"]); assertTrue("Nothing changed" in r.text())
        assertTrue(s.handOffInBrowser)
    }
}
