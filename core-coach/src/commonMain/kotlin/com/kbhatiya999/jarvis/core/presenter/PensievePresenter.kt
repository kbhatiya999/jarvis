package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.LivingDay
import com.kbhatiya999.jarvis.core.memory.ParaTree
import com.kbhatiya999.jarvis.core.memory.WeeklyReviewPack

data class PensieveState(
    val section: PensieveSection = PensieveSection.TRIAGE,
    /** Triage: things the structure flags (no home, a badge with no room). */
    val triage: List<ParaTree.Flagged> = emptyList(),
    val waiting: List<ParaTree.Waiting> = emptyList(),
    val plan: LivingDay.Plan? = null,
    /** Someday has no reader yet: always empty until the horizon "someday" is read from the copy. */
    val someday: List<ParaTree.Row> = emptyList(),
    val weeklySteps: List<WeeklyReviewPack.Step> = emptyList(),
    /** The three-stage weekly review: 0 = get clear, 1 = get current, 2 = get creative. */
    val weeklyStage: Int = 0,
) {
    val weeklyStageCount: Int get() = WEEKLY_STAGES
    companion object { const val WEEKLY_STAGES = 3 }
}

sealed interface PensieveIntent {
    data object Refresh : PensieveIntent
    data class ShowSection(val section: PensieveSection) : PensieveIntent
    data object NextStage : PensieveIntent
    data object PreviousStage : PensieveIntent
    data class OpenItem(val id: String) : PensieveIntent
}

/** Review and triage: what to sort, what waits, the calendar, someday, and the weekly review in three stages. Read-only. */
class PensievePresenter(private val reads: CoachReads, private val go: (Destination) -> Unit = {}) : Presenter<PensieveState, PensieveIntent>(PensieveState()) {
    override fun onIntent(intent: PensieveIntent) {
        when (intent) {
            PensieveIntent.Refresh -> {
                val tree = reads.paraTree(true)
                set(current.copy(triage = tree.flagged, waiting = tree.waiting, plan = reads.dayPlan(), weeklySteps = reads.weeklyReviewSteps()))
            }
            is PensieveIntent.ShowSection -> set(current.copy(section = intent.section))
            PensieveIntent.NextStage -> set(current.copy(weeklyStage = (current.weeklyStage + 1).coerceAtMost(PensieveState.WEEKLY_STAGES - 1)))
            PensieveIntent.PreviousStage -> set(current.copy(weeklyStage = (current.weeklyStage - 1).coerceAtLeast(0)))
            is PensieveIntent.OpenItem -> go(Destination.ItemSheet(intent.id))
        }
    }
}
