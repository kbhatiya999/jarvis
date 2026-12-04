package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.memory.ReminderIdentity
import com.kbhatiya999.jarvis.core.memory.ReorgRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 21/3.2 The phone's copy as its change log leaves it: pure, nothing is read or written. [apply] takes the base (what the real records said at the last read) and the log, and returns the
 * view every screen and the wake planner use, plus which entries are in conflict (the real records changed the item after the entry was made) and which are orphans (the item is not in the
 * base any more: shown, never applied).
 *
 * Each kind sets a value (never adds to one), so an entry is idempotent over a base that already holds the same change (Gemini applied it but has not settled it yet). Entries are applied in
 * the order they were made. Settled entries (applied, rejected) are history and change nothing; entries named by a `WITHDRAW` are skipped; `HIDE` is local and hides the item from the view.
 */
object Overlay {
    /** The view, the entries whose item the real records changed after the entry was made, and the entries whose item is gone. */
    data class Result(val view: WorkingSet, val conflicts: Set<String>, val orphans: Set<String>)

    /** The routine row's `reports` with [day]'s [type] report set to [count] (and the other rows kept). */
    private fun reportsWith(o: JsonObject, day: String, type: String, count: Int): JsonArray {
        val rows = (o["reports"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        val have = rows.firstOrNull { it.str("d") == day && it.str("t") == type }
        val n = maxOf(count, have?.long("c")?.toInt() ?: 0)
        val row = JsonObject(mapOf("d" to JsonPrimitive(day), "t" to JsonPrimitive(type), "c" to JsonPrimitive(n)))
        return JsonArray(rows.filterNot { it.str("d") == day && it.str("t") == type } + row)
    }

    /** A raised step that is due no later than this after the entry was made is the step that was raised (a later one is a newer plan). */
    const val RAISED_GRACE_MS = 10 * 60_000L

    fun view(base: WorkingSet, log: List<PhoneChange>, now: Long): WorkingSet = apply(base, log, now).view

    /** The ids of everything the base names. */
    fun itemIds(base: WorkingSet): Set<String> = buildSet {
        base.intentions.forEach { add(it.aboutId) }
        for (k in listOf("routines", "deadlines", "appointments", "hurdles")) base.list(k).forEach { o -> o.str("id")?.let(::add) }
    }

    /**
     * [localDate] gives the local day ("2026-12-02") of an instant: with it a result carries the day it is FOR (31/4.2) and a report for another day does not close today's slot. Without it every result is
     * taken as today's, as before.
     */
    fun apply(base: WorkingSet, log: List<PhoneChange>, now: Long, localDate: ((Long) -> String)? = null): Result {
        val withdrawn = log.filter { it.kind == ChangeKind.WITHDRAW }.flatMap { it.values[PhoneChange.IDS].orEmpty().split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        // 33/4.2 needs-asking is Gemini's answer (a question), not a change still on its way: it is no longer laid over the base
        val entries = log.filter { !it.settled && it.status != ChangeStatus.NEEDS_ASKING && it.kind != ChangeKind.WITHDRAW && !it.bookkeeping && it.id !in withdrawn }.sortedBy { it.at }
        if (entries.isEmpty()) return Result(base.copy(changedOnPhone = emptySet()), emptySet(), emptySet())
        val known = itemIds(base) + entries.filter { it.kind == ChangeKind.REMIND }.mapNotNull { it.target.id }
        var intentions = base.intentions
        var routines = base.list("routines")
        var deadlines = base.list("deadlines")
        var appointments = base.list("appointments")
        var hurdles = base.list("hurdles")
        var unsortedJournal = base.unsortedJournal
        var lastJournal = base.lastJournalMs
        var unsortedInbox = base.unsortedInbox
        val changed = HashSet<String>()
        val conflicts = HashSet<String>()
        val orphans = HashSet<String>()

        fun without(id: String, upTo: Long? = null) { intentions = intentions.filterNot { it.aboutId == id && (upTo == null || it.dueMs <= upTo) } }
        fun hideItem(id: String) {
            without(id)
            routines = routines.filterNot { it.str("id") == id }; deadlines = deadlines.filterNot { it.str("id") == id }
            appointments = appointments.filterNot { it.str("id") == id }; hurdles = hurdles.filterNot { it.str("id") == id }
        }
        fun reorgEffect(c: PhoneChange, id: String?) {
            val op = ReorgRequest.Op.parse(c.values[PhoneChange.OP])
            if (op == null || id == null) return
            val to = c.long(PhoneChange.TO)
            when {
                op == ReorgRequest.Op.MOVE_DATE -> to?.let { t -> deadlines = deadlines.map { o -> if (o.str("id") == id) JsonObject(o + ("due_ms" to JsonPrimitive(t))) else o } }
                op == ReorgRequest.Op.ONLY_REMINDER -> { without(id); deadlines = deadlines.filterNot { it.str("id") == id } }
                // 31/5.3 a pause hides the item until it ends; after that the phone shows it again whether or not Gemini has applied it
                op == ReorgRequest.Op.PAUSE -> if (to == null || to > now) hideItem(id)
                op == ReorgRequest.Op.RESCHEDULE -> routines = routines.map { o ->
                    if (o.str("id") != id) o else JsonObject(o + mapOf(
                        "days" to JsonArray((c.values[PhoneChange.TO] ?: "").split(',').mapNotNull { it.trim().toIntOrNull() }.map { JsonPrimitive(it) }),
                        "win_start" to (c.long("win_start")?.let { JsonPrimitive(it) } ?: JsonPrimitive(null as String?)), "win_end" to (c.long("win_end")?.let { JsonPrimitive(it) } ?: JsonPrimitive(null as String?)),
                        "rrule" to JsonPrimitive(null as String?),
                    ))
                }
                op == ReorgRequest.Op.MOVE_STEP -> to?.let { t -> intentions = intentions.map { if (it.aboutId == id && (c.values["step"] == null || it.moveId == c.values["step"])) it.copy(dueMs = t) else it }.sortedBy { it.dueMs } }
                op.hides -> hideItem(id)
            }
        }
        fun step(c: PhoneChange, id: String, action: String, atMs: Long, reason: String) {
            intentions = (intentions.filterNot { it.aboutId == id } + Intention(id, c.target.title, atMs, action, reason, "phone:${c.id}", c.target.visibility, "phone", c.at)).sortedBy { it.dueMs }
        }

        for (c in entries) {
            val id = c.target.id
            val needsItem = c.kind !in setOf(ChangeKind.REMIND, ChangeKind.JOURNAL, ChangeKind.NOTE, ChangeKind.TIMED_REMINDER, ChangeKind.REORG)
            if (needsItem && id != null && id !in known) { if (c.transport != Transport.LOCAL) orphans += c.id; continue }
            if (id != null && c.transport != Transport.LOCAL && conflicted(c, base)) conflicts += c.id
            when (c.kind) {
                ChangeKind.DONE, ChangeKind.SKIPPED, ChangeKind.PARTIAL, ChangeKind.MISSED -> {
                    val outcome = c.kind.wire
                    if (id != null) {
                        val forDate = c.values[PhoneChange.FOR_DATE]
                        val today = localDate?.invoke(now)
                        val forToday = forDate == null || today == null || forDate == today
                        val day = forDate ?: today
                        routines = routines.map { o ->
                            if (o.str("id") != id) o else {
                                var n = o
                                if (forToday) n = JsonObject(n + ("reported" to JsonPrimitive(outcome)))
                                if (day != null) n = JsonObject(n + ("reports" to reportsWith(n, day, outcome, entries.filter { x -> x.kind == c.kind && x.target.id == id && (x.values[PhoneChange.FOR_DATE] ?: today) == day && x.at <= c.at }.let { same -> maxOf(same.size, same.maxOfOrNull { it.long(PhoneChange.COUNT)?.toInt() ?: 1 } ?: 1) })))
                                n
                            }
                        }
                        if (c.kind == ChangeKind.DONE) deadlines = deadlines.filterNot { it.str("id") == id }
                        if (c.kind == ChangeKind.DONE || c.kind == ChangeKind.SKIPPED) without(id)
                    }
                }
                ChangeKind.ACK_STEP, ChangeKind.CANCEL_STEP -> id?.let { without(it) }
                ChangeKind.LATER -> if (id != null && c.untilMs != null) step(c, id, intentions.firstOrNull { it.aboutId == id }?.action ?: c.values[PhoneChange.ACTION] ?: "check-in", c.untilMs!!, c.why)
                ChangeKind.WORKING_ON_IT -> if (id != null && c.untilMs != null) step(c, id, "check-in", c.untilMs!!, c.why)
                ChangeKind.REMIND, ChangeKind.FOLLOW_UP -> {
                    val on = id ?: "${ChangeTarget.PHONE_PREFIX}${c.id}"
                    val at = c.long(PhoneChange.AT) ?: c.untilMs
                    if (at != null) step(c, on, "remind", at, c.values[PhoneChange.TEXT] ?: c.why.ifBlank { c.target.title })
                }
                ChangeKind.RAISED -> id?.let { without(it, c.at + RAISED_GRACE_MS) }
                ChangeKind.JOURNAL -> if (c.target.visibility != "vault") { unsortedJournal++; lastJournal = maxOf(lastJournal ?: 0L, c.at) }
                ChangeKind.NOTE -> {
                    unsortedInbox++
                    // 31/2.3 a reorganise request in words: what it asks is shown at once (the item leaves the lists, a deadline moves or stops being one); Gemini applies it later.
                    reorgEffect(c, id)
                }
                // 31/5.1 the same effects for the one change kind: the person's own tap, applied by Gemini's script
                ChangeKind.REORG -> reorgEffect(c, id)
                ChangeKind.TIMED_REMINDER -> {}
                ChangeKind.HIDE -> id?.let { h ->
                    without(h)
                    routines = routines.filterNot { it.str("id") == h }; deadlines = deadlines.filterNot { it.str("id") == h }
                    appointments = appointments.filterNot { it.str("id") == h }; hurdles = hurdles.filterNot { it.str("id") == h }
                }
                ChangeKind.WITHDRAW, ChangeKind.SPOKE, ChangeKind.LAPSED -> {}
            }
            if (c.kind != ChangeKind.HIDE && c.kind != ChangeKind.RAISED && c.transport != Transport.LOCAL) (id ?: if (c.kind == ChangeKind.REMIND) "${ChangeTarget.PHONE_PREFIX}${c.id}" else null)?.let { changed += it }
        }
        val sections = JsonObject(base.sections + mapOf(
            "routines" to JsonArray(routines), "deadlines" to JsonArray(deadlines), "appointments" to JsonArray(appointments), "hurdles" to JsonArray(hurdles),
        ))
        return Result(
            base.copy(intentions = intentions, sections = sections, unsortedJournal = unsortedJournal, lastJournalMs = lastJournal, unsortedInbox = unsortedInbox, changedOnPhone = changed),
            conflicts, orphans,
        )
    }

    /**
     * The real records changed this entry's item after the entry was made (a step planned later, a deadline updated later), other than by doing exactly what the entry says.
     * 30/2.2 "Exactly what the entry says" is a step at the minute the entry asked for ([ReminderIdentity.minute]): whoever wrote it, stamped or not. Before, only a step stamped `gemini*` could be the
     * same, and no step in the graph carries a stamp, so every step Gemini applied was flagged as a conflict.
     */
    private fun conflicted(c: PhoneChange, base: WorkingSet): Boolean {
        val id = c.target.id ?: return false
        val step = base.intentions.firstOrNull { it.aboutId == id }
        if (step?.createdMs != null && step.createdMs > c.at && c.kind in STEP_KINDS && !doesWhatTheEntrySays(c, step)) return true
        val deadline = base.list("deadlines").firstOrNull { it.str("id") == id }
        if (deadline != null && (deadline.long("upd_ms") ?: 0L) > c.at && c.kind in OUTCOME_KINDS) return true
        return false
    }

    /** The step is at the minute the entry moved it to (`later`, `working on it`) or asked for (`follow up`). Cancelling or acknowledging leaves no step, so a step there is never "the same". */
    internal fun doesWhatTheEntrySays(c: PhoneChange, step: Intention): Boolean {
        if (c.kind !in setOf(ChangeKind.LATER, ChangeKind.WORKING_ON_IT, ChangeKind.FOLLOW_UP)) return false
        val asked = c.untilMs ?: c.long(PhoneChange.AT) ?: return false
        return ReminderIdentity.minute(step.dueMs) == ReminderIdentity.minute(asked)
    }

    private val STEP_KINDS = setOf(ChangeKind.LATER, ChangeKind.CANCEL_STEP, ChangeKind.ACK_STEP, ChangeKind.WORKING_ON_IT, ChangeKind.FOLLOW_UP)
    private val OUTCOME_KINDS = setOf(ChangeKind.DONE, ChangeKind.SKIPPED, ChangeKind.PARTIAL, ChangeKind.MISSED)
}
