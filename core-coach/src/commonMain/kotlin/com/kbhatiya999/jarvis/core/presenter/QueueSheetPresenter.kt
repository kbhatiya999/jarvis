package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.QueueView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

data class QueueSheetState(
    val view: QueueView.View? = null,
    val handingOver: Boolean = false,
    val message: Notice? = null,
)

/** The queue sheet's only way out to Gemini is [HandOver]; nothing else here talks to another app. */
sealed interface QueueIntent {
    data object Refresh : QueueIntent
    data object HandOver : QueueIntent
    data object Close : QueueIntent
}

class QueueSheetPresenter(
    private val reads: CoachReads,
    private val actions: CoachActions,
    private val scope: CoroutineScope,
    private val close: () -> Unit = {},
) : Presenter<QueueSheetState, QueueIntent>(QueueSheetState()) {
    override fun onIntent(intent: QueueIntent) {
        when (intent) {
            QueueIntent.Refresh -> set(current.copy(view = reads.queueView()))
            QueueIntent.Close -> close()
            QueueIntent.HandOver -> {
                if (current.handingOver) return
                if (current.view?.any == false) { set(current.copy(message = notice("Nothing is queued for Gemini."))); return }
                set(current.copy(handingOver = true))
                scope.launch {
                    val line = try { actions.handOverBacklog() } catch (e: Exception) { "Could not hand over: ${e.message ?: "unknown"}" }
                    set(current.copy(handingOver = false, message = notice(line), view = reads.queueView()))
                }
            }
        }
    }
}
