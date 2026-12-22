package com.kbhatiya999.jarvis.core

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core privacy, secret masking, log trimming, and recordings toggle rules. */
class JarvisLogTest {
    private val lines = mutableListOf<String>()

    private fun capture(level: LogLevel) {
        lines.clear()
        JarvisLog.level = level
        JarvisLog.sink = LogSink { l, tag, message -> lines += "${l.letter}/$tag: $message" }
    }

    @AfterTest
    fun reset() {
        JarvisLog.sink = null
        JarvisLog.level = LogLevel.INFO
        TalkAudio.keepRecordings = true
    }

    @Test fun levelsIncludePriorAndDebugLambdaIsLazy() {
        capture(LogLevel.WARN)
        JarvisLog.e("T", "e"); JarvisLog.w("T", "w"); JarvisLog.i("T", "i"); JarvisLog.d("T", "d")
        assertEquals(listOf("E/T: e", "W/T: w"), lines)

        capture(LogLevel.INFO)
        var built = false
        JarvisLog.d("T") { built = true; "costly" }
        assertFalse(built)
        assertTrue(lines.isEmpty())
    }

    @Test fun spokenTextNeverLeaksBelowDebugAndIsTruncated() {
        for (level in listOf(LogLevel.ERROR, LogLevel.WARN)) {
            capture(level)
            JarvisLog.said("T", "user", "remind me about the secret plan")
            assertTrue(lines.isEmpty(), "leaked at $level")
        }
        capture(LogLevel.INFO)
        JarvisLog.said("T", "user", "my card is 4111")
        assertEquals(listOf("I/T: user said 15 characters"), lines)

        capture(LogLevel.DEBUG)
        JarvisLog.said("T", "jarvis", "word ".repeat(100))
        val text = lines.single().substringAfter('"').substringBeforeLast('"')
        assertEquals(JarvisLog.SAID_MAX + 1, text.length)
        assertTrue(text.endsWith("…"))
    }

    @Test fun keysEmailsAndNtfyTopicsAreMasked() {
        capture(LogLevel.DEBUG)
        val key = "AIzaSyA1234567890abcdefghijklmnopqrstuv"
        JarvisLog.i("T", "failed with $key for karan@example.com")
        JarvisLog.w("T", "request x-goog-api-key: secret-value-123 sent")
        JarvisLog.e("T", "bad", IllegalStateException("apiKey=hunter2 rejected"))
        JarvisLog.w("T", "poll failed for https://ntfy.sh/contact-topic-abc123?x=1")
        assertTrue(lines.none { key in it || "karan@example.com" in it || "secret-value-123" in it || "hunter2" in it || "contact-topic" in it }, lines.toString())
        assertTrue("[key]" in lines[0] && "[email]" in lines[0])
    }

    @Test fun resolveLevelAndTrimWholeLines() {
        assertEquals(LogLevel.WARN, JarvisLog.resolveLevel("warn", "debug"))
        assertEquals(LogLevel.DEBUG, JarvisLog.resolveLevel("default", "debug"))
        assertEquals(LogLevel.INFO, JarvisLog.resolveLevel(null, null))
        assertNull(LogLevel.parse("default"))

        val text = (1..100).joinToString("") { "line %03d xxxxxxxx\n".format(it) }
        val trimmed = JarvisLog.trim(text, max = 1000, keep = 500)
        assertTrue(trimmed.length in 451..500 && trimmed.startsWith("line ") && trimmed.endsWith("line 100 xxxxxxxx\n"))
        assertEquals("fghij", JarvisLog.trim("abcdefghij", max = 8, keep = 5))
    }

    @Test fun recordingsSwitchPersistsAndDeleteAllRemovesFiles() {
        val jarvis = Jarvis.setUp(FakePlatform())
        jarvis.memory.settings.keepTalkRecordings = false
        assertFalse(TalkAudio.keepRecordings)
        TalkAudio.keepRecordings = true
        val again = com.kbhatiya999.jarvis.core.memory.MemorySettings(jarvis.platform, { null })
        assertFalse(again.keepTalkRecordings)
        assertFalse(TalkAudio.keepRecordings)
        again.keepTalkRecordings = true

        val kept = mutableListOf(KeptAudio("a.wav", 1_500_000, 1), KeptAudio("b.wav", 500_000, 2))
        val store = object : TalkAudioStore {
            override fun open(name: String): TalkAudioFile? = null
            override fun list() = kept.toList()
            override fun delete(name: String) { kept.removeAll { it.name == name } }
        }
        assertEquals(2_000_000L, TalkAudio.totalBytes(store))
        assertEquals(2, TalkAudio.deleteAll(store))
        assertEquals(0L, TalkAudio.totalBytes(store))
    }
}
