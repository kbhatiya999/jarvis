package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.domain.HardRules

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange

/**
 * 31/2.3 Reorganise by asking Gemini in exact words. A menu action on the PARA screen (or an exit of the Stuck card) is turned into one precise request, shown as a preview with what the phone's own copy
 * says it would touch, and then sent as a Capture whose User line is the request and whose `proposals` carry one `drop`, `edit` or `reschedule` with `confirmed` set to those words and the exact ids
 * ([Preview.proposal]). It works with the skill as it is: nothing here is a new change kind. What Gemini does beyond the listed ids is its own judgement, and the limits say so ([LIMITS]).
 *
 * Pure: no read, no write. The 5.1 `reorg` change kind will replace the sending, not the preview ([Preview.touches] is what `Reorg.preview` of 5.1 will also need).
 */
object ReorgRequest {
    /**
     * One thing the person can ask. [wire] is what a PhoneChange's `values.op` holds ([PhoneChange.OP]); [action] is the proposal kind the Capture carries; [hides] means the item leaves the phone's live lists at
     * once (the overlay hides it and the screen lists it as waiting for Gemini).
     */
    enum class Op(val wire: String, val title: String, val action: Proposals.Action, val hides: Boolean = false) {
        TERMINATE("terminate", "Terminate", Proposals.Action.DROP, hides = true),
        RETIRE("retire", "Retire", Proposals.Action.DROP, hides = true),
        PAUSE("pause", "Pause", Proposals.Action.RESCHEDULE, hides = true),
        CONVERT("convert", "Convert", Proposals.Action.EDIT),
        MOVE("move", "Move", Proposals.Action.EDIT),
        RENAME("rename", "Rename", Proposals.Action.EDIT),

        /** The exits of the Stuck card ([Stuck]): drop it, say it was only a reminder, move its deadline to a date. */
        DROP("drop", "Drop", Proposals.Action.DROP, hides = true),
        ONLY_REMINDER("only_reminder", "Only a reminder", Proposals.Action.EDIT),
        MOVE_DATE("move_date", "Move to a date", Proposals.Action.RESCHEDULE),

        /** 31/3.3 The what-if of Plan ahead: a routine's weekdays and window changed, and one planned step moved to another time. */
        RESCHEDULE("reschedule", "Change the rhythm of", Proposals.Action.RESCHEDULE),
        MOVE_STEP("move_step", "Move a step of", Proposals.Action.RESCHEDULE),

        /** 31/5.2 Drop an Area into another (every note in it and every project that serves it moves, then it is archived), bring a paused item back now, and undo an earlier reorganisation (31/5.4). */
        MERGE_AREA("merge_area", "Merge", Proposals.Action.DROP, hides = true),
        RESUME("resume", "Resume", Proposals.Action.RESCHEDULE),
        UNDO("undo", "Undo", Proposals.Action.EDIT),

        /** 42/2.2 Move a task or project between BuJo horizons (`today`, `week`, `month`, `future`) with optional time band (`morning`, `afternoon`, `evening`, `night`). */
        SET_HORIZON("set_horizon", "Set horizon", Proposals.Action.RESCHEDULE),

        /** 47/2.4 Everyday GTD reorgs: update context `fit`, mark `waiting` on someone/something, or add a child next-action `Task` under a `Project`. */
        SET_FIT("set_fit", "Set context", Proposals.Action.EDIT),
        WAIT_FOR("wait_for", "Wait for", Proposals.Action.RESCHEDULE),
        ADD_TASK("add_task", "Add next action", Proposals.Action.EDIT);

        /** True when the skill has an apply script for the op (31/5.2): a rename is only an edit of a title, which Gemini does with `edit an item`, so it goes as words. */
        val scripted: Boolean get() = this != RENAME

        /** The feature the handshake must list before the phone sends the op as a `reorg` change instead of words. */
        val feature: String get() = when (this) {
            PAUSE, RESUME -> Contract.F_PAUSE
            UNDO -> Contract.F_UNDO
            SET_HORIZON -> Contract.F_DAY_PLAN
            SET_FIT, WAIT_FOR, ADD_TASK -> Contract.F_ITEM_CODES
            else -> Contract.F_REORG
        }

