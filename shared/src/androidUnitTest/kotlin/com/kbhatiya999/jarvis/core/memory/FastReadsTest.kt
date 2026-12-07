package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import dev.freellm.ChatMessage
import dev.freellm.ModelRef
import dev.freellm.Provider

/** 16/4.7: ready-made reads for the mind instead of raw Cypher, and reading ahead on the names the owner says. */
class FastReadsTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform

    @Test fun theReadyMadeReadsOnlyReadAndKeepPrivateFromAThirdParty() {
        val all = listOf(
            FastReads.find("gym plan", true), FastReads.due(7, true), FastReads.timeline("w1", true), FastReads.said("plumber", true),
            FastReads.find("gym plan", false), FastReads.due(7, false), FastReads.timeline("w1", false), FastReads.said("plumber", false),
            FastReads.neighbours("w1"),
        )
        assertTrue(all.none { Cypher.writesData(it.text) }, "none writes")
        assertTrue(all.none { "vault" in it.text && "<> 'vault'" !in it.text }, "the vault is only ever excluded")
        assertTrue("= 'normal'" in FastReads.find("x y", false).text && "= 'normal'" !in FastReads.find("x y", true).text)
        assertTrue("coalesce(t.visibility, 'private') = 'normal'" in FastReads.said("x", false).text, "talks are private by default")
        assertEquals("gym~ plan~", FastReads.lucene("gym, plan! a"))
        assertEquals(60, FastReads.due(400, true).params["days"], "a sane range")
        assertTrue("n.id AS id, n.code AS code," in FastReads.find("gym", true).text)
        val dueBranches = FastReads.due(7, true).text.split("UNION ALL")
        assertEquals(2, dueBranches.size)
        assertTrue(dueBranches.all { "n.id AS id, n.code AS code," in it })
    }

    @Test fun aReadOnlyRunIsOfferedTheFastReadsAndRunsThemThroughTheReader() = runBlocking<Unit> {
        val graph = FakeGraph { s, _, _ -> if ("Person {id:'me'}" in s) profileRow() else qr(listOf("id", "title"), listOf("w1", "Gym")) }
        val chat = FakeChat(call("find", "words" to "gym"), say("Gym is w1."))
        val rt = SkillRuntime(chat, graph).also { it.fastReads = GraphReader(graph) }
        val r = rt.run("where is the gym", ModelRef(Provider.GROQ, "openai/gpt-oss-120b"), "Monday", readOnly = true)
        assertEquals("Gym is w1.", r.text)
        val sent = graph.calls.single { "content_text" in it.first }
        assertFalse(sent.third, "a read"); assertTrue("= 'normal'" in sent.first, "Groq is a third party: normal items only")
        assertEquals("gym~", (sent.second["q"] as JsonPrimitive).content)
        assertTrue("w1" in (chat.seen.last().last() as ChatMessage.ToolResult).text)
        assertTrue((chat.seen.first().first() as ChatMessage.System).text.endsWith(FastReads.PREFER))
        val open = FakeChat(say("ok")).also { SkillRuntime(it, graph).also { r2 -> r2.fastReads = GraphReader(graph) }.run("x", ModelRef(Provider.GEMINI, "gemini-3.8-flash"), "Monday") }
        assertEquals(chat.toolsOffered.first() - FastReads.definitions.size + 1, open.toolsOffered.first(), "only read-only runs get them (and lose write-cypher)")
    }

    private fun entry(id: String, title: String, vis: String = "normal", archived: Boolean = false) = CatalogueEntry(id, listOf("Project"), title, null, "active", vis, archived = archived)

    @Test fun namesAreFoundAsWholeWordsLongestFirstAndNotTwice() {
        val cat = listOf(entry("p1", "Gym"), entry("p2", "Gym plan"), entry("p3", "Tax"), entry("p4", "Old move", archived = true), entry("p5", "Passport renewal"), entry("p6", "Plumber"))
        val found = FastReads.named("So about my GYM plan and the passport renewal, and the old move", cat, emptySet())
        assertEquals(listOf("p5", "p2"), found.map { it.id }, "longest first; archived never; a title under four letters (Gym) never")
        assertEquals(1, FastReads.named("gym plan, passport renewal", cat, emptySet(), limit = 1).size, "at most the limit a turn")
        assertEquals(listOf("p6"), FastReads.named("call the plumbers? no, the plumber", cat, emptySet()).map { it.id })
        assertEquals(emptyList(), FastReads.named("gym plan", cat, setOf("p1", "p2")).map { it.id })
        assertEquals(emptyList(), FastReads.named("taxi", cat, emptySet()), "whole words only")
    }

    @Test fun whatIsReadAheadIsShownToTheMindAndPrivateOnesNotToAThirdParty() {
        val r = qr(
            listOf("item", "item_vis", "status", "due", "rel", "kind", "other", "other_status", "other_at", "other_vis"),
            listOf("Gym plan", "normal", "active", "2026-12-07T19:00Z", "HAS", "Task", "Book a trainer", "active", null, "normal"),
            listOf("Gym plan", "normal", "active", "2026-12-07T19:00Z", "ABOUT", "Event", "done", null, "2026-11-30T19:00Z", "private"),
        )
        val a = FastReads.ahead("p2", "Gym plan", r)
        assertEquals("Gym plan, active, due 2026-12-07T19:00Z", a.lines.first())
        assertTrue(a.private, "a private neighbour makes it private")
        assertEquals("", FastReads.render(listOf(a), privateAllowed = false))
        val t = Talk(0).apply { readAhead["p2"] = a }
        val shown = Mind.request(t, "", "Monday", privateWithheld = false)
        assertTrue("READ AHEAD" in shown && "- [p2] Gym plan, active" in shown && "HAS Task \"Book a trainer\", active" in shown, shown)
        assertFalse("READ AHEAD" in Mind.request(t, "", "Monday", privateWithheld = true))
    }

    @Test fun aNameSaidInATalkIsReadAheadBehindTheWall() {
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
        m.catalogue.value = Catalogue.Saved(listOf(entry("p2", "Gym plan")), platform.now, "api:neo4j+s://test.databases.neo4j.io/" + m.settings.neo4jDatabase)
        val t = Talk(0).apply { endTurn(1, "the gym plan needs a rethink", "") }
        m.followTalk(t)
        assertEquals(listOf("p2"), t.readAhead.keys.toList())
        assertTrue("HAS Task \"Book a trainer\", active" in t.readAhead["p2"]!!.lines, t.readAhead.toString())
        assertTrue(graph.calls.all { !it.third }, "only reads")
        assertEquals(emptyList(), m.readAheadFrom(t), "not read twice")
        m.settings.inboxWall = false
        m.followTalk(Talk(0).apply { endTurn(1, "gym plan", "") })
        assertEquals(1, graph.calls.size, "with the wall off nothing is read ahead")
    }
}
