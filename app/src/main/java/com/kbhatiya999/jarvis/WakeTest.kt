package com.kbhatiya999.jarvis

import android.content.Context
import com.kbhatiya999.jarvis.core.RoutineTrigger
import com.kbhatiya999.jarvis.core.WakeCheck

/**
 * 108/1.4, per account in 109/1.4: the end-to-end wake test. For each Google account given, Jarvis opens the Gemini app on that account (the Accessibility helper switches it by email), types the
 * routine's starter words and presses send, then watches the wake log until a wake arrives or the wait is over (`WakeCheck`). It proves the whole chain for that account: Gemini, Google Home, the
 * routine's notification, Jarvis's listener, Active mode. It wakes Jarvis on purpose. Accounts are tested one after the other.
 */
internal object WakeTest {
    @Volatile var running = false
        private set
    /** The account being tested now (null: the one Gemini is on, when no accounts were given). */
    @Volatile var current: String? = null
        private set
    /** The answer per account, in the order tested; a null key is "the account Gemini is on". */
    @Volatile var results: List<Pair<String?, WakeCheck.Verdict>> = emptyList()
        private set
    @Volatile var verdict: WakeCheck.Verdict? = null
        private set
    @Volatile private var startedAtMs = 0L
    private val queue = ArrayDeque<String?>()

    /** What is missing for the test to run, as one plain sentence, or null when it can. */
    fun blocker(context: Context): String? = when {
        AndroidPlatform.paymentOn(context) -> "Stopped while paying."
        !GeminiAccountWatcher.isEnabled(context) -> "Setup help needs Accessibility turned on."
        !GeminiHandOff.installed(context) -> "The Gemini app is not installed."
        else -> null
    }

    /** Tests each of [accounts] in turn (the account Gemini is on, when empty). False when something is missing. */
    fun start(context: Context, accounts: List<String>): Boolean {
        if (blocker(context) != null) return false
        results = emptyList()
        queue.clear()
        if (accounts.isEmpty()) queue.add(null) else accounts.map { it.trim().lowercase() }.distinct().forEach { queue.add(it) }
        running = true
        return next(context)
    }

    private fun next(context: Context): Boolean {
        val account = queue.removeFirstOrNull() ?: run { running = false; current = null; return true }
        val host = AndroidPlatform.jarvis(context).memory.handOffHost as? GeminiHandOff ?: run { running = false; return false }
        current = account
        startedAtMs = System.currentTimeMillis()
        verdict = WakeCheck.Verdict.WAITING
        host.sendInApp(RoutineTrigger.STARTER, account)
        return true
    }

    /** Called from the screen's clock: settles the account being tested once the log says so, then starts the next. */
    fun poll(context: Context) {
        if (!running) return
        val v = WakeCheck.verdict(RoutineWakeStore.read(context), startedAtMs, System.currentTimeMillis())
        verdict = v
        if (v == WakeCheck.Verdict.WAITING) return
        results = results + (current to v)
        if (queue.isEmpty()) { running = false; current = null } else next(context)
    }

    fun reset() { running = false; verdict = null; results = emptyList(); current = null; queue.clear() }
}
