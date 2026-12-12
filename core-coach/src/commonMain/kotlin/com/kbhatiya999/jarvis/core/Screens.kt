package com.kbhatiya999.jarvis.core

/**
 * The places of the app a person can ask to be taken to ("open the journal", "show today"), by the name the model passes. Pure: the app maps a name to its own screen (Chat is the
 * app's home, `route` null). [Memory.showScreen] puts a [ScreenRequest] where the app watches.
 */
object Screens {
    const val CHAT = "chat"
    const val NOW = "now"
    const val REVIEW = "review"
    const val JOURNAL = "journal"
    const val SETTINGS = "settings"

    /** 39/1.2 How to use Jarvis, as moments of a day: under Settings. */
    const val HELP = "help"

    /** 31/2.4 The structure (Projects, Areas, Resources, Archive): a tab of the bottom bar, shown as "Structure". */
    const val PARA = "para"

    /** 42/3.1 Nested Day Planner route reached from Now or Morning notification tap (not a bottom-bar/ALL tab). */
    const val DAY_PLAN = "day-plan"

    /** 47/3.1 Item detail / inspector route reached from taps across Now, Review, Structure, or Chat (not a bottom-bar/ALL tab). */
    const val ITEM = "item"

    /** The screens a request may name, in the order the bottom bar shows them (Wake sits between Now and Review and is not a screen). */
    val ALL = listOf(CHAT, NOW, REVIEW, PARA, JOURNAL, SETTINGS, HELP)

    private val WORDS = mapOf(
        "chat" to CHAT, "jarvis" to CHAT, "home" to CHAT, "talk" to CHAT, "conversation" to CHAT,
        "now" to NOW, "today" to NOW,
        "review" to REVIEW, "plan" to REVIEW, "ahead" to REVIEW, "triage" to REVIEW,
        "structure" to PARA, "para" to PARA, "areas" to PARA, "area" to PARA, "projects" to PARA, "project" to PARA, "resources" to PARA, "archive" to PARA,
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
        CHAT -> "the chat"
        NOW -> "Now"
        REVIEW -> "Review"
        PARA -> "Structure"
        JOURNAL -> "the journal"
        SETTINGS -> "Settings"
        HELP -> "Help"
        DAY_PLAN -> "Day plan"
        ITEM -> "Item"
        else -> screen
    }

    /** The app's route for [screen]: null is the chat, the app's home. */
    fun route(screen: String): String? = if (screen == CHAT) null else screen
}

/** A request to show [screen]; [id] is new every time, so asking for the same screen twice is seen twice. */
data class ScreenRequest(val screen: String, val id: Long, val itemId: String? = null)
