package com.kbhatiya999.jarvis.living

/*
 * 84/1.5 What the living UI reads and writes. Step 1 ships the stand-in below so every lane can build its screens at once;
 * lane 5A (84/6.1) puts the real phone copy behind [LivingData.reads] and [LivingData.actions]. Screens only talk to these two.
 */

/** 87/1.1 The four tabs (docs/ui-design/requirements.md v2). Coach stays reachable as a page. */
enum class Workspace { CALENDAR, ENGAGE, PARA, HORIZONS }

/** The lists Lists opens (84/4.1 draws them all with one list design). [REFERENCE] is retired (92/3.31). */
enum class ListKind(val title: String) {
    INBOX("Inbox"), NEXT_ACTIONS("Next actions"), CALENDAR("Calendar"), WAITING("Waiting"),
    HORIZONS("Horizons"), REVIEW("Weekly review"),
    // 92/3.31 retired from navigation; kept so existing code/tests compile
    REFERENCE("Reference"),
}

/** Where the work layer is. Saved as [key] so a rotation or fold keeps the place. */
sealed interface LivingRoute {
    val key: String
    /** 117/1.1 Coach home screen (start route): large persona, subtitles, one Needs-you item, orb. */
    data object Home : LivingRoute { override val key = "home" }
    data object Calendar : LivingRoute { override val key = "calendar" }
    data object Engage : LivingRoute { override val key = "engage" }
    data object Para : LivingRoute { override val key = "para" }
    data object Horizons : LivingRoute { override val key = "horizons" }
    /** 87/3.1 Full screen: one capture at a time. */
    data object InTray : LivingRoute { override val key = "intray" }
    data class Area(val id: String) : LivingRoute { override val key = "area:$id" }
    data object Coach : LivingRoute { override val key = "coach" }
    data object Search : LivingRoute { override val key = "search" }
    data class List(val kind: ListKind) : LivingRoute { override val key = "list:${kind.name}" }
    data class Project(val id: String) : LivingRoute { override val key = "project:$id" }
    data object Handover : LivingRoute { override val key = "handover" }
    data object Review : LivingRoute { override val key = "review" }
    data object DayPlan : LivingRoute { override val key = "dayplan" }
    data object Journal : LivingRoute { override val key = "journal" }
    /** 92/2.3 Reflect: every active GTD project, flat (not PARA folders). */
    data object Projects : LivingRoute { override val key = "projects" }
    /** 92/2.3 Reflect: Someday / Maybe on its own. */
    data object Someday : LivingRoute { override val key = "someday" }
    /** 145/40.50 Piece A: rule-written letter and See all behind the First piece switch. */
    data object Note : LivingRoute { override val key = "note" }
    data class Item(val id: String) : LivingRoute { override val key = "item:$id" }

    /** A page over a workspace: Back leaves it. */
    val isPage: Boolean get() = this != Home && this != Calendar && this != Engage && this != Para && this != Horizons

    /** 87 In-Tray and Weekly Review fill the screen: no tabs, and the strip only captures. */
    val fullScreen: Boolean get() = this == InTray || this == Review

    val workspace: Workspace get() = when (this) {
        Home, Calendar, DayPlan, Handover, InTray, Note -> Workspace.CALENDAR
        Para, is Area, is Project -> Workspace.PARA
        Horizons, Review, Projects, Someday -> Workspace.HORIZONS
        else -> Workspace.ENGAGE
    }

    companion object {
        fun of(key: String?): LivingRoute = when {
            key == null || key == "home" -> Home
            key == "calendar" || key == "today" -> Calendar
            key == "engage" || key == "lists" || key == "explore" -> Engage
            key == "para" || key == "areas" -> Para
            key == "horizons" -> Horizons
            key == "intray" || key == "inbox" -> InTray
            key.startsWith("area:") -> Area(key.removePrefix("area:"))
            key == "coach" -> Coach
            key == "search" -> Search
            key == "handover" -> Handover
            key == "review" -> Review
            key == "dayplan" -> DayPlan
            key == "journal" -> Journal
            key == "projects" -> Projects
            key == "someday" -> Someday
            key == "note" -> Note
            key.startsWith("item:") -> Item(key.removePrefix("item:"))
            // 92/3.31 Reference list is retired; coerce any saved list:REFERENCE route to Para
            key == "list:${ListKind.REFERENCE.name}" -> Para
            key.startsWith("list:") -> runCatching { List(ListKind.valueOf(key.removePrefix("list:"))) }.getOrDefault(Engage)
            key.startsWith("project:") -> Project(key.removePrefix("project:"))
            else -> Home
        }
        fun of(w: Workspace): LivingRoute = when (w) {
            Workspace.CALENDAR -> Calendar
            Workspace.ENGAGE -> Engage
            Workspace.PARA -> Para
            Workspace.HORIZONS -> Horizons
        }
    }
}

