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
}
