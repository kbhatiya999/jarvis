package com.kbhatiya999.jarvis.core

/** 107/1.1, 145/40.128, 145/40.133 The rules and shared plain wording for stopping listening while paying (timer, and what may come back when it ends). */
object PaymentMode {
    const val TITLE = "Stop listening while I pay"
    const val TITLE_ON = "Stopped while paying"
    const val START_AGAIN = "Start again"
    const val STOPPED_SHORT = "Your reminders will not ring until you tap Start again."
    const val STOPPED_LINE = "Your reminders will not ring until you tap Start again (they show up after). Not listening or reading the screen."
    const val STOPPED_LINE_FIRST_PIECE = "Most reminders will not ring until you tap Start again; leave-now alerts vibrate only and note dates still ring. Not listening or reading the screen."
    const val ENTER_BODY = "Your reminders will not ring until you tap Start again (they show up after). Not listening, not posting, and not reading the screen. Back on in:"
    const val ENTER_BODY_FIRST_PIECE = "Most reminders will not ring until you tap Start again; leave-now alerts vibrate only and note dates still ring. Not listening, not posting, and not reading the screen. Back on in:"

    fun stoppedLine(firstPieceOn: Boolean): String = if (firstPieceOn) STOPPED_LINE_FIRST_PIECE else STOPPED_LINE
    fun enterBody(firstPieceOn: Boolean): String = if (firstPieceOn) ENTER_BODY_FIRST_PIECE else ENTER_BODY

    /** The timer choices offered on entering, in minutes. 15 minutes is the main choice. */
    val timerChoices = listOf(15, 30)

    /** When the timer ends, for [minutes] from [nowMs]; 0 (no timer) for 0 or less. */
    fun untilMs(nowMs: Long, minutes: Int): Long = if (minutes <= 0) 0L else nowMs + minutes * 60_000L

    /** "+30 min": 30 minutes more than what is left, or from now when there is no timer or it has run out. */
    fun extended(untilMs: Long, nowMs: Long, addMinutes: Int = 30): Long = maxOf(untilMs, nowMs) + addMinutes * 60_000L

    /** True when Payment mode is on, has a timer, and the timer has run out. */
    fun expired(on: Boolean, untilMs: Long, nowMs: Long): Boolean = on && untilMs > 0 && nowMs >= untilMs

    /** The word kept in the settings for a listen mode: "off", "active" or "hyper". */
    fun encode(mode: ListenMode): String = mode.name.lowercase()

    fun decode(saved: String?): ListenMode = ListenMode.parse(saved.orEmpty()) ?: ListenMode.OFF

    /** What leaving does about listening: [mode] is what is turned back on, [missing] what stopped the rest (so the voice flow can ask for it). */
    data class Restore(val mode: ListenMode, val missing: List<SetupGate.Need>)

    /** The saved listen mode comes back only when the gate says it is ready; otherwise listening stays off and [Restore.missing] says why. Never grants anything. */
    fun restore(saved: ListenMode, facts: SetupGate.Facts): Restore {
        val feature = when (saved) {
            ListenMode.OFF -> return Restore(ListenMode.OFF, emptyList())
            ListenMode.ACTIVE -> SetupGate.Feature.ACTIVE_MODE
            ListenMode.HYPER -> SetupGate.Feature.HYPER_MODE
        }
        val missing = SetupGate.gate(feature, facts)
        return if (missing.isEmpty()) Restore(saved, emptyList()) else Restore(ListenMode.OFF, missing)
    }
}
