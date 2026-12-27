package com.kbhatiya999.jarvis.domain

/**
 * 145/40.134 Trial T1: speak first and hear an offline yes/no/later answer on a locked phone.
 * Pure rules and on-device record formatting only (no Android APIs, no network, no model calls).
 * Never stores audio or heard words beyond yes, no, or later.
 */
object LockedVoiceTrial {
    const val ROW_TITLE = "Trial: speak first when locked"
    const val START_TWO_MIN_LABEL = "Start in 2 minutes"
    const val START_ONE_HOUR_LABEL = "Start in 1 hour"
    const val ARMED_INSTRUCTION = "Now lock the phone and leave it."
    const val CANCEL_LABEL = "Cancel"
    const val QUESTION_TEXT = "Can you talk?"
    const val RETRY_PREFIX_TEXT = "I did not catch that."
    const val RETRY_QUESTION_TEXT = "$RETRY_PREFIX_TEXT $QUESTION_TEXT"

    const val TWO_MIN_MS = 2 * 60_000L
    const val ONE_HOUR_MS = 60 * 60_000L
    const val LISTEN_WINDOW_MS = 8_000L
    const val MAX_ATTEMPTS = 2
    const val MAX_RUNS = 30

    /** Small offline Vosk grammar: only yes, no, later, and unknown. */
    const val GRAMMAR_JSON = """["yes", "no", "later", "[unk]"]"""

    private const val FIELD_SEP = '\t'
    private const val RECORD_SEP = '\n'
    private const val RECORD_FIELDS = 9

    enum class Outcome(val key: String, val label: String) {
        YES("yes", "yes"),
        NO("no", "no"),
        LATER("later", "later"),
        NO_ANSWER("no_answer", "no answer"),
        HELD("held", "held"),
        MIC_REFUSED("mic_refused", "mic refused"),
        SPEECH_FAILED("speech_failed", "speech failed"),
        SERVICE_GONE("service_gone", "service gone"),
        MEDIA_VOLUME_ZERO("media_volume_zero", "media volume was 0");

        companion object {
            fun fromKey(key: String): Outcome? = entries.firstOrNull { it.key == key }
        }
    }

    data class RunRecord(
        val id: String,
        val plannedAtMs: Long,
        val actualAtMs: Long,
        val locked: Boolean,
        val charging: Boolean,
        val batteryStart: Int,
        val batteryEnd: Int,
        val outcome: Outcome,
        val note: String = "",
    ) {
        val minutesLate: Long
            get() = ((actualAtMs - plannedAtMs).coerceAtLeast(0L)) / 60_000L
    }

    /** Returns the fixed hold reason when speaking or opening the mic is forbidden, or null if clear. */
    fun holdReason(
        paymentMode: Boolean,
        inCall: Boolean,
        dnd: Boolean,
    ): String? = when {
        paymentMode -> "payment mode"
        inCall -> "in a call"
        dnd -> "Do Not Disturb"
        else -> null
    }

    /**
     * Parses a Vosk grammar result string strictly into [Outcome.YES], [Outcome.NO], or [Outcome.LATER].
     * Silence, unknown, conflicting tokens, or anything else always returns null (silence is never yes).
     */
    fun parseAnswer(rawText: String?): Outcome? {
        if (rawText.isNullOrBlank()) return null
        val words = rawText
            .lowercase()
            .replace("[unk]", " ")
            .trim()
            .split(' ', '\t', '\n', '\r')
            .filter { it.isNotEmpty() }
            .distinct()
        if (words.size != 1) return null
        return when (words[0]) {
            "yes" -> Outcome.YES
            "no" -> Outcome.NO
            "later" -> Outcome.LATER
            else -> null
        }
    }

    /** Spoken confirmation for a recognised answer, or null for anything else. */
    fun replyText(outcome: Outcome): String? = when (outcome) {
        Outcome.YES -> "I heard yes."
        Outcome.NO -> "I heard no."
        Outcome.LATER -> "I heard later."
        else -> null
    }

    fun minutesLate(plannedAtMs: Long, actualAtMs: Long): Long =
        ((actualAtMs - plannedAtMs).coerceAtLeast(0L)) / 60_000L

    fun formatRunLine(record: RunRecord, formatTime: (Long) -> String): String {
        val planned = formatTime(record.plannedAtMs)
        val actual = formatTime(record.actualAtMs)
        val late = record.minutesLate
        val lockText = if (record.locked) "locked" else "unlocked"
        val chargeText = if (record.charging) "charging" else "not charging"
        val batStart = if (record.batteryStart in 0..100) "${record.batteryStart}%" else "?"
        val batEnd = if (record.batteryEnd in 0..100) "${record.batteryEnd}%" else "?"
        val resultText = if (record.note.isNotBlank() && record.note != record.outcome.label) {
            "${record.outcome.label} (${record.note})"
        } else {
            record.outcome.label
        }
        return "planned $planned, actual $actual ($late min late) · $lockText · $chargeText · battery $batStart → $batEnd · $resultText"
    }

    fun trimRuns(runs: List<RunRecord>): List<RunRecord> =
        if (runs.size <= MAX_RUNS) runs else runs.take(MAX_RUNS)

    fun encodeRuns(runs: List<RunRecord>): String =
        runs.joinToString(RECORD_SEP.toString()) { r ->
            listOf(
                esc(r.id),
                r.plannedAtMs.toString(),
                r.actualAtMs.toString(),
                if (r.locked) "1" else "0",
                if (r.charging) "1" else "0",
                r.batteryStart.toString(),
                r.batteryEnd.toString(),
                r.outcome.key,
                esc(sanitizeNote(r.note)),
            ).joinToString(FIELD_SEP.toString())
        }

    fun decodeRuns(raw: String?): List<RunRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(RECORD_SEP).mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            val parts = line.split(FIELD_SEP)
            if (parts.size < RECORD_FIELDS) return@mapNotNull null
            val planned = parts[1].toLongOrNull() ?: return@mapNotNull null
            val actual = parts[2].toLongOrNull() ?: return@mapNotNull null
            val outcome = Outcome.fromKey(parts[7]) ?: return@mapNotNull null
            RunRecord(
                id = unesc(parts[0]),
                plannedAtMs = planned,
                actualAtMs = actual,
                locked = parts[3] == "1",
                charging = parts[4] == "1",
                batteryStart = parts[5].toIntOrNull() ?: -1,
                batteryEnd = parts[6].toIntOrNull() ?: -1,
                outcome = outcome,
                note = sanitizeNote(unesc(parts[8])),
            )
        }
    }

    /** Defensive guard: never persist arbitrary text or multi-line strings in notes. */
    private fun sanitizeNote(note: String): String =
        note.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim().take(80)

    private fun esc(s: String): String =
        s.replace("\\", "\\\\")
            .replace("\t", "\\t")
            .replace("\n", "\\n")
            .replace("\r", "\\r")

    private fun unesc(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val next = s[i + 1]) {
                    '\\' -> out.append('\\')
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    else -> out.append(next)
                }
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}
