package com.kbhatiya999.jarvis.core.memory

/**
 * **Every** Google address the app opens for Gemini is built here, with the one account number the person chose (a global setting,
 * [MemorySettings.geminiAccount]), so the browser opens as the intended email whatever else it is signed in to. A test fails if any other file
 * writes a gemini.google.com or aistudio.google.com address. The Gemini *app* is not a link: it follows the account signed in inside it.
 *
 * The Gemini web pages setup needs, for one signed-in Google account. The connector and the skill are made in the web app (gemini.google.com in a
 * browser), and when a browser is signed in to several Google accounts the number after `/u/` picks one: 0 is the first signed in, 1 the second.
 *
 * `/apps` is the Connected apps page (Google's help links to it). `/skills` and `/customize` exist but are not documented; Google's help describes the
 * same place as the sidebar's Customize, then Skills. Checked 2026-11-28 only that these paths exist (a made-up path is a 404); not that a signed-in
 * account lands on the right screen.
 */
object GeminiLinks {
    const val MAX_ACCOUNT = 9

    fun clamp(account: Int) = account.coerceIn(0, MAX_ACCOUNT)

    private fun base(account: Int) = "https://gemini.google.com/u/${clamp(account)}"

    /** Where a custom connector (an MCP address) is added. */
    fun connectors(account: Int) = base(account) + "/apps"

    /** Where skills are made. */
    fun skills(account: Int) = base(account) + "/skills"

    /** A new chat, where a skill is used. */
    fun chat(account: Int) = base(account) + "/app"

    /** Google AI Studio, where the Gemini API key is made. `authuser` is how Google sites take the account number (not checked on AI Studio itself). */
    fun studioKeys(account: Int) = "https://aistudio.google.com/api-keys?authuser=${clamp(account)}"

    /** AI Studio's projects page: the key's billing tier, which says whether the free models are billed. */
    fun studioProjects(account: Int) = "https://aistudio.google.com/projects?authuser=${clamp(account)}"

    // ---- by email: the person says which Google account, in words, instead of a number that depends on the browser's sign-in order

    /**
     * Which Google account a page opens as: the email the person gave, which is what they know (preferred), or, for a setting made before emails, the number after `/u/`.
     * The email travels as `authuser`, which Google sites take as an index or an email address. **Not verified for gemini.google.com**: if it ignores it, the page opens as the
     * browser's own account and the person switches there once.
     */
    data class Who(val email: String?, val number: Int)

    fun isEmail(s: String): Boolean {
        val t = s.trim()
        val at = t.indexOf('@')
        return at > 0 && at == t.lastIndexOf('@') && t.indexOf('.', at) > at + 1 && !t.endsWith('.') && t.none { it.isWhitespace() }
    }

    private fun page(w: Who, path: String) =
        if (w.email.isNullOrBlank()) base(w.number) + "/" + path else "https://gemini.google.com/$path?authuser=" + encode(w.email.trim())

    fun connectors(w: Who) = page(w, "apps")
    fun skills(w: Who) = page(w, "skills")
    fun chat(w: Who) = page(w, "app")
    fun studioKeys(w: Who) = "https://aistudio.google.com/api-keys?authuser=" + (w.email?.takeIf { it.isNotBlank() }?.let { encode(it.trim()) } ?: clamp(w.number))
    fun studioProjects(w: Who) = "https://aistudio.google.com/projects?authuser=" + (w.email?.takeIf { it.isNotBlank() }?.let { encode(it.trim()) } ?: clamp(w.number))

    private const val HEX = "0123456789ABCDEF"

    /** Percent-encodes everything but letters, digits and `-._~`, so an `@` or `+` in an email survives in a query. */
    internal fun encode(s: String): String = buildString {
        for (c in s) {
            if (c.isLetterOrDigit() && c.code < 128 || c in "-._~") append(c)
            else c.toString().encodeToByteArray().forEach { b -> append('%').append(HEX[(b.toInt() shr 4) and 0xF]).append(HEX[b.toInt() and 0xF]) }
        }
    }
}
