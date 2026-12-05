package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.NOW
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import dev.freellm.Provider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 40/1.1 The `reorganise` tool (voice and the edit lane) queues the request at once, like the old Queue button; it parks nothing on a sheet and asks in words for a missing word. */
class ReorgByVoiceTest {
    private fun fine(s: String, p: JsonObject, w: Boolean) = if (w) qr(listOf("id"), listOf("row-1")) else if ("Person {id:'me'}" in s) profileRow() else qr(emptyList())

    private fun memory(): Memory {
        val platform = FakePlatform().also { it.now = NOW }
        val m = Memory(Jarvis.fresh(platform), FakeGraph(::fine), FakeChat())
        m.settings.inboxWall = true
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.handOffHost = FakeHost()
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            powerful = false; skillAdded = false
            setKey(Provider.GROQ, ""); setKey(Provider.OPENROUTER, "")
            setDeferred(emptyList()); clearPendingHandOffs(); clearWaiting()
        }
        m.catalogue.value = Catalogue.Saved(StructureTestKit.graph(), platform.now, "api:neo4j+s://test.databases.neo4j.io/" + m.settings.neo4jDatabase)
        return m
    }

    @Test fun anEndIsQueuedAtOnceAndSaysSo() {
        val m = memory()
        val said = m.reorganiseByVoice("terminate", "p3", "")
        assertEquals("Queued for Gemini: Terminate Project 3. It is applied when you hand over on the Gemini tab.", said)
        val waiting = ParaTree.waitingOps(m.changes.all())
        assertEquals("terminate", waiting["p3"], "the phone's view changes at once: a waiting op on the item")
        assertEquals(mapOf("p3" to "terminate"), waiting)
    }

    @Test fun aMoveNeedsItsAreaAndAsksInWordsOtherwise() {
        val m = memory()
        assertEquals("Which area should “Task 5” go to?", m.reorganiseByVoice("move", "t5", "nowhere"))
        assertTrue(ParaTree.waitingOps(m.changes.all()).isEmpty(), "nothing queued without the word it needs")
        assertTrue(m.reorganiseByVoice("move", "t5", "Work").startsWith("Queued for Gemini: Move Task 5"))
        assertEquals("What should “Project 3” be called?", m.reorganiseByVoice("rename", "p3", " "))
    }

    @Test fun anOpThatDoesNotFitIsRefusedAndNotQueued() {
        val m = memory()
        assertEquals("Only a routine is retired: a project is terminated.", m.reorganiseByVoice("retire", "p3", ""))
        assertTrue(ParaTree.waitingOps(m.changes.all()).isEmpty())
    }

    @Test fun nothingIsParkedOnASheetAnyMore() {
        val src = java.io.File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt").readText()
        assertFalse("reorgSheet" in src || "ReorgSheet" in src, "40/1.1 no sheet to park a proposal on")
        val fn = src.substringAfter("internal fun reorganiseByVoice(").substringBefore("\n    }\n")
        assertFalse("showScreen(" in fn, "it does not open a screen")
        assertTrue("askGeminiToReorganise(" in fn)
    }
}
