package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * 87/0.2 and 87/0.3 (docs/handover/87-v2-screens.md). The phone writes GTD itself, one statement each, straight to the graph (queued when
 * offline). PARA structure is a reorganise change for Gemini, shown as pending at once. Every direct write leaves an applied :PhoneChange.
 */

/** How an In-Tray item is clarified. [file] is a PARA pillar for reference that Gemini files; [whenMs] a date for a calendar entry or tickler. */
data class V2Clarify(
    val route: String, val context: String? = null, val whenMs: Long? = null, val who: String? = null,
    val outcome: String? = null, val firstAction: String? = null, val file: String? = null,
)

private const val V2_KIND = "v2"

/** The applied-change record every direct v2 write leaves behind, so Gemini knows what the phone did. */
private const val AUDIT =
    "MERGE (pch:PhoneChange {id: \$change_id}) ON CREATE SET pch.status = 'applied', pch.by = 'phone', pch.kind = 'reorg', pch.target = \$id, " +
        "pch.target_title = left(\$title, 200), pch.values = \$values, pch.why = left(\$why, 300), pch.source = 'v2', " +
        "pch.at = datetime({epochMillis: toInteger(\$now_ms)})"

/** Turns an unfiled note, or a task back from a tickler, into what the route says. Tasks keep their node; nothing is duplicated. */
private const val CLARIFY_NODE =
    "MATCH (n {id: \$id}) " +
        "SET n.tickler_date = \$tickler, n.updated_at = datetime({epochMillis: toInteger(\$now_ms)}), n.phone_applied_at = datetime({epochMillis: toInteger(\$now_ms)}) " +
        "FOREACH (_ IN CASE WHEN \$task THEN [1] ELSE [] END | SET n:Task:Want, n.status = \$status, n.horizon = \$horizon, " +
        "n.fit = CASE WHEN \$fit = '' THEN n.fit ELSE \$fit END, n.waiting_on = CASE WHEN \$who = '' THEN n.waiting_on ELSE \$who END, " +
        "n.waiting_since = CASE WHEN \$who = '' THEN n.waiting_since ELSE datetime({epochMillis: toInteger(\$now_ms)}) END, " +
        "n.due_at = CASE WHEN \$due_ms > 0 THEN datetime({epochMillis: toInteger(\$due_ms)}) ELSE n.due_at END, " +
        "n.due_kind = CASE WHEN \$due_ms > 0 THEN 'soft' ELSE n.due_kind END) " +
        "FOREACH (_ IN CASE WHEN \$file <> '' THEN [1] ELSE [] END | SET n.file_to = \$file) " +
        "WITH n OPTIONAL MATCH (ar:Archive) WITH n, head(collect(ar)) AS ar " +
        "FOREACH (_ IN CASE WHEN \$trash AND ar IS NOT NULL THEN [1] ELSE [] END | MERGE (n)-[:IN]->(ar) SET n.status = 'discarded') " +
        "WITH n " + AUDIT

/** Spoken words in the In-Tray: a new note or task is made from them (linked FROM the words) and the words are marked sorted. */
private const val CLARIFY_SAID =
    "MATCH (e:Event {id: \$id}) " +
        "SET e.tickler_date = \$tickler, e.sorted_at = CASE WHEN \$tickler IS NULL THEN datetime({epochMillis: toInteger(\$now_ms)}) ELSE e.sorted_at END " +
        "FOREACH (_ IN CASE WHEN \$make THEN [1] ELSE [] END | " +
        "MERGE (n:Note {id: \$new_id}) ON CREATE SET n.title = left(\$title, 200), n.by = 'phone', n.visibility = coalesce(e.visibility, 'normal'), " +
        "n.created_at = datetime({epochMillis: toInteger(\$now_ms)}) " +
        "MERGE (n)-[:FROM]->(e) " +
        "FOREACH (_ IN CASE WHEN \$task THEN [1] ELSE [] END | SET n:Task:Want, n.status = \$status, n.horizon = \$horizon, " +
        "n.fit = CASE WHEN \$fit = '' THEN null ELSE \$fit END, n.waiting_on = CASE WHEN \$who = '' THEN null ELSE \$who END, " +
        "n.waiting_since = CASE WHEN \$who = '' THEN null ELSE datetime({epochMillis: toInteger(\$now_ms)}) END, " +
        "n.due_at = CASE WHEN \$due_ms > 0 THEN datetime({epochMillis: toInteger(\$due_ms)}) ELSE null END, " +
        "n.due_kind = CASE WHEN \$due_ms > 0 THEN 'soft' ELSE null END) " +
        "FOREACH (_ IN CASE WHEN \$file <> '' THEN [1] ELSE [] END | SET n.file_to = \$file)) " +
        "WITH e " + AUDIT

