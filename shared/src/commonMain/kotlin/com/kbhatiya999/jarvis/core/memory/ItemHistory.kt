package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 47/3.1 Pure KMP item history builder for the Item detail / inspector screen: reads graph `:Event` rows (never raw `was` rollback blobs)
 * and merges them newest-first with unsettled local [PhoneChange] and [QueuedWrite] entries.
 */
object ItemHistory {
    data class Entry(
        val id: String,
        val atMs: Long,
        val kind: String,
        val title: String,
        val detail: String? = null,
        val pending: Boolean = false,
        val conflicting: Boolean = false,
    )

    private val clock = UtcClock { 0L }

    private fun vis(alias: String, privateAllowed: Boolean) =
        if (privateAllowed) "coalesce($alias.visibility, 'normal') <> 'vault'" else "coalesce($alias.visibility, 'normal') = 'normal'"

    private fun formatUtc(ms: Long): String = clock.describe(ms)

    private fun humanizeKind(kind: String): String =
        kind.replace('_', ' ').trim().replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

    /**
     * Read-only Cypher statement for the last 50 `:Event` nodes about item [id], excluding `was` rollback snapshots and respecting visibility.
     */
    fun timelineStatement(id: String, privateAllowed: Boolean): FastReads.Statement = FastReads.Statement(
        "MATCH (x:Event)-[:ABOUT]->(n {id: \$id}) WHERE ${vis("n", privateAllowed)} AND ${vis("x", privateAllowed)} AND x.was IS NULL " +
            "RETURN x.id AS id, x.type AS type, x.title AS title, x.reason AS reason, x.action AS action, x.origin AS origin, " +
            "x.from_id AS from_id, x.to_id AS to_id, " +
            "CASE WHEN x.at IS :: ZONED DATETIME THEN x.at.epochMillis END AS at_ms, " +
            "CASE WHEN x.due_at IS :: ZONED DATETIME THEN x.due_at.epochMillis END AS due_ms " +
            "ORDER BY x.at DESC LIMIT 50",
        mapOf("id" to id.trim()),
    )

