package com.kbhatiya999.jarvis.domain

/**
 * Pure KMP helper for turning model/key/socket error messages into plain everyday words
 * (no HTTP codes, WebSocket close codes, URLs, JSON, or "prepayment credits") and deciding
 * whether the error should offer a one-tap button to the API keys screen.
 */
object KeyError {
    private val URL_REGEX = Regex("""(?:https?|wss?)://\S+""", RegexOption.IGNORE_CASE)
    private val HTTP_TAG = Regex("""\s*\(\s*HTTP\s+\d{3}\s*\)""", RegexOption.IGNORE_CASE)
    private val HTTP_INLINE = Regex("""\bHTTP\s+\d{3}\b""", RegexOption.IGNORE_CASE)
    private val CLOSE_CODE = Regex("""\b(?:closed|code)\s*\(?\s*10\d{2}\s*\)?\s*:?\s*""", RegexOption.IGNORE_CASE)
    private val BRACES = Regex("""\{[^}]*\}""")
    private val WHITESPACE = Regex("""\s+""")

    private val QUOTA_WORDS = listOf(
        "prepayment", "credit", "depleted", "billing", "quota",
        "resource_exhausted", "rate limit", "rate-limit", "rate limited",
        "too many requests", "usage limit", "free limit", "limit was reached",
        "429",
    )

    private val KEY_REJECT_WORDS = listOf(
        "api key not valid", "invalid api key", "incorrect api key",
        "api_key_invalid", "key was rejected", "not accept your key",
        "key was not accepted", "unauthorized", "invalid key", "401",
    )

    private val MODEL_GONE_WORDS = listOf(
        "not available to this key", "not in this provider's model list",
        "not found", "does not exist", "no longer available", "unknown model",
        "invalid model", "model_not_found", "deprecated", "decommission",
    )

    private val KEY_SCREEN_WORDS = listOf(
        "api key", "api keys", "your key", "the key", "gemini key",
        "add a key", "check it in settings", "check your key", "key in settings",
        "key was rejected", "not accepted", "check it in api keys",
        "free limit", "usage limit", "quota", "credit", "prepayment",
        "billing", "rate limit", "rate-limit", "rate limited",
        "model limit", "voice is not available on this", "not available to this key",
        "401", "403", "429",
    )

    /**
     * Converts any raw or partially formatted error string into calm plain words with no
     * HTTP codes, WebSocket close codes, URLs, JSON blobs, or "prepayment credits".
     */
    fun plain(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val lower = trimmed.lowercase()
        return when {
            "voice is paused because" in lower || "voice is not available on this" in lower ->
                stripTech(trimmed)
            KEY_REJECT_WORDS.any { it in lower } ->
                "Your Gemini key was not accepted. Check it in API keys."
            QUOTA_WORDS.any { it in lower } ->
                "Gemini's free limit was reached. Wait a bit or check your API key."
            MODEL_GONE_WORDS.any { it in lower } ->
                "This model is not available on your key right now."
            "overloaded or down" in lower || "high demand" in lower || "503" in lower || "500" in lower ->
                "Gemini is busy right now. Try again in a moment."
            "did not answer within" in lower || "timed out" in lower || "timeout" in lower ->
                "Gemini took too long to answer. Try again in a moment."
            "can't reach" in lower || "could not reach" in lower || "offline" in lower || "unknownhost" in lower ->
                "Could not reach Gemini right now. Check your connection."
            else -> stripTech(trimmed)
                .replace(Regex("""\bcheck (?:it|your key) in settings\.?""", RegexOption.IGNORE_CASE), "Check it in API keys.")
                .trim()
                .ifEmpty { "Something went wrong with Gemini. Try again in a moment." }
        }
    }

    /** True when the error suggests a key/quota/access issue where a one-tap API keys button helps. */
    fun needsKeyScreen(raw: String): Boolean {
        if (raw.isBlank()) return false
        val lower = raw.lowercase()
        return KEY_SCREEN_WORDS.any { it in lower }
    }

    private fun stripTech(text: String): String = text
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
