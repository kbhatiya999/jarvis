package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 126/1.1 Today's Climb cards and Stuck cards extracted from [Memory] (`CardsOps.kt`).
 * Takes explicit callbacks instead of the whole [Memory] object.
 * Behaviour matches the original extension functions.
 */
internal class TodayCardsUseCase(
    private val workingSet: () -> WorkingSet?,
    private val ledger: () -> Ledger,
    private val climbLater: (now: Long) -> Map<String, Long>,
    private val stuckKept: (now: Long) -> Map<String, Long>,
    private val setStuckKept: (id: String, until: Long, now: Long) -> Unit,
    private val lapsedHard: () -> Set<String>,
    private val now: () -> Long,
    private val tickItem: suspend (Candidate) -> String,
) {
    /** 30/4.2 The items that need the person, for the cards at the top of Today: raised three times with no answer, or a hard deadline whose step lapsed; not the ones put off with "later". */
    fun todayCards(): List<Climb.Card> = workingSet().let { ws ->
        // 31/1.2 a stuck item is shown once, as a Stuck card, not here as well
        val at = now()
        val l = ledger()
        val stuck = Stuck.ids(ws, l, at)
        Climb.cards(l, ws, at, climbLater(at), lapsedHard()).filterNot { it.id in stuck }
    }

    /** 31/1.2 The stuck deadlines to show on Today now: a deadline that passed for a week, or was raised three times with no real answer, and was not kept. */
    fun stuckCards(): List<Stuck.Card> {
        val at = now()
        return Stuck.cards(workingSet(), ledger(), stuckKept(at), at)
    }

    /**
     * 31/1.2 An exit of the Stuck card. Done is the usual tick (a `done` change Gemini's script applies); Keep silences the card for [Stuck.KEEP_MS] and writes nothing. 40/2.1 Move, Only a reminder and Drop are
     * no longer buttons: the phone does not choose a date or an end, the person says it ([Suggest.stuckPhrases]) and the Gemini Jarvis skill decides at Hand over. Returns what to tell the person.
     */
    suspend fun stuckExit(card: Stuck.Card, exit: Stuck.Exit): String = when (exit) {
        Stuck.Exit.DONE -> tickItem(Candidate(card.id, "deadline", card.title, card.dueMs, "normal"))
        Stuck.Exit.KEEP -> {
            val at = now()
            setStuckKept(card.id, at + Stuck.KEEP_MS, at)
            "Kept. I will not bring “${card.title}” up here for ${Stuck.KEEP_MS / 86_400_000L} days."
        }
    }
}
