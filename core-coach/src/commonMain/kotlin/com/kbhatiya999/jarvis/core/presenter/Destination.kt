package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.Screens

enum class BroadsheetPage { TODAY, TALK }

/** The parts of Pensieve (review and triage): the triage stack, what is waiting, the calendar, someday, and the three-stage weekly review. */
enum class PensieveSection { TRIAGE, WAITING, CALENDAR, SOMEDAY, WEEKLY }

/** The seven groups of Settings, in this order (Round 2 bonus round). The Advanced fold lives inside [HELP_ADVANCED]. */
enum class SettingsGroup(val label: String) {
    GEMINI_MEMORY("Gemini and Memory"), COACHING_VOICE("Coaching and Voice"), MODELS_KEYS("Models and Keys"), PERMISSIONS_PHONE("Permissions and Phone"),
    LOOK_LANGUAGE("Look and Language"), PRIVACY_DATA("Privacy and Data"), HELP_ADVANCED("Help and Advanced");

    companion object {
        /** What sits inside the Advanced fold of [HELP_ADVANCED]. */
        val ADVANCED_ENTRIES = listOf("Usage", "Logs", "Phone copy snapshot", "Run setup again", "Custom model entry")
    }
}

/** Everywhere the person can be. Roots fill the screen; sheets open over a root (or beside it when the window is wide). */
sealed interface Destination {
    val isSheet: Boolean get() = false

    data object Stage : Destination
    data class Broadsheet(val page: BroadsheetPage = BroadsheetPage.TODAY) : Destination
    /** PARA: Areas, Projects, Resources, Archive, and Mark reviewed. */
    data object Landscape : Destination
    /** Review and triage: the triage stack, waiting, calendar, someday, the weekly review. */
    data class Pensieve(val section: PensieveSection = PensieveSection.TRIAGE) : Destination
    /** The journal as a full page, reached from the Atlas (not a side portal). */
    data object Journal : Destination
    data object Atlas : Destination
    data class Settings(val group: SettingsGroup? = null) : Destination

    data class ItemSheet(val id: String) : Destination { override val isSheet get() = true }
    data object QueueSheet : Destination { override val isSheet get() = true }
    data object PersonaSheet : Destination { override val isSheet get() = true }

    /** A short text form, to survive process death and to name a place in a log. */
    fun key(): String = when (this) {
        Stage -> "stage"
        is Broadsheet -> "broadsheet:" + page.name.lowercase()
        Landscape -> "landscape"
        is Pensieve -> "pensieve:" + section.name.lowercase()
        Journal -> "journal"
        Atlas -> "atlas"
        is Settings -> "settings" + (group?.let { ":" + it.name.lowercase() } ?: "")
        is ItemSheet -> "item:$id"
        QueueSheet -> "queue"
        PersonaSheet -> "persona"
    }

    companion object {
        fun parse(key: String?): Destination? {
            val k = key?.trim().orEmpty()
            val head = k.substringBefore(':'); val tail = k.substringAfter(':', "")
            return when (head) {
                "stage" -> Stage
                "broadsheet" -> Broadsheet(BroadsheetPage.entries.firstOrNull { it.name.equals(tail, true) } ?: BroadsheetPage.TODAY)
                "landscape" -> Landscape
                "pensieve" -> Pensieve(PensieveSection.entries.firstOrNull { it.name.equals(tail, true) } ?: PensieveSection.TRIAGE)
                "journal" -> Journal
                "atlas" -> Atlas
                "settings" -> Settings(SettingsGroup.entries.firstOrNull { it.name.equals(tail, true) })
                "item" -> tail.takeIf { it.isNotBlank() }?.let { ItemSheet(it) }
                "queue" -> QueueSheet
                "persona" -> PersonaSheet
                else -> null
            }
        }
    }
}

/** Turns what the old app called a screen (the names [Screens] knows, and a route with an item id) into a [Destination], and lays a root and a sheet out for a narrow or a wide window. */
object SpatialResolver {
    fun fromScreen(name: String, itemId: String? = null): Destination? {
        val screen = Screens.parse(name) ?: return null
        return when (screen) {
            Screens.CHAT -> Destination.Broadsheet(BroadsheetPage.TALK)
            Screens.CALENDAR, Screens.NOW, Screens.DAY_PLAN -> Destination.Broadsheet(BroadsheetPage.TODAY)
            Screens.REVIEW -> Destination.Pensieve()
            Screens.PARA, Screens.AREAS -> Destination.Landscape
            Screens.JOURNAL -> Destination.Journal
            Screens.SETTINGS -> Destination.Settings()
            Screens.HELP -> Destination.Settings(SettingsGroup.HELP_ADVANCED)
            Screens.ITEM -> itemId?.takeIf { it.isNotBlank() }?.let { Destination.ItemSheet(it) }
            else -> null
        }
    }

    enum class SheetPlacement { NONE, OVERLAY, BESIDE }

    /** A sheet goes beside its root on a wide window (the unfolded inner display) and over it on a narrow one. */
    fun placement(sheet: Destination?, wide: Boolean): SheetPlacement = when {
        sheet == null -> SheetPlacement.NONE
        wide -> SheetPlacement.BESIDE
        else -> SheetPlacement.OVERLAY
    }
}
