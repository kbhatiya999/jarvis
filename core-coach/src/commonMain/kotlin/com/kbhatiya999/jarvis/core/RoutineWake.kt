package com.kbhatiya999.jarvis.core

/** What happened to a notification the routine listener looked at (27/4.1). Never carries the notification's text. */
enum class WakeOutcome(val label: String) {
    WOKE("Woke Jarvis"),
    ACTIVE_OFF("Active mode was off: asked you to tap to wake"),
    NO_MATCH("From Google, but the text did not match"),
    NOT_GOOGLE("Right text, but not from a Google app"),
    SKIPPED("Reached Jarvis, but it did not start listening"),
}

/** One wake attempt: when, which app posted the notification, what came of it, and (for [WakeOutcome.SKIPPED]) why. */
data class WakeAttempt(val atMs: Long, val packageName: String, val outcome: WakeOutcome, val detail: String = "", val count: Int = 1)

/** 27/4.1 The decision for one notification, and what is worth writing in the log. */
object RoutineWake {
    /** The outcome for a notification from [packageName] whose text is [text], while active mode [running] or not. */
    fun classify(packageName: String, text: String, running: Boolean): WakeOutcome = when {
        !RoutineTrigger.matches(text) -> WakeOutcome.NO_MATCH
        !RoutineTrigger.isGoogle(packageName) -> WakeOutcome.NOT_GOOGLE
        !running -> WakeOutcome.ACTIVE_OFF
        else -> WakeOutcome.WOKE
    }

    /** The app's name for the page ("Google Home"), or the package itself for any other. */
    fun sourceName(packageName: String) = when (packageName) {
        "com.google.android.apps.chromecast.app" -> "Google Home"
        "com.google.android.googlequicksearchbox" -> "Google app"
        "com.google.android.apps.bard" -> "Gemini"
        else -> packageName
    }

    /**
     * Whether the log keeps this one. Every notification of every app is looked at, so a mismatch is kept only when it came from an app a routine
     * posts through (Home, the Google app, Gemini); every other mismatch (a non-Google app's, or another Google package's) is not an attempt.
     */
    fun worthLogging(packageName: String, outcome: WakeOutcome) = when (outcome) {
        WakeOutcome.NO_MATCH -> packageName in RoutineTrigger.GOOGLE_APPS
        else -> true
    }
}

/** The last [CAP] wake attempts, newest first, with a one-line-per-attempt text form for storage. */
object RoutineWakeLog {
    const val CAP = 20
    private const val SAME_WITHIN_MS = 60_000L

    /** Adds [attempt] at the front. A mismatch from the same app right after the last one (a chatty app) is counted on that line, not added. */
    fun add(log: List<WakeAttempt>, attempt: WakeAttempt): List<WakeAttempt> {
        val last = log.firstOrNull()
        if (last != null && attempt.outcome == WakeOutcome.NO_MATCH && last.outcome == WakeOutcome.NO_MATCH &&
            last.packageName == attempt.packageName && attempt.atMs - last.atMs < SAME_WITHIN_MS
        ) return listOf(last.copy(atMs = attempt.atMs, count = last.count + 1)) + log.drop(1)
        return (listOf(attempt) + log).take(CAP)
    }

    fun encode(log: List<WakeAttempt>): String = log.joinToString("\n") {
        listOf(it.atMs, it.packageName.clean(), it.outcome.name, it.count, it.detail.clean()).joinToString("|")
    }

    fun decode(text: String): List<WakeAttempt> = text.lines().mapNotNull { line ->
        val p = line.split("|")
        if (p.size < 5) return@mapNotNull null
        val outcome = WakeOutcome.entries.firstOrNull { it.name == p[2] } ?: return@mapNotNull null
        WakeAttempt(p[0].toLongOrNull() ?: return@mapNotNull null, p[1], outcome, p[4], p[3].toIntOrNull() ?: 1)
    }.take(CAP)

    private fun String.clean() = replace('|', '/').replace('\n', ' ').take(80)
}

/** 27/1.2: what opening "Jarvis Talk" (or tapping a Jarvis notification that opens it) does. */
enum class TalkOpen {
    /** Active mode's service runs: it answers and listens. */
    TALK,
    /** Active mode is on but its service is stopped (an install, a reboot, a kill): this visible moment may start it (Android allows the mic now), then the talk. */
    START_THEN_TALK,
    /** Active mode is off, or the mic is not allowed: the app opens and listens there. */
    OPEN_APP,
}

/** 27/1.1–1.3 The rules for waking active mode when its service is not running. */
object AsleepWake {
    /** 27/1.2 */
    fun talkOpen(running: Boolean, activeEnabled: Boolean, micGranted: Boolean): TalkOpen = when {
        running -> TalkOpen.TALK
        activeEnabled && micGranted -> TalkOpen.START_THEN_TALK
        else -> TalkOpen.OPEN_APP
    }

    /**
     * 27/1.1: the notification posted when a routine wake finds the service stopped. A tap on it opens Jarvis Talk, which is allowed to start
     * the mic (a routine in the background is not). Title and text; what the tap does follows [talkOpen].
     */
    fun note(activeEnabled: Boolean): Pair<String, String> =
        if (activeEnabled) "Jarvis was asleep" to "Active mode had stopped, so the routine could not wake it. Tap to wake Jarvis and talk."
        else "Jarvis is not listening" to "Active mode is off, so the routine could not wake it. Tap to open Jarvis and talk."
}
