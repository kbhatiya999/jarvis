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

private fun Memory.v2Write(id: String, title: String, why: String, statement: String, params: Map<String, Any?>) {
    val now = jarvis.platform.nowMillis()
    val changeId = "v2:${SaidWords.newId()}:$now"
    val values = params.filterKeys { it !in setOf("id", "now_ms") }.entries.joinToString(", ") { "${it.key}=${it.value}" }.take(500)
    val p = JsonObject((params + mapOf("id" to id, "title" to title, "why" to why, "now_ms" to now, "change_id" to changeId, "values" to values)).mapValues { (_, v) ->
        when (v) { null -> kotlinx.serialization.json.JsonNull; is Boolean -> JsonPrimitive(v); is Number -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) }
    })
    val w = QueuedWrite(changeId, TieredWall.KIND, statement, p, now)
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
        v2Write(itemId, title, "Clarified into a project", V2Statements.CLARIFY_PROJECT, mapOf(
            "project_id" to SaidWords.newId(), "task_id" to SaidWords.newId(), "outcome" to how.outcome.trim(), "first" to how.firstAction.trim(),
        ))
        return true
    }
    val newId = SaidWords.newId()
    val task = how.route in setOf("do_now", "next_action", "calendar", "waiting", "someday")
    val status = when (how.route) { "do_now" -> "done"; "waiting" -> "waiting"; else -> "active" }
    val horizon = when (how.route) { "someday" -> "future"; "calendar" -> "today"; else -> "week" }
    val tickler = if (how.route == "tickler") how.whenMs?.let { clock.localDate(it) } else null
    val params = mapOf(
        "task" to task, "status" to status, "horizon" to horizon, "fit" to how.context.orEmpty(), "who" to how.who.orEmpty(),
        "due_ms" to (if (how.route == "calendar") how.whenMs ?: 0L else 0L), "file" to how.file.orEmpty(), "tickler" to tickler,
        "trash" to (how.route == "trash"), "make" to (how.route != "trash" && how.route != "tickler"), "new_id" to newId,
    )
    v2Write(itemId, title, "Clarified: ${how.route}", if (said) V2Statements.CLARIFY_SAID else V2Statements.CLARIFY_NODE, params)
    // reference leaves the In-Tray at once, so Gemini needs a change that tells it to file it
    how.file?.let { pillar ->
        v2ParaImpl(if (said) newId else itemId, title, "Note", "file_reference", mapOf(PhoneChange.TO to pillar), "File as reference in $pillar")
    }
    return true
}

internal fun Memory.v2SetImpl(id: String, title: String, tickler: String? = null, setTickler: Boolean = false, focus: Boolean? = null, unschedule: Boolean = false) {
    v2Write(id, title, when { unschedule -> "Date taken off: a next action"; focus != null -> "Focus ${if (focus) "on" else "off"}"; else -> "Tickler ${tickler ?: "cleared"}" }, V2Statements.SET_PROPS, mapOf(
        "set_tickler" to setTickler, "tickler" to tickler, "set_focus" to (focus != null), "focus" to (focus ?: false), "unschedule" to unschedule,
    ))
}

internal fun Memory.v2AddNoteImpl(folderId: String, title: String, body: String?, url: String?) =
    v2Write(SaidWords.newId(), title, "Added to a folder", V2Statements.ADD_NOTE, mapOf("folder" to folderId, "body" to body, "url" to url))

internal fun Memory.v2SetHorizonImpl(level: Int, text: String) =
    v2Write(SaidWords.newId(), "H$level", "Horizon $level written", V2Statements.SET_HORIZON, mapOf("level" to level, "body" to text))

/** 87/0.3 PARA moves and Complete and extract are Gemini's: queued as reorganise changes, shown as pending. */
internal fun Memory.v2ParaImpl(id: String, title: String, kind: String, op: String, values: Map<String, String>, why: String) {
    val now = jarvis.platform.nowMillis()
    changes.add(PhoneChange("v2:$op:$id:$now", now, ChangeKind.REORG, ChangeTarget(id, kind, title), values + (PhoneChange.OP to op), why, "para"))
    recomputeView()
    schedulePhoneSend()
}

/** The PARA move waiting for Gemini on [id], as words for the screen, or null. */
internal fun Memory.v2PendingImpl(id: String): String? = changes.active().lastOrNull { it.target.id == id && it.values[PhoneChange.OP] in setOf("para_move", "complete_extract", "file_reference") }?.let {
    "Moving to ${it.values[PhoneChange.TO] ?: "Archive"} · waiting for Gemini"
}
