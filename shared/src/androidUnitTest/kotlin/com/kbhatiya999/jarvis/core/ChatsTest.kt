package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core persistence, recovery, digest tracking, and deletion rules for chat threads. */
class ChatsTest {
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

    @Test fun whatMemoryHasHadIsMarkedPerThread() {
        val chats = Chats(FakePlatform())
        val a = chats.typedThread(); chats.add(a, Message.USER, "move the gym to 7"); chats.add(a, Message.JARVIS, "Moved."); chats.add(a, Message.USER, "also I hurt my knee")
        chats.add(chats.contactThread("Asha"), Message.USER, "not a Jarvis line")
        chats.markDigested(a, setOf(chats.linesOf(a).first().uid))
        assertEquals(listOf("also I hurt my knee"), chats.undigested(a).map { it.text }, "starts at the first line memory has not had")
        assertEquals(chats.linesOf(a).first().time, chats.thread(a)!!.digestedUntil)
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
}