    /** Parses rows from [timelineStatement] into readable [Entry] values without ever emitting raw `was` snapshots. */
    fun fromGraphRows(r: QueryResult): List<Entry> {
        fun str(row: Map<String, JsonElement>, k: String): String? =
            (row[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

        fun long(row: Map<String, JsonElement>, k: String): Long? =
            (row[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }

        return r.rows.mapNotNull { cells ->
            val row = r.fields.zip(cells).toMap()
            val id = str(row, "id") ?: return@mapNotNull null
            val type = str(row, "type") ?: "event"
            val title = str(row, "title") ?: humanizeKind(type)
            val reason = str(row, "reason")
            val action = str(row, "action")
            val origin = str(row, "origin")
            val fromId = str(row, "from_id")
            val toId = str(row, "to_id")
            val atMs = long(row, "at_ms") ?: 0L
            val dueMs = long(row, "due_ms")

            val detailParts = buildList {
                if (type == "refiled" && (fromId != null || toId != null)) {
                    add("${fromId ?: "?"} -> ${toId ?: "?"}")
                } else if (fromId != null || toId != null) {
                    add("${fromId ?: "?"} -> ${toId ?: "?"}")
                }
                if (type == "nudge_planned") {
                    action?.takeIf { !it.equals(title, ignoreCase = true) }?.let(::add)
                    reason?.takeIf { !it.equals(title, ignoreCase = true) && !it.equals(action, ignoreCase = true) }?.let(::add)
                    dueMs?.let { add("due ${formatUtc(it)}") }
                    origin?.takeIf { !it.equals(title, ignoreCase = true) }?.let(::add)
                } else {
                    action?.takeIf { !it.equals(title, ignoreCase = true) }?.let(::add)
                    reason?.takeIf { !it.equals(title, ignoreCase = true) && !it.equals(action, ignoreCase = true) }?.let(::add)
                    origin?.takeIf { !it.equals(title, ignoreCase = true) && !it.equals(action, ignoreCase = true) }?.let(::add)
                    dueMs?.let { add("due ${formatUtc(it)}") }
                }
            }.distinct()

            Entry(
                id = id,
                atMs = atMs,
                kind = type,
                title = title,
                detail = detailParts.joinToString(" · ").ifBlank { null },
                pending = false,
                conflicting = false,
            )
        }
    }

    /** Converts unsettled local [PhoneChange] and queued [QueuedWrite] entries targeting [itemId] into pending [Entry] items. */
    fun fromLocalChanges(
        itemId: String,
        changes: List<PhoneChange>,
        queued: List<QueuedWrite>,
        conflicts: Set<String>,
        nowMs: Long,
    ): List<Entry> {
        val withdrawn = changes.filter { it.kind == ChangeKind.WITHDRAW }
            .flatMap { it.values[PhoneChange.IDS].orEmpty().split(',') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val changeEntries = changes.asSequence()
            .filter { c ->
                !c.settled &&
                    !c.bookkeeping &&
                    c.kind != ChangeKind.WITHDRAW &&
                    c.status != ChangeStatus.NEEDS_ASKING &&
                    c.status != ChangeStatus.PROPOSED &&
                    c.id !in withdrawn &&
                    (c.target.id == itemId || itemId == "${ChangeTarget.PHONE_PREFIX}${c.id}")
            }
            .map { c -> phoneChangeEntry(c, c.id in conflicts, nowMs) }
            .toList()

        val seenIds = changeEntries.mapTo(HashSet()) { it.id }
        val queuedEntries = queued.asSequence()
            .filter { w -> w.id !in seenIds && matchesQueuedTarget(w, itemId) }
            .distinctBy { it.id }
            .map { w ->
                val hint = listOfNotNull(
                    paramStr(w, "to"),
                    paramStr(w, "why"),
                    if (w.attempts > 0) "attempts ${w.attempts}" else null,
                ).joinToString(" · ").ifBlank { null }
                Entry(
                    id = w.id,
                    atMs = if (w.at > 0L) w.at else nowMs,
                    kind = w.kind.ifBlank { "queued" },
                    title = "Queued write · ${w.kind.ifBlank { "sync" }}",
                    detail = hint,
                    pending = true,
                    conflicting = false,
                )
            }
            .toList()

        return (changeEntries + queuedEntries).sortedByDescending { it.atMs }
    }

    private fun paramStr(w: QueuedWrite, key: String): String? =
        (w.params[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun matchesQueuedTarget(w: QueuedWrite, itemId: String): Boolean {
        for (key in listOf("id", "want", "about")) {
            val el = w.params[key] ?: continue
            if (el is JsonPrimitive && el !is JsonNull && el.contentOrNull == itemId) return true
            if (el is JsonArray && el.any { (it as? JsonPrimitive)?.contentOrNull == itemId }) return true
        }
        return false
    }

    private fun phoneChangeEntry(c: PhoneChange, conflicting: Boolean, nowMs: Long): Entry {
        val atMs = if (c.at > 0L) c.at else nowMs
        val (kind, title, rawDetail) = when (c.kind) {
            ChangeKind.DONE -> Triple("done", "Marked done", c.values[PhoneChange.FOR_DATE]?.let { "for $it" })
            ChangeKind.SKIPPED -> Triple("skipped", "Skipped", c.values[PhoneChange.FOR_DATE]?.let { "for $it" })
            ChangeKind.PARTIAL -> Triple("partial", "Partially done", c.values[PhoneChange.FOR_DATE]?.let { "for $it" })
            ChangeKind.MISSED -> Triple("missed", "Missed", c.values[PhoneChange.FOR_DATE]?.let { "for $it" })
            ChangeKind.LATER -> Triple("later", "Postponed", c.untilMs?.let { "until ${formatUtc(it)}" })
            ChangeKind.WORKING_ON_IT -> Triple("working_on_it", "Working on it", c.untilMs?.let { "check-in ${formatUtc(it)}" })
            ChangeKind.CANCEL_STEP -> Triple("cancel_step", "Cancelled step", null)
            ChangeKind.ACK_STEP -> Triple("ack_step", "Acknowledged reminder", null)
            ChangeKind.REMIND -> {
                val text = c.values[PhoneChange.TEXT]?.trim()?.takeIf { it.isNotEmpty() } ?: c.target.title
                val at = (c.long(PhoneChange.AT) ?: c.untilMs)?.let { "at ${formatUtc(it)}" }
                Triple("remind", "Reminder: $text", at)
            }
            ChangeKind.FOLLOW_UP -> {
                val at = (c.long(PhoneChange.AT) ?: c.untilMs)?.let { "at ${formatUtc(it)}" }
                val text = c.values[PhoneChange.TEXT]?.trim()?.takeIf { it.isNotEmpty() }
                Triple("follow_up", "Follow-up reminder", listOfNotNull(text, at).joinToString(" · ").ifBlank { null })
            }
            ChangeKind.RAISED -> Triple("raised", "Raised (${c.values[PhoneChange.ANSWER] ?: "asked"})", null)
            ChangeKind.JOURNAL -> Triple("journal", "Journal entry", null)
            ChangeKind.NOTE -> reorgTriple(c) ?: Triple("note", "Note", c.why.takeIf { it.isNotBlank() })
            ChangeKind.REORG -> reorgTriple(c) ?: Triple("reorg", c.why.ifBlank { "Reorganise" }, null)
            ChangeKind.TIMED_REMINDER -> Triple("timed_reminder", "Timed reminder", null)
            ChangeKind.HIDE -> Triple("hide", "Hidden on phone", null)
            ChangeKind.WITHDRAW -> Triple("withdraw", "Withdrawn", null)
            ChangeKind.SPOKE -> Triple("spoke", "Spoke", c.values[PhoneChange.REACTION])
            ChangeKind.LAPSED -> Triple("lapsed", "Step lapsed", null)
        }
        val detail = rawDetail ?: c.why.trim().takeIf { it.isNotEmpty() && !it.equals(title, ignoreCase = true) }
        return Entry(
            id = c.id,
            atMs = atMs,
            kind = kind,
            title = title,
            detail = detail,
            pending = true,
            conflicting = conflicting,
        )
    }

    private fun reorgTriple(c: PhoneChange): Triple<String, String, String?>? {
        val opWire = c.values[PhoneChange.OP] ?: return null
        val op = ReorgRequest.Op.parse(opWire) ?: return Triple(opWire, c.why.ifBlank { humanizeKind(opWire) }, c.values[PhoneChange.TO])
        val to = c.values[PhoneChange.TO]?.trim()?.takeIf { it.isNotEmpty() }
        return when (op) {
            ReorgRequest.Op.SET_HORIZON -> Triple(
                op.wire,
                "Move to ${to ?: "horizon"}",
                c.values["band"]?.trim()?.takeIf { it.isNotEmpty() }?.let { "band $it" },
            )
            ReorgRequest.Op.SET_FIT -> Triple(op.wire, "Set context to ${to ?: "?"}", null)
            ReorgRequest.Op.WAIT_FOR -> Triple(
                op.wire,
                "Waiting for ${to ?: "reply"}",
                c.untilMs?.let { "follow up ${formatUtc(it)}" },
            )
            ReorgRequest.Op.MOVE_DATE -> {
                val dueKind = c.values[PhoneChange.DUE_KIND]?.trim()?.lowercase()
                val toMs = c.long(PhoneChange.TO)
                val endMs = c.long(PhoneChange.END)
                val title = if (dueKind == "none" && toMs == null) "Cleared due date" else "Moved date"
                val detail = listOfNotNull(
                    toMs?.let { formatUtc(it) },
                    endMs?.let { "ends ${formatUtc(it)}" },
                    dueKind,
                ).joinToString(" · ").ifBlank { null }
                Triple(op.wire, title, detail)
            }
            ReorgRequest.Op.MOVE_STEP -> Triple(
                op.wire,
                "Moved planned step",
                c.long(PhoneChange.TO)?.let { formatUtc(it) },
            )
            ReorgRequest.Op.PAUSE -> Triple(
                op.wire,
                "Paused",
                c.long(PhoneChange.TO)?.let { "until ${formatUtc(it)}" },
            )
            ReorgRequest.Op.RESUME -> Triple(op.wire, "Resumed", null)
            ReorgRequest.Op.ADD_TASK -> {
                val taskTitle = (c.values[PhoneChange.TEXT] ?: to).orEmpty()
                val detail = listOfNotNull(
                    c.values["horizon"]?.trim()?.takeIf { it.isNotEmpty() },
                    c.values[PhoneChange.FIT]?.trim()?.takeIf { it.isNotEmpty() },
                    c.values["band"]?.trim()?.takeIf { it.isNotEmpty() },
                ).joinToString(" · ").ifBlank { null }
                Triple(op.wire, "Added task: $taskTitle".trimEnd(':', ' '), detail)
            }
            ReorgRequest.Op.DROP, ReorgRequest.Op.TERMINATE, ReorgRequest.Op.RETIRE,
            ReorgRequest.Op.CONVERT, ReorgRequest.Op.MOVE, ReorgRequest.Op.RENAME,
            ReorgRequest.Op.ONLY_REMINDER, ReorgRequest.Op.RESCHEDULE, ReorgRequest.Op.MERGE_AREA,
            ReorgRequest.Op.UNDO -> Triple(op.wire, op.title, to)
        }
    }

    /** Merges graph and local pending entries, newest first. */
    fun merge(graph: List<Entry>, local: List<Entry>): List<Entry> =
        (local + graph).sortedByDescending { it.atMs }
}
