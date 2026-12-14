package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 86/2.1 What counts as a change of plan made somewhere else (Gemini, another device): an appointment today added, moved or cancelled,
 * or a hard deadline added or brought forward. Deadlines and appointments arriving are the alarms' job, not this one's.
 */
object PlanChanges {
    const val PER_DAY = 5

    data class Change(val id: String, val title: String, val words: String)

    /** [today] is true for a time on today's local date. [own] are ids the owner changed on this phone: they are not news. */
    fun between(before: WorkingSet, after: WorkingSet, today: (Long) -> Boolean, own: Set<String>): List<Change> {
        val out = mutableListOf<Change>()
        fun shown(title: String, visibility: String) = if (visibility == "private") "A private item" else title
        val was = before.appointments.filter { it.id != null }.associateBy { it.id!! }
        val now = after.appointments.filter { it.id != null }.associateBy { it.id!! }
        now.forEach { (id, a) ->
            val old = was[id]
            val at = a.atMs ?: return@forEach
            if (old == null && today(at)) out += Change(id, shown(a.title, a.visibility), "added today")
            else if (old?.atMs != null && old.atMs != at && (today(at) || today(old.atMs!!))) out += Change(id, shown(a.title, a.visibility), "moved")
        }
        was.forEach { (id, a) -> if (id !in now && a.atMs?.let(today) == true) out += Change(id, shown(a.title, a.visibility), "cancelled") }
        val deadlines = before.deadlines.filter { it.hard }.associateBy { it.id }
        after.deadlines.filter { it.hard }.forEach { d ->
            val old = deadlines[d.id]
            val due = d.dueMs ?: return@forEach
            if (old == null) out += Change(d.id, shown(d.title, d.visibility), "new hard deadline")
            else if (old.dueMs != null && due < old.dueMs!!) out += Change(d.id, shown(d.title, d.visibility), "deadline brought forward")
        }
        return out.filter { it.id !in own }
    }
}
