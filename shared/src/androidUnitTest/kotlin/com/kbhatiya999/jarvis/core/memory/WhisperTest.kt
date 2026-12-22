package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.Tools
import dev.freellm.Provider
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

/** Core whisper-channel non-blocking contract, scheduling policy, and read-only mind execution (wall ON). */
class WhisperTest {
    @Test fun consultMindIsNonBlockingAndNeverClaimsSaved() {
        val jarvis = Jarvis.fresh(FakePlatform())
        val fns = jarvis.tools.memoryFunctions(enabled = true)
        val consult = fns.single { it["name"]!!.jsonPrimitive.content == Tools.CONSULT_MIND }
        assertEquals("NON_BLOCKING", consult["behavior"]!!.jsonPrimitive.content)
        assertEquals(setOf("about", "kind"), consult["parameters"]!!.jsonObject["properties"]!!.jsonObject.keys)
        assertFalse(fns.any { it["name"]!!.jsonPrimitive.content == "ask_jarvis" })
        assertTrue("never say something was saved" in consult["description"]!!.jsonPrimitive.content)
    }

    @Test fun aQuestionIsSaidWhenIdleAndANoteIsTakenInSilently() {
        assertEquals(Whisper.When.WHEN_IDLE, Whisper.schedulingFor("question"))
        assertEquals(Whisper.When.SILENT, Whisper.schedulingFor("note"))
        assertEquals(Whisper.When.SILENT, Whisper.schedulingFor(""))
        val q = Whisper.of(Answer.Replied("The gym is at 6 on Mondays.", false), "question", wall = true)
        assertEquals("WHEN_IDLE", q["scheduling"]!!.jsonPrimitive.content)
        assertTrue("never say it is saved" in q["result"]!!.jsonPrimitive.content)
        assertEquals(setOf("result", "scheduling"), q.keys)
        val n = Whisper.of(Answer.Failed("timeout"), "note", wall = true)
        assertEquals("SILENT", n["scheduling"]!!.jsonPrimitive.content)
        assertEquals("WHEN_IDLE", Whisper.of(Answer.HandOffCard("p"), "note", wall = true)["scheduling"]!!.jsonPrimitive.content)
    }

    @Test fun behindTheWallTheMindOnlyReadsAndAnswersAsAWhisper() {
        val jarvis = Jarvis.fresh(FakePlatform())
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
        val r = assertNotNull(out)
        assertEquals("WHEN_IDLE", r["scheduling"]!!.jsonPrimitive.content)
        assertTrue("Gym: Mondays at 6" in r["result"]!!.jsonPrimitive.content)
        assertTrue(graph.calls.none { it.third })
        assertEquals(ModelPool.MIND.first(), chat.models.first())
        var empty: JsonObject? = null
        m.consultFromVoice("  ", "question", talk) { empty = it }
        assertEquals("SILENT", empty!!["scheduling"]!!.jsonPrimitive.content)
    }
}
