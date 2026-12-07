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
import dev.freellm.ChatMessage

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

    /** 09/1.5: only a count and a time come out of the journal; its words are never in the working set, vault entries are not counted, and the model's lines do not mention it. */
    @Test fun theJournalIsOnlyCountedAndNeverRendered() {
        val ws = WorkingSetReader.fromRow(row() + mapOf("unsorted_journal" to json(4), "last_journal_ms" to json(t0 - 3_600_000)), t0, "api:x", "UTC")
        assertEquals(4, ws.unsortedJournal); assertEquals(t0 - 3_600_000, ws.lastJournalMs)
        assertEquals(0, WorkingSetReader.fromRow(row(), t0, "api:x", "UTC").unsortedJournal, "a row saved before the journal has none")
        assertNull(WorkingSetReader.fromRow(row(), t0, "api:x", "UTC").lastJournalMs)
        assertFalse("journal" in WorkingSetReader.render(ws, { "t" }, privateAllowed = true).lowercase())
        val journalLines = WorkingSetReader.QUERY.lines().filter { "journal" in it }
        assertTrue(journalLines.isNotEmpty() && journalLines.none { ".title" in it }, "the read never selects an entry's words: $journalLines")
        assertTrue("<> 'vault'" in WorkingSetReader.QUERY.substringAfter("type: 'journal'").substringBefore("AS unsorted_journal"), "vault entries are not counted")
    }

    /** 09/3.4: Today lists routines, deadlines and appointments from the cache without a JSON of its own. */
    @Test fun routinesDeadlinesAndAppointmentsComeOutTyped() {
        val ws = WorkingSetReader.fromRow(
            row() + mapOf(
                "routines" to json(listOf(
                    mapOf("id" to "r1", "title" to "Gym", "essential" to true, "win_start" to 420, "win_end" to 540, "reported" to null, "vis" to "normal"),
                    mapOf("id" to "r2", "title" to "Read", "essential" to false, "reported" to "done", "vis" to "private"),
                    mapOf("title" to "no id is left out"),
                )),
                "appointments" to json(listOf(mapOf("title" to "Dentist", "at_ms" to t0 + 3_600_000, "vis" to "normal"))),
            ),
            t0, "api:x", "UTC",
        )
        assertEquals(listOf("r1", "r2"), ws.routines.map { it.id })
        assertTrue(ws.routines[0].essential && ws.routines[0].reported == null && ws.routines[0].winStart == 420L)
        assertEquals("done", ws.routines[1].reported); assertEquals("private", ws.routines[1].visibility)
        assertEquals(listOf("Submit the form"), ws.deadlines.map { it.title })
        assertTrue(ws.deadlines.single().hard && ws.deadlines.single().dueMs == t0 + 5 * 3_600_000)
        assertEquals(listOf("Dentist"), ws.appointments.map { it.title })
    }

    @Test fun theModelReadsItInPlainLinesWithTheTimeItWasRead() {
        val ws = WorkingSetReader.fromRow(row(), t0, "api:x", "UTC")
        val text = WorkingSetReader.render(ws, { "t+${(it - t0) / 60_000}m" }, privateAllowed = true)
        assertTrue(text.startsWith("(read t+0m; a filtered window"), text)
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
        assertTrue(WorkingSetReader.render(ws, { "t" }, true).endsWith("Nothing planned, due or recent in this window."))
    }

    @Test fun itSurvivesARestartAndIsIgnoredForAnotherDatabase() = runBlocking {
        platform.files.remove(WorkingSetStore.FILE)
        val graph = FakeGraph { s, _, _ -> if (s == WorkingSetReader.QUERY) qr(row().keys.toList(), row().values.toList()) else qr(emptyList()) }
        val m = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = false }
        m.settings.offloadFirst = false; m.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply { connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://one.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true }
        val ws = m.refreshWorkingSet()
        assertNotNull(ws)
        assertEquals(2 + 1, ws.intentions.size)
        val again = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = false }
        assertEquals(ws.intentions, again.currentWorkingSet()?.intentions, "read back from the phone's file after a restart")
        again.settings.neo4jUrl = "neo4j+s://other.databases.neo4j.io"; again.settings.neo4jPassword = "pw"
        assertNull(again.currentWorkingSet(), "a copy read from another database is not trusted")
        again.settings.neo4jUrl = "neo4j+s://one.databases.neo4j.io"; again.settings.neo4jPassword = "pw"
    }

    @Test fun aRunIsGivenWhatIsKnownAndDoesNotReadTheProfileAgain() = runBlocking {
        platform.files.remove(WorkingSetStore.FILE)
        val graph = FakeGraph { s, _, _ -> if (s == WorkingSetReader.QUERY) qr(row().keys.toList(), row().values.toList()) else qr(emptyList()) }
        val chat = FakeChat(say("Your form check is at the top of the hour."))
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = false }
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
        assertTrue("PLANNED (a filtered window, not the truth) (read" in system && "Submit the form" in system, "the model starts from the plan, labelled as a filtered window")
        assertTrue(graph.calls.none { it.first == SkillText.PROFILE_QUERY }, "the profile came from the working set: ${graph.calls.map { it.first.take(40) }}")
        assertTrue("name kb" in system)
    }

    @Test fun theVoiceModelGetsOnlyThePlannedTalksLabelledAsAFilteredWindow() {
        val ws = WorkingSetReader.fromRow(row(), t0, "api:x", "UTC")
        val text = WorkingSetReader.render(ws, { "t+${(it - t0) / 60_000}m" }, privateAllowed = true, planOnly = true)
        assertTrue(text.startsWith("(read t+0m; a filtered window"), text)
        assertTrue("Talks you planned:" in text, text)
        for (not in listOf("Deadlines close:", "Appointments:", "Routines due today:", "Hurdles:", "Said lately:", "Unsorted:")) assertFalse(not in text, "how things stand is not given to the voice model: $not")
    }

    @Test fun todayHorizonAndPersonAnchorsAreReadAndMergedOverBasics() {
        assertTrue("OR coalesce(n.horizon, '') = 'today'" in WorkingSetReader.QUERY)
        assertTrue("time_anchor: n.time_anchor" in WorkingSetReader.QUERY)
        assertTrue("p.anchors AS person_anchors" in WorkingSetReader.QUERY)
        assertTrue("[..30] AS deadlines" in WorkingSetReader.QUERY)

        val payload = """{"anchors":[{"label":"wake","at":"08:30","kind":"wake"},{"label":"office","at":"10:30","kind":"start"}]}"""
        val personAnchors = Basics.anchorsToJson(listOf(Basics.Anchor("Wake", 7 * 60 + 45, "wake")))
        val ws = WorkingSetReader.fromRow(
            row() + mapOf(
                "basics_payload" to json(payload),
                "person_anchors" to json(personAnchors),
                "deadlines" to json(listOf(
                    mapOf("id" to "w-today", "title" to "Write spec", "due_ms" to null, "hard" to false, "crit" to 1, "horizon" to "today", "time_anchor" to "morning", "vis" to "normal"),
                )),
            ),
            t0, "api:x", "UTC",
        )
        assertEquals(1, ws.personAnchors.size)
        assertEquals(7 * 60 + 45, ws.anchors.first { it.kind == "wake" }.atMin, "person_anchors overrides Basics.payload")
        assertEquals(10 * 60 + 30, ws.anchors.first { it.kind == "start" }.atMin)
        val mergedWithPhone = ws.mergedAnchors(listOf(Basics.Anchor("wake", 7 * 60, "wake")))
        assertEquals(7 * 60, mergedWithPhone.first { it.kind == "wake" }.atMin, "phone anchor overrides remote person_anchors")

        val d = ws.deadlines.single()
        assertEquals("today", d.horizon)
        assertEquals("morning", d.timeAnchor)
        val rendered = WorkingSetReader.render(ws, { "t" }, privateAllowed = true)
        assertTrue("\"Write spec\" for today" in rendered, rendered)
    }

    @Test fun appointmentEndMsAndDeadlineNudgeWindowMsAreReadAndParsed() {
        assertTrue("end_ms: CASE WHEN n.ends_at IS :: ZONED DATETIME THEN n.ends_at.epochMillis END" in WorkingSetReader.QUERY)
        assertTrue("win_ms: CASE WHEN n.window_end IS :: ZONED DATETIME THEN n.window_end.epochMillis END" in WorkingSetReader.QUERY)
        val ws = WorkingSetReader.fromRow(
            row() + mapOf(
                "appointments" to json(listOf(
                    mapOf("id" to "a1", "title" to "Dentist", "at_ms" to t0 + 3_600_000, "end_ms" to t0 + 5_400_000, "vis" to "normal"),
                )),
                "deadlines" to json(listOf(
                    mapOf("id" to "w1", "title" to "Submit", "due_ms" to t0 + 7_200_000, "hard" to true, "win_ms" to t0 + 4_200_000, "vis" to "normal"),
                )),
            ),
            t0, "api:x", "UTC",
        )
        assertEquals(t0 + 5_400_000, ws.appointments.single().endMs)
        assertEquals(t0 + 4_200_000, ws.deadlines.single().nudgeWindowMs)
    }

}
