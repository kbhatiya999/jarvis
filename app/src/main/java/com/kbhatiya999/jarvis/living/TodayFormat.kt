package com.kbhatiya999.jarvis.living

import java.util.Calendar

internal fun greetingForHour(hour24: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): String = when {
    hour24 < 12 -> "Good morning"
    hour24 < 18 -> "Good afternoon"
    else -> "Good evening"
}

internal fun doneSubtitle(done: Int, planned: Int): String = when {
    planned > 0 -> "$done of $planned done"
    done > 0 -> "$done done today"
    else -> "Clear day"
}

internal fun tomorrowMs(): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, 1)
    set(Calendar.HOUR_OF_DAY, 9)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

internal fun formatTime(ms: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    return formatHourMin(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
}

internal fun formatHourMin(hour24: Int, min: Int): String {
    val amPm = if (hour24 < 12) "am" else "pm"
    val h12 = when (val h = hour24 % 12) {
        0 -> 12
        else -> h
    }
    return if (min == 0) "$h12 $amPm" else "$h12:${min.toString().padStart(2, '0')} $amPm"
}

internal fun formatWindow(startMin: Int?, endMin: Int?): String? {
    if (startMin == null) return null
    val start = formatHourMin(startMin / 60, startMin % 60)
    return if (endMin != null) "$start – ${formatHourMin(endMin / 60, endMin % 60)}" else start
}

internal fun nowMeta(now: TaskRow): String? {
    val parts = buildList {
        now.detail?.takeIf { it.isNotBlank() }?.let(::add)
        now.fit?.takeIf { f -> f.isNotBlank() && none { it.equals(f, ignoreCase = true) } }?.let(::add)
        now.dueMs?.let { add(formatTime(it)) }
        if (now.hard) add("Fixed")
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

internal fun slippingTrailing(row: TaskRow, nowMs: Long = System.currentTimeMillis()): String? {
    val due = row.dueMs ?: return null
    if (row.detail != null) return null
    val days = ((nowMs - due) / 86_400_000L).toInt()
    return when {
        days >= 1 -> "${days}d late"
        due < nowMs -> "Earlier"
        else -> formatTime(due)
    }
}

internal fun formatSyncLine(status: SyncStatus): String = when {
    status.offline && status.queued > 0 -> "Offline · ${status.queued} waiting to sync"
    status.offline -> "Offline · saved on this phone"
    status.signedOut -> "Sync paused · sign in via Settings"
    status.queued > 0 -> "${status.queued} waiting to sync"
    else -> "All synced"
}
