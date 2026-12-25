package com.kbhatiya999.jarvis.domain

/**
 * 145/40.117 Pure KMP rules for the app's quiet hours:
 * - Other app notices stay silent inside quiet hours (no sound, vibration, full screen, or overlay).
 * - A dated item the person set themself still rings, with a plain note when picked inside quiet hours.
 * - An item from memory (unknown author: Gemini or a calendar) inside quiet hours asks earlier in the day
 *   (outside quiet hours) whether it should ring; without a yes it stays silent at its time.
 *   Approvals are keyed by both item id and scheduled timestamp, so a time change asks again.
 */
object QuietHoursRule {
    const val PICKED_IN_QUIET_HOURS = "That's in your quiet hours. It will still ring."
    const val DND_MAY_SILENCE = "Do Not Disturb may silence it."
    const val RING_IT_ACTION = "Ring it"

    enum class MemoryAlarmDelivery {
        NORMAL,
        SILENT_ONLY,
    }

    /** Plain note shown wherever the person picks a reminder time inside quiet hours (null outside quiet hours). */
    fun pickedTimeNote(inQuietHours: Boolean, dndOn: Boolean): String? {
        if (!inQuietHours) return null
        return if (dndOn) "$PICKED_IN_QUIET_HOURS $DND_MAY_SILENCE" else PICKED_IN_QUIET_HOURS
    }

    fun askPromptTitle(itemTitle: String): String {
        val clean = itemTitle.trim().ifEmpty { "A reminder" }
        return "$clean is in your quiet hours. Should it ring?"
    }

    fun askPromptBody(whenText: String): String =
        "Scheduled for $whenText. Without a yes it stays silent."

    /** Keyed by item id + exact scheduled timestamp so any later time change asks again. */
    fun approvalKey(itemId: String, atMs: Long): String = "${itemId.trim()}|$atMs"

    fun shouldWarnNow(
        nowMs: Long,
        itemAtMs: Long,
        warnAtMs: Long,
        alreadyWarned: Boolean,
        alreadyApproved: Boolean,
    ): Boolean {
        if (alreadyWarned || alreadyApproved || itemAtMs <= nowMs) return false
        return warnAtMs <= nowMs
    }

    fun memoryAlarmDelivery(inQuietHours: Boolean, approved: Boolean): MemoryAlarmDelivery =
        if (!inQuietHours || approved) MemoryAlarmDelivery.NORMAL else MemoryAlarmDelivery.SILENT_ONLY
}
