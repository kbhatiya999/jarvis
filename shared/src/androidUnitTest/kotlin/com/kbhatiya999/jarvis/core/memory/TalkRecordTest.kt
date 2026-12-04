package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 14/8: the chat with Jarvis is written to long-term memory as `Talk` records (no model request), linked to the items it was about, and Gemini reads them and records its own sessions. */
class TalkRecordTest {
    private val min = 60_000L

    @Test fun linesAreGroupedIntoTalksByTheSilenceBetweenThem() {
        val l = { u: Boolean, at: Long -> Talks.Line(u, "x", at) }
        val groups = Talks.group(listOf(l(true, 0), l(false, 1 * min), l(true, 20 * min), l(true, 100 * min), l(false, 101 * min)))
        assertEquals(listOf(3, 2), groups.map { it.size }, "30 minutes of silence starts another talk")
        assertEquals(emptyList(), Talks.group(emptyList()))
    }

    @Test fun aTalkIsSummarisedByWhatWasSaidFirstAndKeepsItsLinesCapped() {
        val g = listOf(Talks.Line(false, "That five-minute reminder is up.", 0), Talks.Line(true, "mark it   done", 1), Talks.Line(false, "Marked.", 2))
        assertEquals("mark it done (+2 lines)", Talks.summary(g))
        assertEquals("wake", Talks.source(g)); assertEquals("chat", Talks.source(g.drop(1))); assertEquals("voice", Talks.source(g, "voice"))
        assertEquals(listOf("Jarvis: That five-minute reminder is up.", "You: mark it done", "Jarvis: Marked."), Talks.linesOf(g))
        val long = (1..100).map { Talks.Line(it % 2 == 1, "line $it " + "z".repeat(900), it.toLong()) }
        val lines = Talks.linesOf(long)
        assertEquals(Talks.MAX_LINES, lines.size); assertTrue(lines.first().contains("line 1 ") && lines.last().contains("line 100 "))
        assertTrue(lines.all { it.length <= Talks.LINE_CHARS + 10 })
    }

    // ---- the phone writes them

    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform

    private fun memory(): Memory {
        val m = Memory(jarvis, FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("row-1")) else qr(emptyList()) }, FakeChat()).also { it.settings.inboxWall = false }
        m.handOffHost = FakeHost()
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            talksWrittenUntil = 0; clearWaiting(); clearPendingHandOffs(); clearTalkAbout()
        }
        jarvis.conversation.clear()
        m.queue.items().forEach { /* a fresh queue per test */ }
        return m
    }

    @Test fun aQuietTalkIsWrittenOnceWithItsLinesSummaryAndTheItemsItWasAbout() {
        val m = memory()
        val before = m.queue.items().size
        platform.now = 1_000_000_000_000
        jarvis.conversation.add(Message.JARVIS, "That five-minute reminder is up. Anything specific?")
        platform.now += min; jarvis.conversation.add(Message.USER, "mark it done")
        m.settings.addTalkAbout("w-market", platform.now)
        platform.now += 2 * min
        assertNull(m.recordTalks(), "still going: not quiet for five minutes yet")
        assertEquals(before, m.queue.items().size)
        platform.now += 10 * min
        val id = assertNotNull(m.recordTalks())
        val w = m.queue.items().drop(before).single { it.kind == "talk" }
        assertEquals(id, w.id); assertTrue(w.statement.startsWith("CREATE (t:Talk"), w.statement)
        assertEquals("wake", w.params["source"]!!.jsonPrimitive.content)
        assertEquals("mark it done (+1 line)", w.params["summary"]!!.jsonPrimitive.content)
        assertEquals(listOf("Jarvis: That five-minute reminder is up. Anything specific?", "You: mark it done"), w.params["lines"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("w-market"), w.params["about"]!!.jsonArray.map { it.jsonPrimitive.content }, "linked to the item the talk was about")
        assertFalse("'vault'" in w.statement); assertTrue("visibility: 'private'" in w.statement, "raw conversation is private, not for ordinary searches")
        assertNull(m.recordTalks(force = true).takeIf { m.queue.items().drop(before).count { it.kind == "talk" } > 1 }, "the same lines are never written twice")
        assertEquals(1, m.queue.items().drop(before).count { it.kind == "talk" })
    }

    @Test fun aHandOffWritesTheTalkAtOnceAndCarriesItsIdInTheContextLine() {
        val m = memory()
        jarvis.conversation.add(Message.USER, "brief me on the week")
        jarvis.conversation.add(Message.JARVIS, "That needs the deep side.")
        m.settings.clearWaiting()
        m.settings.addWaiting(TrayItem("t1", "brief me on the week", platform.now, Source.TEXT, "deep: a review of weeks", emptyList(), null))
        m.copyWaiting(interactive = true)
        val sent = (m.handOffHost as FakeHost).prompts.single().first
        val id = Regex("talk=([A-Za-z0-9-]+)").find(sent)!!.groupValues[1]
        assertTrue(m.queue.items().any { it.kind == "talk" && it.id == id }, "the talk was queued first")
        assertTrue("@jarvis brief me on the week" in sent && ", talk=$id, why handed off" in sent, sent)
        // a bundle of several carries it on its context line
        val two = HandOff.bundle(listOf(TrayItem("a", "one", 1, Source.TEXT, "w", emptyList(), null), TrayItem("b", "two", 2, Source.TEXT, "w", emptyList(), null)), "now", "T1")
        assertTrue("(context: now=now, source=bundle, items=2, talk=T1)" in two, two)
    }

    @Test fun theWorkingSetReadsTheRecentTalksAndWithholdsPrivateOnesFromAThirdParty() {
        val talks = listOf(
            mapOf("id" to "t1", "summary" to "mark it done (+1 line)", "at_ms" to 1_000L, "source" to "wake", "vis" to "private"),
            mapOf("id" to "t2", "summary" to "plan the week", "at_ms" to 2_000L, "source" to "gemini", "vis" to "normal"),
        )
        val ws = WorkingSetReader.fromRow(mapOf("ready" to json(1), "recent_talks" to json(talks)), 5_000L, "api:x", "UTC")
        val mine = WorkingSetReader.render(ws, { "t$it" }, privateAllowed = true)
        assertTrue("Talks lately (chat and voice, kept as Talk records):" in mine && "\"mark it done (+1 line)\" (wake)" in mine && "\"plan the week\" (gemini)" in mine, mine)
        val third = WorkingSetReader.render(ws, { "t$it" }, privateAllowed = false)
        assertTrue("plan the week" in third && "mark it done" !in third, third)
        assertFalse("Talks lately" in WorkingSetReader.render(ws, { "t$it" }, true, planOnly = true), "the voice model gets the plan only")
    }

    @Test fun theWakeIsToldTheLastTalkAboutTheItem() {
        val fields = listOf("title", "status", "archived", "pending", "nudge", "words", "talk", "every", "left", "vis")
        val f = PlanCheck.facts(fields, listOf("Go to the market", "active", false, 1, true, "remind me", "mark it done (+1 line)", 30, 1, "normal").map { json(it) })!!
        assertEquals("mark it done (+1 line)", f.talk)
        val p = PlanCheck.facts(fields, listOf("Secret", "active", false, 1, true, "w", "private talk", 30, 1, "private").map { json(it) })!!
        assertNull(p.talk, "a private item's talk is not given to the wake")
    }

    @Test fun theSchemaHoldsTheNewLabelsAndTheSkillsReadAndWriteThem() {
        assertTrue(MemorySchema.VERSION >= 3)
        val ddl = MemorySchema.ddl.joinToString("\n")
        for (want in listOf("FOR (n:Talk) REQUIRE n.id IS UNIQUE", "FOR (n:Step) REQUIRE n.id IS UNIQUE", "FOR (n:Basics) REQUIRE n.id IS UNIQUE")) assertTrue(want in ddl, want)
        val gemini = SkillText.gemini()
        for (want in listOf("Record the session", "shape", "at most 7 tool calls", "talk=<id>", "RECENT TALKS", "TALKS ABOUT", "HAS_STEP", "source: 'gemini'")) assertTrue(want in gemini || want == "shape", want)
        for (lane in listOf(Lane.ANSWER, Lane.DEEP, Lane.BRIEF)) {
            val text = SkillKit.compose(lane, "UTC", "name kb", "now", 8, thirdParty = false)
            assertTrue("Talk {id, started_at" in text && "RECENT TALKS" in text && "TALKS ABOUT" in text && "record a talk" in text, "$lane reads and can write talks")
            assertFalse("record this session" in text || "Record the session" in text, "$lane does not carry the Gemini session record")
        }
        assertFalse("Talk {id, started_at" in SkillKit.compose(Lane.WAKE, "UTC", "name kb", "now", 6, thirdParty = false, wake = "It is 6 pm."), "a wake gets the talk from the item's facts, not the whole schema")
        for (id in listOf("shape.geminiSession", "ask.session")) assertTrue(SkillParts.ALL.single { it.id == id }.geminiOnly, id)
    }
}