/** A project from the In-Tray: outcome and first action together, so it is never created stalled. The source becomes its support. */
private const val CLARIFY_PROJECT =
    "MATCH (src {id: \$id}) " +
        "MERGE (p:Project:Want:Note {id: \$project_id}) ON CREATE SET p.title = left(\$outcome, 200), p.outcome = \$outcome, p.status = 'active', " +
        "p.by = 'phone', p.visibility = 'normal', p.created_at = datetime({epochMillis: toInteger(\$now_ms)}) " +
        "MERGE (t:Task:Want:Note {id: \$task_id}) ON CREATE SET t.title = left(\$first, 200), t.status = 'active', t.horizon = 'week', " +
        "t.by = 'phone', t.visibility = 'normal', t.created_at = datetime({epochMillis: toInteger(\$now_ms)}) " +
        "MERGE (t)-[:IN]->(p) " +
        "SET src.tickler_date = null " +
        "FOREACH (_ IN CASE WHEN src:Event THEN [1] ELSE [] END | SET src.sorted_at = datetime({epochMillis: toInteger(\$now_ms)}) MERGE (p)-[:FROM]->(src)) " +
        "FOREACH (_ IN CASE WHEN NOT src:Event THEN [1] ELSE [] END | MERGE (src)-[:IN]->(p)) " +
        "WITH p " + AUDIT

/** One property on one node: a tickler, focus, the date coming off, a horizon note. */
private const val SET_PROPS =
    "MATCH (n {id: \$id}) " +
        "SET n.tickler_date = CASE WHEN \$set_tickler THEN \$tickler ELSE n.tickler_date END, " +
        "n.focus = CASE WHEN \$set_focus THEN \$focus ELSE n.focus END, " +
        "n.due_at = CASE WHEN \$unschedule THEN null ELSE n.due_at END, n.due_kind = CASE WHEN \$unschedule THEN null ELSE n.due_kind END, " +
        "n.next_nudge_at = CASE WHEN \$unschedule THEN null ELSE n.next_nudge_at END, n.horizon = CASE WHEN \$unschedule THEN 'week' ELSE n.horizon END, " +
        "n.updated_at = datetime({epochMillis: toInteger(\$now_ms)}) " +
        "WITH n " + AUDIT

/** A note or link inside a folder; a project gets its folder this way, just in time. */
private const val ADD_NOTE =
    "MATCH (f {id: \$folder}) " +
        "MERGE (n:Note {id: \$id}) ON CREATE SET n.title = left(\$title, 200), n.body = \$body, n.url = \$url, n.by = 'phone', " +
        "n.visibility = coalesce(f.visibility, 'normal'), n.created_at = datetime({epochMillis: toInteger(\$now_ms)}) " +
        "MERGE (n)-[:IN]->(f) " +
        "WITH n " + AUDIT

/** H5, H4 or H3: one note per level, kept out of the In-Tray by its kind. */
private const val SET_HORIZON =
    "MERGE (n:Note {kind: 'horizon', level: toInteger(\$level)}) ON CREATE SET n.id = \$id, n.by = 'phone', n.visibility = 'normal', " +
        "n.created_at = datetime({epochMillis: toInteger(\$now_ms)}) " +
        "SET n.title = left(\$title, 200), n.body = \$body, n.updated_at = datetime({epochMillis: toInteger(\$now_ms)}) " +
        "WITH n " + AUDIT

