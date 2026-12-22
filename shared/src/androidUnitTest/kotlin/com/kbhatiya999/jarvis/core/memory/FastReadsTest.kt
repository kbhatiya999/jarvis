package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import dev.freellm.ChatMessage
import dev.freellm.ModelRef
import dev.freellm.Provider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Core read-only and third-party privacy guarantees for FastReads. */
class FastReadsTest {
    @Test fun theReadyMadeReadsOnlyReadAndKeepPrivateFromAThirdParty() {
        val all = listOf(
            FastReads.find("gym plan", true), FastReads.due(7, true), FastReads.timeline("w1", true), FastReads.said("plumber", true),
            FastReads.find("gym plan", false), FastReads.due(7, false), FastReads.timeline("w1", false), FastReads.said("plumber", false),
            FastReads.neighbours("w1"),
        )
        assertTrue(all.none { Cypher.writesData(it.text) })
        assertTrue(all.none { "vault" in it.text && "<> 'vault'" !in it.text })
        assertTrue("= 'normal'" in FastReads.find("x y", false).text && "= 'normal'" !in FastReads.find("x y", true).text)
        assertTrue("coalesce(t.visibility, 'private') = 'normal'" in FastReads.said("x", false).text)
        assertEquals(60, FastReads.due(400, true).params["days"])
    }

    @Test fun aReadOnlyRunIsOfferedFastReadsAndFiltersPrivateForThirdParty() = runBlocking<Unit> {
        val graph = FakeGraph { s, _, _ -> if ("Person {id:'me'}" in s) profileRow() else qr(listOf("id", "title"), listOf("w1", "Gym")) }
        val chat = FakeChat(call("find", "words" to "gym"), say("Gym is w1."))
        val rt = SkillRuntime(chat, graph).also { it.fastReads = GraphReader(graph) }
        val r = rt.run("where is the gym", ModelRef(Provider.GROQ, "openai/gpt-oss-120b"), "Monday", readOnly = true)
        assertEquals("Gym is w1.", r.text)
        val sent = graph.calls.single { "content_text" in it.first }
        assertFalse(sent.third)
        assertTrue("= 'normal'" in sent.first)
        assertEquals("gym~", (sent.second["q"] as JsonPrimitive).content)
        val open = FakeChat(say("ok")).also { SkillRuntime(it, graph).also { r2 -> r2.fastReads = GraphReader(graph) }.run("x", ModelRef(Provider.GEMINI, "gemini-3.8-flash"), "Monday") }
        assertEquals(chat.toolsOffered.first() - FastReads.definitions.size + 1, open.toolsOffered.first())
    }

    @Test fun privateReadAheadIsWithheldFromAThirdParty() {
        val r = qr(
            listOf("item", "item_vis", "status", "due", "rel", "kind", "other", "other_status", "other_at", "other_vis"),
            listOf("Gym plan", "normal", "active", "2026-12-07T19:00Z", "HAS", "Task", "Book a trainer", "active", null, "normal"),
            listOf("Gym plan", "normal", "active", "2026-12-07T19:00Z", "ABOUT", "Event", "done", null, "2026-11-30T19:00Z", "private"),
        )
        val a = FastReads.ahead("p2", "Gym plan", r)
        assertTrue(a.private)
        assertEquals("", FastReads.render(listOf(a), privateAllowed = false))
        val t = Talk(0).apply { readAhead["p2"] = a }
        assertTrue("READ AHEAD" in Mind.request(t, "", "Monday", privateWithheld = false))
        assertFalse("READ AHEAD" in Mind.request(t, "", "Monday", privateWithheld = true))
    }

    @Test fun aNameSaidInATalkIsReadAheadBehindTheWall() {
        val platform = FakePlatform()
        val jarvis = Jarvis.fresh(platform)
        val graph = FakeGraph { s, _, _ ->
            if ("MATCH (n {id: \$id})" in s) qr(listOf("item", "item_vis", "status", "due", "rel", "kind", "other", "other_status", "other_at", "other_vis"),
                listOf("Gym plan", "normal", "active", null, "HAS", "Task", "Book a trainer", "active", null, "normal"))
            else qr(emptyList())
        }
        val m = Memory(jarvis, graph, FakeChat()).also { m ->
            m.settings.inboxWall = true
            m.scope = CoroutineScope(Dispatchers.Unconfined)
            m.settings.apply {
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
            }
        }
        m.catalogue.value = Catalogue.Saved(listOf(CatalogueEntry("p2", listOf("Project"), "Gym plan", null, "active", "normal")), platform.now, "api:neo4j+s://test.databases.neo4j.io/" + m.settings.neo4jDatabase)
        val t = Talk(0).apply { endTurn(1, "the gym plan needs a rethink", "") }
        m.followTalk(t)
        assertEquals(listOf("p2"), t.readAhead.keys.toList())
        assertTrue(graph.calls.all { !it.third })
        assertEquals(emptyList(), m.readAheadFrom(t))
    }
}
