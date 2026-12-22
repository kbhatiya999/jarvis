package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.QueueView

/** 76/4.1 How wide the window is: one pane under 600 dp (the phone, or the folded outer display), two panes from 600 dp (the unfolded inner display, a tablet). */
enum class WidthClass {
    COMPACT, EXPANDED;

    companion object {
        const val EXPANDED_FROM_DP = 600
        fun of(widthDp: Int): WidthClass = if (widthDp >= EXPANDED_FROM_DP) EXPANDED else COMPACT
    }
}

/** The "N queued" pill in the top bar: its level (neutral, gold, red), its count, and whether Process is one tap away (only when it is red). */
data class QueuePill(val level: QueueView.AttentionLevel, val count: Int, val label: String, val processOneTap: Boolean) {
    val visible: Boolean get() = level != QueueView.AttentionLevel.HIDDEN
}

/** Where the shell is: one root, at most one sheet over (or beside) it, and the roots the person came from. */
data class ShellState(
    val root: Destination = Destination.Broadsheet(BroadsheetPage.TALK),
    val sheet: Destination? = null,
    val back: List<Destination> = emptyList(),
)

sealed interface ShellIntent {
    /** Go to a root or a sheet other than the queue sheet; the queue sheet opens only from the pill ([OpenQueue]). */
    data class Open(val destination: Destination) : ShellIntent
    /** The one way into the queue sheet: a tap on the pill. It never opens itself. */
    data object OpenQueue : ShellIntent
    data object CloseSheet : ShellIntent
    data object Back : ShellIntent
}

/** What to draw for a state and a width: the root, the sheet, and where the sheet goes. */
data class ShellLayout(val width: WidthClass, val root: Destination, val sheet: Destination?, val placement: SpatialResolver.SheetPlacement) {
    /** 1 on a narrow window; 2 on a wide one (the root, and beside it the sheet or an empty detail pane). */
    val panes: Int get() = if (width == WidthClass.EXPANDED) 2 else 1
}

/**
 * 76/4.1 The shell as pure functions: the screens draw [layout] and send [ShellIntent]s through [reduce]; none of them reads a screen name or a width itself.
 * Keeping this in `:core-coach` lets the same rules hold on every platform and be tested without a device.
 */
object UiShellContract {
    private const val BACK_LIMIT = 20

    fun layout(state: ShellState, widthDp: Int): ShellLayout {
        val width = WidthClass.of(widthDp)
        return ShellLayout(width, state.root, state.sheet, SpatialResolver.placement(state.sheet, width == WidthClass.EXPANDED))
    }

    fun reduce(state: ShellState, intent: ShellIntent): ShellState = when (intent) {
        ShellIntent.OpenQueue -> state.copy(sheet = Destination.QueueSheet)
        ShellIntent.CloseSheet -> state.copy(sheet = null)
        ShellIntent.Back -> when {
            state.sheet != null -> state.copy(sheet = null)
            state.back.isNotEmpty() -> state.copy(root = state.back.last(), back = state.back.dropLast(1))
            else -> state
        }
        is ShellIntent.Open -> {
            val d = intent.destination
            when {
                d == Destination.QueueSheet -> state
                d.isSheet -> state.copy(sheet = d)
                d == state.root -> state.copy(sheet = null)
                else -> state.copy(root = d, sheet = null, back = (state.back + state.root).takeLast(BACK_LIMIT))
            }
        }
    }

    private val ROOT_ROUTES = setOf("now", "today", "mind", "review", "plan", "para")

    /** Whether an old-style route name (null is the chat) is one of the four tabs of the shell's navigation; every other route is a page reached from a tab or from Settings. */
    fun isTopLevel(route: String?): Boolean = route == null || route in ROOT_ROUTES

    /** Which navigation tab a route lights up: `chat`, `now`, `review` or `para`. */
    fun navTab(route: String?): String = when (route) {
        "now", "today", "mind" -> "now"
        "review", "plan" -> "review"
        "para" -> "para"
        else -> "chat"
    }

    /** The pill for a queue view; hidden when nothing needs attention. Process is one tap away only when it is red. */
    fun pill(view: QueueView.View): QueuePill {
        val hasAuth = view.authIssues.isNotEmpty()
        val hasReview = view.reviewCount > 0
        val level = if (!view.any && !hasReview && !hasAuth && view.failedWrites == 0 && view.splitNotice == null) QueueView.AttentionLevel.HIDDEN else view.attentionLevel
        val label = when {
            !view.any && !hasReview && hasAuth -> "Sign-in needed: ${view.authIssues.size}"
            view.any && hasReview -> "${view.reviewCount} to review · ${view.count} queued"
            hasReview -> "${view.reviewCount} to review"
            view.any -> "${view.count} queued"
            else -> "Needs a look"
        }
        return QueuePill(level, view.totalCount, label, processOneTap = level == QueueView.AttentionLevel.URGENT && view.any)
    }
}
