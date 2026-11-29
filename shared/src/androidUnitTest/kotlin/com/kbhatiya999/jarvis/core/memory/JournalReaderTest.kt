package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.memory.local.JournalReader
import com.kbhatiya999.jarvis.core.memory.local.JournalStore
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 09/2.1: the one read the Journal screen makes, the rows of the outbox, and the file that lets the screen open offline. */
class JournalReaderTest {
    private fun queued(id: String, text: String, at: Long, vis: String = "private") = QueuedWrite(
        id, JournalReader.KIND, "CREATE ...",
        JsonObject(mapOf("text" to JsonPrimitive(text), "atMs" to JsonPrimitive(at), "mood" to JsonArray(listOf(JsonPrimitive("calm"))), "visibility" to JsonPrimitive(vis))), at,
    )

    @Test fun theReadIsReadOnlyAsksForTheLimitAndNeverTheNodeItself() {
        val q = JournalReader.QUERY
        for (write in listOf("CREATE", "MERGE", "SET ", "DELETE", "REMOVE")) assertFalse(write in q, "a read: $write")
        assertTrue("\$limit" in q && "type: 'journal'" in q && "ORDER BY e.at DESC" in q)
        assertTrue("IS :: ZONED DATETIME" in q, "datetimes come back as epoch milliseconds")
    }

    @Test fun rowsBecomeEntriesWithWhatGeminiMadeFromThem() {
        val r = qr(
            listOf("id", "words", "at_ms", "mood", "vis", "sorted", "filed_as", "reading"),
            listOf("j1", "Hard day", 5L, listOf("tired", "calm"), "private", true, listOf("Rest helps", "A rule"), listOf("tired but steady")),
            listOf("j2", "Easy one", null, null, null, false, null, null),
            listOf(null, "no id is skipped", 1L, null, null, null, null, null),
        )
        val list = JournalReader.parse(r)
        assertEquals(2, list.size)
        assertEquals(JournalEntry("j1", "Hard day", 5L, listOf("tired", "calm"), "private", true, listOf("Rest helps", "A rule"), "tired but steady"), list[0])
        assertEquals(JournalEntry("j2", "Easy one", 0L, emptyList(), "private", false, emptyList(), null), list[1], "a missing value is an empty one, and an unmarked entry is private")
    }

    @Test fun theOutboxShowsWaitingEntriesNewestFirstAndHidesWhatWaitsToBeDeleted() {
        val read = listOf(JournalEntry("j1", "Old", 5L), JournalEntry("j2", "Being deleted", 6L))
        val waiting = listOf(
            queued("n1", "first waiting", 100L), queued("n2", "second waiting", 200L),
            QueuedWrite("d1", JournalReader.DELETE_KIND, "DETACH DELETE", JsonObject(mapOf("id" to JsonPrimitive("j2"))), 300L),
            QueuedWrite("w1", "words", "x", JsonObject(emptyMap()), 400L),
        )
        val shown = JournalReader.merge(read, waiting)
        assertEquals(listOf("second waiting", "first waiting", "Old"), shown.map { it.text })
        assertTrue(shown[0].pending && shown[1].pending && !shown[2].pending)
        assertEquals(listOf("calm"), shown[0].mood)
    }

    @Test fun anEntryThatAlreadyLandedIsNotShownTwice() {
        val shown = JournalReader.merge(listOf(JournalEntry("n1", "same", 100L)), listOf(queued("n1", "same", 100L)))
        assertEquals(1, shown.size)
        assertFalse(shown.single().pending)
    }

    @Test fun theFileOpensTheScreenOfflineOnlyForTheDatabaseItWasReadFrom() {
        val platform = FakePlatform()
        val store = JournalStore(platform)
        assertTrue(store.entries("api:a").isEmpty() && store.readAt() == 0L)
        val entries = listOf(
            JournalEntry("j1", "Hard day", 5L, listOf("calm"), "vault", true, listOf("Rest helps"), "steady"),
            JournalEntry("p1", "waiting, not kept", 9L, pending = true),
        )
        store.save(entries, 1234L, "api:a")
        assertEquals(1234L, store.readAt())
        assertEquals(listOf(entries[0]), store.entries("api:a"), "the outbox is kept in the outbox, not in the copy")
        assertTrue(store.entries("api:b").isEmpty(), "another database's journal is not shown")
        store.clear()
        assertNull(platform.files[JournalStore.FILE])
    }
}
