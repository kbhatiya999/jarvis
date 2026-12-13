package com.kbhatiya999.jarvis.core

/**
 * The places of the app a person can ask to be taken to ("open the journal", "show today"), by the name the model passes. Pure: the app maps a name to its own screen (Chat is the
 * app's home, `route` null). [Memory.showScreen] puts a [ScreenRequest] where the app watches.
 */
object Screens {
    const val CALENDAR = "calendar"
    const val LISTS = "lists"
    const val AREAS = "areas"
    const val CHAT = "chat"
    const val NOW = "now"
    const val REVIEW = "review"
    const val JOURNAL = "journal"
    const val SETTINGS = "settings"

    /** 39/1.2 How to use Jarvis, as moments of a day: under Settings. */
    const val HELP = "help"

    /** 31/2.4 The structure (Projects, Areas, Resources, Archive): maps to Areas in the 86/1.1 shell. */
    const val PARA = "para"

    /** 42/3.1 Nested Day Planner route reached from Calendar or Morning notification tap (not a bottom-bar/ALL tab). */
    const val DAY_PLAN = "day-plan"

    /** 47/3.1 Item detail / inspector route reached from taps across Calendar, Review, Lists, or Chat (not a bottom-bar/ALL tab). */
    const val ITEM = "item"

    /** The screens a request may name, in the order the shell opens them (Calendar, Lists, Areas, plus Chat, Review, Journal, Settings, Help). */
    val ALL = listOf(CALENDAR, LISTS, AREAS, CHAT, REVIEW, JOURNAL, SETTINGS, HELP)

    private val WORDS = mapOf(
        "calendar" to CALENDAR, "now" to CALENDAR, "today" to CALENDAR, "schedule" to CALENDAR, "day" to CALENDAR,
        "lists" to LISTS, "list" to LISTS, "explore" to LISTS, "projects" to LISTS, "project" to LISTS, "resources" to LISTS, "archive" to LISTS,
        "areas" to AREAS, "area" to AREAS, "para" to AREAS, "structure" to AREAS,
        "chat" to CHAT, "jarvis" to CHAT, "home" to CHAT, "talk" to CHAT, "conversation" to CHAT,
        "review" to REVIEW, "plan" to REVIEW, "ahead" to REVIEW, "triage" to REVIEW,
        "journal" to JOURNAL, "diary" to JOURNAL,
        "settings" to SETTINGS, "setting" to SETTINGS, "preferences" to SETTINGS,
        "help" to HELP, "guide" to HELP,
        "item" to ITEM, "inspector" to ITEM,
    )

    /** The screen a name means ("the Journal tab" gives `journal`), or null when it is none of ours. */
    fun parse(name: String): String? {
        val words = name.trim().lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() && it !in NOISE }
        return words.firstNotNullOfOrNull { WORDS[it] }
    }

    private val NOISE = setOf("the", "a", "my", "screen", "tab", "page", "open", "show", "go", "to", "me")

    /** How a screen is said in a reply ("the journal"). */
    fun label(screen: String): String = when (screen) {
        CALENDAR -> "Calendar"
        LISTS -> "Lists"
        AREAS -> "Areas"
        CHAT -> "the chat"
        NOW -> "Calendar"
        REVIEW -> "Review"
        PARA -> "Areas"
        JOURNAL -> "the journal"
        SETTINGS -> "Settings"
        HELP -> "Help"
        DAY_PLAN -> "Day plan"
        ITEM -> "Item"
        else -> screen
    }

    /** The app's route for [screen]: passes `"chat"` through so voice requests open the Chat page instead of no-oping on `null`. */
    fun route(screen: String): String? = screen
}

/** A request to show [screen]; [id] is new every time, so asking for the same screen twice is seen twice. */
data class ScreenRequest(val screen: String, val id: Long, val itemId: String? = null)
