package com.kbhatiya999.jarvis.domain

/**
 * Pure KMP rules for W60 + W57 + W65 (Agreed 2026-12-25):
 * - W60: Keeps typed words and reminder asks (with parsed time if any) before Gemini opens,
 *   even when memory is signed out or empty, after restart, and for timed-out talks.
 * - W57: Offers those asks later without ever arming an alarm without a tap, and never offers
 *   one already set (kept plan, memory reminder, or pending timed reminder) or refused.
 * - W65: "Not now" never hides a reminder past its time; an ahead ask returns once quietly
 *   an hour before (at once if less than an hour is left).
 *
 * Depends only on Kotlin stdlib and sibling `:domain` helpers (iOS-safe, zero Android/Java APIs).
 */
object ReminderAsk {
    const val ONE_HOUR_MS = 60 * 60_000L

    const val TITLE_AHEAD = "No reminder is set for this"
    const val TITLE_PASSED = "Still need it?"
    const val ACTION_REMIND = "Remind me"
    const val ACTION_PICK_TIME = "Pick time"
    const val ACTION_NO = "No"
    const val ACTION_NEW_TIME = "New time"
    const val ACTION_DONE = "Done"
    const val ACTION_DROP = "Not needed"
    const val ACTION_OLDER_NOT_NEEDED = "Older not needed"
    const val DONE_STATUS = "Done."
    const val MARKED_NOT_NEEDED = "Marked not needed."
    const val REMINDER_STOPPED_PLAN_KEPT = "Reminder stopped. The plan is kept."
    const val ACTION_NOT_NOW = "Not now"
    const val ACTION_UNDO = "Undo"
    const val ACTION_GOT_IT = "Got it"
    const val ACTION_ALLOW = "Allow"
    const val ACTION_SET_UP_SAVING = "Set up saving"
    const val ACTION_SEND_SAVED_WORDS = "Send saved words"
    const val NOT_SET_TITLE = "Reminder is not set."
    const val WORKING_LINE = "Working"

    private val LEADING_REMIND_RE = Regex(
        """^(?:please\s+)?(?:remind\s+me|set\s+(?:a\s+)?reminder)(?:\s+(?:to|about|for|that))?\s+""",
        RegexOption.IGNORE_CASE,
    )

    private val TIME_PIECE_CORE =
        """(?:in|after)\s+(?:\d{1,3}|a|an|one|two|three|four|five|six|seven|eight|nine|ten)\s*(?:min|mins|minute|minutes|hr|hrs|hour|hours|day|week|month)s?|""" +
            """(?:(?:on|by|for|this|next)\s+)?(?:day\s+after\s+tomorrow|parso|parson|tomorrow|tmrw|kal|today|tonight|aaj)|""" +
            """next\s+(?:week|month)|""" +
            """(?:(?:on|by|for|this|next)\s+)?(?:mon|tue|tues|wed|wednes|thu|thur|thurs|fri|sat|satur|sun)(?:day)?|""" +
            """(?:(?:on|by|for)\s+)?\d{4}-\d{2}-\d{2}|""" +
            """(?:(?:on|by|for)\s+)?\d{1,2}(?:st|nd|rd|th)?\s+(?:of\s+)?(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*|""" +
            """(?:(?:on|by|for)\s+)?(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\s+\d{1,2}(?:st|nd|rd|th)?|""" +
            """(?:(?:on|by|for)\s+)?the\s+\d{1,2}(?:st|nd|rd|th)|""" +
            """(?:(?:at|by)\s+)?\d{1,2}:\d{2}\s*(?:a\.?m\.?|p\.?m\.?)?|""" +
            """(?:(?:at|by)\s+)?\d{1,2}\s*(?:a\.?m\.?|p\.?m\.?)|""" +
            """at\s+\d{1,2}|""" +
            """(?:(?:this|in\s+the|at)\s+)?(?:noon|morning|afternoon|evening|night)"""

