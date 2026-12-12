package com.kbhatiya999.jarvis.core.memory

/**
 * 31/5.3 A pause that really pauses. A want paused by the `pause` reorg has `status 'waiting'`, `waiting_on 'paused'` and a `wake_at`: every read that lists live wants (the phone's working set, horizon and
 * the skill's TODAY, CHECKIN, SLIPPING and PLANNED queries) leaves it out while `wake_at` is in the future and counts it as active again once `wake_at` has passed, so it resumes on time without waiting for
 * a Gemini session. Nothing else is `waiting` with a `wake_at` today, so until the skill writes one this changes no row.
 */
object Pause {
    /** The Cypher test "this want counts as active now" for the variable [v], with [now] as the Cypher expression for the current time. */
    fun active(v: String, now: String = "datetime()"): String = "($v.status = 'active' OR ($v.status = 'waiting' AND $v.wake_at IS :: ZONED DATETIME AND $v.wake_at <= $now))"

    /** True when a want with [status] and [wakeMs] is paused at [now] (waiting with a wake time still ahead). A waiting want with no wake time is waiting on something else, not paused. */
    fun paused(status: String?, wakeMs: Long?, now: Long): Boolean = status == "waiting" && wakeMs != null && wakeMs > now

    /** True when a want counts as live on the phone at [now]: active, or waiting with a wake time that has passed. */
    fun live(status: String?, wakeMs: Long?, now: Long): Boolean = status == "active" || (status == "waiting" && wakeMs != null && wakeMs <= now)
}