        companion object { fun parse(wire: String?): Op? = entries.firstOrNull { it.wire == wire } }
    }

    /** The item a request is about: its id, title and main kind (Project, Area, Routine, Task ...). */
    data class Target(val id: String, val title: String, val kind: String)

    /** What the menu asked for besides the op: a new [title] (rename), the kind to convert to ([toKind]), the new home ([toId] and [toTitle]) or a date ([atMs]). */
    data class Arg(
        val title: String? = null, val toKind: String? = null, val toId: String? = null, val toTitle: String? = null, val atMs: Long? = null,
        /** 31/3.3 A routine's new weekdays (ISO 1 to 7) and window (minutes after midnight), and the id of the planned step to move. */
        val days: Set<Int>? = null, val winStart: Long? = null, val winEnd: Long? = null, val stepId: String? = null, val stepTitle: String? = null,
        /** 31/5.4 The id of the `reorg` entry an undo takes back. */
        val group: String? = null,
        /** 42/2.2 Target horizon (`today`, `week`, `month`, `future`) and optional approximate time band (`morning`, `afternoon`, `evening`, `night`). */
        val horizon: String? = null, val band: String? = null,
        /** 47/2.4 Optional GTD date/appointment/context/waiting fields (`due_kind`, `end`, `fit`, `waiting_on`). */
        val dueKind: String? = null, val endMs: Long? = null, val fit: String? = null, val waitingOn: String? = null,
    )

    /** The request, ready to show and to send. [touches] and [notChanged] are lines for the sheet; [limits] is [LIMITS]; [values] go on the PhoneChange; [ids] are the exact ids named. */
    data class Preview(
        val op: Op, val target: Target, val request: String, val touches: List<String>, val notChanged: List<String>, val limits: String,
        val proposal: Proposals.Proposal, val values: Map<String, String>, val ids: List<String>,
    ) {
        /** The one line the sheet's button and the Capture's words start from. */
        val title: String get() = "${op.title} “${target.title}”"

        /** The handshake feature the phone needs before it sends this as a `reorg` change. */
        val feature: String get() = op.feature
    }

    /** Said on every sheet: how far this goes until the skill has shapes of its own (31/5.2). */
    const val LIMITS = "Gemini applies this in its next session, from these words. How far it follows them (what else it closes or archives) is its own judgement until the skill has a step for it; nothing is deleted."

    /** At most this many ids are named in one request (more are counted, and Gemini finds the rest from the first). */
    const val MAX_IDS = HardRules.REORG_MAX_IDS

    /** A date a menu offers: [label] ("Tomorrow") and the time, 09:00 local on that day. */
    data class DateChoice(val label: String, val atMs: Long)

    /** Dates made from the clock, [days] days ahead each, at 09:00 local (no model, no typing). A date the clock cannot make is left out. */
    fun dateChoices(clock: AgentClock, days: List<Pair<Int, String>>): List<DateChoice> {
        val now = clock.now()
        return days.mapNotNull { (n, label) -> clock.parseLocal("${clock.localDate(now + n * 86_400_000L)}T09:00")?.takeIf { it > now }?.let { DateChoice(label, it) } }
    }

    /** What the Stuck card's "Move to a date" offers. */
    val STUCK_DAYS = listOf(1 to "Tomorrow", 3 to "In 3 days", 7 to "Next week", 14 to "In two weeks")

    /** What a Pause offers. */
    val PAUSE_DAYS = listOf(7 to "A week", 30 to "A month", 90 to "Three months")

    private val DAY_NAMES = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    private fun hhmm(min: Long) = "${(min / 60).toString().padStart(2, '0')}:${(min % 60).toString().padStart(2, '0')}"

    private fun q(s: String) = "“${s.replace('\n', ' ').take(80)}”"
    private fun ids(list: List<CatalogueEntry>) = list.take(MAX_IDS).joinToString(", ") { "${it.id}: ${q(it.title)}" }

    /** The live things directly in [id] (their `IN` home), and for an Area the Projects that serve it: what a terminate or move would carry along, from the copy. */
    fun children(catalogue: List<CatalogueEntry>, id: String): List<CatalogueEntry> =
        catalogue.filter { !it.archived && (it.homeId == id || it.servesId == id) && it.status !in setOf("done", "dropped") }

