package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.Feature
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.agent.Trigger
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * Why Jarvis woke: a talk it planned (in the graph, by the phone or by Gemini), its regular look around, the first look of the day, a retry of a
 * talk it could not deliver, a follow-up after handing something to Gemini, or (with powerful models on) a quiet night to sort.
 */
enum class WakeReason { PLANNED, FLOOR, MORNING, RETRY, FOLLOW_UP, NIGHT_SORT, EVENING }

/** How talkative Jarvis is, as one dial instead of three numbers: talks a day at most, minutes between two talks at least, hours between looks around. */
enum class Talkativeness(val label: String, val dailyCap: Int, val minGapMinutes: Int, val floorHours: Int) {
    RARELY("Rarely", 4, 60, 6), BALANCED("Balanced", 8, 20, 3), OFTEN("Often", 12, 10, 2);

    companion object {
        /** The position these three numbers are, or null when they are the person's own (Custom). */
        fun of(cap: Int, gap: Int, floor: Int) = entries.firstOrNull { it.dailyCap == cap && it.minGapMinutes == gap && it.floorHours == floor }
    }
}

/** One planned wake: when, why, and for a planned talk which want (and Move) it is about. Carried in the timer's payload. */
data class WakePlan(val at: Long, val reason: WakeReason, val aboutId: String? = null, val moveId: String? = null) {
    fun payload() = listOf(reason.name, aboutId.orEmpty(), moveId.orEmpty()).joinToString("|")

    companion object {
        fun parse(at: Long, payload: String): WakePlan {
            val p = payload.split('|')
            return WakePlan(at, WakeReason.entries.firstOrNull { it.name == p.getOrNull(0) } ?: WakeReason.FLOOR, p.getOrNull(1)?.ifBlank { null }, p.getOrNull(2)?.ifBlank { null })
        }
    }
}

/** The phone's own rules for speaking up unasked. The graph says what Jarvis intends; these say when it may. */
data class WakeRules(
    val enabled: Boolean,
    val quietHours: Boolean,
    val floorMs: Long = 3 * 3_600_000L,
    val minGapMs: Long = 20 * 60_000L,
    val dailyCap: Int = 8,
    /** The stretches of the day it stays silent in (any number), used while [quietHours] is on. */
    val quietRanges: List<com.kbhatiya999.jarvis.core.HourRange> = listOf(com.kbhatiya999.jarvis.core.HourRange.NIGHT),
    /** The first look after quiet hours is the morning plan. Off: it is just a look. */
    val morning: Boolean = true,
    /** The hour (0 to 23) of the evening look-back, or null for none. */
    val eveningHour: Int? = null,
) {
    fun isQuiet(hour: Int) = quietHours && com.kbhatiya999.jarvis.core.HourRange.anyContains(quietRanges, hour)
}

/** What the phone remembers about its own speaking up today: for the daily cap, the gap, and backing off when it is ignored (charter G1). */
data class WakeLog(
    val day: String = "",
    val spokenToday: Int = 0,
    val lastSpokeAt: Long = 0,
    val lastWakeAt: Long = 0,
    val ignoredInARow: Int = 0,
    val followUpAt: Long = 0,
    val retryAt: Long = 0,
    val pendingTalkMove: String? = null,
    val pendingTalkAbout: String? = null,
    /** The day (local date) the evening look-back already ran on, so it runs once a day. */
    val eveningDay: String = "",
    /** How many times a talk that could not be spoken has waited for a good moment. */
    val waitTries: Int = 0,
    /**
     * What Jarvis decided to say when it last woke, kept until the talk has been had: a talk that could not be spoken (busy, locked) is tried again with this text, not by asking a
     * model again. [pendingTalkAt] is when it was decided.
     */
    val pendingTalk: String? = null,
    val pendingTalkAt: Long = 0,
)

/** When Jarvis next looks around, and whether it may speak now. Pure: everything it needs is passed in. */
object WakePlanner {
    /** Two wakes are never closer than this (a run costs a model call). */
    const val MIN_SPACING_MS = 10 * 60_000L
    /** A planned talk that came due within this long ago is still raised. */
    const val OVERDUE_GRACE_MS = 12 * 3_600_000L
    private const val STEP_MS = 15 * 60_000L

    private fun ceilStep(t: Long) = (t + STEP_MS - 1).floorDiv(STEP_MS) * STEP_MS

    /** The first moment at or after [from] that is outside quiet hours (on a quarter hour when it had to wait). */
    fun firstAwake(from: Long, rules: WakeRules, clock: AgentClock): Long {
        if (!rules.isQuiet(clock.hour(from))) return from
        var t = ceilStep(from)
        repeat(24 * 4 + 1) { if (!rules.isQuiet(clock.hour(t))) return t; t += STEP_MS }
        return from
    }

