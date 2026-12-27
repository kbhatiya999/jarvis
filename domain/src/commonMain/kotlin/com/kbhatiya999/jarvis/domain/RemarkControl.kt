package com.kbhatiya999.jarvis.domain

/**
 * T61 domain rules for "don't keep this", "forget that", and "that changed" (English and Hinglish,
 * spoken and typed).
 *
 * Pure `commonMain` domain logic: no Cypher, JSON, or platform types.
 *
 * Rules:
 * - Forget hides a remark immediately; erasing permanently requires the person's explicit tap and
 *   keeps only the ID tombstone so restored copies cannot bring it back.
 * - A newer statement wins and recall names both dates.
 * - Superseded words stay marked and searchable but are never quoted as fact.
 * - Plainly state what Jarvis cannot reach and why ([LIMIT_NOTICE]).
 */
object RemarkControl {
    /** Plain limit sentence naming what cannot be reached and why (never "cannot take back"). */
    const val LIMIT_NOTICE: String =
        "A file you already saved or gave to Gemini stays there; I cannot open it from here."

    const val FORGET_DONE: String = "Okay, I have hidden that. $LIMIT_NOTICE"
    const val FORGET_NONE: String = "I didn't find a matching remark to hide. $LIMIT_NOTICE"
    const val DONT_KEEP_DONE: String = "Okay, I won't keep this. $LIMIT_NOTICE"
    /** 145/36.1 Erase reaches the talk log only: say so. */
    const val TALK_STILL_HOLDS: String = "The record of the whole talk it came from still holds the words."
    const val ERASE_NEEDS_TAP: String =
        "Erasing permanently needs your tap. Open the remark in Search to erase it — only its ID is kept so it won't come back on restore. $TALK_STILL_HOLDS $LIMIT_NOTICE"
    const val CHANGED_NONE: String =
        "Noted. I didn't find an older matching remark to mark superseded."

    sealed interface Intent {
        data class DontKeep(val hint: String?) : Intent
        data class Forget(val target: String?) : Intent
        data class EraseRequest(val target: String?) : Intent
        data class Changed(val newStatement: String?) : Intent
    }

    private val DONT_KEEP_PATTERNS = listOf(
        Regex("""(?i)^(?:please\s+)?don'?t\s+(?:keep|save|remember|log)\s+(?:this|that)(?:\s+(.+))?$"""),
        Regex("""(?i)^(?:please\s+)?do\s+not\s+(?:keep|save|remember|log)\s+(?:this|that)(?:\s+(.+))?$"""),
        Regex("""(?i)^(?:ise|isko|yeh|ye|usko|use)\s+(?:save\s+|yaad\s+)?mat\s+rakho?(?:\s+(.+))?$"""),
        Regex("""(?i)^(?:yaad|save)\s+mat\s+rakho?(?:\s+(.+))?$"""),
    )

    private val ERASE_PATTERNS = listOf(
        Regex("""(?i)^(?:please\s+)?(?:permanently\s+delete|delete\s+forever|erase|wipe)(?:\s+(.+))?$"""),
        Regex("""(?i)^(?:hamesha\s+ke\s+liye\s+|poora\s+|pura\s+)?mita\s+do(?:\s+(.+))?$"""),
        Regex("""(?i)^(.+?)\s+(?:hamesha\s+ke\s+liye\s+|poora\s+|pura\s+)?mita\s+do$"""),
        Regex("""(?i)^erase\s+karo?(?:\s+(.+))?$"""),
    )

    private val FORGET_PATTERNS = listOf(
        Regex("""(?i)^(?:please\s+)?(?:forget|drop|scratch)(?:\s+about)?\s+(?:that|this)$"""),
        Regex("""(?i)^(?:please\s+)?forget(?:\s+about)?\s+(.+)$"""),
        Regex("""(?i)^never\s*mind\s+(?:that|this)$"""),
        Regex("""(?i)^(?:woh|wo|yeh|ye|ise|isko|use|usko)\s+bhool\s+jao?$"""),
        Regex("""(?i)^bhool\s+jao?(?:\s+(.+))?$"""),
        Regex("""(?i)^(.+?)\s+bhool\s+jao?$"""),
        Regex("""(?i)^(?:woh|wo|yeh|ye|ise|isko)\s+hata\s+do$"""),
        Regex("""(?i)^hata\s+do\s+(.+)$"""),
        Regex("""(?i)^(.+?)\s+hata\s+do$"""),
    )

