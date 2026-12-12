package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.ParaTree

data class LandscapeState(
    val lens: LandscapeLens = LandscapeLens.STRUCTURE,
    val tree: ParaTree.Tree? = null,
    val privateAllowed: Boolean = true,
)

sealed interface LandscapeIntent {
    data class SetLens(val lens: LandscapeLens) : LandscapeIntent
    data object Refresh : LandscapeIntent
    data class SetPrivateAllowed(val allowed: Boolean) : LandscapeIntent
    data class OpenItem(val id: String) : LandscapeIntent
}

/** The structure (Projects, Areas, Resources, Archive) and, under the Review lens, the same rows read for a review. Read-only: edits go through the item sheet. */
class LandscapePresenter(private val reads: CoachReads, private val go: (Destination) -> Unit = {}) : Presenter<LandscapeState, LandscapeIntent>(LandscapeState()) {
    override fun onIntent(intent: LandscapeIntent) {
        when (intent) {
            is LandscapeIntent.SetLens -> set(current.copy(lens = intent.lens))
            LandscapeIntent.Refresh -> set(current.copy(tree = reads.paraTree(current.privateAllowed)))
            is LandscapeIntent.SetPrivateAllowed -> set(current.copy(privateAllowed = intent.allowed, tree = reads.paraTree(intent.allowed)))
            is LandscapeIntent.OpenItem -> go(Destination.ItemSheet(intent.id))
        }
    }
}
