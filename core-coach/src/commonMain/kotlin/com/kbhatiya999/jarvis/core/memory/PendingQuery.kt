package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.domain.NowPicker as DomainNowPicker
import com.kbhatiya999.jarvis.domain.PendingFinder

/**
 * T29: Thin adapter bridging [WorkingSet], [CatalogueEntry], and [AgentClock]
 * into the pure multiplatform [PendingFinder] selector over [DomainNowPicker].
 */
object PendingQuery {
    fun find(
        ws: WorkingSet?,
        catalogue: List<CatalogueEntry>,
        hiddenIds: Set<String>,
        clock: AgentClock,
        nowMs: Long,
        dayMode: DayMode,
    ): PendingFinder.Result {
        if (ws == null) return PendingFinder.Result(emptyList(), emptyList())
        val homeById = catalogue.associate { it.id to it.home }
        val candidates = ws.deadlines
            .filter { it.waitingOn != "paused" }
            .map { d ->
                PendingFinder.Candidate(
                    deadline = DomainNowPicker.DeadlineInput(
                        id = d.id,
                        title = d.title,
                        dueMs = d.dueMs,
                        hard = d.hard,
                        visibility = d.visibility,
                        urgency = d.urgency(nowMs),
                        slipping = d.slipping(nowMs),
                        criticality = d.criticality,
                        fit = d.fit,
                        horizon = d.horizon,
                        code = d.code,
                        dueKind = d.dueKind,
                        nextNudgeMs = d.nextNudgeMs,
                    ),
                    home = homeById[d.id],
                )
            }
        return PendingFinder.select(
            candidates = candidates,
            hiddenIds = hiddenIds,
            nowMs = nowMs,
            nowLocal = localDayTime(clock, nowMs),
            isWeekendMode = dayMode == DayMode.WEEKEND,
            toLocalDayTime = { ms -> localDayTime(clock, ms) },
        )
    }

    fun answer(
        ws: WorkingSet?,
        catalogue: List<CatalogueEntry>,
        hiddenIds: Set<String>,
        clock: AgentClock,
        nowMs: Long,
        dayMode: DayMode,
        showRest: Boolean = false,
        forSpeech: Boolean = false,
        headphones: Boolean = false,
    ): PendingFinder.FormattedAnswer = PendingFinder.format(
        result = find(ws, catalogue, hiddenIds, clock, nowMs, dayMode),
        showRest = showRest,
        forSpeech = forSpeech,
        headphones = headphones,
    )

    private fun localDayTime(clock: AgentClock, ms: Long): PendingFinder.LocalDayTime {
        val date = clock.localDate(ms)
        val day = RoutineSchedule.Day.parse(date)
        val dayStart = clock.parseLocal("${date}T00:00")
        val minOfDay = if (dayStart != null) {
            (((ms - dayStart) / 60_000L).toInt()).coerceIn(0, 1439)
        } else {
            clock.hour(ms).coerceIn(0, 23) * 60
        }
        val epochDay = day?.epochDay ?: (ms / 86_400_000L)
        val isoDow = day?.isoDow ?: clock.dayOfWeek(ms)
        return PendingFinder.LocalDayTime(epochDay, isoDow, minOfDay)
    }
}