    /** Everything filed directly in [id] (or serving it, for an Area) that is not yet archived, whatever its status: what a terminate archives and a merge moves, and the count the script is held to. */
    fun allChildren(catalogue: List<CatalogueEntry>, id: String): List<CatalogueEntry> = catalogue.filter { !it.archived && (it.homeId == id || it.servesId == id) }

    private fun kindWord(kind: String) = when (kind) { "Task" -> "task"; "Project" -> "project"; "Routine" -> "routine"; "Area" -> "area"; "Resource" -> "resource"; else -> kind.lowercase() }

    private fun counts(list: List<CatalogueEntry>): String =
        list.groupingBy(ParaTree::kindOf).eachCount().entries.sortedByDescending { it.value }.joinToString(", ") { "${it.value} ${kindWord(it.key)}${if (it.value == 1) "" else "s"}" }

    /**
     * The preview of [op] on [target] from the phone's [catalogue] copy. [arg] carries what the menu asked for; [describe] writes a time ("Fri 6 Dec"). A missing argument the op needs (a new title, a date, a
     * home) throws [IllegalArgumentException]: the menu asks for it before it builds the preview.
     */
    fun preview(op: Op, target: Target, catalogue: List<CatalogueEntry>, arg: Arg = Arg(), describe: (Long) -> String = { it.toString() }): Preview {
        val kids = children(catalogue, target.id)
        val everyone = allChildren(catalogue, target.id)
        val tasks = kids.filter { "Task" in it.kinds && it.status == "active" }
        val projects = kids.filter { "Project" in it.kinds }
        val what = "the ${kindWord(target.kind)} ${q(target.title)} (id ${target.id})"
        val touches = ArrayList<String>()
        val notChanged = ArrayList<String>()
        val values = LinkedHashMap<String, String>()
        values[PhoneChange.OP] = op.wire
        var when_: String? = null
        val ended = "Keep it and everything in it: delete nothing."
        val request = when (op) {
            Op.TERMINATE -> {
                touches += "ends ${target.kind.lowercase()} ${q(target.title)} (status dropped)"
                if (tasks.isNotEmpty()) touches += "closes ${tasks.size} open task${if (tasks.size == 1) "" else "s"}"
                if (kids.isNotEmpty()) touches += "archives it with ${counts(kids)} in it"
                touches += "dismisses the steps planned about them"
                notChanged += "anything that depends on it: Gemini lists it for you to decide"
                values[PhoneChange.IDS] = (tasks + kids).distinctBy { it.id }.take(MAX_IDS).joinToString(",") { it.id }
                values[PhoneChange.CASCADE] = "close"; values[PhoneChange.COUNT] = everyone.size.toString()
                "Terminate $what. Set its status to dropped, dismiss every pending step about it${if (tasks.isEmpty()) "" else " and about its open tasks (${ids(tasks)})"}, clear its next nudge, then move it " +
                    "${if (kids.isEmpty()) "" else "and what is in it (${ids(kids)}) "}into the Archive. $ended Do not change anything that merely depends on it: tell me about those instead."
            }
            Op.RETIRE -> {
                values[PhoneChange.CASCADE] = "keep"
                touches += "stops ${q(target.title)} (status dropped), without a lasting rule that it must never come back"
                touches += "dismisses its pending steps and archives it"
                "Retire $what: stop it for now. Set its status to dropped, dismiss its pending steps, clear its next nudge and move it into the Archive. Do not create a boundary Principle (I may want it back). $ended"
            }
            Op.PAUSE -> {
                val at = requireNotNull(arg.atMs) { "pause until when" }
                touches += "pauses ${q(target.title)} until ${describe(at)}"
                if (tasks.isNotEmpty()) notChanged += "its ${tasks.size} open task${if (tasks.size == 1) "" else "s"} keep their own dates and state (quiet inside it unless fixed or urgent)"
                touches += "snoozes the steps planned about it"
                values[PhoneChange.TO] = at.toString()
                when_ = describe(at)
                "Pause $what until ${describe(at)} (epoch milliseconds $at). Set its status to waiting with waiting_on 'paused' and wake_at at that time, and snooze every pending step about it. Do not rewrite items inside it; they keep their own dates and state (the phone hides ordinary ones while this is paused and still rings fixed dates, bills, expiries, deposits, money owed, house visits and medicine). It comes back on that date. Delete nothing."
            }
            Op.CONVERT -> {
                val to = requireNotNull(arg.toKind) { "convert to what" }
                touches += "turns ${target.kind.lowercase()} ${q(target.title)} into a ${kindWord(to)}"
                touches += "keeps its id, its home and its history"
                notChanged += "its schedule or date is not invented: you give it afterwards"
                values[PhoneChange.TO] = to
                "Convert $what into a ${kindWord(to)}. Keep the same id, the same home and every step and Event about it; change only what makes it that kind (a routine's rhythm is cleared when it becomes a task; a task that becomes a routine needs a rhythm from me first, so ask me). Do not invent a rhythm or a date."
            }
            Op.MOVE -> {
                val toId = requireNotNull(arg.toId) { "move to where" }
                val toTitle = arg.toTitle ?: toId
                touches += "moves ${q(target.title)} to ${q(toTitle)}"
                if (kids.isNotEmpty()) touches += "its ${counts(kids)} go with it"
                values[PhoneChange.TO] = toId; values[PhoneChange.COUNT] = everyone.size.toString()
                "Move $what to ${q(toTitle)} (id $toId): remove its one home link and give it that home, so it is in exactly one place. Record that it was moved. ${if (kids.isEmpty()) "" else "What is in it (${ids(kids)}) stays in it and goes with it. "}Delete nothing."
            }
            Op.RENAME -> {
                val title = requireNotNull(arg.title?.trim()?.takeIf { it.isNotEmpty() }) { "rename to what" }
                touches += "renames ${q(target.title)} to ${q(title)}"
                values[PhoneChange.TO] = title
                "Rename $what to ${q(title)}. Change only its title (an area keeps its slug). Change nothing else."
            }
            Op.DROP -> {
                touches += "drops ${q(target.title)}: status dropped, its steps dismissed"
                "Drop $what: set its status to dropped, dismiss its pending steps, clear its next nudge. $ended"
            }
            Op.ONLY_REMINDER -> {
                touches += "${q(target.title)} stops being a deadline: no hard date, no more climbing"
                touches += "it stays as a task with no deadline"
                "${q(target.title)} (id ${target.id}) was only a reminder, never a deadline. Clear its due_at and set its due_kind to none so it is no longer a hard deadline, dismiss its pending steps that are past, and keep it as an open task. Do not make it a routine. $ended"
            }
            Op.MOVE_DATE -> {
                val dueKind = arg.dueKind?.trim()?.lowercase()?.takeIf { it in setOf("hard", "soft", "none") }
                val at = if (dueKind == "none") arg.atMs else requireNotNull(arg.atMs) { "move to when" }
                dueKind?.let { values[PhoneChange.DUE_KIND] = it }
                arg.endMs?.let { values[PhoneChange.END] = it.toString() }
                if (at == null) {
                    touches += "clears the deadline of ${q(target.title)} (due_kind none)"
                    "Clear the deadline of $what: clear its due_at and set its due_kind to 'none'. Dismiss the steps that are past. Do not change anything else."
                } else {
                    values[PhoneChange.TO] = at.toString()
                    when_ = describe(at)
                    if (dueKind == null && arg.endMs == null) {
                        touches += "moves the deadline of ${q(target.title)} to ${describe(at)}"
                        "Move the deadline of $what to ${describe(at)} (epoch milliseconds $at): set its due_at to that time and keep its due_kind. Move its next step to match and dismiss the steps that are past. Do not change anything else."
                    } else {
                        val endPart = arg.endMs?.let { "–${describe(it)}" }.orEmpty()
                        val kindPart = dueKind?.let { " ($it)" }.orEmpty()
                        touches += "moves ${q(target.title)} to ${describe(at)}$endPart$kindPart"
                        val endClause = arg.endMs?.let { " and ends_at to ${describe(it)} (epoch milliseconds $it)" }.orEmpty()
                        val kindClause = dueKind?.let { "set its due_kind to '$it'" } ?: "keep its due_kind"
                        "Move the date of $what to ${describe(at)} (epoch milliseconds $at)$endClause: set its date to that time and $kindClause. Move its next step to match and dismiss the steps that are past. Do not change anything else."
                    }
                }
            }
            Op.RESCHEDULE -> {
                val days = requireNotNull(arg.days?.takeIf { it.isNotEmpty() }) { "which days" }.sorted()
                val names = days.joinToString(", ") { DAY_NAMES[it - 1] }
                val window = if (arg.winStart != null && arg.winEnd != null) ", between ${hhmm(arg.winStart)} and ${hhmm(arg.winEnd)}" else ""
                touches += "changes when ${q(target.title)} comes: $names$window"
                notChanged += "everything else about it"
                values[PhoneChange.TO] = days.joinToString(",")
                arg.winStart?.let { values["win_start"] = it.toString() }; arg.winEnd?.let { values["win_end"] = it.toString() }
                "Change the schedule of $what: it comes on $names$window (days as ISO numbers ${days.joinToString(",")}). Use the step that sets a routine's schedule; clear any rule or single date it has, so the days are the whole schedule. Change nothing else about it."
            }
            Op.MOVE_STEP -> {
                val at = requireNotNull(arg.atMs) { "move the step to when" }
                val step = requireNotNull(arg.stepId) { "which step" }
                touches += "moves the step planned for ${q(arg.stepTitle ?: target.title)} to ${describe(at)}"
                values[PhoneChange.TO] = at.toString(); values["step"] = step
                when_ = describe(at)
                "Move the planned step (id $step) about $what to ${describe(at)} (epoch milliseconds $at): set that step's due time to it and leave its action and reason as they are. Do not change anything else."
            }
            Op.MERGE_AREA -> {
                val toId = requireNotNull(arg.toId) { "merge into which area" }
                val toTitle = arg.toTitle ?: toId
                val projects = everyone.filter { "Project" in it.kinds }
                touches += "moves ${everyone.size - projects.size} item${if (everyone.size - projects.size == 1) "" else "s"} and ${projects.size} project${if (projects.size == 1) "" else "s"} into ${q(toTitle)}"
                touches += "then archives the area ${q(target.title)} (kept, never deleted)"
                notChanged += "nothing is deleted; every item keeps its history"
                values[PhoneChange.TO] = toId; values[PhoneChange.CASCADE] = "rehome:$toId"; values[PhoneChange.COUNT] = everyone.size.toString()
                "Merge $what into ${q(toTitle)} (id $toId): give every note that is IN it, and every project that SERVES it (${everyone.size} in all), that area as its one home, then move the area itself into the Archive. Record each move. Delete nothing."
            }
            Op.RESUME -> {
                touches += "brings ${q(target.title)} back now, before its pause ends"
                "Resume $what: set its status to active and clear waiting_on and wake_at. Change nothing else."
            }
            Op.UNDO -> {
                val group = requireNotNull(arg.group) { "undo which change" }
                touches += "puts ${q(target.title)} back as it was before that change (Gemini restores it from the record it wrote)"
                notChanged += "anything changed after that, by you or by Gemini, is left as it is"
                values[PhoneChange.GROUP] = group
                "Undo the earlier change $group about $what: restore what its records say it was (labels, status, home, due time, rhythm), for the item and everything that change moved with it. Change nothing else."
            }
            Op.SET_HORIZON -> {
                val toHorizon = requireNotNull((arg.horizon ?: arg.toKind)?.trim()?.lowercase()?.takeIf { it in HardRules.HORIZONS }) { "which horizon" }
                val band = arg.band?.trim()?.lowercase()?.takeIf { it in HardRules.TIME_ANCHORS }
                touches += "moves ${q(target.title)} to $toHorizon" + (band?.let { " ($it)" } ?: "")
                notChanged += "everything else about it"
                values[PhoneChange.TO] = toHorizon
                band?.let { values["band"] = it }
                arg.atMs?.let { values[PhoneChange.UNTIL] = it.toString(); when_ = describe(it) }
                arg.winEnd?.let { values["win_end"] = it.toString() }
                "Set the horizon of $what to '$toHorizon'" + (band?.let { " with time_anchor '$it'" } ?: "") + ". Update its horizon" + (if (band != null) " and time_anchor" else "") + " only; delete nothing."
            }
            Op.SET_FIT -> {
                val fit = requireNotNull(arg.fit?.trim()?.lowercase()?.takeIf { it in HardRules.GTD_CONTEXTS }) { "which fit" }
                touches += "sets the context of ${q(target.title)} to $fit"
                notChanged += "everything else about it"
                values[PhoneChange.TO] = fit
                "Set the context (fit) of $what to '$fit'. Update its fit only; delete nothing."
            }
            Op.WAIT_FOR -> {
                val waitingOn = requireNotNull(arg.waitingOn?.trim()?.takeIf { it.isNotEmpty() }) { "waiting on who or what" }
                touches += "marks ${q(target.title)} as waiting for ${q(waitingOn)}" + (arg.atMs?.let { " until ${describe(it)}" } ?: "")
                notChanged += "nothing is deleted"
                values[PhoneChange.TO] = waitingOn
                arg.atMs?.let { values[PhoneChange.UNTIL] = it.toString(); when_ = describe(it) }
                "Mark $what as waiting for ${q(waitingOn)}: set its status to 'waiting', waiting_on to ${q(waitingOn)}" +
                    (arg.atMs?.let { ", and wake_at to ${describe(it)} (epoch milliseconds $it)" } ?: "") +
                    ". Do not delete anything."
            }
            Op.ADD_TASK -> {
                val taskTitle = requireNotNull(arg.title?.trim()?.takeIf { it.isNotEmpty() }) { "task title" }
                val fit = arg.fit?.trim()?.lowercase()?.takeIf { it in HardRules.GTD_CONTEXTS }
                val horizon = arg.horizon?.trim()?.lowercase()?.takeIf { it in HardRules.HORIZONS }
                val band = arg.band?.trim()?.lowercase()?.takeIf { it in HardRules.TIME_ANCHORS }
                touches += "adds next action ${q(taskTitle)} under ${q(target.title)}"
                notChanged += "existing tasks in ${q(target.title)}"
                values[PhoneChange.TEXT] = taskTitle
                values[PhoneChange.TO] = taskTitle
                fit?.let { values[PhoneChange.FIT] = it }
                horizon?.let { values["horizon"] = it }
                band?.let { values["band"] = it }
                val opts = listOfNotNull(
                    fit?.let { "fit '$it'" },
                    horizon?.let { "horizon '$it'" },
                    band?.let { "time_anchor '$it'" },
                ).takeIf { it.isNotEmpty() }?.joinToString(", ", " with ", "").orEmpty()
                "Add a new next-action Task ${q(taskTitle)} under $what$opts. Link it IN $what; delete nothing."
            }
        }
        return finish(op, target, request, touches, notChanged, values, when_)
    }

