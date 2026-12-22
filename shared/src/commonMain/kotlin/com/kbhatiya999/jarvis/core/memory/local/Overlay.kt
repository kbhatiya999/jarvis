package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.memory.LivingDay
import com.kbhatiya999.jarvis.core.memory.ReminderIdentity
import com.kbhatiya999.jarvis.core.memory.ReorgRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 21/3.2 The phone's copy as its change log leaves it: pure, nothing is read or written. [apply] takes the base (what the real records said at the last read) and the log, and returns the
 * view every screen and the wake planner use, plus which entries are in conflict (the real records changed the item after the entry was made) and which are orphans (the item is not in the
 * base any more: shown, never applied).
 *
 * Each kind sets a value (never adds to one), so an entry is idempotent over a base that already holds the same change (Gemini applied it but has not settled it yet). Entries are applied in
 * the order they were made. Settled entries (applied, rejected) are history and change nothing; entries named by a `WITHDRAW` are skipped; `HIDE` is local and hides the item from the view.
 */
object Overlay {
    /** The view, the entries whose item the real records changed after the entry was made, the entries whose item is gone, the `NEEDS_ASKING` entries waiting for the person, and the `PROPOSED` entries waiting for review (`140/1.1`). */
    data class Result(val view: WorkingSet, val conflicts: Set<String>, val orphans: Set<String>, val needsAsking: Set<String> = emptySet(), val proposed: Set<String> = emptySet())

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

    fun view(base: WorkingSet, log: List<PhoneChange>, now: Long, catalogue: List<CatalogueEntry> = emptyList()): WorkingSet =
        apply(base, log, now, catalogue = catalogue).view

    /** The ids of everything the base names. */
    fun itemIds(base: WorkingSet): Set<String> = buildSet {
        base.intentions.forEach { add(it.aboutId) }
        for (k in listOf("routines", "routine_rules", "deadlines", "appointments", "hurdles", "waiting_for")) base.list(k).forEach { o -> o.str("id")?.let(::add) }
    }

    /**
     * [localDate] gives the local day ("2026-12-02") of an instant: with it a result carries the day it is FOR (31/4.2) and a report for another day does not close today's slot. Without it every result is
     * taken as today's, as before.
     */
    fun apply(base: WorkingSet, log: List<PhoneChange>, now: Long, localDate: ((Long) -> String)? = null): Result =
        apply(base, log, now, emptyList(), localDate)

