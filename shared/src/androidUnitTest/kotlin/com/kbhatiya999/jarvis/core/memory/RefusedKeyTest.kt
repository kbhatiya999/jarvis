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

/** 78/2.1: a key refused during a normal request or a key test expires the provider's setup step only when no other saved key of that provider is unrefused. */
class RefusedKeyTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val clock get() = jarvis.platform as FakePlatform
    private val geminiStepId = "free-llm.${Provider.GEMINI.snapshotId}.key"
    private val geminiModel = ModelRef(Provider.GEMINI, "gemini-3.8-flash")

    private fun cleanUp(m: Memory) {
        val entries = m.settings.keyEntries(Provider.GEMINI)
        entries.drop(1).forEach { m.settings.removeKey(Provider.GEMINI, it.id) }
        m.settings.setKey(Provider.GEMINI, "gemini-test-key")
        jarvis.saveApiKey("gemini-test-key")
        jarvis.platform.store("jarvis_memory").apply {
            set("setup_ok_$geminiStepId", null)
            set("setup_refused_$geminiStepId", null)
        }
        m.settings.geminiQuotaUntil = 0L
        m.settings.resetChosen(TaskClass.LIGHT)
        ModelCatalog.listed().forEach { m.settings.clearModelStats(it.ref) }
    }

    private fun memory(chat: ChatClient, graph: FakeGraph = FakeGraph()): Memory {
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = false }
        m.settings.offloadFirst = false; m.settings.clearWaiting()
        m.handOffHost = FakeHost()
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            powerful = false; skillAdded = false
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            setDeferred(emptyList()); clearPendingHandOffs(); geminiQuotaUntil = 0L
        }
        jarvis.chats.clearAll()
        jarvis.saveApiKey("gemini-test-key")
        cleanUp(m)
        return m
    }

    /** Calls [geminiModel] on exactly key [id] by resting the other Gemini keys. */
    private suspend fun on(m: Memory, id: String, chat: ChatClient): ChatReply? {
        for (k in m.settings.keyEntries(Provider.GEMINI)) {
            if (k.id == id) m.settings.wakeKey(Provider.GEMINI, k.id)
            else m.settings.restKey(Provider.GEMINI, k.id, clock.now + 600_000L)
        }
        return try {
            m.freeTiers.wrap(chat).chat(geminiModel, listOf(ChatMessage.User("hi")), emptyList(), 1_000L)
        } catch (_: LlmException) {
            null
        }
    }

    @Test fun `78-2-1 a refused normal request expires the gemini key step and lists it in queue view`() = runBlocking {
        val m = memory(FakeChat(say("Fine."), LlmException("API key not valid", status = 401, keyRejected = true)))
        try {
            val key = m.settings.activeKey(Provider.GEMINI)!!
            assertIs<Answer.Replied>(m.ask("jarvis today", Source.TEXT))
            assertTrue(m.setupExpired().isEmpty())

            clock.now += 1_000L
            assertIs<Answer.Failed>(m.ask("jarvis today", Source.TEXT))

            assertTrue(m.settings.keyRefused(Provider.GEMINI, key.id))
            assertEquals(listOf(geminiStepId), m.setupExpired().map { it.step.id })
            val view = m.queueView()
            assertEquals(listOf(geminiStepId), view.authIssues.map { it.stepId })
            assertEquals(QueueView.AttentionLevel.URGENT, view.attentionLevel)
        } finally {
            cleanUp(m)
        }
    }

    @Test fun `78-2-1 quota timeout and server errors do not expire the gemini key step`() = runBlocking {
        val singleGemini = listOf(geminiModel)
        val errors = listOf(
            LlmException("Rate limit exceeded", status = 429, quota = true),
            LlmException("Timed out", unavailable = true),
            LlmException("Service unavailable", status = 503, unavailable = true),
            LlmException("Internal server error", status = 503),
        )
        for (err in errors) {
            val m = memory(FakeChat(say("Fine."), err))
            try {
                m.settings.setChosen(TaskClass.LIGHT, singleGemini)
                val key = m.settings.activeKey(Provider.GEMINI)!!
                assertIs<Answer.Replied>(m.ask("jarvis today", Source.TEXT))

                clock.now += 1_000L
                m.ask("jarvis today", Source.TEXT)

                assertFalse(m.settings.keyRefused(Provider.GEMINI, key.id), "should not mark keyRefused for ${err.brief}")
                assertTrue(m.setupExpired().isEmpty(), "should not expire for ${err.brief}")
                assertTrue(m.queueView().authIssues.isEmpty(), "should not add authIssues for ${err.brief}")
            } finally {
                cleanUp(m)
            }
        }
    }

    @Test fun `78-2-1 refusing one gemini key does not expire the step while a spare key is unrefused`() = runBlocking {
        val m = memory(FakeChat(say("Fine.")))
        try {
            val first = m.settings.activeKey(Provider.GEMINI)!!
            assertIs<Answer.Replied>(m.ask("jarvis today", Source.TEXT))
            val spare = m.settings.addKey(Provider.GEMINI, "Spare", "k2", activate = false)
            assertTrue(m.settings.keyGroup(Provider.GEMINI, first.id) != m.settings.keyGroup(Provider.GEMINI, spare.id))

            clock.now += 1_000L
            on(m, first.id, FakeChat(LlmException("bad key 1", status = 401, keyRejected = true)))
            assertTrue(m.settings.keyRefused(Provider.GEMINI, first.id))
            assertFalse(m.settings.keyRefused(Provider.GEMINI, spare.id))
            assertTrue(m.setupExpired().isEmpty())
            assertTrue(m.queueView().authIssues.isEmpty())

            clock.now += 1_000L
            on(m, spare.id, FakeChat(LlmException("bad key 2", status = 401, keyRejected = true)))
            assertTrue(m.settings.keyRefused(Provider.GEMINI, spare.id))
            assertEquals(listOf(geminiStepId), m.setupExpired().map { it.step.id })
            val view = m.queueView()
            assertEquals(listOf(geminiStepId), view.authIssues.map { it.stepId })
            assertEquals(QueueView.AttentionLevel.URGENT, view.attentionLevel)
        } finally {
            cleanUp(m)
        }
    }

    @Test fun `78-2-1 a later successful request clears a refused gemini key`() = runBlocking {
        val m = memory(FakeChat(say("Fine."), LlmException("API key not valid", status = 401, keyRejected = true), say("Working again.")))
        try {
            val key = m.settings.activeKey(Provider.GEMINI)!!
            assertIs<Answer.Replied>(m.ask("jarvis today", Source.TEXT))

            clock.now += 1_000L
            assertIs<Answer.Failed>(m.ask("jarvis today", Source.TEXT))
            assertTrue(m.settings.keyRefused(Provider.GEMINI, key.id))
            assertEquals(listOf(geminiStepId), m.setupExpired().map { it.step.id })

            clock.now += 25 * 3_600_000L
            assertEquals(Answer.Replied("Working again.", false), m.ask("jarvis today", Source.TEXT))
            assertFalse(m.settings.keyRefused(Provider.GEMINI, key.id))
            assertTrue(m.setupExpired().isEmpty())
            assertTrue(m.queueView().authIssues.isEmpty())
        } finally {
            cleanUp(m)
        }
    }

    @Test fun `78-2-1 a key test where every ping is refused expires the gemini key step`() = runBlocking {
        val m = memory(FakeChat(say("Fine."), LlmException("API key not valid", status = 401, keyRejected = true)))
        try {
            val key = m.settings.activeKey(Provider.GEMINI)!!
            assertIs<Answer.Replied>(m.ask("jarvis today", Source.TEXT))

            clock.now += 1_000L
            m.testKey(Provider.GEMINI, key.id)

            assertTrue(m.settings.keyRefused(Provider.GEMINI, key.id))
            assertEquals(listOf(geminiStepId), m.setupExpired().map { it.step.id })
            val view = m.queueView()
            assertEquals(listOf(geminiStepId), view.authIssues.map { it.stepId })
            assertEquals(QueueView.AttentionLevel.URGENT, view.attentionLevel)
        } finally {
            cleanUp(m)
        }
    }

    @Test fun `78-2-1 a key test of a bad spare key does not expire the step while the first key works`() = runBlocking {
        val m = memory(FakeChat(say("Fine."), LlmException("API key not valid", status = 401, keyRejected = true)))
        try {
            val first = m.settings.activeKey(Provider.GEMINI)!!
            assertIs<Answer.Replied>(m.ask("jarvis today", Source.TEXT))
            val spare = m.settings.addKey(Provider.GEMINI, "Spare", "k2", activate = false)

            clock.now += 1_000L
            m.testKey(Provider.GEMINI, spare.id)

            assertTrue(m.settings.keyRefused(Provider.GEMINI, spare.id))
            assertFalse(m.settings.keyRefused(Provider.GEMINI, first.id))
            assertTrue(m.setupExpired().isEmpty())
            assertTrue(m.queueView().authIssues.isEmpty())
        } finally {
            cleanUp(m)
        }
    }

    @Test fun `78-2-1 replacing a key secret with setKeySecret clears keyRefused`() = runBlocking {
        val m = memory(FakeChat(say("Fine."), LlmException("API key not valid", status = 401, keyRejected = true)))
        try {
            val key = m.settings.activeKey(Provider.GEMINI)!!
            assertIs<Answer.Replied>(m.ask("jarvis today", Source.TEXT))

            clock.now += 1_000L
            assertIs<Answer.Failed>(m.ask("jarvis today", Source.TEXT))
            assertTrue(m.settings.keyRefused(Provider.GEMINI, key.id))

            m.settings.setKeySecret(Provider.GEMINI, key.id, "gemini-replacement-key")
            assertFalse(m.settings.keyRefused(Provider.GEMINI, key.id))
        } finally {
            cleanUp(m)
        }
    }

    /** 110 a person on the database password never signs in to Aura, so a refused Aura sign-in is never "needs doing again" for them. */
    @Test fun aRefusedAuraSignInDoesNotNagAPasswordUser() = runBlocking<Unit> {
        val m = memory(FakeChat(say("Fine.")))
        try {
            m.settings.markSetupOk("memory-graph.oauth-sign-in", 1L)
            m.settings.markSetupRefused("memory-graph.oauth-sign-in", 2L)
            m.settings.oauthSignedIn = false // a signed-in flag cancels an old refusal of its own
            m.settings.connectionMode = ConnectionMode.OAUTH
            assertTrue(m.setupExpired().any { it.step.id == "memory-graph.oauth-sign-in" }, "an Aura user is asked to sign in again")
            m.settings.connectionMode = ConnectionMode.PASSWORD
            assertTrue(m.setupExpired().none { it.step.id == "memory-graph.oauth-sign-in" }, "a password user is not")
        } finally { cleanUp(m) }
    }
}
