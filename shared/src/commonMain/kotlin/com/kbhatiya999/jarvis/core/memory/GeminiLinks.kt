package com.kbhatiya999.jarvis.core.memory

/**
 * **Every** Google address the app opens for Gemini or AI Studio is built here, and a test fails if any other file writes a gemini.google.com or aistudio.google.com address.
 *
 * Which Google user a page opens as is the person's **email** and nothing else: it travels as `authuser=<email>`, which Google's sites take as an address, so the page opens as that user
 * whatever else the browser is signed in to, and nobody has to switch accounts on the page. There are no account numbers (the `/u/0`, `/u/1` of a browser, which depend on the order
 * it was signed in): a number goes stale, and an email does not. An email is used for this and only this: opening a Google website. It is never a key, and never part of anything
 * sent to a model. No email (or one that is not an address) opens the page as the browser's own account.
 *
 * `/apps` is the Connected apps page (Google's help links to it). `/skills` and `/customize` exist but are not documented; Google's help describes the same place as the sidebar's
 * Customize, then Skills. Checked 2026-11-28 only that these paths exist (a made-up path is a 404); not that a signed-in account lands on the right screen. **Not verified that
 * gemini.google.com honours `authuser=<email>`**: if it ignores it, the page opens as the browser's own account and the person switches there once.
 * The Gemini *app* is not a link: it follows the account signed in inside it.
 */
object GeminiLinks {
    fun isEmail(s: String): Boolean {
        val t = s.trim()
        val at = t.indexOf('@')
        return at > 0 && at == t.lastIndexOf('@') && t.indexOf('.', at) > at + 1 && !t.endsWith('.') && t.none { it.isWhitespace() }
    }

    /** `?authuser=<email>` for a good email, else nothing: the page opens as the browser's own account. */
    private fun authuser(email: String?) = email?.trim()?.takeIf { isEmail(it) }?.let { "?authuser=" + encode(it) } ?: ""

    private fun page(email: String?, path: String) = "https://gemini.google.com/$path" + authuser(email)

    /** Where a custom connector (an MCP address) is added. */
    fun connectors(email: String?) = page(email, "apps")

    /** Where skills are made. */
    fun skills(email: String?) = page(email, "skills")

    /** A new chat, where a skill is used. */
    fun chat(email: String?) = page(email, "app")

    /** Google AI Studio, where the Gemini API key is made. */
    fun studioKeys(email: String?) = "https://aistudio.google.com/api-keys" + authuser(email)

    /** AI Studio's projects page: the key's billing tier, which says whether the free models are billed. */
    fun studioProjects(email: String?) = "https://aistudio.google.com/projects" + authuser(email)

    private const val HEX = "0123456789ABCDEF"

    /** Percent-encodes everything but letters, digits and `-._~`, so an `@` or `+` in an email survives in a query. */
    internal fun encode(s: String): String = buildString {
        for (c in s) {
            if (c.isLetterOrDigit() && c.code < 128 || c in "-._~") append(c)
            else c.toString().encodeToByteArray().forEach { b -> append('%').append(HEX[(b.toInt() shr 4) and 0xF]).append(HEX[b.toInt() and 0xF]) }
        }
    }
}
