package com.kbhatiya999.jarvis.domain

/**
 * T123 (ADR-032, ADR-034, ADR-035, ADR-036) Pure domain rule for when a persona video clip may surprise the person,
 * which clip comes next without repeating until all have played, and whether playback starts with sound.
 */
object SurpriseClipRule {
    enum class Moment { BIG_FINISH, MORNING_OPEN, ASKED }

    data class Context(
        val fullScreen: FullScreenRule.Now,
        val inOurApp: Boolean = true,
        val surprisedToday: Boolean = false,
        val notToday: Boolean = false,
        val hasUrgentOrLate: Boolean = false,
        val minutesSinceReminder: Long? = null,
        val justSpoke: Boolean = false,
        val clipIds: List<String> = emptyList(),
        val playedIds: Set<String> = emptySet(),
        /** Caller-supplied non-negative roll for deterministic chance checks (1 in 2 finish, 1 in 4 morning). */
        val roll: Int = 0,
    )

    sealed interface Decision {
        data class Show(val clipId: String, val moment: Moment, val countsAsTakeover: Boolean) : Decision
        data class Skip(val reason: String) : Decision
    }

    fun decide(moment: Moment, ctx: Context): Decision {
        if (ctx.clipIds.isEmpty()) return Decision.Skip("No clips available")

        if (moment == Moment.ASKED) {
            val base = FullScreenRule.whyPlain(FullScreenRule.Kind.ASKED, ctx.fullScreen)
            if (base != null) return Decision.Skip(base)
            return Decision.Show(pickNext(ctx.clipIds, ctx.playedIds), moment, countsAsTakeover = false)
        }

        // Surprise-specific blocks (ADR-036)
        if (!ctx.fullScreen.extrasOn) return Decision.Skip("Fan extras are off")
        if (ctx.notToday) return Decision.Skip("Not today is on")
        if (ctx.surprisedToday) return Decision.Skip("Already surprised today")
        if (ctx.fullScreen.locked) return Decision.Skip("Locked screen")
        if (!ctx.inOurApp) return Decision.Skip("Another app is in front")
        if (ctx.hasUrgentOrLate) return Decision.Skip("Something is late or urgent")
        if (ctx.justSpoke) return Decision.Skip("Right after something you said")
        if ((ctx.minutesSinceReminder ?: Long.MAX_VALUE) < 10) return Decision.Skip("Within 10 minutes of a reminder")

        // Reuse T118 full-screen safety gate (payment mode, call, car mode, DND, media playing, daily takeover cap)
        val kind = if (moment == Moment.BIG_FINISH) FullScreenRule.Kind.FINISHED else FullScreenRule.Kind.DUE
        val baseNow = ctx.fullScreen.copy(locked = false, frontApp = ctx.fullScreen.frontApp ?: "self")
        val base = FullScreenRule.whyPlain(kind, baseNow)
        if (base != null) return Decision.Skip(base)

        val hit = when (moment) {
            Moment.BIG_FINISH -> (ctx.roll.mod(2)) == 0
            Moment.MORNING_OPEN -> (ctx.roll.mod(4)) == 0
            Moment.ASKED -> true
        }
        if (!hit) return Decision.Skip("Not this time")

        return Decision.Show(pickNext(ctx.clipIds, ctx.playedIds), moment, countsAsTakeover = true)
    }

    /** Every clip plays once before any repeats. Returns null only if [clipIds] is empty. */
    fun pickNext(clipIds: List<String>, playedIds: Set<String>): String {
        val unseen = clipIds.firstOrNull { it !in playedIds }
        return unseen ?: clipIds.first()
    }

    /** After playing [clipId], returns the updated seen-set (resetting once every clip has been seen). */
    fun markPlayed(clipIds: List<String>, playedIds: Set<String>, clipId: String): Set<String> {
        val next = playedIds + clipId
        return if (clipIds.isNotEmpty() && clipIds.all { it in next }) emptySet() else next
    }

    /**
     * ADR-036 (3): starting with sound is the person's own switch (off at first);
     * even when on, stay silent when the ringer is silent, during calls, in Do Not Disturb, or in quiet/night hours.
     */
    fun shouldStartWithSound(
        startWithSoundSetting: Boolean,
        ringerSilent: Boolean,
        inCall: Boolean,
        doNotDisturb: Boolean,
        quietOrNight: Boolean,
    ): Boolean = startWithSoundSetting && !ringerSilent && !inCall && !doNotDisturb && !quietOrNight
}
