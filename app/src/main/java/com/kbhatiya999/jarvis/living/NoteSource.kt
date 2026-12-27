package com.kbhatiya999.jarvis.living

import com.kbhatiya999.jarvis.PhoneFaint
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.searchHereAsync
import com.kbhatiya999.jarvis.domain.Faint
import com.kbhatiya999.jarvis.domain.Letter
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 145/40.50 Reads today's phone copy into [Letter.Entry] rows for Piece A (docs/design-v2/17-first-piece.md, A3).
 * Sends nothing to any model. Uses the existing catalogue, calendar, V2 reads, queue view, pending/missed phone
 * reminders, unsent inbox notes, and local async search.
 */
internal object NoteSource {
    /** Plain list of what the phone's copy leaves out so "See all" never promises completeness it does not have. */
    const val LEFT_OUT =
        "What this copy leaves out: vault items, :Legacy nodes, untitled items, anything past the 5,000-item catalogue cap, " +
            "note bodies for non-normal/non-Note items (and text past 500 characters), owner names (not stored on the catalogue entry), " +
            "and untranscribed audio newer than the last read."

    data class Snapshot(
        val entries: List<Letter.Entry>,
        val faintItems: List<Faint.Item>,
        val unconfirmedCount: Int,
        val readAtLabel: String,
        val syncSummary: String?,
        val leftOut: String = LEFT_OUT,
    )

    /** Main-thread snapshot of all graph/UI reads so [build] can run safely on [kotlinx.coroutines.Dispatchers.Default]. */
    data class RawInput(
        val nowMs: Long,
        val todayIso: String,
        val day: CalendarDaySnapshot,
        val waiting: List<WaitingItem>,
        val tray: List<TrayItem>,
        val inboxRows: List<ListRow>,
        val stalledProjects: List<ProjectIndexRow>,
        val catalogue: List<CatalogueEntry>,
        val reminders: List<TimedReminders.Reminder>,
        val queueSummary: String?,
        val readAtLabel: String,
        val locked: Boolean,
    )

    /** Capture all main-thread-only state before leaving the main thread. */
    fun capture(jarvis: Jarvis, host: LivingHost, locked: Boolean, letGo: Set<String> = emptySet()): RawInput {
        val nowMs = System.currentTimeMillis()
        val todayIso = todayIso()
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
        return RawInput(
            nowMs = nowMs,
            todayIso = todayIso,
            day = host.reads.calendarDay(todayIso),
            waiting = LivingV2.reads.waitingItems(),
            tray = LivingV2.reads.trayItems(),
            inboxRows = host.reads.list(ListKind.INBOX).sections.flatMap { it.rows }.filter { it.id.startsWith("inbox:") },
            stalledProjects = LivingV2.reads.projectIndex().filter { it.stalled },
            catalogue = jarvis.app.tray.livingCatalogue(),
            // 148/8.2 reminders let go by a yes are not on the note either
            reminders = jarvis.agent.timedReminders.items.value.filterNot { it.id in letGo },
            queueSummary = syncSummary,
            readAtLabel = readAtLabel,
            locked = locked,
        )
    }

    fun load(jarvis: Jarvis, host: LivingHost, locked: Boolean = false, faintItems: List<Faint.Item> = emptyList()): Snapshot =
        build(capture(jarvis, host, locked), faintItems)

