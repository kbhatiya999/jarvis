package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.GtdContext
import com.kbhatiya999.jarvis.core.memory.LivingDay
import com.kbhatiya999.jarvis.core.memory.NowPicker

data class BroadsheetState(
    val page: BroadsheetPage = BroadsheetPage.TODAY,
    val gtd: GtdContext = GtdContext.ALL,
    /** The Today page's three blocks (anchors, the action, what is left) come from this; null before the first refresh. */
    val today: NowPicker.State? = null,
    val plan: LivingDay.Plan? = null,
    val message: Notice? = null,
)

sealed interface BroadsheetIntent {
    data class ShowPage(val page: BroadsheetPage) : BroadsheetIntent
    data class SetFilter(val gtd: GtdContext) : BroadsheetIntent
    data object Refresh : BroadsheetIntent
    data class Block(val id: String, val title: String, val blocker: String) : BroadsheetIntent
    data class OpenItem(val id: String) : BroadsheetIntent
}

/** The two pages of the home sheet: Today (what to do now, from [NowPicker]) and Talk (the conversation, which the shell hosts). */
class BroadsheetPresenter(
    private val reads: CoachReads,
    private val actions: CoachActions,
    private val go: (Destination) -> Unit = {},
) : Presenter<BroadsheetState, BroadsheetIntent>(BroadsheetState()) {
    override fun onIntent(intent: BroadsheetIntent) {
        when (intent) {
            is BroadsheetIntent.ShowPage -> set(current.copy(page = intent.page))
            is BroadsheetIntent.SetFilter -> { set(current.copy(gtd = intent.gtd)); refresh() }
            BroadsheetIntent.Refresh -> refresh()
            is BroadsheetIntent.Block -> {
                if (intent.blocker.isBlank()) { set(current.copy(message = notice("Say what is in the way first."))); return }
                actions.blockItem(intent.id, intent.title, intent.blocker) { line -> set(current.copy(message = notice(line))); refresh() }
            }
            is BroadsheetIntent.OpenItem -> go(Destination.ItemSheet(intent.id))
        }
    }

    private fun refresh() { set(current.copy(today = reads.nowState(current.gtd), plan = reads.dayPlan())) }
}
