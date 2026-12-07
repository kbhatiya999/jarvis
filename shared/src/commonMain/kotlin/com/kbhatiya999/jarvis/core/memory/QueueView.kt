package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText
import com.kbhatiya999.jarvis.core.memory.local.Transport

/**
 * 40/3.1 What is queued for Gemini, as a list: the same sources `Memory.backlog()` counts and Hand over sends ([GeminiBacklog.of]): the talks waiting ([ChangesReady.Ready], and the Captures the graph
 * holds beyond those the phone knows), the phone's changes Gemini must apply ([PhoneChange.forGemini]) and the requests in the tray (the talk and phone-change requests are not counted twice, as in
 * `backlog()`). Pure: the queue strip above the bottom bar draws it; it never hands anything over.
 */
object QueueView {
    enum class Kind(val label: String) { TALK("Talk"), CHANGE("Change"), REQUEST("Request") }

    /** What the person can do to an entry from the strip: nothing, take a phone change back, or drop a tray request. */
    enum class Action { NONE, UNDO, DROP }

    /** One line. [id] is the change id (UNDO), the tray id (DROP) or the Capture id (talk). [n] is how many items the line stands for (the graph's other talks are one line). */
    data class Entry(val kind: Kind, val id: String, val text: String, val at: Long, val action: Action, val n: Int = 1)

    data class View(
        val entries: List<Entry>,
        val splitNotice: String? = null,
        val failedWrites: Int = 0,
        val skillWarning: String? = null,
        val memoryWarning: String? = null,
    ) {
        /** The number the strip shows: the card's talks + the phone's changes + requests. */
        val count: Int get() = entries.sumOf { it.n }
        val any: Boolean get() = count > 0
        fun title(): String = "Queued for Gemini: $count"
    }

    /**
     * [graphWaiting] is the graph's count of Captures still waiting ([GeminiBacklog.of]: the talks are the larger of it and the phone's list); the part the phone cannot name is one line.
     * Entries are oldest first. [describe] words a time ("today 14:00") for a phone change.
     */
    fun of(
        ready: List<ChangesReady.Ready>,
        changes: List<PhoneChange>,
        tray: List<TrayItem>,
        graphWaiting: Int = 0,
        graphOldestMs: Long? = null,
        describe: (Long) -> String = { it.toString() },
        handedOverReady: List<ChangesReady.Ready> = emptyList(),
        splitNotice: String? = null,
        failedWrites: Int = 0,
        skillWarning: String? = null,
        memoryWarning: String? = null,
    ): View {
        val talks = ready.map { Entry(Kind.TALK, it.capture, talkText(it), it.at, Action.NONE) }
        val readyIds = ready.mapTo(HashSet()) { it.capture }
        val preservedLimit = (graphWaiting - ready.size).coerceAtLeast(0)
        val preserved = if (preservedLimit > 0 && handedOverReady.isNotEmpty()) {
            handedOverReady.filterNot { it.capture in readyIds }
                .distinctBy { it.capture }
                .sortedBy { it.at }
                .take(preservedLimit)
                .map { Entry(Kind.TALK, it.capture, talkText(it), it.at, Action.NONE) }
        } else {
            emptyList()
        }
        val unnamed = (graphWaiting - ready.size - preserved.size).coerceAtLeast(0)
        val more = if (unnamed > 0) listOf(Entry(Kind.TALK, "graph", "$unnamed more in your memory's inbox", graphOldestMs ?: 0L, Action.NONE, unnamed)) else emptyList()
        val phone = changes.filter { it.forGemini }.map {
            Entry(Kind.CHANGE, it.id, PhoneChangeText.describe(it, describe).replaceFirstChar { c -> c.uppercase() }, it.at, if (undoable(it)) Action.UNDO else Action.NONE)
        }
        val requests = tray.filterNot { it.text.startsWith(ChangesReady.REQUEST) || it.text.startsWith(Memory.PHONE_REQUEST) }
            .map { Entry(Kind.REQUEST, it.id, it.text.replace('\n', ' ').take(90), it.at, Action.DROP) }
        return View(
            (talks + preserved + more + phone + requests).sortedBy { it.at },
            splitNotice = splitNotice,
            failedWrites = failedWrites,
            skillWarning = skillWarning,
            memoryWarning = memoryWarning,
        )
    }

    /** The same rule as Today's Undo: still unsent, travels as a PhoneChange and not in the outbox. */
    fun undoable(c: PhoneChange) = c.status == ChangeStatus.UNSENT && c.transport == Transport.PHONE_CHANGE && !c.queued

    private fun talkText(r: ChangesReady.Ready) = if (r.changes > 0) "A talk, ${r.changes} change${if (r.changes == 1) "" else "s"} drafted" else "A talk to file"
}
