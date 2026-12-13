package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.ChatMessage
import dev.freellm.ChatReply
import dev.freellm.LlmException
import dev.freellm.ToolCall

/**
 * The edit lane: "move the device purchase to later" is ONE cheap request in which a model reads the words into a tool call, and the phone writes the change itself with the skill's own
 * write shapes. No Cypher from the model, no second request, no offload card; the cache shows it at once; an unreachable memory keeps the write in the queue.
 */
class EditLaneTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val clock get() = jarvis.agent.clock

    private fun anyWrite(s: String, p: JsonObject, w: Boolean) = if (w) qr(listOf("id"), listOf("row-1")) else qr(emptyList())

    private fun memory(chat: FakeChat, graph: FakeGraph = FakeGraph(::anyWrite), host: FakeHost = FakeHost()): Triple<Memory, FakeGraph, FakeHost> {
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = false }
        m.handOffHost = host
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            powerful = false; skillAdded = false; offloadFirst = true; quietUntil = 0L
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            clearWaiting(); clearPendingHandOffs(); setDeferred(emptyList()); geminiQuotaUntil = 0L
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
        }
        jarvis.saveApiKey("gemini-test-key")
        return Triple(m, graph, host)
    }

    private fun fresh(id: String, words: String) = JsonObject(mapOf("id" to JsonPrimitive(id), "words" to JsonPrimitive(words), "at_ms" to JsonPrimitive(1_000L), "sorted" to JsonPrimitive(false), "vis" to JsonPrimitive("normal")))

    private fun workingSet(m: Memory, intentions: List<Intention> = emptyList(), fresh: List<JsonObject> = emptyList()): WorkingSet {
        val ws = WorkingSet(
            readAt = 1L, connection = "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}", tz = "Asia/Kolkata", ready = true,
            profile = mapOf("name" to "kb", "timezone" to "Asia/Kolkata"), intentions = intentions,
            sections = JsonObject(mapOf("fresh" to JsonArray(fresh))), unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null,
        )
        m.workingSet.value = ws
        return ws
    }

    private val in3h get() = clock.describe(System.currentTimeMillis() + 3 * 3_600_000L)
    private fun local(hoursAhead: Int): String {
        val ms = System.currentTimeMillis() + hoursAhead * 3_600_000L
        return "${clock.localDate(ms)}T" + "%02d:%02d".format((ms / 3_600_000L + 5) % 24, 30)
    }

    // ---- the typical request

    @Test fun movingAPlannedThingToLaterIsOneRequestAndNoCard() = runBlocking<Unit> {
        val at = "2099-01-01T18:00"
        val chat = FakeChat(call("postpone", "id" to "w1", "until" to at, "reason" to "later"))
        val (m, graph, host) = memory(chat)
        workingSet(m, listOf(Intention("w1", "Device purchase", System.currentTimeMillis() + 600_000L, "remind", "buy it", "m1")))
        val a = m.ask("move the device purchase to later", Source.TEXT)
        assertIs<Answer.Replied>(a)
        assertTrue(a.text.startsWith("Moved “Device purchase” to "), a.text)
        assertTrue(a.wrote)
        assertEquals(1, chat.models.size, "one request, nothing in front of it and nothing after")
        assertTrue(m.settings.waiting().isEmpty() && host.prompts.isEmpty(), "no Gemini card, nothing copied")
        val write = graph.calls.single { it.third && "w.next_nudge_at = " in it.first && "w.window_end = " in it.first }
        assertFalse(":Event" in write.first || "nudge_snoozed" in write.first, write.first)
        assertEquals("w1", write.second["want"]!!.jsonPrimitive.content)
        assertEquals(clock.parseLocal(at).toString(), write.second["atMs"]!!.jsonPrimitive.content)
        assertEquals("remind", write.second["action"]!!.jsonPrimitive.content, "the old step's action is kept")
        assertFalse("randomUUID" in write.first || "<the time>" in write.first || "{{" in write.first, write.first)
        // Today shows it at once
        assertEquals(clock.parseLocal(at), m.workingSet.value!!.intentions.single().dueMs)
        assertTrue(chat.seen.single().first().let { it is ChatMessage.System && "ON THE PHONE (you read one request" in it.text && "device purchase" in it.text.lowercase() })
    }

    @Test fun theLanesPromptIsSmallAndHoldsNoQueriesOrShapes() = runBlocking<Unit> {
        val chat = FakeChat(call("postpone", "id" to "w1", "until" to "2099-01-01T18:00", "reason" to "later"))
        val (m, _, _) = memory(chat)
        workingSet(m, listOf(Intention("w1", "Device purchase", System.currentTimeMillis() + 600_000L, "remind", "", "m1")))
        m.ask("move the device purchase to later", Source.TEXT)
        val system = (chat.seen.single().first() as ChatMessage.System).text
        assertTrue(system.length < 7_400, "${system.length} chars")
        assertFalse("THE QUERIES" in system || "Write shapes:" in system || "write-cypher" in system)
        assertEquals(listOf("postpone", "mark", "remind", "working_on_it", "cancel_talk", "quiet_until", "journal", "show_screen", "reorganise", "brief", "truth", "plan", "day_ripple", "note", "offload"), EditTools.all.map { it.name })
    }

    @Test fun twoItemsThatFitMakeItAskOneShortQuestionAndWriteNothing() = runBlocking<Unit> {
        val chat = FakeChat(say("Which one: the device purchase or the phone plan?"))
        val (m, graph, _) = memory(chat)
        workingSet(m, listOf(Intention("w1", "Device purchase", 5_000L), Intention("w2", "Phone plan", 6_000L)))
        val a = m.ask("push that to later", Source.TEXT)
        assertEquals(Answer.Replied("Which one: the device purchase or the phone plan?", false), a)
        assertTrue(graph.calls.none { it.third }, "nothing was written")
    }

    @Test fun anIdTheModelMadeUpIsNotWrittenToAndTheUserIsAsked() = runBlocking<Unit> {
        val (m, graph, _) = memory(FakeChat(call("postpone", "id" to "made-up", "until" to "2099-01-01T18:00", "reason" to "later")))
        workingSet(m, listOf(Intention("w1", "Device purchase", 5_000L)))
        val a = m.ask("move it to later", Source.TEXT) as Answer.Replied
        assertTrue("could not tell which item" in a.text && !a.wrote, a.text)
        assertTrue(graph.calls.none { it.third })
    }

    @Test fun aTimeThatHasPassedOrCannotBeReadIsRefusedAndNothingIsWritten() = runBlocking<Unit> {
        for (bad in listOf("1990-01-01T10:00", "tomorrow")) {
            val (m, graph, _) = memory(FakeChat(call("postpone", "id" to "w1", "until" to bad, "reason" to "later")))
            workingSet(m, listOf(Intention("w1", "Device purchase", 5_000L)))
            val a = m.ask("move it", Source.TEXT) as Answer.Replied
            assertFalse(a.wrote, bad); assertTrue(graph.calls.none { it.third }, bad)
        }
    }

    // ---- a thing that was only said

    @Test fun somethingOnlySaidIsFiledAsATaskAndPlannedInTheSameRequest() = runBlocking<Unit> {
        val chat = FakeChat(call("remind", "text" to "call about the device purchase", "at" to "2099-01-01T18:00", "about" to "e-said-1"))
        val (m, graph, _) = memory(chat)
        workingSet(m, fresh = listOf(fresh("e-said-1", "I got a call about the device purchase")))
        val a = m.ask("move the device purchase to later", Source.TEXT) as Answer.Replied
        assertTrue(a.text.startsWith("I will remind you at "), a.text)
        assertEquals(1, chat.models.size)
        val writes = graph.calls.filter { it.third }.map { it.first to it.second }
        val file = writes.first { "(n:Task:Want:Note" in it.first }
        assertEquals("e-said-1", file.second["event"]!!.jsonPrimitive.content, "filed FROM the words that were said")
        assertTrue("-[:FROM]->(e)" in file.first && "-[:IN]->" !in file.first, "in the inbox")
        val plan = writes.first { "next_nudge_at" in it.first && "'nudge_snoozed'" !in it.first }
        assertEquals(file.second["id0"]!!.jsonPrimitive.content, plan.second["want"]!!.jsonPrimitive.content, "the step is on the task just filed")
        assertEquals("remind", plan.second["action"]!!.jsonPrimitive.content)
        // 12/4.1: the reminder is also an exact phone timer tied to that step, and the planner leaves the step to it.
        val armed = jarvis.agent.timedReminders.pending().single { it.aboutId == file.second["id0"]!!.jsonPrimitive.content } // the store is shared by the tests of this class
        assertEquals(file.second["id0"]!!.jsonPrimitive.content, armed.aboutId)
        assertTrue(armed.moveId != null && armed.moveId in jarvis.agent.timedReminders.exactMoveIds())
    }

    @Test fun aNewReminderWithNothingPlannedCapturesTheWordsFirst() = runBlocking<Unit> {
        val (m, graph, _) = memory(FakeChat(call("remind", "text" to "call Mom", "at" to "2099-01-01T18:00")))
        workingSet(m)
        m.settings.graphReady = true
        val a = m.ask("remind me to call Mom at six", Source.TEXT) as Answer.Replied
        assertTrue(a.wrote && a.text.startsWith("I will remind you at "), a.text)
        val order = graph.calls.filter { it.third }.map { c -> when { "type = 'said'" in c.first -> "capture"; "(n:Task:Want:Note" in c.first -> "file"; "next_nudge_at" in c.first -> "plan"; else -> "other" } }
        assertEquals(listOf("capture", "file", "plan", "other"), order, "the last write sets how the reminder repeats (14/5.4)")
    }

    // ---- cancel, mark, quiet, deep

    @Test fun cancellingAStepAndMarkingAResultUseTheSkillsOwnShapes() = runBlocking<Unit> {
        val (m, graph, _) = memory(FakeChat(ChatReply(null, listOf(
            ToolCall("c1", "cancel_talk", JsonObject(mapOf("id" to JsonPrimitive("w1")))),
            ToolCall("c2", "mark", JsonObject(mapOf("id" to JsonPrimitive("w2"), "outcome" to JsonPrimitive("done"), "note" to JsonPrimitive("kb said"))))))))
        workingSet(m, listOf(Intention("w1", "Device purchase", System.currentTimeMillis() + 60_000L), Intention("w2", "Gym", System.currentTimeMillis() + 90_000L)))
        val a = m.ask("forget the reminder for the device and the gym is done", Source.TEXT) as Answer.Replied
        // 09/2.6: the gym had a step planned, and it is done, so its reminder ends too: nothing is raised about it later.
        assertTrue("Cancelled the planned step for “Device purchase”." in a.text && "Marked “Gym” as done and ended its reminder." in a.text, a.text)
        assertEquals(2, graph.calls.count { it.third && "w.next_nudge_at = null" in it.first && "w.window_end = null" in it.first && ":Event" !in it.first }, "the cancelled step and the finished one")
        assertTrue(graph.calls.any { it.third && "e.type = \$outcome" in it.first })
        assertTrue(m.workingSet.value!!.intentions.isEmpty(), "both steps left the cache")
    }

    /** 09/2.6: only done and skipped end the reminder; a partial result leaves it. */
    @Test fun aPartialResultLeavesTheReminderInPlace() = runBlocking<Unit> {
        val (m, graph, _) = memory(FakeChat(call("mark", "id" to "w2", "outcome" to "partial", "note" to "half")))
        workingSet(m, listOf(Intention("w2", "Gym", System.currentTimeMillis() + 90_000L)))
        val a = m.ask("I did half of the gym", Source.TEXT) as Answer.Replied
        assertEquals("Marked “Gym” as partial.", a.text)
        assertTrue(graph.calls.none { it.third && "'dismissed'" in it.first })
        assertEquals(listOf("w2"), m.workingSet.value!!.intentions.map { it.aboutId })
    }

    /** 10/6: a message the model reads as a journal entry is not written: the person is asked Private, Normal or Not a journal, and the words wait (and survive a restart). */
    @Test fun aJournalRequestWaitsForThePersonsAnswerAndThenIsWrittenWithTheWordsAsGiven() = runBlocking<Unit> {
        val chat = FakeChat(call("journal", "text" to "A hard day at work", "mood" to "Tired, calm"))
        val (m, graph, _) = memory(chat)
        workingSet(m); m.settings.graphReady = true
        val a = m.ask("a hard day at work", Source.TEXT) as Answer.Replied
        assertFalse(a.wrote, "nothing is written before the answer")
        assertTrue("Private, Normal, or Not a journal" in a.text, a.text)
        assertEquals(1, chat.models.size, "one request")
        assertTrue(graph.calls.none { it.third }, "no write at all yet")
        val ask = assertNotNull(m.journalAsk.value)
        assertEquals("A hard day at work", ask.text)
        assertNotNull(m.settings.journalAskJson, "kept on the phone, so a restart does not lose it")
        val line = m.answerJournalAsk(JournalChoice.NORMAL)
        assertTrue(line.startsWith("Written to your journal"), line)
        val write = graph.calls.single { it.third && "type: 'journal'" in it.first }
        assertEquals("A hard day at work", write.second["text"]!!.jsonPrimitive.content)
        assertEquals("[\"tired\",\"calm\"]", write.second["mood"].toString())
        assertEquals("chat", write.second["source"]!!.jsonPrimitive.content)
        assertEquals("normal", write.second["visibility"]!!.jsonPrimitive.content, "the person's choice")
        assertTrue(graph.calls.none { it.third && "type = 'said'" in it.first }, "the words are the entry: no second raw copy")
        assertNull(m.journalAsk.value); assertNull(m.settings.journalAskJson)
        assertEquals(1, m.workingSet.value!!.unsortedJournal, "Today counts it at once")
    }

    @Test fun privateIsWrittenAsPrivateAndNotAJournalBecomesANoteForGemini() = runBlocking<Unit> {
        val (m, graph, _) = memory(FakeChat(call("journal", "text" to "first words"), call("journal", "text" to "second words")))
        workingSet(m); m.settings.graphReady = true
        m.ask("first words", Source.TEXT)
        m.answerJournalAsk(JournalChoice.PRIVATE)
        assertEquals("private", graph.calls.single { it.third && "type: 'journal'" in it.first }.second["visibility"]!!.jsonPrimitive.content)
        m.ask("second words", Source.TEXT)
        val line = m.answerJournalAsk(JournalChoice.NOT_A_JOURNAL)
        assertTrue("Kept as a note" in line, line)
        assertEquals(1, graph.calls.count { it.third && "type: 'journal'" in it.first }, "no second journal entry")
        assertEquals(1, graph.calls.count { it.third && "type = 'said'" in it.first }, "kept as said")
        assertEquals(1, m.settings.waiting().size, "queued for Gemini")
        assertEquals("There is nothing waiting to be kept.", m.answerJournalAsk(JournalChoice.PRIVATE))
    }

    /** 09/2.4: a request to see a screen asks the app, once; a name that is no screen is refused in words. */
    @Test fun aScreenRequestIsOfferedToTheAppAndAnUnknownOneIsRefused() = runBlocking<Unit> {
        val (m, graph, _) = memory(FakeChat(call("show_screen", "screen" to "the Journal tab"), call("show_screen", "screen" to "the moon")))
        workingSet(m)
        val a = m.ask("open the journal", Source.TEXT) as Answer.Replied
        assertEquals("Opened the journal.", a.text)
        val req = assertNotNull(m.screenRequest.value)
        assertEquals("journal", req.screen)
        m.screenRequestHandled(req)
        assertNull(m.screenRequest.value, "the app clears it once it has gone there")
        val b = m.ask("open the moon", Source.TEXT) as Answer.Replied
        assertTrue(b.text.startsWith("I do not have a screen called"), b.text)
        assertNull(m.screenRequest.value)
        assertTrue(graph.calls.none { it.third }, "showing a screen writes nothing")
    }

    /** 09/2.2: with no memory connection nothing is written and the reply says so, never "written". */
    @Test fun aJournalWithNoMemoryConnectionIsNeverReportedAsWritten() = runBlocking<Unit> {
        val (m, graph, _) = memory(FakeChat(call("journal", "text" to "a thought")))
        workingSet(m); m.settings.graphReady = false
        m.ask("journal: a thought", Source.TEXT)
        val line = m.answerJournalAsk(JournalChoice.PRIVATE)
        assertTrue("not connected" in line, line)
        assertNotNull(m.journalAsk.value, "refused: the words stay, so the person can answer again when connected")
        assertTrue(graph.calls.none { it.third })
    }

    @Test fun aWriteTheMemoryRefusesOrDoesNotMatchIsNeverReportedAsDone() = runBlocking<Unit> {
        val none = FakeGraph { _, _, _ -> qr(emptyList()) }
        val (m, _, _) = memory(FakeChat(call("postpone", "id" to "w1", "until" to "2099-01-01T18:00", "reason" to "later")), none)
        workingSet(m, listOf(Intention("w1", "Device purchase", 5_000L)))
        val a = m.ask("later", Source.TEXT) as Answer.Replied
        assertFalse(a.wrote); assertTrue("could not find" in a.text && "nothing was changed" in a.text, a.text)
        val refused = FakeGraph { _, _, _ -> throw GraphException("Neo.ClientError.Statement.SyntaxError", unreachable = false) }
        val (m2, _, _) = memory(FakeChat(call("postpone", "id" to "w1", "until" to "2099-01-01T18:00", "reason" to "later")), refused)
        workingSet(m2, listOf(Intention("w1", "Device purchase", 5_000L)))
        val b = m2.ask("later", Source.TEXT) as Answer.Replied
        assertFalse(b.wrote); assertTrue("refused that change" in b.text, b.text)
    }

    @Test fun anUnreachableMemoryKeepsTheWriteInTheQueueAndSaysSo() = runBlocking<Unit> {
        val down = FakeGraph { _, _, _ -> throw GraphException("no route", unreachable = true) }
        val (m, _, _) = memory(FakeChat(call("postpone", "id" to "w-offline", "until" to "2099-01-01T18:00", "reason" to "later")), down)
        workingSet(m, listOf(Intention("w-offline", "Device purchase", 5_000L)))
        val before = m.queue.items().size
        val a = m.ask("later", Source.TEXT) as Answer.Replied
        assertTrue(a.wrote && "saved on the phone" in a.text, a.text)
        assertEquals(before + 1, m.queue.items().size)
        assertEquals(clock.parseLocal("2099-01-01T18:00"), m.workingSet.value!!.intentions.single().dueMs, "the cache already shows it")
        // the copy that already landed is refused by its unique id and counts as sent
        val landed = FakeGraph { _, _, _ -> throw GraphException("Node(7) already exists with label `Move` and property `id` = 'x'") }
        val r = m.queue.flush(landed)
        assertEquals(before + 1, r.sent, "a copy that already landed is sent, not retried: $r")
        assertEquals(0, m.queue.items().size)
    }

    @Test fun quietIsSetByTheLaneWithoutTheGraph() = runBlocking<Unit> {
        val (m, graph, _) = memory(FakeChat(call("quiet_until", "until" to "2099-01-01T10:00", "reason" to "not today")))
        val a = m.ask("leave me alone today", Source.TEXT) as Answer.Replied
        assertTrue(a.text.startsWith("Quiet until "), a.text)
        assertEquals(clock.parseLocal("2099-01-01T10:00"), m.settings.quietUntil)
        assertTrue(graph.calls.none { it.third })
        m.clearQuiet()
    }

    @Test fun aDeepRequestGoesToTheGeminiTrayAsBefore() = runBlocking<Unit> {
        val (m, _, host) = memory(FakeChat(call("offload", "reason" to "a review of the whole month")))
        val a = m.ask("review my whole month and restructure my goals", Source.TEXT)
        assertIs<Answer.HandOffCard>(a)
        assertEquals(1, m.settings.waiting().size); assertTrue(host.prompts.isEmpty())
        assertTrue("deep: a review of the whole month" in HandOff.whyOf(a.prompt).orEmpty(), a.prompt)
    }

    // ---- 10/1: something new to keep goes to the tray, never to mark

    @Test fun aHurdleToNoteIsSavedAsSaidAndQueuedForGeminiAndNoResultIsWritten() = runBlocking<Unit> {
        val chat = FakeChat(call("note", "why" to "a hurdle with washing spoons"))
        val (m, graph, host) = memory(chat)
        workingSet(m)
        m.settings.graphReady = true
        val a = m.ask("note down a hurdle: I have trouble washing spoons", Source.TEXT) as Answer.Replied
        assertTrue(a.wrote && a.text.startsWith("Saved, and queued for Gemini to file"), a.text)
        assertEquals(1, chat.models.size, "one request")
        val writes = graph.calls.filter { it.third }.map { it.first }
        assertEquals(1, writes.count { "type = 'said'" in it }, "the words are saved as said")
        assertTrue(writes.none { "'partial'" in it || "shape" in it.lowercase() && "result" in it.lowercase() }, "no result is written: $writes")
        assertEquals(1, m.settings.waiting().size, "queued for Gemini")
        assertTrue("kept: a hurdle with washing spoons" in m.settings.waiting().single().why, m.settings.waiting().single().why)
        assertTrue(host.prompts.isEmpty(), "nothing is opened by itself")
    }

    @Test fun theNoteToolIsOfferedAndMarkIsLimitedToHowSomethingWent() {
        assertTrue(EditTools.all.any { it.name == EditTools.NOTE })
        assertTrue("call note" in SkillParts.HOST_EDIT && "mark only when" in SkillParts.HOST_EDIT && "hurdle" !in SkillParts.HOST_EDIT.lowercase() && "hurdle" !in EditTools.note.description.lowercase())
        assertTrue("what they told you in the past" in SkillParts.HOST_EDIT && "call truth to read memory" in SkillParts.HOST_EDIT, SkillParts.HOST_EDIT)
        assertTrue("save a question/topic for Gemini" in SkillParts.HOST_EDIT, SkillParts.HOST_EDIT)
        assertTrue("earlier conversations/notes" in EditTools.truth.description && "missing context" in EditTools.truth.description, EditTools.truth.description)
        assertTrue("queued for Gemini" in EditTools.note.description && "make a note" in EditTools.note.description, EditTools.note.description)
    }

    @Test fun everyModelFailingOffloadsInsteadOfLosingTheRequest() = runBlocking<Unit> {
        val (m, _, _) = memory(FakeChat(LlmException("down", status = 503, unavailable = true), LlmException("down", status = 503, unavailable = true), LlmException("down", status = 503, unavailable = true)))
        assertIs<Answer.HandOffCard>(m.ask("move it to later", Source.TEXT))
    }

    // ---- the candidates

    @Test fun candidatesAreFoundOnThePhoneDedupedCappedAndPrivateOnesWithheldFromThirdParties() {
        val ws = WorkingSet(
            readAt = 1L, connection = "c", tz = "UTC", ready = true, profile = emptyMap(),
            intentions = listOf(Intention("w1", "Device purchase", 5_000L), Intention("w2", "Private thing", 6_000L, visibility = "private")),
            sections = JsonObject(mapOf(
                "deadlines" to JsonArray(listOf(
                    JsonObject(mapOf("id" to JsonPrimitive("w1"), "title" to JsonPrimitive("Device purchase"), "due_ms" to JsonPrimitive(9_000L), "hard" to JsonPrimitive(true))),
                    JsonObject(mapOf("id" to JsonPrimitive("d2"), "title" to JsonPrimitive("Tax"), "due_ms" to JsonPrimitive(9_500L), "hard" to JsonPrimitive(false))),
                )),
                "routines" to JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("r1"), "title" to JsonPrimitive("Gym"))))),
            )),
            unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null,
        )
        val all = EditCandidates.build(ws, emptyList(), privateAllowed = true)
        assertEquals(listOf("w1", "w2", "d2", "r1"), all.map { it.id }, "one line per id, the planned kind first")
        assertEquals("planned", all.first().kind)
        // Deduplication merges dueMs & dueKind from deadlines into the planned candidate
        assertEquals(5_000L, all.first().nudgeMs)
        assertEquals(9_000L, all.first().dueMs)
        assertEquals("hard", all.first().dueKind)
        assertEquals(listOf("w1", "d2", "r1"), EditCandidates.build(ws, emptyList(), privateAllowed = false).map { it.id }, "a third party never sees private items")

        val fmt: (Long) -> String = { ms ->
            when (ms) {
                5_000L -> "Sat 6 pm"
                6_000L -> "Sat 7 pm"
                9_000L -> "Sun 9 am"
                9_500L -> "Mon 5 pm"
                else -> "t$ms"
            }
        }
        assertEquals(
            "w1 | planned | Device purchase | nudge Sat 6 pm, due (firm) Sun 9 am",
            EditCandidates.render(all.take(1), fmt),
        )
        assertEquals(
            listOf(
                "w1 | planned | Device purchase | nudge Sat 6 pm, due (firm) Sun 9 am",
                "w2 | planned | Private thing | nudge Sat 7 pm",
                "d2 | deadline | Tax | target Mon 5 pm",
                "r1 | routine | Gym | -",
            ).joinToString("\n"),
            EditCandidates.render(all, fmt),
        )
        // justRaised preserves merged dueMs, dueKind, and nudgeMs
        val raised = EditCandidates.build(ws, emptyList(), privateAllowed = true, justRaised = "w1")
        assertEquals("just raised", raised.first().kind)
        assertEquals(5_000L, raised.first().nudgeMs)
        assertEquals(9_000L, raised.first().dueMs)
        assertEquals("hard", raised.first().dueKind)
        // soft due + nudge and standalone due without dueKind
        val extra = listOf(
            Candidate("x1", "planned", "Soft item", 5_000L, dueMs = 9_500L, dueKind = "soft", nudgeMs = 5_000L),
            Candidate("x2", "deadline", "Firm item", 9_000L, dueMs = 9_000L, dueKind = "hard"),
            Candidate("x3", "deadline", "Plain due", 9_000L, dueMs = 9_000L, dueKind = null),
            Candidate("x4", "said", "Note fallback", 5_000L),
        )
        assertEquals(
            listOf(
                "x1 | planned | Soft item | nudge Sat 6 pm, target Mon 5 pm",
                "x2 | deadline | Firm item | due (firm) Sun 9 am",
                "x3 | deadline | Plain due | due Sun 9 am",
                "x4 | said | Note fallback | Sat 6 pm",
            ).joinToString("\n"),
            EditCandidates.render(extra, fmt),
        )
        assertNull(EditCandidates.build(null, emptyList(), true).firstOrNull())
        assertNotNull(EditLane.profileText(mapOf("name" to "kb", "timezone" to "UTC")).takeIf { "name kb" in it && "timezone UTC" in it })
    }

    /** 47/2.4 Execution codes and alt_codes are extracted from deadlines/routines, merged into planned & just raised candidates, and rendered as `[CODE]` when present. */
    @Test fun candidatesCarryAndRenderExecutionCodes() {
        val ws = WorkingSet(
            readAt = 1L, connection = "c", tz = "UTC", ready = true, profile = emptyMap(),
            intentions = listOf(Intention("w1", "Device purchase", 5_000L), Intention("r1", "Gym", 6_000L)),
            sections = JsonObject(mapOf(
                "deadlines" to JsonArray(listOf(
                    JsonObject(mapOf(
                        "id" to JsonPrimitive("w1"), "title" to JsonPrimitive("Device purchase"),
                        "due_ms" to JsonPrimitive(9_000L), "hard" to JsonPrimitive(true),
                        "code" to JsonPrimitive("TASK-12"),
                        "alt_codes" to JsonArray(listOf(JsonPrimitive("PROJECT-2"))),
                    )),
                    JsonObject(mapOf("id" to JsonPrimitive("d2"), "title" to JsonPrimitive("Tax"), "due_ms" to JsonPrimitive(9_500L), "hard" to JsonPrimitive(false), "code" to JsonPrimitive("TASK-15"))),
                )),
                "routines" to JsonArray(listOf(
                    JsonObject(mapOf("id" to JsonPrimitive("r1"), "title" to JsonPrimitive("Gym"), "code" to JsonPrimitive("ROUTINE-3"))),
                    JsonObject(mapOf("id" to JsonPrimitive("r2"), "title" to JsonPrimitive("Walk"), "code" to JsonPrimitive("ROUTINE-4"), "alt_codes" to JsonArray(listOf(JsonPrimitive("TASK-1"))))),
                )),
            )),
            unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null,
        )
        val built = EditCandidates.build(ws, emptyList(), privateAllowed = true, justRaised = "w1")
        assertEquals("TASK-12", built[0].code)
        assertEquals(listOf("PROJECT-2"), built[0].altCodes)
        assertEquals("ROUTINE-3", built[1].code)
        assertEquals("TASK-15", built[2].code)
        assertEquals("ROUTINE-4", built[3].code)
        assertEquals(listOf("TASK-1"), built[3].altCodes)

        val fmt: (Long) -> String = { ms -> "t$ms" }
        assertEquals(
            listOf(
                "w1 | [TASK-12] | just raised | Device purchase | nudge t5000, due (firm) t9000",
                "r1 | [ROUTINE-3] | planned | Gym | nudge t6000",
                "d2 | [TASK-15] | deadline | Tax | target t9500",
                "r2 | [ROUTINE-4] | routine | Walk | -",
            ).joinToString("\n"),
            EditCandidates.render(built, fmt),
        )
    }

    // ---- 14/2 the plan is not the truth

    @Test fun howThingsStandIsReadFromTheGraphNotAnsweredFromThePlan() = runBlocking<Unit> {
        val chat = FakeChat(call("truth", "question" to "what is on today"), say("You have the form due at five, and the tax call is overdue."))
        val (m, _, _) = memory(chat)
        m.settings.graphReady = true
        workingSet(m, listOf(Intention("w1", "Device purchase", System.currentTimeMillis() + 600_000L, "remind", "", "m1")))
        val a = m.ask("what is on today", Source.TEXT)
        assertEquals(2, chat.seen.size, "the edit lane routed it, then the quick side ran it: ${chat.seen.size}")
        val quick = (chat.seen[1].first() as ChatMessage.System).text
        assertTrue("ON THE PHONE (you are the quick side)" in quick && "TRUTH vs PLAN" in quick && "PLANNED (a filtered window, not the truth)" in quick, "the quick side is told the plan is not the truth")
        assertTrue("the tax call is overdue" in a.toString(), a.toString())
    }

    @Test fun aQuestionAboutThePlannedTalksIsAnsweredFromThePlanByThePhoneItself() = runBlocking<Unit> {
        val chat = FakeChat(call("plan", "question" to "what will you remind me of"))
        val (m, graph, _) = memory(chat)
        workingSet(m, listOf(Intention("w1", "Device purchase", System.currentTimeMillis() + 600_000L, "remind", "the sale ends", "m1")))
        val a = m.ask("what will you remind me of", Source.TEXT) as Answer.Replied
        assertEquals(1, chat.seen.size, "one request: the routing")
        assertTrue("Planned next (a filtered list" in a.text && "not everything" in a.text && "remind about Device purchase (the sale ends)" in a.text, a.text)
        assertFalse(a.wrote); assertTrue(graph.calls.none { it.third })
    }

    @Test fun thePlanAnswerSaysWhenThereIsNothingAndNeverPassesItOffAsEverything() {
        assertTrue("not read your plan" in PlanAnswer.render(null, { "t" }))
        val empty = WorkingSet(1L, "c", "UTC", true, emptyMap(), emptyList(), JsonObject(emptyMap()), 0, 0, null, null)
        assertTrue("only the plan, not everything" in PlanAnswer.render(empty, { "t" }))
        val priv = empty.copy(intentions = listOf(Intention("w9", "Private thing", 5_000L, visibility = "private"), Intention("w1", "Gym", 4_000L)))
        val shown = PlanAnswer.render(priv, { "t$it" }, privateAllowed = false)
        assertTrue("Gym" in shown && "Private thing" !in shown, shown)
    }

    @Test fun theEditLanesPromptRoutesByMeaningAndSaysCandidatesAreNotTheTruth() = runBlocking<Unit> {
        val chat = FakeChat(say("Hello."))
        val (m, _, _) = memory(chat)
        workingSet(m, listOf(Intention("w1", "Device purchase", System.currentTimeMillis() + 600_000L, "remind", "", "m1")))
        m.ask("hello", Source.TEXT)
        val system = (chat.seen.single().first() as ChatMessage.System).text
        assertTrue("call truth" in system && "is plan" in system && "not the truth about how things stand" in system, system)
        assertFalse("answer from the profile and CANDIDATES" in system, "a status question is never answered from CANDIDATES")
        assertTrue("CANDIDATES (only to find an id, not the truth" in system)
        assertEquals(setOf("truth", "plan"), EditTools.all.map { it.name }.toSet().intersect(setOf("truth", "plan")))
    }


    // ---- 14/4 "mark it done" is safe

    @Test fun theItemJarvisJustRaisedComesFirstAndIsSaidToBeJustRaised() = runBlocking<Unit> {
        val chat = FakeChat(say("Which one?"))
        val (m, _, _) = memory(chat)
        val soon = System.currentTimeMillis() + 600_000L
        workingSet(m, listOf(Intention("w2", "Phone plan", soon), Intention("w1", "Device purchase", soon + 1_000L)))
        m.settings.saveWakeLog(WakeLog(raisedAbout = "w1", raisedAt = (jarvis.platform as FakePlatform).now - 60_000L))
        m.ask("done", Source.TEXT)
        val system = (chat.seen.single().first() as ChatMessage.System).text
        val line = system.lines().first { "Device purchase" in it && "|" in it }
        assertTrue(line.startsWith("w1 | just raised | Device purchase"), line)
        assertTrue(system.indexOf("w1 | just raised") < system.indexOf("w2 | planned"), "just raised is listed first")
        // not for ever: half an hour later it is an ordinary item again
        val (m2, _, _) = memory(FakeChat(say("ok")))
        workingSet(m2, listOf(Intention("w1", "Device purchase", soon)))
        m2.settings.saveWakeLog(WakeLog(raisedAbout = "w1", raisedAt = (jarvis.platform as FakePlatform).now - 31 * 60_000L))
        val chat2 = FakeChat(say("ok")); val (m3, _, _) = memory(chat2)
        workingSet(m3, listOf(Intention("w1", "Device purchase", soon)))
        m3.settings.saveWakeLog(WakeLog(raisedAbout = "w1", raisedAt = (jarvis.platform as FakePlatform).now - 31 * 60_000L))
        m3.ask("done", Source.TEXT)
        assertTrue("just raised" !in (chat2.seen.single().first() as ChatMessage.System).text.substringAfter("CANDIDATES (only to find an id"), "after 30 minutes it is not just raised any more")
    }

    @Test fun doneWithTheReminderEndsTheStepNamesTheItemAndLeavesTheTaskOpen() = runBlocking<Unit> {
        val (m, graph, _) = memory(FakeChat(call("mark", "id" to "w1", "outcome" to "done", "note" to "done", "what" to "reminder")))
        workingSet(m, listOf(Intention("w1", "Device purchase", System.currentTimeMillis() + 60_000L)))
        val a = m.ask("market done", Source.TEXT) as Answer.Replied
        assertTrue("Marked the reminder about “Device purchase” as done." in a.text && "itself stays open" in a.text && "remind me again in 10 minutes" in a.text, a.text)
        assertFalse("market" in a.text.lowercase(), "the misheard word is never repeated as if it were the item")
        val writes = graph.calls.filter { it.third }
        assertEquals(1, writes.size, "one write: the step is answered")
        assertTrue("w.next_nudge_at = null" in writes.single().first && "w.window_end = null" in writes.single().first && ":Event" !in writes.single().first && "\$outcome" !in writes.single().first, "no result is recorded for the task itself")
        assertTrue(m.workingSet.value!!.intentions.isEmpty(), "the step left the cache")
    }

    @Test fun theTaskItselfIsMarkedOnlyWhenTheModelSaysTheTaskIsDone() = runBlocking<Unit> {
        val (m, graph, _) = memory(FakeChat(call("mark", "id" to "w1", "outcome" to "done", "note" to "kb said it is done", "what" to "task")))
        workingSet(m, listOf(Intention("w1", "Device purchase", System.currentTimeMillis() + 60_000L)))
        val a = m.ask("yes the purchase is done", Source.TEXT) as Answer.Replied
        assertTrue("Marked “Device purchase” as done and ended its reminder." in a.text, a.text)
        assertTrue(graph.calls.any { it.third && "e.type = \$outcome" in it.first }, "a result is recorded for the task")
    }

    @Test fun theEditLaneReadsTenChatLinesSoAYesHasItsQuestion() = runBlocking<Unit> {
        val chat = FakeChat(say("ok"))
        val (m, _, _) = memory(chat)
        workingSet(m)
        jarvis.chats.clearAll()
        val tid = jarvis.chats.typedThread()
        repeat(6) { jarvis.chats.add(tid, Message.USER, "question $it"); jarvis.chats.add(tid, Message.JARVIS, "answer $it") }
        m.ask("yes", Source.TEXT, threadId = tid)
        assertEquals(1 + 10 + 1, chat.seen.single().size, "the system prompt, ten chat lines and the request")
    }

    @Test fun theEditLanesRulesCoverMishearingJustRaisedAndReminderVsTask() = runBlocking<Unit> {
        val chat = FakeChat(say("Hello."))
        val (m, _, _) = memory(chat)
        workingSet(m)
        m.ask("hello", Source.TEXT)
        val system = (chat.seen.single().first() as ChatMessage.System).text
        for (want in listOf("Voice typing may mishear", "market done", "marked just raised", "what=reminder", "Mark ‘X’?")) assertTrue(want in system, want)
    }


    // ---- 14/5 reminders that follow up and repeat

    @Test fun aReminderWithoutASubjectIsAskedAboutAndNothingIsPlanned() = runBlocking<Unit> {
        val (m, graph, _) = memory(FakeChat(call("remind", "text" to "remind me in 5 minutes", "at" to "2099-01-01T18:00")))
        workingSet(m); m.settings.graphReady = true
        val a = m.ask("remind me in 5 minutes", Source.TEXT) as Answer.Replied
        assertTrue("Remind you about what?" in a.text && !a.wrote, a.text)
        assertTrue(graph.calls.none { it.third }, "nothing was written, not even the words as a task")
    }

    @Test fun aReminderComesBackOnceMoreByDefaultAndAsOftenAsAskedWhenAsked() = runBlocking<Unit> {
        val (m, graph, _) = memory(FakeChat(call("remind", "text" to "call Mom", "at" to "2099-01-01T18:00")))
        workingSet(m); m.settings.graphReady = true
        m.ask("remind me to call Mom at six", Source.TEXT)
        val rep = graph.calls.single { it.third && "repeat_every_min" in it.first }
        assertEquals("120", rep.second["every"]!!.jsonPrimitive.content); assertEquals("1", rep.second["left"]!!.jsonPrimitive.content)
        val (m2, graph2, _) = memory(FakeChat(call("remind", "text" to "submit the form", "at" to "2099-01-01T18:00", "repeat_every_minutes" to "20", "repeat_times" to "5")))
        workingSet(m2); m2.settings.graphReady = true
        val a = m2.ask("keep reminding me every 20 minutes to submit the form", Source.TEXT) as Answer.Replied
        val rep2 = graph2.calls.single { it.third && "repeat_every_min" in it.first }
        assertEquals("20", rep2.second["every"]!!.jsonPrimitive.content); assertEquals("5", rep2.second["left"]!!.jsonPrimitive.content)
        assertTrue("every 20 minutes, up to 5 more times" in a.text, a.text)
    }

    @Test fun workingOnItMarksTheRaisedReminderDoneAndPlansOneCheckInLater() = runBlocking<Unit> {
        val (m, graph, _) = memory(FakeChat(call("working_on_it", "id" to "w1", "note" to "on the market run")))
        val now = (jarvis.platform as FakePlatform).now
        workingSet(m, listOf(Intention("w1", "Go to the market", now + 60_000L, "remind", "go to the market", "m1")))
        val a = m.ask("working on it", Source.TEXT) as Answer.Replied
        assertTrue("Good luck with “Go to the market”" in a.text && "marked that reminder as done" in a.text, a.text)
        val writes = graph.calls.filter { it.third }
        assertEquals(2, writes.size, "the raised step is answered, one check-in is planned")
        assertTrue("w.next_nudge_at = null" in writes[0].first && "w.window_end = null" in writes[0].first && ":Event" !in writes[0].first && "\$outcome" !in writes[0].first, "no result for the task itself")
        assertEquals("check-in", writes[1].second["action"]!!.jsonPrimitive.content)
        assertTrue("working on it" in writes[1].second["what"]!!.jsonPrimitive.content)
        val planned = m.workingSet.value!!.intentions.single()
        assertEquals("check-in", planned.action)
        assertTrue(planned.dueMs >= now + 44 * 60_000L && planned.dueMs <= now + 46 * 60_000L + 24 * 3_600_000L, "about 45 minutes later (or the first waking moment)")
    }


    // ---- 14/6.2 one extra round of looking

    @Test fun theEditLaneMayLookOnceMoreBeforeItActsAndNeverTwice() = runBlocking<Unit> {
        val chat = FakeChat(call("search_here", "words" to "market"), call("postpone", "id" to "w1", "until" to "2099-01-01T18:00", "reason" to "later"))
        val (m, graph, _) = memory(chat)
        workingSet(m, listOf(Intention("w1", "Go to the market", System.currentTimeMillis() + 600_000L, "remind", "", "m1")))
        val a = m.ask("push the thing I forgot to later", Source.TEXT) as Answer.Replied
        assertEquals(2, chat.seen.size, "the first request and one extra round")
        assertEquals(listOf(EditTools.all.size + 1, EditTools.all.size), chat.toolsOffered, "the second round offers no search")
        assertTrue(chat.seen[1].any { it is ChatMessage.ToolResult && it.name == "search_here" }, "the answer of the search is given back")
        assertTrue("Moved “Go to the market”" in a.text && graph.calls.any { it.third }, a.text)
        // a second look in the second round is not run: it answers
        val (m2, graph2, _) = memory(FakeChat(call("search_here", "words" to "a"), call("search_here", "words" to "b")))
        workingSet(m2)
        val b = m2.ask("push it", Source.TEXT) as Answer.Replied
        assertTrue(graph2.calls.none { it.third } && !b.wrote, "nothing is written: ${b.text}")
    }

}
