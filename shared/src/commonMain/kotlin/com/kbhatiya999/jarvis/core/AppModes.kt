package com.kbhatiya999.jarvis.core

/**
 * 115/1.1 Capabilities gated by app-wide [Mode]s.
 * Starting small with [MIC] and [NOTIFY]; speaker, chimes, screen reading, background network, model calls and writes can follow.
 */
enum class Capability {
    MIC,
    NOTIFY,
}

/**
 * 115/1.1 App-wide modes that take away [Capability]s while active. Multiple modes combine.
 *
 * - [PAYMENT]: blocks listening ([Capability.MIC]) and posting notifications ([Capability.NOTIFY]).
 * - [QUIET]: blocks unasked speech, chimes and coach lines today, not the microphone or notifications
 *   (reminders arrive as notifications while Quiet is on). So it takes away neither [Capability.MIC] nor [Capability.NOTIFY].
 */
enum class Mode(val denies: Set<Capability>) {
    PAYMENT(setOf(Capability.MIC, Capability.NOTIFY)),
    QUIET(emptySet()),
}

/**
 * 115/1.1 The single gate that answers whether active [Mode]s deny a [Capability].
 * Features and ports ask here instead of reading raw mode flags.
 */
object AppModes {
    /** Returns the first active [Mode] that denies [capability], or null if it is allowed. */
    fun denying(active: Iterable<Mode>, capability: Capability): Mode? =
        active.firstOrNull { capability in it.denies }

    /** True when no active [Mode] denies [capability]. */
    fun allows(active: Iterable<Mode>, capability: Capability): Boolean =
        denying(active, capability) == null
}
