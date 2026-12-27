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
    const val ACTION_DONE = "Done"
    const val ACTION_LATER = "Later"
    const val ACTION_LATER_LABEL = "Later (30 min)"
    const val DELETE_PLAN = "Delete plan"
    const val KEPT_ON_PHONE = "Kept on this phone"
    const val NO_REMINDER_SET = "No reminder set."
    const val NOT_ON_CALENDAR = "Not on your calendar."
    const val NO_PLAN_TO_KEEP = "No plan to keep"
    const val DONE_PLAN_STAYS = "Done, plan stays"
    const val SETUP_MEMORY_LINK = "Set up Gemini's memory (needs a database)"
    const val FULL_SCREEN_NOT_ALLOWED = "Full-screen alarms are turned off in phone settings. This will show as a pop-up instead."
    const val OPEN_FULL_SCREEN_SETTINGS = "Allow"
    const val DELETED_UNDO = "Deleted."
    const val STOPPED_UNDO = "Reminder stopped."
    const val DONE_UNDO = "Done."
    const val UNDO_LABEL = "Undo"
    const val BACK_NO_REMINDER_PASSED = "Back, with no reminder: that time has passed."

    /** D-139 (W56): Timing rules for reminder levels. */
    const val LATER_MS = 30 * 60_000L
    const val REPEAT_FIRST_DELAY_MS = 10 * 60_000L
    const val REPEAT_SECOND_DELAY_MS = 30 * 60_000L
    const val MAX_KEEP_REPEATS = 2
    const val ALARM_RING_DURATION_MS = 60_000L

    /**
     * D-139 (W56): Per-plan reminder level chosen explicitly by the person (never guessed).
     * Existing reminders with no stored level default to [ONCE].
     */
    enum class ReminderLevel(val key: String, val label: String, val meaning: String) {
        ONCE(
            key = "once",
            label = "Once",
            meaning = "One pop-up, buzz and sound, then stays quietly until you deal with it.",
        ),
        KEEP_UNTIL_DONE(
            key = "keep",
            label = "Keep until done",
            meaning = "Stays with Done and Later. Buzzes up to 2 more times (10 and 30 min) if ignored, then quiet.",
        ),
        MUST_NOT_MISS(
            key = "urgent",
            label = "Ring like an alarm",
            meaning = "Full-screen alarm for about 1 min, then stays quietly. Silent in calls, driving or Do Not Disturb.",
        );

        companion object {
            fun fromKey(key: String?): ReminderLevel =
                entries.firstOrNull { it.key == key } ?: ONCE
        }
    }

    /** Phone conditions read at ring time (D-139). */
    data class RingEnvironment(
        val paymentMode: Boolean = false,
        val silenced: Boolean = false,
        val quietHours: Boolean = false,
        val inCall: Boolean = false,
        val carMode: Boolean = false,
        val doNotDisturb: Boolean = false,
        val contained: Boolean = false,
    )

    /** How a reminder may deliver right now. */
    enum class DeliveryMode { QUIET_NOTIFICATION, POPUP, FULL_SCREEN_ALARM }

    /** D-139: True when the reminder must defer (Payment mode, silence, quiet hours, or put-off parent). */
    fun shouldDefer(env: RingEnvironment): Boolean =
        env.paymentMode || env.silenced || env.quietHours || env.contained

    /** D-139: Never ring loud or full-screen during a call, car mode/driving, or Do Not Disturb. */
    fun shouldStayQuiet(env: RingEnvironment): Boolean =
        env.inCall || env.carMode || env.doNotDisturb

    /**
     * D-139: Pure delivery choice at ring time.
     * - Deferred or call/car/DND -> [DeliveryMode.QUIET_NOTIFICATION].
     * - [ReminderLevel.MUST_NOT_MISS] without full-screen permission or when late after reboot -> [DeliveryMode.POPUP].
     */
    fun deliveryMode(
        level: ReminderLevel,
        env: RingEnvironment,
        fullScreenAllowed: Boolean,
        isLate: Boolean = false,
    ): DeliveryMode = when {
        shouldDefer(env) || shouldStayQuiet(env) -> DeliveryMode.QUIET_NOTIFICATION
        level == ReminderLevel.MUST_NOT_MISS && fullScreenAllowed && !isLate -> DeliveryMode.FULL_SCREEN_ALARM
        else -> DeliveryMode.POPUP
    }

    /** Plain sentence saying why a reminder was held quietly (call, car/driving, or Do Not Disturb). */
    fun quietReason(env: RingEnvironment): String? {
        val reasons = buildList {
            if (env.inCall) add("a phone call")
            if (env.carMode) add("driving / car mode")
            if (env.doNotDisturb) add("Do Not Disturb")
        }
        return when (reasons.size) {
            0 -> null
            1 -> "Held quietly because of ${reasons[0]}."
            2 -> "Held quietly because of ${reasons[0]} and ${reasons[1]}."
            else -> "Held quietly because of ${reasons[0]}, ${reasons[1]} and ${reasons[2]}."
        }
    }

    /** Delay from the first fire for repeat #1 (~10 min) and #2 (~30 min); null past 2. */
    fun repeatDelayMs(repeatNumber: Int): Long? = when (repeatNumber) {
        1 -> REPEAT_FIRST_DELAY_MS
        2 -> REPEAT_SECOND_DELAY_MS
        else -> null
    }

    /**
     * D-139: Next repeat time anchored to [baseFireMs] for [ReminderLevel.KEEP_UNTIL_DONE].
     * Never exceeds [MAX_KEEP_REPEATS] (2) per chosen time.
     * When [firedAtMs] is supplied (e.g. a late repeat after reboot), keeps at least
     * [REPEAT_FIRST_DELAY_MS] (10 min) between repeats so they never fire back to back.
     */
    fun nextRepeatAtMs(
        level: ReminderLevel,
        baseFireMs: Long,
        repeatsSent: Int,
        firedAtMs: Long? = null,
    ): Long? {
        if (level != ReminderLevel.KEEP_UNTIL_DONE) return null
        val nextNum = repeatsSent + 1
        if (nextNum > MAX_KEEP_REPEATS) return null
        val delay = repeatDelayMs(nextNum) ?: return null
        val anchored = baseFireMs + delay
        return if (firedAtMs != null) maxOf(anchored, firedAtMs + REPEAT_FIRST_DELAY_MS) else anchored
    }

    fun laterLabel(timeLabel: String): String = "$ACTION_LATER ($timeLabel)"

    /** True when a "Keep until done" repeat is still pending and allowed to fire. */
    fun hasScheduledRepeat(
        level: ReminderLevel,
        pendingRepeatAtMs: Long?,
        repeatCount: Int,
        remindersUndone: Boolean,
        preNudgeDismissed: Boolean,
        answer: String?,
    ): Boolean =
        level == ReminderLevel.KEEP_UNTIL_DONE &&
            pendingRepeatAtMs != null &&
            repeatCount < MAX_KEEP_REPEATS &&
            !remindersUndone &&
            !preNudgeDismissed &&
            answer == null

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
        done: Boolean = false,
    ): String = when {
        armError != null && armError.isNotBlank() -> armError
        active && reminderAtLabel != null -> "Reminder set: $reminderAtLabel"
        done -> "Done."
        reminded && reminderAtLabel != null -> "Reminded: $reminderAtLabel"
        stopped -> "Reminder stopped."
        isPast && reminderAtLabel != null -> "Did not ring: $reminderAtLabel"
        hasDate -> NO_REMINDER_SET
        else -> "No date \u00b7 no reminder set."
    }

    /** 145/40.127 Formats the status line with the reminder level, saying "Will ring like an alarm" only when armed and allowed. */
    fun statusWithLevel(
        baseStatus: String,
        level: ReminderLevel,
        active: Boolean,
        scheduled: Boolean,
        repeatPending: Boolean,
        reminderAtLabel: String?,
        armError: String?,
        fullScreenAllowed: Boolean,
    ): String = when {
        !armError.isNullOrBlank() -> baseStatus
        level == ReminderLevel.MUST_NOT_MISS && active && reminderAtLabel != null && fullScreenAllowed ->
            "Will ring like an alarm: $reminderAtLabel"
        active || scheduled || repeatPending -> "$baseStatus \u00b7 ${level.label}"
        else -> baseStatus
    }

    /** 145/40.127 Outcome of deciding whether a restored reminder can still be re-armed on Undo. */
    enum class RestoreReminderState { NONE, REARM_INITIAL, REARM_REPEAT, PASSED }

    /**
     * 145/40.127 Inspects the pre-action reminder snapshot against [nowMs].
     * Never re-arms a reminder whose time has passed.
     */
    fun restoreReminderState(
        preNudgeAtMs: Long?,
        preNudgeSent: Boolean,
        preNudgeDismissed: Boolean,
        remindersUndone: Boolean,
        needsConfirm: Boolean,
        answer: String?,
        level: ReminderLevel,
        pendingRepeatAtMs: Long?,
        repeatCount: Int,
        nowMs: Long,
    ): RestoreReminderState {
        if (remindersUndone || needsConfirm || answer != null) return RestoreReminderState.NONE
        if (!preNudgeSent && !preNudgeDismissed && preNudgeAtMs != null) {
            return if (preNudgeAtMs > nowMs) RestoreReminderState.REARM_INITIAL else RestoreReminderState.PASSED
        }
        if (hasScheduledRepeat(level, pendingRepeatAtMs, repeatCount, remindersUndone, preNudgeDismissed, answer)) {
            val repAt = pendingRepeatAtMs ?: return RestoreReminderState.NONE
            return if (repAt > nowMs) RestoreReminderState.REARM_REPEAT else RestoreReminderState.PASSED
        }
        return RestoreReminderState.NONE
    }

    private val MULTI_SPACE_RE = Regex("""\s+""")
}
