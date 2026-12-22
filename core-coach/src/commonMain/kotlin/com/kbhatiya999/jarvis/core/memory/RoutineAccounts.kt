package com.kbhatiya999.jarvis.core.memory

/**
 * 109/1.1 The wake routine lives in a Google account of Google Home, and only Gemini signed in to the same account can start it. This keeps which accounts have it (email to the time it was set
 * up there) and compares the account Home and Gemini are on. Emails are lower case and are matched whole, never by a display name (two accounts can share a name). Pure, so it is tested.
 */
object RoutineAccounts {
    /** Text form kept in settings: `email=ms;email=ms`. */
    fun decode(text: String): Map<String, Long> = text.split(';').mapNotNull {
        val i = it.lastIndexOf('=')
        if (i <= 0) return@mapNotNull null
        val ms = it.substring(i + 1).toLongOrNull() ?: return@mapNotNull null
        it.substring(0, i).trim().lowercase().takeIf { e -> e.isNotEmpty() }?.let { e -> e to ms }
    }.toMap()

    fun encode(m: Map<String, Long>): String = m.entries.joinToString(";") { "${it.key.trim().lowercase()}=${it.value}" }

    fun mark(m: Map<String, Long>, email: String, atMs: Long): Map<String, Long> = m + (email.trim().lowercase() to atMs)

    fun forget(m: Map<String, Long>, email: String): Map<String, Long> = m - email.trim().lowercase()

    /** The accounts still without the routine, in the order given. */
    fun missing(emails: List<String>, done: Map<String, Long>): List<String> = emails.map { it.trim().lowercase() }.distinct().filter { it !in done }

    sealed interface Match {
        data class Same(val email: String) : Match
        data class Different(val home: String, val gemini: String) : Match
        data object Unknown : Match
    }

    /** Whether Google Home and the Gemini app are on the same account. Unknown when either could not be read. */
    fun compare(home: String?, gemini: String?): Match {
        val h = home?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val g = gemini?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        return when {
            h == null || g == null -> Match.Unknown
            h == g -> Match.Same(h)
            else -> Match.Different(h, g)
        }
    }

    fun line(m: Match): String = when (m) {
        is Match.Same -> "Gemini and Google Home are on ${m.email}."
        is Match.Different -> "Gemini is on ${m.gemini} but the routine is in ${m.home}. Only the same account can run it."
        Match.Unknown -> "I could not read which account Gemini or Google Home is on."
    }
}
