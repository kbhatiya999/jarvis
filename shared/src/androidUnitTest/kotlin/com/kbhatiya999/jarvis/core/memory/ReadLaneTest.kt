package com.kbhatiya999.jarvis.core.memory

import dev.freellm.ChatMessage
import dev.freellm.ModelRef
import dev.freellm.Provider
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The lean read-only lane carries nothing that writes and is sent behind the inbox wall. */
class ReadLaneTest {
    @Test fun readLaneCarriesNoWritesAndIsUsedBehindReadOnlyWall() = runBlocking {
        val t = SkillKit.compose(Lane.READ, "Asia/Kolkata", "name kb", "now", 8, thirdParty = false, known = "talk at 6 pm")
        assertFalse("FILING what the user tells you" in t)
        assertFalse("write-cypher" in t)
        for (p in SkillParts.ALL.filter { it.id.startsWith("shape.") }) assertFalse(p.text.take(40) in t, p.id)

        val graph = FakeGraph()
        val walled = FakeChat(say("ok"))
        SkillRuntime(walled, graph).also { it.fastReads = GraphReader(graph) }.run("how is the gym going", ModelRef(Provider.GROQ, "openai/gpt-oss-120b"), "Monday", readOnly = true)
        val sent = (walled.seen.single().first() as ChatMessage.System).text
        assertTrue("you only read" in sent && "FILING what the user tells you" !in sent)
    }
}
