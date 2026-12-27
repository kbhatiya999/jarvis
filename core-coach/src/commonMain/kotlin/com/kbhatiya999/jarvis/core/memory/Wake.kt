package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.Feature
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.agent.Trigger
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * Why Jarvis woke: a talk it planned (in the graph, by the phone or by Gemini), its regular look around, the first look of the day, a retry of a
 * talk it could not deliver, a follow-up after handing something to Gemini, or (with powerful models on) a quiet night to sort.
 */
enum class WakeReason { PLANNED, FLOOR, MORNING, BAND_END, RETRY, FOLLOW_UP, NIGHT_SORT, EVENING }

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
    /** The wait between two talks (0 = none). */
    val minGapMs: Long = 0L,
    /** Talks a day at most (0 = no limit). */
    val dailyCap: Int = 0,
    /** The stretches of the day it stays silent in (any number), used while [quietHours] is on. */
    val quietRanges: List<com.kbhatiya999.jarvis.core.HourRange> = listOf(com.kbhatiya999.jarvis.core.HourRange.NIGHT),
    /** The first look after quiet hours is the morning plan. Off: it is just a look. */
    val morning: Boolean = true,
    /** The hour (0 to 23) of the evening look-back, or null for none. */
    val eveningHour: Int? = null,
    /** 30/4.3 The minute of the evening wrap and of the day's sort time (20:30 by default: [eveningHour] 20, 30). */
    val eveningMinute: Int = 0,
    /** 86/2.2 The regular look around. Off: Jarvis wakes only for something planned. */
    val floor: Boolean = true,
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
    /** 14/4.1 The item Jarvis last raised and when: kept after the talk ended (unlike [pendingTalkAbout]), so a bare "done" or "later" a little after it means that item. */
    val raisedAbout: String? = null,
    val raisedAt: Long = 0,
    /** 42/1.1 Optional tag (e.g. `"morning"`) preserved across [WakeReason.RETRY] so deferred morning talks mark `morningDay` on delivery. */
    val pendingTalkTag: String? = null,
    /** Plan 59: Key and kind of the active [AttentionItem] while a voice attention pitch is open. */
    val pendingAttentionKey: String? = null,
    val pendingAttentionKind: String? = null,
)

/** When Jarvis next looks around, and whether it may speak now. Pure: everything it needs is passed in. */
object WakePlanner {
    /**
     * A loop guard, not a speaking limit: a wake that finds nothing to say (a step still pending) re-plans no sooner than this after the last wake, so it cannot ask a model every 30 seconds. Speech is
     * limited only by the settings in [WakeRules].
     */
    const val WAKE_LOOP_GUARD_MS = 5 * 60_000L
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

    /** The next time the clock reads [hour]:[minute] that the evening look-back has not already run on (looked for two days ahead), or null. */
    fun nextEvening(now: Long, hour: Int, log: WakeLog, clock: AgentClock, minute: Int = 0): Long? {
        repeat(3) { d ->
            val date = clock.localDate(now + d * 86_400_000L)
            val at = clock.parseLocal("${date}T${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}") ?: return@repeat
            if (at > now && date != log.eveningDay) return at
        }
        return null
    }

    /** The gap the phone keeps after speaking: longer after each talk that was ignored (two or more in a row), up to eight times. */
    fun gap(rules: WakeRules, log: WakeLog): Long = if (rules.minGapMs <= 0L) 0L else if (log.ignoredInARow < 2) rules.minGapMs else rules.minGapMs * (1L shl (log.ignoredInARow - 1).coerceAtMost(3))

    private fun two(n: Int) = n.toString().padStart(2, '0')

