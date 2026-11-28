package com.kbhatiya999.jarvis.core.memory

/** The platform's half of a hand-off: the clipboard and opening the Gemini app. Android sets one; iOS does not (iOS is on hold). */
interface HandOffHost {
    /**
     * Puts [prompt] on the clipboard and opens the Gemini app. With [interactive] false (a spoken request, a notification reply) the app is
     * not in front, so it offers an "Open Gemini" notification instead. Returns one line to tell the user.
     */
    fun handOff(prompt: String, interactive: Boolean): String
}

/**
 * The prompt a hand-off copies (docs/v3/02-jarvis-skill.md section 6): the request, and a time anchor. No data, no secrets. It starts with `@jarvis`
 * because that is how the Gemini app picks a skill; the request itself is in the person's own words. What the phone already saved for this request
 * is listed, so Gemini does not write it again.
 */
object HandOff {
    fun prompt(request: String, nowLocal: String, source: Source, why: String, saved: List<String> = emptyList(), captured: String? = null): String =
        "@jarvis ${withoutName(request)}\n(context: now=$nowLocal, source=${source.name.lowercase()}" +
            (if (captured == null) "" else ", captured=$captured") + ", why handed off: $why" +
            (if (saved.isEmpty()) "" else ", already saved on the phone: ${saved.joinToString("; ")}") + ")"

    /** The request without a leading "@jarvis" or "jarvis": the prompt adds the tag itself ("jarvis brief" gives "@jarvis brief"). */
    private fun withoutName(request: String): String {
        val t = request.trim().removePrefix("@jarvis").trim()
        return if (t.startsWith("jarvis ", ignoreCase = true)) t.substring(7).trim() else t
    }

    /** The user's request inside a prompt made by [prompt] (the card only keeps the prompt). */
    fun requestOf(prompt: String): String = prompt.substringBeforeLast("\n(context:").trim().removePrefix("@jarvis").trim()

    /** Why it was handed off, from the context line of a prompt made by [prompt], or null. */
    fun whyOf(prompt: String): String? = Regex("why handed off: (.*?)(, already saved on the phone: .*)?\\)\\s*$", RegexOption.DOT_MATCHES_ALL).find(prompt)?.groupValues?.get(1)?.trim()

    /** What to tell the user after the prompt is copied. */
    const val INSTRUCTION = "Copied. In the Gemini app, start a Task chat (not Chat), paste, and send."
}
