package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 31/2.1 The structure of memory as a pure function: Projects, Areas, Resources and the Archive, built from the phone's own copies (the catalogue of 31/2.1 and the working set), with no read, no write and no
 * model. [build] is all there is; the PARA screen draws the [Tree] and [ReorgRequest] builds the requests its menus send.
 *
 * What the catalogue says is the skeleton (every filed item with its kinds, status and home; a Project's Area is its `SERVES` edge, not an `IN`); the numbers come with it (a Project's date, open and done
 * Tasks, first open Task), and the working set adds what is fresher (the planned steps, today's slots are passed in). A field the copy does not have is null, and the row says less, never guesses.
 * Extension points for later steps: [Tree.goals] (the ladder, 31/6.1) and [Action] (the 5.1 `reorg` kind joins the menu's actions).
 */
object ParaTree {
    /** What a row can be flagged with: the kind checks of 31/1.1 as seen on one row of the copy (the counts for the whole graph are [ContractCheck]'s). [key] is the [ContractCheck] spec's key. */
    enum class Badge(val key: String, val label: String) {
        REMINDER_AS_DEADLINE(ContractCheck.REMINDER_AS_DEADLINE, "a reminder written as a hard deadline"),
        FORMING_NO_SCHEDULE(ContractCheck.FORMING_NO_SCHEDULE, "an aim with no rhythm"),
        KIND_HOME_WRONG(ContractCheck.KIND_HOME_WRONG, "not in an Area, Project or Resource"),
        PROJECT_NO_TASK(ContractCheck.PROJECT_NO_TASK, "no open task"),
        PROJECT_NO_DATE(ContractCheck.PROJECT_NO_DATE, "no date"),
        STUCK_HARD(ContractCheck.STUCK_HARD, "a deadline that keeps coming back"),
        ARCHIVED_STILL_ACTIVE(ContractCheck.ARCHIVED_STILL_ACTIVE, "archived but still active"),
    }

    /** A thing a row's menu can do (31/2.2). The 5.1 `reorg` kind will reach the same list: each [ReorgRequest.Op] is one of these. */
    enum class Action(val label: String, val op: ReorgRequest.Op) {
        RENAME("Rename", ReorgRequest.Op.RENAME), MOVE("Move to", ReorgRequest.Op.MOVE), PAUSE("Pause", ReorgRequest.Op.PAUSE),
        CONVERT("Convert to", ReorgRequest.Op.CONVERT), TERMINATE("Terminate", ReorgRequest.Op.TERMINATE), RETIRE("Retire", ReorgRequest.Op.RETIRE),
        /** 31/5.2 Drop an Area into another, bring back what is paused, and take back a change (5.4: offered from its own list, not from a row's menu). */
        MERGE_AREA("Merge into", ReorgRequest.Op.MERGE_AREA), RESUME("Resume", ReorgRequest.Op.RESUME), UNDO("Undo", ReorgRequest.Op.UNDO),
        /** 31/6.2 A goal's own: reached, and under another goal. */
        ACHIEVE("Achieved", ReorgRequest.Op.ACHIEVE), REPARENT("Re-parent to", ReorgRequest.Op.REPARENT),
    }

    /** One item as the tree names it. [kind] is its main kind (Project, Area, Routine, Task, Principle ... or "Note" when it has none). */
    data class Row(val id: String, val title: String, val kind: String, val status: String?, val visibility: String = "normal", val badges: List<Badge> = emptyList())

    /** Where a Project stands: its own `progress`, else done over done plus open. [fraction] is null with neither (no measure: the row says so, never a number). */
    data class Progress(val done: Int?, val open: Int?, val fraction: Double?) {
        fun text(): String? = when {
            done != null && open != null && done + open > 0 -> "$done of ${done + open} steps"
            fraction != null -> "${(fraction * 100).toInt()}%"
            else -> null
        }
    }

    /** The next thing to do for a Project: a planned step (the working set's, the earliest) or else its first open Task. */
    data class NextStep(val title: String?, val atMs: Long?)

    data class Project(
        val id: String, val title: String, val areaId: String?, val areaTitle: String?, val status: String?, val dueMs: Long?, val hard: Boolean, val urgency: Int,
        val next: NextStep?, val progress: Progress, val badges: List<Badge>, val visibility: String = "normal", val paused: Boolean = false,
    ) {
        /** What the screen says under the title: "due Fri 6 Dec, hard · urgency 2 · next: check · 3 of 5 steps" in pieces (the caller writes the time). */
        val hasDate get() = dueMs != null
    }

    /** A routine in an Area, with today's slots when the schedule has any (the slot windows are minutes of today, as [RoutineSchedule.Slot] says). */
    data class RoutineRow(val row: Row, val slots: List<RoutineSchedule.Slot>)

    data class Area(
        val id: String, val title: String, val items: Int, val byKind: Map<String, Int>, val projects: List<Project>, val routines: List<RoutineRow>, val todaySlots: List<RoutineSchedule.Slot>,
        val badges: List<Badge> = emptyList(), val visibility: String = "normal",
    ) {
        val routineCount get() = routines.size
    }

    data class Archive(val total: Int, val byKind: Map<String, Int>, val rows: List<Row>)

    /** An item with no PARA home or a home that is not PARA, or a badge the rest of the tree has no room for (a Task in a Task): listed once, under "Needs a home". */
    data class Flagged(val row: Row, val homeTitle: String?)

    /** An action sent and not yet applied by Gemini: the item leaves the lists and waits here. [what] is "Terminate", "Pause" ... */
    data class Waiting(val id: String, val title: String, val kind: String, val what: String)

    /** A rung of the Goals ladder ([Ladder.of], 31/6.1: a view of what exists; 6.2 stores real Goals). [opens] is where a tap goes (`today`, `plan`) or null. */
    data class GoalRung(val key: String, val title: String, val summary: String, val opens: String? = null, val fraction: Double? = null, val pace: String? = null)

    /** 31/6.2 A stored Goal as a Structure row: where it sits on the ladder, how far it is and at what pace, and what it advances. [pace] is "ahead", "on track", "behind" or empty. */
    data class GoalRow(
        val id: String, val title: String, val rung: String, val level: String, val status: String, val progress: String, val pace: String, val targetMs: Long?, val parentTitle: String?, val reviewedMs: Long?,
        val advancedBy: Int, val fraction: Double?, val visibility: String = "normal", val paused: Boolean = false,
    )

    /** How big the copy was, for the first-build log (31 asks whether the catalogue copy is complete enough: it caps at [CAP] rows). */
    data class Counts(val rows: Int, val capped: Boolean, val byKind: Map<String, Int>, val areas: Int, val projects: Int, val routines: Int, val tasks: Int, val resources: Int, val archived: Int, val flagged: Int) {
        fun line(): String = "structure: $rows rows" + (if (capped) " (the cap of $CAP was reached: the copy may be incomplete)" else " of at most $CAP") +
            ", $areas areas, $projects projects, $routines routines, $tasks tasks, $resources resources, $archived archived, $flagged flagged; kinds " + byKind.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key} ${it.value}" }
    }

    data class Tree(
        val projects: List<Project>, val areas: List<Area>, val resources: List<Row>, val archive: Archive, val flagged: List<Flagged>, val waiting: List<Waiting>, val counts: Counts,
        /** 31/6.1 The Goals ladder, Direction first: the six rungs of [Ladder.of] when the caller passes them to [build] (empty otherwise). */
        val goals: List<GoalRung> = emptyList(),
        /** 31/6.2 The stored Goals, Direction first ([Ladder.rows]); empty until a goal exists. */
        val goalRows: List<GoalRow> = emptyList(),
    ) {
        val isEmpty get() = counts.rows == 0
        fun area(id: String?): Area? = areas.firstOrNull { it.id == id }
        fun project(id: String): Project? = projects.firstOrNull { it.id == id }
    }

    /** The catalogue's own cap ([com.kbhatiya999.jarvis.core.memory.local.Catalogue.QUERY] says `LIMIT 5000`). */
    const val CAP = 5000

    private val ENDED = setOf("done", "dropped", "declined", "cancelled", "achieved", "resolved", "revised")
    private val PEOPLE_AND_THINGS = setOf("Person", "Thing")
    private val STRUCTURE = setOf("Area", "Project", "Resource")

    /** The kind a row is shown as: the first kind the catalogue lists (it already leaves out Note and Want), "Note" when it lists none. */
    fun kindOf(e: CatalogueEntry): String = e.kinds.firstOrNull() ?: "Note"

    private fun isLive(e: CatalogueEntry) = !e.archived && e.status !in ENDED

    /** An op the person sent and Gemini has not applied yet, from the change log: waiting entries of kind `note` or `reorg` (31/5.1) that carry an [PhoneChange.OP] and name an item. */
    fun waitingOps(log: List<PhoneChange>): Map<String, String> =
        log.filter { (it.kind == ChangeKind.NOTE || it.kind == ChangeKind.REORG) && it.waiting && it.values[PhoneChange.OP] != null && it.target.id != null }
            .sortedBy { it.at }.associate { it.target.id!! to it.values.getValue(PhoneChange.OP) }

    /** Ops that take the item out of the live lists (hidden at once, shown under Waiting): the others only mark it. */
    val LEAVES: Set<String> = ReorgRequest.Op.entries.filter { it.hides }.map { it.wire }.toSet()

    /**
     * The tree. [catalogue] is the phone's copy; [ws] the working set (its planned steps give a Project's next step, when fresher); [now] is the clock; [slots] today's routine slots ([RoutineSchedule]);
     * [log] the phone's change log (waiting actions hide their item); [stuck] the ids of stuck deadlines ([Stuck.cards]), for the badge. Private items are left out when [privateAllowed] is false.
     */
    fun build(
        catalogue: List<CatalogueEntry>, ws: WorkingSet?, now: Long, slots: List<RoutineSchedule.Slot> = emptyList(), log: List<PhoneChange> = emptyList(),
        stuck: Set<String> = emptySet(), privateAllowed: Boolean = true, goals: List<GoalRung> = emptyList(), goalRows: List<GoalRow> = emptyList(),
    ): Tree {
        val all = catalogue.filter { privateAllowed || it.visibility == "normal" }
        val byId = all.associateBy { it.id }
        val pending = waitingOps(log)
        val steps = ws?.intentions.orEmpty()
        val tasksOf = all.filter { "Task" in it.kinds && it.homeKind == "Project" && isLive(it) }.groupBy { it.homeId }

        fun badges(e: CatalogueEntry): List<Badge> = buildList {
            val kind = kindOf(e)
            if (kind == "Task" && e.status == "active" && e.dueKind == "hard" && e.createdMs != null && e.dueMs != null && e.dueMs >= e.createdMs && e.dueMs <= e.createdMs + 3_600_000L) add(Badge.REMINDER_AS_DEADLINE)
            if (kind == "Routine" && e.status == "forming" && e.hasSchedule == false) add(Badge.FORMING_NO_SCHEDULE)
            if ((kind == "Task" || kind == "Protocol") && !e.archived && (e.homeKind == "Task" || e.homeId == null)) add(Badge.KIND_HOME_WRONG)
            if (kind == "Project" && e.status == "active" && !e.archived) {
                if (e.openTasks == 0) add(Badge.PROJECT_NO_TASK)
                if (e.dueMs == null) add(Badge.PROJECT_NO_DATE)
            }
            if (e.id in stuck) add(Badge.STUCK_HARD)
            if (e.archived && e.status == "active" && kind in setOf("Task", "Project", "Routine")) add(Badge.ARCHIVED_STILL_ACTIVE)
        }

        fun row(e: CatalogueEntry) = Row(e.id, e.title, kindOf(e), e.status, e.visibility, badges(e))

        fun project(e: CatalogueEntry): Project {
            val due = Urgency.Due(e.dueMs, e.dueKind == "hard", e.leadDays, e.criticality, e.essential)
            val ids = setOf(e.id) + tasksOf[e.id].orEmpty().map { it.id }
            val planned = steps.filter { it.aboutId in ids }.minByOrNull { it.dueMs }
            val next = planned?.let { NextStep(it.about, it.dueMs) } ?: if (e.nextTask != null || e.stepMs != null) NextStep(e.nextTask, e.stepMs) else null
            val open = e.openTasks
            val done = e.doneTasks
            val fraction = e.progress?.coerceIn(0.0, 1.0) ?: if (open != null && done != null && open + done > 0) done.toDouble() / (open + done) else null
            val area = e.servesId?.let(byId::get)
            return Project(e.id, e.title, e.servesId, area?.title, e.status, e.dueMs, e.dueKind == "hard", Urgency.of(due, now), next, Progress(done, open, fraction), badges(e), e.visibility, paused = e.status == "waiting")
        }

        fun hiddenByPending(e: CatalogueEntry) = pending[e.id] in LEAVES
        val live = all.filter(::isLive)
        val projectEntries = live.filter { "Project" in it.kinds }
        val projects = Urgency.order(projectEntries.filterNot(::hiddenByPending).map(::project), now, { Urgency.Due(it.dueMs, it.hard, null, 0, false) }, { it.title })
        val routinesByArea = live.filter { "Routine" in it.kinds && it.homeKind == "Area" }.groupBy { it.homeId }
        val areas = live.filter { "Area" in it.kinds }.filterNot(::hiddenByPending).sortedBy { it.title.lowercase() }.map { a ->
            val inArea = live.filter { it.homeId == a.id && "Project" !in it.kinds && !hiddenByPending(it) }
            val routines = routinesByArea[a.id].orEmpty().filterNot(::hiddenByPending).sortedBy { it.title.lowercase() }
                .map { r -> RoutineRow(row(r), slots.filter { it.routineId == r.id }) }
            Area(
                a.id, a.title, inArea.size, inArea.groupingBy(::kindOf).eachCount(), projects.filter { it.areaId == a.id }, routines, routines.flatMap { it.slots }.sortedWith(compareBy({ it.startMs ?: Long.MAX_VALUE }, { it.title })),
                badges(a), a.visibility,
            )
        }
        val resources = live.filter { "Resource" in it.kinds }.filterNot(::hiddenByPending).map(::row)
        val archivedRows = all.filter { !isLive(it) && it.kinds.none { k -> k in PEOPLE_AND_THINGS } && !(it.archived.not() && "Area" in it.kinds) }
        val archive = Archive(archivedRows.size, archivedRows.groupingBy(::kindOf).eachCount(), archivedRows.map(::row))
        val flagged = live.filter { it.kinds.none { k -> k in STRUCTURE || k in PEOPLE_AND_THINGS } }.filter { e ->
            val b = badges(e)
            Badge.KIND_HOME_WRONG in b || Badge.REMINDER_AS_DEADLINE in b || Badge.STUCK_HARD in b || (e.homeId == null && "Appointment" !in e.kinds)
        }.filterNot(::hiddenByPending).map { Flagged(row(it).let { r -> if (r.badges.isEmpty()) r.copy(badges = listOf(Badge.KIND_HOME_WRONG)) else r }, byId[it.homeId]?.title) }
        val waiting = pending.mapNotNull { (id, op) -> if (op in LEAVES) byId[id]?.let { Waiting(it.id, it.title, kindOf(it), ReorgRequest.Op.parse(op)?.title ?: op) } else null }
        val counts = Counts(
            all.size, all.size >= CAP, all.groupingBy(::kindOf).eachCount(), areas.size, projects.size, live.count { "Routine" in it.kinds }, live.count { "Task" in it.kinds },
            resources.size, archive.total, flagged.size,
        )
        return Tree(projects, areas, resources, archive, flagged, waiting, counts, goals, goalRows.filterNot { pending[it.id] in LEAVES })
    }

    // ---- 31/2.4 where an item lives: Today links every item to its home here

    /** One step of a path: an Area, a Project, or the item itself ([kind] is its main kind). */
    data class Step(val id: String, val title: String, val kind: String)

    /**
     * Where an item lives, outermost first (the Area, then the Project when it is in one, then the item). [anchor] is the id of the row the PARA screen shows for it (the item itself for an Area, Project, Resource
     * or Routine; its Project or Area otherwise, since a Task is not a row of its own), so the screen can scroll to it. [archived] sends the screen to the Archive.
     */
    data class Path(val steps: List<Step>, val anchor: String, val archived: Boolean = false) {
        /** "Home › Project A": the home of the item without the item (empty for an Area). */
        val home: String get() = steps.dropLast(1).joinToString(" › ") { it.title }
        val area: Step? get() = steps.firstOrNull { it.kind == "Area" }
        val project: Step? get() = steps.firstOrNull { it.kind == "Project" }
    }

    /** A lookup from item id to [Path] over one catalogue copy: built once per draw, asked once per row. */
    class Lookup internal constructor(private val byId: Map<String, CatalogueEntry>) {
        private val rowKinds = setOf("Area", "Project", "Resource", "Routine")

        fun path(id: String): Path? {
            val e = byId[id] ?: return null
            val chain = ArrayList<CatalogueEntry>()
            var cur: CatalogueEntry? = e
            var guard = 0
            while (cur != null && guard++ < 6) {
                chain.add(0, cur)
                cur = (cur.homeId ?: cur.servesId)?.let(byId::get)?.takeIf { next -> chain.none { it.id == next.id } }
            }
            val steps = chain.map { Step(it.id, it.title, kindOf(it)) }
            val anchor = if (e.archived) "archive" else if (steps.last().kind in rowKinds) e.id else steps.lastOrNull { it.kind in rowKinds && it.id != e.id }?.id ?: e.id
            return Path(steps, anchor, e.archived)
        }
    }

    fun lookup(catalogue: List<CatalogueEntry>): Lookup = Lookup(catalogue.associateBy { it.id })
}