    /**
     * Overload carrying [catalogue] so `SET_HORIZON` can synthesize a `deadlines` row immediately for undated catalogue items promoted to `today` and guard against stale concurrent writes.
     */
    fun apply(base: WorkingSet, log: List<PhoneChange>, now: Long, catalogue: List<CatalogueEntry>, localDate: ((Long) -> String)? = null): Result {
        val withdrawn = log.filter { it.kind == ChangeKind.WITHDRAW }.flatMap { it.values[PhoneChange.IDS].orEmpty().split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        // 33/4.2 + 138/1.1 Keep NEEDS_ASKING entries in the view (marked in `Result.needsAsking` and `WorkingSet.needsAsking`) so Gemini's question never disappears silently.
        val entries = log.filter { !it.settled && it.kind != ChangeKind.WITHDRAW && !it.bookkeeping && it.id !in withdrawn }.sortedBy { it.at }
        if (entries.isEmpty()) return Result(base.copy(changedOnPhone = emptySet(), needsAsking = emptySet(), proposedOnPhone = emptySet()), emptySet(), emptySet(), emptySet(), emptySet())
        val known = itemIds(base) + entries.filter { it.kind == ChangeKind.REMIND }.mapNotNull { it.target.id }
        var intentions = base.intentions
        var routines = base.list("routines")
        var ruleRoutines = base.list("routine_rules")
        var deadlines = base.list("deadlines")
        var appointments = base.list("appointments")
        var hurdles = base.list("hurdles")
        var waitingFor = base.list("waiting_for")
        var inbox = base.list("inbox")
        val changed = HashSet<String>()
        val needsAskingItems = HashSet<String>()
        val needsAskingEntries = HashSet<String>()
        val proposedItems = HashSet<String>()
        val proposedEntries = HashSet<String>()
        var unsortedJournal = base.unsortedJournal
        var lastJournal = base.lastJournalMs
        var unsortedInbox = base.unsortedInbox
        val conflicts = HashSet<String>()
        val orphans = HashSet<String>()

        fun mapRoutines(transform: (JsonObject) -> JsonObject) {
            routines = routines.map(transform)
            ruleRoutines = ruleRoutines.map(transform)
        }
        fun without(id: String, upTo: Long? = null) { intentions = intentions.filterNot { it.aboutId == id && (upTo == null || it.dueMs <= upTo) } }
        fun hideItem(id: String) {
            without(id)
            routines = routines.filterNot { it.str("id") == id }
            ruleRoutines = ruleRoutines.filterNot { it.str("id") == id }
            deadlines = deadlines.filterNot { it.str("id") == id }
            appointments = appointments.filterNot { it.str("id") == id }; hurdles = hurdles.filterNot { it.str("id") == id }
        }
        fun step(c: PhoneChange, id: String, action: String, atMs: Long, reason: String, windowEndMs: Long? = null, fit: String = "", title: String = c.target.title, visibility: String = c.target.visibility) {
            intentions = (intentions.filterNot { it.aboutId == id } + Intention(id, title, atMs, action, reason, "phone:${c.id}", visibility, "phone", c.at, windowEndMs, fit)).sortedBy { it.dueMs }
        }
        fun applySetHorizon(c: PhoneChange, id: String) {
            val toHorizon = c.values[PhoneChange.TO]?.trim()?.lowercase() ?: return
            val band = c.values["band"]?.trim()?.lowercase()?.takeIf { LivingDay.TimeBand.parse(it) != null }
            val existing = deadlines.firstOrNull { it.str("id") == id }
            val cat = catalogue.firstOrNull { it.id == id }
            when (toHorizon) {
                "future" -> {
                    deadlines = deadlines.filterNot { it.str("id") == id }
                    without(id)
                }
                "week", "month" -> {
                    if (existing != null) {
                        if (existing.long("due_ms") == null) {
                            deadlines = deadlines.filterNot { it.str("id") == id }
                            without(id)
                        } else {
                            deadlines = deadlines.map { o -> if (o.str("id") == id) JsonObject(o + ("horizon" to JsonPrimitive(toHorizon))) else o }
                        }
                    }
                }
                "today" -> {
                    if (existing != null) {
                        deadlines = deadlines.map { o ->
                            if (o.str("id") != id) o
                            else JsonObject(o + buildMap {
                                put("horizon", JsonPrimitive("today"))
                                if (band != null) put("time_anchor", JsonPrimitive(band))
                            })
                        }
                    } else {
                        val rowMap = linkedMapOf<String, JsonElement>(
                            "id" to JsonPrimitive(id),
                            "title" to JsonPrimitive(cat?.title ?: c.values[PhoneChange.TEXT] ?: c.target.title),
                            "due_ms" to ((cat?.dueMs ?: c.long("due_ms"))?.let { JsonPrimitive(it) } ?: JsonNull),
                            "hard" to JsonPrimitive(cat?.dueKind == "hard" || c.values["hard"] == "true"),
                            "crit" to JsonPrimitive(cat?.criticality ?: c.long("crit")?.toInt() ?: 0),
                            "essential" to JsonPrimitive(cat?.essential ?: false),
                            "horizon" to JsonPrimitive("today"),
                            "vis" to JsonPrimitive(cat?.visibility ?: c.target.visibility),
                            "upd_ms" to JsonPrimitive(c.at),
                        )
                        cat?.leadDays?.let { rowMap["lead_days"] = JsonPrimitive(it) }
                        (cat?.fit ?: c.values["fit"])?.let { rowMap["fit"] = JsonPrimitive(it) }
                        band?.let { rowMap["time_anchor"] = JsonPrimitive(it) }
                        deadlines = deadlines + JsonObject(rowMap)
                    }
                }
            }
            val stepAt = c.untilMs ?: c.long("win_end")
            if (band != null && stepAt != null && toHorizon != "future") {
                step(
                    c = c,
                    id = id,
                    action = "check-in",
                    atMs = stepAt,
                    reason = c.why.ifBlank { band },
                    windowEndMs = c.long("win_end"),
                    fit = cat?.fit ?: c.values["fit"] ?: "",
                    title = cat?.title ?: c.target.title,
                    visibility = cat?.visibility ?: c.target.visibility,
                )
            }
        }
        fun reorgEffect(c: PhoneChange, id: String?) {
            val op = ReorgRequest.Op.parse(c.values[PhoneChange.OP])
            if (op == null || id == null) return
            val to = c.long(PhoneChange.TO)
            val cat = catalogue.firstOrNull { it.id == id }
            when {
                op == ReorgRequest.Op.MOVE_DATE -> {
                    val dueKind = c.values[PhoneChange.DUE_KIND]?.trim()?.lowercase()
                    val endMs = c.long(PhoneChange.END)
                    val isAppt = appointments.any { it.str("id") == id } || cat?.kinds?.contains("Appointment") == true
                    if (isAppt) {
                        if (to != null || endMs != null) {
                            appointments = appointments.map { o ->
                                if (o.str("id") != id) o
                                else JsonObject(o + buildMap {
                                    to?.let { put("at_ms", JsonPrimitive(it)) }
                                    endMs?.let { put("end_ms", JsonPrimitive(it)) }
                                })
                            }
                        }
                    } else if (dueKind == "none" && to == null) {
                        deadlines = deadlines.map { o ->
                            if (o.str("id") != id) o
                            else JsonObject(o + mapOf("due_ms" to JsonNull, "hard" to JsonPrimitive(false)))
                        }
                    } else if (to != null) {
                        val existing = deadlines.firstOrNull { it.str("id") == id }
                        if (existing != null) {
                            deadlines = deadlines.map { o ->
                                if (o.str("id") != id) o
                                else JsonObject(o + buildMap {
                                    put("due_ms", JsonPrimitive(to))
                                    dueKind?.let { put("hard", JsonPrimitive(it == "hard")) }
                                })
                            }
                        } else if (cat != null) {
                            val rowMap = linkedMapOf<String, JsonElement>(
                                "id" to JsonPrimitive(id),
                                "title" to JsonPrimitive(cat.title),
                                "due_ms" to JsonPrimitive(to),
                                "hard" to JsonPrimitive(dueKind == "hard" || cat.dueKind == "hard"),
                                "crit" to JsonPrimitive(cat.criticality),
                                "essential" to JsonPrimitive(cat.essential),
                                "horizon" to JsonPrimitive(cat.horizon ?: "today"),
                                "vis" to JsonPrimitive(cat.visibility),
                                "upd_ms" to JsonPrimitive(c.at),
                            )
                            cat.code?.let { rowMap["code"] = JsonPrimitive(it) }
                            cat.fit?.let { rowMap["fit"] = JsonPrimitive(it) }
                            cat.timeAnchor?.let { rowMap["time_anchor"] = JsonPrimitive(it) }
                            deadlines = deadlines + JsonObject(rowMap)
                        }
                    }
                }
                op == ReorgRequest.Op.SET_FIT -> {
                    val fit = c.values[PhoneChange.TO]?.trim()?.lowercase()?.takeIf { it in setOf("desk", "home", "calls", "anywhere") }
                    if (fit != null) {
                        deadlines = deadlines.map { o -> if (o.str("id") != id) o else JsonObject(o + ("fit" to JsonPrimitive(fit))) }
                        intentions = intentions.map { if (it.aboutId == id) it.copy(fit = fit) else it }
                    }
                }
                op == ReorgRequest.Op.WAIT_FOR -> {
                    if (PhoneChange.TO in c.values) {
                        val who = c.values[PhoneChange.TO]?.trim().orEmpty().ifBlank { cat?.waitingOn.orEmpty() }
                        without(id)
                        deadlines = deadlines.filterNot { it.str("id") == id }
                        val existingWait = waitingFor.firstOrNull { it.str("id") == id }
                        val waitRow = buildMap<String, JsonElement> {
                            put("id", JsonPrimitive(id))
                            put("title", JsonPrimitive(cat?.title ?: c.target.title))
                            put("waiting_on", JsonPrimitive(who))
                            c.untilMs?.let { put("wake_ms", JsonPrimitive(it)) }
                            cat?.code?.let { put("code", JsonPrimitive(it)) }
                            put("since_ms", JsonPrimitive(existingWait?.long("since_ms") ?: cat?.waitingSinceMs ?: c.at))
                            put("vis", JsonPrimitive(cat?.visibility ?: c.target.visibility))
                        }
                        waitingFor = waitingFor.filterNot { it.str("id") == id } + JsonObject(waitRow)
                    }
                }
                op == ReorgRequest.Op.ADD_TASK -> {
                    val title = (c.values[PhoneChange.TEXT] ?: c.values[PhoneChange.TO])?.trim()?.takeIf { it.isNotEmpty() }
                    val horizon = c.values["horizon"]?.trim()?.lowercase() ?: "today"
                    if (title != null && horizon == "today") {
                        val rowMap = linkedMapOf<String, JsonElement>(
                            "id" to JsonPrimitive("${ChangeTarget.PHONE_PREFIX}${c.id}"),
                            "title" to JsonPrimitive(title),
                            "due_ms" to JsonNull,
                            "hard" to JsonPrimitive(false),
                            "crit" to JsonPrimitive(0),
                            "essential" to JsonPrimitive(false),
                            "horizon" to JsonPrimitive("today"),
                            "vis" to JsonPrimitive(cat?.visibility ?: c.target.visibility),
                            "upd_ms" to JsonPrimitive(c.at),
                        )
                        c.values[PhoneChange.FIT]?.let { rowMap["fit"] = JsonPrimitive(it) }
                        c.values["band"]?.let { rowMap["time_anchor"] = JsonPrimitive(it) }
                        deadlines = deadlines.filterNot { it.str("id") == "${ChangeTarget.PHONE_PREFIX}${c.id}" } + JsonObject(rowMap)
                    }
                }
                op == ReorgRequest.Op.ONLY_REMINDER -> { without(id); deadlines = deadlines.filterNot { it.str("id") == id } }
                // 31/5.3 a pause hides the item until it ends; after that the phone shows it again whether or not Gemini has applied it
                op == ReorgRequest.Op.PAUSE -> if (to == null || to > now) {
                    hideItem(id)
                    waitingFor = waitingFor.filterNot { it.str("id") == id }
                }
                op == ReorgRequest.Op.RESCHEDULE -> mapRoutines { o ->
                    if (o.str("id") != id) o else JsonObject(o + mapOf(
                        "days" to JsonArray((c.values[PhoneChange.TO] ?: "").split(',').mapNotNull { it.trim().toIntOrNull() }.map { JsonPrimitive(it) }),
                        "win_start" to (c.long("win_start")?.let { JsonPrimitive(it) } ?: JsonPrimitive(null as String?)), "win_end" to (c.long("win_end")?.let { JsonPrimitive(it) } ?: JsonPrimitive(null as String?)),
                        "rrule" to JsonPrimitive(null as String?),
                    ))
                }
                op == ReorgRequest.Op.MOVE_STEP -> to?.let { t -> intentions = intentions.map { if (it.aboutId == id && (c.values["step"] == null || it.moveId == c.values["step"])) it.copy(dueMs = t) else it }.sortedBy { it.dueMs } }
                op == ReorgRequest.Op.SET_HORIZON -> applySetHorizon(c, id)
                op.hides -> {
                    hideItem(id)
                    waitingFor = waitingFor.filterNot { it.str("id") == id }
                }
            }
        }

        for (c in entries) {
            val id = c.target.id
            val isProposed = c.status == ChangeStatus.PROPOSED
            val opParsed = if (c.kind == ChangeKind.REORG) ReorgRequest.Op.parse(c.values[PhoneChange.OP]) else null
            // 140/1.1 Proposed entries only apply when additive (new REMIND with no target, or REORG add_task).
            // Non-additive proposals (DONE, drop, move_date, LATER, target-bearing REMIND) only mark changedOnPhone/proposedOnPhone.
            val isAdditiveProposed = isProposed && (
                (c.kind == ChangeKind.REMIND && id == null) ||
                    (c.kind == ChangeKind.REORG && opParsed == ReorgRequest.Op.ADD_TASK)
                )
            if (isProposed && !isAdditiveProposed) {
                proposedEntries += c.id
                if (id != null) {
                    changed += id
                    proposedItems += id
                }
                continue
            }
            val needsItem = c.kind !in setOf(ChangeKind.REMIND, ChangeKind.JOURNAL, ChangeKind.NOTE, ChangeKind.TIMED_REMINDER, ChangeKind.REORG)
            if (needsItem && id != null && id !in known) { if (c.transport != Transport.LOCAL) orphans += c.id; continue }
            val isConflict = id != null && c.transport != Transport.LOCAL && conflicted(c, base, catalogue)
            if (isConflict) conflicts += c.id
            when (c.kind) {
                ChangeKind.DONE, ChangeKind.SKIPPED, ChangeKind.PARTIAL, ChangeKind.MISSED -> {
                    val outcome = c.kind.wire
                    if (id != null) {
                        val forDate = c.values[PhoneChange.FOR_DATE]
                        val today = localDate?.invoke(now)
                        val forToday = forDate == null || today == null || forDate == today
                        val day = forDate ?: today
                        mapRoutines { o ->
                            if (o.str("id") != id) o else {
                                var n = o
                                if (forToday) n = JsonObject(n + ("reported" to JsonPrimitive(outcome)))
                                if (day != null) n = JsonObject(n + ("reports" to reportsWith(n, day, outcome, entries.filter { x -> x.kind == c.kind && x.target.id == id && (x.values[PhoneChange.FOR_DATE] ?: today) == day && x.at <= c.at }.let { same -> maxOf(same.size, same.maxOfOrNull { it.long(PhoneChange.COUNT)?.toInt() ?: 1 } ?: 1) })))
                                n
                            }
                        }
                        if (c.kind == ChangeKind.DONE) {
                            deadlines = deadlines.filterNot { it.str("id") == id }
                            waitingFor = waitingFor.filterNot { it.str("id") == id }
                        }
                        if (c.kind == ChangeKind.DONE || c.kind == ChangeKind.SKIPPED) without(id)
                    }
                }
                ChangeKind.ACK_STEP, ChangeKind.CANCEL_STEP -> if (!isConflict) id?.let { without(it) }
                ChangeKind.LATER -> if (!isConflict && id != null && c.untilMs != null) {
                    val fallbackEnd = deadlines.firstOrNull { it.str("id") == id }?.let { if (it.bool("hard") == true) it.long("due_ms") else it.long("win_ms") }
                    step(c, id, intentions.firstOrNull { it.aboutId == id }?.action ?: c.values[PhoneChange.ACTION] ?: "check-in", c.untilMs!!, c.why, windowEndMs = c.long(PhoneChange.WINDOW_END) ?: fallbackEnd)
                }
                ChangeKind.WORKING_ON_IT -> if (!isConflict && id != null && c.untilMs != null) {
                    val fallbackEnd = deadlines.firstOrNull { it.str("id") == id }?.let { if (it.bool("hard") == true) it.long("due_ms") else it.long("win_ms") }
                    step(c, id, "check-in", c.untilMs!!, c.why, windowEndMs = c.long(PhoneChange.WINDOW_END) ?: fallbackEnd)
                }
                ChangeKind.REMIND, ChangeKind.FOLLOW_UP -> if (!isConflict) {
                    val on = id ?: "${ChangeTarget.PHONE_PREFIX}${c.id}"
                    val at = c.long(PhoneChange.AT) ?: c.untilMs
                    val isHard = c.values[PhoneChange.DUE_KIND]?.equals("hard", ignoreCase = true) == true
                    val dueMs = c.long(PhoneChange.DUE) ?: if (isHard) at else null
                    val winEnd = c.long(PhoneChange.WINDOW_END) ?: dueMs
                    if (at != null) step(c, on, "remind", at, c.values[PhoneChange.TEXT] ?: c.why.ifBlank { c.target.title }, windowEndMs = winEnd)
                    if (c.kind == ChangeKind.REMIND && isHard && dueMs != null) {
                        val cat = catalogue.firstOrNull { it.id == on }
                        val existing = deadlines.firstOrNull { it.str("id") == on }
                        if (existing != null) {
                            deadlines = deadlines.map { o ->
                                if (o.str("id") != on) o
                                else JsonObject(o + buildMap {
                                    put("due_ms", JsonPrimitive(dueMs))
                                    put("hard", JsonPrimitive(true))
                                    put("due_kind", JsonPrimitive("hard"))
                                    if (at != null) put("nudge_ms", JsonPrimitive(at))
                                    if (winEnd != null) put("win_ms", JsonPrimitive(winEnd))
                                })
                            }
                        } else {
                            val rowMap = linkedMapOf<String, JsonElement>(
                                "id" to JsonPrimitive(on),
                                "title" to JsonPrimitive(cat?.title ?: c.values[PhoneChange.TEXT] ?: c.target.title),
                                "due_ms" to JsonPrimitive(dueMs),
                                "hard" to JsonPrimitive(true),
                                "due_kind" to JsonPrimitive("hard"),
                                "crit" to JsonPrimitive(cat?.criticality ?: 0),
                                "essential" to JsonPrimitive(cat?.essential ?: false),
                                "horizon" to JsonPrimitive(cat?.horizon ?: "today"),
                                "vis" to JsonPrimitive(cat?.visibility ?: c.target.visibility),
                                "upd_ms" to JsonPrimitive(c.at),
                            )
                            if (at != null) rowMap["nudge_ms"] = JsonPrimitive(at)
                            if (winEnd != null) rowMap["win_ms"] = JsonPrimitive(winEnd)
                            deadlines = deadlines + JsonObject(rowMap)
                        }
                    }
                }
                ChangeKind.RAISED -> id?.let { without(it, c.at + RAISED_GRACE_MS) }
                ChangeKind.JOURNAL -> if (c.target.visibility != "vault") { unsortedJournal++; lastJournal = maxOf(lastJournal ?: 0L, c.at) }
                ChangeKind.NOTE -> {
                    unsortedInbox++
                    val noteTitle = c.values[PhoneChange.TEXT]?.trim()?.takeIf { it.isNotEmpty() }
                    if (PhoneChange.OP !in c.values && c.target.id == null && noteTitle != null) {
                        val entryId = "${ChangeTarget.PHONE_PREFIX}${c.id}"
                        if (inbox.none { it.str("id") == entryId }) {
                            inbox = listOf(
                                JsonObject(
                                    mapOf(
                                        "id" to JsonPrimitive(entryId),
                                        "title" to JsonPrimitive(noteTitle),
                                        "vis" to JsonPrimitive(c.target.visibility),
                                        "created_ms" to JsonPrimitive(c.at),
                                    ),
                                ),
                            ) + inbox
                        }
                    }
                    // 31/2.3 a reorganise request in words: what it asks is shown at once (the item leaves the lists, a deadline moves or stops being one); Gemini applies it later.
                    if (!isConflict) reorgEffect(c, id)
                }
                // 31/5.1 the same effects for the one change kind: the person's own tap, applied by Gemini's script
                // 42/2.2 skip stale REORG mutations when conflicted so Gemini's newer Neo4j write wins cleanly.
                ChangeKind.REORG -> if (!isConflict) reorgEffect(c, id)
                ChangeKind.TIMED_REMINDER -> {}
                ChangeKind.HIDE -> if (!isConflict) id?.let { hideItem(it) }
                ChangeKind.WITHDRAW, ChangeKind.SPOKE, ChangeKind.LAPSED -> {}
            }
            val skippedConflicted = isConflict && c.kind !in OUTCOME_KINDS
            val itemId = id ?: if (c.kind == ChangeKind.REMIND) "${ChangeTarget.PHONE_PREFIX}${c.id}" else null
            if (c.status == ChangeStatus.NEEDS_ASKING) {
                needsAskingEntries += c.id
                itemId?.let { needsAskingItems += it }
            }
            if (isProposed) {
                proposedEntries += c.id
                val synthId = if (c.kind == ChangeKind.REORG && opParsed == ReorgRequest.Op.ADD_TASK) "${ChangeTarget.PHONE_PREFIX}${c.id}" else null
                itemId?.let { proposedItems += it; changed += it }
                synthId?.let { proposedItems += it; changed += it }
            }
            if (c.kind != ChangeKind.HIDE && c.kind != ChangeKind.RAISED && c.transport != Transport.LOCAL && !skippedConflicted) {
                itemId?.let { changed += it }
            }
        }
        val sections = JsonObject(base.sections + mapOf(
            "routines" to JsonArray(routines),
            "routine_rules" to JsonArray(ruleRoutines),
            "deadlines" to JsonArray(deadlines),
            "appointments" to JsonArray(appointments),
            "hurdles" to JsonArray(hurdles),
            "waiting_for" to JsonArray(waitingFor),
            "inbox" to JsonArray(inbox),
        ))
        return Result(
            base.copy(intentions = intentions, sections = sections, unsortedJournal = unsortedJournal, lastJournalMs = lastJournal, unsortedInbox = unsortedInbox, changedOnPhone = changed, needsAsking = needsAskingItems, proposedOnPhone = proposedItems),
            conflicts, orphans, needsAskingEntries, proposedEntries,
        )
    }

    /**
     * The real records changed this entry's item after the entry was made (a step planned later, a deadline updated later), other than by doing exactly what the entry says.
     * 30/2.2 "Exactly what the entry says" is a step at the minute the entry asked for ([ReminderIdentity.minute]): whoever wrote it, stamped or not. Before, only a step stamped `gemini*` could be the
     * same, and no step in the graph carries a stamp, so every step Gemini applied was flagged as a conflict.
     */
    private fun conflicted(c: PhoneChange, base: WorkingSet, catalogue: List<CatalogueEntry> = emptyList()): Boolean {
        val id = c.target.id ?: return false
        val step = base.intentions.firstOrNull { it.aboutId == id }
        if (step?.createdMs != null && step.createdMs!! > c.at && c.kind in STEP_KINDS && !doesWhatTheEntrySays(c, step)) return true
        val deadline = base.list("deadlines").firstOrNull { it.str("id") == id }
        val baseRoutine = base.list("routines").firstOrNull { it.str("id") == id } ?: base.list("routine_rules").firstOrNull { it.str("id") == id }
        if (deadline != null && (deadline.long("upd_ms") ?: 0L) > c.at && c.kind in OUTCOME_KINDS) return true
        if (c.kind == ChangeKind.REORG) {
            val op = ReorgRequest.Op.parse(c.values[PhoneChange.OP]) ?: return false
            val cat = catalogue.firstOrNull { it.id == id }
            val remoteUpd = maxOf(deadline?.long("upd_ms") ?: 0L, baseRoutine?.long("upd_ms") ?: 0L, cat?.updatedMs ?: 0L)
            when {
                op == ReorgRequest.Op.SET_HORIZON -> {
                    val toHorizon = c.values[PhoneChange.TO]?.trim()?.lowercase()
                    val toBand = c.values["band"]?.trim()?.lowercase()
                    if (deadline != null && (deadline.long("upd_ms") ?: 0L) > c.at) {
                        val horizonMatches = toHorizon == null || deadline.str("horizon")?.lowercase() == toHorizon
                        val bandMatches = toBand == null || deadline.str("time_anchor")?.lowercase() == toBand
                        if (!(horizonMatches && bandMatches)) return true
                    } else if (cat != null && cat.updatedMs > c.at) {
                        if (toHorizon != null && cat.horizon?.lowercase() != toHorizon) return true
                    }
                }
                op == ReorgRequest.Op.SET_FIT && remoteUpd > c.at -> {
                    val toFit = c.values[PhoneChange.TO]?.trim()?.lowercase()
                    val baseFit = deadline?.str("fit") ?: cat?.fit
                    if (toFit != null && baseFit?.lowercase() != toFit) return true
                }
                op == ReorgRequest.Op.WAIT_FOR && remoteUpd > c.at -> {
                    val toWait = c.values[PhoneChange.TO]?.trim()
                    if (cat?.status != "waiting" || (toWait != null && cat.waitingOn != toWait)) return true
                }
                op == ReorgRequest.Op.MOVE_DATE && remoteUpd > c.at -> {
                    val toMs = c.long(PhoneChange.TO)
                    val dueKind = c.values[PhoneChange.DUE_KIND]?.trim()?.lowercase()
                    val baseDue = deadline?.long("due_ms") ?: cat?.dueMs
                    if (dueKind == "none" && toMs == null) {
                        if (baseDue != null) return true
                    } else if (toMs == null || baseDue == null || ReminderIdentity.minute(baseDue) != ReminderIdentity.minute(toMs)) return true
                }
                op == ReorgRequest.Op.MOVE_STEP -> {
                    val toMs = c.long(PhoneChange.TO)
                    val targetStep = c.values["step"]?.let { s -> base.intentions.firstOrNull { it.aboutId == id && it.moveId == s } } ?: step
                    val stepNewer = targetStep?.createdMs != null && targetStep.createdMs!! > c.at
                    if ((stepNewer || remoteUpd > c.at) && (targetStep == null || toMs == null || ReminderIdentity.minute(targetStep.dueMs) != ReminderIdentity.minute(toMs))) return true
                }
                op == ReorgRequest.Op.ONLY_REMINDER && remoteUpd > c.at -> if (deadline != null) return true
                op == ReorgRequest.Op.RESCHEDULE && remoteUpd > c.at -> {
                    val toDays = (c.values[PhoneChange.TO] ?: "").split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()
                    val toWinStart = c.long("win_start")
                    val toWinEnd = c.long("win_end")
                    val baseDays = ((baseRoutine?.get("days") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt() } ?: emptyList()).toSet()
                    val remoteHasRrule = baseRoutine?.str("rrule") != null
                    val daysMatch = !remoteHasRrule && baseRoutine != null && baseDays == toDays
                    val startMatch = toWinStart == null || baseRoutine?.long("win_start") == toWinStart
                    val endMatch = toWinEnd == null || baseRoutine?.long("win_end") == toWinEnd
                    if (!(daysMatch && startMatch && endMatch)) return true
                }
                op == ReorgRequest.Op.PAUSE && remoteUpd > c.at -> if (cat?.status != "waiting" && (deadline != null || baseRoutine != null || cat != null)) return true
                op.hides && remoteUpd > c.at -> {
                    val gone = cat != null && (cat.archived || cat.status == "dropped")
                    if (!gone && (deadline != null || baseRoutine != null || step != null || cat != null)) return true
                }
            }
        }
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

    /**
     * 47/3.2 Projects unsettled local [PhoneChange] entries onto cached [CatalogueEntry] rows so `Structure`, `Review`, `DayPlan`, and
     * `ItemDetailScreen` reflect everyday GTD edits (`set_horizon`, `set_fit`, `wait_for`, `move_date`, `pause`/`resume`, `add_task`, `done`, nudges)
     * immediately before Neo4j sync.
     */
    fun projectCatalogue(base: List<CatalogueEntry>, log: List<PhoneChange>, now: Long): List<CatalogueEntry> {
        val withdrawn = log.filter { it.kind == ChangeKind.WITHDRAW }
            .flatMap { it.values[PhoneChange.IDS].orEmpty().split(',') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        val entries = log.filter {
            !it.settled && it.kind != ChangeKind.WITHDRAW && !it.bookkeeping && it.id !in withdrawn
        }.sortedBy { it.at }
        if (entries.isEmpty()) return base

        val out = base.toMutableList()
        fun idxOf(id: String) = out.indexOfFirst { it.id == id }
        fun updateItem(id: String, f: (CatalogueEntry) -> CatalogueEntry) {
            val i = idxOf(id)
            if (i >= 0) out[i] = f(out[i])
        }

        for (c in entries) {
            val id = c.target.id
            // 140/1.1 In projectCatalogue, only additive PROPOSED entries (new REMIND with no target, or REORG add_task) apply.
            if (c.status == ChangeStatus.PROPOSED) {
                val isAdditive = (c.kind == ChangeKind.REMIND && id == null) ||
                    (c.kind == ChangeKind.REORG && ReorgRequest.Op.parse(c.values[PhoneChange.OP]) == ReorgRequest.Op.ADD_TASK)
                if (!isAdditive) continue
            }
            when (c.kind) {
                ChangeKind.DONE -> if (id != null) {
                    val item = idxOf(id).takeIf { it >= 0 }?.let { out[it] }
                    updateItem(id) { it.copy(status = "done", nudgeMs = null, waitingSinceMs = null) }
                    val projectId = item?.homeId?.takeIf { item.homeKind == "Project" }
                    if (projectId != null) {
                        updateItem(projectId) { p ->
                            val open = p.openTasks?.let { (it - 1).coerceAtLeast(0) }
                            val actions = p.nextActions?.let { (it - 1).coerceAtLeast(0) }
                            val done = p.doneTasks?.plus(1)
                            p.copy(openTasks = open, nextActions = actions, doneTasks = done)
                        }
                    }
                }
                ChangeKind.LATER, ChangeKind.WORKING_ON_IT, ChangeKind.FOLLOW_UP -> if (id != null) {
                    val at = c.untilMs ?: c.long(PhoneChange.AT)
                    if (at != null) updateItem(id) { it.copy(nudgeMs = at) }
                }
                ChangeKind.CANCEL_STEP, ChangeKind.ACK_STEP -> if (id != null) {
                    updateItem(id) { it.copy(nudgeMs = null) }
                }
                ChangeKind.REMIND -> {
                    val synthId = id ?: "${ChangeTarget.PHONE_PREFIX}${c.id}"
                    val at = c.long(PhoneChange.AT) ?: c.untilMs
                    val existing = idxOf(synthId)
                    if (existing >= 0) {
                        if (at != null) out[existing] = out[existing].copy(nudgeMs = at)
                    } else {
                        out += CatalogueEntry(
                            id = synthId,
                            kinds = listOf("Task"),
                            title = c.values[PhoneChange.TEXT]?.trim()?.ifEmpty { null } ?: c.target.title,
                            home = null,
                            status = "active",
                            visibility = c.target.visibility,
                            createdMs = c.at,
                            dueKind = "none",
                            nudgeMs = at,
                            horizon = "today",
                            fit = "anywhere",
                        )
                    }
                }
                ChangeKind.REORG -> if (id != null) {
                    when (val op = ReorgRequest.Op.parse(c.values[PhoneChange.OP])) {
                        ReorgRequest.Op.SET_HORIZON -> {
                            val toH = c.values[PhoneChange.TO]?.trim()?.lowercase()
                            val band = c.values["band"]?.trim()?.lowercase()?.takeIf { LivingDay.TimeBand.parse(it) != null }
                            val stepAt = c.untilMs ?: c.long("win_end")
                            updateItem(id) {
                                it.copy(
                                    horizon = toH ?: it.horizon,
                                    timeAnchor = if (toH == "future") null else band ?: it.timeAnchor,
                                    nudgeMs = if (toH == "future") null else stepAt ?: it.nudgeMs,
                                )
                            }
                        }
                        ReorgRequest.Op.SET_FIT -> {
                            val fit = c.values[PhoneChange.TO]?.trim()?.lowercase()
                            if (fit != null) updateItem(id) { it.copy(fit = fit) }
                        }
                        ReorgRequest.Op.WAIT_FOR -> {
                            if (PhoneChange.TO in c.values) {
                                val who = c.values[PhoneChange.TO]?.trim().orEmpty()
                                updateItem(id) {
                                    it.copy(
                                        status = "waiting",
                                        waitingOn = who.ifBlank { it.waitingOn },
                                        waitingSinceMs = it.waitingSinceMs ?: c.at,
                                        wakeAtMs = c.untilMs,
                                        nudgeMs = null,
                                    )
                                }
                            }
                        }
                        ReorgRequest.Op.PAUSE -> {
                            val wake = c.long(PhoneChange.TO)
                            if (wake == null || wake > now) {
                                updateItem(id) { it.copy(status = "waiting", waitingOn = "paused", wakeAtMs = wake, nudgeMs = null) }
                            }
                        }
                        ReorgRequest.Op.RESUME -> updateItem(id) { it.copy(status = "active", waitingOn = null, waitingSinceMs = null, wakeAtMs = null) }
                        ReorgRequest.Op.MOVE_DATE -> {
                            val toMs = c.long(PhoneChange.TO)
                            val endMs = c.long(PhoneChange.END)
                            val dueKind = c.values[PhoneChange.DUE_KIND]?.trim()?.lowercase()
                            updateItem(id) { e ->
                                if ("Appointment" in e.kinds) {
                                    e.copy(startsMs = toMs ?: e.startsMs, endsMs = endMs ?: e.endsMs)
                                } else if (dueKind == "none" && toMs == null) {
                                    e.copy(dueMs = null, dueKind = "none")
                                } else {
                                    e.copy(dueMs = toMs ?: e.dueMs, dueKind = dueKind ?: e.dueKind)
                                }
                            }
                        }
                        ReorgRequest.Op.ONLY_REMINDER -> updateItem(id) { it.copy(dueMs = null, dueKind = "none") }
                        ReorgRequest.Op.MOVE_STEP -> c.long(PhoneChange.TO)?.let { t -> updateItem(id) { it.copy(nudgeMs = t) } }
                        ReorgRequest.Op.ADD_TASK -> {
                            val taskTitle = (c.values[PhoneChange.TEXT] ?: c.values[PhoneChange.TO])?.trim()?.takeIf { it.isNotEmpty() }
                            if (taskTitle != null) {
                                val parent = idxOf(id).takeIf { it >= 0 }?.let { out[it] }
                                val childId = "${ChangeTarget.PHONE_PREFIX}${c.id}"
                                if (idxOf(childId) < 0) {
                                    out += CatalogueEntry(
                                        id = childId,
                                        kinds = listOf("Task"),
                                        title = taskTitle,
                                        home = parent?.title ?: c.target.title,
                                        status = "active",
                                        visibility = parent?.visibility ?: c.target.visibility,
                                        homeId = id,
                                        homeKind = "Project",
                                        createdMs = c.at,
                                        dueKind = "none",
                                        horizon = c.values["horizon"]?.trim()?.lowercase() ?: "today",
                                        fit = c.values[PhoneChange.FIT]?.trim()?.lowercase() ?: "anywhere",
                                        timeAnchor = c.values["band"]?.trim()?.lowercase(),
                                    )
                                }
                                if (parent != null) {
                                    updateItem(id) { p ->
                                        p.copy(
                                            openTasks = (p.openTasks ?: 0) + 1,
                                            nextActions = p.nextActions?.plus(1),
                                            nextTask = p.nextTask ?: taskTitle,
                                        )
                                    }
                                }
                            }
                        }
                        else -> if (op != null && op.hides) {
                            updateItem(id) { it.copy(status = "dropped", archived = true, nudgeMs = null) }
                        }
                    }
                }
                else -> {}
            }
        }
        return out
    }
}
