package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.memory.local.PhoneCopy
import com.kbhatiya999.jarvis.core.memory.local.PhoneCopyStore
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetStore
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 21/2.1 and 21/2.3: the base of the phone's copy and the one-time migration of the old cache. */
class PhoneCopyTest {
    private val platform = FakePlatform()
    private val t0 = 1_800_000_000_000L
    private val row = mapOf(
        "ready" to json(1), "timezone" to json("Asia/Kolkata"),
        "appointments" to json(listOf(mapOf("id" to "a1", "title" to "Dentist", "at_ms" to t0, "vis" to "normal"))),
        "hurdles" to json(listOf(mapOf("id" to "h1", "hurdle" to "Phone", "want" to "Form", "vis" to "normal"))),
        "moves" to json(listOf(mapOf("move" to "m1", "action" to "remind", "reason" to "r", "due_ms" to t0, "made_ms" to t0 - 5, "about_id" to "w1", "about" to "Form", "vis" to "normal"))),
        "sync_version" to json(3), "settled" to json(listOf(mapOf("id" to "c1", "status" to "applied", "note" to "done"))), "captures" to json(listOf(mapOf("id" to "cap1", "status" to "filed"))),
    )

    @Test fun theBaseRoundTripsThroughItsFileWithTheSyncVersion() {
        val store = PhoneCopyStore(platform)
        assertNull(store.load())
        store.save(PhoneCopy(row, t0, "api:x", "Asia/Kolkata", 3))
        val back = PhoneCopyStore(platform).load()!!
        assertEquals(3L, back.syncVersion); assertEquals(t0, back.readAt); assertEquals("api:x", back.connection)
        val ws = back.toWorkingSet()
        assertEquals("a1", ws.appointments.single().id, "appointments have an id")
        assertEquals("h1", ws.hurdles.single().id, "hurdles have an id")
        assertEquals(t0 - 5, ws.intentions.single().createdMs)
        assertEquals(3L, ws.sync!!.version); assertEquals("applied", ws.sync!!.settled.single().status); assertEquals("filed", ws.sync!!.captures["cap1"])
    }

    @Test fun theOldCacheIsReadOnceAsTheBaseAndDeleted() {
        WorkingSetStore(platform).save(row, t0, "api:x", "Asia/Kolkata")
        assertTrue(WorkingSetStore.FILE in platform.files)
        val copy = PhoneCopyStore(platform).load()
        assertNotNull(copy)
        assertFalse(WorkingSetStore.FILE in platform.files, "the old file is gone")
        assertTrue(PhoneCopyStore.FILE in platform.files, "and the base is kept in its own")
        assertEquals("a1", copy.toWorkingSet().appointments.single().id)
        assertNotNull(PhoneCopyStore(platform).load(), "the second start reads the new file")
    }

    @Test fun theReadTakesTheTrackedCapturesAndAsksForTheSyncVersionAndTheSettledEntries() {
        val q = WorkingSetReader.QUERY
        for (needed in listOf("PhoneSync {id: 'phone'}", "PhoneChange", "c.id IN \$tracked", "RETURN ready")) assertTrue(needed in q, needed)
        assertTrue(q.contains("sync_version, settled, captures"))
        assertEquals("1", (json(1) as JsonPrimitive).content)
    }
}