    /** The first waking moment of the next local day after [from]. */
    fun nextDayAwake(from: Long, rules: WakeRules, clock: AgentClock): Long {
        val today = clock.localDate(from)
        var t = ceilStep(from)
        repeat(2 * 24 * 4) { if (clock.localDate(t) != today) return firstAwake(t, rules, clock); t += STEP_MS }
        return firstAwake(t, rules, clock)
    }

    /** The next time the clock reads [hour]:00 that the evening look-back has not already run on (looked for two days ahead), or null. */
    fun nextEvening(now: Long, hour: Int, log: WakeLog, clock: AgentClock): Long? {
        var t = ceilStep(now)
        repeat(2 * 24 * 4) { if (clock.hour(t) == hour && clock.localDate(t) != log.eveningDay) return t; t += STEP_MS }
        return null
    }

    /** The gap the phone keeps after speaking: longer after each talk that was ignored (two or more in a row), up to eight times. */
    fun gap(rules: WakeRules, log: WakeLog): Long = if (log.ignoredInARow < 2) rules.minGapMs else rules.minGapMs * (1L shl (log.ignoredInARow - 1).coerceAtMost(3))

    /**
     * The next wake: the earliest planned talk (overdue ones at once), a follow-up or retry, the regular look around, or the morning; then moved out of
     * quiet hours, past a requested quiet and a used-up quota, never closer than [MIN_SPACING_MS] to the last wake, and to tomorrow once today's cap of
     * spoken talks is reached. Null when speaking up is off.
     */
    fun next(now: Long, ws: WorkingSet?, rules: WakeRules, log: WakeLog, quietUntil: Long, quotaUntil: Long, clock: AgentClock): WakePlan? {
        if (!rules.enabled) return null
        val earliest = maxOf(now + 30_000, log.lastWakeAt + MIN_SPACING_MS, quietUntil, quotaUntil)
        val c = ArrayList<WakePlan>()
        ws?.intentions?.filter { it.dueMs >= now - OVERDUE_GRACE_MS }?.forEach { c += WakePlan(maxOf(it.dueMs, earliest), WakeReason.PLANNED, it.aboutId, it.moveId) }
        if (log.followUpAt > 0) c += WakePlan(maxOf(log.followUpAt, earliest), WakeReason.FOLLOW_UP)
        if (log.retryAt > 0) c += WakePlan(maxOf(log.retryAt, earliest), WakeReason.RETRY, log.pendingTalkAbout)
        // The regular look comes a floor interval after the last one (or from now, the first time), so it never pushes ahead of a planned talk.
        c += WakePlan(maxOf((if (log.lastWakeAt == 0L) now else log.lastWakeAt) + rules.floorMs, earliest), WakeReason.FLOOR)
        rules.eveningHour?.let { h -> nextEvening(now, h, log, clock) }?.takeIf { !rules.isQuiet(clock.hour(it)) }?.let { c += WakePlan(maxOf(it, earliest), WakeReason.EVENING) }
        var plan = c.minBy { it.at }
        val morning = if (rules.morning) WakeReason.MORNING else WakeReason.FLOOR
        if (rules.isQuiet(clock.hour(plan.at))) {
            val awake = firstAwake(plan.at, rules, clock)
            plan = plan.copy(at = awake, reason = if (plan.reason == WakeReason.FLOOR) morning else plan.reason)
        }
        val day = clock.localDate(plan.at)
        val spoken = if (log.day == day) log.spokenToday else 0
        if (spoken >= rules.dailyCap) plan = plan.copy(at = nextDayAwake(plan.at, rules, clock), reason = morning, aboutId = null, moveId = null)
        return plan
    }

    /** Why Jarvis must not speak up now, or null. Checked on every wake before any model runs. */
    fun mustStayQuiet(now: Long, rules: WakeRules, log: WakeLog, quietUntil: Long, quotaUntil: Long, clock: AgentClock): String? = when {
        !rules.enabled -> "speaking up on its own is off"
        now < quietUntil -> "you asked for quiet until ${clock.describe(quietUntil)}"
        rules.isQuiet(clock.hour(now)) -> "quiet hours"
        log.day == clock.localDate(now) && log.spokenToday >= rules.dailyCap -> "today's ${rules.dailyCap} talks are done"
        log.lastSpokeAt > 0 && now - log.lastSpokeAt < gap(rules, log) -> "it spoke up ${(now - log.lastSpokeAt) / 60_000} min ago" + if (log.ignoredInARow >= 2) " and the last talks were ignored" else ""
        now < quotaUntil -> "the free model limit is used up for now"
        else -> null
    }
}

