package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.Doc
import com.kbhatiya999.jarvis.core.memory.local.LocalSearch
import com.kbhatiya999.jarvis.core.memory.local.WordIndex
import com.kbhatiya999.jarvis.core.memory.local.Words
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import dev.freellm.ChatMessage

/** The phone's own word search: forgiving matches, sensible order, privacy kept, and the sources it covers. */
class WordSearchTest {
    private val t0 = 1_800_000_000_000L

    private val docs = listOf(
        Doc("memory", "Submit the passport form", "Task, in Travel", "w-form", t0 - 86_400_000L),
        Doc("memory", "Call Mom on Sunday", "Task, in Family", "w-mom", t0, visibility = "private"),
        Doc("memory", "Preparing for the interview", "Project", "p-int", t0 - 30 * 86_400_000L),
        Doc("memory", "Morning walk", "Routine, in Health", "r-walk"),
        Doc("chat", "", "I keep forgetting the passport photos", time = t0 - 3_600_000L, who = "you"),
    )
    private val index = WordIndex(docs)

    private fun ids(q: String, privateAllowed: Boolean = true) = index.search(q, now = t0) { privateAllowed || it.visibility == "normal" }.map { it.doc.id ?: it.doc.kind }

    @Test fun wordsAreComparedWithoutCaseAccentsOrEndings() {
        assertEquals(listOf("cafe", "prepar", "form", "carry"), Words.tokens("Café, PREPARING forms; carries!"))
        assertEquals(1, Words.distance("pasport", "passport", 2))
        assertEquals(1, Words.distance("fomr", "form", 1), "two letters swapped is one slip")
        assertEquals(2, Words.distance("abcdef", "abcxyz", 1), "more than allowed stops early")
    }

    @Test fun findsExactPrefixAndTypo() {
        assertEquals("w-form", ids("passport form").first(), "both words match the title")
        assertEquals("p-int", ids("interv").first(), "a half-said word matches by its start")
        assertEquals("p-int", ids("intreview").first(), "a typo in a long word still finds it")
        assertEquals("p-int", ids("prepare").first(), "preparing and prepare meet once their endings are trimmed")
        assertTrue(ids("zebra").isEmpty())
    }

    @Test fun moreMatchedWordsWinThenTitlesThenNewer() {
        val hits = ids("passport")
        assertEquals("w-form", hits[0], "a word in the title counts double")
        assertEquals("chat", hits[1])
        assertEquals("w-form", ids("passport form").first())
    }

    @Test fun privateItemsStayOutForAThirdParty() {
        assertEquals("w-mom", ids("mom").first())
        assertTrue(ids("mom", privateAllowed = false).isEmpty())
    }

    @Test fun theSearchCoversMemoryTheWorkingSetChatsAndWordsStillWaiting() {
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
        val all = LocalSearch.docs(listOf(CatalogueEntry("a-health", listOf("Area"), "Health", null, null)), ws, chats, listOf(waiting))
        val search = WordIndex(all)
        fun top(q: String) = search.search(q, now = t0).first().doc
        assertEquals("a-health", top("helth").id)
        assertEquals("w-tax", top("tax").id)
        assertEquals("e1", top("plumber").id)
        assertEquals("e-wait", top("cardamom").id); assertEquals("waiting", top("cardamom").kind)
        assertEquals("you", top("bike keys").who)
        assertEquals("asha", top("dinner").who)
        assertTrue(search.search("quick model").isEmpty(), "the app's own route lines are not searched")
    }

    @Test fun hitsReadAsPlainLinesWithIds() {
        val text = LocalSearch.format(index.search("passport", now = t0), { "Sat" })
        assertTrue("memory: \"Submit the passport form\" [Task, in Travel] id w-form" in text, text)
        assertTrue("chat, you (Sat): \"I keep forgetting the passport photos\"" in text, text)
        assertTrue(LocalSearch.format(emptyList(), { "" }).startsWith("Nothing on this phone matches"))
    }

    @Test fun theCatalogueIsReadWithTheWorkingSetAndSearchedByTheModel() = runBlocking {
        val jarvis = Jarvis.setUp(FakePlatform())
        val platform = jarvis.platform as FakePlatform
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
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = false }
        m.settings.offloadFirst = false; m.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://one.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true
            powerful = false; resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY); geminiQuotaUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        m.refreshWorkingSet()
        assertEquals(2, m.catalogue.value.items.size, "read with the working set")
        assertTrue(platform.files.containsKey(Catalogue.FILE), "kept in a file for a cold start")
        assertEquals("w-form", m.searchHere("passport").first().doc.id)
        assertFalse(m.searchText("mom", privateAllowed = false).contains("Call Mom"))

        graph.calls.clear()
        m.refreshWorkingSet()
        assertTrue(graph.calls.none { it.first == Catalogue.QUERY }, "a fresh catalogue is not read again")

        m.ask("which form was that?", Source.TEXT)
        val toolResult = chat.seen.last().filterIsInstance<ChatMessage.ToolResult>().single()
        assertTrue("Submit the passport form" in toolResult.text && "id w-form" in toolResult.text, toolResult.text)
        assertTrue(chat.seen.first().first().let { (it as ChatMessage.System).text.contains("search_here") }, "the skill tells the model the search exists")
    }
}
