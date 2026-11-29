package com.kbhatiya999.jarvis.core

/**
 * What a Google Home routine's notification must say to wake Jarvis. The routine starts when you say "Hey Google, hey Jarvis" (the phrase is [PHRASE]) and its action posts a notification
 * with the same words; the phone sees it and wakes Jarvis. A routine made earlier with "Jarvis wake up" keeps working. Only notifications from Google's apps are ever looked at (the
 * listener checks that); this only says whether the words match.
 */
object RoutineTrigger {
    /** The phrase to give the routine, as its name, its Hey Google starter and its notification text. */
    const val PHRASE = "Hey Jarvis"

    private val HEY = Regex("""\bhey[\s,.!]+jarvis\b""")
    private val WAKE = Regex("""\bwake\s*up\b""")

    /** "Hey Jarvis", "hey, Jarvis!", and the earlier "Jarvis wake up", "Wake up, Jarvis"... */
    fun matches(text: String): Boolean {
        val t = text.lowercase()
        return HEY.containsMatchIn(t) || ("jarvis" in t && WAKE.containsMatchIn(t))
    }
}
