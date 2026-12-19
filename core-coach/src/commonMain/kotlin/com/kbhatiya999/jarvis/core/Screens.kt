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

    /** 90/4.1 Horizons (purpose down to projects) and the In-Tray of the v2 shell. */
    const val HORIZONS = "horizons"
    const val INTRAY = "intray"

    /** 47/3.1 Item detail / inspector route reached from taps across Calendar, Review, Lists, or Chat (not a bottom-bar/ALL tab). */
    const val ITEM = "item"

    /** The screens a request may name, in the order the shell opens them (Calendar, Lists, Areas, plus Chat, Review, Journal, Settings, Help). */
    val ALL = listOf(CALENDAR, LISTS, AREAS, CHAT, REVIEW, JOURNAL, SETTINGS, HELP, HORIZONS, INTRAY)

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
        "horizons" to HORIZONS, "horizon" to HORIZONS, "goals" to HORIZONS, "vision" to HORIZONS, "purpose" to HORIZONS, "altitude" to HORIZONS,
        "intray" to INTRAY, "tray" to INTRAY, "inbox" to INTRAY,
    )

    private val WEEKDAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")

    /** 90/4.1 Pages inside a screen, by the word a person says: the screen and the page's name as the screen shows it. */
    private val PAGES = mapOf(
        "day" to (CALENDAR to "Day"), "week" to (CALENDAR to "Week"), "weekly" to (CALENDAR to "Week"),
        "month" to (CALENDAR to "Month"), "monthly" to (CALENDAR to "Month"),
        "needs" to (CALENDAR to NEEDS_YOU), "need" to (CALENDAR to NEEDS_YOU), "overdue" to (CALENDAR to NEEDS_YOU), "missed" to (CALENDAR to NEEDS_YOU),
        "next" to (LISTS to "Next"), "actions" to (LISTS to "Next"), "waiting" to (LISTS to "Waiting"),
        "checklists" to (LISTS to "Checklists"), "checklist" to (LISTS to "Checklists"),
        "projects" to (AREAS to "Projects"), "project" to (AREAS to "Projects"), "resources" to (AREAS to "Resources"), "archive" to (AREAS to "Archive"),
    ) + WEEKDAYS.mapIndexed { i, d -> d to (CALENDAR to "Day:${i + 1}") }

    /** 90/4.1 Calendar's spotlight on what needs the owner (no longer a page of its own, but asked for like one). */
    const val NEEDS_YOU = "Needs you"

    /** 90/4.1 The screen and page a name means ("show my week" gives Calendar, Week; "Thursday" gives Calendar, `Day:4`), or null when it names no page. */
    fun page(name: String): Pair<String, String>? {
        val words = name.trim().lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() && it !in NOISE }
        return words.firstNotNullOfOrNull { PAGES[it] }
    }

    /** 90/4.1 How a page is said in a reply: its name, or the weekday for `Day:n`. */
    fun pageLabel(page: String): String = page.removePrefix("Day:").toIntOrNull()?.let { WEEKDAYS.getOrNull(it - 1)?.replaceFirstChar(Char::uppercase) } ?: page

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
        HORIZONS -> "Horizons"
        INTRAY -> "the In-Tray"
        DAY_PLAN -> "Day plan"
        ITEM -> "Item"
        else -> screen
    }

    /** The app's route for [screen]: passes `"chat"` through so voice requests open the Chat page instead of no-oping on `null`. */
    fun route(screen: String): String? = screen
}

/** A request to show [screen]; [id] is new every time, so asking for the same screen twice is seen twice. */
/** 90/4.1 [page]: a page inside the screen by its shown name ("Week", "Waiting", `Day:4`), or null for the screen as it is. */
data class ScreenRequest(val screen: String, val id: Long, val itemId: String? = null, val page: String? = null)
