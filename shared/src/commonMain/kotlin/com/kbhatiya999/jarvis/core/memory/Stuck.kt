package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 31/1.2 The Stuck card: the exits a deadline that keeps coming back never had. A hard deadline is stuck when it has passed for [ContractCheck.STUCK_PASSED_DAYS] days, or when it was raised
 * [ContractCheck.STUCK_RAISES] times in that many days and ignored or snoozed each time, and it is not critical (criticality at most [ContractCheck.STUCK_MAX_CRITICALITY]). The memory health check
 * ([ContractCheck.STUCK_HARD]) uses the same words, so the card and the count agree.
 *
 * A stuck item leaves the "Needs you" cards ([Climb.cards] is filtered by [ids] in `Memory.todayCards`) and is shown once, here, with five exits ([Exit]). The climb of 30/4.2 is unchanged for a
 * deadline that is still fresh. Pure: the facts are the working set's deadlines and its 14-day history, the ledger and the clock.
 */
object Stuck {
    /** "Keep" silences the card for this long; the deadline still stands and the count still sees it. */
    const val KEEP_MS = 7 * 86_400_000L
    private const val DAY_MS = 86_400_000L

    /** At most this many Stuck cards at a time (the most urgent first); the rest wait. */
    const val MAX_CARDS = 3

    /** What the person can do with a stuck item. [needsDate] exits ask for a date first. */
    enum class Exit(val label: String, val needsDate: Boolean = false) {
        DONE("Done"), MOVE("Move to a date", needsDate = true), ONLY_REMINDER("Only a reminder"), DROP("Drop"), KEEP("Keep");

        /** The request the exit sends to Gemini, or null for the two that do not ask in words ([DONE] is a tick, [KEEP] is local). */
        val op: ReorgRequest.Op? get() = when (this) { MOVE -> ReorgRequest.Op.MOVE_DATE; ONLY_REMINDER -> ReorgRequest.Op.ONLY_REMINDER; DROP -> ReorgRequest.Op.DROP; else -> null }
    }

    enum class Why { PASSED_LONG, RAISED_OFTEN }

    data class Card(val id: String, val title: String, val dueMs: Long?, val urgency: Int, val why: Why, val raises: Int, val daysPassed: Int) {
        /** "due Sat 28 Nov, 4 days ago · raised 4 times with no real answer". */
        fun line(describe: (Long) -> String): String = listOfNotNull(
            dueMs?.let { "was due ${describe(it)}" + if (daysPassed > 0) ", $daysPassed day${if (daysPassed == 1) "" else "s"} ago" else "" },
            if (raises > 0) "raised $raises time${if (raises == 1) "" else "s"} with no real answer" else null,
        ).joinToString(" · ")
    }

    /** How often the item was raised and ignored or snoozed in the last [ContractCheck.STUCK_PASSED_DAYS] days: the larger of the graph's history and the phone's ledger. */
    fun raises(ws: WorkingSet?, ledger: Ledger, id: String, now: Long): Int {
        val since = now - ContractCheck.STUCK_PASSED_DAYS * DAY_MS
        val fromGraph = ws?.history.orEmpty().count { it.aboutId == id && it.outcome in IGNORED && (it.atMs ?: 0L) >= since }
        return maxOf(fromGraph, ledger.ignoredSince(id, since))
    }

    private val IGNORED = setOf("ignored", "snoozed")

    /** Why a deadline is stuck, or null when it is not (not hard, not passed, critical, or neither rule holds). */
    fun why(d: WorkingSet.Deadline, raises: Int, now: Long): Why? {
        val due = d.dueMs ?: return null
        if (!d.hard || due >= now || d.criticality > ContractCheck.STUCK_MAX_CRITICALITY) return null
        return when {
            now - due >= ContractCheck.STUCK_PASSED_DAYS * DAY_MS -> Why.PASSED_LONG
            raises >= ContractCheck.STUCK_RAISES -> Why.RAISED_OFTEN
            else -> null
        }
    }

    /** Every stuck item of the working set, kept or not, most urgent first: the ids [Climb.cards] must leave out. */
    fun all(ws: WorkingSet?, ledger: Ledger, now: Long): List<Card> =
        ws?.deadlines.orEmpty().mapNotNull { d ->
            val r = raises(ws, ledger, d.id, now)
            val w = why(d, r, now) ?: return@mapNotNull null
            Card(d.id, d.title, d.dueMs, d.urgency(now), w, r, d.dueMs?.let { ((now - it) / DAY_MS).toInt() } ?: 0)
        }.sortedWith(compareByDescending<Card> { it.urgency }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title })

    fun ids(ws: WorkingSet?, ledger: Ledger, now: Long): Set<String> = all(ws, ledger, now).map { it.id }.toSet()

    /** The cards to show: stuck items not silenced by "Keep" ([kept]: item to the time the silence ends), at most [MAX_CARDS]. */
    fun cards(ws: WorkingSet?, ledger: Ledger, kept: Map<String, Long>, now: Long): List<Card> =
        all(ws, ledger, now).filter { kept[it.id]?.let { until -> until <= now } ?: true }.take(MAX_CARDS)

    /** The request an [exit] sends for [card] (a [ReorgRequest.Preview]); [atMs] is the date for [Exit.MOVE]. Null for [Exit.DONE] and [Exit.KEEP]. */
    fun request(card: Card, exit: Exit, atMs: Long?, describe: (Long) -> String): ReorgRequest.Preview? {
        val op = exit.op ?: return null
        return ReorgRequest.preview(op, ReorgRequest.Target(card.id, card.title, "item"), emptyList(), ReorgRequest.Arg(atMs = atMs), describe)
    }
}
