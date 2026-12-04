package com.kbhatiya999.jarvis.core.memory

/**
 * 31/4.1 The fields a routine's rhythm is made of beyond the three it always had (`days`, `rrule`, `next_due_at`) and the window: a number of times in a period, an interval in days that advances, a pause
 * and an end date. Written only by the skill (`set a routine's schedule`, skill 13), read by the phone ([RoutineSchedule] evaluates them, [Adherence] counts against them). Plain values: dates are ISO
 * `YYYY-MM-DD` text, because the graph returns a date as text and the phone compares days, not instants.
 *
 * Five rhythms in all: a fixed time (`time_anchor`), a window (`win_start`, `win_end`), any time today (`days` and nothing else), [perPeriod] times in a [period] on any of [daysAllowed], and every
 * [everyDays] days counted from [everyFrom] (`last_done`, or a date for a fixed grid).
 */
data class RoutineRhythm(
    /** `target_per_period`: how many times in the period ("two or three times a week" is 2 or 3: the person's lower number). */
    val perPeriod: Int? = null,
    /** `period`: `week` (Monday to Sunday) or `month`. Absent with [perPeriod] means a week. */
    val period: String? = null,
    /** `days_allowed`: ISO weekdays 1 to 7 on which the slot may come; empty means any day. */
    val daysAllowed: Set<Int> = emptySet(),
    /** `every_days`: the interval of an every-N routine. */
    val everyDays: Int? = null,
    /** `every_from`: `last_done` (floating: the next one is due that many days after the real last time) or an ISO date (a fixed grid from that day). Absent means `last_done`. */
    val everyFrom: String? = null,
    /** `on_miss`: `slide` (a missed one stays open) or `skip` (it dies at midnight). Absent means `slide` for these two rhythms. */
    val onMiss: String? = null,
    /** `pause_until`: no slot, nudge or raise before this day (it comes back on it). */
    val pauseUntil: String? = null,
    /** `ends_on`: the last day of the routine; none after it. */
    val endsOn: String? = null,
) {
    val isPerPeriod get() = (perPeriod ?: 0) > 0
    val isEveryN get() = !isPerPeriod && (everyDays ?: 0) > 0
    val isMonthly get() = period.equals("month", ignoreCase = true)
    val skips get() = onMiss.equals("skip", ignoreCase = true)

    /** True when any of the fields is set: a routine with only these has a schedule, though none of `days`, `rrule` or a window. */
    val any get() = isPerPeriod || isEveryN || pauseUntil != null || endsOn != null

    companion object { val NONE = RoutineRhythm() }
}

/**
 * 31/4.2 One reported day of a routine: the day the report is FOR (the key of its Event, not the day it was said), its closing [type] (done, skipped, partial, missed, unsure) and how many times it was
 * reported ([count]: "twice" is 2). The phone reads the last 35 days of them with the routine ([com.kbhatiya999.jarvis.core.memory.local.WorkingSet.Routine.reports]).
 */
data class DayReport(val day: String, val type: String, val count: Int = 1)
