package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.JournalReader
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 09/2.1 and 09/2.2: a journal entry is written by the phone with no model, from the skill's own `shape.journal`, with the phone's clock; an unreachable memory keeps it waiting and the screen
 * says so; the words never reach a model; sorting is Gemini's alone.
 */
class JournalTest {
    private val jarvis = Jarvis.fresh(FakePlatform()) // 22/6.1: its own chats and files, so another test's journal entry cannot show up here
    private val platform get() = jarvis.platform as FakePlatform

    private fun fine(s: String, p: JsonObject, w: Boolean) = if (w) qr(listOf("id"), listOf("row-1")) else qr(emptyList())

    private fun memory(graph: FakeGraph = FakeGraph(::fine), ready: Boolean = true, host: FakeHost? = null): Pair<Memory, FakeGraph> {
        platform.files.remove("write_queue.json"); platform.files.remove("phone_changes.json"); platform.files.remove("phone_copy.json"); platform.files.remove("journal.json")
        val m = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = false }
        m.handOffHost = host
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            graphReady = ready; clearWaiting()
        }
        return m to graph
    }

    private fun entryWrites(graph: FakeGraph) = graph.calls.filter { it.third && "type: 'journal'" in it.first }

    @Test fun anEntryIsWrittenByThePhoneWithItsOwnClockAndTheWordsAsGiven() = runBlocking<Unit> {
        val (m, graph) = memory()
        val r = m.journal("A hard day at work", listOf("Tired"), "private", "app")
        assertTrue(r.ok && !r.queued, r.text)
        assertEquals("Written to your journal, as private.", r.text)
        val w = entryWrites(graph).single()
        assertEquals("A hard day at work", w.second["text"]!!.jsonPrimitive.content)
        assertEquals(platform.now.toString(), w.second["atMs"]!!.jsonPrimitive.content, "the phone's own clock, not the time it arrives")
        assertEquals(r.id, w.second["id0"]!!.jsonPrimitive.content)
        assertTrue("by: 'phone'" in w.first && "{{" !in w.first && "<the time>" !in w.first && "randomUUID" !in w.first, w.first)
        assertEquals(listOf("A hard day at work"), m.journalEntries.value.map { it.text })
    }

    @Test fun aSecretIsNeverKept() = runBlocking<Unit> {
        val (m, graph) = memory()
        val r = m.journal("my password is 1234", emptyList(), "private", "app")
        assertTrue(r.ok && "looked like a secret" in r.text, r.text)
        assertEquals("[secret withheld]", entryWrites(graph).single().second["text"]!!.jsonPrimitive.content)
        assertEquals("[secret withheld]", m.journalEntries.value.single().text)
    }

    @Test fun theSameWordsTwiceWithinTwoMinutesAreOneEntry() = runBlocking<Unit> {
        val (m, graph) = memory()
        val first = m.journal("Quiet day", emptyList(), "private", "voice")
        val again = m.journal("  quiet DAY ", emptyList(), "private", "voice")
        assertTrue(again.ok && "already in your journal" in again.text && again.id == first.id, again.text)
        assertEquals(1, entryWrites(graph).size)
        // The platform's clock is shared by every test in the run: put it back, or key and quota timers elsewhere shift.
        val before = platform.now
        try {
            platform.now += 121_000L
            m.journal("Quiet day", emptyList(), "private", "voice")
        } finally {
            platform.now = before
        }
        assertEquals(2, entryWrites(graph).size, "two minutes later it is a new entry")
    }

    @Test fun moodIsCleanedAndVisibilityIsPrivateUnlessVault() = runBlocking<Unit> {
        val (m, graph) = memory()
        m.journal("a", listOf("  Tired ", "tired", "", "CALM", "x1", "x2", "x3", "x4"), "public", "elsewhere")
        val w = entryWrites(graph).single().second
        assertEquals("[\"tired\",\"calm\",\"x1\",\"x2\",\"x3\"]", w["mood"].toString(), "lower case, no repeats, at most five")
        assertEquals("private", w["visibility"]!!.jsonPrimitive.content, "anything but vault is private")
        assertEquals("app", w["source"]!!.jsonPrimitive.content)
        m.journal("b", emptyList(), "vault", "app")
        assertEquals("vault", entryWrites(graph).last().second["visibility"]!!.jsonPrimitive.content)
    }

    @Test fun aVaultEntryIsNotCountedForGemini() = runBlocking<Unit> {
        val (m, _) = memory()
        m.workingSet.value = WorkingSetReader.fromRow(mapOf("ready" to json(1)), 1L, "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}", "UTC")
        m.journal("shared with Gemini's sort", emptyList(), "private", "app")
        m.journal("only for me", emptyList(), "vault", "app")
        assertEquals(1, m.workingSet.value!!.unsortedJournal)
        assertEquals(platform.now, m.workingSet.value!!.lastJournalMs)
    }

    @Test fun anUnreachableMemoryKeepsTheEntryWaitingAndTheScreenShowsItUntilItIsSent() = runBlocking<Unit> {
        var down = true
        val (m, _) = memory(FakeGraph { _, _, w -> if (!w) qr(emptyList()) else if (down) throw GraphException("offline", unreachable = true) else qr(listOf("id"), listOf("row")) })
        val r = m.journal("Written on the train", listOf("calm"), "private", "app")
        assertTrue(r.ok && r.queued && "saved on the phone" in r.text, r.text)
        val waiting = m.queue.items().single()
        assertEquals(r.id, waiting.id); assertEquals("journal", waiting.kind)
        assertTrue(m.journalEntries.value.single().pending, "the screen says it is waiting")
        down = false
        m.flushQueue()
        assertTrue(m.queue.items().isEmpty(), "sent when the memory came back")
        assertFalse(m.journalEntries.value.single().pending, "and the screen stops saying waiting")
    }

    @Test fun aRefusedEntryIsNotSavedNorShown() = runBlocking<Unit> {
        val (m, _) = memory(FakeGraph { _, _, w -> if (w) throw GraphException("constraint violated") else qr(emptyList()) })
        val r = m.journal("x", emptyList(), "private", "app")
        assertFalse(r.ok)
        assertTrue("refused" in r.text, r.text)
        assertTrue(m.journalEntries.value.isEmpty() && m.queue.items().isEmpty())
    }

    @Test fun withNoMemoryConnectionNothingIsWrittenAndTheReplySaysSo() = runBlocking<Unit> {
        val (m, graph) = memory(ready = false)
        val r = m.journal("x", emptyList(), "private", "app")
        assertFalse(r.ok)
        assertTrue("not connected" in r.text, r.text)
        assertTrue(graph.calls.isEmpty() && m.journalEntries.value.isEmpty())
        assertFalse(m.journal("   ", emptyList(), "private", "app").ok, "nothing to write")
    }

    @Test fun readingTheJournalFillsTheScreenKeepsWaitingEntriesFirstAndSurvivesARestart() = runBlocking<Unit> {
        val rows = qr(
            listOf("id", "words", "at_ms", "mood", "vis", "sorted", "filed_as", "reading"),
            listOf("j1", "Old entry", 10L, listOf("calm"), "private", true, listOf("Rest helps"), listOf("steady")),
            listOf("j2", "Newer entry", 20L, emptyList<String>(), "vault", false, emptyList<String>(), emptyList<String>()),
        )
        var down = false
        val graph = FakeGraph { s, _, w -> if (w) throw GraphException("offline", unreachable = true) else if (s == JournalReader.QUERY) { if (down) throw GraphException("offline", unreachable = true) else rows } else qr(emptyList()) }
        val (m, _) = memory(graph)
        m.journal("Waiting one", emptyList(), "private", "app")
        assertTrue(m.refreshJournal())
        assertEquals(listOf("Waiting one", "Old entry", "Newer entry"), m.journalEntries.value.map { it.text })
        val old = m.journalEntries.value[1]
        assertTrue(old.sorted && old.filedAs == listOf("Rest helps") && old.reading == "steady")
        assertEquals("vault", m.journalEntries.value[2].visibility)
        down = true
        assertFalse(m.refreshJournal(), "an unreachable memory keeps what the screen shows")
        assertEquals(3, m.journalEntries.value.size)
        // A new run of the app opens the screen from the file, with the waiting entry from the outbox.
        val again = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = false }
        assertEquals(listOf("Waiting one", "Old entry", "Newer entry"), again.journalEntries.value.map { it.text })
    }

    @Test fun deletingAnEntryRemovesItAndItsReadings() = runBlocking<Unit> {
        val (m, graph) = memory()
        val id = m.journal("To forget", emptyList(), "private", "app").id!!
        val r = m.deleteJournal(id)
        assertTrue(r.ok && r.text == "Deleted.", r.text)
        val w = graph.calls.single { it.third && "DETACH DELETE e" in it.first }
        assertEquals(id, w.second["id"]!!.jsonPrimitive.content)
        assertTrue(m.journalEntries.value.isEmpty())
    }

    @Test fun anEntryThatNeverReachedTheMemoryIsOnlyTakenOutOfTheOutbox() = runBlocking<Unit> {
        val (m, graph) = memory(FakeGraph { _, _, w -> if (w) throw GraphException("offline", unreachable = true) else qr(emptyList()) })
        val id = m.journal("Never sent", emptyList(), "private", "app").id!!
        assertEquals(1, m.queue.items().size)
        val r = m.deleteJournal(id)
        assertTrue(r.ok && "had not reached your memory" in r.text, r.text)
        assertTrue(m.queue.items().isEmpty() && m.journalEntries.value.isEmpty())
        assertEquals(1, graph.calls.count { it.third }, "no second write: the delete never went to the graph")
    }

    @Test fun aDeletionWhileOfflineWaitsAndTheEntryStaysHidden() = runBlocking<Unit> {
        var down = false
        val (m, _) = memory(FakeGraph { _, _, w -> if (!w) qr(emptyList()) else if (down) throw GraphException("offline", unreachable = true) else qr(listOf("id"), listOf("row")) })
        val id = m.journal("To forget later", emptyList(), "private", "app").id!!
        down = true
        val r = m.deleteJournal(id)
        assertTrue(r.ok && r.queued, r.text)
        assertEquals("journal-delete", m.queue.items().single().kind)
        assertTrue(m.journalEntries.value.isEmpty())
        // A read that still returns the entry does not bring it back while its deletion waits.
        val shown = JournalReader.merge(listOf(com.kbhatiya999.jarvis.core.memory.local.JournalEntry(id, "To forget later", 1L)), m.queue.items())
        assertTrue(shown.isEmpty())
    }

    @Test fun sortingTheJournalGoesToGeminiAloneAndNeedsNoModel() = runBlocking<Unit> {
        val host = FakeHost()
        val (m, graph) = memory(host = host)
        val note = m.sortJournalInGemini()
        assertEquals("Copied (fake).", note)
        assertTrue(Memory.JOURNAL_SORT_REQUEST in host.prompts.single().first, host.prompts.single().first)
        assertTrue(graph.calls.isEmpty(), "the phone sorts nothing")
    }

    @Test fun theWordsOfAnEntryNeverReachAModelsPromptOrTheWordSearch() = runBlocking<Unit> {
        val (m, _) = memory()
        m.workingSet.value = WorkingSetReader.fromRow(mapOf("ready" to json(1)), 1L, "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}", "UTC")
        m.journal("xyzzy plugh frobnicate", emptyList(), "private", "app")
        val ws = assertNotNull(m.workingSet.value)
        assertFalse("xyzzy" in WorkingSetReader.render(ws, { "t" }, privateAllowed = true))
        assertTrue(m.searchHere("xyzzy plugh frobnicate", privateAllowed = true).isEmpty(), "the phone's word search does not index the journal")
        assertTrue(EditCandidates.build(ws, m.searchHere("xyzzy", privateAllowed = true), privateAllowed = true).none { "xyzzy" in it.title })
    }
}
