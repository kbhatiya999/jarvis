package com.kbhatiya999.jarvis.domain

/**
 * 145/40.137 Slice 1: pure rules for the locked-phone hands-free coach reminder loop.
 * Decides what to speak, how offline Vosk answers map to actions, when a reminder may be
 * voiced again, and when a post-restart tap notification is needed.
 *
 * Pure commonMain Kotlin stdlib only (iOS-safe, zero Android/Java APIs, no model calls).
 * Privacy: never persists or logs audio or raw heard words beyond the fixed commands.
 */
object CoachTurn {
    const val LOG_TAG = "Coach"

    const val SWITCH_TITLE = "Coach speaks first"
    const val SWITCH_CAPTION_ON =
        "Reads due reminders aloud, even when locked, and listens offline for your answer."
    const val SWITCH_CAPTION_OFF =
        "Reminders arrive as notifications instead. Say “coach on” or turn this back on to hear them."

    const val LISTEN_WINDOW_MS = 8_000L
    const val UNDO_LISTEN_WINDOW_MS = 5_000L
    const val UNDO_MEMORY_MS = 2 * 60_000L
    const val MAX_ATTEMPTS = 2
    const val MAX_REPEATS = 3
    const val MAX_VOICE_TRIES = 2
    const val SECOND_TRY_DELAY_MS = 15 * 60_000L

    const val LATER_15_MIN_MS = 15 * 60_000L
    const val LATER_30_MIN_MS = 30 * 60_000L
    const val LATER_60_MIN_MS = 60 * 60_000L
    const val ONE_DAY_MS = 24L * 60L * 60L * 1000L

    const val PRIVACY_LOCK_TITLE = "Something private is due"
    const val PRIVACY_LOCK_TEXT = "Unlock to see details"
    const val PRIVACY_QUESTION = "Something private is due. Is it okay to say it here?"
    const val RETRY_PREFIX = "I did not catch that."
    const val DROP_QUESTION = "Just today, or for good?"
    const val QUIET_REPLY = "Okay, staying quiet. I will keep it open."
    const val PRIVACY_NO_REPLY = "Okay, I will not read it out. I will keep it open."
    const val KEEP_OPEN_REPLY = "Okay, I will keep it open."
    const val DROPPED_REPLY = "Dropped for good."
    const val DONE_REPLY = "Marked done."
    const val COULD_NOT_DONE_REPLY = "I could not mark that done. I will keep it open."
    const val UNDONE_REPLY = "Undone. It is back how it was."
    const val NOTHING_TO_UNDO_REPLY = "There is nothing to undo."
    const val COACH_OFF_REPLY =
        "Coach speaking first is now off. Say coach on, or turn on Coach speaks first in Voice settings."
    const val COACH_ON_REPLY = "Coach speaking first is now on."

    const val REBOOT_NOTIF_TITLE = "Tap once so the coach can speak"
    const val REBOOT_NOTIF_TEXT =
        "The phone or app restarted. Tap to let Jarvis read due reminders aloud again."

    const val STANDBY_NOTIF_TITLE = "Coach ready for reminders"
    const val STANDBY_NOTIF_TEXT =
        "Waiting quietly for your next reminder. Nothing is recorded until it speaks."

    /** Small offline Vosk grammar for the main reminder question. */
    const val MAIN_GRAMMAR_JSON =
        """["done", "mark done", "finished", "later", "in fifteen minutes", "fifteen minutes", "thirty minutes", "in thirty minutes", "half an hour", "in an hour", "one hour", "not today", "tomorrow", "drop it", "drop", "delete", "undo", "repeat", "say again", "again", "quiet", "stop", "stop speaking", "coach off", "[unk]"]"""

    /** Small offline Vosk grammar for asking permission before reading a private reminder aloud. */
    const val PRIVACY_GRAMMAR_JSON =
        """["yes", "yeah", "okay", "sure", "no", "nope", "quiet", "stop", "coach off", "[unk]"]"""

    /** Small offline Vosk grammar for the "Just today, or for good?" follow-up. */
    const val DROP_GRAMMAR_JSON =
        """["just today", "today", "tomorrow", "not today", "for good", "forever", "delete", "cancel", "no", "keep it", "undo", "quiet", "stop", "coach off", "[unk]"]"""

    /** Small offline Vosk grammar for the short window right after an applied change. */
    const val UNDO_GRAMMAR_JSON =
        """["undo", "cancel", "coach off", "[unk]"]"""

