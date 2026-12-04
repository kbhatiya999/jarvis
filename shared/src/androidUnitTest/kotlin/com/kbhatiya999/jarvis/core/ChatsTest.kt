package com.kbhatiya999.jarvis.core

import dev.freellm.ChatMessage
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 22/2.2, 22/6.1: the store: ids and kinds, one file per thread, only the touched one written, restart, a lost index entry, what memory has had marked per thread. */
class ChatsTest {
    @Test fun everyKindOfThreadHasItsIdAndKind() {
        val p = FakePlatform()
        val chats = Chats(p)
        val talk = Talk(p.now)
        assertEquals(talk.id, chats.openVoice(talk, "chat screen"))
        chats.add(talk.id, Message.USER, "hello there")
        val typed = chats.typedThread()
        assertEquals(talk.id, typed, "an open talk takes the typed lines")
        chats.voiceClosed(talk)
        val later = chats.typedThread()
        assertTrue(later.startsWith("t-"), later)
        chats.add(later, Message.USER, "what is on today")
        chats.add(chats.contactThread("Asha"), Message.RECEIVED, "From Asha's Jarvis: hi")
        chats.add(chats.geminiThread("Gemini"), Message.RECEIVED, "From the Gemini app: done")
        chats.note(Message.DECISION, "Stayed quiet: nothing due")
        val kinds = chats.threads.value.associate { it.id to it.kind }
        assertEquals(ThreadKind.VOICE, kinds[talk.id])
        assertEquals(ThreadKind.TYPED, kinds[later])
        assertEquals(ThreadKind.CONTACT, kinds["contact:asha"])
        assertEquals(ThreadKind.GEMINI, kinds[ThreadIds.GEMINI])
        assertEquals(ThreadKind.ACTIVITY, kinds[ThreadIds.ACTIVITY])
        assertEquals("chat screen", chats.thread(talk.id)!!.origin)
        assertEquals("hello there", chats.thread(talk.id)!!.title, "the title is the first thing the user said")
        assertEquals(talk.id, chats.thread(talk.id)!!.talkId)
    }

    @Test fun aThreadWithNoLineIsNotOnDisk() {
        val p = FakePlatform()
        val chats = Chats(p)
        chats.openVoice(Talk(p.now))
        chats.typedThread(newChat = true)
        assertTrue(p.files.isEmpty(), p.files.keys.toString())
        assertTrue(chats.threads.value.isEmpty())
    }

    @Test fun aWriteTouchesOnlyTheThreadThatChanged() {
        val p = FakePlatform()
        val chats = Chats(p)
        val a = chats.typedThread(); chats.add(a, Message.USER, "first chat")
        p.now += 2 * 3_600_000L
        val b = chats.typedThread(); assertTrue(a != b, "two hours later is another thread")
        chats.add(b, Message.USER, "second chat")
        val before = p.files.toMap()
        chats.add(b, Message.JARVIS, "an answer")
        val changed = p.files.filter { before[it.key] != it.value }.keys
        assertEquals(setOf(ThreadIds.INDEX_FILE, ThreadIds.file(b)), changed, "the other thread's file was not written")
    }

    @Test fun threadsAndTheirLinesSurviveARestart() {
        val p = FakePlatform()
        val one = Chats(p)
        val id = one.typedThread()
        one.add(id, Message.USER, "move the gym to 7")
        one.add(id, Message.JARVIS, "Moved.")
        one.markDigested(id, setOf(one.linesOf(id).first().uid))
        val uids = one.linesOf(id).map { it.uid }
        val two = Chats(p)
        assertEquals(listOf(id), two.threads.value.map { it.id })
        assertEquals(uids, two.messagesOf(id).value.map { it.uid }, "lines keep their lasting ids")
        assertEquals(listOf(true, false), two.messagesOf(id).value.map { it.digested })
        assertEquals("move the gym to 7", two.thread(id)!!.title)
        assertEquals(one.thread(id)!!.digestedUntil, two.thread(id)!!.digestedUntil)
    }

    @Test fun anIndexEntryThatLostItsDetailsIsRebuiltFromItsFile() {
        val p = FakePlatform()
        val one = Chats(p)
        val id = one.typedThread()
        one.add(id, Message.USER, "remind me to call the plumber")
        val listed = one.thread(id)!!
        p.files[ThreadIds.INDEX_FILE] = """{"v":1,"threads":[{"id":"$id"},{"id":"ghost"}]}"""
        val two = Chats(p)
        assertEquals(listOf(listed), two.threads.value, "rebuilt from the thread's own file; an entry with no file is dropped")
        assertEquals(listOf("remind me to call the plumber"), two.messagesOf(id).value.map { it.text })
    }

