package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core no-data-loss retention rules for chats. */
class ChatRetentionTest {
    private val day = 86_400_000L

    @Test fun undigestedThreadNeverDroppedWhileDigestedCapturedAndRecordedGoAfter30Days() {
        val p = FakePlatform()
        val chats = Chats(p)
        val digested = chats.typedThread(); chats.add(digested, Message.USER, "gym at 7")
        chats.markDigested(digested, setOf(chats.linesOf(digested).first().uid))
        p.now += 2 * day
        val captured = Talk(p.now); chats.writerFor(captured).addUser("a long talk"); chats.captured(captured.id, "cap1"); chats.voiceClosed(captured)
        p.now += 2 * day
        val recorded = chats.typedThread(); chats.add(recorded, Message.USER, "recorded"); chats.recordedThrough(recorded, chats.thread(recorded)!!.lastAt)
        p.now += 2 * day
        val never = chats.typedThread(); chats.add(never, Message.USER, "also I hurt my knee")
        p.now += 25 * day
        assertEquals(0, chats.prune(p.now), "under 30 days keeps everything")
        p.now += 15 * day
        assertEquals(3, chats.prune(p.now))
        assertEquals(listOf(never), chats.threads.value.map { it.id })
        assertNull(p.files[ThreadIds.file(digested)])
        assertNull(p.files[ThreadIds.file(captured.id)])
        assertNotNull(p.files[ThreadIds.file(never)])
    }

    @Test fun contactAndActivityLineAndAgeCaps() {
        val p = FakePlatform()
        val chats = Chats(p)
        val id = chats.contactThread("Asha")
        repeat(520) { chats.add(id, Message.RECEIVED, "From Asha's Jarvis: $it") }
        chats.note(Message.DECISION, "old one")
        p.now += 15 * day
        repeat(1_050) { chats.note(Message.DECISION, "n$it") }
        chats.prune(p.now)
        assertEquals(500, Chats(p).linesOf(id).size)
        assertEquals("From Asha's Jarvis: 20", Chats(p).linesOf(id).first().text)
        val act = chats.linesOf(ThreadIds.ACTIVITY)
        assertEquals(1_000, act.size)
        assertTrue(act.none { it.text == "old one" })
    }

    @Test fun pruningRunsAtStartAndNextDayOnAdd() {
        val p = FakePlatform()
        val one = Chats(p)
        val a = one.typedThread(); one.add(a, Message.USER, "hi"); one.markDigested(a, setOf(one.linesOf(a).first().uid))
        p.now += 31 * day
        val two = Chats(p)
        assertTrue(two.threads.value.isEmpty())
        val b = two.typedThread(); two.add(b, Message.USER, "yo"); two.markDigested(b, setOf(two.linesOf(b).first().uid))
        p.now += 31 * day
        two.add(two.contactThread("Asha"), Message.RECEIVED, "From Asha's Jarvis: x")
        assertEquals(listOf("contact:asha"), two.threads.value.map { it.id })
    }
}
