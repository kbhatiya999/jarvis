package com.kbhatiya999.jarvis.living

/*
 * 84/1.5 What the living UI reads and writes. Step 1 ships the stand-in below so every lane can build its screens at once;
 * lane 5A (84/6.1) puts the real phone copy behind [LivingData.reads] and [LivingData.actions]. Screens only talk to these two.
 */

/** The three workspaces in the dock. */
enum class Workspace { TODAY, COACH, EXPLORE }

/** The seven lists Explore opens (84/4.1 draws them all with one list design). */
enum class ListKind(val title: String) {
    INBOX("Inbox"), NEXT_ACTIONS("Next actions"), CALENDAR("Calendar"), WAITING("Waiting"),
    HORIZONS("Horizons"), REVIEW("Weekly review"), REFERENCE("Reference"),
}

/** Where the work layer is. Saved as [key] so a rotation or fold keeps the place. */
sealed interface LivingRoute {
    val key: String
    data object Today : LivingRoute { override val key = "today" }
    data object Coach : LivingRoute { override val key = "coach" }
    data object Explore : LivingRoute { override val key = "explore" }
    data class List(val kind: ListKind) : LivingRoute { override val key = "list:${kind.name}" }
    data class Project(val id: String) : LivingRoute { override val key = "project:$id" }
    data object Handover : LivingRoute { override val key = "handover" }
    data object Review : LivingRoute { override val key = "review" }
    data object DayPlan : LivingRoute { override val key = "dayplan" }
    data object Journal : LivingRoute { override val key = "journal" }
    data class Item(val id: String) : LivingRoute { override val key = "item:$id" }

    /** A page over a workspace: Back leaves it. */
    val isPage: Boolean get() = this != Today && this != Coach && this != Explore

    val workspace: Workspace get() = when (this) {
        Today, DayPlan -> Workspace.TODAY
        Coach -> Workspace.COACH
        else -> Workspace.EXPLORE
    }

    companion object {
        fun of(key: String?): LivingRoute = when {
            key == null || key == "today" -> Today
            key == "coach" -> Coach
            key == "explore" -> Explore
            key == "handover" -> Handover
            key == "review" -> Review
            key == "dayplan" -> DayPlan
            key == "journal" -> Journal
            key.startsWith("item:") -> Item(key.removePrefix("item:"))
            key.startsWith("list:") -> runCatching { List(ListKind.valueOf(key.removePrefix("list:"))) }.getOrDefault(Explore)
            key.startsWith("project:") -> Project(key.removePrefix("project:"))
            else -> Today
        }
        fun of(w: Workspace): LivingRoute = when (w) { Workspace.TODAY -> Today; Workspace.COACH -> Coach; Workspace.EXPLORE -> Explore }
    }
}

data class TaskRow(
    val id: String, val title: String, val detail: String? = null, val dueMs: Long? = null,
    val hard: Boolean = false, val fit: String? = null, val kind: String = "Task", val projectId: String? = null,
)

data class RoutineRow(val id: String, val title: String, val winStartMin: Int? = null, val winEndMin: Int? = null, val streak: Int = 0, val forming: Boolean = false)

/** Bad days: offline, signed out, how much waits to sync. */
data class SyncStatus(val offline: Boolean = false, val signedOut: Boolean = false, val queued: Int = 0)

data class TodaySnapshot(
    val now: TaskRow?, val slipping: List<TaskRow>, val later: List<TaskRow>, val routines: List<RoutineRow>,
    val doneToday: Int, val plannedToday: Int, val status: SyncStatus,
)

