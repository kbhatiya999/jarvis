package com.kbhatiya999.jarvis.living

import android.content.Context
import com.kbhatiya999.jarvis.persona.PersonaPacks

/** 84/7.1 Bridges unified manifest clip slots (`greeting`/`wake_greeting`, `back_to_work`, ...) with [Cue] and [PersonaPacks]. */
object PackSlots {
    val unifiedPurposes: Set<String> get() = PersonaPacks.UNIFIED_PURPOSES

    fun normalize(purpose: String?): String = PersonaPacks.normalizePurpose(purpose)

    fun cueFor(purpose: String?): Cue = when (normalize(purpose)) {
        "greeting", Cue.GREETING.purpose -> Cue.GREETING
        Cue.BACK_TO_WORK.purpose -> Cue.BACK_TO_WORK
        Cue.LISTENING.purpose -> Cue.LISTENING
        Cue.CELEBRATION.purpose -> Cue.CELEBRATION
        Cue.PEEK.purpose -> Cue.PEEK
        Cue.DELAYED.purpose -> Cue.DELAYED
        Cue.MISSED.purpose -> Cue.MISSED
        Cue.URGENT.purpose -> Cue.URGENT
        Cue.FOCUS.purpose -> Cue.FOCUS
        Cue.SPECIAL_MOVE.purpose -> Cue.SPECIAL_MOVE
        else -> Cue.IDLE
    }

    fun artFor(context: Context, personaId: String, cue: Cue): PersonaPacks.Art =
        PersonaPacks.art(context, personaId, cue.purpose)
}
