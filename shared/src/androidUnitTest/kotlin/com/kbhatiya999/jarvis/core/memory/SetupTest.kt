package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetupGuideTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    /** Settings with everything cleared, so each test states what it needs. */
    private fun settings(configure: MemorySettings.() -> Unit = {}): MemorySettings {
        val s = Memory(jarvis, FakeGraph(), FakeChat(), ).settings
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
    private fun states(s: MemorySettings) = SetupGuide.steps(s, hasKey = true).map { it.id to it.state }.toMap()

    @Test fun aNewUserIsToldToSignInFirst() {
        val st = states(settings())
        assertEquals(StepState.DONE, st[SetupStepId.KEY])
        assertEquals(StepState.CURRENT, st[SetupStepId.SIGN_IN])
        for (id in listOf(SetupStepId.DATABASE, SetupStepId.CONNECTOR, SetupStepId.SKILL, SetupStepId.TEST)) assertEquals(StepState.WAITING, st[id], "$id")
    }

    @Test fun aLoginThatWasNotTestedIsStillTheSignInStep() {
        val st = states(settings { neo4jUrl = "neo4j+s://x.databases.neo4j.io"; neo4jPassword = "pw" })
        assertEquals(StepState.CURRENT, st[SetupStepId.SIGN_IN])
    }

    @Test fun aDatabaseThatIsNotSetUpIsTheDatabaseStep_andGeminiWaits() {
        val st = states(settings { signedIn() })
        assertEquals(StepState.DONE, st[SetupStepId.SIGN_IN]); assertEquals(StepState.CURRENT, st[SetupStepId.DATABASE])
        assertEquals(StepState.WAITING, st[SetupStepId.CONNECTOR])
    }

    @Test fun theGeminiStepsComeOneByOneAfterTheDatabase() {
        assertEquals(StepState.CURRENT, states(settings { databaseReady() })[SetupStepId.CONNECTOR])
        assertEquals(StepState.CURRENT, states(settings { databaseReady(); connectorAdded = true })[SetupStepId.SKILL])
        assertEquals(StepState.CURRENT, states(settings { databaseReady(); connectorAdded = true; skillAdded = true })[SetupStepId.TEST])
        val done = SetupGuide.steps(settings { databaseReady(); connectorAdded = true; skillAdded = true; geminiTested = true }, true)
        assertTrue(SetupGuide.complete(done)); assertEquals(6 to 6, SetupGuide.progress(done)); assertNull(SetupGuide.current(done))
    }

    @Test fun aPassedTestMarksTheEarlierGeminiStepsDone() {
        val st = states(settings { databaseReady(); geminiTested = true })
        assertEquals(StepState.DONE, st[SetupStepId.CONNECTOR]); assertEquals(StepState.DONE, st[SetupStepId.SKILL]); assertEquals(StepState.DONE, st[SetupStepId.TEST])
    }

    @Test fun usingOnlyThisPhoneSkipsGeminiButNotMemory() {
        val early = states(settings { geminiSkipped = true })
        assertEquals(StepState.CURRENT, early[SetupStepId.SIGN_IN], "skipping Gemini does not skip signing in")
        val steps = SetupGuide.steps(settings { databaseReady(); geminiSkipped = true }, true)
        assertEquals(listOf(StepState.SKIPPED, StepState.SKIPPED, StepState.SKIPPED), steps.filter { !it.optional }.takeLast(3).map { it.state })
        assertTrue(SetupGuide.complete(steps))
    }

    @Test fun theImportIsAnOptionalLastStepThatOpensOnlyWhenTheRestIsDone() {
        val before = SetupGuide.steps(settings { databaseReady() }, true)
        assertEquals(SetupStepId.CONVERT, before.last().id); assertTrue(before.last().optional)
        assertEquals(StepState.WAITING, before.last().state, "Gemini is not set up yet")

        val ready = SetupGuide.steps(settings { databaseReady(); geminiTested = true }, true)
        assertEquals(StepState.CURRENT, ready.last().state)
        assertTrue(SetupGuide.complete(ready), "an optional step is not left to do")
        assertEquals(null, SetupGuide.current(ready), "and it never nags in the chat")
        assertEquals(6 to 6, SetupGuide.progress(ready), "nor is it counted")

        assertEquals(StepState.DONE, SetupGuide.steps(settings { databaseReady(); geminiTested = true; convertDone = true }, true).last().state)
        assertEquals(StepState.SKIPPED, SetupGuide.steps(settings { databaseReady(); geminiTested = true; convertSkipped = true }, true).last().state)
    }

    @Test fun progressCountsDoneAndSkipped() {
        assertEquals(1 to 6, SetupGuide.progress(SetupGuide.steps(settings(), true)))
        assertEquals(3 to 6, SetupGuide.progress(SetupGuide.steps(settings { databaseReady() }, true)))
        assertEquals(0 to 6, SetupGuide.progress(SetupGuide.steps(settings(), false)))
        assertEquals(StepState.CURRENT, SetupGuide.steps(settings { googleEmail = "" }, true).first().state, "Google email is required")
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
        assertEquals(MemorySchema.Layout.JARVIS, state(774, true, old = 100).layout, "the new layout wins once it is set up")
    }

    @Test fun theStateReadsTheOldNodesToo() = runBlocking {
        val g = FakeGraph { _, _, _ -> qr(listOf("nodes", "archives", "profiles", "old"), listOf(774, 0, 1, 130)) }
        val s = MemorySchema.state(g)
        assertEquals(MemorySchema.Layout.OLD, s.layout); assertEquals(130L, s.oldNodes)
    }
}

class GeminiTestTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    private fun memory(host: HandOffHost?, graph: FakeGraph): Memory {
        val m = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = false }
        m.settings.offloadFirst = false; m.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        m.handOffHost = host
        m.settings.geminiTestToken = null; m.settings.geminiTested = false; m.settings.connectorAdded = false; m.settings.skillAdded = false
        return m
    }

    @Test fun theTestSendsAMessageThatCarriesItsOwnWord() {
        val host = FakeHost()
        val m = memory(host, FakeGraph())
        assertTrue(m.startGeminiTest())
        val token = assertNotNull(m.settings.geminiTestToken)
        val (prompt, interactive) = host.prompts.single()
        assertTrue(prompt.startsWith("@jarvis ") && token in prompt && interactive, prompt)
        assertTrue("why handed off: setup test" in prompt)
    }

    @Test fun noHostMeansNoTest() {
        assertFalse(memory(null, FakeGraph()).startGeminiTest())
    }

    @Test fun whenGeminiHasWrittenItTheWholeGeminiSetupIsProven() = runBlocking {
        var found = 0
        val g = FakeGraph { _, params, _ -> qr(listOf("c"), listOf(found)).also { assertTrue((params["t"] as kotlinx.serialization.json.JsonPrimitive).content.startsWith("setup-")) } }
        val m = memory(FakeHost(), g)
        m.startGeminiTest()
        assertEquals(false to null, m.checkGeminiTest(), "nothing yet")
        assertFalse(m.settings.geminiTested); assertNotNull(m.settings.geminiTestToken, "still waiting")
        found = 1
        assertEquals(true to null, m.checkGeminiTest())
        assertTrue(m.settings.geminiTested && m.settings.connectorAdded && m.settings.skillAdded)
        assertNull(m.settings.geminiTestToken)
    }

    @Test fun withoutATestWaitingTheCheckSaysSo() = runBlocking {
        val (ok, message) = memory(FakeHost(), FakeGraph()).checkGeminiTest()
        assertNull(ok); assertTrue("No test is waiting" in message!!)
    }

    @Test fun aGraphErrorIsReportedNotHidden() = runBlocking {
        val m = memory(FakeHost(), FakeGraph { _, _, _ -> throw GraphException("Can't reach Aura") })
        m.startGeminiTest()
        val (ok, message) = m.checkGeminiTest()
        assertNull(ok); assertTrue("Can't reach Aura" in message!!)
        assertFalse(m.settings.geminiTested)
    }

    @Test fun setUpRefusesADatabaseThatHoldsTheEarlierMemoryAndWritesNothing() = kotlinx.coroutines.runBlocking {
        val graph = FakeGraph { _, _, _ -> qr(listOf("nodes", "archives", "profiles", "old"), listOf(774, 0, 1, 241)) }
        val memory = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = false }
        memory.settings.offloadFirst = false; memory.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        val said = memory.setUpGraphNow()
        assertTrue(said.startsWith("Setup refused"), said)
        assertTrue(graph.calls.none { it.third }, "not one write was sent")
        assertEquals("OLD", memory.settings.graphLayout)
    }
}
