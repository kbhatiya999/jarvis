package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.Horizon

/**
 * 31/3.1 The lookahead engine: the coming days and weeks as a pure function of the phone's own copies (the horizon read, the catalogue, the working set). [project] gives, per day, the routine slots
 * ([RoutineSchedule.slots], for any day), the planned steps and reminders, the deadlines (on their day and on each lead day), the appointments, a load in points, and the flags: overload, conflict, squeeze
 * and idle. [apply] and [diff] are the what-if of 31/3.3: the same projection of an in-memory copy with a [Change] applied, and what differs. No read, no write, no model.
 *
 * Points, not minutes (no routine has a duration, page 31): a routine slot 1, a planned step 1, a reminder 0 (a trigger, not work), an appointment 2, a hard deadline 3 on its day and 1 on each of its lead
 * days, a soft deadline 1 on its day. A deadline already past is one open point on the first day. The day's cap is [Config.cap] (8 on weekdays and 6 at weekends by default, the person's own number).
 *
 * Extension points: the flexible rhythms of 31/4.1 only need [RoutineSchedule] to know them (the engine asks it for the slots of a day and nothing else about a rhythm); goals (31/6.2) add a
 * [ItemKind] and the what-if of 31/5.1 adds a [Change]; [Input.extraItems] lets a later source add items to a day without touching the engine.
 */
object Lookahead {
    const val SLOT_POINTS = 1
    const val STEP_POINTS = 1
    const val APPOINTMENT_POINTS = 2
    const val HARD_POINTS = 3
    const val LEAD_POINTS = 1
    const val SOFT_POINTS = 1
    const val OVERDUE_POINTS = 1

    /** An appointment with no end is taken as this long when two blocks are compared. */
    const val APPOINTMENT_DEFAULT_MS = 3_600_000L

    /** The days a squeeze looks at for a hard deadline with no step. */
    const val SQUEEZE_DAYS = 14

    /** Idle: this many days in a row with nothing planned. */
    const val IDLE_RUN = 3

    /** The daily cap in points: [weekday] on Monday to Friday, [weekend] on Saturday and Sunday. */
    data class Config(val weekday: Int = 8, val weekend: Int = 6) {
        fun cap(isoDow: Int) = if (isoDow >= 6) weekend else weekday
    }

    enum class ItemKind(val label: String) { SLOT("routine"), STEP("step"), REMINDER("reminder"), DEADLINE("deadline"), LEAD("lead time"), APPOINTMENT("appointment"), OVERDUE("overdue"),
        /** 31/6.5 A goal's target date or midpoint ([GoalDay.milestones], through [Input.extraItems]): shown, never counted as work (0 points) and never a reason a day is not idle. */
        MILESTONE("goal milestone") }

    /** One thing on a day. [points] is its load; [startMs] and [endMs] are its block of time when it has one; [aboutId] is the item it is about (a step's, a deadline's own id). */
    data class Item(val kind: ItemKind, val id: String, val title: String, val points: Int, val startMs: Long? = null, val endMs: Long? = null, val aboutId: String? = null, val hard: Boolean = false)

    enum class FlagKind(val label: String, val noun: String) { OVERLOAD("overloaded", "overloaded day"), CONFLICT("overlap", "overlap"), SQUEEZE("no room", "tight deadline"), IDLE("idle", "idle stretch") }

    /** A problem on a day. [ids] are the items it is about (sorted), so the same problem is recognised before and after a change. */
    data class Flag(val kind: FlagKind, val text: String, val ids: List<String> = emptyList()) { val key get() = kind.name + ids.joinToString(",", "[", "]") }

    data class DayPlan(val day: Day, val dayStartMs: Long, val items: List<Item>, val load: Int, val cap: Int, val flags: List<Flag>) {
        val overloaded get() = load > cap
        fun count(kind: ItemKind) = items.count { it.kind == kind }
    }