private fun Memory.v2Write(id: String, title: String, why: String, statement: String, params: Map<String, Any?>) {
    val now = jarvis.platform.nowMillis()
    val changeId = "v2:${SaidWords.newId()}:$now"
    val values = params.filterKeys { it !in setOf("id", "now_ms") }.entries.joinToString(", ") { "${it.key}=${it.value}" }.take(500)
    val p = JsonObject((params + mapOf("id" to id, "title" to title, "why" to why, "now_ms" to now, "change_id" to changeId, "values" to values)).mapValues { (_, v) ->
        when (v) { null -> kotlinx.serialization.json.JsonNull; is Boolean -> JsonPrimitive(v); is Number -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) }
    })
    val w = QueuedWrite(changeId, V2_KIND, statement, p, now)
    scope.launch {
        if (!settings.neo4jConfigured || !settings.graphReady) { queue.add(w); return@launch }
        try {
            graph.run(statement, p, write = true)
            refreshWorkingSet()
            refreshCatalogueIfStale(force = true)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (e is GraphException && e.unreachable) graphDownAt = now
            JarvisLog.w("V2", "write queued: ${e.message}")
            queue.add(w)
        }
    }
}

internal fun Memory.v2ClarifyImpl(itemId: String, title: String, how: V2Clarify, said: Boolean): Boolean {
    if (!enabled || itemId.isBlank()) return false
    val clock = jarvis.agent.clock
    if (how.route == "project") {
        if (how.outcome.isNullOrBlank() || how.firstAction.isNullOrBlank()) return false
        v2Write(itemId, title, "Clarified into a project", CLARIFY_PROJECT, mapOf(
            "project_id" to SaidWords.newId(), "task_id" to SaidWords.newId(), "outcome" to how.outcome.trim(), "first" to how.firstAction.trim(),
        ))
        return true
    }
    val task = how.route in setOf("do_now", "next_action", "calendar", "waiting", "someday")
    val status = when (how.route) { "do_now" -> "done"; "waiting" -> "waiting"; else -> "active" }
    val horizon = when (how.route) { "someday" -> "future"; "calendar" -> "today"; else -> "week" }
    val tickler = if (how.route == "tickler") how.whenMs?.let { clock.localDate(it) } else null
    val params = mapOf(
        "task" to task, "status" to status, "horizon" to horizon, "fit" to how.context.orEmpty(), "who" to how.who.orEmpty(),
        "due_ms" to (if (how.route == "calendar") how.whenMs ?: 0L else 0L), "file" to how.file.orEmpty(), "tickler" to tickler,
        "trash" to (how.route == "trash"), "make" to (how.route != "trash" && how.route != "tickler"), "new_id" to SaidWords.newId(),
    )
    v2Write(itemId, title, "Clarified: ${how.route}", if (said) CLARIFY_SAID else CLARIFY_NODE, params)
    return true
}

internal fun Memory.v2SetImpl(id: String, title: String, tickler: String? = null, setTickler: Boolean = false, focus: Boolean? = null, unschedule: Boolean = false) {
    v2Write(id, title, when { unschedule -> "Date taken off: a next action"; focus != null -> "Focus ${if (focus) "on" else "off"}"; else -> "Tickler ${tickler ?: "cleared"}" }, SET_PROPS, mapOf(
        "set_tickler" to setTickler, "tickler" to tickler, "set_focus" to (focus != null), "focus" to (focus ?: false), "unschedule" to unschedule,
    ))
}

internal fun Memory.v2AddNoteImpl(folderId: String, title: String, body: String?, url: String?) =
    v2Write(SaidWords.newId(), title, "Added to a folder", ADD_NOTE, mapOf("folder" to folderId, "body" to body, "url" to url))

internal fun Memory.v2SetHorizonImpl(level: Int, text: String) =
    v2Write(SaidWords.newId(), "H$level", "Horizon $level written", SET_HORIZON, mapOf("level" to level, "body" to text))

/** 87/0.3 PARA moves and Complete and extract are Gemini's: queued as reorganise changes, shown as pending. */
internal fun Memory.v2ParaImpl(id: String, title: String, kind: String, op: String, values: Map<String, String>, why: String) {
    val now = jarvis.platform.nowMillis()
    changes.add(PhoneChange("v2:$op:$id:$now", now, ChangeKind.REORG, ChangeTarget(id, kind, title), values + (PhoneChange.OP to op), why, "para"))
    recomputeView()
    schedulePhoneSend()
}

/** The PARA move waiting for Gemini on [id], as words for the screen, or null. */
internal fun Memory.v2PendingImpl(id: String): String? = changes.active().lastOrNull { it.target.id == id && it.values[PhoneChange.OP] in setOf("para_move", "complete_extract") }?.let {
    "Moving to ${it.values[PhoneChange.TO] ?: "Archive"} · waiting for Gemini"
}
