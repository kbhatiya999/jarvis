package com.kbhatiya999.jarvis.core

import com.kbhatiya999.jarvis.core.memory.ChatMessage
import com.kbhatiya999.jarvis.core.memory.ConnectionMode
import com.kbhatiya999.jarvis.core.memory.FakeChat
import com.kbhatiya999.jarvis.core.memory.FakeGraph
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.TaskClass
import com.kbhatiya999.jarvis.core.memory.say
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** One chat with Jarvis, one per friend; what memory has had is marked, and only that is ever trimmed. */
class ConversationThreadsTest {
    @Test fun aChatFromBeforeThreadsMovesFriendsLinesToTheirOwnChat() {
        val p = FakePlatform()
        p.files["conversation.json"] = """[{"role":"user","text":"hi","time":1},{"role":"jarvis","text":"Hello.","time":2},""" +
            """{"role":"sent","text":"To Priya's Jarvis: running late","time":3},{"role":"received","text":"From Priya's Jarvis: no worries","time":4}]"""
        val c = Conversation(p)
        assertEquals(listOf("hi", "Hello."), c.inThread(Message.JARVIS_THREAD).map { it.text })
        assertEquals(2, c.inThread(Message.contactThread("Priya")).size)
        assertEquals(listOf(Message.contactThread("priya")), c.friendThreads())
        assertTrue(c.messages.value.all { it.uid.isNotEmpty() }, "every line gets a lasting id")
        c.save()
        val again = Conversation(p)
        assertEquals(c.messages.value.map { it.uid to it.thread }, again.messages.value.map { it.uid to it.thread }, "ids and chats survive a restart")
    }

    @Test fun messagesToAndFromAFriendGoToTheirChat() {
        val c = Conversation(FakePlatform())
        c.addSent("Asha", "on my way"); c.addReceived("Asha", "great")
        c.createWriter().apply { addUser("what's on today"); closeTurn() }
        assertEquals(2, c.inThread(Message.contactThread("asha")).size)
        assertEquals(listOf("what's on today"), c.inThread(Message.JARVIS_THREAD).map { it.text })
    }

    @Test fun whatMemoryHasHadIsMarkedAndOnlyThatIsTrimmed() {
        val p = FakePlatform()
        val c = Conversation(p)
        c.createWriter().apply { addUser("move the gym to 7"); closeTurn() }
        c.addJarvis("Moved.")
        c.createWriter().apply { addUser("also I hurt my knee"); closeTurn() }
        c.markSaidDigested("move the gym to 7")
        assertEquals(listOf("also I hurt my knee"), c.undigested().map { it.text }, "starts at the first line memory has not had")
        p.now += 40L * 86_400_000L
        c.trim(olderThan = p.now - 30L * 86_400_000L)
        assertEquals(listOf("also I hurt my knee"), c.messages.value.map { it.text }, "an old line memory never had is kept; the rest went")
        c.markDigested(c.messages.value.map { it.uid }.toSet())
        c.trim(olderThan = p.now - 30L * 86_400_000L)
        assertTrue(c.messages.value.isEmpty())
    }

    @Test fun aVoiceConversationIsDigestedOnceAndOnlyWhatMemoryHadNot() = runBlocking {
        val jarvis = Jarvis.setUp(FakePlatform())
        val chat = FakeChat(say("Saved that your knee hurts."))
        val m = Memory(jarvis, FakeGraph(), chat)
        m.settings.offloadFirst = false; m.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://x.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true
            powerful = false; resetChosen(TaskClass.LIGHT); geminiQuotaUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        jarvis.conversation.markDigested(jarvis.conversation.messages.value.map { it.uid }.toSet()) // the shared chat holds other tests' lines
        jarvis.conversation.createWriter().apply { addUser("ugh my knee hurts after the run"); jarvisDelta("Sorry to hear that."); closeTurn() }
        assertTrue(m.digest())
        val request = (chat.seen.single().last() as ChatMessage.User).text
        assertTrue("User: ugh my knee hurts after the run" in request && "Jarvis: Sorry to hear that." in request, request)
        assertTrue(jarvis.conversation.undigested().isEmpty())
        assertFalse(m.digest(), "nothing new: no second run")
    }
}
