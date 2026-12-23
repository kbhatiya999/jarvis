package com.kbhatiya999.jarvis.domain

/**
 * T16: Single pure rule for anti-nagging and back-off exemptions.
 *
 * Pure commonMain logic with no platform dependencies.
 *
 * - Daily caps and ignore back-off apply to optional nudges only.
 * - A dated reminder, a bill, a parent's medicine, or anything marked important
 *   NEVER backs off, however often it was ignored.
 * - New nudge types default to off until explicitly enabled.
 */
object NudgePolicy {
    /** Conservative default daily cap for non-protected nudges (matches `SpeakPolicy.DEFAULT_PER_DAY`). */
    const val DEFAULT_DAILY_NUDGE_CAP = 6

    /** Criticality threshold at or above which an item is treated as important and never backs off. */
    const val IMPORTANT_CRITICALITY = 2

    /** New nudge types start off until the person enables them. */
    const val DEFAULT_NEW_NUDGE_TYPES_ENABLED = false

    /** Android notification group key for collapsing proactive nudges in the shade. */
    const val NUDGE_GROUP_KEY = "jarvis_nudges"

    /** Notification ID for the nudge group summary notification. */
    const val NUDGE_SUMMARY_ID = 4200

    /**
     * True when [title] names a bill/payment/fee, medicine/health item, or parent/elder care item
     * that must never back off, even when no explicit date or criticality was set.
     */
    fun isProtectedTopic(title: String): Boolean {
        if (title.isBlank()) return false
        return PrivacyPolicy.isHealthTopic(title) ||
            BILL_WORDS.containsMatchIn(title) ||
            PARENT_WORDS.containsMatchIn(title)
    }

    /**
     * True when an item must NEVER back off or be suppressed by nudge caps/ignore history:
     * - [own]: a reminder the person set themselves
     * - [hasDate]: anything with a date/deadline
     * - [important]: marked hard or high criticality
     * - [title]: a bill, payment, medicine/health item, or parent/elder care item
     */
    fun neverBacksOff(
        own: Boolean = false,
        hasDate: Boolean = false,
        important: Boolean = false,
        title: String = "",
    ): Boolean = own || hasDate || important || isProtectedTopic(title)

    /** Any nudge type not explicitly listed in [enabledTypes] starts off. */
    fun isNudgeTypeEnabled(enabledTypes: Set<String>, typeKey: String): Boolean =
        typeKey.isNotBlank() && typeKey in enabledTypes

    private val BILL_WORDS = Regex(
        """(?i)\b(?:bill|bills|invoice|emi|rent|tax|taxes|tds|gst|insurance|premium|payment|loan|fee|fees|salary|payroll|electricity|broadband|recharge|credit\s*card)\b""",
    )

    private val PARENT_WORDS = Regex(
        """(?i)\b(?:parent|parents|mom|mother|dad|father|papa|mama|amma|appa|grandma|grandpa|grandmother|grandfather|nana|nani|dada|dadi)\b""",
    )
}
