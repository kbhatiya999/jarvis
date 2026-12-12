package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.GtdContext
import com.kbhatiya999.jarvis.core.memory.QueueView

data class StageState(
    val personaId: String = "default",
    val personaName: String = "",
    val badge: String? = null,
    val themed: Boolean = false,
    /** The one thing to say on the stage: the first action, or the line that says nothing is left. */
    val headline: String = "",
    val queueLevel: QueueView.AttentionLevel = QueueView.AttentionLevel.HIDDEN,
    val queueCount: Int = 0,
)

sealed interface StageIntent {
    data object Refresh : StageIntent
    data object OpenToday : StageIntent
    data object OpenQueue : StageIntent
    data object OpenPersona : StageIntent
}

/** The home surface: who is on stage and the one thing to look at. Opens other places through [go]; it never reads past what [CoachReads] gives. */
class StagePresenter(private val reads: CoachReads, private val go: (Destination) -> Unit = {}) : Presenter<StageState, StageIntent>(StageState()) {
    override fun onIntent(intent: StageIntent) {
        when (intent) {
            StageIntent.Refresh -> refresh()
            StageIntent.OpenToday -> go(Destination.Broadsheet(BroadsheetPage.TODAY))
            StageIntent.OpenQueue -> go(Destination.QueueSheet)
            StageIntent.OpenPersona -> go(Destination.PersonaSheet)
        }
    }

    private fun refresh() {
        val persona = reads.personas().firstOrNull { it.id == reads.activePersonaId() }
        val now = reads.nowState(GtdContext.ALL)
        val queue = reads.queueView()
        // 76/6.1 the queue turning red is the Urgent cue (once, when it turns)
        if (queue.attentionLevel == QueueView.AttentionLevel.URGENT && current.queueLevel != QueueView.AttentionLevel.URGENT) com.kbhatiya999.jarvis.core.stage.StageEvents.emit(com.kbhatiya999.jarvis.core.stage.CoachStageEvent.Urgent)
        set(
            StageState(
                personaId = persona?.id ?: reads.activePersonaId(),
                personaName = persona?.displayName.orEmpty(),
                badge = persona?.badgeLabel,
                themed = persona?.theme != null,
                headline = now.primary?.title ?: now.clearLine,
                queueLevel = queue.attentionLevel,
                queueCount = queue.count,
            ),
        )
    }
}