    /**
     * 42/1.1 The next morning-band checkpoint during [[Morning.START_HOUR], [Morning.END_HOUR]): `firstAwake(max(now, start))` on the first day not yet marked in [morningDay], or periodic
     * [Morning.WINDOW_STEP_MS] checks capped at the `10:30` fallback when earlier checks saw the phone locked, or after `10:30` before `12:00` if still undelivered.
     */
    private fun nextMorning(
        now: Long, rules: WakeRules, log: WakeLog, quietUntil: Long, morningPendingUntil: Long, clock: AgentClock, morningDay: String,
    ): WakePlan? {
        if (!rules.morning) return null
        val rhythmEarliest = maxOf(now + 30_000, log.lastWakeAt + WAKE_LOOP_GUARD_MS, quietUntil, morningPendingUntil)
        for (d in 0..1) {
            val date = clock.localDate(now + d * 86_400_000L)
            if (morningDay == date) continue
            val start = clock.parseLocal("${date}T${two(Morning.START_HOUR)}:00") ?: continue
            val end = clock.parseLocal("${date}T${two(Morning.END_HOUR)}:00") ?: continue
            val fallback = clock.parseLocal("${date}T${two(Morning.FALLBACK_HOUR)}:${two(Morning.FALLBACK_MINUTE)}") ?: end
            if (now >= end) continue
            val raw = if (d == 0 && log.lastWakeAt >= start && clock.localDate(log.lastWakeAt) == date) {
                when {
                    now < fallback -> maxOf(rhythmEarliest, minOf(log.lastWakeAt + Morning.WINDOW_STEP_MS, fallback))
                    log.lastWakeAt < fallback -> maxOf(rhythmEarliest, fallback)
                    else -> maxOf(rhythmEarliest, log.lastWakeAt + Morning.WINDOW_STEP_MS)
                }
            } else {
                maxOf(rhythmEarliest, start)
            }
            val at = firstAwake(raw, rules, clock)
            if (clock.localDate(at) == date && at < end) return WakePlan(at, WakeReason.MORNING)
        }
        return null
    }

