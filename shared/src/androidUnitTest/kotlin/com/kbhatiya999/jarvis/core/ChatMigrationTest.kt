package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 22/2.3: the old conversation.json becomes threads once, and the old file is kept. */
class ChatMigrationTest {
    private val min = 60_000L
    private val t0 = 1_000_000_000_000L

    private fun line(role: String, text: String, at: Long, digested: Boolean = false, thread: String? = null) =
        """{"role":"$role","text":"$text","time":$at,"uid":"u$at","digested":"$digested"""" + (thread?.let { ""","thread":"$it"""" } ?: "") + "}"

    private val legacy = "[" + listOf(
        line("user", "morning", t0, digested = true),
        line("jarvis", "Good morning.", t0 + min, digested = true),
        line("route", "ran here on Gemini", t0 + min + 1),
        line("decision", "Saved: a thing", t0 + min + 2),
        line("sent", "To Priya's Jarvis: running late", t0 + 5 * min),
        line("received", "From Priya's Jarvis: no worries", t0 + 6 * min),
        line("user", "gym at 7", t0 + 3 * 3_600_000L),
        line("jarvis", "Moved.", t0 + 3 * 3_600_000L + min),
        line("decision", "Basics refreshed", t0 + 3 * 3_600_000L + 2 * min),
        line("decision", "Gemini's free limit is used up", t0 + 20 * 3_600_000L),
    ).joinToString(",") + "]"

    @Test fun friendsGoToTheirThreadAndJarvisLinesAreSplitByTheGap() {
        val plan = ChatsMigration.plan(ChatsMigration.parseLegacy(legacy)!!, 0)
        val contact = plan.single { it.thread.kind == ThreadKind.CONTACT }
        assertEquals("contact:priya", contact.thread.id)
        assertEquals(listOf("To Priya's Jarvis: running late", "From Priya's Jarvis: no worries"), contact.lines.map { it.text })
        val typed = plan.filter { it.thread.kind == ThreadKind.TYPED }.sortedBy { it.thread.startedAt }
        assertEquals(2, typed.size)
        assertEquals(listOf("morning", "Good morning.", "ran here on Gemini", "Saved: a thing"), typed[0].lines.map { it.text }, "the steps stay with their group")
        assertEquals(listOf("gym at 7", "Moved.", "Basics refreshed"), typed[1].lines.map { it.text })
        assertEquals("morning", typed[0].thread.title)
        assertEquals("migrated", typed[0].thread.origin)
        val activity = plan.single { it.thread.kind == ThreadKind.ACTIVITY }
        assertEquals(listOf("Gemini's free limit is used up"), activity.lines.map { it.text }, "a decision long after any talk is background activity")
    }

    @Test fun digestedFlagsAreCarriedAndRecordedUntilIsSetBeforeTalksWrittenUntil() {
        val plan = ChatsMigration.plan(ChatsMigration.parseLegacy(legacy)!!, t0 + 10 * min)
        val typed = plan.filter { it.thread.kind == ThreadKind.TYPED }.sortedBy { it.thread.startedAt }
        assertEquals(listOf(true, true, false, false), typed[0].lines.map { it.digested })
        assertEquals(t0 + min, typed[0].thread.digestedUntil)
        assertEquals(typed[0].thread.lastAt, typed[0].thread.recordedUntil, "its Talk record was written")
        assertEquals(0L, typed[1].thread.recordedUntil, "a later thread was not")
    }

    @Test fun theStoreMigratesOnceAndKeepsTheOldFile() {
        val p = FakePlatform(now = t0 + 40 * 3_600_000L)
        p.files["conversation.json"] = legacy
        val chats = Chats(p)
        assertNull(p.files["conversation.json"])
        assertEquals(legacy, p.files["conversation.legacy.json"])
        assertNotNull(p.files[ThreadIds.INDEX_FILE])
        assertEquals(4, chats.threads.value.size)
        val ids = chats.threads.value.map { it.id }.toSet()
        p.files["conversation.json"] = "[]" // a file that turns up later is not read again
        assertEquals(ids, Chats(p).threads.value.map { it.id }.toSet())
    }

    @Test fun aFileFromBeforeThreadsMovesFriendsLinesByTheirText() {
        val old = """[{"role":"user","text":"hi","time":1},{"role":"sent","text":"To Priya's Jarvis: x","time":3},{"role":"received","text":"From Priya's Jarvis: y","time":4}]"""
        val lines = ChatsMigration.parseLegacy(old)!!
        assertEquals(listOf(Message.JARVIS_THREAD, "contact:priya", "contact:priya"), lines.map { it.thread })
        assertTrue(lines.all { it.uid.isNotEmpty() })
    }

    @Test fun aFileThatCannotBeReadIsKept() {
        val p = FakePlatform()
        p.files["conversation.json"] = "not json"
        val chats = Chats(p)
        assertTrue(chats.threads.value.isEmpty())
        assertEquals("not json", p.files["conversation.json"])
    }
}