    /** A dated Task or Project the engine projects. [ids] are the item and its open Tasks (the steps about any of them count as planned for it). */
    data class Due(val id: String, val title: String, val dueMs: Long, val hard: Boolean, val leadDays: Int, val criticality: Int = 0, val ids: Set<String> = setOf(id), val kind: String = "Task", val visibility: String = "normal")

    /** Everything the projection is made of. [dayStartMs] gives local midnight of a day; [dayOf] the local day of an instant. */
    data class Input(
        val routines: List<Horizon.HRoutine>, val dues: List<Due>, val steps: List<Horizon.HStep>, val appointments: List<Horizon.HAppointment>, val nowMs: Long,
        val dayStartMs: (Day) -> Long, val dayOf: (Long) -> Day?, val config: Config = Config(),
        /** Routines whose slot of today is already closed (done, skipped, missed): they no longer load today. */
        val closedToday: Set<String> = emptySet(),
        /** A later source of items per day (goals, flexible rhythms): added as they are. */
        val extraItems: (Day) -> List<Item> = { emptyList() },
    )

    /** The whole projection. */
    data class Plan(val from: Day, val days: List<DayPlan>) {
        fun day(d: Day) = days.firstOrNull { it.day == d }
        val flags get() = days.flatMap { dp -> dp.flags.map { dp.day to it } }
        val totalLoad get() = days.sumOf { it.load }
        fun upTo(n: Int) = Plan(from, days.take(n))
    }

    /** One week (Monday to Sunday, or part of one) of a plan: the third scale of Plan ahead. */
    data class Week(val first: Day, val days: List<DayPlan>) {
        val load get() = days.sumOf { it.load }
        val cap get() = days.sumOf { it.cap }
        val peak get() = days.maxByOrNull { it.load }
        val overloaded get() = days.count { it.overloaded }
        val deadlines get() = days.sumOf { it.count(ItemKind.DEADLINE) + it.count(ItemKind.OVERDUE) }
        val flags get() = days.sumOf { it.flags.size }
    }

    fun weeks(plan: Plan): List<Week> = plan.days.groupBy { it.day.epochDay - (it.day.isoDow - 1) }.entries.sortedBy { it.key }.map { (_, ds) -> Week(ds.first().day, ds) }

    /** The dated, active, filed Tasks and Projects of the catalogue within [DEADLINE_WINDOW_DAYS] of [now] (or already past): what the engine projects as deadlines. Private ones are left out when [privateAllowed] is false. */
    const val DEADLINE_WINDOW_DAYS = 60

    fun duesOf(catalogue: List<CatalogueEntry>, now: Long, privateAllowed: Boolean = true): List<Due> {
        val live = catalogue.filter { !it.archived && it.status == "active" && (privateAllowed || it.visibility == "normal") }
        val tasksOf = live.filter { "Task" in it.kinds && it.homeKind == "Project" }.groupBy { it.homeId }
        return live.filter { e -> e.dueMs != null && ("Task" in e.kinds || "Project" in e.kinds) && e.dueMs <= now + DEADLINE_WINDOW_DAYS * DAY_MS }
            .map { e -> Due(e.id, e.title, e.dueMs!!, e.dueKind == "hard", (e.leadDays ?: 0).coerceAtLeast(0), e.criticality, setOf(e.id) + tasksOf[e.id].orEmpty().map { it.id }, if ("Project" in e.kinds) "Project" else "Task", e.visibility) }
            .sortedWith(compareBy({ it.dueMs }, { it.title }))
    }

    private const val DAY_MS = 86_400_000L

    private fun dayIndex(input: Input, ms: Long): Long? = input.dayOf(ms)?.epochDay

