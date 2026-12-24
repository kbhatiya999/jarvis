package com.kbhatiya999.jarvis.living

import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.domain.Letter
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 145/40.50 Reads today's phone copy into [Letter.Entry] rows for Piece A (docs/design-v2/17-first-piece.md, A3).
 * Sends nothing to any model. Uses the existing catalogue, calendar, V2 reads, queue view, pending phone reminders,
 * and local search.
 */
internal object NoteSource {
    /** Plain list of what the phone's copy leaves out so "See all" never promises completeness it does not have. */
    const val LEFT_OUT =
        "What this copy leaves out: vault items, :Legacy nodes, untitled items, anything past the 5,000-item catalogue cap, " +
            "note bodies for non-normal/non-Note items (and text past 500 characters), owner names (not stored on the catalogue entry), " +
            "and unsent or untranscribed items newer than the last read."

    data class Snapshot(
        val entries: List<Letter.Entry>,
        val readAtLabel: String,
        val syncSummary: String?,
        val leftOut: String = LEFT_OUT,
    )

    fun load(jarvis: Jarvis, host: LivingHost): Snapshot {
        val nowMs = System.currentTimeMillis()
        val todayIso = todayIso()
        val seen = HashSet<String>()
        val entries = ArrayList<Letter.Entry>()

        fun addUnique(entry: Letter.Entry) {
            if (seen.add(entry.id)) entries.add(entry)
        }

        // 1. Today: calendar appointments, hard deadlines, due tasks, missed hard deadlines, and pending phone reminders.
        val day = host.reads.calendarDay(todayIso)
        day.appointments.sortedBy { it.startMin }.forEach { a ->
            addUnique(Letter.Entry(id = a.id, title = a.title, section = Letter.Section.TODAY, detail = "Appointment", time = hhmm(a.startMin)))
        }
        day.missedHardDeadlines.forEach { d ->
            addUnique(Letter.Entry(id = d.id, title = d.title, section = Letter.Section.TODAY, detail = "Still open"))
        }
        day.hardDeadlines.forEach { d ->
            addUnique(Letter.Entry(id = d.id, title = d.title, section = Letter.Section.TODAY, detail = "Due today"))
        }
        day.dueTasks.forEach { d ->
            addUnique(Letter.Entry(id = d.id, title = d.title, section = Letter.Section.TODAY, detail = "Due today"))
        }
        jarvis.agent.timedReminders.pending().forEach { r ->
            val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(r.at))
            val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(r.at))
            val sec = if (dayFmt <= todayIso) Letter.Section.TODAY else Letter.Section.COMING
            val detail = if (dayFmt <= todayIso) "Phone reminder" else "Phone reminder · ${formatDay(r.at)}"
            addUnique(Letter.Entry(id = "rem:${r.id}", title = r.text, section = sec, detail = detail, time = timeFmt))
        }

        // 2. Coming: upcoming calendar warnings (next window).
        day.warnings.forEach { w ->
            addUnique(
                Letter.Entry(
                    id = "warn:${w.id}",
                    title = w.title,
                    section = Letter.Section.COMING,
                    detail = if (w.daysUntil <= 1) "Tomorrow" else "In ${w.daysUntil} days",
                    time = w.dueDateIso,
                ),
            )
        }

        // 3. Waiting.
        LivingV2.reads.waitingItems().forEach { w ->
            val detail = w.who?.takeIf { it.isNotBlank() }?.let { "Waiting on $it" } ?: "Waiting"
            addUnique(Letter.Entry(id = w.id, title = w.title, section = Letter.Section.WAITING, detail = detail))
        }

        // 4. Not yet decided: In-Tray items.
        LivingV2.reads.trayItems().forEach { t ->
            addUnique(Letter.Entry(id = t.id, title = t.title, section = Letter.Section.UNDECIDED, detail = t.detail ?: "In-tray"))
        }

        // 5. Stuck: stalled projects (no next action, waiting-for, or coming date).
        LivingV2.reads.projectIndex().filter { it.stalled }.forEach { p ->
            addUnique(Letter.Entry(id = p.id, title = p.title, section = Letter.Section.STUCK, detail = p.area?.let { "Stuck · $it" } ?: "No next step"))
        }

        // 6. Catalogue items: remaining active tasks/projects/notes -> Saved; done/dropped/archived -> Finished.
        val catalogue: List<CatalogueEntry> = jarvis.app.tray.livingCatalogue()
        catalogue.forEach { e ->
            if (e.visibility == "vault") return@forEach
            val status = e.status?.lowercase()
            val isFinished = e.archived || status in setOf("done", "dropped", "declined", "lapsed")
            when {
                isFinished -> addUnique(
                    Letter.Entry(
                        id = e.id,
                        title = e.title,
                        section = Letter.Section.FINISHED,
                        detail = if (e.archived) "Archived" else e.status,
                    ),
                )
                "Task" in e.kinds || "Routine" in e.kinds -> {
                    val sec = if (e.dueMs != null && e.dueMs > nowMs) Letter.Section.COMING else Letter.Section.SAVED
                    addUnique(
                        Letter.Entry(
                            id = e.id,
                            title = e.title,
                            section = sec,
                            detail = e.home ?: e.fit ?: e.kinds.firstOrNull(),
                            time = e.dueMs?.let { formatDay(it) },
                        ),
                    )
                }
                else -> addUnique(
                    Letter.Entry(
                        id = e.id,
                        title = e.title,
                        section = Letter.Section.SAVED,
                        detail = e.home ?: e.kinds.firstOrNull() ?: "Note",
                    ),
                )
            }
        }

        // Queue status summary (read-only, no model call).
        val qv = jarvis.app.shell.queueView()
        val syncSummary = buildList {
            if (qv.reviewCount > 0) add("${qv.reviewCount} waiting for your review")
            if (qv.count > 0) add("${qv.count} queued to send")
            if (qv.failedWrites > 0) add("${qv.failedWrites} failed write${if (qv.failedWrites == 1) "" else "s"}")
        }.takeIf { it.isNotEmpty() }?.joinToString(" · ")

        val catReadAt = jarvis.app.shell.catalogue.value.readAt
        val wsReadAt = jarvis.app.shell.workingSet.value?.readAt ?: 0L
        val lastRead = maxOf(catReadAt, wsReadAt)
        val readAtLabel = if (lastRead > 0L) {
            "Copy last read ${SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(lastRead))}"
        } else {
            "Copy has not been read from the database yet"
        }

        return Snapshot(entries = entries, readAtLabel = readAtLabel, syncSummary = syncSummary)
    }

    /** Reuses on-phone search ([Memory.searchHere]) to jump inside See all when the user types a query. */
    fun searchIds(jarvis: Jarvis, query: String): Set<String> {
        val q = query.trim()
        if (q.isEmpty()) return emptySet()
        return jarvis.memory.searchHere(q, privateAllowed = true, limit = 50)
            .mapNotNull { it.doc.id }
            .toSet()
    }

    private fun todayIso(): String = Calendar.getInstance().let {
        "%04d-%02d-%02d".format(it.get(Calendar.YEAR), it.get(Calendar.MONTH) + 1, it.get(Calendar.DAY_OF_MONTH))
    }

    private fun hhmm(min: Int): String = "%d:%02d".format(min / 60, min % 60)

    private fun formatDay(ms: Long): String = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(ms))
}
