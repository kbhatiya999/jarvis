package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.domain.NowPicker as DomainNowPicker

/**
 * Thin adapter over [DomainNowPicker] keeping existing call sites and read-model types intact
 * while the pure selection logic lives in the dependency-free `:domain` module (handover 113/1.1).
 */
object NowPicker {
    data class Prereq(val ownerLabel: String, val atMin: Int, val label: String, val readySource: ReadyChecks.Source?)

    data class AnchorStrip(val line: String, val nextAnchorLabel: String?, val prereq: Prereq?)

    data class ActionPick(
        val id: String,
        val title: String,
        val dueMs: Long?,
        val hard: Boolean,
        val fit: String?,
        val visibility: String,
        val urgency: Int,
        val tip: String?,
        val dueLine: String? = null,
        val nextNudgeMs: Long? = null,
    )

    data class RoutinesLeft(val openCount: Int, val routines: List<WorkingSet.Routine>)

    /** Plan 66: Official GTD Hard Landscape commitment (fixed-time Appointment or hard cutoff). */
    data class HardItem(
        val id: String?,
        val title: String,
        val atMs: Long?,
        val endMs: Long? = null,
        val isAppointment: Boolean,
        val hard: Boolean,
        val code: String? = null,
        val visibility: String = "normal",
    )

    data class State(
        val anchors: AnchorStrip,
        val primary: ActionPick?,
        val alternates: List<ActionPick>,
        val routines: RoutinesLeft,
        val clearLine: String,
        val overdueNudgesCount: Int = 0,
        val hardLandscape: List<HardItem> = emptyList(),
        val waitingForCount: Int = 0,
    )

    /** 65/1.1 Active undated tasks (`due_kind = 'none'`) with `next_nudge_at` older than 48h decay out of `Today`/`Now`. */
    const val STALE_UNDATED_NUDGE_MS = DomainNowPicker.STALE_UNDATED_NUDGE_MS

    fun isStaleUndatedNudge(
        dueMs: Long?,
        hard: Boolean,
        dueKind: String?,
        nextNudgeMs: Long?,
        nowMs: Long,
    ): Boolean = DomainNowPicker.isStaleUndatedNudge(dueMs, hard, dueKind, nextNudgeMs, nowMs)

    fun isStaleUndatedNudge(d: WorkingSet.Deadline, nowMs: Long): Boolean =
        DomainNowPicker.isStaleUndatedNudge(d.dueMs, d.hard, d.dueKind, d.nextNudgeMs, nowMs)

    fun build(
        dayPlan: LivingDay.Plan?,
        nowMin: Int,
        readySources: List<ReadyChecks.Source>,
        ws: WorkingSet?,
        routinesToday: List<WorkingSet.Routine>,
        gtdFilter: GtdContext,
        hiddenIds: Set<String>,
        dependLine: (String) -> String?,
        nowMs: Long,
        describe: (Long) -> String,
        hhmm: (Int) -> String = LivingDay::hhmm,
    ): State {
        val ready = readySources.firstOrNull()
        val openRoutines = routinesToday.filter { it.reported == null || it.reported !in Contract.CLOSING_RESULTS }
        val selection = DomainNowPicker.build(
            dayPlan = dayPlan?.toDomain(nowMin),
            nowMin = nowMin,
            readyPrereq = ready?.toDomain(),
            deadlines = ws?.deadlines.orEmpty().map { it.toDomain(nowMs) },
            hurdles = ws?.hurdles.orEmpty().map { it.toDomain() },
            appointments = ws?.appointments.orEmpty().map { it.toDomain() },
            routinesToday = openRoutines.map { DomainNowPicker.RoutineInput(it.id, isOpen = true) },
            gtdFilterWire = gtdFilter.wire,
            hiddenIds = hiddenIds,
            dependLine = dependLine,
            waitingForCount = ws?.waitingFor.orEmpty().size,
            nowMs = nowMs,
            describe = describe,
            hhmm = hhmm,
        )
        return State(
            anchors = selection.anchors.toLegacy(ready),
            primary = selection.primary?.toLegacy(),
            alternates = selection.alternates.map { it.toLegacy() },
            routines = RoutinesLeft(selection.openRoutineCount, openRoutines),
            clearLine = selection.clearLine,
            overdueNudgesCount = selection.overdueNudgesCount,
            hardLandscape = selection.hardLandscape.map { it.toLegacy() },
            waitingForCount = selection.waitingForCount,
        )
    }

