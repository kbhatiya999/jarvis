package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneSyncInfo
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Core handover idempotence, change counting, flush-before-copy, batch limit, and copyOnly/sync drain rules. */
class HandOverEverythingTest {
    private class Rig(val m: Memory, val host: FakeHost, val t0: Long, val writesBeforeCopy: MutableList<Int>)

    private fun rig(failWrites: Boolean = false, raw: Int = 0, journal: Int = 0, talksWaiting: Int = 0, basicsAtMs: Long? = null): Rig {
        val platform = FakePlatform()
        val jarvis = Jarvis.fresh(platform)
        val t0 = platform.now
        val host = FakeHost()
        val seen = mutableListOf<Int>()
        val graph = FakeGraph { _, p, w ->
            if (w && failWrites) throw RuntimeException("offline")
            if (w) seen += host.prompts.size
            if (w) qr(listOf("id"), *(p["changes"] as? JsonArray)?.map { listOf(it.jsonObject["id"]!!.jsonPrimitive.content) }?.toTypedArray() ?: arrayOf(listOf("x"))) else qr(emptyList())
        }
        val m = Memory(jarvis, graph, FakeChat())
        jarvis.active.quietHours = false
        m.handOffHost = host
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            inboxWall = true; clearChangesReady(); clearHandedOverReady(); clearPendingHandOffs(); clearWaiting()
            saveLedger(Ledger.EMPTY); saveWakeLog(WakeLog()); quietUntil = 0L
            handoverBatchSize = Offload.BATCH_100; lastSplitNotice = null
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
        }
        m.setBase(WorkingSet(
            readAt = t0, connection = "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}", tz = "UTC", ready = true, profile = emptyMap(),
            intentions = emptyList(), sections = JsonObject(emptyMap()), unsortedRaw = raw, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null,
            unsortedJournal = journal, basicsAtMs = basicsAtMs,
            sync = PhoneSyncInfo(null, emptyList(), emptyMap(), capturesWaiting = talksWaiting, capturesOldestMs = if (talksWaiting > 0) t0 - 3_600_000L else null),
        ))
        return Rig(m, host, t0, seen)
    }

    private fun entry(t0: Long, id: String, kind: ChangeKind = ChangeKind.ACK_STEP, transport: Transport = Transport.PHONE_CHANGE) =
        PhoneChange(id, t0, kind, ChangeTarget("w2", "planned", "Device purchase"), emptyMap(), "w", "today", transport = transport)

    @Test fun queueingSameRequestsIsIdempotent() {
        val r = rig()
        r.m.sortInGemini(open = false)
        r.m.sortJournalInGemini(open = false)
        r.m.sortInGemini(open = false)
        assertEquals(listOf(Memory.SORT_REQUEST, Memory.JOURNAL_SORT_REQUEST), r.m.settings.waiting().map { it.text })
        assertEquals("Already queued.", r.m.sortInGemini(open = false))
        r.m.refreshBasicsFromGemini(open = false); r.m.refreshBasicsFromGemini(open = false)
        assertEquals(3, r.m.settings.waiting().size)
    }

    @Test fun cardAndHandOverCountPhoneChangesTheSameWay() = runBlocking<Unit> {
        val r = rig()
        r.m.changes.add(entry(r.t0, "a")); r.m.changes.add(entry(r.t0, "b", ChangeKind.CANCEL_STEP))
        r.m.changes.add(entry(r.t0, "cap", ChangeKind.JOURNAL, Transport.CAPTURE))
        r.m.changes.add(entry(r.t0, "loc", ChangeKind.RAISED, Transport.LOCAL))
        r.m.changes.add(entry(r.t0, "sp", ChangeKind.SPOKE))
        assertEquals(2, r.m.backlog().changes)
        assertEquals(2, r.m.phoneChangesWaiting())
        r.m.handOffBacklog()
        assertTrue("check what the phone did: 2 changes from the phone waiting" in r.host.prompts.single().first)
    }

    @Test fun handOverFlushesChangesBeforeCopyingWholeBundle() = runBlocking<Unit> {
        val r = rig(raw = 3, journal = 2, talksWaiting = 11)
        r.m.changesReady(ChangesReady.Ready("talk-bcf7", 0, 0, r.t0 - 10_000L))
        r.m.changes.add(entry(r.t0, "a"))
        r.m.settings.addWaiting(TrayItem("t1", "plan my week", r.t0, Source.TEXT, "deep", emptyList(), null))
        assertEquals("Copied (fake).", r.m.handOffBacklog())
        val prompt = r.host.prompts.single().first
        assertTrue("file my talks" in prompt && "capture=talk-bcf7" in prompt && "11 talks" in prompt, prompt)
        assertTrue("check what the phone did: 1 change from the phone waiting" in prompt, prompt)
        assertTrue(Memory.SORT_REQUEST in prompt && Memory.JOURNAL_SORT_REQUEST in prompt && Basics.REQUEST in prompt && "plan my week" in prompt)
        assertTrue(r.m.settings.waiting().isEmpty())
        assertTrue(r.writesBeforeCopy.isNotEmpty() && r.writesBeforeCopy.all { it == 0 })
        assertEquals(ChangeStatus.SENT, r.m.changes.all().single { it.id == "a" }.status)
    }

    @Test fun failedChangeWritesAreNotClaimedAsWaitingInGemini() = runBlocking<Unit> {
        val r = rig(failWrites = true, talksWaiting = 2)
        r.m.changes.add(entry(r.t0, "a"))
        val note = r.m.handOffBacklog()
        val prompt = r.host.prompts.single().first
        assertFalse("check what the phone did" in prompt)
        assertTrue("file my talks" in prompt)
        assertTrue("1 change" in note && "not" in note, note)
        assertEquals(ChangeStatus.UNSENT, r.m.changes.all().single().status)
    }

    @Test fun whatDoesNotFitStaysInTheTrayAndIsReported() = runBlocking<Unit> {
        val r = rig(raw = 3, journal = 1, basicsAtMs = FakePlatform().now - 60_000L)
        repeat(105) { r.m.settings.addWaiting(TrayItem("t$it", "ask number $it", r.t0 + it, Source.TEXT, "deep", emptyList(), null)) }
        val note = r.m.handOffBacklog()
        val left = r.m.settings.waiting()
        assertEquals(105 + 2 - Offload.BUNDLE_MAX_ITEMS, left.size)
        assertTrue("Sent ${Offload.BUNDLE_MAX_ITEMS} of 107 — ${left.size} still queued" in note, note)
    }

    @Test fun copyOnlyCopiesWithoutLaunchingAndSyncDrainClearsSentQueue() = runBlocking<Unit> {
        val r = rig(talksWaiting = 1, basicsAtMs = 1L)
        r.m.changesReady(ChangesReady.Ready("talk-1", 1, 0, r.t0 - 5000L))
        r.m.changes.add(entry(r.t0, "ch1"))
        assertTrue("Copied only (fake)." in r.m.handOffBacklog(copyOnly = true))
        assertEquals(0, r.host.prompts.size)
        assertEquals(1, r.host.copiedOnly.size)
        assertEquals(ChangeStatus.SENT, r.m.changes.all().single { it.id == "ch1" }.status)
        assertEquals(1, r.m.settings.handedOverReady().size)

        var reportSettled = false
        val m2 = Memory(Jarvis.fresh(FakePlatform()), FakeGraph { s, _, w ->
            if (!w && "captures_waiting" in s) {
                if (reportSettled) {
                    val settledRows = kotlinx.serialization.json.JsonArray(listOf(
                        kotlinx.serialization.json.JsonObject(mapOf(
                            "id" to kotlinx.serialization.json.JsonPrimitive("ch1"),
                            "status" to kotlinx.serialization.json.JsonPrimitive("applied"),
                        )),
                    ))
                    qr(listOf("ready", "captures_waiting", "unsettled_changes", "sync_version", "settled"), listOf("1", 0, 0, 9, settledRows))
                } else {
                    qr(listOf("ready", "captures_waiting", "unsettled_changes", "sync_version"), listOf("1", 0, 0, 9))
                }
            } else qr(emptyList())
        }, FakeChat()).also {
            it.handOffHost = FakeHost()
            it.scope = CoroutineScope(Dispatchers.Unconfined)
            it.settings.apply {
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
                lastSplitNotice = "Sent 50 of 51 — 1 still queued."
            }
            it.changes.add(PhoneChange("ch1", r.t0, ChangeKind.ACK_STEP, ChangeTarget("w2", "planned", "Device"), emptyMap(), "w", "today", status = ChangeStatus.SENT))
            it.settings.addHandedOverReady(listOf(ChangesReady.Ready("talk-1", 1, 0, r.t0)))
            it.settings.addPendingHandOff(PendingHandOff("file my talks", r.t0))
        }
        // 138/1.1 unsettled_changes == 0 alone must NOT mark ch1 APPLIED without per-id evidence.
        m2.refreshWorkingSet()
        assertEquals(ChangeStatus.SENT, m2.changes.all().single { it.id == "ch1" }.status)
        assertEquals(1, m2.queueView().count)
        assertEquals(null, m2.settings.lastSplitNotice)
        assertTrue(m2.settings.handedOverReady().isEmpty())
        assertTrue(m2.settings.pendingHandOffs().isEmpty())

        // Once Neo4j explicitly reports ch1 as applied in settled, it transitions to APPLIED and drains.
        reportSettled = true
        m2.refreshWorkingSet()
        assertEquals(0, m2.queueView().count)
        assertFalse(m2.backlog().any)
        assertEquals(ChangeStatus.APPLIED, m2.changes.all().single { it.id == "ch1" }.status)
    }
}
