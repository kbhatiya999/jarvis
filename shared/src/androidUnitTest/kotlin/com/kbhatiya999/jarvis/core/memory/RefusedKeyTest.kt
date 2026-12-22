package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.ChatReply
import dev.freellm.LlmException
import dev.freellm.ModelRef
import dev.freellm.Provider
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Core refused-key expiry rules: only 401/403-style key rejections expire setup, and spare unrefused keys prevent expiry (wall ON). */
class RefusedKeyTest {
    private val geminiStepId = "free-llm.${Provider.GEMINI.snapshotId}.key"
    private val geminiModel = ModelRef(Provider.GEMINI, "gemini-3.8-flash")

    private fun memory(chat: ChatClient): Triple<Jarvis, FakePlatform, Memory> {
        val clock = FakePlatform()
        val jarvis = Jarvis.fresh(clock)
        val m = Memory(jarvis, FakeGraph(), chat).also { it.settings.inboxWall = true }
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
        return Triple(jarvis, clock, m)
    }

    private suspend fun on(m: Memory, clock: FakePlatform, id: String, chat: ChatClient): ChatReply? {
        for (k in m.settings.keyEntries(Provider.GEMINI)) {
            if (k.id == id) m.settings.wakeKey(Provider.GEMINI, k.id)
            else m.settings.restKey(Provider.GEMINI, k.id, clock.now + 600_000L)
        }
        return try { m.freeTiers.wrap(chat).chat(geminiModel, listOf(ChatMessage.User("hi")), emptyList(), 1_000L) } catch (_: LlmException) { null }
    }

    @Test fun `78-2-1 a refused normal request expires the gemini key step and lists it in queue view`() = runBlocking {
        val (_, clock, m) = memory(FakeChat(say("Fine."), LlmException("API key not valid", status = 401, keyRejected = true)))
        val key = m.settings.activeKey(Provider.GEMINI)!!
        assertIs<Answer.Replied>(m.ask("jarvis today", Source.TEXT))
        assertTrue(m.setupExpired().isEmpty())

        clock.now += 1_000L
        assertIs<Answer.Failed>(m.ask("jarvis today", Source.TEXT))
        assertTrue(m.settings.keyRefused(Provider.GEMINI, key.id))
        assertEquals(listOf(geminiStepId), m.setupExpired().map { it.step.id })
        assertEquals(QueueView.AttentionLevel.URGENT, m.queueView().attentionLevel)
    }

    @Test fun `78-2-1 quota timeout and server errors do not expire the gemini key step`() = runBlocking {
        val errors = listOf(
            LlmException("Rate limit exceeded", status = 429, quota = true),
            LlmException("Timed out", unavailable = true),
            LlmException("Service unavailable", status = 503, unavailable = true),
            LlmException("Internal server error", status = 503),
        )
        for (err in errors) {
            val (_, clock, m) = memory(FakeChat(say("Fine."), err))
            val key = m.settings.activeKey(Provider.GEMINI)!!
            assertIs<Answer.Replied>(m.ask("jarvis today", Source.TEXT))
            clock.now += 1_000L
            m.ask("jarvis today", Source.TEXT)
            assertFalse(m.settings.keyRefused(Provider.GEMINI, key.id), err.brief)
            assertTrue(m.setupExpired().isEmpty(), err.brief)
        }
    }

    @Test fun `78-2-1 refusing one gemini key does not expire the step while a spare key is unrefused`() = runBlocking {
        val (_, clock, m) = memory(FakeChat(say("Fine.")))
        val first = m.settings.activeKey(Provider.GEMINI)!!
        assertIs<Answer.Replied>(m.ask("jarvis today", Source.TEXT))
        val spare = m.settings.addKey(Provider.GEMINI, "Spare", "k2", activate = false)

        clock.now += 1_000L
        on(m, clock, first.id, FakeChat(LlmException("bad key 1", status = 401, keyRejected = true)))
        assertTrue(m.settings.keyRefused(Provider.GEMINI, first.id))
        assertTrue(m.setupExpired().isEmpty())

        clock.now += 1_000L
        on(m, clock, spare.id, FakeChat(LlmException("bad key 2", status = 401, keyRejected = true)))
        assertEquals(listOf(geminiStepId), m.setupExpired().map { it.step.id })
    }

    @Test fun `78-2-1 a later successful request clears a refused gemini key`() = runBlocking {
        val (_, clock, m) = memory(FakeChat(say("Fine."), LlmException("API key not valid", status = 401, keyRejected = true), say("Working again.")))
        val key = m.settings.activeKey(Provider.GEMINI)!!
        assertIs<Answer.Replied>(m.ask("jarvis today", Source.TEXT))
        clock.now += 1_000L
        assertIs<Answer.Failed>(m.ask("jarvis today", Source.TEXT))
        assertTrue(m.settings.keyRefused(Provider.GEMINI, key.id))

        clock.now += 25 * 3_600_000L
        assertEquals(Answer.Replied("Working again.", false), m.ask("jarvis today", Source.TEXT))
        assertFalse(m.settings.keyRefused(Provider.GEMINI, key.id))
        assertTrue(m.setupExpired().isEmpty())
    }

    @Test fun aRefusedAuraSignInDoesNotNagAPasswordUser() = runBlocking<Unit> {
        val (_, _, m) = memory(FakeChat(say("Fine.")))
        m.settings.markSetupOk("memory-graph.oauth-sign-in", 1L)
        m.settings.markSetupRefused("memory-graph.oauth-sign-in", 2L)
        m.settings.oauthSignedIn = false
        m.settings.connectionMode = ConnectionMode.OAUTH
        assertTrue(m.setupExpired().any { it.step.id == "memory-graph.oauth-sign-in" })
        m.settings.connectionMode = ConnectionMode.PASSWORD
        assertTrue(m.setupExpired().none { it.step.id == "memory-graph.oauth-sign-in" })
    }
}