    /**
     * The next wake: the earliest planned talk (overdue ones at once), a follow-up or retry, the morning-band checkpoint (when [morningDay] is supplied), the regular look around, or the evening; then moved out of
     * quiet hours, past a requested quiet and a used-up quota, never closer than [WAKE_LOOP_GUARD_MS] to the last wake, and to tomorrow once today's cap of
     * spoken talks is reached. Null when speaking up is off.
     *
     * 30/2.4 A planned step is left to an exact timer when it shares the timer's Move id ([exactMoveIds]) or is the same reminder by item and minute ([exactTimers], [ReminderIdentity]): the Move id changes
     * when Gemini applies the entry, the item and the minute do not. 30/2.3 [slots] are today's routine slots ([RoutineSchedule]): the ones that may be raised join the planned steps, and the skill's
     * per-day Moves about a routine that has a slot are ignored; [talkedAbout] (item and time) keeps a slot from being raised twice.
     */
    fun next(
        now: Long, ws: WorkingSet?, rules: WakeRules, log: WakeLog, quietUntil: Long, quotaUntil: Long, clock: AgentClock, exactMoveIds: Set<String> = emptySet(),
        exactTimers: List<ReminderIdentity.Timer> = emptyList(), slots: List<RoutineSchedule.Slot> = emptyList(), talkedAbout: List<Pair<String, Long>> = emptyList(),
        ledger: Ledger = Ledger.EMPTY,
        /** 40/4.1 The ask windows in force: a planned talk or a look around waits for the next one (a hard deadline of urgency 3 does not wait, it may pass as a quiet notification). */
        asks: AskWindows.Windows = AskWindows.Windows.EMPTY,
        /** 40/6.2 and 40/6.3 The phone's own derived raises about the day (readiness checks, the deadline sentinel): planned for like routine slots. */
        derived: List<Intention> = emptyList(),
        /** 42/1.1 The local day (`YYYY-MM-DD`) the morning check-in was already delivered on (`""` if not yet today; null omits morning-band scheduling). */
        morningDay: String? = null,
        /** 42/1.1 Short pending window after an unlock while the `+3 s` morning timer is about to fire. */
        morningPendingUntil: Long = 0L,
        /** 42/3.3 Optional band-end check-in candidate ([BandEnd.scheduledAt]). */
        bandEnd: WakePlan? = null,
        /** Plan 59: Earliest timestamp an [AttentionPacer] candidate becomes eligible to voice-pitch on a `FLOOR` wake. */
        attentionAt: Long? = null,
        /** 70/3 True when an active [AttentionPacer] hard cutoff has 0 to 45 min remaining. */
        attentionImminentHard: Boolean = false,
        /** 148/1.2 Catalogue entries so [WakeCandidates.steps] checks each planned step against its item's date. */
        catById: Map<String, CatalogueEntry> = emptyMap(),
        /** 148/3.1 What the person put off, from the book of turns. */
        holds: Map<String, com.kbhatiya999.jarvis.domain.ItemMoment.Hold> = emptyMap(),
    ): WakePlan? {
        if (!rules.enabled) return null
        val afterTalk = if (log.lastSpokeAt > 0) log.lastSpokeAt + gap(rules, log) else 0L
        val fastEarliest = maxOf(now + 30_000, log.lastWakeAt + WAKE_LOOP_GUARD_MS, quietUntil, quotaUntil)
        val earliest = maxOf(fastEarliest, afterTalk)
        val c = ArrayList<WakePlan>()
        // 30/3.2 + 70/3 Hard/own cutoffs within 45m bypass ledger cooldown and afterTalk delay.
        WakeCandidates.steps(ws, slots, now, talkedAbout, exactMoveIds, exactTimers, ledger, derived, catById = catById, clock = clock, holds = holds).forEach {
            val baseEarliest = if (WakeCandidates.isFastLaneCutoff(it, ws, now)) fastEarliest else earliest
            c += WakePlan(maxOf(WakeCandidates.effectiveMs(it, ledger, ws, now), baseEarliest), WakeReason.PLANNED, it.aboutId, it.moveId)
        }
        if (log.followUpAt > 0) c += WakePlan(maxOf(log.followUpAt, earliest), WakeReason.FOLLOW_UP)
        if (log.retryAt > 0) c += WakePlan(maxOf(log.retryAt, earliest), WakeReason.RETRY, log.pendingTalkAbout)
        // 42/1.1 Decoupled morning band (exempt from gapMs/quotaUntil); added before FLOOR so ties at morning start pick MORNING.
        if (morningDay != null) nextMorning(now, rules, log, quietUntil, morningPendingUntil, clock, morningDay)?.let { c += it }
        // 42/3.3 Optional band-end check-in candidate, added before FLOOR so ties prefer BAND_END.
        if (bandEnd != null) c += bandEnd.copy(at = maxOf(bandEnd.at, earliest))
        // The regular look comes a floor interval after the last one (or from now, the first time), so it never pushes ahead of a planned talk.
        // 30/3.4 With quiet hours off there is still no regular look in the night window ([HourRange.NIGHT]): it waits for the morning.
        var floorAt = maxOf((if (log.lastWakeAt == 0L) now else log.lastWakeAt) + rules.floorMs, earliest)
        if (!rules.quietHours) floorAt = outOfNight(floorAt, clock)
        if (rules.floor) c += WakePlan(floorAt, WakeReason.FLOOR)
        if (attentionAt != null) {
            var attAt = maxOf(attentionAt, if (attentionImminentHard) fastEarliest else earliest)
            if (!rules.quietHours) attAt = outOfNight(attAt, clock)
            c += WakePlan(attAt, WakeReason.FLOOR)
        }
        rules.eveningHour?.let { h -> nextEvening(now, h, log, clock, rules.eveningMinute) }?.takeIf { !rules.isQuiet(clock.hour(it)) }?.let { c += WakePlan(maxOf(it, earliest), WakeReason.EVENING) }
        // 42/1.1 Resolve quiet-hour shifts before selecting the earliest candidate so a midnight FLOOR pushed to 07:00 cannot beat a 07:00 MORNING checkpoint.
        var plan = c.map { if (rules.isQuiet(clock.hour(it.at))) it.copy(at = firstAwake(it.at, rules, clock)) else it }.minByOrNull { it.at } ?: return null
        // 40/4.1 + 70/3 Exempt urgent deadlines and imminent hard cutoffs on PLANNED or FLOOR wakes from non-essential AskWindows throttle.
        if (!asks.isEmpty && (plan.reason == WakeReason.PLANNED || plan.reason == WakeReason.FLOOR || plan.reason == WakeReason.BAND_END)) {
            val aboutTitle = ws?.intentions?.firstOrNull { it.aboutId == plan.aboutId }?.about.orEmpty()
            val plannedFast = plan.reason == WakeReason.PLANNED && ws?.intentions?.firstOrNull { it.aboutId == plan.aboutId }?.let { WakeCandidates.isFastLaneCutoff(it, ws, plan.at) } == true
            val urgent = plannedFast || (plan.reason == WakeReason.PLANNED && (ws?.deadlines?.firstOrNull { it.id == plan.aboutId }?.urgency(plan.at) ?: 0) >= Urgency.MAX) ||
                (plan.reason == WakeReason.FLOOR && attentionImminentHard)
            if (!urgent) AskWindows.nextOpen(plan.at, asks, clock, ledger, plan.aboutId.orEmpty(), aboutTitle) { !rules.isQuiet(clock.hour(it)) }?.takeIf { it > plan.at }?.let { plan = plan.copy(at = it) }
        }
        val day = clock.localDate(plan.at)
        val spoken = if (log.day == day) log.spokenToday else 0
        if (rules.dailyCap > 0 && spoken >= rules.dailyCap) {
            val nextDayAt = nextDayAwake(plan.at, rules, clock)
            val nextReason = if (rules.morning && morningDay != null && morningDay != clock.localDate(nextDayAt)) WakeReason.MORNING else WakeReason.FLOOR
            plan = plan.copy(at = nextDayAt, reason = nextReason, aboutId = null, moveId = null)
        }
        return plan
    }

