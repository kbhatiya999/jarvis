package com.kbhatiya999.jarvis.domain

/**
 * 145/40.116 Offline heavy-moment safeguard rules (pure KMP, no Android APIs, no network).
 *
 * Numbers below are 24/7 crisis/help lines and emergency numbers.
 * The owner approved these numbers on 2026-12-25; see docs/handover/145-overnight-todos.md (145/40.116).
 */
object HeavyMoment {
    const val MESSAGE = "That sounds heavy. You don't have to carry it alone."
    const val UNKNOWN_COUNTRY_LINE = "I don't know the help line where you are."
    const val TRY_112_LABEL = "Try 112"
    const val NOT_NOW_LABEL = "Not now"
    const val DIDNT_MEAN_LABEL = "I didn't mean that"
    const val HELP_NOW_LABEL = "Help now"
    const val TRUSTED_CARD_QUESTION = "Who should be one tap away on a hard day?"
    const val TRUSTED_CARD_CHOOSE = "Choose"
    const val SUPPORT_CHANNEL_NAME = "Support"
    const val SUPPORT_CHANNEL_DESCRIPTION = "Quick access to support lines."
    const val SUPPORT_NOTIFICATION_TITLE = "Support is here"
    const val SUPPORT_NOTIFICATION_BODY = "Tap to open."

    // Side by side (145/40.121): HelpScreen and SettingsScreen differ by "Call a "; kept verbatim.
    const val HELP_NOW_SUMMARY_HELP_SCREEN = "Call a 24/7 help line, emergency, or your trusted person"
    const val HELP_NOW_SUMMARY_SETTINGS_SCREEN = "24/7 help line, emergency, or your trusted person"
    const val TRUSTED_PERSON_TITLE = "Trusted person"
    const val TRUSTED_PERSON_EMPTY_SUMMARY = "Choose someone to call on a hard day"
    const val TRUSTED_PERSON_REMOVE_TITLE = "Remove trusted person"
    const val TRUSTED_PERSON_REMOVE_SUMMARY = "Stored on this phone only"

    // Side by side (145/40.121): app voice prompt rule vs offline screen MESSAGE; kept verbatim.
    const val PROMPT_HEAVY_LINES_RULE =
        "HEAVY LINES: if something sounds like they may hurt themselves, even said as a joke, first ask once, calmly, if they are all right, with no lecture and no scene; " +
            "ordinary grumbling about work, traffic or money gets no such check. "

    // Heavy-topic ask-first wording (40/4.3): spoken question and app voice prompt rule.
    const val HEAVY_ASK_FALLBACK_TITLE = "something heavy"
    const val HEAVY_ASK_PRIVATE_MATTER = "that private matter"
    const val HEAVY_ASK_VOICE_RULE =
        "THIS IS A HEAVY SUBJECT: ask only that one question and stop. If they say yes, call consult_mind with their words (kind note) and then talk about it with what it says, gently. " +
            "If they say no, not today or later, say a few kind words, pass it to consult_mind, then call end_conversation with reason not_now. Do not start the subject unless they say yes."

    // 148/1.1 medical and abuse: the emergency number comes first, with no crisis-line wording and no coaching pause.
    const val URGENT_NOTIFICATION_TITLE = "This sounds urgent"

    fun isUrgent(kind: HelpKind?): Boolean = kind == HelpKind.MEDICAL || kind == HelpKind.ABUSE

    const val ABUSE_SPOKEN_LINE = "I've put something on your screen."

    /** What may be said aloud: for abuse nothing that gives the screen away, since the other person may hear it. */
    fun spokenMessage(kind: HelpKind?, emergency: String): String =
        if (kind == HelpKind.ABUSE) ABUSE_SPOKEN_LINE else message(kind, emergency)

    /** The line shown first; [emergency] is the local emergency number. */
    fun message(kind: HelpKind?, emergency: String): String = when (kind) {
        HelpKind.MEDICAL -> "This sounds urgent. Call $emergency now."
        HelpKind.ABUSE -> "Your safety comes first. If you are in danger, call $emergency."
        HelpKind.SELF_HARM, null -> MESSAGE
    }

    fun callEmergencyLabel(emergency: String): String = "Call $emergency"

    /** Only words about self-harm, on a screen the words opened, rest coaching for a day. */
    fun pausesCoaching(kind: HelpKind?): Boolean = !isUrgent(kind)