    private val LEADING_TIME_PIECE_RE = Regex("""^(?:$TIME_PIECE_CORE)(?=\s)""", RegexOption.IGNORE_CASE)
    private val STARTS_WITH_TIME_WORD_RE = Regex("""^(?:$TIME_PIECE_CORE)(?=\s|$|[.,;:!?])""", RegexOption.IGNORE_CASE)
    private val LEADING_TO_RE = Regex("""^\s+to\s+""", RegexOption.IGNORE_CASE)

    /**
     * 145/40.125 Strips one or more leading time phrases followed by `"to "` (e.g.
     * `"in 1 minute to feed the fish"` -> `"feed the fish"`, `"tomorrow at 9 to call"` -> `"call"`).
     * Leaves phrases without `"to "` untouched (e.g. `"in 2 weeks of leave forms"`), and leaves ranges
     * where `"to "` is followed by another time word untouched (e.g. `"Monday to Friday timesheet"`,
     * `"morning to evening fast"`). If unsure or nothing usable remains, returns the trimmed words unchanged.
     */
    fun stripLeadingTimeTo(words: String): String {
        val clean = words.trim()
        if (clean.isEmpty()) return clean
        var rest = clean
        var count = 0
        while (count < 4) {
            val m = LEADING_TIME_PIECE_RE.find(rest) ?: break
            rest = rest.substring(m.range.last + 1)
            val toMatch = LEADING_TO_RE.find(rest)
            if (toMatch != null) {
                val afterTo = rest.substring(toMatch.range.last + 1).trim()
                if (afterTo.length < 2) return clean
                if (STARTS_WITH_TIME_WORD_RE.containsMatchIn(afterTo)) return clean
                return afterTo
            }
            rest = rest.trimStart()
            count++
        }
        return clean
    }

    /**
     * W72: Strips only a leading `"remind me (to|about|for|that) "` (or `"set a reminder ..."`)
     * while preserving ALL lines and full length (no first-line or 80-char cut).
     * Falls back to the trimmed words if stripping would leave blank text.
     */
    fun stripRemindPrefix(words: String): String {
        val clean = words.trim()
        val stripped = clean.replace(LEADING_REMIND_RE, "").trimStart()
        return if (stripped.isNotEmpty()) stripped else clean
    }

    /**
     * W72 + 145/40.125: Compact display name for single-line headings/confirmations.
     * Strips a leading `"remind me (to|about|for|that) "` and any leading time phrase followed by `"to "`.
     * Capitalises the first letter only when a leading time phrase was stripped (keeping existing W72 casing intact).
     * Falls back to the short title if stripping would leave blank text.
     */
    fun displayName(words: String, maxChars: Int = 80): String {
        val short = KeptPlan.shortTitle(words, maxChars)
        val stripped = short.replace(LEADING_REMIND_RE, "").trim()
        val base = if (stripped.isNotEmpty()) stripped else short
        val withoutLeadingTime = stripLeadingTimeTo(base)
        return if (withoutLeadingTime != base) {
            withoutLeadingTime.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        } else {
            withoutLeadingTime
        }
    }

    /** W72 agreed: Exact confirmation shown only once the phone accepted the alarm. */
    fun willRingLine(words: String, timeLabel: String, levelLabel: String = KeptPlan.ReminderLevel.ONCE.label): String =
        "Will ring: ${displayName(words)}, $timeLabel ($levelLabel)"

    /**
     * W72 agreed: Calm separate notice for memory save state.
     * - Says `"Couldn't save"` ONLY when the app knows ([GeminiTalk.SaveStatus.NOT_SAVED]).
     * - Says `"can't tell if a note of it was saved"` when unknown ([GeminiTalk.SaveStatus.CANNOT_CHECK]).
     * - Says `"Your reminder is set."` ONLY when [reminderSet] is true.
     */
    fun memorySaveNotice(status: GeminiTalk.SaveStatus, reminderSet: Boolean): String? = when (status) {
        GeminiTalk.SaveStatus.CANNOT_CHECK -> if (reminderSet) {
            "Your reminder is set. Jarvis can't tell if a note of it was saved to your memory."
        } else {
            "Jarvis can't tell if a note of this was saved to your memory."
        }
        GeminiTalk.SaveStatus.NOT_SAVED -> if (reminderSet) {
            "Your reminder is set. Jarvis couldn't save a note of this to your memory."
        } else {
            "Jarvis couldn't save a note of this to your memory."
        }
        else -> null
    }

