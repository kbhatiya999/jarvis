package com.kbhatiya999.jarvis.domain

/**
 * Pure KMP rules for W46 + W44 (keep a plan and its dates on this phone with no database, key, or email;
 * at most one reminder per thing, only chosen or stated before it is set, one-tap "Stop reminder",
 * never "missed", and no overdue pile).
 *
 * Depends only on Kotlin stdlib (iOS-safe, zero Android/Java APIs).
 */
object KeptPlan {
    const val SOURCE_PLAN = "plan"
    const val SOURCE_GEMINI = "gemini"

    const val STOP_REMINDER = "Stop reminder"
    const val DELETE_PLAN = "Delete plan"
    const val KEPT_ON_PHONE = "Kept on this phone"
    const val NO_REMINDER_SET = "No reminder set."
    const val NOT_ON_CALENDAR = "Not on your calendar."
    const val NO_PLAN_TO_KEEP = "No plan to keep"
    const val DONE_PLAN_STAYS = "Done, plan stays"
    const val SETUP_MEMORY_LINK = "Set up Gemini's memory (needs a database)"

    /** W52 (D-138): At most one reminder choice per plan; neither is on unless tapped. */
    enum class ReminderChoice { NONE, DAY_BEFORE, AT_TIME }

    data class ReminderOptions(
        val dayBeforeMs: Long? = null,
        val atTimeMs: Long? = null,
        val atTimeAfterDue: Boolean = false,
        val datePassed: Boolean = false,
    ) {
        val hasAny: Boolean get() = dayBeforeMs != null || atTimeMs != null
    }

    /**
     * W52 (D-138): Computes plain reminder options for a dated plan (at most one can be picked):
     * - Day-before: 24 hours before [dueMs] (moved out of quiet hours via [adjustOutOfQuiet]),
     *   offered only when strictly in the future and strictly before [dueMs].
     * - At-the-time: [dueMs] itself (moved out of quiet hours via [adjustOutOfQuiet]),
     *   offered only when strictly in the future. If quiet hours push it past [dueMs],
     *   [ReminderOptions.atTimeAfterDue] is true so the UI says plainly that it rings after.
     * If day-before has passed (or collides with at-the-time), only at-the-time is offered.
     * If both have passed, neither is offered and [ReminderOptions.datePassed] is true.
     */
    fun reminderOptions(
        dueMs: Long?,
        nowMs: Long,
        adjustOutOfQuiet: (Long) -> Long = { it },
    ): ReminderOptions {
        if (dueMs == null) return ReminderOptions()
        val rawDayBefore = dueMs - GeminiTalk.PRE_NUDGE_LEAD_MS
        val dayBefore = if (rawDayBefore > nowMs) {
            adjustOutOfQuiet(rawDayBefore).takeIf { it > nowMs && it < dueMs }
        } else {
            null
        }
        val atTime = if (dueMs > nowMs) {
            adjustOutOfQuiet(dueMs).takeIf { it > nowMs }
        } else {
            null
        }
        val atTimeAfter = atTime != null && atTime / 60_000L > dueMs / 60_000L
        val distinctDayBefore = dayBefore?.takeIf { atTime == null || it / 60_000L != atTime / 60_000L }
        val bothPassed = distinctDayBefore == null && atTime == null
        return ReminderOptions(
            dayBeforeMs = distinctDayBefore,
            atTimeMs = atTime,
            atTimeAfterDue = atTimeAfter,
            datePassed = bothPassed,
        )
    }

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

    /** True only when a single reminder alarm is genuinely armed in the future and has not fired, been stopped, or failed. */
    fun hasActiveReminder(
        preNudgeAtMs: Long?,
        preNudgeSent: Boolean,
        remindersUndone: Boolean,
        needsConfirm: Boolean,
        answer: String?,
        armError: String?,
        nowMs: Long,
    ): Boolean =
        hasScheduledReminder(
            preNudgeAtMs = preNudgeAtMs,
            preNudgeSent = preNudgeSent,
            remindersUndone = remindersUndone,
            needsConfirm = needsConfirm,
            answer = answer,
            nowMs = nowMs,
        ) && armError == null

    /**
     * True whenever a pending reminder alarm is scheduled in the future, even if notifications
     * are off or muted (`armError != null`), so the person still gets a one-tap "Stop reminder".
     */
    fun hasScheduledReminder(
        preNudgeAtMs: Long?,
        preNudgeSent: Boolean,
        remindersUndone: Boolean,
        needsConfirm: Boolean,
        answer: String?,
        nowMs: Long,
    ): Boolean =
        preNudgeAtMs != null &&
            preNudgeAtMs > nowMs &&
            !preNudgeSent &&
            !remindersUndone &&
            !needsConfirm &&
            answer == null

    /**
     * Honest, calm reminder state line. Never uses "missed" or "overdue".
     * Never says "Reminder set" for a past time or an alarm that cannot ring.
     */
    fun reminderStateLabel(
        hasDate: Boolean,
        reminderAtLabel: String?,
        active: Boolean,
        reminded: Boolean,
        stopped: Boolean,
        armError: String?,
        isPast: Boolean = false,
    ): String = when {
        armError != null && armError.isNotBlank() -> armError
        active && reminderAtLabel != null -> "Reminder set: $reminderAtLabel"
        reminded && reminderAtLabel != null -> "Reminded: $reminderAtLabel"
        stopped -> "Reminder stopped."
        isPast && reminderAtLabel != null -> "Did not ring: $reminderAtLabel"
        hasDate -> NO_REMINDER_SET
        else -> "No date \u00b7 no reminder set."
    }

    private val MULTI_SPACE_RE = Regex("""\s+""")
}