    private val CHANGED_PATTERNS = listOf(
        Regex("""(?i)^(?:that|it)\s+changed(?:\s*(?::|to|-|—)\s*(.+)|\s+(.+))?$"""),
        Regex("""(?i)^(?:correction|update)\s*:\s*(.+)$"""),
        Regex("""(?i)^(?:woh|wo|yeh|ye)\s+badal\s+(?:gaya|gayi)(?:\s+hai)?(?:\s*(?::|-|—)?\s*(.+))?$"""),
        Regex("""(?i)^(.+?)\s+badal\s+(?:gaya|gayi)(?:\s+hai)?$"""),
    )

    private val REMINDER_OR_COMPOUND_FORGET = Regex("""(?i)\b(?:reminder|reminders|alarm|alarms)\b|\band\b""")

    /** Detects English or Hinglish remark-control intents from spoken or typed text. */
    fun detect(raw: String): Intent? {
        val clean = raw.trim().trimEnd('.', '!', '?', ' ').trim()
        if (clean.length < 4) return null

        for (re in DONT_KEEP_PATTERNS) {
            val m = re.matchEntire(clean) ?: continue
            val hint = m.groupValues.getOrNull(1)?.trim()?.ifBlank { null }
            return Intent.DontKeep(hint)
        }
        for (re in ERASE_PATTERNS) {
            val m = re.matchEntire(clean) ?: continue
            val target = m.groupValues.getOrNull(1)?.trim()?.trim('"', '\'', ' ')?.ifBlank { null }
            return Intent.EraseRequest(target)
        }
        for (re in FORGET_PATTERNS) {
            val m = re.matchEntire(clean) ?: continue
            val target = m.groupValues.getOrNull(1)?.trim()?.trim('"', '\'', ' ')?.ifBlank { null }
            val normalized = target?.lowercase()?.takeUnless { it == "that" || it == "this" }
            // 145/40.143 Do not swallow reminder/alarm cancellations or compound commands as remark hides.
            if (normalized != null && REMINDER_OR_COMPOUND_FORGET.containsMatchIn(clean)) return null
            return Intent.Forget(if (target == null) null else normalized)
        }
        for (re in CHANGED_PATTERNS) {
            val m = re.matchEntire(clean) ?: continue
            val g1 = m.groupValues.getOrNull(1)?.trim()?.trim('"', '\'', ' ')?.ifBlank { null }
            val g2 = m.groupValues.getOrNull(2)?.trim()?.trim('"', '\'', ' ')?.ifBlank { null }
            val payload = g1 ?: g2
            return Intent.Changed(payload)
        }
        return null
    }

    /** Formats a recalled remark; when it replaced an older statement, names both dates. */
    fun formatSupersedeRecall(
        currentWords: String,
        currentTimeMs: Long,
        previousTimeMs: Long,
        describe: (Long) -> String,
    ): String {
        val words = currentWords.replace('\n', ' ').trim()
        val nowLabel = if (currentTimeMs > 0L) describe(currentTimeMs) else null
        val oldLabel = if (previousTimeMs > 0L) describe(previousTimeMs) else null
        return when {
            nowLabel != null && oldLabel != null -> "$nowLabel: $words (changed from $oldLabel)"
            nowLabel != null -> "$nowLabel: $words"
            oldLabel != null -> "$words (changed from $oldLabel)"
            else -> words
        }
    }

    /** Plain confirmation after marking [olderTimeMs] superseded by a newer statement on [newerTimeMs]. */
    fun formatChangedConfirmation(
        newerWords: String,
        newerTimeMs: Long,
        olderTimeMs: Long,
        describe: (Long) -> String,
    ): String = "Updated — ${formatSupersedeRecall(newerWords, newerTimeMs, olderTimeMs, describe)}."
}
