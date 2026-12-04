package com.kbhatiya999.jarvis.core

/**
 * What a Google Home routine's notification must say to wake Jarvis. The routine starts when you say "Hey Google, hey Jarvis" (the phrase is [PHRASE]) and its action posts a notification
 * with the same words; the phone sees it and wakes Jarvis. A routine made earlier with "Jarvis wake up" keeps working. Only notifications from Google's apps are ever looked at (the
 * listener checks that); this only says whether the words match.
 */
object RoutineTrigger {
    /** The phrase to give the routine, as its name, its Hey Google starter and its notification text. */
    const val PHRASE = "Hey Jarvis"

    /** The earlier phrase; a routine made with it keeps working. */
    const val LEGACY_PHRASE = "Jarvis wake up"

    /** Google Home, the Google app (Assistant) and Gemini: where a routine's notification comes from. */
    val GOOGLE_APPS = setOf(
        "com.google.android.apps.chromecast.app",
        "com.google.android.googlequicksearchbox",
        "com.google.android.apps.bard",
    )

    /** Only Google's apps are trusted to wake Jarvis: the three above, and any `com.google.*` package. */
    fun isGoogle(packageName: String) = packageName in GOOGLE_APPS || packageName.startsWith("com.google.")

    private val HEY = Regex("""\bhey[\s,.!]+jarvis\b""")
    private val WAKE = Regex("""\bwake\s*up\b""")

    /** "Hey Jarvis", "hey, Jarvis!", and the earlier "Jarvis wake up", "Wake up, Jarvis"... */
    fun matches(text: String): Boolean {
        val t = text.lowercase()
        return HEY.containsMatchIn(t) || ("jarvis" in t && WAKE.containsMatchIn(t))
    }

    /** One sentence for the settings page: exactly what the listener acts on. Built from the constants above, never typed again. */
    fun listensFor() =
        "Jarvis acts on a notification from Google Home, the Google app or Gemini whose text says \"$PHRASE\" (the earlier \"$LEGACY_PHRASE\" also works). It hides that notification and wakes active mode. Any other notification is ignored."

    /** 27/4.3 The Google Home steps shown on the page; each uses [PHRASE], so the words to paste are the words the listener matches. */
    fun homeSteps() = listOf(
        "Open the Google Home app and tap + › Automation.",
        "Name: paste \"$PHRASE\" (only you see it).",
        "Starter › Hey Google (a voice command) › the same words, \"$PHRASE\". The routine then starts when you say \"Hey Google, ${PHRASE.lowercase()}\".",
        "Action › Notify › send it to this phone, with the message \"$PHRASE\". The message is what Jarvis looks for.",
        "Save. In Android Settings › Apps › Home › Notifications, make sure Home may show notifications.",
        "Lock the phone and say \"Hey Google, ${PHRASE.lowercase()}\". The log below shows what reached Jarvis.",
        "If Gemini keeps answering after Jarvis wakes, turn off its follow-up listening (Continued conversation) in Gemini's settings.",
    )
}
