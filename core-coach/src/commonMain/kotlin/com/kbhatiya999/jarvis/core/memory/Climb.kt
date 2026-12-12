package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 30/4.2 Ignored does not mean dropped. An item of urgency 2 or more (a hard deadline in its lead time or due within a day) that was raised and not answered climbs, by code, one step at a time:
 *
 * 1. [Rung.NEXT_SLOT]: after the first ignored raise the item waits out its cooldown ([Ledger.cooldownMs]) and is raised again at the next waking slot, by the best channel the person's state allows;
 * 2. [Rung.QUIET_NOTE]: after the second it is a quiet notification, never a voice;
 * 3. [Rung.CARD]: after the third it stops interrupting and is a card at the top of Today ([cards]), until it is answered or the person says "later" ([LATER_MS]).
 *
 * Every step but the card goes through the gate, so the climb stays inside the day's budget. Below urgency 2 an item raised once without an answer goes to the digest ([Rung.DIGEST]). A hard deadline that has
 * passed with no answer is asked about once, in the next morning brief ([passed]). Pure: the rung is the ledger's strike count and the urgency, nothing else.
 */
object Climb {
    /** The lowest urgency that climbs. */
    const val FROM_URGENCY = 2

    /** How long "later" hides a card: the deadline still stands, so it comes back. */
    const val LATER_MS = 12 * 3_600_000L

    /** A card shows at most this many items. */
    const val MAX_CARDS = 3

    enum class Rung { FRESH, NEXT_SLOT, QUIET_NOTE, CARD, DIGEST }

    /** Where an item stands, from the unanswered raises in a row ([Ledger.strikes]) and its urgency. */
    fun rung(strikes: Int, urgency: Int): Rung = when {
        strikes <= 0 -> Rung.FRESH
        urgency < FROM_URGENCY -> Rung.DIGEST
        strikes == 1 -> Rung.NEXT_SLOT
        strikes == 2 -> Rung.QUIET_NOTE
        else -> Rung.CARD
    }

    /** An item that needs the person, for the card at the top of Today. [strikes] is how many raises went unanswered; [lapsed] is a hard deadline whose step lapsed ([PlanReducer]). */
    data class Card(val id: String, val title: String, val dueMs: Long?, val urgency: Int, val strikes: Int, val lapsed: Boolean = false) {
        fun line(describe: (Long) -> String): String = listOfNotNull(
            dueMs?.let { "due ${describe(it)}" },
            if (strikes > 0) "raised $strikes time${if (strikes == 1) "" else "s"} with no answer" else if (lapsed) "its step has passed" else null,
        ).joinToString(" · ")
    }

    /**
     * The cards of Today: the items raised [rung][Rung.CARD] times with no answer, and the hard deadlines whose step lapsed ([lapsedHard], from [PlanReducer]) and are still open in [ws]; minus the ones the person
     * put off ([later]: item to the time it comes back) and the ones the working set no longer lists as a deadline when it is known. Most urgent first, at most [MAX_CARDS].
     */
    fun cards(ledger: Ledger, ws: WorkingSet?, now: Long, later: Map<String, Long> = emptyMap(), lapsedHard: Set<String> = emptySet()): List<Card> {
        val deadlines = ws?.deadlines.orEmpty().associateBy { it.id }
        val fromLedger = ledger.rows.filter { it.origin.strikes && it.origin != SpeakPolicy.Origin.ACTED && it.origin != SpeakPolicy.Origin.READINESS && it.origin != SpeakPolicy.Origin.SENTINEL && it.urgency >= FROM_URGENCY }.map { it.item }.distinct()
            .filter { rung(ledger.strikes(it), 2) == Rung.CARD }
            .map { id ->
                val last = ledger.rows.filter { it.item == id && it.title.isNotBlank() }.maxByOrNull { it.at }
                val d = deadlines[id]
                Card(id, d?.title ?: last?.title ?: id, d?.dueMs ?: last?.dueMs, maxOf(last?.urgency ?: 0, d?.urgency(now) ?: 0), ledger.strikes(id))
            }
        val fromLapse = lapsedHard.filter { id -> fromLedger.none { it.id == id } && deadlines[id] != null }.map { id ->
            val d = deadlines.getValue(id)
            Card(id, d.title, d.dueMs, d.urgency(now), ledger.strikes(id), lapsed = true)
        }
        return (fromLedger + fromLapse).filter { later[it.id]?.let { until -> until <= now } ?: true }
            .sortedWith(compareByDescending<Card> { it.urgency }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title })
            .take(MAX_CARDS)
    }

    /**
     * The hard deadlines that passed with no answer and were not asked about yet: the one question of the next morning brief. A deadline is passed when it is hard and its time is behind [now] (within the read's own
     * window); it is answered when the ledger has an answer to it after its time; [asked] are the ones a brief already asked about.
     */
    fun passed(ws: WorkingSet?, ledger: Ledger, now: Long, asked: Set<String>): List<WorkingSet.Deadline> =
        ws?.deadlines.orEmpty().filter { d ->
            val due = d.dueMs
            d.hard && due != null && due < now && d.id !in asked && !ledger.answeredSince(d.id, due) &&
                // 40/6.3 the sentinel already asked about it in its own words
                ledger.rows.none { it.item == d.id && it.origin == SpeakPolicy.Origin.SENTINEL && it.at >= due }
        }.sortedBy { it.dueMs }
}
