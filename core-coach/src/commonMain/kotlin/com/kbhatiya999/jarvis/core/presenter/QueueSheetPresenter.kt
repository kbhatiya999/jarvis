package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.QueueView

data class QueueSheetState(
    val view: QueueView.View? = null,
    val message: Notice? = null,
)

/**
 * 76/4.4 The queue sheet only shows what waits and lets the person Process, Drop or Undo an entry, or open Gemini and Memory.
 * Process is the one tap to the place that hands over ([GeminiMemoryPresenter]); nothing here talks to Gemini (`HandOffOnlyInGeminiTabGuardTest`).
 */
sealed interface QueueIntent {
    data object Refresh : QueueIntent
    data object Process : QueueIntent
    data object OpenGeminiMemory : QueueIntent
    data class Drop(val id: String) : QueueIntent
    data class Undo(val id: String) : QueueIntent
    data object Close : QueueIntent
}

class QueueSheetPresenter(
    private val reads: CoachReads,
    private val actions: CoachActions,
    private val openGeminiMemory: () -> Unit = {},
    private val close: () -> Unit = {},
) : Presenter<QueueSheetState, QueueIntent>(QueueSheetState()) {
    override fun onIntent(intent: QueueIntent) {
        when (intent) {
            QueueIntent.Refresh -> set(current.copy(view = reads.queueView()))
            QueueIntent.Close -> close()
            QueueIntent.OpenGeminiMemory -> openGeminiMemory()
            QueueIntent.Process -> {
                if (current.view?.any == false) { set(current.copy(message = notice("Nothing is queued for Gemini."))); return }
                openGeminiMemory()
            }
            is QueueIntent.Drop -> { actions.dropQueued(intent.id); set(current.copy(view = reads.queueView())) }
            is QueueIntent.Undo -> { actions.undoQueued(intent.id); set(current.copy(view = reads.queueView())) }
        }
    }
}
