package com.kbhatiya999.jarvis.core.presenter

data class WorldState(
    val root: Destination = Destination.Stage,
    val sheet: Destination? = null,
    val wide: Boolean = false,
    val history: List<Destination> = emptyList(),
    val restored: Boolean = false,
) {
    val placement: SpatialResolver.SheetPlacement get() = SpatialResolver.placement(sheet, wide)

    /** Written to the saved-state bundle; [WorldPresenter] reads it back after the process died or the window changed. */
    fun snapshot(): String = "root=${root.key()};sheet=${sheet?.key().orEmpty()};wide=${if (wide) 1 else 0}"
}

sealed interface WorldIntent {
    data class Go(val to: Destination) : WorldIntent
    /** A screen by the name the voice or an old link uses ("journal", "item" with an id). */
    data class OpenScreen(val name: String, val itemId: String? = null) : WorldIntent
    data object CloseSheet : WorldIntent
    data object Back : WorldIntent
    /** The window changed: the fold opened (wide) or closed. The place and the sheet stay. */
    data class WindowChanged(val wide: Boolean) : WorldIntent
    data class Restore(val snapshot: String?) : WorldIntent
}

/** The root router: where the person is, which sheet is open, and what Back does. Holds no data of its own. */
class WorldPresenter(initial: WorldState = WorldState()) : Presenter<WorldState, WorldIntent>(initial) {
    override fun onIntent(intent: WorldIntent) {
        when (intent) {
            is WorldIntent.Go -> go(intent.to)
            is WorldIntent.OpenScreen -> SpatialResolver.fromScreen(intent.name, intent.itemId)?.let { go(it) }
            WorldIntent.CloseSheet -> set(current.copy(sheet = null))
            WorldIntent.Back -> back()
            is WorldIntent.WindowChanged -> set(current.copy(wide = intent.wide))
            is WorldIntent.Restore -> restore(intent.snapshot)
        }
    }

    private fun go(to: Destination) {
        if (to.isSheet) { set(current.copy(sheet = to)); return }
        if (to == current.root && current.sheet == null) return
        val trail = if (to == current.root) current.history else (current.history + current.root).takeLast(MAX_TRAIL)
        set(current.copy(root = to, sheet = null, history = trail))
    }

    private fun back() {
        when {
            current.sheet != null -> set(current.copy(sheet = null))
            current.history.isNotEmpty() -> set(current.copy(root = current.history.last(), history = current.history.dropLast(1)))
            current.root != Destination.Stage -> set(current.copy(root = Destination.Stage))
        }
    }

    private fun restore(snapshot: String?) {
        val parts = snapshot.orEmpty().split(';').mapNotNull { it.split('=', limit = 2).takeIf { p -> p.size == 2 }?.let { p -> p[0] to p[1] } }.toMap()
        val root = Destination.parse(parts["root"])?.takeIf { !it.isSheet } ?: return
        val sheet = Destination.parse(parts["sheet"])?.takeIf { it.isSheet }
        set(current.copy(root = root, sheet = sheet, wide = parts["wide"] == "1", history = emptyList(), restored = true))
    }

    companion object { const val MAX_TRAIL = 8 }
}
