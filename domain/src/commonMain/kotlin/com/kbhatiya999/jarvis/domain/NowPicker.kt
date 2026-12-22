package com.kbhatiya999.jarvis.domain

import kotlin.math.abs

/**
 * Pure selector for the 3-block `Now` screen (GTD Engage + Jarvis Readiness Coach):
 * 1) Time & Anchor strip (free window until next anchor + optional sleep time + 0–1 inline prerequisite).
 * 2) "Do This Next" (1 primary Next Action filtered by context/time + max 2 alternates + optional 1-line Obstacle/Protocol tip + open routines count).
 * Never shows Future Log clutter or point-load telemetry; when nothing fits right now, returns a calm `"Clear until ..."` message.
 *
 * Depends on nothing outside Kotlin stdlib: callers map storage/read-model types into the small input types here.
 */
object NowPicker {
    /** Active undated tasks (`due_kind = 'none'`) with `next_nudge_at` older than 48h decay out of `Today`/`Now`. */
    const val STALE_UNDATED_NUDGE_MS = 48 * 3_600_000L

    /** Maximum computed urgency level (matches `Urgency.MAX`). */
    const val MAX_URGENCY = 3

    // ---- Input types

    data class AnchorMark(val atMin: Int, val label: String, val kind: String)

    data class FreeSlot(val fromMin: Int, val toMin: Int)

    data class NextNeed(
        val ownerLabel: String,
        val byMin: Int,
        val names: List<String>,
        val blocked: List<String> = emptyList(),
    )

    data class DayPlanInput(
        val hasAnchors: Boolean,
        val marks: List<AnchorMark>,
        val free: List<FreeSlot>,
        val nextNeed: NextNeed?,
    )

    data class ReadyPrereqInput(
        val title: String,
        val needs: List<String>,
        val blockedBy: List<String>,
    )

    data class DeadlineInput(
        val id: String,
        val title: String,
        val dueMs: Long?,
        val hard: Boolean,
        val visibility: String,
        val urgency: Int,
        val slipping: Boolean,
        val criticality: Int = 0,
        val fit: String? = null,
        val horizon: String? = null,
        val code: String? = null,
        val dueKind: String? = null,
        val nextNudgeMs: Long? = null,
    )

    data class HurdleInput(
        val title: String,
        val want: String,
        val ways: List<String> = emptyList(),
        val wantId: String? = null,
    ) {
        fun matches(id: String?, title: String): Boolean =
            (wantId != null && id != null && wantId == id) || want.equals(title, ignoreCase = true)
    }

    data class AppointmentInput(
        val id: String?,
        val title: String,
        val atMs: Long?,
        val endMs: Long? = null,
        val code: String? = null,
        val visibility: String = "normal",
    )

    data class RoutineInput(
        val id: String,
        val isOpen: Boolean,
    )

    // ---- Output types

    data class Prereq(val ownerLabel: String, val atMin: Int, val label: String)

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

    /** Official GTD Hard Landscape commitment (fixed-time Appointment or hard cutoff). */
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

    data class Selection(
        val anchors: AnchorStrip,
        val primary: ActionPick?,
        val alternates: List<ActionPick>,
        val openRoutineCount: Int,
        val clearLine: String,
        val overdueNudgesCount: Int,
        val hardLandscape: List<HardItem>,
        val waitingForCount: Int,
    )

    // ---- Pure rules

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

    fun isStaleUndatedNudge(d: DeadlineInput, nowMs: Long): Boolean =
        isStaleUndatedNudge(d.dueMs, d.hard, d.dueKind, d.nextNudgeMs, nowMs)

    fun gtdMatches(filterWire: String?, fit: String?): Boolean =
        filterWire == null ||
            fit.isNullOrBlank() ||
            fit.equals(filterWire, ignoreCase = true) ||
            fit.equals("anywhere", ignoreCase = true)

    fun dueRowLine(dueMs: Long?, hard: Boolean, noStep: Boolean, describe: (Long) -> String): String {
        if (dueMs == null) return if (noStep) "Has no date, and nothing is planned to move it forward" else "Has no date"
        val head = if (hard) "Due ${describe(dueMs)} (firm)" else "Target ${describe(dueMs)}"
        return head + if (noStep) ", and nothing is planned to move it forward before then" else ""
    }

