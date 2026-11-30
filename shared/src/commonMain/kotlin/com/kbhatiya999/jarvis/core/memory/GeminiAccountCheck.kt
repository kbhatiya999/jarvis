package com.kbhatiya999.jarvis.core.memory

/**
 * 10/2.3: which Google account the Gemini app opened on. The Android half reads one screen (the account panel behind the picture) inside a short window after a hand-off to the app; this is the pure
 * half: finding the email in what was read and saying what it means. A failed read is "could not check", never an OK.
 */
object GeminiAccountCheck {
    /** How long after Jarvis opens the Gemini app the check may read the screen. Nothing is read outside it. */
    const val WINDOW_MS = 60_000L

    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")

    /** The first email address in [texts] (the account panel shows exactly one as text), lower case; null when there is none. Nothing else of what was read is kept. */
    fun emailIn(texts: List<String>): String? = texts.firstNotNullOfOrNull { EMAIL.find(it)?.value?.lowercase() }

    sealed interface Verdict { val line: String }
    data class Match(val email: String) : Verdict { override val line get() = "The Gemini app is on $email, as you set." }
    data class Mismatch(val found: String, val expected: String) : Verdict {
        override val line get() = "The Gemini app opened as $found, but you set $expected. In the Gemini app, tap your picture and switch account."
    }
    data class NotSet(val found: String) : Verdict { override val line get() = "The Gemini app is on $found. You have not set an email for Jarvis yet (Settings, Gemini account)." }
    object Unknown : Verdict { override val line get() = "I could not check which account the Gemini app opened on." }

    fun verdict(expected: String?, found: String?): Verdict {
        if (found == null) return Unknown
        val want = expected?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return NotSet(found)
        return if (found == want) Match(found) else Mismatch(found, want)
    }

    /** 13/3.1 The same verdict in words for Gemini on the web (the app's words talk about its picture and menu). */
    fun lineFor(v: Verdict, web: Boolean): String = if (!web) v.line else when (v) {
        is Match -> "Gemini on the web is on ${v.email}, as you set."
        is Mismatch -> "Gemini on the web opened as ${v.found}, but you set ${v.expected}. Switch account in the page (the picture at the top right) and try again."
        is NotSet -> "Gemini on the web is on ${v.found}. You have not set an email for Jarvis yet (Settings, Gemini account)."
        Unknown -> "I could not read which account Gemini on the web is on."
    }
}