data class TaskRow(
    val id: String, val title: String, val detail: String? = null, val dueMs: Long? = null,
    val hard: Boolean = false, val fit: String? = null, val kind: String = "Task", val projectId: String? = null,
)

/** Bad days: offline, signed out, how much waits to sync. */
data class SyncStatus(val offline: Boolean = false, val signedOut: Boolean = false, val queued: Int = 0, val changed: Int = 0)

data class CalendarAppointmentRow(
    val id: String,
    val title: String,
    val occurrenceStartMs: Long,
    val occurrenceEndMs: Long?,
    val startMin: Int,
    val endMin: Int?,
    val leaveMin: Int?,
    val repeat: String?,
    val prepLeadMin: Int?,
    val seriesStartsMs: Long,
    val seriesEndsMs: Long?,
    val leadDays: Int? = null,
    val countFromDone: Boolean = false,
    val isBill: Boolean = false,
    val amount: Double? = null,
    val defaultAmount: Double? = null,
    val hasAmountOverride: Boolean = false,
    val amountOverrides: String? = null,
    val occurrenceDay: String? = null,
) {
    val isRepeating: Boolean get() = !repeat.isNullOrBlank()
}

data class CalendarDeadlineRow(
    val id: String,
    val title: String,
    val dueMs: Long,
    val hard: Boolean,
    val repeat: String?,
    val isTask: Boolean,
    val projectId: String?,
    val homeTitle: String?,
    /** 86/1.9 The owner chose to work on it today; its deadline is untouched. */
    val inFocus: Boolean = false,
    val leadDays: Int? = null,
    val countFromDone: Boolean = false,
)

data class CalendarWarningRow(
    val id: String,
    val title: String,
    val dueDateIso: String,
    val daysUntil: Int,
    val repeat: String?,
    val isAppointment: Boolean,
    val isBill: Boolean = false,
    val amount: Double? = null,
)

/** T26 Single early warning when several big payments fall in the same ISO week. */
data class BigBillWeekBanner(
    val weekStartIso: String,
    val weekEndIso: String,
    val count: Int,
    val total: Double,
    val threshold: Double,
    val titles: kotlin.collections.List<String>,
)

data class CalendarGapRow(
    val startMin: Int,
    val endMin: Int?,
    val label: String,
)

data class ReviewDueBanner(
    val key: String,
    val label: String,
    val detail: String,
)

data class CalendarDaySnapshot(
    val dateIso: String,
    val isToday: Boolean,
    val appointments: kotlin.collections.List<CalendarAppointmentRow>,
    val hardDeadlines: kotlin.collections.List<CalendarDeadlineRow>,
    val dueTasks: kotlin.collections.List<CalendarDeadlineRow>,
    val missedHardDeadlines: kotlin.collections.List<CalendarDeadlineRow>,
    val gaps: kotlin.collections.List<CalendarGapRow>,
    val reviewDue: ReviewDueBanner?,
    val status: SyncStatus,
    val warnings: kotlin.collections.List<CalendarWarningRow> = emptyList(),
    val bigWeekWarnings: kotlin.collections.List<BigBillWeekBanner> = emptyList(),
    val bigBillThreshold: Double = com.kbhatiya999.jarvis.core.memory.CalendarSchedule.DEFAULT_BIG_BILL_THRESHOLD,
)

data class AreaPlaceholderRow(
    val id: String,
    val title: String,
    val projectCount: Int,
    val reviewedAgo: String?,
)

/** 86/1.4 Sync/question attention shown in Lists only when the owner must act. */
data class ListsAttention(
    val signedOut: Boolean = false,
    val failedWrites: Int = 0,
    val needsAsking: Int = 0,
    val skillWarning: String? = null,
    val authIssues: kotlin.collections.List<String> = emptyList(),
    val skillAdded: Boolean = true,
) {
    val any: Boolean get() = signedOut || failedWrites > 0 || needsAsking > 0 || skillWarning != null || authIssues.isNotEmpty()
}