    /** 30/3.4 The first quarter hour at or after [from] that is outside the night window ([com.kbhatiya999.jarvis.core.HourRange.NIGHT]); [from] itself when it is already outside. */
    fun outOfNight(from: Long, clock: AgentClock): Long {
        if (!com.kbhatiya999.jarvis.core.HourRange.NIGHT.contains(clock.hour(from))) return from
        var t = ceilStep(from)
        repeat(24 * 4 + 1) { if (!com.kbhatiya999.jarvis.core.HourRange.NIGHT.contains(clock.hour(t))) return t; t += STEP_MS }
        return from
    }

    /** 30/2.4 Whether an exact timer already says this planned step: the same reminder by item and minute (or words and minute), whatever Move id it has now. */
    fun isCoveredByTimer(timers: List<ReminderIdentity.Timer>, i: Intention): Boolean =
        timers.isNotEmpty() && ReminderIdentity.covered(timers, ReminderIdentity.Planned(i.aboutId, i.about, i.reason, i.dueMs))
}

/** What the phone senses now, in plain words, and whether Jarvis could speak aloud at this moment. Raw signals never leave the phone. */
data class Senses(
    val canSpeak: Boolean, val whyNot: String? = null, val headphones: Boolean = false, val notes: List<String> = emptyList(),
    /** 30/4.1 The free signals about the person ([Presence]); each default is "not known", which leaves the gate as it was. */
    val asleep: Boolean = false,
    /** The time of the next alarm clock, or null when none is set (or the phone does not say). */
    val nextAlarmMs: Long? = null,
    /** The screen is on and the phone is unlocked (the person is using it); null when the platform does not say. */
    val inUse: Boolean? = null,
    /** Car UI mode, or an audio link whose name reads as a car ([Presence.looksLikeCar]). */
    val car: Boolean = false,
    /** A busy calendar event covers now. Always false with the calendar signal off ([calendarOn]). */
    val inMeeting: Boolean = false,
    val calendarOn: Boolean = false,
    val batteryLow: Boolean = false,
)

/** The platform's half of speaking up: what it senses, and how it reaches the person when it cannot speak. Android sets one; iOS does not. */
interface ProactiveHost {
    fun senses(): Senses

    /** The same moment as coarse signals, for the graph's State slots. */
    fun snapshot(): com.kbhatiya999.jarvis.core.memory.local.SenseSnapshot

    /** Jarvis wanted to talk but could not: a notification showing [shown], a Talk button that starts the talk with [text], and an inline reply. */
    /** 86/2.1 The platform offers every unprompted talk for a tap instead of speaking it. */
    val asksFirst: Boolean get() = false

    fun offerTalk(text: String, shown: String = text) { offerTalk(text, shown, null) }

