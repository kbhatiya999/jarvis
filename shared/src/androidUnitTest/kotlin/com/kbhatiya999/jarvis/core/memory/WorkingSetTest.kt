package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetStore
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

/** What Jarvis already knows, kept on the phone: one read, a plain rendering, privacy kept, never trusted across databases. */
class WorkingSetTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform
    private val t0 = 1_800_000_000_000L

    private fun row(): Map<String, JsonElement> = mapOf(
        "ready" to json(1), "name" to json("kb"), "timezone" to json("Asia/Kolkata"), "language" to json("en-IN"),
        "moves" to json(listOf(
            mapOf("move" to "m1", "action" to "check-in", "reason" to "see if the form is ready", "due_ms" to t0 + 3_600_000, "about_id" to "w-form", "about" to "Submit the form", "vis" to "normal", "by" to "gemini:4"),
            mapOf("move" to "m2", "action" to "coach-toward", "reason" to "call mom", "due_ms" to t0 + 600_000, "about_id" to "w-mom", "about" to "Call Mom", "vis" to "private", "by" to "phone-skill"),
        )),
        "nudges" to json(listOf(
            mapOf("about_id" to "w-form", "about" to "Submit the form", "due_ms" to t0 + 3_600_000, "vis" to "normal"), // same as m1: not counted twice
            mapOf("about_id" to "w-bike", "about" to "Fix the bike", "due_ms" to t0 + 7_200_000, "vis" to "normal"),
        )),
        "deadlines" to json(listOf(mapOf("id" to "w-form", "title" to "Submit the form", "due_ms" to t0 + 5 * 3_600_000, "hard" to true, "crit" to 2, "vis" to "normal"))),
        "hurdles" to json(listOf(mapOf("hurdle" to "Phone distraction", "want" to "Submit the form", "due_ms" to t0 + 5 * 3_600_000, "ways" to listOf("Timer focus"), "vis" to "normal"))),
        "fresh" to json(listOf(mapOf("id" to "e1", "words" to "I keep checking my phone", "at_ms" to t0 - 600_000, "sorted" to false, "vis" to "normal"))),
        "unsorted_raw" to json(12), "unsorted_inbox" to json(3), "oldest_ms" to json(t0 - 2 * 86_400_000L),
        "state" to json(listOf(mapOf("slot" to "focus", "value" to "do not disturb", "until_ms" to t0 + 1_800_000))),
        "gemini_by" to json("gemini:3"),
    )

    @Test fun oneRowBecomesWhatJarvisKnows() {
        val ws = WorkingSetReader.fromRow(row(), t0, "api:x", "UTC")
        assertTrue(ws.ready); assertEquals("kb", ws.profile["name"]); assertEquals("Asia/Kolkata", ws.tz, "the profile's timezone wins")
        assertEquals(listOf("w-mom", "w-form", "w-bike"), ws.intentions.map { it.aboutId }, "soonest first, a want's own nudge time counted once")
        assertEquals(12, ws.unsortedRaw); assertEquals(3, ws.unsortedInbox)
        assertEquals("3", ws.geminiSkillVersion, "Gemini still runs version 3 of the skill")
    }

    @Test fun theModelReadsItInPlainLinesWithTheTimeItWasRead() {
        val ws = WorkingSetReader.fromRow(row(), t0, "api:x", "UTC")
        val text = WorkingSetReader.render(ws, { "t+${(it - t0) / 60_000}m" }, privateAllowed = true)
        assertTrue(text.startsWith("(read t+0m)"), text)
        for (part in listOf("Talks you planned:", "check-in about \"Submit the form\" (id w-form): see if the form is ready", "Deadlines close: \"Submit the form\" due t+300m (hard)",
            "\"Phone distraction\" blocks \"Submit the form\"", "ways through: \"Timer focus\"", "Said lately: \"I keep checking my phone\" (t+-10m, not filed yet)",
            "Unsorted: 12 raw, 3 in the inbox", "Now: focus do not disturb until t+30m", "\"Call Mom\"")) {
            assertTrue(part in text, "missing: $part\n$text")
        }
    }

    @Test fun aThirdPartyNeverSeesPrivateItems() {
        val ws = WorkingSetReader.fromRow(row(), t0, "api:x", "UTC")
        val text = WorkingSetReader.render(ws, { "t" }, privateAllowed = false)
        assertFalse("Call Mom" in text, "a private want is withheld, as the graph tools withhold it")
        assertTrue("Submit the form" in text)
    }

    @Test fun nothingToSayIsSaidPlainly() {
        val ws = WorkingSetReader.fromRow(mapOf("ready" to json(1)), t0, "api:x", "UTC")
        assertTrue(WorkingSetReader.render(ws, { "t" }, true).endsWith("Nothing planned, due or recent."))
    }

    @Test fun itSurvivesARestartAndIsIgnoredForAnotherDatabase() = runBlocking {
        platform.files.remove(WorkingSetStore.FILE)
        val graph = FakeGraph { s, _, _ -> if (s == WorkingSetReader.QUERY) qr(row().keys.toList(), row().values.toList()) else qr(emptyList()) }
        val m = Memory(jarvis, graph, FakeChat())
        m.settings.offloadFirst = false; m.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply { connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://one.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true }
        val ws = m.refreshWorkingSet()
        assertNotNull(ws)
        assertEquals(2 + 1, ws.intentions.size)
        val again = Memory(jarvis, graph, FakeChat())
        assertEquals(ws.intentions, again.currentWorkingSet()?.intentions, "read back from the phone's file after a restart")
        again.settings.neo4jUrl = "neo4j+s://other.databases.neo4j.io"; again.settings.neo4jPassword = "pw"
        assertNull(again.currentWorkingSet(), "a copy read from another database is not trusted")
        again.settings.neo4jUrl = "neo4j+s://one.databases.neo4j.io"; again.settings.neo4jPassword = "pw"
    }

    @Test fun aRunIsGivenWhatIsKnownAndDoesNotReadTheProfileAgain() = runBlocking {
        platform.files.remove(WorkingSetStore.FILE)
        val graph = FakeGraph { s, _, _ -> if (s == WorkingSetReader.QUERY) qr(row().keys.toList(), row().values.toList()) else qr(emptyList()) }
        val chat = FakeChat(say("Your form check is at the top of the hour."))
        val m = Memory(jarvis, graph, chat)
        m.settings.offloadFirst = false; m.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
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
        assertTrue("WHAT YOU ALREADY KNOW (read" in system && "Submit the form" in system, "the model starts from what the phone knows")
        assertTrue(graph.calls.none { it.first == SkillText.PROFILE_QUERY }, "the profile came from the working set: ${graph.calls.map { it.first.take(40) }}")
        assertTrue("name kb" in system)
    }
}
