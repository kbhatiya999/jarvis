package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.Tools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import dev.freellm.Provider

/** 16/4.2: the whisper channel. The voice asks the mind with `consult_mind` without waiting; the answer comes back as facts with a `scheduling`. */
class WhisperTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    @Test fun consultMindIsNonBlockingAndReplacedAskJarvis() {
        val fns = jarvis.tools.memoryFunctions(enabled = true)
        val consult = fns.single { it["name"]!!.jsonPrimitive.content == Tools.CONSULT_MIND }
        assertEquals("NON_BLOCKING", consult["behavior"]!!.jsonPrimitive.content)
        val params = consult["parameters"]!!.jsonObject["properties"]!!.jsonObject.keys
        assertEquals(setOf("about", "kind"), params)
        assertFalse(fns.any { it["name"]!!.jsonPrimitive.content == "ask_jarvis" }, "ask_jarvis is gone")
        assertEquals(setOf(Tools.CONSULT_MIND, Tools.READ_BACK), fns.filter { "behavior" in it }.map { it["name"]!!.jsonPrimitive.content }.toSet(), "only the mind's calls run without blocking")
        assertTrue("never say something was saved" in consult["description"]!!.jsonPrimitive.content)
    }

    @Test fun aQuestionIsSaidWhenIdleAndANoteIsTakenInSilently() {
        assertEquals(Whisper.When.WHEN_IDLE, Whisper.schedulingFor("question"))
        assertEquals(Whisper.When.SILENT, Whisper.schedulingFor("note"))
        assertEquals(Whisper.When.SILENT, Whisper.schedulingFor(""), "unknown: the voice is not made to speak")
        val q = Whisper.of(Answer.Replied("The gym is at 6 on Mondays.", false), "question", wall = true)
        assertEquals("WHEN_IDLE", q["scheduling"]!!.jsonPrimitive.content)
        val text = q["result"]!!.jsonPrimitive.content
        assertTrue(text.startsWith(Whisper.HEADER) && "The gym is at 6 on Mondays." in text && "never say it is saved" in text, text)
        assertEquals(setOf("result", "scheduling"), q.keys, "a function response: no turnComplete, the mind never ends the voice's turn")
        val n = Whisper.of(Answer.Failed("timeout"), "note", wall = true)
        assertEquals("SILENT", n["scheduling"]!!.jsonPrimitive.content)
        assertTrue("error" in n)
        assertEquals("WHEN_IDLE", Whisper.of(Answer.HandOffCard("p"), "note", wall = true)["scheduling"]!!.jsonPrimitive.content, "a hand-off is always said")
        assertFalse("saved" in Whisper.of(Answer.Replied("ok", false), "note", wall = false)["result"]!!.jsonPrimitive.content, "with the wall off nothing is claimed either way")
    }

    @Test fun theMindIsGivenTheirWordsAndTheEndOfTheTalk() {
        val talk = Talk(0).apply {
            endTurn(1, "I'm thinking of moving the gym", "To when?")
            endTurn(2, "maybe seven, mondays", "")
        }
        val r = Whisper.request("move the gym to seven on Mondays", "note", talk, wall = true)
        assertTrue(r.startsWith("During a voice talk the owner said: \"move the gym to seven on Mondays\"") && "Gemini files it afterwards" in r, r)
        assertTrue("User: maybe seven, mondays" in r && "Jarvis: To when?" in r, r)
        val long = Talk(0).apply { endTurn(1, "x".repeat(Whisper.MAX_CONTEXT_CHARS * 2), "") }
        assertTrue(Whisper.request("q", "question", long, wall = true).length < Whisper.MAX_CONTEXT_CHARS + 200, "only the end of a long talk")
        assertEquals("what is due today", Whisper.request("what is due today", "question", null, wall = true))
    }

    @Test fun behindTheWallTheMindOnlyReadsAndAnswersAsAWhisper() {
        val graph = FakeGraph { s, _, w -> if (w) qr(listOf("id"), listOf("row-1")) else if ("Person {id:'me'}" in s) profileRow() else qr(emptyList()) }
        val chat = FakeChat(say("Gym: Mondays at 6, active. Seven is free."))
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = true }
        m.handOffHost = FakeHost()
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            offloadFirst = false; powerful = false; skillAdded = false
            setKey(Provider.GROQ, ""); setKey(Provider.OPENROUTER, "")
            clearWaiting(); clearPendingHandOffs(); setDeferred(emptyList()); geminiQuotaUntil = 0L; quietUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        val talk = Talk(0).apply { endTurn(1, "when is the gym again", "") }
        var out: JsonObject? = null
        m.consultFromVoice("when is the gym", "question", talk) { out = it }
        val r = assertNotNull(out, "answered")
        assertEquals("WHEN_IDLE", r["scheduling"]!!.jsonPrimitive.content)
        assertTrue("Gym: Mondays at 6" in r["result"]!!.jsonPrimitive.content, r.toString())
        assertTrue(graph.calls.none { it.third }, "nothing written")
        assertEquals(ModelPool.MIND.first(), chat.models.first(), "the pool's mind model")
        assertTrue(chat.seen.first().any { "User: when is the gym again" in it.toString() }, "the talk went with the request")
        var empty: JsonObject? = null
        m.consultFromVoice("  ", "question", talk) { empty = it }
        assertEquals("SILENT", empty!!["scheduling"]!!.jsonPrimitive.content)
    }

}
