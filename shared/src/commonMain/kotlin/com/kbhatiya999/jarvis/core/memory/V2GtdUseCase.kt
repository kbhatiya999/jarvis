package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.domain.CommandResult
import com.kbhatiya999.jarvis.domain.V2GtdCommandPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** How an In-Tray item is clarified. [file] is a PARA pillar for reference that Gemini files; [whenMs] a date for a calendar entry or tickler. */
data class V2Clarify(
    val route: String, val context: String? = null, val whenMs: Long? = null, val who: String? = null,
    val outcome: String? = null, val firstAction: String? = null, val file: String? = null,
)

/**
 * 131/1.1 v2 GTD direct writes (clarify, tickler, focus, unschedule, folder note, horizon) and PARA change queueing.
 * Extracted from `V2Ops.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class V2GtdUseCase(
    private val v2Commands: V2GtdCommandPort,
    private val changes: PhoneChangeLog,
    private val enabled: () -> Boolean,
    private val isGraphReady: () -> Boolean,
    private val now: () -> Long,
    private val scope: () -> CoroutineScope,
    private val clock: () -> AgentClock,
    private val refreshWorkingSet: suspend () -> WorkingSet?,
    private val refreshCatalogueForce: suspend () -> Unit,
    private val onGraphUnreachable: (Long) -> Unit,
    private val recomputeView: () -> Unit,
    private val schedulePhoneSend: () -> Unit,
) {
    private fun runV2Command(
        send: suspend (changeId: String, nowMs: Long, sendNow: Boolean) -> CommandResult,
    ) {
        val at = now()
        val changeId = "v2:${SaidWords.newId()}:$at"
        scope().launch {
            val sendNow = isGraphReady()
            when (val res = send(changeId, at, sendNow)) {
                is CommandResult.Applied -> {
                    refreshWorkingSet()
                    refreshCatalogueForce()
                }
                is CommandResult.Queued -> if (sendNow) {
                    if (res.unreachable) onGraphUnreachable(at)
                    JarvisLog.w("V2", "write queued: ${res.errorMessage}")
                }
                CommandResult.NotFound, CommandResult.Refused, is CommandResult.Failed -> Unit
            }
        }
    }

    fun clarify(itemId: String, title: String, how: V2Clarify, said: Boolean): Boolean {
        if (!enabled() || itemId.isBlank()) return false
        val c = clock()
        if (how.route == "project") {
            if (how.outcome.isNullOrBlank() || how.firstAction.isNullOrBlank()) return false
            val projectId = SaidWords.newId()
            val taskId = SaidWords.newId()
            val outcome = how.outcome.trim()
            val firstAction = how.firstAction.trim()
            runV2Command { changeId, nowMs, sendNow ->
                v2Commands.clarifyProject(
                    changeId = changeId,
                    sourceId = itemId,
                    title = title,
                    why = "Clarified into a project",
                    projectId = projectId,
                    taskId = taskId,
                    outcome = outcome,
                    firstAction = firstAction,
                    nowMs = nowMs,
                    sendNow = sendNow,
                )
            }
            return true
        }
        val newId = SaidWords.newId()
        val task = how.route in setOf("do_now", "next_action", "calendar", "waiting", "someday")
        val status = when (how.route) { "do_now" -> "done"; "waiting" -> "waiting"; else -> "active" }
        val horizon = when (how.route) { "someday" -> "future"; "calendar" -> "today"; else -> "week" }
        val tickler = if (how.route == "tickler") how.whenMs?.let { c.localDate(it) } else null
        val fit = how.context.orEmpty()
        val who = how.who.orEmpty()
        val wakeMs = if (how.route == "waiting") how.whenMs ?: 0L else 0L
        val dueMs = if (how.route == "calendar") how.whenMs ?: 0L else 0L
        val file = how.file.orEmpty()
        val trash = how.route == "trash"
        val make = how.route != "trash" && how.route != "tickler"
        val why = "Clarified: ${how.route}"
        runV2Command { changeId, nowMs, sendNow ->
            if (said) {
                v2Commands.clarifySaid(
                    changeId = changeId,
                    eventId = itemId,
                    title = title,
                    why = why,
                    task = task,
                    status = status,
                    horizon = horizon,
                    fit = fit,
                    who = who,
                    dueMs = dueMs,
                    file = file,
                    tickler = tickler,
                    trash = trash,
                    make = make,
                    newId = newId,
                    nowMs = nowMs,
                    sendNow = sendNow,
                    wakeMs = wakeMs,
                )
            } else {
                v2Commands.clarifyNode(
                    changeId = changeId,
                    itemId = itemId,
                    title = title,
                    why = why,
                    task = task,
                    status = status,
                    horizon = horizon,
                    fit = fit,
                    who = who,
                    dueMs = dueMs,
                    file = file,
                    tickler = tickler,
                    trash = trash,
                    make = make,
                    newId = newId,
                    nowMs = nowMs,
                    sendNow = sendNow,
                    wakeMs = wakeMs,
                )
            }
        }
        // reference leaves the In-Tray at once, so Gemini needs a change that tells it to file it
        how.file?.let { pillar ->
            para(if (said) newId else itemId, title, "Note", "file_reference", mapOf(PhoneChange.TO to pillar), "File as reference in $pillar")
        }
        return true
    }

    fun set(id: String, title: String, tickler: String? = null, setTickler: Boolean = false, focus: Boolean? = null, unschedule: Boolean = false) {
        val why = when { unschedule -> "Date taken off: a next action"; focus != null -> "Focus ${if (focus) "on" else "off"}"; else -> "Tickler ${tickler ?: "cleared"}" }
        runV2Command { changeId, nowMs, sendNow ->
            v2Commands.setItemProperties(
                changeId = changeId,
                itemId = id,
                title = title,
                why = why,
                setTickler = setTickler,
                tickler = tickler,
                setFocus = focus != null,
                focus = focus ?: false,
                unschedule = unschedule,
                nowMs = nowMs,
                sendNow = sendNow,
            )
        }
    }

    fun addNote(folderId: String, title: String, body: String?, url: String?) {
        val noteId = SaidWords.newId()
        runV2Command { changeId, nowMs, sendNow ->
            v2Commands.addFolderNote(
                changeId = changeId,
                noteId = noteId,
                folderId = folderId,
                title = title,
                why = "Added to a folder",
                body = body,
                url = url,
                nowMs = nowMs,
                sendNow = sendNow,
            )
        }
    }

    fun setHorizon(level: Int, text: String) {
        val noteId = SaidWords.newId()
        runV2Command { changeId, nowMs, sendNow ->
            v2Commands.setHorizonLevel(
                changeId = changeId,
                noteId = noteId,
                level = level,
                text = text,
                nowMs = nowMs,
                sendNow = sendNow,
            )
        }
    }

    /** 87/0.3 PARA moves and Complete and extract are Gemini's: queued as reorganise changes, shown as pending. */
    fun para(id: String, title: String, kind: String, op: String, values: Map<String, String>, why: String) {
        val at = now()
        changes.add(PhoneChange("v2:$op:$id:$at", at, ChangeKind.REORG, ChangeTarget(id, kind, title), values + (PhoneChange.OP to op), why, "para"))
        recomputeView()
        schedulePhoneSend()
    }

    /** The PARA move waiting for Gemini on [id], as words for the screen, or null. */
    fun pending(id: String): String? = changes.active().lastOrNull { it.target.id == id && it.values[PhoneChange.OP] in setOf("para_move", "complete_extract", "file_reference") }?.let {
        "Moving to ${it.values[PhoneChange.TO] ?: "Archive"} · waiting for Gemini"
    }
}