/** 86/1.4 A tickable checklist (`Note {kind: 'checklist'}`) shown only under Checklists. */
data class ChecklistRow(
    val id: String,
    val title: String,
    val home: String? = null,
    val body: String? = null,
)

/** 86/1.5 One Area on the Areas tab with phone-computed red/amber/green dot and short reason. */
data class AreaRow(
    val id: String,
    val title: String,
    val tone: com.kbhatiya999.jarvis.core.memory.AreaHealth.AreaTone,
    val reason: String,
    val projectCount: Int,
    val nextActionCount: Int,
    val quietOk: Boolean = false,
    val standard: String? = null,
)

data class AreaDetail(
    val area: AreaRow,
    val projects: kotlin.collections.List<ListRow>,
    val nextActions: kotlin.collections.List<ListRow>,
    /** T98: what this part of life is waiting on. */
    val waiting: kotlin.collections.List<ListRow> = emptyList(),
)

data class ResourceRow(
    val id: String,
    val title: String,
    val topic: String? = null,
    val notes: kotlin.collections.List<ListRow> = emptyList(),
)

data class HubRow(val kind: ListKind, val count: Int?, val detail: String)
data class ListRow(val id: String, val title: String, val detail: String? = null, val trailing: String? = null, val opensProject: Boolean = false,
    /** False for things with no actions (inbox captures, reference notes, journal, archive): the sheet only shows them. */
    val actionable: Boolean = true, val body: String? = null, val matchedWords: kotlin.collections.List<String> = emptyList(),
    // 92/3.24 marks archived search hits so LivingSearchPane can badge them distinctly
    val archived: Boolean = false,
    // T61: marks talk-log remark rows so ItemSheet offers Forget and tap-confirmed Erase
    val isRemark: Boolean = false,
    val superseded: Boolean = false,
)
data class ListSection(val title: String?, val rows: kotlin.collections.List<ListRow>)
data class ListPage(val kind: ListKind, val sections: kotlin.collections.List<ListSection>, val empty: String)

data class StepRow(val id: String, val title: String, val done: Boolean, val next: Boolean)
data class HurdleRow(val id: String, val title: String, val ifThen: String?)
data class WaitingRow(val id: String, val title: String, val on: String, val sinceMs: Long?)
data class ProjectDetail(
    val id: String, val title: String, val outcome: String?, val area: String?, val dueMs: Long?,
    val steps: kotlin.collections.List<StepRow>, val hurdles: kotlin.collections.List<HurdleRow>, val waiting: kotlin.collections.List<WaitingRow>,
)

/** What a write did, so no button pretends: done now, saved on the phone and syncing later, sent to Gemini, or kept unattached. */
enum class Outcome(val words: String) {
    APPLIED("Done"),
    SAVED_WILL_SYNC("Saved, will sync"),
    QUEUED_FOR_GEMINI("Sent to Gemini"),
    KEPT_NOT_ADDED("Kept with the project's name, not yet added"),
    NOT_SAVED("Not saved"),
}

interface LivingReads {
    fun calendarDay(dateIso: String): CalendarDaySnapshot
    fun todayDoneCount(): Int
    fun areas(): List<AreaPlaceholderRow>
    fun areaStatuses(): List<AreaRow>
    fun areaDetail(id: String): AreaDetail?
    fun resources(): List<ResourceRow>
    fun archiveItems(): List<ListRow>
    fun listsAttention(): ListsAttention
    fun inboxCount(): Int
    fun projectsList(): List<ListRow>
    fun somedayItems(): List<ListRow>
    fun checklists(): List<ChecklistRow>
    suspend fun fetchChecklistBodies(ids: List<String>): Map<String, String>
    fun hub(): List<HubRow>
    fun list(kind: ListKind): ListPage
    fun project(id: String): ProjectDetail?
    fun search(query: String): List<ListRow>
}

/**
 * 92/3.29 Single source for whether sync is blocked, returning a short reason or null.
 * Covers every sync blocker reachable from [LivingReads]: auth issues, signed out,
 * skill/version mismatch ([ListsAttention.skillWarning]), and failed local writes.
 */
