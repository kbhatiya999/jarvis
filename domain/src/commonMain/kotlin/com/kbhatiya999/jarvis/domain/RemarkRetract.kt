package com.kbhatiya999.jarvis.domain

/**
 * T70 domain rules for "I was joking" / "mazak tha" (English and Hinglish, spoken and typed).
 *
 * Pure `commonMain` domain logic: no Cypher, JSON, or platform types.
 *
 * Rules:
 * - Never deletes immediately: first names the exact reminder or draft just made and asks.
 * - Unanswered stays silent in Review (no deletion, no alarm raised while unapproved).
 * - On the person's yes, an unapproved draft is removed with Undo; their own words stay.
 * - An already approved item is never deleted here — it goes to Review instead.
 */
object RemarkRetract {
    const val ACTION_REMOVE_PREFIX = "t70:remove:"
    const val ACTION_REVIEW_PREFIX = "t70:review:"
    const val ACTION_KEEP_PREFIX = "t70:keep:"
    const val ACTION_UNDO_PREFIX = "t70:undo:"
    const val ACTION_DONE = "t70:done"

    const val NONE_FOUND: String = "I didn't find a recent reminder or draft to take back."
    const val WORDS_STAY_WHY: String =
        "Your words will stay in the log. If you don't answer, it stays silent in Review."
    const val APPROVED_WHY: String =
        "It is already approved, so I will not delete it here. Your words will stay."

    sealed interface Action {
        data class Remove(val id: String) : Action
        data class SendToReview(val id: String) : Action
        data class Keep(val id: String) : Action
        data class Undo(val id: String) : Action
        data object Done : Action
    }

    sealed interface Answer {
        data object Yes : Answer
        data object No : Answer
    }

    private val RETRACT_PATTERNS = listOf(
        Regex("""(?i)^(?:i\s+was\s+|was\s+|just\s+|only\s+)?(?:joking|kidding)(?:\s+around)?$"""),
        Regex("""(?i)^(?:it|that)\s+was\s+(?:just\s+|only\s+)?a\s+joke$"""),
        Regex("""(?i)^(?:just|only)\s+a\s+joke$"""),
        Regex("""(?i)^(?:i\s+)?didn'?t\s+mean\s+(?:that|it)$"""),
        Regex("""(?i)^not\s+serious$"""),
        Regex("""(?i)^(?:please\s+)?take\s+(?:that|it)\s+back$"""),
        Regex("""(?i)^(?:please\s+)?(?:cancel|drop|remove)\s+(?:that|the)\s+(?:last\s+)?(?:reminder|draft)$"""),
        Regex("""(?i)^(?:sirf\s+|bas\s+)?maza+k(?:\s+hi)?\s+tha$"""),
        Regex("""(?i)^(?:sirf\s+|bas\s+)?maja+k(?:\s+hi)?\s+tha$"""),
        Regex("""(?i)^(?:sirf\s+|bas\s+)?maza+k\s+kar\s+(?:raha|rahi)\s+(?:tha|thi)$"""),
        Regex("""(?i)^(?:sirf\s+|bas\s+)?maja+k\s+kar\s+(?:raha|rahi)\s+(?:tha|thi)$"""),
        Regex("""(?i)^(?:sirf\s+|bas\s+)?maza+k$"""),
        Regex("""(?i)^(?:yeh|ye|woh|wo)\s+(?:sirf\s+|bas\s+)?maza+k\s+tha$"""),
        Regex("""(?i)^(?:woh|wo|yeh|ye)?\s*wapas\s+le\s+lo$"""),
        Regex("""(?i)^(?:mat\s+yaad\s+dilao|yaad\s+mat\s+dilana)$"""),
    )

    private val YES_PATTERNS = listOf(
        Regex("""(?i)^(?:yes|yeah|yep|yup|sure|ok|okay|do\s+it|remove\s+it|yes,?\s+remove\s+it|send\s+to\s+review)$"""),
        Regex("""(?i)^(?:haan+|ha+|theek\s+hai|thik\s+hai|hata\s+do|nikal\s+do|bhej\s+do)$"""),
    )