    /**
     * W72 agreed: "Not now" on the save notice returns once tomorrow (home only, no sound/notification),
     * then stays quietly off home until a new talk starts.
     */
    fun showSaveNoticeToday(
        todayIso: String,
        ignoredDayIso: String?,
        ignoreCount: Int,
        returnedDayIso: String?,
    ): Boolean = GeminiTalk.showSignedOutHomeLine(
        signedOut = true,
        paymentMode = false,
        todayIso = todayIso,
        ignoredDayIso = ignoredDayIso,
        ignoreCount = ignoreCount,
        returnedDayIso = returnedDayIso,
    )

    enum class Status(val key: String) {
        PENDING("pending"),
        SET("set"),
        REFUSED("refused"),
        DONE("done"),
        DROPPED("dropped");

        companion object {
            fun fromKey(key: String?): Status =
                entries.firstOrNull { it.key == key } ?: PENDING
        }
    }

    data class Ask(
        val id: String,
        val attemptId: String = "",
        val keptItemId: String? = null,
        val words: String,
        val dueMs: Long? = null,
        val dateLabel: String? = null,
        val createdMs: Long,
        val status: Status = Status.PENDING,
        /** Calendar day ISO (`yyyy-MM-dd`) when "Not now" was tapped. */
        val snoozedDayIso: String? = null,
        /** For ahead dated asks snoozed with "Not now": returns once at `dueMs - ONE_HOUR_MS`. */
        val snoozeReturnAtMs: Long? = null,
        /** True once a snoozed ahead ask has already returned quietly (never hides a second time). */
        val snoozeReturned: Boolean = false,
        /**
         * True when the typed words explicitly asked for a reminder (W60).
         * False for dated words with no explicit "remind me" (Blocker 1: still offered once, never claimed "You asked").
         */
        val explicitAsk: Boolean = true,
        /** Epoch ms when the ask was answered (set, refused, done, or dropped). */
        val answeredAtMs: Long? = null,
    )

    data class ExistingPlanRef(
        val id: String,
        val words: String,
        val hasActiveOrScheduledReminder: Boolean,
        val refusedOrStopped: Boolean,
        val deletedOrNotDoing: Boolean,
        /** Blocker 3: Only answers given at or after `ask.createdMs` may suppress a newer ask. */
        val answeredAtMs: Long? = null,
    )

    data class ExistingMemoryRef(
        val id: String,
        val title: String,
        val hasReminder: Boolean,
        val closedOrRefused: Boolean,
        /** Blocker 3: Only answers given at or after `ask.createdMs` may suppress a newer ask. */
        val answeredAtMs: Long? = null,
    )

    data class Offers(
        val ahead: List<Ask>,
        val passed: List<Ask>,
    ) {
        val isEmpty: Boolean get() = ahead.isEmpty() && passed.isEmpty()
    }

