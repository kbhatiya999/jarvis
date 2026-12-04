package com.kbhatiya999.jarvis.core

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 23/3.1 and 23/4.1: the recordings switch and the pure rules around it, and the log line for something said. */
class PrivacyTest {
    @AfterTest fun reset() { TalkAudio.keepRecordings = true }

    private class Store(val kept: MutableList<KeptAudio>) : TalkAudioStore {
        override fun open(name: String): TalkAudioFile? = null
        override fun list() = kept.toList()
        override fun delete(name: String) { kept.removeAll { it.name == name } }
    }

    @Test fun theSettingTurnsTheFlagOffAndBackOnAndSurvivesARestart() {
        val platform = FakePlatform()
        val jarvis = Jarvis.setUp(platform)
        assertTrue(jarvis.memory.settings.keepTalkRecordings, "on by default, as before")
        assertTrue(TalkAudio.keepRecordings)
        jarvis.memory.settings.keepTalkRecordings = false
        assertFalse(TalkAudio.keepRecordings)
        TalkAudio.keepRecordings = true // a restart: the flag starts true, the saved setting puts it back
        val again = com.kbhatiya999.jarvis.core.memory.MemorySettings(jarvis.platform, { null })
        assertFalse(again.keepTalkRecordings)
        assertFalse(TalkAudio.keepRecordings, "a new settings object restores the flag from the store")
        again.keepTalkRecordings = true
        assertTrue(TalkAudio.keepRecordings)
    }

    @Test fun deleteAllRemovesEveryFileAndSizeIsCounted() {
        val store = Store(mutableListOf(KeptAudio("a.wav", 1_500_000, 1), KeptAudio("b.wav", 500_000, 2)))
        assertEquals(2_000_000L, TalkAudio.totalBytes(store))
        assertEquals(2, TalkAudio.deleteAll(store))
        assertEquals(0L, TalkAudio.totalBytes(store))
        assertEquals(0, TalkAudio.deleteAll(store))
    }

    @Test fun sizeTextIsShort() {
        assertEquals("nothing", TalkAudio.sizeText(0))
        assertEquals("1 KB", TalkAudio.sizeText(10))
        assertEquals("820 KB", TalkAudio.sizeText(820_000))
        assertEquals("12.3 MB", TalkAudio.sizeText(12_340_000))
        assertEquals("1.2 GB", TalkAudio.sizeText(1_234_000_000))
    }

    @Test fun saidLineIsASnippetAtDebugAndALengthBelow() {
        val long = "word ".repeat(100)
        assertTrue(JarvisLog.saidLine("user", long, debug = true).length < 120)
        val info = JarvisLog.saidLine("user", "my card is 4111", debug = false)
        assertEquals("user said 15 characters", info)
        assertFalse("card" in info)
        assertNull(TalkAudio.toDelete(emptyList(), 0).firstOrNull())
    }
}