    private val NO_PATTERNS = listOf(
        Regex("""(?i)^(?:no|nope|nah|keep\s+it|no,?\s+keep\s+it|don'?t|cancel)$"""),
        Regex("""(?i)^(?:nahi+|nahin+|rehne\s+do|mat\s+hatao|rakho)$"""),
    )

    private val UNDO_PATTERNS = listOf(
        Regex("""(?i)^(?:undo|undo\s+that|put\s+it\s+back|restore\s+it)$"""),
        Regex("""(?i)^(?:wapas\s+rakh\s+do|phir\s+se\s+rakh\s+do)$"""),
    )

    /** True when [raw] is an English or Hinglish "I was joking" / "mazak tha" retraction. */
    fun isRetract(raw: String): Boolean {
        val clean = normalize(raw)
        if (clean.length < 4) return false
        return RETRACT_PATTERNS.any { it.matches(clean) }
    }

    /** Parses a button value returned by the existing `VoiceChoices` card. */
    fun parseAction(raw: String): Action? {
        val clean = raw.trim()
        return when {
            clean == ACTION_DONE -> Action.Done
            clean.startsWith(ACTION_REMOVE_PREFIX) ->
                clean.removePrefix(ACTION_REMOVE_PREFIX).trim().takeIf { it.isNotEmpty() }?.let(Action::Remove)
            clean.startsWith(ACTION_REVIEW_PREFIX) ->
                clean.removePrefix(ACTION_REVIEW_PREFIX).trim().takeIf { it.isNotEmpty() }?.let(Action::SendToReview)
            clean.startsWith(ACTION_KEEP_PREFIX) ->
                clean.removePrefix(ACTION_KEEP_PREFIX).trim().takeIf { it.isNotEmpty() }?.let(Action::Keep)
            clean.startsWith(ACTION_UNDO_PREFIX) ->
                clean.removePrefix(ACTION_UNDO_PREFIX).trim().takeIf { it.isNotEmpty() }?.let(Action::Undo)
            else -> null
        }
    }

    /** Parses a spoken or typed yes/no answer when a retraction prompt is already waiting. */
    fun parseAnswer(raw: String): Answer? {
        val clean = normalize(raw)
        if (clean.isEmpty()) return null
        return when {
            YES_PATTERNS.any { it.matches(clean) } -> Answer.Yes
            NO_PATTERNS.any { it.matches(clean) } -> Answer.No
            else -> null
        }
    }

    /** True when [raw] asks to undo the just-removed draft. */
    fun isUndo(raw: String): Boolean {
        val clean = normalize(raw)
        if (clean.length < 4) return false
        return UNDO_PATTERNS.any { it.matches(clean) }
    }

    /** True when an entry is already approved (must go to Review instead of being deleted). */
    fun isAlreadyApproved(approvedAtPresent: Boolean, statusName: String, queued: Boolean): Boolean =
        approvedAtPresent || queued || statusName in APPROVED_STATUSES

    /** True when an entry is an unapproved draft eligible for direct removal with Undo. */
    fun isUnapprovedDraft(approvedAtPresent: Boolean, statusName: String, queued: Boolean): Boolean =
        !isAlreadyApproved(approvedAtPresent, statusName, queued) &&
            statusName in DRAFT_STATUSES

    fun confirmRemoveQuestion(label: String, isReminder: Boolean): String =
        "Remove this ${if (isReminder) "reminder" else "draft"}: “$label”?"

    fun confirmReviewQuestion(label: String): String =
        "“$label” is already approved, so I won't delete it here. Send it to Review instead?"

    fun alreadyInReviewReply(label: String): String =
        "“$label” is already approved and in Review. Your words stay."

    fun removedReply(label: String): String =
        "Removed “$label”. Your words stay. Say or tap Undo to put it back."

    fun movedToReviewReply(label: String): String =
        "Moved “$label” to Review. Your words stay."

    fun keptReply(label: String): String =
        "Okay, kept “$label”."

    fun restoredReply(label: String): String =
        "Put “$label” back."

    private val APPROVED_STATUSES = setOf("SENT", "APPLIED", "NEEDS_ASKING")
    private val DRAFT_STATUSES = setOf("PROPOSED", "UNSENT")

    private fun normalize(raw: String): String =
        raw.trim().trimEnd('.', '!', '?', ' ').trim()
}