    enum class MainAnswer {
        DONE,
        LATER_15,
        LATER_30,
        LATER_60,
        NOT_TODAY,
        DROP_IT,
        UNDO,
        REPEAT,
        QUIET,
        COACH_OFF,
    }

    enum class PrivacyAnswer {
        YES,
        NO,
        QUIET,
        COACH_OFF,
    }

    enum class DropAnswer {
        JUST_TODAY,
        FOR_GOOD,
        KEEP_OPEN,
        UNDO,
        QUIET,
        COACH_OFF,
    }

    enum class UndoAnswer {
        UNDO,
        COACH_OFF,
    }

    data class LaterSpec(val delayMs: Long, val spokenPhrase: String)

    fun reminderQuestion(text: String, attempt: Int = 1): String {
        val clean = text.trim().trimEnd('.', '?', '!')
        val base = "Reminder: $clean. Done, later, not today, or drop it?"
        return if (attempt <= 1) base else "$RETRY_PREFIX $base"
    }

    fun privacyQuestion(attempt: Int = 1): String =
        if (attempt <= 1) PRIVACY_QUESTION else "$RETRY_PREFIX $PRIVACY_QUESTION"

    fun dropQuestion(attempt: Int = 1): String =
        if (attempt <= 1) DROP_QUESTION else "$RETRY_PREFIX $DROP_QUESTION"

    fun movedLaterReply(timeLabel: String): String = "Moved to $timeLabel."

    fun movedTomorrowReply(timeLabel: String): String = "Moved to tomorrow at $timeLabel."

    fun laterSpec(answer: MainAnswer): LaterSpec? = when (answer) {
        MainAnswer.LATER_15 -> LaterSpec(LATER_15_MIN_MS, "15 minutes")
        MainAnswer.LATER_30 -> LaterSpec(LATER_30_MIN_MS, "30 minutes")
        MainAnswer.LATER_60 -> LaterSpec(LATER_60_MIN_MS, "an hour")
        MainAnswer.DONE,
        MainAnswer.NOT_TODAY,
        MainAnswer.DROP_IT,
        MainAnswer.UNDO,
        MainAnswer.REPEAT,
        MainAnswer.QUIET,
        MainAnswer.COACH_OFF,
        -> null
    }

    /** At most [MAX_VOICE_TRIES] spoken turns per reminder (initial due + one later try). */
    fun nextTryAllowed(voiceTriesDone: Int): Boolean = voiceTriesDone < MAX_VOICE_TRIES

    /** Pure fallback when the platform has no calendar/zone helper. */
    fun tomorrowSameTimeMs(originalAtMs: Long, nowMs: Long): Long {
        var next = originalAtMs + ONE_DAY_MS
        while (next <= nowMs) {
            next += ONE_DAY_MS
        }
        return next
    }

    /** True when reboot/app update stopped the coach service while reminders still wait. */
    fun shouldNotifyAfterRestart(
        coachSpeaksFirst: Boolean,
        paymentMode: Boolean,
        hasPendingReminders: Boolean,
        serviceRunning: Boolean,
    ): Boolean = coachSpeaksFirst && !paymentMode && hasPendingReminders && !serviceRunning

    /** Exact phrase parser for the main reminder prompt. Silence or unknown returns null. */
    fun parseMainAnswer(rawText: String?): MainAnswer? = when (cleanPhrase(rawText)) {
        "done", "mark done", "finished" -> MainAnswer.DONE
        "later", "in fifteen minutes", "fifteen minutes" -> MainAnswer.LATER_15
        "thirty minutes", "in thirty minutes", "half an hour" -> MainAnswer.LATER_30
        "in an hour", "one hour" -> MainAnswer.LATER_60
        "not today", "tomorrow" -> MainAnswer.NOT_TODAY
        "drop it", "drop", "delete" -> MainAnswer.DROP_IT
        "undo" -> MainAnswer.UNDO
        "repeat", "say again", "again" -> MainAnswer.REPEAT
        "quiet", "stop", "stop speaking" -> MainAnswer.QUIET
        "coach off" -> MainAnswer.COACH_OFF
        else -> null
    }

