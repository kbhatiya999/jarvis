package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange

/**
 * 31/5.4 Undo. Every apply script of 31/5.2 writes, for the item and for each thing the change moved with it, an Event `transition` with a `was` snapshot (labels, status, home, due time, wake time and the
 * routine's rhythm fields) and the id of the `reorg` entry as its `group`; an `undo` entry names that id ([PhoneChange.GROUP]) and Gemini's script restores the snapshots. The phone offers it on the Structure
 * screen for [DAYS] days for a reorganisation Gemini applied, and only once. What was dismissed (steps) is not brought back: the skill plans new ones when the item needs them.
 *
 * Pure: the log and the clock decide what is offered; nothing is written here.
 */
object ReorgUndo {
    /** An applied reorganisation can be taken back for this long. */
    const val DAYS = 30
    const val WINDOW_MS = DAYS * 86_400_000L

    /** One change that can be taken back: the entry, and the line the screen shows ("Terminated “X”"). */
    data class Offer(val change: PhoneChange, val label: String)

    private val PAST = mapOf(
        ReorgRequest.Op.TERMINATE to "Terminated", ReorgRequest.Op.RETIRE to "Retired", ReorgRequest.Op.DROP to "Dropped", ReorgRequest.Op.PAUSE to "Paused", ReorgRequest.Op.RESUME to "Resumed",
        ReorgRequest.Op.CONVERT to "Converted", ReorgRequest.Op.ONLY_REMINDER to "Made only a reminder:", ReorgRequest.Op.MOVE to "Moved", ReorgRequest.Op.MERGE_AREA to "Merged",
        ReorgRequest.Op.MOVE_DATE to "Moved the date of", ReorgRequest.Op.RESCHEDULE to "Changed the rhythm of", ReorgRequest.Op.MOVE_STEP to "Moved a step of",
    )

    /** The reorganisations Gemini applied in the last [DAYS] days that nobody undid (an undo that is waiting or applied takes the offer away; a rejected one gives it back), newest first. */
    fun offered(log: List<PhoneChange>, now: Long): List<Offer> {
        val undone = log.filter { it.kind == ChangeKind.REORG && it.values[PhoneChange.OP] == ReorgRequest.Op.UNDO.wire && it.status != ChangeStatus.REJECTED && it.status != ChangeStatus.PROPOSED }.mapNotNull { it.values[PhoneChange.GROUP] }.toSet()
        return log.filter { it.kind == ChangeKind.REORG && it.status == ChangeStatus.APPLIED && now - it.ageAt <= WINDOW_MS && it.id !in undone }
            .mapNotNull { c -> ReorgRequest.Op.parse(c.values[PhoneChange.OP])?.takeIf { it != ReorgRequest.Op.UNDO }?.let { op -> Offer(c, "${PAST[op] ?: op.title} “${c.target.title.take(60)}”") } }
            .sortedByDescending { it.change.at }
    }

    /** The preview of undoing [offer]'s change: the item as the catalogue knows it now (or as the entry names it when it is gone). */
    fun preview(offer: Offer, catalogue: List<CatalogueEntry>, describe: (Long) -> String = { it.toString() }): ReorgRequest.Preview {
        val c = offer.change
        val now = catalogue.firstOrNull { it.id == c.target.id }
        return ReorgRequest.preview(ReorgRequest.Op.UNDO, ReorgRequest.Target(c.target.id.orEmpty(), now?.title ?: c.target.title, c.target.kind), catalogue, ReorgRequest.Arg(group = c.id), describe)
    }
}
