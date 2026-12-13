package com.kbhatiya999.jarvis.core.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import dev.freellm.ChatMessage
import dev.freellm.ModelRef
import dev.freellm.Provider

/** 19/5.1: the lean read-only lane. A quick run behind the inbox wall reads about half of the skill: what reading needs, nothing that writes. */
class ReadLaneTest {
    private fun text(lane: Lane) = SkillKit.compose(lane, "Asia/Kolkata", "name kb", "now", 8, thirdParty = false, known = "talk at 6 pm")

    @Test fun theReadLaneIsAboutHalfOfTheAnswerLaneAndCarriesNothingThatWrites() {
        val read = SkillKit.staticChars(Lane.READ)
        assertTrue(read <= SkillKit.staticChars(Lane.ANSWER) * 55 / 100, "read is $read chars against ${SkillKit.staticChars(Lane.ANSWER)}")
        val t = text(Lane.READ)
        assertFalse("FILING what the user tells you" in t, "no filing")
        assertFalse("Write shapes:" in t, "no write shape")
        assertFalse("write-cypher" in t, "no write tool")
        for (p in SkillParts.ALL.filter { it.id.startsWith("shape.") }) assertFalse(p.text.take(40) in t, p.id)
        for (id in listOf("charter.a1", "charter.p", "ask.result", "ask.later")) assertFalse(SkillParts.ALL.single { it.id == id }.text.take(40) in t, "$id writes")
    }

    @Test fun theReadLaneKeepsTheRulesForAnsweringAndEveryQueryItsPlaybookNames() {
        val t = text(Lane.READ)
        assertTrue("TRUTH vs PLAN" in t && "PLANNED (a filtered window, not the truth)" in t, "the plan is not the truth")
        assertTrue("ask one short question" in t, "A2")
        assertTrue("Never record or claim done or skipped" in t, "H2")
        assertTrue("you only read" in t)
        // every query its playbook tells it to run is there
        for (name in listOf("TODAY 1", "TODAY 2", "TODAY 3", "SLIPPING:", "MISSED:", "CHECKIN:", "PLANNED, the plan", "BELIEFS:")) assertTrue(name in t, name)
        assertFalse("WHY:" in t)
        // what the fast reads answer is left to them
        for (name in listOf("RECALL (params", "FRESH, what they said", "RECENT TALKS", "TALKS ABOUT")) assertFalse(name in t, name)
    }

    @Test fun aQuickRunBehindTheWallSendsTheReadLaneAndAnOpenRunTheFullOne() = runBlocking {
        val graph = FakeGraph()
        val walled = FakeChat(say("ok"))
        SkillRuntime(walled, graph).also { it.fastReads = GraphReader(graph) }.run("how is the gym going", ModelRef(Provider.GROQ, "openai/gpt-oss-120b"), "Monday", readOnly = true)
        val sent = (walled.seen.single().first() as ChatMessage.System).text
        assertTrue("you only read" in sent && "FILING what the user tells you" !in sent, "the read lane")
        assertTrue(sent.endsWith(FastReads.PREFER), "with the fast reads it relies on")
        val open = FakeChat(say("ok"))
        SkillRuntime(open, graph).also { it.fastReads = GraphReader(graph) }.run("how is the gym going", ModelRef(Provider.GEMINI, "gemini-3.8-flash"), "Monday")
        assertTrue("FILING what the user tells you" in (open.seen.single().first() as ChatMessage.System).text, "an open run reads the whole skill, as before")
        val noFast = FakeChat(say("ok"))
        SkillRuntime(noFast, graph).run("x", ModelRef(Provider.GEMINI, "gemini-3.8-flash"), "Monday", readOnly = true)
        assertTrue("FILING what the user tells you" in (noFast.seen.single().first() as ChatMessage.System).text, "without the fast reads it keeps the queries they stand in for")
        assertEquals(Lane.READ, Lane.entries.single { it.name == "READ" })
    }
}
