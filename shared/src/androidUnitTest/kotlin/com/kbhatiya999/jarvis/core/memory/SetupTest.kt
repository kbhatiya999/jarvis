package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core setup-guide progression, layout detection, OLD-database refusal, and Gemini test verification (wall ON). */
class SetupGuideTest {
    private fun settings(configure: MemorySettings.() -> Unit = {}): MemorySettings {
        val s = Memory(Jarvis.fresh(FakePlatform()), FakeGraph(), FakeChat()).settings
        s.connectionMode = ConnectionMode.PASSWORD
        s.neo4jUrl = ""; s.neo4jPassword = ""
        s.googleEmail = "me@x.io"
        s.geminiSkipped = false; s.geminiTested = false; s.connectorAdded = false; s.skillAdded = false; s.geminiTestToken = null
        s.convertDone = false; s.convertSkipped = false
        s.configure()
        return s
    }

    private fun MemorySettings.signedIn() { neo4jUrl = "neo4j+s://x.databases.neo4j.io"; neo4jPassword = "pw"; graphConnected = true }
    private fun MemorySettings.databaseReady() { signedIn(); graphReady = true }
    private fun states(s: MemorySettings) = SetupGuide.steps(s, hasKey = true).associate { it.id to it.state }

    @Test fun stepsProgressThroughSignInDatabaseGeminiAndSkip() {
        val fresh = states(settings())
        assertEquals(StepState.DONE, fresh[SetupStepId.KEY])
        assertEquals(StepState.CURRENT, fresh[SetupStepId.SIGN_IN])
        assertEquals(StepState.CURRENT, states(settings { signedIn() })[SetupStepId.DATABASE])
        assertEquals(StepState.CURRENT, states(settings { databaseReady() })[SetupStepId.CONNECTOR])
        assertEquals(StepState.CURRENT, states(settings { databaseReady(); connectorAdded = true })[SetupStepId.SKILL])
        assertEquals(StepState.CURRENT, states(settings { databaseReady(); connectorAdded = true; skillAdded = true })[SetupStepId.TEST])

        val passed = states(settings { databaseReady(); geminiTested = true })
        assertEquals(StepState.DONE, passed[SetupStepId.CONNECTOR])
        assertEquals(StepState.DONE, passed[SetupStepId.SKILL])
        assertEquals(StepState.DONE, passed[SetupStepId.TEST])

        val skipped = SetupGuide.steps(settings { databaseReady(); geminiSkipped = true }, true)
        assertTrue(SetupGuide.complete(skipped))
        assertEquals(listOf(StepState.SKIPPED, StepState.SKIPPED, StepState.SKIPPED), skipped.filter { !it.optional }.takeLast(3).map { it.state })
    }

    @Test fun anotherAddressForgetsWhatWasCheckedIncludingTheLayout() {
        val s = settings { databaseReady(); graphLayout = "OLD" }
        s.neo4jUrl = "neo4j+s://other.databases.neo4j.io"
        assertNull(s.graphLayout); assertFalse(s.graphConnected)
    }
}

class LayoutTest {
    private fun state(nodes: Long, archive: Boolean, old: Long = 0) = MemorySchema.State(nodes, archive, hasProfile = archive, oldNodes = old)

    @Test fun layoutsAreToldApartFromWhatTheyHold() {
        assertEquals(MemorySchema.Layout.EMPTY, state(0, false).layout)
        assertEquals(MemorySchema.Layout.JARVIS, state(9, true).layout)
        assertEquals(MemorySchema.Layout.OLD, state(774, false, old = 100).layout)
        assertEquals(MemorySchema.Layout.OTHER, state(50, false, old = 0).layout)
        assertEquals(MemorySchema.Layout.JARVIS, state(774, true, old = 100).layout)
    }
}

class GeminiTestTest {
    private fun memory(host: HandOffHost?, graph: FakeGraph): Memory {
        val m = Memory(Jarvis.fresh(FakePlatform()), graph, FakeChat()).also { it.settings.inboxWall = true }
        m.settings.offloadFirst = false; m.settings.clearWaiting()
        m.handOffHost = host
        m.settings.geminiTestToken = null; m.settings.geminiTested = false; m.settings.connectorAdded = false; m.settings.skillAdded = false
        return m
    }

    @Test fun theTestSendsAMessageThatCarriesItsOwnWordAndNoHostRefuses() {
        assertFalse(memory(null, FakeGraph()).startGeminiTest())
        val host = FakeHost()
        val m = memory(host, FakeGraph())
        assertTrue(m.startGeminiTest())
        val token = assertNotNull(m.settings.geminiTestToken)
        val (prompt, interactive) = host.prompts.single()
        assertTrue(prompt.startsWith("@jarvis ") && token in prompt && interactive)
    }

    @Test fun whenGeminiHasWrittenItTheWholeGeminiSetupIsProven() = runBlocking {
        var found = 0
        val g = FakeGraph { _, params, _ -> qr(listOf("c"), listOf(found)).also { assertTrue((params["t"] as JsonPrimitive).content.startsWith("setup-")) } }
        val m = memory(FakeHost(), g)
        m.startGeminiTest()
        assertEquals(false to null, m.checkGeminiTest())
        assertFalse(m.settings.geminiTested); assertNotNull(m.settings.geminiTestToken)
        found = 1
        assertEquals(true to null, m.checkGeminiTest())
        assertTrue(m.settings.geminiTested && m.settings.connectorAdded && m.settings.skillAdded)
        assertNull(m.settings.geminiTestToken)
    }

    @Test fun setUpRefusesADatabaseThatHoldsTheEarlierMemoryAndWritesNothing() = runBlocking {
        val graph = FakeGraph { _, _, _ -> qr(listOf("nodes", "archives", "profiles", "old"), listOf(774, 0, 1, 241)) }
        val memory = Memory(Jarvis.fresh(FakePlatform()), graph, FakeChat()).also { it.settings.inboxWall = true }
        val said = memory.setUpGraphNow()
        assertTrue(said.startsWith("Setup refused"), said)
        assertTrue(graph.calls.none { it.third })
        assertEquals("OLD", memory.settings.graphLayout)
    }
}
