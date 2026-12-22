package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetStore
import dev.freellm.ChatMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core working-set parsing, journal/private privacy, persistence, and cross-database isolation (wall ON). */
class WorkingSetTest {
    private val t0 = 1_800_000_000_000L

    private fun row(): Map<String, JsonElement> = mapOf(
        "ready" to json(1), "name" to json("kb"), "timezone" to json("Asia/Kolkata"), "language" to json("en-IN"),
        "moves" to json(listOf(
            mapOf("move" to "m1", "action" to "check-in", "reason" to "see if the form is ready", "due_ms" to t0 + 3_600_000, "about_id" to "w-form", "about" to "Submit the form", "vis" to "normal", "by" to "gemini:4"),
            mapOf("move" to "m2", "action" to "coach-toward", "reason" to "call mom", "due_ms" to t0 + 600_000, "about_id" to "w-mom", "about" to "Call Mom", "vis" to "private", "by" to "phone-skill"),
        )),
        "nudges" to json(listOf(
            mapOf("about_id" to "w-form", "about" to "Submit the form", "due_ms" to t0 + 3_600_000, "vis" to "normal"),
            mapOf("about_id" to "w-bike", "about" to "Fix the bike", "due_ms" to t0 + 7_200_000, "vis" to "normal"),
        )),
        "deadlines" to json(listOf(mapOf("id" to "w-form", "title" to "Submit the form", "due_ms" to t0 + 5 * 3_600_000, "hard" to true, "crit" to 2, "vis" to "normal"))),
        "unsorted_raw" to json(12), "unsorted_inbox" to json(3), "oldest_ms" to json(t0 - 2 * 86_400_000L),
        "gemini_by" to json("gemini:3"),
    )

    @Test fun oneRowBecomesWhatJarvisKnows() {
        val ws = WorkingSetReader.fromRow(row(), t0, "api:x", "UTC")
        assertTrue(ws.ready); assertEquals("kb", ws.profile["name"]); assertEquals("Asia/Kolkata", ws.tz)
        assertEquals(listOf("w-mom", "w-form", "w-bike"), ws.intentions.map { it.aboutId })
        assertEquals(12, ws.unsortedRaw); assertEquals(3, ws.unsortedInbox)
        assertEquals("3", ws.geminiSkillVersion)
    }

    @Test fun theJournalIsOnlyCountedAndNeverRendered() {
        val ws = WorkingSetReader.fromRow(row() + mapOf("unsorted_journal" to json(4), "last_journal_ms" to json(t0 - 3_600_000)), t0, "api:x", "UTC")
        assertEquals(4, ws.unsortedJournal); assertEquals(t0 - 3_600_000, ws.lastJournalMs)
        assertFalse("journal" in WorkingSetReader.render(ws, { "t" }, privateAllowed = true).lowercase())
        val journalLines = WorkingSetReader.QUERY.lines().filter { "journal" in it }
        assertTrue(journalLines.isNotEmpty() && journalLines.none { ".title" in it })
        assertTrue("<> 'vault'" in WorkingSetReader.QUERY.substringAfter("type: 'journal'").substringBefore("AS unsorted_journal"))
    }

    @Test fun aThirdPartyNeverSeesPrivateItems() {
        val ws = WorkingSetReader.fromRow(row(), t0, "api:x", "UTC")
        val text = WorkingSetReader.render(ws, { "t" }, privateAllowed = false)
        assertFalse("Call Mom" in text)
        assertTrue("Submit the form" in text)
    }

    @Test fun itSurvivesARestartAndIsIgnoredForAnotherDatabase() = runBlocking {
        val platform = FakePlatform()
        val jarvis = Jarvis.fresh(platform)
        platform.files.remove(WorkingSetStore.FILE)
        val graph = FakeGraph { s, _, _ -> if (s == WorkingSetReader.QUERY) qr(row().keys.toList(), row().values.toList()) else qr(emptyList()) }
        val m = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = true }
        m.settings.offloadFirst = false; m.settings.clearWaiting()
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply { connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://one.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true }
        val ws = m.refreshWorkingSet()
        assertNotNull(ws)
        assertEquals(3, ws.intentions.size)
        val again = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = true }
        assertEquals(ws.intentions, again.currentWorkingSet()?.intentions)
        again.settings.neo4jUrl = "neo4j+s://other.databases.neo4j.io"; again.settings.neo4jPassword = "pw"
        assertNull(again.currentWorkingSet())
    }

    @Test fun aRunIsGivenWhatIsKnownAndDoesNotReadTheProfileAgain() = runBlocking {
        val platform = FakePlatform()
        val jarvis = Jarvis.fresh(platform)
        platform.files.remove(WorkingSetStore.FILE)
        val graph = FakeGraph { s, _, _ -> if (s == WorkingSetReader.QUERY) qr(row().keys.toList(), row().values.toList()) else qr(emptyList()) }
        val chat = FakeChat(say("Your form check is at the top of the hour."))
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = true }
        m.settings.offloadFirst = false; m.settings.clearWaiting()
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://one.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true
            powerful = false; resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY); geminiQuotaUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        m.refreshWorkingSet()
        graph.calls.clear()
        m.ask("what's next?", Source.TEXT)
        val system = (chat.seen.single().first() as ChatMessage.System).text
        assertTrue("PLANNED (a filtered window, not the truth) (read" in system && "Submit the form" in system)
        assertTrue(graph.calls.none { it.first == SkillText.PROFILE_QUERY })
        assertTrue("name kb" in system)
    }
}