    /** 42/3.1 Same as [offerTalk], optionally deep-linking notification tap to [openScreen] (e.g. [com.kbhatiya999.jarvis.core.Screens.DAY_PLAN]). */
    fun offerTalk(text: String, shown: String = text, openScreen: String?) { offerTalk(text, shown) }

    /** 145/5.2 [offerTalk] for something private: nothing of it shows on a locked phone. */
    fun offerPrivateTalk(text: String, shown: String, openScreen: String?) { offerTalk(text, shown, openScreen) }

    /** A reply from a notification needs the Gemini app: a notification that copies [prompt] for it. */
    fun offerHandOff(prompt: String)

    /** An answer to a reply typed into a notification. */
    fun answer(text: String)
}

/** The situation a wake gives the model, in plain words: why now, what it planned, how the person answered lately, and the moment. */
object WakeSituation {
    fun describe(
        plan: WakePlan, ws: WorkingSet?, now: Long, clock: AgentClock, senses: Senses?, pendingHandOffs: List<PendingHandOff>, log: WakeLog, facts: PlanFacts? = null, slot: RoutineSchedule.Slot? = null,
        spoken: List<WakeCandidates.Entry> = emptyList(), offered: List<WakeCandidates.Entry> = emptyList(), raisedToday: List<String> = emptyList(), maxSpoken: Int = Batch.DEFAULT_MAX_SPOKEN,
        /** 30/5.1 What the morning brief adds ([MorningBrief.describe]); null for any other wake. */
        brief: String? = null,
        /** 31/6.4 The evening wrap's line about a waiting review ([Reviews.wrapLine]); null for any other wake or when none waits. */
        reviewLine: String? = null,
        /** 40/4.2 For an item at the neglect threshold: its id and the sentence that says the history in plain words ([Neglect.sentence]). */
        history: Map<String, String> = emptyMap(),
        /** 42/3.3 What [DayClose.promptLine] adds to the evening wrap; null when none or for any other wake. */
        dayCloseLine: String? = null,
        /** 42/3.3 What [BandEnd.promptLine] adds to a band-end check-in; null when none or for any other wake. */
        bandEndLine: String? = null,
    ): String = buildString {
        append("It is ").append(clock.describe(now)).append(". ")
        val several = spoken.size > 1 || offered.isNotEmpty()
        when (plan.reason) {
            // 30/3.3 several things are due together: one talk, in this order, at most [maxSpoken]; the rest are only offered.
            WakeReason.PLANNED -> if (several) {
                append("Several things are due together. Raise them in ONE short talk, in this order (at most ").append(maxSpoken).append("): ")
                spoken.forEachIndexed { n, e -> append(n + 1).append(". ").append(describeItem(e, ws, clock, now, history)).append(' ') }
                if (offered.isNotEmpty()) append("Also waiting, only offered (say in a few words that more is waiting and ask if they want it; do not read it out): ").append(offered.joinToString("; ") { "\"${it.candidate.title}\"" }).append(". ")
            } else if (slot != null) {
                // 30/2.3 a routine's window is ending and nothing was reported: no Move was planned, the schedule is the plan.
                append("The window of the routine \"").append(slot.title).append("\" (id ").append(slot.routineId).append(") is ending")
                append(if (slot.essential) ", and it is one of the essential ones" else ", and a deadline depends on it")
                append(", and nothing has been reported for it today. ")
            } else {
                val i = spoken.firstOrNull()?.intention ?: ws?.intentions?.firstOrNull { it.aboutId == plan.aboutId && (plan.moveId == null || it.moveId == plan.moveId) }
                append("You planned this moment: ").append(i?.action ?: "a talk").append(" about \"").append(i?.about ?: plan.aboutId).append("\" (id ").append(plan.aboutId).append(")")
                if (!i?.reason.isNullOrBlank()) append(", because ").append(i!!.reason)
                if (i?.by?.startsWith("gemini") == true) append(" (planned in the Gemini app)")
                append(". ")
                // 14/5.2 the graph's own facts about the item: what it is called and what they said when they set it.
                facts?.title?.let { append("The item itself is \"").append(it).append("\". ") }
                facts?.words?.let { append("What they said when they set it: \"").append(it).append("\". ") }
                facts?.talk?.let { append("The last talk about it: \"").append(it).append("\". ") }
            }
            WakeReason.MORNING -> append("This is your first look of the day: the person has just unlocked the phone. ").also { if (brief != null) append(brief).append(' ') }
            WakeReason.BAND_END -> append("This is a gentle end-of-band check-in: a time band is wrapping up and some essentials or focus picks are still open. ").also { if (!bandEndLine.isNullOrBlank()) append(bandEndLine).append(' ') }
            WakeReason.FLOOR -> append(if (spoken.isNotEmpty()) "This is your regular look around; nothing was planned for now, but these are urgent. Raise only these, nothing else. " else "This is your regular look around; nothing was planned for now. ")
            WakeReason.RETRY -> append("A moment ago you wanted to raise something but could not reach them (busy or away); see if it still matters. ")
            WakeReason.FOLLOW_UP -> append("Earlier you handed something to the Gemini app; see whether the plan changed and say so. ")
            WakeReason.NIGHT_SORT -> append("It is night and the phone is charging: sort what is unsorted (you are the deep side for this). ")
            WakeReason.EVENING -> append("It is evening, your look back at the day: what got done, what slipped, what tomorrow needs. Raise one thing if it matters, otherwise stay quiet. ").also {
                if (!dayCloseLine.isNullOrBlank()) append(dayCloseLine).append(' ')
                if (reviewLine != null) append(reviewLine).append(' ')
            }
        }
        // 30/3.3 the look, the morning, the evening and the follow-up are given what is urgent, in order, as the planned talk is.
        if (plan.reason != WakeReason.PLANNED && plan.reason != WakeReason.RETRY && (spoken.isNotEmpty() || offered.isNotEmpty())) {
            append("Raise at most ").append(maxSpoken).append(" of these, in this order, in ONE short talk: ")
            spoken.forEachIndexed { n, e -> append(n + 1).append(". ").append(describeItem(e, ws, clock, now, history)).append(' ') }
            if (offered.isNotEmpty()) append("Also waiting, only offered (do not read it out): ").append(offered.joinToString("; ") { "\"${it.candidate.title}\"" }).append(". ")
        }
        // 30/3.2 what was already raised today is not raised again.
        if (raisedToday.isNotEmpty()) append("Already raised today, so do not raise it again: ").append(raisedToday.joinToString("; ")).append(". ")
        if (pendingHandOffs.isNotEmpty()) append("Waiting for the Gemini app: ").append(pendingHandOffs.joinToString("; ") { "\"${it.request.take(80)}\"" }).append(". ")
        if (log.ignoredInARow >= 2) append("Your last ${log.ignoredInARow} talks got no answer: raise only what really matters. ")
        if (senses != null) {
            append(if (senses.canSpeak) "You can speak aloud now" else "You cannot speak aloud now (${senses.whyNot ?: "busy"}); what you say goes to a notification")
            append(if (senses.headphones) ", on their headphones. " else if (senses.canSpeak) ", on the phone's speaker: say nothing private. " else ". ")
            if (senses.notes.isNotEmpty()) append("The phone senses: ").append(senses.notes.joinToString("; ")).append(". ")
        }
        if (ws == null) append("What you already know could not be read; read what you need.")
    }

