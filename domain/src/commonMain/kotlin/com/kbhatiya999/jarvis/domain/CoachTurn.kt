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
        "Opens a free live conversation when a reminder is due, even when locked. Falls back to short offline answers if needed."
    const val SWITCH_CAPTION_OFF =
        "Reminders arrive as notifications instead. Say “coach on” or turn this back on to hear them."

    const val LISTEN_WINDOW_MS = 8_000L
    const val UNDO_LISTEN_WINDOW_MS = 5_000L
    const val UNDO_MEMORY_MS = 2 * 60_000L
    const val MAX_ATTEMPTS = 2
    const val MAX_REPEATS = 3
    const val MAX_VOICE_TRIES = 2
    const val SECOND_TRY_DELAY_MS = 15 * 60_000L

    const val LIVE_CONNECT_TIMEOUT_MS = 10_000L
    const val LIVE_FIRST_AUDIO_TIMEOUT_MS = 8_000L
    const val LIVE_OPEN_SILENCE_MS = 15_000L
    const val LIVE_FOLLOWUP_SILENCE_MS = 20_000L
    const val LIVE_MAX_SESSION_MS = 4 * 60_000L
    const val LIVE_END_FALLBACK_MS = 8_000L
    const val LIVE_WAKE_LOCK_TIMEOUT_MS = 5 * 60_000L

    const val LATER_15_MIN_MS = 15 * 60_000L
    const val LATER_30_MIN_MS = 30 * 60_000L
    const val LATER_60_MIN_MS = 60 * 60_000L
    const val ONE_DAY_MS = 24L * 60L * 60L * 1000L

    const val OFFLINE_PREFACE = "I can only take short answers right now."
    const val LIVE_OFF_NO_KEY = "Live talk is off: no Gemini key is saved."
    const val ALLOWANCE_OUT_SPEECH = KeyError.LIVE_ALLOWANCE_EXHAUSTED
    const val MIC_BLOCKED_SPEECH =
        "I can't hear you right now because the microphone is blocked. I'll keep this reminder open."
    const val PRIVACY_LOCK_TITLE = "Something private is due"
    const val PRIVACY_LOCK_TEXT = "Unlock to see details"
    const val PRIVACY_QUESTION = "Something personal is due, okay to say it here?"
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

    fun reminderQuestion(text: String, attempt: Int = 1, includePreface: Boolean = true): String {
        val clean = text.trim().trimEnd('.', '?', '!')
        return if (attempt <= 1) {
            val base = "It's time for $clean. Did you do it, want it moved, or should I drop it?"
            if (includePreface) "$OFFLINE_PREFACE $base" else base
        } else {
            "$RETRY_PREFIX For $clean: is it done, move it later, or drop it?"
        }
    }

    /** Plain-word reason spoken once before [OFFLINE_PREFACE] when live talk cannot start due to the Gemini key. Never includes an email. */
    fun liveOffKeyLine(kind: KeyErrorKind?): String? = when (kind) {
        KeyErrorKind.KEY -> "Live talk is off: your Gemini key was not accepted."
        KeyErrorKind.CREDITS_DEPLETED -> "Live talk is off: your Gemini key is out of credit."
        KeyErrorKind.LIMIT -> "Live talk is off: your Gemini free limit was reached."
        null, KeyErrorKind.MODEL, KeyErrorKind.NETWORK, KeyErrorKind.BUSY, KeyErrorKind.OTHER -> null
    }

    fun offlineFallbackReason(kind: KeyErrorKind?): String = when (kind) {
        KeyErrorKind.CREDITS_DEPLETED -> "credits depleted"
        KeyErrorKind.LIMIT -> "free limit reached"
        KeyErrorKind.KEY -> "API key rejected"
        KeyErrorKind.MODEL -> "live voice model unavailable"
        KeyErrorKind.NETWORK -> "no network"
        KeyErrorKind.BUSY -> "live voice busy"
        KeyErrorKind.OTHER, null -> "live failed to connect"
    }

    /**
     * Strict consent check for unlocking a private reminder in a live talk:
     * requires non-blank user speech with a clear yes (English or Hinglish) and no negation.
     */
    fun isClearYes(rawText: String?): Boolean {
        val text = rawText?.lowercase()?.replace(NON_WORD_RE, " ")?.replace(MULTI_SPACE_RE, " ")?.trim()
            .orEmpty()
        if (text.isEmpty()) return false
        if (CLEAR_NO_RE.containsMatchIn(text)) return false
        return CLEAR_YES_RE.containsMatchIn(text)
    }

    /**
     * Builds a brief spoken receipt from real tool outcomes when a live talk ends without
     * Jarvis already finishing its goodbye (network loss, limit, silence, time cap, mic block).
     */
    fun closingReceipt(
        reason: String,
        toolResults: List<String>,
        appliedClose: Boolean,
        keptOpen: Boolean,
    ): String {
        val summary = when {
            toolResults.isNotEmpty() -> {
                val joined = toolResults.distinct().joinToString(", and ")
                joined.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() } + "."
            }
            appliedClose -> "Your change is saved."
            keptOpen -> "I kept it open."
            else -> "Nothing was changed."
        }
        val r = reason.lowercase()
        val prefix = when {
            "credits depleted" in r -> return ALLOWANCE_OUT_SPEECH
            "network" in r || "connection" in r -> "I lost the connection."
            "limit" in r || "quota" in r -> "My talking limit ran out."
            "api key" in r -> "My talking key stopped working."
            "max session" in r || "time limit" in r -> "We hit the time limit."
            "silence" in r -> "I didn't hear anything, so I'm stopping here."
            "mic silenced" in r || "mic did not open" in r || "mic blocked" in r ->
                "I can't hear you right now because the microphone is blocked."
            else -> "The call ended."
        }
        return "$prefix $summary"
    }

    fun liveOpeningCue(sensitive: Boolean): String = if (sensitive) {
        "(A personal reminder is due now. First ask in one short warm line: \"$PRIVACY_QUESTION\" Do not guess or mention any details.)"
    } else {
        "(The reminder is due now. Open naturally in one short warm line about it—no menu, no command words, never say 'done or later'.)"
    }

    fun liveSystemPrompt(
        nowLabel: String,
        languages: List<String>,
        sensitive: Boolean,
        reminderContext: String,
        weekContext: String,
    ): String = buildString {
        append("You are Jarvis, a warm, brief voice coach calling about a reminder that just came due. ")
        append("Current local time: ").append(nowLabel).append(". ")
        if (languages.isNotEmpty()) {
            append("The user speaks ").append(languages.joinToString(", "))
                .append("; match whatever language or mix (e.g. English, Hindi, Hinglish) they use.\n\n")
        } else {
            append("Match whatever language or mix the user uses.\n\n")
        }
        append("STYLE & SAFETY:\n")
        append("- Talk like a real, calm person. Keep turns short (1-2 sentences unless asked for more).\n")
        append("- Any words, interruptions, topic changes, and casual chat are welcome; chat briefly if helpful, then gently come back to the reminder.\n")
        append("- Never read a menu, never list command words, and never say \"say done or later\".\n")
        append("- You may explain why you are reminding them, what else is today (via list_today), how their week stands, or help them take a tiny first step.\n")
        append("- When unsure, ask; never guess, lecture, guilt, or repeat a script.\n")
        append("- Only report changes that a tool result confirms actually happened; never claim a change you did not make.\n")
        append("- Silence is never \"done\". Never mark done or drop without the user asking.\n")
        append("- Before calling drop_for_good, always ask clearly to confirm (\"Just today, or drop it for good?\") and wait for a clear yes, then pass confirmed=\"true\".\n")
        append("- If the user says \"stop\", \"that's enough\", \"power down\", or clearly doesn't want to talk right now, end immediately: say a quick warm goodbye and call end_conversation.\n")
        append("- If the user mentions alarm symptoms (chest pain, fainting, or trouble breathing / can't breathe), immediately say \"stop and get help\" plainly and warmly, and skip the reminder.\n")
        append("- When wrapping up, say in one sentence what you noted or changed (or that you left it open), then call end_conversation.\n")
        append("- You cannot send messages, delete saved data beyond dropping this reminder, or make payments. Never claim you did.\n\n")
        if (sensitive) {
            append("PRIVACY GATE (IMPORTANT):\n")
            append("This reminder is personal/sensitive. You do NOT have its details yet.\n")
            append("1. First say only: \"$PRIVACY_QUESTION\"\n")
            append("2. Do NOT guess or mention any topic, name, health, money, or family word.\n")
            append("3. Only if the user clearly says yes, call unlock_private_reminder to receive the reminder and today's context, then bring it up naturally in one short line.\n")
            append("4. If they say no, busy, not now, or stay quiet, say one brief warm line leaving it open and call end_conversation immediately.\n")
        } else {
            append("OPENING:\n")
            append("Open naturally with one short warm line about this reminder, e.g. \"Hey, it's time to stretch. Good to go, or is now bad?\"\n\n")
            if (reminderContext.isNotBlank()) {
                append("REMINDER CONTEXT:\n").append(reminderContext).append("\n\n")
            }
            if (weekContext.isNotBlank()) {
                append("WEEK SNAPSHOT:\n").append(weekContext).append("\n")
            }
        }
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
    private val CLEAR_YES_RE = Regex(
        """\b(?:yes|yeah|yep|yup|sure|okay|ok|fine|go ahead|tell me|say it|please do|you can|haan|han|ha|ji|theek hai|thik hai|batao|bolo|chalo|aage)\b""",
    )
    private val CLEAR_NO_RE = Regex(
        """\b(?:no|nope|nah|dont|don t|not now|not here|later|busy|wait|stop|quiet|cancel|nahi|nhi|na|mat|baad mein|abhi nahi)\b""",
    )
}
