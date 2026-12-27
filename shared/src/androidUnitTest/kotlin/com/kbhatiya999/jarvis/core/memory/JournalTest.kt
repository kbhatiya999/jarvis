package com.kbhatiya999.jarvis.core.memory

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.memory.local.JournalReader
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Core journal safety behind the inbox wall: capture-only, no word-search/prompt leakage, Gemini-only sort/delete. */
class JournalTest {
    private fun memory(graph: FakeGraph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("cap-1")) else qr(emptyList()) }, ready: Boolean = true, host: FakeHost? = null, platform: FakePlatform = FakePlatform()): Pair<Memory, FakeGraph> {
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = true }
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.handOffHost = host
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            graphReady = ready; clearWaiting()
        }
        return m to graph
    }

    @Test fun journalBehindWallCapturesAndNeverReachesModelOrSearch() = runBlocking<Unit> {
        val (m, graph) = memory()
        m.workingSet.value = WorkingSetReader.fromRow(mapOf("ready" to json(1)), 1L, "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}", "UTC")
        val r = m.journal("xyzzy plugh frobnicate", listOf("Tired"), "private", "app")
        assertTrue(r.ok && r.queued, r.text)
        // T62/T66 (145/19.1, 145/22.1): only Capture and append-only Remark copies are written behind the wall.
        assertTrue(graph.calls.filter { it.third }.all { it.first == Inbox.STATEMENT || it.first == RemarkDbCopy.STATEMENT })
        assertEquals(Inbox.STATEMENT, graph.calls.single { it.third && it.first == Inbox.STATEMENT }.first)
        val ws = assertNotNull(m.workingSet.value)
        assertFalse("xyzzy" in WorkingSetReader.render(ws, { "t" }, privateAllowed = true))
        assertTrue(m.searchHere("xyzzy plugh frobnicate", privateAllowed = true).isEmpty())
        assertTrue(EditCandidates.build(ws, m.searchHere("xyzzy", privateAllowed = true), privateAllowed = true).none { "xyzzy" in it.title })
    }

    @Test fun withNoConnectionOrBlankTextOrDeleteRequestNothingIsWritten() = runBlocking<Unit> {
        val (offline, g1) = memory(ready = false)
        assertFalse(offline.journal("x", emptyList(), "private", "app").ok)
        assertFalse(offline.journal("   ", emptyList(), "private", "app").ok)
        assertTrue(g1.calls.isEmpty())

        val (online, g2) = memory(ready = true)
        val d = online.deleteJournal("j-1")
        assertFalse(d.ok)
        assertTrue("Gemini" in d.text)
        assertTrue(g2.calls.isEmpty())
    }

    @Test fun behindTheWallARepeatIsOneEntryAndVaultIsForTheJournalScreenOnly() = runBlocking<Unit> {
        val platform = FakePlatform()
        val (m, graph) = memory(platform = platform)
        assertFalse(m.journal("kept apart", emptyList(), "vault", "voice").ok)
        assertTrue(graph.calls.isEmpty())

        assertTrue(m.journal("A hard day", emptyList(), "private", "voice").ok)
        val again = m.journal("a hard day ", emptyList(), "private", "voice")
        assertTrue(again.ok && "already" in again.text, again.text)
        assertEquals(1, graph.calls.count { it.third && it.first == Inbox.STATEMENT })

        platform.now += Memory.JOURNAL_DUPLICATE_MS + 1
        assertTrue(m.journal("A hard day", emptyList(), "private", "voice").ok)
        assertEquals(2, graph.calls.count { it.third && it.first == Inbox.STATEMENT })
        assertTrue(m.journal("kept apart", emptyList(), "vault", "app").ok, "the Journal screen may")
    }

    @Test fun sortingTheJournalGoesToGeminiAloneAndNeedsNoModel() = runBlocking<Unit> {
        val host = FakeHost()
        val (m, graph) = memory(host = host)
        assertEquals("Copied (fake).", m.sortJournalInGemini())
        assertTrue(Memory.JOURNAL_SORT_REQUEST in host.prompts.single().first)
        assertTrue(graph.calls.isEmpty())
    }

    @Test fun journalReaderMergeHidesPendingDeletes() {
        val del = QueuedWrite("del-1", JournalReader.DELETE_KIND, "DELETE", JsonObject(mapOf("id" to json("j1"))), 1L)
        val shown = JournalReader.merge(listOf(JournalEntry("j1", "To forget later", 1L), JournalEntry("j2", "Keep me", 2L)), listOf(del))
        assertEquals(listOf("j2"), shown.map { it.id })
    }
}
