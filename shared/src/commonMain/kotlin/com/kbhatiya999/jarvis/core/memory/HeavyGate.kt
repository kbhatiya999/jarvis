package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.domain.DistressCheck

/**
 * 145/40.116 Single shared in-memory gate used by capture, hand-over, and memory-write paths
 * so new screens are covered automatically without per-screen duplication.
 *
 * Triggering words are never persisted or logged. Only an explicit synchronous bypass from
 * "I didn't mean that" (or an explicit `bypassHeavy = true` call) lets those exact words pass.
 */
object HeavyGate {
    @kotlin.concurrent.Volatile private var activeBypass: String? = null
    private val allowedOnce = mutableSetOf<String>()

    fun isAllowed(rawText: String): Boolean {
        val clean = rawText.trim()
        if (clean.isEmpty()) return true
        return activeBypass == clean || clean in allowedOnce
    }

    fun isBlocked(rawText: String): Boolean {
        val clean = rawText.trim()
        if (clean.isEmpty()) return false
        return DistressCheck.isHeavy(clean) && !isAllowed(clean)
    }

    fun allowAfterDidntMeanThat(rawText: String) {
        val clean = rawText.trim()
        if (clean.isNotEmpty()) allowedOnce.add(clean)
    }

    fun <T> withBypass(rawText: String, block: () -> T): T {
        val clean = rawText.trim()
        if (clean.isEmpty()) return block()
        val prev = activeBypass
        activeBypass = clean
        allowedOnce.add(clean)
        return try {
            block()
        } finally {
            activeBypass = prev
        }
    }

    fun clearForTest() {
        activeBypass = null
        allowedOnce.clear()
    }
}
