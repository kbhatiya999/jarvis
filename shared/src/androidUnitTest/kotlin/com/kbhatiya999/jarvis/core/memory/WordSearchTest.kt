package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.Doc
import com.kbhatiya999.jarvis.core.memory.local.LocalSearch
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.WordIndex
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetStore
import dev.freellm.ChatMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Core local word-search matching, privacy filtering, and catalogue caching (wall ON). */
class WordSearchTest {
    private val t0 = 1_800_000_000_000L

    private val docs = listOf(
        Doc("memory", "Submit the passport form", "Task, in Travel", "w-form", t0 - 86_400_000L),
        Doc("memory", "Call Mom on Sunday", "Task, in Family", "w-mom", t0, visibility = "private"),
        Doc("memory", "Preparing for the interview", "Project", "p-int", t0 - 30 * 86_400_000L),
        Doc("chat", "", "I keep forgetting the passport photos", time = t0 - 3_600_000L, who = "you"),
    )
    private val index = WordIndex(docs)

    private fun ids(q: String, privateAllowed: Boolean = true) = index.search(q, now = t0) { privateAllowed || it.visibility == "normal" }.map { it.doc.id ?: it.doc.kind }

    @Test fun findsExactPrefixAndTypo() {
        assertEquals("w-form", ids("passport form").first())
        assertEquals("p-int", ids("interv").first())
        assertEquals("p-int", ids("intreview").first())
        assertEquals("p-int", ids("prepare").first())
        assertTrue(ids("zebra").isEmpty())
    }

    @Test fun privateItemsStayOutForAThirdParty() {
        assertEquals("w-mom", ids("mom").first())
        assertTrue(ids("mom", privateAllowed = false).isEmpty())
    }

    @Test fun theSearchCoversMemoryWorkingSetChatsAndWaiting() {
        val ws = WorkingSetReader.fromRow(mapOf(
            "ready" to json(1),
            "deadlines" to json(listOf(mapOf("id" to "w-tax", "title" to "File the tax return", "due_ms" to t0, "vis" to "normal"))),
            "fresh" to json(listOf(mapOf("id" to "e1", "words" to "the plumber comes Friday", "at_ms" to t0, "sorted" to false, "vis" to "normal"))),
        ), t0, "api:x", "UTC")
        val waiting = SaidWords.said("e-wait", "buy cardamom for the chai", t0, "text")
        val chats = listOf(
            Message(Message.USER, "where did I put the bike keys", t0, uid = "u1"),
            Message(Message.RECEIVED, "dinner at eight works", t0, uid = "u2", thread = Message.contactThread("Asha")),
            Message(Message.ROUTE, "ran here on a quick model", t0, uid = "u3"),
        )
        val search = WordIndex(LocalSearch.docs(listOf(CatalogueEntry("a-health", listOf("Area"), "Health", null, null)), ws, chats, listOf(waiting)))
        assertEquals("a-health", search.search("helth", now = t0).first().doc.id)
        assertEquals("w-tax", search.search("tax", now = t0).first().doc.id)
        assertEquals("e-wait", search.search("cardamom", now = t0).first().doc.id)
        assertEquals("you", search.search("bike keys", now = t0).first().doc.who)
        assertTrue(search.search("quick model", now = t0).isEmpty())
    }

    @Test fun theCatalogueIsCachedAndSearchedByTheModel() = runBlocking {
        val platform = FakePlatform()
        val jarvis = Jarvis.fresh(platform)
        platform.files.remove(WorkingSetStore.FILE); platform.files.remove(Catalogue.FILE)
        val graph = FakeGraph { s, _, _ ->
            when (s) {
                WorkingSetReader.QUERY -> qr(listOf("ready", "name", "timezone"), listOf(1, "kb", "UTC"))
                Catalogue.QUERY -> qr(
                    listOf("id", "kinds", "title", "home", "status", "vis", "updated_ms", "archived"),
                    listOf("w-form", listOf("Task"), "Submit the passport form", "Travel", "active", "normal", t0, false),
                    listOf("w-mom", listOf("Task"), "Call Mom", "Family", "active", "private", t0, false),
                )
                else -> qr(emptyList())
            }
        }
        val chat = FakeChat(call(PhoneTools.SEARCH_HERE, "words" to "pasport"), say("It's the passport form task."))
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = true }
        m.settings.offloadFirst = false; m.settings.clearWaiting()
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://one.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true
            powerful = false; resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY); geminiQuotaUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        m.refreshWorkingSet()
        assertEquals(2, m.catalogue.value.items.size)
        assertTrue(platform.files.containsKey(Catalogue.FILE))
        assertEquals("w-form", m.searchHere("passport").first().doc.id)
        assertFalse(m.searchText("mom", privateAllowed = false).contains("Call Mom"))

        graph.calls.clear()
        m.refreshWorkingSet()
        assertTrue(graph.calls.none { it.first == Catalogue.QUERY })

        m.ask("which form was that?", Source.TEXT)
        val toolResult = chat.seen.last().filterIsInstance<ChatMessage.ToolResult>().single()
        assertTrue("Submit the passport form" in toolResult.text && "id w-form" in toolResult.text)
    }
}
