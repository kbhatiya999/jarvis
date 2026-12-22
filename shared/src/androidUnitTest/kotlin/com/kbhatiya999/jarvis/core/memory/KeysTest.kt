package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.ChatReply
import dev.freellm.LlmException
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.ToolCall
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Core key health tracking, tool-call signature preservation, quota-safe testing, and early stop on rejected key (wall ON). */
class KeysTest {
    private fun memory(chat: ChatClient, graph: FakeGraph = FakeGraph()): Pair<Jarvis, Memory> {
        val jarvis = Jarvis.fresh(FakePlatform())
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = true }
        m.settings.offloadFirst = false; m.settings.clearWaiting()
        m.handOffHost = FakeHost()
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            powerful = false; skillAdded = false
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            setDeferred(emptyList()); clearPendingHandOffs(); geminiQuotaUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        return jarvis to m
    }

    @Test fun aRejectedKeyIsHeldAgainstItAndNoOtherModelOfThatProviderIsTried() = runBlocking {
        val chat = FakeChat(LlmException("Gemini gemini-3.8-flash: API key not valid", status = 400, keyRejected = true), say("never asked"))
        val (_, m) = memory(chat)
        val key = m.settings.activeKey(Provider.GEMINI)!!
        val a = m.ask("jarvis today", Source.TEXT)
        assertIs<Answer.Failed>(a)
        assertEquals(1, chat.models.size)
        assertTrue("the key was rejected" in a.message && "\"${key.label}\"" in a.message, a.message)
        val h = m.settings.keyHealth(Provider.GEMINI, key.id)!!
        assertFalse(h.ok); assertEquals("the key was rejected (HTTP 400)", h.note)
    }

    @Test fun anAnswerMarksTheKeyWorkingAndAMissingModelDoesNotMarkItBad() = runBlocking {
        val (_, m1) = memory(FakeChat(say("Fine.")))
        val key1 = m1.settings.activeKey(Provider.GEMINI)!!
        m1.settings.noteKeyHealth(Provider.GEMINI, key1.id, false, "the key was rejected")
        m1.ask("jarvis today", Source.TEXT)
        assertTrue(m1.settings.keyHealth(Provider.GEMINI, key1.id)!!.ok)

        val (_, m2) = memory(FakeChat(LlmException("gone", status = 404, modelRejected = true), say("Fine.")))
        val key2 = m2.settings.activeKey(Provider.GEMINI)!!
        m2.ask("jarvis today", Source.TEXT)
        assertTrue(m2.settings.keyHealth(Provider.GEMINI, key2.id)?.ok != false)
    }

    @Test fun theSignatureOfAToolCallSurvivesTheRunLoop() = runBlocking {
        val sig = JsonObject(mapOf("google" to JsonObject(mapOf("thought_signature" to JsonPrimitive("SIG")))))
        val first = ChatReply(null, listOf(ToolCall("c1", "read-cypher", JsonObject(mapOf("query" to JsonPrimitive("MATCH (n:Obstacle) RETURN n.title"))), sig)))
        val chat = FakeChat(first, say("Done."))
        memory(chat).second.ask("jarvis today", Source.TEXT)
        val sentBack = chat.seen[1].filterIsInstance<ChatMessage.Assistant>().flatMap { it.toolCalls }.single()
        assertEquals(sig, sentBack.extra)
    }

    private val freeRefs get() = ModelCatalog.defaults.filter { ModelCatalog.isFreeLimited(it.ref) && it.ref.id.endsWith(":free") }.map { it.ref }

    @Test fun aKeyTestChecksTwoFreeOpenRouterModelsAndABackgroundTestNone() = runBlocking {
        val chat = FakeChat(say("OK"), say("OK"), say("OK"), say("OK"), say("OK"))
        val (_, m) = memory(chat)
        val key = m.settings.addKey(Provider.OPENROUTER, "Spare", "sk-or-v1-test")
        m.settings.clearFreeLimit(); m.settings.clearFreeUse()
        m.settings.setChosen(TaskClass.LIGHT, freeRefs)
        m.testKey(Provider.OPENROUTER, key.id)
        assertEquals(2, chat.models.size)
        m.testKey(Provider.OPENROUTER, key.id, background = true)
        assertEquals(2, chat.models.size)
        val before = chat.models.size
        m.testAllKeys(background = true)
        assertTrue(chat.models.drop(before).none { it.provider == Provider.OPENROUTER })
    }

    @Test fun theTestAsksEveryModelWithAToolCallAndReportsFailures() = runBlocking {
        val chat = FakeChat(
            call("ping", id = "p1"), say("OK"),
            LlmException("Groq: gone", status = 404, modelRejected = true),
            say("OK"),
        )
        val (_, m) = memory(chat)
        m.settings.setChosen(TaskClass.LIGHT, ModelCatalog.defaults.filter { it.provider == Provider.GROQ }.map { it.ref })
        val key = m.settings.addKey(Provider.GROQ, "Work", "gsk-work")
        val expected = m.modelsToTest(Provider.GROQ)
        m.testKey(Provider.GROQ, key.id)
        val r = m.settings.pingResults(Provider.GROQ, key.id)
        assertEquals(expected, r.map { it.model })
        assertEquals(listOf(true, false, true), r.map { it.ok })
        assertEquals(PingKind.MODEL, r[1].kind)
        assertTrue("did not call" in r[2].note)
        assertTrue(chat.seen[1].any { it is ChatMessage.ToolResult && it.text == "pong" })
    }

    @Test fun aRejectedKeyStopsKeyTestAfterOneCall() = runBlocking {
        val chat = FakeChat(LlmException("Groq: Invalid API Key", status = 401, keyRejected = true), say("never"))
        val (_, m) = memory(chat)
        m.settings.setChosen(TaskClass.LIGHT, ModelCatalog.defaults.filter { it.provider == Provider.GROQ }.map { it.ref })
        val key = m.settings.addKey(Provider.GROQ, "Work", "gsk-work")
        m.testKey(Provider.GROQ, key.id)
        val r = m.settings.pingResults(Provider.GROQ, key.id)
        assertTrue(r.size == 3 && r.none { it.ok } && r.all { it.kind == PingKind.KEY })
        assertEquals(1, chat.models.size)
        assertFalse(m.settings.keyHealth(Provider.GROQ, key.id)!!.ok)
    }
}
