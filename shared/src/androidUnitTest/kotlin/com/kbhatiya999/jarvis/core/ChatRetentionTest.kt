package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 22/2.4: the chats are pruned on their own, whatever the inbox wall does. */
class ChatRetentionTest {
    private val day = 86_400_000L

    @Test fun anOldThreadWhoseWordsMemoryHasGoes() {
        val p = FakePlatform()
        val chats = Chats(p)
        val had = chats.typedThread(); chats.add(had, Message.USER, "gym at 7")
        chats.markDigested(had, setOf(chats.linesOf(had).first().uid))
        p.now += 2 * day
        val captured = Talk(p.now); chats.writerFor(captured).addUser("a long talk"); chats.captured(captured.id, "cap1"); chats.voiceClosed(captured)
        p.now += 2 * day
        val never = chats.typedThread(); chats.add(never, Message.USER, "also I hurt my knee")
        p.now += 40 * day
        assertEquals(2, chats.prune(p.now))
        assertEquals(listOf(never), chats.threads.value.map { it.id }, "a line memory never had is never dropped")
        assertNull(p.files[ThreadIds.file(had)])
        assertNull(p.files[ThreadIds.file(captured.id)])
        assertNotNull(p.files[ThreadIds.file(never)])
    }

    @Test fun aRecentThreadIsKeptWhateverItHolds() {
        val p = FakePlatform()
        val chats = Chats(p)
        val a = chats.typedThread(); chats.add(a, Message.USER, "hi")
        chats.markDigested(a, setOf(chats.linesOf(a).first().uid))
        p.now += 29 * day
        assertEquals(0, chats.prune(p.now))
    }

    @Test fun aThreadWhoseTalkRecordWasWrittenGoes() {
        val p = FakePlatform()
        val chats = Chats(p)
        val a = chats.typedThread(); chats.add(a, Message.USER, "hi")
        chats.recordedThrough(a, chats.thread(a)!!.lastAt)
        p.now += 31 * day
        assertEquals(1, chats.prune(p.now))
    }

    @Test fun aFriendKeepsTheirLast500Lines() {
        val p = FakePlatform()
        val chats = Chats(p)
        val id = chats.contactThread("Asha")
        repeat(520) { chats.add(id, Message.RECEIVED, "From Asha's Jarvis: $it") }
        chats.prune(p.now)
        val lines = chats.messagesOf(id).value
        assertEquals(500, lines.size)
        assertEquals("From Asha's Jarvis: 20", lines.first().text)
        assertEquals(500, Chats(p).linesOf(id).size, "and it is saved")
    }

    @Test fun activityKeeps14DaysAnd1000Lines() {
        val p = FakePlatform()
        val chats = Chats(p)
        chats.note(Message.DECISION, "old one")
        p.now += 15 * day
        repeat(1_050) { chats.note(Message.DECISION, "n$it") }
        chats.prune(p.now)
        val lines = chats.linesOf(ThreadIds.ACTIVITY)
        assertEquals(1_000, lines.size)
        assertTrue(lines.none { it.text == "old one" })
        assertEquals("n50", lines.first().text)
    }

    @Test fun pruningRunsAtStartWithoutAnythingElseAndTheNextDayOnAnAdd() {
        val p = FakePlatform()
        val one = Chats(p)
        val a = one.typedThread(); one.add(a, Message.USER, "hi"); one.markDigested(a, setOf(one.linesOf(a).first().uid))
        p.now += 31 * day
        val two = Chats(p) // a start
        assertTrue(two.threads.value.isEmpty(), "gone at start")
        val b = two.typedThread(); two.add(b, Message.USER, "yo"); two.markDigested(b, setOf(two.linesOf(b).first().uid))
        p.now += 31 * day
        two.add(two.contactThread("Asha"), Message.RECEIVED, "From Asha's Jarvis: x") // the next day's first line prunes
        assertEquals(listOf("contact:asha"), two.threads.value.map { it.id })
    }
}