fun syncBlocked(
    reads: LivingReads,
    status: SyncStatus? = null,
): String? {
    val attention = reads.listsAttention()
    val syncStatus = status ?: reads.calendarDay(todayIsoLocal()).status
    return when {
        attention.authIssues.isNotEmpty() -> attention.authIssues.first().trim().ifEmpty { "sign in needed" }
        syncStatus.signedOut || attention.signedOut -> "sign in via Settings"
        !attention.skillWarning.isNullOrBlank() && (attention.skillAdded || syncStatus.queued > 0) -> attention.skillWarning.trim()
        attention.failedWrites > 0 -> "${attention.failedWrites} failed sync${if (attention.failedWrites == 1) "" else "s"}"
        else -> null
    }
}

private fun todayIsoLocal(): String {
    val c = java.util.Calendar.getInstance()
    return "%04d-%02d-%02d".format(
        c.get(java.util.Calendar.YEAR),
        c.get(java.util.Calendar.MONTH) + 1,
        c.get(java.util.Calendar.DAY_OF_MONTH),
    )
}

interface LivingActions {
    fun done(id: String): Outcome
    /** "today", "week", "month" or "future" (the phone's direct horizons). */
    fun move(id: String, horizon: String): Outcome
    fun waiting(id: String, waitingOn: String? = null, wakeMs: Long? = null): Outcome
    /** A local reminder only: the graph is not changed. */
    fun snooze(id: String, minutes: Int): Outcome
    fun pickDate(id: String, dayMs: Long): Outcome
    fun drop(id: String): Outcome
    fun capture(text: String, bypassHeavy: Boolean = false): Outcome
    fun makeSmaller(id: String, title: String): Outcome
    fun swapForToday(id: String): Outcome
    /** T77: undoes [swapForToday]. */
    fun bringBack(id: String): Outcome = Outcome.APPLIED
    fun block(id: String, title: String, reason: String): Outcome
    fun toggleChecklistLine(id: String, lineIndex: Int): Outcome
    fun uncheckAllChecklist(id: String): Outcome
    fun createAppointment(
        title: String,
        startsMs: Long,
        endsMs: Long?,
        repeat: String?,
        prepLeadMin: Int?,
        leadDays: Int? = null,
        countFromDone: Boolean = false,
        isBill: Boolean = false,
        amount: Double? = null,
        amountOverrides: String? = null,
    ): Outcome
    fun moveAppointment(
        id: String,
        startsMs: Long,
        endsMs: Long?,
        repeat: String?,
        prepLeadMin: Int?,
        leadDays: Int? = null,
        countFromDone: Boolean = false,
        isBill: Boolean = false,
        amount: Double? = null,
        amountOverrides: String? = null,
    ): Outcome
    fun setBillAmountForDay(id: String, dayIso: String, amount: Double?): Outcome = Outcome.APPLIED
    fun setBigBillThreshold(amount: Double): Outcome = Outcome.APPLIED
    fun cancelAppointment(id: String): Outcome
    /** T61: hides a talk-log remark at once from search and exports. */
    fun forgetRemark(id: String): Outcome = Outcome.NOT_SAVED
    /** T61: permanently erases a talk-log remark (only called after the person's tap; keeps only the ID). */
    fun eraseRemark(id: String): Outcome = Outcome.NOT_SAVED
}

/** The one place screens get data from. Lane 5A swaps the stand-in for the real phone copy. */
object LivingData {
    @Volatile var reads: LivingReads = StandIn
    @Volatile var actions: LivingActions = StandIn
}

/** Sample data matching the agreed mockups, so screens can be built before 84/6.1 lands. */
object StandIn : LivingReads, LivingActions {
    private const val H = 3_600_000L
    private fun at(hour: Int, min: Int = 0): Long {
        val c = java.util.Calendar.getInstance()
        c.set(java.util.Calendar.HOUR_OF_DAY, hour); c.set(java.util.Calendar.MINUTE, min); c.set(java.util.Calendar.SECOND, 0)
        return c.timeInMillis
    }