data class HubRow(val kind: ListKind, val count: Int?, val detail: String)
data class ListRow(val id: String, val title: String, val detail: String? = null, val trailing: String? = null, val opensProject: Boolean = false,
    /** False for things with no actions (inbox captures, reference notes, journal, archive): the sheet only shows them. */
    val actionable: Boolean = true, val body: String? = null, val matchedWords: kotlin.collections.List<String> = emptyList(),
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

/** What a write did, so no button pretends: done now, saved on the phone and syncing later, or sent to Gemini. */
enum class Outcome(val words: String) { APPLIED("Done"), SAVED_WILL_SYNC("Saved, will sync"), QUEUED_FOR_GEMINI("Sent to Gemini") }

interface LivingReads {
    fun today(): TodaySnapshot
    fun hub(): List<HubRow>
    fun list(kind: ListKind): ListPage
    fun project(id: String): ProjectDetail?
    fun search(query: String): List<ListRow>
}

interface LivingActions {
    fun done(id: String): Outcome
    /** "today", "week", "month" or "future" (the phone's direct horizons). */
    fun move(id: String, horizon: String): Outcome
    fun waiting(id: String): Outcome
    /** A local reminder only: the graph is not changed. */
    fun snooze(id: String, minutes: Int): Outcome
    fun pickDate(id: String, dayMs: Long): Outcome
    fun drop(id: String): Outcome
    fun capture(text: String): Outcome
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

    override fun today() = TodaySnapshot(
        now = TaskRow("t1", "Send the Q3 deck", "Desk", at(11), hard = true, fit = "desk"),
        slipping = listOf(TaskRow("t2", "Renew passport", "2 days late", System.currentTimeMillis() - 48 * H)),
        later = listOf(TaskRow("t3", "Call landlord", "Calls", at(16)), TaskRow("t4", "NeetCode", "Desk", at(21))),
        routines = listOf(RoutineRow("r1", "Gym", 18 * 60 + 30, 19 * 60 + 30, streak = 4), RoutineRow("r2", "Read", 22 * 60, null, forming = true)),
        doneToday = 2, plannedToday = 6, status = SyncStatus(queued = 3),
    )

    override fun hub() = listOf(
        HubRow(ListKind.INBOX, 2, "2 to clarify"), HubRow(ListKind.NEXT_ACTIONS, 14, "By place, time and energy"),
        HubRow(ListKind.CALENDAR, 6, "Routines and dates"), HubRow(ListKind.WAITING, 2, "Oldest 9 days"),
        HubRow(ListKind.HORIZONS, 11, "6 projects, 5 areas"), HubRow(ListKind.REVIEW, null, "Due Sunday"),
        HubRow(ListKind.REFERENCE, 48, "Notes and journal"),
    )

    override fun list(kind: ListKind): ListPage = when (kind) {
        ListKind.INBOX -> ListPage(kind, listOf(ListSection(null, listOf(ListRow("c1", "Ask landlord about the deposit", "Saved just now"), ListRow("c2", "Idea for the talk", "Yesterday")))), "Inbox is clear.")
        ListKind.NEXT_ACTIONS -> ListPage(kind, listOf(ListSection("Desk", listOf(ListRow("t5", "Write the pitch", "Hackathon"))), ListSection("Calls", listOf(ListRow("t3", "Call landlord")))), "Nothing to do right now.")
        ListKind.CALENDAR -> ListPage(kind, listOf(ListSection("Routines", listOf(ListRow("r1", "Gym", "6:30 to 7:30 pm", "4 days"), ListRow("r2", "Read", "Bedtime", "forming"))), ListSection("Dates", listOf(ListRow("a1", "Dentist", "Thursday"), ListRow("a2", "Renew insurance", "Next Tuesday")))), "No dates ahead.")
        ListKind.WAITING -> ListPage(kind, listOf(ListSection(null, listOf(ListRow("w1", "Feedback on the demo", "Priya", "4 days"), ListRow("w2", "New card", "Bank", "9 days")))), "Waiting on nobody.")
        ListKind.HORIZONS -> ListPage(kind, listOf(ListSection("Projects", listOf(ListRow("p1", "Demo a working prototype", "Hackathon, in Career", "Friday", opensProject = true), ListRow("p2", "Flat move", "4 open", opensProject = true))), ListSection("Areas", listOf(ListRow("ar1", "Career"), ListRow("ar2", "Health", "Reviewed 6 days ago"))), ListSection("Someday", listOf(ListRow("s1", "Learn tabla")))), "No projects yet.")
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
    override fun waiting(id: String) = Outcome.APPLIED
    override fun snooze(id: String, minutes: Int) = Outcome.APPLIED
    override fun pickDate(id: String, dayMs: Long) = Outcome.APPLIED
    override fun drop(id: String) = Outcome.QUEUED_FOR_GEMINI
    override fun capture(text: String) = Outcome.SAVED_WILL_SYNC
}