    fun anchorStrip(
        plan: LivingDay.Plan?,
        nowMin: Int,
        readySources: List<ReadyChecks.Source>,
        hhmm: (Int) -> String,
    ): AnchorStrip {
        val ready = readySources.firstOrNull()
        return DomainNowPicker.anchorStrip(
            plan = plan?.toDomain(nowMin),
            nowMin = nowMin,
            readyPrereq = ready?.toDomain(),
            hhmm = hhmm,
        ).toLegacy(ready)
    }

    fun pickActions(
        deadlines: List<WorkingSet.Deadline>,
        hurdles: List<WorkingSet.Hurdle>,
        gtdFilter: GtdContext,
        hiddenIds: Set<String>,
        dependLine: (String) -> String?,
        nowMs: Long,
        describe: (Long) -> String,
    ): List<ActionPick> = DomainNowPicker.pickActions(
        deadlines = deadlines.map { it.toDomain(nowMs) },
        hurdles = hurdles.map { it.toDomain() },
        gtdFilterWire = gtdFilter.wire,
        hiddenIds = hiddenIds,
        dependLine = dependLine,
        nowMs = nowMs,
        describe = describe,
    ).map { it.toLegacy() }

    private fun LivingDay.Plan.toDomain(nowMin: Int) = DomainNowPicker.DayPlanInput(
        hasAnchors = hasAnchors,
        marks = marks.map { DomainNowPicker.AnchorMark(it.atMin, it.label, it.kind) },
        free = free.map { DomainNowPicker.FreeSlot(it.fromMin, it.toMin) },
        nextNeed = nextNeed(nowMin)?.let { DomainNowPicker.NextNeed(it.ownerLabel, it.byMin, it.names, it.blocked) },
    )

    private fun ReadyChecks.Source.toDomain() = DomainNowPicker.ReadyPrereqInput(
        title = title,
        needs = needs,
        blockedBy = blockedBy,
    )

    private fun WorkingSet.Deadline.toDomain(nowMs: Long) = DomainNowPicker.DeadlineInput(
        id = id,
        title = title,
        dueMs = dueMs,
        hard = hard,
        visibility = visibility,
        urgency = urgency(nowMs),
        slipping = slipping(nowMs),
        criticality = criticality,
        fit = fit,
        horizon = horizon,
        code = code,
        dueKind = dueKind,
        nextNudgeMs = nextNudgeMs,
    )

    private fun WorkingSet.Hurdle.toDomain() = DomainNowPicker.HurdleInput(
        title = title,
        want = want,
        ways = ways,
        wantId = wantId,
    )

    private fun WorkingSet.Appointment.toDomain() = DomainNowPicker.AppointmentInput(
        id = id,
        title = title,
        atMs = atMs,
        endMs = endMs,
        code = code,
        visibility = visibility,
    )

    private fun DomainNowPicker.AnchorStrip.toLegacy(readySource: ReadyChecks.Source?) = AnchorStrip(
        line = line,
        nextAnchorLabel = nextAnchorLabel,
        prereq = prereq?.let { Prereq(it.ownerLabel, it.atMin, it.label, readySource) },
    )

    private fun DomainNowPicker.ActionPick.toLegacy() = ActionPick(
        id = id,
        title = title,
        dueMs = dueMs,
        hard = hard,
        fit = fit,
        visibility = visibility,
        urgency = urgency,
        tip = tip,
        dueLine = dueLine,
        nextNudgeMs = nextNudgeMs,
    )

    private fun DomainNowPicker.HardItem.toLegacy() = HardItem(
        id = id,
        title = title,
        atMs = atMs,
        endMs = endMs,
        isAppointment = isAppointment,
        hard = hard,
        code = code,
        visibility = visibility,
    )
}
