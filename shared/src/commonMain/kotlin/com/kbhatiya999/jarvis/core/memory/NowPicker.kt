package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlin.math.abs

/**
 * Pure selector for the 3-block `Now` screen (GTD Engage + Jarvis Readiness Coach):
 * 1) Time & Anchor strip (free window until next anchor + optional sleep time + 0–1 inline prerequisite).
 * 2) "Do This Next" (1 primary Next Action filtered by context/time + max 2 alternates + optional 1-line Obstacle/Protocol tip + open routines count).
 * Never shows Future Log clutter or point-load telemetry; when nothing fits right now, returns a calm `"Clear until ..."` message.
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
    const val STALE_UNDATED_NUDGE_MS = 48 * 3_600_000L

    fun isStaleUndatedNudge(
        dueMs: Long?,
        hard: Boolean,
        dueKind: String?,
        nextNudgeMs: Long?,
        nowMs: Long,
    ): Boolean {
        val undated = dueKind.equals("none", ignoreCase = true) || (!hard && dueMs == null)
        return undated && nextNudgeMs != null && nowMs - nextNudgeMs > STALE_UNDATED_NUDGE_MS
    }

    fun isStaleUndatedNudge(d: WorkingSet.Deadline, nowMs: Long): Boolean =
        isStaleUndatedNudge(d.dueMs, d.hard, d.dueKind, d.nextNudgeMs, nowMs)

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
        val anchorStrip = anchorStrip(dayPlan, nowMin, readySources, hhmm)
        val hurdles = ws?.hurdles.orEmpty()
        val deadlines = ws?.deadlines.orEmpty()
        val picked = pickActions(deadlines, hurdles, gtdFilter, hiddenIds, dependLine, nowMs, describe)
        val overdueNudgesCount = deadlines.count { it.id !in hiddenIds && it.horizon != "future" && isStaleUndatedNudge(it, nowMs) }
        val hardLandscape = buildList {
            ws?.appointments.orEmpty().forEach { a ->
                add(HardItem(a.id, a.title, a.atMs, a.endMs, isAppointment = true, hard = true, code = a.code, visibility = a.visibility))
            }
            deadlines
                .filter { it.hard && it.id !in hiddenIds && it.horizon != "future" && !isStaleUndatedNudge(it, nowMs) }
                .forEach { d ->
                    add(HardItem(d.id, d.title, d.dueMs, endMs = null, isAppointment = false, hard = true, code = d.code, visibility = d.visibility))
                }
        }.sortedWith(compareBy<HardItem> { it.atMs ?: Long.MAX_VALUE }.thenByDescending { it.isAppointment }.thenBy { it.title.lowercase() })
        val waitingForCount = ws?.waitingFor.orEmpty().size
        val openRoutines = routinesToday.filter { it.reported == null || it.reported !in Contract.CLOSING_RESULTS }
        val clearLine = anchorStrip.nextAnchorLabel?.let { "Clear until $it." } ?: "All clear for now."
        return State(
            anchors = anchorStrip,
            primary = picked.firstOrNull(),
            alternates = picked.drop(1).take(2),
            routines = RoutinesLeft(openRoutines.size, openRoutines),
            clearLine = clearLine,
            overdueNudgesCount = overdueNudgesCount,
            hardLandscape = hardLandscape,
            waitingForCount = waitingForCount,
        )
    }

    internal fun anchorStrip(
        plan: LivingDay.Plan?,
        nowMin: Int,
        readySources: List<ReadyChecks.Source>,
        hhmm: (Int) -> String,
    ): AnchorStrip {
        val nextMark = plan?.marks?.firstOrNull { it.kind != "wake-by" && it.kind != "sleep-by" && it.atMin >= nowMin }
        val sleepMark = plan?.marks?.firstOrNull { it.kind == "sleep-by" }
        val nextLabel = nextMark?.let { "${hhmm(it.atMin)} ${it.label}" } ?: sleepMark?.let { hhmm(it.atMin) + " Sleep" }
        val line = if (plan == null || !plan.hasAnchors) {
            "No fixed anchors set yet."
        } else {
            val freeSlot = plan.free.firstOrNull { it.toMin > nowMin }
            val freePart = when {
                freeSlot != null -> {
                    val mins = (freeSlot.toMin - maxOf(nowMin, freeSlot.fromMin)).coerceAtLeast(0)
                    val until = nextMark?.let { " until ${hhmm(it.atMin)} ${it.label}" }.orEmpty()
                    "Free ${durationWords(mins)}$until"
                }
                nextMark != null -> "Next ${hhmm(nextMark.atMin)} ${nextMark.label}"
                else -> "Rest of evening open"
            }
            val sleepPart = sleepMark?.let { " · Sleep ${hhmm(it.atMin)}" }.orEmpty()
            freePart + sleepPart
        }

        val ready = readySources.firstOrNull()
        val prereq = when {
            ready != null -> {
                val label = (ready.blockedBy + ready.needs).firstOrNull()?.let { "Before ${ready.title}: $it" } ?: "Prep: ${ready.title}"
                Prereq(ready.title, nowMin, label, ready)
            }
            plan != null -> {
                val n = plan.nextNeed(nowMin)
                val firstItem = n?.let { (it.blocked + it.names).firstOrNull() }
                if (n != null && firstItem != null) {
                    Prereq(n.ownerLabel, n.byMin, "Before ${hhmm(n.byMin)} (${n.ownerLabel}): $firstItem", null)
                } else null
            }
            else -> null
        }
        return AnchorStrip(line, nextLabel, prereq)
    }

    internal fun pickActions(
        deadlines: List<WorkingSet.Deadline>,
        hurdles: List<WorkingSet.Hurdle>,
        gtdFilter: GtdContext,
        hiddenIds: Set<String>,
        dependLine: (String) -> String?,
        nowMs: Long,
        describe: (Long) -> String,
    ): List<ActionPick> = deadlines
        .asSequence()
        .filter { it.id !in hiddenIds }
        .filter { it.horizon != "future" }
        .filterNot { isStaleUndatedNudge(it, nowMs) }
        .filter { gtdFilter.matches(it.fit) }
        .sortedWith(
            compareByDescending<WorkingSet.Deadline> { it.slipping(nowMs) }
                .thenByDescending { it.urgency(nowMs) >= Urgency.MAX }
                .thenByDescending { it.horizon == "today" }
                .thenByDescending { it.urgency(nowMs) }
                .thenByDescending { it.hard }
                .thenByDescending { it.criticality }
                .thenBy { it.dueMs ?: Long.MAX_VALUE }
                .thenBy { it.title.lowercase() },
        )
        .map { d ->
            val hurdle = hurdles.firstOrNull { it.matches(d.id, d.title) }
            val tip = when {
                hurdle != null -> {
                    val way = hurdle.ways.firstOrNull()?.let { " — $it" }.orEmpty()
                    "Hurdle: ${hurdle.title}$way"
                }
                else -> dependLine(d.id)
            }
            val dueLine = if (d.dueMs != null) Plain.dueRow(d.dueMs, d.hard, d.slipping(nowMs), describe) else null
            ActionPick(
                id = d.id,
                title = d.title,
                dueMs = d.dueMs,
                hard = d.hard,
                fit = d.fit,
                visibility = d.visibility,
                urgency = d.urgency(nowMs),
                tip = tip ?: Plain.dueRow(d.dueMs, d.hard, d.slipping(nowMs), describe),
                dueLine = dueLine,
                nextNudgeMs = d.nextNudgeMs,
            )
        }
        .take(3)
        .toList()

    private fun durationWords(totalMin: Int): String {
        val m = abs(totalMin)
        val h = m / 60
        val rem = m % 60
        return when {
            h > 0 && rem > 0 -> "${h}h ${rem}m"
            h > 0 -> "${h}h"
            else -> "${rem}m"
        }
    }
}