    /**
     * The plan of [days] days starting on [from] (the local day). Pure: the same input gives the same plan. A step or appointment beyond the 14 days the read covers is simply not there, and a deadline is
     * projected as far as the catalogue's 60 days.
     */
    fun project(input: Input, from: Day, days: Int): Plan {
        val dueDays = input.dues.map { it to dayIndex(input, it.dueMs) }
        val plans = (0 until days.coerceAtLeast(0)).map { i ->
            val day = Day.ofEpochDay(from.epochDay + i)
            val start = input.dayStartMs(day)
            val first = i == 0
            val slots = RoutineSchedule.slots(input.routines.map { it.routine }, day, start, from) { r -> r.nextDueMs?.let { input.dayOf(it) } }.filterNot { first && it.routineId in input.closedToday }
            val slotRoutines = slots.map { it.routineId }.toSet()
            val items = ArrayList<Item>()
            slots.forEach { items += Item(ItemKind.SLOT, it.key, it.title, SLOT_POINTS, it.startMs, it.endMs, it.routineId) }
            input.steps.filter { input.dayOf(it.dueMs) == day && it.aboutId !in slotRoutines }.forEach { s ->
                items += if (s.isReminder) Item(ItemKind.REMINDER, s.id, s.about, 0, s.dueMs, null, s.aboutId) else Item(ItemKind.STEP, s.id, s.about, STEP_POINTS, s.dueMs, null, s.aboutId)
            }
            input.appointments.filter { input.dayOf(it.atMs) == day }.forEach { a -> items += Item(ItemKind.APPOINTMENT, a.id, a.title, APPOINTMENT_POINTS, a.atMs, a.endMs ?: (a.atMs + APPOINTMENT_DEFAULT_MS)) }
            dueDays.forEach { (d, dueDay) ->
                when {
                    dueDay == day.epochDay -> items += Item(ItemKind.DEADLINE, d.id, d.title, if (d.hard) HARD_POINTS else SOFT_POINTS, d.dueMs, null, d.id, d.hard)
                    first && dueDay != null && dueDay < day.epochDay -> items += Item(ItemKind.OVERDUE, d.id, d.title, OVERDUE_POINTS, d.dueMs, null, d.id, d.hard)
                    d.hard && d.leadDays > 0 && dueDay != null && day.epochDay in (dueDay - d.leadDays) until dueDay -> items += Item(ItemKind.LEAD, d.id, d.title, LEAD_POINTS, null, null, d.id, true)
                }
            }
            items += input.extraItems(day)
            val ordered = items.sortedWith(compareBy({ it.startMs ?: Long.MAX_VALUE }, { it.kind.ordinal }, { it.title }, { it.id }))
            val load = ordered.sumOf { it.points }
            DayPlan(day, start, ordered, load, input.config.cap(day.isoDow), emptyList())
        }
        return flagged(input, Plan(from, plans))
    }

    private fun flagged(input: Input, plan: Plan): Plan {
        val dueDays = input.dues.associateWith { dayIndex(input, it.dueMs) }
        var idle = 0
        val out = plan.days.map { dp ->
            val flags = ArrayList<Flag>()
            if (dp.overloaded) flags += Flag(FlagKind.OVERLOAD, "${dp.load} points against ${dp.cap}", dp.items.filter { it.points > 0 }.map { it.id }.sorted())
            val timed = dp.items.filter { it.startMs != null && it.endMs != null && it.endMs > it.startMs && it.kind in setOf(ItemKind.SLOT, ItemKind.APPOINTMENT) }
            for (a in timed.indices) for (b in a + 1 until timed.size) {
                val x = timed[a]; val y = timed[b]
                if (x.startMs!! < y.endMs!! && y.startMs!! < x.endMs!!) flags += Flag(FlagKind.CONFLICT, "“${x.title}” and “${y.title}” overlap", listOf(x.id, y.id).sorted())
            }
            // squeeze: a hard deadline within the window with no step planned for it before it, shown on the day its lead begins (or the first day)
            input.dues.filter { it.hard }.forEach { d ->
                val dueDay = dueDays[d] ?: return@forEach
                val begins = maxOf(dueDay - d.leadDays, plan.from.epochDay)
                if (dp.day.epochDay != begins || dueDay < plan.from.epochDay || dueDay - plan.from.epochDay > SQUEEZE_DAYS) return@forEach
                val stepped = input.steps.any { it.aboutId in d.ids && !it.isReminder && it.dueMs <= d.dueMs }
                val leadOverloaded = plan.days.any { it.day.epochDay in begins..dueDay && it.overloaded }
                // 40/2.2 plain words ([Plain]), never "squeeze"
                if (!stepped) flags += Flag(FlagKind.SQUEEZE, Plain.dueNoStepFlag(d.title), listOf(d.id))
                else if (leadOverloaded) flags += Flag(FlagKind.SQUEEZE, Plain.dueBusyFlag(d.title), listOf(d.id))
            }
            idle = if (dp.items.none { it.kind != ItemKind.MILESTONE }) idle + 1 else 0
            if (idle == IDLE_RUN) flags += Flag(FlagKind.IDLE, "nothing planned for $IDLE_RUN days in a row")
            dp.copy(flags = flags)
        }
        return Plan(plan.from, out)
    }

