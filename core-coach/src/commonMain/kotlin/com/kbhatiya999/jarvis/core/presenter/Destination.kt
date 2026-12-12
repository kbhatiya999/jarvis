package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.Screens

enum class BroadsheetPage { TODAY, TALK }
enum class LandscapeLens { STRUCTURE, REVIEW }

/** The seven groups of Settings (the rest is behind the Advanced fold). Names are the working set; A2.3 may rename them. */
enum class SettingsGroup(val label: String) {
    CONNECTION("Memory and Gemini"), MODELS("Models and keys"), VOICE("Voice and wake"), DAY("Day and coaching"),
    LOOK("Look and persona"), DATA("Data and backup"), HELP("Help and about"),
}

/** Everywhere the person can be. Roots fill the screen; sheets open over a root (or beside it when the window is wide). */
sealed interface Destination {
    val isSheet: Boolean get() = false

    data object Stage : Destination
    data class Broadsheet(val page: BroadsheetPage = BroadsheetPage.TODAY) : Destination
    data class Landscape(val lens: LandscapeLens = LandscapeLens.STRUCTURE) : Destination
    data object Pensieve : Destination
    data object Atlas : Destination
    data class Settings(val group: SettingsGroup? = null) : Destination

    data class ItemSheet(val id: String) : Destination { override val isSheet get() = true }
    data object QueueSheet : Destination { override val isSheet get() = true }
    data object PersonaSheet : Destination { override val isSheet get() = true }

    /** A short text form, to survive process death and to name a place in a log. */
    fun key(): String = when (this) {
        Stage -> "stage"
        is Broadsheet -> "broadsheet:" + page.name.lowercase()
        is Landscape -> "landscape:" + lens.name.lowercase()
        Pensieve -> "pensieve"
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
                "landscape" -> Landscape(LandscapeLens.entries.firstOrNull { it.name.equals(tail, true) } ?: LandscapeLens.STRUCTURE)
                "pensieve" -> Pensieve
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
            Screens.NOW, Screens.DAY_PLAN -> Destination.Broadsheet(BroadsheetPage.TODAY)
            Screens.REVIEW -> Destination.Landscape(LandscapeLens.REVIEW)
            Screens.PARA -> Destination.Landscape(LandscapeLens.STRUCTURE)
            Screens.JOURNAL -> Destination.Pensieve
            Screens.SETTINGS -> Destination.Settings()
            Screens.HELP -> Destination.Settings(SettingsGroup.HELP)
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