    /** One item of a batch in plain words: what it is, why, how urgent, and when it is due. A private item's reason is left out, as for a single talk. */
    private fun describeItem(e: WakeCandidates.Entry, ws: WorkingSet?, clock: AgentClock, now: Long, history: Map<String, String> = emptyMap()): String = buildString {
        val c = e.candidate
        val i = e.intention
        if (e.slot != null) append("the routine \"").append(c.title).append("\" (id ").append(c.id).append("), its window is ending and nothing was reported")
        else if (i != null) { append(i.action).append(" about \"").append(c.title).append("\" (id ").append(c.id).append(")"); if (i.reason.isNotBlank() && e.visibility == "normal") append(", because ").append(i.reason) }
        else append("the deadline \"").append(c.title).append("\" (id ").append(c.id).append(")")
        if (c.dueMs != null && e.slot == null) {
            val dl = ws?.deadlines?.firstOrNull { it.id == c.id }
            val itemDueMs = dl?.dueMs ?: c.dueMs
            val isFirm = dl?.hard == true || dl?.dueKind?.trim()?.lowercase() == "hard"
            val dec = com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate.check(
                title = dl?.title ?: c.title,
                dueMs = itemDueMs,
                clock = clock,
                nowMs = now,
                isFirm = isFirm,
                textHint = if (dl?.title != null && dl.title != c.title) c.title else "",
            )
            append(", ").append(if (itemDueMs < now && (dec.allowOverdueLabel || isFirm)) "was due " else "due ").append(clock.describe(itemDueMs))
        }
        if (c.urgency > 0) append(" [urgency ").append(c.urgency).append(" of ").append(Urgency.MAX).append(']')
        append('.')
        // 40/4.2 the history is the phone's own count, said in its words; whatever they answer is passed on, nothing is dropped or moved by you
        history[c.id]?.let { append(" Say its history in these words: \"").append(it).append("\" Whatever they answer, pass it to consult_mind; never drop or move it yourself.") }
    }
}