    @Test fun linesOfAThreadAreReadOnlyWhenAskedFor() {
        val p = FakePlatform()
        val one = Chats(p)
        val id = one.typedThread(); one.add(id, Message.USER, "old chat")
        p.now += 30L * 86_400_000L - 1_000
        val two = Chats(p)
        assertTrue(p.files.isNotEmpty())
        assertEquals(listOf("old chat"), two.messagesOf(id).value.map { it.text })
    }

    @Test fun aStreamingTurnIsKeptWhenItEndsAndAnEmptyOneIsDropped() {
        val p = FakePlatform()
        val chats = Chats(p)
        val talk = Talk(p.now)
        val w = chats.writerFor(talk)
        w.userDelta("what's on "); w.userDelta("today")
        w.jarvisDelta("Two things.")
        assertTrue(p.files.isEmpty(), "nothing is written while a turn streams")
        w.closeTurn()
        assertEquals(listOf("what's on today", "Two things."), chats.messagesOf(talk.id).value.map { it.text })
        w.jarvisDelta("") ; w.closeTurn()
        assertEquals(2, chats.messagesOf(talk.id).value.size)
    }

    @Test fun whatMemoryHasHadIsMarkedPerThread() {
        val chats = Chats(FakePlatform())
        val a = chats.typedThread(); chats.add(a, Message.USER, "move the gym to 7"); chats.add(a, Message.JARVIS, "Moved."); chats.add(a, Message.USER, "also I hurt my knee")
        chats.add(chats.contactThread("Asha"), Message.USER, "not a Jarvis line")
        chats.markDigested(a, setOf(chats.linesOf(a).first().uid))
        assertEquals(listOf("also I hurt my knee"), chats.undigested(a).map { it.text }, "starts at the first line memory has not had")
        assertEquals(chats.linesOf(a).first().time, chats.thread(a)!!.digestedUntil)
    }

    @Test fun aReplyIsUnreadUnlessItsThreadIsOpen() {
        val chats = Chats(FakePlatform())
        val a = chats.typedThread(); chats.add(a, Message.USER, "hi")
        chats.openThread = a
        chats.add(a, Message.JARVIS, "hello")
        assertFalse(chats.thread(a)!!.unread)
        chats.openThread = null
        chats.add(a, Message.JARVIS, "are you there")
        assertTrue(chats.thread(a)!!.unread)
        chats.markRead(a)
        assertFalse(chats.thread(a)!!.unread)
    }

    @Test fun deletingAThreadRemovesItsFileAndClearAllKeepsFriends() {
        val p = FakePlatform()
        val chats = Chats(p)
        val a = chats.typedThread(); chats.add(a, Message.USER, "hi")
        chats.add(chats.contactThread("Asha"), Message.SENT, "To Asha's Jarvis: x")
        chats.note(Message.DECISION, "noted")
        chats.clearAll()
        assertEquals(listOf("contact:asha"), chats.threads.value.map { it.id })
        assertNull(p.files[ThreadIds.file(a)])
        assertNotNull(p.files[ThreadIds.file("contact:asha")])
        assertEquals(listOf("contact:asha"), Chats(p).threads.value.map { it.id }, "and it stays gone after a restart")
    }

    @Test fun twoIdsNeverShareAFile() {
        assertTrue(ThreadIds.file("contact:a b") != ThreadIds.file("contact:a_b"))
        assertEquals("chat-t-1-00ab.json", ThreadIds.file("t-1-00ab"))
    }

    // ---- the digest reads per thread (22/4.4)

    @Test fun aVoiceConversationIsDigestedOnceAndOnlyWhatMemoryHadNot() = runBlocking {
        val jarvis = Jarvis.fresh(FakePlatform())
        val chat = FakeChat(say("Saved that your knee hurts."))
        val m = Memory(jarvis, FakeGraph(), chat).also { it.settings.inboxWall = false }
        m.settings.offloadFirst = false; m.settings.clearWaiting()
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://x.databases.neo4j.io"; neo4jPassword = "pw"; graphReady = true
            powerful = false; resetChosen(TaskClass.LIGHT); geminiQuotaUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        jarvis.chats.Writer(jarvis.chats.typedThread()).apply { addUser("ugh my knee hurts after the run"); jarvisDelta("Sorry to hear that."); closeTurn() }
        assertTrue(m.digest())
        val request = (chat.seen.single().last() as ChatMessage.User).text
        assertTrue("User: ugh my knee hurts after the run" in request && "Jarvis: Sorry to hear that." in request, request)
        assertTrue(jarvis.chats.undigestedThreads().isEmpty())
        assertFalse(m.digest(), "nothing new: no second run")
    }
}
