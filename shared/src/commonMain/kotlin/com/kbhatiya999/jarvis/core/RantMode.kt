package com.kbhatiya999.jarvis.core

/**
 * Large Win #2 (TASK-13): Uninterrupted Long-Rant & Verbatim Brain-Dump Mode.
 * Detects explicit entry/release phrases across partial/multi-turn STT deltas and stitches
 * multi-minute timestamped segments cleanly without truncating or interrupting mid-thought.
 */
object RantMode {
    data class Segment(val atMs: Long, val text: String)

    val ENTRY_PHRASES = listOf(
        "let me rant",
        "hold on, listen",
        "hold on listen",
        "don't interrupt",
        "do not interrupt",
        "long rant",
        "rant mode",
        "brain dump",
    )

    val RELEASE_PHRASES = listOf(
        "done, process that",
        "done process that",
        "over to you jarvis",
        "over to you, jarvis",
        "over to you",
        "that's all",
        "thats all",
        "finish rant",
        "end rant",
        "process my rant",
        "finished ranting",
    )

    private val NON_WORD = Regex("""[^\p{L}\p{N}\s']+""")
    private val MULTI_SPACE = Regex("""\s+""")

    internal fun normalize(raw: String): String =
        raw.lowercase()
            .replace('’', '\'')
            .replace(NON_WORD, " ")
            .replace(MULTI_SPACE, " ")
            .trim()

    fun matchesEntry(text: String): Boolean {
        val norm = normalize(text)
        if (norm.isEmpty()) return false
        return ENTRY_PHRASES.any { containsPhrase(norm, normalize(it)) }
    }

    fun matchesRelease(text: String): Boolean {
        val norm = normalize(text)
        if (norm.isEmpty()) return false
        return RELEASE_PHRASES.any { containsPhrase(norm, normalize(it)) }
    }

    private fun containsPhrase(haystack: String, needle: String): Boolean {
        if (needle.isEmpty()) return false
        var idx = haystack.indexOf(needle)
        while (idx >= 0) {
            val beforeOk = idx == 0 || haystack[idx - 1] == ' '
            val afterIdx = idx + needle.length
            val afterOk = afterIdx == haystack.length || haystack[afterIdx] == ' '
            if (beforeOk && afterOk) return true
            idx = haystack.indexOf(needle, idx + 1)
        }
        return false
    }

    fun formatOffset(startedAtMs: Long, atMs: Long): String {
        val totalSec = ((atMs - startedAtMs).coerceAtLeast(0L) / 1000L).toInt()
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) "+${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
        else "+${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
    }

    fun stitchSegments(
        startedAtMs: Long,
        segments: List<Segment>,
        transform: (String) -> String = { it },
    ): String = buildString {
        for (seg in segments) {
            val cleaned = transform(seg.text.trim())
            if (cleaned.isEmpty()) continue
            append('[').append(formatOffset(startedAtMs, seg.atMs)).append("] ")
            append(cleaned).append('\n')
        }
    }.trimEnd()
}