/** 14/5.2 What the graph says about the item a planned talk is about: why the talk is no longer true (or null), the item's title, the words said when it was set, its repeat. */
data class PlanFacts(val gone: String?, val title: String?, val words: String?, val repeatEveryMin: Int?, val repeatLeft: Int?, val talk: String? = null)

/**
 * 14/2.4 A planned talk is a nudge Gemini set, not a record: before the phone speaks about one it asks the graph whether the item is still open and still has a step. [QUERY] reads the item by id
 * (any label); [gone] says why the talk is no longer true, or null when it still is (or the graph could not say). 14/5.2 The same read brings the item's title, the words it came from (the `said`
 * Event it was filed FROM, only for a normal item) and its repeat, so the wake can say what the reminder is for ([facts]).
 */
object PlanCheck {
    const val QUERY = "MATCH (w {id: \$id}) OPTIONAL MATCH (w)-[:FROM]->(e:Event {type: 'said'}) WITH w, collect(e.title)[0] AS words " +
        "CALL { WITH w OPTIONAL MATCH (t:Talk)-[:ABOUT]->(w) WITH t ORDER BY t.ended_at DESC LIMIT 1 RETURN t.summary AS talk } " +
        "RETURN w.title AS title, w.status AS status, EXISTS { (w)-[:IN]->(:Archive) } AS archived, " +
        "CASE WHEN w.next_nudge_at IS NOT NULL THEN 1 ELSE 0 END AS pending, w.next_nudge_at IS NOT NULL AS nudge, " +
        "words, talk, w.repeat_every_min AS every, w.repeat_left AS left, coalesce(w.visibility, 'normal') AS vis"

    fun gone(status: String?, archived: Boolean, pending: Long, nudge: Boolean): String? = when {
        status != null && status != "active" -> "it is $status"
        archived -> "it is archived"
        pending == 0L && !nudge -> "nothing is planned for it any more"
        else -> null
    }

    /** The facts from a row of [QUERY]'s result, or null when the row is not one (no `pending` column: a graph that answered something else). */
    fun facts(fields: List<String>, row: List<kotlinx.serialization.json.JsonElement>): PlanFacts? {
        if ("pending" !in fields) return null
        fun cell(name: String) = (row.getOrNull(fields.indexOf(name)) as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
        val normal = (cell("vis") ?: "normal") == "normal"
        return PlanFacts(
            gone = gone(cell("status"), cell("archived") == "true", cell("pending")?.toDoubleOrNull()?.toLong() ?: 0L, cell("nudge") == "true"),
            title = cell("title")?.takeIf { normal && it.isNotBlank() },
            words = cell("words")?.takeIf { normal && it.isNotBlank() }?.take(300),
            repeatEveryMin = cell("every")?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 },
            repeatLeft = cell("left")?.toDoubleOrNull()?.toInt()?.coerceAtLeast(0),
            talk = cell("talk")?.takeIf { normal && it.isNotBlank() }?.take(200),
        )
    }
}
