package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.ChatMessage

/** 14/7: briefs run on the phone first, each kind with its own cooldown; inside it the last result is shown with its age; the model chooses the kind by meaning. */
class BriefsTest {
    private val min = 60_000L

    @Test fun theKindsAreNamedWithTheirOwnDefaultCooldownsAndOnlyTheFullLapWritesTheBasics() {
        assertEquals(listOf("today", "checkin", "brief"), Briefs.Kind.entries.map { it.id })
        assertEquals(listOf(60, 180, 360), Briefs.Kind.entries.map { it.defaultCooldownMin })
        assertEquals(listOf(false, false, true), Briefs.Kind.entries.map { it.writesBasics })
        assertEquals(Briefs.Kind.CHECKIN, Briefs.Kind.of(" CheckIn ")); assertNull(Briefs.Kind.of("weekly")); assertNull(Briefs.Kind.of(null))
    }

    @Test fun eachRequestNamesTheSequenceOfTheSkillAndTellsItToReadTheGraphNotThePlan() {
        for (k in Briefs.Kind.entries) assertTrue("never from the planned list" in Briefs.request(k), k.id)
        assertTrue("SLIPPING" in Briefs.request(Briefs.Kind.TODAY) && "TODAY 1, 2 and 3" in Briefs.request(Briefs.Kind.TODAY))
        assertTrue("SLIPPING and CHECKIN" in Briefs.request(Briefs.Kind.CHECKIN) && "at most three" in Briefs.request(Briefs.Kind.CHECKIN))
        val full = Briefs.request(Briefs.Kind.BRIEF)
        assertTrue(full.indexOf("SLIPPING") < full.indexOf("MISSED") && full.indexOf("MISSED") < full.indexOf("CHECKIN") && "refresh the basics" in full, full)
    }

    @Test fun aRunIsAllowedWhenThereWasNoneOrTheCooldownHasPassedAndZeroNeverBlocks() {
        val now = 10_000_000L
        assertTrue(Briefs.canRun(0, now, 60 * min), "never run")
        assertFalse(Briefs.canRun(now - 59 * min, now, 60 * min))
        assertTrue(Briefs.canRun(now - 60 * min, now, 60 * min))
        assertTrue(Briefs.canRun(now - 1, now, 0), "a cooldown of 0 never blocks")
    }

    @Test fun theCachedReplyHasTheAgeTheNextTimeWhatChangedAndTheWayToRunItAnyway() {
        val now = 10_000_000L
        val text = Briefs.cachedReply(Briefs.Kind.TODAY, "You have the form due at five.", now - 40 * min, now, 60 * min, listOf("Marked “Gym” as done.", "Moved “Plan” to 6 pm."), { "t+${(it - now) / min}m" })
        for (part in listOf("Here is the today brief from 40 minutes ago", "I run it at most every 1 hour", "it can run again t+20m", "You have the form due at five.", "Since then: Marked “Gym” as done.; Moved “Plan” to 6 pm.", "run it again now", "ask the Gemini app"))
            assertTrue(part in text, "$part in $text")
        assertEquals("less than a minute", Briefs.age(10_000)); assertEquals("1 hour", Briefs.age(60 * min)); assertEquals("5 hours", Briefs.age(300 * min)); assertEquals("3 days", Briefs.age(3 * 24 * 60 * min))
    }

    // ---- on the phone

    private val jarvis = Jarvis.setUp(FakePlatform())