    fun build(
        dayPlan: DayPlanInput?,
        nowMin: Int,
        readyPrereq: ReadyPrereqInput?,
        deadlines: List<DeadlineInput>,
        hurdles: List<HurdleInput>,
        appointments: List<AppointmentInput>,
        routinesToday: List<RoutineInput>,
        gtdFilterWire: String?,
        hiddenIds: Set<String>,
        dependLine: (String) -> String?,
        waitingForCount: Int,
        nowMs: Long,
        describe: (Long) -> String,
        hhmm: (Int) -> String,
    ): Selection {
        val anchorStrip = anchorStrip(dayPlan, nowMin, readyPrereq, hhmm)
        val picked = pickActions(deadlines, hurdles, gtdFilterWire, hiddenIds, dependLine, nowMs, describe)
        val overdueNudgesCount = deadlines.count { it.id !in hiddenIds && it.horizon != "future" && isStaleUndatedNudge(it, nowMs) }
        val hardLandscape = buildList {
            appointments.forEach { a ->
                add(HardItem(a.id, a.title, a.atMs, a.endMs, isAppointment = true, hard = true, code = a.code, visibility = a.visibility))
            }
            deadlines
                .filter { it.hard && it.id !in hiddenIds && it.horizon != "future" && !isStaleUndatedNudge(it, nowMs) }
                .forEach { d ->
                    add(HardItem(d.id, d.title, d.dueMs, endMs = null, isAppointment = false, hard = true, code = d.code, visibility = d.visibility))
                }
        }.sortedWith(compareBy<HardItem> { it.atMs ?: Long.MAX_VALUE }.thenByDescending { it.isAppointment }.thenBy { it.title.lowercase() })
        val openRoutineCount = routinesToday.count { it.isOpen }
        val clearLine = anchorStrip.nextAnchorLabel?.let { "Clear until $it." } ?: "All clear for now."
        return Selection(
            anchors = anchorStrip,
            primary = picked.firstOrNull(),
            alternates = picked.drop(1).take(2),
            openRoutineCount = openRoutineCount,
            clearLine = clearLine,
            overdueNudgesCount = overdueNudgesCount,
            hardLandscape = hardLandscape,
            waitingForCount = waitingForCount,
        )
    }

    fun anchorStrip(
        plan: DayPlanInput?,
        nowMin: Int,
        readyPrereq: ReadyPrereqInput?,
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

        val prereq = when {
            readyPrereq != null -> {
                val label = (readyPrereq.blockedBy + readyPrereq.needs).firstOrNull()?.let { "Before ${readyPrereq.title}: $it" } ?: "Prep: ${readyPrereq.title}"
                Prereq(readyPrereq.title, nowMin, label)
            }
            plan != null -> {
                val n = plan.nextNeed
                val firstItem = n?.let { (it.blocked + it.names).firstOrNull() }
                if (n != null && firstItem != null) {
                    Prereq(n.ownerLabel, n.byMin, "Before ${hhmm(n.byMin)} (${n.ownerLabel}): $firstItem")
                } else null
            }
            else -> null
        }
        return AnchorStrip(line, nextLabel, prereq)
    }

    fun pickActions(
        deadlines: List<DeadlineInput>,
        hurdles: List<HurdleInput>,
        gtdFilterWire: String?,
        hiddenIds: Set<String>,
        dependLine: (String) -> String?,
        nowMs: Long,
        describe: (Long) -> String,
    ): List<ActionPick> = deadlines
        .asSequence()
        .filter { it.id !in hiddenIds }
        .filter { it.horizon != "future" }
        .filterNot { isStaleUndatedNudge(it, nowMs) }
        .filter { gtdMatches(gtdFilterWire, it.fit) }
        .sortedWith(
            compareByDescending<DeadlineInput> { it.slipping }
                .thenByDescending { it.urgency >= MAX_URGENCY }
                .thenByDescending { it.horizon == "today" }
                .thenByDescending { it.urgency }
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
            val dueLine = if (d.dueMs != null) dueRowLine(d.dueMs, d.hard, d.slipping, describe) else null
            ActionPick(
                id = d.id,
                title = d.title,
                dueMs = d.dueMs,
                hard = d.hard,
                fit = d.fit,
                visibility = d.visibility,
                urgency = d.urgency,
                tip = tip ?: dueRowLine(d.dueMs, d.hard, d.slipping, describe),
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
