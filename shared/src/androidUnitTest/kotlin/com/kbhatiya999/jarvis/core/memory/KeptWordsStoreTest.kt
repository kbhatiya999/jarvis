package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.memory.local.KeptWordsStore
import com.kbhatiya999.jarvis.domain.KeptWord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 148/1.1 The kept sentences survive a new store (an app restart) and leave only when removed. */
class KeptWordsStoreTest {
    private val platform = FakePlatform()

    @Test fun keepsReplacesAndRemoves() {
        val store = KeptWordsStore(platform)
        assertTrue(store.keep(KeptWord("kept:a", 1L, "couldn't today")))
        assertTrue(store.keep(KeptWord("kept:a", 1L, "couldn't today, this week", recording = "a.wav")))
        assertTrue(store.keep(KeptWord("kept:b", 2L, "", recording = "b.wav", about = "soup")))

        val reopened = KeptWordsStore(platform)
        assertEquals(listOf("couldn't today, this week", ""), reopened.all().map { it.text })
        assertEquals("soup", reopened.all().last().about)
        assertTrue(reopened.keep(reopened.all().last().copy(sent = true)))
        assertTrue(KeptWordsStore(platform).all().last().sent)
        assertEquals("a.wav", reopened.remove("kept:a")?.recording)
        assertNull(reopened.remove("kept:a"))
        assertEquals(listOf("kept:b"), reopened.all().map { it.id })
    }

    @Test fun theThingItWasSaidAboutSurvivesARestart() {
        assertTrue(KeptWordsStore(platform).keep(KeptWord("kept:d", 4L, "this week", thing = "local-rem:r1")))
        assertEquals("local-rem:r1", KeptWordsStore(platform).all().single().thing)
    }

    @Test fun aDamagedFileIsSetAsideNotOverwritten() {
        platform.files[KeptWordsStore.FILE] = "{broken"
        assertTrue(KeptWordsStore(platform).keep(KeptWord("kept:c", 3L, "new words")))
        assertTrue(platform.files.getValue(KeptWordsStore.DAMAGED_FILE).contains("{broken"))
        assertEquals(listOf("new words"), KeptWordsStore(platform).all().map { it.text })
    }
}