    /**
     * True if the ask is already set, stopped, refused, done, or deleted in any known store.
     * Blocker 3: An earlier answered/stopped/refused record suppresses an ask ONLY when the answer
     * happened at or after `ask.createdMs` (a newer ask with the same words is never swallowed).
     * A deleted/not-doing plan suppresses only the exact same record (`ask.keptItemId == p.id`).
     */
    fun isSuppressedByExisting(
        ask: Ask,
        plans: List<ExistingPlanRef>,
        memoryItems: List<ExistingMemoryRef>,
        timedReminderTexts: List<String> = emptyList(),
    ): Boolean {
        val matchedPlan = plans.firstOrNull { p ->
            (ask.keptItemId != null && p.id == ask.keptItemId) ||
                KeptPlan.isDuplicatePlan(p.words, ask.words)
        }
        if (matchedPlan != null) {
            if (matchedPlan.hasActiveOrScheduledReminder) return true
            if (matchedPlan.deletedOrNotDoing && ask.keptItemId != null && matchedPlan.id == ask.keptItemId) {
                return true
            }
            val answeredAt = matchedPlan.answeredAtMs
            if (matchedPlan.refusedOrStopped && answeredAt != null && answeredAt >= ask.createdMs) {
                return true
            }
        }

        val askAsArrived = listOf(
            GeminiTalk.ArrivedItem(
                id = ask.id,
                title = ask.words,
                kindLabel = "plan",
                where = "",
            ),
        )
        val matchedMemory = memoryItems.firstOrNull { m ->
            KeptPlan.isDuplicatePlan(m.title, ask.words) ||
                GeminiTalk.strongMatchArrived(m.title, askAsArrived).isNotEmpty()
        }
        if (matchedMemory != null) {
            if (matchedMemory.hasReminder) return true
            val answeredAt = matchedMemory.answeredAtMs
            if (matchedMemory.closedOrRefused && answeredAt != null && answeredAt >= ask.createdMs) {
                return true
            }
        }

        if (timedReminderTexts.any { tr ->
                KeptPlan.isDuplicatePlan(tr, ask.words) ||
                    GeminiTalk.strongMatchArrived(tr, askAsArrived).isNotEmpty()
            }
        ) {
            return true
        }

        return false
    }

    /**
     * Blocker 2: True when any [Ask] (PENDING, SET, REFUSED, DONE, or DROPPED) already owns the
     * offer for a `CoachItem`, so `AskRemind` never reappears after "Remind me" or "No" and never
     * arms a second alarm.
     */
    fun coversCoachOffer(
        asks: List<Ask>,
        itemId: String,
        itemAboutId: String?,
        itemTitle: String,
        itemCreatedMs: Long,
    ): Boolean {
        val candidate = listOf(
            GeminiTalk.ArrivedItem(
                id = itemAboutId ?: itemId,
                title = itemTitle,
                kindLabel = "plan",
                where = "",
            ),
        )
        return asks.any { ask ->
            val samePlan = ask.keptItemId != null && ask.keptItemId == itemId
            val wordsMatch = samePlan ||
                KeptPlan.isDuplicatePlan(ask.words, itemTitle) ||
                GeminiTalk.strongMatchArrived(ask.words, candidate).isNotEmpty()
            if (!wordsMatch) return@any false
            val answeredAt = ask.answeredAtMs
            when (ask.status) {
                Status.PENDING, Status.SET -> true
                Status.REFUSED, Status.DONE, Status.DROPPED ->
                    samePlan ||
                        (answeredAt != null && answeredAt >= itemCreatedMs) ||
                        ask.createdMs >= itemCreatedMs - 60_000L
            }
        }
    }

    /**
     * Blocker 4: True when a coach reminder has an active arm error on a FUTURE reminder
     * (so it shows as "Can't alert you" with Fix, never in the passed "Still need it?" list).
     */
    fun isFutureArmError(
        hasArmError: Boolean,
        preNudgeAtMs: Long?,
        dueMs: Long?,
        preNudgeSent: Boolean,
        preNudgeDismissed: Boolean,
        remindersUndone: Boolean,
        needsConfirm: Boolean,
        answer: String?,
        nowMs: Long,
    ): Boolean {
        if (!hasArmError || preNudgeSent || preNudgeDismissed || remindersUndone || needsConfirm || answer != null) {
            return false
        }
        val targetMs = preNudgeAtMs ?: dueMs ?: return false
        return targetMs > nowMs
    }

    /**
     * Blocker 4: True only when a coach reminder's scheduled time actually passed without firing
     * (goes in "Still need it?" with New time / Done / Drop).
     */
    fun isPassedCoachReminder(
        preNudgeAtMs: Long?,
        preNudgeSent: Boolean,
        preNudgeDismissed: Boolean,
        remindersUndone: Boolean,
        needsConfirm: Boolean,
        answer: String?,
        nowMs: Long,
    ): Boolean {
        if (preNudgeSent || preNudgeDismissed || remindersUndone || needsConfirm || answer != null) {
            return false
        }
        val preAt = preNudgeAtMs ?: return false
        return preAt <= nowMs
    }

