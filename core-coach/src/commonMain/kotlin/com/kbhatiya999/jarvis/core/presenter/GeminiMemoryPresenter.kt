package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.QueueView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

data class GeminiMemoryState(
    val view: QueueView.View? = null,
    val handingOver: Boolean = false,
    val message: Notice? = null,
)

/** 76/4.4 The one place that hands the queue to Gemini: the Gemini and Memory group of Settings. */
sealed interface GeminiMemoryIntent {
    data object Refresh : GeminiMemoryIntent
    data object HandOver : GeminiMemoryIntent
}

class GeminiMemoryPresenter(
    private val reads: CoachReads,
    private val actions: CoachActions,
    private val scope: CoroutineScope,
) : Presenter<GeminiMemoryState, GeminiMemoryIntent>(GeminiMemoryState()) {
    override fun onIntent(intent: GeminiMemoryIntent) {
        when (intent) {
            GeminiMemoryIntent.Refresh -> set(current.copy(view = reads.queueView()))
            GeminiMemoryIntent.HandOver -> {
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
