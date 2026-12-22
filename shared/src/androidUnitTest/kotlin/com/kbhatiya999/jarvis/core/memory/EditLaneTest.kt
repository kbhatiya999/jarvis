package com.kbhatiya999.jarvis.core.memory

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import dev.freellm.ChatMessage
import dev.freellm.ChatReply
import dev.freellm.LlmException
import dev.freellm.ToolCall
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core edit-lane safety, untrusted tool validation, privacy filtering, and walled PhoneChange recording (wall ON). */
class EditLaneTest {
    private fun memory(chat: FakeChat, graph: FakeGraph = FakeGraph(), host: FakeHost = FakeHost()): Triple<Jarvis, Memory, FakeGraph> {
        val jarvis = Jarvis.fresh(FakePlatform())
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = true }
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.handOffHost = host
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            powerful = false; skillAdded = false; offloadFirst = true; quietUntil = 0L
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            clearWaiting(); clearPendingHandOffs(); setDeferred(emptyList()); geminiQuotaUntil = 0L
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
        }
        jarvis.saveApiKey("gemini-test-key")
        return Triple(jarvis, m, graph)
    }

    private fun workingSet(m: Memory, intentions: List<Intention> = emptyList()) {
        m.setBase(WorkingSet(
            readAt = 1L, connection = "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}", tz = "Asia/Kolkata", ready = true,
            profile = mapOf("name" to "kb", "timezone" to "Asia/Kolkata"), intentions = intentions,
            sections = JsonObject(emptyMap()), unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null,
        ))
    }

    @Test fun movingAPlannedThingBehindWallRecordsPhoneChangeAndUpdatesOverlay() = runBlocking<Unit> {
        val at = "2099-01-01T18:00"
        val chat = FakeChat(call("postpone", "id" to "w1", "until" to at, "reason" to "later"))
        val (jarvis, m, graph) = memory(chat)
        workingSet(m, listOf(Intention("w1", "Device purchase", jarvis.platform.nowMillis() + 600_000L, "remind", "buy it", "m1")))
        val a = m.ask("move the device purchase to later", Source.TEXT) as Answer.Replied
        assertTrue(a.text.startsWith("Moved “Device purchase” to ") && a.wrote, a.text)
        assertEquals(1, chat.models.size)
        assertTrue(graph.calls.none { it.third })
        assertEquals(ChangeKind.LATER, m.changes.all().single().kind)
        assertEquals(jarvis.agent.clock.parseLocal(at), m.workingSet.value!!.intentions.single().dueMs)
    }

    @Test fun anIdTheModelMadeUpOrBadTimeIsRefusedAndRecordsNothing() = runBlocking<Unit> {
        val (_, m1, g1) = memory(FakeChat(call("postpone", "id" to "made-up", "until" to "2099-01-01T18:00", "reason" to "later")))
        workingSet(m1, listOf(Intention("w1", "Device purchase", 5_000L)))
        val a1 = m1.ask("move it to later", Source.TEXT) as Answer.Replied
        assertFalse(a1.wrote); assertTrue(g1.calls.none { it.third }); assertTrue(m1.changes.all().isEmpty())

        for (bad in listOf("1990-01-01T10:00", "tomorrow")) {
            val (_, m, g) = memory(FakeChat(call("postpone", "id" to "w1", "until" to bad, "reason" to "later")))
            workingSet(m, listOf(Intention("w1", "Device purchase", 5_000L)))
            val a = m.ask("move it", Source.TEXT) as Answer.Replied
            assertFalse(a.wrote, bad); assertTrue(g.calls.none { it.third }, bad); assertTrue(m.changes.all().isEmpty(), bad)
        }
    }

    @Test fun aReminderWithoutASubjectIsAskedAboutAndNothingIsRecorded() = runBlocking<Unit> {
        val (_, m, graph) = memory(FakeChat(call("remind", "text" to "remind me in 5 minutes", "at" to "2099-01-01T18:00")))
        workingSet(m)
        val a = m.ask("remind me in 5 minutes", Source.TEXT) as Answer.Replied
        assertTrue("Remind you about what?" in a.text && !a.wrote)
        assertTrue(graph.calls.none { it.third } && m.changes.all().isEmpty())
    }

    @Test fun cancellingAStepAndMarkingDoneRecordChangesAndPartialKeepsReminder() = runBlocking<Unit> {
        val (j1, m1, g1) = memory(FakeChat(ChatReply(null, listOf(
            ToolCall("c1", "cancel_talk", JsonObject(mapOf("id" to JsonPrimitive("w1")))),
            ToolCall("c2", "mark", JsonObject(mapOf("id" to JsonPrimitive("w2"), "outcome" to JsonPrimitive("done"), "note" to JsonPrimitive("kb said")))),
        ))))
        workingSet(m1, listOf(Intention("w1", "Device purchase", j1.platform.nowMillis() + 60_000L), Intention("w2", "Gym", j1.platform.nowMillis() + 90_000L)))
        val a1 = m1.ask("forget the reminder for the device and the gym is done", Source.TEXT) as Answer.Replied
        assertTrue(a1.wrote && g1.calls.none { it.third })
        assertEquals(setOf(ChangeKind.CANCEL_STEP, ChangeKind.DONE), m1.changes.all().map { it.kind }.toSet())
        assertTrue(m1.workingSet.value!!.intentions.isEmpty())

        val (j2, m2, _) = memory(FakeChat(call("mark", "id" to "w2", "outcome" to "partial", "note" to "half")))
        workingSet(m2, listOf(Intention("w2", "Gym", j2.platform.nowMillis() + 90_000L)))
        m2.ask("I did half of the gym", Source.TEXT)
        assertEquals(listOf("w2"), m2.workingSet.value!!.intentions.map { it.aboutId })
    }

    @Test fun aJournalRequestWaitsForThePersonsAnswerBeforeCapturing() = runBlocking<Unit> {
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("cap-1")) else qr(emptyList()) }
        val (_, m, _) = memory(FakeChat(call("journal", "text" to "A hard day at work", "mood" to "Tired, calm")), graph)
        workingSet(m)
        val a = m.ask("a hard day at work", Source.TEXT) as Answer.Replied
        assertFalse(a.wrote)
        assertTrue(graph.calls.none { it.third })
        assertNotNull(m.settings.journalAskJson)
        val line = m.answerJournalAsk(JournalChoice.PRIVATE)
        assertTrue("Kept in your inbox" in line, line)
        assertNull(m.journalAsk.value)
        assertTrue(graph.calls.any { it.third && it.first == Inbox.STATEMENT })
    }

    @Test fun doneWithTheReminderEndsTheStepAndLeavesTheTaskOpen() = runBlocking<Unit> {
        val (jarvis, m, graph) = memory(FakeChat(call("mark", "id" to "w1", "outcome" to "done", "note" to "done", "what" to "reminder")))
        workingSet(m, listOf(Intention("w1", "Device purchase", jarvis.platform.nowMillis() + 60_000L)))
        val a = m.ask("market done", Source.TEXT) as Answer.Replied
        assertTrue("Marked the reminder about “Device purchase” as done." in a.text && "itself stays open" in a.text, a.text)
        assertTrue(graph.calls.none { it.third })
        assertEquals(ChangeKind.ACK_STEP, m.changes.all().single().kind)
        assertTrue(m.workingSet.value!!.intentions.isEmpty())
    }

    @Test fun quietIsSetWithoutTheGraphAndFailingModelsOffload() = runBlocking<Unit> {
        val (jarvis, m, graph) = memory(FakeChat(call("quiet_until", "until" to "2099-01-01T10:00", "reason" to "not today")))
        val a = m.ask("leave me alone today", Source.TEXT) as Answer.Replied
        assertTrue(a.text.startsWith("Quiet until "))
        assertEquals(jarvis.agent.clock.parseLocal("2099-01-01T10:00"), m.settings.quietUntil)
        assertTrue(graph.calls.none { it.third })

        val (_, m2, _) = memory(FakeChat(LlmException("down", status = 503, unavailable = true), LlmException("down", status = 503, unavailable = true), LlmException("down", status = 503, unavailable = true)))
        assertIs<Answer.HandOffCard>(m2.ask("move it to later", Source.TEXT))
    }

    @Test fun candidatesAreDedupedAndPrivateOnesWithheldFromThirdParties() {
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
        assertEquals(listOf("w1", "w2", "d2", "r1"), EditCandidates.build(ws, emptyList(), privateAllowed = true).map { it.id })
        assertEquals(listOf("w1", "d2", "r1"), EditCandidates.build(ws, emptyList(), privateAllowed = false).map { it.id })
    }

    @Test fun planQuestionAnswersLocallyAndEditLaneSearchesAtMostOnce() = runBlocking<Unit> {
        val (j1, m1, g1) = memory(FakeChat(call("plan", "question" to "what will you remind me of")))
        workingSet(m1, listOf(Intention("w1", "Device purchase", j1.platform.nowMillis() + 600_000L, "remind", "the sale ends", "m1")))
        val a = m1.ask("what will you remind me of", Source.TEXT) as Answer.Replied
        assertTrue("Planned next" in a.text && "not everything" in a.text && !a.wrote)
        assertTrue(g1.calls.none { it.third })

        val chat2 = FakeChat(call("search_here", "words" to "market"), call("postpone", "id" to "w1", "until" to "2099-01-01T18:00", "reason" to "later"))
        val (j2, m2, _) = memory(chat2)
        workingSet(m2, listOf(Intention("w1", "Go to the market", j2.platform.nowMillis() + 600_000L, "remind", "", "m1")))
        m2.ask("push the thing I forgot to later", Source.TEXT)
        assertEquals(2, chat2.seen.size)
        assertEquals(listOf(EditTools.all.size + 1, EditTools.all.size), chat2.toolsOffered)
        assertTrue(chat2.seen[1].any { it is ChatMessage.ToolResult && it.name == "search_here" })

        val (_, m3, _) = memory(FakeChat(call("search_here", "words" to "a"), call("search_here", "words" to "b")))
        workingSet(m3)
        val b = m3.ask("push it", Source.TEXT) as Answer.Replied
        assertFalse(b.wrote); assertTrue(m3.changes.all().isEmpty())
    }
}