    /**
     * 145/40.130 True when a reminder tied to a saved plan has either fired (including swiped away)
     * or passed its scheduled time without being answered, stopped, or dismissed.
     */
    fun isUnansweredSavedPlanReminder(
        preNudgeAtMs: Long?,
        preNudgeSent: Boolean,
        preNudgeDismissed: Boolean,
        remindersUndone: Boolean,
        needsConfirm: Boolean,
        answer: String?,
        nowMs: Long,
    ): Boolean {
        if (preNudgeDismissed || remindersUndone || needsConfirm || answer != null) {
            return false
        }
        val preAt = preNudgeAtMs ?: return false
        return preNudgeSent || preAt <= nowMs
    }

    /**
     * W65 (Agreed 2026-12-25): "Not now" NEVER hides a reminder past its time.
     * - Ahead dated ask: hides until `snoozeReturnAtMs` (`dueMs - 1h`), then returns once quietly.
     * - Undated ask: hides until the next calendar day.
     */
    fun isSnoozedNow(ask: Ask, nowMs: Long, todayIso: String): Boolean {
        val due = ask.dueMs
        if (due != null && nowMs >= due) return false
        if (due != null) {
            if (ask.snoozeReturned) return false
            val returnAt = ask.snoozeReturnAtMs ?: return false
            return nowMs < returnAt
        }
        val snoozedDay = ask.snoozedDayIso ?: return false
        return todayIso <= snoozedDay
    }

    /**
     * True when "Not now" may hide this ask right now:
     * - Past time: never.
     * - Ahead with <= 1 hour remaining or already returned once: never (stays visible quietly).
     * - Ahead with > 1 hour remaining: yes (returns once an hour before).
     * - Undated: yes (returns next day).
     */
    fun canSnoozeNow(ask: Ask, nowMs: Long): Boolean {
        val due = ask.dueMs ?: return true
        if (due <= nowMs) return false
        if (ask.snoozeReturned) return false
        return due - nowMs > ONE_HOUR_MS
    }

    /** Applies "Not now" if allowed; returns [ask] unchanged if past time or < 1 hour left. */
    fun snooze(ask: Ask, nowMs: Long, todayIso: String): Ask {
        if (!canSnoozeNow(ask, nowMs)) return ask
        val due = ask.dueMs
        return if (due != null) {
            ask.copy(
                snoozedDayIso = todayIso,
                snoozeReturnAtMs = due - ONE_HOUR_MS,
                snoozeReturned = false,
            )
        } else {
            ask.copy(
                snoozedDayIso = todayIso,
                snoozeReturnAtMs = null,
                snoozeReturned = false,
            )
        }
    }

    /** Clears "Not now" (for Undo). */
    fun clearSnooze(ask: Ask): Ask = ask.copy(
        snoozedDayIso = null,
        snoozeReturnAtMs = null,
    )

    /** Marks any snoozed ahead ask whose quiet return window arrived as returned so it never hides twice. */
    fun settleReturns(asks: List<Ask>, nowMs: Long): Pair<List<Ask>, Boolean> {
        var changed = false
        val next = asks.map { ask ->
            val due = ask.dueMs
            val returnAt = ask.snoozeReturnAtMs
            if (due != null && returnAt != null && !ask.snoozeReturned && nowMs >= returnAt) {
                changed = true
                ask.copy(snoozeReturned = true, snoozeReturnAtMs = null)
            } else {
                ask
            }
        }
        return next to changed
    }