    // ---- 31/3.3 what-if

    /** One proposed change, applied to an in-memory copy of the input. Nothing is written; [ReorgDraft] turns the list into requests. */
    sealed interface Change {
        /** A routine's rhythm: its weekdays and, when given, its window in minutes after midnight. The rule and the single date are cleared (the schedule is the days). */
        data class Rhythm(val routineId: String, val days: Set<Int>, val winStart: Long? = null, val winEnd: Long? = null) : Change

        /** A routine stops (retire or pause): it has no slots. */
        data class RoutineOff(val routineId: String) : Change

        /** A deadline (a Task or a Project) moves to [toMs]. */
        data class MoveDeadline(val id: String, val toMs: Long) : Change

        /** A planned step moves to [toMs]. */
        data class MoveStep(val stepId: String, val toMs: Long) : Change

        /** A Project pauses until [untilMs]: its deadline and the steps about it and its Tasks leave the plan. */
        data class PauseProject(val id: String, val untilMs: Long) : Change
    }

    fun apply(input: Input, changes: List<Change>): Input = changes.fold(input) { cur, c ->
        when (c) {
            is Change.Rhythm -> cur.copy(routines = cur.routines.map { h ->
                if (h.routine.id != c.routineId) h else h.copy(routine = h.routine.copy(days = c.days, rrule = null, nextDueMs = null, winStart = c.winStart ?: h.routine.winStart, winEnd = c.winEnd ?: h.routine.winEnd))
            })
            is Change.RoutineOff -> cur.copy(routines = cur.routines.filterNot { it.routine.id == c.routineId })
            is Change.MoveDeadline -> cur.copy(dues = cur.dues.map { if (it.id == c.id) it.copy(dueMs = c.toMs) else it })
            is Change.MoveStep -> cur.copy(steps = cur.steps.map { if (it.id == c.stepId) it.copy(dueMs = c.toMs) else it })
            is Change.PauseProject -> {
                val ids = cur.dues.firstOrNull { it.id == c.id }?.ids ?: setOf(c.id)
                cur.copy(dues = cur.dues.filterNot { it.id == c.id }, steps = cur.steps.filterNot { it.aboutId in ids })
            }
        }
    }

