package com.kbhatiya999.jarvis.domain

/**
 * T14: Single rule for what may show on a locked screen or be said aloud for private,
 * money, health, or family items. Pure commonMain logic with no platform dependencies.
 */
object PrivacyPolicy {
    const val LOCK_IMPORTANT_TITLE = "Important reminder"
    const val LOCK_IMPORTANT_TEXT = "Unlock to see details"
    const val LOCK_ORDINARY_TITLE = "Reminder"
    const val LOCK_ORDINARY_TEXT = "Unlock to see details"
    const val PRIVATE_VOICE_NOTICE = "Something private for you. Tap Talk to hear it."
    const val VOICE_TO_TEXT_NOTICE =
        "Your voice goes to Google to become text. What you say or type is not given to another company's model unless you allow it. " +
            "Background check-ins may still send it a short summary of your day."
    // Side by side (145/40.121): CoachBox and SetupRepairScreen show this shorter wording (was HEARING_TRUTH); kept verbatim.
    const val VOICE_TO_TEXT_NOTICE_SHORT =
        "Your voice goes to Google to become text. Other companies' models get none of your words unless you allow it; background check-ins may send them a short summary."
    const val ALLOW_PRIVATE_ON_SUMMARY =
        "On: normal and private notes, plus your talk and remarks, may go to this provider"
    const val ALLOW_PRIVATE_OFF_SUMMARY =
        "Off: only normal notes; no remarks or typed talk are sent. The vault is never sent"

    fun allowPrivateTitle(providerLabel: String): String = "Let $providerLabel see private notes"

    /** T60: every talk capture is private by default; a journal entry keeps private or vault. */
    fun captureVisibility(requested: String?): String = when (requested?.trim()?.lowercase()) {
        HardRules.VISIBILITY_VAULT -> HardRules.VISIBILITY_VAULT
        else -> HardRules.VISIBILITY_PRIVATE
    }

    /** True when [visibility] is set and is anything other than [HardRules.VISIBILITY_NORMAL]. */
    fun isPrivateVisibility(visibility: String?): Boolean =
        visibility != null && visibility.trim().lowercase() != HardRules.VISIBILITY_NORMAL

    /**
     * Best-effort check for money, health, family, or amount details in plain text.
     * Used alongside existing visibility fields so sensitive items are still shielded
     * even when a free-form reminder or notification has no visibility field.
     */
    fun isSensitiveTopic(text: String): Boolean {
        if (text.isBlank()) return false
        return AMOUNT_REGEX.containsMatchIn(text) ||
            HEALTH_WORDS.containsMatchIn(text) ||
            MONEY_WORDS.containsMatchIn(text) ||
            FAMILY_WORDS.containsMatchIn(text)
    }

    /** True when [text] contains a currency/money amount that must never be repeated aloud. */
    fun hasAmount(text: String): Boolean = text.isNotBlank() && AMOUNT_REGEX.containsMatchIn(text)

    /** True when [text] touches a health topic that must never be repeated aloud. */
    fun isHealthTopic(text: String): Boolean = text.isNotBlank() && HEALTH_WORDS.containsMatchIn(text)

    /**
     * True when an item or notice must be treated as private/sensitive on the lock screen
     * or speaker: non-normal visibility, or money/health/family text.
     */
    fun isSensitive(visibility: String?, vararg texts: String): Boolean =
        isPrivateVisibility(visibility) || texts.any { isSensitiveTopic(it) }

    /**
     * True when content must NEVER be repeated aloud (even with headphones):
     * amounts and health topics.
     */
    fun neverSpeakAloud(vararg texts: String): Boolean =
        texts.any { hasAmount(it) || isHealthTopic(it) }

    /**
     * Whether speaking aloud is allowed for an item given headphones state:
     * - Amounts and health are NEVER repeated aloud (even with headphones).
     * - Anything private, money, health, or family is NOT said aloud without headphones.
     */
    fun canSpeakAloud(
        isPrivate: Boolean,
        headphones: Boolean,
        vararg texts: String,
    ): Boolean {
        if (neverSpeakAloud(*texts)) return false
        val sensitive = isPrivate || texts.any { isSensitiveTopic(it) }
        if (sensitive && !headphones) return false
        return true
    }

    /** Public lock-screen preview so sensitive items show only "Important reminder". */
    data class LockScreenPreview(val title: String, val text: String, val sensitive: Boolean)

    fun lockScreenPreview(
        sensitive: Boolean,
        ordinaryTitle: String = LOCK_ORDINARY_TITLE,
        ordinaryText: String = LOCK_ORDINARY_TEXT,
    ): LockScreenPreview = if (sensitive) {
        LockScreenPreview(LOCK_IMPORTANT_TITLE, LOCK_IMPORTANT_TEXT, sensitive = true)
    } else {
        LockScreenPreview(ordinaryTitle, ordinaryText, sensitive = false)
    }

    /** Replaces currency/amount substrings with a neutral placeholder for spoken output. */
    fun redactAmounts(text: String): String =
        AMOUNT_REGEX.replace(text, "[amount]")

    private val AMOUNT_REGEX = Regex(
        """(?i)(?:₹|rs\.?|inr|\$|€|£|usd|eur|gbp)\s*\d[\d,]*(?:\.\d{1,2})?|\b\d[\d,]*(?:\.\d{1,2})?\s*(?:rupees?|rs\.?|inr|dollars?|usd|euros?|eur|pounds?|gbp|lakhs?|crores?)\b""",
    )

    private val MONEY_WORDS = Regex(
        """(?i)\b(?:bank|salary|paycheck|payroll|tax|taxes|tds|gst|emi|loan|mortgage|credit\s*card|debit\s*card|upi|neft|rtgs|imps|bill|bills|invoice|rent|insurance|premium|mutual\s*fund|sip|fd|pf|epf|ppf|account\s*balance|balance|payment|transfer|refund|debt|overdraft|pin|otp|cvv|passcode)\b""",
    )

    private val HEALTH_WORDS = Regex(
        """(?i)\b(?:doctor|dentist|clinic|hospital|medicine|medication|meds|pill|pills|tablet|tablets|dose|dosage|prescription|rx|blood\s*test|lab\s*result|mri|x-?ray|scan|biopsy|surgery|therapy|therapist|psychiatrist|psychologist|counseling|counselling|symptom|symptoms|fever|pain|infection|bp|blood\s*pressure|diabetes|insulin|cholesterol|thyroid|asthma|allergy|period|pregnant|pregnancy|vaccine|check-?up)\b|\bdr\.""",
    )

    private val FAMILY_WORDS = Regex(
        """(?i)\b(?:mom|mum|mummy|mother|daddy|dad|father|papa|mama|amma|appa|parents?|brother|sister|wife|husband|spouse|partner|son|daughter|kid|kids|child|children|baby|grandma|grandpa|grandmother|grandfather|nana|nani|dada|dadi|aunt|uncle|cousin|in-?laws?|family)\b""",
    )
}
