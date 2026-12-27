package com.kbhatiya999.jarvis.domain

/**
 * 145/40.130 Pure KMP rule for the optional one-time next-morning bill follow-up (Agreed 2026-12-27 #13).
 *
 * House-rule whole words: pay, bill, fee, rent, recharge, EMI, instalment, installment,
 * premium, renew, renewal.
 *
 * Depends only on Kotlin stdlib (iOS-safe, zero Android/Java APIs).
 */
object BillFollowUp {
    const val QUESTION = "If it isn't done, remind you once more the next morning?"
    const val ACTION_YES = "Yes, once"
    const val ACTION_NO = "No"
    const val ACTION_DONE = "Done"
    const val ACTION_LATER = "Later"
    const val LOCK_TITLE = "Jarvis reminder"
    const val NOTICE_PREFIX = "You asked for one more reminder: "
    const val DEFAULT_MORNING_HOUR = 9

    private val BILL_WORDS_RE = Regex(
        """\b(?:pay|bill|fee|rent|recharge|emi|instalment|installment|premium|renew|renewal)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** True when [words] contains a house-rule bill whole word (case-insensitive). */
    fun isBillWords(words: String): Boolean =
        words.isNotBlank() && BILL_WORDS_RE.containsMatchIn(words)

    /** Exact notification title posted once next morning if still unanswered. */
    fun noticeTitle(words: String): String =
        "$NOTICE_PREFIX${words.trim()}"

    /** Short confirmation shown after the person chooses "Yes, once". */
    fun confirmedLine(whenLabel: String): String =
        "I'll send one quiet note $whenLabel if it isn't done."

    /**
     * True when Jarvis may ask [QUESTION] after setting a reminder.
     * Never asked during an active talk, heavy moment, 24 h heavy-moment pause,
     * with notifications off, or once already opted in / already sent.
     */
    fun shouldAsk(
        words: String,
        alreadyOptedIn: Boolean,
        alreadySent: Boolean,
        inTalk: Boolean,
        inHeavyMoment: Boolean,
        heavyPaused: Boolean,
        notificationsOff: Boolean,
    ): Boolean =
        isBillWords(words) &&
            !alreadyOptedIn &&
            !alreadySent &&
            !inTalk &&
            !inHeavyMoment &&
            !heavyPaused &&
            !notificationsOff

    /** Outcome when a scheduled morning bill follow-up alarm fires or is re-checked. */
    enum class FireDecision {
        /** Post the single silent notice now and mark sent immediately. */
        POST_NOW,
        /** Reminder time or target morning has not arrived yet. */
        NOT_YET,
        /** Hold until Payment mode ends (never mark sent). */
        DEFER_PAYMENT,
        /** Hold until quiet hours / silence ends (never mark sent). */
        DEFER_QUIET,
        /** Hold until the 24 h heavy-moment pause ends (never mark sent). */
        DEFER_HEAVY_PAUSE,
        /** Opted out, already sent once, or already answered/cancelled. */
        CANCEL,
    }

    /**
     * Decides whether a bill follow-up notice may post right now.
     * Guarantees at most one notice per bill, never during quiet hours, silence,
     * Payment mode, or the 24 h heavy-moment pause.
     */
    fun decideFire(
        optedIn: Boolean,
        alreadySent: Boolean,
        unanswered: Boolean,
        nowMs: Long,
        followUpAtMs: Long?,
        lastRingAtMs: Long?,
        paymentMode: Boolean,
        inQuietHours: Boolean,
        silenced: Boolean,
        heavyPaused: Boolean,
    ): FireDecision {
        if (!optedIn || alreadySent || !unanswered || followUpAtMs == null) return FireDecision.CANCEL
        if (nowMs < followUpAtMs) return FireDecision.NOT_YET
        if (lastRingAtMs != null && nowMs < lastRingAtMs) return FireDecision.NOT_YET
        if (paymentMode) return FireDecision.DEFER_PAYMENT
        if (inQuietHours || silenced) return FireDecision.DEFER_QUIET
        if (heavyPaused) return FireDecision.DEFER_HEAVY_PAUSE
        return FireDecision.POST_NOW
    }
}
