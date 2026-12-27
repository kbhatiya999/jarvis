package com.kbhatiya999.jarvis.domain

/**
 * Typed cause of a model, key, or voice failure. Always decided where the error arises
 * (HTTP adapter, WebSocket session, or key ping) — never by matching display text or user words.
 */
enum class KeyErrorKind {
    /** Rate limit or free-tier quota reached (e.g. HTTP 429 or 1011 exhausted). */
    LIMIT,
    /** Prepayment credits on this key are depleted (e.g. Live close code 1011 "credits are depleted"). */
    CREDITS_DEPLETED,
    /** The API key itself was explicitly rejected (e.g. invalid key / HTTP 401). */
    KEY,
    /** The requested model or voice capability is unavailable for this key. */
    MODEL,
    /** Network / connectivity error (offline, DNS, socket drop). */
    NETWORK,
    /** Provider temporarily busy/overloaded or timed out. */
    BUSY,
    /** Any other failure that does not fit the categories above. */
    OTHER,
}

/**
 * Single formatter for typed [KeyErrorKind] failures. Produces plain everyday words
 * with the real [provider] name and no HTTP codes, close codes, URLs, or "prepayment credits".
 */
object KeyError {
    const val LIVE_ALLOWANCE_EXHAUSTED =
        "My talking allowance ran out. Unlock later and add another key."

    private val URL_REGEX = Regex("""(?:https?|wss?)://\S+""", RegexOption.IGNORE_CASE)
    private val HTTP_TAG = Regex("""\s*\(\s*HTTP\s+\d{3}\s*\)""", RegexOption.IGNORE_CASE)
    private val HTTP_INLINE = Regex("""\bHTTP\s+\d{3}\b""", RegexOption.IGNORE_CASE)
    private val CLOSE_CODE = Regex("""\b(?:closed|code)\s*\(?\s*10\d{2}\s*\)?\s*:?\s*""", RegexOption.IGNORE_CASE)
    private val BRACES = Regex("""\{[^}]*\}""")
    private val WHITESPACE = Regex("""\s+""")

    /** Formats a typed failure in plain words for [provider] (never classifies [detail]). */
    fun format(kind: KeyErrorKind, provider: String = "Gemini", detail: String = ""): String {
        val name = provider.ifBlank { "Gemini" }
        return when (kind) {
            KeyErrorKind.LIMIT -> "$name's free limit was reached. Wait a bit or check your key in API keys."
            KeyErrorKind.CREDITS_DEPLETED -> "$name prepayment credits ran out. Add another key in API keys."
            KeyErrorKind.KEY -> "Your $name key was not accepted. Check it in API keys."
            KeyErrorKind.MODEL -> "This model is not available on your $name key right now."
            KeyErrorKind.NETWORK -> "Could not reach $name right now. Check your connection."
            KeyErrorKind.BUSY -> "$name is busy right now. Try again in a moment."
            KeyErrorKind.OTHER -> stripTech(detail).ifEmpty { "Something went wrong with $name. Try again in a moment." }
        }
    }

    /** Formats a typed live-voice failure in plain words (always names Gemini Live voice). */
    fun formatVoice(kind: KeyErrorKind): String = when (kind) {
        KeyErrorKind.LIMIT -> "Voice is paused because Gemini's free limit was reached. You can still type and set reminders."
        KeyErrorKind.CREDITS_DEPLETED -> LIVE_ALLOWANCE_EXHAUSTED
        KeyErrorKind.KEY -> "Your Gemini key was not accepted. Check it in API keys."
        KeyErrorKind.MODEL -> "Voice is not available on this Gemini key right now. You can still type and set reminders."
        KeyErrorKind.NETWORK -> "Could not reach Gemini right now. Check your connection."
        KeyErrorKind.BUSY -> "Gemini is busy right now. Try again in a moment."
        KeyErrorKind.OTHER -> "Could not reach Gemini right now. You can still type and set reminders."
    }

    /** True only when a typed failure can be helped by opening the API keys screen. */
    fun needsKeyScreen(kind: KeyErrorKind?): Boolean =
        kind == KeyErrorKind.KEY || kind == KeyErrorKind.LIMIT || kind == KeyErrorKind.CREDITS_DEPLETED || kind == KeyErrorKind.MODEL

    /** Strips URLs, HTTP tags, WebSocket close codes, and JSON fragments without reclassifying text. */
    fun stripTech(text: String): String = text
        .replace(URL_REGEX, "")
        .replace(BRACES, "")
        .replace(HTTP_TAG, "")
        .replace(HTTP_INLINE, "")
        .replace(CLOSE_CODE, "")
        .replace(WHITESPACE, " ")
        .trim()
        .trimEnd('·', '-', ':')
        .trim()
}