    private fun finish(op: Op, target: Target, request: String, touches: List<String>, notChanged: List<String>, values: Map<String, String>, when_: String?): Preview {
        val words = "$request This is my own tap on the Structure screen: it is confirmed, apply it."
        val proposal = Proposals.Proposal(op.action, "${op.title} ${q(target.title)}", "${target.id}: ${target.title}", null, when_, words, sure = true, why = null, confirmed = words)
        return Preview(op, target, words, touches, notChanged, LIMITS, proposal, values, listOf(target.id) + (values[PhoneChange.IDS]?.split(',')?.filter { it.isNotEmpty() } ?: emptyList()))
    }

    fun change(p: Preview, now: Long, id: String, visibility: String = "normal"): PhoneChange =
        PhoneChange(id, now, ChangeKind.REORG, ChangeTarget(p.target.id, p.target.kind, p.target.title, visibility), p.values, p.title.take(300), "para")

    /** 42/2.2 Builds a [Preview] for [Op.SET_HORIZON] on [target] with optional [band] and resolved step window. */
    fun horizonPreview(
        target: Target,
        horizon: String,
        band: String? = null,
        atMs: Long? = null,
        winEnd: Long? = null,
        catalogue: List<CatalogueEntry> = emptyList(),
        describe: (Long) -> String = { it.toString() },
    ): Preview = preview(
        Op.SET_HORIZON,
        target,
        catalogue,
        Arg(horizon = horizon, band = band, atMs = atMs, winEnd = winEnd),
        describe,
    )
}
