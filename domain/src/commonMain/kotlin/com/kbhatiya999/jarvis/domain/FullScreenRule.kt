package com.kbhatiya999.jarvis.domain

/** T118 (ADR-034, ADR-035) The one rule for whether a full-screen persona view may take the screen. Unknown means plain. */
object FullScreenRule {
    enum class Kind { DUE, URGENT, FINISHED, ASKED }

    data class Now(
        val extrasOn: Boolean,
        val paymentMode: Boolean = false,
        val inCall: Boolean = false,
        val doNotDisturb: Boolean = false,
        val carMode: Boolean = false,
        val mediaPlaying: Boolean = false,
        val privateItem: Boolean = false,
        val locked: Boolean = false,
        /** The app in front while unlocked; null when the phone cannot tell. */
        val frontApp: String? = null,
        val paymentApps: Set<String> = emptySet(),
        val takenToday: Int = 0,
        val finishedToday: Boolean = false,
        val minutesSinceLast: Long? = null,
    )

    /** Why the plain card or notification is used instead, or null when the full screen may appear. */
    fun whyPlain(kind: Kind, now: Now): String? = when {
        !now.extrasOn -> "Fan extras are off"
        now.paymentMode -> "Payment mode"
        now.inCall -> "A call"
        now.carMode -> "Car mode"
        kind == Kind.ASKED -> null // you asked for it; it opens over whatever you are doing
        now.doNotDisturb -> "Do Not Disturb"
        now.mediaPlaying -> "Something is playing"
        // a locked private item still shows, as "Important reminder"
        now.privateItem && !now.locked -> "A private item"
        !now.locked && now.frontApp == null -> "The app in front is not known"
        !now.locked && now.frontApp in now.paymentApps -> "A payment app is in front"
        // ADR-035 (2): urgent over another app is the small card first
        kind == Kind.URGENT && !now.locked -> "Urgent over another app starts as a card"
        kind == Kind.FINISHED && (now.locked || now.finishedToday) -> "Already shown today, or locked"
        kind == Kind.URGENT && now.takenToday >= 3 -> "Three today already"
        kind != Kind.URGENT && now.takenToday >= 2 -> "Two today already"
        kind == Kind.DUE && (now.minutesSinceLast ?: Long.MAX_VALUE) < 30 -> "One less than 30 minutes ago"
        else -> null
    }
}
