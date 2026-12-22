package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core no-data-loss migration from legacy conversation.json into threads. */
class ChatMigrationTest {
    private val min = 60_000L
    private val t0 = 1_000_000_000_000L

    private fun line(role: String, text: String, at: Long, digested: Boolean = false) =
        """{"role":"$role","text":"$text","time":$at,"uid":"u$at","digested":"$digested"}"""

    private val legacy = "[" + listOf(
        line("user", "morning", t0, digested = true),
        line("jarvis", "Good morning.", t0 + min, digested = true),
        line("route", "ran here on Gemini", t0 + min + 1),
        line("sent", "To Priya's Jarvis: running late", t0 + 5 * min),
        line("received", "From Priya's Jarvis: no worries", t0 + 6 * min),
        line("user", "gym at 7", t0 + 3 * 3_600_000L),
        line("jarvis", "Moved.", t0 + 3 * 3_600_000L + min),
        line("decision", "Gemini's free limit is used up", t0 + 20 * 3_600_000L),
    ).joinToString(",") + "]"

    @Test fun legacyLinesSplitByContactGapAndCarryDigestedFlags() {
        val plan = ChatsMigration.plan(ChatsMigration.parseLegacy(legacy)!!, t0 + 10 * min)
        assertEquals("contact:priya", plan.single { it.thread.kind == ThreadKind.CONTACT }.thread.id)
        assertEquals(listOf("Gemini's free limit is used up"), plan.single { it.thread.kind == ThreadKind.ACTIVITY }.lines.map { it.text })
        val typed = plan.filter { it.thread.kind == ThreadKind.TYPED }.sortedBy { it.thread.startedAt }
        assertEquals(2, typed.size)
        assertEquals(listOf(true, true, false), typed[0].lines.map { it.digested })
        assertEquals(typed[0].thread.lastAt, typed[0].thread.recordedUntil)
        assertEquals(0L, typed[1].thread.recordedUntil)
    }

    @Test fun storeMigratesOnceAndKeepsLegacyFile() {
        val p = FakePlatform(now = t0 + 40 * 3_600_000L)
        p.files["conversation.json"] = legacy
        val chats = Chats(p)
        assertNull(p.files["conversation.json"])
        assertEquals(legacy, p.files["conversation.legacy.json"])
        assertNotNull(p.files[ThreadIds.INDEX_FILE])
        val ids = chats.threads.value.map { it.id }.toSet()
        p.files["conversation.json"] = "[]"
        assertEquals(ids, Chats(p).threads.value.map { it.id }.toSet())
    }

    @Test fun unreadableLegacyFileIsKeptAndPreThreadContactsSplit() {
        val p = FakePlatform()
        p.files["conversation.json"] = "not json"
        assertTrue(Chats(p).threads.value.isEmpty())
        assertEquals("not json", p.files["conversation.json"])

        val old = """[{"role":"user","text":"hi","time":1},{"role":"sent","text":"To Priya's Jarvis: x","time":3},{"role":"received","text":"From Priya's Jarvis: y","time":4}]"""
        val lines = ChatsMigration.parseLegacy(old)!!
        assertEquals(listOf(Message.JARVIS_THREAD, "contact:priya", "contact:priya"), lines.map { it.thread })
        assertTrue(lines.all { it.uid.isNotEmpty() })
    }
}
