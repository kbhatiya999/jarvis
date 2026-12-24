package com.kbhatiya999.jarvis.domain

/**
 * Pure KMP rules for W46 + W44 (keep a plan and its dates on this phone with no database, key, or email;
 * at most one reminder per thing, only chosen or stated before it is set, one-tap "Stop this",
 * never "missed", and no overdue pile).
 *
 * Depends only on Kotlin stdlib (iOS-safe, zero Android/Java APIs).
 */
object KeptPlan {
    const val SOURCE_PLAN = "plan"
    const val SOURCE_GEMINI = "gemini"

    const val STOP_THIS = "Stop this"
    const val NO_REMINDER_SET = "No reminder set."
    const val NOT_ON_CALENDAR = "Not on your calendar."

    /** Sources whose alarms and coaching live in `GeminiTalkStore` / `GeminiCoachAlarms` (not `FaintAlarms`). */
    fun isCoachedSource(source: String): Boolean =
        source == SOURCE_PLAN || source == SOURCE_GEMINI

    /** Normalized key for deduplicating repeated saves and matching local plans against later DB syncs. */
    fun normalizeWords(words: String): String =
        words.trim().lowercase().replace(MULTI_SPACE_RE, " ")

    fun isDuplicatePlan(existingWords: String, newWords: String): Boolean {
        val a = normalizeWords(existingWords)
        val b = normalizeWords(newWords)
        return a.isNotEmpty() && a == b
    }

    /** First non-blank line, trimmed and capped for compact display. */
    fun shortTitle(words: String, maxChars: Int = 120): String {
        val line = words.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return line.ifEmpty { words.trim() }.take(maxChars)
    }

    /** True only when a single reminder alarm is genuinely armed and has not fired, been stopped, or failed. */
    fun hasActiveReminder(
        preNudgeAtMs: Long?,
        preNudgeSent: Boolean,
        remindersUndone: Boolean,
        needsConfirm: Boolean,
        answer: String?,
        armError: String?,
    ): Boolean =
        preNudgeAtMs != null &&
            !preNudgeSent &&
            !remindersUndone &&
            !needsConfirm &&
            answer == null &&
            armError == null

    /**
     * Honest, calm reminder state line. Never uses "missed" or "overdue".
     * Only says "Reminder set" when a reminder is genuinely armed without error.
     */
    fun reminderStateLabel(
        hasDate: Boolean,
        reminderAtLabel: String?,
        active: Boolean,
        reminded: Boolean,
        stopped: Boolean,
        armError: String?,
    ): String = when {
        armError != null && armError.isNotBlank() -> armError
        active && reminderAtLabel != null -> "Reminder set: $reminderAtLabel"
        reminded && reminderAtLabel != null -> "Reminded: $reminderAtLabel"
        stopped -> "Reminder stopped."
        hasDate -> NO_REMINDER_SET
        else -> "No date \u00b7 no reminder set."
    }

    private val MULTI_SPACE_RE = Regex("""\s+""")
}