    private fun memory(chat: FakeChat, graph: FakeGraph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("row-1")) else qr(emptyList()) }): Triple<Memory, FakeGraph, FakeHost> {
        val host = FakeHost()
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = false }
        m.handOffHost = host
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            powerful = false; skillAdded = false; offloadFirst = true; quietUntil = 0L
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            clearWaiting(); clearPendingHandOffs(); setDeferred(emptyList()); geminiQuotaUntil = 0L
            clearBriefRuns()
            Briefs.Kind.entries.forEach { setBriefCooldownMinutes(it, it.defaultCooldownMin); saveBriefLast(it, Briefs.Last(0, "")) }
            ModelCatalog.listed().forEach { clearModelStats(it.ref) }
        }
        jarvis.saveApiKey("gemini-test-key")
        return Triple(m, graph, host)
    }

    @Test fun theModelChoosesTheKindByMeaningAndItRunsOnThePhoneWithTheBriefLaneAndTheBigBudget() = runBlocking<Unit> {
        val chat = FakeChat(call("brief", "kind" to "today"), say("The form is due at five; the tax call is overdue."))
        val (m, _, _) = memory(chat)
        val a = m.ask("what is on today", Source.TEXT) as Answer.Replied
        assertEquals("The form is due at five; the tax call is overdue.", a.text)
        assertEquals(2, chat.seen.size, "one request to route it, one run")
        val system = (chat.seen[1].first() as ChatMessage.System).text
        assertTrue("you are running a brief" in system && "MERGE (b:Basics {id: 'basics'})" in system && "at most ${Briefs.CALLS} tool calls" in system, "the brief lane with its budget")
        assertTrue("Run the today brief" in (chat.seen[1].last() as ChatMessage.User).text)
        val last = assertNotNull(m.settings.briefLast(Briefs.Kind.TODAY)); assertEquals(a.text, last.text)
        val run = m.settings.briefRuns().single()
        assertEquals("today", run.kind); assertEquals(60, run.cooldownMin); assertEquals(a.text.length, run.chars)
    }

    @Test fun insideTheCooldownTheLastResultIsShownWithItsAgeAndNoModelRunsExceptTheRouting() = runBlocking<Unit> {
        val chat = FakeChat(call("brief", "kind" to "today"), say("First answer."), call("brief", "kind" to "today"))
        val (m, _, _) = memory(chat)
        m.ask("what is on today", Source.TEXT)
        val again = m.ask("what is on today", Source.TEXT) as Answer.Replied
        assertEquals(3, chat.seen.size, "the second ask only routed")
        assertTrue("Here is the today brief from" in again.text && "First answer." in again.text && "it can run again" in again.text, again.text)
        assertEquals(1, m.settings.briefRuns().size, "no second run")
    }

    @Test fun forceRunsItAgainAndEachKindHasItsOwnCooldown() = runBlocking<Unit> {
        val chat = FakeChat(
            call("brief", "kind" to "today"), say("Today A."),
            call("brief", "kind" to "checkin"), say("Check-in A."),
            call("brief", "kind" to "today", "force" to "true"), say("Today B."),
        )
        val (m, _, _) = memory(chat)
        m.ask("what is on today", Source.TEXT)
        val c = m.ask("check in on me", Source.TEXT) as Answer.Replied
        assertEquals("Check-in A.", c.text, "the check-in is not blocked by the today brief")
        val t = m.ask("run it again now", Source.TEXT) as Answer.Replied
        assertEquals("Today B.", t.text, "force ignores the cooldown")
        assertEquals(listOf("today", "checkin", "today"), m.settings.briefRuns().reversed().map { it.kind })
    }

    @Test fun aCooldownTheOwnerSetIsKeptPerKindAndZeroLetsItRunEveryTime() = runBlocking<Unit> {
        val chat = FakeChat(call("brief", "kind" to "today"), say("A."), call("brief", "kind" to "today"), say("B."))
        val (m, _, _) = memory(chat)
        m.settings.setBriefCooldownMinutes(Briefs.Kind.TODAY, 0)
        assertEquals(180, m.settings.briefCooldownMinutes(Briefs.Kind.CHECKIN), "the other kinds keep theirs")
        m.ask("what is on today", Source.TEXT)
        assertEquals("B.", (m.ask("what is on today", Source.TEXT) as Answer.Replied).text)
    }

    @Test fun withoutMemoryToReadTheBriefGoesToTheGeminiTrayInstead() = runBlocking<Unit> {
        val (m, _, _) = memory(FakeChat(call("brief", "kind" to "brief")))
        m.settings.graphReady = false
        val a = m.ask("brief me", Source.TEXT)
        assertIs<Answer.HandOffCard>(a)
        assertTrue(m.settings.waiting().single().why.startsWith("brief: this phone cannot run the full brief now"), m.settings.waiting().toString())
    }

    @Test fun theButtonRunsItAtOnceWhateverTheCooldown() = runBlocking<Unit> {
        val chat = FakeChat(say("Full brief."))
        val (m, _, _) = memory(chat)
        m.settings.saveBriefLast(Briefs.Kind.BRIEF, Briefs.Last(jarvis.platform.nowMillis(), "old"))
        val a = m.runBrief(Briefs.Kind.BRIEF) as Answer.Replied
        assertEquals("Full brief.", a.text)
    }
}