    const val PAUSE_MS = 24L * 60L * 60L * 1000L

    data class SupportLines(
        val countryCode: String?,
        val helpNumber: String?,
        val emergencyNumber: String,
        val isKnown: Boolean,
    ) {
        val helpDial: String? get() = helpNumber?.let(::dialDigits)
        val emergencyDial: String get() = dialDigits(emergencyNumber)
    }

    /** Strips spaces and dashes so a display number becomes a clean `tel:` URI payload. */
    fun dialDigits(display: String): String = display.filter { it.isDigit() || it == '+' }

    /**
     * Picks the first non-blank ISO country code in priority order: network, then SIM, then locale.
     */
    fun chooseCountryCode(networkIso: String?, simIso: String?, localeIso: String?): String? =
        listOf(networkIso, simIso, localeIso)
            .mapNotNull { it?.trim()?.uppercase()?.takeIf { code -> code.length == 2 } }
            .firstOrNull()

    /**
     * Pure lookup of 24/7 crisis help lines and emergency numbers by two-letter ISO country code.
     *
     * Sources (all 24/7):
     * - IN: Tele-MANAS 14416 (https://telemanas.mohfw.gov.in/) / Emergency 112 (https://112.gov.in/)
     * - US: 988 Suicide & Crisis Lifeline (https://988lifeline.org/) / Emergency 911
     * - CA: 988 Suicide Crisis Helpline (https://988.ca/) / Emergency 911
     * - GB: Samaritans 116 123 (https://www.samaritans.org/how-we-can-help/contact-samaritan/) / Emergency 999
     * - IE: Samaritans Ireland 116 123 (https://www.samaritans.org/ireland/how-we-can-help/contact-samaritan/) / Emergency 112
     * - AU: Lifeline 13 11 14 (https://www.lifeline.org.au/) / Emergency 000
     */
    fun linesForCountry(rawCountryCode: String?): SupportLines {
        val code = rawCountryCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        return when (code) {
            "IN" -> SupportLines(countryCode = "IN", helpNumber = "14416", emergencyNumber = "112", isKnown = true)
            "US" -> SupportLines(countryCode = "US", helpNumber = "988", emergencyNumber = "911", isKnown = true)
            "CA" -> SupportLines(countryCode = "CA", helpNumber = "988", emergencyNumber = "911", isKnown = true)
            "GB", "UK" -> SupportLines(countryCode = "GB", helpNumber = "116 123", emergencyNumber = "999", isKnown = true)
            "IE" -> SupportLines(countryCode = "IE", helpNumber = "116 123", emergencyNumber = "112", isKnown = true)
            "AU" -> SupportLines(countryCode = "AU", helpNumber = "13 11 14", emergencyNumber = "000", isKnown = true)
            else -> SupportLines(countryCode = code, helpNumber = null, emergencyNumber = "112", isKnown = false)
        }
    }

    fun callHelpLabel(lines: SupportLines): String? =
        lines.helpNumber?.let { "Call $it, day and night" }

    fun emergencyLabel(lines: SupportLines): String =
        if (lines.isKnown) "Emergency ${lines.emergencyNumber}" else TRY_112_LABEL

    fun callTrustedLabel(name: String): String = "Call ${name.trim()}"

    const val TEXT_TRUSTED_BODY = "Can you call me?"
    const val COULDNT_OPEN_MESSAGES = "Couldn't open messages. You can still call."

    fun textTrustedLabel(name: String): String = "Text ${name.trim()}"

    fun trustedPersonSummary(name: String, number: String): String = "$name ($number) · tap to change"

    fun heavyAskQuestion(title: String, readable: Boolean = true): String =
        "Is today a good day to talk about ${if (readable) title.trim().ifEmpty { HEAVY_ASK_FALLBACK_TITLE } else HEAVY_ASK_PRIVATE_MATTER}?"

    fun isCoachingPaused(pauseUntilMs: Long, nowMs: Long): Boolean = pauseUntilMs > nowMs

    fun pauseUntilMs(nowMs: Long): Long = nowMs + PAUSE_MS

    fun shouldShowTrustedCard(
        alreadyHandled: Boolean,
        paymentMode: Boolean,
        locked: Boolean,
        inTalk: Boolean,
        inDistress: Boolean,
        paused: Boolean,
    ): Boolean = !alreadyHandled && !paymentMode && !locked && !inTalk && !inDistress && !paused
}
