package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText
import com.kbhatiya999.jarvis.core.memory.local.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 21/3.1: the change log: kept in a file, undo only while unsent, history of the last 50 settled, and one line for the prompts. */
class PhoneChangesTest {
    private val platform = FakePlatform()
    private fun entry(id: String, kind: ChangeKind = ChangeKind.DONE, at: Long = 1L, transport: Transport = Transport.PHONE_CHANGE, status: ChangeStatus = ChangeStatus.UNSENT, vis: String = "normal") =
        PhoneChange(id, at, kind, ChangeTarget("w-$id", "routine", "Gym $id", vis), mapOf(PhoneChange.OUTCOME to "done"), "why", "today", capture = if (transport == Transport.CAPTURE) "cap-$id" else null, transport = transport, status = status)

    @Test fun entriesSurviveARestartWithEveryField() {
        val log = PhoneChangeLog(platform)
        log.add(entry("a").copy(note = "n", queued = true))
        val again = PhoneChangeLog(platform).all().single()
        assertEquals(entry("a").copy(note = "n", queued = true), again)
    }

    @Test fun anUnsentEntryCanBeUndoneButNotOneSentQueuedOrWithWordsInACapture() {
        val log = PhoneChangeLog(platform)
        log.add(entry("a")); log.add(entry("b", status = ChangeStatus.SENT)); log.add(entry("c").copy(queued = true)); log.add(entry("d", transport = Transport.CAPTURE))
        assertTrue(log.undo("a")); assertFalse(log.undo("b")); assertFalse(log.undo("c")); assertFalse(log.undo("d")); assertFalse(log.undo("nope"))
        assertEquals(listOf("b", "c", "d"), log.all().map { it.id })
    }

    @Test fun aSentEntryIsNotReplacedByAnAddWithTheSameId() {
        val log = PhoneChangeLog(platform)
        log.add(entry("a")); log.markSent(listOf("a")); log.add(entry("a", kind = ChangeKind.SKIPPED))
        assertEquals(ChangeKind.DONE, log.get("a")!!.kind)
    }

    @Test fun settlingKeepsTheLastFiftyAsHistoryAndTheRestGo() {
        val log = PhoneChangeLog(platform)
        for (i in 1..60) log.add(entry("e$i", at = i.toLong()))
        log.add(entry("open", at = 100))
        for (i in 1..60) log.settle("e$i", if (i % 2 == 0) ChangeStatus.APPLIED else ChangeStatus.REJECTED, "note $i")
        assertEquals(PhoneChangeLog.HISTORY, log.history().size, "history reads newest first and holds fifty")
        log.prune(1_000L)
        assertEquals(PhoneChangeLog.HISTORY, log.history().size)
        assertEquals("e60", log.history().first().id)
        assertEquals(listOf("open"), log.active().map { it.id }, "only the open one is still in play")
        assertNotNull(log.get("open")); assertNull(log.get("e1"))
    }

    @Test fun localEntriesAgeOutAfterADay() {
        val log = PhoneChangeLog(platform)
        log.add(entry("l", transport = Transport.LOCAL, at = 0L)); log.add(entry("p", at = 0L))
        log.prune(PhoneChangeLog.LOCAL_MAX_AGE_MS + 1)
        assertEquals(listOf("p"), log.all().map { it.id })
    }

    @Test fun theLineForPromptsListsWhatWaitsAndWithholdsPrivateOnes() {
        val log = listOf(entry("a"), entry("b", vis = "private"), entry("c", status = ChangeStatus.APPLIED), entry("l", transport = Transport.LOCAL))
        val line = PhoneChangeText.line(log, { "T$it" }, privateAllowed = true)!!
        assertTrue(line.startsWith("Changed on this phone, not yet applied by Gemini: "), line)
        assertTrue("Gym a" in line && "Gym b" in line && "Gym c" !in line && "Gym l" !in line, line)
        assertFalse("Gym b" in PhoneChangeText.line(log, { "T$it" }, privateAllowed = false)!!)
        assertNull(PhoneChangeText.line(listOf(entry("c", status = ChangeStatus.APPLIED)), { "T" }, true))
    }
}
