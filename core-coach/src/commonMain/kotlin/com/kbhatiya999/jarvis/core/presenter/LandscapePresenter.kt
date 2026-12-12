package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.ParaTree
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

data class LandscapeState(val tree: ParaTree.Tree? = null, val privateAllowed: Boolean = true, val message: Notice? = null)

sealed interface LandscapeIntent {
    data object Refresh : LandscapeIntent
    data class SetPrivateAllowed(val allowed: Boolean) : LandscapeIntent
    data class OpenItem(val id: String) : LandscapeIntent
    data class MarkReviewed(val areaId: String) : LandscapeIntent
}

/** PARA: Areas, Projects, Resources, Archive, and Mark reviewed on an area. Edits other than that go through the item sheet. */
class LandscapePresenter(
    private val reads: CoachReads,
    private val actions: CoachActions,
    private val scope: CoroutineScope,
    private val go: (Destination) -> Unit = {},
) : Presenter<LandscapeState, LandscapeIntent>(LandscapeState()) {
    override fun onIntent(intent: LandscapeIntent) {
        when (intent) {
            LandscapeIntent.Refresh -> set(current.copy(tree = reads.paraTree(current.privateAllowed)))
            is LandscapeIntent.SetPrivateAllowed -> set(current.copy(privateAllowed = intent.allowed, tree = reads.paraTree(intent.allowed)))
            is LandscapeIntent.OpenItem -> go(Destination.ItemSheet(intent.id))
            is LandscapeIntent.MarkReviewed -> {
                if (current.tree?.area(intent.areaId) == null) { set(current.copy(message = notice("That area is not here."))); return }
                scope.launch {
                    val line = actions.markAreaReviewed(intent.areaId)
                    set(current.copy(message = notice(line), tree = reads.paraTree(current.privateAllowed)))
                }
            }
        }
    }
}