    override fun calendarDay(dateIso: String): CalendarDaySnapshot {
        val c = java.util.Calendar.getInstance()
        val todayIso = "%04d-%02d-%02d".format(c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH))
        val isToday = dateIso == todayIso
        return CalendarDaySnapshot(
            dateIso = dateIso,
            isToday = isToday,
            appointments = listOf(
                CalendarAppointmentRow("a1", "Dentist", at(10), at(11), 10 * 60, 11 * 60, 9 * 60 + 40, null, 20, at(10), at(11)),
                CalendarAppointmentRow("a2", "Team sync", at(14), at(15, 30), 14 * 60, 15 * 60 + 30, null, "weekly", null, at(14), at(15, 30)),
            ),
            hardDeadlines = listOf(CalendarDeadlineRow("t1", "Send the Q3 deck", at(17), hard = true, repeat = null, isTask = true, projectId = "p1", homeTitle = "Hackathon")),
            dueTasks = listOf(CalendarDeadlineRow("t3", "Call landlord", at(18), hard = false, repeat = null, isTask = true, projectId = null, homeTitle = null)),
            missedHardDeadlines = if (isToday) listOf(CalendarDeadlineRow("t2", "Renew passport", System.currentTimeMillis() - 48 * H, hard = true, repeat = null, isTask = true, projectId = null, homeTitle = null)) else emptyList(),
            gaps = listOf(CalendarGapRow(11 * 60, 14 * 60, "free until 14:00"), CalendarGapRow(15 * 60 + 30, null, "free after 15:30")),
            reviewDue = null,
            status = SyncStatus(queued = 3),
        )
    }

    override fun todayDoneCount(): Int = 2

    override fun areas(): List<AreaPlaceholderRow> = listOf(
        AreaPlaceholderRow("ar1", "Career", 3, "6d"),
        AreaPlaceholderRow("ar2", "Health", 2, "6d"),
    )

    override fun areaStatuses(): List<AreaRow> = listOf(
        AreaRow("ar1", "Career", com.kbhatiya999.jarvis.core.memory.AreaHealth.AreaTone.GREEN, "2 active projects", 2, 3),
        AreaRow("ar2", "Health", com.kbhatiya999.jarvis.core.memory.AreaHealth.AreaTone.AMBER, "Nothing changed for 14 days", 0, 1),
    )

    override fun areaDetail(id: String): AreaDetail? = areaStatuses().firstOrNull { it.id == id }?.let { ar ->
        AreaDetail(
            area = ar,
            projects = if (id == "ar1") listOf(ListRow("p1", "Demo a working prototype", "2 open", opensProject = true)) else emptyList(),
            nextActions = listOf(ListRow("t5", "Write the pitch", "desk")),
        )
    }

    override fun resources(): List<ResourceRow> = listOf(
        ResourceRow("res1", "Recipes & Cooking", "Cooking", listOf(ListRow("n1", "Dal tadka notes", "Note", actionable = false))),
    )

    override fun archiveItems(): List<ListRow> = listOf(
        ListRow("x1", "Old flat", "Task", "Archived", actionable = false, archived = true),
    )

    override fun listsAttention(): ListsAttention = ListsAttention()
    override fun inboxCount(): Int = 2
    override fun projectsList(): List<ListRow> = list(ListKind.HORIZONS).sections.firstOrNull()?.rows.orEmpty()
    override fun somedayItems(): List<ListRow> = listOf(ListRow("s1", "Learn tabla", "Career"))
    override fun checklists(): List<ChecklistRow> = listOf(
        ChecklistRow("chk1", "Travel bag", "Home", "- [ ] Passport\n- [x] Charger\n- [ ] Headphones"),
    )
    override suspend fun fetchChecklistBodies(ids: List<String>): Map<String, String> =
        checklists().filter { it.id in ids }.mapNotNull { c -> c.body?.let { c.id to it } }.toMap()

    // 92/3.24 Reference omitted from normal hub navigation
    override fun hub() = listOf(
        HubRow(ListKind.INBOX, 2, "2 to sort"), HubRow(ListKind.NEXT_ACTIONS, 14, "By place, time and energy"),
        HubRow(ListKind.CALENDAR, 2, "2 dated"), HubRow(ListKind.WAITING, 2, "Oldest 9 days"),
        HubRow(ListKind.HORIZONS, 11, "6 projects, 5 areas"), HubRow(ListKind.REVIEW, null, "Due Sunday"),
    )

    override fun list(kind: ListKind): ListPage = when (kind) {
        ListKind.INBOX -> ListPage(kind, listOf(ListSection(null, listOf(ListRow("c1", "Ask landlord about the deposit", "Saved just now"), ListRow("c2", "Idea for the talk", "Yesterday")))), "Inbox is clear.")
        ListKind.NEXT_ACTIONS -> ListPage(kind, listOf(ListSection("desk", listOf(ListRow("t5", "Write the pitch", "Hackathon"))), ListSection("calls", listOf(ListRow("t3", "Call landlord")))), "Nothing to do right now.")
        ListKind.CALENDAR -> ListPage(kind, listOf(ListSection("Dates", listOf(ListRow("a1", "Dentist", "Thursday"), ListRow("a2", "Renew insurance", "Next Tuesday")))), "No dates ahead.")
        ListKind.WAITING -> ListPage(kind, listOf(ListSection(null, listOf(ListRow("w1", "Feedback on the demo", "Priya", "4 days"), ListRow("w2", "New card", "Bank", "9 days")))), "Waiting on nobody.")
        ListKind.HORIZONS -> ListPage(kind, listOf(ListSection("Projects", listOf(ListRow("p1", "Demo a working prototype", "Hackathon, in Career", "Friday", opensProject = true), ListRow("p2", "Flat move", "4 open", opensProject = true))), ListSection("Areas", listOf(ListRow("ar1", "Career"), ListRow("ar2", "Health", "Reviewed 6 days ago"))), ListSection("Maybe later", listOf(ListRow("s1", "Learn tabla")))), "No projects yet.")
        ListKind.REVIEW -> ListPage(kind, listOf(ListSection(null, listOf(ListRow("rv1", "1. Get clear", "2 in the inbox"), ListRow("rv2", "2. Get current", "1 slipping, 1 stalled"), ListRow("rv3", "3. Get creative", "Look at someday")))), "")
        ListKind.REFERENCE -> ListPage(kind, listOf(ListSection(null, listOf(ListRow("n1", "Interview notes", "Resource"), ListRow("j1", "Journal", "Last night"), ListRow("x1", "Old flat", "Archive")))), "Nothing filed yet.")
    }

    override fun project(id: String) = ProjectDetail(
        id, "Demo a working prototype", "A demo the judges can click through", "Career", at(17) + 4 * 24 * H,
        steps = listOf(StepRow("s1", "Write the pitch", done = true, next = false), StepRow("s2", "Record a 2 minute video", false, true), StepRow("s3", "Ask Priya for feedback", false, false), StepRow("s4", "Rehearse the demo", false, false)),
        hurdles = listOf(HurdleRow("o1", "I don't know where to start", "If I open the doc, then I write one line.")),
        waiting = listOf(WaitingRow("w1", "Feedback", "Priya", System.currentTimeMillis() - 96 * H)),
    )

    override fun search(query: String) = list(ListKind.NEXT_ACTIONS).sections.flatMap { it.rows }.filter { it.title.contains(query, ignoreCase = true) }

    override fun done(id: String) = Outcome.APPLIED
    override fun move(id: String, horizon: String) = Outcome.APPLIED
    override fun waiting(id: String, waitingOn: String?, wakeMs: Long?) = Outcome.APPLIED
    override fun snooze(id: String, minutes: Int) = Outcome.APPLIED
    override fun pickDate(id: String, dayMs: Long) = Outcome.APPLIED
    override fun drop(id: String) = Outcome.QUEUED_FOR_GEMINI
    override fun capture(text: String, bypassHeavy: Boolean) = Outcome.SAVED_WILL_SYNC
    override fun makeSmaller(id: String, title: String) = Outcome.SAVED_WILL_SYNC
    override fun swapForToday(id: String) = Outcome.APPLIED
    override fun block(id: String, title: String, reason: String) = Outcome.SAVED_WILL_SYNC
    override fun toggleChecklistLine(id: String, lineIndex: Int) = Outcome.APPLIED
    override fun uncheckAllChecklist(id: String) = Outcome.APPLIED
    override fun createAppointment(
        title: String,
        startsMs: Long,
        endsMs: Long?,
        repeat: String?,
        prepLeadMin: Int?,
        leadDays: Int?,
        countFromDone: Boolean,
        isBill: Boolean,
        amount: Double?,
        amountOverrides: String?,
    ) = Outcome.APPLIED
    override fun moveAppointment(
        id: String,
        startsMs: Long,
        endsMs: Long?,
        repeat: String?,
        prepLeadMin: Int?,
        leadDays: Int?,
        countFromDone: Boolean,
        isBill: Boolean,
        amount: Double?,
        amountOverrides: String?,
    ) = Outcome.APPLIED
    override fun setBillAmountForDay(id: String, dayIso: String, amount: Double?) = Outcome.APPLIED
    override fun setBigBillThreshold(amount: Double) = Outcome.APPLIED
    override fun cancelAppointment(id: String) = Outcome.APPLIED
}
