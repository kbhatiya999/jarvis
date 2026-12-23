package com.kbhatiya999.jarvis.domain

/**
 * T59: Pure `commonMain` rule for remarks made inside a talk:
 * - An idle remark is never a task or a question.
 * - A clear thing to do, owed, or a date change mentioned in passing goes to review after the talk.
 * - If it is urgent or dated, it also gets an ordinary private reminder even before review.
 * - An old reminder keeps ringing until a new date is approved.
 * - A direct command keeps current behaviour until T3.1 is decided.
 */
object RemarkPolicy {
    enum class Disposition {
        /** Idle chatter: never a task, never a question, never a reminder. */
        IDLE,

        /** Clear thing to do, owed, or date change: wait in review after the talk. */
        REVIEW,

        /** Urgent or dated remark: wait in review AND arm an ordinary private reminder even unreviewed. */
        REVIEW_AND_REMIND,
    }

    /** Default delay when an urgent remark carries no date or time (2 hours). */
    const val URGENT_REMIND_DELAY_MS: Long = 2L * 60 * 60 * 1000L

    /** Visibility for unreviewed reminders created from talk remarks (T14 + T59). */
    const val UNREVIEWED_REMINDER_VISIBILITY: String = "private"

    /** True when [text] sounds like money or an item owed to or by someone. */
    fun isOwed(text: String): Boolean = text.isNotBlank() && OWED_REGEX.containsMatchIn(text)

    /** True when [text] sounds urgent or about to run out (e.g. "gas is nearly out"). */
    fun isUrgent(text: String): Boolean = text.isNotBlank() && URGENT_REGEX.containsMatchIn(text)

    /** True when [text] describes a clear thing to do even without a date. */
    fun isThingToDo(text: String): Boolean =
        text.isNotBlank() && (THING_TO_DO_REGEX.containsMatchIn(text) || isUrgent(text) || isOwed(text))

    /**
     * Classifies a remark or proposal candidate.
     * - [hasAction]: true for an actionable proposal (`create`/`complete`/`drop`/`reschedule`/`edit`).
     * - [isDateChange]: true when it mentions moving a date or rescheduling an existing item.
     * - [hasDate]: true when a date or time was parsed from what the owner said.
     */
    fun classify(
        text: String,
        hasAction: Boolean = false,
        isDateChange: Boolean = false,
        hasDate: Boolean = false,
    ): Disposition {
        val urgent = isUrgent(text)
        val reviewable = hasAction || isDateChange || isThingToDo(text)
        if (!reviewable) return Disposition.IDLE
        return if (urgent || hasDate) Disposition.REVIEW_AND_REMIND else Disposition.REVIEW
    }

    /**
     * T59: An unreviewed change targeting an existing item must never replace or cancel
     * that item's existing reminder until the new date is approved.
     */
    fun keepExistingReminder(hasTargetId: Boolean, isProposed: Boolean): Boolean =
        hasTargetId && isProposed

    /**
     * T59: Idle remarks never trigger a question, and casual remarks go to review
     * without interrupting the talk.
     */
    fun mayAskDuringTalk(disposition: Disposition): Boolean = false

    private val URGENT_REGEX = Regex(
        """(?i)\b(?:urgent(?:ly)?|asap|right\s+now|today\s+itself|running\s+out|nearly\s+out|almost\s+out|about\s+to\s+finish|out\s+of(?!\s+(?:office|patience|the|my|station|town|control|hand|nowhere|love|breath))|empty|expired?|expiring|due\s+today|last\s+day|deadline|emergency|khatam\s+hone|khatam\s+ho\s+gay[aie]|turant|aaj\s+hi)\b""",
    )

    private val OWED_REGEX = Regex(
        """(?i)\b(?:owes?|owed|borrowed|lent|lend|udhar|udhaar|pay\s+back|paid\s+for|reimburse|refund|return\s+(?:the\s+)?money|return\s+₹?\d|give\s+back|pending\s+payment|baaki|baki)\b""",
    )

    private val THING_TO_DO_REGEX = Regex(
        """(?i)\b(?:need\s+to|have\s+to|must|should|don'?t\s+forget|remember\s+to|remind\s+me|book|refill|buy|pick\s+up|order|call|pay|submit|renew|fix|repair|replace|check\s+with|follow\s+up|karna\s+hai|lena\s+hai|bhejna\s+hai|dena\s+hai|leni\s+hai|lani\s+hai|lana\s+hai|bharna\s+hai|karni\s+hai|deni\s+hai)\b""",
    )
}
