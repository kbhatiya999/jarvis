package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.memory.local.TurnBookStore
import com.kbhatiya999.jarvis.domain.Turn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 148/3.1 The book survives a new store (an app restart) and a damaged file is never overwritten silently. */
class TurnBookStoreTest {
    private val platform = FakePlatform()
    private val turn = Turn("turn:a", 1L, "i1", Turn.Kind.WEEK, Turn.State.APPLIED, "Okay.", "soup", untilIso = "2027-01-03")

    @Test fun keepsAndReplaces() {
        assertTrue(TurnBookStore(platform).put(turn))
        assertEquals(turn, TurnBookStore(platform).all().single())
        assertTrue(TurnBookStore(platform).put(turn.copy(state = Turn.State.UNDONE, seen = true)))
        assertEquals(Turn.State.UNDONE, TurnBookStore(platform).all().single().state)
    }

    @Test fun aDamagedFileIsSetAside() {
        platform.files[TurnBookStore.FILE] = "{broken"
        assertTrue(TurnBookStore(platform).put(turn))
        assertTrue(platform.files.getValue(TurnBookStore.DAMAGED_FILE).contains("{broken"))
    }
}
