package com.kbhatiya999.jarvis.core.memory

/**
 * 86/1.2 Pure KMP (`commonMain`) calendar schedule engine: expands `repeat`
 * (`daily`, `weekdays`, `weekly`, `monthly`) on `:Appointment` (`starts_at` is the
 * first occurrence) and must-confirm `:Task` (`due_at` is the next occurrence),
 * identifies missed hard deadlines for today, and computes plain `"free until HH:MM"`
 * / `"free after HH:MM"` gaps between fixed appointments.
 */
object CalendarSchedule {

    data class SourceAppointment(
        val id: String,
        val title: String,
        val startsMs: Long,
        val endsMs: Long? = null,
        val repeat: String? = null,
        val prepLeadMin: Int? = null,
        val visibility: String = "normal",
        val code: String? = null,
    )

    data class SourceDeadline(
        val id: String,
        val title: String,
        val dueMs: Long?,
        val hard: Boolean,
        val repeat: String? = null,
        val isTask: Boolean = true,
        val visibility: String = "normal",
        val code: String? = null,
        val homeId: String? = null,
        val homeTitle: String? = null,
    )

    data class ScheduledAppointment(
        val id: String,
        val title: String,
        val occurrenceStartMs: Long,
        val occurrenceEndMs: Long?,
        val startMin: Int,
        val endMin: Int?,
        val leaveMin: Int?,
        val repeat: String?,
        val prepLeadMin: Int?,
        val visibility: String,
        val code: String?,
        val seriesStartsMs: Long,
        val seriesEndsMs: Long?,
    ) {
        val isRepeating: Boolean get() = repeat != null
    }

    data class ScheduledDeadline(
        val id: String,
        val title: String,
        val occurrenceDueMs: Long,
        val hard: Boolean,
        val repeat: String?,
        val isTask: Boolean,
        val visibility: String,
        val code: String?,
        val homeId: String?,
        val homeTitle: String?,
        val seriesDueMs: Long,
    )

    data class FreeGap(
        val startMin: Int,
        val endMin: Int?,
        val label: String,
    )

    data class DaySchedule(
        val day: RoutineSchedule.Day,
        val appointments: List<ScheduledAppointment>,
        val hardDeadlines: List<ScheduledDeadline>,
        val dueTasks: List<ScheduledDeadline>,
        val missedHardDeadlines: List<ScheduledDeadline>,
        val gaps: List<FreeGap>,
    )

    fun normalizeRepeat(raw: String?): String? =
        raw?.trim()?.lowercase()?.takeIf { it in Contract.REPEAT_VALUES }

    fun repeatLabel(repeat: String?): String? = when (normalizeRepeat(repeat)) {
        "daily" -> "Daily"
        "weekdays" -> "Weekdays"
        "weekly" -> "Weekly"
        "monthly" -> "Monthly"
        else -> null
    }

    fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
        else -> 30
    }

    /**
     * Pure recurrence rule on calendar dates. [anchorDay] is `starts_at` for an Appointment
     * (first occurrence) or `due_at` for a repeating Task (next occurrence).
     */
    fun occursOn(
        anchorDay: RoutineSchedule.Day,
        repeat: String?,
        targetDay: RoutineSchedule.Day,
    ): Boolean {
        if (targetDay.epochDay < anchorDay.epochDay) return false
        if (targetDay == anchorDay) return true
        return when (normalizeRepeat(repeat)) {
            "daily" -> true
            "weekdays" -> targetDay.isoDow in 1..5
            "weekly" -> targetDay.isoDow == anchorDay.isoDow
            "monthly" -> targetDay.day == minOf(anchorDay.day, daysInMonth(targetDay.year, targetDay.month))
            else -> false
        }
    }

    fun formatHm(minuteOfDay: Int): String {
        val m = minuteOfDay.mod(24 * 60)
        val hh = (m / 60).toString().padStart(2, '0')
        val mm = (m % 60).toString().padStart(2, '0')
        return "$hh:$mm"
    }

    fun freeGaps(
        appointments: List<ScheduledAppointment>,
        isToday: Boolean,
        nowMin: Int?,
    ): List<FreeGap> {
        if (appointments.isEmpty()) return emptyList()
        data class Span(val start: Int, val end: Int, val explicitEnd: Boolean)
        val raw = appointments
            .sortedBy { it.startMin }
            .map { a ->
                val end = a.endMin?.coerceAtLeast(a.startMin) ?: (a.startMin + 60).coerceAtMost(24 * 60)
                Span(a.startMin, end, a.endMin != null)
            }
        val merged = mutableListOf<Span>()
        for (s in raw) {
            val prev = merged.lastOrNull()
            if (prev == null || s.start > prev.end) {
                merged += s
            } else {
                merged[merged.lastIndex] = Span(
                    start = prev.start,
                    end = maxOf(prev.end, s.end),
                    explicitEnd = if (s.end >= prev.end) s.explicitEnd else prev.explicitEnd,
                )
            }
        }
        val out = mutableListOf<FreeGap>()
        val dayAnchor = if (isToday && nowMin != null) nowMin else 8 * 60
        val first = merged.first()
        if (first.start - dayAnchor >= 15) {
            out += FreeGap(dayAnchor, first.start, "free until ${formatHm(first.start)}")
        }
        for (i in 0 until merged.lastIndex) {
            val cur = merged[i]
            val next = merged[i + 1]
            if (next.start - cur.end >= 15) {
                out += FreeGap(cur.end, next.start, "free until ${formatHm(next.start)}")
            }
        }
        val last = merged.last()
        val endAnchor = last.end
        if (endAnchor < 22 * 60 && (!isToday || nowMin == null || nowMin < 22 * 60)) {
            out += FreeGap(endAnchor, null, "free after ${formatHm(endAnchor)}")
        }
        return out
    }

    fun expandDay(
        day: RoutineSchedule.Day,
        today: RoutineSchedule.Day,
        nowMin: Int?,
        appointments: List<SourceAppointment>,
        deadlines: List<SourceDeadline>,
        localDate: (Long) -> String,
        localMinuteOfDay: (Long) -> Int,
        toEpochMs: (RoutineSchedule.Day, Int) -> Long?,
    ): DaySchedule {
        val dayAppts = appointments.mapNotNull { src ->
            val anchorDay = RoutineSchedule.Day.parse(localDate(src.startsMs)) ?: return@mapNotNull null
            val rep = normalizeRepeat(src.repeat)
            if (!occursOn(anchorDay, rep, day)) return@mapNotNull null
            val startMin = localMinuteOfDay(src.startsMs).coerceIn(0, 24 * 60 - 1)
            val durMin = src.endsMs?.takeIf { it > src.startsMs }?.let { ((it - src.startsMs) / 60_000L).toInt() }
            val occStart = if (day == anchorDay) src.startsMs else (toEpochMs(day, startMin) ?: return@mapNotNull null)
            val occEnd = durMin?.let { occStart + it * 60_000L }
            val endMin = durMin?.let { startMin + it }
            val prep = src.prepLeadMin?.takeIf { it > 0 }
            val leaveMin = prep?.let { (startMin - it).coerceAtLeast(0) }
            ScheduledAppointment(
                id = src.id,
                title = src.title,
                occurrenceStartMs = occStart,
                occurrenceEndMs = occEnd,
                startMin = startMin,
                endMin = endMin,
                leaveMin = leaveMin,
                repeat = rep,
                prepLeadMin = prep,
                visibility = src.visibility,
                code = src.code,
                seriesStartsMs = src.startsMs,
                seriesEndsMs = src.endsMs,
            )
        }.sortedWith(compareBy({ it.startMin }, { it.title }))

        val isToday = day == today
        val hardToday = mutableListOf<ScheduledDeadline>()
        val dueTodayTasks = mutableListOf<ScheduledDeadline>()
        val missedHard = mutableListOf<ScheduledDeadline>()

        for (d in deadlines) {
            val dueMs = d.dueMs ?: continue
            val anchorDay = RoutineSchedule.Day.parse(localDate(dueMs)) ?: continue
            val rep = if (d.isTask) normalizeRepeat(d.repeat) else null
            if (isToday && d.hard && anchorDay.epochDay < today.epochDay) {
                missedHard += ScheduledDeadline(
                    id = d.id,
                    title = d.title,
                    occurrenceDueMs = dueMs,
                    hard = true,
                    repeat = rep,
                    isTask = d.isTask,
                    visibility = d.visibility,
                    code = d.code,
                    homeId = d.homeId,
                    homeTitle = d.homeTitle,
                    seriesDueMs = dueMs,
                )
            }
            if (!occursOn(anchorDay, rep, day)) continue
            val dueMin = localMinuteOfDay(dueMs).coerceIn(0, 24 * 60 - 1)
            val occDue = if (day == anchorDay) dueMs else (toEpochMs(day, dueMin) ?: continue)
            val row = ScheduledDeadline(
                id = d.id,
                title = d.title,
                occurrenceDueMs = occDue,
                hard = d.hard,
                repeat = rep,
                isTask = d.isTask,
                visibility = d.visibility,
                code = d.code,
                homeId = d.homeId,
                homeTitle = d.homeTitle,
                seriesDueMs = dueMs,
            )
            if (d.hard) {
                hardToday += row
            } else if (d.isTask) {
                dueTodayTasks += row
            }
        }

        val sortedHard = hardToday.sortedWith(compareBy({ it.occurrenceDueMs }, { it.title }))
        val sortedTasks = dueTodayTasks.sortedWith(compareBy({ it.occurrenceDueMs }, { it.title }))
        val sortedMissed = missedHard.sortedWith(compareBy({ it.seriesDueMs }, { it.title }))
        val gaps = freeGaps(dayAppts, isToday = isToday, nowMin = if (isToday) nowMin else null)

        return DaySchedule(
            day = day,
            appointments = dayAppts,
            hardDeadlines = sortedHard,
            dueTasks = sortedTasks,
            missedHardDeadlines = sortedMissed,
            gaps = gaps,
        )
    }
}