    /** What differs between two plans of the same days: the load that changed, the flags that went and came, and the deadlines that moved or were left with or without a step. */
    data class Diff(
        val loads: List<LoadChange>, val flagsGone: List<Pair<Day, Flag>>, val flagsMade: List<Pair<Day, Flag>>, val deadlines: List<DeadlineChange>,
    ) {
        data class LoadChange(val day: Day, val before: Int, val after: Int)
        data class DeadlineChange(val id: String, val title: String, val beforeDay: Day?, val afterDay: Day?, val note: String)

        val isEmpty get() = loads.isEmpty() && flagsGone.isEmpty() && flagsMade.isEmpty() && deadlines.isEmpty()

        /** The diff in the words of the screen: "Thu 5 Dec: 10 to 7 points", "one overlap gone", "“Report”: due Fri 6 Dec, keeps its steps". [dayName] writes a day ("Thu 5 Dec"). */
        fun lines(dayName: (Day) -> String): List<String> = buildList {
            loads.forEach { add("${dayName(it.day)}: ${it.before} to ${it.after} points") }
            flagsGone.groupBy { it.second.kind }.forEach { (k, v) -> add("${v.size} ${k.noun}${if (v.size == 1) "" else "s"} gone: " + v.joinToString("; ") { (d, f) -> "${dayName(d)}, ${f.text}" }) }
            flagsMade.groupBy { it.second.kind }.forEach { (k, v) -> add("${v.size} new ${k.noun}${if (v.size == 1) "" else "s"}: " + v.joinToString("; ") { (d, f) -> "${dayName(d)}, ${f.text}" }) }
            deadlines.forEach { add("“${it.title}”: ${it.note}") }
            if (isEmpty) add("No difference in the next weeks.")
        }
    }

    fun diff(before: Plan, after: Plan, beforeInput: Input, afterInput: Input): Diff {
        val loads = before.days.zip(after.days).filter { (b, a) -> b.load != a.load }.map { (b, a) -> Diff.LoadChange(b.day, b.load, a.load) }
        val b = before.flags.toList(); val a = after.flags.toList()
        val gone = b.filter { (d, f) -> a.none { it.first == d && it.second.key == f.key } }
        val made = a.filter { (d, f) -> b.none { it.first == d && it.second.key == f.key } }
        val dls = ArrayList<Diff.DeadlineChange>()
        beforeInput.dues.forEach { d ->
            val d2 = afterInput.dues.firstOrNull { it.id == d.id }
            val day1 = beforeInput.dayOf(d.dueMs)
            when {
                d2 == null -> dls += Diff.DeadlineChange(d.id, d.title, day1, null, "leaves the plan")
                d2.dueMs != d.dueMs -> dls += Diff.DeadlineChange(d.id, d.title, day1, afterInput.dayOf(d2.dueMs), "moves to ${afterInput.dayOf(d2.dueMs)}")
            }
        }
        // a hard deadline that now has, or no longer has, a step planned
        val squeezeBefore = b.filter { it.second.kind == FlagKind.SQUEEZE }.flatMap { it.second.ids }.toSet()
        val squeezeAfter = a.filter { it.second.kind == FlagKind.SQUEEZE }.flatMap { it.second.ids }.toSet()
        (squeezeAfter - squeezeBefore).forEach { id -> afterInput.dues.firstOrNull { it.id == id }?.let { dls += Diff.DeadlineChange(it.id, it.title, afterInput.dayOf(it.dueMs), afterInput.dayOf(it.dueMs), "has no room: no step before it") } }
        (squeezeBefore - squeezeAfter).forEach { id -> afterInput.dues.firstOrNull { it.id == id }?.let { dls += Diff.DeadlineChange(it.id, it.title, afterInput.dayOf(it.dueMs), afterInput.dayOf(it.dueMs), "has room again") } }
        return Diff(loads, gone, made, dls.distinctBy { it.id to it.note })
    }

    /** The plan of [changes] against [input]: before, after and what differs, in one call for the screen. */
    data class WhatIf(val before: Plan, val after: Plan, val diff: Diff, val changed: Input)

    fun whatIf(input: Input, from: Day, days: Int, changes: List<Change>): WhatIf {
        val before = project(input, from, days)
        val changed = apply(input, changes)
        val after = project(changed, from, days)
        return WhatIf(before, after, diff(before, after, input, changed), changed)
    }
}
