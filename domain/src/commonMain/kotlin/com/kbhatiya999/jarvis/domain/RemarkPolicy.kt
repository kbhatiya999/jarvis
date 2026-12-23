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

    /** T69: Quiet daily notice shown when doubtful lines wait in review (never carries the line's words). */
    const val DOUBTFUL_NOTICE_TITLE: String = "Did you mean this?"
    const val DOUBTFUL_NOTICE_TEXT: String = "Open review to check a saved line."

    /** True when [text] sounds like money or an item owed to or by someone. */
    fun isOwed(text: String): Boolean = text.isNotBlank() && OWED_REGEX.containsMatchIn(text)

    /** True when [text] sounds urgent or about to run out (e.g. "gas is nearly out"). */
    fun isUrgent(text: String): Boolean = text.isNotBlank() && URGENT_REGEX.containsMatchIn(text)

    /**
     * T69: True when [text] looks like a real bill, fee, or payment obligation.
     * When in doubt whether a line is a real bill, it should match so it still rings.
     */
    fun isRealBill(text: String): Boolean = text.isNotBlank() && REAL_BILL_REGEX.containsMatchIn(text)

    /** T69: True when [text] reads like venting, a joke, a hypothetical wish, or TV/background speech. */
    fun looksDoubtful(text: String): Boolean = text.isNotBlank() && DOUBTFUL_TEXT_REGEX.containsMatchIn(text)

    /** T69: True when [unsureReason] explicitly says the words came from TV, media, or background speech. */
    fun isNotOwnerSpeech(unsureReason: String?): Boolean =
        !unsureReason.isNullOrBlank() && NOT_OWNER_SPEECH_REGEX.containsMatchIn(unsureReason)

    /**
     * T69: True when a line must NOT ring by itself before the person confirms it.
     * - Background/TV/media speech never rings.
     * - A real bill still rings even if the line sounds frustrated or secondhand ("ugh, the fee again, Friday";
     *   "Mum says pay the bill today").
     * - Any other `unsure` flag, reason, or doubtful phrasing (venting, joke, hypothetical) is doubtful.
     */
    fun isDoubtful(
        text: String,
        unsure: Boolean = false,
        unsureReason: String? = null,
    ): Boolean {
        if (isNotOwnerSpeech(unsureReason)) return true
        // 145/39.1 (rows 69, 70): a bill or a health line rings even if it names a TV or a show, or says "what if".
        if (isRealBill(text) || HEALTH_REGEX.containsMatchIn(text)) return false
        if (NOT_OWNER_SPEECH_REGEX.containsMatchIn(text)) return true
        return unsure || !unsureReason.isNullOrBlank() || looksDoubtful(text)
    }

    /** True when [text] describes a clear thing to do even without a date. */
    fun isThingToDo(text: String): Boolean =
        text.isNotBlank() && (THING_TO_DO_REGEX.containsMatchIn(text) || isUrgent(text) || isOwed(text) || isRealBill(text))

    /**
     * Classifies a remark or proposal candidate.
     * - [hasAction]: true for an actionable proposal (`create`/`complete`/`drop`/`reschedule`/`edit`).
     * - [isDateChange]: true when it mentions moving a date or rescheduling an existing item.
     * - [hasDate]: true when a date or time was parsed from what the owner said.
     * - [unsure] / [unsureReason]: T69 doubt metadata from the mind or grounding validator.
     */
    fun classify(
        text: String,
        hasAction: Boolean = false,
        isDateChange: Boolean = false,
        hasDate: Boolean = false,
        unsure: Boolean = false,
        unsureReason: String? = null,
    ): Disposition {
        val urgent = isUrgent(text)
        val reviewable = hasAction || isDateChange || isThingToDo(text)
        if (!reviewable) return Disposition.IDLE
        if (isDoubtful(text, unsure, unsureReason)) return Disposition.REVIEW
        return if (urgent || hasDate || isRealBill(text)) Disposition.REVIEW_AND_REMIND else Disposition.REVIEW
    }

    /**
     * T69: Pure gate for whether at most one quiet daily "Did you mean this?" notice should be posted.
     * Hidden in Stealth (`stealthOn = true`), at most once per local day, and can be turned off (`enabled = false`).
     */
    fun shouldNotifyDoubtful(
        hasDoubtful: Boolean,
        enabled: Boolean,
        stealthOn: Boolean,
        alreadyNotifiedToday: Boolean,
    ): Boolean = hasDoubtful && enabled && !stealthOn && !alreadyNotifiedToday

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

    private val HEALTH_REGEX = Regex(
        """(?i)\b(?:medicines?|medication|meds|tablets?|pills?|insulin|dose|injection|doctor|dentist|hospital|clinic|check-?up|vaccine|dawai|dawa|goli)\b""",
    )

    private val REAL_BILL_REGEX = Regex(
        """(?i)\b(?:bills?|fees?|rent|emi|emis|mortgage|loan|tax(?:es)?|gst|tds|challan|fine|penalty|utility|utilities|electricity|power\s+bill|water\s+bill|gas\s+bill|broadband|wifi\s+bill|internet\s+bill|phone\s+bill|recharge|premium|insurance|policy|invoice|receipt|tuition|school\s+fee|hostel\s+fee|maintenance|society\s+dues?|dues?|credit\s+card|bank\s+payment|installment|instalment|kiraya|bijli|bima|pay\s+the|payment\s+due|bill\s+due|fee\s+due)\b""",
    )

    private val DOUBTFUL_TEXT_REGEX = Regex(
        """(?i)\b(?:i\s+should\s+just\s+quit|i(?:'ll|\s+will)?\s+just\s+quit|just\s+quit|i\s+want\s+to\s+quit|i(?:'m|\s+am)\s+going\s+to\s+quit|resign\s+tomorrow|i\s+wish\s+i\s+could|just\s+kidding|kidding|only\s+joking|joking|joke|mazak|mazaak|maybe\s+one\s+day|if\s+only|what\s+if|suppose|someday\s+maybe|hypothetically|just\s+venting|just\s+saying)\b""",
    )

    private val NOT_OWNER_SPEECH_REGEX = Regex(
        """(?i)\b(?:tv|television|background\s+speech|background\s+audio|media|movie|film|show|podcast|radio|video|youtube|reel|news\s+anchor|not\s+the\s+owner|not\s+meant|someone\s+else\s+on\s+tv|overheard)\b""",
    )

    private val THING_TO_DO_REGEX = Regex(
        """(?i)\b(?:need\s+to|have\s+to|must|should|don'?t\s+forget|remember\s+to|remind\s+me|book|refill|buy|pick\s+up|order|call|pay|submit|renew|fix|repair|replace|check\s+with|follow\s+up|karna\s+hai|lena\s+hai|bhejna\s+hai|dena\s+hai|leni\s+hai|lani\s+hai|lana\s+hai|bharna\s+hai|karni\s+hai|deni\s+hai)\b""",
    )
}
