package com.kbhatiya999.jarvis

import com.kbhatiya999.jarvis.core.memory.LivingDay
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule

/** 84/9.3 The day plan's plain data and time-of-day maths, shared by the day plan screens. */

internal data class AnchorDraft(
    val editIndex: Int?,
    val label: String,
    val kind: String,
    val atText: String,
    val readyByText: String,
)

internal val ANCHOR_KIND_ORDER = listOf("wake", "start", "meal", "fixed", "sleep")
internal val PLAN_BANDS = listOf(LivingDay.TimeBand.MORNING, LivingDay.TimeBand.AFTERNOON, LivingDay.TimeBand.EVENING)

internal fun parseHhmm(text: String): Int? {
    val parts = text.trim().split(':')
    if (parts.size != 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    return if (h in 0..23 && m in 0..59) h * 60 + m else null
}

internal fun bandForMinute(min: Int, windows: List<LivingDay.BandWindow>): LivingDay.TimeBand {
    return when (LivingDay.bandForMinute(min, windows)) {
        LivingDay.TimeBand.MORNING -> LivingDay.TimeBand.MORNING
        LivingDay.TimeBand.AFTERNOON -> LivingDay.TimeBand.AFTERNOON
        LivingDay.TimeBand.EVENING, LivingDay.TimeBand.NIGHT -> LivingDay.TimeBand.EVENING
        null -> {
            val afternoonStart = windows.firstOrNull { it.band == LivingDay.TimeBand.AFTERNOON }?.startMin ?: (12 * 60 + 30)
            val eveningStart = windows.firstOrNull { it.band == LivingDay.TimeBand.EVENING }?.startMin ?: (17 * 60 + 30)
            when {
                min < afternoonStart -> LivingDay.TimeBand.MORNING
                min < eveningStart -> LivingDay.TimeBand.AFTERNOON
                else -> LivingDay.TimeBand.EVENING
            }
        }
    }
}

internal fun bandForAnchor(anchor: String?, windows: List<LivingDay.BandWindow>): LivingDay.TimeBand? {
    val parsed = LivingDay.TimeBand.parse(anchor)
    if (parsed != null) {
        return if (parsed == LivingDay.TimeBand.NIGHT) LivingDay.TimeBand.EVENING else parsed
    }
    return RoutineSchedule.anchorMinute(anchor)?.let { bandForMinute(it, windows) }
}

internal data class BandRoutineRow(
    val id: String,
    val title: String,
    val essential: Boolean,
    val reported: String?,
    val visibility: String,
    val timeText: String?,
    val band: LivingDay.TimeBand,
    val code: String? = null,
)

/** 47/2.4 Formats an execution code or pending-sync marker for subtle item metadata lines. */
internal fun codeTag(code: String?, id: String?): String? =
    code?.takeIf { it.isNotBlank() } ?: if (id?.startsWith("phone:") == true) "Pending sync" else null

