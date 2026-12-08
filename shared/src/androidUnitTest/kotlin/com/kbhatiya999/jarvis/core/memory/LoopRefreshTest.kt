package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.PhoneSyncInfo
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 33/4.1, 4.2, 4.3, 5.1, 5.2, 5.3, 6.1 The loop with Gemini closes: settlements are read by status, unsettled entries age out, waiting talks come from the graph, and the skill raises the sync itself. */
class LoopRefreshTest {
    private val day = 86_400_000L
    private val now = 100 * day
    private fun entry(id: String, at: Long, status: ChangeStatus, transport: Transport = Transport.PHONE_CHANGE) =
        PhoneChange(id, at, ChangeKind.DONE, ChangeTarget("w1", "task", "Call the bank"), transport = transport, status = status)

    // 33/4.1
    @Test fun settledEntriesAreReadByStatusAndTheSentIdsFirst() {
        val q = WorkingSetReader.QUERY
        assertTrue("p.status IN ['applied', 'rejected', 'needs-asking']" in q)
        assertTrue("coalesce(p.settled_at, p.at)" in q, "a null settled_at (an older skill) still counts")
        assertTrue("p.id IN \$sent" in q, "the ids the phone sent are matched whatever their age")
        assertFalse("p.settled_at >= datetime() - duration('P14D')" in q)
    }

