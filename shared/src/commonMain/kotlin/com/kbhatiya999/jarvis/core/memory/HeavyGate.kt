package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.domain.DistressCheck

/**
 * 145/40.116 Single stateless gate used by capture, hand-over, and memory-write paths
 * so new screens are covered automatically without per-screen duplication.
 *
 * No global bypass set: callers pass `bypassHeavy = true` ONLY on the single request
 * triggered by tapping "I didn't mean that". Sending the same words a second time is
 * intercepted again.
 */
object HeavyGate {
    fun isBlocked(rawText: String, bypassHeavy: Boolean = false): Boolean {
        if (bypassHeavy) return false
        val clean = rawText.trim()
        if (clean.isEmpty()) return false
        return DistressCheck.isHeavy(clean)
    }
}