    /** Pure background build from a pre-captured [RawInput] snapshot. */
    fun build(raw: RawInput, faintItems: List<Faint.Item>): Snapshot {
        val nowMs = raw.nowMs
        val todayIso = raw.todayIso
        val locked = raw.locked
        val seen = HashSet<String>()
        val entries = ArrayList<Letter.Entry>()
        val catalogue = raw.catalogue
        val catById = catalogue.associateBy { it.id }
        val visibilityById = catalogue.associate { it.id to it.visibility }

        fun maskIfLocked(entry: Letter.Entry, visibility: String?): Letter.Entry {
            if (!locked) return entry
            val sensitive = PrivacyPolicy.isSensitive(visibility, entry.title, entry.detail.orEmpty())
            return if (sensitive) entry.copy(title = "Important reminder", detail = "Locked") else entry
        }

        fun addUnique(entry: Letter.Entry, visibility: String? = visibilityById[entry.id], checkId: String = entry.id) {
            val decision = com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.checkById(checkId, catById, nowMs, entry.title)
            if (!decision.show) return
            val withCtx = if (decision.ringSuffix.isNotEmpty()) {
                val baseDetail = entry.detail.orEmpty()
                val newDetail = if (baseDetail.isBlank()) decision.ringSuffix else "$baseDetail ${decision.ringSuffix}"
                entry.copy(detail = newDetail)
            } else {
                entry
            }
            if (seen.add(withCtx.id)) entries.add(maskIfLocked(withCtx, visibility))
        }

        // 1. Today: calendar appointments, hard deadlines, due tasks, missed hard deadlines, and pending/missed phone reminders.
        val day = raw.day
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
        raw.reminders
            .filter { it.status == TimedReminders.Status.PENDING || it.status == TimedReminders.Status.MISSED }
            .sortedBy { it.at }
            .forEach { r ->
                val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(r.at))
                val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(r.at))
                val missed = r.status == TimedReminders.Status.MISSED
                val sec = if (missed || dayFmt <= todayIso) Letter.Section.TODAY else Letter.Section.COMING
                val detail = when {
                    missed -> "Missed reminder"
                    dayFmt <= todayIso -> "Phone reminder"
                    else -> "Phone reminder · ${formatDay(r.at)}"
                }
                // Never collapse distinct "kept" reminders into one entry.
                val realId = r.aboutId?.takeIf { it.isNotBlank() && it != "kept" } ?: "rem:${r.id}"
                addUnique(Letter.Entry(id = realId, title = r.text, section = sec, detail = detail, time = timeFmt), checkId = r.aboutId?.takeIf { it.isNotBlank() && it != "kept" } ?: realId)
            }

        // 2. Coming: upcoming calendar warnings (deduped on real item id).
        day.warnings.forEach { w ->
            addUnique(
                Letter.Entry(
                    id = w.id,
                    title = w.title,
                    section = Letter.Section.COMING,
                    detail = if (w.daysUntil <= 1) "Tomorrow" else "In ${w.daysUntil} days",
                    time = w.dueDateIso,
                ),
            )
        }

        // 3. Waiting.
        raw.waiting.forEach { w ->
            val detail = w.who?.takeIf { it.isNotBlank() }?.let { "Waiting on $it" } ?: "Waiting"
            addUnique(Letter.Entry(id = w.id, title = w.title, section = Letter.Section.WAITING, detail = detail))
        }

        // 4. Not yet decided: In-Tray items plus unsent phone-only notes (inbox: rows dropped by trayItems()).
        raw.tray.forEach { t ->
            addUnique(Letter.Entry(id = t.id, title = t.title, section = Letter.Section.UNDECIDED, detail = t.detail ?: "In-tray"))
        }
        raw.inboxRows.forEach { r ->
            addUnique(
                Letter.Entry(
                    id = r.id,
                    title = r.title,
                    section = Letter.Section.UNDECIDED,
                    detail = r.detail ?: "Unsent phone note",
                ),
                visibility = "private",
            )
        }

        // 5. Stuck: stalled projects (no next action, waiting-for, or coming date).
        raw.stalledProjects.forEach { p ->
            addUnique(Letter.Entry(id = p.id, title = p.title, section = Letter.Section.STUCK, detail = p.area?.let { "Stuck · $it" } ?: "No next step"))
        }

        // 6. Catalogue items: finished -> Finished; future appointments & dated items/projects -> Coming; else Saved.
        catalogue.forEach { e ->
            if (e.visibility == "vault") return@forEach
            val status = e.status?.lowercase()
            val isFinished = e.archived || status in setOf("done", "dropped", "declined", "lapsed")
            val futureMs = listOfNotNull(e.startsMs, e.dueMs).filter { it > nowMs }.minOrNull()
            when {
                isFinished -> addUnique(
                    Letter.Entry(
                        id = e.id,
                        title = e.title,
                        section = Letter.Section.FINISHED,
                        detail = if (e.archived) "Archived" else e.status,
                    ),
                    visibility = e.visibility,
                )
                futureMs != null -> addUnique(
                    Letter.Entry(
                        id = e.id,
                        title = e.title,
                        section = Letter.Section.COMING,
                        detail = e.home ?: e.fit ?: e.kinds.firstOrNull(),
                        time = formatDay(futureMs),
                    ),
                    visibility = e.visibility,
                )
                else -> addUnique(
                    Letter.Entry(
                        id = e.id,
                        title = e.title,
                        section = Letter.Section.SAVED,
                        detail = e.home ?: e.fit ?: e.kinds.firstOrNull() ?: "Note",
                    ),
                    visibility = e.visibility,
                )
            }
        }

        // 0. Faint items kept on this phone (never deleted; included in See all and counted when unconfirmed).
        val visibleFaint = if (locked) {
            faintItems.map { item ->
                val sensitive = item.keepHere || PrivacyPolicy.isSensitive(null, item.words)
                if (sensitive) item.copy(words = "Important reminder, not confirmed", dateLabel = null) else item
            }
        } else {
            faintItems
        }
        visibleFaint.forEach { item ->
            val sec = when (item.state) {
                Faint.State.NOT_DOING -> Letter.Section.FINISHED
                Faint.State.FAINT, Faint.State.YES -> item.dateMs.let { due ->
                    when {
                        due == null -> Letter.Section.SAVED
                        due <= nowMs -> Letter.Section.TODAY
                        else -> Letter.Section.COMING
                    }
                }
            }
            val detail = buildList {
                if (item.state == Faint.State.NOT_DOING) add("Kept (not doing it)")
                else if (item.state == Faint.State.FAINT) add("Not confirmed")
                if (item.keepHere) add("Keep here")
                add(item.source)
            }.joinToString(" · ")
            entries.add(
                Letter.Entry(
                    id = item.id,
                    title = item.words,
                    section = sec,
                    detail = detail,
                    time = item.dateLabel,
                    faint = item.state == Faint.State.FAINT,
                ),
            )
            seen.add(item.id)
        }

        return Snapshot(
            entries = entries,
            faintItems = visibleFaint,
            unconfirmedCount = Faint.unconfirmedCount(faintItems),
            readAtLabel = raw.readAtLabel,
            syncSummary = raw.queueSummary,
        )
    }

    /** Reuses off-main-thread search ([searchHereAsync]) to jump inside See all when the user types a query. */
    suspend fun searchIdsAsync(jarvis: Jarvis, query: String, privateAllowed: Boolean): Set<String> {
        val q = query.trim()
        if (q.isEmpty()) return emptySet()
        return jarvis.memory.searchHereAsync(q, privateAllowed = privateAllowed, limit = 50)
            .mapNotNull { it.doc.id }
            .toSet()
    }

    private fun todayIso(): String = Calendar.getInstance().let {
        "%04d-%02d-%02d".format(it.get(Calendar.YEAR), it.get(Calendar.MONTH) + 1, it.get(Calendar.DAY_OF_MONTH))
    }

    private fun hhmm(min: Int): String = "%d:%02d".format(min / 60, min % 60)

    private fun formatDay(ms: Long): String = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(ms))
}