    // 33/4.3
    @Test fun theReadCarriesTheGraphsWaitingCaptures() {
        val row: Map<String, JsonElement> = mapOf(
            "sync_version" to JsonNull, "settled" to JsonArray(emptyList()), "captures" to JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("c1"), "status" to JsonPrimitive("sorted"))))),
            "captures_waiting" to JsonPrimitive(11), "captures_oldest_ms" to JsonPrimitive(5L),
        )
        val info = PhoneSyncInfo.fromRow(row)
        assertEquals(11, info.capturesWaiting)
        assertEquals(5L, info.capturesOldestMs)
        assertNull(info.version)
        assertTrue("captures_waiting" in WorkingSetReader.QUERY)
    }

    @Test fun theBacklogCountsTalksFromTheGraphAfterTheListWasCleared() {
        val b = GeminiBacklog.of(emptyList(), emptyList(), emptyList(), graphWaiting = 11, graphOldestMs = now - 2 * day)
        assertEquals(11, b.talks)
        assertEquals(now - 2 * day, b.oldestMs)
        assertEquals(1, GeminiBacklog.of(listOf(ChangesReady.Ready("c", 2, 0, now)), emptyList(), emptyList(), graphWaiting = 0).talks)
        assertTrue(ChangesReady.waitingRequest(3).startsWith(ChangesReady.REQUEST))
    }

    // 33/4.2
    @Test fun anUnsettledEntryIsStaleAfterThreeDaysAndLeavesAfterFourteen() {
        val log = PhoneChangeLog(FakePlatform())
        log.add(entry("fresh", now - day, ChangeStatus.UNSENT)); log.markSent(listOf("fresh"))
        log.add(entry("stale", now - 4 * day, ChangeStatus.UNSENT)); log.markSent(listOf("stale"))
        log.add(entry("old", now - 15 * day, ChangeStatus.UNSENT)); log.markSent(listOf("old"))
        log.add(entry("asked", now - 15 * day, ChangeStatus.UNSENT)); log.markSent(listOf("asked")); log.settle("asked", ChangeStatus.NEEDS_ASKING, "which bank?")
        log.add(entry("words", now - 30 * day, ChangeStatus.UNSENT, Transport.CAPTURE))
        assertFalse(log.get("fresh")!!.stale(now))
        assertTrue(log.get("stale")!!.stale(now))
        log.prune(now)
        assertEquals(setOf("fresh", "stale", "words"), log.all().map { it.id }.toSet(), "sent or asked entries older than 14 days go; a Capture's words stay")
    }

    // 33/6.1
    @Test fun theLoopReportSaysWhatKeepsItOpen() {
        val describe = LoopHealth::ago
        assertNull(LoopHealth.of(false, null, null, emptyList(), 0, now, describe).ok)
        val broken = LoopHealth.of(true, null, PhoneSyncInfo(null, emptyList(), emptyMap(), capturesWaiting = 11, capturesOldestMs = now - 2 * day),
            listOf(entry("s", now - 4 * day, ChangeStatus.SENT)), 0, now, describe)
        assertEquals(false, broken.ok)
        assertEquals(4, broken.problems.size, broken.problems.joinToString("\n"))
        val outdated = LoopHealth.of(true, Contract.Handshake(Contract.EXPECTED_SKILL_VERSION - 1, 1, emptySet(), now), PhoneSyncInfo(4, emptyList(), emptyMap()), emptyList(), now - 3_600_000L, now, describe)
        assertEquals(false, outdated.ok)
        assertEquals(1, outdated.problems.size)
        assertTrue("outdated" in outdated.problems.single())
        val fine = LoopHealth.of(true, Contract.Handshake(Contract.EXPECTED_SKILL_VERSION, 1, emptySet(), now), PhoneSyncInfo(4, emptyList(), emptyMap()), emptyList(), now - 3_600_000L, now, describe)
        assertEquals(true, fine.ok)
        assertTrue(fine.detail.startsWith("The loop closes."))
    }

    // 33/5.1, 5.3
    @Test fun everyApplyScriptRaisesTheSyncAndIgnoresItsOwnBatchsWrites() {
        val applies = listOf(
            SkillParts.SHAPE_APPLY_RESULT, SkillParts.SHAPE_APPLY_POSTPONE, SkillParts.SHAPE_APPLY_ACK, SkillParts.SHAPE_APPLY_RAISED, SkillParts.SHAPE_APPLY_SPOKE,
            SkillParts.SHAPE_APPLY_LAPSED, SkillParts.SHAPE_APPLY_WITHDRAW, SkillParts.SHAPE_APPLY_REORG_END, SkillParts.SHAPE_APPLY_REORG_PAUSE,
            SkillParts.SHAPE_APPLY_REORG_CONVERT, SkillParts.SHAPE_APPLY_REORG_MOVE, SkillParts.SHAPE_APPLY_REORG_AREA, SkillParts.SHAPE_APPLY_REORG_TIME, SkillParts.SHAPE_APPLY_REORG_ROUTINE,
            SkillParts.SHAPE_APPLY_REORG_UNDO,
        )
        for (p in applies) {
            val t = p.text
            if ("p.settled_by = {{BY}}" !in t) continue
            assertTrue("MERGE (sync:PhoneSync {id: 'phone'}) SET sync.version = coalesce(sync.version, 0) + 1" in t, "${p.id} raises the phone's sync in the same statement")
            assertTrue("p.settled_at = " in t, "${p.id} writes settled_at")
            val checks = Regex("""coalesce\((\w)\.updated_at, \1\.created_at\) <= p\.at""").findAll(t).toList()
            for (c in checks) {
                val v = c.groupValues[1]
                assertTrue("$v.updated_at = $v.phone_applied_at" in t, "${p.id}: a later entry of the same batch still applies")
                assertTrue("phone_applied_at = " in t, "${p.id} marks what it wrote")
            }
        }
    }

    // 33/5.1, 5.2
    @Test fun aHandAppliedEntryIsWrittenOnceAndSettledInTheSameStatement() {
        val g = SkillText.gemini()
        assertTrue("plan a step for a phone entry" in g)
        assertTrue("WHERE p.status IN ['new', 'needs-asking'] MATCH (w:Want {id: \$want})" in g, "only writes while the entry is unsettled")
        assertTrue("working_on_it with end a reminder or check-in, then plan a step for a phone entry" in g)
        assertTrue("WHERE p.status IN ['new', 'needs-asking'] WITH p ORDER BY p.status = 'needs-asking', p.at LIMIT 100" in g, "an entry waiting on the user comes back")
    }
}