    /**
     * Returns all eligible pending reminder asks split into `ahead` (future soonest first, then undated)
     * and `passed` (past due soonest first). None are dropped or capped.
     */
    fun eligibleOffers(
        asks: List<Ask>,
        plans: List<ExistingPlanRef>,
        memoryItems: List<ExistingMemoryRef>,
        timedReminderTexts: List<String> = emptyList(),
        nowMs: Long,
        todayIso: String,
    ): Offers {
        val visible = asks.filter { ask ->
            ask.status == Status.PENDING &&
                !isSuppressedByExisting(ask, plans, memoryItems, timedReminderTexts) &&
                !isSnoozedNow(ask, nowMs, todayIso)
        }
        val (passed, aheadOrUndated) = visible.partition { it.dueMs != null && it.dueMs <= nowMs }
        val (datedAhead, undated) = aheadOrUndated.partition { it.dueMs != null }
        val sortedAhead = datedAhead.sortedBy { it.dueMs } + undated.sortedBy { it.createdMs }
        val sortedPassed = passed.sortedBy { it.dueMs }
        return Offers(ahead = sortedAhead, passed = sortedPassed)
    }

    /** True if the active pending talk has an eligible reminder ask (for W59 "Remind me anyway"). */
    fun pendingAskForTalk(
        asks: List<Ask>,
        attemptId: String,
        words: String,
        plans: List<ExistingPlanRef>,
        memoryItems: List<ExistingMemoryRef>,
        timedReminderTexts: List<String> = emptyList(),
    ): Ask? {
        if (attemptId.isBlank() && words.isBlank()) return null
        return asks.firstOrNull { ask ->
            ask.status == Status.PENDING &&
                ((attemptId.isNotBlank() && ask.attemptId == attemptId) ||
                    (words.isNotBlank() && KeptPlan.isDuplicatePlan(ask.words, words))) &&
                !isSuppressedByExisting(ask, plans, memoryItems, timedReminderTexts)
        }
    }

    /** Pure stdlib tab-escaped encoding for app-private persistence. */
    fun encode(asks: List<Ask>): String = asks.joinToString("\n") { a ->
        listOf(
            esc(a.id),
            esc(a.attemptId),
            esc(a.keptItemId.orEmpty()),
            esc(a.words),
            a.dueMs?.toString().orEmpty(),
            esc(a.dateLabel.orEmpty()),
            a.createdMs.toString(),
            a.status.key,
            esc(a.snoozedDayIso.orEmpty()),
            a.snoozeReturnAtMs?.toString().orEmpty(),
            if (a.snoozeReturned) "1" else "0",
            if (a.explicitAsk) "1" else "0",
            a.answeredAtMs?.toString().orEmpty(),
        ).joinToString("\t")
    }

    fun decode(raw: String): List<Ask> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            val p = line.split('\t')
            if (p.size < 8) return@mapNotNull null
            val id = unesc(p[0])
            val words = unesc(p[3])
            if (id.isEmpty() || words.isBlank()) return@mapNotNull null
            Ask(
                id = id,
                attemptId = unesc(p[1]),
                keptItemId = unesc(p[2]).takeIf { it.isNotEmpty() },
                words = words,
                dueMs = p[4].toLongOrNull(),
                dateLabel = unesc(p[5]).takeIf { it.isNotEmpty() },
                createdMs = p[6].toLongOrNull() ?: 0L,
                status = Status.fromKey(p[7]),
                snoozedDayIso = p.getOrNull(8)?.let(::unesc)?.takeIf { it.isNotEmpty() },
                snoozeReturnAtMs = p.getOrNull(9)?.toLongOrNull(),
                snoozeReturned = p.getOrNull(10) == "1",
                explicitAsk = p.getOrNull(11)?.let { it != "0" } ?: true,
                answeredAtMs = p.getOrNull(12)?.toLongOrNull(),
            )
        }.toList()
    }

    private fun esc(s: String): String =
        s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "")

    private fun unesc(s: String): String = buildString(s.length) {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    't' -> append('\t')
                    'n' -> append('\n')
                    '\\' -> append('\\')
                    else -> append(s[i + 1])
                }
                i += 2
            } else {
                append(c)
                i += 1
            }
        }
    }
}
