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
import kotlin.test.assertTrue

/** Core voice-reorg gating: queues valid ops, asks for missing arguments, and refuses invalid ops. */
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

    @Test fun anEndIsQueuedAtOnceAndShowsWaitingOp() {
        val m = memory()
        // T21 (145/37.2, ADR-028 #2): a voice end waits for a tap; nothing is queued until confirmed.
        val said = m.reorganiseByVoice("terminate", "p3", "")
        assertEquals("Nothing changed yet. Tap “Yes, end it” on the screen to end “Project 3”.", said)
        assertTrue(ParaTree.waitingOps(m.changes.all()).isEmpty())
        val choice = m.choices.value ?: error("expected confirmation choice")
        assertEquals(listOf("Yes, end it"), choice.options)
        choice.onPick?.invoke()
        assertEquals(mapOf("p3" to "terminate"), ParaTree.waitingOps(m.changes.all()))
    }

    @Test fun aMoveNeedsItsAreaAndRenameNeedsAName() {
        val m = memory()
        assertEquals("Which area should “Task 5” go to?", m.reorganiseByVoice("move", "t5", "nowhere"))
        assertTrue(ParaTree.waitingOps(m.changes.all()).isEmpty())
        assertTrue(m.reorganiseByVoice("move", "t5", "Work").startsWith("Queued for Gemini: Move Task 5"))
        assertEquals("What should “Project 3” be called?", m.reorganiseByVoice("rename", "p3", " "))
    }

    @Test fun anOpThatDoesNotFitIsRefusedAndNotQueued() {
        val m = memory()
        assertEquals("Only a routine is retired: a project is terminated.", m.reorganiseByVoice("retire", "p3", ""))
        assertTrue(ParaTree.waitingOps(m.changes.all()).isEmpty())
    }
}