/** What the phone senses now, in plain words, and whether Jarvis could speak aloud at this moment. Raw signals never leave the phone. */
data class Senses(val canSpeak: Boolean, val whyNot: String? = null, val headphones: Boolean = false, val notes: List<String> = emptyList())

/** The platform's half of speaking up: what it senses, and how it reaches the person when it cannot speak. Android sets one; iOS does not. */
interface ProactiveHost {
    fun senses(): Senses

    /** The same moment as coarse signals, for the graph's State slots. */
    fun snapshot(): com.kbhatiya999.jarvis.core.memory.local.SenseSnapshot

    /** Jarvis wanted to talk but could not: a notification showing [shown], a Talk button that starts the talk with [text], and an inline reply. */
    fun offerTalk(text: String, shown: String = text)

    /** A reply from a notification needs the Gemini app: a notification that copies [prompt] for it. */
    fun offerHandOff(prompt: String)

    /** An answer to a reply typed into a notification. */
    fun answer(text: String)
}

/** The situation a wake gives the model, in plain words: why now, what it planned, how the person answered lately, and the moment. */
object WakeSituation {
    fun describe(plan: WakePlan, ws: WorkingSet?, now: Long, clock: AgentClock, senses: Senses?, pendingHandOffs: List<PendingHandOff>, log: WakeLog): String = buildString {
        append("It is ").append(clock.describe(now)).append(". ")
        when (plan.reason) {
            WakeReason.PLANNED -> {
                val i = ws?.intentions?.firstOrNull { it.aboutId == plan.aboutId && (plan.moveId == null || it.moveId == plan.moveId) }
                append("You planned this moment: ").append(i?.action ?: "a talk").append(" about \"").append(i?.about ?: plan.aboutId).append("\" (id ").append(plan.aboutId).append(")")
                if (!i?.reason.isNullOrBlank()) append(", because ").append(i!!.reason)
                if (i?.by?.startsWith("gemini") == true) append(" (planned in the Gemini app)")
                append(". ")
            }
            WakeReason.MORNING -> append("This is your first look of the day. ")
            WakeReason.FLOOR -> append("This is your regular look around; nothing was planned for now. ")
            WakeReason.RETRY -> append("A moment ago you wanted to raise something but could not reach them (busy or away); see if it still matters. ")
            WakeReason.FOLLOW_UP -> append("Earlier you handed something to the Gemini app; see whether the plan changed and say so. ")
            WakeReason.NIGHT_SORT -> append("It is night and the phone is charging: sort what is unsorted (you are the deep side for this). ")
            WakeReason.EVENING -> append("It is evening, your look back at the day: what got done, what slipped, what tomorrow needs. Raise one thing if it matters, otherwise stay quiet. ")
        }
        if (pendingHandOffs.isNotEmpty()) append("Waiting for the Gemini app: ").append(pendingHandOffs.joinToString("; ") { "\"${it.request.take(80)}\"" }).append(". ")
        if (log.ignoredInARow >= 2) append("Your last ${log.ignoredInARow} talks got no answer: raise only what really matters. ")
        if (senses != null) {
            append(if (senses.canSpeak) "You can speak aloud now" else "You cannot speak aloud now (${senses.whyNot ?: "busy"}); what you say goes to a notification")
            append(if (senses.headphones) ", on their headphones. " else if (senses.canSpeak) ", on the phone's speaker: say nothing private. " else ". ")
            if (senses.notes.isNotEmpty()) append("The phone senses: ").append(senses.notes.joinToString("; ")).append(". ")
        }
        if (ws == null) append("What you already know could not be read; read what you need.")
    }
}

/** The memory's wake-ups as an agent feature: one timer, `wake:next`, re-armed after every look; a stale one re-plans quietly. */
class WakeFeature(private val memory: Memory) : Feature {
    override val name = "wake"
    override fun owns(id: String) = id.startsWith(PREFIX)
    override fun handles(trigger: Trigger) = trigger is Trigger.Timer && owns(trigger.id)

    override suspend fun handle(trigger: Trigger): Outcome {
        val t = trigger as Trigger.Timer
        return memory.wake(WakePlan.parse(t.scheduledAt, t.payload))
    }

    override fun missed(id: String, at: Long): Boolean {
        memory.planNextWake()
        return true
    }

    companion object {
        const val PREFIX = "wake:"
        const val TIMER = "wake:next"
    }
}
