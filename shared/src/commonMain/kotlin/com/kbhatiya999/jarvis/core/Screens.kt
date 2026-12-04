package com.kbhatiya999.jarvis.core

/**
 * The places of the app a person can ask to be taken to ("open the journal", "show today"), by the name the model passes. Pure: the app maps a name to its own screen (Chat is the
 * app's home, `route` null). [Memory.showScreen] puts a [ScreenRequest] where the app watches.
 */
object Screens {
    const val CHAT = "chat"
    const val TODAY = "today"
    const val JOURNAL = "journal"
    const val SETTINGS = "settings"

    /** 31/2.4 The structure (Projects, Areas, Resources, Archive): a tab of the bottom bar beside Today, shown as "Structure". */
    const val PARA = "para"

    /** The screens a request may name, in the order the bottom bar shows them (Wake sits between Today and Journal and is not a screen). */
    val ALL = listOf(CHAT, TODAY, PARA, JOURNAL, SETTINGS)

    private val WORDS = mapOf(
        "chat" to CHAT, "jarvis" to CHAT, "home" to CHAT, "talk" to CHAT, "conversation" to CHAT,
        "today" to TODAY, "plan" to TODAY,
        "structure" to PARA, "para" to PARA, "areas" to PARA, "area" to PARA, "projects" to PARA, "project" to PARA, "resources" to PARA, "archive" to PARA,
        "journal" to JOURNAL, "diary" to JOURNAL,
        "settings" to SETTINGS, "setting" to SETTINGS, "preferences" to SETTINGS,
    )

    /** The screen a name means ("the Journal tab" gives `journal`), or null when it is none of ours. */
    fun parse(name: String): String? {
        val words = name.trim().lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() && it !in NOISE }
        return words.firstNotNullOfOrNull { WORDS[it] }
    }

    private val NOISE = setOf("the", "a", "my", "screen", "tab", "page", "open", "show", "go", "to", "me")

    /** How a screen is said in a reply ("the journal"). */
    fun label(screen: String): String = when (screen) {
        CHAT -> "the chat"
        TODAY -> "Today"
        PARA -> "Structure"
        JOURNAL -> "the journal"
        SETTINGS -> "Settings"
        else -> screen
    }

    /** The app's route for [screen]: null is the chat, the app's home. */
    fun route(screen: String): String? = if (screen == CHAT) null else screen
}

/** A request to show [screen]; [id] is new every time, so asking for the same screen twice is seen twice. */
data class ScreenRequest(val screen: String, val id: Long)
