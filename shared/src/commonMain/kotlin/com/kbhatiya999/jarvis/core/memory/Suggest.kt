package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.Horizon

/**
 * 31/3.4 Suggestions by rule, never by a model. Pure functions over the phone's own copies (the catalogue, the horizon read, the lookahead plan, the Stuck cards): each rule finds the things that look wrong and
 * gives the evidence in numbers and the [Offer]s that answer it, every one a [ReorgRequest] (the person taps, the request is previewed and sent to Gemini as in 31/2.3).
 *
 * Delivery is the speak gate's: a suggestion is a [SpeakPolicy.Candidate] of [SpeakPolicy.Origin.SUGGESTION] and the gate always answers digest, so a suggestion is a Today card or a line of the digest and never an
 * interruption (urgency 0; [Memory.admitSuggestions]). At most [MAX_CARDS] are cards at a time ([visible]); the rest wait in the digest. A rule can be switched off, and an item answered "Not now"
 * [NOT_NOW_MUTES] times is muted for [MUTE_DAYS] days (settings: [MemorySettings.suggestOff], [MemorySettings.suggestNotNow]).
 *
 * Rules built (the numbers are those of the design table on page 31): S1 stuck, S2 aim with no rhythm, S5 project with no step, S6 overload, S7 squeeze, and the one-off routine (a routine whose only schedule is one
 * date). Not built: S3 never ticked, S4 repeated one-off, S8 orphan (the Structure screen lists those), S9 undated Project (17 of 17 would fire: noise until the monthly review exists).
 */
object Suggest {
    /** The rule's [key] is what the settings and the ledger name it by; [priority] orders the cards (lowest first). */
    enum class Rule(val key: String, val label: String, val priority: Int) {
        STUCK("s1_stuck", "A deadline that keeps coming back", 0),
        SQUEEZE("s7_squeeze", "A hard deadline with no room", 1),
        OVERLOAD("s6_overload", "An overloaded day", 2),
        ONE_OFF("one_off_routine", "A routine that looks like a one-off", 3),
        FORMING("s2_forming", "An aim with no rhythm", 4),
        NO_STEP("s5_no_step", "A project with no step", 5);

        companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } }
    }

    /** One answer a card offers: a [ReorgRequest.Op] and its argument; [plusDays] asks the caller to make the date (09:00 that many days ahead) because the clock is not in this file. */
    data class Offer(val label: String, val op: ReorgRequest.Op, val arg: ReorgRequest.Arg = ReorgRequest.Arg(), val plusDays: Int? = null, val target: ReorgRequest.Target? = null)

    /**
     * A thing the rules found. [key] is `suggest:<rule key>:<item>` (the ledger's id and the mute's). [target] is the item the offers act on (null for a day); [opensPlan] says the card also opens Plan ahead.
     */
    data class Suggestion(
        val rule: Rule, val itemId: String, val title: String, val evidence: String, val target: ReorgRequest.Target?, val offers: List<Offer>, val opensPlan: Boolean = false,
    ) {
        val key get() = KEY_PREFIX + rule.key + ":" + itemId
    }

    const val KEY_PREFIX = "suggest:"
    const val MAX_CARDS = 3
    const val PER_RULE = 2
    const val NOT_NOW_MUTES = 2
    const val MUTE_DAYS = 30
    const val FORMING_DAYS = 7
    private const val DAY_MS = 86_400_000L

    /** What the rules read. [plan] is the lookahead of the next weeks (null before the horizon was read); [dayName] and [describe] write a day and a time. */
    data class Input(
        val catalogue: List<CatalogueEntry>, val horizon: Horizon, val plan: Lookahead.Plan?, val stuck: List<Stuck.Card>, val now: Long,
        val dayName: (Day) -> String = { it.toString() }, val describe: (Long) -> String = { it.toString() }, val privateAllowed: Boolean = true,
    )

    /** How many days ahead overload is looked for. */
    const val OVERLOAD_DAYS = 7

    fun all(i: Input): List<Suggestion> = buildList {
        val cat = i.catalogue.filter { i.privateAllowed || it.visibility == "normal" }
        val byId = cat.associateBy { it.id }
        fun kind(id: String) = byId[id]?.let(ParaTree::kindOf) ?: "Task"

        // S1 a deadline that keeps coming back: the Stuck rule, with the requests the card's exits send
        i.stuck.forEach { c ->
            add(Suggestion(Rule.STUCK, c.id, "“${c.title}” keeps coming back", c.line(i.describe), ReorgRequest.Target(c.id, c.title, kind(c.id)), listOf(
                Offer("Move to a date", ReorgRequest.Op.MOVE_DATE, plusDays = 7), Offer("Only a reminder", ReorgRequest.Op.ONLY_REMINDER), Offer("Drop", ReorgRequest.Op.DROP),
            )))
        }

        // S7 squeeze: a hard deadline with no step planned, or with an overloaded day before it
        i.plan?.flags.orEmpty().filter { it.second.kind == Lookahead.FlagKind.SQUEEZE }.forEach { (day, f) ->
            val id = f.ids.firstOrNull() ?: return@forEach
            val e = byId[id]
            val target = ReorgRequest.Target(id, e?.title ?: id, e?.let(ParaTree::kindOf) ?: "Task")
            add(Suggestion(Rule.SQUEEZE, id, f.text.replaceFirstChar { it.uppercase() }, "from ${i.dayName(day)}: " + (e?.dueMs?.let { "due ${i.describe(it)}" } ?: "dated"), target, listOf(
                Offer("Move to a date", ReorgRequest.Op.MOVE_DATE, plusDays = 7), Offer("Only a reminder", ReorgRequest.Op.ONLY_REMINDER),
            ), opensPlan = true))
        }

        // S6 overload: a day of the next week above the cap, with the planned steps that could move to a lighter day
        val plan = i.plan
        plan?.days?.take(OVERLOAD_DAYS)?.filter { it.overloaded }?.forEach { dp ->
            val lighter = plan.days.filter { it.day.epochDay > dp.day.epochDay && it.day.epochDay <= dp.day.epochDay + OVERLOAD_DAYS && it.load + 1 <= it.cap }.minByOrNull { it.load }
            val offers = if (lighter == null) emptyList() else dp.items.filter { it.kind == Lookahead.ItemKind.STEP }.take(2).map { s ->
                Offer("Move “${s.title.take(30)}” to ${i.dayName(lighter.day)}", ReorgRequest.Op.MOVE_STEP, ReorgRequest.Arg(atMs = lighter.dayStartMs + 9 * 3_600_000L, stepId = s.id, stepTitle = s.title), target = ReorgRequest.Target(s.aboutId ?: s.id, s.title, "Task"))
            }
            add(Suggestion(Rule.OVERLOAD, "day:${dp.day}", "${i.dayName(dp.day)} is overloaded", "${dp.load} points against ${dp.cap}" + (lighter?.let { "; ${i.dayName(it.day)} has ${it.load}" } ?: ""), null, offers, opensPlan = true))
        }

        // the one-off routine: its only schedule is one date
        i.horizon.routines.filter { i.privateAllowed || it.routine.visibility == "normal" }.forEach { h ->
            val r = h.routine
            if (r.days.isEmpty() && r.rrule == null && r.nextDueMs != null) {
                add(Suggestion(Rule.ONE_OFF, r.id, "“${r.title}” looks like a one-off, not a routine", "it has one date (${i.describe(r.nextDueMs!!)}) and nothing that repeats", ReorgRequest.Target(r.id, r.title, "Routine"), listOf(
                    Offer("Convert to a task", ReorgRequest.Op.CONVERT, ReorgRequest.Arg(toKind = "Task")), Offer("Retire", ReorgRequest.Op.RETIRE),
                )))
            }
        }

        // S2 an aim with no rhythm for a week
        cat.filter { !it.archived && "Routine" in it.kinds && it.status == "forming" && it.hasSchedule == false }.forEach { e ->
            val days = e.createdMs?.let { ((i.now - it) / DAY_MS).toInt() } ?: return@forEach
            if (days >= FORMING_DAYS) add(Suggestion(Rule.FORMING, e.id, "“${e.title}” has no rhythm yet", "an aim with no schedule for $days days", ReorgRequest.Target(e.id, e.title, "Routine"), listOf(
                Offer("Convert to a task", ReorgRequest.Op.CONVERT, ReorgRequest.Arg(toKind = "Task")), Offer("Drop", ReorgRequest.Op.DROP),
            )))
        }

        // S5 a project with nothing to do next
        val stepped = i.horizon.steps.map { it.aboutId }.toSet()
        cat.filter { !it.archived && "Project" in it.kinds && it.status == "active" && it.openTasks == 0 && it.stepMs == null && it.id !in stepped }.forEach { e ->
            add(Suggestion(Rule.NO_STEP, e.id, "“${e.title}” has no step", "no open task and no step planned" + (e.dueMs?.let { ", due ${i.describe(it)}" } ?: ", no date"), ReorgRequest.Target(e.id, e.title, "Project"), listOf(
                Offer("Pause for a month", ReorgRequest.Op.PAUSE, plusDays = 30), Offer("Terminate", ReorgRequest.Op.TERMINATE),
            )))
        }
    }

    /**
     * The cards to show: the suggestions of [all] whose rule is not in [off] and that are not muted ([muted]: key to the time the mute ends), the most important rule first, at most [PER_RULE] of a rule and
     * [MAX_CARDS] in all. The rest are not lost: they wait in the digest (the gate keeps every one).
     */
    fun visible(all: List<Suggestion>, off: Set<String>, muted: Map<String, Long>, now: Long): List<Suggestion> =
        allowed(all, off, muted, now).groupBy { it.rule }.flatMap { (_, l) -> l.take(PER_RULE) }.sortedWith(compareBy({ it.rule.priority }, { it.title })).take(MAX_CARDS)

    /** Every suggestion not switched off or muted: what goes to the gate (the shown ones become cards, the rest the digest). */
    fun allowed(all: List<Suggestion>, off: Set<String>, muted: Map<String, Long>, now: Long): List<Suggestion> =
        all.filter { it.rule.key !in off && (muted[it.key]?.let { until -> until <= now } ?: true) }.sortedWith(compareBy({ it.rule.priority }, { it.title }))

    /** Whether one more "Not now" mutes [count] (already counting it). */
    fun mutes(count: Int) = count >= NOT_NOW_MUTES
}