    /** Exact phrase parser for the private-reminder confirmation prompt. Silence is never yes. */
    fun parsePrivacyAnswer(rawText: String?): PrivacyAnswer? = when (cleanPhrase(rawText)) {
        "yes", "yeah", "okay", "sure" -> PrivacyAnswer.YES
        "no", "nope" -> PrivacyAnswer.NO
        "quiet", "stop" -> PrivacyAnswer.QUIET
        "coach off" -> PrivacyAnswer.COACH_OFF
        else -> null
    }

    /** Exact phrase parser for the "Just today, or for good?" follow-up. Silence is never for good. */
    fun parseDropAnswer(rawText: String?): DropAnswer? = when (cleanPhrase(rawText)) {
        "just today", "today", "tomorrow", "not today" -> DropAnswer.JUST_TODAY
        "for good", "forever", "delete", "cancel" -> DropAnswer.FOR_GOOD
        "no", "keep it" -> DropAnswer.KEEP_OPEN
        "undo" -> DropAnswer.UNDO
        "quiet", "stop" -> DropAnswer.QUIET
        "coach off" -> DropAnswer.COACH_OFF
        else -> null
    }

    /** Exact phrase parser for the short undo window right after applying a change. */
    fun parseUndoAnswer(rawText: String?): UndoAnswer? = when (cleanPhrase(rawText)) {
        "undo", "cancel" -> UndoAnswer.UNDO
        "coach off" -> UndoAnswer.COACH_OFF
        else -> null
    }

    /** Parses typed or spoken "coach on" / "coach off" toggle; returns null for anything else. */
    fun parseCoachToggle(rawText: String?): Boolean? = when (cleanPhrase(rawText)) {
        "coach on", "turn coach on", "turn on coach" -> true
        "coach off", "turn coach off", "turn off coach" -> false
        else -> null
    }

    private fun cleanPhrase(rawText: String?): String {
        if (rawText.isNullOrBlank()) return ""
        val lower = rawText.lowercase()
        // Reject utterances containing unknown words so background talk with "yes"/"done" is never accepted.
        if (lower.contains("[unk]")) return ""
        return lower
            .replace(NON_WORD_RE, " ")
            .trim()
            .replace(MULTI_SPACE_RE, " ")
    }

    data class TryRecord(val count: Int, val atMs: Long)

    private const val MAX_STORED_ENTRIES = 60
    private const val ENTRY_SEP = '\n'
    private const val FIELD_SEP = '\t'

    fun encodeTries(map: Map<String, TryRecord>): String =
        map.entries
            .take(MAX_STORED_ENTRIES)
            .joinToString(ENTRY_SEP.toString()) { (id, rec) ->
                "${id.replace(FIELD_SEP, ' ').replace(ENTRY_SEP, ' ')}$FIELD_SEP${rec.count}$FIELD_SEP${rec.atMs}"
            }

    fun decodeTries(raw: String?): MutableMap<String, TryRecord> {
        val out = linkedMapOf<String, TryRecord>()
        if (raw.isNullOrBlank()) return out
        raw.split(ENTRY_SEP).forEach { line ->
            val parts = line.split(FIELD_SEP)
            if (parts.size < 2 || parts[0].isEmpty()) return@forEach
            val count = parts[1].toIntOrNull() ?: return@forEach
            val atMs = parts.getOrNull(2)?.toLongOrNull() ?: 0L
            if (count > 0) out[parts[0]] = TryRecord(count, atMs)
        }
        return out
    }

    fun encodeRetries(map: Map<String, Long>): String =
        map.entries
            .take(MAX_STORED_ENTRIES)
            .joinToString(ENTRY_SEP.toString()) { (id, atMs) ->
                "${id.replace(FIELD_SEP, ' ').replace(ENTRY_SEP, ' ')}$FIELD_SEP$atMs"
            }

    fun decodeRetries(raw: String?): MutableMap<String, Long> {
        val out = linkedMapOf<String, Long>()
        if (raw.isNullOrBlank()) return out
        raw.split(ENTRY_SEP).forEach { line ->
            val sep = line.indexOf(FIELD_SEP)
            if (sep <= 0 || sep >= line.lastIndex) return@forEach
            val id = line.substring(0, sep)
            val atMs = line.substring(sep + 1).toLongOrNull() ?: return@forEach
            if (atMs > 0L) out[id] = atMs
        }
        return out
    }

    private val NON_WORD_RE = Regex("""[^a-z0-9\s]""")
    private val MULTI_SPACE_RE = Regex("""\s+""")
}
