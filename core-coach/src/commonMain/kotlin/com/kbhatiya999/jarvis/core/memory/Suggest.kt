package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.Horizon

/**
 * 31/3.4 Suggestions by rule, never by a model. Pure functions over the phone's own copies (the catalogue, the horizon read, the lookahead plan, the Stuck cards): each rule finds the things that look wrong and
 * gives the evidence in plain words (40/2.2, [Plain]) and the sentences the person can say to Jarvis ([Suggestion.sayPhrases], 40/2.1).
 *
 * 40/2.1 The phone only listens and queues: a suggestion has no button that decides (no date, no kind, no end is chosen here), only sentences to say or type, because the Gemini Jarvis skill decides at Hand over. Before 40
 * each offer was a [ReorgRequest] the phone built with a value it had chosen (a date seven days ahead, a month's pause, a step moved to a lighter day).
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
        SQUEEZE("s7_squeeze", "A firm deadline with no room to work on it", 1),
        OVERLOAD("s6_overload", "A day with too much in it", 2),
        ONE_OFF("one_off_routine", "A routine that looks like a one-off", 3),
        FORMING("s2_forming", "An aim with no rhythm", 4),
        NO_STEP("s5_no_step", "A project with no step", 5);

        companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } }
    }

    /**
     * A thing the rules found. [key] is `suggest:<rule key>:<item>` (the ledger's id and the mute's). [sayPhrases] are 2 to 3 sentences the person can say to Jarvis or type in the chat, built from the item
     * ([MIN_PHRASES] to [MAX_PHRASES]); [opensPlan] says the card also links to Plan ahead. An overloaded day is no item: its [itemId] is `day:<date>`.
     */
    data class Suggestion(
        val rule: Rule, val itemId: String, val title: String, val evidence: String, val sayPhrases: List<String>, val opensPlan: Boolean = false,
    ) {
        val key get() = KEY_PREFIX + rule.key + ":" + itemId
    }

    const val KEY_PREFIX = "suggest:"
    const val MAX_CARDS = 3
    const val PER_RULE = 2
    const val NOT_NOW_MUTES = 2
    const val MUTE_DAYS = 30
    const val FORMING_DAYS = 7
    const val MIN_PHRASES = 2
    const val MAX_PHRASES = 3
    private const val DAY_MS = 86_400_000L

    /** What the rules read. [plan] is the lookahead of the next weeks (null before the horizon was read); [dayName] and [describe] write a day and a time. */
    data class Input(
        val catalogue: List<CatalogueEntry>, val horizon: Horizon, val plan: Lookahead.Plan?, val stuck: List<Stuck.Card>, val now: Long,
        val dayName: (Day) -> String = { it.toString() }, val describe: (Long) -> String = { it.toString() }, val privateAllowed: Boolean = true,
    )

    /** How many days ahead overload is looked for. */
    const val OVERLOAD_DAYS = 7

    /** A title short enough to say aloud: the phrases carry it whole up to 40 characters. */
    private fun say(title: String) = if (title.length <= 40) title else title.take(39).trimEnd() + "…"

    /**
     * 40/2.1 What to say about a deadline that has passed or keeps coming back, in the words of a Bullet Journal migration and without blame (moving a deadline is normal in a monthly review, not a failure): shift the
     * deadline, do a bit each day, or keep it on the list. A [small] task (a Task, not a Project) should not carry a hard date, so it is also offered to lose it and stay as a next step.
     */
    fun stuckPhrases(title: String, small: Boolean = false): List<String> = say(title).let { t ->
        if (small) listOf("Take the date off $t, keep it as a next step", "Shift the deadline of $t to next Friday", "Keep $t on my list")
        else listOf("Shift the deadline of $t to next Friday", "Do a bit more of $t each day", "Keep $t on my list")
    }

    fun all(i: Input): List<Suggestion> = buildList {
        val cat = i.catalogue.filter { i.privateAllowed || it.visibility == "normal" }
        val byId = cat.associateBy { it.id }

        // S1 a deadline that keeps coming back: the Stuck rule
        i.stuck.forEach { c ->
            add(Suggestion(Rule.STUCK, c.id, Plain.keepsComingBack(c.title), c.line(i.describe), stuckPhrases(c.title, small = byId[c.id]?.let(ParaTree::kindOf) == "Task")))
        }

        // S7 squeeze: a firm deadline with no step planned, or with an overloaded day before it
        i.plan?.flags.orEmpty().filter { it.second.kind == Lookahead.FlagKind.SQUEEZE }.forEach { (_, f) ->
            val id = f.ids.firstOrNull() ?: return@forEach
            val e = byId[id]
            val t = say(e?.title ?: id)
            add(Suggestion(Rule.SQUEEZE, id, f.text.replaceFirstChar { it.uppercase() }, e?.dueMs?.let { Plain.due(it, false, i.describe) } ?: "Has a date", 
                if (e?.let(ParaTree::kindOf) == "Task") listOf("Take the date off $t, keep it as a next step", "Shift the deadline of $t to next Friday", "Break $t into steps")
                else listOf("Shift the deadline of $t to next Friday", "Break $t into steps", "Do a bit more of $t each day"), opensPlan = true))
        }

        // S6 overload: a day of the next week above the cap, with the planned steps that could move to a lighter day
        val plan = i.plan
        plan?.days?.take(OVERLOAD_DAYS)?.filter { it.overloaded }?.forEach { dp ->
            val lighter = plan.days.filter { it.day.epochDay > dp.day.epochDay && it.day.epochDay <= dp.day.epochDay + OVERLOAD_DAYS && it.load + 1 <= it.cap }.minByOrNull { it.load }
            val day = i.dayName(dp.day)
            val moves = if (lighter == null) emptyList() else dp.items.filter { it.kind == Lookahead.ItemKind.STEP }.take(2).map { s -> "Move ${say(s.title)} to ${i.dayName(lighter.day)}" }
            val phrases = (moves + "What can wait on $day?").let { if (it.size >= MIN_PHRASES) it else it + "Move something from $day to a lighter day" }
            add(Suggestion(Rule.OVERLOAD, "day:${dp.day}", "$day has too much in it", Plain.overload(dp.load, dp.cap, lighter?.let { i.dayName(it.day) }, lighter?.load), phrases.take(MAX_PHRASES), opensPlan = true))
        }

        // the one-off routine: its only schedule is one date
        i.horizon.routines.filter { i.privateAllowed || it.routine.visibility == "normal" }.forEach { h ->
            val r = h.routine
            if (r.days.isEmpty() && r.rrule == null && r.nextDueMs != null) {
                val t = say(r.title)
                add(Suggestion(Rule.ONE_OFF, r.id, "“${r.title}” looks like a one-off, not a routine", Plain.oneDateRoutine(i.describe(r.nextDueMs!!)), listOf(
                    "Make $t a task", "Make $t repeat every week", "Retire $t",
                )))
            }
        }

        // S2 an aim with no rhythm for a week
        cat.filter { !it.archived && "Routine" in it.kinds && it.status == "forming" && it.hasSchedule == false }.forEach { e ->
            val days = e.createdMs?.let { ((i.now - it) / DAY_MS).toInt() } ?: return@forEach
            if (days >= FORMING_DAYS) add(Suggestion(Rule.FORMING, e.id, "“${e.title}” has no rhythm yet", Plain.noRhythm(days), say(e.title).let { t ->
                listOf("Do $t on Monday and Thursday", "Keep $t on my list", "Drop $t")
            }))
        }

        // S5 a project with nothing to do next
        val stepped = i.horizon.steps.map { it.aboutId }.toSet()
        cat.filter { !it.archived && "Project" in it.kinds && it.status == "active" && StalledProjects.isStalled(it, i.catalogue, i.now) && it.stepMs == null && it.id !in stepped }.forEach { e ->
            add(Suggestion(Rule.NO_STEP, e.id, "“${e.title}” has no step", Plain.noStepProject(e.dueMs, i.describe), say(e.title).let { t ->
                listOf("Break $t into steps", "Schedule $t for next month", "Drop $t")
            }))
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
