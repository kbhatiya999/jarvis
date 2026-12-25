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
    const val ACTION_DROP = "Drop"
    const val ACTION_NOT_NOW = "Not now"
    const val ACTION_UNDO = "Undo"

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
    )

    data class ExistingPlanRef(
        val id: String,
        val words: String,
        val hasActiveOrScheduledReminder: Boolean,
        val refusedOrStopped: Boolean,
        val deletedOrNotDoing: Boolean,
    )

    data class ExistingMemoryRef(
        val id: String,
        val title: String,
        val hasReminder: Boolean,
        val closedOrRefused: Boolean,
    )

    data class Offers(
        val ahead: List<Ask>,
        val passed: List<Ask>,
    ) {
        val isEmpty: Boolean get() = ahead.isEmpty() && passed.isEmpty()
    }

    /** True if the ask is already set, stopped, refused, done, or deleted in any known store. */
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
        if (matchedPlan != null && (
                matchedPlan.hasActiveOrScheduledReminder ||
                    matchedPlan.refusedOrStopped ||
                    matchedPlan.deletedOrNotDoing
                )
        ) {
            return true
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
        if (matchedMemory != null && (matchedMemory.hasReminder || matchedMemory.closedOrRefused)) {
            return true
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
