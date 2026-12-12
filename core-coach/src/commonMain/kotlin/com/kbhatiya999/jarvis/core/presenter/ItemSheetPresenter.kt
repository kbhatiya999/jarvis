package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.ItemDetail

data class ItemSheetState(val id: String? = null, val detail: ItemDetail? = null, val missing: Boolean = false)

sealed interface ItemSheetIntent {
    data class Load(val id: String) : ItemSheetIntent
    data object Refresh : ItemSheetIntent
    data object OpenHome : ItemSheetIntent
    data object Close : ItemSheetIntent
}

/** One item, as the inspector shows it. An id that no longer exists shows as [ItemSheetState.missing], never as a crash. */
class ItemSheetPresenter(private val reads: CoachReads, private val go: (Destination) -> Unit = {}, private val close: () -> Unit = {}) :
    Presenter<ItemSheetState, ItemSheetIntent>(ItemSheetState()) {
    override fun onIntent(intent: ItemSheetIntent) {
        when (intent) {
            is ItemSheetIntent.Load -> load(intent.id)
            ItemSheetIntent.Refresh -> current.id?.let { load(it) }
            ItemSheetIntent.OpenHome -> current.detail?.homeId?.let { go(Destination.ItemSheet(it)) }
            ItemSheetIntent.Close -> { set(ItemSheetState()); close() }
        }
    }

    private fun load(id: String) {
        val d = reads.itemDetail(id)
        set(ItemSheetState(id = id, detail = d, missing = d == null))
    }
}
